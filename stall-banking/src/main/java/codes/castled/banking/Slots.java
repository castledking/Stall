package codes.castled.banking;

/**
 * Live slots that hold goods, together with a receipt that is saved in the same unit as the items: a barrel
 * with its chunk, a player's inventory with their player data. After a crash the receipt therefore says
 * exactly which orders those slots have already seen.
 *
 * @param <I> the platform's item stack type
 */
public interface Slots<I>
{
    /** Whether these slots can be changed right now. */
    boolean available();

    int size();

    /** A copy of what the slot holds. */
    I get(int slot);

    void set(int slot, I item);

    /** The most of anything one slot can hold. */
    int slotLimit();

    /** The sequence number of the last order applied here, 0 if none. */
    long receipt();

    void receipt(long sequence);

    /** Called after a batch of changes. */
    default void changed()
    {
    }
}
