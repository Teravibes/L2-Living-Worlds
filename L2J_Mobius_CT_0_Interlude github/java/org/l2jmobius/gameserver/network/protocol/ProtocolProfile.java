package org.l2jmobius.gameserver.network.protocol;

/** Frozen per connection. Interlude retains its existing configuration policy. */
public enum ProtocolProfile
{
	INTERLUDE_746(746, false),
	CLASSIC_110(110, true);

	private final int _revision;
	private final boolean _requiresEncryption;

	ProtocolProfile(int revision, boolean requiresEncryption)
	{
		_revision = revision;
		_requiresEncryption = requiresEncryption;
	}

	public int getRevision()
	{
		return _revision;
	}

	public boolean requiresEncryption()
	{
		return _requiresEncryption;
	}
}
