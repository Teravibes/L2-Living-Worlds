package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.model.item.enchant.EnchantSupportItem;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestEnchantItem;
import org.l2jmobius.gameserver.network.clientpackets.UseItem;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic enchant UI around the unchanged native enchant transaction. */
public final class P110EnchantPackets
{
    private record Selection(int owner,int scroll) { }
    private static final Map<GameClient,Selection> SELECTED=Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<GameClient> REPLACING=new ThreadLocal<>();
    private P110EnchantPackets() { }
    public static boolean replacing(GameClient client){return REPLACING.get()==client;}

    static boolean write(ServerPacket packet,GameClient client,WritableBuffer b)
    {
        if (packet instanceof ChooseInventoryItem)
        {
            b.writeByte(0x7c);b.writeInt(P110Fields.intValue(packet,"_itemId"));return true;
        }
        if (packet instanceof EnchantResult)
        {
            final int level=P110Fields.intValue(packet,"_result");new Result(level>0?0:2,0,0,Math.max(0,level)).writeImpl(client,b);return true;
        }
        return false;
    }

    /** Native publication supplies the actual outcome and grant, never inventory-delta guesses. */
    public static ServerPacket outcome(Player player,int nativeLevel,int state,int crystal,long count,int level)
    {
        final GameClient client=player.getClient();
        return client!=null && client.getProtocolProfile()==ProtocolProfile.CLASSIC_110
            ? new Result(state,crystal,count,level) : new EnchantResult(nativeLevel);
    }

    public static void remember(GameClient client)
    {
        final Player p=client.getPlayer();if(p==null)return;
        synchronized(p)
        {
            final Item scroll=p.getInventory().getItemByObjectId(p.getActiveEnchantItemId());
            if(owned(p,scroll) && EnchantItemData.getInstance().getEnchantScroll(scroll)!=null)
                SELECTED.put(client,new Selection(p.getObjectId(),scroll.getObjectId()));
            else SELECTED.remove(client);
        }
    }
    private static boolean owned(Player p,Item item){return item!=null && item.getOwnerId()==p.getObjectId() && item.getCount()>0;}
    private static void clear(GameClient client,Player p){SELECTED.remove(client);p.setActiveEnchantItemId(Player.ID_NONE);}
    private static boolean open(GameClient client,Player p){final Selection selected=SELECTED.get(client);return selected!=null && selected.owner()==p.getObjectId();}
    private static Item retained(GameClient client,Player p)
    {
        final Selection s=SELECTED.get(client);
        if(s==null || s.owner()!=p.getObjectId())return null;
        final Item item=p.getInventory().getItemByObjectId(s.scroll());return owned(p,item)?item:null;
    }
    private static final class Result extends P110ServerPacket
    {
        private final int state,crystal,level;private final long count;
        Result(int state,int crystal,long count,int level){this.state=state;this.crystal=crystal;this.count=count;this.level=level;}
        @Override public void writeImpl(GameClient client,WritableBuffer b)
        {
            // Verified shipped P110 decoder: ddQdddd.
            b.writeByte(0x87);b.writeInt(state);b.writeInt(crystal);b.writeLong(count);
            b.writeInt(0);b.writeInt(0);b.writeInt(0);b.writeInt(level);
        }
    }
    private static final class UiResult extends P110ServerPacket
    {
        private final int opcode,object;
        UiResult(int opcode,int object){this.opcode=opcode;this.object=object;}
        @Override public void writeImpl(GameClient client,WritableBuffer b){b.writeByte(0xfe);b.writeShort(opcode);if(object>=0)b.writeInt(object);}
    }

    static ClientPacket use(){return new ScrollUse();}
    private static final class ScrollUse extends UseItem
    {
        @Override protected void runImpl()
        {
            final Player p=getPlayer();final Item item=p==null?null:p.getInventory().getItemByObjectId(P110Fields.intValue(this,"_objectId"));
            if(item!=null && item.getTemplate() instanceof EtcItem etc && "EnchantScrolls".equals(etc.getHandlerName()))
            {synchronized(p){super.runImpl();}}
            else super.runImpl();
        }
    }
    static ClientPacket confirm(){return new Confirm();}
    private static final class Confirm extends RequestEnchantItem
    {
        @Override protected void readImpl()
        {
            if (remaining()!=4 && remaining()!=8) throw new IllegalArgumentException("Invalid enchant confirmation width");
            super.readImpl();if(remaining()==4)_supportId=readInt();
        }
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p==null)return;
            synchronized(p)
            {
                final Item scroll=retained(getClient(),p);
                final boolean restored=p.getActiveEnchantItemId()==Player.ID_NONE && scroll!=null;
                if(restored)p.setActiveEnchantItemId(scroll.getObjectId());
                try { super.runImpl(); }
                finally { if(restored && p.getActiveEnchantItemId()==scroll.getObjectId())p.setActiveEnchantItemId(Player.ID_NONE); }
                // The dialog stays open when the selected stack is exhausted; a fresh scroll may replace it.
            }
        }
    }

    static ClientPacket target(){return new Target();}
    private static final class Target extends ClientPacket
    {
        private int object;
        @Override protected void readImpl(){object=readInt();}
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p==null)return;
            synchronized(p)
            {
                final Item selected=retained(getClient(),p);
                final Item scroll=selected!=null?selected:p.getInventory().getItemByObjectId(p.getActiveEnchantItemId());
                final Item item=p.getInventory().getItemByObjectId(object);
                final EnchantScroll template=scroll==null?null:EnchantItemData.getInstance().getEnchantScroll(scroll);
                final boolean valid=owned(p,scroll) && owned(p,item) && template!=null && template.isValid(item);
                p.sendPacket(new UiResult(0x82,valid?object:0));
                if(!valid){clear(getClient(),p);p.sendPacket(SystemMessageId.INAPPROPRIATE_ENCHANT_CONDITIONS);}
            }
        }
    }
    static ClientPacket replaceScroll(){return new ReplaceScroll();}
    private static final class ReplaceScroll extends ClientPacket
    {
        private int scrollObject,targetObject;
        @Override protected void readImpl(){scrollObject=readInt();targetObject=readInt();}
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p==null)return;
            synchronized(p)
            {
                final Selection previousSelection=SELECTED.get(getClient());
                final int previousActive=p.getActiveEnchantItemId();
                final Item scroll=p.getInventory().getItemByObjectId(scrollObject),target=p.getInventory().getItemByObjectId(targetObject);
                final EnchantScroll template=scroll==null?null:EnchantItemData.getInstance().getEnchantScroll(scroll);
                boolean valid=open(getClient(),p) && owned(p,scroll) && owned(p,target) && template!=null && template.isValid(target);
                if(valid)
                {
                    // Reuse every native UseItem guard and item handler, while retaining the current UI target.
                    p.setActiveEnchantItemId(Player.ID_NONE);SELECTED.put(getClient(),new Selection(p.getObjectId(),Player.ID_NONE));
                    final GameClient previous=REPLACING.get();
                    try
                    {
                        REPLACING.set(getClient());
                        final UseItem request=new UseItem();
                        request.init(getClient(),org.l2jmobius.commons.network.ReadableBuffer.of(java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(scrollObject).putInt(0).flip()));
                        if(request.read())request.run();
                        valid=p.getActiveEnchantItemId()==scrollObject && retained(getClient(),p)==scroll;
                    }
                    finally { if(previous==null)REPLACING.remove();else REPLACING.set(previous); }
                }
                if(!valid)
                {
                    // A refused replacement leaves the old slot selected in Classic's dialog.
                    if(previousSelection!=null && previousSelection.owner()==p.getObjectId())SELECTED.put(getClient(),previousSelection);
                    else SELECTED.remove(getClient());
                    final Item previousScroll=p.getInventory().getItemByObjectId(previousActive);
                    p.setActiveEnchantItemId(owned(p,previousScroll)?previousActive:Player.ID_NONE);
                }
                p.sendPacket(new UiResult(0x152,valid?scrollObject:0));
            }
        }
    }
    static ClientPacket support(){return new Support();}
    // The chosen support item is not kept here: the confirmation names it and RequestEnchantItem checks it again.
    private static final class Support extends ClientPacket
    {
        private int supportObject,targetObject;
        @Override protected void readImpl(){supportObject=readInt();targetObject=readInt();}
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p==null)return;
            synchronized(p)
            {
                final Item selected=retained(getClient(),p);
                final Item scroll=selected!=null?selected:p.getInventory().getItemByObjectId(p.getActiveEnchantItemId());
                final Item support=p.getInventory().getItemByObjectId(supportObject),target=p.getInventory().getItemByObjectId(targetObject);
                final EnchantScroll template=scroll==null?null:EnchantItemData.getInstance().getEnchantScroll(scroll);
                final EnchantSupportItem supportTemplate=EnchantItemData.getInstance().getSupportItem(support);
                final boolean valid=owned(p,scroll) && owned(p,support) && owned(p,target) && template!=null && supportTemplate!=null && supportTemplate.fits(template,target);
                p.sendPacket(new UiResult(0x83,valid?supportObject:0));
                if(!valid)p.sendPacket(SystemMessageId.INAPPROPRIATE_ENCHANT_CONDITIONS);
            }
        }
    }
    static ClientPacket cancel(){return new Cancel(true);}
    static ClientPacket removeSupport(){return new Cancel(false);}
    private static final class Cancel extends ClientPacket
    {
        private final boolean close;
        Cancel(boolean close){this.close=close;}
        @Override protected void readImpl() { }
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p!=null)synchronized(p){if(close){clear(getClient(),p);p.sendPacket(new Result(2,0,0,0));}else p.sendPacket(new UiResult(0x153,-1));}
        }
    }
}
