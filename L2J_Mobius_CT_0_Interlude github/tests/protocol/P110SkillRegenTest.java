package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Real packet serialization protects independent skill reuse and potion/login regeneration. */
public final class P110SkillRegenTest
{
    private static int failures;
    private static int checks;
    private interface Check { void run() throws Exception; }
    private static void check(boolean ok, String why) { checks++; if (!ok) throw new AssertionError(why); }
    private static void run(String name, Check action) {
        try { action.run(); System.out.println("PASS " + name); }
        catch (Throwable error) { failures++; System.out.println("FAIL " + name + ": " + error); }
    }
    private static TestClient classic(ConnectionState state) throws Exception {
        var c=client(); c.selectProtocolProfile(ProtocolProfile.CLASSIC_110); c.setProtocolOk(true);
        field(c,"_classicCryptReady",true); c.setConnectionState(state); return c;
    }
    private static ByteBuffer body(ServerPacket packet, GameClient c) throws Exception {
        byte[] bytes=wire(packet,c,false); return ByteBuffer.wrap(Arrays.copyOfRange(bytes,2,bytes.length)).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static final class Actor extends Npc {
        private Actor() { super(null); }
        @Override public int getX() { return 10; }
        @Override public int getY() { return 20; }
        @Override public int getZ() { return 30; }
    }
    public static void main(String[] args) throws Exception {
        run("skill list uses the Classic no-shared-reuse sentinel", () -> {
            SkillList list=new SkillList(); list.addSkill(1178,3,false,false); list.addSkill(1288,2,false,false); list.addSkill(146,1,true,false);
            var b=body(list,classic(ConnectionState.IN_GAME)); check((b.get()&255)==0x5f && b.getInt()==3,"skill-list header");
            int[] ids={1178,1288,146},levels={3,2,1};
            for(int i=0;i<3;i++) {
                check(b.getInt()==(i==2?1:0) && b.getShort()==levels[i] && b.getShort()==0 && b.getInt()==ids[i],"skill identity/level/passive changed");
                check(b.getInt()==-1,"unrelated skills were assigned one shared reuse group");
                check(b.get()==0 && b.get()==0,"skill flags changed");
            }
            check(b.getInt()==0 && !b.hasRemaining(),"last-learned/trailing fields");
            var nativeBody=body(list,client());check((nativeBody.get()&255)==0x58 && nativeBody.getInt()==3 && nativeBody.remaining()==39,"Interlude list layout changed");
        });
        run("cast animation keeps its own delay without grouping every skill", () -> {
            var actor=(Actor)allocate(Actor.class);field(actor,"_objectId",700);
            for(int id:new int[]{1178,1288}) for(int delay:new int[]{0,500,30000}) {
                var packet=new MagicSkillUse(actor,actor,id,3,1250,delay);var b=body(packet,classic(ConnectionState.IN_GAME));
                check((b.get()&255)==0x48 && b.getInt()==0 && b.getInt()==700 && b.getInt()==700,"cast identity/header");
                check(b.getInt()==id && b.getInt()==3 && b.getInt()==1250,"cast identity/level/hit time changed");
                check(b.getInt()==-1,"cast introduced a global shared reuse group");check(b.getInt()==delay,"native reuse delay changed");
                var legacy=body(packet,client());check(legacy.getInt(21)==delay,"Interlude reuse delay changed");
            }
        });
        run("potion regeneration serializes during use and login restoration", () -> {
            for(var state:new ConnectionState[]{ConnectionState.IN_GAME,ConnectionState.ENTERING}) for(int time:new int[]{15,120}) {
                var c=classic(state);var packet=new ExRegenMax(time,3,25.0);var b=body(packet,c);
                check(b.remaining()==23 && (b.get()&255)==0xfe && Short.toUnsignedInt(b.getShort())==1,"regen opcode/layout");
                check(b.getInt()==1 && b.getInt()==time && b.getInt()==3,"regen duration/interval changed");
                check(b.getDouble()==22.5 && !b.hasRemaining(),"native regen amount changed");
                check(!c.closed && !c.isClassicProtocolRejected(),"potion or restored potion disconnected session");
                check(Arrays.equals(wire(packet,c,false),wire(packet,client(),false)),"Interlude regen payload changed");
            }
        });
        if(failures!=0) throw new AssertionError(failures+" skill/regen regressions failed");
        System.out.println("PASS skill reuse and potion/login regeneration: "+checks+" checks");
    }
}
