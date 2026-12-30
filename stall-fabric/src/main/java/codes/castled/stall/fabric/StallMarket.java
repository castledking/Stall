package codes.castled.stall.fabric;

import codes.castled.stall.menu.Management;
import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.menu.MenuRenderer;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.trade.StackRules;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * What Stall offers other mods. Server thread only. Resolve the live shop again before changing it, also
 * when a click is handled later.
 */
public interface StallMarket
{
    void registerRenderer(String name, MenuRenderer<ServerPlayer, ItemStack> renderer);

    void register(MarketExtension<ServerPlayer, ItemStack> extension);

    /** Buys an offer as if its buy button had been clicked in a menu drawn from {@code expectedRevision}. */
    void buy(ServerPlayer player, Shop<ItemStack> shop, int expectedRevision, UUID offerId);

    void manage(ServerPlayer player, Shop<ItemStack> shop, String action);

    List<Management.Control> controls(ServerPlayer player, Shop<ItemStack> shop);

    Optional<BlockEntity> anchorEntity(Level level, Shop<ItemStack> shop);

    /** The shop {@code player} is looking at. */
    Optional<Shop<ItemStack>> target(ServerPlayer player);

    Collection<Shop<ItemStack>> shops();

    /** Every shop within {@code range} blocks of a block on each axis. */
    List<Shop<ItemStack>> nearby(ShopLocation block, int range);

    /** Whether the shop still exists. */
    boolean isCurrent(Shop<ItemStack> shop);

    boolean isActive(Level level, Shop<ItemStack> shop);

    boolean mayManage(ServerPlayer player, Shop<ItemStack> shop);

    boolean mayBuy(ServerPlayer player, Shop<ItemStack> shop);

    /** How many times an offer can be sold from the shop's current stock; 0 while it isn't loaded. */
    int timesInStock(Level level, Shop<ItemStack> shop, Offer<ItemStack> offer);

    /** Saves a shop after a change and redraws every menu open on it. */
    void edited(Shop<ItemStack> shop);

    void openOwnerMenu(ServerPlayer player, Shop<ItemStack> shop);

    /** Opens the owner's offers, where items and prices are set. */
    void openOffers(ServerPlayer player, Shop<ItemStack> shop);

    /** Shows a panel the way this server shows its menus: as a chest or as a projected screen. */
    void show(ServerPlayer player, Panel<ItemStack> panel);

    /**
     * Asks for one line of text with the sign editor.
     *
     * @param lines four {@code §}-coded lines, the first of which is where the player types
     * @param answer gets what they typed, empty if nothing
     */
    void ask(ServerPlayer player, List<String> lines, Consumer<String> answer);

    /** Sends a {@code §}-coded chat message, or nothing if it is empty. */
    void tell(ServerPlayer player, String message);

    /** An item's name or lore line from {@code \u00a7}-coded text. */
    Component itemText(String text);

    /** How Stall compares and copies item stacks. */
    StackRules<ItemStack> stackRules();
}
