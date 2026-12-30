package codes.castled.stall.fabric;

import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.shop.StallSigns;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.HangingSignBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Sends sign overlays to one viewer at a time, without placing a block or editing a real sign. */
final class FabricSignViews
{
    private record View(long since, List<String> lines, BlockState state) {}
    private record VirtualPlacement(ShopLocation location, BlockPos pos, BlockState state) {}
    private static final Direction[] CARDINAL = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private final Map<UUID, Map<ShopLocation, View>> viewers = new HashMap<>();
    private final FabricShops shops;

    FabricSignViews(FabricShops shops) { this.shops = shops; }

    void refresh(ServerPlayer player, long now)
    {
        var level = player.level();
        String world = level.dimension().identifier().toString();
        var previous = viewers.getOrDefault(player.getUUID(), Map.of());
        Map<ShopLocation, View> next = new HashMap<>();
        var config = shops.config();
        BlockPos viewer = player.blockPosition();
        if (config.signDisplay())
        {
            for (var shop : shops.registry().nearby(world, viewer.getX(), viewer.getY(), viewer.getZ(), StallSigns.RANGE))
            {
                if (!shops.isActive(level, shop)) continue;
                var anchor = shop.location();
                boolean real = shop.sign().isPresent();
                if (!real && !config.tokenSignDisplay()) continue;
                ShopLocation location;
                BlockPos pos;
                BlockState displayedState;
                SignBlockEntity sign = null;
                if (real)
                {
                    location = shop.sign().orElseThrow();
                    pos = new BlockPos(location.x(), location.y(), location.z());
                    if (!canSend(player, level, pos)) continue;
                    sign = level.getBlockEntity(pos) instanceof SignBlockEntity existing ? existing : null;
                    if (sign == null || !isStallSign(sign)) continue;
                    displayedState = level.getBlockState(pos);
                }
                else
                {
                    VirtualPlacement placed = virtualSign(player, level, world, anchor);
                    if (placed == null) continue;
                    if (placed.location().y()>anchor.y() && shops.presentation.enabled() && shop.appearance().glass()
                            && shop.offers().stream().anyMatch(o -> !o.rewards().isEmpty())) continue;
                    location = placed.location();
                    pos = placed.pos();
                    displayedState = placed.state();
                }
                var stock = shops.stock(level, shop);
                if (stock.isEmpty()) continue;
                var summary = StallSigns.summarize(shop, FabricShops.stockSlots(stock.get()), FabricStackRules.INSTANCE,
                        item -> item.getHoverName().getString());
                View old = previous.get(location);
                long since = old == null ? now : old.since();
                var lines = summary.lines(config.signLines(), config.signSellingFormat(), config.scrollSignItems(),
                        config.signScrollStepTicks(), config.signScrollPauseTicks(), config.signScrollWidth(), now - since);
                View view = new View(since, lines, displayedState);
                next.put(location, view);
                if (view.equals(old) && now % 40 != 0) continue;
                if (!real && (old == null || old.state() != displayedState || now % 40 == 0))
                {
                    player.connection.send(new ClientboundBlockUpdatePacket(pos, displayedState));
                }
                SignBlockEntity display = sign instanceof HangingSignBlockEntity
                        ? new HangingSignBlockEntity(pos, displayedState) : new SignBlockEntity(pos, displayedState);
                FabricSignText.write(display, FabricText.itemLines(lines));
                display.setLevel(level);
                player.connection.send(display.getUpdatePacket());
            }
        }
        for (ShopLocation location : previous.keySet())
        {
            if (!location.world().equals(world) || next.containsKey(location)) continue;
            var pos = new BlockPos(location.x(), location.y(), location.z());
            if (!canSend(player, level, pos)) continue;
            player.connection.send(new ClientboundBlockUpdatePacket(pos, level.getBlockState(pos)));
            if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) player.connection.send(sign.getUpdatePacket());
        }
        if (next.isEmpty()) viewers.remove(player.getUUID());
        else viewers.put(player.getUUID(), next);
    }

    void forget(UUID player) { viewers.remove(player); }
    void clear() { viewers.clear(); }

    static boolean isStallSign(SignBlockEntity sign)
    {
        return StallSigns.isHeader(FabricSignText.header(sign));
    }

    private static boolean canSend(ServerPlayer player, ServerLevel level, BlockPos pos)
    {
        return !level.isOutsideBuildHeight(pos) && level.hasChunkAt(pos)
                && level.getChunkSource().chunkMap.isChunkTracked(player, pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static VirtualPlacement virtualSign(ServerPlayer player, ServerLevel level, String world, ShopLocation anchor)
    {
        BlockPos containerPos = new BlockPos(anchor.x(), anchor.y(), anchor.z());
        if (level.hasChunkAt(containerPos))
        {
            Direction front = horizontalFacing(level.getBlockState(containerPos));
            if (front != null)
            {
                VirtualPlacement onFront = wallPlacement(player, level, world, anchor, front);
                if (onFront != null) return onFront;
            }
        }
        for (Direction dir : CARDINAL)
        {
            VirtualPlacement side = wallPlacement(player, level, world, anchor, dir);
            if (side != null) return side;
        }
        ShopLocation above = new ShopLocation(world, anchor.x(), anchor.y() + 1, anchor.z());
        BlockPos pos = new BlockPos(above.x(), above.y(), above.z());
        if (!canSend(player, level, pos) || !level.getBlockState(pos).isAir()) return null;
        return new VirtualPlacement(above, pos, facingSign(player, pos));
    }

    private static VirtualPlacement wallPlacement(ServerPlayer player, ServerLevel level, String world,
            ShopLocation anchor, Direction dir)
    {
        ShopLocation loc = new ShopLocation(world, anchor.x() + dir.getStepX(), anchor.y(), anchor.z() + dir.getStepZ());
        BlockPos pos = new BlockPos(loc.x(), loc.y(), loc.z());
        if (!canSend(player, level, pos) || !level.getBlockState(pos).isAir()) return null;
        return new VirtualPlacement(loc, pos, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, dir));
    }

    private static Direction horizontalFacing(BlockState state)
    {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
        {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        if (state.hasProperty(BlockStateProperties.FACING))
        {
            Direction dir = state.getValue(BlockStateProperties.FACING);
            if (dir.getAxis().isHorizontal()) return dir;
        }
        return null;
    }

    private static BlockState facingSign(ServerPlayer player, BlockPos pos)
    {
        double dx = player.getX() - pos.getX() - 0.5;
        double dz = player.getZ() - pos.getZ() - 0.5;
        int rotation = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? 12 : 4) : (dz > 0 ? 0 : 8);
        return Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, rotation);
    }
}
