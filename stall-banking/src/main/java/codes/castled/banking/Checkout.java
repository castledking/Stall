package codes.castled.banking;

import codes.castled.stall.store.StoredItem;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** One server owns this journal. The stock and inventory adapters store a monotonic receipt with their data. */
public final class Checkout {
    public enum Phase { PREPARED, CANCELLED, PAID, RESERVED, COMPLETE }
    public record Line(UUID offer, int quantity, long unit) {
        public Line {
            Objects.requireNonNull(offer);
            if (quantity < 1 || quantity > 64 || unit < 1) throw new IllegalArgumentException("Invalid quote");
        }
        public long cost() { return Math.multiplyExact(unit, quantity); }
    }
    /** Each entry covers one physical source slot and the exact stack to transfer out of it. */
    public record Change(int slot, StoredItem item, int before, int after) {
        public Change {
            Objects.requireNonNull(item);
            if (slot < 0 || before <= after || after < 0) throw new IllegalArgumentException("Invalid stock change");
        }
        public int amount() { return before - after; }
    }
    public record Order(UUID id, UUID shop, UUID seller, UUID buyer, List<Line> lines, List<Change> goods,
                        String shopName, codes.castled.stall.shop.ShopLocation location) {
        // Pre-history journals have neither snapshot. They still settle using the immutable shop ID.
        public Order(UUID id, UUID shop, UUID seller, UUID buyer, List<Line> lines, List<Change> goods) {
            this(id,shop,seller,buyer,lines,goods,null,null);
        }
        public Order {
            Objects.requireNonNull(id); Objects.requireNonNull(shop); Objects.requireNonNull(seller); Objects.requireNonNull(buyer);
            lines = List.copyOf(lines);
            goods = List.copyOf(goods);
            if (seller.equals(buyer) || lines.isEmpty() || lines.size() > 6 || goods.isEmpty()
                    || lines.stream().map(Line::offer).distinct().count() != lines.size()
                    || goods.stream().map(Change::slot).distinct().count() != goods.size())
                throw new IllegalArgumentException("Invalid order");
        }
        public long total() { return lines.stream().mapToLong(Line::cost).reduce(0,Math::addExact); }
    }
    public record Entry(long sequence, long created, Order order, Phase phase) {
        public Entry {
            Objects.requireNonNull(phase);
            if (sequence < 1 || order.total() <= 0) throw new IllegalArgumentException("Invalid transaction");
        }
        Entry with(Phase next) { return new Entry(sequence, created, order, next); }
    }
    /** Why an order was turned down before any money moved. */
    public enum Refusal { CARD, PRICE, LIMIT, PENDING, STOCK, SPACE }
    public static final class Refused extends IllegalStateException {
        private final Refusal reason;
        Refused(Refusal reason) { super(reason.name()); this.reason = reason; }
        public Refusal reason() { return reason; }
    }
    /** All methods must run under exclusive access to both inventories. Never treat failure as delivery. */
    public interface Inventory {
        /** What keeps the order from being delivered now, or empty if nothing does. */
        Optional<Refusal> obstacle(Order order) throws IOException;
        boolean reserve(Entry entry) throws IOException;
        boolean deliver(Entry entry) throws IOException;
    }
    private record Settings(Map<UUID,UUID> cards, Map<UUID,Long> prices) {
        Settings { cards = Map.copyOf(cards); prices = Map.copyOf(prices); }
    }
    private final EconomyProvider economy;
    private final BankFiles files;
    private volatile long maxTotal;
    private volatile boolean cardRequired;
    private final Set<UUID> unsettled = new LinkedHashSet<>();
    private final Map<UUID,Entry> journal = new LinkedHashMap<>();
    private final Map<UUID,List<UUID>> byShop = new HashMap<>(), byBuyer = new HashMap<>();
    private Settings settings;
    private long sequence;
    private boolean broken;

    public Checkout(Path folder, EconomyProvider economy, long maxTotal, boolean cardRequired) throws IOException {
        this.economy = Objects.requireNonNull(economy);
        configure(maxTotal,cardRequired);
        files = new BankFiles(folder);
        settings = Files.notExists(folder.resolve("accounts.json"))
                ? new Settings(Map.of(),Map.of()) : files.read("accounts.json",Settings.class);
        var entries = new ArrayList<Entry>();
        for (String name : files.orders()) {
            Entry e = files.read(name,Entry.class);
            if (!name.equals(e.order.id+".order")) throw new IOException("Transaction filename mismatch");
            entries.add(e);
        }
        entries.sort(Comparator.comparingLong(Entry::sequence));
        for (var e : entries) {
            if (sequence >= e.sequence) throw new IOException("Duplicate journal sequence");
            sequence = e.sequence;
            index(e);
        }
    }
    public void configure(long maxTotal, boolean cardRequired) {
        if (maxTotal < 1) throw new IllegalArgumentException("Invalid price ceiling");
        this.maxTotal = maxTotal;
        this.cardRequired = cardRequired;
    }
    private void index(Entry e) {
        if (e.phase == Phase.COMPLETE || e.phase == Phase.CANCELLED) unsettled.remove(e.order.id);
        else unsettled.add(e.order.id);
        if (journal.put(e.order.id,e) != null) return;
        byShop.computeIfAbsent(e.order.shop, k -> new ArrayList<>()).add(e.order.id);
        byBuyer.computeIfAbsent(e.order.buyer, k -> new ArrayList<>()).add(e.order.id);
    }
    private void write(String key, Object record) throws IOException {
        if (broken) throw new IOException("Banking storage needs recovery");
        try { files.put(key,record); }
        catch (IOException | RuntimeException error) { broken = true; throw error; }
    }
    private Entry save(Entry e) throws IOException {
        write(e.order.id+".order",e);
        index(e);
        return e;
    }
    private void settings(Settings next) throws IOException { write("accounts.json",next); settings = next; }
    public synchronized boolean healthy() { return !broken; }
    /** Reissuing revokes all copies of the old card, including copies in offline inventories. */
    public synchronized UUID issue(UUID player) throws IOException {
        UUID id = UUID.randomUUID();
        var cards = new HashMap<>(settings.cards);
        cards.put(player,id);
        settings(new Settings(cards, settings.prices));
        return id;
    }
    public synchronized void revoke(UUID player) throws IOException {
        var cards = new HashMap<>(settings.cards);
        cards.remove(player);
        settings(new Settings(cards,settings.prices));
    }
    /** The player's working card, if they were ever given one and didn't revoke it. */
    public synchronized Optional<UUID> card(UUID player) { return Optional.ofNullable(settings.cards.get(player)); }
    public synchronized boolean authorized(UUID player, UUID card) {
        return !cardRequired || card != null && card.equals(settings.cards.get(player));
    }
    public synchronized void price(UUID offer, long cents) throws IOException {
        if (cents <= 0 || cents > maxTotal) throw new IllegalArgumentException("Price outside configured range");
        var prices = new HashMap<>(settings.prices);
        prices.put(offer,cents);
        settings(new Settings(settings.cards,prices));
    }
    public synchronized void clearPrices(Collection<UUID> offers) throws IOException {
        var prices = new HashMap<>(settings.prices);
        if (prices.keySet().removeAll(offers)) settings(new Settings(settings.cards,prices));
    }
    public long maxTotal() { return maxTotal; }
    public synchronized long price(UUID offer) { return settings.prices.getOrDefault(offer,0L); }
    public synchronized List<Entry> history(UUID player) {
        return journal.values().stream().filter(e -> e.order.buyer.equals(player) || e.order.seller.equals(player)).toList();
    }
    public synchronized boolean pending(UUID shop) {
        return byShop.getOrDefault(shop,List.of()).stream().map(journal::get)
                .anyMatch(e -> e.phase == Phase.PAID || e.phase == Phase.PREPARED);
    }
    /** Whether a transfer may have been made for this order. */
    public synchronized boolean recorded(UUID order) { return journal.containsKey(order); }
    public synchronized List<Entry> unresolved() {
        return unsettled.stream().map(journal::get).toList();
    }

    /** The only code path that initiates a transfer. Retries of an existing order never initiate one. */
    public synchronized Phase pay(Order order, UUID card, Inventory inventory) throws IOException {
        if (broken) throw new IllegalStateException("Banking storage needs recovery");
        if (!authorized(order.buyer,card)) throw new Refused(Refusal.CARD);
        Entry prior = journal.get(order.id);
        if (prior != null) {
            if (!prior.order.equals(order)) throw new IllegalStateException("Cart contents changed");
            return prior.phase;
        }
        if (order.lines.stream().anyMatch(l -> price(l.offer) != l.unit)) throw new Refused(Refusal.PRICE);
        if (order.total() > maxTotal) throw new Refused(Refusal.LIMIT);
        if (pending(order.shop) || !recoverBuyer(order.buyer,inventory)) throw new Refused(Refusal.PENDING);
        var obstacle = inventory.obstacle(order);
        if (obstacle.isPresent()) throw new Refused(obstacle.get());
        Entry e = save(new Entry(Math.incrementExact(sequence),System.currentTimeMillis(),order,Phase.PREPARED));
        sequence = e.sequence;
        e = resolve(e,false);
        if (e.phase == Phase.PAID && inventory.reserve(e)) {
            e = save(e.with(Phase.RESERVED));
            if (inventory.deliver(e)) e = save(e.with(Phase.COMPLETE));
        }
        return e.phase;
    }
    private Entry resolve(Entry e, boolean lookup) throws IOException {
        Order o = e.order;
        var outcome = Objects.requireNonNull(economy.settle(o.id,o.buyer,o.seller,o.total(),lookup));
        if (!lookup && outcome == EconomyProvider.Outcome.ABSENT) throw new IOException("Unknown settlement");
        return save(e.with(outcome == EconomyProvider.Outcome.PAID ? Phase.PAID : Phase.CANCELLED));
    }
    /** Revisit committed entries too. The journal may be newer than the last chunk save. */
    public synchronized boolean recoverShop(UUID shop, Inventory inventory) throws IOException {
        for (var id : byShop.getOrDefault(shop,List.of())) {
            Entry e = journal.get(id);
            if (e.phase == Phase.PREPARED) e = resolve(e,true);
            if (e.phase == Phase.CANCELLED) continue;
            if (!inventory.reserve(e)) return false;
            if (e.phase == Phase.PAID) save(e.with(Phase.RESERVED));
        }
        return true;
    }
    /** Stop at the first gap to keep one monotonic, player-local receipt sufficient. */
    public synchronized boolean recoverBuyer(UUID player, Inventory inventory) throws IOException {
        for (var id : byBuyer.getOrDefault(player,List.of())) {
            Entry e = journal.get(id);
            if (e.phase == Phase.CANCELLED) continue;
            if (e.phase == Phase.PREPARED || e.phase == Phase.PAID || !inventory.deliver(e)) return false;
            if (e.phase == Phase.RESERVED) save(e.with(Phase.COMPLETE));
        }
        return true;
    }
}
