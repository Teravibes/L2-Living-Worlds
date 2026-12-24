package org.l2jmobius.gameserver.network;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.field;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.EnsoulData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.WarehouseItem;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.Ingredient;
import org.l2jmobius.gameserver.model.multisell.ListContainer;
import org.l2jmobius.gameserver.model.multisell.PreparedListContainer;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110EnsoulPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.protocol.classic110.P110StoreInput;
import org.l2jmobius.gameserver.network.protocol.classic110.P110TransactionInput;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Runes: data loading, put in and take out with their fees, stats while worn, saving and the exact packet bytes. */
public final class P110EnsoulTest
{
	private static final int SWORD = 200100; // D grade, 1 normal + 1 special.
	private static final int STAFF = 200101; // D grade, 2 normal + 1 special.
	private static final int FREE = 200102; // 2 normal, no fee.
	private static final int PLAIN = 200103; // No slot.
	private static final int GEM = 200104; // Fee item.
	private static final int MIGHT = 200105; // Rune: abilities 1 and 2.
	private static final int MIND = 200106; // Rune: ability 3.
	private static final int SOUL = 200107; // Special rune: ability 4.

	private static Player player;
	private static Recorder client;
	private static int checks;
	private static int queries;
	/** The fake item_variables table: object id to rune value. */
	private static final Map<Integer, String> ROWS = new HashMap<>();

	private static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}

	private static Object proxy(Class<?> type, java.lang.reflect.InvocationHandler handler)
	{
		return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]
		{
			type
		}, handler);
	}

	private static void storage() throws Exception
	{
		final var pool = DatabaseFactory.class.getDeclaredField("DATABASE_POOL");
		pool.setAccessible(true);
		pool.set(null, new com.zaxxer.hikari.HikariDataSource()
		{
			@Override
			public java.sql.Connection getConnection()
			{
				return (java.sql.Connection) proxy(java.sql.Connection.class, (p, m, a) -> m.getName().equals("prepareStatement") ? statement((String) a[0]) : null);
			}
		});
	}

	private static Object statement(String query)
	{
		final Map<Integer, Object> values = new HashMap<>();
		final boolean variables = query.contains("item_variables");
		return proxy(java.sql.PreparedStatement.class, (p, m, a) ->
		{
			switch (m.getName())
			{
				case "setInt", "setString", "setLong" -> values.put((Integer) a[0], a[1]);
				case "executeUpdate", "execute" ->
				{
					if (variables && query.startsWith("DELETE"))
					{
						ROWS.remove(values.get(1));
					}
					if (variables && query.startsWith("INSERT"))
					{
						ROWS.put((Integer) values.get(1), (String) values.get(3));
					}
					return m.getName().equals("execute") ? (Object) true : 1;
				}
				case "executeQuery" ->
				{
					if (query.startsWith("SELECT val FROM item_variables"))
					{
						queries++;
					}
					final String row = query.startsWith("SELECT val FROM item_variables") ? ROWS.get(values.get(1)) : null;
					final boolean[] read = new boolean[1];
					return proxy(java.sql.ResultSet.class, (q, t, z) ->
					{
						if (t.getName().equals("next"))
						{
							final boolean next = (row != null) && !read[0];
							read[0] = true;
							return next;
						}
						return t.getName().equals("getString") ? row : null;
					});
				}
			}
			return null;
		});
	}

	private static void template(ItemTemplate item) throws Exception
	{
		var all = (ItemTemplate[]) P110Fields.value(ItemData.getInstance(), "_allTemplates");
		all = Arrays.copyOf(all, Math.max(all.length, item.getId() + 1));
		all[item.getId()] = item;
		field(ItemData.getInstance(), "_allTemplates", all);
	}

	private static StatSet set(int id, boolean stackable)
	{
		final var set = new StatSet();
		set.set("item_id", id);
		set.set("name", "Rune fixture " + id);
		set.set("is_stackable", stackable);
		set.set("weight", 1);
		return set;
	}

	private static void weapon(int id) throws Exception
	{
		final var set = set(id, false);
		set.set("bodypart", "rhand");
		set.set("weapon_type", "SWORD");
		set.set("crystal_type", "D");
		template(new Weapon(set));
	}

	private static Item add(int id, int count)
	{
		return P110EnchantTest.add(player, ItemData.getInstance().getTemplate(id), count);
	}

	private static int held(int id)
	{
		return player.getInventory().getInventoryItemCount(id, -1);
	}

	/** An item as restored from the items table: the only kind that asks the database for its runes. */
	private static Item stored(int objectId, int itemId)
	{
		final Item item = new Item(objectId, ItemData.getInstance().getTemplate(itemId));
		item.restoreRunesOnUse();
		return item;
	}

	private static Item runed(int itemId, int... runes)
	{
		final Item item = add(itemId, 1);
		for (int slot = 0; slot < runes.length; slot++)
		{
			item.setRune(slot, runes[slot]);
		}
		return item;
	}

	/** One multisell exchange through the client's purchase packet. */
	private static void trade(int product, boolean keep, int... ingredients) throws Exception
	{
		final var list = new ListContainer(7);
		list.allowNpc(-1);
		list.setMaintainEnchantment(keep);
		final var entry = new Entry(1);
		entry.addProduct(new Ingredient(product, 1, 0, false, false));
		for (int id : ingredients)
		{
			entry.addIngredient(new Ingredient(id, 1, 0, false, false));
		}
		list.getEntries().add(entry);
		player.setMultiSell(new PreparedListContainer(list, false, player, null));
		client.clear();
		route(client, 0xB0, little(42).putInt(7).putInt(100000).putLong(1).array()).run();
		verify(!client.closed && client.errors.isEmpty(), "multisell session " + client.errors);
	}

	private static Item only(int itemId)
	{
		final var found = player.getInventory().getAllItemsByItemId(itemId, false);
		verify(found.size() == 1, "expected one of " + itemId + ", found " + found.size());
		return found.get(0);
	}

	private static void clear(int... itemIds)
	{
		for (int id : itemIds)
		{
			player.getInventory().getItems().removeIf(i -> i.getId() == id);
		}
	}

	/** Exchanges carry runes into products with slots and give the rest back. */
	private static void exchange(Item mind) throws Exception
	{
		org.l2jmobius.gameserver.config.GeneralConfig.MULTISELL_AMOUNT_LIMIT = 100;
		clear(SWORD, STAFF, FREE, PLAIN);

		// Same number of slots: everything moves, nothing comes back.
		runed(SWORD, 1, 0, 4);
		int might = held(MIGHT);
		trade(STAFF, true, SWORD);
		verify(only(STAFF).getRunes(false).equals(List.of(1)) && only(STAFF).getRunes(true).equals(List.of(4)) && (held(SWORD) == 0) && (held(MIGHT) == might), "carried");
		verify("1,0,4".equals(ROWS.get(only(STAFF).getObjectId())), "product not saved " + ROWS);
		clear(STAFF);

		// Fewer slots: what does not fit comes back as a rune.
		runed(STAFF, 1, 3, 4);
		int minds = held(MIND);
		trade(SWORD, true, STAFF);
		verify(only(SWORD).getRunes(false).equals(List.of(1)) && only(SWORD).getRunes(true).equals(List.of(4)) && (held(MIND) == (minds + 1)), "fewer slots");
		clear(SWORD);

		// Two weapons into one: a second level of the same ability does not fit beside the first.
		runed(SWORD, 1);
		runed(FREE, 2);
		might = held(MIGHT);
		trade(STAFF, true, SWORD, FREE);
		verify(only(STAFF).getRunes(false).equals(List.of(1)) && (held(MIGHT) == (might + 1)), "dual");
		clear(STAFF);

		// No slot, or a list that keeps nothing: all come back.
		for (boolean keep : new boolean[] { true, false })
		{
			runed(SWORD, 1);
			might = held(MIGHT);
			trade(keep ? PLAIN : STAFF, keep, SWORD);
			verify((held(MIGHT) == (might + 1)) && (held(SWORD) == 0) && only(keep ? PLAIN : STAFF).getRunes(false).isEmpty(), "given back, keep=" + keep);
			clear(PLAIN, STAFF);
		}

		// No room for the runes: nothing is taken.
		final Item kept = runed(SWORD, 1);
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = player.getInventory().getSize() + 1;
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_DWARF = player.getInventory().getSize() + 1;
		final String before = bag();
		trade(PLAIN, true, SWORD);
		verify(before.equals(bag()) && kept.getRunes(false).equals(List.of(1)), "exchange without room for the rune");
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 100;
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_DWARF = 100;
		clear(SWORD);
	}

	/** What one Heal of power 1 restores to the caster. */
	private static double heal() throws Exception
	{
		player.getStatus().setCurrentHp(1, false);
		final var params = new StatSet();
		params.set("power", 1);
		final var set = new StatSet();
		set.set("name", "Heal");
		new handlers.skill.effects.Heal(null, null, set, params).onStart(player, player, (org.l2jmobius.gameserver.model.skill.Skill) InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.skill.Skill.class));
		return player.getCurrentHp() - 1;
	}

	/** A healPower ability adds its flat amount to the wearer's own Heal, and only while applied. */
	private static void healPower() throws Exception
	{
		Arrays.fill(org.l2jmobius.gameserver.config.custom.ClassBalanceConfig.PLAYER_HEALING_SKILL_MULTIPLIERS, 1f);
		verify(load(data() + option(9, "Heal", "healPower", 20)) == 0, "healPower stat unknown");
		final var ability = EnsoulData.getInstance().getAbility(9).options();
		final double plain = heal();
		ability.apply(player);
		final double with = heal();
		ability.remove(player);
		verify((plain > 0) && (Math.abs(with - plain - 20) < 0.001) && (Math.abs(heal() - plain) < 0.001), "heal power " + plain + " to " + with);
		load(data());
	}

	private static int load(String rows) throws Exception
	{
		final File file = File.createTempFile("ensoul", ".xml");
		file.deleteOnExit();
		Files.writeString(file.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><list>" + rows + "</list>");
		final int[] warnings = new int[1];
		final Handler handler = new Handler()
		{
			@Override
			public void publish(LogRecord record)
			{
				if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue())
				{
					warnings[0]++;
				}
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
		final Logger logger = Logger.getLogger(EnsoulData.class.getName());
		logger.addHandler(handler);
		EnsoulData.getInstance().load(List.of(file));
		logger.removeHandler(handler);
		return warnings[0];
	}

	private static String option(int id, String name, String stat, int value)
	{
		return "<option id=\"" + id + "\" name=\"" + name + "\"><stats><add stat=\"" + stat + "\" val=\"" + value + "\"/></stats></option>";
	}

	private static String data()
	{
		final var rows = new StringBuilder("<fee crystalType=\"D\">");
		for (int slot = 1; slot <= 3; slot++)
		{
			rows.append("<insert slot=\"").append(slot).append("\" itemId=\"" + GEM + "\" count=\"").append(slot * 10).append("\"/>");
			rows.append("<replace slot=\"").append(slot).append("\" itemId=\"" + GEM + "\" count=\"").append(slot).append("\"/>");
			rows.append("<remove slot=\"").append(slot).append("\" itemId=\"" + GEM + "\" count=\"").append(slot * 2).append("\"/>");
			rows.append("<remove slot=\"").append(slot).append("\" itemId=\"57\" count=\"100\"/>");
		}
		rows.append("</fee>");
		rows.append("<stone id=\"" + MIGHT + "\" slotType=\"1\"><option id=\"1\"/><option id=\"2\"/></stone>"); // Before its options.
		rows.append(option(1, "Might", "pAtk", 10)).append(option(2, "Might", "pAtk", 20)).append(option(3, "Mind", "mAtk", 30)).append(option(4, "Soul", "maxHp", 40));
		rows.append("<stone id=\"" + MIND + "\" slotType=\"1\"><option id=\"3\"/></stone><stone id=\"" + SOUL + "\" slotType=\"2\"><option id=\"4\"/></stone>");
		rows.append("<weapons normal=\"1\" special=\"1\">" + SWORD + "</weapons><weapons normal=\"2\" special=\"1\">" + STAFF + "</weapons>");
		rows.append("<weapons normal=\"2\" free=\"true\">" + FREE + "-" + FREE + "</weapons>");
		return rows.toString();
	}

	/** Sends one request and returns the rune answers it produced, as hex without the frame length. */
	private static List<String> send(int opcode, byte[] body) throws Exception
	{
		client.clear();
		route(client, 0x10000 | opcode, body).run();
		verify(!client.closed && client.errors.isEmpty(), "session/codec failure " + client.errors);
		return answers();
	}

	private static List<String> answers()
	{
		return client.frames.stream().filter(f -> ((f[2] & 255) == 0xFE) && (f[4] == 1) && (((f[3] & 255) == 0x80) || ((f[3] & 255) == 0x81) || ((f[3] & 255) == 0xB4) || ((f[3] & 255) == 0xB5))).map(f -> HexFormat.of().formatHex(f, 2, f.length)).toList();
	}

	private static ByteBuffer little(int size)
	{
		return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
	}

	/** Each choice: type, position, rune object id, ability. */
	private static byte[] insert(Item weapon, int[]... choices)
	{
		final var b = little(5 + (choices.length * 10));
		b.putInt(weapon.getObjectId()).put((byte) choices.length);
		for (int[] choice : choices)
		{
			b.put((byte) choice[0]).put((byte) choice[1]).putInt(choice[2]).putInt(choice[3]);
		}
		return b.array();
	}

	private static byte[] extract(Item weapon, int type, int position)
	{
		return little(6).putInt(weapon.getObjectId()).put((byte) type).put((byte) position).array();
	}

	private static String result(int opcode, boolean success, int[] normal, int[] special)
	{
		final var b = little(64);
		b.put((byte) 0xFE).putShort((short) opcode).put((byte) (success ? 1 : 0));
		if ((normal != null))
		{
			for (int[] list : new int[][]
			{
				normal,
				special
			})
			{
				b.put((byte) list.length);
				for (int id : list)
				{
					b.putInt(id);
				}
			}
		}
		return HexFormat.of().formatHex(b.array(), 0, b.position());
	}

	private static int[] ids(int... ids)
	{
		return ids;
	}

	private static void put(Item weapon, int[] normal, int[] special, int[]... choices) throws Exception
	{
		final var answers = send(0x108, insert(weapon, choices));
		verify(answers.equals(List.of(result(0x181, true, normal, special))), "put answered " + answers);
	}

	private static String bag()
	{
		return player.getInventory().getItems().stream().map(i -> i.getObjectId() + "x" + i.getCount()).sorted().toList().toString();
	}

	/** A request that must change nothing: no item taken and the weapon's runes as before. */
	private static void refused(String why, Item weapon, int[]... choices) throws Exception
	{
		final String before = bag() + weapon.getRunes(false) + weapon.getRunes(true);
		final var answers = send(0x108, insert(weapon, choices));
		verify(answers.stream().noneMatch(a -> a.startsWith("fe810101")), why + " succeeded");
		verify(before.equals(bag() + weapon.getRunes(false) + weapon.getRunes(true)), why + " changed something");
	}

	private static double stat(Stat stat)
	{
		return player.getStat().calcStat(stat, 1000, null, null);
	}

	private static byte[] frame(ServerPacket packet, ProtocolProfile profile) throws Exception
	{
		final var recipient = InterludeWireFixtures.client();
		recipient.selectProtocolProfile(profile);
		return InterludeWireFixtures.wire(packet, recipient, false);
	}

	private static ItemList list(Item item) throws Exception
	{
		final ItemList packet = (ItemList) InterludeWireFixtures.allocate(ItemList.class);
		field(packet, "_items", List.of(item));
		return packet;
	}

	/** The Classic list with runes is the list without them, the mask bit set and the two counted lists after the block. */
	private static void block(byte[] plain, byte[] with, int row, int mask, int[] normal, int[] special)
	{
		final var tail = little(2 + (4 * (normal.length + special.length)));
		tail.put((byte) normal.length);
		for (int id : normal)
		{
			tail.putInt(id);
		}
		tail.put((byte) special.length);
		for (int id : special)
		{
			tail.putInt(id);
		}
		final byte[] expected = new byte[plain.length + tail.capacity()];
		final int end = plain.length - 2; // The inventory block count follows the item.
		System.arraycopy(plain, 0, expected, 0, end);
		System.arraycopy(tail.array(), 0, expected, end, tail.capacity());
		System.arraycopy(plain, end, expected, end + tail.capacity(), 2);
		expected[0] = (byte) expected.length;
		expected[row] = (byte) mask;
		verify(Arrays.equals(expected, with), "item block: " + HexFormat.of().formatHex(with) + " instead of " + HexFormat.of().formatHex(expected));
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
			org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_MULTISELL = new org.l2jmobius.gameserver.util.FloodProtectorSettings("MultiSell");
			org.l2jmobius.gameserver.config.PlayerConfig.ALT_WEIGHT_LIMIT = 1;
			final var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
			factory.setAccessible(true);
			player = (Player) factory.invoke(null);
			player.setName("Runer");
			player.getStatus().disableRegeneration();
			field(player, "_isOnline", true);
			client = new Recorder(player);
			ItemData.getInstance();
			org.l2jmobius.gameserver.managers.IdManager.getInstance();
			storage();
			weapon(SWORD);
			weapon(STAFF);
			weapon(FREE);
			weapon(PLAIN);
			template(new EtcItem(set(57, true)));
			template(new EtcItem(set(GEM, true)));
			template(new EtcItem(set(MIGHT, false)));
			template(new EtcItem(set(MIND, true)));
			template(new EtcItem(set(SOUL, false)));

			// Loading: nothing without files; one log line per bad row, the good ones stay.
			EnsoulData.getInstance().load(List.of());
			verify(EnsoulData.getInstance().getSlots(SWORD) == null, "stock has slots");
			verify(load(data()) == 0, "good data warned");
			for (String bad : new String[]
			{
				"<stone id=\"999999\" slotType=\"1\"><option id=\"1\"/></stone>",
				"<stone id=\"" + PLAIN + "\" slotType=\"3\"><option id=\"1\"/></stone>",
				"<stone id=\"" + PLAIN + "\" slotType=\"1\"><option id=\"99\"/></stone>",
				"<weapons normal=\"3\">" + PLAIN + "</weapons>",
				"<weapons normal=\"1\">999999</weapons>",
				"<option name=\"x\"/>",
				"<option id=\"9\" name=\"x\"><stats><add stat=\"nope\" val=\"1\"/></stats></option>",
				"<fee crystalType=\"C\"><insert slot=\"1\" itemId=\"" + GEM + "\" count=\"0\"/></fee>",
				"<fee crystalType=\"C\"><insert slot=\"4\" itemId=\"" + GEM + "\" count=\"1\"/></fee>",
				"<fee crystalType=\"Z\"/>"
			})
			{
				verify(load(data() + bad) == 1, "bad row not reported once: " + bad);
				verify((EnsoulData.getInstance().getStone(PLAIN) == null) && (EnsoulData.getInstance().getSlots(PLAIN) == null), "a bad row was loaded: " + bad);
				verify(EnsoulData.getInstance().getSlots(SWORD) != null, "a bad row dropped the good ones: " + bad);
			}
			load(data());
			verify(EnsoulData.getInstance().getFee(CrystalType.D, EnsoulData.FeeType.REMOVE, 2).size() == 2, "remove fee lines");

			// Show windows: exact bytes; an Archive client gets one chat line and no window.
			client.clear();
			P110EnsoulPackets.open(player);
			P110EnsoulPackets.openExtraction(player);
			verify(answers().equals(List.of("fe8001", "feb401")), "show " + answers());
			client.clear();
			field(client, "_protocolProfile", ProtocolProfile.INTERLUDE_746);
			P110EnsoulPackets.open(player);
			verify((client.packets.size() == 1) && (client.packets.get(0) instanceof SystemMessage || client.packets.get(0) instanceof CreatureSay), "Archive open " + client.packets);
			field(client, "_protocolProfile", ProtocolProfile.CLASSIC_110);

			final Item sword = add(SWORD, 1);
			final Item gems = add(GEM, 1000);
			final Item adena = add(57, 1000);
			field(player.getInventory(), "_adena", adena);
			final Item might = add(MIGHT, 1);
			final Item mind = add(MIND, 5);
			final Item soul = add(SOUL, 1);
			final double pAtk = stat(Stat.POWER_ATTACK);
			final double mAtk = stat(Stat.MAGIC_ATTACK);
			final double hp = stat(Stat.MAX_HP);

			// Refusals take nothing.
			refused("special rune in a normal slot", sword, new int[] { 1, 1, soul.getObjectId(), 4 });
			refused("normal rune in the special slot", sword, new int[] { 2, 1, might.getObjectId(), 1 });
			refused("second slot of a one-slot weapon", sword, new int[] { 1, 2, might.getObjectId(), 1 });
			refused("ability of another rune", sword, new int[] { 1, 1, might.getObjectId(), 3 });
			refused("good and bad together", sword, new int[] { 1, 1, might.getObjectId(), 1 }, new int[] { 2, 1, soul.getObjectId(), 9 });
			refused("same rune twice", add(STAFF, 1), new int[] { 1, 1, might.getObjectId(), 1 }, new int[] { 1, 2, might.getObjectId(), 2 });
			refused("no rune", sword, new int[] { 1, 1, 424242, 1 });
			refused("plain weapon", add(PLAIN, 1), new int[] { 1, 1, might.getObjectId(), 1 });
			gems.setCount(39);
			refused("fee for both runes short, rune kept", sword, new int[] { 1, 1, might.getObjectId(), 1 }, new int[] { 2, 1, soul.getObjectId(), 4 });
			gems.setCount(1000);
			player.setPrivateStoreType(PrivateStoreType.SELL);
			refused("in a store", sword, new int[] { 1, 1, might.getObjectId(), 1 });
			player.setPrivateStoreType(PrivateStoreType.NONE);
			player.setActiveEnchantItemId(sword.getObjectId());
			refused("while enchanting", sword, new int[] { 1, 1, might.getObjectId(), 1 });
			player.setActiveEnchantItemId(Player.ID_NONE);
			load(data().replace("<insert slot=\"1\" itemId=\"" + GEM + "\" count=\"10\"/>", ""));
			refused("missing fee", sword, new int[] { 1, 1, might.getObjectId(), 1 });
			load(data());

			// One rune in the bag: paid, saved, no stats yet.
			put(sword, ids(1), ids(), new int[] { 1, 1, might.getObjectId(), 1 });
			verify((held(GEM) == 990) && (held(MIGHT) == 0), "insert fee and rune");
			verify("1,0,0".equals(ROWS.get(sword.getObjectId())), "saved " + ROWS);
			verify(stat(Stat.POWER_ATTACK) == pAtk, "bag weapon gives stats");

			// Worn: applied once; the special slot adds a second ability; a replace swaps while worn.
			player.getInventory().equipItem(sword);
			verify(sword.isEquipped() && (stat(Stat.POWER_ATTACK) == (pAtk + 10)), "equip");
			sword.applyRunes(player);
			player.getInventory().reloadEquippedItems();
			verify(stat(Stat.POWER_ATTACK) == (pAtk + 10), "applied twice");
			put(sword, ids(1), ids(4), new int[] { 2, 1, soul.getObjectId(), 4 });
			verify((held(GEM) == 960) && (stat(Stat.MAX_HP) == (hp + 40)) && (stat(Stat.POWER_ATTACK) == (pAtk + 10)), "special slot");
			put(sword, ids(3), ids(4), new int[] { 1, 1, mind.getObjectId(), 3 });
			verify((held(GEM) == 959) && (held(MIND) == 4), "replace fee");
			verify((stat(Stat.POWER_ATTACK) == pAtk) && (stat(Stat.MAGIC_ATTACK) == (mAtk + 30)) && (stat(Stat.MAX_HP) == (hp + 40)), "replace while worn");
			player.getInventory().unEquipItemInSlot(sword.getLocationSlot());
			verify(!sword.isEquipped() && (stat(Stat.MAGIC_ATTACK) == mAtk) && (stat(Stat.MAX_HP) == hp), "unequip");

			// Restore: the string, then a new instance of the same object id.
			verify("3,0,4".equals(ROWS.get(sword.getObjectId())), "saved " + ROWS);
			verify(Arrays.equals(Item.decodeRunes(Item.encodeRunes(new int[] { 7, 0, 9 })), new int[] { 7, 0, 9 }), "round trip");
			verify(Arrays.equals(Item.decodeRunes("x,1,2"), new int[3]) && Arrays.equals(Item.decodeRunes(null), new int[3]), "bad value");
			final Item restored = stored(sword.getObjectId(), SWORD);
			verify(restored.getRunes(false).equals(List.of(3)) && restored.getRunes(true).equals(List.of(4)), "restored");
			ROWS.put(777001, "99,0,4");
			final Item unknown = stored(777001, SWORD);
			verify(unknown.getRunes(false).isEmpty() && unknown.getRunes(true).equals(List.of(4)) && (unknown.getRuneId(0) == 99), "unknown ability");
			unknown.setRune(2, 0);
			verify("99,0,0".equals(ROWS.get(777001)), "unknown ability was deleted");

			// Dropped and picked up again: the rows go and come back.
			final Item dropped = stored(sword.getObjectId(), SWORD);
			field(dropped, "_existsInDb", true);
			field(dropped, "_loc", ItemLocation.VOID);
			dropped.updateDatabase(true);
			verify(!ROWS.containsKey(sword.getObjectId()), "row kept after removal");
			field(dropped, "_loc", ItemLocation.INVENTORY);
			field(dropped, "_ownerId", player.getObjectId());
			dropped.updateDatabase(true);
			verify("3,0,4".equals(ROWS.get(sword.getObjectId())), "row not written back " + ROWS);

			// Two normal slots: two abilities, the same one twice refused, positions count the filled ones.
			final Item staff = add(STAFF, 1);
			final Item first = add(MIGHT, 1);
			final Item second = add(MIGHT, 1);
			refused("same ability at two levels", staff, new int[] { 1, 1, first.getObjectId(), 1 }, new int[] { 1, 2, second.getObjectId(), 2 });
			put(staff, ids(2, 3), ids(), new int[] { 1, 2, mind.getObjectId(), 3 }, new int[] { 1, 1, first.getObjectId(), 2 });
			verify((held(GEM) == 929) && (held(MIND) == 3), "two inserts");
			refused("same ability on the other slot", staff, new int[] { 1, 2, second.getObjectId(), 1 });
			player.getInventory().equipItem(staff);
			verify((stat(Stat.POWER_ATTACK) == (pAtk + 20)) && (stat(Stat.MAGIC_ATTACK) == (mAtk + 30)), "two abilities");

			// Take out: fee by slot, both fee items, the rune back, stats gone; no room takes nothing.
			org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 1;
			org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_DWARF = 1;
			String before = bag();
			verify(send(0x128, extract(staff, 1, 1)).equals(List.of(result(0x1B5, false, null, null))) && before.equals(bag()), "full bag");
			org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 100;
			org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_DWARF = 100;
			adena.setCount(99);
			before = bag();
			verify(send(0x128, extract(staff, 1, 1)).equals(List.of(result(0x1B5, false, null, null))) && before.equals(bag()), "short second fee");
			adena.setCount(1000);
			verify(send(0x128, extract(staff, 1, 3)).equals(List.of(result(0x1B5, false, null, null))), "no such position");
			var answers = send(0x128, extract(staff, 1, 1));
			verify(answers.equals(List.of(result(0x1B5, true, ids(3), ids()))), "take out " + answers);
			verify((held(GEM) == 927) && (held(57) == 900) && (held(MIGHT) == 2), "removal fee and rune " + bag());
			verify((stat(Stat.POWER_ATTACK) == pAtk) && (stat(Stat.MAGIC_ATTACK) == (mAtk + 30)), "stats after take out");
			verify((staff.getRuneId(0) == 3) && (staff.getRuneId(1) == 0), "second rune moves up");
			answers = send(0x128, extract(staff, 1, 1)); // The remaining one is now the first.
			verify(answers.equals(List.of(result(0x1B5, true, ids(), ids()))) && (held(MIND) == 4) && (stat(Stat.MAGIC_ATTACK) == mAtk), "take out second " + answers);
			verify(!ROWS.containsKey(staff.getObjectId()), "empty row kept");
			player.getInventory().unEquipItemInSlot(staff.getLocationSlot());

			// A free weapon pays nothing either way.
			final Item free = add(FREE, 1);
			final int gemsBefore = held(GEM);
			put(free, ids(3), ids(), new int[] { 1, 1, mind.getObjectId(), 3 });
			verify(send(0x128, extract(free, 1, 1)).equals(List.of(result(0x1B5, true, ids(), ids()))) && (held(GEM) == gemsBefore) && (held(MIND) == 4), "free weapon");

			// A bot never gets an ability: a cold body (no client) wearing a runed weapon.
			final Player body = Player.createDetached(player.getTemplate());
			final Item carried = stored(sword.getObjectId(), SWORD);
			verify(body.isBot() && !player.isBot(), "who is a bot");
			carried.applyRunes(body);
			verify(P110Fields.value(carried, "_runes") == null, "a bot read the runes");
			
			// A fresh item never asks; a stored one asks once.
			final int asked = queries;
			final Item fresh = new Item(sword.getObjectId(), ItemData.getInstance().getTemplate(SWORD));
			verify(fresh.getRunes(false).isEmpty() && (queries == asked), "a fresh weapon read the database");
			final Item once = stored(sword.getObjectId(), SWORD);
			final int before1 = queries;
			verify(once.getRunes(false).equals(List.of(3)) && once.getRunes(true).equals(List.of(4)) && (queries == (before1 + 1)), "stored weapon reads " + (queries - before1));

			// Groups: same group refused whatever the names; without a group on either side the name decides.
			final String grouped = data().replace("name=\"Might\"", "name=\"Might\" group=\"5\"").replace("name=\"Mind\"", "name=\"Mind\" group=\"5\"");
			verify(load(grouped) == 0, "group attribute warned");
			final Item pair = add(STAFF, 1);
			final Item strong = add(MIGHT, 1);
			refused("two abilities of one group", pair, new int[] { 1, 1, strong.getObjectId(), 1 }, new int[] { 1, 2, mind.getObjectId(), 3 });
			load(data());

			// A weapons row with unknown ids keeps the others, one line.
			verify(load(data() + "<weapons normal=\"1\">999990 " + PLAIN + " 999991-999999</weapons>") == 1, "unknown ids not reported once");
			verify(EnsoulData.getInstance().getSlots(PLAIN) != null, "known id of a mixed row lost");
			load(data());

			exchange(mind);
			healPower();

			// Item blocks: exact bytes with and without runes; Archive bytes do not change.
			final Item shown = add(SWORD, 1);
			final byte[] plain = frame(list(shown), ProtocolProfile.CLASSIC_110);
			final byte[] archive = frame(list(shown), ProtocolProfile.INTERLUDE_746);
			shown.setRune(0, 1);
			shown.setRune(2, 4);
			block(plain, frame(list(shown), ProtocolProfile.CLASSIC_110), 7, 0x80, ids(1), ids(4));
			verify(Arrays.equals(archive, frame(list(shown), ProtocolProfile.INTERLUDE_746)), "Archive list changed");
			final var augment = (org.l2jmobius.gameserver.model.options.Augmentation) InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.options.Augmentation.class);
			field(augment, "_effectsId", 1);
			shown.setAugmentationUnsaved(augment);
			final byte[] both = frame(list(shown), ProtocolProfile.CLASSIC_110);
			verify(((both[7] & 255) == 0x81) && (both.length == (plain.length + 8 + 10)), "augmented with runes");
			shown.setAugmentationUnsaved(null);
			final var update = new InventoryUpdate();
			update.addModifiedItem(shown);
			verify(frame(update, ProtocolProfile.CLASSIC_110).length == ((plain.length - 2) + 10), "update block");
			final var trade = new TradeItem(new TradeItem(shown, 1, 5), 1, 5);
			verify(new org.l2jmobius.gameserver.model.item.holders.ItemInfo(trade).getRunes(false).equals(List.of(1)), "trade and store rows");
			verify(new WarehouseItem(shown).getRunes(true).equals(List.of(4)), "warehouse rows");

			// The client echoes runes back in buy-store rows: accepted and dropped.
			final var buy = little(4 + 54 + 8);
			buy.putInt(1).putInt(SWORD).putShort((short) 0).putShort((short) 0).putLong(1).putLong(5).putInt(0).putInt(0).putShort((short) -2);
			for (int i = 0; i < 7; i++)
			{
				buy.putShort((short) 0);
			}
			buy.putInt(0).put((byte) 1).putInt(1).put((byte) 1).putInt(4);
			verify(P110StoreInput.normalize(0x9A, buy.array()).length == 20, "buy list row with runes");
			final var sell = little(8 + 42 + 8);
			sell.putInt(5).putInt(1).putInt(6).putInt(SWORD).putShort((short) 0).putShort((short) 0).putLong(1).putLong(5).putInt(0).putInt(0).putInt(0).put((byte) 1).putInt(1).put((byte) 1).putInt(4);
			verify(P110TransactionInput.normalize(0x9F, sell.array()).length == 28, "sell row with runes");

			System.out.println("PASS Classic runes: " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
	}
}
