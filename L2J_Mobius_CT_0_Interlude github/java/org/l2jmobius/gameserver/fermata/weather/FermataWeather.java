package org.l2jmobius.gameserver.fermata.weather;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;

/**
 * Capability-gated API for the presentation-only weather override. Per player and unicast: no schedule and no persistence. The client ends the override on restore or on any world-session teardown, so the server does not need to restore at logout.
 */
public final class FermataWeather
{
	public enum Precipitation
	{
		NONE(0),
		RAIN(1),
		SNOW(2);
		
		private final int _id;
		
		private Precipitation(int id)
		{
			_id = id;
		}
		
		public int getId()
		{
			return _id;
		}
	}
	
	/**
	 * Immutable, finite, protocol-bounded weather values.
	 */
	public record Settings(Precipitation precipitation, double intensity, double windDirectionDegrees, double windStrength, double gustiness, double cloudCover, double lightningPerMinute, double transitionSeconds, double wettingSeconds, double dryingSeconds, double puddleAmount, double snowAccumulationSeconds, double snowMeltSeconds)
	{
		public Settings
		{
			if (precipitation == null)
			{
				throw new IllegalArgumentException("Precipitation is required.");
			}
			
			final double[] values =
			{
				intensity,
				windDirectionDegrees,
				windStrength,
				gustiness,
				cloudCover,
				lightningPerMinute,
				transitionSeconds,
				wettingSeconds,
				dryingSeconds,
				puddleAmount,
				snowAccumulationSeconds,
				snowMeltSeconds
			};
			for (double value : values)
			{
				if (!Double.isFinite(value))
				{
					throw new IllegalArgumentException("Weather values must be finite.");
				}
			}
			
			intensity = clamp(intensity, 0, 1);
			windDirectionDegrees = normalizeDegrees(windDirectionDegrees);
			windStrength = clamp(windStrength, 0, 1);
			gustiness = clamp(gustiness, 0, 1);
			cloudCover = clamp(cloudCover, 0, 1);
			lightningPerMinute = clamp(lightningPerMinute, 0, 20);
			transitionSeconds = clamp(transitionSeconds, 1, 120);
			wettingSeconds = clamp(wettingSeconds, 5, 900);
			dryingSeconds = clamp(dryingSeconds, 10, 1800);
			puddleAmount = clamp(puddleAmount, 0, 1);
			snowAccumulationSeconds = clamp(snowAccumulationSeconds, 15, 1800);
			snowMeltSeconds = clamp(snowMeltSeconds, 15, 1800);
		}
	}
	
	private FermataWeather()
	{
	}
	
	/**
	 * @param player the recipient
	 * @param settings the override
	 * @return {@code true} if the player's session negotiated weather and the override was sent
	 */
	public static boolean set(Player player, Settings settings)
	{
		if ((settings == null) || !FermataProtocol.supports(player, FermataProtocol.SERVER_WEATHER))
		{
			return false;
		}
		
		player.sendPacket(new SetWeather(settings));
		return true;
	}
	
	/**
	 * @param player the recipient
	 * @return {@code true} if the player's session negotiated weather and the restore was sent
	 */
	public static boolean restore(Player player)
	{
		if (!FermataProtocol.supports(player, FermataProtocol.SERVER_WEATHER))
		{
			return false;
		}
		
		player.sendPacket(RestoreClientWeather.STATIC_PACKET);
		return true;
	}
	
	private static double clamp(double value, double minimum, double maximum)
	{
		return Math.max(minimum, Math.min(maximum, value));
	}
	
	private static double normalizeDegrees(double value)
	{
		final double normalized = value % 360;
		return normalized < 0 ? normalized + 360 : normalized;
	}
}
