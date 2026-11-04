package org.l2jmobius.gameserver.fermata.cctv;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * CCTV revision one. An event body here starts at {@code C revision}: {@link org.l2jmobius.gameserver.fermata.FermataServerPacket} writes the {@code FD} and the sub-opcode in front of it. Kinds 0 to 4 reuse the spectate bodies unchanged.
 */
public final class CctvWire
{
	public static final int REQUEST_OPCODE = 0x001B;
	public static final int EVENT_OPCODE = 0x0025;

	/** A request payload is {@code C revision} plus 9 to 61 semantic bytes. */
	public static final int MIN_PAYLOAD = 10;
	public static final int MAX_REQUEST = 61;
	public static final int MAX_PAYLOAD = MAX_REQUEST + 1;

	public static final int KIND_CAMERA = 5;
	public static final int KIND_TELEMETRY = 6;
	public static final int KIND_MODE = 7;

	public static final int REQUEST_STOP = 0;
	public static final int REQUEST_MODE = 1;
	public static final int REQUEST_CAMERA = 2;

	public static final int MODE_USER_VIEW = 0;
	public static final int MODE_FREE_VIEW = 1;

	private CctvWire()
	{
	}

	public static final class Pose
	{
		private final double _x;
		private final double _y;
		private final double _z;
		private final float _dx;
		private final float _dy;
		private final float _dz;
		private final float _fov;
		private final float _aspect;

		public Pose(double x, double y, double z, float dx, float dy, float dz, float fov, float aspect)
		{
			final float norm = (dx * dx) + (dy * dy) + (dz * dz);
			if (!coordinate(x) || !coordinate(y) || !coordinate(z) || !Float.isFinite(norm) || (norm < 0.98f) || (norm > 1.02f) || !Float.isFinite(fov) || (fov < 0.05f) || (fov > 3f) || !Float.isFinite(aspect) || (aspect < 0.1f) || (aspect > 10f))
			{
				throw new IllegalArgumentException("Invalid CCTV camera");
			}

			_x = x;
			_y = y;
			_z = z;
			_dx = dx;
			_dy = dy;
			_dz = dz;
			_fov = fov;
			_aspect = aspect;
		}

		/**
		 * An orbit or special camera is bounded around its source player; it is never a remote interest request.
		 * @param px the source player's x
		 * @param py the source player's y
		 * @param pz the source player's z
		 * @return {@code true} if the eye is close enough to the source player
		 */
		public boolean near(double px, double py, double pz)
		{
			return (Math.abs(_x - px) <= 16384) && (Math.abs(_y - py) <= 16384) && (Math.abs(_z - pz) <= 16384);
		}

		void write(ByteBuffer out)
		{
			out.putDouble(_x).putDouble(_y).putDouble(_z).putFloat(_dx).putFloat(_dy).putFloat(_dz).putFloat(_fov).putFloat(_aspect);
		}
	}

	public static final class Request
	{
		public final int kind;
		public final long lifetime;
		public final int epoch;
		public final long sequence;
		public final int mode;
		public final Pose pose;

		Request(int kind, long lifetime, int epoch, long sequence, int mode, Pose pose)
		{
			this.kind = kind;
			this.lifetime = lifetime;
			this.epoch = epoch;
			this.sequence = sequence;
			this.mode = mode;
			this.pose = pose;
		}
	}

	private static boolean coordinate(double value)
	{
		return Double.isFinite(value) && (Math.abs(value) <= 16777216);
	}

	private static void identity(long lifetime, int epoch)
	{
		if ((lifetime <= 0) || (epoch <= 0))
		{
			throw new IllegalArgumentException("Invalid CCTV lifetime");
		}
	}

	/**
	 * Parses the semantic bytes that follow {@code C revision}.
	 * @param body the request without its revision byte
	 * @return the request
	 * @throws IllegalArgumentException if the bytes are malformed in any way
	 */
	public static Request request(byte[] body)
	{
		if ((body == null) || (body.length < 9) || (body.length > MAX_REQUEST))
		{
			throw new IllegalArgumentException("Invalid CCTV length");
		}

		try
		{
			final ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
			final int kind = in.get() & 0xFF;
			final long lifetime = in.getLong();
			identity(lifetime, 1);

			final Request result;
			switch (kind)
			{
				case REQUEST_STOP:
				{
					result = new Request(kind, lifetime, 1, 0, 0, null);
					break;
				}
				case REQUEST_MODE:
				{
					final int mode = in.get() & 0xFF;
					if (mode > MODE_FREE_VIEW)
					{
						throw new IllegalArgumentException("Invalid CCTV mode");
					}

					result = new Request(kind, lifetime, 1, 0, mode, null);
					break;
				}
				case REQUEST_CAMERA:
				{
					final int epoch = in.getInt();
					final long sequence = Integer.toUnsignedLong(in.getInt());
					identity(lifetime, epoch);
					if (sequence == 0)
					{
						throw new IllegalArgumentException("Invalid CCTV sequence");
					}

					final Pose pose = new Pose(in.getDouble(), in.getDouble(), in.getDouble(), in.getFloat(), in.getFloat(), in.getFloat(), in.getFloat(), in.getFloat());
					result = new Request(kind, lifetime, epoch, sequence, 0, pose);
					break;
				}
				default:
				{
					throw new IllegalArgumentException("Invalid CCTV operation");
				}
			}

			if (in.hasRemaining())
			{
				throw new IllegalArgumentException("Trailing CCTV data");
			}

			return result;
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("Truncated CCTV data", e);
		}
	}

	private static ByteBuffer header(int size, int kind, long lifetime, int epoch)
	{
		identity(lifetime, epoch);
		return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) kind).putLong(lifetime).putInt(epoch);
	}

	public static byte[] camera(long lifetime, int epoch, long sequence, Pose pose)
	{
		if ((sequence <= 0) || (sequence > 0xFFFFFFFFL))
		{
			throw new IllegalArgumentException("Invalid CCTV sequence");
		}

		final ByteBuffer out = header(62, KIND_CAMERA, lifetime, epoch).putInt((int) sequence);
		pose.write(out);
		return out.array();
	}

	public static byte[] telemetry(long token, int epoch, boolean enabled)
	{
		return header(15, KIND_TELEMETRY, token, epoch).put((byte) (enabled ? 1 : 0)).array();
	}

	public static byte[] mode(long lifetime, int epoch, int mode, boolean available)
	{
		if ((mode < MODE_USER_VIEW) || (mode > MODE_FREE_VIEW))
		{
			throw new IllegalArgumentException("Invalid CCTV mode");
		}

		return header(16, KIND_MODE, lifetime, epoch).put((byte) mode).put((byte) (available ? 1 : 0)).array();
	}
}
