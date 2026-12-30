package codes.castled.banking.paper;

import codes.castled.stall.menu.Panel;
import io.papermc.paper.event.packet.UncheckedSignChangeEvent;
import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;

import java.util.*;
import java.util.function.Consumer;

/** All display slots are read-only. Execute actions after Bukkit has completed the inventory transaction. */
final class PaperMenus implements Listener {
    private final BankingPlugin plugin;
    private record SignPrompt(Location location, BlockPosition pos, Consumer<String> answer) {}
    private final Map<UUID, SignPrompt> prompts = new HashMap<>();

    PaperMenus(BankingPlugin plugin) { this.plugin = plugin; }

    private static final class View implements InventoryHolder {
        final Panel<ItemStack> panel;
        final UUID viewer;
        final Inventory inventory;
        final Map<Integer, String> targets = new HashMap<>();
        View(Player player, Panel<ItemStack> panel, int rows) {
            this.panel = panel;
            viewer = player.getUniqueId();
            inventory = Bukkit.createInventory(this, rows * 9, panel.title());
        }
        @Override public Inventory getInventory() { return inventory; }

        void put(int slot, String id, ItemStack item, String name, List<String> lore, boolean marked) {
            var meta = item.getItemMeta();
            meta.setDisplayName("§r" + name);
            meta.setLore(lore.stream().map(line -> "§r" + line).toList());
            if (marked) meta.setEnchantmentGlintOverride(true);
            item.setItemMeta(meta);
            inventory.setItem(slot, item);
            if (id != null) targets.put(slot, id);
        }
    }

    void open(Player player, Panel<ItemStack> panel) {
        if (!panel.valid()) return;
        var entries = panel.entries();
        int rows = Panel.rows(entries.size());
        var view = new View(player, panel, rows);
        int index = 0;
        for (var entry : entries) {
            if (index >= (rows - 1) * 9) break;
            ItemStack stack = entry.item().clone();
            stack.setAmount(Math.clamp(entry.count(), 1, stack.getMaxStackSize()));
            view.put(index++, entry.id(), stack, entry.title(), entry.lore(), entry.marked());
        }
        if (entries.isEmpty()) view.put(4, null, new ItemStack(Material.GLASS_BOTTLE), panel.empty(), List.of(), false);
        for (var action : panel.actions()) {
            view.put((rows - 1) * 9 + action.column(), action.id(),
                    new ItemStack(Objects.requireNonNull(Material.matchMaterial(action.icon()))), action.title(), action.lore(), false);
        }
        player.openInventory(view.inventory);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !view.viewer.equals(player.getUniqueId())) return;
        boolean all = switch (event.getClick()) {
            case SHIFT_LEFT, SHIFT_RIGHT, DROP, CONTROL_DROP -> true;
            default -> false;
        };
        if (!all && event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
        String id = view.targets.get(event.getRawSlot());
        if (id == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory() != view.inventory) return;
            if (!view.panel.valid()) { player.closeInventory(); return; }
            switch (view.panel.click(id, all)) {
                case REDRAW -> open(player, view.panel);
                case CLOSE -> player.closeInventory();
                case REPLACED -> { }
            }
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    void ask(Player player, List<String> lines, Consumer<String> answer) {
        player.closeInventory();
        UUID id = player.getUniqueId();
        restore(player, prompts.remove(id));
        var location = player.getLocation().getBlock().getLocation();
        location.setY(Math.max(player.getWorld().getMinHeight(), location.getBlockY() - 3));
        var prompt = new SignPrompt(location, Position.block(location), answer);
        prompts.put(id, prompt);
        player.sendBlockChange(location, Material.OAK_SIGN.createBlockData());
        player.sendSignChange(location, lines.toArray(String[]::new));
        player.openVirtualSign(prompt.pos(), Side.FRONT);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (prompts.remove(id, prompt)) restore(player, prompt);
        }, 1200);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void sign(UncheckedSignChangeEvent event) {
        var player = event.getPlayer();
        var prompt = prompts.get(player.getUniqueId());
        if (prompt == null || !prompt.pos().equals(event.getEditedBlockPosition()) || event.getSide() != Side.FRONT) return;
        event.setCancelled(true);
        prompts.remove(player.getUniqueId());
        String value = PlainTextComponentSerializer.plainText().serialize(event.lines().getFirst());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getWorld() != prompt.location().getWorld()) return;
            restore(player, prompt);
            prompt.answer().accept(value);
        });
    }

    private void restore(Player player, SignPrompt prompt) {
        if (prompt != null && player.isOnline() && player.getWorld() == prompt.location().getWorld()
                && prompt.location().isChunkLoaded()) {
            BlockStateRestore.send(player, prompt.location());
        }
    }

    private static class BlockStateRestore {
        static void send(Player player, Location at) {
            player.sendBlockChange(at, at.getBlock().getBlockData());
            if (at.getBlock().getState() instanceof org.bukkit.block.TileState tile) player.sendBlockUpdate(at, tile);
        }
    }

    @EventHandler public void quit(PlayerQuitEvent event) { prompts.remove(event.getPlayer().getUniqueId()); }

    void check(Player player, boolean stopping) {
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof View view && (stopping || !view.panel.valid()))
            player.closeInventory();
        if (stopping) restore(player, prompts.remove(player.getUniqueId()));
    }
}
