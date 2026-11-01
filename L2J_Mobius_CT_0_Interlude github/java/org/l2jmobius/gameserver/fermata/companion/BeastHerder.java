package org.l2jmobius.gameserver.fermata.companion;

import java.util.List;
import java.util.StringTokenizer;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;

/**
 * Beast Herder Tunatun (31537) treats Wounded companions for {@code WoundedTreatAdenaPerLevel} x level adena each. His Beast Farm dialogs and quests are unchanged; the
 * treatment is one more link on his default page ({@code npc_<id>_companion_treat}).
 */
// FERMATA-ADAPT: add the link "bypass -h npc_%objectId%_companion_treat" to Tunatun's default page in this pack (data/html) and check 31537 is his id here.
public final class BeastHerder
{
	public static final int NPC_ID = 31537;

	private static final String PAGE = "data/html/fermata/companions/herder.htm";

	private BeastHerder()
	{
	}

	/**
	 * {@code companion_treat} lists the Wounded companions; {@code companion_treat <captureId>} treats one.
	 * @param npc : Tunatun.
	 * @param player : The player.
	 * @param command : The bypass command.
	 */
	public static void onBypass(Npc npc, Player player, String command)
	{
		final CompanionService service = CompanionService.getInstance();
		final StringTokenizer st = new StringTokenizer(command, " ");
		st.nextToken();

		if (st.hasMoreTokens())
		{
			try
			{
				final int captureId = Integer.parseInt(st.nextToken());
				switch (service.treat(player, captureId))
				{
					case OK -> player.sendMessage("Tunatun tends to your companion. It is ready to be called again.");
					case NOT_WOUNDED -> player.sendMessage("Tunatun finds no wound to tend. Only a wounded companion needs his care.");
					case BUSY -> player.sendMessage(CompanionService.describe(CompanionReason.BUSY));
					case NOT_FOUND -> player.sendMessage(CompanionService.describe(CompanionReason.NOT_FOUND));
					case INTERNAL -> player.sendMessage(CompanionService.describe(CompanionReason.INTERNAL));
					case UNPAID ->
					{
						// The standard not-enough-adena message was sent by the payment.
					}
				}
			}
			catch (NumberFormatException e)
			{
				player.sendPacket(ActionFailed.STATIC_PACKET);
				return;
			}
		}

		showPage(npc, player, service);
	}

	private static void showPage(Npc npc, Player player, CompanionService service)
	{
		final List<long[]> wounded = service.woundedForTreatment(player);
		final CompanionRoster roster = service.getRoster(player.getObjectId());

		final StringBuilder list = new StringBuilder();
		if (wounded.isEmpty())
		{
			list.append("None of your companions needs my care right now.<br>");
		}
		else
		{
			for (long[] row : wounded)
			{
				final CompanionRecord record = (roster == null) ? null : roster.get((int) row[0]);
				if (record == null)
				{
					continue;
				}

				list.append("<a action=\"bypass -h npc_%objectId%_companion_treat ").append(row[0]).append("\">Treat ").append(record.displayName()).append(" (level ").append(record.getLevel()).append("): ").append(row[1]).append(" adena</a><br>");
			}
		}

		final NpcHtmlMessage html = new NpcHtmlMessage(npc.getObjectId());
		html.setFile(player, PAGE);
		html.replace("%list%", list.toString());
		html.replace("%price%", String.valueOf(CompanionService.treatmentPrice(1)));
		html.replace("%objectId%", String.valueOf(npc.getObjectId()));
		player.sendPacket(html);
		player.sendPacket(ActionFailed.STATIC_PACKET);
	}
}
