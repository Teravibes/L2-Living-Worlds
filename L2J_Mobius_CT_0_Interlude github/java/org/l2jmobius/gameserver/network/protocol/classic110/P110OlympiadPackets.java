package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.olympiad.ClassicOlympiadView;
import org.l2jmobius.gameserver.model.olympiad.Hero;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic Olympiad UI encodings around native registration, combat and spectator behavior. */
public final class P110OlympiadPackets
{
    private P110OlympiadPackets() { }
    @SuppressWarnings("unchecked")
    static boolean write(ServerPacket packet, GameClient client, WritableBuffer b)
    {
        if (packet instanceof ExOlympiadMode)
        {
            extended(b,0x7d);b.writeByte(intValue(packet,"_mode"));return true;
        }
        if (packet instanceof ExOlympiadMatchEnd) { extended(b,0x2d);return true; }
        if (packet instanceof ExOlympiadUserInfo)
        {
            status(packet).writeImpl(client,b);return true;
        }
        if (packet instanceof ExOlympiadSpelledInfo)
        {
            final List<BuffInfo> effects=((List<BuffInfo>)value(packet,"_effects")).stream().filter(Objects::nonNull).filter(BuffInfo::isInUse).toList();
            extended(b,0x7c);b.writeInt(intValue(packet,"_playerId"));b.writeInt(effects.size());
            for(BuffInfo effect:effects) P110WorldPackets.buffRow(effect,b);
            return true;
        }
        if (packet instanceof ExHeroList)
        {
            final var heroes=Map.copyOf((Map<Integer,StatSet>)value(packet,"_heroList"));extended(b,0x7a);b.writeInt(heroes.size());
            for(StatSet hero:heroes.values())
            {
                b.writeString(hero.getString(Olympiad.CHAR_NAME));b.writeInt(hero.getInt(Olympiad.CLASS_ID));
                b.writeString(hero.getString(Hero.CLAN_NAME,""));b.writeInt(hero.getInt(Hero.CLAN_CREST,0));
                b.writeString(hero.getString(Hero.ALLY_NAME,""));b.writeInt(hero.getInt(Hero.ALLY_CREST,0));b.writeInt(hero.getInt(Hero.COUNT));b.writeInt(0);
            }
            return true;
        }
        return false;
    }
    /** Freeze the side and resource row before asynchronous network serialization. */
    public static P110ServerPacket status(ServerPacket packet)
    {
        final Player subject=(Player)value(packet,"_player");
        final int side=subject.getOlympiadSide();
        return new Status(subject,side==1 || side==2 ? side : intValue(packet,"_side"));
    }

    private static final class Status extends P110ServerPacket
    {
        private final int side,id,playerClass,hp,maxHp,cp,maxCp;
        private final String name;
        Status(Player p,int side)
        {
            this.side=side==2?2:1;id=p.getObjectId();name=p.getName();playerClass=p.getPlayerClass().getId();
            hp=(int)p.getCurrentHp();maxHp=p.getMaxHp();cp=(int)p.getCurrentCp();maxCp=p.getMaxCp();
        }
        @Override public void writeImpl(GameClient client,WritableBuffer b)
        {
            extended(b,0x7b);b.writeByte(side);b.writeInt(id);b.writeString(name);b.writeInt(playerClass);
            b.writeInt(hp);b.writeInt(maxHp);b.writeInt(cp);b.writeInt(maxCp);
        }
    }

    /** Native Interlude publishes only the opponent; Classic has one resource row per arena side. */
    public static ServerPacket selfStatus(ServerPacket packet, Player viewer)
    {
        if (!(packet instanceof ExOlympiadUserInfo) || viewer==null || !viewer.isInOlympiadMode()) return null;
        final int side=viewer.getOlympiadSide();
        final int arena=viewer.getOlympiadGameId();
        if ((side!=1 && side!=2) || arena<0) return null;
        final Player opponent=(Player)value(packet,"_player");
        if (opponent==null || opponent==viewer || !opponent.isInOlympiadMode() || arena!=opponent.getOlympiadGameId()) return null;
        return new Status(viewer,side);
    }

    /** Keep native eligibility reasons where Classic reuses the ID for a different rule/template. */
    static boolean systemMessage(SystemMessage packet, GameClient client, WritableBuffer b)
    {
        final String text=switch(packet.getId())
        {
            case 1500 -> "You cannot participate in the Grand Olympiad Games on a subclass.";
            case 1501 -> "Only Noblesse can participate in the Olympiad.";
            case 1502 -> "You are already registered on an event waiting list.";
            case 1689 -> "You have already joined the waiting list for a class specific match.";
            case 1690 -> "You have already joined the waiting list for a non-class specific match.";
            case 1691 -> "Free inventory slots to below 80 percent of capacity before joining the Olympiad.";
            case 1692 -> "You changed to a subclass and were removed from the Olympiad waiting list.";
            case 1858 -> "You cannot participate in the Olympiad while dead.";
            default -> null;
        };
        if (text!=null)
        {
            final String actor=java.util.Arrays.stream(packet.getParams()).filter(Objects::nonNull)
                .filter(param->param.getType()==SystemMessage.TYPE_TEXT || param.getType()==SystemMessage.TYPE_PLAYER_NAME)
                .map(SystemMessage.SMParam::getStringValue).findFirst().orElse(null);
            b.writeByte(0x62);b.writeShort(1983);b.writeByte(1);b.writeByte(SystemMessage.TYPE_TEXT);b.writeString(actor==null?text:actor+": "+text);return true;
        }
        if (packet.getId()==1750 && packet.getParams().length==1 && packet.getParams()[0]!=null && packet.getParams()[0].getType()==SystemMessage.TYPE_ITEM_NAME && client.getPlayer()!=null)
        {
            b.writeByte(0x62);b.writeShort(1750);b.writeByte(2);b.writeByte(SystemMessage.TYPE_TEXT);b.writeString(client.getPlayer().getName());
            b.writeByte(SystemMessage.TYPE_ITEM_NAME);b.writeInt(packet.getParams()[0].getIntValue());return true;
        }
        return false;
    }
    private static void extended(WritableBuffer b,int id){b.writeByte(0xfe);b.writeShort(id);}

    static byte[] refreshBody(byte[] body)
    {
        // The shipped sender uses chd with an unused DWORD; older callers send ch.
        if (body.length!=0 && body.length!=4) throw new IllegalArgumentException("Invalid Olympiad refresh metadata width");
        return new byte[0];
    }

    static P110ServerPacket matchList()
    {
        final var rows=ClassicOlympiadView.matches();
        return new P110ServerPacket()
        {
            @Override public void writeImpl(GameClient client,WritableBuffer b)
            {
                extended(b,0xd5);b.writeInt(0);b.writeInt(rows.size());b.writeInt(0);
                for(var row:rows){b.writeInt(row.arena());b.writeInt(row.type());b.writeInt(row.state());b.writeString(row.first());b.writeString(row.second());}
            }
        };
    }
    static ClientPacket refreshRequest()
    {
        return new ClientPacket()
        {
            @Override protected void readImpl() { }
            @Override protected void runImpl(){if(getPlayer()!=null)getPlayer().sendPacket(matchList());}
        };
    }
}
