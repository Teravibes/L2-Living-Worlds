package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.EnchantSkillTreeData;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Folk;
import org.l2jmobius.gameserver.model.skill.holders.EnchantSkillLearn;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestExEnchantSkill;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.ExEnchantSkillInfo;
import org.l2jmobius.gameserver.network.serverpackets.ExEnchantSkillList;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;

/**
 * Classic skill enchanting (level 76+) around the native Interlude enchant system.
 * Native skill levels 101-130 / 141-170 / 201-230 are route 1 / 2 / 3 enchants +1..+30 of a base level;
 * Classic carries them as (base level, sub level = route * 1000 + enchant). Only the NORMAL enchant type exists natively.
 */
public final class P110SkillEnchantPackets
{
	private static final int[] ROUTE_START = {101, 141, 201};
	private static final int MAX_ENCHANT = 30;
	private static final int SKILL_BOOK = 6622;

	private P110SkillEnchantPackets()
	{
	}

	/** Native level of the skill after a route-and-enchant sub level, or -1 when the sub level is not a native step. */
	public static int nativeLevel(int sub)
	{
		final int route = sub / 1000;
		final int enchant = sub % 1000;
		return ((route < 1) || (route > ROUTE_START.length) || (enchant < 1) || (enchant > MAX_ENCHANT)) ? -1 : (ROUTE_START[route - 1] + enchant - 1);
	}

	/** Classic sub level of a native skill level: 0 below the enchant range. */
	public static int subLevel(int level)
	{
		if (level <= 100) return 0;
		for (int i = 0; i < ROUTE_START.length; i++)
			if ((level >= ROUTE_START[i]) && (level < (ROUTE_START[i] + MAX_ENCHANT))) return ((i + 1) * 1000) + (level - ROUTE_START[i] + 1);
		throw new IllegalArgumentException("Native skill level has no Classic enchant sub level: " + level);
	}

	private static int route(int level)
	{
		return subLevel(level) / 1000;
	}

	private static EnchantSkillLearn learn(Player player, int id, int level)
	{
		for (EnchantSkillLearn learn : EnchantSkillTreeData.getInstance().getAvailableEnchantSkills(player))
			if ((learn.getId() == id) && (learn.getLevel() == level)) return learn;
		return null;
	}

	/**
	 * Skills the player can take a native enchant step of right now (3rd class, level 76, next step in the tree).
	 * The Classic client opens skill enchanting from its own skill window (Alt+K), and only for skills that SkillList
	 * marks with CanEnchant, like Mobius Classic 2.5 Zaken. It ignores ExEnchantSkillList.
	 */
	public static Set<Integer> enchantableSkills(Player player)
	{
		if ((player == null) || (player.getPlayerClass().level() < 3)) return Set.of();
		final Set<Integer> ids = new HashSet<>();
		for (EnchantSkillLearn learn : EnchantSkillTreeData.getInstance().getAvailableEnchantSkills(player))
			ids.add(learn.getId());
		return ids;
	}

	/**
	 * The trainer's "Enchant skill" link for a Classic player: the client cannot show the Interlude list, so the trainer says
	 * where the Classic enchant window is, and the skill list is sent again so the enchant buttons are current.
	 */
	public static void showTrainerHint(Npc trainer, Player player)
	{
		final NpcHtmlMessage html = new NpcHtmlMessage(trainer.getObjectId());
		html.setHtml("<html><body>" + trainer.getName() + ":<br>Open your skill window (Alt+K) and press the enchant button on the skill you want to enchant.<br>Stay close to me while you do it, I am the one who teaches you.</body></html>");
		player.sendPacket(html);
		player.sendSkillList();
	}

	private static void opcode(WritableBuffer buffer, int opcode)
	{
		buffer.writeByte(0xFE);
		buffer.writeShort(opcode);
	}

	// ---- outgoing: pure Classic layouts (Zaken ExEnchantSkillList / Info / InfoDetail / Result) ----

	/** rows are {skillId, level, subLevel}. Type 0 is the normal enchant. */
	public static void writeList(WritableBuffer buffer, List<int[]> rows)
	{
		opcode(buffer, 0x29);
		buffer.writeInt(0);
		buffer.writeInt(rows.size());
		for (int[] row : rows)
		{
			buffer.writeInt(row[0]);
			buffer.writeShort(row[1]);
			buffer.writeShort(row[2]);
		}
	}

	/** routes are route numbers (1..3) still enchantable natively from the current state. */
	public static void writeInfo(WritableBuffer buffer, int id, int level, int sub, List<Integer> routes)
	{
		opcode(buffer, 0x2A);
		buffer.writeInt(id);
		buffer.writeShort(level);
		buffer.writeShort(sub);
		buffer.writeInt((sub % 1000) != MAX_ENCHANT);
		buffer.writeInt(sub > 1000);
		buffer.writeInt(routes.size());
		for (int routeNumber : routes)
		{
			final int route = routeNumber * 1000;
			final int step = sub > 0 ? ((route + (sub % 1000)) - 1) : route;
			buffer.writeShort(level);
			buffer.writeShort((sub / 1000) != routeNumber ? step : Math.min(step + 1, route + (MAX_ENCHANT - 1)));
		}
	}

	/** items are {itemId, count}. */
	public static void writeDetail(WritableBuffer buffer, int id, int level, int sub, long sp, int chance, List<int[]> items)
	{
		opcode(buffer, 0x5F);
		buffer.writeInt(0);
		buffer.writeInt(id);
		buffer.writeShort(level);
		buffer.writeShort(sub);
		buffer.writeLong(sp);
		buffer.writeInt(chance);
		buffer.writeInt(items.size());
		for (int[] item : items)
		{
			buffer.writeInt(item[0]);
			buffer.writeInt(item[1]);
		}
	}

	public static void writeResult(WritableBuffer buffer, boolean enchanted)
	{
		opcode(buffer, 0xA8);
		buffer.writeInt(enchanted);
	}

	private static final class Direct extends P110ServerPacket
	{
		private final Consumer<WritableBuffer> _writer;

		private Direct(Consumer<WritableBuffer> writer)
		{
			_writer = writer;
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			_writer.accept(buffer);
		}
	}

	// ---- outgoing: native packets ----

	/** Native list rows are the next enchant step per skill; Classic lists the skill as the player has it now. */
	public static void list(ExEnchantSkillList packet, GameClient client, WritableBuffer buffer)
	{
		final Player player = client.getPlayer();
		final List<int[]> rows = new ArrayList<>();
		if (player != null)
		{
			final Set<Long> seen = new LinkedHashSet<>();
			for (Object row : (List<?>) value(packet, "_skills"))
			{
				final EnchantSkillLearn learn = learn(player, intValue(row, "id"), intValue(row, "nextLevel"));
				if (learn == null) continue;
				final int sub = subLevel(learn.getMinSkillLevel());
				if (seen.add(((long) learn.getId() << 32) | sub)) rows.add(new int[] {learn.getId(), learn.getBaseLevel(), sub});
			}
		}
		writeList(buffer, rows);
	}

	/** Native info is for one target step; Classic info describes the current state and the routes from it. */
	public static void info(ExEnchantSkillInfo packet, GameClient client, WritableBuffer buffer)
	{
		final int id = intValue(packet, "_id");
		final int target = intValue(packet, "_level");
		final Player player = client.getPlayer();
		final EnchantSkillLearn learn = player == null ? null : learn(player, id, target);
		if (learn == null) throw new IllegalArgumentException("Enchant info for a step the player cannot take");
		writeInfo(buffer, id, learn.getBaseLevel(), subLevel(learn.getMinSkillLevel()), List.of(route(target)));
	}

	// ---- incoming ----

	/** Checks widths of the three Classic requests; the enchant request becomes {status, classicLevel, skillId, nativeLevel}. */
	public static byte[] normalize(int opcode, byte[] body)
	{
		if (opcode == 0x0E)
		{
			if (body.length != 8) throw new IllegalArgumentException("Invalid Classic enchant info request size");
			return body;
		}
		if ((opcode != 0x0F) && (opcode != 0x43)) return body;
		if (body.length != 12) throw new IllegalArgumentException("Invalid Classic enchant request size");
		if (opcode == 0x43) return body;
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int type = input.getInt();
		final int id = input.getInt();
		final int level = input.getShort();
		final int sub = input.getShort();
		if ((type < 0) || (type > 15) || (id <= 0) || (level <= 0)) throw new IllegalArgumentException("Invalid Classic enchant fields");
		// shortcut: only type 0 (normal enchant) exists natively; safe/untrain/change types are answered with ActionFailed.
		final int target = nativeLevel(sub);
		if ((type == 0) && (target < 0)) throw new IllegalArgumentException("Invalid Classic enchant sub level");
		return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(type == 0 ? 0 : 1).putInt(level).putInt(id).putInt(type == 0 ? target : 0).array();
	}

	public static ClientPacket infoRequest()
	{
		return new InfoRequest();
	}

	public static ClientPacket detailRequest()
	{
		return new DetailRequest();
	}

	public static ClientPacket enchantRequest()
	{
		return new Enchant();
	}

	/** Same checks as native RequestExEnchantSkillInfo: level 76, the NPC the player talks to teaches the class. */
	private static boolean trainerOk(Player player)
	{
		if (player.getLevel() < 76) return false;
		final Npc trainer = player.getLastFolkNPC();
		return (trainer instanceof Folk) && (player.isInsideRadius2D(trainer, Npc.INTERACTION_DISTANCE) || player.isGM()) && trainer.getTemplate().canTeach(player.getPlayerClass());
	}

	private static void failed(Player player)
	{
		player.sendPacket(ActionFailed.STATIC_PACKET);
	}

	private static List<int[]> items(int target)
	{
		// Native: the book is only needed for the first step of a route.
		return (PlayerConfig.ES_SP_BOOK_NEEDED && ((target == 101) || (target == 141))) ? List.<int[]> of(new int[] {SKILL_BOOK, 1}) : List.of();
	}

	/** Sends the current-state info for a skill that can still be enchanted; false when it cannot. */
	private static boolean sendInfo(Player player, int id, int level, int sub)
	{
		final int current = player.getSkillLevel(id);
		if (sub == 0 ? (current != level) : (nativeLevel(sub) != current)) return false;
		final List<Integer> routes = new ArrayList<>();
		for (EnchantSkillLearn learn : EnchantSkillTreeData.getInstance().getAvailableEnchantSkills(player))
			if ((learn.getId() == id) && (learn.getBaseLevel() == level) && (learn.getMinSkillLevel() == current) && !routes.contains(route(learn.getLevel()))) routes.add(route(learn.getLevel()));
		if (routes.isEmpty()) return false;
		player.sendPacket(new Direct(buffer -> writeInfo(buffer, id, level, sub, routes)));
		return true;
	}

	private static final class InfoRequest extends ClientPacket
	{
		private int _id;
		private int _level;
		private int _sub;

		@Override
		protected void readImpl()
		{
			_id = readInt();
			_level = readShort();
			_sub = readShort();
		}

		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null) return;
			if ((_id <= 0) || (_level <= 0) || (_sub < 0) || ((_sub > 0) && (nativeLevel(_sub) < 0)) || !trainerOk(player) || !sendInfo(player, _id, _level, _sub)) failed(player);
		}
	}

	private static final class DetailRequest extends ClientPacket
	{
		private int _type;
		private int _id;
		private int _level;
		private int _sub;

		@Override
		protected void readImpl()
		{
			_type = readInt();
			_id = readInt();
			_level = readShort();
			_sub = readShort();
		}

		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null) return;
			final int target = nativeLevel(_sub);
			final EnchantSkillLearn learn = ((_type != 0) || (_id <= 0) || (target < 0) || !trainerOk(player)) ? null : learn(player, _id, target);
			if ((learn == null) || (learn.getBaseLevel() != _level))
			{
				failed(player);
				return;
			}
			// Experience cost has no Classic field: it is still charged natively.
			final int id = _id;
			final int level = _level;
			final int sub = _sub;
			final long sp = learn.getSpCost();
			final int chance = learn.getRate(player);
			final List<int[]> items = items(target);
			player.sendPacket(new Direct(buffer -> writeDetail(buffer, id, level, sub, sp, chance, items)));
		}
	}

	/** Native RequestExEnchantSkill with Classic framing: unsupported types fail cleanly, the result packet is added. */
	private static final class Enchant extends RequestExEnchantSkill
	{
		private int _status;
		private int _level;

		@Override
		protected void readImpl()
		{
			_status = readInt();
			_level = readInt();
			super.readImpl();
		}

		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null) return;
			final int id = intValue(this, "_skillId");
			final int target = intValue(this, "_skillLevel");
			if (_status != 0)
			{
				failed(player);
				return;
			}
			final EnchantSkillLearn learn = learn(player, id, target);
			if ((learn == null) || (learn.getBaseLevel() != _level))
			{
				// Native would punish an unavailable step as an illegal action; Classic client state can lag, so only refuse.
				failed(player);
				return;
			}
			final int before = player.getSkillLevel(id);
			final long spBefore = player.getSp();
			super.runImpl();
			final int after = player.getSkillLevel(id);
			// Native has no result packet. A failure that costs nothing and leaves the level unchanged cannot be told from a refusal.
			if (after > before) player.sendPacket(new Direct(buffer -> writeResult(buffer, true)));
			else if ((after < before) || (PlayerConfig.ES_KEEP_LEVEL_ON_FAIL && (player.getSp() < spBefore))) player.sendPacket(new Direct(buffer -> writeResult(buffer, false)));
			final int sub = subLevel(after);
			final int base = learn.getBaseLevel();
			sendInfo(player, id, base, sub);
		}
	}

}
