package codes.castled.stall.fabric;

import com.mojang.math.Transformation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Method;
import java.util.*;

/** The display object allocates a vanilla entity ID and serializes vanilla metadata.
 * Never register it in a level or a tracker. Only its intended viewer sees the packets. */
final class PacketSurface {
    private static final class Access {
        static Method setter(Class<?> type, String name, Class<?> arg) {
            try {
                Method method = type.getDeclaredMethod(name, arg);
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }
        static final Method TRANSFORM = setter(Display.class, "setTransformation", Transformation.class),
                DELAY = setter(Display.class, "setTransformationInterpolationDelay", int.class),
                DURATION = setter(Display.class, "setTransformationInterpolationDuration", int.class),
                BILLBOARD = setter(Display.class, "setBillboardConstraints", Display.BillboardConstraints.class),
                TEXT = setter(Display.TextDisplay.class, "setText", Component.class),
                WIDTH = setter(Display.TextDisplay.class, "setLineWidth", int.class),
                BG = setter(Display.TextDisplay.class, "setBackgroundColor", int.class),
                ITEM = setter(Display.ItemDisplay.class, "setItemStack", ItemStack.class),
                BLOCK = setter(Display.BlockDisplay.class, "setBlockState", BlockState.class);
    }
    private static void set(Method method, Display obj, Object value) {
        try { method.invoke(obj, value); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    enum Kind { TEXT, ITEM, GLASS }
    private record Part(Display display, Vec3 position, Object value, int color, float scale, float height) {}
    private final Map<String,Part> parts = new HashMap<>();
    private final Set<String> keep = new HashSet<>();
    private final ServerPlayer player;
    private final Quaternionf rotation;
    PacketSurface(ServerPlayer player, Quaternionf rotation) {
        this.player = player;
        this.rotation = rotation;
    }
    void text(String key, Vec3 pos, Component text, int color, double size, double height) {
        draw(key, Kind.TEXT, pos, text, color, (float) size, (float) height);
    }
    void item(String key, Vec3 pos, ItemStack stack, double size) {
        draw(key, Kind.ITEM, pos, stack, 0, (float) size, (float) size);
    }
    void glass(Vec3 bottomCorner) {
        draw("glass", Kind.GLASS, bottomCorner, Blocks.GLASS.defaultBlockState(), 0, .84f,.84f);
    }
    private void draw(String key, Kind kind, Vec3 pos, Object value, int color, float size, float height) {
        keep.add(key);
        Part old = parts.get(key);
        // A surviving offer can move when an earlier row is removed. Keep its hit box and
        // display together, without resending unchanged parts of the screen.
        if (old != null && !old.position.equals(pos)) {
            player.connection.send(new ClientboundRemoveEntitiesPacket(old.display.getId()));
            old = null;
        }
        boolean changed = old == null || !(value instanceof ItemStack stack
                ? old.value instanceof ItemStack before && ItemStack.matches(before, stack) : value.equals(old.value));
        if (!changed && old.color == color && old.scale == size && old.height == height) return;
        Display d = old != null ? old.display : switch (kind) {
            case TEXT -> new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, player.level());
            case ITEM -> new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, player.level());
            case GLASS -> new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, player.level());
        };
        if (old == null) {
            set(Access.DURATION, d, rotation == null ? 5 : 3);
            if (kind == Kind.TEXT) set(Access.WIDTH, d, 1024);
            if (rotation == null && kind != Kind.GLASS)
                set(Access.BILLBOARD, d, Display.BillboardConstraints.CENTER);
        }
        if (changed) set(switch (kind) {case TEXT -> Access.TEXT; case ITEM -> Access.ITEM; case GLASS -> Access.BLOCK;}, d, value);
        if (kind == Kind.TEXT && (old == null || old.color != color)) set(Access.BG, d, color);
        if (old == null || old.scale != size || old.height != height) {
            set(Access.TRANSFORM, d, new Transformation(new Vector3f(),
                    rotation == null ? new Quaternionf() : new Quaternionf(rotation), new Vector3f(size,height,size), new Quaternionf()));
            set(Access.DELAY, d, 0);
        }
        parts.put(key, new Part(d, pos, value instanceof ItemStack stack ? stack.copy() : value, color, size, height));
        if (old == null) player.connection.send(new ClientboundAddEntityPacket(d.getId(), d.getUUID(),
                pos.x, pos.y, pos.z, 0, 0, d.getType(), 0, Vec3.ZERO, 0));
        var dirty = d.getEntityData().packDirty();
        if (dirty != null && !dirty.isEmpty()) player.connection.send(new ClientboundSetEntityDataPacket(d.getId(), dirty));
    }
    void finish() {
        int[] removed = parts.entrySet().stream().filter(e -> !keep.contains(e.getKey()))
                .mapToInt(e -> e.getValue().display.getId()).toArray();
        if (removed.length > 0) player.connection.send(new ClientboundRemoveEntitiesPacket(removed));
        parts.keySet().retainAll(keep);
        keep.clear();
    }
    void close() { keep.clear(); finish(); }
}
