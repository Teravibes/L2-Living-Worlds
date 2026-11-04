package org.l2jmobius.gameserver.fermata.weather;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * {@code //weather <none|rain|snow> [intensity] [windDegrees] [windStrength] [gustiness] [cloudCover] [lightningPerMinute] [transitionSeconds] [all]} sends an override and {@code //weather restore [all]} returns the local weather. It acts on the targeted player, or on the GM when the target is not a player;
 * {@code all} acts on every online player instead. Players who enter the world later get nothing, and every client drops the override when it leaves the world.
 */
public class AdminWeather implements IAdminCommandHandler
{
	private static final String USAGE = "Usage: //weather <none|rain|snow> [intensity] [windDegrees] [windStrength] [gustiness] [cloudCover] [lightningPerMinute] [transitionSeconds] [all], or //weather restore [all]";
	
	// Precipitation defaults, overridden by the optional arguments.
	private static final double[] NONE_DEFAULTS =
	{
		0,
		0,
		0.1,
		0.1,
		0.2,
		0,
		20
	};
	private static final double[] RAIN_DEFAULTS =
	{
		0.6,
		0,
		0.35,
		0.25,
		0.85,
		0,
		20
	};
	private static final double[] SNOW_DEFAULTS =
	{
		0.5,
		0,
		0.2,
		0.15,
		0.8,
		0,
		20
	};
	
	private static final double WETTING_SECONDS = 120;
	private static final double DRYING_SECONDS = 300;
	private static final double PUDDLE_AMOUNT = 0.6;
	private static final double SNOW_ACCUMULATION_SECONDS = 300;
	private static final double SNOW_MELT_SECONDS = 600;
	
	// FERMATA-ADAPT: add admin_weather to the pack's AdminCommands.xml; without an entry only the highest access level gets it.
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_weather"
	};
	
	@Override
	public boolean onCommand(String command, Player player)
	{
		final List<String> arguments = new ArrayList<>(Arrays.asList(command.trim().split("\\s+")));
		arguments.remove(0);
		if (arguments.isEmpty())
		{
			player.sendMessage(USAGE);
			return false;
		}
		
		final boolean all = "all".equalsIgnoreCase(arguments.get(arguments.size() - 1));
		if (all)
		{
			arguments.remove(arguments.size() - 1);
		}
		
		if (arguments.isEmpty())
		{
			player.sendMessage(USAGE);
			return false;
		}
		
		final Collection<Player> recipients = all ? World.getInstance().getPlayers() : Collections.singletonList(target(player));
		final String mode = arguments.remove(0).toLowerCase(Locale.ROOT);
		if (mode.equals("restore"))
		{
			if (!arguments.isEmpty())
			{
				player.sendMessage(USAGE);
				return false;
			}
			
			int sent = 0;
			for (Player recipient : recipients)
			{
				if (FermataWeather.restore(recipient))
				{
					sent++;
				}
			}
			
			player.sendMessage("Weather restored for " + sent + " of " + recipients.size() + " player(s). The others have no Fermata weather support.");
			return true;
		}
		
		final FermataWeather.Settings settings;
		try
		{
			settings = parse(mode, arguments);
		}
		catch (IllegalArgumentException e)
		{
			player.sendMessage(USAGE);
			return false;
		}
		
		int sent = 0;
		for (Player recipient : recipients)
		{
			if (FermataWeather.set(recipient, settings))
			{
				sent++;
			}
		}
		
		player.sendMessage("Weather override sent to " + sent + " of " + recipients.size() + " player(s). The others have no Fermata weather support.");
		return true;
	}
	
	private static Player target(Player player)
	{
		final WorldObject target = player.getTarget();
		return (target != null) && target.isPlayer() ? target.asPlayer() : player;
	}
	
	private static FermataWeather.Settings parse(String mode, List<String> arguments)
	{
		final FermataWeather.Precipitation precipitation;
		final double[] defaults;
		switch (mode)
		{
			case "none":
			{
				precipitation = FermataWeather.Precipitation.NONE;
				defaults = NONE_DEFAULTS;
				break;
			}
			case "rain":
			{
				precipitation = FermataWeather.Precipitation.RAIN;
				defaults = RAIN_DEFAULTS;
				break;
			}
			case "snow":
			{
				precipitation = FermataWeather.Precipitation.SNOW;
				defaults = SNOW_DEFAULTS;
				break;
			}
			default:
			{
				throw new IllegalArgumentException("Unknown precipitation.");
			}
		}
		
		if (arguments.size() > defaults.length)
		{
			throw new IllegalArgumentException("Too many arguments.");
		}
		
		final double[] values = defaults.clone();
		for (int index = 0; index < arguments.size(); index++)
		{
			values[index] = Double.parseDouble(arguments.get(index));
		}
		
		return new FermataWeather.Settings(precipitation, values[0], values[1], values[2], values[3], values[4], values[5], values[6], WETTING_SECONDS, DRYING_SECONDS, PUDDLE_AMOUNT, SNOW_ACCUMULATION_SECONDS, SNOW_MELT_SECONDS);
	}
	
	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
