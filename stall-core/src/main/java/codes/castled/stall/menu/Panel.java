package codes.castled.stall.menu;

import java.util.List;
import java.util.Objects;

/**
 * A list with buttons under it, such as a cart. The model knows nothing about how it is shown: a chest menu
 * and a projected screen both draw it from here and send clicks back by id. Items in it are display copies.
 *
 * <p>All text is {@code §}-coded. The model is asked for its content on every redraw, so it may change
 * between clicks.
 *
 * @param <I> the platform's item stack type
 */
public interface Panel<I>
{
    /** Most entries one panel shows: five chest rows, with the buttons in the sixth. */
    int MAX_ENTRIES = 45;

    /** Columns of the button row, counted from 0. */
    int LAST_COLUMN = 8;

    /**
     * One item in the list.
     *
     * @param id what a click on it is reported as
     * @param item the item to show
     * @param count how many to show on the stack
     * @param title its name
     * @param detail the most important fact about it, shown next to the name where there is room for two columns
     * @param lore lines under the name
     * @param marked whether to make it stand out, such as a selected entry
     */
    record Entry<I>(String id, I item, int count, String title, String detail, List<String> lore, boolean marked)
    {
        public Entry
        {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(item, "item");
            lore = List.copyOf(lore);
        }
    }

    /**
     * One button in the bottom row.
     *
     * @param column 0 to 8
     * @param icon a vanilla item id
     */
    record Action(String id, int column, String icon, String title, List<String> lore)
    {
        public Action
        {
            Objects.requireNonNull(id, "id");
            lore = List.copyOf(lore);
            if (column < 0 || column > LAST_COLUMN)
            {
                throw new IllegalArgumentException("Column " + column);
            }
        }
    }

    String title();

    /** One line about the whole list, such as a total. */
    String summary();

    /** What to say when there are no entries. */
    String empty();

    List<Entry<I>> entries();

    List<Action> actions();

    /** What a click did to the panel. */
    enum Result
    {
        /** Draw it again. */
        REDRAW,
        /** Close it. */
        CLOSE,
        /** The click opened something else in its place. */
        REPLACED
    }

    /**
     * @param id the entry or action clicked
     * @param all whether the player held shift, or used a click that means "all of it"
     */
    Result click(String id, boolean all);

    /** Whether it may stay open. Checked every tick. */
    boolean valid();

    /** Chest rows this many entries need, with the button row and, when there is room, a gap above it. */
    static int rows(int entries)
    {
        int list = Math.clamp((entries + 8) / 9, 1, 5);
        return Math.min(list + 2, 6);
    }
}
