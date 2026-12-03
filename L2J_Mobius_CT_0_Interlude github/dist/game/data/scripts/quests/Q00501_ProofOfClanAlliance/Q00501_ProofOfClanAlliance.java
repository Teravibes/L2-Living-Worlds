/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package quests.Q00501_ProofOfClanAlliance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.script.Quest;
import org.l2jmobius.gameserver.model.script.QuestSound;
import org.l2jmobius.gameserver.model.script.QuestState;
import org.l2jmobius.gameserver.model.script.State;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.NpcSay;

/**
 * Proof of Clan Alliance (clan level 4).<br>
 * Leader state values: 1 started, 2 gathering symbols, 3 poisoned and gathering ingredients, 4 box game running, 5 Blood of Eva obtained, 6 antidote made.<br>
 * Project changes (FPC-617): a failed attempt clears the symbols, herbs and box game so the clan can try again; Athrea and the herbs work for every sworn member;
 * Kalis needs all four ingredients; the box game charges once per attempt, counts the 16th box and its boxes disappear after five minutes.
 * @author Rootware
 */
public class Q00501_ProofOfClanAlliance extends Quest
{
	// NPC
	private static final int SIR_KRISTOF_RODEMAI = 30756;
	private static final int STATUE_OF_OFFERING = 30757;
	private static final int ATHREA = 30758;
	private static final int KALIS = 30759;
	
	// Monsters
	private static final int VANOR_SILENOS_SHAMAN = 20685;
	private static final int HARIT_LIZARDMAN_SHAMAN = 20644;
	private static final int OEL_MAHUM_WITCH_DOCTOR = 20576;
	
	// Chests
	private static final int BOX_OF_ATHREA_1 = 27173;
	private static final int BOX_OF_ATHREA_2 = 27174;
	private static final int BOX_OF_ATHREA_3 = 27175;
	private static final int BOX_OF_ATHREA_4 = 27176;
	private static final int BOX_OF_ATHREA_5 = 27177;
	
	// Items
	private static final int ADENA = 57;
	private static final int POTION_OF_RECOVERY = 3889;
	
	// Quest Items
	private static final int HERB_OF_HARIT = 3832;
	private static final int HERB_OF_VANOR = 3833;
	private static final int HERB_OF_OEL_MAHUM = 3834;
	private static final int BLOOD_OF_EVA = 3835;
	private static final int ATHREAS_COIN = 3836;
	private static final int SYMBOL_OF_LOYALTY = 3837;
	private static final int VOUCHER_OF_FAITH = 3873;
	private static final int ANTIDOTE_RECIPE_LIST = 3872;
	
	// Reward
	private static final int PROOF_OF_ALLIANCE = 3874;
	
	// Box game
	private static final int BOX_GAME_PRICE = 10000;
	private static final int BOX_COUNT = 16;
	private static final int BINGO_NEEDED = 4;
	private static final long BOX_LIFETIME = 300000;
	
	// Drops
	private static final Map<Integer, Integer> DROP = new HashMap<>();
	static
	{
		DROP.put(VANOR_SILENOS_SHAMAN, HERB_OF_VANOR);
		DROP.put(HARIT_LIZARDMAN_SHAMAN, HERB_OF_HARIT);
		DROP.put(OEL_MAHUM_WITCH_DOCTOR, HERB_OF_OEL_MAHUM);
	}
	
	// Chests spawns
	// @formatter:off
	private static final int[][] CHESTS_SPAWN =
	{
		{102273, 103433, -3512},
		{102190, 103379, -3524},
		{102107, 103325, -3533},
		{102024, 103271, -3500},
		{102327, 103350, -3511},
		{102244, 103296, -3518},
		{102161, 103242, -3529},
		{102078, 103188, -3500},
		{102381, 103267, -3538},
		{102298, 103213, -3532},
		{102215, 103159, -3520},
		{102132, 103105, -3513},
		{102435, 103184, -3515},
		{102352, 103130, -3522},
		{102269, 103076, -3533},
		{102186, 103022, -3541}
	};
	// @formatter:on
	
	// Chests
	private static final List<Integer> CHEST_IDS = new ArrayList<>();
	static
	{
		CHEST_IDS.add(BOX_OF_ATHREA_1);
		CHEST_IDS.add(BOX_OF_ATHREA_2);
		CHEST_IDS.add(BOX_OF_ATHREA_3);
		CHEST_IDS.add(BOX_OF_ATHREA_4);
		CHEST_IDS.add(BOX_OF_ATHREA_5);
	}
	
	// Boxes of the game in progress. The boxes share one place, so only one game runs at a time.
	private static final List<Npc> BOXES = new ArrayList<>();
	
	public Q00501_ProofOfClanAlliance()
	{
		super(501, "Proof of Clan Alliance");
		registerQuestItems(HERB_OF_HARIT, HERB_OF_VANOR, HERB_OF_OEL_MAHUM, BLOOD_OF_EVA, ATHREAS_COIN, SYMBOL_OF_LOYALTY, VOUCHER_OF_FAITH, ANTIDOTE_RECIPE_LIST);
		addStartNpc(SIR_KRISTOF_RODEMAI, STATUE_OF_OFFERING);
		addTalkId(SIR_KRISTOF_RODEMAI, KALIS, STATUE_OF_OFFERING, ATHREA);
		addKillId(DROP.keySet());
		addKillId(CHEST_IDS);
	}
	
	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		String htmltext = event;
		final QuestState st = getQuestState(player, false);
		if (st == null)
		{
			return htmltext;
		}
		
		switch (event)
		{
			case "30756-07.htm":
			{
				if (!player.isClanLeader() || (player.getClan().getLevel() != 3))
				{
					return null;
				}
				
				st.startQuest();
				st.set("state", "1");
				break;
			}
			case "30759-03.htm":
			{
				if (!player.isClanLeader() || (st.getInt("state") != 1))
				{
					return null;
				}
				
				// A new oath round: earlier symbols, herbs and oaths no longer count (also frees clans stuck by a restart before FPC-617).
				st.setCond(2, true);
				st.set("state", "2");
				st.set("attempt", String.valueOf(st.getInt("attempt") + 1));
				st.unset("symbols");
				st.unset("herbs");
				st.unset("bingo");
				st.unset("chests");
				break;
			}
			case "30759-07.htm":
			{
				if (!player.isClanLeader() || (st.getInt("state") != 2))
				{
					return null;
				}
				
				if (getQuestItemsCount(player, SYMBOL_OF_LOYALTY) < 3)
				{
					return "30759-05.htm";
				}
				
				st.setCond(3, true);
				st.set("state", "3");
				st.unset("herbs");
				takeItems(player, SYMBOL_OF_LOYALTY, 3);
				giveItems(player, ANTIDOTE_RECIPE_LIST, 1);
				SkillData.getInstance().getSkill(4082, 1).applyEffects(npc, player);
				break;
			}
			case "30757-03.htm":
			{
				final QuestState st2 = getClanLeaderQuestState(player, npc);
				if ((st2 == null) || player.isClanLeader() || (player.getLevel() < 40) || (st2.getInt("state") != 2) || (st2.getInt("symbols") >= 3) || hasSwornFor(st, st2))
				{
					return "30757-06.htm";
				}
				
				if (getRandom(10) > 5)
				{
					swear(player, st, st2);
					htmltext = "30757-04.htm";
				}
				else
				{
					castSkill(npc, player, 4083);
					startQuestTimer("die", 4000, npc, player, false);
				}
				break;
			}
			case "30758-03.htm":
			{
				final QuestState st2 = getClanLeaderQuestState(player, npc);
				if (!canPlayBoxGame(player, st, st2))
				{
					return null;
				}
				
				if (isBoxGameRunning())
				{
					return "30758-03a.htm";
				}
				
				// The first game is free; only a retry costs adena.
				final int tries = st2.getInt("boxTries");
				if (tries > 0)
				{
					if (player.getAdena() < BOX_GAME_PRICE)
					{
						return "30758-06.htm";
					}
					
					takeItems(player, ADENA, BOX_GAME_PRICE);
				}
				
				st2.set("boxTries", String.valueOf(tries + 1));
				st2.set("state", "4");
				st2.set("bingo", "0");
				st2.set("chests", "0");
				startBoxGame();
				startQuestTimer("despawn", BOX_LIFETIME, null, player, false);
				break;
			}
			case "30758-07.htm":
			{
				// The price is taken once, when the new game starts (30758-03).
				if (player.getAdena() < BOX_GAME_PRICE)
				{
					htmltext = "30758-06.htm";
				}
				break;
			}
			case "die":
			{
				final QuestState st2 = getClanLeaderQuestState(player, npc);
				if ((st2 == null) || (st2.getInt("state") != 2) || (st2.getInt("symbols") >= 3) || hasSwornFor(st, st2))
				{
					return null;
				}
				
				swear(player, st, st2);
				return null;
			}
			case "despawn":
			{
				clearBoxes();
				return null;
			}
		}
		
		return htmltext;
	}
	
	@Override
	public String onTalk(Npc npc, Player player)
	{
		String htmltext = getNoQuestMsg(player);
		final QuestState st = getQuestState(player, true);
		
		// Athrea talks to every sworn member of the clan, whatever the state of their own quest.
		if (npc.getId() == ATHREA)
		{
			return onAthreaTalk(player, st, npc);
		}
		
		// The Statue answers by the leader's test, whatever the state of the member's own quest.
		if (npc.getId() == STATUE_OF_OFFERING)
		{
			return onStatueTalk(player, st, npc);
		}
		
		switch (st.getState())
		{
			case State.CREATED:
			{
				switch (npc.getId())
				{
					case SIR_KRISTOF_RODEMAI:
					{
						if (player.isClanLeader())
						{
							if (player.getClan().getLevel() == 3)
							{
								if (hasQuestItems(player, PROOF_OF_ALLIANCE))
								{
									htmltext = "30756-03.htm";
								}
								else
								{
									htmltext = "30756-04.htm";
								}
							}
							else if (player.getClan().getLevel() < 3)
							{
								htmltext = "30756-01.htm";
							}
							else
							{
								htmltext = "30756-02.htm";
							}
						}
						else
						{
							htmltext = "30756-05.htm";
						}
						break;
					}
				}
				break;
			}
			case State.STARTED:
			{
				final int state = st.getInt("state");
				switch (npc.getId())
				{
					case SIR_KRISTOF_RODEMAI:
					{
						if ((state == 6) && hasQuestItems(player, VOUCHER_OF_FAITH))
						{
							htmltext = "30756-09.htm";
							addExpAndSp(player, 0, 120000);
							takeItems(player, VOUCHER_OF_FAITH, -1);
							giveItems(player, PROOF_OF_ALLIANCE, 1);
							st.exitQuest(true, true);
						}
						else if (state > 0)
						{
							htmltext = "30756-10.htm";
						}
						break;
					}
					case KALIS:
					{
						if (player.isClanLeader())
						{
							if ((state == 1) && !hasQuestItems(player, SYMBOL_OF_LOYALTY))
							{
								htmltext = "30759-01.htm";
							}
							else if (state == 2)
							{
								if (getQuestItemsCount(player, SYMBOL_OF_LOYALTY) < 3)
								{
									htmltext = "30759-05.htm";
								}
								else
								{
									htmltext = "30759-06.htm";
								}
							}
							else if ((state > 2) && (state < 6) && !hasAbnormal(player))
							{
								// The poison wore off or the leader died: the test starts over with new sworn members.
								restartTest(st, player);
								htmltext = "30759-09.htm";
							}
							else if ((state > 2) && (state < 6) && hasQuestItems(player, HERB_OF_HARIT, HERB_OF_VANOR, HERB_OF_OEL_MAHUM, BLOOD_OF_EVA))
							{
								st.setCond(4, true);
								st.set("state", "6");
								takeItems(player, ANTIDOTE_RECIPE_LIST, -1);
								takeItems(player, HERB_OF_HARIT, -1);
								takeItems(player, HERB_OF_VANOR, -1);
								takeItems(player, HERB_OF_OEL_MAHUM, -1);
								takeItems(player, BLOOD_OF_EVA, -1);
								giveItems(player, VOUCHER_OF_FAITH, 1);
								giveItems(player, POTION_OF_RECOVERY, 1);
								htmltext = "30759-08.htm";
							}
							else if ((state > 2) && (state < 6))
							{
								htmltext = "30759-10.htm";
							}
							else if (state == 6)
							{
								htmltext = "30759-11.htm";
							}
						}
						else
						{
							htmltext = "30759-12.htm";
						}
						break;
					}
				}
				break;
			}
		}
		
		return htmltext;
	}
	
	private String onStatueTalk(Player player, QuestState st, Npc npc)
	{
		if (player.getClan() == null)
		{
			return getNoQuestMsg(player);
		}
		
		final QuestState cl = getClanLeaderQuestState(player, npc);
		if ((cl == null) || (cl.getInt("state") != 2))
		{
			return "30757-06.htm";
		}
		
		if (player.isClanLeader())
		{
			return "30757-01a.htm";
		}
		
		if (hasSwornFor(st, cl))
		{
			return "30757-01b.htm";
		}
		
		if (cl.getInt("symbols") >= 3)
		{
			return "30757-06.htm";
		}
		
		return player.getLevel() > 39 ? "30757-01.htm" : "30757-02.htm";
	}
	
	private String onAthreaTalk(Player player, QuestState st, Npc npc)
	{
		final QuestState cl = getClanLeaderQuestState(player, npc);
		if ((cl == null) || !isSworn(player, st, cl))
		{
			return getNoQuestMsg(player);
		}
		
		final int state = cl.getInt("state");
		if (!hasAbnormal(cl.getPlayer()) && (state > 2) && (state < 6))
		{
			// The leader's poison is gone; Kalis restarts the test when the leader speaks to her.
			return getNoQuestMsg(player);
		}
		
		if ((state == 3) && hasQuestItems(cl.getPlayer(), ANTIDOTE_RECIPE_LIST) && !hasQuestItems(cl.getPlayer(), BLOOD_OF_EVA))
		{
			return isBoxGameRunning() ? "30758-03a.htm" : "30758-01.htm";
		}
		
		if (state == 4)
		{
			if (cl.getInt("bingo") >= BINGO_NEEDED)
			{
				cl.set("state", "5");
				cl.unset("chests");
				cl.unset("bingo");
				giveItems(player, BLOOD_OF_EVA, 1);
				playSound(player, QuestSound.ITEMSOUND_QUEST_ITEMGET);
				return "30758-08.htm";
			}
			
			if (isBoxGameRunning())
			{
				return "30758-04.htm";
			}
			
			return "30758-05.htm";
		}
		
		if (state == 5)
		{
			return "30758-09.htm";
		}
		
		return getNoQuestMsg(player);
	}
	
	@Override
	public void onKill(Npc npc, Player player, boolean isPet)
	{
		final QuestState cl = getClanLeaderQuestState(player, npc);
		if (cl == null)
		{
			return;
		}
		
		final int npcId = npc.getId();
		if (DROP.containsKey(npcId))
		{
			final QuestState st = player.getQuestState(getName());
			if ((cl.getInt("state") != 3) || !isSworn(player, st, cl))
			{
				return;
			}
			
			final int itemId = DROP.get(npcId);
			final List<Integer> herbs = getHerbs(cl.get("herbs"));
			if ((getRandom(10) == 1) && !hasQuestItems(player, itemId) && !hasOtherItems(player, itemId) && !herbs.contains(itemId))
			{
				if (herbs.isEmpty())
				{
					cl.set("herbs", String.valueOf(itemId));
				}
				else
				{
					cl.set("herbs", cl.get("herbs") + ";" + itemId);
				}
				
				giveItems(player, itemId, 1);
				playSound(player, QuestSound.ITEMSOUND_QUEST_ITEMGET);
			}
		}
		else if (CHEST_IDS.contains(npcId))
		{
			synchronized (BOXES)
			{
				if (!BOXES.remove(npc) || (cl.getInt("state") != 4))
				{
					return;
				}
				
				final int chests = cl.getInt("chests"); // boxes broken before this one
				final int bingo = cl.getInt("bingo");
				if (bingo < BINGO_NEEDED)
				{
					// The last boxes always shout when they are needed, so a clan that breaks every box wins.
					final boolean needed = (BOX_COUNT - chests) <= (BINGO_NEEDED - bingo);
					if (needed || (getRandom(4) == 0))
					{
						npc.broadcastPacket(new NpcSay(npc, ChatType.NPC_GENERAL, "##########Bingo!##########"));
						cl.set("bingo", String.valueOf(bingo + 1));
					}
				}
				
				cl.set("chests", String.valueOf(chests + 1));
				if ((cl.getInt("bingo") >= BINGO_NEEDED) || ((chests + 1) >= BOX_COUNT))
				{
					// Game over: the leftover boxes disappear and the next clan can play.
					clearBoxesLocked();
				}
			}
		}
	}
	
	private void swear(Player player, QuestState st, QuestState st2)
	{
		st.setState(State.STARTED);
		st.set("symbol", "1");
		st.set("oathLeader", String.valueOf(st2.getPlayer().getObjectId()));
		st.set("oath", String.valueOf(st2.getInt("attempt")));
		st2.set("symbols", String.valueOf(st2.getInt("symbols") + 1));
		giveItems(player, SYMBOL_OF_LOYALTY, 1);
		playSound(player, QuestSound.ITEMSOUND_QUEST_ACCEPT);
	}
	
	/**
	 * Starts the test over from Kalis's first step. Members who already swore cannot swear again or help this attempt.
	 * @param st the leader's quest state
	 * @param leader the clan leader
	 */
	private void restartTest(QuestState st, Player leader)
	{
		st.setCond(1);
		st.set("state", "1");
		st.set("attempt", String.valueOf(st.getInt("attempt") + 1));
		st.unset("symbols");
		st.unset("herbs");
		st.unset("bingo");
		st.unset("chests");
		takeItems(leader, ANTIDOTE_RECIPE_LIST, -1);
		takeItems(leader, SYMBOL_OF_LOYALTY, -1);
	}
	
	/**
	 * @param player the player
	 * @param st the player's quest state, may be {@code null}
	 * @param cl the clan leader's quest state
	 * @return {@code true} if the player swore loyalty at the Statue of Offering for the leader's current attempt
	 */
	private static boolean isSworn(Player player, QuestState st, QuestState cl)
	{
		return hasSwornFor(st, cl) && !player.isClanLeader() && (st.getInt("oath") == cl.getInt("attempt"));
	}
	
	/**
	 * @param st the member's quest state, may be {@code null}
	 * @param cl the clan leader's quest state
	 * @return {@code true} if the member already swore for this leader, in any attempt (members sworn before FPC-617 have no leader stored)
	 */
	private static boolean hasSwornFor(QuestState st, QuestState cl)
	{
		if ((st == null) || (st.getInt("symbol") != 1))
		{
			return false;
		}
		
		final int oathLeader = st.getInt("oathLeader");
		return (oathLeader == 0) || (oathLeader == cl.getPlayer().getObjectId());
	}
	
	private boolean canPlayBoxGame(Player player, QuestState st, QuestState cl)
	{
		if ((cl == null) || !isSworn(player, st, cl) || !hasAbnormal(cl.getPlayer()))
		{
			return false;
		}
		
		final int state = cl.getInt("state");
		if (state == 3)
		{
			return hasQuestItems(cl.getPlayer(), ANTIDOTE_RECIPE_LIST) && !hasQuestItems(cl.getPlayer(), BLOOD_OF_EVA);
		}
		
		return (state == 4) && (cl.getInt("bingo") < BINGO_NEEDED);
	}
	
	private void startBoxGame()
	{
		synchronized (BOXES)
		{
			clearBoxesLocked();
			for (int[] coords : CHESTS_SPAWN)
			{
				BOXES.add(addSpawn(CHEST_IDS.get(getRandom(CHEST_IDS.size())), coords[0], coords[1], coords[2], 0, false, BOX_LIFETIME));
			}
		}
	}
	
	private static boolean isBoxGameRunning()
	{
		synchronized (BOXES)
		{
			BOXES.removeIf(box -> (box == null) || box.isDead() || box.isDecayed() || !box.isSpawned());
			return !BOXES.isEmpty();
		}
	}
	
	private static void clearBoxes()
	{
		synchronized (BOXES)
		{
			clearBoxesLocked();
		}
	}
	
	private static void clearBoxesLocked()
	{
		for (Npc box : BOXES)
		{
			if ((box != null) && !box.isDead() && box.isSpawned())
			{
				box.deleteMe();
			}
		}
		
		BOXES.clear();
	}
	
	public boolean hasOtherItems(Player player, int itemId)
	{
		switch (itemId)
		{
			case HERB_OF_VANOR:
			{
				if (hasQuestItems(player, HERB_OF_HARIT) || hasQuestItems(player, HERB_OF_OEL_MAHUM))
				{
					return true;
				}
				break;
			}
			case HERB_OF_HARIT:
			{
				if (hasQuestItems(player, HERB_OF_VANOR) || hasQuestItems(player, HERB_OF_OEL_MAHUM))
				{
					return true;
				}
				break;
			}
			case HERB_OF_OEL_MAHUM:
			{
				if (hasQuestItems(player, HERB_OF_HARIT) || hasQuestItems(player, HERB_OF_VANOR))
				{
					return true;
				}
				break;
			}
		}
		
		return false;
	}
	
	/**
	 * Verifies if the player has the poison.
	 * @param player the player to check
	 * @return {@code true} if the player has {@link AbnormalType#FATAL_POISON} abnormal
	 */
	private static boolean hasAbnormal(Player player)
	{
		return (player != null) && (player.getEffectList().getBuffInfoByAbnormalType(AbnormalType.FATAL_POISON) != null);
	}
	
	public void castSkill(Npc npc, Player player, int skillId)
	{
		final Skill skill = SkillData.getInstance().getSkill(skillId, 1);
		npc.setTarget(player);
		npc.doCast(skill);
	}
	
	private static List<Integer> getHerbs(String list)
	{
		final List<Integer> array = new ArrayList<>();
		if ((list != null) && !list.isEmpty())
		{
			final String[] herbs = list.split(";");
			for (String herb : herbs)
			{
				array.add(Integer.parseInt(herb));
			}
		}
		
		return array;
	}
	
	@Override
	public QuestState getClanLeaderQuestState(Player player, Npc npc)
	{
		final Clan clan = player.getClan();
		if (clan == null)
		{
			return null;
		}
		
		final Player leader = clan.getLeader().getPlayer();
		if (leader == null)
		{
			return null;
		}
		
		return leader.getQuestState(getName());
	}
}
