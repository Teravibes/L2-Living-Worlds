package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.handler.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.enums.HtmlActionScope;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.ShowBoard;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Raid pager controls survive the actual board sender, cache, wire and bypass dispatch. */
public final class P110RaidPaginationTest
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var factory=P110CommunityBoardTest.class.getDeclaredMethod("client");factory.setAccessible(true);
        var board=CommunityBoardHandler.getInstance();boolean enabled=GeneralConfig.ENABLE_COMMUNITY_BOARD;
        var commands=new ArrayList<String>();
        var handler=new IParseBoardHandler(){public String[] getCommandList(){return new String[]{"_bbsraid"};}public boolean onCommand(String command,Player p){commands.add(command);return true;}};
        board.registerHandler(handler);
        try{
            GeneralConfig.ENABLE_COMMUNITY_BOARD=true;
            org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_SERVER_BYPASS=new org.l2jmobius.gameserver.util.FloodProtectorSettings("RaidPagerTest");
            String template=Files.readString(Path.of("data/html/CommunityBoard/Custom/raidboss/main.html"));
            Class<?> viewType=Class.forName("org.l2jmobius.gameserver.livingpop.MarketBoard$View");
            var ctor=viewType.getDeclaredConstructor(int.class,int.class,int.class,int.class,int.class,String.class);ctor.setAccessible(true);
            Object marketView=ctor.newInstance(0,-1,-1,0,0,"");
            var link=Class.forName("org.l2jmobius.gameserver.livingpop.MarketBoard").getDeclaredMethod("link",viewType,String.class,boolean.class);link.setAccessible(true);
            for(String filter:List.of("all","alive","dead"))for(int page:new int[]{1,2,16}){
                var c=(TestClient)factory.invoke(null);Player player=c.getPlayer();
                field(player,"_htmlActionOriginObjectIds",new int[HtmlActionScope.values().length]);
                String pages="<td width=80 align=center>Page "+page+" / 16</td>";
                var targets=new LinkedHashMap<String,String>();
                if(page>1)targets.put("Previous","_bbsraid list "+filter+" "+(page-1));
                if(page<16)targets.put("Next","_bbsraid list "+filter+" "+(page+1));
                for(var target:targets.entrySet()){
                    String texture=target.getKey().equals("Previous")?"prev1":"next1";
                    pages+="<td><button action=\"bypass "+target.getValue()+"\" back=\"l2ui_ch3."+texture+"_down\" fore=\"l2ui_ch3."+texture+"\" width=16 height=16></td>";
                }
                String html=template.replace("%pages%",pages).replace("%navigation%","").replace("%filters%","").replace("%message%","").replace("%list%","<tr><td>"+"X".repeat(5000)+"</td></tr>");
                CommunityBoardHandler.separateAndSend(html,player);
                var joined=new StringBuilder();
                for(var packet:c.sent){
                    check(packet instanceof ShowBoard,"unexpected board output");
                    String content=(String)P110Fields.value(packet,"_content");String part=content.substring(4);
                    if(!part.equals("null"))joined.append(part);
                    wire(packet,c,false);
                }
                for(var target:targets.entrySet()){
                    String market=(String)link.invoke(null,marketView,target.getKey(),false);
                    String expected=market.replaceFirst("action=\"[^\"]*\"","action=\"bypass "+target.getValue()+"\"");
                    check(joined.toString().contains(expected),"raid button differs from actual Market control: "+target.getKey());
                    check(player.validateHtmlAction(target.getValue())==0,"filtered pager bypass not cached");
                    byte[] input=(target.getValue()+'\0').getBytes(StandardCharsets.UTF_16LE);
                    var frame=ByteBuffer.allocate(1+input.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)0x23).put(input).flip();
                    var readable=ReadableBuffer.of(frame);var request=P110ClientPackets.handle(readable,c);check(request!=null,"missing page request");request.init(c,readable);check(((ClientPacket)request).read(),"page request decode");request.run();
                    check(commands.getLast().equals(target.getValue()),"next/previous selected wrong filter/page");
                }
                check(!c.closed&&!c.isClassicProtocolRejected(),"pager disconnected client");
            }
        }finally{board.removeHandler(handler);GeneralConfig.ENABLE_COMMUNITY_BOARD=enabled;}
        System.out.println("PASS raid pager matches Market and survives sender/cache/wire/dispatch: "+checks+" checks");
    }
}
