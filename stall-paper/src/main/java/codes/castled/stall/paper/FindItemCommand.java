package codes.castled.stall.paper;

import codes.castled.stall.config.LegacyText;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.offer.OfferItem;
import codes.castled.stall.shop.ItemSearch;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/** Both forms of search use the player's perspective. A coordinate resolves a current shop, never raw coordinates. */
final class FindItemCommand implements TabExecutor {
    private final PaperShops shops;
    private final ItemSearch<ItemStack> search = new ItemSearch<>(FindItemCommand::names);

    FindItemCommand(PaperShops shops) { this.shops = shops; }

    private static List<String> names(ItemStack item) {
        var names = new ArrayList<String>();
        names.add(item.getType().getKey().getKey());
        names.add(LegacyText.strip(BukkitItems.name(item)));
        var enchants = item.getItemMeta() instanceof EnchantmentStorageMeta book
                ? book.getStoredEnchants() : item.getEnchantments();
        enchants.forEach((enchant, level) -> {
            names.add(enchant.getKey().getKey());
            names.add(enchant.getKey().getKey() + " " + level);
        });
        return names;
    }

    private List<Offer<ItemStack>> offers(Shop<ItemStack> shop) {
        if (!shop.appearance().open() || shops.block(shop).isPresent() && !shops.isActive(shop)) return List.of();
        if (!shop.trades() && shops.extension(shop).filter(m -> m.closed(shop).isEmpty()).isEmpty()) return List.of();
        return shops.selling(shop);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!shops.config().findItem() || !sender.hasPermission("stall.finditem") || args.length == 0) return List.of();
        boolean buy = args[0].equalsIgnoreCase("buy");
        if (args.length > 1 && !buy && !args[0].equalsIgnoreCase("sell")) return List.of();
        var choices = args.length == 1 ? List.of("buy", "sell") : search.ids(shops.registry().all(), this::offers, buy);
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(id -> id.startsWith(prefix)).limit(80).toList();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        var lang = shops.lang();
        if (!shops.config().findItem() || !sender.hasPermission("stall.finditem")) {
            BukkitItems.send(sender, lang.chat("commands.no-permission"));
            return true;
        }
        if (args.length == 1 && sender instanceof Player player) {
            try {
                UUID id = UUID.fromString(args[0]);
                visit(player, id);
                return true;
            } catch (IllegalArgumentException ignored) { }
        }
        if (args.length < 2 || !(args[0].equalsIgnoreCase("buy") || args[0].equalsIgnoreCase("sell"))) {
            BukkitItems.send(sender, lang.chat("commands.finditem.usage"));
            return true;
        }
        boolean buy = args[0].equalsIgnoreCase("buy");
        String wanted = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).replaceAll("[§\\p{Cntrl}]", "").strip();
        ShopLocation from = sender instanceof Player p ? PaperShops.locate(p.getLocation().getBlock()) : null;
        var hits = search.find(shops.registry().all(), this::offers, buy, wanted, shop -> {
            var stock = shops.stock(shop).orElse(null);
            return offer -> stock == null ? ItemSearch.UNKNOWN : shops.planner().timesInStock(offer, stock.slots());
        }, from);
        String key = hits.isEmpty() ? (buy ? "none-buy" : "none-sell") : (buy ? "buy-header" : "sell-header");
        BukkitItems.send(sender, lang.chat("commands.finditem." + key, "item", wanted, "count", Integer.toString(hits.size())));
        int shown = Math.min(hits.size(), shops.config().findItemResults());
        for (var hit : hits.subList(0, shown)) show(sender, hit, from);
        if (shown < hits.size()) BukkitItems.send(sender, lang.text("commands.finditem.more", "count", Integer.toString(hits.size() - shown)));
        return true;
    }

    private static String items(List<OfferItem<ItemStack>> items) {
        return items.stream().map(i -> i.amount() + "× " + LegacyText.strip(BukkitItems.name(i.item()))).collect(Collectors.joining(" + "));
    }

    private void show(CommandSender sender, ItemSearch.Hit<ItemStack> hit, ShopLocation from) {
        var lang = shops.lang();
        var shop = hit.shop();
        var at = shop.location();
        String coords = lang.text(from != null && from.world().equals(at.world()) ? "commands.finditem.location"
                        : "commands.finditem.location-elsewhere", "x", "" + at.x(), "y", "" + at.y(), "z", "" + at.z(),
                "world", at.world().replaceFirst("^minecraft:", ""));
        String price = shops.extension(shop).flatMap(m -> m.price(hit.offer())).orElseGet(() -> items(hit.offer().costs().items()));
        String line = lang.text("commands.finditem.entry", "shop", shop.title(), "owner", shop.ownerName(),
                "get", items(hit.offer().rewards().items()), "pay", price, "stock", hit.left() < 0 ? ""
                        : hit.left() == 0 ? lang.text("commands.finditem.sold-out") : lang.text("commands.finditem.stock", "count", "" + hit.left()));
        if (!(sender instanceof Player player) || !player.hasPermission("stall.finditem.teleport") || !line.contains("{location}")) {
            BukkitItems.send(sender, line.replace("{location}", coords));
            return;
        }
        String[] halves = line.split("\\{location}", 2);
        var message = new TextComponent(TextComponent.fromLegacyText(halves[0]));
        var link = new TextComponent(TextComponent.fromLegacyText(coords));
        link.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/finditem " + shop.id()));
        link.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                TextComponent.fromLegacyText(lang.text("commands.finditem.teleport-hint"))));
        message.addExtra(link);
        message.addExtra(new TextComponent(TextComponent.fromLegacyText(halves[1])));
        player.spigot().sendMessage(message);
    }

    private void visit(Player player, UUID id) {
        if (!player.hasPermission("stall.finditem.teleport")) {
            BukkitItems.send(player, shops.lang().chat("commands.no-permission"));
            return;
        }
        var shop = shops.registry().all().stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
        World world = shop == null ? null : Bukkit.getWorlds().stream().filter(w -> w.getKey().toString().equals(shop.location().world())).findFirst().orElse(null);
        if (world == null || offers(shop).isEmpty()) {
            BukkitItems.send(player, shops.lang().chat("commands.finditem.gone"));
            return;
        }
        var a = shop.location();
        Runnable arrive = () -> {
            if (!shops.registry().isCurrent(shop) || !shops.isActive(shop) || offers(shop).isEmpty()) {
                shops.scheduler().entity(player, () -> BukkitItems.send(player, shops.lang().chat("commands.finditem.gone")));
                return;
            }
            Location spot = landing(world, a);
            shops.scheduler().entity(player, () -> {
                if (spot == null) {
                    BukkitItems.send(player, shops.lang().chat("commands.finditem.no-room"));
                    return;
                }
                if (!player.hasPermission("stall.finditem.teleport") || !player.hasPermission("stall.finditem")) return;
                if (FoliaSupport.PRESENT) {
                    SchedulerAdapter.invoke(player.getClass(), player, "teleportAsync", new Class<?>[]{Location.class}, spot);
                } else if (player.teleport(spot)) {
                    BukkitItems.send(player, shops.lang().chat("commands.finditem.teleported", "shop", shop.title(), "owner", shop.ownerName()));
                }
            });
        };
        if (FoliaSupport.PRESENT) shops.scheduler().afterChunkLoad(world, a.x() >> 4, a.z() >> 4, arrive);
        else {
            world.getChunkAt(a.x() >> 4, a.z() >> 4);
            arrive.run();
        }
    }

    private static Location landing(World world, ShopLocation at) {
        var center = new Location(world, at.x() + .5, at.y() + .5, at.z() + .5);
        for (int y : new int[]{0, 1, -1}) for (int radius = 1; radius <= 2; radius++) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                int x = at.x() + dx, z = at.z() + dz;
                if (!FoliaSupport.owns(world, x >> 4, z >> 4)) continue;
                Block feet = world.getBlockAt(x, at.y() + y, z);
                Block ground = feet.getRelative(0, -1, 0);
                if (!feet.getType().isAir() || !feet.getRelative(0, 1, 0).getType().isAir() || !ground.getType().isOccluding()
                        || ground.getType() == org.bukkit.Material.MAGMA_BLOCK) continue;
                var pos = feet.getLocation().add(.5, 0, .5);
                if (world.getWorldBorder().isInside(pos)) return pos.setDirection(center.toVector().subtract(pos.toVector()).setY(-1));
            }
        }
        return null;
    }
}
