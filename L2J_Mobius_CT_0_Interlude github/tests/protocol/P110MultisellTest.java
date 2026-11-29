package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.multisell.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.MultiSellChoose;
import org.l2jmobius.gameserver.network.protocol.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Donor wire contract, authoritative entry IDs, paging and purchase input boundaries. */
public final class P110MultisellTest
{
    static int failures;
    interface Check { void run() throws Exception; }
    static void check(String name, Check action) { try { action.run(); System.out.println("PASS " + name); } catch(Throwable t) { failures++; System.out.println("FAIL " + name + ": " + t); } }
    static void require(boolean ok, String why) { if(!ok) throw new AssertionError(why); }
    static InterludeWireFixtures.TestClient client() throws Exception {
        var c=InterludeWireFixtures.client(); c.selectProtocolProfile(ProtocolProfile.CLASSIC_110); c.setProtocolOk(true);
        c.setConnectionState(ConnectionState.IN_GAME); InterludeWireFixtures.field(c,"_classicCryptReady",true); return c;
    }
    static byte[] body(ServerPacket p, InterludeWireFixtures.TestClient c) throws Exception {
        var bytes=InterludeWireFixtures.wire(p,c,false); require(!c.closed,"codec disconnected client"); return Arrays.copyOfRange(bytes,2,bytes.length);
    }
    static ClientPacket route(InterludeWireFixtures.TestClient c, byte[] payload) {
        var b=ReadableBuffer.of(ByteBuffer.allocate(1+payload.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xB0).put(payload).flip());
        var packet=new ProtocolPacketHandler().handlePacket(b,c); if(packet==null) return null;
        packet.init(c,b); require(((ClientPacket)packet).read(),"native read failed"); return (ClientPacket)packet;
    }
    static byte[] choice(long amount) { return ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN).putInt(7).putInt(100003).putLong(amount).array(); }
    public static void main(String[] args) throws Exception {
        check("empty multisell exact donor header",()-> {
            var p=new MultiSellList(new ListContainer(7),0);
            require(HexFormat.of().formatHex(body(p,client())).equals("d000070000000001000000010000002800000000000000000020000000"),"header differs");
        });
        check("native entry ids, item metadata and repeat serialization",()-> {
            var list=new ListContainer(7); var e=new Entry(100003);
            var product=new Ingredient(1835,5,3,false,false); var info=new ItemInfo(3); InterludeWireFixtures.field(info,"_augmentId",0x12345678); product.setItemInfo(info);
            e.addProduct(product); e.addIngredient(new Ingredient(57,100,0,false,false)); list.getEntries().add(e);
            var p=new MultiSellList(list,0); byte[] first=body(p,client());
            require(Arrays.equals(first,body(p,client())),"serialization mutated native cursor");
            require((int)P110Fields.value(p,"_index")==0 && (int)P110Fields.value(p,"_size")==1,"native packet fields mutated");
            var b=ByteBuffer.wrap(first).order(ByteOrder.LITTLE_ENDIAN); require(first.length==29+37+54+42,"row widths differ");
            require(b.getInt(29)==100003 && b.getShort(34)==3,"native entry/enchant lost");
            require(b.getInt(36)==0x5678 && b.getInt(40)==0x1234,"packed augmentation not split");
            require(b.getShort(62)==1 && b.getShort(64)==1,"product/ingredient counts differ");
            require(b.getInt(66)==1835 && b.getLong(80)==5 && b.getInt(90)==100,"product shape differs");
            require(b.getInt(120)==57 && b.getLong(126)==100,"ingredient shape differs");
            var legacy=body(new MultiSellList(list,0),InterludeWireFixtures.client());
            require(legacy[0]==(byte)0xD0 && legacy.length==78,"native Interlude multisell wire changed");
        });
        check("40 row pagination preserves entry ids and final page",()-> {
            var list=new ListContainer(9); for(int i=0;i<41;i++) list.getEntries().add(new Entry(100000+i));
            var a=ByteBuffer.wrap(body(new MultiSellList(list,0),client())).order(ByteOrder.LITTLE_ENDIAN);
            var b=ByteBuffer.wrap(body(new MultiSellList(list,40),client())).order(ByteOrder.LITTLE_ENDIAN);
            require(a.getInt(7)==1 && a.getInt(11)==0 && a.getInt(19)==40,"first page differs");
            require(b.getInt(7)==2 && b.getInt(11)==1 && b.getInt(19)==1 && b.getInt(29)==100040,"last page differs");
        });
        check("special ingredients keep signed ids and 64 bit counts",()-> {
            var list=new ListContainer(1); var e=new Entry(99); e.addIngredient(new Ingredient(-100,2147483647,0,false,false)); list.getEntries().add(e);
            var b=ByteBuffer.wrap(body(new MultiSellList(list,0),client())).order(ByteOrder.LITTLE_ENDIAN);
            require(b.getInt(66)==-100 && Short.toUnsignedInt(b.getShort(70))==65535 && b.getLong(72)==2147483647L,"special ingredient changed");
        });
        check("Classic choice routes exact native list, entry and narrowed amount",()-> {
            for(int length:new int[]{42,44}) {
                var c=client(); var packet=route(c,Arrays.copyOf(choice(23),length)); require(packet!=null&&!c.closed,"missing B0 route");
                var nativePacket=P110Fields.value(packet,"_nativePacket"); require(nativePacket instanceof MultiSellChoose,"wrong purchase handler");
                require((int)P110Fields.value(nativePacket,"_listId")==7 && (int)P110Fields.value(nativePacket,"_entryId")==100003 && (int)P110Fields.value(nativePacket,"_amount")==23,"purchase fields lost");
            }
        });
        check("malformed and overflowing choices rejected",()-> {
            for(byte[] payload:new byte[][]{choice(0),choice(-1),choice(2147483648L),Arrays.copyOf(choice(1),41),Arrays.copyOf(choice(1),43),Arrays.copyOf(choice(1),45)}) {
                var c=client(); route(c,payload); require(c.closed||c.isClassicProtocolRejected(),"invalid purchase accepted");
            }
            var nonzero=choice(1); nonzero[26]=1; var c=client(); route(c,nonzero); require(c.closed,"unsupported element accepted");
        });
        if(failures>0) throw new AssertionError(failures+" multisell/notification checks failed");
    }
}
