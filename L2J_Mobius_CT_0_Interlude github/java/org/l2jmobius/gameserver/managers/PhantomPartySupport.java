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
package org.l2jmobius.gameserver.managers;

import static org.l2jmobius.gameserver.managers.PhantomPartyManager.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.PetSkillData;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.instancezone.Instance;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.ModuleSupport;
import org.l2jmobius.gameserver.modules.SupportBand;

/** Healing, buffing, cleansing, recharge, songs, cubics, servitors and resurrection by party phantoms. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartySupport
{
	/** How near a raid a cast is seen by it (Creature's skill see: "Mobs in range 1000 see spell"), for the Raid Curse hold (FPC-516). */
	private static final int RAID_CURSE_CAST_RANGE = 1000;

	private final PhantomPartyManager _mgr;

	PhantomPartySupport(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	/**
	 * True if {@code party} still has a living member that can cast Resurrection (skill {@link PhantomPartyManager#RES_SKILL_ID}) itself -
	 * the natural rezzer, human or phantom. A scroll-carrier only steps in when this is {@code false}, so the scroll
	 * stays a genuine last resort and the healer keeps doing the rezzing whenever one is up.
	 */
	boolean partyHasLiveSkillRezzer(Party party)
	{
		if (party == null)
		{
			return false;
		}
		for (Player member : party.getMembers())
		{
			if (!member.isDead() && (member.getKnownSkill(RES_SKILL_ID) != null))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Fallback rez with a Scroll of Resurrection (item {@link PhantomPartyManager#RES_SCROLL_ID} -> skill 2014), for a party that has no
	 * living natural rezzer. Every recruit carries a small stack (see {@code PhantomManager} gear-up). Prefers a real
	 * Resurrection whenever the party still has one alive; only an all-DPS group, or one whose healer is also down,
	 * ever burns a scroll. Reuses {@link #findResTarget} and the shared {@link PhantomBuffs} claim so exactly one
	 * phantom raises a given corpse. The claim is held across the scroll's long cast so a second scroll is never spent
	 * on the same body.
	 * @return {@code true} if the phantom committed this tick to closing on, or scroll-rezzing, a corpse
	 */
	boolean tryScrollRez(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if ((owner == null) || npc.isDead() || npc.isCastingNow())
		{
			return false;
		}
		final Party party = homeParty(state);
		if ((party == null) || partyHasLiveSkillRezzer(party))
		{
			return false; // a natural rezzer is up (or will be, once raised) - leave the scrolls in the bag
		}
		final Item scroll = npc.getInventory().getItemByItemId(RES_SCROLL_ID);
		if (scroll == null)
		{
			return false; // out of scrolls
		}
		final Player corpse = findResTarget(state, now); // a fallen human first, then a bot member; honours the claim
		if (corpse == null)
		{
			return false;
		}
		if (npc.calculateDistance2D(corpse) > RES_SCROLL_CAST_RANGE)
		{
			// Close to scroll range first (skill 2014 reaches 400); the cast lands on a later tick once in range.
			if (!npc.isMoving())
			{
				npc.setRunning();
				npc.getAI().setIntention(Intention.MOVE_TO, new Location(corpse.getX(), corpse.getY(), corpse.getZ()));
			}
			return true;
		}
		if (!readyToCast(npc))
		{
			return true; // getting up first; the scroll cast lands on the next tick
		}
		if (!PhantomBuffs.claimRes(corpse.getObjectId(), npc.getObjectId(), RES_SCROLL_CLAIM_MS))
		{
			return false; // a different rezzer already has this corpse
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		if (handler == null)
		{
			return false;
		}
		_mgr.dbg("SCROLL-RES " + npc.getName() + " rezzing " + _mgr.roleLabel(corpse) + " '" + corpse.getName() + "'");
		npc.setTarget(corpse); // skill 2014 targets PC_BODY, and the item handler checks the skill condition against the current target
		handler.onItemUse(npc, scroll, false);
		return true;
	}

	/** Keeps a crystal stock for the summon skills. No actor, so the loot tracker never sees it (as with knight cubics). */
	/**
	 * Whether a servitor buff would land: the pet does not have it, and no buff in its slot holds an abnormal level it would not beat
	 * (EffectList: a buff only replaces one of greater or equal abnormal level). Without the slot check a summoner whose pet holds a stronger
	 * buff of the same kind recasts the weaker one forever.
	 * @param pet the servitor
	 * @param buff the owner's servitor buff
	 * @return whether casting it changes anything
	 */
	static boolean servitorBuffLands(Summon pet, Skill buff)
	{
		if (pet.isAffectedBySkill(buff.getId()))
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.skill.BuffInfo held = buff.getAbnormalType().isNone() ? null : pet.getEffectList().getBuffInfoByAbnormalType(buff.getAbnormalType());
		return (held == null) || (buff.getAbnormalLevel() >= held.getSkill().getAbnormalLevel());
	}

	static void stockServitorCrystals(Player npc)
	{
		if (PhantomManager.livingBuysCrystals() && PhantomManager.getInstance().isLivingPopulation(npc))
		{
			return; // a Living Population summoner carries the crystals it bought (cold sim 4.0); nobody tops it up
		}
		if (PhantomManager.getInstance().isCompanion(npc))
		{
			return; // FPC-409: a companion is a real saved character; it summons only with the crystals it carries
		}
		for (int itemId : PhantomServitorRules.CRYSTAL_ITEMS)
		{
			if (npc.getInventory().getInventoryItemCount(itemId, -1) < SERVITOR_CRYSTAL_LOW)
			{
				npc.getInventory().addItem(ItemProcessType.REWARD, itemId, SERVITOR_CRYSTAL_STOCK, null, null);
			}
		}
	}

	/**
	 * Summoner upkeep. With no servitor out and nothing hitting the member, calls the strongest servitor it can afford.
	 * With one out, heals it when hurt, and (out of a fight) recharges it and keeps its shields and haste up.
	 * @return {@code true} if the member is busy with a cast this tick
	 */
	boolean maintainServitor(Member state)
	{
		final Player npc = state.npc;
		if (!npc.getPlayerClass().isSummoner() || npc.isDead())
		{
			return false;
		}
		final Summon pet = npc.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead() && pet.isCastingNow() && (pet.getLastSkillCast() != null) && !pet.getLastSkillCast().hasNegativeEffect())
		{
			return true; // passive hold/pull ticks must let beneficial pet casts finish; explicit Stop still cancels them
		}
		if (npc.isCastingNow())
		{
			return false;
		}
		final boolean busy = npc.isAttackingNow() || underAttack(npc);
		if (pet == null)
		{
			if (busy)
			{
				return false;
			}
			stockServitorCrystals(npc);
			final int summonId = PhantomServitorRules.pickSummon(id -> canCastSupportSkill(npc, npc.getKnownSkill(id), npc));
			if (summonId == 0)
			{
				return false; // none learned yet, on reuse, or short of MP: retried on a later tick
			}
			if (!readyToCast(npc))
			{
				return true;
			}
			npc.setTarget(npc);
			return castManaged(state, npc.getKnownSkill(summonId));
		}
		if (!pet.isServitor() || pet.isDead())
		{
			return false;
		}
		if ((state.buffedPetOid != pet.getObjectId()) && !PhantomManager.getInstance().isLivingPopulation(npc) && !PhantomManager.getInstance().isCompanion(npc))
		{
			// A Living Population bot's or an .alt companion's servitor gets only the buffs that are cast on it (no free kit, FPC-411).
			state.buffedPetOid = pet.getObjectId();
			PhantomBuffs.applyFullBuffsToServitor(pet); // same kit a spawned phantom gets, for every new servitor
		}
		final long now = System.currentTimeMillis();
		if (((now - state.lastServitorSkillAt) >= PhantomServitorRules.SERVITOR_SKILL_GAP_MS) && tryServitorUtility(pet, null, false))
		{
			state.lastServitorSkillAt = now;
			return true;
		}
		final Skill heal = npc.getKnownSkill(PhantomServitorRules.SERVITOR_HEAL);
		if (PhantomServitorRules.servitorNeedsHeal(pet.getCurrentHpPercent()) && canCastSupportSkill(npc, heal, pet) && readyToCast(npc))
		{
			npc.setTarget(pet);
			return castManaged(state, heal);
		}
		if (busy)
		{
			return false;
		}
		final Skill recharge = npc.getKnownSkill(PhantomServitorRules.SERVITOR_RECHARGE);
		if (PhantomServitorRules.servitorNeedsRecharge(pet.getCurrentMpPercent()) && canCastSupportSkill(npc, recharge, pet) && readyToCast(npc))
		{
			npc.setTarget(pet);
			return castManaged(state, recharge);
		}
		for (int buffId : PhantomServitorRules.SERVITOR_BUFFS)
		{
			final Skill buff = npc.getKnownSkill(buffId);
			if ((buff != null) && servitorBuffLands(pet, buff) && canCastSupportSkill(npc, buff, pet) && readyToCast(npc))
			{
				npc.setTarget(pet);
				return castManaged(state, buff);
			}
		}
		return false;
	}

	/**
	 * Sends the member's servitor or pet at its focus. A servitor also uses one of its own damage skills now and then.
	 * A pet (an .alt's wolf, hatchling or strider) used to be left out, so it only followed in assist and camp mode
	 * while free hunt (AutoPlay) sent it in.
	 */
	void commandServitor(Member state, Monster focus)
	{
		final Summon pet = state.npc.getSummon();
		if ((pet == null) || pet.isDead() || (focus == null) || focus.isDead() || pet.isCastingNow())
		{
			return;
		}
		if (!mayAttack(pet, state.npc))
		{
			return;
		}
		if ((pet.getAI().getIntention() != Intention.ATTACK) || (pet.getAI().getAttackTarget() != focus))
		{
			pet.doSummonAttack(focus);
		}
		if (!pet.isServitor())
		{
			return; // a pet fights with its normal attack only
		}
		final long now = System.currentTimeMillis();
		if ((now - state.lastServitorSkillAt) < PhantomServitorRules.SERVITOR_SKILL_GAP_MS)
		{
			return;
		}
		if (tryServitorUtility(pet, focus, false))
		{
			state.lastServitorSkillAt = now;
			return;
		}
		for (Skill skill : PetSkillData.getInstance().getKnownSkills(pet))
		{
			if (!skill.isPassive() && skill.isDamage() && !pet.isSkillDisabled(skill) && (pet.getCurrentMp() >= skill.getMpConsume()))
			{
				pet.setTarget(focus);
				if (pet.useMagic(skill, false, false))
				{
					state.lastServitorSkillAt = now;
					return;
				}
			}
		}
	}

	/**
	 * Drinks the attack speed or casting speed potions the member carries, when one beats what holds that slot (Haste,
	 * Chant of Fury, Acumen, a potion drunk earlier). See {@link PhantomCombatPotions}.
	 */
	void drinkCombatPotions(Member state)
	{
		final Player npc = state.npc;
		// The same state checks UseItem makes for a player: potions are a simultaneous cast, which skips Player.useMagic's own.
		if (npc.isDead() || npc.isAlikeDead() || npc.isInsideZone(ZoneId.PEACE) || npc.isStunned() || npc.isParalyzed() || npc.isSleeping() || npc.isAfraid())
		{
			return;
		}
		final boolean physical = PhantomManager.usesPhysicalAttacks(npc, state.role.mage);
		final boolean caster = state.role.mage;
		final List<Integer> ids = PhantomCombatPotions.pick(physical, caster, heldLevel(npc, AbnormalType.ATTACK_TIME_DOWN), heldLevel(npc, AbnormalType.CASTING_TIME_DOWN), id ->
		{
			final Item potion = npc.getInventory().getItemByItemId(id);
			return (potion != null) && (potion.getCount() > 0) && (potion.getEtcItem() != null) && (npc.getItemRemainingReuseTime(potion.getObjectId()) <= 0);
		});
		for (int id : ids)
		{
			final Item potion = npc.getInventory().getItemByItemId(id);
			final IItemHandler handler = ((potion == null) || !npc.getInventory().canManipulateWithItemId(id) || !potion.getTemplate().checkCondition(npc, npc, false)) ? null : ItemHandler.getInstance().getHandler(potion.getEtcItem());
			if (handler != null)
			{
				_mgr.dbg("POTION " + npc.getName() + " drinks " + potion.getName());
				if (handler.onItemUse(npc, potion, false) && (potion.getReuseDelay() > 0))
				{
					npc.addTimeStampItem(potion, potion.getReuseDelay()); // the item's own reuse, as UseItem records it for a player
				}
			}
		}
	}

	/** @return the abnormal level of the effect holding {@code type} on {@code npc}, 0 when none does */
	private static int heldLevel(Player npc, AbnormalType type)
	{
		final BuffInfo info = npc.getEffectList().getBuffInfoByAbnormalType(type);
		return (info == null) ? 0 : info.getSkill().getAbnormalLevel();
	}

	/** Use support servitors' native abilities, with hostile focus already authorized by the caller. */
	static boolean tryServitorUtility(Summon pet, Creature focus, boolean forceUse)
	{
		if ((pet == null) || !pet.isServitor() || pet.isDead() || pet.isCastingNow() || (pet.getOwner() == null) || pet.getOwner().isAlikeDead())
		{
			return false;
		}
		final List<Skill> skills = PetSkillData.getInstance().getKnownSkills(pet);
		// Heal and matching cures take priority over buffs, then the targeted Nightshade curse.
		for (int id : new int[] { 4707, 4701, 4704, 4699, 4700, 4702, 4703, 4705 })
		{
			for (Skill skill : skills)
			{
				if ((skill.getId() != id) || skill.isPassive() || pet.isSkillDisabled(skill))
				{
					continue;
				}
				final WorldObject target = servitorUtilityTarget(pet, skill, focus);
				if ((target != null) && skill.checkCondition(pet, target, false) && pet.checkDoCastConditions(skill))
				{
					pet.setTarget(target);
					if (pet.useMagic(skill, (id == 4705) && forceUse, false))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	private static WorldObject servitorUtilityTarget(Summon pet, Skill skill, Creature focus)
	{
		final int id = skill.getId();
		if (id == 4705)
		{
			return ((focus != null) && !focus.isAlikeDead() && (focus.getInstanceId() == pet.getInstanceId()) && !hasServitorSlot(focus, AbnormalType.DEBUFF_NIGHTSHADE)) ? focus : null;
		}
		final Player owner = pet.getOwner();
		final List<Player> friends = new ArrayList<>();
		friends.add(owner);
		if (owner.getParty() != null)
		{
			for (Player member : owner.getParty().getMembers())
			{
				if (member != owner)
				{
					friends.add(member);
				}
			}
		}
		final int range = (id == 4707) ? skill.getCastRange() : skill.getAffectRange();
		friends.removeIf(friend -> friend.isAlikeDead() || (friend.getInstanceId() != pet.getInstanceId()) || !Skill.addCharacter(pet, friend, range, false));
		if (id == 4707)
		{
			return friends.stream().filter(friend -> friend.getCurrentHpPercent() < 60).min(java.util.Comparator.comparingDouble(Player::getCurrentHpPercent)).orElse(null);
		}
		if ((id == 4701) || (id == 4704))
		{
			final Set<AbnormalType> slots = (id == 4701)
				? EnumSet.of(AbnormalType.ATTACK_TIME_UP, AbnormalType.HIT_DOWN, AbnormalType.PA_DOWN)
				: EnumSet.of(AbnormalType.SLEEP, AbnormalType.ROOT_MAGICALLY, AbnormalType.STUN, AbnormalType.PARALYZE, AbnormalType.SILENCE);
			return friends.stream().anyMatch(friend -> friend.getEffectList().getDebuffs().stream().anyMatch(info -> slots.contains(info.getSkill().getAbnormalType()))) ? pet : null;
		}
		final AbnormalType slot = ((id == 4699) || (id == 4700)) ? AbnormalType.BUFF_QUEEN_OF_CAT : AbnormalType.BUFF_UNICORN_SERAPHIM;
		if (friends.isEmpty() || friends.stream().allMatch(friend -> hasServitorSlot(friend, slot)))
		{
			return null; // these alternatives share a native slot; never alternate them on a buffed party
		}
		int preferred = (slot == AbnormalType.BUFF_QUEEN_OF_CAT) ? 4699 : (friends.stream().anyMatch(friend -> friend.getCurrentMpPercent() < 70) ? 4702 : 4703);
		for (Player friend : friends)
		{
			for (BuffInfo info : friend.getEffectList().getBuffs())
			{
				if (info.getSkill().getAbnormalType() == slot)
				{
					preferred = info.getSkill().getId(); // preserve the current party variant when filling missing buffs
				}
			}
		}
		final int chosen = preferred;
		return ((id == chosen) || PetSkillData.getInstance().getKnownSkills(pet).stream().noneMatch(known -> known.getId() == chosen)) ? pet : null;
	}

	private static boolean hasServitorSlot(Creature creature, AbnormalType slot)
	{
		return creature.getEffectList().getEffects().stream().anyMatch(info -> info.getSkill().getAbnormalType() == slot);
	}

	/** New preparation/upkeep paths must obey native resources and XML conditions, including initial MP. */
	static boolean canCastSupportSkill(Player npc, Skill skill, WorldObject target)
	{
		return (skill != null) && !npc.isDead() && !npc.isSkillDisabled(skill)
			&& ((skill.getId() != PhantomServitorRules.SUMMON_FRIEND) || ((target instanceof Player) && canSummonFriendTarget(npc, (Player) target)))
			&& skill.checkCondition(npc, target, false) && npc.checkDoCastConditions(skill);
	}

	/** Preflight the native CallPc effect's completion gates before spending its 450-second reuse. */
	static boolean canSummonFriendTarget(Player caster, Player target)
	{
		if ((target == caster) || target.isAlikeDead() || target.isInStoreMode() || target.isRooted() || target.isInCombat()
			|| target.isInOlympiadMode() || Olympiad.getInstance().isRegisteredInComp(target) || target.isFestivalParticipant()
			|| target.isOnEvent() || target.inObserverMode() || target.isInsideZone(ZoneId.NO_SUMMON_FRIEND) || target.isInsideZone(ZoneId.JAIL))
		{
			return false;
		}
		if (caster.getInstanceId() > 0)
		{
			final Instance instance = InstanceManager.getInstance().getInstance(caster.getInstanceId());
			if (!GeneralConfig.ALLOW_SUMMON_IN_INSTANCE || (instance == null) || !instance.isSummonAllowed())
			{
				return false;
			}
		}
		if (caster.isIn7sDungeon())
		{
			final SevenSigns signs = SevenSigns.getInstance();
			final int cabal = signs.getPlayerCabal(target.getObjectId());
			return signs.isSealValidationPeriod() ? (cabal == signs.getCabalHighestScore()) : (cabal != SevenSigns.CABAL_NULL);
		}
		return true;
	}

	/** Owner standdown must also stop the independently driven servitor. */
	static void stopServitorCombat(Player npc)
	{
		final Summon pet = npc.getSummon();
		if (pet != null)
		{
			pet.abortAttack();
			pet.abortCast();
			pet.setTarget(null);
			pet.getAI().setIntention(Intention.IDLE);
		}
	}

	/**
	 * Knight cubic upkeep. Walks the member's wanted list (at most its Cubic Mastery limit) and summons the first cubic
	 * that is not out. Plain upkeep waits until nothing is hitting the knight, since the 6s cast mid-pull would leave
	 * the party untanked; a cubic the leader just asked for is summoned at once. Cubics act on their own once out
	 * (stock {@link Cubic} tasks), so nothing else is needed here.
	 * @return {@code true} if the member is busy with a summon this tick
	 */
	boolean maintainCubics(Member state)
	{
		final Player npc = state.npc;
		final List<Integer> wanted = wantedCubics(state);
		if (wanted.isEmpty())
		{
			return false;
		}
		// A recruited phantom's D crystals are topped up; a Living Population knight carries what it bought (cold sim 4.0).
		// FPC-409: a companion is a real saved character, so it never gets free crystals either.
		final boolean freeCrystals = !(PhantomManager.livingBuysCrystals() && PhantomManager.getInstance().isLivingPopulation(npc)) && !PhantomManager.getInstance().isCompanion(npc);
		return summonMissingCubic(npc, wanted, state.urgentCubic, npc.isAttackingNow() || underAttack(npc), freeCrystals, skillId ->
		{
			if (state.urgentCubic == skillId)
			{
				state.urgentCubic = 0;
			}
		}, skill -> castManaged(state, skill));
	}

	/**
	 * Summons the first wanted cubic that is not out (the body of {@link #maintainCubics}, shared with the Living Population hunters, PhantomManager.tendHunterCubics).
	 * @param npc the caster
	 * @param wanted its wanted cubic summon skills, in order (at most {@link #cubicLimit} of them count)
	 * @param urgent the summon the leader just asked for, 0 for none: it is cast even while something is hitting the caster
	 * @param busy something is hitting the caster or it is attacking: plain upkeep waits
	 * @param freeCrystals a recruited member's D crystals are topped up for free when it runs short; a Living Population hunter or an .alt companion carries what it has, and waits without them
	 * @param present called with each wanted cubic found already out
	 * @param cast casts the summon (the target is set to the caster first); its result is not read, as before
	 * @return {@code true} if the caster is busy with a summon this tick
	 */
	static boolean summonMissingCubic(Player npc, List<Integer> wanted, int urgent, boolean busy, boolean freeCrystals, IntConsumer present, Predicate<Skill> cast)
	{
		final int limit = cubicLimit(npc);
		int slot = 0;
		for (int skillId : wanted)
		{
			if (slot++ >= limit)
			{
				break;
			}
			if (npc.getCubicById(CUBIC_BY_SKILL.get(skillId)) != null)
			{
				present.accept(skillId);
				continue;
			}
			if (busy && (urgent != skillId))
			{
				continue;
			}
			final Skill skill = npc.getKnownSkill(skillId);
			if (!castable(npc, skill))
			{
				continue; // on reuse or short of MP - retried on a later tick
			}
			final boolean lacksCrystals = npc.getInventory().getInventoryItemCount(CUBIC_CRYSTAL_ID, -1) < skill.getItemConsumeCount();
			if (lacksCrystals && !freeCrystals)
			{
				continue; // out of crystals: it buys more in town (ColdLife.buyCrystals)
			}
			if (!readyToCast(npc))
			{
				return true; // stand up first; the summon lands next tick
			}
			// Free a slot held by a cubic the leader swapped out, so the stock summon doesn't evict a random wanted one.
			if (npc.getCubics().size() >= limit)
			{
				for (Integer held : new ArrayList<>(npc.getCubics().keySet()))
				{
					if (!isWantedCubic(wanted, held))
					{
						dismissCubic(npc, held);
						break;
					}
				}
			}
			if (lacksCrystals)
			{
				// No actor: an actor fires ON_PLAYER_ITEM_ADD, which the loot tracker would record, so "return loot"
				// would hand the leader the knight's summoning crystals.
				npc.getInventory().addItem(ItemProcessType.REWARD, CUBIC_CRYSTAL_ID, CUBIC_CRYSTAL_STOCK, null, null);
			}
			npc.setTarget(npc);
			cast.test(skill);
			return true;
		}
		return false;
	}

	/** The member's wanted cubic list, created on first use with just its core cubic (or its level 40 one before 43). */
	List<Integer> wantedCubics(Member state)
	{
		synchronized (state)
		{
			if (state.cubics == null)
			{
				state.cubics = new CopyOnWriteArrayList<>();
				final int first = coreOrFirstCubic(state.npc);
				if (first != 0)
				{
					state.cubics.add(first);
				}
			}
			return state.cubics;
		}
	}

	/** The knight's core cubic (Life / Vampiric), else its level 40 cubic (Storm / Phantom), else 0 for a non-knight. */
	static int coreOrFirstCubic(Player npc)
	{
		return PhantomServitorRules.coreCubic(skillId -> npc.getKnownSkill(skillId) != null);
	}

	/** How many cubics the member may have out at once (Cubic Mastery: 1, then 2 at 43, then 3 at 55). */
	static int cubicLimit(Player npc)
	{
		return Math.max(1, npc.getStat().getMaxCubicCount());
	}

	private static boolean isWantedCubic(List<Integer> wanted, int cubicId)
	{
		for (int skillId : wanted)
		{
			if (CUBIC_BY_SKILL.get(skillId) == cubicId)
			{
				return true;
			}
		}
		return false;
	}

	/** Removes a cubic the same way the stock summon does when it replaces one. */
	static void dismissCubic(Player npc, int cubicId)
	{
		final Cubic cubic = npc.getCubicById(cubicId);
		if (cubic != null)
		{
			cubic.stopAction();
			cubic.cancelDisappear();
			npc.getCubics().remove(cubicId);
			npc.broadcastUserInfo();
		}
	}

	/** {@code true} if another partied member of the same leader knows this cubic summon. */
	boolean partyKnightKnows(Member state, int skillId)
	{
		for (Member other : _mgr._members.values())
		{
			if ((other != state) && (other.owner == state.owner) && other.partied && (other.npc.getKnownSkill(skillId) != null))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * SWS/BD song/dance upkeep. First honours any explicit by-name request ({@link Member#pendingSong}); otherwise
	 * resolves the member's rotation once (the role's priority list filtered to what it actually knows, capped at its
	 * music-pool share by {@link #songRotationCap}); then each tick the first song that has fully lapsed on the member
	 * itself is recast on the party (it waits for the cycle to die rather than refreshing early, to save mana). Below
	 * 2nd class (no songs known yet) this costs nothing after the first lookup.
	 * @return {@code true} if a song is mid-cast or was just fired - the caller skips fighting this tick
	 */
	boolean maintainSongs(Member state)
	{
		if ((state.role != PartyRole.SINGER) && (state.role != PartyRole.DANCER))
		{
			return false;
		}
		final Player npc = state.npc;
		if (npc.isCastingNow())
		{
			return true; // a song is mid-cast - don't clobber it with an attack intention
		}
		if (holdForRaidCurse(state))
		{
			return false; // no song or dance near a raid that would curse it (FPC-516)
		}
		// On-demand SPECIFIC song/dance ("dance of fire pls"): cast it now, in or out of combat, even if it's outside
		// the auto rotation. Handled before the fight-time gate so a named request lands while resting too.
		if (state.pendingSong != null)
		{
			final Skill song = state.pendingSong;
			if (castable(npc, song))
			{
				if (!readyToCast(npc))
				{
					return true; // stand up first; cast next tick (pendingSong kept so the order isn't lost)
				}
				npc.setTarget(npc);
				if (castManaged(state, song))
				{
					state.pendingSong = null;
				}
				return true;
			}
			state.pendingSong = null; // can't cast it right now (out of MP / disabled / dancer without duals) - drop it
		}
		if (!state.songsLookedUp)
		{
			state.songsLookedUp = true;
			state.songs = resolveSongs(state);
			state.songQueue = null; // a new rotation starts a new cycle
		}
		if ((state.songs == null) || state.songs.isEmpty())
		{
			return false;
		}
		// Songs/dances are FIGHT-time only: 2-minute effects kept up outside combat just drain the singer's MP
		// for nothing (the Ruell run's SWS walked to the boss singing and arrived at 0% MP, then never sang in
		// the fight). Out of combat the rotation runs only on an explicit "sing"/"dance" order from the player.
		// The leader can also switch them off for fights ("no songs" / "no dances"); an order still sings once (FPC-615).
		if (!state.songsRequested && (musicOff(state) || (!npc.isInCombat() && !((state.owner != null) && state.owner.isInCombat()) && !_mgr.raidEngaged(state))))
		{
			state.songQueue = null; // the fight is over (or music is off): the next fight starts a fresh cycle
			return false;
		}
		// A song reaches only the party around the singer: with nobody near it would burn MP on the singer alone. An
		// order is kept and sung once the party is back in reach (FPC-615).
		if (!partyNearSinger(state))
		{
			traceOrder(state, "songs held: nobody of the party within " + SONG_REACH);
			return false;
		}
		if (state.songQueue == null)
		{
			// An order ("sing" / "songs pls" / "dance" / a set change) sings the whole rotation again now, even mid-fight
			// while the old songs still run: the leader asks when the party lacks them (FPC-614). On its own the singer
			// waits for the whole cycle to lapse before it sings the next one, rather than recasting each song the
			// moment it lapses; letting the cycle die first keeps a music class's mana drain low (FPC-615).
			if (!state.songsRequested)
			{
				for (Skill song : state.songs)
				{
					if (npc.getEffectList().getBuffInfoBySkillId(song.getId()) != null)
					{
						return false; // part of the cycle still runs
					}
				}
			}
			// Each cycle picks its songs again, so a party that changed makeup since the last cycle gets the songs it needs now.
			final List<Skill> fresh = resolveSongs(state);
			if ((fresh == null) || fresh.isEmpty())
			{
				state.songs = fresh;
				state.songsRequested = false;
				return false;
			}
			state.songs = fresh;
			state.songQueue = new ArrayList<>(fresh);
			traceOrder(state, "new song cycle: " + songNames(state.songQueue));
		}
		for (Iterator<Skill> it = state.songQueue.iterator(); it.hasNext();)
		{
			final Skill song = it.next();
			if (npc.isSkillDisabled(song))
			{
				traceOrder(state, song.getName() + " waits: skill disabled (reuse " + npc.getSkillRemainingReuseTime(song.getReuseHashCode()) + " ms, allSkillsDisabled=" + npc.isAllSkillsDisabled() + ")");
				continue; // its short reuse is still running: keep it in the cycle and sing the next one first
			}
			if (!PhantomBuffPlans.groupAllowed(npc, song))
			{
				it.remove(); // a module stopped it for this cycle, for example so it does not replace a buff a player chose (FPC-654)
				traceOrder(state, song.getName() + " skipped: a module stopped it");
				continue;
			}
			// The real cost: every dance already running makes the next one dearer (DanceConsumeAdditionalMp), so a check on the
			// base cost let a dance through that the server then refused, and the order silently lost it (FPC-626).
			final int cost = npc.getStat().getMpConsume(song) + npc.getStat().getMpInitialConsume(song);
			if (npc.getCurrentMp() < cost)
			{
				traceOrder(state, song.getName() + " waits: mp " + (int) npc.getCurrentMp() + " < " + cost);
				if (state.songsRequested && !state.songMpWarned)
				{
					state.songMpWarned = true;
					_mgr.deliver(state, "low on mp, " + ((state.role == PartyRole.SINGER) ? "rest of the songs" : "rest of the dances") + " when it's back");
				}
				return false; // keep it and the rest of the round for when MP is back; fight meanwhile
			}
			it.remove();
			if (!readyToCast(npc))
			{
				state.songQueue.add(0, song); // getting up first; cast on the next tick
				traceOrder(state, song.getName() + " waits: standing up");
				return true;
			}
			npc.setTarget(npc);
			final boolean started = castManaged(state, song);
			final PhantomCombatController.Outcome outcome = (state.play == null) ? null : state.play.combat.lastOutcome();
			if (!started && (outcome != PhantomCombatController.Outcome.REJECTED))
			{
				state.songQueue.add(0, song); // not tried this tick (busy or waiting on the reaction floor): keep it, sing it next
			}
			if (PhantomOrderTrace.on())
			{
				PhantomOrderTrace.log(npc, (started ? "sang " : (outcome == PhantomCombatController.Outcome.REJECTED) ? "DROPPED, refused: " : "kept, not tried: ") + song.getName() + " (controller " + outcome + ", " + PhantomOrderTrace.doing(npc) + ", left " + state.songQueue.size() + ")");
			}
			return true;
		}
		if (!state.songQueue.isEmpty())
		{
			traceOrder(state, "only songs on reuse left: " + songNames(state.songQueue));
			return false; // only songs on reuse are left: fight meanwhile and sing them when they come back
		}
		if (PhantomOrderTrace.on() && state.songsRequested)
		{
			PhantomOrderTrace.log(npc, "song order finished");
		}
		state.songQueue = null;
		state.songsRequested = false; // the cycle (or the order) is sung
		return false;
	}

	private static String songNames(List<Skill> songs)
	{
		final StringBuilder sb = new StringBuilder();
		for (Skill song : songs)
		{
			if (sb.length() > 0)
			{
				sb.append(", ");
			}
			sb.append(song.getName());
		}
		return sb.toString();
	}

	/** {@code true} when the leader switched this member's fight songs (singer) or dances (dancer) off (FPC-615). */
	private boolean musicOff(Member state)
	{
		if (state.owner == null)
		{
			return false;
		}
		return ((state.role == PartyRole.SINGER) ? _mgr._songsOff : _mgr._dancesOff).contains(state.owner.getObjectId());
	}

	/**
	 * {@code true} when someone the song helps is in its reach: the leader, or another member of the party, alive and
	 * within {@link #SONG_REACH}. A singer with no party (no leader) sings for itself as before.
	 */
	private boolean partyNearSinger(Member state)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if (owner == null)
		{
			return true;
		}
		if (!owner.isDead() && (npc.calculateDistance2D(owner) <= SONG_REACH))
		{
			return true;
		}
		for (Member other : _mgr._members.values())
		{
			if ((other != state) && (other.owner == owner) && (other.npc != null) && !other.npc.isDead() && (npc.calculateDistance2D(other.npc) <= SONG_REACH))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The songs/dances this member will keep running: its role's priority list (dancers feed the casters first in
	 * a mage-heavy comp), filtered to what it actually knows, capped at its share of the music pool (see
	 * {@link #songRotationCap}). A dancer holding anything but dual swords gets no rotation at all - every dance
	 * hard-requires equipped duals ({@code <using kind="DUAL"/>}), so trying would just wedge it in a rejected-cast
	 * loop instead of fighting.
	 */
	List<Skill> resolveSongs(Member state)
	{
		final Player npc = state.npc;
		final int[] priority;
		if (state.role == PartyRole.DANCER)
		{
			final Weapon weapon = npc.getActiveWeaponItem();
			if ((weapon == null) || (weapon.getItemType() != WeaponType.DUAL))
			{
				return null;
			}
			priority = switch (musicSet(state))
			{
				case MAGE -> DANCER_DANCES_MAGE_ONLY;
				case FIGHTER -> DANCER_DANCES_FIGHTER;
				default -> (partyCasterCount(state) >= 2) ? DANCER_DANCES_MAGE : DANCER_DANCES;
			};
		}
		else
		{
			priority = switch (musicSet(state))
			{
				case MAGE -> SINGER_SONGS_MAGE;
				case FIGHTER -> SINGER_SONGS_FIGHTER;
				default -> switch (PhantomPartyCommandRules.autoSingerSet(partyCasterCount(state), partyFighterCount(state)))
				{
					case MAGE -> SINGER_SONGS_MAGE;
					case FIGHTER -> SINGER_SONGS_FIGHTER;
					default -> SINGER_SONGS;
				};
			};
		}
		final int cap = songRotationCap(state);
		final List<Skill> songs = new ArrayList<>();
		for (int id : priority)
		{
			final Skill known = npc.getKnownSkill(id);
			if (known != null)
			{
				songs.add(known);
				if (songs.size() >= cap)
				{
					break;
				}
			}
		}
		return songs;
	}

	/**
	 * How many songs/dances this member keeps up automatically: its share of the target's
	 * {@value #MUSIC_POOL_SLOTS}-slot music pool (MaxDanceAmount). Songs and dances share that one pool and evict
	 * oldest-first when it overflows, so when the party fields more than one music class (a SwS AND a BD) the pool
	 * is split between them - otherwise their full rotations would keep evicting each other on shared targets in an
	 * endless re-cast loop. Solo music class: the whole pool (still bounded by what the member has actually learned,
	 * which resolveSongs applies). Members are all recruited before the first fight, so this count is stable by the
	 * time the rotation is resolved.
	 */
	int songRotationCap(Member state)
	{
		int musicClasses = 0;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == state.owner) && ((m.role == PartyRole.SINGER) || (m.role == PartyRole.DANCER)))
			{
				musicClasses++;
			}
		}
		return Math.max(1, MUSIC_POOL_SLOTS / Math.max(1, musicClasses));
	}

	/** @return the song and dance set the leader asked this party for, AUTO when none (FPC-609) */
	private PhantomPartyCommandRules.MusicSet musicSet(Member state)
	{
		return (state.owner == null) ? PhantomPartyCommandRules.MusicSet.AUTO : _mgr._musicSets.getOrDefault(state.owner.getObjectId(), PhantomPartyCommandRules.MusicSet.AUTO);
	}

	/** How many fighters the songs serve: a fighter leader plus its melee and archer members (not supports, singers or dancers). */
	private int partyFighterCount(Member state)
	{
		int count = ((state.owner != null) && !state.owner.isMageClass()) ? 1 : 0;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == state.owner) && !m.role.mage && (m.role != PartyRole.SINGER) && (m.role != PartyRole.DANCER))
			{
				count++;
			}
		}
		return count;
	}

	/** How caster-heavy this party is: a mage leader plus its nuker members (drives the dancer's rotation choice). */
	private int partyCasterCount(Member state)
	{
		int count = ((state.owner != null) && state.owner.isMageClass()) ? 1 : 0;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == state.owner) && m.role.mage && !m.isSupport())
			{
				count++;
			}
		}
		return count;
	}

	/**
	 * Self-preservation for a SUPPORT (healer/buffer). The support's answer to being attacked is the opposite of
	 * the ranged DD's: it never fights back (its damage is irrelevant and hitting things makes more hate), and it
	 * retreats <b>towards</b> its protector rather than away - running off alone would drag it out of heal range,
	 * whereas dragging the mob to the tank/melee is exactly how a human support survives without a tank holding it.
	 * <ol>
	 * <li><b>Disable</b> it - sleep/root/trance, whatever this class actually knows.</li>
	 * <li><b>Fall back</b> to the tank (or the nearest melee, or the leader), so someone who can take the hit does.</li>
	 * </ol>
	 * @return {@code true} if it acted this tick - the caller returns, since re-issuing routine upkeep would cancel
	 *         the retreat move
	 */
	private boolean supportDefend(Member state)
	{
		final Player npc = state.npc;
		// Resolve the party's current kill target (the leader's monster target) and pass it in, so the "don't control
		// the mob we're killing" exclusion in attackerOnMe actually applies - otherwise a healer that pulled hate off
		// the focus could Sleep/Root it and throw away the party's focus damage (or wake a sleeper it just controlled).
		final Monster attacker = _mgr.attackerOnMe(state, _mgr.leaderFocus(state));
		if (attacker == null)
		{
			return false;
		}
		// (1) Shut it down if this class knows how. Never the party's kill target (that would throw away the
		// party's damage) - attackerOnMe already excludes a focus, and a slept mob is skipped below.
		final long now = System.currentTimeMillis();
		final Skill control = _mgr.allowedControl(state, supportControl(state)); // "no sleep" turns it off (FPC-872)
		if ((control != null) && ((now - state.lastPeelControlAt) >= PEEL_CONTROL_COOLDOWN_MS) && castable(npc, control) //
			&& !attacker.isSleeping() && !attacker.isRooted() && (npc.calculateDistance2D(attacker) <= control.getCastRange()) && PhantomBuffs.canAffordReagent(npc, control))
		{
			if (!readyToCast(npc))
			{
				return true; // getting up first
			}
			state.lastPeelControlAt = now;
			if (DEBUG)
			{
				_mgr.dbg("PEEL " + _mgr.roleLabel(npc) + " '" + npc.getName() + "' casts " + control.getName() + " on '" + attacker.getName() + "' that is attacking it");
			}
			npc.setTarget(attacker);
			castManaged(state, control);
			return true;
		}
		// (2) Retreat to whoever can take it off us. Not away into open ground - a support that runs off is a
		// support out of range, and the mob follows it anyway.
		return _mgr.fallBackToProtector(state, attacker);
	}

	/** The disable a support peels with, resolved once: Sleep, Dryad Root, Trance or the Orc Dreaming Spirit. */
	private Skill supportControl(Member state)
	{
		if (!state.peelControlLookedUp)
		{
			state.peelControlLookedUp = true;
			for (int id : SUPPORT_CONTROL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
				if (known != null)
				{
					state.peelControl = known;
					break;
				}
			}
		}
		return state.peelControl;
	}

	/**
	 * MP floor below which a member stops spending on playstyle skills (PANIC/LIMIT are exempt - a panic
	 * button is exactly what a nearly-dry member should still be able to press).
	 * <p>
	 * What a member does BELOW its floor differs by role, and the floors are picked to match: a melee or
	 * archer keeps auto-attacking (much cheaper than skills, so it still contributes and its MP regenerates back
	 * over the floor on its own - a bow's small per-shot MP is handled at the true-starvation end by
	 * {@link PhantomPartyManager#manageArcherMp}), while a caster stops entirely and sits to recharge. So a caster's floor is
	 * pinned to {@link PhantomPartyManager#CASTER_MIN_MP} - the same mark at which {@code engageFocus} drops its target and
	 * hands it to {@code restForMp} - otherwise it would spend the gap between the two standing at cast
	 * range doing nothing at all.
	 */
	static int mpReserve(PartyRole role)
	{
		if (role == PartyRole.ARCHER)
		{
			return ARCHER_SKILL_PARK_MP; // 30%: back to plain soulshotted bow fire (cheap per-shot MP; manageArcherMp guards true starvation)
		}
		return role.mage ? CASTER_MIN_MP : 10; // a caster casts right down to the mark where it sits to rest
	}

	/**
	 * Whether SOMEONE in this member's party could actually rescue it from a self-endangering LIMIT - the gate for
	 * those skills. Scans the whole roster, not just recruited HEALER members: the human leader counts (on an offline
	 * server they are often a healer class standing in range), and so does any secondary healer (a support with a
	 * usable heal). "Ready" still means the candidate is alive, within {@link PhantomPartyManager#SUPPORT_RANGE}, has meaningful MP, can
	 * act, and holds a usable targeted heal - the same range / MP / disabled-state bar as before, now roster-wide.
	 */
	boolean healerReady(Member state)
	{
		// The human leader first - the cheapest check and the one the old role-only scan missed entirely.
		if (isReadyHealer(state.npc, state.owner))
		{
			return true;
		}
		for (Member m : _mgr._members.values())
		{
			if ((m.owner != state.owner) || !m.partied || (m.npc == state.npc))
			{
				continue; // other party's member, not yet partied, or this member itself (it can't heal its own limit)
			}
			if (isReadyHealer(state.npc, m.npc))
			{
				return true;
			}
		}
		return false;
	}

	/** A candidate that could answer a LIMIT endangering {@code endangered}: alive, close, MP left, able to act, and holding a usable party heal. */
	private boolean isReadyHealer(Player endangered, Player candidate)
	{
		if ((candidate == null) || candidate.isDead() || (candidate.getCurrentMpPercent() <= 25))
		{
			return false;
		}
		if (endangered.calculateDistance2D(candidate) > SUPPORT_RANGE)
		{
			return false;
		}
		// Can't act (stunned/rooted-out/paralyzed/all skills disabled) - can't answer a limit in time.
		if (candidate.isAllSkillsDisabled() || candidate.isStunned() || candidate.isSleeping() || candidate.isParalyzed())
		{
			return false;
		}
		return hasUsablePartyHeal(candidate);
	}

	/** True if {@code p} knows a learned heal it could throw on a partner right now - targeted (not self-only), affordable, and off cooldown. */
	private boolean hasUsablePartyHeal(Player p)
	{
		for (Skill skill : p.getAllSkills())
		{
			if ((skill == null) || !skill.hasEffectType(EffectType.HEAL, EffectType.CPHEAL))
			{
				continue;
			}
			final TargetType tt = skill.getTargetType();
			if ((tt == TargetType.SELF) || (tt == TargetType.NONE))
			{
				continue; // a self-only heal can't rescue the endangered member
			}
			if (p.isSkillDisabled(skill) || (p.getCurrentMp() < skill.getMpConsume()))
			{
				continue;
			}
			return true;
		}
		return false;
	}

	/** Support and manager-owned tactics use the same execution lifecycle as offensive playstyle actions. */
	static boolean castManaged(Member state, Skill skill)
	{
		final Player npc = state.npc;
		if (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			npc.doCast(skill);
			return true;
		}
		final Creature selected = (npc.getTarget() instanceof Creature creature) ? creature : npc;
		final Creature target = ((skill.getTargetType() == TargetType.SELF) || (skill.getTargetType() == TargetType.PARTY)) ? npc : selected;
		final PhantomPlaystyleEngine.CastAction action = new PhantomPlaystyleEngine.CastAction(skill, target, false, 0, skill.getId(), 0, 1000, 0);
		return PhantomCombatActions.execute(npc, null, state.play, action, false) == PhantomCombatController.Outcome.STARTED;
	}

	private static boolean castClaimedBuff(Member state, Creature target, Skill buff)
	{
		if (castManaged(state, buff))
		{
			return true;
		}
		PhantomBuffs.releaseBuff(target.getObjectId(), buff, state.npc.getObjectId());
		return false;
	}

	void supportTick(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		refreshSupportKits(state);

		// During a raid a healer must keep the TANK in range - the tank fights the boss in melee while the leader
		// (often a caster) hangs back, so anchoring on the leader left the tank OUT of heal range and it died
		// un-healed (the wipe in the trace). Follow/range-gate on the tank in a raid, otherwise on the leader.
		final Monster raidBoss = _mgr.engagedRaid(state);
		final boolean raid = raidBoss != null;
		// "stop" (passive but following): the support follows the leader even in a raid, so it leaves with them
		// instead of drifting back to the tank or the boss backline. It still heals whoever is in range.
		final boolean stopped = state.holding && state.following;
		final Player anchor = stopped ? owner : healAnchor(state, raid);
		// In camp mode (never during a raid - you don't camp-pull a boss) a support holds at the camp and heals the
		// fighters there, instead of chasing the leader if they wander off. Its heal/buff/res targeting is unchanged
		// (it scans party members in range), so the tank/DPS killing at the camp stay covered.
		final Camp camp = raid ? null : _mgr._camps.get(owner.getObjectId());

		// 0) If the anchor is out of support range, catching up beats trying to cast at nothing. This also keeps a
		// buffer from getting starved on an out-of-range cast and "stopping" - it always moves into range first.
		if (camp != null)
		{
			if (npc.calculateDistance2D(camp.anchor) > SUPPORT_RANGE)
			{
				_mgr.holdAtCamp(state, camp.anchor); // drifted from camp - get back before casting
				traceOrder(state, "support tick: walking back to camp");
				return;
			}
			// in range of the camp: fall through to normal heal/buff/res on whoever's fighting here
		}
		else if (npc.calculateDistance2D(anchor) > SUPPORT_RANGE)
		{
			if (state.following)
			{
				if (!raid || stopped || (raidBoss == null) || !_mgr.supportRaidPosition(state, anchor))
				{
					_mgr.driveFollow(state, anchor);
				}
			}
			traceOrder(state, "support tick: anchor " + anchor.getName() + " out of range (" + (int) npc.calculateDistance2D(anchor) + " > " + SUPPORT_RANGE + ")");
			return;
		}

		// 0b) Near a raid it is more than RAID_CURSE_LEVEL_GAP levels above, any cast draws the Raid Curse (Creature's skill see: a
		// silence that cuts the cast), so it said "buffing" and nothing landed. It holds its casts there and says why (FPC-516).
		if (holdForRaidCurse(state))
		{
			return;
		}

		// 1) Emergency heal first. A human healer does not start a res while the live tank is at 35%. A FAST heal is
		// preferred - a critically low member can die during a slow (5s) cast, so speed wins over a bigger heal - but
		// if no fast heal is affordable the healer uses whatever heal it can still pay for: a slow or cheap heal beats
		// letting the member die (the low-MP "healing stops completely" gap).
		final Player urgent = ModuleSupport.bandsActive() ? mostHurtBanded(state, raid, true, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) : mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
		if (urgent != null)
		{
			Skill emg = emergencyHeal(state);
			if ((emg == null) || npc.isSkillDisabled(emg) || (npc.getCurrentMp() < emg.getMpConsume()))
			{
				emg = anyAffordableHeal(state);
			}
			emg = supportChoice(state, urgent, ModuleSupport.Category.HEAL, emg);
			if ((emg != null) && !npc.isSkillDisabled(emg) && (npc.getCurrentMp() >= emg.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return;
				}
				if (DEBUG && raid)
				{
					_mgr.dbg("HEAL " + npc.getName() + " -> " + _mgr.roleLabel(urgent) + " '" + urgent.getName() + "' (hp " + urgent.getCurrentHpPercent() + "%) with " + emg.getName());
				}
				npc.setTarget(urgent);
				if (castManaged(state, emg))
				{
					_mgr._healedThisTick.add(urgent.getObjectId());
				}
				return;
			}
		}

		// On-demand specific buff ("give me X" / "greater might on <name>"): cast it on the requested target (the
		// leader, or a named party member), honoured even if that target's archetype would normally skip it.
		if (state.pendingBuff != null)
		{
			final Skill buff = state.pendingBuff;
			final Player target = (state.pendingBuffTarget != null) ? state.pendingBuffTarget : owner;
			final boolean targetOk = (target != null) && !target.isDead() && (npc.calculateDistance2D(target) <= SUPPORT_RANGE);
			if (targetOk && !npc.isSkillDisabled(buff) && (npc.getCurrentMp() >= buff.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; cast on the next tick (pendingBuff kept so the order isn't lost)
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					return; // another support (or the buddy) is already landing a buff in this slot on the target
				}
				_mgr.dbgBuff(npc, target, buff, "on-demand");
				npc.setTarget(target);
				if (castClaimedBuff(state, target, buff))
				{
					state.pendingBuff = null;
					state.pendingBuffTarget = null;
				}
				return;
			}
			state.pendingBuff = null; // can't satisfy it right now (dead / oom / disabled / out of range) - drop it
			state.pendingBuffTarget = null;
		}

		// On-demand "heal me": one heal on the leader even at full HP.
		if (state.healNow)
		{
			Skill onDemandHeal = emergencyHeal(state);
			if ((onDemandHeal == null) || npc.isSkillDisabled(onDemandHeal) || (npc.getCurrentMp() < onDemandHeal.getMpConsume()))
			{
				onDemandHeal = anyAffordableHeal(state); // low on MP - use whatever heal we can still cast
			}
			onDemandHeal = supportChoice(state, owner, ModuleSupport.Category.HEAL, onDemandHeal);
			if ((onDemandHeal != null) && !owner.isDead() && !npc.isSkillDisabled(onDemandHeal) && (npc.getCurrentMp() >= onDemandHeal.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; heal on the next tick (healNow kept so the order isn't lost)
				}
				npc.setTarget(owner);
				if (castManaged(state, onDemandHeal))
				{
					state.healNow = false;
					_mgr._healedThisTick.add(owner.getObjectId());
				}
				return;
			}
			state.healNow = false; // can't satisfy it right now
		}

		// 1b) Cleanse: strip a removable debuff (poison / bleed / paralyze / petrify) off a party member, the tank
		// first - a paralyzed or held tank loses the boss and the party wipes. Only fires when the support knows a
		// cleanse that can actually remove the debuff carried, so it isn't wasted. Sits above res so a held tank is
		// freed before it dies and needs raising.
		final List<Skill> cleanses = castableCleanses(npc);
		if (!cleanses.isEmpty())
		{
			final Set<AbnormalType> removable = EnumSet.noneOf(AbnormalType.class);
			for (Skill known : cleanses)
			{
				removable.addAll(cleansableBy(known.getId()));
			}
			final Player cursed = pickCleanseTarget(state, removable);
			if (cursed != null)
			{
				// Only a cleanse that removes what this member actually carries: Cure Poison never stands in for Purify on a paralysis.
				final List<Skill> fitting = new ArrayList<>(cleanses.size());
				for (Skill known : cleanses)
				{
					if (carriesRemovable(cursed, cleansableBy(known.getId())))
					{
						fitting.add(known);
					}
				}
				final Skill cleanse = ModuleSupport.choose(npc, cursed, ModuleSupport.Category.CLEANSE, fitting.get(0), fitting);
				if (!readyToCast(npc))
				{
					return; // getting up first; cleanse on the next tick
				}
				if (DEBUG && raid)
				{
					_mgr.dbg("CLEANSE " + npc.getName() + " -> " + _mgr.roleLabel(cursed) + " '" + cursed.getName() + "' with " + cleanse.getName());
				}
				npc.setTarget(cursed);
				castManaged(state, cleanse);
				return;
			}
		}

		// 1c) Stabilize the raid tank. A res or a recharge is a long cast, and a tank in the 50-75% band can take
		// several boss hits during it, so a hurt raid tank is healed first. Below 50% the emergency heal above
		// already covers it; another healer already on the tank leaves this support free for the res.
		if (raid)
		{
			Player tank = _mgr.findTank(state);
			if (tank == null)
			{
				tank = _mgr.humanRaidTank(state);
			}
			if ((tank != null) && !tank.isDead() && tankInDanger(state, tank) && (npc.calculateDistance2D(tank) <= SUPPORT_RANGE) && !beingHealedByAnother(state, tank))
			{
				Skill h = chooseHeal(state, tank, true);
				if ((h == null) || npc.isSkillDisabled(h) || (npc.getCurrentMp() < h.getMpConsume()))
				{
					h = anyAffordableHeal(state);
				}
				h = supportChoice(state, tank, ModuleSupport.Category.HEAL, h);
				if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
				{
					if (!readyToCast(npc))
					{
						return; // getting up first; heal the tank on the next tick
					}
					if (DEBUG)
					{
						_mgr.dbg("HEAL " + npc.getName() + " -> TANK '" + tank.getName() + "' (hp " + tank.getCurrentHpPercent() + "%) before res/recharge with " + h.getName());
					}
					npc.setTarget(tank);
					if (castManaged(state, h))
					{
						_mgr._healedThisTick.add(tank.getObjectId());
					}
					return;
				}
			}
		}

		// 2) Raise the fallen: a dead real player first, then a recruited bot member kept as a corpse (battle-res).
		final Skill res = res(state);
		if ((res != null) && !npc.isSkillDisabled(res) && (npc.getCurrentMp() >= res.getMpConsume()))
		{
			final Player corpse = findResTarget(state, now);
			if (corpse != null)
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; res on the next tick
				}
				if (!PhantomBuffs.claimRes(corpse.getObjectId(), npc.getObjectId(), RES_CLAIM_MS))
				{
					return; // a different rezzer (party healer/buffer or the personal buddy) is already raising it
				}
				_mgr.dbg("RES " + npc.getName() + " rezzing " + _mgr.roleLabel(corpse) + " '" + corpse.getName() + "'");
				npc.setTarget(corpse);
				castManaged(state, res);
				return;
			}
			// Then a dead pet, once no player is waiting (FPC-401).
			final Summon pet = petCorpse(npc, partyAnchor(state), SUPPORT_RANGE, now);
			if (pet != null)
			{
				if (!readyToCast(npc))
				{
					return;
				}
				if (!PhantomBuffs.claimRes(pet.getObjectId(), npc.getObjectId(), RES_CLAIM_MS))
				{
					return;
				}
				_mgr.dbg("RES " + npc.getName() + " rezzing pet '" + pet.getName() + "'");
				npc.setTarget(pet);
				castManaged(state, res);
				return;
			}
		}

		// 2b) Step out of a telegraphed raid AoE - but only now that nobody is dying (emergency heal), debuffed (cleanse)
		// or awaiting a res. A dead support heals nothing, yet abandoning a critical heal to dodge is worse, so the
		// life-saving actions above always win and the support only repositions when the party is otherwise stable.
		if (raid && _mgr.avoidAoe(state))
		{
			return;
		}

		// 2c) Save yourself. A support that dies takes the party with it, and healing generates hate, so a healer
		// pulls mobs onto itself just by doing its job. Placed here deliberately: a dying ally (emergency heal), a
		// disabling debuff and a res all still outrank it, but the routine upkeep below does not.
		if (supportDefend(state))
		{
			traceOrder(state, "support tick taken by self defense (a mob is on this support)");
			return;
		}

		// 2d) A "buff all" / "buff me" order in a fight (FPC-614): with someone always a little hurt, the heals below took
		// every tick and the order never ran. Now that nobody is dying, debuffed or dead, it takes every other free tick;
		// the other ticks still go to recharge and heals, and step 5 below serves it whenever they have nothing to do.
		if (state.rebuffing)
		{
			state.rebuffTurn = !state.rebuffTurn;
			if (state.rebuffTurn && forceRebuff(state))
			{
				traceOrder(state, "rebuff turn (2d) used");
				return;
			}
			traceOrder(state, state.rebuffTurn ? "rebuff turn (2d) gave nothing, falling through" : "heal turn (2d skipped this tick)");
		}

		// 3) Recharge: an Elder/Shillien Elder refills a party caster's MP (healers first, then the tank, then other
		// casters). During raids this runs before non-critical top-offs so the Bishop/Prophet don't hit empty before
		// the next spike. Emergency heals above still win.
		final Skill rech = recharge(state);
		if ((rech != null) && castable(npc, rech))
		{
			final Player drained = pickRechargeTarget(state, raid);
			if (drained != null)
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; recharge on the next tick
				}
				if (DEBUG && raid)
				{
					_mgr.dbg("RECHARGE " + npc.getName() + " -> " + _mgr.roleLabel(drained) + " '" + drained.getName() + "' (mp " + drained.getCurrentMpPercent() + "%)");
				}
				npc.setTarget(drained);
				castManaged(state, rech);
				return;
			}
		}

		// 3b) Group heal: when several party members in range are hurt at once, a single party heal (Group Heal /
		// Greater Group Heal / Major Group Heal) tops them all far more cheaply than pecking them one at a time - the
		// Bishop/Cardinal's signature party healing, which the support never did before. Near-death members are already
		// covered by the emergency single heal above; this fires only at GROUP_HEAL_MIN_TARGETS+ hurt so it isn't wasted
		// on one dip. A PARTY-target heal resolves the whole party from the caster, so it targets itself.
		final Skill groupHeal = supportChoice(state, npc, ModuleSupport.Category.GROUP_HEAL, groupHeal(state));
		if ((groupHeal != null) && (countHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_GROUP_HEAL_HP) >= GROUP_HEAL_MIN_TARGETS))
		{
			if (!readyToCast(npc))
			{
				return; // getting up first; group heal on the next tick
			}
			if (DEBUG && raid)
			{
				_mgr.dbg("GROUPHEAL " + npc.getName() + " '" + groupHeal.getName() + "' (" + countHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_GROUP_HEAL_HP) + " hurt)");
			}
			npc.setTarget(npc);
			castManaged(state, groupHeal);
			return;
		}

		// 4) Heal. Under a raid this is pre-emptive and tank-first (a boss spike outruns reactive 60%-only healing):
		// a critically low member is an emergency, otherwise the tank is kept topped, then the most-hurt member.
		// Outside a raid it's the old behaviour - the most-hurt member below the normal threshold, then self.
		Player worst = pickHealTarget(state, raid);
		if ((worst == null) && (npc.getCurrentHpPercent() < FakePlayersConfig.PHANTOM_HEALER_SELF_HP))
		{
			worst = npc;
		}
		if (worst != null)
		{
			// Use a cheap heal for a small top-off and save the big (Greater) heal for a real gap. Keeping the tank
			// topped to 90% with Greater Battle Heal every tick was the other half of the MP drain - a 15% top-off
			// does not need the most expensive heal in the book. If that ideal heal isn't affordable right now, drop
			// to any heal we can still pay for - normal healing must not stop just because the big/fast heal is out.
			Skill h = chooseHeal(state, worst, raid);
			if ((h == null) || npc.isSkillDisabled(h) || (npc.getCurrentMp() < h.getMpConsume()))
			{
				h = anyAffordableHeal(state);
			}
			h = supportChoice(state, worst, ModuleSupport.Category.HEAL, h);
			if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; heal on the next tick
				}
				if (DEBUG && raid)
				{
					_mgr.dbg("HEAL " + npc.getName() + " -> " + _mgr.roleLabel(worst) + " '" + worst.getName() + "' (hp " + worst.getCurrentHpPercent() + "%) with " + h.getName());
				}
				npc.setTarget(worst);
				if (castManaged(state, h))
				{
					_mgr._healedThisTick.add(worst.getObjectId());
				}
				return;
			}
		}

		// 4a) Pets and servitors: heal the most hurt one below the party threshold once no player needs a heal (FPC-401).
		final Summon hurtPet = mostHurtSummon(npc, partyAnchor(state), raid ? FakePlayersConfig.PHANTOM_HEALER_RAID_HP : FakePlayersConfig.PHANTOM_HEALER_PARTY_HP, SUPPORT_RANGE);
		if (hurtPet != null)
		{
			final Skill h = supportChoice(state, hurtPet, ModuleSupport.Category.HEAL, anyAffordableHeal(state));
			if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return;
				}
				npc.setTarget(hurtPet);
				if (castManaged(state, h))
				{
					_mgr._healedThisTick.add(hurtPet.getObjectId());
				}
				return;
			}
		}

		// 4b) On-demand Recharge order ("recharge" / "recharge <name>"): keep refilling the requested member's MP every
		// tick until it is full or the leader says stop. Placed below res/heal so a dying member or a corpse still wins
		// this tick (recharge resumes once nobody needs saving), but above routine buff upkeep and MP-sitting. Unlike the
		// automatic battery it ignores the role/threshold filter, so it tops even a class the auto-scan skips.
		if (state.rechargeTarget != null)
		{
			final Skill rechOrder = recharge(state);
			final Player target = state.rechargeTarget;
			if ((rechOrder == null) || (target == null) || target.isDead() || !inParty(owner, target) || (target.getKnownSkill(RECHARGE_ID) != null))
			{
				state.rechargeTarget = null; // order can no longer be served (target gone / dead / left party) - drop it silently
			}
			else if (target.getCurrentMpPercent() >= 100)
			{
				_mgr.deliver(state, ((target == owner) ? "you're" : target.getName() + " is") + " topped up");
				state.rechargeTarget = null;
			}
			else if ((npc.calculateDistance2D(target) <= SUPPORT_RANGE) && castable(npc, rechOrder))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; recharge on the next tick (order kept so it isn't lost)
				}
				npc.setTarget(target);
				castManaged(state, rechOrder);
				return;
			}
			// else: out of range or momentarily out of MP / on cooldown - keep the order and retry next tick
		}

		// 5) On-demand "(re)buff <who>": recast a full kit on each queued target, one buff per tick, regardless of
		// time left. Sits below res/heal so a long "buff all" can't get someone killed while it grinds through buffs.
		if (state.rebuffing && forceRebuff(state))
		{
			traceOrder(state, "rebuff step 5 used");
			return;
		}

		// 6) Keep the whole party (and self) buffed; one buff per tick so it works through its list. Also during a raid
		// (user 2026-10-19): buffs that lapse mid-boss are recast; heals and recharge above still come first each tick.
		if (maintainPartyBuffs(state))
		{
			return;
		}

		// 7) MP sustain: sit to recover when safe, stand on threat / recovery.
		if (_mgr.restForMp(state))
		{
			return;
		}

		// 7b) A Warcryer-line buffer melees the party's target once no heal, buff or rest is due, the way the class is
		// played in Interlude. Never during a raid: there it stays on healing and battery duty.
		if (!raid && supportMelee(state, camp))
		{
			return;
		}

		// 8) Default: hold at the camp if camping, else stay near the anchor (the tank in a raid, else the leader).
		if (camp != null)
		{
			_mgr.holdAtCamp(state, camp.anchor);
		}
		else if (state.following)
		{
			if (!raid || stopped || (raidBoss == null) || !_mgr.supportRaidPosition(state, anchor))
			{
				_mgr.driveFollow(state, anchor);
			}
		}
	}

	/**
	 * Melee for a Warcryer-line buffer (Orc Shaman, Warcryer, Doomcryer) between its buffs and heals, with its weapon,
	 * opening with Hammer Crush or Steal Essence while it has MP to spare (the buffs come first). What it hits follows
	 * the party's mode: the mob at the camp while camping, the mob AutoPlay picked for it while hunting freely, the
	 * leader's target while assisting, and in every mode a mob that is hitting it. Other supports keep out of melee.
	 * @param camp the owner's camp, or {@code null} when not camping
	 * @return {@code true} if it is fighting this tick (the caller skips following or holding at the camp)
	 */
	private boolean supportMelee(Member state, Camp camp)
	{
		final Player npc = state.npc;
		if (!PhantomManager.isWarcryerLine(npc.getPlayerClass()) || state.holding || npc.isCastingNow())
		{
			return false;
		}
		Monster focus;
		if (camp != null)
		{
			focus = _mgr.campFocus(state, camp);
		}
		else if (!state.assist)
		{
			focus = (npc.getTarget() instanceof Monster) ? (Monster) npc.getTarget() : null;
		}
		else
		{
			focus = _mgr.leaderFocus(state);
		}
		if ((focus != null) && (focus.isDead() || focus.isRaid() || PhantomManager.isPhantomForbiddenTarget(focus) || ((camp == null) && (state.owner.calculateDistance2D(focus) > ASSIST_MAX_RANGE))))
		{
			focus = null; // a camp mob is judged by the camp, anything else must stay near the leader
		}
		if (focus == null)
		{
			focus = _mgr.attackerOnMe(state, null, false);
		}
		if ((focus == null) || npc.isInsideZone(ZoneId.PEACE) || focus.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		standIfSitting(npc);
		if (npc.getCurrentMpPercent() >= SUPPORT_MELEE_SKILL_MP)
		{
			for (int skillId : SUPPORT_MELEE_SKILLS)
			{
				final Skill skill = npc.getKnownSkill(skillId);
				if (castable(npc, skill) && (npc.calculateDistance2D(focus) <= (skill.getCastRange() + npc.getTemplate().getCollisionRadius() + focus.getTemplate().getCollisionRadius())) && skill.checkCondition(npc, focus, false))
				{
					npc.setTarget(focus);
					castManaged(state, skill);
					if (npc.isCastingNow())
					{
						return true;
					}
				}
			}
		}
		_mgr.keepSwinging(state, focus);
		return true;
	}

	/** Who a support should keep itself in range of: support sticks to the live tank during a raid (so it can heal it), else the leader. */
	private Player healAnchor(Member state, boolean raid)
	{
		if (raid && state.isSupport())
		{
			final Player tank = _mgr.findTank(state);
			if ((tank != null) && !tank.isDead())
			{
				return tank;
			}
		}
		return state.owner;
	}

	/**
	 * A fallen party member within range this healer should raise: a dead real player takes priority (a human is
	 * waiting to get back up), then a dead recruited bot member kept as a corpse. Skips itself and any corpse whose
	 * revive is already pending (it's about to stand), so multiple healers don't double-cast on the same target.
	 */
	private Player findResTarget(Member state, long now)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return null;
		}
		Player botCorpse = null;
		for (Player member : party.getMembers())
		{
			if ((member == npc) || !member.isDead() || member.isReviveRequested() || PhantomBuffs.isResClaimed(member.getObjectId(), npc.getObjectId(), now) || (npc.calculateDistance2D(member) > SUPPORT_RANGE))
			{
				continue;
			}
			if (member.getClient() != null)
			{
				return member; // a fallen human - top priority
			}
			if ((botCorpse == null) && (_mgr._members.containsKey(member.getObjectId()) || (state.livingParty && (member == state.owner))))
			{
				botCorpse = member; // a fallen recruited member - raise once no human needs it
			}
		}
		return botCorpse;
	}

	/**
	 * Chooses who this healer should heal this tick. Under a raid it is pre-emptive and tank-first: an emergency
	 * (any member below {@link FakePlayersConfig#PHANTOM_HEALER_CRITICAL_HP}) is treated as the most-hurt member, otherwise the tank is
	 * kept topped to {@link FakePlayersConfig#PHANTOM_HEALER_RAID_TANK_HP} (it eats the boss), then the most-hurt member below
	 * {@link FakePlayersConfig#PHANTOM_HEALER_RAID_HP}. Outside a raid it's just the most-hurt member below {@link FakePlayersConfig#PHANTOM_HEALER_PARTY_HP}.
	 */
	private Player pickHealTarget(Member state, boolean raid)
	{
		if (ModuleSupport.bandsActive())
		{
			return pickHealTargetBanded(state, raid);
		}
		if (!raid)
		{
			return mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_PARTY_HP);
		}
		// Emergency first: whoever is critically low, even if it's not the tank, gets the heal now.
		final Player critical = mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
		if (critical != null)
		{
			return critical;
		}
		// Then keep the tank topped so the next boss spike doesn't drop it from comfortable to dead - unless another
		// healer is already healing it (coordination: don't all stack on the tank and waste heals on overheal).
		final Player tank = _mgr.findTank(state);
		if ((tank != null) && !tank.isDead() && (state.npc.calculateDistance2D(tank) <= SUPPORT_RANGE) && (tank.getCurrentHpPercent() < FakePlayersConfig.PHANTOM_HEALER_RAID_TANK_HP) //
			&& !((tank.getCurrentHpPercent() >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && beingHealedByAnother(state, tank)))
		{
			return tank;
		}
		// Then the most-hurt of everyone else, pre-emptively (higher threshold than normal farming).
		return mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_RAID_HP);
	}

	/**
	 * {@link #pickHealTarget} while a module gives heal bands (FPC-642). Same order: critical members first, then in a
	 * raid the tank, then the most hurt member. Each member is judged by its own band (start under its start percent,
	 * keep topping up until its stop percent), or by the server's line when the module gives it none.
	 */
	private Player pickHealTargetBanded(Member state, boolean raid)
	{
		if (!raid)
		{
			return mostHurtBanded(state, false, false, FakePlayersConfig.PHANTOM_HEALER_PARTY_HP);
		}
		final Player critical = mostHurtBanded(state, true, true, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
		if (critical != null)
		{
			return critical;
		}
		final Player tank = _mgr.findTank(state);
		if ((tank != null) && !tank.isDead() && (state.npc.calculateDistance2D(tank) <= SUPPORT_RANGE))
		{
			final SupportBand band = healBand(state, tank, true);
			final int hp = tank.getCurrentHpPercent();
			if (PhantomSupportBands.wantsHeal(state.healTopping, band, tank.getObjectId(), hp, FakePlayersConfig.PHANTOM_HEALER_RAID_TANK_HP, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) //
				&& !(!PhantomSupportBands.isCritical(band, hp, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && beingHealedByAnother(state, tank)))
			{
				return tank;
			}
		}
		return mostHurtBanded(state, true, false, FakePlayersConfig.PHANTOM_HEALER_RAID_HP);
	}

	/**
	 * The most-hurt living party member in support range that qualifies for a heal under module heal bands (FPC-642).
	 * The whole party is checked on every call, so a member being topped up never holds the heals while another is lower.
	 * @param criticalOnly only members under their critical line (the emergency pass)
	 * @param coreLine the server's line for members the module gives no band
	 */
	private Player mostHurtBanded(Member state, boolean raid, boolean criticalOnly, int coreLine)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		final List<Player> members = (party == null) ? List.of(state.owner) : party.getMembers();
		Player worst = null;
		int worstPct = Integer.MAX_VALUE;
		for (Player member : members)
		{
			if (member.isDead() || ((party != null) && (npc.calculateDistance2D(member) > SUPPORT_RANGE)) || _mgr.lowHpWaiting(member))
			{
				continue; // FPC-773: a member letting its HP fall for Frenzy or Guts is left alone until the skill is up
			}
			final int hp = member.getCurrentHpPercent();
			final SupportBand band = healBand(state, member, raid);
			final boolean critical = PhantomSupportBands.isCritical(band, hp, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
			final boolean qualifies = criticalOnly ? critical : PhantomSupportBands.wantsHeal(state.healTopping, band, member.getObjectId(), hp, coreLine, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
			if (!qualifies || (hp >= worstPct))
			{
				continue;
			}
			if (!critical && beingHealedByAnother(state, member))
			{
				continue; // another healer has this one covered - look for someone else
			}
			worst = member;
			worstPct = hp;
		}
		return worst;
	}

	/** The module heal band for one member (FPC-642), or {@code null} for the server's own rules. */
	private static SupportBand healBand(Member state, Player target, boolean raid)
	{
		return ModuleSupport.bandsActive() ? ModuleSupport.band(state.npc, target, ModuleSupport.BandKind.HEAL, raid) : null;
	}

	/** Whether the raid tank is hurt enough to be healed before a res or a Recharge: its module band, else the danger line. */
	private boolean tankInDanger(Member state, Player tank)
	{
		final SupportBand band = healBand(state, tank, true);
		if (band == null)
		{
			return tank.getCurrentHpPercent() < RAID_TANK_DANGER_PERCENT;
		}
		return PhantomSupportBands.wantsHeal(state.healTopping, band, tank.getObjectId(), tank.getCurrentHpPercent(), RAID_TANK_DANGER_PERCENT, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
	}

	/**
	 * The most-hurt living party member in support range whose HP% is under {@code threshold}, or {@code null}.
	 * A member already being healed by another healer is skipped (so multiple healers spread out instead of all
	 * piling onto one target) UNLESS it is critically low, where stacking heals to save it is the right call.
	 */
	private Player mostHurtBelow(Member state, int threshold)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return (!state.owner.isDead() && (state.owner.getCurrentHpPercent() < threshold)) ? state.owner : null;
		}
		Player worst = null;
		int worstPct = threshold;
		for (Player member : party.getMembers())
		{
			if (member.isDead() || (npc.calculateDistance2D(member) > SUPPORT_RANGE) || (member.getCurrentHpPercent() >= worstPct) || _mgr.lowHpWaiting(member))
			{
				continue;
			}
			if ((member.getCurrentHpPercent() >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && beingHealedByAnother(state, member))
			{
				continue; // another healer has this one covered - look for someone else
			}
			worst = member;
			worstPct = member.getCurrentHpPercent();
		}
		return worst;
	}

	/**
	 * {@code true} if {@code target} is already covered by another support this tick - either one committed a heal to
	 * it earlier in this same tick pass ({@link PhantomPartyManager#_healedThisTick}, which catches same-tick simultaneity the casting
	 * check misses), or another healer is mid-cast on it. Lets the others spread to the next-most-hurt instead of
	 * stacking heals and wasting MP on overheal.
	 */
	private boolean beingHealedByAnother(Member state, Player target)
	{
		if (_mgr._healedThisTick.contains(target.getObjectId()) || PhantomBuddyManager.getInstance().isHealing(target))
		{
			return true;
		}
		for (Member m : _mgr._members.values())
		{
			if ((m != state) && m.isSupport() && (m.owner == state.owner) && !m.npc.isDead() && m.npc.isCastingNow() && (m.npc.getTarget() == target) && isHpHeal(m.npc.getLastSkillCast()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * {@code true} if a recruited party support already covers a heal on {@code target}: it claimed a heal on it this
	 * tick, or it is casting a heal on it right now. The support buddy asks this so it does not stack heals with them.
	 * @param target the member the buddy wants to heal
	 * @return whether a party support is already healing it
	 */
	public boolean healCovered(Creature target)
	{
		if (_mgr._healedThisTick.contains(target.getObjectId()))
		{
			return true;
		}
		for (Member m : _mgr._members.values())
		{
			if (m.isSupport() && !m.npc.isDead() && m.npc.isCastingNow() && (m.npc.getTarget() == target) && isHpHeal(m.npc.getLastSkillCast()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * {@code true} if another support in the party is right now casting the same buff on the same target. With a
	 * buffer (Prophet) and one or more healers (Elder) all maintaining their own kits, the kits overlap on the common
	 * buffs (Wind Walk etc.); without this guard two supports both see it "missing" on the same tick and both cast it,
	 * wasting MP and reading as several supports piling buffs on one person. The complementary buffs (a Prophet's
	 * fighter kit, an Elder's caster kit) are unaffected - only a genuine same-buff/same-target collision is skipped.
	 */
	private boolean beingBuffedByAnother(Member state, Creature target, Skill buff)
	{
		for (Member m : _mgr._members.values())
		{
			if ((m != state) && m.isSupport() && (m.owner == state.owner) && !m.npc.isDead() && m.npc.isCastingNow() //
				&& (m.npc.getTarget() == target) && (m.npc.getLastSkillCast() != null) && sameBuffSlot(m.npc.getLastSkillCast(), buff))
			{
				return true;
			}
		}
		return false;
	}

	/** Same skill, or two skills filling one abnormal slot (Haste and Chant of Fury), so casting both would overlap (FPC-273). */
	private static boolean sameBuffSlot(Skill a, Skill b)
	{
		if (a.getId() == b.getId())
		{
			return true;
		}
		final AbnormalType slot = b.getAbnormalType();
		return (slot != null) && !slot.isNone() && (a.getAbnormalType() == slot);
	}

	/** The Recharge skill this support knows (Elder/Shillien Elder have it; Bishops don't), or {@code null}. */
	Skill recharge(Member state)
	{
		if (!state.rechargeLookedUp)
		{
			state.rechargeLookedUp = true;
			state.recharge = state.npc.getKnownSkill(RECHARGE_ID);
		}
		return state.recharge;
	}

	/**
	 * The party mana-user this support should Recharge: a HEALER first (so it can keep healing), then the TANK (so it
	 * can keep taunting), then another caster (BUFFER/NUKER) - whichever is most starved below {@link PhantomPartyManager#RECHARGE_MP_PERCENT}
	 * and in range. Melee are skipped (MP isn't their bottleneck) except a Bounty Hunter (topped up last, FPC-871), and a bow ARCHER that has bottomed out IS topped
	 * up: bow shots consume MP and simply fail at empty, so a starved archer would otherwise stall on a live target.
	 */
	private Player pickRechargeTarget(Member state, boolean raid)
	{
		final Player npc = state.npc;
		final int threshold = raid ? RECHARGE_RAID_MP_PERCENT : RECHARGE_MP_PERCENT;
		Player best = null;
		int bestScore = Integer.MAX_VALUE;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner != state.owner) || (m.npc == npc) || m.npc.isDead() || (npc.calculateDistance2D(m.npc) > SUPPORT_RANGE))
			{
				continue;
			}
			if (m.npc.getKnownSkill(RECHARGE_ID) != null)
			{
				continue; // Interlude Recharge cannot be used on a class that has Recharge
			}
			final int score = rechargeScore(npc, m.npc, m.role, raid, threshold, state.rechargeTopping);
			if (score < 0)
			{
				continue; // MP high enough, or plain melee (and a not-yet-starved archer) that don't need recharge
			}
			if (score < bestScore)
			{
				bestScore = score;
				best = m.npc;
			}
		}
		// The human leader was never a Recharge candidate (this loop only walks recruited members). On an offline
		// server the human is the party's most important member, so a mana-using leader must get battery too - and by
		// the SAME role rules as a recruited member, so it also covers a human Sword Singer / Dancer (song/dance MP)
		// and a genuinely bow-starved human archer, not just mage classes. Recharge can't target a class that itself
		// knows Recharge (Elder / SE), so those are excluded.
		final Player owner = state.owner;
		if ((owner != npc) && !owner.isDead() && (npc.calculateDistance2D(owner) <= SUPPORT_RANGE) && (owner.getKnownSkill(RECHARGE_ID) == null))
		{
			final int score = rechargeScore(npc, owner, PhantomManager.roleForClass(owner.getPlayerClass()), raid, threshold, state.rechargeTopping);
			if ((score >= 0) && (score < bestScore))
			{
				bestScore = score;
				best = owner;
			}
		}
		return best;
	}

	/** Recharge priority for a member a module Recharge band takes on although its role never needs battery (FPC-642): last. */
	private static final int BAND_ONLY_RECHARGE_PRIORITY = 4;

	/**
	 * A Bounty Hunter spends MP on Spoil, stuns and its other attack skills, so a party Elder or Shillien Elder keeps it
	 * going without being asked (FPC-871): taken on under 30% MP, topped up to 70%, after every mana user. A module
	 * Recharge band for the member still wins.
	 */
	static final SupportBand BOUNTY_HUNTER_RECHARGE = SupportBand.of(30, 70);

	/**
	 * Recharge score of one candidate (lower is recharged first: role order, then the most drained), or {@code -1} when
	 * it is not taken on. A module Recharge band (FPC-642) decides when the member is taken on and when it is let go,
	 * and lets a role that normally needs no battery be recharged last; without a band the server's line and role
	 * order decide. The caller has already left out classes that know Recharge themselves.
	 * @param coreLine the server's MP line for this moment (normal or raid)
	 * @param topping the members this supporter is topping up under a band
	 */
	static int rechargeScore(Player supporter, Player target, PartyRole role, boolean raid, int coreLine, Set<Integer> topping)
	{
		final int mp = target.getCurrentMpPercent();
		SupportBand band = ModuleSupport.bandsActive() ? ModuleSupport.band(supporter, target, ModuleSupport.BandKind.RECHARGE, raid) : null;
		if ((band == null) && (role == PartyRole.BOUNTY_HUNTER))
		{
			band = BOUNTY_HUNTER_RECHARGE; // FPC-871
		}
		int prio;
		if (band == null)
		{
			if (mp >= coreLine)
			{
				return -1;
			}
			prio = rechargePriority(role, mp);
			if (prio < 0)
			{
				return -1;
			}
		}
		else
		{
			if (!PhantomSupportBands.wants(topping, band, target.getObjectId(), mp))
			{
				return -1;
			}
			prio = rechargePriority(role, mp);
			if (prio < 0)
			{
				prio = BAND_ONLY_RECHARGE_PRIORITY;
			}
		}
		return (prio * 1000) + mp;
	}

	/**
	 * Recharge priority for a party role given its current MP% (lower number = topped up first), or {@code -1} if
	 * this role/state does not need battery at all. Healers first (they keep everyone alive), then the tank, then the
	 * other mana users - caster DPS, singers and dancers (their songs/dances ARE the party's damage and they know no
	 * Recharge), and support buffers - and finally a genuinely bow-starved archer (its MP funds plain shots, not the
	 * party's spells, so it is last). Plain melee and a not-yet-starved archer return -1. Shared by the recruited-member
	 * scan and the human-leader check so both are judged by the same rules.
	 */
	static int rechargePriority(PartyRole role, int mp)
	{
		if (role == PartyRole.HEALER)
		{
			return 0;
		}
		if (role == PartyRole.TANK)
		{
			return 1;
		}
		if (role.isSupport() || (role == PartyRole.NUKER) || (role == PartyRole.SINGER) || (role == PartyRole.DANCER))
		{
			return 2;
		}
		if ((role == PartyRole.ARCHER) && (mp < ARCHER_SKILL_PARK_MP))
		{
			return 3;
		}
		return -1;
	}

	/** The debuffs one cleanse skill can remove, or {@code null} when {@code id} is not a cleanse. */
	static Set<AbnormalType> cleansableBy(int id)
	{
		switch (id)
		{
			case PURIFY_ID:
				return CLEANSE_PURIFY;
			case CURE_POISON_ID:
				return CLEANSE_POISON;
			case CURE_BLEEDING_ID:
				return CLEANSE_BLEEDING;
			default:
				return null;
		}
	}

	/**
	 * Every cleanse this support can cast right now, broadest first (Purify, Cure Poison, Cure Bleeding). Checked each tick,
	 * so a cleanse on reuse or short of MP gives way to another one that still fits, and a newly learned one is used at once.
	 */
	static List<Skill> castableCleanses(Player npc)
	{
		List<Skill> list = null;
		for (int id : CLEANSE_PRIORITY)
		{
			final Skill known = npc.getKnownSkill(id);
			if ((known != null) && castable(npc, known))
			{
				if (list == null)
				{
					list = new ArrayList<>(CLEANSE_PRIORITY.length);
				}
				list.add(known);
			}
		}
		return (list == null) ? List.of() : list;
	}

	/**
	 * A party member in range carrying a debuff this support's cleanse can actually remove (the tank first, since a
	 * paralyzed/held tank drops the boss), or {@code null}. Matching the carried debuff against the cleanse's removable
	 * set keeps it from casting on an uncurable debuff.
	 */
	private Player pickCleanseTarget(Member state, Set<AbnormalType> removable)
	{
		if (removable.isEmpty())
		{
			return null;
		}
		if (homeParty(state) == null)
		{
			return ((state.allied == null) && inSupportRange(state, state.owner) && carriesRemovable(state.owner, removable)) ? state.owner : null;
		}
		Player found = null;
		for (Player member : homeParty(state).getMembers())
		{
			if (member.isDead() || !inSupportRange(state, member) || !carriesRemovable(member, removable))
			{
				continue;
			}
			if (_mgr.isTankPlayer(state, member))
			{
				return member; // a debuffed tank is the priority
			}
			if (found == null)
			{
				found = member;
			}
		}
		return found;
	}

	private boolean inSupportRange(Member state, Player who)
	{
		return (who != null) && (state.npc.calculateDistance2D(who) <= SUPPORT_RANGE);
	}

	/** {@code true} if {@code who} carries any debuff whose abnormal type is in this cleanse's removable set. */
	static boolean carriesRemovable(Player who, Set<AbnormalType> removable)
	{
		if (who == null)
		{
			return false;
		}
		for (BuffInfo info : who.getEffectList().getDebuffs())
		{
			if (removable.contains(info.getSkill().getAbnormalType()))
			{
				return true;
			}
		}
		return false;
	}

	boolean maintainPartyBuffs(Member state)
	{
		if (buffs(state).isEmpty())
		{
			return false;
		}
		final Player owner = state.owner;
		// Upkeep order, one buff per tick: SELF first (so e.g. Acumen lands and the buffer casts the rest faster),
		// then any OTHER support classes (get them ready so they help buff too), then the human leader, then everyone
		// else (recruited DPS/tank and any human members). Recruited members ARE maintained now - they spawn with the
		// full kit (PhantomBuffs.applyFullBuffs mirrors the maintained kit), so upkeep finds their slots filled and
		// casts nothing until a 20-minute buff actually lapses. That keeps "buff everyone" cheap: no full re-cast
		// before a pull (the old MP-drain), just gap-filling as buffs expire. needsBuff/reserve still gate each cast.
		if (castFirstMissing(state, state.npc, PhantomBuffs.Tier.SELF))
		{
			return true;
		}
		// Other support members before the rest, so the party's buffers come up first and can share the work.
		for (Player member : partyPlayers(partyAnchor(state)))
		{
			if (member == state.npc)
			{
				continue;
			}
			final Member m = _mgr._members.get(member.getObjectId());
			if ((m != null) && m.isSupport() && castFirstMissing(state, member, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		if ((state.allied == null) && castFirstMissing(state, owner, PhantomBuffs.Tier.LEADER)) // an allied party's player is buffed by its own party
		{
			return true;
		}
		for (Player member : partyPlayers(partyAnchor(state)))
		{
			if ((member == state.npc) || (member == owner))
			{
				continue;
			}
			final Member m = _mgr._members.get(member.getObjectId());
			if ((m != null) && m.isSupport())
			{
				continue; // other supports handled in the pass above
			}
			if (castFirstMissing(state, member, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		// Pets and servitors last, with the fighter kit, once every player is covered (FPC-401).
		for (Summon summon : partySummons(partyAnchor(state)))
		{
			if (castFirstMissing(state, summon, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The pets and servitors of the party's players (or of the solo leader), dead ones included so a pet corpse can be
	 * raised. {@code Party.getMembers()} holds players only, so the support scans add these on their own (FPC-401).
	 * @param owner the party leader
	 * @return every summon out in the party
	 */
	static List<Summon> partySummons(Player owner)
	{
		List<Summon> out = null;
		for (Player member : owner.isInParty() ? owner.getParty().getMembers() : List.of(owner))
		{
			final Summon summon = member.getSummon();
			if (summon != null)
			{
				if (out == null)
				{
					out = new ArrayList<>(4);
				}
				out.add(summon);
			}
		}
		return (out == null) ? List.of() : out;
	}

	/**
	 * The most hurt living pet or servitor in range under {@code threshold}, for {@code healer}, that nobody is already
	 * healing (critically low ones even then), or {@code null}.
	 */
	static Summon mostHurtSummon(Player healer, Player owner, int threshold, int range)
	{
		Summon worst = null;
		int worstPct = threshold;
		for (Summon summon : partySummons(owner))
		{
			final int pct = (int) ((summon.getCurrentHp() * 100) / Math.max(1, summon.getMaxHp()));
			if (summon.isDead() || (healer.calculateDistance2D(summon) > range) || (pct >= worstPct))
			{
				continue;
			}
			if ((pct >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && (getInstance().healCovered(summon) || PhantomBuddyManager.getInstance().isHealing(summon)))
			{
				continue;
			}
			worst = summon;
			worstPct = pct;
		}
		return worst;
	}

	/**
	 * A dead pet in range that Resurrection can raise (servitors vanish on death) and that nobody is raising yet, or
	 * {@code null}. A pet whose owner already has a revive offer pending is skipped.
	 */
	static Summon petCorpse(Player rezzer, Player owner, int range, long now)
	{
		for (Summon summon : partySummons(owner))
		{
			if (!summon.isPet() || !summon.isDead() || (rezzer.calculateDistance2D(summon) > range))
			{
				continue;
			}
			final Player master = summon.getOwner();
			if ((master != null) && master.isReviveRequested() && master.isRevivingPet())
			{
				continue;
			}
			if (PhantomBuffs.isResClaimed(summon.getObjectId(), rezzer.getObjectId(), now))
			{
				continue;
			}
			return summon;
		}
		return null;
	}

	/**
	 * The in-combat raid within {@link #RAID_CURSE_CAST_RANGE} whose Raid Curse a cast from {@code npc} would draw: the core skill see rule
	 * (Creature, "Players which are 9 levels above a Raid Boss and cast a skill nearby") silences a caster more than
	 * {@link PhantomPartyManager#RAID_CURSE_LEVEL_GAP} levels above a raid in combat, unless DisableRaidCurse is on or the raid gives no curse (FPC-516).
	 * @return that raid, or {@code null} when a cast here is safe
	 */
	static Attackable raidCurser(Player npc)
	{
		if (NpcConfig.RAID_DISABLE_CURSE)
		{
			return null;
		}
		for (Attackable mob : World.getInstance().getVisibleObjectsInRange(npc, Attackable.class, RAID_CURSE_CAST_RANGE))
		{
			if (mob.isRaid() && !mob.isDead() && mob.isInCombat() && mob.giveRaidCurse() && ((npc.getLevel() - mob.getLevel()) > PhantomPartyManager.RAID_CURSE_LEVEL_GAP))
			{
				return mob;
			}
		}
		return null;
	}

	/**
	 * Holds a member's casts near a raid that would curse it ({@link #raidCurser}). Orders it was given (rebuff, a named buff, heal me,
	 * sing or dance) are dropped, and it tells the party why, once per raid or whenever such an order came in (FPC-516).
	 * @return {@code true} when it must not cast this tick
	 */
	boolean holdForRaidCurse(Member state)
	{
		final Attackable raid = raidCurser(state.npc);
		if (raid == null)
		{
			return false;
		}
		final boolean ordered = state.rebuffing || (state.pendingBuff != null) || state.healNow || state.songsRequested || (state.pendingSong != null);
		state.rebuffing = false;
		state.rebuffQueue = null;
		state.rebuffPartyCast = null;
		state.rebuffTooFar = null;
		state.pendingBuff = null;
		state.pendingBuffTarget = null;
		state.healNow = false;
		state.songsRequested = false;
		state.songQueue = null;
		state.pendingSong = null;
		if (ordered || (state.raidCurseWarnedId != raid.getObjectId()))
		{
			state.raidCurseWarnedId = raid.getObjectId();
			_mgr.deliver(state, "can't cast near " + raid.getName() + ", I'm " + (state.npc.getLevel() - raid.getLevel()) + " levels above it and it would curse me");
		}
		return true;
	}

	/** Begins a forced (re)buff: every {@code targets} entry is owed a full archetype kit, served one cast per tick. */
	void startRebuff(Member state, List<Creature> targets)
	{
		state.rebuffQueue = targets;
		state.rebuffIdx = 0;
		state.rebuffRefusals = 0;
		state.rebuffPartyCast = new HashSet<>();
		state.rebuffTooFar = new ArrayList<>();
		state.rebuffing = !targets.isEmpty();
		if (PhantomOrderTrace.on())
		{
			PhantomOrderTrace.log(state.npc, "ORDER rebuff received: role=" + state.role + " support=" + state.isSupport() + " targets=" + targets.size() + " kit=" + buffs(state).size() + " buffs, " + PhantomOrderTrace.doing(state.npc));
		}
	}

	/**
	 * The "buff all" / "rebuff" target queue, ordered to match the automatic upkeep priority: the acting support
	 * itself first, then any OTHER support members, then the human leader, then everyone else. A plain copy of
	 * {@code getMembers()} would follow the party-list order and could buff a DD before the party's own healers/
	 * buffers - this guarantees the intended self -> support -> user -> members order for the explicit order too.
	 */
	List<Creature> partyTargets(Member state)
	{
		final Player owner = state.owner;
		final Player self = state.npc;
		final List<Player> source = partyPlayers(partyAnchor(state));
		final Set<Player> ordered = new LinkedHashSet<>(); // preserves insertion order and de-duplicates
		ordered.add(self); // self first, so its own kit is up and it buffs the rest at full speed
		for (Player p : source) // then the other support classes, so the party's buffers come online early
		{
			final Member m = _mgr._members.get(p.getObjectId());
			if ((m != null) && m.isSupport())
			{
				ordered.add(p);
			}
		}
		if ((owner != self) && (state.allied == null))
		{
			ordered.add(owner); // the human leader
		}
		ordered.addAll(source); // everyone else, in party order (already-queued targets are skipped by the set)
		final List<Creature> out = new ArrayList<>(ordered);
		for (Summon summon : partySummons(partyAnchor(state)))
		{
			if (!summon.isDead())
			{
				out.add(summon); // pets and servitors last, after every player (FPC-401)
			}
		}
		return out;
	}

	/**
	 * "(re)buff" order: recast a full archetype kit on each queued target one buff per tick, ignoring how long the
	 * current one has left. Walks an index across the buff list per target; when a target's kit is done (or it is
	 * dead / out of range) it advances to the next, clearing the flag once the queue empties.
	 * @return {@code true} while still rebuffing (a cast was issued or the member is standing up to cast)
	 */
	private boolean forceRebuff(Member state)
	{
		final Player npc = state.npc;
		final List<Skill> all = buffs(state);
		while ((state.rebuffQueue != null) && !state.rebuffQueue.isEmpty())
		{
			final Creature target = state.rebuffQueue.get(0);
			if ((target == null) || target.isDead() || (npc.calculateDistance2D(target) > SUPPORT_RANGE))
			{
				if ((target != null) && !target.isDead() && (state.rebuffTooFar != null))
				{
					state.rebuffTooFar.add(target.getName()); // said when the order ends, so a skipped member is not a silent miss (FPC-516)
				}
				state.rebuffQueue.remove(0); // can't reach/buff this one now - skip to the next target
				state.rebuffIdx = 0;
				state.rebuffRefusals = 0;
				continue;
			}
			final boolean caster = PhantomBuffs.isCaster(target);
			final boolean tank = isTankTarget(target);
			while (state.rebuffIdx < all.size())
			{
				final Skill buff = all.get(state.rebuffIdx);
				// PERMANENT skip: not part of this target's kit (wrong archetype / Berserker on a tank), or out of a
				// reagent that won't refill on its own. Move past it so the rest of the kit still gets cast.
				if (!PhantomBuffs.wanted(buff.getId(), caster, PhantomBuffs.Tier.LEADER) || (tank && PhantomBuffs.tankAvoids(buff.getId())) || !PhantomBuffs.canAffordReagent(npc, buff))
				{
					state.rebuffIdx++;
					continue;
				}
				// TEMPORARY: on cooldown or not enough MP right now. A real buffer waits and completes the requested
				// kit rather than dropping the buff - hold on this same buff (index NOT advanced) and retry next tick.
				if (PhantomBuffs.coveredByOtherBuffer(target, buff))
				{
					state.rebuffIdx++; // another buffer's skill already fills this slot (FPC-273) - don't overwrite it
					continue;
				}
				if (PhantomBuffs.landedThisOrder(target, buff, state.rebuffPartyCast))
				{
					state.rebuffIdx++; // a party-wide chant this order already cast reached this member too (FPC-364)
					continue;
				}
				if (npc.isSkillDisabled(buff))
				{
					traceOrder(state, "rebuff " + buff.getName() + " waits: skill disabled (reuse " + npc.getSkillRemainingReuseTime(buff.getReuseHashCode()) + " ms, allSkillsDisabled=" + npc.isAllSkillsDisabled() + ")");
					return true;
				}
				if (npc.getCurrentMp() < buff.getMpConsume())
				{
					traceOrder(state, "rebuff " + buff.getName() + " waits: mp " + (int) npc.getCurrentMp() + " < " + buff.getMpConsume());
					return false; // out of MP: keep the order, but let the MP rest below run instead of standing dry (FPC-364)
				}
				if (!readyToCast(npc))
				{
					return true; // getting up first; cast this same buff next tick (index NOT advanced, so it isn't skipped)
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					state.rebuffIdx++; // another support (or the buddy) is already (re)casting a buff in this slot - skip so it isn't doubled
					continue;
				}
				_mgr.dbgBuff(npc, target, buff, "rebuff");
				npc.setTarget(target);
				final boolean started = castClaimedBuff(state, target, buff);
				if (PhantomOrderTrace.on())
				{
					PhantomOrderTrace.log(npc, (started ? "rebuff cast " : "rebuff cast DID NOT START ") + buff.getName() + " on " + target.getName() + " (controller " + state.play.combat.lastOutcome() + ", refusals " + state.rebuffRefusals + ", " + PhantomOrderTrace.doing(npc) + ")");
				}
				if (started)
				{
					if (buff.getTargetType() == TargetType.PARTY)
					{
						state.rebuffPartyCast.add(buff.getId());
					}
					state.rebuffIdx++;
					state.rebuffRefusals = 0;
				}
				else if ((state.play.combat.lastOutcome() == PhantomCombatController.Outcome.REJECTED) && (++state.rebuffRefusals >= REBUFF_MAX_REFUSALS))
				{
					// The server keeps refusing this buff (a native condition it can't meet right now). Skip it so the
					// rest of the kit and the remaining targets still get cast. Cooldown, MP and approach waits above
					// are not refusals and keep holding on the same buff.
					state.rebuffIdx++;
					state.rebuffRefusals = 0;
				}
				return true;
			}
			state.rebuffQueue.remove(0); // finished this target's full kit - on to the next
			state.rebuffIdx = 0;
			state.rebuffRefusals = 0;
		}
		if ((state.rebuffTooFar != null) && !state.rebuffTooFar.isEmpty())
		{
			_mgr.deliver(state, "couldn't reach " + String.join(", ", state.rebuffTooFar) + ", too far away"); // FPC-516
		}
		if (PhantomOrderTrace.on() && state.rebuffing)
		{
			PhantomOrderTrace.log(npc, "rebuff order finished");
		}
		state.rebuffing = false;
		state.rebuffQueue = null;
		state.rebuffPartyCast = null;
		state.rebuffTooFar = null;
		return false;
	}

	/** Casts the first buff this target is missing/about-to-lose that its archetype + tier actually wants. */
	private boolean castFirstMissing(Member state, Creature target, PhantomBuffs.Tier tier)
	{
		final Player npc = state.npc;
		if (target.isDead() || (npc.calculateDistance2D(target) > SUPPORT_RANGE))
		{
			return false;
		}
		final boolean caster = PhantomBuffs.isCaster(target);
		final boolean tank = isTankTarget(target);
		final List<Skill> corePick = new ArrayList<>();
		for (Skill buff : buffs(state))
		{
			if (PhantomBuffs.wanted(buff.getId(), caster, tier) && !(tank && PhantomBuffs.tankAvoids(buff.getId())))
			{
				corePick.add(buff); // the target's archetype kit, minus role-inappropriate buffs (Berserker on a tank)
			}
		}
		// A module may pick this target's buffs itself, even ones the core would not pick for its class (FPC-654).
		for (Skill buff : PhantomBuffPlans.forTarget(npc, target, corePick, knownBuffs(state)))
		{
			if (!PhantomBuffPlans.canAfford(npc, buff) || !PhantomBuffPlans.groupAllowed(npc, buff))
			{
				continue; // out of MP or reagent (a module's free cast always passes), or a module stopped this party buff
			}
			// Presence keys on the abnormal SLOT + LEVEL, not the skill id - see PhantomBuffs.needsBuff. Different
			// buffer classes fill one slot with different skills (PD_UP is Shield 1040 / Chant of Shielding 1009 /
			// Blessings of Pa'agrio 1005), so keying on id looped a mixed-buffer party forever; and a STRONGER effect
			// already in the slot (a P.Atk herb over a low-level Might) would make an id/any-occupant check re-cast a
			// buff the engine keeps rejecting. needsBuff skips an equal-or-stronger slot, upgrades a weaker one, and
			// refreshes near expiry - so no loop, whatever is holding the slot.
			if (PhantomBuffs.needsBuff(target, buff, BUFF_REFRESH_SECONDS))
			{
				if (beingBuffedByAnother(state, target, buff))
				{
					continue; // another support is already landing a buff in this slot on this target - don't double-cast it
				}
				if (!readyToCast(npc))
				{
					return true; // getting up first; cast on the next tick
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					continue; // another bot buffer (party support or the personal buddy) is already landing a buff in this slot
				}
				_mgr.dbgBuff(npc, target, buff, "upkeep");
				npc.setTarget(target);
				castClaimedBuff(state, target, buff);
				return true;
			}
		}
		return false;
	}

	List<Skill> buffs(Member state)
	{
		if (state.buffs == null)
		{
			final List<Skill> list = new ArrayList<>();
			for (Skill skill : state.npc.getAllSkills())
			{
				if (isBuffSkill(skill))
				{
					list.add(skill);
				}
			}
			state.knownBuffs = list;
			state.buffs = ModuleSupport.buffs(state.npc, list);
		}
		return state.buffs;
	}

	/**
	 * Whether a party support counts {@code skill} as a buff: kept up in upkeep and cast on a "buff" or "give me X" request.
	 * Anything that heals is left out, so a continuous group heal or HoT (the Elder's) is not recast on cooldown like a buff.
	 */
	static boolean isBuffSkill(Skill skill)
	{
		if (skill.isPassive() || skill.isToggle() || !skill.isActive() || skill.isDebuff())
		{
			return false;
		}
		return skill.isContinuous() && (skill.getEffectPoint() >= 0) && !isHealId(skill.getId()) && !skill.hasEffectType(EffectType.HEAL, EffectType.CPHEAL, EffectType.MANAHEAL_PERCENT);
	}

	/**
	 * Whether a recruited party member would use {@code skill} when asked in party chat, with the same rules the request
	 * handling uses: a support class answers "buff" / "give me X" with any buff it knows (before module buff filters),
	 * "heal me" with its single target heals, raises the fallen with Resurrection and refills MP with Recharge; any class
	 * answers "summon" with Summon Friend and "cubic" with its cubic skills. For modules that list the skills an AI can use.
	 * Automatic support (cleanse, group heal) is not a chat request and is not included.
	 * @param member the party member (a recruit, or a character that would join as one)
	 * @param skill the skill to check
	 * @return {@code true} if the member knows the skill and a chat request can make it cast it
	 */
	public static boolean isRequestSkill(Player member, Skill skill)
	{
		if ((member == null) || (skill == null) || (member.getKnownSkill(skill.getId()) == null))
		{
			return false;
		}
		final int id = skill.getId();
		if ((id == PhantomServitorRules.SUMMON_FRIEND) || CUBIC_BY_SKILL.containsKey(id))
		{
			return true;
		}
		final Member recruit = getInstance()._members.get(member.getObjectId());
		final PartyRole role = (recruit != null) ? recruit.role : PhantomManager.roleForClass(member.getPlayerClass());
		if (!role.isSupport())
		{
			return false;
		}
		if ((id == RES_SKILL_ID) || (id == RECHARGE_ID) || isBuffSkill(skill))
		{
			return true;
		}
		for (int[] kit : new int[][]
		{
			FAST_HEAL_PRIORITY,
			STRONG_HEAL_PRIORITY,
			LIGHT_HEAL_PRIORITY
		})
		{
			for (int healId : kit)
			{
				if (healId == id)
				{
					return true; // "heal me" uses the fast heal, else any affordable light, fast or strong heal
				}
			}
		}
		return false;
	}

	/** Every buff the support knows, ignoring module buff filters (an explicit request from the player). */
	List<Skill> knownBuffs(Member state)
	{
		buffs(state);
		return state.knownBuffs;
	}

	private List<Skill> resolveKit(Member state, int[] ids)
	{
		final List<Skill> list = new ArrayList<>();
		for (int id : ids)
		{
			final Skill known = state.npc.getKnownSkill(id);
			if (known != null)
			{
				list.add(known);
			}
		}
		return list;
	}

	/** Known fast (2s-cast) heals, best first (resolved once). */
	List<Skill> fastHealKit(Member state)
	{
		if (!state.fastHealLookedUp)
		{
			state.fastHealLookedUp = true;
			state.fastHealKit = resolveKit(state, FAST_HEAL_PRIORITY);
		}
		return state.fastHealKit;
	}

	/** Known big heals for non-critical gaps, best first (resolved once). */
	List<Skill> strongHealKit(Member state)
	{
		if (!state.strongHealLookedUp)
		{
			state.strongHealLookedUp = true;
			state.strongHealKit = resolveKit(state, STRONG_HEAL_PRIORITY);
		}
		return state.strongHealKit;
	}

	/**
	 * The support skill a module picks for this moment, from every skill of the category the support could cast now; the
	 * server's own pick when no module answers (see {@link ModuleSupport}).
	 */
	private Skill supportChoice(Member state, Creature target, ModuleSupport.Category category, Skill chosen)
	{
		if ((chosen == null) || !ModuleSupport.active())
		{
			return chosen;
		}
		final List<Skill> options = new ArrayList<>();
		if (category == ModuleSupport.Category.GROUP_HEAL)
		{
			addCastable(state, groupHealKit(state), options);
		}
		else
		{
			addCastable(state, fastHealKit(state), options);
			addCastable(state, strongHealKit(state), options);
			final Skill light = lightHeal(state);
			if (light != null)
			{
				addCastable(state, List.of(light), options);
			}
		}
		if (!options.contains(chosen))
		{
			options.add(0, chosen);
		}
		return ModuleSupport.choose(state.npc, target, category, chosen, options);
	}

	private void addCastable(Member state, List<Skill> kit, List<Skill> out)
	{
		final Player npc = state.npc;
		for (Skill s : kit)
		{
			if (!out.contains(s) && !npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				out.add(s);
			}
		}
	}

	/**
	 * Re-resolves the support kits (heals, res, recharge, buffs) when the support's known skills changed: a member that
	 * learns a skill, or a higher level of one it knows, while recruited uses it at once instead of keeping the kit (and the
	 * old skill levels) it was recruited with.
	 */
	private static void refreshSupportKits(Member state)
	{
		final long known = skillSignature(state.npc);
		if (state.supportKitSkills == known)
		{
			return;
		}
		state.supportKitSkills = known;
		state.fastHealLookedUp = false;
		state.strongHealLookedUp = false;
		state.groupHealLookedUp = false;
		state.lightHealLookedUp = false;
		state.lightHeal = null;
		state.resLookedUp = false;
		state.rechargeLookedUp = false;
		state.buffs = null;
	}

	/**
	 * A fingerprint of the known skills and their levels: it changes when a skill is learned, forgotten or raised a level
	 * (a level up replaces the skill object but keeps the skill count). Order independent.
	 */
	static long skillSignature(Player player)
	{
		long sum = 0;
		int count = 0;
		for (Skill skill : player.getAllSkills())
		{
			final long key = ((long) skill.getId() << 16) | (skill.getLevel() & 0xFFFF);
			sum += key * 0x9E3779B97F4A7C15L;
			count++;
		}
		return (sum * 31) + count;
	}

	/** The first heal in {@code kit} the support can actually cast right now - not disabled, MP covered, reagent in stock. */
	private Skill firstCastable(Member state, List<Skill> kit)
	{
		final Player npc = state.npc;
		for (Skill s : kit)
		{
			if (!npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * The best FAST heal the support can cast right now (Greater Battle Heal, then Battle Heal) - the reactive
	 * workhorse for emergencies and combat spikes. Speed over power: never a slow (5s) heal here.
	 */
	Skill emergencyHeal(Member state)
	{
		return firstCastable(state, fastHealKit(state));
	}

	/**
	 * Any heal the support can actually cast this moment, cheapest first - the low-MP fallback so healing never stops
	 * while some heal remains affordable. A nearly-OOM healer that can no longer pay for Greater/Battle Heal still
	 * casts plain Heal (or a strong heal if that is somehow all it has). Tries: cheap Heal, then a fast heal, then a
	 * strong heal.
	 */
	private Skill anyAffordableHeal(Member state)
	{
		final Player npc = state.npc;
		final Skill light = lightHeal(state); // Heal (1011) then Battle Heal - the cheapest per cast
		if ((light != null) && !npc.isSkillDisabled(light) && (npc.getCurrentMp() >= light.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, light))
		{
			return light;
		}
		final Skill fast = firstCastable(state, fastHealKit(state));
		if (fast != null)
		{
			return fast;
		}
		return firstCastable(state, strongHealKit(state));
	}

	/**
	 * The best STRONG heal for a big, non-critical gap where there's time to cast: Greater Battle Heal, then Major
	 * Heal (MP-cheap; also the low-MP fallback), then Greater Heal. A support that knows no big heal (a Cleric under 40)
	 * casts its plain heal for a non-critical gap: Battle Heal is kept for targets under the critical line.
	 */
	private Skill strongHeal(Member state)
	{
		final Skill s = firstCastable(state, strongHealKit(state));
		if (s != null)
		{
			return s;
		}
		if (strongHealKit(state).isEmpty())
		{
			final Skill light = lightHeal(state);
			if (light != null)
			{
				return light;
			}
		}
		return emergencyHeal(state);
	}

	/** The cheapest heal this support knows (for small top-offs); falls back to a fast heal if it knows no cheap one. */
	Skill lightHeal(Member state)
	{
		if (!state.lightHealLookedUp)
		{
			state.lightHealLookedUp = true;
			for (int id : LIGHT_HEAL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
				if (known != null)
				{
					state.lightHeal = known;
					break;
				}
			}
			if (state.lightHeal == null)
			{
				final List<Skill> kit = fastHealKit(state); // no cheap heal known - fall back to a fast heal it has
				state.lightHeal = kit.isEmpty() ? null : kit.get(kit.size() - 1);
			}
		}
		return state.lightHeal;
	}

	/** All party/group heals this support knows, strongest first (resolved once). */
	List<Skill> groupHealKit(Member state)
	{
		if (!state.groupHealLookedUp)
		{
			state.groupHealLookedUp = true;
			final List<Skill> list = new ArrayList<>();
			for (int id : GROUP_HEAL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
				if (known != null)
				{
					list.add(known);
				}
			}
			state.groupHealKit = list;
		}
		return state.groupHealKit;
	}

	/** The strongest party/group heal the support can afford (MP + reagent) and cast right now, or {@code null}. */
	private Skill groupHeal(Member state)
	{
		final Player npc = state.npc;
		for (Skill s : groupHealKit(state))
		{
			if (!npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				return s;
			}
		}
		return null;
	}

	/** How many living party members in support range are hurt below {@code threshold} (drives the group-heal decision). */
	private int countHurtBelow(Member state, int threshold)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return (!state.owner.isDead() && (state.owner.getCurrentHpPercent() < threshold)) ? 1 : 0;
		}
		int hurt = 0;
		for (Player member : party.getMembers())
		{
			if (!member.isDead() && (npc.calculateDistance2D(member) <= SUPPORT_RANGE) && (member.getCurrentHpPercent() < threshold))
			{
				hurt++;
			}
		}
		return hurt;
	}

	/**
	 * The heal to use on {@code target}: a FAST heal for a critically low target (speed saves it), the strong
	 * MP-efficient heal for a big but non-critical gap (there's time), else the cheap heal for a small top-off.
	 * Saves the expensive heal's MP for when it actually matters.
	 */
	private Skill chooseHeal(Member state, Player target, boolean raid)
	{
		if (target.getCurrentHpPercent() <= PhantomSupportBands.critical(healBand(state, target, raid), FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP))
		{
			return emergencyHeal(state); // dying - fast heal, not a slow big one
		}
		if ((100 - target.getCurrentHpPercent()) >= BIG_HEAL_DEFICIT)
		{
			return strongHeal(state); // big non-critical gap - the MP-smart strong heal
		}
		final Skill light = lightHeal(state);
		return (light != null) ? light : emergencyHeal(state);
	}

	Skill res(Member state)
	{
		// Rez capability is data-driven: any member whose class naturally learned Resurrection (1016) can raise the
		// fallen - not only the HEALER role. In this datapack that is the Cleric/Oracle line (HEALER) AND the Prophet
		// line (BUFFER, which inherits Cleric's Resurrection); both run the support tick, so both now rez. A class
		// that never learned it (a pure mage nuker, an Orc buffer) simply resolves to null and never enters the loop.
		if (!state.resLookedUp)
		{
			state.res = state.npc.getKnownSkill(RES_SKILL_ID);
			state.resLookedUp = true;
		}
		return state.res;
	}

	/** An HP heal (not a Recharge, buff or cleanse), so "another healer is on it" really means the target is being healed. */
	private static boolean isHpHeal(Skill skill)
	{
		return (skill != null) && (skill.hasEffectType(EffectType.HEAL) || isHealId(skill.getId()));
	}

	private static boolean isHealId(int id)
	{
		for (int[] kit : new int[][]
		{
			FAST_HEAL_PRIORITY,
			STRONG_HEAL_PRIORITY,
			GROUP_HEAL_PRIORITY,
			LIGHT_HEAL_PRIORITY
		})
		{
			for (int healId : kit)
			{
				if (healId == id)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Gate a cast behind standing up. standUp() is a ~2.5s animation and a resting member is paralyzed while
	 * seated, so a spell fired in the same tick would silently fail (checkUseMagicConditions rejects paralysis).
	 * @return {@code true} if the member is already standing and may cast now; {@code false} if it just began
	 *         getting up - the caller must return and retry next tick (without consuming any one-shot order) so the
	 *         action lands once it is on its feet.
	 */
	static boolean readyToCast(Player npc)
	{
		if (npc.isSitting())
		{
			npc.standUp();
			return false;
		}
		return true;
	}
}
