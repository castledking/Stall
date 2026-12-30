package codes.castled.banking.paper;

import codes.castled.banking.EconomyProvider;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Allium's Paper economy journals a two-account TRANSFER in a single transaction. Never substitute
 * two independent Vault calls. The operation UUID binds the order and its terms, while the ledger's
 * origin/key pair is unique per order even if someone tries to reuse it with different terms.
 */
final class AlliumProvider implements EconomyProvider {
    private final Plugin plugin;
    private final Method instance, manager, module, runtime, ready, engine, balance, synchronous, request, outcome;
    private final Constructor<?> money;
    private final Object transfer;

    AlliumProvider(Plugin plugin) throws ReflectiveOperationException {
        this.plugin = plugin;
        ClassLoader loader = plugin.getClass().getClassLoader();
        Class<?> start = loader.loadClass("codes.castled.allium.PluginStart");
        instance = start.getMethod("getInstance");
        manager = start.getMethod("getModuleManager");
        module = manager.getReturnType().getMethod("getModule", String.class);
        runtime = loader.loadClass("codes.castled.allium.module.EconomyModule").getMethod("runtime");
        Class<?> service = runtime.getReturnType();
        ready = service.getMethod("ready");
        engine = service.getMethod("engine");
        balance = service.getMethod("synchronousBalance", UUID.class);
        String pkg = "codes.castled.allium.economy.";
        Class<?> kind = loader.loadClass(pkg + "EconomyRequest$Kind");
        transfer = kind.getField("TRANSFER").get(null);
        money = loader.loadClass(pkg + "Money").getConstructor(long.class);
        synchronous = service.getMethod("synchronous", loader.loadClass(pkg + "EconomyRequest"));
        request = engine.getReturnType().getMethod("request", UUID.class, String.class, String.class, kind,
                String.class, UUID.class, UUID.class, money.getDeclaringClass());
        outcome = engine.getReturnType().getMethod("outcome", UUID.class);
    }

    private Object service() throws ReflectiveOperationException {
        if (!plugin.isEnabled()) return null;
        Object start = instance.invoke(null);
        if (start == null) return null;
        Object mod = module.invoke(manager.invoke(start), "economy");
        Object service = mod == null ? null : runtime.invoke(mod);
        return service != null && Boolean.TRUE.equals(ready.invoke(service)) ? service : null;
    }

    @Override public boolean active() {
        try { return service() != null; }
        catch (ReflectiveOperationException | LinkageError error) { return false; }
    }

    @Override public OptionalLong balance(UUID player) {
        try {
            Object runtime = service();
            if (runtime == null) return OptionalLong.empty();
            Object result = balance.invoke(runtime, player);
            if (!result.getClass().getSimpleName().equals("Found")) return OptionalLong.empty();
            Object amount = result.getClass().getMethod("available").invoke(result);
            return OptionalLong.of((long) amount.getClass().getMethod("minor").invoke(amount));
        } catch (ReflectiveOperationException | LinkageError error) { return OptionalLong.empty(); }
    }

    @Override public Outcome settle(UUID id, UUID from, UUID to, long cents, boolean lookup) throws IOException {
        try {
            Object runtime = service();
            if (runtime == null) throw new IOException("Allium economy unavailable");
            Object ledger = engine.invoke(runtime);
            String terms = "stall:" + id + ":" + from + ":" + to + ":" + cents;
            UUID operation = UUID.nameUUIDFromBytes(terms.getBytes(StandardCharsets.UTF_8));
            if (lookup) {
                var receipt = (Optional<?>) outcome.invoke(ledger, operation);
                if (receipt.isEmpty()) return Outcome.ABSENT;
                Object result = receipt.get();
                return (boolean) result.getClass().getMethod("committed").invoke(result) ? Outcome.PAID : Outcome.DECLINED;
            }
            Object transferRequest = request.invoke(ledger, operation, "ADDON:Stall", id.toString(), transfer,
                    from.toString(), from, to, money.newInstance(cents));
            Object result = synchronous.invoke(runtime, transferRequest);
            return switch (result.getClass().getSimpleName()) {
                case "Committed" -> Outcome.PAID;
                case "Rejected" -> Outcome.DECLINED;
                default -> throw new IOException("Unconfirmed transfer " + id);
            };
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IOException("Could not confirm Allium order " + id, error);
        }
    }
}
