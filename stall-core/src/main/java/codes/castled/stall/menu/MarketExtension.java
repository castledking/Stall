package codes.castled.stall.menu;

import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;

import java.util.List;
import java.util.Optional;

/**
 * An installed way to pay, such as Stall-Banking. Shops of its {@link #type()} keep Stall's own menus: the
 * owner's offers get a price button instead of item costs, and the buy button shows that price and calls
 * {@link #buy}. An extension must never fall back to bartering.
 *
 * <p>Every method runs on the thread that owns the player or block it is about.
 *
 * @param <P> the platform's player type
 * @param <I> the platform's item stack type
 */
public interface MarketExtension<P, I>
{
    /** Floating text above a block that belongs to the extension, written for one viewer. */
    record Marker(ShopLocation block, List<String> lines)
    {
        public Marker
        {
            lines = List.copyOf(lines);
        }
    }

    /** The shop type this extension sells, saved with each shop. */
    String type();

    boolean available(P player);

    /** Extra buttons for the owner's menu. */
    List<Management.Control> controls(P player, Shop<I> shop);

    void manage(P player, Shop<I> shop, String action);

    /** An offer's price as people read it, such as {@code $2.50}, or empty until its owner sets one. */
    Optional<String> price(Offer<I> offer);

    /** The owner clicked an offer's price button. Ends by showing the offers again. */
    void editPrice(P player, Shop<I> shop, java.util.UUID offer);

    /** A buyer clicked an offer's buy button in a menu drawn from {@code revision}. */
    void buy(P player, Shop<I> shop, int revision, java.util.UUID offer);

    /** Why this shop can't sell right now, in one short line for its buyers, or empty if it can. */
    default Optional<String> closed(Shop<I> shop)
    {
        return Optional.empty();
    }

    /** Whether the shop must stay untouched until a payment is settled. */
    default boolean locked(Shop<I> shop)
    {
        return false;
    }

    /** Called once a shop is gone, whatever its type. */
    default void removed(Shop<I> shop)
    {
    }

    /** The floating text {@code player} should see within {@code range} blocks. */
    default List<Marker> markers(P player, int range)
    {
        return List.of();
    }

    /**
     * A right-click on a block that isn't a shop, before protection plugins see it, so buyers can use the
     * extension's blocks inside claims. Returns whether the click was used up.
     */
    default boolean useBlock(P player, ShopLocation block, boolean sneaking)
    {
        return false;
    }

    /** The same click once protection has allowed it, for turning an ordinary block into one of the extension's. */
    default boolean claimBlock(P player, ShopLocation block, boolean sneaking)
    {
        return false;
    }

    /** Whether {@code block} belongs to the extension, so explosions and pistons must leave it alone. */
    default boolean owns(ShopLocation block)
    {
        return false;
    }

    /** Whether {@code player} may break {@code block}. Tells them why if not. */
    default boolean mayBreak(P player, ShopLocation block)
    {
        return true;
    }

    /** Called after a block was broken. */
    default void broken(P player, ShopLocation block)
    {
    }

    /** Called after a player placed a block. */
    default void placed(P player, ShopLocation block)
    {
    }

    /** The original stack is captured before placement consumes it. */
    default void placed(P player, ShopLocation block, I placedItem)
    {
        placed(player, block);
    }

    /** The offers a shop's buyers see: complete trades, or priced rewards in an extension's shop. */
    static <P, I> List<Offer<I>> selling(Shop<I> shop, MarketExtension<P, I> extension)
    {
        List<Offer<I>> complete = shop.completeOffers();
        return extension == null ? complete : complete.stream().filter(offer -> extension.price(offer).isPresent()).toList();
    }
}
