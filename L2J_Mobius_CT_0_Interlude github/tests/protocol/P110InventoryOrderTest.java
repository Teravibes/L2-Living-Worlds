package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.lang.reflect.*;
import java.sql.*;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import com.zaxxer.hikari.HikariDataSource;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

public final class P110InventoryOrderTest
{
    static int checks;
    static final Map<Integer,Object> saved=new HashMap<>();
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static TestClient classic() throws Exception
    {
        TestClient c=client();c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);c.setProtocolOk(true);field(c,"_classicCryptReady",true);c.setConnectionState(ConnectionState.IN_GAME);return c;
    }
    static byte[] frame(int count,int... pairs)
    {
        ByteBuffer b=ByteBuffer.allocate(7+4*pairs.length).order(ByteOrder.LITTLE_ENDIAN);b.put((byte)0xd0).putShort((short)0x24).putInt(count);for(int i:pairs)b.putInt(i);return b.array();
    }
    static ClientPacket request(TestClient c,byte[] f) throws Exception
    {
        ReadableBuffer b=ReadableBuffer.of(ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN));
        var p=P110ClientPackets.handle(b,c);if(p!=null)p.init(c,b);return (ClientPacket)p;
    }
    static Item item(int id,ItemLocation loc) throws Exception
    {
        Item i=P110GameplayWireTest.inventoryItem(id,57,false);field(i,"_ownerId",123);field(i,"_loc",loc);field(i,"_locData",9);field(i,"_storedInDb",true);field(i,"_existsInDb",true);field(i,"_dbLock",new ReentrantLock());return i;
    }
    static void persist(Item i) throws Exception
    {
        var f=DatabaseFactory.class.getDeclaredField("DATABASE_POOL");f.setAccessible(true);
        f.set(null,new HikariDataSource(){@Override public Connection getConnection(){return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,m,args)->switch(m.getName()){
            case "prepareStatement" -> Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(p,s,a)->{if(s.getName().startsWith("set")){saved.put((Integer)a[0],a[1]);return null;}if(s.getName().equals("executeUpdate"))return 1;if(s.getName().equals("close"))return null;throw new AssertionError(s);});
            case "close" -> null; default -> throw new AssertionError(m);
        });}});
        i.updateDatabase(true);check(saved.get(4).equals(4),"native database write lost loc_data=4");check(saved.get(10).equals(i.getObjectId()),"database row identity changed");
    }
    public static void main(String[] args) throws Exception
    {
        TestClient c=classic();Player p=(Player)allocate(Player.class);field(p,"_objectId",123);field(p,"_client",c);c.setPlayer(p);
        PlayerInventory inv=new PlayerInventory(p);field(p,"_inventory",inv);
        Item a=item(101,ItemLocation.INVENTORY),b=item(102,ItemLocation.INVENTORY),equipped=item(103,ItemLocation.PAPERDOLL),foreign=item(104,ItemLocation.INVENTORY),warehouse=item(105,ItemLocation.WAREHOUSE);
        inv.getItems().addAll(List.of(a,b,equipped,warehouse));
        ClientPacket req=request(c,frame(3,101,4,102,1,103,6));
        check(req!=null,"missing Classic D0:0024 RequestSaveInventoryOrder route");check(req.read(),"valid 28-byte body rejected");req.run();
        check(a.getLocationSlot()==4 && b.getLocationSlot()==1,"native inventory positions not applied");check(equipped.getLocationSlot()==9 && equipped.getItemLocation()==ItemLocation.PAPERDOLL,"equipment state changed");
        req=request(c,frame(2,104,2,105,3));check(req.read(),"foreign/warehouse frame read");req.run();check(foreign.getLocationSlot()==9 && warehouse.getLocationSlot()==9,"non-inventory item changed");
        req=request(c,frame(0));check(req!=null && req.read(),"empty order rejected");req.run();
        int[] maximum=new int[250];for(int i=0;i<125;i++){maximum[i*2]=1000+i;maximum[i*2+1]=i;}
        req=request(c,frame(125,maximum));check(req!=null && req.read(),"125-row client limit rejected");req.run();
        persist(a);
        for(byte[] bad:List.of(frame(-1),frame(126),frame(2,101,2),Arrays.copyOf(frame(1,101,2),16),new byte[]{(byte)0xd0,0x24,0}))
        {
            TestClient invalid=classic();ClientPacket packet=request(invalid,bad);check(packet==null || !packet.read(),"malformed inventory order accepted");check(invalid.isClassicProtocolRejected(),"malformed frame not rejected");
        }
        TestClient lobby=classic();lobby.setConnectionState(ConnectionState.AUTHENTICATED);check(request(lobby,frame(0))==null,"inventory request accepted before world entry");
        System.out.println("PASS Classic inventory order: "+checks+" checks, native ownership/equipment/persistence preserved");
    }
}
