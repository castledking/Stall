package codes.castled.stall.fabric;

import codes.castled.stall.config.StallConfig;
import codes.castled.stall.config.StallLang;
import codes.castled.stall.menu.OfferEditor;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.PlayerOverrides;
import codes.castled.stall.shop.PlayerSettings;
import codes.castled.stall.shop.Appearance;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.menu.Management;
import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.shop.ShopAnchor;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.shop.StallSigns;
import codes.castled.stall.shop.ShopRegistry;
import codes.castled.stall.shop.ShopViewers;
import codes.castled.stall.shop.TokenReturns;
import codes.castled.stall.shop.TokenWallet;
import codes.castled.stall.shop.Tokens;
import codes.castled.stall.store.ShopPersistence;
import codes.castled.stall.store.StockCodec;
import codes.castled.stall.store.StoreLog;
import codes.castled.stall.trade.ClickThrottle;
import codes.castled.stall.trade.SlotChange;
import codes.castled.stall.trade.SlotInventory;
import codes.castled.stall.trade.TradePlan;
import codes.castled.stall.trade.TradePlanner;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntFunction;

/**
 * The server's shops and everything that happens to them: making and removing them, opening their menus,
 * checking a menu is still valid, editing offers and carrying out trades. Server thread only.
 */
final class FabricShops implements StallMarket
{
    /** Buy clicks closer together than this are taken as an accidental double click. */
    private static final long BUY_COOLDOWN_TICKS = 4;

    /** Holding right-click repeats it every 4 ticks; the token hint goes out at most this often. */
    private static final long TOKEN_HINT_COOLDOWN_TICKS = 60;

    private final StallSigns signs = new StallSigns();
    private final FabricSignViews signViews = new FabricSignViews(this);
    private final ShopRegistry<ItemStack> registry = new ShopRegistry<>();
    private final TradePlanner<ItemStack> planner = new TradePlanner<>(FabricStackRules.INSTANCE);
    private final OfferEditor<ItemStack> editor = new OfferEditor<>(FabricStackRules.INSTANCE);
    private final ClickThrottle throttle = new ClickThrottle(BUY_COOLDOWN_TICKS);
    private final ClickThrottle tokenHints = new ClickThrottle(TOKEN_HINT_COOLDOWN_TICKS);
    private final ShopViewers<StallMenu> viewers = new ShopViewers<>();
    volatile codes.castled.stall.menu.Presentation presentation = codes.castled.stall.menu.Presentation.DEFAULT;
    private final TokenReturns tokenReturns = new TokenReturns();
    private final Set<UUID> buyerPreview = new HashSet<>();
    private final Queue<Runnable> endOfTick = new ArrayDeque<>();
    private final Logger logger;
    /** Large barrels' extra slots, one per barrel, shared by the owner's view and by trades. */
    private final Map<BlockEntity, ExtraStock> extraStocks = new HashMap<>();
    private volatile StallConfig config = StallConfig.defaults();
    private volatile StallLang lang = StallLang.defaults();
    private ShopPersistence<ItemStack> persistence;
    private StockCodec<ItemStack> stockCodec;
    private final PlayerOverrides playerOverrides;
    private final PlayerSettings playerSettings;

    FabricShops(Logger logger)
    {
        this.logger = logger;
        Path folder = FabricLoader.getInstance().getConfigDir().resolve("stall");
        this.playerOverrides = new PlayerOverrides(folder.resolve("overrides.json"), storeLog());
        this.playerSettings = new PlayerSettings(folder.resolve(PlayerSettings.FILE_NAME), storeLog());
    }

    PlayerOverrides playerOverrides()
    {
        return playerOverrides;
    }

    /** Which chat messages each player chose to see. */
    PlayerSettings playerSettings()
    {
        return playerSettings;
    }

    /**
     * Tells {@code player} what a Stall token is for, after they used one on air or on a block that can't
     * become a shop. Holding right-click repeats the click, so the hint goes out at most every 3 seconds.
     */
    void tokenHint(ServerPlayer player)
    {
        String hint = lang.chat("shops.token-hint");
        if (!hint.isEmpty() && tokenHints.tryAcquire(player.getUUID(), player.level().getServer().getTickCount()))
        {
            FabricText.send(player, hint);
        }
    }

    int shopLimit(ServerPlayer player)
    {
        OptionalInt override = playerOverrides.limitOverride(player.getUUID());
        if (override.isPresent())
        {
            return override.getAsInt();
        }
        return StallPermissions.shopLimit(player, config);
    }

    int playerLimit(UUID playerId, ServerPlayer online)
    {
        OptionalInt override = playerOverrides.limitOverride(playerId);
        if (override.isPresent())
        {
            return override.getAsInt();
        }
        if (online != null)
        {
            return StallPermissions.shopLimit(online, config);
        }
        return config.defaultShopLimit();
    }

    int maxOffers(UUID playerId, ServerPlayer online)
    {
        OptionalInt override = playerOverrides.offersOverride(playerId);
        if (override.isPresent())
        {
            return Math.clamp(override.getAsInt(), 1, Shop.MAX_OFFERS);
        }
        return StallPermissions.maxOffers(online, config.maxOffers());
    }

    StallConfig config()
    {
        return config;
    }

    StallLang lang()
    {
        return lang;
    }

    /** Loads or reloads {@code config.yml} and {@code lang.yml} from {@code config/stall/}. */
    void reloadConfig()
    {
        Path folder = FabricLoader.getInstance().getConfigDir().resolve("stall");
        StoreLog log = storeLog();
        this.presentation = codes.castled.stall.menu.Presentation.load(folder);
        this.config = StallConfig.load(folder, log);
        this.lang = StallLang.load(folder, log);
        refreshOpenMenus();
    }

    private StoreLog storeLog()
    {
        return new StoreLog()
        {
            @Override
            public void info(String message)
            {
                logger.info(message);
            }

            @Override
            public void warn(String message, Throwable error)
            {
                if (error == null)
                {
                    logger.warn(message);
                }
                else
                {
                    logger.warn(message, error);
                }
            }
        };
    }

    ShopRegistry<ItemStack> registry()
    {
        return registry;
    }

    TradePlanner<ItemStack> planner()
    {
        return planner;
    }

    OfferEditor<ItemStack> editor()
    {
        return editor;
    }

    static ShopLocation locate(Level level, BlockPos pos)
    {
        return new ShopLocation(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    /** The shop at {@code pos}, which may be either half of a double chest shop. */
    Optional<Shop<ItemStack>> shopAt(Level level, BlockPos pos)
    {
        Optional<Shop<ItemStack>> shop = registry.at(locate(level, pos));
        if (shop.isPresent() || !level.isLoaded(pos))
        {
            return shop;
        }
        BlockState state = level.getBlockState(pos);
        return FabricContainers.connected(pos, state).flatMap(half -> registry.at(locate(level, half)));
    }

    /**
     * The shop a block belonged to, after it was broken: the block is gone and a double chest's remaining
     * half has already become a single chest, so the other half is found from the broken block's state.
     */
    Optional<Shop<ItemStack>> shopOfBroken(Level level, BlockPos pos, BlockState broken)
    {
        Optional<Shop<ItemStack>> shop = registry.at(locate(level, pos));
        if (shop.isPresent() || !(broken.is(Blocks.CHEST) || broken.is(Blocks.TRAPPED_CHEST))
                || broken.getValue(ChestBlock.TYPE) == ChestType.SINGLE)
        {
            return shop;
        }
        BlockPos other = pos.relative(ChestBlock.getConnectedDirection(broken));
        return registry.at(locate(level, other));
    }

    /** The shop's location in {@code level}, if it is in that dimension and loaded. */
    private static Optional<BlockPos> anchor(Level level, Shop<ItemStack> shop)
    {
        ShopLocation location = shop.location();
        BlockPos pos = new BlockPos(location.x(), location.y(), location.z());
        return level.dimension().identifier().toString().equals(location.world()) && level.isLoaded(pos)
                ? Optional.of(pos) : Optional.empty();
    }

    /** The container block at the shop's location, which carries its marker. */
    public Optional<BlockEntity> anchorEntity(Level level, Shop<ItemStack> shop)
    {
        return anchor(level, shop)
                .filter(pos -> FabricContainers.isSupported(level.getBlockState(pos)))
                .map(level::getBlockEntity);
    }

    /**
     * Where a shop's stock is: its container, a double chest's covering both halves, and for a large barrel
     * its extra slots after the barrel's own. Empty if its chunk is unloaded or the container is gone.
     */
    Optional<Container> stock(Level level, Shop<ItemStack> shop)
    {
        Optional<BlockPos> pos = anchor(level, shop);
        Optional<Container> container = pos.flatMap(at -> FabricContainers.container(level, at));
        if (container.isEmpty())
        {
            return Optional.empty();
        }
        if (shop.largeStock() && FabricContainers.isSingleBlockContainer(level.getBlockState(pos.get()))
                && level.getBlockEntity(pos.get()) instanceof BlockEntity barrel)
        {
            ExtraStock extra = extraStock(shop, barrel);
            if (extra.isReadable())
            {
                return Optional.of(new CompoundContainer(container.get(), extra));
            }
        }
        return container;
    }

    /** Whether {@code player} is using their own shops as a buyer would, for testing. */
    boolean isPreviewing(UUID player)
    {
        return buyerPreview.contains(player);
    }

    /** Lets an owner use their own shops as a buyer would. Returns whether preview is now on. */
    boolean toggleBuyerPreview(UUID player)
    {
        if (buyerPreview.remove(player))
        {
            return false;
        }
        buyerPreview.add(player);
        return true;
    }

    // --- Saving ------------------------------------------------------------------------------------

    /**
     * Loads the saved shops from {@code <world>/stall}, in the world's own save folder so backups and
     * rollbacks keep shops and their barrels together. Runs once the worlds are loaded, before anyone joins.
     */
    void startStorage(MinecraftServer server)
    {
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("stall").toAbsolutePath().normalize();
        FabricItemCodec items = new FabricItemCodec(server.registryAccess());
        stockCodec = new StockCodec<>(items, FabricStackRules.INSTANCE);
        persistence = new ShopPersistence<>(directory, items, storeLog());
        ShopPersistence.LoadReport report = persistence.load(registry, tokenReturns);
        logger.info("Loaded {} shop(s) from {}.", report.shops(), directory);
        if (report.quarantined() > 0 || report.fromNewerVersion() > 0)
        {
            logger.warn("{} shop file(s) could not be loaded and were moved to shops/_broken; {} were written by a "
                    + "newer version of Stall and left alone.", report.quarantined(), report.fromNewerVersion());
        }
        sweep(server);
    }

    void sweep(MinecraftServer server)
    {
        // ExtraStock refers to its barrel for validity checks. Explicitly release replaced/unloaded
        // barrels; a weak-key map would still retain them through that reference in the value.
        for (BlockEntity barrel : List.copyOf(extraStocks.keySet()))
        {
            Level level = barrel.getLevel();
            if (level == null || !level.isLoaded(barrel.getBlockPos())
                    || level.getBlockEntity(barrel.getBlockPos()) != barrel || ShopMarkers.marker(barrel) == null)
            {
                closeStockViews(server, barrel);
                extraStocks.remove(barrel);
            }
        }
        for (ServerLevel level : server.getAllLevels())
        {
            for (Shop<ItemStack> shop : registry.all())
            {
                if (shop.location().world().equals(level.dimension().identifier().toString())) reconcile(level, shop);
            }
        }
    }

    void chunkLoaded(ServerLevel level, int x, int z)
    {
        endOfTick.add(() -> registry.inChunk(level.dimension().identifier().toString(), x, z)
                .forEach(shop -> reconcile(level, shop)));
    }

    void chunkUnloaded(ServerLevel level, int x, int z)
    {
        for (BlockEntity barrel : List.copyOf(extraStocks.keySet()))
        {
            if (barrel.getLevel() == level && barrel.getBlockPos().getX() >> 4 == x
                    && barrel.getBlockPos().getZ() >> 4 == z)
            {
                closeStockViews(level.getServer(), barrel);
                extraStocks.remove(barrel);
            }
        }
    }

    void reconcile(Level level, Shop<ItemStack> shop)
    {
        if (!registry.isCurrent(shop)) return;
        var location = shop.location();
        BlockPos pos = new BlockPos(location.x(), location.y(), location.z());
        if (!level.dimension().identifier().toString().equals(location.world()) || !level.isLoaded(pos)) return;
        boolean container = FabricContainers.isSupported(level.getBlockState(pos));
        BlockEntity blockEntity = container ? level.getBlockEntity(pos) : null;
        ShopAnchor.Status status = ShopAnchor.inspect(true, blockEntity != null,
                blockEntity != null ? ShopMarkers.marker(blockEntity) : null, shop.id());
        if (status != ShopAnchor.Status.ORPHANED || !registry.isCurrent(shop)) return;
        synchronized (tokenReturns)
        {
            if (!tokenReturns.retire(shop, this::saveReturns) || !registry.remove(shop)) return;
            if (persistence != null) persistence.archiveShop(shop, tokenReturns, "container missing or owned by another shop");
        }
        for (StallMenu menu : viewers.of(shop.id())) menu.viewer().closeContainer();
        logger.info("Archived orphaned shop {} at {}; its owner can collect any returned token with /stall reclaim.", shop.id(), location);
    }

    /** Writes every change still waiting. Runs as the server stops. */
    void stopStorage()
    {
        signViews.clear();
        extensions.clear();
        renderers.clear();
        for (StallMenu menu : viewers.all())
        {
            menu.viewer().closeContainer();
        }
        if (persistence != null)
        {
            persistence.close();
            persistence = null;
        }
    }

    private void save(Shop<ItemStack> shop)
    {
        if (persistence != null)
        {
            persistence.saveShop(shop);
        }
    }

    private void saveReturns()
    {
        if (persistence == null) throw new IllegalStateException("Token storage unavailable");
        persistence.saveReturns(tokenReturns);
    }

    // --- Markers ------------------------------------------------------------------------------------

    /**
     * Whether the barrel at the shop's location carries the shop's marker. A shop whose barrel doesn't is
     * paused: it doesn't trade until its owner reactivates it.
     */
    public boolean isActive(Level level, Shop<ItemStack> shop)
    {
        return anchorEntity(level, shop).map(container -> ShopMarkers.carries(container, shop)).orElse(false);
    }

    /**
     * Stamps the shop's marker back on its barrel after the barrel lost it: after a crash rolled the world
     * back, a switch between Paper and Fabric, or the barrel being replaced. Protection plugins have
     * already allowed the owner's click by the time this runs.
     */
    void reactivate(ServerPlayer player, Shop<ItemStack> shop)
    {
        Optional<BlockEntity> anchor = anchorEntity(player.level(), shop);
        if (anchor.isEmpty())
        {
            return;
        }
        BlockState state = anchor.get().getBlockState();
        ShopMarkers.stamp(anchor.get(), shop);
        shop.setContainer(FabricContainers.id(state));
        save(shop);
        FabricText.send(player, lang.chat("shops.reactivated", "container", lang.container(shop.container())));
        openOwnerMenu(player, shop);
    }

    // --- Making and removing shops ----------------------------------------------------------------

    void beginSign(ServerPlayer player, SignBlockEntity sign)
    {
        if (player.isSpectator() || !FabricSignViews.isStallSign(sign)) return;
        ShopLocation location = locate(player.level(), sign.getBlockPos());
        if (registry.atSign(location).isPresent()) return;
        boolean canCreate = config.signCreation()
                && StallPermissions.has(player, StallPermissions.CREATE_SIGN)
                && StallPermissions.has(player, StallPermissions.CREATE);
        boolean canRelink = config.signDisplay() && hasAdjacentOwnedShop(player, sign.getBlockPos());
        if (!canCreate && !canRelink)
        {
            if (config.signCreation()) FabricText.send(player, lang.chat("shops.sign-permission"));
            return;
        }
        signs.begin(player.getUUID(), location);
        FabricText.send(player, lang.chat("shops.sign-adjacent"));
    }

    private boolean hasAdjacentOwnedShop(ServerPlayer player, BlockPos sign)
    {
        boolean admin = StallPermissions.has(player, StallPermissions.ADMIN);
        for (var dir : net.minecraft.core.Direction.values())
        {
            var shop = shopAt(player.level(), sign.relative(dir));
            if (shop.isPresent() && (shop.get().isOwner(player.getUUID()) || admin)) return true;
        }
        return false;
    }

    boolean relinkSign(ServerPlayer player, ServerLevel level, Shop<ItemStack> shop, BlockPos container)
    {
        if (!config.signDisplay() && !config.signCreation()) return false;
        ShopLocation pos = signs.takeAdjacent(player.getUUID(), locate(level, container));
        if (pos == null)
        {
            var connected = FabricContainers.connected(container, level.getBlockState(container));
            if (connected.isPresent()) pos = signs.takeAdjacent(player.getUUID(), locate(level, connected.get()));
        }
        if (pos == null) return false;
        if (!(level.getBlockEntity(new BlockPos(pos.x(), pos.y(), pos.z())) instanceof SignBlockEntity sign)
                || !FabricSignViews.isStallSign(sign)
                || registry.atSign(pos).filter(other -> other != shop).isPresent())
        {
            FabricText.send(player, lang.chat("shops.sign-invalid"));
            return true;
        }
        if (registry.setSign(shop, pos))
        {
            save(shop);
            FabricText.send(player, lang.chat("shops.sign-linked"));
        }
        return true;
    }

    void unlinkSign(Level level, BlockPos sign)
    {
        registry.atSign(locate(level, sign)).ifPresent(shop ->
        {
            if (registry.clearSign(shop)) save(shop);
        });
    }

    boolean finishSign(ServerPlayer player, ServerLevel level, BlockPos container)
    {
        if (!config.signCreation()) return false;
        BlockPos anchor = container;
        ShopLocation pos = signs.takeAdjacent(player.getUUID(), locate(level, anchor));
        if (pos == null)
        {
            var connected = FabricContainers.connected(container, level.getBlockState(container));
            if (connected.isPresent())
            {
                anchor = connected.get();
                pos = signs.takeAdjacent(player.getUUID(), locate(level, anchor));
            }
        }
        if (pos == null) return false;
        if (!StallPermissions.has(player, StallPermissions.CREATE_SIGN))
        {
            FabricText.send(player, lang.chat("shops.sign-permission"));
        }
        else if (!(level.getBlockEntity(new BlockPos(pos.x(), pos.y(), pos.z())) instanceof SignBlockEntity sign)
                || !FabricSignViews.isStallSign(sign) || registry.atSign(pos).isPresent())
        {
            FabricText.send(player, lang.chat("shops.sign-invalid"));
        }
        else
        {
            create(player, level, anchor, ItemStack.EMPTY, pos);
        }
        return true;
    }

    Optional<Shop<ItemStack>> shopAtSign(Level level, BlockPos pos)
    {
        return registry.atSign(locate(level, pos)).filter(shop -> level.getBlockEntity(pos) instanceof SignBlockEntity sign
                && FabricSignViews.isStallSign(sign));
    }

    boolean useShopSign(ServerPlayer player, ServerLevel level, BlockPos pos)
    {
        var found = shopAtSign(level, pos);
        if (found.isEmpty()) return false;
        var shop = found.get();
        reconcile(level, shop);
        if (!registry.isCurrent(shop)) return false;
        if (!isActive(level, shop)) FabricText.send(player, lang.chat("shops.paused"));
        else if (!isPreviewing(player.getUUID()) && (shop.isOwner(player.getUUID()) || StallPermissions.has(player, StallPermissions.ADMIN)))
            openOwnerMenu(player, shop);
        else if (StallPermissions.has(player, StallPermissions.USE)) openBuyerMenu(player, shop);
        else FabricText.send(player, lang.chat("shops.no-use-permission"));
        return true;
    }

    void refreshSignViews(MinecraftServer server)
    {
        long tick = server.getTickCount();
        if (tick % Math.min(StallSigns.UPDATE_TICKS, config.signScrollStepTicks()) == 0)
        {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) signViews.refresh(player, tick);
        }
    }

    void create(ServerPlayer player, ServerLevel level, BlockPos pos, ItemStack token)
    {
        create(player, level, pos, token, null);
    }

    private void create(ServerPlayer player, ServerLevel level, BlockPos pos, ItemStack token, ShopLocation sign)
    {
        BlockState state = level.getBlockState(pos);
        BlockEntity container = level.getBlockEntity(pos);
        if (!FabricContainers.isSupported(state) || container == null)
        {
            return;
        }
        StallConfig current = config;
        StallLang messages = lang;
        if (!StallPermissions.has(player, StallPermissions.CREATE))
        {
            FabricText.send(player, messages.chat("shops.no-create-permission"));
            return;
        }
        if (current.isWorldDisabled(level.dimension().identifier().toString()))
        {
            FabricText.send(player, messages.chat("shops.disabled-world"));
            return;
        }
        String containerId = FabricContainers.id(state);
        String name = messages.container(containerId);
        if (!current.isContainerAllowed(containerId))
        {
            FabricText.send(player, messages.chat("shops.container-disabled", "container", name));
            return;
        }
        if (FabricContainers.connected(pos, state).isPresent() && !current.doubleChestsAllowed())
        {
            FabricText.send(player, messages.chat("shops.double-chest-disabled"));
            return;
        }
        if (FabricContainers.container(level, pos).isEmpty())
        {
            FabricText.send(player, messages.chat("shops.chest-half-unavailable"));
            return;
        }
        int limit = shopLimit(player);
        long owned = registry.countOwnedBy(player.getUUID());
        if (owned >= limit)
        {
            FabricText.send(player, limit == 0
                    ? messages.chat("shops.cannot-own")
                    : messages.chat("shops.limit-reached",
                            "owned", String.valueOf(owned), "limit", String.valueOf(limit)));
            return;
        }
        if (FabricContainers.hasUnopenedLoot(level, pos))
        {
            FabricText.send(player, messages.chat("shops.unopened-loot", "container", name));
            return;
        }

        boolean consumed = sign == null && (!player.hasInfiniteMaterials() || current.consumeTokenInCreative());
        Shop<ItemStack> shop = new Shop<>(UUID.randomUUID(), player.getUUID(), player.getPlainTextName(),
                locate(level, pos), consumed);
        shop.setContainer(containerId);
        if (sign != null) shop.setSign(sign);
        boolean large = grantLargeStock(player, shop, state);
        registry.add(shop);
        ShopMarkers.stamp(container, shop);
        save(shop);
        if (consumed)
        {
            token.shrink(1);
        }
        FabricText.send(player, messages.chat(large ? "shops.created-large" : "shops.created", "container", name));
        openOwnerMenu(player, shop);
    }

    /** Where a removed shop's token went. */
    enum TokenReturn
    {
        /** The shop was made without using up a token, so there was none to give back. */
        NONE,
        /** Put in the owner's inventory. */
        GIVEN,
        /** Kept for the owner to collect with {@code /stall reclaim}, because they're offline. */
        OWED
    }

    /**
     * Commits the refund and shop tombstone before deleting the shop.
     *
     * @param actor who removed the shop, or {@code null} if nobody did
     * @param broken where the actor broke the shop's block, or {@code null} if it was removed with a command
     */
    TokenReturn remove(MinecraftServer server, Shop<ItemStack> shop, ServerPlayer actor, BlockPos broken)
    {
        if (locked(shop) || !registry.isCurrent(shop) || !tokenReturns.retire(shop, this::saveReturns)) return TokenReturn.NONE;
        if (!registry.remove(shop)) return TokenReturn.NONE;
        extensions.values().forEach(extension -> extension.removed(shop));
        if (persistence != null)
        {
            persistence.deleteShop(shop);
        }
        for (StallMenu menu : viewers.of(shop.id()))
        {
            menu.viewer().closeContainer();
        }
        // A container left standing becomes an ordinary one again: after a command, or when one half of a
        // double chest was broken and the other half carries the marker.
        if (actor != null)
        {
            anchorEntity(actor.level(), shop)
                    .filter(container -> !container.getBlockPos().equals(broken) && ShopMarkers.carries(container, shop))
                    .ifPresent(container ->
                    {
                        closeStockViews(server, container);
                        extraStocks.remove(container);
                        ShopMarkers.clear(container);
                    });
        }
        if (!shop.tokenConsumed())
        {
            return TokenReturn.NONE;
        }
        boolean byOwner = actor != null && shop.isOwner(actor.getUUID());
        ServerPlayer owner = server.getPlayerList().getPlayer(shop.owner());
        if (owner == null) return TokenReturn.OWED;
        int inserted = deliver(owner, 1);
        if (!byOwner)
        {
            FabricText.send(owner, lang.chat(inserted == 1 ? "shops.removed-at-notify" : "shops.removed-pending", "location", shop.location().toString()));
        }
        return inserted == 1 ? TokenReturn.GIVEN : TokenReturn.OWED;
    }

    ItemStack createToken(int count)
    {
        return FabricTokens.create(count, config, lang);
    }

    int tokensOwed(UUID id) { return tokenReturns.owed(id); }

    boolean grant(UUID id, int count, String event) {
        return tokenReturns.grant(id,count,event,this::saveReturns);
    }

    void award(UUID id, int count) {
        tokenReturns.award(id, count, this::saveReturns);
    }

    int giveTokens(ServerPlayer player, int count) {
        award(player.getUUID(), count);
        return deliver(player, count);
    }

    int pending(ServerPlayer player) {
        return tokenReturns.reconcile(player.getUUID(), wallet(player).receipt());
    }

    int reclaimTokens(ServerPlayer player) { return deliver(player, Integer.MAX_VALUE); }

    int deliver(ServerPlayer player, int limit) {
        TokenWallet<ItemStack> wallet = wallet(player);
        int given = tokenReturns.deliver(player.getUUID(), wallet, limit, this::saveReturns);
        int pending = tokensOwed(player.getUUID());
        if (pending > 0) FabricText.send(player, lang.chat("commands.reclaim.pending", "count", String.valueOf(pending)));
        if (given > 0) player.containerMenu.broadcastChanges();
        return given;
    }

    private TokenWallet<ItemStack> wallet(ServerPlayer player) {
        ItemStack token = createToken(1);
        return new TokenWallet<>() {
            protected ItemStack item(int slot) { return player.getInventory().getItem(slot); }
            protected void set(int slot, ItemStack stack) { player.getInventory().setItem(slot, stack); }
            protected int maximum() { return Math.min(token.getMaxStackSize(), player.getInventory().getMaxStackSize()); }
            public long receipt() { return player.getAttachedOrElse(ShopMarkers.RECEIPT, 0L); }
            protected void record(long n) { player.setAttached(ShopMarkers.RECEIPT, n); }
            protected boolean available() { return !player.hasDisconnected() && player.isAlive() && !player.isRemoved(); }
            protected int count(ItemStack item) { return item.isEmpty() ? 0 : item.getCount(); }
            protected boolean matches(ItemStack item) { return ItemStack.isSameItemSameComponents(item, token); }
            protected ItemStack stack(int n) { return token.copyWithCount(n); }
        };
    }

    // Resolve once at startup, before a refund can be claimed. In 26.3 vanilla added a prediction
    // parameter. Both variants send the inventory update and drop overflow at the player's feet.
    private static final MethodHandle RETURN_ITEM = resolveReturnItem();

    private static MethodHandle resolveReturnItem()
    {
        var lookup = MethodHandles.publicLookup();
        var signature = MethodType.methodType(void.class, ItemStack.class);
        try
        {
            try
            {
                return lookup.findVirtual(Inventory.class, "placeItemBackInInventory", signature);
            }
            catch (NoSuchMethodException modern)
            {
                Class<?> prediction = Class.forName("net.minecraft.util.Prediction");
                MethodHandle give = lookup.findVirtual(Inventory.class, "placeItemBackInInventory",
                        signature.appendParameterTypes(prediction));
                return MethodHandles.insertArguments(give, 2, prediction.getField("SERVER_ONLY").get(null));
            }
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException("Could not resolve inventory item return", e);
        }
    }

    /** Puts {@code stack} in the player's inventory, dropping what doesn't fit at their feet. */
    static void give(ServerPlayer player, ItemStack stack)
    {
        try
        {
            RETURN_ITEM.invokeExact(player.getInventory(), stack);
        }
        catch (RuntimeException | Error e)
        {
            throw e;
        }
        catch (Throwable e)
        {
            throw new IllegalStateException("Could not return item to inventory", e);
        }
    }

    long ownedBy(UUID player)
    {
        return registry.countOwnedBy(player);
    }

    String describeLimit(int limit)
    {
        return lang.limit(limit);
    }

    // --- Menus --------------------------------------------------------------------------------------

    final FabricDisplays displays = new FabricDisplays(this);
    private final Map<String, codes.castled.stall.menu.MenuRenderer<ServerPlayer,ItemStack>> renderers = new HashMap<>();

    public void registerRenderer(String name, codes.castled.stall.menu.MenuRenderer<ServerPlayer,ItemStack> renderer) {
        if (!name.matches("[A-Z][A-Z0-9_]{0,47}") || name.equals("INVENTORY") || name.equals("TEXT_DISPLAY")
                || renderers.putIfAbsent(name,java.util.Objects.requireNonNull(renderer)) != null)
            throw new IllegalArgumentException("Duplicate or invalid renderer");
    }

    private boolean render(ServerPlayer player, Shop<ItemStack> shop, boolean owner) {
        var renderer = presentation.mode().equals("TEXT_DISPLAY") ? displays : renderers.get(presentation.mode());
        if (renderer == null) return false;
        try { return renderer.open(player,shop,owner); }
        catch (RuntimeException | LinkageError failure) {
            logger.warn("Menu renderer unavailable, opening inventory",failure);
            return false;
        }
    }
    private final Map<String, MarketExtension<ServerPlayer,ItemStack>> extensions = new java.util.LinkedHashMap<>();

    public java.util.Collection<Shop<ItemStack>> shops() { return registry.all(); }

    /** What sells a shop that doesn't trade items, or empty for one that does or whose add-on is missing. */
    Optional<MarketExtension<ServerPlayer,ItemStack>> extension(Shop<ItemStack> shop) {
        return Optional.ofNullable(extensions.get(shop.appearance().type()));
    }
    java.util.Collection<MarketExtension<ServerPlayer,ItemStack>> extensions() { return extensions.values(); }

    /** The offers buyers see. */
    List<Offer<ItemStack>> selling(Shop<ItemStack> shop) {
        return MarketExtension.selling(shop, extensions.get(shop.appearance().type()));
    }
    public List<Shop<ItemStack>> nearby(ShopLocation block, int range) {
        return registry.nearby(block.world(), block.x(), block.y(), block.z(), range);
    }
    public int timesInStock(Level level, Shop<ItemStack> shop, Offer<ItemStack> offer) {
        return stock(level, shop).map(FabricShops::stockSlots).map(slots -> planner.timesInStock(offer, slots)).orElse(0);
    }

    public void register(MarketExtension<ServerPlayer,ItemStack> extension) {
        if (Appearance.TRADE.equals(extension.type()) || extensions.putIfAbsent(extension.type(), extension) != null)
            throw new IllegalArgumentException("Duplicate shop type");
    }
    public Optional<Shop<ItemStack>> target(ServerPlayer player) { return StallCommands.targetShop(player, this); }
    boolean locked(Shop<ItemStack> shop) {
        var extension = extensions.get(shop.appearance().type());
        return extension != null ? extension.locked(shop) : !shop.trades();
    }
    boolean inReach(ServerPlayer player, Shop<ItemStack> shop) {
        return !player.isRemoved() && player.isAlive() && !player.isSpectator() && registry.isCurrent(shop)
                && anchorEntity(player.level(), shop).filter(be -> ShopMarkers.carries(be, shop)
                && Container.stillValidBlockEntity(be, player)).isPresent();
    }
    public boolean mayManage(ServerPlayer player, Shop<ItemStack> shop) {
        return inReach(player, shop) && !locked(shop)
                && (shop.isOwner(player.getUUID()) || StallPermissions.has(player, StallPermissions.ADMIN));
    }
    public boolean mayBuy(ServerPlayer player, Shop<ItemStack> shop) {
        return inReach(player, shop) && !locked(shop) && shop.appearance().open() && StallPermissions.has(player, StallPermissions.USE);
    }
    private boolean customize(ServerPlayer p) {
        return presentation.customize() && StallPermissions.has(p, "display");
    }
    public List<Management.Control> controls(ServerPlayer player, Shop<ItemStack> shop) {
        var controls = Management.controls(shop, customize(player));
        for (var ext : extensions.values()) if (ext.available(player)) controls.addAll(ext.controls(player, shop));
        return controls;
    }
    void openBuyerMenu(ServerPlayer player, Shop<ItemStack> shop) {
        if (!mayBuy(player, shop)) {
            FabricText.send(player, lang.chat("shops.unavailable"));
            return;
        }
        if (!render(player, shop, false)) inventory(player, shop, false);
    }

    public void openOwnerMenu(ServerPlayer player, Shop<ItemStack> shop) {
        if (!mayManage(player, shop)) return;
        if (!render(player, shop, true)) inventory(player, shop, true);
    }

    void inventory(ServerPlayer player, Shop<ItemStack> shop, boolean owner) {
        if (owner) dashboard(player,shop);
        else open(player,shop,ItemStack.EMPTY,false);
    }

    void dashboard(ServerPlayer player, Shop<ItemStack> shop) { dashboard(player,shop,false); }

    void dashboard(ServerPlayer player, Shop<ItemStack> shop, boolean stock) {
        player.openMenu(new SimpleMenuProvider((id, inv, opener) -> new Dashboard(id, player, shop, this,stock),
                Component.literal((stock?"Stock • ":"Manage • ") + shop.title())));
        if (player.containerMenu instanceof Dashboard menu) viewers.add(shop.id(), menu);
    }

    void dashboardClick(Dashboard menu, String action, int revision) {
        endOfTick.add(() -> {
            if (menu.viewer().containerMenu != menu || menu.shop().revision() != revision) return;
            manage(menu.viewer(), menu.shop(), action);
        });
    }

    public void manage(ServerPlayer player, Shop<ItemStack> shop, String action) {
        if (!mayManage(player, shop)) return;
        if (!action.equals("restock") && !action.equals("dashboard")
                && controls(player, shop).stream().noneMatch(c -> c.action().equals(action))) return;
        var a = shop.appearance();
        switch (action) {
            case "status" -> shop.customize(a.toggle());
            case "glass" -> shop.customize(a.showcase());
            case "speed" -> shop.customize(a.speed());
            case "offers" -> { openOffers(player, shop); return; }
            case "preview" -> {
                if (a.open() && StallPermissions.has(player,StallPermissions.USE)) openBuyerMenu(player,shop);
                else inventory(player,shop,false);
                return;
            }
            case "stock", "dashboard" -> { dashboard(player,shop,action.equals("stock")); return; }
            case "rename", "restock" -> {
                player.closeContainer();
                FabricText.send(player, lang.chat(action.equals("restock") ? "shops.restock-hint" : "shops.rename-hint"));
                return;
            }
            default -> { for (var extension : extensions.values()) if (extension.available(player)
                    && extension.controls(player, shop).stream().anyMatch(c -> c.action().equals(action))) {
                extension.manage(player, shop, action);
                return;
            } }
        }
        edited(shop);
    }

    public void openOffers(ServerPlayer player, Shop<ItemStack> shop) {
        if (mayManage(player, shop)) open(player, shop, ItemStack.EMPTY, true);
    }

    /** Opens the price editor at the end of the tick, never inside the click that asked for it. */
    void editPrice(OwnerMenu menu, UUID offer) {
        endOfTick.add(() -> {
            var player = menu.viewer();
            if (player.containerMenu != menu || !mayManage(player, menu.shop())) return;
            extension(menu.shop()).filter(ext -> ext.available(player))
                    .ifPresent(ext -> ext.editPrice(player, menu.shop(), offer));
        });
    }

    /** The placement hook runs after the world accepted the change and before the item is consumed. */
    void placed(ServerPlayer player, BlockPos pos, ItemStack item) {
        if (extensions.isEmpty()) return;
        var level = player.level();
        var placed = pos.immutable();
        var stack = item.copy();
        endOfTick.add(() -> {
            if (player.level() != level || !level.isLoaded(placed) || player.isRemoved()) return;
            if (!(stack.getItem() instanceof net.minecraft.world.item.BlockItem source)
                    || !level.getBlockState(placed).is(source.getBlock())) return;
            for (var extension : extensions.values()) extension.placed(player, locate(level, placed), stack);
        });
    }

    // --- Panels and prompts --------------------------------------------------------------------------

    private final SignPrompts prompts = new SignPrompts();

    public void show(ServerPlayer player, Panel<ItemStack> panel) {
        endOfTick.add(() -> {
            if (!player.isAlive() || player.isRemoved() || !panel.valid()) return;
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            if (!displays.show(player, panel)) openPanel(player, panel);
        });
    }

    private void openPanel(ServerPlayer player, Panel<ItemStack> panel) {
        player.openMenu(new SimpleMenuProvider((id, inventory, opener) -> new PanelMenu(id, player, panel, this),
                FabricText.chat(panel.title())));
    }

    void panelClick(PanelMenu menu, String target, boolean all) {
        endOfTick.add(() -> {
            var player = menu.viewer();
            if (player.containerMenu != menu || !menu.stillValid(player)) return;
            switch (menu.panel().click(target, all)) {
                case REDRAW -> { if (player.containerMenu == menu) redraw(menu); }
                case CLOSE -> { if (player.containerMenu == menu) player.closeContainer(); }
                case REPLACED -> { }
            }
        });
    }

    private void redraw(PanelMenu menu) {
        if (menu.wantedRows() == menu.rows()) menu.render();
        else if (menu.claimReopen()) {
            // As in reopen(): no close packet, so the mouse stays where it is.
            menu.viewer().doCloseContainer();
            openPanel(menu.viewer(), menu.panel());
        }
    }

    public void ask(ServerPlayer player, List<String> lines, java.util.function.Consumer<String> answer) {
        if (!prompts.ask(player, lines, answer)) answer.accept("");
    }

    boolean answered(ServerPlayer player, net.minecraft.network.protocol.game.ServerboundSignUpdatePacket packet, String text) {
        Runnable answer = prompts.answer(player, packet, text);
        if (answer != null) endOfTick.add(answer);
        return answer != null;
    }

    public void tell(ServerPlayer player, String message) { FabricText.send(player, message); }
    public Component itemText(String text) { return FabricText.itemLine(text); }
    public codes.castled.stall.trade.StackRules<ItemStack> stackRules() { return FabricStackRules.INSTANCE; }
    public boolean isCurrent(Shop<ItemStack> shop) { return registry.isCurrent(shop); }

    private void open(ServerPlayer player, Shop<ItemStack> shop, ItemStack carried, boolean owner)
    {
        IntFunction<StallMenu> factory = owner
                ? containerId -> new OwnerMenu(containerId, player, shop, carried, this)
                : containerId -> new BuyerMenu(containerId, player, shop, carried, this);
        Component title = FabricText.chat(lang.text(
                owner ? "menu.titles.owner" : "menu.titles.buyer", "owner", shop.ownerName()));
        if (!owner && !shop.appearance().name().isEmpty()) title = Component.literal(shop.title());
        player.openMenu(new SimpleMenuProvider((containerId, inventory, opener) -> factory.apply(containerId), title));
        if (player.containerMenu instanceof StallMenu menu && menu.shop() == shop)
        {
            viewers.add(shop.id(), menu);
        }
        else if (!carried.isEmpty())
        {
            if (FabricTokens.isToken(carried)) giveTokens(player, carried.getCount());
            else give(player, carried);
        }
    }

    void closed(StallMenu menu)
    {
        viewers.remove(menu.shop().id(), menu);
    }

    /**
     * A shop menu stays open while its shop exists and is active, its barrel is still there, and the player
     * is in reach.
     */
    boolean stillValid(StallMenu menu, Player player)
    {
        Shop<ItemStack> shop = menu.shop();
        if (!(menu instanceof BuyerMenu)) return player instanceof ServerPlayer viewer && mayManage(viewer, shop);
        if (!registry.isCurrent(shop))
        {
            return false;
        }
        return anchorEntity(player.level(), shop)
                .map(container -> ShopMarkers.carries(container, shop) && Container.stillValidBlockEntity(container, player))
                .orElse(false);
    }

    /**
     * Redraws every open shop menu, so stock the owner added or another buyer took shows up without
     * waiting for a click. Clicks never rely on what a menu shows; every trade is checked again.
     */
    void refreshOpenMenus()
    {
        for (StallMenu menu : viewers.all())
        {
            update(menu);
        }
    }

    /** Redraws open panels, which show live stock and prices too. */
    void refreshPanels(MinecraftServer server)
    {
        for (ServerPlayer player : server.getPlayerList().getPlayers())
        {
            if (player.containerMenu instanceof PanelMenu menu) redraw(menu);
        }
    }

    /** Redraws every menu open on {@code shop}, after its stock or offers changed. */
    void refresh(Shop<ItemStack> shop)
    {
        for (StallMenu menu : viewers.of(shop.id()))
        {
            update(menu);
        }
    }

    /** Called after an owner changed {@code shop}'s offers. */
    public void edited(Shop<ItemStack> shop)
    {
        save(shop);
        refresh(shop);
    }

    /** Redraws a menu, or reopens it at the end of the tick if the offers now need a different number of rows. */
    private void update(StallMenu menu)
    {
        if (menu.wantedRows() == menu.rows())
        {
            menu.render();
        }
        else if (menu.claimReopen())
        {
            endOfTick.add(() -> reopen(menu));
        }
    }

    /**
     * Replaces a menu with a fresh one of the right size. Reopening happens at the end of the tick, never
     * inside the click that caused it, and whatever the player holds on the cursor moves to the new menu.
     */
    private void reopen(StallMenu menu)
    {
        ServerPlayer player = menu.viewer();
        if (player.containerMenu != menu || !registry.isCurrent(menu.shop()))
        {
            return;
        }
        ItemStack carried = menu.getCarried();
        menu.setCarried(ItemStack.EMPTY);
        // Closing without telling the client lets it swap screens in place instead of closing the old one
        // first, which would re-center the mouse.
        player.doCloseContainer();
        open(player, menu.shop(), carried, menu instanceof OwnerMenu);
    }

    /** Runs what was put off until the end of the tick. */
    void endOfTick()
    {
        for (int pending = endOfTick.size(); pending > 0; pending--)
        {
            endOfTick.remove().run();
        }
    }

    void forget(UUID player)
    {
        displays.forget(player);
        prompts.forget(player);
        signs.forget(player);
        signViews.forget(player);
        throttle.forget(player);
        tokenHints.forget(player);
        buyerPreview.remove(player);
    }

    // --- Trades -------------------------------------------------------------------------------------

    /**
     * Carries out one trade of offer {@code offerId} for the menu's viewer. Everything is checked again
     * against the live shop, barrel and inventory, the trade is planned on copies, and only a plan that
     * fits completely is written, all within this call.
     */
    void buy(BuyerMenu menu, UUID offerId)
    {
        buy(menu.viewer(), menu.shop(), menu.revision(), offerId);
    }

    public void buy(ServerPlayer player, Shop<ItemStack> shop, int revision, UUID offerId) {
        if (!mayBuy(player, shop)) return;
        ServerLevel level = player.level();
        StallConfig current = config;
        StallLang messages = lang;
        if (!throttle.tryAcquire(player.getUUID(), level.getServer().getTickCount(), current.buyCooldownTicks()))
        {
            return;
        }
        if (!shop.trades())
        {
            extension(shop).filter(ext -> ext.available(player)).ifPresent(ext -> ext.buy(player, shop, revision, offerId));
            return;
        }
        if (revision != shop.revision())
        {
            FabricText.send(player, messages.chat("trades.shop-changed"));
            return;
        }
        Optional<Offer<ItemStack>> offer = shop.offer(offerId);
        Optional<Container> stock = stock(level, shop);
        if (offer.isEmpty() || stock.isEmpty())
        {
            return;
        }

        TradePlan<ItemStack> plan = planner.plan(offer.get(), 1, buyerSlots(player), stockSlots(stock.get()));
        switch (plan)
        {
            case TradePlan.Failure<ItemStack> failure ->
                    FabricText.send(player, messages.tradeFailure(failure.reason()));
            case TradePlan.Success<ItemStack> success ->
            {
                commit(player.getInventory(), success.buyerChanges());
                commit(stock.get(), success.stockChanges());
                if (playerSettings.shows(player.getUUID(), PlayerSettings.Message.PURCHASES))
                {
                    FabricText.send(player, messages.chat("trades.complete"));
                }
                if (current.notifyOwnerOnSale() && !shop.isOwner(player.getUUID())
                        && playerSettings.shows(shop.owner(), PlayerSettings.Message.SALES))
                {
                    ServerPlayer owner = level.getServer().getPlayerList().getPlayer(shop.owner());
                    if (owner != null)
                    {
                        FabricText.send(owner, messages.chat("trades.owner-sold",
                                "buyer", player.getPlainTextName(),
                                "location", shop.location().toString()));
                    }
                }
            }
        }
        refresh(shop);
    }

    static SlotInventory<ItemStack> buyerSlots(ServerPlayer player)
    {
        Inventory inventory = player.getInventory();
        List<ItemStack> copies = new ArrayList<>();
        for (ItemStack stack : inventory.getNonEquipmentItems())
        {
            copies.add(stack.copy());
        }
        return SlotInventory.playerStorage(copies, FabricStackRules.INSTANCE, inventory.getMaxStackSize());
    }

    static SlotInventory<ItemStack> stockSlots(Container container)
    {
        List<ItemStack> copies = new ArrayList<>(container.getContainerSize());
        for (int slot = 0; slot < container.getContainerSize(); slot++)
        {
            copies.add(container.getItem(slot).copy());
        }
        return SlotInventory.of(copies, FabricStackRules.INSTANCE, container.getMaxStackSize());
    }

    /** Writes a plan's changes. Slots 0 to 35 of a player's inventory are its storage slots, as planned. */
    private static void commit(Container container, List<SlotChange<ItemStack>> changes)
    {
        for (SlotChange<ItemStack> change : changes)
        {
            container.setItem(change.slot(), change.stack() == null ? ItemStack.EMPTY : change.stack());
        }
        container.setChanged();
    }

    // --- Large barrels ------------------------------------------------------------------------------

    /** The extra slots of a large barrel, read from the barrel the first time they're needed. */
    private ExtraStock extraStock(Shop<ItemStack> shop, BlockEntity barrel)
    {
        return extraStocks.computeIfAbsent(barrel, entity -> new ExtraStock(entity, entity.getAttached(ShopMarkers.STOCK),
                text ->
                {
                    entity.setAttached(ShopMarkers.STOCK, text);
                    entity.setChanged();
                },
                stockCodec, () -> registry.isCurrent(shop) && ShopMarkers.carries(entity, shop), logger));
    }

    /**
     * Turns on large stock for a barrel or shulker box shop whose owner has {@code stall.barrel.large} or
     * {@code stall.shulker.large}: at creation, and whenever they open the shop later, so shops they made
     * before getting the permission grow too. It is never turned off. Returns whether the shop has large stock.
     */
    boolean grantLargeStock(ServerPlayer owner, Shop<ItemStack> shop, BlockState state)
    {
        if (!shop.largeStock())
        {
            boolean grantBarrel = config.largeBarrelsAllowed() && FabricContainers.isBarrel(state)
                    && StallPermissions.has(owner, StallPermissions.LARGE_BARREL);
            boolean grantShulker = config.largeShulkersAllowed() && FabricContainers.isShulkerBox(state)
                    && StallPermissions.has(owner, StallPermissions.LARGE_SHULKER);
            if (grantBarrel || grantShulker)
            {
                shop.enableLargeStock();
                save(shop);
            }
        }
        return shop.largeStock() && FabricContainers.isSingleBlockContainer(state);
    }

    /**
     * Opens a large container's stock for its owner: the container's own 27 slots on top and the extra 27 below,
     * in one vanilla menu whose slots are the live containers. Protection mods have already allowed the
     * click. Returns whether a view opened.
     */
    boolean openStock(ServerPlayer player, Shop<ItemStack> shop)
    {
        Optional<BlockEntity> anchor = anchorEntity(player.level(), shop)
                .filter(container -> FabricContainers.isSingleBlockContainer(container.getBlockState()));
        if (anchor.isEmpty() || !(anchor.get() instanceof Container container))
        {
            return false;
        }
        ExtraStock extra = extraStock(shop, anchor.get());
        if (!extra.isReadable())
        {
            FabricText.send(player, lang.chat("shops.extra-slots-newer"));
            return false;
        }
        Container both = new CompoundContainer(container, extra);
        String titleKey = FabricContainers.isShulkerBox(anchor.get().getBlockState())
                ? "menu.titles.large-shulker-box"
                : "menu.titles.large-barrel";
        player.openMenu(new SimpleMenuProvider((containerId, inventory, opener) -> ChestMenu.sixRows(containerId, inventory, both),
                FabricText.chat(lang.text(titleKey, "owner", shop.ownerName()))));
        return true;
    }

    /** Closes every large container view open on {@code container}. */
    private void closeStockViews(MinecraftServer server, BlockEntity container)
    {
        ExtraStock extra = extraStocks.get(container);
        if (extra == null)
        {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers())
        {
            if (player.containerMenu instanceof ChestMenu menu && menu.getContainer() instanceof CompoundContainer both
                    && both.contains(extra))
            {
                player.closeContainer();
            }
        }
    }

    /** Whether a large container's extra slots hold nothing; a shop that isn't one always does. */
    boolean extraStockEmpty(Level level, Shop<ItemStack> shop)
    {
        if (!shop.largeStock())
        {
            return true;
        }
        return anchorEntity(level, shop)
                .filter(container -> FabricContainers.isSingleBlockContainer(container.getBlockState()))
                .map(container -> extraStock(shop, container).holdsNothing())
                .orElse(true);
    }

    /** Drops a large container's extra slots where it was broken. {@code container} is the broken block's entity. */
    void dropExtraStock(MinecraftServer server, Level level, Shop<ItemStack> shop, BlockPos pos, BlockState state,
            BlockEntity container)
    {
        if (!shop.largeStock() || container == null || !FabricContainers.isSingleBlockContainer(state)
                || !anchor(level, shop).map(pos::equals).orElse(false))
        {
            return;
        }
        // Nobody may keep putting items into slots that are about to be dropped.
        closeStockViews(server, container);
        ExtraStock extra = extraStocks.containsKey(container) ? extraStocks.remove(container) : extraStock(shop, container);
        extraStocks.remove(container);
        Containers.dropContents(level, pos, extra);
        if (extra.holdsUnreadable())
        {
            logger.warn("The large barrel of shop {} at {} was broken while holding items this server can't read; "
                    + "they were lost with it.", shop.id(), shop.location());
        }
    }
}
