package org.l2jmobius.gameserver.fermata.cctv;

import java.util.function.LongSupplier;

/**
 * One watched player's latest-only camera lease. It never keeps an input or history queue.
 */
public final class CctvLease
{
	public static final long INTERVAL = 33_333_334L;
	public static final long REFRESH = 5_000_000_000L;
	private static final long MAX_SAMPLE_AGE = 1_000_000_000L;

	public static final class Sample
	{
		public final long sequence;
		public final CctvWire.Pose pose;

		Sample(long sequence, CctvWire.Pose pose)
		{
			this.sequence = sequence;
			this.pose = pose;
		}
	}

	private long _token;
	private long _lastAccepted;
	private long _lastRequest;
	private long _sequence;
	private int _epoch = 1;
	private boolean _enabled;
	private Sample _latest;

	/**
	 * @param requested whether at least one authorized window wants User View
	 * @param newToken issues a fresh lease token when the lease turns on
	 * @param now the current {@link System#nanoTime()}
	 * @return the telemetry body to send to the watched client, or {@code null}
	 */
	public synchronized byte[] control(boolean requested, LongSupplier newToken, long now)
	{
		if (requested != _enabled)
		{
			_enabled = requested;
			_latest = null;
			_sequence = 0;
			_lastAccepted = 0;
			if (requested)
			{
				_token = newToken.getAsLong();
				_epoch = 1;
			}

			_lastRequest = now;
			return _token == 0 ? null : CctvWire.telemetry(_token, _epoch, _enabled);
		}

		if (_enabled && ((now - _lastRequest) >= REFRESH))
		{
			_lastRequest = now;
			return CctvWire.telemetry(_token, _epoch, true);
		}

		return null;
	}

	public synchronized byte[] teleport(long now)
	{
		if (!_enabled)
		{
			return null;
		}

		if (_epoch == Integer.MAX_VALUE)
		{
			_enabled = false;
			_latest = null;
			return CctvWire.telemetry(_token, _epoch, false);
		}

		_epoch++;
		_sequence = 0;
		_latest = null;
		_lastAccepted = 0;
		_lastRequest = now;
		return CctvWire.telemetry(_token, _epoch, true);
	}

	public synchronized boolean accept(CctvWire.Request request, long now, double x, double y, double z)
	{
		if (!_enabled || (request.kind != CctvWire.REQUEST_CAMERA) || (request.lifetime != _token) || (request.epoch != _epoch) || (request.sequence <= _sequence) || !request.pose.near(x, y, z))
		{
			return false;
		}

		_sequence = request.sequence;
		if ((_lastAccepted != 0) && ((now - _lastAccepted) < INTERVAL))
		{
			return false;
		}

		_lastAccepted = now;
		_latest = new Sample(_sequence, request.pose);
		return true;
	}

	public synchronized Sample latest(long now)
	{
		return (_lastAccepted != 0) && ((now - _lastAccepted) <= MAX_SAMPLE_AGE) ? _latest : null;
	}
}
