package codes.castled.stall.paper;

import codes.castled.stall.menu.Showcase;
import codes.castled.stall.shop.Shop;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.*;

/** Spigot/Paper backend. At most one non-persistent case per occupied, visible shop.
 * A regionized runtime can disable the plugin away from the display's owner thread. Use the sign
 * fallback there until a packet backend is available rather than leaving entities behind on reload. */
final class PaperCases {
    private final PaperShops shops;
    private final Map<UUID,Case> active = new HashMap<>();
    private boolean disabled;
    PaperCases(PaperShops shops) { this.shops = shops; }
    void tick(long tick) { tick(tick,Bukkit.getOnlinePlayers()); }
    void tick(long tick, Iterable<? extends Player> audience) {
        if (FoliaSupport.PRESENT || disabled) return;
        var settings = shops.presentation;
        var seen = new HashSet<UUID>();
        try {
            if (settings.enabled()) for (var player : audience) {
                var pos = player.getLocation();
                var world = player.getWorld();
                for (var shop : shops.registry().nearby(world.getKey().toString(),pos.getBlockX(),
                        pos.getBlockY(),pos.getBlockZ(),settings.range())) {
                    if (seen.contains(shop.id()) || !shop.appearance().glass()) continue;
                    var anchor = shop.location();
                    var loc = new Location(world,anchor.x()+.5,anchor.y()+1,anchor.z()+.5);
                    if (pos.distanceSquared(loc) > settings.range()*settings.range() || !shops.isActive(shop)
                            || !loc.getBlock().getType().isAir()) continue;
                    var frame = Showcase.frame(shop,tick,settings.cycle());
                    if (frame == null) continue;
                    seen.add(shop.id());
                    var view = active.computeIfAbsent(shop.id(),ignored -> new Case());
                    if (!view.valid()) { view.close(); view.create(loc,settings.range()); }
                    view.update(shop,frame);
                }
            }
            for (var id : List.copyOf(active.keySet())) if (!seen.contains(id)) remove(id);
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            clear();
            Bukkit.getLogger().log(java.util.logging.Level.WARNING,"Stall glass cases disabled",failure);
        }
    }
    void remove(UUID id) {
        if (FoliaSupport.PRESENT) return;
        var view=active.remove(id);
        if (view!=null) view.close();
    }
    void clear() { active.values().forEach(Case::close); active.clear(); }

    private static final class Case {
        private BlockDisplay glass;
        private ItemDisplay sample;
        private TextDisplay title;
        private ItemStack last;
        private Boolean small;
        private String name;
        private static Transformation transform(float size) {
            return new Transformation(new Vector3f(),new Quaternionf(),new Vector3f(size),new Quaternionf());
        }
        boolean valid() { return glass!=null && glass.isValid() && sample!=null && sample.isValid() && title!=null && title.isValid(); }
        private <T extends Display> T spawn(Location pos, Class<T> type, int range) {
            return pos.getWorld().spawn(pos,type,entity -> {
                entity.setPersistent(false);
                entity.setGravity(false);
                entity.setInvulnerable(true);
                entity.setViewRange(range/64f);
                entity.addScoreboardTag("stall.showcase");
            });
        }
        void create(Location loc,int range) {
            glass=spawn(loc.clone().add(-.42,.025,-.42),BlockDisplay.class,range);
            glass.setBlock(Material.GLASS.createBlockData());
            glass.setTransformation(transform(.84f));
            sample=spawn(loc.clone().add(0,.445,0),ItemDisplay.class,range);
            sample.setBillboard(Display.Billboard.CENTER);
            sample.setInterpolationDuration(5);
            title=spawn(loc.clone().add(0,.94,0),TextDisplay.class,range);
            title.setBillboard(Display.Billboard.CENTER);
            title.setTransformation(transform(.66f));
            title.setBackgroundColor(Color.fromARGB(0xb9162230));
        }
        void update(Shop<ItemStack> shop,Showcase<ItemStack> frame) {
            if (!frame.item().equals(last)) {
                last=frame.item().clone();
                sample.setItemStack(last);
            }
            if (small==null || small!=frame.small()) {
                small=frame.small();
                sample.setInterpolationDelay(0);
                sample.setTransformation(transform(small?.04f:.59f));
            }
            String next=(shop.appearance().open()?"&b":"&7Paused  •  ")+shop.title();
            if (!next.equals(name)) {
                title.setText(BukkitItems.text(next));
                name=next;
            }
        }
        void close() {
            if (glass!=null) glass.remove();
            if (sample!=null) sample.remove();
            if (title!=null) title.remove();
            glass=null; sample=null; title=null; name=null; last=null; small=null;
        }
    }
}
