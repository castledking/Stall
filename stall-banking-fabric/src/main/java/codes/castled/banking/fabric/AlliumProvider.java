package codes.castled.banking.fabric;

import codes.castled.banking.EconomyProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.OptionalLong;
import java.util.UUID;

/** Allium's own transfers, which record each order with the balances it changed. */
final class AlliumProvider implements EconomyProvider
{
    private final MinecraftServer server;
    private final Path world;
    private final Method settle;
    private final Method enabled;
    private final Method balance;

    AlliumProvider(MinecraftServer server) throws ReflectiveOperationException
    {
        this.server = server;
        this.world = server.getWorldPath(LevelResource.ROOT);
        var api = Class.forName("codes.castled.allium.portable.AlliumEconomyApi");
        this.settle = api.getMethod("settleNative", Path.class, Object.class, UUID.class, UUID.class, UUID.class, long.class, boolean.class);
        this.enabled = api.getMethod("nativeTransfersAvailable", Path.class, Object.class);
        this.balance = api.getMethod("getBalance", Path.class, UUID.class);
        if (!active()) throw new IllegalStateException("Allium native economy is not active");
    }

    @Override
    public boolean active()
    {
        try
        {
            return Boolean.TRUE.equals(enabled.invoke(null, world, server));
        }
        catch (ReflectiveOperationException | LinkageError failure)
        {
            return false;
        }
    }

    @Override
    public OptionalLong balance(UUID player)
    {
        try
        {
            return balance.invoke(null, world, player) instanceof BigDecimal amount
                    ? OptionalLong.of(amount.movePointRight(2).setScale(0, RoundingMode.FLOOR).longValueExact()) : OptionalLong.empty();
        }
        catch (ReflectiveOperationException | ArithmeticException | LinkageError failure)
        {
            return OptionalLong.empty();
        }
    }

    @Override
    public Outcome settle(UUID id, UUID from, UUID to, long amount, boolean lookup) throws IOException
    {
        try
        {
            return Outcome.valueOf((String) settle.invoke(null, world, server, id, from, to, amount, lookup));
        }
        catch (ReflectiveOperationException | LinkageError failure)
        {
            throw new IOException("Cannot confirm Allium receipt for " + id, failure);
        }
    }
}
