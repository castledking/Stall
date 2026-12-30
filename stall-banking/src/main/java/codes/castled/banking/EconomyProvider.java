package codes.castled.banking;

import java.io.IOException;
import java.util.OptionalLong;
import java.util.UUID;

/** Operation IDs bind all four terms. A provider must durably record the outcome with both balances.
 * ABSENT is a definitive, read-only answer. Timeouts and uncertain outcomes must throw. */
@FunctionalInterface
public interface EconomyProvider {
    enum Outcome { PAID, DECLINED, ABSENT }
    Outcome settle(UUID id, UUID payer, UUID payee, long cents, boolean lookupOnly) throws IOException;
    /** Whether transfers can be made right now. */
    default boolean active() { return true; }
    /** A player's balance in cents for messages, or empty if it can't be told. Never decides whether they can pay. */
    default OptionalLong balance(UUID player) { return OptionalLong.empty(); }
}
