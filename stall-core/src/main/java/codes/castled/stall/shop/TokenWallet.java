package codes.castled.stall.shop;

/** Scans storage only. Never invokes a platform's drop-overflow helper, even in creative mode. */
public abstract class TokenWallet<I> implements TokenReturns.Wallet {
    protected abstract boolean available();
    protected abstract I item(int slot);
    protected abstract void set(int slot, I item);
    protected abstract int count(I item);
    protected abstract boolean matches(I item);
    protected abstract I stack(int count);
    protected abstract int maximum();
    protected abstract void record(long receipt);

    @Override
    public final int insert(int limit, long previous) {
        if (!available()) return 0;
        int empty = -1;
        for (int i = 0; i < 36; i++) {
            I old = item(i);
            int n = count(old);
            if (n == 0) {
                if (empty < 0) empty = i;
            } else if (n < maximum() && matches(old)) {
                return commit(i, old, n, limit, previous);
            }
        }
        return empty < 0 ? 0 : commit(empty, item(empty), 0, limit, previous);
    }

    private int commit(int slot, I old, int before, int limit, long previous) {
        int amount = Math.min(maximum() - before, limit);
        if (amount <= 0 || !available()) return 0;
        long next = Math.addExact(previous, amount);
        try {
            set(slot, stack(before + amount));
            I actual = item(slot);
            if (count(actual) != before + amount || !matches(actual)) {
                set(slot, old);
                return 0;
            }
            record(next);
            return amount;
        } catch (RuntimeException failure) {
            set(slot, old);
            record(previous);
            throw failure;
        }
    }
}
