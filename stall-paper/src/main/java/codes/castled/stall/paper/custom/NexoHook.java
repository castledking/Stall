package codes.castled.stall.paper.custom;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;

import java.lang.reflect.Method;
import java.util.Optional;

/** Nexo exposes the mechanic by Location on some versions, and Block on others. */
public final class NexoHook {
    private record Lookup(Method method) {
        static Lookup find(String api, String name) {
            var plugin = Bukkit.getPluginManager().getPlugin("Nexo");
            if (plugin == null) return null;
            try {
                var type = plugin.getClass().getClassLoader().loadClass("com.nexomc.nexo.api." + api);
                try { return new Lookup(type.getMethod(name, Block.class)); }
                catch (NoSuchMethodException older) { return new Lookup(type.getMethod(name, Location.class)); }
            } catch (ReflectiveOperationException | LinkageError unavailable) { return null; }
        }

        Optional<String> id(Block block) {
            try {
                Object mechanic = method.invoke(null, method.getParameterTypes()[0] == Block.class ? block : block.getLocation());
                if (mechanic == null) return Optional.empty();
                return Optional.ofNullable((String) mechanic.getClass().getMethod("getItemID").invoke(mechanic));
            } catch (ReflectiveOperationException | LinkageError unavailable) { return Optional.empty(); }
        }
    }

    private static final Lookup BLOCK = Lookup.find("NexoBlocks", "customBlockMechanic");
    private static final Lookup FURNITURE = Lookup.find("NexoFurniture", "furnitureMechanic");
    private NexoHook() { }
    public static boolean isAvailable() { return BLOCK != null || FURNITURE != null; }
    public static Optional<String> customBlockId(Block block) {
        if (block == null) return Optional.empty();
        var id = BLOCK == null ? Optional.<String>empty() : BLOCK.id(block);
        return id.isPresent() || FURNITURE == null ? id : FURNITURE.id(block);
    }
}
