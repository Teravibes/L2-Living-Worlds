package org.l2jmobius.gameserver.network.protocol.classic110;

import java.lang.reflect.Method;
import java.util.Arrays;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;

public final class P110DamageTextTest
{
    private static final ResourcePool POOL = new ResourcePool();
    private static int checks;
    private static void check(boolean ok, String why) { checks++; if (!ok) throw new AssertionError(why); }
    private static AutoCloseable enter(int target, int source, boolean dot) throws Exception
    {
        try { return (AutoCloseable)Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110CombatText")
            .getMethod("enter", int.class, int.class, boolean.class).invoke(null,target,source,dot); }
        catch (ClassNotFoundException beforeFix) { return () -> {}; }
    }
    private static StatusUpdate status(int target, int hp)
    {
        StatusUpdate p=new StatusUpdate(target); p.addAttribute(StatusUpdate.CUR_HP,hp);return p;
    }
    private static byte[] classic(StatusUpdate p) throws Exception
    {
        ArrayPacketBuffer b=new ArrayPacketBuffer(POOL,P110DamageTextTest.class);
        check(P110ActorPackets.write(p,null,b),"status handled");byte[] result=new byte[b.position()];for(int i=0;i<result.length;i++)result[i]=b.readByte(i);return result;
    }
    private static int integer(byte[] b,int off) {return (b[off]&255)|((b[off+1]&255)<<8)|((b[off+2]&255)<<16)|(b[off+3]<<24);}
    private static byte[] nativeWire(StatusUpdate p)
    {
        ArrayPacketBuffer b=new ArrayPacketBuffer(POOL,P110DamageTextTest.class);p.writeImpl(null,b);
        byte[] result=new byte[b.position()];for(int i=0;i<result.length;i++)result[i]=b.readByte(i);return result;
    }
    public static void main(String[] args) throws Exception
    {
        StatusUpdate hit;
        try(AutoCloseable scope=enter(101,202,false)) {hit=status(101,93);}
        byte[] b=classic(hit);
        check(integer(b,5)==202,"combat HP update lost its source: client cannot display damage");
        check(b[9]==2,"ordinary combat must carry type 2, not a visibility boolean");
        check(integer(b,1)==101 && b[10]==1 && b[11]==9 && integer(b,12)==93,"target/HP layout");
        check(Arrays.equals(nativeWire(hit),nativeWire(status(101,93))),"native Interlude bytes changed");
        check(integer(classic(status(101,90)),5)==0,"scope leaked after close");
        try(AutoCloseable outer=enter(101,202,false))
        {
            check(integer(classic(status(999,1)),5)==0,"source attributed to unrelated target");
            StatusUpdate dot;
            try(AutoCloseable inner=enter(303,404,true)) {dot=status(303,80);check(integer(classic(dot),5)==404 && classic(dot)[9]==6,"DOT source/type");}
            check(integer(classic(status(101,70)),5)==202,"nested scope did not restore parent");
            check(integer(classic(dot),5)==404,"packet did not retain immutable source snapshot");
        }
        try(AutoCloseable invalid=enter(101,0,false)) {check(integer(classic(status(101,60)),5)==0,"missing source became damage");}
        System.out.println("PASS P110 combat text: "+checks+" checks, native wire unchanged");
    }
}
