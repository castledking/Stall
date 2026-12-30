package codes.castled.stall.fabric;

import codes.castled.stall.shop.Shop;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

public final class StallFabric implements ModInitializer
{
    public static final String MOD_ID = "stall";
    private static final Logger LOGGER = LoggerFactory.getLogger("Stall");

    /**
     * Runs before the default phase, where protection mods such as GriefPrevention3D listen, so buyers
     * can use shops inside claims they are not trusted in. A buyer menu grants no access to the container
     * itself; only the owner opens that, and their click passes through to protection as usual.
     */
    private static final Identifier SHOP_ACCESS_PHASE = Identifier.fromNamespaceAndPath(MOD_ID, "shop_access");

    /**
     * Runs after the default phase, so a protection mod that refuses the click stops it before a token
     * can turn a container into a shop: a shop can only go where its owner could open the container anyway.
     * A large barrel's 54-slot view opens here too, for the same reason.
     */
    private static final Identifier CREATE_PHASE = Identifier.fromNamespaceAndPath(MOD_ID, "create");

    public static boolean screenTarget(ServerPlayer p, int id) { return shops.displays.target(p, id); }
    public static boolean useScreen(ServerPlayer p) { return shops.displays.interact(p); }
    public static void blockPlaced(ServerPlayer player, BlockPos pos, ItemStack stack) {
        shops.placed(player, pos, stack);
    }
    public static StallMarket market() { return shops; }

    /** Whether {@code text} answers a sign Stall opened for {@code player}, which then must not reach the world. */
    public static boolean signAnswered(ServerPlayer player,
            net.minecraft.network.protocol.game.ServerboundSignUpdatePacket packet, String text)
    {
        return shops.answered(player, packet, text);
    }

    private static final FabricShops shops = new FabricShops(LOGGER);

    private static FabricShops signShops;

    public static void signEdited(net.minecraft.world.entity.player.Player player,
            net.minecraft.world.level.block.entity.SignBlockEntity sign)
    {
        if (signShops != null && player instanceof ServerPlayer serverPlayer) signShops.beginSign(serverPlayer, sign);
    }

    @Override
    public void onInitialize()
    {
        // Command registration precedes SERVER_STARTED, so aliases must already be loaded.
        shops.reloadConfig();
        signShops = shops;
        ShopMarkers.register();
        ShopProtection.install(shops);
        ServerLifecycleEvents.SERVER_STARTED.register(shops::startStorage);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> shops.stopStorage());
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> shops.chunkLoaded(level, chunk.getPos().x(), chunk.getPos().z()));
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> shops.chunkUnloaded(level, chunk.getPos().x(), chunk.getPos().z()));

        UseBlockCallback.EVENT.addPhaseOrdering(SHOP_ACCESS_PHASE, Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, CREATE_PHASE);
        UseBlockCallback.EVENT.register(SHOP_ACCESS_PHASE, (player, level, hand, hit) ->
        {
            if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator())
            {
                return InteractionResult.PASS;
            }
            if (hand == InteractionHand.MAIN_HAND && useScreen(serverPlayer)) return InteractionResult.SUCCESS;
            if (hand == InteractionHand.MAIN_HAND && shops.useShopSign(serverPlayer, (ServerLevel) level, hit.getBlockPos()))
            {
                return InteractionResult.SUCCESS;
            }
            if (hand == InteractionHand.MAIN_HAND && !shops.extensions().isEmpty())
            {
                var block = FabricShops.locate(level, hit.getBlockPos());
                for (var extension : shops.extensions())
                {
                    if (extension.useBlock(serverPlayer, block, player.isSecondaryUseActive())) return InteractionResult.SUCCESS;
                }
            }
            Optional<Shop<ItemStack>> shop = shops.shopAt(level, hit.getBlockPos());
            shop.ifPresent(found -> shops.reconcile(level, found));
            if (shop.isEmpty() || !shops.registry().isCurrent(shop.get())
                    || !FabricContainers.isSupported(level.getBlockState(hit.getBlockPos())))
            {
                return InteractionResult.PASS;
            }
            if (shops.locked(shop.get())) {
                FabricText.send(serverPlayer, shops.lang().chat("shops.locked"));
                return InteractionResult.FAIL;
            }
            boolean previewing = shops.isPreviewing(player.getUUID());
            boolean owner = shop.get().isOwner(player.getUUID()) && !previewing;
            boolean manager = owner || (!previewing && StallPermissions.has(serverPlayer, StallPermissions.ADMIN));
            boolean emptyHanded = player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
            boolean sneaking = player.isSecondaryUseActive();
            // The marker is on the half at the shop's location, which for a double chest may not be this one.
            if (!shops.isActive(level, shop.get()))
            {
                // A paused shop stays shut to buyers, which keeps its stock safe. Its owner's clicks go on to
                // protection and vanilla; a sneak-click reactivates it in the create phase below.
                if (manager)
                {
                    return InteractionResult.PASS;
                }
                FabricText.send(serverPlayer, shops.lang().chat("shops.paused"));
                return InteractionResult.SUCCESS;
            }
            if (manager && sneaking && emptyHanded)
            {
                shops.openOwnerMenu(serverPlayer, shop.get());
                return InteractionResult.SUCCESS;
            }
            // The owner's other clicks open the container to restock it, through protection as usual; a large
            // barrel's 54-slot view opens in the create phase, once protection has allowed the click.
            if (owner)
            {
                return InteractionResult.PASS;
            }
            // Sneaking with an item in hand places it against the container instead of opening it, so let
            // that through. Sneaking empty-handed still opens containers in vanilla, so it gets the menu.
            if (sneaking && !emptyHanded)
            {
                return InteractionResult.PASS;
            }
            // Either way the container stays shut: a buyer never reaches the stock itself.
            if (StallPermissions.has(serverPlayer, StallPermissions.USE))
            {
                shops.openBuyerMenu(serverPlayer, shop.get());
            }
            else
            {
                FabricText.send(serverPlayer, shops.lang().chat("shops.no-use-permission"));
            }
            return InteractionResult.SUCCESS;
        });

        UseBlockCallback.EVENT.register(CREATE_PHASE, (player, level, hand, hit) ->
        {
            if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator()
                    || hand != InteractionHand.MAIN_HAND)
            {
                return InteractionResult.PASS;
            }
            BlockState state = level.getBlockState(hit.getBlockPos());
            for (var extension : shops.extensions())
            {
                if (extension.claimBlock(serverPlayer, FabricShops.locate(level, hit.getBlockPos()), player.isSecondaryUseActive()))
                {
                    return InteractionResult.SUCCESS;
                }
            }
            if (!FabricContainers.isSupported(state))
            {
                if (FabricTokens.isToken(player.getItemInHand(hand)))
                {
                    shops.tokenHint(serverPlayer);
                }
                return InteractionResult.PASS;
            }
            Optional<Shop<ItemStack>> existing = shops.shopAt(level, hit.getBlockPos());
            if (existing.isPresent())
            {
                Shop<ItemStack> shop = existing.get();
                if (shops.locked(shop)) return InteractionResult.FAIL;
                boolean previewing = shops.isPreviewing(player.getUUID());
                boolean owner = shop.isOwner(player.getUUID()) && !previewing;
                boolean manager = owner || (!previewing && StallPermissions.has(serverPlayer, StallPermissions.ADMIN));
                boolean emptyHanded = player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
                boolean active = shops.isActive(level, shop);
                // Reactivating a paused shop: protection has allowed this click, so the owner can open the container.
                if (manager && player.isSecondaryUseActive() && emptyHanded && !active)
                {
                    shops.reactivate(serverPlayer, shop);
                    return InteractionResult.SUCCESS;
                }
                if (manager && !player.isSecondaryUseActive() && shops.relinkSign(serverPlayer, (ServerLevel) level, shop, hit.getBlockPos()))
                {
                    return InteractionResult.SUCCESS;
                }
                // The owner restocking: a large barrel opens as one 54-slot view instead of the barrel's own 27.
                if (owner && active && shop.trades() && !player.isSecondaryUseActive() && shops.grantLargeStock(serverPlayer, shop, state)
                        && shops.openStock(serverPlayer, shop))
                {
                    return InteractionResult.SUCCESS;
                }
                return InteractionResult.PASS;
            }
            if (!player.isSecondaryUseActive() && shops.finishSign(serverPlayer, (ServerLevel) level, hit.getBlockPos()))
            {
                return InteractionResult.SUCCESS;
            }
            ItemStack held = player.getItemInHand(hand);
            if (!FabricTokens.isToken(held))
            {
                return InteractionResult.PASS;
            }
            shops.create(serverPlayer, (ServerLevel) level, hit.getBlockPos(), held);
            return InteractionResult.SUCCESS;
        });

        // A click at air with a token gets the token hint. The client also sends this after a click at a
        // block that the block didn't take, which the block callback above has already answered; so, as
        // Bukkit does, only a click that reaches no block within the player's reach counts as one at air.
        UseItemCallback.EVENT.register((player, level, hand) ->
        {
            if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer && !player.isSpectator()
                    && hand == InteractionHand.MAIN_HAND && FabricTokens.isToken(player.getItemInHand(hand))
                    && player.pick(player.blockInteractionRange(), 1.0F, false).getType() != HitResult.Type.BLOCK)
            {
                shops.tokenHint(serverPlayer);
            }
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) ->
        {
            if (player instanceof ServerPlayer breaker && !shops.extensions().isEmpty())
            {
                var block = FabricShops.locate(level, pos);
                for (var extension : shops.extensions())
                {
                    if (!extension.mayBreak(breaker, block)) return false;
                }
            }
            Optional<Shop<ItemStack>> shop = shops.shopAt(level, pos);
            if (shop.isEmpty())
            {
                Optional<Shop<ItemStack>> signShop = shops.shopAtSign(level, pos);
                if (signShop.isPresent() && !signShop.get().isOwner(player.getUUID())
                        && player instanceof ServerPlayer serverPlayer
                        && !StallPermissions.has(serverPlayer, StallPermissions.ADMIN))
                {
                    FabricText.send(serverPlayer, shops.lang().chat("shops.belongs-to", "owner", signShop.get().ownerName()));
                    return false;
                }
                return true;
            }
            if (shops.locked(shop.get())) return false;
            if (shop.get().isOwner(player.getUUID())
                    || !(player instanceof ServerPlayer serverPlayer)
                    || StallPermissions.has(serverPlayer, StallPermissions.ADMIN))
            {
                if (FabricContainers.isShulkerBox(state) && blockEntity instanceof Container container)
                {
                    Containers.dropContents(level, pos, container);
                    container.clearContent();
                }
                return true;
            }
            FabricText.send(serverPlayer, shops.lang().chat("shops.belongs-to", "owner", shop.get().ownerName()));
            return false;
        });
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) ->
        {
            if (player instanceof ServerPlayer serverPlayer)
            {
                shops.unlinkSign(level, pos);
                for (var extension : shops.extensions()) extension.broken(serverPlayer, FabricShops.locate(level, pos));
                shops.shopOfBroken(level, pos, state).ifPresent(found ->
                {
                    shops.dropExtraStock(serverPlayer.level().getServer(), level, found, pos, state, blockEntity);
                    shops.remove(serverPlayer.level().getServer(), found, serverPlayer, pos);
                });
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server ->
        {
            shops.endOfTick();
            shops.displays.tick(server);
            shops.refreshSignViews(server);
            if (server.getTickCount() % 200 == 0) shops.sweep(server);
            if (server.getTickCount() % shops.config().menuRefreshTicks() == 0)
            {
                shops.refreshOpenMenus();
                shops.refreshPanels(server);
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
        {
            int owed = shops.pending(handler.player);
            if (owed > 0)
            {
                FabricText.send(handler.player, shops.lang().chat(
                        owed == 1 ? "shops.join-reclaim-one" : "shops.join-reclaim-many",
                        "count", String.valueOf(owed)));
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> shops.forget(handler.player.getUUID()));

        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
        {
            StallCommands.register(dispatcher, shops);
            FindItemCommand.register(dispatcher, shops);
        });

        LOGGER.info("Stall loaded.");
    }
}
