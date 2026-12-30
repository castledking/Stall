package codes.castled.banking.paper;

import codes.castled.stall.menu.HistoryPanel;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.menu.Screen;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** A private ledger facing its viewer. Never expose an account's receipts to nearby players. */
final class HistoryDisplays implements Listener {
    private final BankingPlugin plugin;
    private final Map<UUID, View> views = new HashMap<>();

    HistoryDisplays(BankingPlugin plugin) { this.plugin = plugin; }

    void open(Player player, HistoryPanel<ItemStack> panel) {
        close(player);
        player.closeInventory();
        var view = new View(player, panel);
        views.put(player.getUniqueId(), view);
        try { view.draw(); }
        catch (RuntimeException | LinkageError failure) {
            close(player);
            throw failure;
        }
    }

    void close(Player player) {
        View old = views.remove(player.getUniqueId());
        if (old != null) old.remove();
    }

    void tick() {
        for (View view : List.copyOf(views.values())) {
            if (!view.valid()) close(view.viewer);
        }
    }

    void clear() {
        views.values().forEach(View::remove);
        views.clear();
    }

    @EventHandler public void quit(PlayerQuitEvent event) { close(event.getPlayer()); }
    @EventHandler public void sneak(PlayerToggleSneakEvent event) { if (event.isSneaking()) close(event.getPlayer()); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void use(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (press(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void entity(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && press(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void swap(PlayerSwapHandItemsEvent event) { if (press(event.getPlayer())) event.setCancelled(true); }

    private boolean press(Player player) {
        var view = views.get(player.getUniqueId());
        if (view == null) return false;
        if (!view.valid()) { close(player); return true; }
        if (Bukkit.getCurrentTick() < view.nextClick) return true;
        view.nextClick = Bukkit.getCurrentTick() + 5;
        var id = view.target();
        if (id == null) return true;
        if (id.equals("close")) close(player);
        else {
            var result = view.panel.click(id, false);
            if (views.get(player.getUniqueId()) == view) {
                if (result == Panel.Result.REDRAW) view.draw();
                else close(player);
            }
        }
        return true;
    }

    private final class View {
        private final Player viewer;
        private final HistoryPanel<ItemStack> panel;
        private final Location eye;
        private final Vector forward, right, up;
        private final Quaternionf rotation;
        private final double distance, pixel;
        private final List<Screen.Button> buttons = new ArrayList<>();
        private final List<Entity> entities = new ArrayList<>();
        private final int expires = Bukkit.getCurrentTick() + 1200;
        private int nextClick = Bukkit.getCurrentTick() + 4;

        View(Player viewer, HistoryPanel<ItemStack> panel) {
            this.viewer = viewer;
            this.panel = panel;
            eye = viewer.getEyeLocation();
            double yaw = Math.toRadians(eye.getYaw());
            forward = eye.getDirection().normalize();
            right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
            up = right.clone().crossProduct(forward).normalize();
            rotation = new Quaternionf().rotationYXZ((float) (Math.PI - yaw), (float) -Math.toRadians(eye.getPitch()), 0);
            var hit = viewer.getWorld().rayTraceBlocks(eye, forward, 1.4);
            distance = hit == null ? 1.2 : Math.clamp(hit.getHitPosition().distance(eye.toVector()) * .85, .25, 1.2);
            pixel = .0046 * distance;
        }

        boolean valid() {
            return viewer.isOnline() && viewer.getWorld() == eye.getWorld() && panel.valid()
                    && Bukkit.getCurrentTick() < expires && viewer.getEyeLocation().distanceSquared(eye) < 1.5
                    && viewer.getOpenInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING;
        }

        String target() {
            var now = viewer.getEyeLocation();
            var delta = now.toVector().subtract(eye.toVector());
            var look = now.getDirection();
            return Screen.hit(buttons, Screen.intersect(delta.dot(right), delta.dot(up), delta.dot(forward),
                    look.dot(right), look.dot(up), look.dot(forward), distance, pixel)).orElse(null);
        }

        Location at(double x, double y, double depth) {
            var point = eye.clone().add(forward.clone().multiply(distance - depth * pixel))
                    .add(right.clone().multiply(x * pixel)).add(up.clone().multiply(y * pixel));
            point.setYaw(0); point.setPitch(0);
            return point;
        }

        <T extends Entity> void spawn(Location at, Class<T> type, Consumer<T> configure) {
            var entity = viewer.getWorld().spawn(at, type, e -> {
                e.setVisibleByDefault(false);
                e.setPersistent(false);
                e.setInvulnerable(true);
                if (e instanceof Display d) d.setBrightness(new Display.Brightness(15, 15));
                configure.accept(e);
            });
            entities.add(entity);
            viewer.showEntity(plugin, entity);
        }

        void remove() {
            entities.forEach(Entity::remove);
            entities.clear();
            buttons.clear();
        }

        void text(Location location, String value, int color, double sx, double sy) {
            spawn(location, TextDisplay.class, label -> {
                label.setLineWidth(1024);
                label.setText(value);
                label.setBackgroundColor(Color.fromARGB(color));
                label.setTransformation(new Transformation(new Vector3f(), new Quaternionf(rotation),
                        new Vector3f((float)(pixel * 40 * sx), (float)(pixel * 40 * sy), 1), new Quaternionf()));
            });
        }

        void rectangle(double x, double y, double width, double height, int color, int depth) {
            text(at(x-width/34, y-height/2, depth), "    ", color, width/17, height/10);
        }

        void label(double x, double y, String value, double size) {
            text(at(x-size/2, y-size*4.5, 2), value, 0, size, size);
        }

        void draw() {
            remove();
            rectangle(0, 0, 308, 188, 0xf4142030, 0);
            rectangle(0, 77, 304, 30, 0xff206765, 1);
            label(0, 83, "§f§l" + panel.title(), 1.25);
            label(0, 69, panel.summary(), .95);
            if (panel.payments().isEmpty()) label(0, 0, panel.empty(), 1.3);
            int index = 0;
            for (var row : panel.payments()) {
                int y = 46 - 31 * index++;
                rectangle(0, y, 300, 29, 0xfa22384b, 1);
                spawn(at(-135, y, 4), ItemDisplay.class, icon -> {
                    icon.setItemStack(row.item().clone());
                    icon.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
                    float size = (float) (20 * pixel);
                    icon.setTransformation(new Transformation(new Vector3f(), new Quaternionf(rotation).rotateY((float) Math.PI),
                            new Vector3f(size, size, size * .02f), new Quaternionf()));
                });
                var names = row.productLines();
                label(-75, names.size() == 1 ? y : y + 5, "§f" + names.getFirst(), .93);
                if (names.size() > 1) label(-75, y - 6, "§f" + names.getLast(), .82);
                label(27, y + 5, "§b" + HistoryPanel.fit(row.shop(), 20), .91);
                label(27, y - 6, "§7" + HistoryPanel.fit(row.location(), 32), .66);
                label(118, y + 5, row.price(), Math.min(.97, 10d / row.price().length()));
                label(118, y - 6, row.when(), .72);
            }
            var actions = new ArrayList<>(panel.actions());
            actions.add(new Panel.Action("close", 8, "barrier", "Close", List.of()));
            for (int i = 0; i < actions.size(); i++) {
                var action = actions.get(i);
                var button = Screen.footer(action.id(), i, actions.size());
                buttons.add(button);
                rectangle(button.x(), button.y(), button.width(), button.height(), 0xff395d71, 1);
                label(button.x(), button.y(), action.title(), 1);
                spawn(at(button.x(), button.y(), 0).subtract(0, pixel * 16, 0), Interaction.class, hit -> {
                    hit.setInteractionWidth((float) (button.width() * pixel));
                    hit.setInteractionHeight((float) (32 * pixel));
                    hit.setResponsive(true);
                });
            }
        }
    }
}
