package org.l2jmobius.gameserver.fermata.combatmeter;

/** All ingress frames and complete report staging share these credits, before allocation. */
final class SharedTransferBudget
{
	static final int GLOBAL = 32 * 1024 * 1024, PEER = 4 * 1024 * 1024;
	private int _bytes;
	
	static final class Account
	{
		private int _bytes;
	}
	
	synchronized boolean claim(Account account, int count)
	{
		if (count <= 0 || count > GLOBAL - _bytes || count > PEER - account._bytes)
		{
			return false;
		}
		_bytes += count;
		account._bytes += count;
		return true;
	}
	
	synchronized void release(Account account, int count)
	{
		if (count <= 0 || count > account._bytes || count > _bytes)
		{
			throw new IllegalStateException("Invalid transfer credit release");
		}
		account._bytes -= count;
		_bytes -= count;
	}
	
	synchronized int used()
	{
		return _bytes;
	}
	
	synchronized int used(Account account)
	{
		return account._bytes;
	}
}
