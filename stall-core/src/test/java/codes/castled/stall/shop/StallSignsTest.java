package codes.castled.stall.shop;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StallSignsTest
{
    private static final List<String> DEFAULT_LINES =
            List.of("&a[Stall]", "&0{owner}", "&0{items} Item(s)", "&0Stock: {stock}");
    private static final StallSigns.Display DISPLAY =
            new StallSigns.Display("Steve", List.of("Netherite Ingot", "Nether Star", "Blaze Rod"), 42);

    @Test
    void theDefaultLayoutShowsOwnerCountAndStock()
    {
        assertEquals(List.of("§a[Stall]", "§0Steve", "§03 Item(s)", "§0Stock: 42"),
                DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 0));
    }

    @Test
    void theCountLineScrollsTheItemListInItsOwnColor()
    {
        var lines = DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 60);
        assertEquals("§0Selling Nether", lines.get(2));
        assertEquals("§0Stock: 42", lines.get(3));
        assertEquals("§0elling Netheri", DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 70).get(2));
    }

    @Test
    void scrollingFollowsTheItemsPlaceholderWhereverItIs()
    {
        var custom = List.of("&a[Stall]", "&9{items} for sale", "&0{owner}", "&0Stock: {stock}");
        var lines = DISPLAY.lines(custom, "Selling {item_list}", true, 60);
        assertEquals("§9Selling Nether", lines.get(1));
        assertEquals("§0Steve", lines.get(2));
    }

    @Test
    void aLayoutWithoutTheItemsPlaceholderNeverScrolls()
    {
        var custom = List.of("&a[Stall]", "&0{owner}", "&0Stock: {stock}", "");
        assertEquals(DISPLAY.lines(custom, "Selling {item_list}", true, 0),
                DISPLAY.lines(custom, "Selling {item_list}", true, 90));
    }

    @Test
    void scrollingCanBeTurnedOff()
    {
        assertEquals("§03 Item(s)", DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", false, 90).get(2));
    }

    @Test
    void scrollTimingAndWidthAreConfigurable()
    {
        assertEquals("§03 Item(s)", DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 4, 20, 10, 19).get(2));
        assertEquals("§0Selling Ne", DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 4, 20, 10, 20).get(2));
        assertEquals("§0elling Net", DISPLAY.lines(DEFAULT_LINES, "Selling {item_list}", true, 4, 20, 10, 24).get(2));
    }

    @Test
    void aSignRequestOnlyLinksAnAdjacentContainerOnce()
    {
        var signs = new StallSigns();
        var player = java.util.UUID.randomUUID();
        var sign = new ShopLocation("minecraft:overworld", 0, 64, 0);
        signs.begin(player, sign);
        assertNull(signs.takeAdjacent(player, new ShopLocation(sign.world(), 2, 64, 0)));
        assertEquals(sign, signs.takeAdjacent(player, new ShopLocation(sign.world(), 1, 64, 0)));
        assertNull(signs.takeAdjacent(player, new ShopLocation(sign.world(), 1, 64, 0)));
        assertTrue(StallSigns.isHeader(" [stall] "));
    }
}
