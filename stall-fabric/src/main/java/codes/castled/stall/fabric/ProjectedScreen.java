package codes.castled.stall.fabric;

import codes.castled.stall.config.LegacyText;
import codes.castled.stall.menu.Screen;
import codes.castled.stall.menu.Screen.Button;
import codes.castled.stall.offer.OfferItem;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A menu made of text and item displays that only its viewer receives, facing them from where they stood
 * when it opened. They aim at a button and right-click or press the swap-hands key to use it. Coordinates
 * are {@link Screen}'s: one unit is one font pixel at size 1.
 */
abstract class ProjectedScreen
{
    /** Blocks per unit, for a screen one block away. */
    private static final double PIXEL = .0046;
    private static final int NAVY = 0xf4142030, TEAL = 0xff206765, TILE = 0xfa22384b, HOT = 0xff395d71;
    private static final int WIDTH = 308, HEIGHT = 188;
    private static final int LIFETIME = 1200;

    protected final FabricShops shops;
    protected final ServerPlayer player;
    private final Vec3 eye, forward, right, up;
    private final double distance, unit;
    private final PacketSurface surface;
    private final List<Button> buttons = new ArrayList<>();
    private final int start;
    private int version, lastDraw, nextClick;
    private String hover = "";
    private boolean released, targetsSent;

    ProjectedScreen(FabricShops shops, ServerPlayer player, double distance)
    {
        this.shops = shops;
        this.player = player;
        // Opening a shop means sneaking. The screen goes where they look once they stand up again.
        this.eye = player.position().add(0, player.getEyeHeight(Pose.STANDING), 0);
        this.forward = player.getLookAngle().normalize();
        double yaw = Math.toRadians(player.getYRot());
        this.right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        this.up = right.cross(forward).normalize();
        this.distance = clear(Math.clamp(distance, .62, 1.55));
        this.unit = PIXEL * this.distance * shops.presentation.size();
        this.surface = new PacketSurface(player, new Quaternionf().rotationYXZ((float) (Math.PI - yaw),
                (float) -Math.toRadians(player.getXRot()), 0));
        this.start = now();
        this.nextClick = start + 4;
    }

    /**
     * {@code wanted}, or less if a block is in the way. The screen looks equally large at any distance, so it
     * only moves in front of what would cover it.
     */
    private double clear(double wanted)
    {
        double nearest = 1, unit = PIXEL * wanted * shops.presentation.size();
        for (int x = -2; x <= 2; x++)
        {
            for (int y = -2; y <= 2; y++)
            {
                Vec3 to = eye.add(forward.scale(wanted)).add(right.scale(x * WIDTH / 4.0 * unit)).add(up.scale(y * HEIGHT / 4.0 * unit));
                var hit = player.level().clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
                if (hit.getType() != HitResult.Type.MISS) nearest = Math.min(nearest, hit.getLocation().distanceTo(eye) / to.distanceTo(eye));
            }
        }
        return Math.max(.2, nearest == 1 ? wanted : wanted * nearest * .94);
    }

    /** Whether the player may still see what this screen shows. */
    abstract boolean permitted();

    /** Changes whenever the content does. A click on anything older only redraws. */
    abstract int version();

    abstract void draw();

    /** Uses a button. Returns whether the screen stays open. */
    abstract boolean press(String id);

    protected final int now()
    {
        return player.level().getServer().getTickCount();
    }

    protected final boolean hovering(String id)
    {
        return id.equals(hover);
    }

    final boolean valid()
    {
        return player.containerMenu == player.inventoryMenu && eye.distanceToSqr(player.getEyePosition()) < 1.5 && permitted();
    }

    final boolean expired()
    {
        if (!player.isShiftKeyDown()) released = true;
        return now() - start > LIFETIME || released && player.isShiftKeyDown();
    }

    final boolean targeted(int id)
    {
        return surface.targeted(id);
    }

    final void close()
    {
        surface.close();
    }

    final void update(boolean force)
    {
        String next = target();
        int tick = now();
        int current = version();
        if (!force && next.equals(hover) && version == current && tick - lastDraw < 10) return;
        lastDraw = tick;
        version = current;
        hover = next;
        buttons.clear();
        panel("frame", 0, 0, WIDTH, HEIGHT, NAVY, 0);
        panel("band", 0, 77, 304, 30, TEAL, 1);
        draw();
        surface.finish();
        if (!targetsSent)
        {
            targetsSent = true;
            // Cover the tilted plane with six small axis-aligned volumes. Their diagonal span also
            // covers the corners when the player faces diagonally or looks straight down.
            double w = WIDTH / 3.0, h = HEIGHT / 2.0;
            for (int column = -1; column <= 1; column++)
            {
                for (int row : new int[]{-1, 1})
                {
                    surface.target(at(column * w, row * h / 2, 0), (float) (Math.hypot(w, h) * unit), (float) (h * unit));
                }
            }
        }
    }

    /** Returns whether the screen stays open. */
    final boolean click()
    {
        if (now() < nextClick) return true;
        nextClick = now() + 5;
        String id = target();
        if (version != version())
        {
            update(true);
            return true;
        }
        if (id.isEmpty()) return true;
        if (!press(id)) return false;
        update(true);
        return true;
    }

    private Vec3 at(double x, double y, double depth)
    {
        return eye.add(forward.scale(distance - depth * unit)).add(right.scale(x * unit)).add(up.scale(y * unit));
    }

    private String target()
    {
        Vec3 offset = player.getEyePosition().subtract(eye), look = player.getLookAngle();
        return Screen.hit(buttons, Screen.intersect(offset.dot(right), offset.dot(up), offset.dot(forward),
                look.dot(right), look.dot(up), look.dot(forward), distance, unit)).orElse("");
    }

    protected final void title(String title, String subtitle)
    {
        label("title", 0, 83, "&f&l" + plain(title, 40), 1.25);
        label("subtitle", 0, 69, subtitle, .95);
    }

    /** One centred line. {@code &} and {@code §} codes both work. */
    protected final void label(String id, double x, double y, String text, double size)
    {
        surface.text(id, at(x - size / 2, y - size * 4.5, 2), FabricText.chat(LegacyText.translate(text)), 0, unit * 40 * size, unit * 40 * size);
    }

    protected final void item(String id, double x, double y, ItemStack stack, double size)
    {
        surface.item(id, at(x, y, 4), stack, unit * size);
    }

    private void panel(String id, double x, double y, double width, double height, int color, double z)
    {
        // The client draws a text's background one pixel wider on its right, so the middle is half a pixel off.
        surface.text(id, at(x - width / 34, y - height / 2, z), Component.literal("    "), color, unit * 40 * width / 17, unit * 40 * height / 10);
    }

    /** Draws a button's background and makes it clickable. Returns whether the player is aiming at it. */
    protected final boolean button(Button button)
    {
        boolean selected = button.id().equals(hover);
        buttons.add(button);
        panel("panel" + button.id(), button.x(), button.y(), button.width(), button.height(), selected ? HOT : TILE, 1);
        return selected;
    }

    /** Up to four labelled buttons along the bottom edge. */
    protected final void footer(List<String> ids, List<String> labels)
    {
        for (int i = 0; i < ids.size(); i++)
        {
            Button button = Screen.footer(ids.get(i), i, ids.size());
            boolean hot = button(button);
            label("label" + ids.get(i), button.x(), button.y(), (hot ? "&b" : "&f") + labels.get(i), 1);
        }
    }

    /** Every item with its amount, cut to {@code budget} characters without losing an amount. */
    protected static String describe(List<OfferItem<ItemStack>> items, int budget)
    {
        int width = (budget - 3 * (items.size() - 1)) / items.size();
        return items.stream().map(i -> plain(i.amount() + "× " + i.item().getHoverName().getString(), width))
                .collect(Collectors.joining(" + "));
    }

    /** Player-chosen text without color codes, cut to {@code limit} characters. */
    protected static String plain(String text, int limit)
    {
        String clean = text.replaceAll("[§&\\p{Cntrl}]", "");
        return clean.codePointCount(0, clean.length()) > limit
                ? clean.substring(0, clean.offsetByCodePoints(0, limit - 1)) + "…" : clean;
    }
}
