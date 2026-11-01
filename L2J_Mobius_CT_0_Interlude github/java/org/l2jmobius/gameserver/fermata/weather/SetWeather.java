package org.l2jmobius.gameserver.fermata.weather;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0001}: installs a bounded presentation-only weather target. Exactly 100 bytes.
 */
public class SetWeather extends FermataServerPacket
{
	private final FermataWeather.Settings _settings;
	
	SetWeather(FermataWeather.Settings settings)
	{
		super(0x0001);
		_settings = settings;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeByte(_settings.precipitation().getId());
		buffer.writeDouble(_settings.intensity());
		buffer.writeDouble(_settings.windDirectionDegrees());
		buffer.writeDouble(_settings.windStrength());
		buffer.writeDouble(_settings.gustiness());
		buffer.writeDouble(_settings.cloudCover());
		buffer.writeDouble(_settings.lightningPerMinute());
		buffer.writeDouble(_settings.transitionSeconds());
		buffer.writeDouble(_settings.wettingSeconds());
		buffer.writeDouble(_settings.dryingSeconds());
		buffer.writeDouble(_settings.puddleAmount());
		buffer.writeDouble(_settings.snowAccumulationSeconds());
		buffer.writeDouble(_settings.snowMeltSeconds());
	}
}
