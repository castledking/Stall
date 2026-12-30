package codes.castled.banking;

import codes.castled.banking.Checkout.Change;
import codes.castled.banking.Checkout.Entry;
import codes.castled.banking.Checkout.Line;
import codes.castled.banking.Checkout.Order;
import codes.castled.banking.Checkout.Refusal;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.store.ItemDecodeException;
import codes.castled.stall.trade.StackRules;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Moves an order's goods out of a stall and into a buyer's inventory, each exactly once. Either side may be
 * missing while an earlier order is being recovered; whatever needs it then waits.
 *
 * @param <I> the platform's item stack type
 */
final class Goods<I> implements Checkout.Inventory
{
    private final StackRules<I> rules;
    private final ItemCodec<I> codec;
    private final Slots<I> stock;
    private final Slots<I> bag;
    private final UUID buyer;

    /**
     * @param stock the stall's slots, or null
     * @param bag the slots {@code buyer} carries items in, or null
     */
    Goods(StackRules<I> rules, ItemCodec<I> codec, Slots<I> stock, Slots<I> bag, UUID buyer)
    {
        this.rules = rules;
        this.codec = codec;
        this.stock = stock;
        this.bag = bag;
        this.buyer = buyer;
    }

    /**
     * Decides which stock slots the lines take from, all on one copy so overlapping offers compete for the
     * same items. Empty if there isn't enough of something.
     */
    Optional<List<Change>> plan(Shop<I> shop, List<Line> lines)
    {
        if (stock == null || !stock.available()) return Optional.empty();
        List<I> left = copy(stock);
        for (Line line : lines)
        {
            var offer = shop.offer(line.offer()).orElse(null);
            if (offer == null || offer.rewards().isEmpty()) return Optional.empty();
            for (var reward : offer.rewards().items())
            {
                int need = Math.multiplyExact(reward.amount(), line.quantity());
                for (int slot = 0; slot < left.size() && need > 0; slot++)
                {
                    I item = left.get(slot);
                    if (rules.isEmpty(item) || !rules.sameItem(item, reward.item())) continue;
                    int take = Math.min(need, rules.count(item));
                    left.set(slot, rules.withCount(item, rules.count(item) - take));
                    need -= take;
                }
                if (need > 0) return Optional.empty();
            }
        }
        var changes = new ArrayList<Change>();
        for (int slot = 0; slot < left.size(); slot++)
        {
            I before = stock.get(slot);
            if (rules.isEmpty(before)) continue;
            int after = rules.isEmpty(left.get(slot)) ? 0 : rules.count(left.get(slot));
            if (after < rules.count(before)) changes.add(new Change(slot, codec.encode(before), rules.count(before), after));
        }
        return Optional.of(changes);
    }

    @Override
    public Optional<Refusal> obstacle(Order order) throws IOException
    {
        if (!matches(order)) return Optional.of(Refusal.STOCK);
        return delivered(order) == null ? Optional.of(Refusal.SPACE) : Optional.empty();
    }

    @Override
    public boolean reserve(Entry entry) throws IOException
    {
        if (stock == null || !stock.available()) return false;
        if (stock.receipt() >= entry.sequence()) return true;
        if (!matches(entry.order())) return false;
        List<I> next = copy(stock);
        for (Change change : entry.order().goods())
        {
            next.set(change.slot(), rules.withCount(next.get(change.slot()), change.after()));
        }
        write(stock, next, entry.sequence());
        return true;
    }

    @Override
    public boolean deliver(Entry entry) throws IOException
    {
        if (!carriedBy(entry.order())) return false;
        if (bag.receipt() >= entry.sequence()) return true;
        List<I> next = delivered(entry.order());
        if (next == null) return false;
        write(bag, next, entry.sequence());
        return true;
    }

    /** Writes every slot and the receipt, or puts everything back if the platform refuses one of them. */
    private void write(Slots<I> slots, List<I> next, long sequence)
    {
        List<I> old = copy(slots);
        long receipt = slots.receipt();
        try
        {
            for (int slot = 0; slot < next.size(); slot++)
            {
                if (same(old.get(slot), next.get(slot))) continue;
                slots.set(slot, next.get(slot));
                if (!same(slots.get(slot), next.get(slot))) throw new IllegalStateException("Slot " + slot + " refused its new contents");
            }
            slots.receipt(sequence);
            slots.changed();
        }
        catch (RuntimeException failure)
        {
            for (int slot = 0; slot < old.size(); slot++) slots.set(slot, old.get(slot));
            slots.receipt(receipt);
            slots.changed();
            throw failure;
        }
    }

    private boolean carriedBy(Order order)
    {
        return bag != null && bag.available() && order.buyer().equals(buyer);
    }

    private boolean matches(Order order) throws IOException
    {
        if (stock == null || !stock.available()) return false;
        for (Change change : order.goods())
        {
            if (change.slot() >= stock.size()) return false;
            I held = stock.get(change.slot());
            if (rules.isEmpty(held) || rules.count(held) != change.before() || !rules.sameItem(decode(change), held)) return false;
        }
        return true;
    }

    /** The buyer's slots with the order's goods added, filling stacks they already have first, or null if they don't fit. */
    private List<I> delivered(Order order) throws IOException
    {
        if (!carriedBy(order)) return null;
        List<I> slots = copy(bag);
        for (Change change : order.goods())
        {
            I item = decode(change);
            int need = change.amount();
            int most = Math.min(rules.maxStackSize(item), bag.slotLimit());
            for (boolean fill : new boolean[]{true, false})
            {
                for (int slot = 0; slot < slots.size() && need > 0; slot++)
                {
                    I held = slots.get(slot);
                    boolean empty = rules.isEmpty(held);
                    if (fill ? empty || !rules.sameItem(held, item) : !empty) continue;
                    int has = empty ? 0 : rules.count(held);
                    int add = Math.min(need, most - has);
                    if (add <= 0) continue;
                    slots.set(slot, rules.withCount(item, has + add));
                    need -= add;
                }
            }
            if (need > 0) return null;
        }
        return slots;
    }

    private I decode(Change change) throws IOException
    {
        try
        {
            return codec.decode(change.item());
        }
        catch (ItemDecodeException failure)
        {
            throw new IOException("Cannot read a purchased item", failure);
        }
    }

    private boolean same(I a, I b)
    {
        boolean empty = rules.isEmpty(a);
        return empty == rules.isEmpty(b) && (empty || rules.count(a) == rules.count(b) && rules.sameItem(a, b));
    }

    private static <I> List<I> copy(Slots<I> slots)
    {
        var copies = new ArrayList<I>(slots.size());
        for (int slot = 0; slot < slots.size(); slot++) copies.add(slots.get(slot));
        return copies;
    }
}
