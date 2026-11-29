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
package org.l2jmobius.gameserver.livingpop;

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;

/**
 * Cold bot sim 4.0, steps 2 and 4: a bot's matchup table for one span, one row per monster type at its spot. Each row
 * is the fight's timeline ({@link ColdRotation}) from full MP and from the hunter's 15% reserve, so the loop settles a fight
 * at the MP the bot really has. The rest of step 4 sits here too: the death roll on the fight's damage spread, and the
 * potions the hot bot drinks (the first kind it carries, in id order, below 60% HP or 40% with a heal of its own; a
 * potion heals its HealOverTime power a second over its abnormal time, reuse 10 s). Built on the resolver thread, released
 * with {@link #close()}.
 */
public final class ColdMatchup implements AutoCloseable
{
	/** PhantomManager.HP_POTION_PERCENT and LIVING_HEALER_POTION_PERCENT. */
	public static final int POTION_PERCENT = 60;
	public static final int HEALER_POTION_PERCENT = 40;
	/** The potions' item reuse (Lesser, Healing and Greater Healing Potion: reuse_delay 10000). */
	private static final double POTION_REUSE_S = 10;
	/** PhantomManager.HUNTER_MP_RESERVE: the low-MP timeline starts here. */
	private static final double LOW_MP_SHARE = 0.15;

	/**
	 * One monster type's row.
	 * @param full the fight from full MP
	 * @param low the fight from the 15% reserve (skills the bot cannot afford fall away)
	 */
	public record Row(ColdRotation.Fight full, ColdRotation.Fight low, ColdRotation.Fight fullBare, ColdRotation.Fight lowBare, Map<Integer, ColdRotation.Fight> packs)
	{
		public Row(ColdRotation.Fight full, ColdRotation.Fight low, ColdRotation.Fight fullBare, ColdRotation.Fight lowBare)
		{
			this(full, low, fullBare, lowBare, new HashMap<>());
		}

		/**
		 * @param mp the MP the bot has now
		 * @param pet whether its servitor is out (a summoner with crystals and no verdict against it)
		 * @return the fight it can afford, with or without its servitor
		 */
		public ColdRotation.Fight at(double mp, boolean pet)
		{
			return pet ? at(mp) : ((mp >= fullBare.mpUsed()) ? fullBare : lowBare);
		}

		/**
		 * @param mp the MP the bot has now
		 * @return the fight it can afford: the full rotation when its MP covers what that fight spends, else the one from its reserve
		 */
		public ColdRotation.Fight at(double mp)
		{
			return (mp >= full.mpUsed()) ? full : low;
		}
	}

	private final Player _body;
	private final ColdRotation.Shots _shots;
	private final Map<Integer, Row> _rows;
	private final boolean _ownsBody;
	private final boolean _healer;

	/**
	 * @param body the bot's unspawned body (owned by this table: {@link #close()} releases it)
	 * @param shots the shots it has charged
	 */
	public ColdMatchup(Player body, ColdRotation.Shots shots)
	{
		this(body, shots, new HashMap<>());
	}

	/**
	 * @param body the bot's unspawned body (owned by this table: {@link #close()} releases it)
	 * @param shots the shots it has charged
	 * @param rows the rows already made for the same class, level, skills, gear and shots (shared across spans and bots; new rows are added to it)
	 */
	public ColdMatchup(Player body, ColdRotation.Shots shots, Map<Integer, Row> rows)
	{
		this(body, shots, rows, true);
	}

	/**
	 * @param body the bot's unspawned body
	 * @param shots the shots it has charged
	 * @param rows the rows already made for the same class, level, skills, gear and shots
	 * @param ownsBody whether {@link #close()} releases the body (false for a body kept in a shared cache)
	 */
	public ColdMatchup(Player body, ColdRotation.Shots shots, Map<Integer, Row> rows, boolean ownsBody)
	{
		_body = body;
		_shots = shots;
		_rows = rows;
		_ownsBody = ownsBody;
		boolean healer = false;
		for (Skill skill : body.getAllSkills())
		{
			healer |= !skill.isPassive() && !skill.isDebuff() && skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL);
		}
		_healer = healer;
	}

	/** @return the bot's body */
	public Player body()
	{
		return _body;
	}

	/**
	 * @param npcId a monster type at the bot's spot
	 * @return its row, made the first time it is asked for (null for an unknown template)
	 */
	public Row row(int npcId)
	{
		final Row known = _rows.get(npcId);
		if (known != null)
		{
			return known;
		}
		return keepingBody(() -> _rows.computeIfAbsent(npcId, id ->
		{
			final Monster mob = ColdBody.monster(id);
			if (mob == null)
			{
				return null;
			}
			final ColdRotation.Fight full = ColdRotation.fight(_body, mob, _body.getMaxMp(), 0, _shots, true);
			final ColdRotation.Fight low = ColdRotation.fight(_body, mob, _body.getMaxMp() * LOW_MP_SHARE, 0, _shots, true);
			if (full.pet() == null)
			{
				return new Row(full, low, full, low); // not a summoner: no servitor either way
			}
			final ColdRotation.Fight fullBare = ColdRotation.fight(_body, mob, _body.getMaxMp(), 0, _shots, false);
			final ColdRotation.Fight lowBare = ColdRotation.fight(_body, mob, _body.getMaxMp() * LOW_MP_SHARE, 0, _shots, false);
			return new Row(full, low, fullBare, lowBare);
		}));
	}

	/**
	 * FPC-623: makes rows or packs without changing the body's HP, MP or death: each measuring fight plays on this same body and leaves it at its
	 * end, which the hunt's fight check then read as the bot's own HP (433 fights judged against 1 HP in a tester's log).
	 * @param build what plays the measuring fights
	 * @return what it made
	 */
	private <T> T keepingBody(java.util.function.Supplier<T> build)
	{
		final boolean dead = _body.isDead();
		final double hp = _body.getCurrentHp();
		final double mp = _body.getCurrentMp();
		try
		{
			return build.get();
		}
		finally
		{
			if (!dead)
			{
				if (_body.isDead())
				{
					_body.setDead(false);
				}
				_body.setCurrentHp(hp);
				_body.setCurrentMp(mp);
			}
		}
	}

	/**
	 * A pulled pack of this monster type (step 3's packs, 3.0's items 10F and 7D): it fights them together from full MP,
	 * its area skills hitting them all.
	 * @param npcId the monster type
	 * @param size how many it pulled (2 or more; 1 is the row's own fight)
	 * @param pet whether its servitor and cubics are out (it has crystals and no verdict against them)
	 * @return the pack's fight, made once (null for an unknown template)
	 */
	public ColdRotation.Fight pack(int npcId, int size, boolean pet)
	{
		final Row row = row(npcId);
		if (row == null)
		{
			return null;
		}
		if (size <= 1)
		{
			return pet ? row.full() : row.fullBare();
		}
		final int key = (size * 2) + (pet ? 1 : 0);
		final ColdRotation.Fight known = row.packs().get(key);
		return (known != null) ? known : keepingBody(() -> row.packs().computeIfAbsent(key, k -> ColdRotation.fight(_body, ColdBody.monster(npcId), _body.getMaxMp(), 0, _shots, pet, size)));
	}

	/** @return the HP percent its potions kick in at */
	public int potionPercent()
	{
		return _healer ? HEALER_POTION_PERCENT : POTION_PERCENT;
	}

	/**
	 * The potions a fight makes it drink and what they give back, as expected values: it drinks once its HP is under the
	 * threshold, one potion every 10 s, each healing its power a second for its time (or to the fight's end).
	 * @param potionItem the potion it carries (0 for none)
	 * @param carried how many it has
	 * @param startHp the HP it starts the fight with
	 * @param maxHp its max HP
	 * @param fight the fight
	 * @return [potions drunk, HP they give back]
	 */
	public double[] potions(int potionItem, long carried, double startHp, double maxHp, ColdRotation.Fight fight)
	{
		final double[] heal = potionHeal(potionItem);
		if ((heal == null) || (carried <= 0) || (fight.ms() <= 0))
		{
			return new double[2];
		}
		final double threshold = (potionPercent() / 100.0) * maxHp;
		final double net = fight.hpTaken() - fight.hpHealed();
		if ((startHp - net) >= threshold)
		{
			return new double[2]; // it never gets that low
		}
		// When it crosses the threshold (damage taken evenly over the fight), the rest of the fight is spent drinking.
		final double fightS = fight.ms() / 1000.0;
		final double crossS = (startHp <= threshold) ? 0 : (fightS * ((startHp - threshold) / Math.max(1, net)));
		final double drinkingS = Math.max(0, fightS - crossS);
		final double drunk = Math.min(carried, Math.ceil(drinkingS / POTION_REUSE_S));
		final double given = Math.min(drunk * heal[0] * heal[1], heal[0] * drinkingS);
		return new double[]
		{
			drunk,
			given
		};
	}

	/**
	 * The chance the fight kills it: the fight's damage is a sum of hits with a mean and a spread (step 4), against the
	 * HP it starts with plus its heals and potions. There is no death-rate constant.
	 * @param startHp the HP it starts with
	 * @param fight the fight
	 * @param potionHeal what potions give back during it
	 * @return the death chance
	 */
	public static double deathChance(double startHp, ColdRotation.Fight fight, double potionHeal)
	{
		final double room = (startHp + fight.hpHealed() + potionHeal) - fight.hpTaken();
		final double sd = Math.sqrt(Math.max(0, fight.hpVariance()));
		if (sd <= 0)
		{
			return (room <= 0) ? 1.0 : 0.0;
		}
		return 1.0 - normalCdf(room / sd);
	}

	/** @return the standard normal CDF (Abramowitz-Stegun 26.2.17, error under 1e-7) */
	static double normalCdf(double z)
	{
		if (z < -8)
		{
			return 0;
		}
		if (z > 8)
		{
			return 1;
		}
		final double t = 1 / (1 + (0.2316419 * Math.abs(z)));
		final double d = 0.3989422804014327 * Math.exp((-z * z) / 2);
		final double p = d * t * (0.319381530 + (t * (-0.356563782 + (t * (1.781477937 + (t * (-1.821255978 + (t * 1.330274429))))))));
		return (z >= 0) ? (1 - p) : p;
	}

	/** @return [HP a second, seconds] of a potion's HealOverTime (read from its item skill), or null */
	static double[] potionHeal(int itemId)
	{
		final ItemTemplate item = (itemId > 0) ? ItemData.getInstance().getTemplate(itemId) : null;
		if ((item == null) || (item.getSkills() == null))
		{
			return null;
		}
		for (SkillHolder holder : item.getSkills())
		{
			final Skill skill = holder.getSkill();
			if (skill == null)
			{
				continue;
			}
			for (AbstractEffect effect : ColdHits.general(skill))
			{
				if (effect.getClass().getSimpleName().equals("HealOverTime"))
				{
					try
					{
						final java.lang.reflect.Field field = effect.getClass().getDeclaredField("_power");
						field.setAccessible(true);
						return new double[]
						{
							((Number) field.get(effect)).doubleValue(),
							Math.max(1, skill.getAbnormalTime())
						};
					}
					catch (ReflectiveOperationException | RuntimeException e)
					{
						return null;
					}
				}
			}
		}
		return null;
	}

	@Override
	public void close()
	{
		if (_ownsBody)
		{
			_body.disposeDetached();
		}
	}
}
