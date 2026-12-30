package codes.castled.banking.fabric;

import codes.castled.banking.EconomyProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;

final class AlliumProvider implements EconomyProvider {
    private final MinecraftServer server;
    private final Path world;
    private final Method settle;
    private final Method enabled;
    AlliumProvider(MinecraftServer server) throws ReflectiveOperationException {
        this.server = server;
        world = server.getWorldPath(LevelResource.ROOT);
        var api = Class.forName("codes.castled.allium.portable.AlliumEconomyApi");
        settle = api.getMethod("settleNative", Path.class,Object.class,UUID.class,UUID.class,UUID.class,long.class,boolean.class);
        enabled = api.getMethod("nativeTransfersAvailable",Path.class,Object.class);
        if (!active()) throw new IllegalStateException("Allium native economy is not active");
    }
    boolean active() {
        try { return Boolean.TRUE.equals(enabled.invoke(null,world,server)); }
        catch (ReflectiveOperationException | LinkageError error) { return false; }
    }
    public Outcome settle(UUID id, UUID from, UUID to, long amount, boolean lookup) throws IOException {
        try { return Outcome.valueOf((String) settle.invoke(null,world,server,id,from,to,amount,lookup)); }
        catch (ReflectiveOperationException | LinkageError error) { throw new IOException("Cannot confirm Allium receipt for "+id,error); }
    }
}
