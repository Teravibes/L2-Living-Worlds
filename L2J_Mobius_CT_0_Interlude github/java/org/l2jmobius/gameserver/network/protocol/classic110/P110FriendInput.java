package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.serverpackets.FriendList;

/** Classic framing and UI refreshes around unchanged native friendship authorization/persistence. */
final class P110FriendInput
{
    private P110FriendInput() { }

    static byte[] normalize(int opcode, byte[] body)
    {
        if (opcode==0x78) return answer(body);
        if (opcode==0x77 || opcode==0x7A || opcode==0x6B)
        {
            final var input=ReadableBuffer.of(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
            P110LobbyInput.readString(input);
            if (opcode==0x6B) P110LobbyInput.readString(input);
            if (input.remaining()!=0) throw new IllegalArgumentException("Unexpected friend request fields");
        }
        return body;
    }

    static byte[] answer(byte[] body)
    {
        if (body.length != 5 && body.length != 4) throw new IllegalArgumentException("Invalid friend answer width");
        final var input=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        if (body.length == 5)
        {
            final int replyKind=Byte.toUnsignedInt(input.get());
            if (replyKind>1) throw new IllegalArgumentException("Unsupported friend reply kind");
        }
        final int accepted=input.getInt();
        if (accepted != 0 && accepted != 1) throw new IllegalArgumentException("Invalid friend answer");
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(accepted).array();
    }

    static ClientPacket invite() { return new Invite(); }
    static ClientPacket answer() { return new Answer(); }
    static ClientPacket remove() { return new Remove(); }
    static ClientPacket list()
    {
        return new ClientPacket()
        {
            @Override protected void readImpl() { }
            @Override protected void runImpl() { refresh(getPlayer()); }
        };
    }

    private static void refresh(Player player)
    {
        if (player != null && player.getClient() != null) player.sendPacket(new FriendList(player));
    }

    private static final class Invite extends RequestFriendInvite
    {
        @Override protected void runImpl()
        {
            final Player p=getPlayer(); final Set<Integer> before=p==null?Set.of():Set.copyOf(p.getFriendList());
            super.runImpl();
            // Native clientless-phantom friendship may complete immediately.
            if (p!=null && !before.equals(Set.copyOf(p.getFriendList()))) refresh(p);
        }
    }

    private static final class Answer extends RequestAnswerFriendInvite
    {
        @Override protected void runImpl()
        {
            final Player p=getPlayer(); final Player sender=p==null?null:p.getActiveRequester();
            final boolean already=p!=null && sender!=null && p.getFriendList().contains(sender.getObjectId());
            super.runImpl();
            if (!already && p!=null && sender!=null && p.getFriendList().contains(sender.getObjectId()) && sender.getFriendList().contains(p.getObjectId()))
            {
                refresh(p); refresh(sender);
            }
        }
    }

    private static final class Remove extends RequestFriendDel
    {
        @Override protected void runImpl()
        {
            final Player p=getPlayer(); final Set<Integer> before=p==null?Set.of():Set.copyOf(p.getFriendList());
            super.runImpl();
            if (p!=null && !before.equals(Set.copyOf(p.getFriendList())))
            {
                refresh(p);
                for (int id:before) if (!p.getFriendList().contains(id)) refresh(World.getInstance().getPlayer(id));
            }
        }
    }
}
