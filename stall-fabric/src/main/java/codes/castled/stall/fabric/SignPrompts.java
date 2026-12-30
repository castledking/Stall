package codes.castled.stall.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Asks a player for one line of text with the vanilla sign editor. The sign exists only on their client,
 * out of sight behind them, and the real block is sent back as soon as they answer.
 */
final class SignPrompts
{
    private record Pending(ServerLevel level, BlockPos pos, Consumer<String> answer) {}

    /** The editor packets switched from a boolean and getters to a text slot and a record in 26.3. */
    private static final class Packets
    {
        static final Constructor<?> OPEN = ClientboundOpenSignEditorPacket.class.getConstructors()[0];
        static final Object FRONT = front(OPEN.getParameterTypes()[1]);
        static final Method POSITION = Arrays.stream(ServerboundSignUpdatePacket.class.getMethods())
                .filter(method -> method.getReturnType() == BlockPos.class && method.getParameterCount() == 0)
                .findFirst().orElseThrow();

        private static Object front(Class<?> side)
        {
            return side == boolean.class ? Boolean.TRUE : Arrays.stream(side.getEnumConstants())
                    .filter(slot -> ((Enum<?>) slot).name().equals("FRONT")).findFirst().orElseThrow();
        }
    }

    private final Map<UUID, Pending> pending = new HashMap<>();

    /**
     * @param lines the sign's four lines; the first is where the player types
     * @return whether the editor was opened
     */
    boolean ask(ServerPlayer player, List<String> lines, Consumer<String> answer)
    {
        cancel(player);
        BlockPos pos = hidden(player);
        if (pos == null) return false;
        try
        {
            var state = Blocks.OAK_SIGN.defaultBlockState();
            var sign = new SignBlockEntity(pos, state);
            FabricSignText.write(sign, FabricText.itemLines(lines));
            sign.setLevel(player.level());
            var open = (ClientboundOpenSignEditorPacket) Packets.OPEN.newInstance(pos, Packets.FRONT);
            player.closeContainer();
            player.connection.send(new ClientboundBlockUpdatePacket(pos, state));
            player.connection.send(sign.getUpdatePacket());
            player.connection.send(open);
            pending.put(player.getUUID(), new Pending(player.level(), pos, answer));
            return true;
        }
        catch (ReflectiveOperationException | LinkageError failure)
        {
            org.slf4j.LoggerFactory.getLogger("Stall").warn("Could not open the sign editor", failure);
            return false;
        }
    }

    /** Takes the player's answer if {@code packet} is about their prompt's sign. */
    Runnable answer(ServerPlayer player, ServerboundSignUpdatePacket packet, String text)
    {
        Pending prompt = pending.get(player.getUUID());
        if (prompt == null) return null;
        try
        {
            if (!prompt.pos().equals(Packets.POSITION.invoke(packet))) return null;
        }
        catch (ReflectiveOperationException failure)
        {
            throw new IllegalStateException(failure);
        }
        cancel(player);
        return () -> prompt.answer().accept(text.strip());
    }

    /** Drops the player's prompt, if any, and shows them the real block again. */
    private void cancel(ServerPlayer player)
    {
        Pending old = pending.remove(player.getUUID());
        if (old != null && old.level() == player.level() && old.level().hasChunkAt(old.pos()))
        {
            player.connection.send(new ClientboundBlockUpdatePacket(old.pos(), old.level().getBlockState(old.pos())));
        }
    }

    void forget(UUID player)
    {
        pending.remove(player);
    }

    /** A block near enough for the client to keep the editor open, but behind the player and below their feet. */
    private static BlockPos hidden(ServerPlayer player)
    {
        ServerLevel level = player.level();
        double yaw = Math.toRadians(player.getYRot());
        for (int distance : new int[]{2, 1, 0})
        {
            for (int height : new int[]{-3, -2, 4, 3})
            {
                BlockPos pos = BlockPos.containing(player.getX() + Math.sin(yaw) * distance, player.getY() + height,
                        player.getZ() - Math.cos(yaw) * distance);
                if (!level.isOutsideBuildHeight(pos) && level.hasChunkAt(pos) && level.getBlockEntity(pos) == null) return pos;
            }
        }
        return null;
    }
}
