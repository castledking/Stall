package codes.castled.banking.paper;

import codes.castled.banking.BankConfig;
import codes.castled.banking.Banking;
import codes.castled.stall.paper.StallPlugin;
import codes.castled.stall.store.StoreLog;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.logging.Level;

/** Conventional Paper only. A single main thread owns stock, player data and payment initiation. */
public final class BankingPlugin extends JavaPlugin implements Listener {
    private PaperHost host;
    private final ReaderLabels labels = new ReaderLabels(this);
    private Banking<Player, ItemStack> bank;
    private final StoreLog log = new StoreLog() {
        @Override public void info(String message) { getLogger().info(message); }
        @Override public void warn(String message, Throwable error) { getLogger().log(Level.WARNING, message, error); }
    };

    @Override public void onEnable() {
        // Pack definitions may only be ready after the providers' enable phase.
        Bukkit.getScheduler().runTask(this, this::start);
    }

    private BankConfig readConfig() throws IOException {
        var folder = Files.createDirectories(getDataFolder().toPath());
        var config = BankConfig.load(folder, log);
        if (!Bukkit.getOnlineMode() && config.requireOnlineMode())
            throw new IllegalStateException("Offline server. Check money.require-online-mode.");
        return config;
    }

    private void start() {
        try {
            var market = JavaPlugin.getPlugin(StallPlugin.class).market();
            if (market.regionized()) throw new IllegalStateException("Banking needs a conventional Paper server");
            var config = readConfig();
            var economy = new AlliumProvider(Objects.requireNonNull(Bukkit.getPluginManager().getPlugin("Allium")));
            host = new PaperHost(this, market, CustomItems.load(config));
            bank = new Banking<>(host, economy, market.worldDirectory().resolve("stall-banking"), config,
                    Banking.language(getDataFolder().toPath(), log), log);
            host.bank = bank;
            var readers = new ReaderListener(this, host);
            var plugins = Bukkit.getPluginManager();
            plugins.registerEvents(host.history, this);
            plugins.registerEvents(readers, this);
            readers.hookProviders();
            plugins.registerEvents(host.menus, this);
            plugins.registerEvents(this, this);
            market.register(bank);
            bank.heartbeat();
            Bukkit.getScheduler().runTaskTimer(this, host.history::tick, 2L, 2L);
            for (var player : Bukkit.getOnlinePlayers()) bank.collect(player, false, true);
            Bukkit.getScheduler().runTaskTimer(this, () -> {
                bank.heartbeat();
                if (bank.unsettled()) for (var player : Bukkit.getOnlinePlayers()) bank.collect(player, false, false);
            }, 100L, 100L);
            Bukkit.getScheduler().runTaskTimer(this, () -> {
                for (var player : Bukkit.getOnlinePlayers()) host.menus.check(player, false);
                labels.tick(bank);
            }, 10L, 10L);
            if (economy.active()) getLogger().info("Stall-Banking is ready, using Allium's economy.");
            else getLogger().warning("Waiting for Allium's native economy. Money shops stay locked.");
        } catch (Exception | LinkageError error) {
            log.warn("Stall-Banking could not start. Money shops stay locked.", error);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    @Override public void onDisable() {
        if (bank == null) return;
        labels.clear();
        host.history.clear();
        bank.stop();
        for (var player : Bukkit.getOnlinePlayers()) host.menus.check(player, true);
        host.market.unregister(bank);
    }

    @EventHandler public void unload(ChunkUnloadEvent event) { host.unloaded(event.getChunk()); }
    @EventHandler public void join(PlayerJoinEvent event) { bank.collect(event.getPlayer(), false, true); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (bank == null) return false;
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (command.getName().equals("bank") && action.equals("reload")) {
            if (!sender.hasPermission("stall.admin")) {
                sender.sendMessage(bank.lang().chat("command.no-permission"));
                return true;
            }
            try {
                var config = readConfig();
                var items = CustomItems.load(config);
                bank.configure(config, Banking.language(getDataFolder().toPath(), log));
                host.items = items;
                sender.sendMessage(bank.lang().chat("command.reloaded"));
            } catch (Exception | LinkageError failure) {
                log.warn("Could not reload Stall-Banking.", failure);
                sender.sendMessage(bank.lang().chat("command.reload-failed"));
            }
            return true;
        }
        if (!(sender instanceof Player player)) return false;
        if (command.getName().equals("cart")) {
            switch (action) {
                case "" -> bank.openCart(player);
                case "pay" -> bank.pay(player);
                case "clear" -> bank.clearCart(player);
                default -> { return false; }
            }
            return true;
        }
        switch (action) {
            case "give" -> {
                if (!host.admin(player)) host.tell(player, bank.lang().chat("command.no-permission"));
                else if (args.length == 2 || args.length == 3 && args[2].matches("[0-9]{1,2}"))
                    bank.give(player, args[1].toLowerCase(Locale.ROOT), args.length == 2 ? 1 : Integer.parseInt(args[2]));
                else host.tell(player, bank.lang().chat("command.give-usage"));
            }
            case "card" -> bank.newCard(player);
            case "revoke" -> bank.revokeCard(player);
            case "history" -> bank.history(player);
            case "reclaim" -> bank.collect(player, true, true);
            case "price", "reader" -> {
                var block = player.getTargetBlockExact(6);
                if (block == null) host.tell(player, bank.lang().chat("command.look"));
                else if (action.equals("reader")) bank.openSetup(player, PaperHost.at(block));
                else if (args.length == 3 && args[1].matches("[1-6]"))
                    bank.priceCommand(player, host.market.at(block).orElse(null), Integer.parseInt(args[1]), args[2]);
                else host.tell(player, bank.lang().chat("price.usage"));
            }
            default -> host.tell(player, bank.lang().chat("command.help"));
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean admin = sender.hasPermission("stall.admin");
        List<String> options;
        if (args.length == 1 && command.getName().equals("cart")) options = List.of("pay", "clear");
        else if (args.length == 1) options = admin
                ? List.of("give", "card", "revoke", "history", "reclaim", "reader", "price", "reload")
                : List.of("card", "revoke", "history", "reclaim", "reader", "price");
        else if (admin && bank != null && command.getName().equals("bank") && args[0].equalsIgnoreCase("give"))
            options = args.length == 2 ? bank.grants() : args.length == 3 ? List.of("1", "5", "10", "32", "64") : List.of();
        else return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(s -> s.startsWith(prefix)).toList();
    }
}
