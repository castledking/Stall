package codes.castled.stall.shop;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TokenDeliveryTest {
    static final class Bag extends TokenWallet<Integer> {
        boolean online = true, fail;
        long received;
        int[] slots = new int[36];
        protected boolean available() { return online; }
        protected Integer item(int slot) { return slots[slot]; }
        protected void set(int slot, Integer n) { slots[slot] = n; }
        protected int count(Integer n) { return Math.abs(n); }
        protected boolean matches(Integer n) { return n > 0; }
        protected Integer stack(int n) { return n; }
        protected int maximum() { return 64; }
        public long receipt() { return received; }
        protected void record(long n) {
            if (fail && n > received) throw new IllegalStateException();
            received = n;
        }
    }
    final UUID owner = UUID.randomUUID();
    final TokenReturns ledger = new TokenReturns();
    final Bag bag = new Bag();
    int collect() { return ledger.deliver(owner, bag, Integer.MAX_VALUE, () -> {}); }

    @Test void fullPartialOfflineAndRepeated() {
        ledger.award(owner, 80, () -> {});
        Arrays.fill(bag.slots, -1);
        assertEquals(0, collect());
        bag.slots[1] = 61;
        bag.slots[3] = 0;
        assertEquals(67, collect());
        assertEquals(13, ledger.owed(owner));
        assertEquals(0, collect());
        bag.online = false;
        bag.slots[4] = 0;
        assertEquals(0, collect());
        bag.online = true;
        assertEquals(13, collect());
        assertEquals(0, collect());
        assertEquals(80, bag.received);
    }
    @Test void playerSaveAndLedgerMayReachDiskInEitherOrder() {
        ledger.award(owner, 6, () -> {});
        var before = ledger.snapshot();
        assertEquals(6, collect());
        TokenReturns stale = new TokenReturns();
        stale.restore(before);
        stale.restoreCredits(ledger.credits());
        assertEquals(0, stale.deliver(owner, bag, 6, () -> {}));
        TokenReturns newer = new TokenReturns();
        newer.restore(ledger.snapshot());
        newer.restoreCredits(ledger.credits());
        Bag savedBefore = new Bag();
        assertEquals(6, newer.deliver(owner, savedBefore, 6, () -> {}));
        assertEquals(0, newer.deliver(owner, savedBefore, 6, () -> {}));
    }
    @Test void receiptFailureRestoresSlotAndFailedCreditIsNotClaimable() {
        assertThrows(IllegalStateException.class, () -> ledger.award(owner, 2, () -> { throw new IllegalStateException(); }));
        assertEquals(0, collect());
        ledger.add(owner, 3);
        bag.fail = true;
        assertThrows(IllegalStateException.class, this::collect);
        assertEquals(0, bag.slots[0]);
        assertEquals(3, ledger.owed(owner));
    }
    @Test void overlappingGrantsAndClaims() throws Exception {
        try (var pool = Executors.newFixedThreadPool(12)) {
            List<Callable<Integer>> requests = new ArrayList<>();
            for (int i=0; i<500; i++) requests.add(() -> { ledger.award(owner, 2, () -> {}); return collect(); });
            int delivered = 0;
            for (var f : pool.invokeAll(requests)) delivered += f.get();
            assertEquals(1000, delivered);
        }
        assertEquals(1000, Arrays.stream(bag.slots).sum());
        assertEquals(0, ledger.owed(owner));
    }
}
