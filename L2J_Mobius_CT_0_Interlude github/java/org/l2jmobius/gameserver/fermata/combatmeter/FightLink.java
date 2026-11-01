package org.l2jmobius.gameserver.fermata.combatmeter;

/** Authenticated publication metadata for a typed chat snapshot. It contains no account,
 * filesystem location, remote URL or user-supplied claim of server-verified measurement. */
public record FightLink(byte[] server, byte[] handle, byte[] digest, long created, long expires, String publisher, String label)
{
	public static final int CAPABILITY = org.l2jmobius.gameserver.fermata.FermataProtocol.FIGHT_CHAT, OPCODE = 0x0103;
	
	public FightLink
	{
		server = server.clone();
		handle = handle.clone();
		digest = digest.clone();
	}
	
	@Override
	public byte[] server()
	{
		return server.clone();
	}
	
	@Override
	public byte[] handle()
	{
		return handle.clone();
	}
	
	@Override
	public byte[] digest()
	{
		return digest.clone();
	}
	
	/** Bounded visible caption, with full title still present in the immutable snapshot. */
	public String caption()
	{
		int end = Math.min(40, label.length());
		if (end < label.length() && Character.isHighSurrogate(label.charAt(end - 1)))
		{
			end--;
		}
		return "[Fight: " + label.substring(0, end) + (end < label.length() ? "…" : "") + "]";
	}
}
