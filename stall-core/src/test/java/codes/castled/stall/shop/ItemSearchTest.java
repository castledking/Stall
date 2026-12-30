package codes.castled.stall.shop;

import codes.castled.stall.offer.Offer;
import codes.castled.stall.offer.OfferItem;
import codes.castled.stall.offer.OfferSlots;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemSearchTest
{
    private static final ShopLocation HERE = new ShopLocation("minecraft:overworld", 0, 64, 0);

    private final ItemSearch<String> search = new ItemSearch<>(List::of);

    private static Shop<String> shop(String world, int x, String cost, String reward)
    {
        Shop<String> shop = new Shop<>(UUID.randomUUID(), UUID.randomUUID(), "Someone", new ShopLocation(world, x, 64, 0), false);
        OfferSlots<String> costs = OfferSlots.empty(true), rewards = OfferSlots.empty(false);
        shop.addOffer(new Offer<>(UUID.randomUUID(), costs.with(0, new OfferItem<>(cost, 1)), rewards.with(0, new OfferItem<>(reward, 1))));
        return shop;
    }

    private List<Integer> find(List<Shop<String>> shops, boolean buying, String query, int left)
    {
        return search.find(shops, Shop::completeOffers, buying, query, shop -> offer -> shop.location().x() == 5 ? 0 : left, HERE)
                .stream().map(hit -> hit.shop().location().x()).toList();
    }

    @Test
    void anExactNameHidesLongerOnes()
    {
        var shops = List.of(shop("minecraft:overworld", 1, "stone", "diamond_sword"), shop("minecraft:overworld", 2, "stone", "diamond"));
        assertEquals(List.of(2), find(shops, true, "minecraft:diamond", 1));
        assertEquals(List.of(1), find(shops, true, "Diamond Sw", 1));
        assertEquals(List.of(1, 2), find(shops, true, "diam", 1));
        assertTrue(find(shops, true, "  ", 1).isEmpty());
        assertTrue(find(shops, true, "gold", 1).isEmpty());
    }

    @Test
    void buyingLooksAtWhatShopsGiveAndSellingAtWhatTheyTake()
    {
        var shops = List.of(shop("minecraft:overworld", 1, "emerald", "bread"), shop("minecraft:overworld", 2, "bread", "emerald"));
        assertEquals(List.of(1), find(shops, true, "bread", 1));
        assertEquals(List.of(2), find(shops, false, "bread", 1));
        assertEquals(List.of("bread", "emerald"), search.ids(shops, Shop::completeOffers, true));
    }

    @Test
    void switchingToMoneyHidesOldBarterCostsFromResultsAndSuggestions()
    {
        var shop = shop("minecraft:overworld", 1, "emerald", "diamond");
        shop.customize(shop.appearance().kind("bank"));
        var shops = List.of(shop);
        assertEquals(List.of(1), find(shops, true, "diamond", 1));
        assertTrue(find(shops, false, "emerald", 1).isEmpty());
        assertTrue(search.ids(shops, Shop::completeOffers, false).isEmpty());
    }

    @Test
    void nearestFirstThenOtherWorldsAndSoldOutLast()
    {
        var shops = List.of(shop("minecraft:overworld", 5, "a", "bread"), shop("minecraft:the_nether", 1, "a", "bread"),
                shop("minecraft:overworld", 90, "a", "bread"), shop("minecraft:overworld", -20, "a", "bread"));
        assertEquals(List.of(-20, 90, 1, 5), find(shops, true, "bread", ItemSearch.UNKNOWN));
    }
}
