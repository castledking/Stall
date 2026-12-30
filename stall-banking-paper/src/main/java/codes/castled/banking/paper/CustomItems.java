package codes.castled.banking.paper;

import codes.castled.banking.BankConfig;
import codes.castled.stall.paper.custom.CraftEngineHook;
import codes.castled.stall.paper.custom.NexoHook;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.Objects;

/** Resolve a configured provider explicitly. Never match a custom block by its underlying vanilla material. */
record CustomItems(String reader, Material block, ItemStack card) {
    static CustomItems load(BankConfig config) throws ReflectiveOperationException {
        if (config.upgradesEnabled()) for (var tier : config.upgrades().values()) {
            Material type = Material.matchMaterial(tier.block());
            if (type == null || !type.isBlock() || !type.isItem() || type.isAir()) throw invalid(tier.block());
        }
        String id = config.readerBlock();
        Material block = null;
        switch (provider(id)) {
            case "minecraft" -> {
                block = Material.matchMaterial(id);
                if (block == null || !block.isBlock() || block.isAir()) throw invalid(id);
            }
            case "craftengine" -> {
                Class<?> api = api("CraftEngine", "net.momirealms.craftengine.bukkit.api.CraftEngineBlocks");
                var key = api.getClassLoader().loadClass("net.momirealms.craftengine.core.util.Key");
                Object name = key.getMethod("of", String.class).invoke(null, path(id));
                if (api.getMethod("byId", key).invoke(null, name) == null) throw invalid(id);
            }
            case "nexo" -> {
                Class<?> api = api("Nexo", "com.nexomc.nexo.api.NexoBlocks");
                if (!Boolean.TRUE.equals(api.getMethod("isCustomBlock", String.class).invoke(null, path(id)))) throw invalid(id);
            }
            default -> throw invalid(id);
        }
        return new CustomItems(id, block, config.cardRequired() ? build(config.cardItem()) : new ItemStack(Material.PAPER));
    }

    private static IllegalArgumentException invalid(String id) { return new IllegalArgumentException("Unknown banking item or block " + id); }
    private static String provider(String id) { return id.substring(0, id.indexOf(':')); }
    private static String path(String id) { return id.substring(id.indexOf(':') + 1); }
    private static Class<?> api(String name, String type) throws ClassNotFoundException {
        var plugin = Bukkit.getPluginManager().getPlugin(name);
        if (plugin == null || !plugin.isEnabled()) throw new IllegalStateException(name + " is not enabled");
        return plugin.getClass().getClassLoader().loadClass(type);
    }

    private static ItemStack build(String id) throws ReflectiveOperationException {
        Object item = switch (provider(id)) {
            case "minecraft" -> {
                Material type = Material.matchMaterial(id);
                if (type == null || !type.isItem() || type.isAir()) throw invalid(id);
                yield new ItemStack(type);
            }
            case "craftengine" -> {
                var items = api("CraftEngine", "net.momirealms.craftengine.bukkit.api.CraftEngineItems");
                Object definition = Objects.requireNonNull(items.getMethod("byId", String.class).invoke(null, path(id)), id);
                yield definition.getClass().getMethod("buildBukkitItem").invoke(definition);
            }
            case "nexo" -> {
                var items = api("Nexo", "com.nexomc.nexo.api.NexoItems");
                Object builder = Objects.requireNonNull(items.getMethod("itemFromId", String.class).invoke(null, path(id)), id);
                yield builder.getClass().getMethod("build").invoke(builder);
            }
            default -> throw invalid(id);
        };
        if (!(item instanceof ItemStack stack) || stack.isEmpty()) throw invalid(id);
        return stack.asOne();
    }

    boolean matches(Block at) {
        if (block != null) return at.getType() == block;
        var custom = provider(reader).equals("craftengine") ? CraftEngineHook.customBlockId(at) : NexoHook.customBlockId(at);
        return custom.filter(path(reader)::equalsIgnoreCase).isPresent();
    }

    String name() { return reader.substring(reader.lastIndexOf(':') + 1).replace('_', ' ').toLowerCase(Locale.ROOT); }
}
