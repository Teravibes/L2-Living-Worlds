package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.ClassicLook;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.network.holders.CharacterInfoHolder;
import org.l2jmobius.gameserver.network.serverpackets.CharSelected;
import org.l2jmobius.gameserver.network.serverpackets.CharSelectionInfo;
import org.l2jmobius.gameserver.network.serverpackets.NewCharacterSuccess;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;

/** Character lobby layouts from the protocol 110 donor. */
final class P110LobbyPackets
{
	private static final Logger LOGGER = Logger.getLogger(P110LobbyPackets.class.getName());

	private static final int[] ITEM_ORDER =
	{
		Inventory.PAPERDOLL_UNDER, Inventory.PAPERDOLL_REAR, Inventory.PAPERDOLL_LEAR, Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_RFINGER, Inventory.PAPERDOLL_LFINGER, Inventory.PAPERDOLL_HEAD, Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_LHAND, Inventory.PAPERDOLL_GLOVES, Inventory.PAPERDOLL_CHEST, Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_FEET, Inventory.PAPERDOLL_CLOAK, Inventory.PAPERDOLL_RHAND, Inventory.PAPERDOLL_HAIR,
		Inventory.PAPERDOLL_HAIR2
	};

	private static final int[] ARMOR_ORDER =
	{
		Inventory.PAPERDOLL_CHEST, Inventory.PAPERDOLL_LEGS, Inventory.PAPERDOLL_HEAD, Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET
	};

	private P110LobbyPackets()
	{
	}

	static void selection(CharSelectionInfo packet, WritableBuffer buffer) throws Exception
	{
		final List<CharacterInfoHolder> characters = packet.getCharInfo();
		final String account = (String) value(packet, "_loginName");
		final int session = intValue(packet, "_sessionId");
		final int maxCharacters = ServerConfig.MAX_CHARACTERS_NUMBER_PER_ACCOUNT;
		buffer.writeByte(0x09);
		buffer.writeInt(characters.size());
		buffer.writeInt(maxCharacters);
		buffer.writeByte(characters.size() >= maxCharacters);
		buffer.writeByte(1);
		buffer.writeInt(2);
		buffer.writeByte(0);

		int active = intValue(packet, "_activeId");
		if (active == -1)
		{
			long lastAccess = 0;
			for (int index = 0; index < characters.size(); index++)
			{
				final long access = characters.get(index).getLastAccess();
				if (access > lastAccess)
				{
					active = index;
					lastAccess = access;
				}
			}
		}

		final Map<Integer, StatSet> looks = loadLooks(characters);
		for (int index = 0; index < characters.size(); index++)
		{
			final CharacterInfoHolder character = characters.get(index);
			writeSelectionRow(buffer, character, looks.get(character.getObjectId()), account, session, index == active);
		}
	}

	/** The Classic look variables of the listed (not loaded) characters, in one query. */
	private static Map<Integer, StatSet> loadLooks(List<CharacterInfoHolder> characters)
	{
		final Map<Integer, StatSet> looks = new HashMap<>();
		if (characters.isEmpty())
		{
			return looks;
		}

		final String query = "SELECT charId, var, val FROM character_variables WHERE var IN (?, ?, ?) AND charId IN (" + String.join(",", Collections.nCopies(characters.size(), "?")) + ")";
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement(query))
		{
			statement.setString(1, ClassicLook.HAIR);
			statement.setString(2, ClassicLook.COLOR);
			statement.setString(3, ClassicLook.FACE);
			for (int i = 0; i < characters.size(); i++)
			{
				statement.setInt(4 + i, characters.get(i).getObjectId());
			}

			try (ResultSet rows = statement.executeQuery())
			{
				while (rows.next())
				{
					looks.computeIfAbsent(rows.getInt("charId"), id -> new StatSet()).set(rows.getString("var"), rows.getString("val"));
				}
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Could not read Classic character looks.", e);
		}

		return looks;
	}

	private static void writeSelectionRow(WritableBuffer buffer, CharacterInfoHolder character, StatSet look, String account, int session, boolean active)
	{
		buffer.writeString(character.getName());
		buffer.writeInt(character.getObjectId());
		buffer.writeString(account);
		buffer.writeInt(session);
		buffer.writeInt(0); // The donor reserves the clan field.
		buffer.writeInt(0);
		buffer.writeInt(character.getSex());
		buffer.writeInt(character.getRace());
		buffer.writeInt(P110CharacterAppearance.visualBaseClass(character.getBaseClassId()));
		buffer.writeInt(1);
		buffer.writeInt(character.getX());
		buffer.writeInt(character.getY());
		buffer.writeInt(character.getZ());
		buffer.writeDouble(character.getCurrentHp());
		buffer.writeDouble(character.getCurrentMp());
		buffer.writeLong(character.getSp());
		buffer.writeLong(character.getExp());
		buffer.writeDouble(experienceProgress(character));
		buffer.writeInt(character.getLevel());
		buffer.writeInt(-character.getKarma());
		buffer.writeInt(character.getPkKills());
		buffer.writeInt(character.getPvPKills());
		buffer.writeBytes(new byte[9 * Integer.BYTES]);

		for (int slot : ITEM_ORDER)
		{
			buffer.writeInt(character.getPaperdollItemId(slot));
		}
		buffer.writeBytes(new byte[(33 - ITEM_ORDER.length) * Integer.BYTES]); // Bracelets, charms, belt and brooch.
		buffer.writeBytes(new byte[9 * Integer.BYTES]); // CT0 has no item visual overrides.
		for (int slot : ARMOR_ORDER)
		{
			buffer.writeShort(character.getPaperdollEnchantEffect(slot));
		}
		buffer.writeInt(ClassicLook.hair(look, character.getHairStyle()));
		buffer.writeInt(ClassicLook.color(look, character.getHairColor()));
		buffer.writeInt(ClassicLook.face(look, character.getFace()));
		buffer.writeDouble(character.getMaxHp());
		buffer.writeDouble(character.getMaxMp());
		final long deletion = character.getDeleteTimer();
		buffer.writeInt(deletion > 0 ? (int) Math.max(0, (deletion - System.currentTimeMillis()) / 1000) : 0);
		buffer.writeInt(character.getClassId());
		buffer.writeInt(active);
		buffer.writeByte(Math.min(character.getEnchantEffect(), 127));
		buffer.writeBytes(new byte[2 * Integer.BYTES]); // CT0 packed augment identifiers differ from the P110 options.
		buffer.writeBytes(new byte[5 * Integer.BYTES + 2 * Double.BYTES]); // Transformation and pet preview.
		buffer.writeInt(character.getVitalityPoints());
		buffer.writeInt(100);
		buffer.writeInt(0);
		buffer.writeInt(character.getAccessLevel() >= 0);
		buffer.writeByte(0); // Noblesse is absent from the native selection snapshot.
		buffer.writeByte(0); // Hero glow is absent from the native selection snapshot.
		buffer.writeByte(1); // Display equipped hair accessories.
	}

	private static double experienceProgress(CharacterInfoHolder character)
	{
		final ExperienceData experience = ExperienceData.getInstance();
		final long current = experience.getExpForLevel(character.getLevel());
		final long next = experience.getExpForLevel(character.getLevel() + 1);
		return next > current ? Math.clamp((float) (character.getExp() - current) / (next - current), 0, 1) : 0;
	}

	static void selected(CharSelected packet, WritableBuffer buffer) throws Exception
	{
		final Player player = (Player) value(packet, "_player");
		buffer.writeByte(0x0B);
		buffer.writeString(player.getName());
		buffer.writeInt(player.getObjectId());
		buffer.writeString(player.getTitle());
		buffer.writeInt(intValue(packet, "_sessionId"));
		buffer.writeInt(player.getClanId());
		buffer.writeInt(0);
		buffer.writeInt(player.getAppearance().isFemale());
		buffer.writeInt(player.getRace().ordinal());
		buffer.writeInt(player.getPlayerClass().getId());
		buffer.writeInt(1);
		buffer.writeInt(player.getX());
		buffer.writeInt(player.getY());
		buffer.writeInt(player.getZ());
		buffer.writeDouble(player.getCurrentHp());
		buffer.writeDouble(player.getCurrentMp());
		buffer.writeLong(player.getSp());
		buffer.writeLong(player.getExp());
		buffer.writeInt(player.getLevel());
		buffer.writeInt(-player.getKarma());
		buffer.writeInt(player.getPkKills());
		buffer.writeInt(GameTimeTaskManager.getInstance().getGameTime() % (24 * 60));
		buffer.writeInt(0);
		buffer.writeInt(player.getPlayerClass().getId());
		buffer.writeBytes(new byte[16 + 9 * Integer.BYTES + 28 + Integer.BYTES]);
	}

	@SuppressWarnings("unchecked")
	static void newCharacter(NewCharacterSuccess packet, WritableBuffer buffer) throws Exception
	{
		final List<PlayerTemplate> templates = ((List<PlayerTemplate>) value(packet, "_chars")).stream().filter(template -> template != null).toList();
		buffer.writeByte(0x0D);
		buffer.writeInt(templates.size());
		for (PlayerTemplate template : templates)
		{
			buffer.writeInt(template.getRace().ordinal());
			buffer.writeInt(template.getPlayerClass().getId());
			for (int stat : new int[]
			{
				template.getBaseSTR(), template.getBaseDEX(), template.getBaseCON(), template.getBaseINT(),
				template.getBaseWIT(), template.getBaseMEN()
			})
			{
				buffer.writeInt(99);
				buffer.writeInt(stat);
				buffer.writeInt(1);
			}
		}
	}
}
