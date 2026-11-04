package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.fermata.atlas.FermataCatalogs;
import org.l2jmobius.gameserver.fermata.autouse.AutoUseService;
import org.l2jmobius.gameserver.fermata.cctv.AdminCctv;
import org.l2jmobius.gameserver.fermata.combatmeter.SharedReportService;
import org.l2jmobius.gameserver.fermata.companion.CompanionService;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionAbilityBook;
import org.l2jmobius.gameserver.fermata.companion.admin.AdminAnimalTamer;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionApi;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionInstant;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionStatus;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionTick;
import org.l2jmobius.gameserver.fermata.companion.wire.CompanionOutput;
import org.l2jmobius.gameserver.fermata.spectate.AdminSpectate;
import org.l2jmobius.gameserver.fermata.polymorph.AdminPolymorph;
import org.l2jmobius.gameserver.fermata.warehouse.WarehouseRetention;
import org.l2jmobius.gameserver.fermata.weather.AdminWeather;
import org.l2jmobius.gameserver.handler.AdminCommandHandler;
import org.l2jmobius.gameserver.handler.EffectHandler;

/**
 * Starts the Fermata services once the world data is loaded and registers their admin commands.
 */
public final class FermataBootstrap
{
	private FermataBootstrap()
	{
	}
	
	/**
	 * Registers the Fermata effect handlers. Called right after the pack's effect master handler and before the skill data parses.
	 */
	public static void registerEffectHandlers()
	{
		EffectHandler.getInstance().registerHandler(CompanionStatus.class);
		EffectHandler.getInstance().registerHandler(CompanionTick.class);
		EffectHandler.getInstance().registerHandler(CompanionInstant.class);
	}
	
	public static void init()
	{
		FermataSchema.ensure();
		AdminCommandHandler.getInstance().registerHandler(new AdminSpectate());
		AdminCommandHandler.getInstance().registerHandler(new AdminCctv());
		AdminCommandHandler.getInstance().registerHandler(new AdminWeather());
		AdminCommandHandler.getInstance().registerHandler(new AdminPolymorph());
		FermataCatalogs.start();
		WarehouseRetention.start();
		AutoUseService.start();
		CompanionService.getInstance().start();
		CompanionApi.registerRequests(CompanionService.getInstance());
		CompanionAbilityBook.register();
		CompanionOutput.register();
		AdminCommandHandler.getInstance().registerHandler(new AdminAnimalTamer());
		SharedReportService.start();
		// Feature startup.
	}
}
