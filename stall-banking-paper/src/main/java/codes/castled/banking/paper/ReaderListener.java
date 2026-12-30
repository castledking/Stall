package codes.castled.banking.paper;

import codes.castled.banking.Banking;
import codes.castled.stall.shop.ShopLocation;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** A linked reader is usable in claims. Converting an ordinary block requires an allowed interaction. */
final class ReaderListener implements Listener {
    private final BankingPlugin plugin;
    private final PaperHost host;
    private final Banking<Player, ItemStack> bank;
    private final Set<Click> used = new HashSet<>();
    private record Click(UUID player, ShopLocation at) { }

    ReaderListener(BankingPlugin plugin, PaperHost host) {
        this.plugin = plugin;
        this.host = host;
        this.bank = host.bank;
    }

    // Some providers fire both their own event and Bukkit's event for the same action.
    private boolean handle(Player player, Block block, boolean claim) {
        var at = PaperHost.at(block);
        var key = new Click(player.getUniqueId(), at);
        if (used.contains(key)) return true;
        if (host.market.at(block).isPresent()) return false;
        boolean handled = claim ? bank.claimBlock(player, at, player.isSneaking()) : bank.useBlock(player, at, player.isSneaking());
        if (handled) {
            used.add(key);
            Bukkit.getScheduler().runTask(plugin, () -> used.remove(key));
        }
        return handled;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void use(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && handle(event.getPlayer(), event.getClickedBlock(), false)) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void claim(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && event.useInteractedBlock() != Event.Result.DENY
                && handle(event.getPlayer(), event.getClickedBlock(), true)) event.setCancelled(true);
    }

    private void placed(Player player, Block block, org.bukkit.inventory.ItemStack item) {
        var at = PaperHost.at(block);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
                    && host.market.at(block).isEmpty()) bank.placed(player, at, item);
        });
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) { placed(event.getPlayer(), event.getBlockPlaced(), event.getItemInHand().clone()); }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void breaking(BlockBreakEvent event) {
        if (!bank.mayBreak(event.getPlayer(), PaperHost.at(event.getBlock()))) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void broken(BlockBreakEvent event) { bank.broken(event.getPlayer(), PaperHost.at(event.getBlock())); }
    private boolean reader(Block block) { return bank.owns(PaperHost.at(block)); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explode(BlockExplodeEvent event) { event.blockList().removeIf(this::reader); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explode(EntityExplodeEvent event) { event.blockList().removeIf(this::reader); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void push(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(this::reader)) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pull(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(this::reader)) event.setCancelled(true);
    }

    /** Listen to the providers directly too, as custom placement can cancel the vanilla event. */
    void hookProviders() {
        hook("CraftEngine", "net.momirealms.craftengine.bukkit.api.event.CustomBlock", true);
        hook("Nexo", "com.nexomc.nexo.api.events.custom_block.NexoBlock", false);
    }

    private void hook(String provider, String prefix, boolean craft) {
        var dependency = Bukkit.getPluginManager().getPlugin(provider);
        if (dependency == null) return;
        for (String action : new String[]{"Place", "Interact", "Break"}) {
            try {
                var type = dependency.getClass().getClassLoader().loadClass(prefix + action + "Event").asSubclass(Event.class);
                var blockMethod = type.getMethod(craft ? "bukkitBlock" : "getBlock");
                var actorMethod = type.getMethod(craft ? "player" : "getPlayer");
                var priority = action.equals("Place") ? EventPriority.MONITOR : EventPriority.HIGHEST;
                Bukkit.getPluginManager().registerEvent(type, this, priority, (listener, event) -> {
                    if (!type.isInstance(event) || !(event instanceof Cancellable cancel) || cancel.isCancelled()) return;
                    try {
                        Block block = (Block) blockMethod.invoke(event);
                        Object actor = actorMethod.invoke(event);
                        if (actor == null || block == null) return;
                        Player player = actor instanceof Player p ? p : (Player) actor.getClass().getMethod("platformPlayer").invoke(actor);
                        switch (action) {
                            case "Interact" -> {
                                String button = String.valueOf(type.getMethod(craft ? "action" : "getAction").invoke(event));
                                String hand = String.valueOf(type.getMethod(craft ? "hand" : "getHand").invoke(event));
                                if (button.startsWith("RIGHT_CLICK") && (hand.equals("HAND") || hand.equals("MAIN_HAND"))
                                        && (handle(player, block, false) || handle(player, block, true))) cancel.setCancelled(true);
                            }
                            case "Place" -> placed(player, block, player.getInventory().getItemInMainHand().clone());
                            case "Break" -> {
                                var at = PaperHost.at(block);
                                if (!bank.mayBreak(player, at)) cancel.setCancelled(true);
                                else if (bank.owns(at)) Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!cancel.isCancelled() && !bank.owns(at)) bank.broken(player, at);
                                });
                            }
                        }
                    } catch (ReflectiveOperationException error) { throw new EventException(error); }
                }, plugin, true);
            } catch (ReflectiveOperationException | LinkageError error) {
                plugin.getLogger().warning(provider + " " + action + " hook unavailable: " + error.getMessage());
            }
        }
    }
}
