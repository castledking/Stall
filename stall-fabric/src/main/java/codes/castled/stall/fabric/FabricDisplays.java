package codes.castled.stall.fabric;

import codes.castled.stall.menu.MenuRenderer;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.menu.Showcase;
import codes.castled.stall.shop.Shop;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** All state belongs to a connection and a dimension. No chunk tickets or world entities. */
final class FabricDisplays implements MenuRenderer<ServerPlayer,ItemStack> {
    private final FabricShops shops;
    private final Map<UUID, Views> players = new HashMap<>();
    private boolean disabled;
    private static final class Views {
        final ServerLevel level;
        final ServerPlayer owner;
        final Map<Object,PacketSurface> cases = new HashMap<>();
        ProjectedScreen screen;
        Views(ServerPlayer p) { this.level = p.level(); this.owner = p; }
        void close() {
            cases.values().forEach(PacketSurface::close);
            cases.clear();
            if (screen != null) screen.close();
            screen = null;
        }
    }
    FabricDisplays(FabricShops shops) { this.shops = shops; }

    @Override public boolean open(ServerPlayer p, Shop<ItemStack> shop, boolean owner) {
        return open(p, () -> new ShopScreen(shops, p, shop, owner), false);
    }
    boolean show(ServerPlayer p, Panel<ItemStack> panel) { return open(p, () -> new PanelScreen(shops, p, panel), panel instanceof codes.castled.stall.menu.HistoryPanel<?>); }

    private boolean open(ServerPlayer p, java.util.function.Supplier<ProjectedScreen> factory, boolean force) {
        if (disabled || !force && !"TEXT_DISPLAY".equals(shops.presentation.mode()) || p.containerMenu != p.inventoryMenu)
            return false;
        var views = views(p);
        try {
            if (views.screen != null) views.screen.close();
            views.screen = factory.get();
            views.screen.update(true);
            return true;
        } catch (LinkageError | RuntimeException ex) { fail(ex); return false; }
    }

    private Views views(ServerPlayer p) {
        Views old = players.get(p.getUUID());
        if (old != null && (old.level != p.level() || old.owner != p)) {
            old.close();
            players.remove(p.getUUID());
        }
        return players.computeIfAbsent(p.getUUID(), id -> new Views(p));
    }
    void forget(UUID id) { players.remove(id); }
    boolean target(ServerPlayer p, int id) {
        var state = players.get(p.getUUID());
        return state != null && state.owner == p && state.level == p.level()
                && state.screen != null && state.screen.targeted(id);
    }
    boolean interact(ServerPlayer p) {
        var state = players.get(p.getUUID());
        if (state == null || state.screen == null) return false;
        var screen = state.screen;
        state.screen = null;
        // Never convert an exception in a purchase into a second attempt.
        try {
            if (screen.valid() && screen.click()) state.screen = screen;
        } finally {
            if (state.screen != screen) screen.close();
        }
        return true;
    }
    void tick(MinecraftServer server) {
        if (disabled) return;
        int tick = server.getTickCount();
        try {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                var views = views(p);
                if (!p.isAlive()) { views.close(); continue; }
                if (views.screen != null) {
                    var screen = views.screen;
                    if (!screen.valid() || screen.expired()) {
                        screen.close();
                        views.screen = null;
                    } else if ((tick & 1) == 0) screen.update(false);
                }
                if (Math.floorMod(tick + p.getId(),5) == 0 && (shops.presentation.enabled() || !views.cases.isEmpty()
                        || !shops.extensions().isEmpty())) refresh(p, views, tick);
            }
        } catch (RuntimeException | LinkageError error) { fail(error); }
    }
    private void fail(Throwable error) {
        disabled = true;
        org.slf4j.LoggerFactory.getLogger("Stall").warn("Display backend unavailable. Opening inventories.", error);
        for (var state : players.values()) {
            try { state.close(); } catch (RuntimeException | LinkageError ignored) { /* disconnected */ }
        }
        players.clear();
    }

    private void refresh(ServerPlayer p, Views views, int tick) {
        var settings = shops.presentation;
        var seen = new HashSet<Object>();
        var level = p.level();
        for (var extension : shops.extensions()) {
            for (var marker : extension.markers(p, settings.range())) {
                var at = marker.block();
                seen.add(at);
                var surface = views.cases.computeIfAbsent(at, id -> new PacketSurface(p, null));
                double y = at.y() + 1.1 + .17 * (marker.lines().size() - 1);
                int line = 0;
                for (String text : marker.lines()) {
                    surface.text("line" + line, new Vec3(at.x()+.5, y - .17 * line, at.z()+.5), FabricText.chat(text),
                            0xb9162230, line == 0 ? .6 : .45, line == 0 ? .6 : .45);
                    line++;
                }
                surface.finish();
            }
        }
        if (settings.enabled() && StallPermissions.has(p, StallPermissions.USE)) {
            var pos = p.blockPosition();
            for (var shop : shops.registry().nearby(level.dimension().identifier().toString(),
                    pos.getX(), pos.getY(), pos.getZ(), settings.range())) {
                var a = shop.appearance();
                if (!a.glass() || !shops.isActive(level, shop)) continue;
                var loc = shop.location();
                Vec3 base = new Vec3(loc.x()+.5, loc.y()+1, loc.z()+.5);
                if (base.distanceToSqr(p.position()) > (double)settings.range()*settings.range()
                        || !level.isEmptyBlock(new net.minecraft.core.BlockPos(loc.x(),loc.y()+1,loc.z()))) continue;
                var frame = Showcase.frame(shop, tick, settings.cycle());
                if (frame == null) continue;
                seen.add(shop.id());
                var surface = views.cases.computeIfAbsent(shop.id(), id -> new PacketSurface(p, null));
                surface.glass(base.add(-.42,.025,-.42));
                surface.item("sample", base.add(0,.445,0), frame.item(), frame.small() ? .04 : .59);
                String label = a.open() ? "§b" + shop.title() : "§7Paused  •  " + shop.title();
                surface.text("name", base.add(0,.94,0), FabricText.chat(label), 0xb9162230,.66,.66);
                surface.finish();
            }
        }
        views.cases.entrySet().removeIf(e -> {
            if (seen.contains(e.getKey())) return false;
            e.getValue().close();
            return true;
        });
    }
}
