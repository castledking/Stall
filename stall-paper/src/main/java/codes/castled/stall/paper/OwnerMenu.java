package codes.castled.stall.paper;

import codes.castled.stall.config.StallLang;
import codes.castled.stall.menu.MenuClick;
import codes.castled.stall.menu.RemoveConfirmation;
import codes.castled.stall.menu.ShopMenuLayout;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.offer.OfferItem;
import codes.castled.stall.offer.OfferSlots;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.trade.SlotInventory;
import codes.castled.stall.trade.TradePlanner;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * The owner menu: every offer in its own row, plus an empty row to start a new one, so the menu grows
 * as the owner fills it up. The first slot of each offer's row is its remove button: the drop key arms
 * it and a second press removes the offer.
 *
 * <p>The item slots follow {@link codes.castled.stall.menu.OfferEditor}: clicking with an item puts a
 * copy in and the cursor keeps the item. The owner's own inventory below works as usual, so items can
 * be picked up to put them in an offer.
 */
final class OwnerMenu extends StallMenu
{
    private final RemoveConfirmation removal = new RemoveConfirmation();

    OwnerMenu(PaperShops shops, Player viewer, Shop<ItemStack> shop)
    {
        super(shops, viewer, shop, ShopMenuLayout.ownerRows(shop.offers().size(), shops.maxOffers(shop.owner(), viewer)),
                shops.lang().text("menu.titles.owner", "owner", shop.ownerName()));
        render();
    }

    @Override
    int wantedRows()
    {
        return ShopMenuLayout.ownerRows(shop.offers().size(), shops.maxOffers(shop.owner(), viewer));
    }

    @Override
    void handleClick(InventoryClickEvent event)
    {
        if (!shops.stillValid(this))
        {
            event.setCancelled(true);
            return;
        }
        if (isMenuSlot(event.getRawSlot()))
        {
            event.setCancelled(true);
            clickedMenu(event.getRawSlot(), menuClick(event.getClick()), event.getCursor());
            return;
        }
        // Clicks in the owner's own inventory work as usual, except the two that reach into the menu.
        switch (event.getAction())
        {
            case MOVE_TO_OTHER_INVENTORY, COLLECT_TO_CURSOR -> event.setCancelled(true);
            default ->
            {
            }
        }
    }

    private void clickedMenu(int slot, MenuClick click, ItemStack cursor)
    {
        // Someone else changed the offers since this menu was drawn: show the change before acting on it.
        if (revision() != shop.revision())
        {
            render();
            return;
        }
        ShopMenuLayout.SlotRole role = ShopMenuLayout.roleOf(slot, rows());
        switch (role.role())
        {
            case REMOVE -> clickedRemove(role.row(), click);
            case BUY ->
            {
                removal.reset();
                if (!shop.trades() && (click == MenuClick.LEFT || click == MenuClick.RIGHT) && role.row() < shop.offers().size())
                {
                    shops.editPrice(this, shop.offers().get(role.row()).id());
                }
            }
            case COST, REWARD ->
            {
                removal.reset();
                boolean cost = role.role() == ShopMenuLayout.Role.COST;
                if (cost && !shop.trades()) return;
                if (shops.editor().click(shop, role.row(), cost, role.index(), click, cursor,
                        shops.maxOffers(shop.owner(), viewer)))
                {
                    shops.edited(shop);
                }
                else
                {
                    render();
                }
            }
            default ->
            {
                removal.reset();
                render();
            }
        }
    }

    private void clickedRemove(int row, MenuClick click)
    {
        if (click != MenuClick.DROP || row >= shop.offers().size())
        {
            removal.reset();
            render();
            return;
        }
        if (removal.press(shop.offers().get(row).id(), shops.currentTick(),
                shops.config().offerRemoveCooldownTicks()))
        {
            shop.removeOffer(row);
            shops.edited(shop);
        }
        else
        {
            render();
        }
    }

    @Override
    void render()
    {
        beginRender();
        StallLang lang = shops.lang();
        codes.castled.stall.config.StallConfig config = shops.config();
        TradePlanner<ItemStack> planner = shops.planner();
        SlotInventory<ItemStack> stock = shops.stock(shop).map(PaperStock::slots).orElse(null);
        var money = shops.extension(shop).orElse(null);
        long tick = shops.currentTick();

        List<Offer<ItemStack>> offers = shop.offers();
        for (int row = 0; row < rows(); row++)
        {
            if (row < offers.size())
            {
                Offer<ItemStack> offer = offers.get(row);
                inventory.setItem(ShopMenuLayout.removeSlot(row),
                        MenuItems.removeButton(shops.config(), lang, removal.isArmed(offer.id(), tick)));
                if (money == null) drawItems(config, lang, row, offer.costs(), true);
                drawItems(config, lang, row, offer.rewards(), false);
                String price = money == null ? null : money.price(offer).orElse(null);
                boolean complete = money == null ? offer.isComplete() : price != null && !offer.rewards().isEmpty();
                int inStock = stock == null || !complete ? 0 : planner.timesInStock(offer, stock);
                inventory.setItem(ShopMenuLayout.statusSlot(row), money != null && !complete
                        ? MenuItems.moneyIncomplete(shops.config(), lang)
                        : MenuItems.ownerStatus(shops.config(), lang, complete, inStock,
                                stock == null ? List.of() : planner.missingStock(offer, stock)));
                if (money != null) inventory.setItem(ShopMenuLayout.buySlot(row), MenuItems.priceButton(shops.config(), lang, price));
            }
            else if (row == offers.size() && offers.size() < shops.maxOffers(shop.owner(), viewer))
            {
                if (money == null) drawItems(config, lang, row, OfferSlots.empty(true), true);
                drawItems(config, lang, row, OfferSlots.empty(false), false);
                inventory.setItem(ShopMenuLayout.statusSlot(row), MenuItems.newOffer(shops.config(), lang, money != null));
            }
        }
    }

    private void drawItems(codes.castled.stall.config.StallConfig config, StallLang lang, int row, OfferSlots<ItemStack> side, boolean cost)
    {
        for (int i = 0; i < side.size(); i++)
        {
            OfferItem<ItemStack> item = side.get(i);
            inventory.setItem(ShopMenuLayout.itemSlot(row, cost, i),
                    item == null ? MenuItems.emptyOfferSlot(config, lang, cost) : MenuItems.editableOfferItem(lang, item, cost));
        }
    }
}
