package codes.castled.banking;

import codes.castled.stall.shop.ShopLocation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Placement provenance survives unloaded chunks and restarts. Limits always come from live blocks. */
final class ReaderUpgrades<P, I> {
    private static final String FILE = "upgrades.json";
    private static final int[][] FACES = {{0,1,0},{0,-1,0},{0,0,-1},{1,0,0},{0,0,1},{-1,0,0}};
    private record Mark(ShopLocation at, UUID owner, String name, String block) {}
    private record Saved(List<Mark> placements) {}
    record Limits(String name, int radius, int maxStalls) {}

    private final Host<P,I> host;
    private final BankFiles files;
    private final Map<ShopLocation, Mark> marks = new HashMap<>();

    ReaderUpgrades(Host<P,I> host, Path directory) throws IOException {
        this.host = host;
        files = new BankFiles(directory);
        if (Files.exists(directory.resolve(FILE))) {
            for (var mark : files.read(FILE, Saved.class).placements()) marks.put(mark.at(), mark);
        }
    }

    static List<ShopLocation> neighbors(ShopLocation at) {
        var result = new java.util.ArrayList<ShopLocation>(6);
        for (var d : FACES) result.add(new ShopLocation(at.world(), at.x()+d[0], at.y()+d[1], at.z()+d[2]));
        return result;
    }

    Limits limits(BankConfig config, ShopLocation reader, UUID owner) {
        if (config.upgradesEnabled()) for (var at : neighbors(reader)) {
            var mark = marks.get(at);
            if (config.specialItems() && (mark == null || !mark.owner().equals(owner))) continue;
            String actual = host.blockId(at).orElse(null);
            if (actual == null) continue;
            for (var entry : config.upgrades().entrySet()) {
                var tier = entry.getValue();
                if (!actual.equals(tier.block())) continue;
                if (config.specialItems() && (!mark.name().equals(entry.getKey()) || !mark.block().equals(actual))) continue;
                return new Limits(entry.getKey(), tier.radius(), tier.maxStalls());
            }
        }
        return new Limits("", config.radius(), config.maxStalls());
    }

    boolean marked(ShopLocation at) {
        var mark = marks.get(at);
        return mark != null && host.blockId(at).filter(mark.block()::equals).isPresent();
    }

    boolean mayBreak(P player, ShopLocation at) {
        return !marked(at) || marks.get(at).owner().equals(host.id(player)) || host.admin(player);
    }

    void placed(P player, ShopLocation at, I item, BankConfig config) throws IOException {
        String name = item == null ? "" : host.upgradeTag(item);
        var tier = config.upgrades().get(name);
        if (tier != null && host.blockId(at).filter(tier.block()::equals).isPresent()) {
            save(at, new Mark(at, host.id(player), name, tier.block()));
        } else remove(at);
    }

    void remove(ShopLocation at) throws IOException {
        if (marks.containsKey(at)) save(at, null);
    }

    private void save(ShopLocation at, Mark mark) throws IOException {
        if (java.util.Objects.equals(marks.get(at), mark)) return;
        var next = new HashMap<>(marks);
        if (mark == null) next.remove(at);
        else next.put(at, mark);
        files.put(FILE, new Saved(List.copyOf(next.values())));
        marks.clear();
        marks.putAll(next);
    }
}
