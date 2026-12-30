package codes.castled.stall.fabric;

import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.menu.Screen;
import codes.castled.stall.menu.Showcase;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** A shop as a projected screen: its offers for a buyer, the management buttons for its owner. */
final class ShopScreen extends ProjectedScreen
{
    private static final int CONFIRM_TICKS = 80;

    private final Shop<ItemStack> shop;
    private final boolean owner;
    private UUID confirm;
    private int confirmUntil;

    ShopScreen(FabricShops shops, ServerPlayer player, Shop<ItemStack> shop, boolean owner)
    {
        super(shops, player, player.getEyePosition().distanceTo(new Vec3(shop.location().x() + .5,
                shop.location().y() + .5, shop.location().z() + .5)) * .55);
        this.shop = shop;
        this.owner = owner;
    }

    @Override
    boolean permitted()
    {
        return owner ? shops.mayManage(player, shop) : shops.mayBuy(player, shop);
    }

    @Override
    int version()
    {
        return shop.revision();
    }

    @Override
    void draw()
    {
        if (now() >= confirmUntil || confirm != null && shop.offer(confirm).isEmpty()) confirm = null;
        if (owner) tiles();
        else offers();
        footer(List.of("inventory", "close"), List.of("Open as chest", "Close"));
    }

    private void tiles()
    {
        String hint = "&bAim and right-click";
        int index = 0;
        for (var control : shops.controls(player, shop))
        {
            if (index == 9) break;
            var tile = Screen.tile(control.action(), index++);
            boolean hot = button(tile);
            ItemStack icon = MenuItems.vanilla(control.icon());
            if (control.action().equals("glass"))
            {
                var frame = Showcase.frame(shop, now(), shops.presentation.cycle());
                if (frame != null) icon = frame.item().copyWithCount(1);
            }
            item("icon" + control.action(), tile.x(), tile.y() + 6, icon, hot ? 21 : 18);
            label("action" + control.action(), tile.x(), tile.y() - 11, (hot ? "&b" : "&f") + control.title(), .95);
            if (hot) hint = "&f" + control.hint();
        }
        title(shop.title(), hint);
    }

    private void offers()
    {
        var stock = shops.stock(player.level(), shop).map(FabricShops::stockSlots).orElse(null);
        MarketExtension<ServerPlayer, ItemStack> money = shops.extension(shop).orElse(null);
        List<Offer<ItemStack>> offers = shops.selling(shop);
        String subtitle = "&bAim and right-click to buy";
        if (offers.isEmpty()) label("empty", 0, 0, "&7Nothing for sale yet", 1.3);
        int row = 0;
        for (var offer : offers)
        {
            String key = offer.id().toString();
            var button = Screen.offer(key, row++, offers.size());
            boolean large = Screen.large(offers.size());
            double y = button.y(), text = large ? 1.25 : 1, icon = large ? 24 : 15;
            boolean hot = button(button);
            int left = stock == null ? 0 : shops.planner().timesInStock(offer, stock);
            var rewards = offer.rewards().items();
            item("reward" + key, -134, y, rewards.getFirst().item(), hot ? icon + 3 : icon);
            if (money != null)
            {
                label("get" + key, -60, y, "&f" + describe(rewards, large ? 18 : 23), text);
                label("pay" + key, 36, y, "&6" + money.price(offer).orElse(""), text);
                label("buy" + key, 122, y, left == 0 ? "&7Sold out" : hot ? "&a&lAdd" : "&aAdd", text);
                if (hot) subtitle = money.closed(shop).map(reason -> "&e" + reason).orElse("&f" + describe(rewards, 52));
            }
            else
            {
                var costs = offer.costs().items();
                label("get" + key, -78, y, "&f" + describe(rewards, large ? 14 : 17), text);
                item("cost" + key, -20, y, costs.getFirst().item(), icon);
                label("pay" + key, 30, y, "&6" + describe(costs, large ? 12 : 14), text);
                boolean confirming = offer.id().equals(confirm);
                label("buy" + key, 128, y, left == 0 ? "&7Out" : confirming ? "&a&lSure?" : "&aBuy", text);
                if (hot)
                {
                    subtitle = confirming ? "&aClick again to trade" : stock == null ? "&eUnavailable"
                            : "&f" + shops.planner().status(offer, FabricShops.buyerSlots(player), stock).label();
                }
            }
            label("stock" + key, 82, y, (left > 0 ? "&7" : "&c") + left + " left", text * .85);
        }
        title(shop.title(), subtitle);
    }

    @Override
    boolean press(String id)
    {
        if (id.equals("close")) return false;
        if (id.equals("inventory"))
        {
            shops.inventory(player, shop, owner);
            return false;
        }
        if (owner)
        {
            shops.manage(player, shop, id);
            return List.of("status", "glass", "speed").contains(id);
        }
        UUID offer = UUID.fromString(id);
        // Something in a cart can be taken out again, so only a trade, which is final, asks twice.
        if (!shop.trades())
        {
            shops.buy(player, shop, shop.revision(), offer);
        }
        else if (offer.equals(confirm) && now() < confirmUntil)
        {
            confirm = null;
            shops.buy(player, shop, shop.revision(), offer);
        }
        else
        {
            confirm = offer;
            confirmUntil = now() + CONFIRM_TICKS;
        }
        return true;
    }
}
