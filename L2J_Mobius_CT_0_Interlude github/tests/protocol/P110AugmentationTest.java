package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Exercises actual native augmentation operations through the Classic adapter. */
public final class P110AugmentationTest
{
    static int checks;
    static byte[] fee(Item target,Item stone,Item gem,long count){return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(target.getObjectId()).putInt(stone.getObjectId()).putInt(gem.getObjectId()).putLong(count).array();}
    static void send(Recorder c,int op,byte[] body)throws Exception{c.clear();var request=route(c,0x10000|op,body);verify(request!=null,"missing request "+Integer.toHexString(op));request.run();connected(c);}
    static void unchanged(Item target,Item stone,Item gem,int stones,int gems){verify(!target.isAugmented()&&stone.getCount()==stones&&gem.getCount()==gems,"preview/refusal consumed materials or augmented");}

    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static void connected(Recorder c){verify(!c.closed&&c.errors.isEmpty(),"augmentation codec failure "+c.errors);}
    static ByteBuffer frame(Recorder c,int opcode){connected(c);var frames=c.frames.stream().filter(f->f.length>=5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==opcode).toList();verify(frames.size()==1,"missing/duplicate augmentation frame "+Integer.toHexString(opcode));return ByteBuffer.wrap(Arrays.copyOfRange(frames.getFirst(),5,frames.getFirst().length)).order(ByteOrder.LITTLE_ENDIAN);}
    public static void main(String[] args)throws Exception
    {
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1){@Override public ScheduledFuture<?> schedule(Runnable r,long d,TimeUnit u){return super.schedule(r,1,TimeUnit.DAYS);}@Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable r,long a,long b,TimeUnit u){return super.scheduleAtFixedRate(r,1,1,TimeUnit.DAYS);}};pf.set(null,pool);
        try{
            ServerConfig.DATAPACK_ROOT=new java.io.File(".");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();field(p,"_isOnline",true);var c=new Recorder(p);
            c.sendPacket(ExShowVariationMakeWindow.STATIC_PACKET);verify(!frame(c,0x52).hasRemaining(),"make open payload");
            c.clear();c.sendPacket(ExShowVariationCancelWindow.STATIC_PACKET);verify(!frame(c,0x53).hasRemaining(),"remove open payload");
                        // Fixed wire fixtures catch the opcode shift and Classic QWORD fields.
            for(int status:new int[]{0,1}){
                c.clear();c.sendPacket(new ExVariationResult(123,456,status));var result=frame(c,0x57);verify(result.getInt()==123&&result.getInt()==456&&result.getInt()==status&&!result.hasRemaining(),"refine outcome bytes");
                c.clear();c.sendPacket(new ExVariationCancelResult(status));var removed=frame(c,0x59);verify(removed.getInt()==status&&!removed.hasRemaining(),"remove outcome bytes");
            }
            var old=body(ExShowVariationMakeWindow.STATIC_PACKET,client());verify((old.get()&255)==0xfe&&old.getShort()==0x50&&!old.hasRemaining(),"Interlude augmentation open changed");
            org.l2jmobius.gameserver.data.xml.ItemData.getInstance();P110EnchantTest.storage();p.getStat().setLevel((byte)80);
            var target=P110EnchantTest.add(p,org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(84),1);
            verify(target.getTemplate().getCrystalType()==org.l2jmobius.gameserver.model.item.type.CrystalType.C,"C weapon fixture");
            var stone=P110EnchantTest.add(p,org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(8723),3);
            var gem=P110EnchantTest.add(p,org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(2130),100);
            send(c,0x26,ints(target.getObjectId()));var item=frame(c,0x54);verify(item.getInt()==target.getObjectId()&&item.getInt()==84&&item.getInt()==1&&!item.hasRemaining(),"weapon preview bytes");unchanged(target,stone,gem,3,100);
            send(c,0x27,ints(target.getObjectId(),stone.getObjectId()));var intensive=frame(c,0x55);verify(intensive.getInt()==stone.getObjectId()&&intensive.getInt()==8723&&intensive.getInt()==2130&&intensive.getLong()==20&&intensive.getInt()==1&&!intensive.hasRemaining(),"stone preview QWORD count");unchanged(target,stone,gem,3,100);
            send(c,0x28,fee(target,stone,gem,20));var commission=frame(c,0x56);verify(commission.getInt()==gem.getObjectId()&&commission.getInt()==2130&&commission.getLong()==20&&commission.getLong()==0&&commission.getInt()==1&&!commission.hasRemaining(),"gem preview actual item ID/QWORD count");unchanged(target,stone,gem,3,100);
                        var staleFee=new ExPutCommissionResultForVariationMake(gem.getObjectId(),20);p.getInventory().getItems().remove(gem);c.clear();c.sendPacket(staleFee);var missingFee=frame(c,0x56);verify(missingFee.getInt()==gem.getObjectId()&&missingFee.getInt()==0&&missingFee.getLong()==0&&missingFee.getLong()==0&&missingFee.getInt()==0&&!missingFee.hasRemaining(),"stale fee preview must refuse without disconnect");p.getInventory().getItems().add(gem);
            // Closing the Classic dialog is client-local. Selecting another target/opening again cannot spend materials.
            c.clear();c.sendPacket(ExShowVariationMakeWindow.STATIC_PACKET);connected(c);unchanged(target,stone,gem,3,100);
            send(c,0x3e,fee(target,stone,gem,19));var refused=frame(c,0x57);verify(refused.getInt()==0&&refused.getInt()==0&&refused.getInt()==0,"incorrect material quantity not refused");unchanged(target,stone,gem,3,100);
            gem.setCount(19);send(c,0x3e,fee(target,stone,gem,20));frame(c,0x57);unchanged(target,stone,gem,3,19);gem.setCount(100);
            p.setFishing(true);send(c,0x3e,fee(target,stone,gem,20));frame(c,0x57);unchanged(target,stone,gem,3,100);p.setFishing(false);
            p.getStat().setLevel((byte)45);send(c,0x3e,fee(target,stone,gem,20));frame(c,0x57);unchanged(target,stone,gem,3,100);p.getStat().setLevel((byte)80);
            target.setOwnerId(p.getObjectId()+1);send(c,0x3e,fee(target,stone,gem,20));frame(c,0x57);unchanged(target,stone,gem,3,100);target.setOwnerId(p.getObjectId());
            var weaponSlot=p.getInventory();weaponSlot.equipItem(target);verify(target.isEquipped(),"fixture weapon equip");
            send(c,0x3e,fee(target,stone,gem,20));verify(target.isAugmented()&&!target.isEquipped()&&stone.getCount()==2&&gem.getCount()==80,"native augmentation/material/unequip mutation");var success=frame(c,0x57);int options=target.getAugmentation().getAugmentationId();verify(success.getInt()==(options&65535)&&success.getInt()==(options>>>16)&&success.getInt()==1&&!success.hasRemaining(),"native result options");
            verify(P110EnchantTest.sql.stream().anyMatch(q->q.contains("item_attributes")),"augmentation persistence omitted");
            send(c,0x3e,fee(target,stone,gem,20));frame(c,0x57);verify(stone.getCount()==2&&gem.getCount()==80&&target.getAugmentation().getAugmentationId()==options,"duplicate refine charged again");
            send(c,0x3f,ints(target.getObjectId()));var removal=frame(c,0x58);verify(removal.getInt()==target.getObjectId()&&removal.getInt()==84&&removal.getInt()==(options&65535)&&removal.getInt()==(options>>>16),"remove preview item/options");var staleRemoval=new ExPutItemResultForVariationCancel(target,150000);long price=removal.getLong();verify(price>0&&removal.getInt()==1&&!removal.hasRemaining(),"remove preview price/width");verify(target.isAugmented(),"removal preview removed augmentation");            p.getInventory().getItems().remove(target);c.clear();c.sendPacket(staleRemoval);var missingRemoval=frame(c,0x58);verify(missingRemoval.getInt()==target.getObjectId()&&missingRemoval.getInt()==0&&missingRemoval.getInt()==0&&missingRemoval.getInt()==0&&missingRemoval.getLong()==0&&missingRemoval.getInt()==0&&!missingRemoval.hasRemaining(),"missing removal target leaked details/disconnected");p.getInventory().getItems().add(target);
            target.setOwnerId(p.getObjectId()+1);c.clear();c.sendPacket(staleRemoval);var foreign=frame(c,0x58);verify(foreign.getInt()==target.getObjectId()&&foreign.getInt()==0&&foreign.getInt()==0&&foreign.getInt()==0&&foreign.getLong()==0&&foreign.getInt()==0&&!foreign.hasRemaining(),"foreign removal target leaked details/disconnected");target.setOwnerId(p.getObjectId());
            send(c,0x40,ints(target.getObjectId()));verify(frame(c,0x59).getInt()==0&&target.isAugmented(),"removal without adena succeeded");
            var adena=P110EnchantTest.add(p,org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(57),(int)price+100);field(p.getInventory(),"_adena",adena);send(c,0x40,ints(target.getObjectId()));verify(frame(c,0x59).getInt()==1&&!target.isAugmented()&&adena.getCount()==100,"native removal/payment mutation");
                        send(c,0x40,ints(target.getObjectId()));verify(frame(c,0x59).getInt()==0&&adena.getCount()==100,"duplicate removal charged again");
            c.clear();c.sendPacket(staleRemoval);var stale=frame(c,0x58);verify(stale.getInt()==target.getObjectId()&&stale.getInt()==0&&stale.getInt()==0&&stale.getInt()==0&&stale.getLong()==0&&stale.getInt()==0&&!stale.hasRemaining(),"stale removal preview must refuse without disconnect or details leak");
            // Rejection occurs before native readers can narrow or ignore untrusted trailing data.
            for(int op:new int[]{0x26,0x27,0x28,0x3e,0x3f,0x40})for(int width:new int[]{0,1,3,5,9,16,19,21}){
                var bad=new Recorder(p);var b=ByteBuffer.allocate(3+width).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xd0).putShort((short)op).put(new byte[width]);b.flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(b);var request=P110ClientPackets.handle(input,bad);if(request!=null){request.init(bad,input);((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)request).read();}verify(bad.closed,"malformed augmentation width accepted "+op+":"+width);
            }
            for(int op:new int[]{0x28,0x3e})for(long count:new long[]{-1,0,2147483648L,Long.MAX_VALUE}){var bad=new Recorder(p);verify(route(bad,0x10000|op,fee(target,stone,gem,count))==null&&bad.closed,"out-of-range count narrowed");}
            System.out.println("PASS Classic native augmentation: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
