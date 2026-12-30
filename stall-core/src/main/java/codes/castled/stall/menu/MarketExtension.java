package codes.castled.stall.menu;

import codes.castled.stall.shop.Shop;
import java.util.List;

/** Installed shop types supply their own payment flow. Never substitute a barter checkout. */
public interface MarketExtension<P,I> {
    record Indicator<I>(I item, String label) {}
    String type();
    default java.util.Optional<Indicator<I>> indicator(Shop<I> shop) { return java.util.Optional.empty(); }
    default boolean useReader(P player, Shop<I> shop) { return false; }
    boolean available(P player);
    List<Management.Control> controls(P player, Shop<I> shop);
    void manage(P player, Shop<I> shop, String action);
    void browse(P player, Shop<I> shop);
    default boolean locked(Shop<I> shop) { return false; }
}
