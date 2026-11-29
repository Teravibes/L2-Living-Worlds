package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.templates.CreatureTemplate;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.commons.network.Connection;
import org.l2jmobius.commons.threads.ThreadPool;
import java.util.concurrent.ScheduledThreadPoolExecutor;

/** Runs real native HP reduction and status-listener broadcasting without a database or sockets. */
public final class P110DamageNativeTest
{
    private static final class Probe extends Creature
    {
        StatusUpdate received;
        Probe(int id) {this(id,100);}
        Probe(int id,int hp) { super(id,template(hp));getStatus().disableRegeneration();setInvul(false);setCurrentHp(hp);initCharStatusUpdateValues(); }
        @Override public void sendPacket(ServerPacket packet) { if(packet instanceof StatusUpdate p)received=p; }
        @Override public int getLevel() {return 1;}
        @Override public boolean isAutoAttackable(Creature attacker) {return true;}
        @Override public void sendInfo(org.l2jmobius.gameserver.model.actor.Player player) { }
        @Override public void updateAbnormalEffect() { }
        @Override public Item getActiveWeaponInstance() {return null;}
        @Override public Weapon getActiveWeaponItem() {return null;}
        @Override public Item getSecondaryWeaponInstance() {return null;}
        @Override public ItemTemplate getSecondaryWeaponItem() {return null;}
    }
    private static CreatureTemplate template(int hp)
    {
        StatSet s=new StatSet();s.set("baseHpMax",hp);s.set("baseCON",40);s.set("baseHpReg",0);return new CreatureTemplate(s);
    }
    private static void check(boolean ok,String message) {if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) throws Exception
    {
        Probe target=new Probe(101), attacker=new Probe(202);
        target.getStatus().addStatusListener(attacker);
        target.reduceCurrentHp(7,attacker,null);
        check(target.getCurrentHp()==93,"native damage must still be seven HP");
        StatusUpdate hit=attacker.received;check(hit!=null,"native status listener not notified");
        ArrayPacketBuffer b=new ArrayPacketBuffer(new ResourcePool(),P110DamageNativeTest.class);
        P110ActorPackets.write(hit,null,b);
        check(b.readInt(5)==202 && b.readByte(9)==2,"native reduction lost source/type");
        check(hit.getClassicChange().targetId()==101,"target attribution");
        check(P110CombatText.capture(101).sourceId()==0,"native combat scope leaked");
        target.setCurrentHp(95);
        check(attacker.received.getClassicChange().sourceId()==0,"regeneration misattributed as combat");
        var scheduled=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");scheduled.setAccessible(true);
        try(var executor=new ScheduledThreadPoolExecutor(1))
        {
            scheduled.set(null,executor);
            var factory=P110ActorWireTest.class.getDeclaredMethod("player");factory.setAccessible(true);
            Player player=(Player)factory.invoke(null);
            CapturingClient client=new CapturingClient();client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
            client.setPlayer(player);player.setClient(client);player.getStatus().disableRegeneration();player.setInvul(false);player.setCurrentHp(player.getMaxHp());
            Thread.sleep(100);client.received=null;
            Probe boss=new Probe(303,10000);boss.getStatus().addStatusListener(player);
            boss.reduceCurrentHp(1,player,null);check(client.received!=null,"subthreshold hit suppressed");
            check(client.received.getClassicChange().sourceId()==player.getObjectId(),"boss source missing");
            client.received=null;boss.reduceCurrentHp(1,attacker,null);check(client.received!=null,"second subthreshold hit coalesced");
            check(client.received.getClassicChange().sourceId()==202,"alternating source misattributed");
            client.received=null;boss.reduceCurrentHp(1,attacker,true,true,null);check(client.received!=null && client.received.getClassicChange().type()==6,"native DOT update missing");
            double before=player.getCurrentHp();client.received=null;player.reduceCurrentHp(7,boss,null);
            check(player.getCurrentHp()==before-7,"player native HP damage changed");
            check(client.received!=null && client.received.getClassicChange().sourceId()==303,"player override/delayed creation lost source");
            check(P110CombatText.capture(player.getObjectId()).sourceId()==0,"player scope leaked");
            executor.shutdownNow();
        }
        System.out.println("PASS native HP reduction, status broadcast, source snapshot and noncombat isolation");
    }
    private static final class CapturingClient extends GameClient
    {
        volatile StatusUpdate received;
        CapturingClient(){super(new Connection<GameClient>(null,null,null,null){@Override public boolean isOpen(){return true;}@Override public String getRemoteAddress(){return "fixture";}});}
        @Override public void sendPacket(ServerPacket packet){if(packet instanceof StatusUpdate p)received=p;}
    }
}
