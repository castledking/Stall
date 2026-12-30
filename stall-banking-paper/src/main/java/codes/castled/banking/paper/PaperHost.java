package codes.castled.banking.paper;

import codes.castled.banking.Banking;
import codes.castled.banking.Host;
import codes.castled.banking.Slots;
import codes.castled.stall.config.LegacyText;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.paper.PaperMarket;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.trade.StackRules;
import org.bukkit.*;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.function.Consumer;

final class PaperHost implements Host<Player, ItemStack> {
    final PaperMarket market;
    final PaperMenus menus;
    final HistoryDisplays history;
    private final BankingPlugin plugin;
    private final ItemCodec<ItemStack> codec;
    private final NamespacedKey card, receipt, upgrade;
    Banking<Player, ItemStack> bank;
    CustomItems items;

    PaperHost(BankingPlugin plugin, PaperMarket market, CustomItems items) {
        this.market = market;
        this.plugin = plugin;
        history = new HistoryDisplays(plugin);
        this.items = items;
        this.codec = market.codec();
        this.menus = new PaperMenus(plugin);
        card = new NamespacedKey(plugin, "card");
        upgrade = new NamespacedKey(plugin, "reader_upgrade");
        receipt = new NamespacedKey(plugin, "receipt");
    }

    @Override public StackRules<ItemStack> rules() { return market.rules(); }
    @Override public ItemCodec<ItemStack> codec() { return codec; }
    @Override public ItemStack icon(String id) { return new ItemStack(Objects.requireNonNull(Material.matchMaterial(id))); }
    @Override public String describe(ItemStack item) { return LegacyText.strip(market.describe(item)); }
    @Override public UUID id(Player player) { return player.getUniqueId(); }
    @Override public String name(Player player) { return player.getName(); }
    @Override public boolean present(Player player) {
        return player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR;
    }
    @Override public boolean allowed(Player player, String action) {
        return player.hasPermission("stall.banking." + action) && (!action.equals("buy") || player.hasPermission("stall.use"));
    }
    @Override public boolean admin(Player player) { return player.hasPermission("stall.admin"); }
    @Override public void tell(Player player, String message) { if (!message.isEmpty()) player.sendMessage(message); }
    @Override public void tell(UUID player, String message) {
        Player target = Bukkit.getPlayer(player);
        if (target != null) tell(target, message);
    }
    @Override public boolean freeHanded(Player player) {
        var inv = player.getInventory();
        var main = inv.getItemInMainHand();
        var off = inv.getItemInOffHand();
        return (main.isEmpty() || !main.getType().isBlock()) && (off.isEmpty() || !off.getType().isBlock());
    }
    @Override public Slots<ItemStack> bag(Player player) { return new PaperSlots(player, receipt); }
    @Override public Set<UUID> cards(Player player) {
        Set<UUID> ids = new HashSet<>();
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack == null || stack.getType() != items.card().getType() || !stack.hasItemMeta()) continue;
            String value = stack.getItemMeta().getPersistentDataContainer().get(card, PersistentDataType.STRING);
            if (value != null) {
                try { ids.add(UUID.fromString(value)); }
                catch (IllegalArgumentException ignored) { }
            }
        }
        return ids;
    }
    @Override public void giveCard(Player player, UUID id) {
        var item = items.card().clone();
        var meta = item.getItemMeta();
        meta.setDisplayName(bank.lang().text("card.name"));
        meta.setLore(bank.lang().lines("card.lore", "player", player.getName()));
        meta.getPersistentDataContainer().set(card, PersistentDataType.STRING, id.toString());
        item.setItemMeta(meta);
        int slot = player.getInventory().firstEmpty();
        if (slot < 0 || slot >= 36) throw new IllegalStateException("No free card slot");
        player.getInventory().setItem(slot, item);
    }

    static ShopLocation at(Block block) {
        return new ShopLocation(block.getWorld().getKey().toString(), block.getX(), block.getY(), block.getZ());
    }
    @Override public ShopLocation position(Player player) { return at(player.getLocation().getBlock()); }
    @Override public Collection<Shop<ItemStack>> shops() { return market.shops(); }
    @Override public boolean current(Shop<ItemStack> shop) { return market.current(shop); }
    @Override public List<Shop<ItemStack>> nearby(ShopLocation block, int radius) { return market.nearby(block, radius); }
    private Optional<Block> barrel(Shop<ItemStack> shop) {
        return shop.largeStock() ? Optional.empty() : market.anchor(shop).filter(block -> block.getType() == Material.BARREL);
    }
    @Override public boolean supported(Shop<ItemStack> shop) { return barrel(shop).isPresent(); }
    @Override public Optional<Slots<ItemStack>> stock(Shop<ItemStack> shop) {
        return barrel(shop).map(block -> new PaperSlots((Barrel) block.getState(), receipt));
    }
    // CraftBlock equality is based on position, which survives unloading. Never carry a receipt check
    // over to a new load of the chunk, even if the old CraftBlock hasn't been garbage collected yet.
    private record Region(UUID world, int x, int z) {}
    private final Map<Region, Object> loads = new HashMap<>();
    void unloaded(Chunk chunk) {
        loads.remove(new Region(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
    }
    @Override public Object loaded(Shop<ItemStack> shop) {
        return barrel(shop).map(block -> loads.computeIfAbsent(
                new Region(block.getWorld().getUID(), block.getX() >> 4, block.getZ() >> 4), key -> new Object()))
                .orElse(null);
    }
    @Override public int timesInStock(Shop<ItemStack> shop, Offer<ItemStack> offer) { return market.timesInStock(shop, offer); }
    @Override public boolean mayManage(Player player, Shop<ItemStack> shop) { return market.mayManage(player, shop); }
    @Override public void edited(Shop<ItemStack> shop) { market.edited(shop); }
    @Override public void openOffers(Player player, Shop<ItemStack> shop) { market.openOffers(player, shop); }
    @Override public Optional<Boolean> reader(ShopLocation block) {
        World world = Bukkit.getWorld(NamespacedKey.fromString(block.world()));
        if (world == null || !world.isChunkLoaded(block.x() >> 4, block.z() >> 4)) return Optional.empty();
        return Optional.of(items.matches(world.getBlockAt(block.x(), block.y(), block.z())));
    }
    @Override public Optional<String> blockId(ShopLocation at) {
        World world = Bukkit.getWorld(NamespacedKey.fromString(at.world()));
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) return Optional.empty();
        return Optional.of(world.getBlockAt(at.x(), at.y(), at.z()).getType().getKey().toString());
    }
    @Override public String upgradeTag(ItemStack item) {
        if (item.isEmpty() || !item.hasItemMeta()) return "";
        return item.getItemMeta().getPersistentDataContainer().getOrDefault(upgrade, PersistentDataType.STRING, "");
    }
    @Override public boolean holdsUpgrade(Player player, codes.castled.banking.BankConfig config) {
        if (!config.upgradesEnabled()) return false;
        var inv = player.getInventory();
        for (var item : List.of(inv.getItemInMainHand(), inv.getItemInOffHand())) {
            if (item.isEmpty()) continue;
            String id = item.getType().getKey().toString();
            if (config.upgrades().values().stream().anyMatch(t -> t.block().equals(id))) return true;
        }
        return false;
    }
    @Override public ItemStack upgradeItem(String name, codes.castled.banking.BankConfig.Upgrade tier, boolean special) {
        var stack = new ItemStack(Objects.requireNonNull(Material.matchMaterial(tier.block())));
        if (!special) return stack;
        var meta = stack.getItemMeta();
        String title = name.substring(0,1).toUpperCase(Locale.ROOT) + name.substring(1).replace('_', ' ');
        meta.setDisplayName(bank.lang().text("upgrade.name", "name", title));
        meta.setLore(bank.lang().lines("upgrade.lore", "radius", String.valueOf(tier.radius()), "max", String.valueOf(tier.maxStalls())));
        meta.getPersistentDataContainer().set(upgrade, PersistentDataType.STRING, name);
        meta.setEnchantmentGlintOverride(true);
        stack.setItemMeta(meta);
        return stack;
    }
    @Override public String readerName() { return items.name(); }
    @Override public void show(Player player, Panel<ItemStack> panel) {
        history.close(player);
        if (panel instanceof codes.castled.stall.menu.HistoryPanel<ItemStack> ledger) {
            try {
                history.open(player, ledger);
                return;
            } catch (RuntimeException | LinkageError error) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Using inventory history for this view", error);
            }
        }
        menus.open(player, panel);
    }
    @Override public void close(Player player) { player.closeInventory(); }
    @Override public void ask(Player player, List<String> lines, Consumer<String> answer) { menus.ask(player, lines, answer); }
}
