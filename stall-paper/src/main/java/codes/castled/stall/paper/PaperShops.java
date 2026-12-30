package codes.castled.stall.paper;

import codes.castled.stall.config.CustomBlockSpec;
import codes.castled.stall.config.StallConfig;
import codes.castled.stall.config.StallLang;
import codes.castled.stall.menu.OfferEditor;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.paper.custom.CustomBlocks;
import codes.castled.stall.shop.PlayerOverrides;
import codes.castled.stall.shop.PlayerSettings;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.menu.Management;
import codes.castled.stall.shop.ShopAnchor;
import codes.castled.stall.shop.ShopLimits;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.shop.StallSigns;
import codes.castled.stall.shop.ShopRegistry;
import codes.castled.stall.shop.ShopViewers;
import codes.castled.stall.shop.TokenReturns;
import codes.castled.stall.shop.TokenWallet;
import codes.castled.stall.shop.Tokens;
import codes.castled.stall.store.ShopPersistence;
import codes.castled.stall.store.StoreLog;
import codes.castled.stall.trade.ClickThrottle;
import codes.castled.stall.trade.SlotChange;
import codes.castled.stall.trade.SlotInventory;
import codes.castled.stall.trade.TradePlan;
import codes.castled.stall.trade.TradePlanner;
import codes.castled.stall.menu.MarketExtension;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The server's shops and everything that happens to them: making and removing them, opening their menus,
 * checking a menu is still valid, editing offers and carrying out trades. World and inventory operations run on their owning server region.
 */
final class PaperShops
{
    /** Buy clicks closer together than this are taken as an accidental double click. */
    private static final long BUY_COOLDOWN_TICKS = 4;

    /** Holding right-click repeats it every 4 ticks; the token hint goes out at most this often. */
    private static final long TOKEN_HINT_COOLDOWN_TICKS = 60;

    /**
     * How far from the barrel a shop menu stays open, matching vanilla's container reach: the block
     * interaction range of 4.5 plus vanilla's allowance of 4, measured to the barrel's center.
     */
    private static final double MAX_DISTANCE_SQUARED = 9.0 * 9.0;

    private final Plugin plugin;
    private final StallSigns signs = new StallSigns();
    private final PaperCases cases = new PaperCases(this);
    private final PaperSignViews signViews = new PaperSignViews(this);

    private final ShopRegistry<ItemStack> registry = new ShopRegistry<>();
    private final TradePlanner<ItemStack> planner = new TradePlanner<>(PaperStackRules.INSTANCE);
    private final OfferEditor<ItemStack> editor = new OfferEditor<>(PaperStackRules.INSTANCE);
    private final ClickThrottle throttle = new ClickThrottle(BUY_COOLDOWN_TICKS);
    private final ClickThrottle tokenHints = new ClickThrottle(TOKEN_HINT_COOLDOWN_TICKS);
    private final ShopViewers<StallMenu> viewers = new ShopViewers<>();
    volatile codes.castled.stall.menu.Presentation presentation = codes.castled.stall.menu.Presentation.DEFAULT;
    private final TokenReturns tokenReturns = new TokenReturns();
    private final Set<UUID> buyerPreview = ConcurrentHashMap.newKeySet();
    /** Large barrels' 54-slot stock views, by viewer. */
    private final Map<UUID, StockView> stockViews = new ConcurrentHashMap<>();
    private volatile StallConfig config = StallConfig.defaults();
    private volatile StallLang lang = StallLang.defaults();
    private ShopPersistence<ItemStack> persistence;
    private PaperExtraStock extraStock;
    private PaperCustomStock customStock;
    private final PlayerOverrides playerOverrides;
    private final PlayerSettings playerSettings;
    private final AtomicLong currentTick = new AtomicLong();
    private final SchedulerFacade scheduler;

    PaperShops(Plugin plugin)
    {
        this.plugin = plugin;
        this.scheduler = new SchedulerFacade(plugin);
        this.playerOverrides = new PlayerOverrides(plugin.getDataFolder().toPath().resolve("overrides.json"), storeLog());
        this.playerSettings = new PlayerSettings(plugin.getDataFolder().toPath().resolve(PlayerSettings.FILE_NAME),
                storeLog());
    }

    SchedulerFacade scheduler() { return scheduler; }

    StallConfig config() { return config; }

    StallLang lang() { return lang; }

    /** Loads or reloads {@code config.yml} and {@code lang.yml} from the plugin's folder. */
    void reloadConfig()
    {
        Path folder = plugin.getDataFolder().toPath();
        StoreLog log = storeLog();
        this.presentation = codes.castled.stall.menu.Presentation.load(folder);
        this.config = StallConfig.load(folder, log);
        this.lang = StallLang.load(folder, log);
        refreshOpenMenus();
        if (plugin instanceof StallPlugin stallPlugin)
        {
            stallPlugin.registerAliases();
        }
    }

    private StoreLog storeLog()
    {
        return new StoreLog()
        {
            @Override
            public void info(String message)
            {
                plugin.getLogger().info(message);
            }

            @Override
            public void warn(String message, Throwable error)
            {
                if (error == null)
                {
                    plugin.getLogger().warning(message);
                }
                else
                {
                    plugin.getLogger().log(Level.WARNING, message, error);
                }
            }
        };
    }

    /** A trade may touch both inventories only while this thread owns the player and the shop chunk. */
    boolean canAccess(Player player, Shop<ItemStack> shop)
    {
        if (!registry.isCurrent(shop) || !FoliaSupport.owns(player) || !player.isOnline()) return false;
        ShopLocation location = shop.location();
        World world = player.getWorld();
        return world.getKey().toString().equals(location.world())
                && FoliaSupport.owns(world, location.x() >> 4, location.z() >> 4);
    }

    private void close(StallMenu menu)
    {
        scheduler.entity(menu.viewer(), () ->
        {
            if (menu.viewer().getOpenInventory().getTopInventory() == menu.getInventory()) menu.viewer().closeInventory();
        });
    }

    /** Only the metadata scan is global. Reading a block is always scheduled on its own region. */
    void sweep()
    {
        for (Shop<ItemStack> shop : registry.all())
        {
            World world = Bukkit.getWorlds().stream().filter(loaded -> loaded.getKey().toString().equals(shop.location().world()))
                    .findFirst().orElse(null);
            if (world != null) scheduler.region(world, shop.location().x() >> 4, shop.location().z() >> 4, () -> reconcile(shop));
        }
    }

    void chunkLoaded(World world, int x, int z)
    {
        scheduler.afterChunkLoad(world, x, z, () -> registry.inChunk(world.getKey().toString(), x, z).forEach(this::reconcile));
    }

    void reconcile(Shop<ItemStack> shop)
    {
        if (!registry.isCurrent(shop)) return;
        Optional<Block> anchor = block(shop);
        if (anchor.isEmpty()) return; // Unloaded or foreign region: leave the record alone.
        Block block = anchor.get();
        ShopAnchor.Status status = ShopAnchor.inspect(true, PaperContainers.isSupported(block),
                PaperMarkers.marker(block), shop.id());
        if (status == ShopAnchor.Status.PAUSED && extraStock != null)
        {
            // A replacement barrel doesn't hold the old one's extra slots, just as it doesn't hold its items.
            extraStock.forget(shop.id());
        }
        if (status != ShopAnchor.Status.ORPHANED || !registry.isCurrent(shop)) return;
        if (extraStock != null) extraStock.forget(shop.id());
        closeStockViews(shop);
        synchronized (tokenReturns)
        {
            if (!tokenReturns.retire(shop, this::saveReturns) || !registry.remove(shop)) return;
            if (persistence != null) persistence.archiveShop(shop, tokenReturns, "container missing or owned by another shop");
        }
        extension(shop).ifPresent(market -> market.removed(shop));
        viewers.of(shop.id()).forEach(this::close);
        plugin.getLogger().info("Archived orphaned shop " + shop.id() + " at " + shop.location()
                + "; its owner can collect any returned token with /stall reclaim.");
    }

    /** A scheduler-driven clock, unaffected by time commands and available on both Spigot and Paper. */
    void tick()
    {
        long tick = currentTick.incrementAndGet();
        if (tick % 5 == 0) { closeInvalidMenus(); cases.tick(tick); }
        if (tick % Math.min(StallSigns.UPDATE_TICKS, config.signScrollStepTicks()) == 0) signViews.tick(tick);
        if (tick % config.menuRefreshTicks() == 0) refreshOpenMenus();
        if (tick % 200 == 0) sweep();
    }

    long currentTick()
    {
        return currentTick.get();
    }

    // --- Saving ------------------------------------------------------------------------------------

    /**
     * Loads the saved shops from {@code <world>/stall}, in the main world's own save folder so backups and
     * rollbacks keep shops and their barrels together. Runs on enable, once the worlds are loaded.
     */
    void startStorage()
    {
        reloadConfig();
        Path directory = levelDirectory().resolve("stall");
        PaperItemCodec items = new PaperItemCodec();
        extraStock = new PaperExtraStock(plugin, items);
        customStock = new PaperCustomStock(plugin, directory, items);
        if (!CombinedInventories.available())
        {
            plugin.getLogger().log(Level.WARNING, "Large barrels are unavailable on this server: their owners can't "
                    + "open the extra slots. Trades still use them.", CombinedInventories.failure());
        }
        persistence = new ShopPersistence<>(directory, items, storeLog());
        ShopPersistence.LoadReport report = persistence.load(registry, tokenReturns);
        plugin.getLogger().info("Loaded " + report.shops() + " shop(s) from " + directory + ".");
        if (report.quarantined() > 0 || report.fromNewerVersion() > 0)
        {
            plugin.getLogger().warning(report.quarantined() + " shop file(s) could not be loaded and were moved to "
                    + "shops/_broken; " + report.fromNewerVersion() + " were written by a newer version of Stall and "
                    + "left alone.");
        }
    }

    /** Writes every change still waiting. Runs on disable. */
    void stopStorage()
    {
        cases.clear();
        flushAllExtraStock();
        if (customStock != null)
        {
            customStock.flushAll();
        }
        if (persistence != null)
        {
            persistence.close();
            persistence = null;
        }
    }

    /**
     * The main world's save folder. Since Minecraft 26.1 every dimension, the overworld included, is saved
     * under {@code <world>/dimensions/<namespace>/<path>}, and Paper reports a world's folder as that
     * dimension folder, so the save folder is three levels up from the overworld's.
     */
    static Path levelDirectory()
    {
        Path overworld = Bukkit.getWorlds().getFirst().getWorldFolder().toPath().toAbsolutePath().normalize();
        Path dimension = Path.of("dimensions", "minecraft", "overworld");
        return overworld.endsWith(dimension) ? overworld.getParent().getParent().getParent() : overworld;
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

    /** The block at the shop's location, if its world and chunk are loaded. */
    Optional<Block> block(Shop<ItemStack> shop)
    {
        ShopLocation location = shop.location();
        NamespacedKey key = NamespacedKey.fromString(location.world());
        World world = key == null ? null : Bukkit.getWorlds().stream()
                .filter(loaded -> loaded.getKey().equals(key)).findFirst().orElse(null);
        if (world == null || !FoliaSupport.owns(world, location.x() >> 4, location.z() >> 4)
                || !world.isChunkLoaded(location.x() >> 4, location.z() >> 4))
        {
            return Optional.empty();
        }
        return Optional.of(world.getBlockAt(location.x(), location.y(), location.z()));
    }

    /**
     * Whether the barrel at the shop's location carries the shop's marker. A shop whose barrel doesn't is
     * paused: it doesn't trade until its owner reactivates it.
     */
    boolean isActive(Shop<ItemStack> shop)
    {
        return block(shop).map(block -> PaperMarkers.carries(block, shop)).orElse(false);
    }

    /**
     * Stamps the shop's marker back on its barrel after the barrel lost it: after a crash rolled the world
     * back, a switch between Paper and Fabric, or the barrel being replaced. Protection plugins have
     * already allowed the owner's click by the time this runs.
     */
    void reactivate(Player player, Shop<ItemStack> shop)
    {
        if (!canAccess(player, shop)) return;
        Optional<Block> anchor = block(shop).filter(PaperContainers::isSupported);
        if (anchor.isEmpty()) return;
        Block block = anchor.get();
        if (extraStock != null) extraStock.forget(shop.id());
        PaperMarkers.stamp(block, shop);
        shop.setContainer(PaperContainers.id(block));
        save(shop);
        BukkitItems.send(player, lang.chat("shops.reactivated", "container", lang.container(shop.container())));
        scheduler.laterEntity(player, () ->
        {
            if (player.isOnline() && registry.isCurrent(shop))
            {
                openOwnerMenu(player, shop);
            }
        });
    }

    ShopRegistry<ItemStack> registry()
    {
        return registry;
    }

    PaperExtraStock extraStock()
    {
        return extraStock;
    }

    TradePlanner<ItemStack> planner()
    {
        return planner;
    }

    OfferEditor<ItemStack> editor()
    {
        return editor;
    }

    static ShopLocation locate(Block block)
    {
        return new ShopLocation(block.getWorld().getKey().toString(), block.getX(), block.getY(), block.getZ());
    }

    /** The shop at {@code block}, which may be either half of a double chest shop. */
    Optional<Shop<ItemStack>> shopAt(Block block)
    {
        Optional<Shop<ItemStack>> shop = registry.at(locate(block));
        if (shop.isPresent() || !PaperContainers.isSupported(block, config))
        {
            return shop;
        }
        return PaperContainers.connected(block).flatMap(half -> registry.at(locate(half)));
    }

    /**
     * Where a shop's stock is: its container's live inventory, a double chest's covering both halves, and
     * for a large barrel its extra slots after the barrel's own. Empty if its chunk is unloaded or the
     * container is gone.
     */
    Optional<PaperStock> stock(Shop<ItemStack> shop)
    {
        Optional<Block> anchor = block(shop);
        if (anchor.isEmpty())
        {
            return Optional.empty();
        }
        Block block = anchor.get();
        Optional<CustomBlockSpec> customSpec = CustomBlocks.findSpec(block, config);
        if (customSpec.isPresent() && customStock != null)
        {
            Inventory customInv = customStock.inventory(shop, block, customSpec.get());
            return Optional.of(PaperStock.of(customInv));
        }
        Optional<Inventory> inventory = PaperContainers.inventory(block);
        if (inventory.isEmpty())
        {
            return Optional.empty();
        }
        if (shop.largeStock() && extraStock != null && PaperContainers.isSingleBlockContainer(block))
        {
            Inventory extra = extraStock.inventory(shop, block);
            if (extra != null)
            {
                return Optional.of(new PaperStock(List.of(inventory.get(), extra), true));
            }
        }
        return Optional.of(PaperStock.of(inventory.get()));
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

    int shopLimit(Permissible player)
    {
        if (player instanceof Player online)
        {
            java.util.OptionalInt override = playerOverrides.limitOverride(online.getUniqueId());
            if (override.isPresent())
            {
                return override.getAsInt();
            }
        }
        StallConfig current = config;
        return ShopLimits.limitFor(path -> player.hasPermission("stall." + path),
                current.defaultShopLimit(), current.maxLimitTier());
    }

    int playerLimit(UUID playerId, Permissible permissible)
    {
        java.util.OptionalInt override = playerOverrides.limitOverride(playerId);
        if (override.isPresent())
        {
            return override.getAsInt();
        }
        if (permissible != null)
        {
            return shopLimit(permissible);
        }
        return config.defaultShopLimit();
    }

    int maxOffers(UUID playerId, Permissible permissible)
    {
        java.util.OptionalInt override = playerOverrides.offersOverride(playerId);
        if (override.isPresent())
        {
            return Math.clamp(override.getAsInt(), 1, Shop.MAX_OFFERS);
        }
        if (permissible != null)
        {
            return ShopLimits.offersFor(path -> permissible.hasPermission("stall." + path), config.maxOffers());
        }
        return config.maxOffers();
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
    void tokenHint(Player player)
    {
        String hint = lang.chat("shops.token-hint");
        if (!hint.isEmpty() && tokenHints.tryAcquire(player.getUniqueId(), currentTick()))
        {
            BukkitItems.send(player, hint);
        }
    }

    PaperCustomStock customStock()
    {
        return customStock;
    }

    String describeLimit(int limit)
    {
        return lang.limit(limit);
    }

    // --- Making and removing shops ----------------------------------------------------------------

    void beginSign(Player player, Block sign)
    {
        if (registry.atSign(locate(sign)).isPresent()) return;
        boolean canCreate = config.signCreation()
                && player.hasPermission("stall.create.sign") && player.hasPermission("stall.create");
        boolean canRelink = config.signDisplay() && hasAdjacentOwnedShop(player, sign);
        if (!canCreate && !canRelink)
        {
            if (config.signCreation()) BukkitItems.send(player, lang.chat("shops.sign-permission"));
            return;
        }
        signs.begin(player.getUniqueId(), locate(sign));
        BukkitItems.send(player, lang.chat("shops.sign-adjacent"));
    }

    private boolean hasAdjacentOwnedShop(Player player, Block sign)
    {
        boolean admin = player.hasPermission("stall.admin");
        for (var face : new org.bukkit.block.BlockFace[] {
                org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH,
                org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST,
                org.bukkit.block.BlockFace.UP, org.bukkit.block.BlockFace.DOWN})
        {
            Block neighbor = sign.getRelative(face);
            if (!FoliaSupport.owns(neighbor.getWorld(), neighbor.getX() >> 4, neighbor.getZ() >> 4)) continue;
            var shop = shopAt(neighbor);
            if (shop.isPresent() && (shop.get().isOwner(player.getUniqueId()) || admin)) return true;
        }
        return false;
    }

    boolean relinkSign(Player player, Shop<ItemStack> shop, Block container)
    {
        if (!config.signDisplay() && !config.signCreation()) return false;
        ShopLocation pos = signs.takeAdjacent(player.getUniqueId(), locate(container));
        if (pos == null)
        {
            var connected = PaperContainers.connected(container);
            if (connected.isPresent()) pos = signs.takeAdjacent(player.getUniqueId(), locate(connected.get()));
        }
        if (pos == null) return false;
        Block sign = PaperSignViews.loadedBlock(container.getWorld(), pos);
        if (sign == null || !PaperSignViews.isStallSign(sign)
                || registry.atSign(pos).filter(other -> other != shop).isPresent())
        {
            BukkitItems.send(player, lang.chat("shops.sign-invalid"));
            return true;
        }
        if (registry.setSign(shop, pos))
        {
            save(shop);
            BukkitItems.send(player, lang.chat("shops.sign-linked"));
        }
        return true;
    }

    void unlinkSign(Block sign)
    {
        registry.atSign(locate(sign)).ifPresent(shop ->
        {
            if (registry.clearSign(shop)) save(shop);
        });
    }

    boolean finishSign(Player player, Block container)
    {
        if (!config.signCreation()) return false;
        Block anchor = container;
        ShopLocation pos = signs.takeAdjacent(player.getUniqueId(), locate(anchor));
        if (pos == null)
        {
            var connected = PaperContainers.connected(container);
            if (connected.isPresent())
            {
                anchor = connected.get();
                pos = signs.takeAdjacent(player.getUniqueId(), locate(anchor));
            }
        }
        if (pos == null) return false;
        Block sign = PaperSignViews.loadedBlock(container.getWorld(), pos);
        if (!player.hasPermission("stall.create.sign"))
        {
            BukkitItems.send(player, lang.chat("shops.sign-permission"));
        }
        else if (sign == null || !PaperSignViews.isStallSign(sign) || registry.atSign(pos).isPresent())
        {
            BukkitItems.send(player, lang.chat("shops.sign-invalid"));
        }
        else
        {
            create(player, anchor, pos);
        }
        return true;
    }

    Optional<Shop<ItemStack>> shopAtSign(Block sign)
    {
        return registry.atSign(locate(sign)).filter(shop -> PaperSignViews.isStallSign(sign));
    }

    boolean useShopSign(Player player, Block sign)
    {
        var found = shopAtSign(sign);
        if (found.isEmpty()) return false;
        var shop = found.get();
        reconcile(shop);
        if (!registry.isCurrent(shop)) return false;
        if (!isActive(shop)) BukkitItems.send(player, lang.chat("shops.paused"));
        else if (!isPreviewing(player.getUniqueId()) && (shop.isOwner(player.getUniqueId()) || player.hasPermission("stall.admin")))
            openOwnerMenu(player, shop);
        else if (player.hasPermission("stall.use")) openBuyerMenu(player, shop);
        else BukkitItems.send(player, lang.chat("shops.no-use-permission"));
        return true;
    }

    void clearSignViews() { signViews.clear(); }

    /**
     * Turns the container at {@code block} into {@code player}'s shop with the token in their main hand,
     * then opens the owner menu. Protection plugins have already allowed the click by the time this runs.
     */
    void create(Player player, Block block)
    {
        create(player, block, null);
    }

    private void create(Player player, Block block, ShopLocation sign)
    {
        if (!FoliaSupport.owns(player) || !FoliaSupport.owns(block.getWorld(), block.getX() >> 4, block.getZ() >> 4)) return;
        StallConfig current = config;
        StallLang messages = lang;
        if (!player.hasPermission("stall.create"))
        {
            BukkitItems.send(player, messages.chat("shops.no-create-permission"));
            return;
        }
        if (current.isWorldDisabled(block.getWorld().getKey().toString(), block.getWorld().getName()))
        {
            BukkitItems.send(player, messages.chat("shops.disabled-world"));
            return;
        }
        String containerId = PaperContainers.id(block);
        String name = messages.container(containerId);
        Optional<CustomBlockSpec> customSpec = CustomBlocks.findSpec(block, current);
        if (customSpec.isEmpty() && !current.isContainerAllowed(containerId))
        {
            BukkitItems.send(player, messages.chat("shops.container-disabled", "container", name));
            return;
        }
        if (customSpec.isEmpty() && PaperContainers.connected(block).isPresent() && !current.doubleChestsAllowed())
        {
            BukkitItems.send(player, messages.chat("shops.double-chest-disabled"));
            return;
        }
        int limit = shopLimit(player);
        long owned = registry.countOwnedBy(player.getUniqueId());
        if (owned >= limit)
        {
            BukkitItems.send(player, limit == 0
                    ? messages.chat("shops.cannot-own")
                    : messages.chat("shops.limit-reached",
                            "owned", String.valueOf(owned), "limit", String.valueOf(limit)));
            return;
        }
        if (customSpec.isEmpty() && PaperContainers.inventory(block).isEmpty())
        {
            BukkitItems.send(player, messages.chat("shops.chest-half-unavailable"));
            return;
        }
        if (customSpec.isEmpty() && PaperContainers.hasUnopenedLoot(block))
        {
            BukkitItems.send(player, messages.chat("shops.unopened-loot", "container", name));
            return;
        }

        boolean consumed = sign == null && (player.getGameMode() != GameMode.CREATIVE || current.consumeTokenInCreative());
        Shop<ItemStack> shop = new Shop<>(UUID.randomUUID(), player.getUniqueId(), player.getName(), locate(block), consumed);
        shop.setContainer(containerId);
        if (sign != null) shop.setSign(sign);
        boolean large = customSpec.isEmpty() && grantLargeStock(player, shop, block);
        registry.add(shop);
        PaperMarkers.stamp(block, shop);
        save(shop);
        if (consumed)
        {
            ItemStack token = player.getInventory().getItemInMainHand();
            token.setAmount(token.getAmount() - 1);
            player.getInventory().setItemInMainHand(token.getAmount() > 0 ? token : null);
        }
        BukkitItems.send(player, messages.chat(large ? "shops.created-large" : "shops.created", "container", name));
        // Opening an inventory from the interact event itself is fine, but wait a tick so the click is done.
        scheduler.laterEntity(player, () ->
        {
            if (player.isOnline() && registry.isCurrent(shop))
            {
                openOwnerMenu(player, shop);
            }
        });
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
     * @param broken the block the actor broke, or {@code null} if the shop was removed with a command
     */
    TokenReturn remove(Shop<ItemStack> shop, Player actor, Block broken)
    {
        if (locked(shop) || actor != null && !canAccess(actor, shop)) return TokenReturn.NONE;
        if (!registry.isCurrent(shop) || !tokenReturns.retire(shop, this::saveReturns)) return TokenReturn.NONE;
        if (!registry.remove(shop)) return TokenReturn.NONE;
        extension(shop).ifPresent(market -> market.removed(shop));
        cases.remove(shop.id());
        if (persistence != null)
        {
            persistence.deleteShop(shop);
        }
        for (StallMenu menu : viewers.of(shop.id()))
        {
            close(menu);
        }
        closeStockViews(shop);
        if (extraStock != null) extraStock.forget(shop.id());
        // A container left standing becomes an ordinary one again: after a command, or when one half of a
        // double chest was broken and the other half carries the marker.
        block(shop).filter(block -> !block.equals(broken) && PaperMarkers.carries(block, shop))
                .ifPresent(PaperMarkers::clear);
        if (!shop.tokenConsumed())
        {
            return TokenReturn.NONE;
        }
        boolean byOwner = actor != null && shop.isOwner(actor.getUniqueId());
        Player owner = Bukkit.getPlayer(shop.owner());
        if (owner == null) return TokenReturn.OWED;
        if (!FoliaSupport.owns(owner)) {
            scheduler.entity(owner, () -> {
                if (owner.isOnline()) {
                    int n = deliver(owner, 1);
                    BukkitItems.send(owner, lang.chat(n == 1 ? "shops.removed-notify" : "shops.removed-pending",
                            "location", shop.location().toString()));
                }
            });
            return TokenReturn.OWED;
        }
        int inserted = deliver(owner, 1);
        if (!byOwner)
        {
            BukkitItems.send(owner, lang.chat(inserted == 1 ? "shops.removed-at-notify" : "shops.removed-pending", "location", shop.location().toString()));
        }
        return inserted == 1 ? TokenReturn.GIVEN : TokenReturn.OWED;
    }

    ItemStack createToken(int count)
    {
        return PaperTokens.create(count, config, lang);
    }

    int tokensOwed(UUID id) { return tokenReturns.owed(id); }

    boolean grant(UUID id, int count, String event) {
        return tokenReturns.grant(id,count,event,this::saveReturns);
    }

    void award(UUID id, int count) {
        tokenReturns.award(id, count, this::saveReturns);
    }

    int giveTokens(Player player, int count) {
        award(player.getUniqueId(), count);
        return deliver(player, count);
    }

    int pending(Player player) {
        return tokenReturns.reconcile(player.getUniqueId(), wallet(player).receipt());
    }

    int reclaimTokens(Player player) { return deliver(player, Integer.MAX_VALUE); }

    int deliver(Player player, int limit) {
        TokenWallet<ItemStack> wallet = wallet(player);
        int given = tokenReturns.deliver(player.getUniqueId(), wallet, limit, this::saveReturns);
        int pending = tokensOwed(player.getUniqueId());
        if (pending > 0) BukkitItems.send(player, lang.chat("commands.reclaim.pending", "count", String.valueOf(pending)));
        if (given > 0) player.updateInventory();
        return given;
    }

    private TokenWallet<ItemStack> wallet(Player player) {
        ItemStack token = createToken(1);
        return new TokenWallet<>() {
            protected ItemStack item(int slot) { return player.getInventory().getItem(slot); }
            protected void set(int slot, ItemStack stack) { player.getInventory().setItem(slot, stack); }
            protected int maximum() { return Math.min(token.getMaxStackSize(), player.getInventory().getMaxStackSize()); }
            private final org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString("stall:tokens_received");
            public long receipt() { return player.getPersistentDataContainer().getOrDefault(key, org.bukkit.persistence.PersistentDataType.LONG, 0L); }
            protected void record(long n) { player.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.LONG, n); }
            protected boolean available() { return player.isOnline() && !player.isDead() && FoliaSupport.owns(player); }
            protected int count(ItemStack item) { return item == null || item.getType().isAir() ? 0 : item.getAmount(); }
            protected boolean matches(ItemStack item) { return token.isSimilar(item); }
            protected ItemStack stack(int n) { ItemStack copy = token.clone(); copy.setAmount(n); return copy; }
        };
    }

    // --- Menus --------------------------------------------------------------------------------------

    final Map<String, MarketExtension<Player, ItemStack>> extensions = new java.util.HashMap<>();

    Optional<MarketExtension<Player, ItemStack>> extension(Shop<ItemStack> shop) {
        return Optional.ofNullable(extensions.get(shop.appearance().type()));
    }

    boolean locked(Shop<ItemStack> shop) {
        return !shop.trades() && extension(shop).map(market -> market.locked(shop)).orElse(true);
    }

    List<Offer<ItemStack>> selling(Shop<ItemStack> shop) {
        return MarketExtension.selling(shop, extensions.get(shop.appearance().type()));
    }

    void editPrice(OwnerMenu menu, UUID offer) {
        int revision = menu.revision();
        Player player = menu.viewer();
        scheduler.laterEntity(player, () -> {
            if (player.getOpenInventory().getTopInventory() != menu.getInventory()
                    || menu.shop().revision() != revision || !mayManage(player, menu.shop())) return;
            extension(menu.shop()).ifPresent(market -> market.editPrice(player, menu.shop(), offer));
        });
    }

    void openOffers(Player player, Shop<ItemStack> shop) {
        if (mayManage(player, shop)) open(player, new OwnerMenu(this, player, shop));
    }

    boolean mayManage(Player player, Shop<ItemStack> shop) {
        if (!canAccess(player, shop) || !isActive(shop) || locked(shop) || !player.isOnline()
                || !(shop.isOwner(player.getUniqueId()) || player.hasPermission("stall.admin"))) return false;
        var pos = shop.location();
        return player.getEyeLocation().distanceSquared(new org.bukkit.Location(player.getWorld(),
                pos.x()+0.5, pos.y()+0.5, pos.z()+0.5)) <= MAX_DISTANCE_SQUARED;
    }
    private boolean customize(Player p) {
        return presentation.customize() && p.hasPermission("stall.display");
    }
    List<Management.Control> controls(Player player, Shop<ItemStack> shop) {
        var buttons = Management.controls(shop, customize(player));
        for (var extension : extensions.values()) {
            if (extension.available(player)) buttons.addAll(extension.controls(player, shop));
        }
        return buttons;
    }
    void openBuyerMenu(Player player, Shop<ItemStack> shop) {
        if (!canAccess(player, shop)) return;
        if (!shop.appearance().open() || locked(shop)) {
            BukkitItems.send(player, "§eThis shop is currently unavailable.");
            return;
        }
        open(player, new BuyerMenu(this, player, shop));
    }
    void openOwnerMenu(Player player, Shop<ItemStack> shop) {
        if (mayManage(player, shop)) open(player, new Dashboard(this, player, shop));
    }

    void dashboardClick(Dashboard menu, String action, int revision) {
        scheduler.laterEntity(menu.viewer(), () -> {
            if (menu.viewer().getOpenInventory().getTopInventory() != menu.getInventory() || menu.shop().revision() != revision) return;
            manage(menu.viewer(), menu.shop(), action);
        });
    }

    void manage(Player player, Shop<ItemStack> shop, String action) {
        if (!mayManage(player, shop)) return;
        if (!action.equals("restock") && !action.equals("dashboard")
                && controls(player, shop).stream().noneMatch(c -> c.action().equals(action))) return;
        var a = shop.appearance();
        switch (action) {
            case "status" -> shop.customize(a.toggle());
            case "glass" -> shop.customize(a.showcase());
            case "speed" -> shop.customize(a.speed());
            case "offers" -> { open(player, new OwnerMenu(this, player, shop)); return; }
            case "preview" -> {
                if (a.type().equals("trade")) open(player, new BuyerMenu(this, player, shop));
                else openBuyerMenu(player, shop);
                return;
            }
            case "stock", "dashboard" -> { open(player,new Dashboard(this,player,shop,action.equals("stock"))); return; }
            case "rename", "restock" -> {
                player.closeInventory();
                BukkitItems.send(player, action.equals("restock")
                        ? "§bRight-click your container without sneaking to restock it."
                        : "§bLook at your shop and use /stall rename <name> or /stall rename - to reset.");
                return;
            }
            default -> {
                for (var extension : extensions.values()) {
                    if (extension.available(player) && extension.controls(player, shop).stream().anyMatch(c -> c.action().equals(action))) {
                        extension.manage(player, shop, action);
                        break;
                    }
                }
                return;
            }
        }
        edited(shop);
    }

    private void open(Player player, StallMenu menu)
    {
        player.openInventory(menu.getInventory());
        // Another plugin may have cancelled the opening; only a menu that is really open is tracked.
        if (player.getOpenInventory().getTopInventory() == menu.getInventory())
        {
            viewers.add(menu.shop().id(), menu);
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
    boolean stillValid(StallMenu menu)
    {
        Shop<ItemStack> shop = menu.shop();
        Player player = menu.viewer();
        if (!(menu instanceof BuyerMenu) && !mayManage(player, shop)) return false;
        if (!canAccess(player, shop) || stock(shop).isEmpty() || !isActive(shop) || locked(shop))
        {
            return false;
        }
        ShopLocation location = shop.location();
        if (!player.getWorld().getKey().toString().equals(location.world()))
        {
            return false;
        }
        Block block = player.getWorld().getBlockAt(location.x(), location.y(), location.z());
        return player.getEyeLocation().distanceSquared(block.getLocation().add(0.5, 0.5, 0.5)) <= MAX_DISTANCE_SQUARED;
    }

    /**
     * Closes menus that are no longer valid. Vanilla does this for its own containers every tick; a
     * plugin inventory has to be checked by the plugin.
     */
    void closeInvalidMenus()
    {
        for (StallMenu menu : viewers.all())
        {
            scheduler.entity(menu.viewer(), () ->
            {
                if (!stillValid(menu)) close(menu);
            });
        }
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

    /**
     * Closes every shop menu, so none outlives the plugin that cancels its clicks, and every large barrel
     * view, so none outlives the plugin that saves its extra slots.
     */
    void closeAll()
    {
        for (StallMenu menu : viewers.all())
        {
            close(menu);
        }
        stockViews.values().stream().map(StockView::shop).distinct().forEach(this::closeStockViews);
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
    void edited(Shop<ItemStack> shop)
    {
        save(shop);
        refresh(shop);
    }

    /** Redraws a menu, or reopens it next tick if the offers now need a different number of rows. */
    private void update(StallMenu menu)
    {
        scheduler.entity(menu.viewer(), () -> updateOwned(menu));
    }

    private void updateOwned(StallMenu menu)
    {
        if (!stillValid(menu))
        {
            close(menu);
            return;
        }
        if (menu.wantedRows() == menu.rows())
        {
            menu.render();
        }
        else if (menu.claimReopen())
        {
            // Opening an inventory inside the click that caused this is unsafe, so it waits a tick.
            scheduler.laterEntity(menu.viewer(), () -> reopen(menu));
        }
    }

    /** Replaces a menu with a fresh one of the right size, moving whatever the player holds on the cursor. */
    private void reopen(StallMenu menu)
    {
        Player player = menu.viewer();
        if (player.getOpenInventory().getTopInventory() != menu.getInventory() || !stillValid(menu))
        {
            return;
        }
        ItemStack cursor = player.getItemOnCursor();
        player.setItemOnCursor(null);
        open(player, menu instanceof OwnerMenu
                ? new OwnerMenu(this, player, menu.shop())
                : new BuyerMenu(this, player, menu.shop()));
        if (!BukkitItems.isEmpty(cursor))
        {
            player.setItemOnCursor(cursor);
        }
    }

    void forget(UUID player)
    {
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
        Player player = menu.viewer();
        StallConfig current = config;
        StallLang messages = lang;
        if (!throttle.tryAcquire(player.getUniqueId(), currentTick(), current.buyCooldownTicks()))
        {
            return;
        }
        Shop<ItemStack> shop = menu.shop();
        if (!player.hasPermission("stall.use") || !shop.appearance().open()) return;
        // Closing an inventory inside its own click event is unsafe; closeInvalidMenus closes it shortly.
        if (!stillValid(menu))
        {
            return;
        }
        if (menu.revision() != shop.revision())
        {
            menu.render();
            BukkitItems.send(player, messages.chat("trades.shop-changed"));
            return;
        }
        if (!shop.trades())
        {
            extension(shop).filter(market -> market.available(player))
                    .ifPresent(market -> market.buy(player, shop, menu.revision(), offerId));
            return;
        }
        Optional<Offer<ItemStack>> offer = shop.offer(offerId);
        Optional<PaperStock> stock = stock(shop);
        if (offer.isEmpty() || stock.isEmpty())
        {
            return;
        }

        TradePlan<ItemStack> plan = planner.plan(offer.get(), 1, buyerSlots(player), stock.get().slots());
        switch (plan)
        {
            case TradePlan.Failure<ItemStack> failure ->
                    BukkitItems.send(player, messages.tradeFailure(failure.reason()));
            case TradePlan.Success<ItemStack> success ->
            {
                commit(player.getInventory(), success.buyerChanges());
                stock.get().commit(success.stockChanges());
                block(shop).ifPresent(block ->
                {
                    if (customStock != null && CustomBlocks.isSupportedCustomBlock(block, current))
                    {
                        customStock.markDirty(shop);
                        customStock.flush(shop, block);
                    }
                    else if (stock.get().large() && extraStock != null)
                    {
                        extraStock.markDirty(shop);
                        extraStock.flush(shop, block);
                    }
                });
                if (playerSettings.shows(player.getUniqueId(), PlayerSettings.Message.PURCHASES))
                {
                    BukkitItems.send(player, messages.chat("trades.complete"));
                }
                if (current.notifyOwnerOnSale() && !shop.isOwner(player.getUniqueId())
                        && playerSettings.shows(shop.owner(), PlayerSettings.Message.SALES))
                {
                    Player owner = Bukkit.getPlayer(shop.owner());
                    if (owner != null)
                    {
                        String buyerName = player.getName();
                        String location = shop.location().toString();
                        scheduler.entity(owner, () ->
                        {
                            if (owner.isOnline())
                            {
                                BukkitItems.send(owner, lang.chat("trades.owner-sold",
                                        "buyer", buyerName, "location", location));
                            }
                        });
                    }
                }
            }
        }
        refresh(shop);
    }

    static SlotInventory<ItemStack> buyerSlots(Player player)
    {
        PlayerInventory inventory = player.getInventory();
        return SlotInventory.playerStorage(copies(inventory.getStorageContents()), PaperStackRules.INSTANCE,
                inventory.getMaxStackSize());
    }

    /** Inventories hand out live mirrors of their stacks, so the planner gets clones. */
    private static List<ItemStack> copies(ItemStack[] stacks)
    {
        List<ItemStack> copies = new ArrayList<>(stacks.length);
        for (ItemStack stack : stacks)
        {
            copies.add(stack == null ? null : stack.clone());
        }
        return copies;
    }

    /** Writes a plan's changes. Slots 0 to 35 of a player's inventory are its storage slots, as planned. */
    private static void commit(Inventory inventory, List<SlotChange<ItemStack>> changes)
    {
        for (SlotChange<ItemStack> change : changes)
        {
            inventory.setItem(change.slot(), change.stack());
        }
    }

    // --- Large barrels ------------------------------------------------------------------------------

    /** A large barrel's 54-slot view open for a player. */
    private record StockView(Shop<ItemStack> shop, Inventory inventory)
    {
    }

    /**
     * Turns on large stock for a barrel or shulker box shop whose owner has {@code stall.barrel.large} or
     * {@code stall.shulker.large}: at creation, and whenever they open the shop later, so shops they made
     * before getting the permission grow too. It is never turned off. Returns whether the shop has large stock.
     */
    boolean grantLargeStock(Player owner, Shop<ItemStack> shop, Block block)
    {
        if (!shop.largeStock() && CombinedInventories.available())
        {
            boolean grantBarrel = config.largeBarrelsAllowed() && PaperContainers.isBarrel(block)
                    && owner.hasPermission("stall.barrel.large");
            boolean grantShulker = config.largeShulkersAllowed() && PaperContainers.isShulkerBox(block)
                    && owner.hasPermission("stall.shulker.large");
            if (grantBarrel || grantShulker)
            {
                shop.enableLargeStock();
                save(shop);
            }
        }
        return shop.largeStock() && PaperContainers.isSingleBlockContainer(block);
    }

    /**
     * Opens a large container's stock for its owner: the container's own 27 slots on top and the extra 27 below,
     * in one vanilla menu whose slots are the live inventories. Protection plugins have already allowed
     * the click. Returns whether a view opened.
     */
    boolean openStock(Player player, Shop<ItemStack> shop)
    {
        Optional<Block> anchor = block(shop);
        if (!canAccess(player, shop) || anchor.isEmpty())
        {
            return false;
        }
        Block block = anchor.get();
        Optional<CustomBlockSpec> customSpec = CustomBlocks.findSpec(block, config);
        if (customSpec.isPresent() && customStock != null)
        {
            Inventory customInv = customStock.inventory(shop, block, customSpec.get());
            InventoryView view = player.openInventory(customInv);
            if (view == null || view.getTopInventory() != customInv)
            {
                return false;
            }
            stockViews.put(player.getUniqueId(), new StockView(shop, customInv));
            return true;
        }
        if (!PaperContainers.isSingleBlockContainer(block) || extraStock == null || !CombinedInventories.available())
        {
            return false;
        }
        Block container = block;
        Inventory extra = extraStock.inventory(shop, container);
        Optional<Inventory> own = PaperContainers.inventory(container);
        if (extra == null || own.isEmpty())
        {
            BukkitItems.send(player, lang.chat("shops.extra-slots-newer"));
            return false;
        }
        Inventory combined = CombinedInventories.of(own.get(), extra);
        InventoryView view = player.openInventory(combined);
        // Another plugin may have cancelled the opening; only a view that is really open is tracked.
        if (view == null || view.getTopInventory() != combined)
        {
            return false;
        }
        String titleKey = PaperContainers.isShulkerBox(container)
                ? "menu.titles.large-shulker-box"
                : "menu.titles.large-barrel";
        view.setTitle(lang.text(titleKey, "owner", shop.ownerName()));
        stockViews.put(player.getUniqueId(), new StockView(shop, combined));
        return true;
    }

    /** Whether {@code inventory} is the large barrel or custom stock view open for {@code player}. */
    boolean isStockView(Player player, Inventory inventory)
    {
        StockView view = stockViews.get(player.getUniqueId());
        return view != null && view.inventory() == inventory;
    }

    /**
     * Called for every click and drag in a stock view: changes are written back to
     * storage on the next tick, once the click has been applied.
     */
    void stockViewChanged(Player player)
    {
        StockView view = stockViews.get(player.getUniqueId());
        if (view == null)
        {
            return;
        }
        ShopLocation location = view.shop().location();
        World world = player.getWorld();
        if (customStock != null && block(view.shop()).map(b -> CustomBlocks.isSupportedCustomBlock(b, config)).orElse(false))
        {
            if (customStock.markDirty(view.shop()))
            {
                scheduler.region(world, location.x() >> 4, location.z() >> 4,
                        () -> block(view.shop()).ifPresent(b -> customStock.flush(view.shop(), b)));
            }
            return;
        }
        if (extraStock == null || !extraStock.markDirty(view.shop()))
        {
            return;
        }
        scheduler.region(world, location.x() >> 4, location.z() >> 4,
                () -> block(view.shop()).ifPresent(barrel -> extraStock.flush(view.shop(), barrel)));
    }

    void stockViewClosed(Player player, Inventory inventory)
    {
        StockView view = stockViews.get(player.getUniqueId());
        if (view != null && view.inventory() == inventory && stockViews.remove(player.getUniqueId(), view))
        {
            block(view.shop()).ifPresent(b ->
            {
                if (customStock != null && CustomBlocks.isSupportedCustomBlock(b, config))
                {
                    customStock.flush(view.shop(), b);
                }
                else if (extraStock != null)
                {
                    extraStock.markDirty(view.shop());
                    extraStock.flush(view.shop(), b);
                }
            });
        }
    }

    /**
     * Closes every large barrel view open on {@code shop}. Closing saves the view's extra slots, through
     * {@link #stockViewClosed}, before anything else happens to them.
     */
    private void closeStockViews(Shop<ItemStack> shop)
    {
        for (Map.Entry<UUID, StockView> open : stockViews.entrySet())
        {
            StockView view = open.getValue();
            if (view.shop() != shop)
            {
                continue;
            }
            Player viewer = Bukkit.getPlayer(open.getKey());
            if (viewer == null)
            {
                stockViews.remove(open.getKey(), view);
                continue;
            }
            scheduler.entity(viewer, () ->
            {
                if (viewer.getOpenInventory().getTopInventory() == view.inventory()) viewer.closeInventory();
                stockViews.remove(open.getKey(), view);
            });
        }
    }

    /** Whether a large container's extra slots hold nothing; a shop that isn't one always does. */
    boolean extraStockEmpty(Shop<ItemStack> shop)
    {
        if (!shop.largeStock() || extraStock == null)
        {
            return true;
        }
        return block(shop).filter(PaperContainers::isSingleBlockContainer).map(container -> extraStock.isEmpty(shop, container)).orElse(true);
    }

    /** Drops a large container or custom block's extra slots where it was broken, before the block goes. */
    void dropExtraStock(Shop<ItemStack> shop, Block broken)
    {
        if (shop.largeStock() && extraStock != null && PaperContainers.isSingleBlockContainer(broken)
                && block(shop).filter(broken::equals).isPresent())
        {
            // Nobody may keep putting items into slots that are about to be dropped.
            closeStockViews(shop);
            extraStock.dropContents(shop, broken);
        }
        if (customStock != null)
        {
            CustomBlocks.findSpec(broken, config).ifPresent(spec ->
            {
                closeStockViews(shop);
                customStock.dropContents(shop, broken, spec);
            });
        }
    }

    /** Writes back the extra slots of every large barrel in a chunk that is unloading. */
    void chunkUnloading(World world, int x, int z)
    {
        registry.inChunk(world.getKey().toString(), x,z).forEach(shop -> cases.remove(shop.id()));
        if (extraStock != null)
        {
            extraStock.unload(registry.inChunk(world.getKey().toString(), x, z), this::block);
        }
    }

    private void flushAllExtraStock()
    {
        if (extraStock == null)
        {
            return;
        }
        for (UUID id : extraStock.loadedShops())
        {
            registry.all().stream().filter(shop -> shop.id().equals(id)).findFirst()
                    .ifPresent(shop -> block(shop).ifPresent(barrel ->
                    {
                        extraStock.markDirty(shop);
                        extraStock.flush(shop, barrel);
                    }));
        }
    }
}
