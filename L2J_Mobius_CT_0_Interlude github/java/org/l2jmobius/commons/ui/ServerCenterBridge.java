package org.l2jmobius.commons.ui;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Timer;
import java.util.TimerTask;
import java.util.function.Supplier;
import java.util.logging.ConsoleHandler;
import java.util.logging.ErrorManager;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/** Local, bounded log and metric files for the compiled launcher's server center. No network access. */
public final class ServerCenterBridge
{
	private static final PrintStream ORIGINAL_ERR = System.err;
	private static volatile Supplier<int[]> _population;
	private static volatile boolean _ready;
	private static boolean _started;
	private static Handler _journal;

	private ServerCenterBridge()
	{
	}

	/** Called after JUL configuration so its normal file handlers remain in place. */
	public static synchronized void start()
	{
		prepare();
		if (_journal == null)
		{
			return;
		}
		final Logger root = Logger.getLogger("");
		boolean attached = false;
		// Replace only the console destination, never the ordinary server log files.
		for (Handler handler : root.getHandlers())
		{
			if (handler == _journal)
			{
				attached = true;
			}
			// The early handler is still here when log.cfg was missing and never reset JUL.
			if ((handler instanceof ConsoleHandler) || (handler instanceof EarlyHandler))
			{
				root.removeHandler(handler);
			}
		}
		if (!attached)
		{
			root.addHandler(_journal);
		}
	}

	/** Capture early startup failures before config loading, without attaching to JUL until it is configured. */
	public static synchronized void prepare()
	{
		if (_started || !Boolean.getBoolean("livingworld.serverCenter"))
		{
			return;
		}
		_started = true;
		try
		{
			Files.createDirectories(Path.of("log"));
			final FileHandler journal = new FileHandler("log/server-center.%g.jsonl", 4 * 1024 * 1024, 2, false);
			journal.setEncoding(StandardCharsets.UTF_8.name());
			journal.setLevel(Level.ALL);
			journal.setErrorManager(new ErrorManager()
			{
				@Override
				public void error(String message, Exception error, int code)
				{
					ORIGINAL_ERR.println("Server center log unavailable: " + message);
				}
			});
			journal.setFormatter(new Formatter()
			{
				@Override
				public String format(LogRecord record)
				{
					String message = String.valueOf(formatMessage(record));
					if (record.getThrown() != null)
					{
						final StringWriter trace = new StringWriter();
						record.getThrown().printStackTrace(new PrintWriter(trace));
						message += "\n" + trace;
					}
					if (message.length() > 32768)
					{
						message = message.substring(0, 32768) + " [truncated]";
					}
					final int level = record.getLevel().intValue();
					final String label = level >= Level.SEVERE.intValue() ? "ERROR" : level >= Level.WARNING.intValue() ? "WARN" : level >= Level.INFO.intValue() ? "INFO" : "DEBUG";
					return "{\"at\":" + record.getMillis() + ",\"level\":\"" + label + "\",\"message\":\"" + escape(message) + "\"}\n";
				}
			});
			_journal = journal;
			System.setOut(new PrintStream(new ConsoleOutput(System.out, journal, Level.INFO), true, StandardCharsets.UTF_8));
			System.setErr(new PrintStream(new ConsoleOutput(System.err, journal, Level.SEVERE), true, StandardCharsets.UTF_8));
			// Until log.cfg is read, JUL logs through its default console handler, which writes to stderr and would turn
			// every early INFO line (the config update report after a patch) into an ERROR. Log those records with their
			// own level instead. Reading log.cfg later removes this handler, and start() attaches the journal for good.
			final Logger root = Logger.getLogger("");
			for (Handler handler : root.getHandlers())
			{
				if (handler instanceof ConsoleHandler)
				{
					root.removeHandler(handler);
				}
			}
			root.addHandler(new EarlyHandler(journal));
			final Timer timer = new Timer("ServerCenterMetrics", true);
			timer.scheduleAtFixedRate(new TimerTask()
			{
				@Override
				public void run()
				{
					writeMetrics();
				}
			}, 0, 2000);
		}
		catch (IOException | SecurityException e)
		{
			ORIGINAL_ERR.println("Server center bridge unavailable: " + e.getMessage());
		}
	}

	/** Game-only supplier, installed after game services have finished initializing. */
	public static void ready(Supplier<int[]> population)
	{
		_population = population;
		_ready = true;
	}

	private static void writeMetrics()
	{
		try
		{
			final Runtime runtime = Runtime.getRuntime();
			final Supplier<int[]> supplier = _population;
			final int[] counts = supplier == null ? null : supplier.get();
			final String population = counts == null ? "" : ",\"players\":" + counts[0] + ",\"livingBots\":" + counts[1];
			final String json = "{\"pid\":" + ProcessHandle.current().pid() + ",\"startedMs\":" + ManagementFactory.getRuntimeMXBean().getStartTime() + ",\"updated\":" + System.currentTimeMillis() + ",\"ready\":" + _ready + ",\"uptimeMs\":" + ManagementFactory.getRuntimeMXBean().getUptime() + ",\"heapUsed\":" + (runtime.totalMemory() - runtime.freeMemory()) + ",\"heapMax\":" + runtime.maxMemory() + population + "}";
			final Path temp = Path.of("log/server-center.json.tmp");
			final Path target = Path.of("log/server-center.json");
			Files.writeString(temp, json, StandardCharsets.UTF_8);
			try
			{
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException e)
			{
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (Exception e)
		{
			// A temporarily locked file or unavailable metrics must never stop the game or the timer.
		}
	}

	static String escape(String value)
	{
		final StringBuilder result = new StringBuilder(value.length());
		for (char c : value.toCharArray())
		{
			switch (c)
			{
				case '"' -> result.append("\\\"");
				case '\\' -> result.append("\\\\");
				case '\n' -> result.append("\\n");
				case '\r' -> result.append("\\r");
				case '\t' -> result.append("\\t");
				default ->
				{
					if (c < 32)
					{
						result.append(String.format("\\u%04x", (int) c));
					}
					else
					{
						result.append(c);
					}
				}
			}
		}
		return result.toString();
	}

	/** Forwards records logged before JUL is configured to the journal and the real console, keeping their level. */
	private static final class EarlyHandler extends Handler
	{
		private final Handler _journal;
		private final Formatter _console = new SimpleFormatter();

		EarlyHandler(Handler journal)
		{
			_journal = journal;
			setLevel(Level.ALL);
		}

		@Override
		public void publish(LogRecord record)
		{
			if (!isLoggable(record))
			{
				return;
			}
			_journal.publish(record);
			try
			{
				ORIGINAL_ERR.print(_console.format(record));
			}
			catch (RuntimeException e)
			{
				// The console copy is best effort; the journal already has the record.
			}
		}

		@Override
		public void flush()
		{
			_journal.flush();
			ORIGINAL_ERR.flush();
		}

		/** Reading log.cfg closes every root handler; the journal must stay open, so this never closes it. */
		@Override
		public void close()
		{
			flush();
		}
	}

	private static final class ConsoleOutput extends OutputStream
	{
		private final PrintStream _original;
		private final Handler _journal;
		private final Level _level;
		private final ByteArrayOutputStream _line = new ByteArrayOutputStream();

		ConsoleOutput(PrintStream original, Handler journal, Level level)
		{
			_original = original;
			_journal = journal;
			_level = level;
		}

		@Override
		public synchronized void write(int value)
		{
			_original.write(value);
			capture(value);
		}

		@Override
		public synchronized void write(byte[] bytes, int offset, int length)
		{
			_original.write(bytes, offset, length);
			for (int i = offset; i < (offset + length); i++)
			{
				capture(bytes[i] & 255);
			}
		}

		private void capture(int value)
		{
			if ((value == '\n') || (_line.size() >= 16384))
			{
				final String text = _line.toString(StandardCharsets.UTF_8).stripTrailing();
				_line.reset();
				if (!text.isEmpty())
				{
					_journal.publish(new LogRecord(_level, text));
				}
			}
			if (value != '\n')
			{
				_line.write(value);
			}
		}
	}
}
