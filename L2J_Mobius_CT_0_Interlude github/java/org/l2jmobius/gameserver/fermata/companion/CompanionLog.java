package org.l2jmobius.gameserver.fermata.companion;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A thin logger over {@code java.util.logging} with {@code {}} placeholders.
 */
public final class CompanionLog
{
	private final Logger _logger;
	
	public CompanionLog(String name)
	{
		_logger = Logger.getLogger(name);
	}
	
	public void info(String message, Object... args)
	{
		_logger.info(format(message, args));
	}
	
	public void warn(String message, Object... args)
	{
		_logger.warning(format(message, args));
	}
	
	public void error(String message, Throwable error, Object... args)
	{
		_logger.log(Level.SEVERE, format(message, args), error);
	}
	
	private static String format(String message, Object[] args)
	{
		final StringBuilder sb = new StringBuilder(message.length() + 16);
		int from = 0;
		for (Object arg : args)
		{
			final int at = message.indexOf("{}", from);
			if (at < 0)
			{
				break;
			}
			
			sb.append(message, from, at).append(arg);
			from = at + 2;
		}
		
		return sb.append(message.substring(from)).toString();
	}
}
