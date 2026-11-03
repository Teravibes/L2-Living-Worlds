package org.l2jmobius.gameserver.fermata.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.config.custom.WalkerBotProtectionConfig;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.handler.ChatHandler;
import org.l2jmobius.gameserver.handler.IChatHandler;
import org.l2jmobius.gameserver.managers.PunishmentManager;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.events.EventDispatcher;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerChat;
import org.l2jmobius.gameserver.model.events.returns.ChatFilterReturn;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.PacketLogger;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.Say2;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Resolves links from the sender's own inventory and learned skills, then routes the expanded line exactly as {@link Say2} does. The chat handlers build their {@code CreatureSay} under the scope, so party, clan, alliance, region, flood and block rules stay the handlers' own.
 */
public final class LinkedChatService
{
	private static final Logger LOGGER_CHAT = Logger.getLogger("chat");
	
	private LinkedChatService()
	{
	}
	
	/**
	 * @param player the authenticated sender
	 * @param request the structurally parsed request
	 * @param itemFamily {@code true} for {@code FD:0002} (bit 0), {@code false} for {@code FD:000A} (bit 8)
	 */
	public static void send(Player player, LinkedChatRequest request, boolean itemFamily)
	{
		if ((player == null) || !request.isValid())
		{
			return;
		}
		
		final List<LinkedChatLine.Link> links = resolve(player, request);
		if (links == null)
		{
			return;
		}
		
		final LinkedChatLine line = new LinkedChatLine(itemFamily, request.getText().replace("\\n", ""), links);
		if ((line.getDisplayText().length() > LinkedChatLine.MAX_TEXT_LENGTH) || (line.getFallbackText().length() > LinkedChatLine.MAX_TEXT_LENGTH))
		{
			return;
		}
		
		try (LinkedChatLine.Scope ignored = LinkedChatLine.activate(line))
		{
			route(player, line.getDisplayText(), request.getChannel(), request.getTarget());
		}
	}
	
	/**
	 * One missing link drops the whole line. Items come only from the sender's inventory, never from a global lookup.
	 * @param player the sender
	 * @param request the request
	 * @return the snapshots in order, or {@code null}
	 */
	private static List<LinkedChatLine.Link> resolve(Player player, LinkedChatRequest request)
	{
		final int[] kinds = request.getKinds();
		final int[] ids = request.getIds();
		final List<LinkedChatLine.Link> links = new ArrayList<>(ids.length);
		for (int index = 0; index < ids.length; index++)
		{
			if (kinds[index] == LinkedChatRequest.KIND_ITEM)
			{
				final Item item = player.getInventory().getItemByObjectId(ids[index]);
				if ((item == null) || (item.getCount() <= 0))
				{
					return null;
				}
				
				links.add(LinkedChatLine.Link.item(item));
			}
			else
			{
				final Skill skill = player.getKnownSkill(ids[index]);
				if ((skill == null) || (skill.getLevel() <= 0))
				{
					return null;
				}
				
				links.add(LinkedChatLine.Link.skill(skill));
			}
		}
		
		return links;
	}
	
	/**
	 * The body of {@link Say2#runImpl()} for a server-built line. A chat filter that changes the text sends the changed line as ordinary chat, because the scope then no longer matches.
	 * @param player the sender
	 * @param routedText the expanded line
	 * @param channel the Interlude chat channel
	 * @param requestedTarget the Tell recipient, empty on every other channel
	 */
	public static void route(Player player, String routedText, int channel, String requestedTarget)
	{
		String text = routedText;
		ChatType chatType = ChatType.findByClientId(channel);
		if (chatType == null)
		{
			return;
		}
		
		final String target = chatType == ChatType.WHISPER ? requestedTarget : null;
		if (WalkerBotProtectionConfig.L2WALKER_PROTECTION && (chatType == ChatType.WHISPER) && Say2.checkBot(text))
		{
			PunishmentManager.handleIllegalPlayerAction(player, "Client Emulator Detect: " + player + " using L2Walker.", GeneralConfig.DEFAULT_PUNISH);
			return;
		}
		
		if (!player.isGM() && ((chatType == ChatType.ANNOUNCEMENT) || (chatType == ChatType.CRITICAL_ANNOUNCE)))
		{
			return;
		}
		
		if (player.isCursedWeaponEquipped() && ((chatType == ChatType.TRADE) || (chatType == ChatType.SHOUT)))
		{
			player.sendMessage("Shout and trade chatting cannot be used while possessing a cursed weapon.");
			return;
		}
		
		if (player.isChatBanned())
		{
			if (player.getEffectList().getFirstEffect(EffectType.CHAT_BLOCK) != null)
			{
				player.sendMessage("You have been reported as an illegal program user, so chatting is not allowed.");
			}
			else if (GeneralConfig.BAN_CHAT_CHANNELS.contains(chatType))
			{
				player.sendPacket(SystemMessageId.CHATTING_IS_CURRENTLY_PROHIBITED);
			}
			return;
		}
		
		if (player.isJailed() && GeneralConfig.JAIL_DISABLE_CHAT && ((chatType == ChatType.WHISPER) || (chatType == ChatType.SHOUT) || (chatType == ChatType.TRADE) || (chatType == ChatType.HERO_VOICE)))
		{
			player.sendMessage("You can not chat with players outside of the jail.");
			return;
		}
		
		if ((chatType == ChatType.PETITION_PLAYER) && player.isGM())
		{
			chatType = ChatType.PETITION_GM;
		}
		
		if (GeneralConfig.LOG_CHAT)
		{
			LOGGER_CHAT.info(chatType.name() + " [" + player + (chatType == ChatType.WHISPER ? " to " + target : "") + "] " + text);
		}
		
		if (EventDispatcher.getInstance().hasListener(EventType.ON_PLAYER_CHAT))
		{
			final ChatFilterReturn filter = EventDispatcher.getInstance().notifyEvent(new OnPlayerChat(player, World.getInstance().getPlayer(target), text, chatType), ChatFilterReturn.class);
			if (filter != null)
			{
				text = filter.getFilteredText();
			}
		}
		
		if (GeneralConfig.USE_SAY_FILTER)
		{
			for (String pattern : ServerConfig.FILTER_LIST)
			{
				text = text.replaceAll("(?i)" + pattern, GeneralConfig.CHAT_FILTER_CHARS);
			}
		}
		
		// FERMATA-ADAPT: the chat handlers are not in this source tree. Check that each one builds its CreatureSay on this thread with this exact text; a handler that defers the send or edits the text delivers the plain fallback instead of a rich line.
		final IChatHandler handler = ChatHandler.getInstance().getHandler(chatType);
		if (handler != null)
		{
			handler.onChat(chatType, player, target, text);
		}
		else
		{
			PacketLogger.info("No handler registered for ChatType: " + channel + " Player: " + player);
		}
	}
}
