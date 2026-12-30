package codes.castled.stall.shop;

import codes.castled.stall.offer.Offer;
import codes.castled.stall.offer.OfferItem;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Finds offers by item, for {@code /finditem}. A search for an item's exact name or id lists only that item, so
 * {@code diamond} doesn't bring up every diamond tool; anything else lists each item whose name has all its words.
 *
 * @param <I> the platform's item stack type
 */
public final class ItemSearch<I>
{
    /** {@link Hit#left()} of a shop whose stock can't be seen because its chunk isn't loaded. */
    public static final int UNKNOWN = -1;

    /** An offer that matched, and how many times its shop can still trade it. */
    public record Hit<I>(Shop<I> shop, Offer<I> offer, int left)
    {
    }

    private final Function<I, List<String>> names;

    /** @param names every name an item can be found by, its id first */
    public ItemSearch(Function<I, List<String>> names)
    {
        this.names = names;
    }

    /**
     * @param buying whether the player wants to buy the item, so shops must give it, or to sell it, so they must take it
     * @param offers the offers of a shop its buyers can use, or none if the shop shouldn't be listed
     */
    public List<Hit<I>> find(Collection<Shop<I>> shops, Function<Shop<I>, List<Offer<I>>> offers, boolean buying,
            String query, Function<Shop<I>, ToIntFunction<Offer<I>>> stock, ShopLocation from)
    {
        String wanted = normalize(query);
        if (wanted.isEmpty())
        {
            return List.of();
        }
        record Match<I>(Shop<I> shop, Offer<I> offer) {}
        List<Match<I>> exact = new ArrayList<>(), loose = new ArrayList<>();
        String[] words = wanted.split(" ");
        for (Shop<I> shop : shops)
        {
            if (!buying && !shop.trades()) continue;
            for (Offer<I> offer : offers.apply(shop))
            {
                int match = match(offer, buying, wanted, words);
                if (match == 2) exact.add(new Match<>(shop, offer));
                else if (match == 1) loose.add(new Match<>(shop, offer));
            }
        }
        var stocks = new IdentityHashMap<Shop<I>, ToIntFunction<Offer<I>>>();
        List<Hit<I>> hits = new ArrayList<>();
        for (var result : exact.isEmpty() ? loose : exact)
        {
            var remaining = stocks.computeIfAbsent(result.shop(), stock);
            hits.add(new Hit<>(result.shop(), result.offer(), remaining.applyAsInt(result.offer())));
        }
        // Nearest first, shops in other worlds after those, and anything sold out last.
        hits.sort(Comparator.comparing((Hit<I> hit) -> hit.left() == 0)
                .thenComparingDouble(hit -> distance(from, hit.shop().location()))
                .thenComparing(hit -> hit.shop().location().toString()));
        return hits;
    }

    /** The ids worth suggesting: everything these offers give, or take. */
    public List<String> ids(Collection<Shop<I>> shops, Function<Shop<I>, List<Offer<I>>> offers, boolean buying)
    {
        return shops.stream().filter(shop -> buying || shop.trades()).flatMap(shop -> offers.apply(shop).stream())
                .flatMap(offer -> offer.side(!buying).items().stream())
                .map(item -> names.apply(item.item()).getFirst()).distinct().sorted().toList();
    }

    /** 2 if an item is exactly what was asked for, 1 if its name has every word, 0 otherwise. */
    private int match(Offer<I> offer, boolean buying, String wanted, String[] words)
    {
        int best = 0;
        for (OfferItem<I> item : offer.side(!buying).items())
        {
            for (String name : names.apply(item.item()))
            {
                String normal = normalize(name);
                if (normal.equals(wanted))
                {
                    return 2;
                }
                boolean all = true;
                for (String word : words)
                {
                    all &= normal.contains(word);
                }
                if (all)
                {
                    best = 1;
                }
            }
        }
        return best;
    }

    private static double distance(ShopLocation from, ShopLocation to)
    {
        if (from == null || !from.world().equals(to.world()))
        {
            return Double.MAX_VALUE;
        }
        return Math.hypot(Math.hypot((double) from.x() - to.x(), (double) from.y() - to.y()), (double) from.z() - to.z());
    }

    /** {@code minecraft:Oak_Log} and {@code oak log} are the same thing to someone typing. */
    static String normalize(String text)
    {
        String lower = text.toLowerCase(Locale.ROOT).replaceAll("§.", "").strip();
        if (lower.startsWith("minecraft:"))
        {
            lower = lower.substring("minecraft:".length());
        }
        return lower.replaceAll("[\\s_]+", " ").strip();
    }
}
