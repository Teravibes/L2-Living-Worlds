package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import org.l2jmobius.gameserver.model.item.WarehouseItem;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.options.Augmentation;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Actual native Item snapshots and routed packet bytes. No SQL, sockets or client relog. */
public final class P110AugmentationItemTest
{
    private static int checks;
    private static void require(boolean value, String message)
    {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static Item weapon(int packed, boolean equipped) throws Exception
    {
        Item item = P110GameplayWireTest.inventoryItem(100, 7575, false);
        InterludeWireFixtures.field(item.getTemplate(), "_type2", 0);
        InterludeWireFixtures.field(item.getTemplate(), "_bodyPart", BodyPart.R_HAND);
        InterludeWireFixtures.field(item, "_loc", equipped ? ItemLocation.PAPERDOLL : ItemLocation.INVENTORY);
        if (packed != 0)
        {
            // Supply a persisted effect ID without booting the unrelated skill/database singletons.
            Augmentation augmentation = (Augmentation) InterludeWireFixtures.allocate(Augmentation.class);
            InterludeWireFixtures.field(augmentation, "_effectsId", packed);
            item.setAugmentationUnsaved(augmentation);
        }
        return item;
    }

    private static ItemList list(Item item) throws Exception
    {
        ItemList packet = (ItemList) InterludeWireFixtures.allocate(ItemList.class);
        InterludeWireFixtures.field(packet, "_items", List.of(item));
        return packet;
    }

    private static byte[] send(ServerPacket packet, ProtocolProfile profile) throws Exception
    {
        var client = InterludeWireFixtures.client();
        client.selectProtocolProfile(profile);
        byte[] frame = InterludeWireFixtures.wire(packet, client, false);
        require(!client.closed, "Packet disconnected recipient");
        return frame;
    }

    private static void options(byte[] frame, int row, int first, int second, boolean equipped)
    {
        ByteBuffer b = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        require((b.get(row) & 255) == 1, "Missing augmentation option mask at " + row + ": " + java.util.HexFormat.of().formatHex(frame));
        require(b.getInt(row + 1) == 100 && b.getInt(row + 5) == 7575, "Item identity changed");
        require(b.getShort(row + 20) == (equipped ? 1 : 0), "Equipment snapshot changed");
        require(b.get(row + 9) == (equipped ? (byte) 255 : 0), "Equipped inventory location changed");
        require(b.getInt(row + 41) == first && b.getInt(row + 45) == second, "Wrong Classic option IDs/order");
    }

    public static void main(String[] args) throws Exception
    {
        // Installed Classic DAT decoded with the optiondata_client schema: these are existing
        // legacy options, not the donor's newer 40000+ generation pool. Evidence is external.
        // 1=P.Def15.45; 91=Accuracy0.78+Critical8.42; 14561=activeBigHead; 16341=STR+1.
        for (int[] pair : new int[][] {{1, 91}, {6, 14561}, {3641, 16341}, {16380, 16344}})
        {
            int packed = pair[0] | (pair[1] << 16);
            for (boolean equipped : new boolean[] {false, true})
            {
                Item item = weapon(packed, equipped);
                byte[] inventory = send(list(item), ProtocolProfile.CLASSIC_110);
                options(inventory, 7, pair[0], pair[1], equipped);
                require(inventory.length == 58, "Augmented ItemList boundary changed");
                require(inventory[56] == 0 && inventory[57] == 0, "Inventory block boundary changed");

                InventoryUpdate update = new InventoryUpdate();
                update.addModifiedItem(item);
                // The queued native ItemInfo owns the ID even if the live Item changes before send.
                item.setAugmentationUnsaved(null);
                byte[] changed = send(update, ProtocolProfile.CLASSIC_110);
                options(changed, 7, pair[0], pair[1], equipped);
                require(changed.length == 56 && update.getItemEntries().isEmpty(), "Update boundary/drain changed");
                require(ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN).getShort(5) == 2, "Update action changed");

                // Offline restored-state fixture reconstructs exactly the stored augmentation integer.
                Item restored = weapon(packed, equipped);
                require(Arrays.equals(inventory, send(list(restored), ProtocolProfile.CLASSIC_110)), "Restored item snapshot differs");
                byte[] nativeFrame = send(list(restored), ProtocolProfile.INTERLUDE_746);
                require(nativeFrame.length == 43, "Native item frame grew");
                require(ByteBuffer.wrap(nativeFrame).order(ByteOrder.LITTLE_ENDIAN).getInt(35) == packed, "Native packed augmentation changed");
            }
        }

        Item item = weapon(1 | (91 << 16), false);
        WarehouseItem snapshot = new WarehouseItem(item);
        item.setAugmentationUnsaved(null);
        var warehouse = (SortedWareHouseWithdrawalList) InterludeWireFixtures.allocate(SortedWareHouseWithdrawalList.class);
        InterludeWireFixtures.field(warehouse, "_whType", 1);
        InterludeWireFixtures.field(warehouse, "_playerAdena", 456);
        InterludeWireFixtures.field(warehouse, "_objects", List.of(snapshot));
        options(send(warehouse, ProtocolProfile.CLASSIC_110), 21, 1, 91, false);

        Item available = weapon(1 | (91 << 16), false);
        var withdrawal = (WareHouseWithdrawalList) InterludeWireFixtures.allocate(WareHouseWithdrawalList.class);
        InterludeWireFixtures.field(withdrawal, "_whType", 1);
        InterludeWireFixtures.field(withdrawal, "_playerAdena", 456);
        InterludeWireFixtures.field(withdrawal, "_items", List.of(available));
        options(send(withdrawal, ProtocolProfile.CLASSIC_110), 21, 1, 91, false);
        var sell = (SellList) InterludeWireFixtures.allocate(SellList.class);
        InterludeWireFixtures.field(sell, "_items", List.of(available));
        options(send(sell, ProtocolProfile.CLASSIC_110), 15, 1, 91, false);
        // Unaugmented rows retain the established 41-byte representation exactly.
        byte[] plain = send(list(weapon(0, false)), ProtocolProfile.CLASSIC_110);
        require(plain.length == 50 && plain[7] == 0, "Unaugmented row changed");
        require(java.util.HexFormat.of().formatHex(plain).equals("320011000001000064000000971d00000003000000000000000000000080000000000000000000fffffffff1d8ffff010000"), "Unaugmented byte baseline changed");
        P110GameplayWireTest.main(new String[0]);
        P110WarehouseTest.main(new String[0]);
        System.out.println("PASS " + checks + " augmentation item checks; baseline shop/trade/warehouse frames retained");
    }
}
