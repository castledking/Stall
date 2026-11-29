package codes.castled.stall.shop;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Every shop the server knows, found by the location of its container. Bookkeeping methods are synchronized; world access still belongs to its owning region. */
public final class ShopRegistry<I>
{
    private final Map<ShopLocation, Shop<I>> byLocation = new HashMap<>();

    private record Chunk(String world, int x, int z)
    {
        static Chunk of(ShopLocation pos) { return new Chunk(pos.world(), pos.x() >> 4, pos.z() >> 4); }
    }

    private final Map<Chunk, java.util.Set<Shop<I>>> byChunk = new HashMap<>();
    private final Map<ShopLocation, Shop<I>> bySign = new HashMap<>();

    public synchronized Optional<Shop<I>> atSign(ShopLocation sign)
    {
        return Optional.ofNullable(bySign.get(sign));
    }

    public synchronized Optional<Shop<I>> at(ShopLocation location)
    {
        return Optional.ofNullable(byLocation.get(location));
    }

    /** Whether {@code shop} is still the shop registered at its own location. */
    public synchronized boolean isCurrent(Shop<I> shop)
    {
        return byLocation.get(shop.location()) == shop;
    }

    public synchronized void add(Shop<I> shop)
    {
        if (shop.sign().filter(bySign::containsKey).isPresent())
        {
            throw new IllegalStateException("There is already a shop linked to this sign");
        }
        Shop<I> existing = byLocation.putIfAbsent(shop.location(), shop);
        if (existing != null)
        {
            throw new IllegalStateException("There is already a shop at " + shop.location());
        }
        shop.sign().ifPresent(sign -> bySign.put(sign, shop));
        byChunk.computeIfAbsent(Chunk.of(shop.location()), ignored -> new java.util.LinkedHashSet<>()).add(shop);
    }

    public synchronized boolean clearSign(Shop<I> shop)
    {
        if (byLocation.get(shop.location()) != shop) return false;
        Optional<ShopLocation> old = shop.sign();
        if (old.isEmpty()) return false;
        bySign.remove(old.get(), shop);
        shop.clearSign();
        return true;
    }

    public synchronized boolean setSign(Shop<I> shop, ShopLocation sign)
    {
        if (byLocation.get(shop.location()) != shop) return false;
        Shop<I> existing = bySign.get(sign);
        if (existing != null && existing != shop) return false;
        shop.sign().ifPresent(old -> bySign.remove(old, shop));
        shop.setSign(sign);
        bySign.put(sign, shop);
        return true;
    }

    public synchronized boolean remove(Shop<I> shop)
    {
        if (!byLocation.remove(shop.location(), shop)) return false;
        shop.sign().ifPresent(sign -> bySign.remove(sign, shop));
        Chunk chunk = Chunk.of(shop.location());
        var entries = byChunk.get(chunk);
        entries.remove(shop);
        if (entries.isEmpty()) byChunk.remove(chunk);
        return true;
    }

    public synchronized Collection<Shop<I>> all()
    {
        return List.copyOf(byLocation.values());
    }

    public synchronized List<Shop<I>> inChunk(String world, int x, int z)
    {
        return List.copyOf(byChunk.getOrDefault(new Chunk(world, x, z), java.util.Set.of()));
    }

    public synchronized List<Shop<I>> nearby(String world, int x, int y, int z, int range)
    {
        var result = new java.util.ArrayList<Shop<I>>();
        for (int cx = (x - range) >> 4; cx <= (x + range) >> 4; cx++)
        {
            for (int cz = (z - range) >> 4; cz <= (z + range) >> 4; cz++)
            {
                for (Shop<I> shop : byChunk.getOrDefault(new Chunk(world, cx, cz), java.util.Set.of()))
                {
                    ShopLocation pos = shop.location();
                    if (Math.abs((long) pos.x() - x) <= range && Math.abs((long) pos.y() - y) <= range
                            && Math.abs((long) pos.z() - z) <= range) result.add(shop);
                }
            }
        }
        return result;
    }

    public synchronized long countOwnedBy(UUID owner)
    {
        return byLocation.values().stream().filter(shop -> shop.isOwner(owner)).count();
    }
}
