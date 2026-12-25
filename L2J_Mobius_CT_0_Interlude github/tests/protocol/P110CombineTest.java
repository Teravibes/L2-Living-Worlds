package org.l2jmobius.gameserver.network;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.field;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.CombinationData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;

/** The Classic combine window: recipe loading, the seven requests, the try's rules and exact answer bytes. */
public final class P110CombineTest
{
	private static final int A = 200000; // Unstackable inputs.
	private static final int B = 200001;
	private static final int S = 200002; // Stackable input.
	private static final int WIN = 200003;
	private static final int LOSS = 200004;
	private static final int HEAVY = 200005;
	
	private static Player player;
	private static Recorder client;
	private static int checks;
	
	private static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}
	
	private static void template(int id, boolean stackable, int weight) throws Exception
	{
		final var set = new StatSet();
		set.set("item_id", id);
		set.set("name", "Combine fixture " + id);
		set.set("is_stackable", stackable);
		set.set("weight", weight);
		var all = (ItemTemplate[]) P110Fields.value(ItemData.getInstance(), "_allTemplates");
		all = Arrays.copyOf(all, Math.max(all.length, id + 1));
		all[id] = new EtcItem(set);
		field(ItemData.getInstance(), "_allTemplates", all);
	}
	
	private static Item add(int id, int count)
	{
		return P110EnchantTest.add(player, ItemData.getInstance().getTemplate(id), count);
	}
	
	private static void reset()
	{
		player.getInventory().getItems().clear();
	}
	
	private static int held(int id)
	{
		return player.getInventory().getInventoryItemCount(id, -1);
	}
	
	/** Sends one request and returns the combine answers (FE:168-173) it produced, as hex without the frame length. */
	private static List<String> send(int opcode, int... values) throws Exception
	{
		client.clear();
		route(client, 0x10000 | opcode, ints(values)).run();
		verify(!client.closed && client.errors.isEmpty(), "session/codec failure " + client.errors);
		return client.frames.stream().filter(f -> ((f[2] & 255) == 0xFE) && (f[4] == 1) && ((f[3] & 255) >= 0x68) && ((f[3] & 255) <= 0x73)).map(f -> HexFormat.of().formatHex(f, 2, f.length)).toList();
	}
	
	private static void expect(String answer, int opcode, int... values) throws Exception
	{
		final List<String> answers = send(opcode, values);
		verify(answers.equals(List.of(answer)), Integer.toHexString(opcode) + " answered " + answers + " instead of " + answer);
	}
	
	private static String answer(int opcode, int... values)
	{
		final var b = java.nio.ByteBuffer.allocate(3 + (values.length * 4)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		b.put((byte) 0xFE).putShort((short) opcode);
		for (int value : values)
		{
			b.putInt(value);
		}
		return HexFormat.of().formatHex(b.array());
	}
	
	private static void put(Item one, Item two) throws Exception
	{
		expect(answer(0x168), 0xF4, one.getObjectId());
		expect(answer(0x16C), 0xF6, two.getObjectId());
	}
	
	/** A try that must refuse: the closing failure and an untouched bag. */
	private static void refused(String why) throws Exception
	{
		final var before = player.getInventory().getItems().stream().map(i -> i.getObjectId() + "x" + i.getCount()).sorted().toList();
		expect(answer(0x171, 0, 0), 0xF9);
		verify(before.equals(player.getInventory().getItems().stream().map(i -> i.getObjectId() + "x" + i.getCount()).sorted().toList()), why + " changed the bag");
	}
	
	private static String entry(int one, int two, int chance, int win, int winCount, int loss)
	{
		return "<item one=\"" + one + "\" two=\"" + two + "\" chance=\"" + chance + "\"><reward id=\"" + win + "\" count=\"" + winCount + "\" type=\"ON_SUCCESS\"/><reward id=\"" + loss + "\" type=\"ON_FAILURE\"/></item>";
	}
	
	private static int load(String entries) throws Exception
	{
		final File file = File.createTempFile("combine", ".xml");
		file.deleteOnExit();
		Files.writeString(file.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><list>" + entries + "</list>");
		final int[] warnings = new int[1];
		final Handler handler = new Handler()
		{
			@Override
			public void publish(LogRecord record)
			{
				warnings[0]++;
			}
			
			@Override
			public void flush()
			{
			}
			
			@Override
			public void close()
			{
			}
		};
		final Logger logger = Logger.getLogger(CombinationData.class.getName());
		logger.addHandler(handler);
		CombinationData.getInstance().parseFile(file);
		logger.removeHandler(handler);
		return warnings[0];
	}
	
	public static void main(String[] args) throws Exception
	{
		final var poolField = ThreadPool.class.getDeclaredField("SCHEDULED_POOL");
		poolField.setAccessible(true);
		final var pool = new ScheduledThreadPoolExecutor(1);
		poolField.set(null, pool);
		try
		{
			ServerConfig.DATAPACK_ROOT = new File(".");
			final var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
			factory.setAccessible(true);
			player = (Player) factory.invoke(null);
			player.setName("Combiner");
			player.getStatus().disableRegeneration();
			field(player, "_isOnline", true);
			client = new Recorder(player);
			ItemData.getInstance();
			org.l2jmobius.gameserver.managers.IdManager.getInstance();
			P110EnchantTest.storage();
			template(A, false, 1);
			template(B, false, 1);
			template(S, true, 1);
			template(WIN, false, 1);
			template(LOSS, false, 1);
			template(HEAVY, false, 100000000);
			
			// No recipes: every put is refused.
			Item a = add(A, 1);
			Item b = add(B, 1);
			expect(answer(0x169), 0xF4, a.getObjectId());
			expect(answer(0x16D), 0xF6, b.getObjectId());
			refused("try without recipes");
			
			// Loading: one log line per bad entry, the good ones stay.
			verify(load(entry(A, B, 100, WIN, 1, LOSS) + entry(S, S, 0, WIN, 1, LOSS)) == 0, "good recipes warned");
			final String[] bad =
			{
				entry(999999, B, 50, WIN, 1, LOSS),
				entry(B, A, 50, 999999, 1, LOSS),
				entry(B, A, 101, WIN, 1, LOSS),
				entry(B, A, -1, WIN, 1, LOSS),
				entry(B, A, 50, WIN, 0, LOSS),
				"<item one=\"" + B + "\" two=\"" + A + "\" chance=\"50\"><reward id=\"" + WIN + "\" type=\"ON_SUCCESS\"/></item>",
				"<item two=\"" + A + "\" chance=\"50\"/>"
			};
			for (String recipe : bad)
			{
				verify(load(recipe) == 1, "bad recipe not reported once: " + recipe);
			}
			verify(CombinationData.getInstance().get(B, A) == null, "a bad recipe was loaded");
			
			// Order matters, as on the Classic server.
			expect(answer(0x169), 0xF4, b.getObjectId());
			expect(answer(0x168), 0xF4, a.getObjectId());
			expect(answer(0x16D), 0xF6, a.getObjectId());
			expect(answer(0x16C), 0xF6, b.getObjectId());
			
			// Remove and close.
			expect(answer(0x16B), 0xF5, b.getObjectId());
			expect(answer(0x16A), 0xF5, a.getObjectId());
			expect(answer(0x16E), 0xF7, b.getObjectId());
			expect(answer(0x16F), 0xF7, b.getObjectId());
			put(a, b);
			verify(send(0xF8).isEmpty(), "close answered");
			refused("try after close");
			
			// A private store drops the picks, even if it is over by the time of the try.
			put(a, b);
			player.setPrivateStoreType(PrivateStoreType.SELL);
			refused("try in a store");
			expect(answer(0x169), 0xF4, a.getObjectId());
			player.setPrivateStoreType(PrivateStoreType.NONE);
			refused("try after a store");
			put(a, b);
			player.setActiveEnchantItemId(a.getObjectId());
			refused("try while enchanting");
			player.setActiveEnchantItemId(Player.ID_NONE);
			
			// Both inputs or neither: the second one changes after it was put.
			put(a, b);
			b.setEnchantLevel(1);
			refused("enchanted input");
			b.setEnchantLevel(0);
			put(a, b);
			b.setItemLocation(ItemLocation.PAPERDOLL);
			refused("worn input");
			expect(answer(0x168), 0xF4, a.getObjectId());
			expect(answer(0x16D), 0xF6, b.getObjectId());
			b.setItemLocation(ItemLocation.INVENTORY);
			put(a, b);
			player.getInventory().getItems().remove(b);
			refused("lost input");
			player.getInventory().getItems().add(b);
			
			// Success with exact bytes; a second try of the same picks does nothing.
			put(a, b);
			expect(answer(0x170, WIN), 0xF9);
			verify((held(A) == 0) && (held(B) == 0) && (held(WIN) == 1) && (held(LOSS) == 0), "success items");
			refused("second try");
			
			// One stack fills both slots only with two or more; chance 0 gives the failure item.
			reset();
			Item stack = add(S, 1);
			expect(answer(0x168), 0xF4, stack.getObjectId());
			expect(answer(0x16D), 0xF6, stack.getObjectId());
			stack.setCount(3);
			put(stack, stack);
			expect(answer(0x171, LOSS, LOSS), 0xF9);
			verify((held(S) == 1) && (held(LOSS) == 1) && (held(WIN) == 0), "failure items");
			
			// Retry takes the same two again.
			reset();
			a = add(A, 1);
			b = add(B, 1);
			expect(answer(0x173), 0xFA, b.getObjectId(), a.getObjectId());
			expect(answer(0x172), 0xFA, a.getObjectId(), b.getObjectId());
			expect(answer(0x170, WIN), 0xF9);
			verify(held(WIN) == 1, "retry success");
			
			// Room: three unstackable rewards need one slot more than the two inputs free.
			reset();
			load(entry(A, B, 100, WIN, 3, LOSS));
			a = add(A, 1);
			b = add(B, 1);
			PlayerConfig.INVENTORY_MAXIMUM_DWARF = 2;
			PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 2;
			put(a, b);
			refused("full bag");
			PlayerConfig.INVENTORY_MAXIMUM_DWARF = 3;
			PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 3;
			put(a, b);
			expect(answer(0x170, WIN), 0xF9);
			verify(held(WIN) == 3, "unstackable reward count");
			
			// Weight of either outcome is checked before the inputs are taken.
			reset();
			load(entry(A, B, 100, WIN, 1, HEAVY));
			a = add(A, 1);
			b = add(B, 1);
			put(a, b);
			refused("overweight failure item");
			
			System.out.println("PASS Classic combine window: " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
	}
}
