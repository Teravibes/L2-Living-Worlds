package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.DlgAnswer;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ConfirmDlg;
import org.l2jmobius.gameserver.network.serverpackets.LeaveWorld;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.config.custom.OfflineTradeConfig;

/** The .offline confirmation exchange uses native messages and native trade handlers. No live database. */
public final class P110OfflineShopTest
{
    private static InterludeWireFixtures.TestClient client(ConnectionState state) throws Exception
    {
        var c=InterludeWireFixtures.client();
        c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
        c.setProtocolOk(true); c.setConnectionState(state);
        InterludeWireFixtures.field(c,"_classicCryptReady",true);
        return c;
    }

    private static ClientPacket decode(InterludeWireFixtures.TestClient c, byte[] frame)
    {
        var input=ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN));
        var packet=new ProtocolPacketHandler().handlePacket(input,c);
        if(packet==null) return null;
        packet.init(c,input);
        return ((ClientPacket)packet).read()?(ClientPacket)packet:null;
    }

    public static void main(String[] args) throws Exception
    {
        var dialog=new ConfirmDlg(SystemMessageId.DO_YOU_WISH_TO_EXIT_THE_GAME);
        byte[] legacy=InterludeWireFixtures.wire(dialog,InterludeWireFixtures.client(),false);
        P110GameplayWireTest.assertWire(dialog,"f37d000000000000000000000000000000");
        P110GameplayWireTest.assertWire(dialog,"f37d000000000000000000000000000000");
        if(!Arrays.equals(legacy,InterludeWireFixtures.wire(dialog,InterludeWireFixtures.client(),false)))
            throw new AssertionError("Interlude confirmation cache changed");
        if(Byte.toUnsignedInt(legacy[2])!=0xED) throw new AssertionError("Native opcode changed");
        P110GameplayWireTest.assertWire(new ConfirmDlg("A").addTime(5000).addRequesterId(123),
            "f3c3070000010000000000000041000000881300007b000000");
        P110GameplayWireTest.assertWire(LeaveWorld.STATIC_PACKET,"84");
        // ConfirmDlg has DWORD message/count/type fields, unlike the compact SystemMessage frame.
        var castle = new ConfirmDlg(SystemMessageId.S1_3);
        castle.getSystemMessage().addCastleId(3);
        P110GameplayWireTest.assertWire(castle,"f3c3070000010000000500000003000000000000000000");
        var skill = new ConfirmDlg(SystemMessageId.S1_3);
        skill.getSystemMessage().addSkillName(123,4);
        P110GameplayWireTest.assertWire(skill,"f3c307000001000000040000007b000000040000000000000000000000");
        OfflineTradeConfig.ENABLE_OFFLINE_COMMAND=true;
        OfflineTradeConfig.OFFLINE_TRADE_ENABLE=true;
        for(int answer=0;answer<=1;answer++)
        {
            byte[] frame=ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xC6)
                .putInt(125).putInt(answer).putInt(0).array();
            var c=client(ConnectionState.IN_GAME);
            var decoded=decode(c,frame);
            if(decoded==null || !(P110Fields.value(decoded,"_nativePacket") instanceof DlgAnswer))
                throw new AssertionError("Classic offline confirmation answer not routed");
            var nativePacket=(ClientPacket)P110Fields.value(decoded,"_nativePacket");
            if((int)P110Fields.value(nativePacket,"_messageId")!=125 || (int)P110Fields.value(nativePacket,"_answer")!=answer)
                throw new AssertionError("Confirmation fields changed");
            var player=(Player)InterludeWireFixtures.allocate(Player.class);
            InterludeWireFixtures.field(player,"_template",InterludeWireFixtures.allocate(PlayerTemplate.class));
            InterludeWireFixtures.field(player,"_client",c);
            InterludeWireFixtures.field(player,"_privateStoreType",answer==0?PrivateStoreType.SELL:PrivateStoreType.NONE);
            InterludeWireFixtures.field(c,"_player",player);
            var run=DlgAnswer.class.getDeclaredMethod("runImpl"); run.setAccessible(true); run.invoke(nativePacket);
            if(c.closed || player.getPrivateStoreType()!=(answer==0?PrivateStoreType.SELL:PrivateStoreType.NONE))
                throw new AssertionError("Cancel or closed-store refusal changed shop state");
            if(answer==1 && c.sent.stream().noneMatch(p -> p instanceof SystemMessage sm && sm.getId()==SystemMessageId.PRIVATE_STORE_ALREADY_CLOSED.getId()))
                throw new AssertionError("Native closed-store guard bypassed");
            if(decode(client(ConnectionState.AUTHENTICATED),frame)!=null)
                throw new AssertionError("Dialog accepted outside game");
        }
        for(int length:new int[]{1,5,9,12,14,17})
        {
            byte[] invalid=new byte[length]; invalid[0]=(byte)0xC6;
            if(decode(client(ConnectionState.IN_GAME),invalid)!=null)
                throw new AssertionError("Malformed dialog accepted: "+length);
        }
        for(int answer:new int[]{-1,2,Integer.MAX_VALUE})
        {
            byte[] invalid=ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xC6)
                .putInt(125).putInt(answer).putInt(0).array();
            if(decode(client(ConnectionState.IN_GAME),invalid)!=null)
                throw new AssertionError("Invalid dialog answer accepted");
        }
        System.out.println("PASS offline confirmation wire, accept/cancel routing, native cancel/closed-store guards, state/length guards and unchanged Interlude frames");
    }
}
