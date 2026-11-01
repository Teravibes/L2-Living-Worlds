package org.l2jmobius.gameserver.fermata.companion.api;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;

/**
 * Registration point between the companion core, its abilities and the protocol layer. Each side registers its implementation at server start; until then the defaults refuse safely.
 */
public final class CompanionApi
{
	/**
	 * Implemented by the companion core: handles one decoded request.
	 */
	public interface Requests
	{
		void handle(Player player, CompanionRequest request);
	}

	/**
	 * Implemented by the protocol layer: encodes views for the player's connection.
	 */
	public interface Output
	{
		/**
		 * @param player : The player.
		 * @return true when the player's session negotiated the companion capability.
		 */
		boolean supports(Player player);

		void roster(Player player, long opId, CompanionViews.Roster roster);

		void inspect(Player player, CompanionViews.Inspect inspect);

		void result(Player player, CompanionViews.Result result);

		void abilities(Player player, CompanionViews.Abilities abilities);
	}

	/**
	 * Implemented by the abilities layer: the family skill book and the validated cast.
	 */
	public interface AbilityBook
	{
		/**
		 * @param familyId : The family id (0-32).
		 * @return the family's two active skill ids, in order.
		 */
		int[] activeSkills(int familyId);

		/**
		 * @param familyId : The family id (0-32).
		 * @return the family's passive skill id.
		 */
		int passiveSkill(int familyId);

		/**
		 * Cast one of the companion's own actives after the core validated ownership and incarnation.
		 * @param owner : The owner.
		 * @param companion : The active companion.
		 * @param skillId : One of the companion family's actives.
		 * @param target : The resolved target, or null for self and area abilities.
		 * @param ctrl : ctrl held.
		 * @param shift : shift held.
		 * @return OK when the cast started, otherwise the refusal.
		 */
		CompanionReason cast(Player owner, Summon companion, int skillId, WorldObject target, boolean ctrl, boolean shift);
	}

	private static volatile Requests _requests = (player, request) ->
	{
	};

	private static volatile Output _output = new Output()
	{
		@Override
		public boolean supports(Player player)
		{
			return false;
		}

		@Override
		public void roster(Player player, long opId, CompanionViews.Roster roster)
		{
		}

		@Override
		public void inspect(Player player, CompanionViews.Inspect inspect)
		{
		}

		@Override
		public void result(Player player, CompanionViews.Result result)
		{
		}

		@Override
		public void abilities(Player player, CompanionViews.Abilities abilities)
		{
		}
	};

	private static volatile AbilityBook _abilities;

	private CompanionApi()
	{
	}

	public static Requests requests()
	{
		return _requests;
	}

	public static Output output()
	{
		return _output;
	}

	/**
	 * @return the ability book, or null before the abilities layer registered.
	 */
	public static AbilityBook abilities()
	{
		return _abilities;
	}

	public static void registerRequests(Requests requests)
	{
		_requests = requests;
	}

	public static void registerOutput(Output output)
	{
		_output = output;
	}

	public static void registerAbilities(AbilityBook abilities)
	{
		_abilities = abilities;
	}
}
