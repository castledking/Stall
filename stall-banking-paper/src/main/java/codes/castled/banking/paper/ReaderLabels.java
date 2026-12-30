package codes.castled.banking.paper;

import codes.castled.banking.Banking;
import codes.castled.stall.shop.ShopLocation;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

/** The total and actions belong to the viewer. Never broadcast a buyer's cart to other players. */
final class ReaderLabels {
    private record Key(UUID viewer, ShopLocation reader) {}
    private final Map<Key, TextDisplay> visible = new HashMap<>();
    private final BankingPlugin plugin;

    ReaderLabels(BankingPlugin plugin) { this.plugin = plugin; }

    void tick(Banking<Player, ItemStack> bank) {
        var seen = new HashSet<Key>();
        for (var player : Bukkit.getOnlinePlayers()) {
            for (var marker : bank.markers(player, 24)) {
                var at = marker.block();
                var world = player.getWorld();
                if (marker.lines().isEmpty() || !world.getKey().toString().equals(at.world())
                        || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) continue;
                var key = new Key(player.getUniqueId(), at);
                seen.add(key);
                var display = visible.get(key);
                if (display == null || !display.isValid()) {
                    var location = new Location(world, at.x() + .5, at.y() + 1.15, at.z() + .5);
                    display = world.spawn(location, TextDisplay.class, label -> {
                        label.setPersistent(false);
                        label.setVisibleByDefault(false);
                        label.setBillboard(Display.Billboard.CENTER);
                        label.setShadowed(true);
                        var form = label.getTransformation();
                        form.getScale().set(.55f);
                        label.setTransformation(form);
                    });
                    player.showEntity(plugin, display);
                    visible.put(key, display);
                }
                var text = String.join("\n", marker.lines());
                if (!text.equals(display.getText())) display.setText(text);
            }
        }
        visible.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().remove();
            return true;
        });
    }

    void clear() {
        visible.values().forEach(TextDisplay::remove);
        visible.clear();
    }
}
