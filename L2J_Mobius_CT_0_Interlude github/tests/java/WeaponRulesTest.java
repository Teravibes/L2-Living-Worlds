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

import java.nio.file.Path;
import java.util.List;

import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.WeaponRules;

/**
 * The weapon rules ({@link WeaponRules}): strength, which weapons a class may use, the strongest one it owns, a coupon's pick, the weapon
 * it buys and the shadow reserve. Pure classes only, with the real class table.
 */
public class WeaponRulesTest
{
	private static final Path TABLE = Path.of("dist/game/modules/living-population/data/class_weapons.tsv");
	private static final int WARRIOR = 1; // BLUNT, POLE, SWORD
	private static final int HAWKEYE = 9; // BOW
	private static final int ROGUE = 7; // BOW, DAGGER (a first class: its path decides which)
	private static final int TREASURE_HUNTER = 8; // DAGGER
	private static final int WARLORD = 3; // BLUNT, POLE, SWORD
	private static final int MYSTIC = 10; // human mystic (a mage row)
	private static final int DUELIST = 88; // trains DUAL
	private static final int HUMAN_FIGHTER = 0; // a base fighter: any non-magic weapon

	private static int checks = 0;
	private static int failures = 0;

	private static LivingGear.Piece weapon(int id, String name, int grade, String type, boolean magic, int pAtk, int mAtk, long sell)
	{
		return new LivingGear.Piece(id, name, LivingGear.Kind.WEAPON, grade, type, magic, false, false, pAtk, mAtk, 0, 0, sell);
	}

	public static void main(String[] args)
	{
		check("the class table loads", WeaponRules.load(TABLE) && (WeaponRules.table() != null));
		testStrength();
		testUsable();
		testPath();
		testBest();
		testCoupon();
		testUpgrade();
		testCheapest();
		testReserve();
		testNoTable();
		System.out.println("WeaponRulesTest: " + (checks - failures) + "/" + checks + " checks passed.");
		System.exit((failures == 0) ? 0 : 1);
	}

	private static void testStrength()
	{
		final LivingGear.Piece slow = weapon(9001, "Slow Sword", 1, "SWORD", false, 100, 10, 1000L);
		final LivingGear.Piece fast = weapon(9002, "Fast Sword", 1, "SWORD", false, 90, 10, 1000L);
		final LivingGear.Piece staff = weapon(9003, "Staff", 1, "BLUNT", true, 50, 120, 1000L);
		WeaponRules.setSpeed(9001, 220); // 100 x 220 / 330 = 66.7
		WeaponRules.setSpeed(9002, 379); // 90 x 379 / 330 = 103.4
		check("P.Atk is scaled by attack speed over 330", Math.abs(WeaponRules.strength(slow) - (100.0 * 220 / 330)) < 1e-9);
		check("a faster weapon with the lower P.Atk is the stronger one", WeaponRules.strength(fast) > WeaponRules.strength(slow));
		check("a magic weapon counts its M.Atk, whatever its P.Atk", WeaponRules.strength(staff) == 120.0);
		final LivingGear.Piece unknown = weapon(9004, "No Speed Known", 0, "SWORD", false, 33, 0, 100L);
		check("a weapon with no speed recorded counts at 330", WeaponRules.strength(unknown) == 33.0);
	}

	private static void testUsable()
	{
		final LivingGear.Piece sword = weapon(1, "Sword", 0, "SWORD", false, 30, 0, 100L);
		final LivingGear.Piece bow = weapon(2, "Bow", 0, "BOW", false, 40, 0, 100L);
		final LivingGear.Piece staff = weapon(3, "Staff", 0, "BLUNT", true, 10, 30, 100L);
		final LivingGear.Piece dual = weapon(4, "Dual", 1, "DUAL", false, 60, 0, 100L);
		final LivingGear.Piece queen = weapon(7820, "Traveler Sword", 0, "SWORD", false, 35, 0, 0L);
		check("a warrior uses a sword, not a bow or a staff", WeaponRules.usable(WARRIOR, false, 0, sword) && !WeaponRules.usable(WARRIOR, false, 0, bow) && !WeaponRules.usable(WARRIOR, false, 0, staff));
		check("a hawkeye uses a bow, not a sword", WeaponRules.usable(HAWKEYE, false, 0, bow) && !WeaponRules.usable(HAWKEYE, false, 0, sword));
		check("a mystic uses only magic weapons", WeaponRules.usable(MYSTIC, true, 0, staff) && !WeaponRules.usable(MYSTIC, true, 0, sword));
		check("a base fighter uses any non-magic weapon, never a magic one", WeaponRules.usable(HUMAN_FIGHTER, false, 0, sword) && WeaponRules.usable(HUMAN_FIGHTER, false, 0, bow) && !WeaponRules.usable(HUMAN_FIGHTER, false, 0, staff));
		check("the current class decides: a duelist uses duals, a warrior does not", WeaponRules.usable(DUELIST, false, 0, dual) && !WeaponRules.usable(WARRIOR, false, 0, dual));
		check("only a class whose row trains DUAL pursues duals", WeaponRules.trainsDual(DUELIST, false) && !WeaponRules.trainsDual(WARRIOR, true) && !WeaponRules.trainsDual(HUMAN_FIGHTER, true));
		check("a PK count of 0 may use Miss Queen's weapon, a PK may not", WeaponRules.usable(WARRIOR, false, 0, queen) && !WeaponRules.usable(WARRIOR, false, 1, queen));
		check("a PK may use any other weapon", WeaponRules.usable(WARRIOR, false, 5, sword));
		check("an armor piece is no weapon", !WeaponRules.usable(WARRIOR, false, 0, new LivingGear.Piece(5, "Shirt", LivingGear.Kind.CHEST, 0, "LIGHT", false, false, false, 0, 0, 10, 0, 10L)));
		final LivingGear.Piece dWeapon = weapon(6, "D Sword", 1, "SWORD", false, 60, 0, 100L);
		check("the grade is the level's: a D weapon is not wearable at 19, is at 20", !WeaponRules.wearable(WARRIOR, false, 0, 19, dWeapon) && WeaponRules.wearable(WARRIOR, false, 0, 20, dWeapon));
	}

	private static void testPath()
	{
		final LivingGear.Piece sword = weapon(41, "Short Sword", 0, "SWORD", false, 8, 0, 100L);
		final LivingGear.Piece bow = weapon(42, "Bow", 0, "BOW", false, 23, 0, 100L);
		final LivingGear.Piece dagger = weapon(43, "Dagger", 0, "DAGGER", false, 9, 0, 100L);
		WeaponRules.setSpeed(41, 379);
		WeaponRules.setSpeed(42, 293);
		WeaponRules.setSpeed(43, 433);
		check("the bow out-scores the sword by P.Atk (why the path has to decide)", WeaponRules.strength(bow) > WeaponRules.strength(sword));
		check("a base fighter on its way to Warlord wears the sword, not the stronger bow", WeaponRules.best(List.of(sword, bow), HUMAN_FIGHTER, WARLORD, false, 0, 10) == sword);
		check("a base fighter on its way to Warlord takes no dagger either", !WeaponRules.usable(HUMAN_FIGHTER, WARLORD, false, 0, dagger));
		check("a base fighter on its way to Hawkeye takes the bow", WeaponRules.best(List.of(sword, bow), HUMAN_FIGHTER, HAWKEYE, false, 0, 10) == bow);
		check("a rogue on its way to Treasure Hunter takes the dagger, not the bow", WeaponRules.best(List.of(dagger, bow), ROGUE, TREASURE_HUNTER, false, 0, 30) == dagger);
		check("a rogue on its way to Hawkeye takes the bow, not the dagger", WeaponRules.best(List.of(dagger, bow), ROGUE, HAWKEYE, false, 0, 30) == bow);
		check("second class rows: a treasure hunter trains the dagger only, a hawkeye the bow only", WeaponRules.usable(TREASURE_HUNTER, false, 0, dagger) && !WeaponRules.usable(TREASURE_HUNTER, false, 0, bow) && !WeaponRules.usable(HAWKEYE, false, 0, dagger));
		check("buying follows the path: a future warlord buys the sword, not the bow", WeaponRules.upgrade(List.of(new LivingGear.Offer(bow, 100L, true), new LivingGear.Offer(sword, 100L, true)), 1000L, null, -1.0, HUMAN_FIGHTER, WARLORD, false, 0, 10).piece() == sword);
		check("a coupon list follows the goal class: a future warlord takes the sword", WeaponRules.couponPick(List.of(bow, sword), HUMAN_FIGHTER, false, 0, 10, WARLORD) == sword);
		check("without a path (the same class) the old rule holds: a base fighter may use the bow", WeaponRules.usable(HUMAN_FIGHTER, false, 0, bow));
	}

	private static void testBest()
	{
		final LivingGear.Piece shortSword = weapon(10, "Short Sword", 0, "SWORD", false, 20, 0, 100L);
		final LivingGear.Piece longSword = weapon(11, "Long Sword", 0, "SWORD", false, 30, 0, 100L);
		final LivingGear.Piece bow = weapon(12, "Bow", 0, "BOW", false, 90, 0, 100L);
		final LivingGear.Piece dSword = weapon(13, "D Sword", 1, "SWORD", false, 60, 0, 100L);
		final LivingGear.Piece shadow = weapon(14, "Shadow Item: D Sword", 1, "SWORD", false, 60, 0, 0L);
		check("the strongest usable one is worn, an unusable stronger bow is not", WeaponRules.best(List.of(shortSword, longSword, bow), WARRIOR, false, 0, 10) == longSword);
		check("a weapon above its grade is ignored, never compared against", WeaponRules.best(List.of(shortSword, dSword), WARRIOR, false, 0, 19) == shortSword);
		check("at grade the D weapon is the strongest", WeaponRules.best(List.of(shortSword, dSword), WARRIOR, false, 0, 20) == dSword);
		check("a tie goes to the permanent weapon over the shadow one, whichever order", WeaponRules.best(List.of(shadow, dSword), WARRIOR, false, 0, 20) == dSword && WeaponRules.best(List.of(dSword, shadow), WARRIOR, false, 0, 20) == dSword);
		check("beats: equal strength is a win only for the permanent one", WeaponRules.beats(dSword, shadow) && !WeaponRules.beats(shadow, dSword) && !WeaponRules.beats(dSword, dSword));
		check("nothing usable gives null", WeaponRules.best(List.of(bow), WARRIOR, false, 0, 10) == null);
	}

	private static void testCoupon()
	{
		final LivingGear.Piece sword = weapon(7816, "Trainee Sword", 0, "SWORD", false, 30, 0, 0L);
		final LivingGear.Piece bow = weapon(7817, "Trainee Bow", 0, "BOW", false, 30, 0, 0L);
		final LivingGear.Piece blunt = weapon(7818, "Trainee Club", 0, "BLUNT", false, 30, 0, 0L);
		check("a warrior takes the sword of the list", WeaponRules.couponPick(List.of(bow, blunt, sword), WARRIOR, false, 0, 10, WARRIOR) == sword);
		check("a hawkeye takes the bow", WeaponRules.couponPick(List.of(sword, bow), HAWKEYE, false, 0, 10, HAWKEYE) == bow);
		check("a tie between two types it uses goes to the lower id of the goal class's row", WeaponRules.couponPick(List.of(blunt, sword), WARRIOR, false, 0, 10, WARRIOR) == sword);
		check("a PK takes none of Miss Queen's weapons", WeaponRules.couponPick(List.of(sword), WARRIOR, false, 1, 10, WARRIOR) == null);
	}

	private static void testUpgrade()
	{
		final LivingGear.Piece worn = weapon(20, "Long Sword", 0, "SWORD", false, 30, 0, 100L);
		final LivingGear.Piece better = weapon(21, "Better Sword", 0, "SWORD", false, 40, 0, 100L);
		final LivingGear.Piece same = weapon(22, "Same Sword", 0, "SWORD", false, 30, 0, 100L);
		final LivingGear.Piece bow = weapon(23, "Strong Bow", 0, "BOW", false, 99, 0, 100L);
		final LivingGear.Piece dear = weapon(24, "Dear Sword", 0, "SWORD", false, 50, 0, 100L);
		final LivingGear.Piece grade = weapon(25, "D Sword", 1, "SWORD", false, 70, 0, 100L);
		final List<LivingGear.Offer> shop = List.of(new LivingGear.Offer(same, 100L, true), new LivingGear.Offer(better, 500L, true), new LivingGear.Offer(bow, 100L, true), new LivingGear.Offer(dear, 9000L, true), new LivingGear.Offer(grade, 100L, true));
		check("it buys the strongest it can afford and may wear, not the equal, the bow, the dear or the above-grade one", WeaponRules.upgrade(shop, 1000L, worn, -1.0, WARRIOR, false, 0, 10).piece() == better);
		check("with more adena the dearer, stronger one", WeaponRules.upgrade(shop, 10_000L, worn, -1.0, WARRIOR, false, 0, 10).piece() == dear);
		check("an equal weapon is never an upgrade", WeaponRules.upgrade(List.of(new LivingGear.Offer(same, 100L, true)), 1000L, worn, -1.0, WARRIOR, false, 0, 10) == null);
		check("nothing is bought while a coupon gives a weapon at least as strong", WeaponRules.upgrade(shop, 1000L, worn, WeaponRules.strength(better), WARRIOR, false, 0, 10) == null);
		check("a supply offer (second-hand, another bot's or a crafter's) is bought like a shop one", WeaponRules.upgrade(List.of(new LivingGear.Offer(better, 500L, false)), 1000L, worn, -1.0, WARRIOR, false, 0, 10).piece() == better);
		check("on equal strength the cheaper offer wins, then the permanent weapon", WeaponRules.upgrade(List.of(new LivingGear.Offer(better, 900L, true), new LivingGear.Offer(weapon(26, "Better Twin", 0, "SWORD", false, 40, 0, 100L), 700L, false)), 1000L, worn, -1.0, WARRIOR, false, 0, 10).piece().itemId() == 26);
		check("a bot with no weapon buys the strongest it can afford", WeaponRules.upgrade(shop, 1000L, null, -1.0, WARRIOR, false, 0, 10).piece() == better);
	}

	private static void testCheapest()
	{
		// FPC-680: an unarmed bot a few levels before its next grade buys the cheapest weapon that does, keeping its money for that grade.
		final LivingGear.Piece plain = weapon(30, "Plain Sword", 1, "SWORD", false, 40, 0, 100L);
		final LivingGear.Piece fine = weapon(31, "Fine Sword", 1, "SWORD", false, 60, 0, 100L);
		final LivingGear.Piece twin = weapon(32, "Plain Twin", 1, "SWORD", false, 45, 0, 100L);
		final LivingGear.Piece bow = weapon(33, "Cheap Bow", 1, "BOW", false, 50, 0, 100L);
		final List<LivingGear.Offer> shop = List.of(new LivingGear.Offer(fine, 5000L, true), new LivingGear.Offer(plain, 800L, true), new LivingGear.Offer(bow, 100L, true));
		check("it buys the cheapest weapon it may wear, not the strongest and not one its class does not train", WeaponRules.cheapest(shop, 10_000L, -1.0, WARRIOR, false, 0, 37).piece() == plain);
		check("on an equal price the stronger one", WeaponRules.cheapest(List.of(new LivingGear.Offer(plain, 800L, true), new LivingGear.Offer(twin, 800L, false)), 10_000L, -1.0, WARRIOR, false, 0, 37).piece() == twin);
		check("none it cannot afford", WeaponRules.cheapest(shop, 500L, -1.0, WARRIOR, false, 0, 37) == null);
		check("a weapon its coupon matches or beats is skipped for the next cheapest", WeaponRules.cheapest(shop, 10_000L, WeaponRules.strength(plain), WARRIOR, false, 0, 37).piece() == fine);
	}

	private static void testReserve()
	{
		final LivingGear.Piece cheap = weapon(30, "Shadow Item: Cheap C", 2, "SWORD", false, 100, 0, 0L);
		final LivingGear.Piece dear = weapon(31, "Shadow Item: Dear C", 2, "SWORD", false, 120, 0, 0L);
		final LivingGear.Piece bow = weapon(32, "Shadow Item: C Bow", 2, "BOW", false, 120, 0, 0L);
		final LivingGear.Piece plain = weapon(33, "C Sword", 2, "SWORD", false, 120, 0, 500L);
		final LivingGear.Piece shadowD = weapon(34, "Shadow Item: D Sword", 1, "SWORD", false, 60, 0, 0L);
		final List<LivingGear.Offer> list = List.of(new LivingGear.Offer(dear, 90_000L, true), new LivingGear.Offer(cheap, 60_000L, true), new LivingGear.Offer(bow, 10_000L, true), new LivingGear.Offer(plain, 1_000L, true), new LivingGear.Offer(shadowD, 5_000L, true));
		check("from C grade on it holds back the cheapest shadow weapon of its grade its class may wear", WeaponRules.reserve(list, WARRIOR, false, 0, 45) == 60_000L);
		check("not the bow's price (the class cannot use it), nor a permanent weapon's, nor a D one's", WeaponRules.reserve(list, WARRIOR, false, 0, 45) != 10_000L);
		check("a hawkeye holds back the bow's", WeaponRules.reserve(list, HAWKEYE, false, 0, 45) == 10_000L);
		check("nothing below C grade", WeaponRules.reserve(list, WARRIOR, false, 0, 39) == 0L);
		check("nothing when the shops sell no shadow weapon of its grade", WeaponRules.reserve(List.of(new LivingGear.Offer(plain, 1_000L, true)), WARRIOR, false, 0, 45) == 0L);
	}

	private static void testNoTable()
	{
		final LivingGear.Piece sword = weapon(40, "Sword", 0, "SWORD", false, 30, 0, 100L);
		final LivingGear.Piece staff = weapon(41, "Staff", 0, "BLUNT", true, 10, 30, 100L);
		check("a file that does not load reports it", !WeaponRules.load(Path.of("no/such/class_weapons.tsv")) && (WeaponRules.table() == null));
		check("with no table a magic weapon is for a mage class only", WeaponRules.usable(1, false, 0, sword) && !WeaponRules.usable(1, false, 0, staff) && WeaponRules.usable(10, true, 0, staff) && !WeaponRules.usable(10, true, 0, sword));
		check("with no table a class pursues duals only when the shop's fit lists them (the fallback given)", WeaponRules.trainsDual(88, true) && !WeaponRules.trainsDual(88, false));
	}

	private static void check(String what, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("  FAIL: " + what);
		}
	}
}
