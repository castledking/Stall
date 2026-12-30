package codes.castled.stall.paper;

import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.trade.StackRules;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Access to the live registry for a payment addon. Only call on the owning server thread. */
public final class PaperMarket {
    private final PaperShops shops;
    PaperMarket(PaperShops shops) { this.shops = shops; }

    public boolean regionized() { return FoliaSupport.PRESENT; }
    public Path worldDirectory() { return PaperShops.levelDirectory(); }
    public StackRules<ItemStack> rules() { return PaperStackRules.INSTANCE; }
    public ItemCodec<ItemStack> codec() { return new PaperItemCodec(); }
    public String describe(ItemStack item) { return BukkitItems.name(item); }
    public Collection<Shop<ItemStack>> shops() { return shops.registry().all(); }
    public boolean current(Shop<ItemStack> shop) { return shops.registry().isCurrent(shop); }
    public List<Shop<ItemStack>> nearby(ShopLocation block, int radius) {
        return shops.registry().nearby(block.world(), block.x(), block.y(), block.z(), radius);
    }
    public Optional<Shop<ItemStack>> at(Block block) {
        return shops.shopAt(block).or(() -> shops.shopAtSign(block));
    }
    public Optional<Block> anchor(Shop<ItemStack> shop) {
        return current(shop) && shops.isActive(shop) ? shops.block(shop) : Optional.empty();
    }
    public int timesInStock(Shop<ItemStack> shop, Offer<ItemStack> offer) {
        return shops.stock(shop).map(stock -> shops.planner().timesInStock(offer, stock.slots())).orElse(0);
    }
    public boolean mayManage(Player player, Shop<ItemStack> shop) { return shops.mayManage(player, shop); }
    public void edited(Shop<ItemStack> shop) { shops.edited(shop); }
    public void openOffers(Player player, Shop<ItemStack> shop) { shops.openOffers(player, shop); }
    public void register(MarketExtension<Player, ItemStack> extension) {
        if (regionized() || extension.type().equals("trade") || shops.extensions.putIfAbsent(extension.type(), extension) != null)
            throw new IllegalStateException("Unsupported server or duplicate shop type");
    }
    public void unregister(MarketExtension<Player, ItemStack> extension) {
        if (shops.extensions.remove(extension.type(), extension)) shops.closeAll();
    }
}
