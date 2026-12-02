package org.l2jmobius.gameserver.network;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.regex.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.SchemeBufferTable;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.SchemeBuffer;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Offline real SchemeBuffer publications: explicit client line flow, narrow table budgets and native links. */
public final class P110SchemeBufferLayoutTest
{
    static int checks;
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static final Pattern TOKENS=Pattern.compile("<(/?)([a-zA-Z0-9]+)([^>]*)>|([^<]+)");
    static final Pattern ATTRS=Pattern.compile("([a-zA-Z0-9]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    static final Set<String> VOID=Set.of("br","br1","img","button","edit");
    static final class Element {
        final String tag; final Map<String,String> attrs=new HashMap<>();final List<Element> children=new ArrayList<>();String text="";
        Element(String tag){this.tag=tag;}
        int width(){String width=attrs.getOrDefault("width","0");return width.endsWith("%")?0:Integer.parseInt(width);}
        String text(){return text+children.stream().map(Element::text).reduce("",String::concat);}
        List<Element> all(String name){var result=new ArrayList<Element>();if(tag.equals(name))result.add(this);for(var c:children)result.addAll(c.all(name));return result;}
    }
    static Element parse(String html){
        var root=new Element("root");var stack=new ArrayDeque<Element>();stack.push(root);var tokens=TOKENS.matcher(html);
        while(tokens.find()){
            if(tokens.group(4)!=null){if(!tokens.group(4).isBlank()){var t=new Element("text");t.text=tokens.group(4);stack.peek().children.add(t);}continue;}
            String tag=tokens.group(2).toLowerCase(Locale.ROOT);
            if(tokens.group(1).equals("/")){check(stack.size()>1&&stack.peek().tag.equals(tag),"unbalanced HTML closing "+tag);stack.pop();continue;}
            var e=new Element(tag);var attrs=ATTRS.matcher(tokens.group(3));while(attrs.find())e.attrs.put(attrs.group(1).toLowerCase(Locale.ROOT),attrs.group(2)!=null?attrs.group(2):attrs.group(3)!=null?attrs.group(3):attrs.group(4));
            stack.peek().children.add(e);if(!VOID.contains(tag))stack.push(e);
        }
        check(stack.size()==1,"unclosed HTML elements");return root;
    }
    static void headingBreak(Element tree,String heading){
        for(var parent:tree.all("center"))for(int i=0;i<parent.children.size();i++){
            var child=parent.children.get(i);if(child.tag.equals("font")&&child.text().equals(heading)){
                check(i+1<parent.children.size()&&Set.of("br","br1").contains(parent.children.get(i+1).tag),heading+" shares a Classic inline row with its table (heading +280px exceeds300px)");return;
            }
        }
        throw new AssertionError("missing heading "+heading);
    }
    static void centeredTableFlow(Element parent){
        for(int i=0;i<parent.children.size();i++){
            var child=parent.children.get(i);
            if(child.tag.equals("center")&&!child.children.isEmpty()&&child.children.getFirst().tag.equals("table")&&i>0){
                String previous=parent.children.get(i-1).tag;
                check(!Set.of("text","font").contains(previous),"centered table can share a Classic inline row with preceding prose");
            }
            centeredTableFlow(child);
        }
    }
    static Set<String> actions(Element tree){var result=new HashSet<String>();for(var e:tree.all("button"))result.add(e.attrs.get("action"));for(var e:tree.all("a"))result.add(e.attrs.get("action"));return result;}
    static void widths(Element tree){
        for(var table:tree.all("table")){
            check(table.width()<=280,"table exceeds narrow280px budget");
            int padding=Integer.parseInt(table.attrs.getOrDefault("cellpadding","0"));int spacing=Integer.parseInt(table.attrs.getOrDefault("cellspacing","0"));
            for(var row:table.children)if(row.tag.equals("tr")){
                int width=spacing;for(var cell:row.children)if(cell.tag.equals("td")){
                    int content=cell.width();for(var button:cell.all("button"))content=Math.max(content,button.width());for(var edit:cell.all("edit"))content=Math.max(content,edit.width());width+=content+2*padding+spacing;
                }
                check(width<=280,"cell contents/padding require "+width+"px in narrow dialog");
            }
        }
    }
    static String page(SchemeBuffer npc,Player player,P110Nov30Test.Recorder client,String method,Class<?>[] types,Object...params)throws Exception{
        client.clear();var m=SchemeBuffer.class.getDeclaredMethod(method,types);m.setAccessible(true);m.invoke(npc,params);
        check(client.errors.isEmpty()&&!client.closed,"Classic HTML wire publication failed: "+client.errors);
        return client.packets.stream().filter(p->p instanceof NpcHtmlMessage).map(p->((NpcHtmlMessage)p).getHtml()).findFirst().orElseThrow();
    }
    static final class BufferFixture extends SchemeBuffer {
        BufferFixture(){super(null);}
        @Override public int getId(){return 50008;}
        @Override public int getObjectId(){return 50008;}
    }
    public static void main(String[] args)throws Exception{
        ServerConfig.DATAPACK_ROOT=new java.io.File(".");
        // Fail on the shipped artifact before any heavier fixture initialization.
        String main=Files.readString(Path.of("data/html/mods/SchemeBuffer/50008.htm"));var initial=parse(main);headingBreak(initial,"Scheme Buffer");widths(initial);
        centeredTableFlow(parse(Files.readString(Path.of("data/html/mods/SchemeBuffer/50008-1.htm"))));
        var expected=new HashSet<String>();for(String category:List.of("Buffs","Resist","Songs","Dances","Chants","Special"))expected.add("bypass npc_%objectId%_manual;"+category+";1;me");
        for(String command:List.of("support","heal","autobuff;me","cleanup"))expected.add("bypass npc_%objectId%_"+command);
        check(actions(initial).equals(expected),"main menu lost or changed native actions");
        var pool=new ScheduledThreadPoolExecutor(1);var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);Player player=(Player)factory.invoke(null);player.getStatus().disableRegeneration();var client=new P110Nov30Test.Recorder(player);
            org.l2jmobius.gameserver.config.custom.SchemeBufferConfig.load("config");
            var npc=(SchemeBuffer)allocate(BufferFixture.class);var table=SchemeBufferTable.getInstance();
            var rendered=parse(page(npc,player,client,"showMainMenu",new Class<?>[]{Player.class},player));headingBreak(rendered,"Scheme Buffer");widths(rendered);
            for(String category:table.getSkillTypes()){
                int count=table.getSkillsIdsByType(category).size(),pages=(count+5)/6;
                for(int requested=-1;requested<=pages+1;requested++)for(String target:List.of("me","pet")){
                    int current=Math.max(1,Math.min(requested,pages));String html=page(npc,player,client,"showManualWindow",new Class<?>[]{Player.class,String.class,int.class,String.class},player,category,requested,target);var tree=parse(html);headingBreak(tree,category+" Selection");widths(tree);var links=actions(tree);
                    check(links.contains("bypass -h npc_50008_menu"),"manual back action missing");
                    check(links.contains("bypass -h npc_50008_manual;"+category+";"+current+";"+(target.equals("me")?"pet":"me")),"target toggle changed");
                    var ids=table.getSkillsIdsByType(category);for(int i=(current-1)*6;i<Math.min(current*6,count);i++)check(links.contains("bypass -h npc_50008_castbuff;"+ids.get(i)+";"+category+";"+current+";"+target),"manual skill action changed");
                    check(links.contains("bypass -h npc_50008_manual;"+category+";"+(current-1)+";"+target)==(current>1),"previous boundary changed");
                    check(links.contains("bypass -h npc_50008_manual;"+category+";"+(current+1)+";"+target)==(current<pages),"next boundary changed");
                }
                for(boolean selected:new boolean[]{false,true}){
                    table.setScheme(player.getObjectId(),"Test",selected?new ArrayList<>(table.getSkillsIdsByType(category)):new ArrayList<>());
                    for(int requested=1;requested<=pages;requested++){
                        String html=page(npc,player,client,"showEditSchemeWindow",new Class<?>[]{Player.class,String.class,String.class,int.class},player,category,"Test",requested);var tree=parse(html);widths(tree);var links=actions(tree);
                        check(links.contains("bypass npc_50008_support"),"scheme edit back changed");
                        var ids=table.getSkillsIdsByType(category);for(int i=(requested-1)*6;i<Math.min(requested*6,count);i++)check(links.contains("bypass -h npc_50008_skill"+(selected?"unselect":"select")+";"+category+";Test;"+ids.get(i)+";"+requested),"scheme selection action changed: "+category+" id="+ids.get(i)+" page="+requested+" selected="+selected+" links="+links);
                    }
                }
            }
            table.setScheme(player.getObjectId(),"Test",new ArrayList<>());
            var support=parse(page(npc,player,client,"showGiveBuffsWindow",new Class<?>[]{Player.class},player));widths(support);var links=actions(support);
            for(String action:List.of("givebuffs;Test;0","givebuffs;Test;0;pet","editschemes;Buffs;Test;1","deletescheme;Test"))check(links.contains("bypass -h npc_50008_"+action),"scheme support action changed: "+action);
            check(links.contains("bypass npc_50008_createscheme $name")&&links.contains("bypass npc_50008_menu"),"scheme form/back changed");
            table.deleteScheme(player.getObjectId(),"Test");
            var empty=parse(page(npc,player,client,"showGiveBuffsWindow",new Class<?>[]{Player.class},player));widths(empty);centeredTableFlow(empty);
            check(actions(empty).equals(Set.of("bypass npc_50008_createscheme $name","bypass npc_50008_menu")),"empty scheme screen exposes stale scheme actions");
        }finally{pool.shutdownNow();}
        System.out.println("PASS SchemeBuffer actual HTML/category/target/page/selection/action and structural narrow-flow constraints: "+checks+" checks (live client rendering pending)");
    }
}
