package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.clan.*;
import org.l2jmobius.gameserver.model.item.*;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Native publication/routing regression for cubics, effects, dyes, equipment and clan refresh. */
public final class P110Nov30Test
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static ByteBuffer body(ServerPacket p,GameClient c)throws Exception{byte[] b=wire(p,c,false);return ByteBuffer.wrap(Arrays.copyOfRange(b,2,b.length)).order(ByteOrder.LITTLE_ENDIAN);}
    static String string(ByteBuffer b){var s=new StringBuilder();for(char c;(c=b.getChar())!=0;)s.append(c);return s.toString();}
    static byte[] ints(int... values){var b=ByteBuffer.allocate(values.length*4).order(ByteOrder.LITTLE_ENDIAN);for(int i:values)b.putInt(i);return b.array();}
    static ClientPacket route(GameClient c,int opcode,byte[] data)throws Exception{
        var b=ByteBuffer.allocate(data.length+(opcode>255?3:1)).order(ByteOrder.LITTLE_ENDIAN);
        if(opcode>255)b.put((byte)0xd0).putShort((short)(opcode&65535));else b.put((byte)opcode);
        b.put(data).flip();var input=ReadableBuffer.of(b);var packet=P110ClientPackets.handle(input,c);if(packet==null)return null;
        packet.init(c,input);check(((ClientPacket)packet).read(),"native decode "+Integer.toHexString(opcode));return (ClientPacket)packet;
    }
    static final class Recorder extends GameClient {
        final List<ServerPacket> packets=new ArrayList<>();final List<byte[]> frames=new ArrayList<>();final List<Throwable> errors=new ArrayList<>();boolean closed;
        Recorder(Player p)throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(ProtocolProfile.CLASSIC_110);setProtocolOk(true);field(this,"_classicCryptReady",true);setConnectionState(ConnectionState.IN_GAME);setPlayer(p);p.setClient(this);}
        @Override public void closeNow(){closed=true;}
        @Override protected void writePacket(WritablePacket packet){try{packets.add((ServerPacket)packet);frames.add(wire((ServerPacket)packet,this,false));}catch(Throwable t){errors.add(t);}}
        void clear(){packets.clear();frames.clear();errors.clear();}
    }
    public static final class TestClan extends P110ClanTest.WireClan {
        Player leader;ClanMember target;
        TestClan(){super();}
        @Override public int getLeaderId(){return leader.getObjectId();}
        @Override public String getLeaderName(){return leader.getName();}
        @Override public Collection<ClanMember> getMembers(){return List.of(target);}
        @Override public ClanMember getClanMember(String name){return target.getName().equals(name)?target:null;}
        @Override public Collection<Clan.SubPledge> getAllSubPledges(){return List.of();}
        @Override public List<Player> getOnlineMembers(int exclude){return List.of(leader);}
    }
    static final class SlotInventory extends PlayerInventory {
        Item selected;BodyPart removed;
        SlotInventory(Player p){super(p);}
        @Override public Item getPaperdollItemByBodyPart(BodyPart part){return selected;}
        @Override public boolean canManipulateWithItemId(int id){return true;}
        @Override public List<Item> unEquipItemInBodySlotAndRecord(BodyPart part){removed=part;selected=null;return List.of();}
        // Talismans and jewels are addressed by slot, not by body part.
        @Override public Item getPaperdollItem(int slot){return selected;}
        @Override public Collection<Item> unEquipItemInSlotAndRecord(int slot){removed=BodyPart.fromPaperdollSlot(slot);selected=null;return List.of();}
    }
    static Henna henna(Player p,int id,int item)throws Exception{
        var s=new StatSet();s.set("dyeId",id);s.set("dyeItemId",item);s.set("str",4);s.set("con",-4);s.set("wear_fee",30000);s.set("wear_count",10);s.set("cancel_fee",6000);s.set("cancel_count",5);
        var h=new Henna(s);@SuppressWarnings("unchecked") var allowed=(Set<org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass>)P110Fields.value(h,"_wearClass");allowed.add(p.getPlayerClass());return h;
    }
    public static void main(String[] args)throws Exception{
        var poolField=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");poolField.setAccessible(true);
        var pool=new ScheduledThreadPoolExecutor(1);poolField.set(null,pool);
        try {
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            Player p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();p.setName("Leader");var c=new Recorder(p);
            var legacy=client();
            for(int action:new int[]{1,15,16,2122}){
                var b=body(new SocialAction(123,action),c);check((b.get()&255)==0x27&&b.getInt()==123&&b.getInt()==(action==15?2122:action)&&b.getInt()==0&&!b.hasRemaining(),"Classic social/level effect");
                var old=body(new SocialAction(123,action),legacy);check((old.get()&255)==0x2d&&old.getInt()==123&&old.getInt()==action&&!old.hasRemaining(),"Interlude social changed");
            }
            var shy=body(SocialAction.emote(123,15),c);check((shy.get()&255)==0x27&&shy.getInt()==123&&shy.getInt()==15&&shy.getInt()==0&&!shy.hasRemaining(),"Classic Shyness emote became the level up effect");
            var nickname=(NicknameChanged)allocate(NicknameChanged.class);field(nickname,"_objectId",123);field(nickname,"_title","Title");
            var n=body(nickname,c);check((n.get()&255)==0xcc&&n.getInt()==123&&string(n).equals("Title")&&!n.hasRemaining(),"title reply");
            field(p,"_noble",true);c.clear();var titleRequest=route(c,0x0b,"Leader\0New title\0".getBytes(java.nio.charset.StandardCharsets.UTF_16LE));titleRequest.run();
            check(p.getTitle().equals("New title")&&c.errors.isEmpty()&&!c.closed,"native title request/publication");field(p,"_noble",false);
            var sky=body(new ExRedSky(10),c);check((sky.get()&255)==0xfe&&sky.getShort()==0x42&&sky.getInt()==10&&!sky.hasRemaining(),"cursed sky reply");
            p.getCubics().put(1,(Cubic)allocate(Cubic.class));p.getCubics().put(8,(Cubic)allocate(Cubic.class));
            var snapshot=P110ActorPackets.cubics(p);p.getCubics().clear();var b=body(snapshot,c);
            check((b.get()&255)==0xfe&&b.getShort()==0x157&&b.getInt()==p.getObjectId()&&b.getShort()==2&&b.getShort()==1&&b.getShort()==8&&b.getInt()==0&&!b.hasRemaining(),"cubic snapshot/layout");
            for(int count:new int[]{0,1,3,0}){
                p.getCubics().clear();for(int i=0;i<count;i++)p.getCubics().put(i,(Cubic)allocate(Cubic.class));c.clear();c.sendPacket(new UserInfo(p));
                check(c.errors.isEmpty()&&!c.closed,"actual UserInfo companion error "+c.errors);
                var cubic=c.frames.stream().map(x->ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN)).filter(x->x.limit()>5&&(x.get(2)&255)==0xfe&&x.getShort(3)==0x157).findFirst().orElseThrow();
                check(cubic.getInt(5)==p.getObjectId()&&cubic.getShort(9)==count&&cubic.limit()==15+2*count,"self cubic creation/removal frame missing");
            }
            Henna h=henna(p,1,5000),missing=henna(p,2,5001);var dye=P110GameplayWireTest.inventoryItem(900,5000,false);field(dye,"_itemId",5000);p.getInventory().getItems().add(dye);
            var equip=body(new HennaEquipList(p,List.of(h,missing)),c);check((equip.get()&255)==0xee,"dye equip opcode");equip.getLong();check(equip.getInt()==3&&equip.getInt()==1&&equip.remaining()==28,"visible dye rows/count");
            check(equip.getInt()==1&&equip.getInt()==5000&&equip.getLong()==10&&equip.getLong()==30000&&equip.getInt()==1,"dye equip widened fields");
            field(p,"_henna",new Henna[]{h,null,null});var remove=body(new HennaRemoveList(p),c);check((remove.get()&255)==0xe6,"dye remove opcode");remove.getLong();check(remove.getInt()==3&&remove.getInt()==1&&remove.remaining()==28,"remove slots/rows");
            for(boolean removing:new boolean[]{false,true}){
                var preview=body(removing?new HennaItemRemoveInfo(h,p):new HennaItemDrawInfo(h,p),c);
                check((preview.get()&255)==(removing?0xe7:0xe4)&&preview.remaining()==(removing?88:76),"dye preview sizes");
                check(preview.getInt()==1&&preview.getInt()==5000&&preview.getLong()==(removing?5:10)&&preview.getLong()==(removing?6000:30000)&&preview.getInt()==1,"dye preview cost/count");preview.getLong();
                int[] stats={p.getINT(),p.getSTR(),p.getCON(),p.getMEN(),p.getDEX(),p.getWIT()},delta={0,4,-4,0,0,0};
                for(int i=0;i<6;i++)check(preview.getInt()==stats[i]&&preview.getShort()==stats[i]+(removing?-delta[i]:delta[i]),"preview stat "+i);
                check(preview.remaining()==(removing?16:4),"preview trailer");
            }
            field(p,"_henna",new Henna[3]);
            for(int op:new int[]{0x6f,0x70,0x71,0x72,0xc3,0xc4})check(route(c,op,ints(1))!=null,"missing dye route");
            var originalInventory=p.getInventory();var inv=new SlotInventory(p);field(p,"_inventory",inv);
            var armor=(Armor)allocate(Armor.class);field(armor,"_bodyPart",BodyPart.CHEST);var item=P110GameplayWireTest.inventoryItem(901,100,false);field(item,"_itemTemplate",armor);
            for(BodyPart part:BodyPart.values()){
                int slot=P110TransactionInput.unequipSlot(part.getMask());if(slot<0)continue;
                c.clear();inv.selected=item;inv.removed=null;var request=route(c,0x16,ints(part.getMask()));check(request!=null,"slot request");
                Object nativePacket=P110Fields.value(request,"_nativePacket");check(P110Fields.value(nativePacket,"_slot")==BodyPart.fromPaperdollSlot(slot),"slot conversion "+part);
                request.run();check(inv.removed==BodyPart.fromPaperdollSlot(slot)&&inv.selected==null&&!c.closed&&c.errors.isEmpty(),"native unequip handoff/publication "+part+" "+c.errors);
            }
            check(P110TransactionInput.unequipSlot(0x4080)==org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_RHAND,"multi-weapon alias");
            for(int mask:new int[]{0,-1}){c.clear();inv.selected=item;inv.removed=null;var request=route(c,0x16,ints(mask));request.run();check(!c.closed&&!c.isClassicProtocolRejected()&&inv.selected==item&&inv.removed==null&&c.packets.getLast() instanceof ActionFailed,"unsupported slot disconnected/changed gear");}
            field(p,"_inventory",originalInventory);
            var database=P110SocialMacroTest.class.getDeclaredMethod("recordDatabase");database.setAccessible(true);database.invoke(null);
            var clan=(TestClan)allocate(TestClan.class);clan.leader=p;clan.target=(ClanMember)allocate(ClanMember.class);
            field(clan.target,"_name","Target");field(clan.target,"_objectId",777);field(clan.target,"_clan",clan);field(p,"_clan",clan);p.setClanPrivileges(new ClanPrivileges(0x7fffffff));
            for(int grade:new int[]{4,5,4}){
                var input=ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN);input.put("Target\0".getBytes(java.nio.charset.StandardCharsets.UTF_16LE)).putInt(grade);
                c.clear();var request=route(c,0x10015,input.array());request.run();check(clan.target.getPowerGrade()==grade,"native repeated rank change");
                int roster=-1,self=-1;for(int i=0;i<c.packets.size();i++){if(c.packets.get(i) instanceof UserInfo)self=i;if(c.frames.get(i).length>2&&(c.frames.get(i)[2]&255)==0x5a)roster=i;}
                check(roster>=0&&self>roster&&c.errors.isEmpty(),"roster clear omitted subsequent self authority refresh "+c.errors);
                var info=ByteBuffer.wrap(c.frames.get(self)).order(ByteOrder.LITTLE_ENDIAN);int at=20;for(int i=0;i<14;i++)at+=Short.toUnsignedInt(info.getShort(at));
                int title=Short.toUnsignedInt(info.getShort(at+2));check(info.getInt(at+18+title*2)==0x7fffffff&&info.get(at+22+title*2)==1,"leader client permissions not restored");
                check(p.hasAccess(ClanAccess.MODIFY_RANKS)&&!c.closed,"leader server permission changed");
            }
            check(route(c,0x100ed,new byte[0])!=null,"stop-move route");
            System.out.println("PASS Classic cubic/effect/dye/title/sky, all-slot native unequip and repeated clan rank refresh: "+checks+" checks");
        } finally {pool.shutdownNow();}
    }
}
