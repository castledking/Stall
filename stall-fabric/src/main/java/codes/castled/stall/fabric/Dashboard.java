package codes.castled.stall.fabric;

import codes.castled.stall.menu.Management;
import codes.castled.stall.shop.Shop;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

final class Dashboard extends StallMenu {
    private List<Management.Control> controls;
    private final boolean stock;
    Dashboard(int id, ServerPlayer viewer, Shop<ItemStack> shop, FabricShops shops, boolean stock) {
        super(id, viewer, shop, 5, ItemStack.EMPTY, shops);
        this.stock = stock;
        render();
    }

    @Override int wantedRows() { return 5; }

    @Override void render() {
        beginRender();
        controls = shops.controls(viewer, shop);
        var frame = codes.castled.stall.menu.Showcase.frame(shop,viewer.level().getServer().getTickCount(),shops.presentation.cycle());
        if (!stock && frame!=null) {
            display.setItem(22,frame.item().copyWithCount(1));
        }
        if (stock) {
            var slots = shops.stock(viewer.level(),shop).map(FabricShops::stockSlots).orElse(null);
            controls = new java.util.ArrayList<>(List.of(
                    new Management.Control(36,"dashboard","arrow","Back","Manage the shop"),
                    new Management.Control(40,"restock","barrel","Restock","Close and right-click the container")));
            int index = 0;
            for (var offer : shop.offers().stream().limit(6).toList()) {
                int slot = 9 + 9*(index/2) + 5*(index%2);
                int sets = slots == null ? 0 : shops.planner().timesInStock(offer,slots);
                int offset = 0;
                for (var reward : offer.rewards().items()) {
                    display.setItem(slot + offset++, MenuItems.offerItem(shops.lang(),reward,false));
                }
                var c = new Management.Control(slot+3,"offers",sets==0?"red_dye":"lime_dye",
                        "Offer "+(++index)+" • "+sets+" sets","Open offer editor");
                controls.add(c);
            }
        }
        for (var c : controls) display.setItem(c.slot(), MenuItems.named(
                BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(c.icon())),
                FabricText.itemLine("§b§l" + c.title()), FabricText.itemLines(List.of("§7" + c.hint()))));
    }

    @Override public void clicked(int slot, int button, ContainerInput input, Player player) {
        if (input == ContainerInput.SWAP && button == Inventory.SLOT_OFFHAND) resyncOffhand();
        if (input != ContainerInput.PICKUP || viewer != player) return;
        for (var c : controls) if (c.slot() == slot) {
            shops.dashboardClick(this, c.action(), revision());
            return;
        }
    }
}
