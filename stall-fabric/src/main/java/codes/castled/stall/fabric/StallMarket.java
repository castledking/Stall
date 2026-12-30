package codes.castled.stall.fabric;

import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.shop.Shop;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import java.util.Optional;

/** Server-thread API. Resolve the live shop again before mutating it, including on deferred clicks. */
public interface StallMarket {
    void registerRenderer(String name, codes.castled.stall.menu.MenuRenderer<ServerPlayer,ItemStack> renderer);
    void buy(ServerPlayer player, Shop<ItemStack> shop, int expectedRevision, java.util.UUID offerId);
    void manage(ServerPlayer player, Shop<ItemStack> shop, String action);
    java.util.List<codes.castled.stall.menu.Management.Control> controls(ServerPlayer player, Shop<ItemStack> shop);
    void register(MarketExtension<ServerPlayer,ItemStack> extension);
    Optional<BlockEntity> anchorEntity(Level level, Shop<ItemStack> shop);
    Optional<Shop<ItemStack>> target(ServerPlayer player);
    java.util.Collection<Shop<ItemStack>> shops();
    boolean isActive(Level level, Shop<ItemStack> shop);
    boolean mayManage(ServerPlayer player, Shop<ItemStack> shop);
    boolean mayBuy(ServerPlayer player, Shop<ItemStack> shop);
    void edited(Shop<ItemStack> shop);
    void openOwnerMenu(ServerPlayer player, Shop<ItemStack> shop);
}
