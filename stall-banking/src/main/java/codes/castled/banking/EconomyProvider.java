package codes.castled.banking;

import java.io.IOException;
import java.util.UUID;

/** Operation IDs bind all four terms. A provider must durably record the outcome with both balances.
 * ABSENT is a definitive, read-only answer. Timeouts and uncertain outcomes must throw. */
public interface EconomyProvider {
    enum Outcome { PAID, DECLINED, ABSENT }
    Outcome settle(UUID id, UUID payer, UUID payee, long cents, boolean lookupOnly) throws IOException;
}
