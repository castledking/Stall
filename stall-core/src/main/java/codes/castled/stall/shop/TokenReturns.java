package codes.castled.stall.shop;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Durable credits and a player-side cumulative receipt. The receipt lives in the same player save
 * as the inventory. A crash restores both or neither. The owed column is only a projection for
 * offline queries. Reconcile it from the actual player before attempting a delivery.
 */
public final class TokenReturns {
    public interface Wallet {
        long receipt();
        /** Commit one slot and its receipt together on the owning thread, or change neither. */
        int insert(int limit, long previous);
    }

    private final Map<UUID, Long> credits = new HashMap<>();
    private final Map<UUID, Integer> owed = new HashMap<>();
    private final Set<UUID> refundedShops = new HashSet<>();
    private final Map<String,Integer> awards = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();

    public synchronized boolean refund(Shop<?> shop) {
        if (refundedShops.contains(shop.id())) return false;
        if (shop.tokenConsumed()) add(shop.owner(), 1);
        return refundedShops.add(shop.id());
    }

    public synchronized boolean wasRefunded(UUID shop) { return refundedShops.contains(shop); }
    public synchronized Set<UUID> refundedShops() { return Set.copyOf(refundedShops); }
    public synchronized void restoreRefunded(Set<UUID> shops) {
        refundedShops.clear();
        refundedShops.addAll(shops);
    }

    public synchronized void add(UUID player, int count) {
        if (count <= 0) throw new IllegalArgumentException("Positive token amount required");
        int next = Math.addExact(owed(player), count);
        credits.put(player, Math.addExact(credits.getOrDefault(player, 0L), count));
        owed.put(player, next);
    }

    /** Persist before scheduling an entity task. A retired task has nothing to undo. */
    public synchronized void award(UUID player, int count, Runnable persist) {
        add(player, count);
        try { persist.run(); }
        catch (RuntimeException failure) {
            removeCredit(player, count);
            throw failure;
        }
    }

    /** Optional promotion/event key. Separate grant commands without a key remain independent. */
    public synchronized boolean grant(UUID player, int count, String event, Runnable persist) {
        if (event == null) { award(player,count,persist); return true; }
        if (!event.matches("[A-Za-z0-9_.-]{1,80}")) throw new IllegalArgumentException("Invalid reward id");
        String key = player + "/" + event;
        Integer previous = awards.putIfAbsent(key,count);
        if (previous != null) {
            if (previous != count) throw new IllegalArgumentException("Different amount for reward id");
            return false;
        }
        try { award(player,count,persist); }
        catch (RuntimeException failure) { awards.remove(key); throw failure; }
        return true;
    }

    public synchronized Map<String,Integer> awards() { return Map.copyOf(awards); }
    public synchronized void restoreAwards(Map<String,Integer> saved) {
        awards.clear();
        saved.forEach((key,n) -> {
            if (key.length()<38 || key.charAt(36)!='/' || !key.substring(37).matches("[A-Za-z0-9_.-]{1,80}") || n<1
                    || !credits.containsKey(UUID.fromString(key.substring(0,36))))
                throw new IllegalArgumentException("Invalid reward receipt");
            awards.put(key,n);
        });
    }

    public synchronized boolean retire(Shop<?> shop, Runnable persist) {
        if (!refund(shop)) return false;
        try { persist.run(); }
        catch (RuntimeException failure) {
            refundedShops.remove(shop.id());
            if (shop.tokenConsumed()) removeCredit(shop.owner(), 1);
            throw failure;
        }
        return true;
    }

    public synchronized int reconcile(UUID player, long receipt) {
        long total = credits.getOrDefault(player, 0L);
        if (receipt < 0 || receipt > total) throw new IllegalStateException("Stall token receipt exceeds durable awards for " + player);
        int n = Math.toIntExact(total - receipt);
        if (n == 0) owed.remove(player); else owed.put(player, n);
        return n;
    }

    public synchronized int deliver(UUID player, Wallet wallet, int limit, Runnable persist) {
        if (!busy.add(player)) return 0;
        try {
            long receipt = wallet.receipt();
            int remaining = Math.min(limit, reconcile(player, receipt));
            int inserted = 0;
            while (remaining > 0) {
                int n = wallet.insert(remaining, receipt);
                if (n < 0 || n > remaining || wallet.receipt() != receipt + n)
                    throw new IllegalStateException("Inconsistent Stall inventory receipt");
                if (n == 0) break;
                receipt += n;
                inserted += n;
                remaining -= n;
                reconcile(player, receipt);
            }
            if (inserted > 0) persist.run();
            return inserted;
        } finally { busy.remove(player); }
    }

    public synchronized int owed(UUID player) { return owed.getOrDefault(player, 0); }
    public synchronized Map<UUID, Integer> snapshot() { return Map.copyOf(owed); }
    public synchronized Map<UUID, Long> credits() { return Map.copyOf(credits); }
    public synchronized void restore(Map<UUID, Integer> saved) {
        owed.clear();
        credits.clear();
        awards.clear();
        saved.forEach((id,n) -> { if (n > 0) add(id,n); });
    }
    public synchronized void restoreCredits(Map<UUID, Long> saved) {
        saved.forEach((id,n) -> {
            if (n < owed(id)) throw new IllegalArgumentException("Invalid token balance");
            credits.put(id, n);
        });
    }

    private void removeCredit(UUID id, int count) {
        credits.compute(id, (k,n) -> n == count ? null : n - count);
        owed.compute(id, (k,n) -> n == count ? null : n - count);
    }

    /** Legacy bookkeeping API. Platform deliveries use deliver() exclusively. */
    @Deprecated
    public synchronized int claim(UUID id) {
        int n = owed(id);
        if (n > 0) removeCredit(id, n);
        return n;
    }
    @Deprecated
    public synchronized boolean claimOne(UUID id) {
        if (owed(id) == 0) return false;
        removeCredit(id, 1);
        return true;
    }
}
