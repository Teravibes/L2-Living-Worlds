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
package quests.Q00356_DigUpTheSeaOfSpores;

import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.script.Quest;
import org.l2jmobius.gameserver.model.script.QuestSound;
import org.l2jmobius.gameserver.model.script.QuestState;
import org.l2jmobius.gameserver.model.script.State;

public class Q00356_DigUpTheSeaOfSpores extends Quest
{
	// Items
	private static final int HERB_SPORE = 5866;
	private static final int CARN_SPORE = 5865;
	
	// Monsters
	private static final int ROTTING_TREE = 20558;
	private static final int SPORE_ZOMBIE = 20562;
	
	// Spores needed in each pouch
	private static final int SPORES_NEEDED = 50;
	
	public Q00356_DigUpTheSeaOfSpores()
	{
		super(356, "Dig Up the Sea of Spores!");
		registerQuestItems(HERB_SPORE, CARN_SPORE);
		addStartNpc(30717); // Gauen
		addTalkId(30717);
		addKillId(ROTTING_TREE, SPORE_ZOMBIE);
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
		
		// Reward and quit events check the pouches and the step, so a dialogue left open or a stray link pays nothing (FPC-652).
		final long herbs = getQuestItemsCount(player, HERB_SPORE);
		final long carns = getQuestItemsCount(player, CARN_SPORE);
		switch (event)
		{
			case "30717-06.htm":
			{
				if (!st.isCreated())
				{
					return null;
				}
				
				st.startQuest();
				break;
			}
			case "30717-15.htm":
			{
				if (!st.isCond(3) || (herbs < SPORES_NEEDED) || (carns < SPORES_NEEDED))
				{
					return null;
				}
				break;
			}
			case "30717-16.htm":
			{
				if (!st.isCond(3) || (herbs < SPORES_NEEDED) || (carns < SPORES_NEEDED))
				{
					return null;
				}
				
				takeItems(player, HERB_SPORE, -1);
				takeItems(player, CARN_SPORE, -1);
				giveAdena(player, 44000, true);
				st.exitQuest(true, true);
				break;
			}
			case "30717-14.htm":
			{
				if (!st.isCond(3) || (herbs < SPORES_NEEDED) || (carns < SPORES_NEEDED))
				{
					return null;
				}
				
				takeItems(player, HERB_SPORE, -1);
				takeItems(player, CARN_SPORE, -1);
				addExpAndSp(player, 35000, 2600);
				st.exitQuest(true, true);
				break;
			}
			case "30717-12.htm":
			{
				if (!st.isCond(2) || (herbs < SPORES_NEEDED))
				{
					return null;
				}
				
				takeItems(player, HERB_SPORE, -1);
				addExpAndSp(player, 24500, 0);
				setStep(st, carns >= SPORES_NEEDED ? 2 : 1);
				break;
			}
			case "30717-13.htm":
			{
				if (!st.isCond(2) || (carns < SPORES_NEEDED))
				{
					return null;
				}
				
				takeItems(player, CARN_SPORE, -1);
				addExpAndSp(player, 0, 1820);
				setStep(st, herbs >= SPORES_NEEDED ? 2 : 1);
				break;
			}
			case "30717-17.htm":
			{
				// "I quit" after handing in one pouch ends the quest.
				st.exitQuest(true, true);
				break;
			}
		}
		
		return htmltext;
	}
	
	@Override
	public String onTalk(Npc npc, Player player)
	{
		String htmltext = getNoQuestMsg(player);
		final QuestState st = getQuestState(player, true);
		
		switch (st.getState())
		{
			case State.CREATED:
			{
				htmltext = (player.getLevel() < 43) ? "30717-01.htm" : "30717-02.htm";
				break;
			}
			case State.STARTED:
			{
				// The page follows the pouches, which also mends a quest moved to step 3 with one pouch by the old drop code (FPC-652).
				final boolean herbsFull = getQuestItemsCount(player, HERB_SPORE) >= SPORES_NEEDED;
				final boolean carnsFull = getQuestItemsCount(player, CARN_SPORE) >= SPORES_NEEDED;
				if (herbsFull && carnsFull)
				{
					setStep(st, 3);
					htmltext = "30717-10.htm";
				}
				else if (herbsFull)
				{
					setStep(st, 2);
					htmltext = "30717-08.htm";
				}
				else if (carnsFull)
				{
					setStep(st, 2);
					htmltext = "30717-09.htm";
				}
				else
				{
					setStep(st, 1);
					htmltext = "30717-07.htm";
				}
				break;
			}
			
		}
		
		return htmltext;
	}
	
	@Override
	public void onKill(Npc npc, Player player, boolean isPet)
	{
		final QuestState st = getQuestState(player, false);
		if ((st == null) || !st.isStarted())
		{
			return;
		}
		
		// Each pouch holds 50 spores. One full pouch moves the quest to step 2 (one pouch can be handed in),
		// both full move it to step 3 (both handed in together). A full pouch takes no more spores (FPC-652).
		final int cond = st.getCond();
		if (cond >= 3)
		{
			return;
		}
		
		final int itemId;
		switch (npc.getId())
		{
			case ROTTING_TREE:
			{
				if (getRandom(100) >= 63)
				{
					return;
				}
				
				itemId = HERB_SPORE;
				break;
			}
			case SPORE_ZOMBIE:
			{
				if (getRandom(100) >= 76)
				{
					return;
				}
				
				itemId = CARN_SPORE;
				break;
			}
			default:
			{
				return;
			}
		}
		
		if (getQuestItemsCount(player, itemId) >= SPORES_NEEDED)
		{
			return;
		}
		
		giveItems(player, itemId, 1);
		final boolean herbsFull = getQuestItemsCount(player, HERB_SPORE) >= SPORES_NEEDED;
		final boolean carnsFull = getQuestItemsCount(player, CARN_SPORE) >= SPORES_NEEDED;
		if (herbsFull && carnsFull)
		{
			st.setCond(3, true);
		}
		else if ((herbsFull || carnsFull) && (cond == 1))
		{
			st.setCond(2, true);
		}
		else
		{
			playSound(player, QuestSound.ITEMSOUND_QUEST_ITEMGET);
		}
	}
	
	private static void setStep(QuestState st, int cond)
	{
		if (!st.isCond(cond))
		{
			st.setCond(cond);
		}
	}
}
