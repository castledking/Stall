package codes.castled.stall.menu;

import codes.castled.stall.shop.Shop;
import java.util.List;

/** One sample per offer. A short shrink/swap/grow cycle is interpolated entirely by the client. */
public record Showcase<I>(I item, boolean small) {
    public static <I> Showcase<I> frame(Shop<I> shop, long tick, int period) {
        List<I> items = shop.offers().stream().limit(6).filter(o -> !o.rewards().isEmpty())
                .map(o -> o.rewards().items().getFirst().item()).toList();
        if (items.isEmpty()) return null;
        int interval = shop.appearance().period() == 0 ? period : shop.appearance().period();
        int index = Math.floorMod(Math.floorDiv(tick, interval), items.size());
        return new Showcase<>(items.get(index), items.size() > 1 && Math.floorMod(tick, interval) >= interval - 5);
    }
}
