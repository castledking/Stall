package codes.castled.stall.paper;

import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.shop.StallSigns;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sends sign overlays only to individual viewers. The world and its sign text are never changed. */
final class PaperSignViews
{
    private record View(long since, List<String> lines, BlockData data) {}
    private record VirtualPlacement(ShopLocation pos, Block block, BlockData data) {}
    private static final BlockFace[] CARDINAL = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    private final Map<UUID, Map<ShopLocation, View>> viewers = new ConcurrentHashMap<>();
    private final PaperShops shops;

    PaperSignViews(PaperShops shops) { this.shops = shops; }

    void tick(long now)
    {
        if (!shops.config().signDisplay() && viewers.isEmpty()) return;
        for (Player player : Bukkit.getOnlinePlayers())
        {
            shops.scheduler().entity(player, () -> refresh(player, now));
        }
    }

    private void refresh(Player player, long now)
    {
        if (!player.isOnline()) return;
        var location = player.getLocation();
        World world = location.getWorld();
        String key = world.getKey().toString();
        var previous = viewers.getOrDefault(player.getUniqueId(), Map.of());
        Map<ShopLocation, View> next = new HashMap<>();
        var config = shops.config();
        int range = StallSigns.RANGE;
        if (config.signDisplay())
        {
            for (var shop : shops.registry().nearby(key, location.getBlockX(), location.getBlockY(), location.getBlockZ(), range))
            {
                if (!shops.isActive(shop)) continue;
                var anchor = shop.location();
                boolean real = shop.sign().isPresent();
                if (!real && !config.tokenSignDisplay()) continue;
                ShopLocation pos;
                Block block;
                BlockData data;
                if (real)
                {
                    pos = shop.sign().orElseThrow();
                    block = loadedBlock(world, pos);
                    if (block == null || !isStallSign(block)) continue;
                    data = block.getBlockData();
                }
                else
                {
                    VirtualPlacement placed = virtualSign(world, key, anchor, location);
                    if (placed == null) continue;
                    if (!FoliaSupport.PRESENT && placed.pos().y()>anchor.y() && shops.presentation.enabled() && shop.appearance().glass()
                            && shop.offers().stream().anyMatch(o -> !o.rewards().isEmpty())) continue;
                    pos = placed.pos();
                    block = placed.block();
                    data = placed.data();
                }
                var stock = shops.stock(shop);
                if (stock.isEmpty()) continue;
                var summary = StallSigns.summarize(shop, stock.get().slots(), PaperStackRules.INSTANCE, BukkitItems::name);
                View old = previous.get(pos);
                long since = old == null ? now : old.since();
                var lines = summary.lines(config.signLines(), config.signSellingFormat(), config.scrollSignItems(),
                        config.signScrollStepTicks(), config.signScrollPauseTicks(), config.signScrollWidth(), now - since);
                View view = new View(since, lines, data);
                next.put(pos, view);
                if (!view.equals(old) || now % 40 == 0)
                {
                    if (!real && (old == null || !data.equals(old.data()) || now % 40 == 0))
                    {
                        player.sendBlockChange(block.getLocation(), data);
                    }
                    player.sendSignChange(block.getLocation(), lines.toArray(String[]::new));
                }
            }
        }
        for (ShopLocation pos : previous.keySet())
        {
            if (pos.world().equals(key) && !next.containsKey(pos)) restore(player, loadedBlock(world, pos));
        }
        if (next.isEmpty()) viewers.remove(player.getUniqueId());
        else viewers.put(player.getUniqueId(), next);
    }

    private static void restore(Player player, Block block)
    {
        if (block == null) return;
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        if (block.getState() instanceof Sign sign) player.sendBlockUpdate(block.getLocation(), sign);
    }

    void forget(UUID player) { viewers.remove(player); }

    void clear()
    {
        for (Player player : Bukkit.getOnlinePlayers())
        {
            var previous = viewers.remove(player.getUniqueId());
            if (previous == null) continue;
            shops.scheduler().entity(player, () -> {
                World world = player.getWorld();
                for (ShopLocation pos : previous.keySet())
                    if (pos.world().equals(world.getKey().toString())) restore(player, loadedBlock(world, pos));
            });
        }
    }

    static Block loadedBlock(World world, ShopLocation pos)
    {
        return pos.y() >= world.getMinHeight() && pos.y() < world.getMaxHeight()
                && world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4) && FoliaSupport.owns(world, pos.x() >> 4, pos.z() >> 4)
                ? world.getBlockAt(pos.x(), pos.y(), pos.z()) : null;
    }

    @SuppressWarnings("deprecation")
    static boolean isStallSign(Block block)
    {
        return block.getState() instanceof Sign sign && StallSigns.isHeader(sign.getLine(0));
    }

    private static VirtualPlacement virtualSign(World world, String key, ShopLocation anchor, org.bukkit.Location viewer)
    {
        Block container = loadedBlock(world, anchor);
        if (container != null && container.getBlockData() instanceof Directional directional)
        {
            BlockFace front = directional.getFacing();
            if (isCardinal(front))
            {
                VirtualPlacement onFront = wallPlacement(world, key, anchor, front);
                if (onFront != null) return onFront;
            }
        }
        for (BlockFace face : CARDINAL)
        {
            VirtualPlacement side = wallPlacement(world, key, anchor, face);
            if (side != null) return side;
        }
        ShopLocation above = new ShopLocation(key, anchor.x(), anchor.y() + 1, anchor.z());
        Block block = loadedBlock(world, above);
        if (block == null || !block.getType().isAir()) return null;
        return new VirtualPlacement(above, block,
                facingSign(viewer.getX() - above.x() - 0.5, viewer.getZ() - above.z() - 0.5));
    }

    private static VirtualPlacement wallPlacement(World world, String key, ShopLocation anchor, BlockFace face)
    {
        ShopLocation pos = new ShopLocation(key, anchor.x() + face.getModX(), anchor.y(), anchor.z() + face.getModZ());
        Block block = loadedBlock(world, pos);
        if (block == null || !block.getType().isAir()) return null;
        var sign = (WallSign) Material.OAK_WALL_SIGN.createBlockData();
        sign.setFacing(face);
        return new VirtualPlacement(pos, block, sign);
    }

    private static boolean isCardinal(BlockFace face)
    {
        return face == BlockFace.NORTH || face == BlockFace.SOUTH || face == BlockFace.EAST || face == BlockFace.WEST;
    }

    private static BlockData facingSign(double dx, double dz)
    {
        var sign = (Rotatable) Material.OAK_SIGN.createBlockData();
        sign.setRotation(Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? BlockFace.EAST : BlockFace.WEST)
                : (dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH));
        return sign;
    }
}
