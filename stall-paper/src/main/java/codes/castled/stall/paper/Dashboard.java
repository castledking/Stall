package codes.castled.stall.paper;

import codes.castled.stall.menu.Management;
import codes.castled.stall.shop.Shop;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.event.inventory.InventoryClickEvent;

final class Dashboard extends StallMenu {
    private List<Management.Control> controls;
    private final boolean stock;
    Dashboard(PaperShops shops, Player viewer, Shop<ItemStack> shop) { this(shops,viewer,shop,false); }
    Dashboard(PaperShops shops, Player viewer, Shop<ItemStack> shop, boolean stock) {
        super(shops, viewer, shop, 5, (stock?"Stock • ":"Manage • ") + shop.title());
        this.stock = stock;
        render();
    }

    @Override int wantedRows() { return 5; }

    @Override void render() {
        beginRender();
        controls = shops.controls(viewer, shop);
        var frame = codes.castled.stall.menu.Showcase.frame(shop,shops.currentTick(),shops.presentation.cycle());
        if (!stock && frame!=null) {
            ItemStack icon=frame.item().clone();
            icon.setAmount(1);
            inventory.setItem(22,icon);
        }
        if (stock) {
            var slots = shops.stock(shop).map(PaperStock::slots).orElse(null);
            controls = new java.util.ArrayList<>(List.of(
                    new Management.Control(36,"dashboard","arrow","Back","Manage the shop"),
                    new Management.Control(40,"restock","barrel","Restock","Close and right-click the container")));
            int index = 0;
            for (var offer : shop.offers().stream().limit(6).toList()) {
                int slot = 9 + 9*(index/2) + 5*(index%2);
                int sets = slots == null ? 0 : shops.planner().timesInStock(offer,slots);
                int offset = 0;
                for (var reward : offer.rewards().items()) {
                    inventory.setItem(slot + offset++, MenuItems.offerItem(shops.lang(),reward,false));
                }
                var c = new Management.Control(slot+3,"offers",sets==0?"red_dye":"lime_dye",
                        "Offer "+(++index)+" • "+sets+" sets","Open offer editor");
                controls.add(c);
            }
        }
        for (var c : controls) inventory.setItem(c.slot(), MenuItems.named(Material.valueOf(c.icon().toUpperCase(java.util.Locale.ROOT)),
                BukkitItems.itemLine("&b&l" + c.title()), BukkitItems.itemLines(List.of("&7" + c.hint()))));
    }

    @Override void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!event.isLeftClick() && !event.isRightClick()) return;
        int slot = event.getRawSlot();
        for (var c : controls) if (c.slot() == slot) {
            shops.dashboardClick(this, c.action(), revision());
            return;
        }
    }
}
