package codes.castled.banking;

import codes.castled.stall.shop.ShopLocation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Every card reader and the stalls it serves, saved with the world. A block is a reader exactly as long as
 * at least one stall is linked to it, and a stall has one reader at most.
 */
public final class Readers
{
    private static final String FILE = "readers.json";

    public record Reader(ShopLocation block, UUID owner, List<UUID> shops)
    {
        public Reader
        {
            shops = List.copyOf(shops);
        }
    }

    private record Saved(List<Reader> readers) {}

    private final BankFiles files;
    private final Map<ShopLocation, Reader> byBlock = new HashMap<>();
    private final Map<UUID, ShopLocation> byShop = new HashMap<>();

    public Readers(Path folder) throws IOException
    {
        files = new BankFiles(folder);
        if (Files.notExists(folder.resolve(FILE))) return;
        for (Reader reader : files.read(FILE, Saved.class).readers()) index(reader);
    }

    public synchronized Optional<Reader> at(ShopLocation block)
    {
        return Optional.ofNullable(byBlock.get(block));
    }

    public synchronized Optional<Reader> of(UUID shop)
    {
        return Optional.ofNullable(byShop.get(shop)).map(byBlock::get);
    }

    /** The readers within {@code range} blocks of {@code block}. */
    public synchronized List<Reader> near(ShopLocation block, int range)
    {
        return byBlock.values().stream().filter(reader -> within(reader.block(), block, range)).toList();
    }

    /**
     * Links a stall to the reader at {@code block}, taking it from any other reader.
     *
     * @return false if the reader already serves {@code most} stalls
     */
    public synchronized boolean link(ShopLocation block, UUID owner, UUID shop, int most) throws IOException
    {
        Reader reader = byBlock.getOrDefault(block, new Reader(block, owner, List.of()));
        if (!reader.owner().equals(owner)) return false;
        if (reader.shops().contains(shop)) return true;
        if (reader.shops().size() >= most) return false;
        var shops = new ArrayList<>(reader.shops());
        shops.add(shop);
        change(without(shop), new Reader(block, reader.owner(), shops));
        return true;
    }

    /** Unlinks a stall. Its reader becomes an ordinary block again if it was the last one. */
    public synchronized void unlink(UUID shop) throws IOException
    {
        if (byShop.containsKey(shop)) change(without(shop), null);
    }

    /** Forgets the reader at {@code block}. Returns the stalls it served. */
    public synchronized List<UUID> remove(ShopLocation block) throws IOException
    {
        Reader reader = byBlock.get(block);
        if (reader == null) return List.of();
        var left = new HashMap<>(byBlock);
        left.remove(block);
        change(left, null);
        return reader.shops();
    }

    private Map<ShopLocation, Reader> without(UUID shop)
    {
        var next = new HashMap<>(byBlock);
        ShopLocation block = byShop.get(shop);
        if (block == null) return next;
        Reader old = next.get(block);
        var shops = old.shops().stream().filter(id -> !id.equals(shop)).toList();
        if (shops.isEmpty()) next.remove(block);
        else next.put(block, new Reader(block, old.owner(), shops));
        return next;
    }

    /** Memory follows the file, so a failed save changes nothing. */
    private void change(Map<ShopLocation, Reader> next, Reader added) throws IOException
    {
        if (added != null) next.put(added.block(), added);
        files.put(FILE, new Saved(List.copyOf(next.values())));
        byBlock.clear();
        byShop.clear();
        next.values().forEach(this::index);
    }

    private void index(Reader reader)
    {
        byBlock.put(reader.block(), reader);
        for (UUID shop : reader.shops()) byShop.put(shop, reader.block());
    }

    static boolean within(ShopLocation a, ShopLocation b, int range)
    {
        double x = (double) a.x() - b.x(), y = (double) a.y() - b.y(), z = (double) a.z() - b.z();
        return a.world().equals(b.world()) && x * x + y * y + z * z <= (double) range * range;
    }
}
