package org.l2jmobius.gameserver.network;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.IWriteBoardHandler;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.enums.HtmlActionScope;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestBBSwrite;
import org.l2jmobius.gameserver.network.clientpackets.RequestShowBoard;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ShowBoard;
import org.l2jmobius.gameserver.util.HtmlUtil;

/** Community board open, pagination, bypass/form dispatch and exact recipient wire layouts. */
public final class P110CommunityBoardTest
{
	private static int failures;
	private interface Check { void run() throws Exception; }
	private static void check(String name, Check action)
	{
		try { action.run(); System.out.println("PASS " + name); }
		catch (Throwable error) { failures++; System.out.println("FAIL " + name + ": " + error); }
	}
	private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
	private static InterludeWireFixtures.TestClient client() throws Exception
	{
		final var client = InterludeWireFixtures.client();
		client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		client.setProtocolOk(true);
		client.setConnectionState(ConnectionState.IN_GAME);
		InterludeWireFixtures.field(client, "_classicCryptReady", true);
		final Player player = (Player) InterludeWireFixtures.allocate(Player.class);
		InterludeWireFixtures.field(player, "_client", client);
		InterludeWireFixtures.field(player, "_template", InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate.class));
		InterludeWireFixtures.field(player, "_accessLevel", org.l2jmobius.gameserver.data.xml.AdminData.getInstance().getAccessLevel(0));
		final LinkedList<?>[] caches = new LinkedList<?>[HtmlActionScope.values().length];
		for (int i = 0; i < caches.length; i++) caches[i] = new LinkedList<>();
		InterludeWireFixtures.field(player, "_htmlActionCaches", caches);
		InterludeWireFixtures.field(client, "_player", player);
		return client;
	}
	private static byte[] strings(String... values)
	{
		final var out = new ByteArrayOutputStream();
		for (String value : values) out.writeBytes((value + '\0').getBytes(StandardCharsets.UTF_16LE));
		return out.toByteArray();
	}
	private static byte[] expected(int opcode, int show, String content)
	{
		final var out = new ByteArrayOutputStream();
		out.write(opcode); out.write(show);
		out.writeBytes(strings("bypass _bbshome", "bypass _bbsgetfav", "bypass _bbsloc", "bypass _bbsclan",
			"bypass _bbsmemo", "bypass _bbsmail", "bypass _bbsfriends", "bypass bbs_add_fav", content));
		return out.toByteArray();
	}
	private static void wire(ShowBoard board, String content, int show) throws Exception
	{
		final var classic = client();
		final byte[] bytes = InterludeWireFixtures.wire(board, classic, false);
		require(!classic.closed && Arrays.equals(Arrays.copyOfRange(bytes, 2, bytes.length), expected(0x7B, show, content)), "Classic board bytes differ or connection closed");
		final byte[] legacy = InterludeWireFixtures.wire(board, InterludeWireFixtures.client(), false);
		require(Arrays.equals(Arrays.copyOfRange(legacy, 2, legacy.length), expected(0x6E, show, content)), "Native Interlude board bytes changed");
	}
	private static ClientPacket route(InterludeWireFixtures.TestClient client, int opcode, byte[] body)
	{
		final ByteBuffer frame = ByteBuffer.allocate(body.length + 1).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).put(body).flip();
		final var input = ReadableBuffer.of(frame);
		final var packet = new ProtocolPacketHandler().handlePacket(input, client);
		require(packet != null, "Missing community board request route");
		packet.init(client, input);
		require(((ClientPacket) packet).read() && !client.closed, "Invalid community board decode");
		return (ClientPacket) packet;
	}
	private static void malformed(int opcode, byte[] body) throws Exception
	{
		final var client = client();
		try { route(client, opcode, body); throw new AssertionError("Malformed board input accepted"); }
		catch (AssertionError expected) { require(client.closed || client.isClassicProtocolRejected(), "Malformed board input was not rejected"); }
	}
	public static void main(String[] args) throws Exception
	{
		org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_SERVER_BYPASS = new org.l2jmobius.gameserver.util.FloodProtectorSettings("BoardTest");
		check("board page, close, multiedit and empty continuation keep native payloads", () ->
		{
			wire(new ShowBoard("<html>Market Ω</html>", "101"), "101\b<html>Market Ω</html>", 1);
			wire(new ShowBoard(), "", 0);
			wire(new ShowBoard(List.of("a", "b")), "1002\ba\bb\b", 1);
			wire(new ShowBoard(null, "103"), "103\bnull", 1);
		});
		check("board open and write reach the native packet classes", () ->
		{
			final var open = route(client(), 0x5E, new byte[4]);
			require(P110Fields.value(open, "_nativePacket") instanceof RequestShowBoard, "Wrong open handler");
			final var form = route(client(), 0x24, strings("Search", "one", "two", "three", "four", "five"));
			final var nativeForm = P110Fields.value(form, "_nativePacket");
			require(nativeForm instanceof RequestBBSwrite && P110Fields.value(nativeForm, "_arg5").equals("five"), "Form fields lost");
		});
		check("truncated, unterminated and surplus board inputs are rejected", () ->
		{
			malformed(0x5E, new byte[3]); malformed(0x5E, new byte[5]);
			malformed(0x24, strings("Search", "a", "b", "c", "d"));
			final byte[] valid = strings("Search", "a", "b", "c", "d", "e");
			malformed(0x24, Arrays.copyOf(valid, valid.length - 1));
			malformed(0x24, Arrays.copyOf(valid, valid.length + 2));
		});
		check("native board dispatcher opens, follows links, submits forms and splits pages", () ->
		{
			final var dispatcher = CommunityBoardHandler.getInstance();
			final String oldDefault = GeneralConfig.BBS_DEFAULT;
			final boolean oldEnabled = GeneralConfig.ENABLE_COMMUNITY_BOARD;
			final int[] counts = new int[2];
			final IWriteBoardHandler handler = new IWriteBoardHandler()
			{
				@Override public String[] getCommandList() { return new String[] {"_bbsprobe", "_bbsclan"}; }
				@Override public boolean onCommand(String command, Player player)
				{
					counts[0]++;
					HtmlUtil.sendCBHtml(player, "<html>" + "X".repeat(8500) + "</html>", null, -1);
					return true;
				}
				@Override public boolean writeCommunityBoardCommand(Player player, String a, String b, String c, String d, String e)
				{
					require(a.equals("one") && e.equals("five"), "Native form arguments differ"); counts[1]++; return true;
				}
			};
			dispatcher.registerHandler(handler);
			try
			{
				GeneralConfig.ENABLE_COMMUNITY_BOARD = true; GeneralConfig.BBS_DEFAULT = "_bbsprobe";
				final var client = client();
				route(client, 0x5E, new byte[4]).run();
				require(counts[0] == 1 && client.sent.size() == 3, "Native board open/page split failed");
				final StringBuilder joined = new StringBuilder();
				for (int i = 0; i < 3; i++)
				{
					final var board = (ShowBoard) client.sent.get(i);
					require(((String) P110Fields.value(board, "_content")).startsWith(Integer.toString(101 + i) + '\b'), "Wrong page segment");
					joined.append(((String) P110Fields.value(board, "_content")).substring(4));
					InterludeWireFixtures.wire(board, client, false);
				}
				require(joined.toString().equals("<html>" + "X".repeat(8500) + "</html>"), "Page splitting lost HTML content");
				route(client, 0x23, strings("_bbsprobe;next")).run();
				require(counts[0] == 2, "Native board navigation failed");
				route(client, 0x24, strings("Search", "one", "two", "three", "four", "five")).run();
				require(counts[1] == 1 && !client.closed, "Native board form failed or disconnected");
				GeneralConfig.ENABLE_COMMUNITY_BOARD = false;
				client.sent.clear();
				route(client, 0x5E, new byte[4]).run();
				require(counts[0] == 2 && client.sent.size() == 1 && !(client.sent.getFirst() instanceof ShowBoard), "Disabled board policy bypassed");
				InterludeWireFixtures.wire(client.sent.getFirst(), client, false);
			}
			finally { dispatcher.removeHandler(handler); GeneralConfig.BBS_DEFAULT = oldDefault; GeneralConfig.ENABLE_COMMUNITY_BOARD = oldEnabled; }
		});
		if (failures > 0) throw new AssertionError(failures + " community board checks failed");
	}
}
