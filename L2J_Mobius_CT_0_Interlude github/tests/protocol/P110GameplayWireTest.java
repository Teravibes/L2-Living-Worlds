package org.l2jmobius.gameserver.network;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.HexFormat;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.CharCreateOk;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.DeleteObject;
import org.l2jmobius.gameserver.network.serverpackets.ItemList;
import org.l2jmobius.gameserver.network.serverpackets.LoginFail;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Exact donor payloads derived from the P110 packet writers. No database or sockets. */
public final class P110GameplayWireTest
{
	public static void main(String[] args) throws Exception
	{
		assertWire(ActionFailed.STATIC_PACKET, "1f00000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(SystemMessageId.SELECT_TARGET),"62f20000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY),"62310100");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(SystemMessageId.ONLY_CHARACTERS_OF_LEVEL_10_OR_ABOVE_ARE_AUTHORIZED_TO_MAKE_RECOMMENDATIONS),"62820300");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.SystemMessage("A"),"62bf07010041000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.JoinParty(0),"3a0000000000000000");
		assertWire(new LoginFail(7), "0a0000000007000000");
		assertWire(new DeleteObject(0x11223344), "084433221100");
		assertWire(CharCreateOk.STATIC_PACKET, "0f01000000");
		assertWire(new org.l2jmobius.gameserver.network.serverpackets.RadarControl(1,2,3,4,5), "f10100000002000000030000000400000005000000");
        // Supply a deterministic native body without starting the SevenSigns database singleton.
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ShowMiniMap(1665) {
            @Override public void writeImpl(GameClient client, WritableBuffer buffer) {
                buffer.writeByte(0x9d); buffer.writeInt(1665); buffer.writeByte(2);
            }
        }, "a38106000002");
        final var sign=(org.l2jmobius.gameserver.model.actor.instance.StaticObject)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.instance.StaticObject.class);
        InterludeWireFixtures.field(sign,"_staticObjectId",123);
        InterludeWireFixtures.field(sign,"_objectId",456);
        InterludeWireFixtures.field(sign,"_meshIndex",7);
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.StaticObjectInfo(sign),
            "9f7b000000c8010000000000000100000007000000000000000000000000000000000000000000000000000000");
        final var sourceDoor=(WireDoor)InterludeWireFixtures.allocate(WireDoor.class);
        final var door=new org.l2jmobius.gameserver.network.serverpackets.StaticObjectInfo(sourceDoor);
        assertWire(door,"9f7b000000c801000001000000010000000700000001000000010000002c010000e80300000100000004000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.DoorInfo(sourceDoor),"4cc80100007b000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.DoorStatusUpdate(sourceDoor),"4dc80100000100000004000000010000007b0000002c010000e8030000");
        for(var nativePacket : new org.l2jmobius.gameserver.network.serverpackets.StaticObjectInfo[]{new org.l2jmobius.gameserver.network.serverpackets.StaticObjectInfo(sign),door}) {
            String legacy=HexFormat.of().formatHex(InterludeWireFixtures.wire(nativePacket,InterludeWireFixtures.client(),false));
            if(!legacy.equals("0b00997b000000c8010000"))throw new AssertionError("Legacy StaticObjectInfo changed: "+legacy);
        }
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.OnEventTrigger(123,true),"cf7b00000001");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExShowQuestMark(123),"fe21007b00000000000000");
        final var questMark=new org.l2jmobius.gameserver.network.serverpackets.ExShowQuestMark(123,5);
        assertWire(questMark,"fe21007b00000005000000");
        String oldQuestMark=HexFormat.of().formatHex(InterludeWireFixtures.wire(questMark,InterludeWireFixtures.client(),false));
        if(!oldQuestMark.equals("0900fe1a007b000000"))throw new AssertionError("Legacy quest marker changed: "+oldQuestMark);
        assertWire(org.l2jmobius.gameserver.network.serverpackets.ExShowQuestInfo.STATIC_PACKET,"fe2000");
        final var destination=(org.l2jmobius.gameserver.network.serverpackets.TeleportToLocation)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.TeleportToLocation.class);
        InterludeWireFixtures.field(destination,"_targetObjId",0x11223344);
        InterludeWireFixtures.field(destination,"_x",10);InterludeWireFixtures.field(destination,"_y",20);
        InterludeWireFixtures.field(destination,"_z",30);InterludeWireFixtures.field(destination,"_heading",40);
        assertWire(destination,"22443322110a000000140000001e000000000000002800000000000000");
        final var manageSell=(org.l2jmobius.gameserver.network.serverpackets.PrivateStoreManageListSell)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.PrivateStoreManageListSell.class);
        InterludeWireFixtures.field(manageSell,"_objId",123);InterludeWireFixtures.field(manageSell,"_playerAdena",456);
        InterludeWireFixtures.field(manageSell,"_itemList",java.util.List.of());InterludeWireFixtures.field(manageSell,"_sellList",java.util.List.of());
        assertWire(manageSell,"a07b00000000000000c8010000000000000000000000000000");
        final var manageBuy=(org.l2jmobius.gameserver.network.serverpackets.PrivateStoreManageListBuy)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.PrivateStoreManageListBuy.class);
        InterludeWireFixtures.field(manageBuy,"_objId",123);InterludeWireFixtures.field(manageBuy,"_playerAdena",456);
        InterludeWireFixtures.field(manageBuy,"_itemList",java.util.List.of());InterludeWireFixtures.field(manageBuy,"_buyList",java.util.List.of());
        assertWire(manageBuy,"bd7b000000c8010000000000000000000000000000");
        var shopItem=inventoryItem(100,57,false);
        InterludeWireFixtures.field(shopItem.getTemplate(),"_referencePrice",10);
        var shopRow=new org.l2jmobius.gameserver.network.holders.TradeItem(shopItem,3,7);
        InterludeWireFixtures.field(manageSell,"_itemList",java.util.List.of(shopRow));
        InterludeWireFixtures.field(manageSell,"_sellList",java.util.List.of(shopRow));
        assertWire(manageSell,"a07b00000000000000c801000000000000010000000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff011400000000000000010000000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff0107000000000000001400000000000000");

        assertWire(new org.l2jmobius.gameserver.network.serverpackets.StopRotation(1,2,3),"6101000000020000000300000000000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.StartRotation(1,2,3,4),"7a01000000020000000300000004000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.SendTradeRequest(7),"7007000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.TradeDone(1),"1c01000000");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.TradeOtherDone.class),"82");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.TradeOwnAdd(shopRow),"1a01000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff01");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.TradeOtherAdd(shopRow),"1b01000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff01");
        var tradeUpdate=(org.l2jmobius.gameserver.network.serverpackets.TradeUpdate)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.TradeUpdate.class);
        InterludeWireFixtures.field(tradeUpdate,"_items",java.util.List.of(shopItem));InterludeWireFixtures.field(tradeUpdate,"_tradeItems",java.util.List.of(shopRow));
        assertWire(tradeUpdate,"81010002000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff01");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExDuelAskStart("A",0),"fe4d004100000000000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExDuelReady(false),"fe4e0000000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExDuelStart(true),"fe4f0001000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExDuelEnd(true),"fe500001000000");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.ExAskJoinMPCC("A"),"fe1a004100000000000000");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.ExOpenMPCC.class),"fe1200");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.ExCloseMPCC.class),"fe1300");
        assertWire(new org.l2jmobius.gameserver.network.serverpackets.RecipeBookItemList(false,20),"dc010000001400000000000000");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(WireRecipeManage.class),"de0700000009000000010000000100000064000000010000000100000064000000000000000300000000000000");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(WireRecipeManageEmpty.class),"de0700000009000000000000000000000000000000");
        assertWire((ServerPacket)InterludeWireFixtures.allocate(WireRecipeSell.class),"df070000000a0000001400000009000000000000000100000064000000000000000300000000000000");
        assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110MapPackets.castleInfo(java.util.List.of()),"fe140000000000");
        assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110MapPackets.castleInfo(java.util.List.of(new org.l2jmobius.gameserver.network.protocol.classic110.P110MapPackets.CastleStatus(7,"A",10,123,true))),"fe14000100000007000000410000000a0000007b00000001");
        assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110MapPackets.emptyFortresses(),"fe150000000000");
        var positions=(org.l2jmobius.gameserver.network.serverpackets.PartyMemberPosition)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.network.serverpackets.PartyMemberPosition.class);
        InterludeWireFixtures.field(positions,"_locations",java.util.Map.of(7,new org.l2jmobius.gameserver.model.Location(1,2,3)));
        assertWire(positions,"ba0100000007000000010000000200000003000000");
		ServerConfig.MAX_CHARACTERS_NUMBER_PER_ACCOUNT = 7;
		assertWire(InterludeWireFixtures.characters(false), "09000000000700000000010200000000");
		assertWire(new CreatureSay(null, ChatType.GENERAL, "A", "Б"), "4a000000000000000041000000ffffffff11040000");
		final ItemList emptyInventory = (ItemList) InterludeWireFixtures.allocate(ItemList.class);
		InterludeWireFixtures.field(emptyInventory, "_items", java.util.Collections.emptyList());
		assertWire(emptyInventory, "11000000000000");
        assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.questInventory(emptyInventory),"fec70000000000");
        final ItemList mixedInventory=(ItemList)InterludeWireFixtures.allocate(ItemList.class);
        InterludeWireFixtures.field(mixedInventory,"_items",java.util.List.of(inventoryItem(100,57,false),inventoryItem(101,687,true)));
        InterludeWireFixtures.field(mixedInventory,"_showWindow",true);
        assertWire(mixedInventory,"11010001000064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff010000");
        assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.questInventory(mixedInventory),"fec70001000065000000af020000ff03000000000000000300000000000000000000000000fffffffff1d8ffff010000");

	}

    private static final class WireRecipeManage extends org.l2jmobius.gameserver.network.serverpackets.RecipeShopManageList {
        private WireRecipeManage(){super(null,false);}
        @Override public void writeImpl(GameClient c,WritableBuffer b){b.writeByte(0xde);for(int n:new int[]{7,9,1,1,100,1,1,100,0,3})b.writeInt(n);}
    }
    /** A Warsmith with an empty Dwarven book and no shop yet: the first open of the workshop window. */
    private static final class WireRecipeManageEmpty extends org.l2jmobius.gameserver.network.serverpackets.RecipeShopManageList {
        private WireRecipeManageEmpty(){super(null,true);}
        @Override public void writeImpl(GameClient c,WritableBuffer b){b.writeByte(0xde);for(int n:new int[]{7,9,0,0,0})b.writeInt(n);}
    }
    private static final class WireRecipeSell extends org.l2jmobius.gameserver.network.serverpackets.RecipeShopSellList {
        private WireRecipeSell(){super(null,null);}
        @Override public void writeImpl(GameClient c,WritableBuffer b){b.writeByte(0xdf);for(int n:new int[]{7,10,20,9,1,100,0,3})b.writeInt(n);}
    }
    /** Constructor is bypassed by the fixture allocator, so no world/database is started. */
    private static final class WireDoor extends org.l2jmobius.gameserver.model.actor.instance.Door {
        private WireDoor(){super(null);}
        @Override public int getId(){return 123;}
        @Override public int getObjectId(){return 456;}
        @Override public int getMeshIndex(){return 7;}
        @Override public boolean isTargetable(){return true;}
        @Override public boolean isOpen(){return false;}
        @Override public boolean isEnemy(){return true;}
        @Override public int getMaxHp(){return 1000;}
        @Override public double getCurrentHp(){return 300;}
        @Override public boolean isShowHp(){return true;}
        @Override public int getDamage(){return 4;}
    }

    static org.l2jmobius.gameserver.model.item.instance.Item inventoryItem(int objectId,int itemId,boolean quest) throws Exception {
        var template=(org.l2jmobius.gameserver.model.item.EtcItem)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.item.EtcItem.class);
        InterludeWireFixtures.field(template,"_displayId",itemId);InterludeWireFixtures.field(template,"_questItem",quest);
        InterludeWireFixtures.field(template,"_type2",quest?3:4);
        InterludeWireFixtures.field(template,"_bodyPart",org.l2jmobius.gameserver.model.item.enums.BodyPart.NONE);
        var item=(org.l2jmobius.gameserver.model.item.instance.Item)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.item.instance.Item.class);
        InterludeWireFixtures.field(item,"_objectId",objectId);InterludeWireFixtures.field(item,"_itemTemplate",template);
        InterludeWireFixtures.field(item,"_count",3);InterludeWireFixtures.field(item,"_mana",-1);
        return item;
    }

	static void assertWire(ServerPacket packet, String expected) throws Exception
	{
		assertWire(packet, expected, InterludeWireFixtures.client());
	}

	/** @return the P110 wire bytes of the packet as hex */
	static String wireHex(ServerPacket packet) throws Exception
	{
		return assertWire(packet, null, InterludeWireFixtures.client());
	}

	/** @param expected the wire bytes as hex, or null to only encode
	 * @return the wire bytes as hex */
	static String assertWire(ServerPacket packet, String expected, GameClient client) throws Exception
	{
		final InternalWritableBuffer buffer = InternalWritableBuffer.dynamicOf(client.getResourcePool(), packet.getClass());
		try
		{
			if (packet instanceof org.l2jmobius.gameserver.network.protocol.classic110.P110ServerPacket direct)
			{
				direct.writeImpl(client, buffer);
			}
			else
			{
			final Class<?> codec;
			try
			{
				codec = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets");
			}
			catch (ClassNotFoundException e)
			{
				throw new AssertionError("No P110 gameplay writer for " + packet.getClass().getSimpleName(), e);
			}
			final Method method = codec.getMethod("write", ServerPacket.class, GameClient.class, WritableBuffer.class);
			if (!Boolean.TRUE.equals(method.invoke(null, packet, client, buffer)))
			{
				throw new AssertionError("P110 writer declined " + packet.getClass().getSimpleName());
			}
			}
			buffer.mark();
			final ByteBuffer bytes = ByteBuffer.allocate(buffer.limit());
			for (ByteBuffer part : buffer.toByteBuffers())
			{
				bytes.put(part.duplicate());
			}
			final String actual = HexFormat.of().formatHex(bytes.array());
			if ((expected != null) && !expected.equals(actual))
			{
				throw new AssertionError(packet.getClass().getSimpleName() + " expected " + expected + " but got " + actual);
			}
			return actual;
		}
		catch (InvocationTargetException e)
		{
			throw new AssertionError("P110 writer rejected " + packet.getClass().getSimpleName(), e.getCause());
		}
		finally
		{
			buffer.releaseResources();
		}
	}
}
