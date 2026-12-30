package codes.castled.banking;

import codes.castled.stall.menu.Panel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.trade.StackRules;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * What {@link Banking} needs from the server it runs on. Every call about a player or a block is made on the
 * thread that owns it.
 *
 * @param <P> the platform's player type
 * @param <I> the platform's item stack type
 */
public interface Host<P, I>
{
    StackRules<I> rules();

    ItemCodec<I> codec();

    /** A plain item with a vanilla id, for icons. */
    I icon(String id);

    /** What an item is called, without colors. */
    String describe(I item);

    // --- Players ------------------------------------------------------------------------------------

    UUID id(P player);

    String name(P player);

    /** Whether the player can use anything: connected, alive and not a spectator. */
    boolean present(P player);

    /** Whether the player has {@code stall.banking.<action>}, which everyone does by default. */
    boolean allowed(P player, String action);

    /** Whether the player may manage other people's stalls. */
    boolean admin(P player);

    void tell(P player, String message);

    /** Sends a message if that player is online. */
    void tell(UUID player, String message);

    /** Whether the player holds nothing they could place, so a right-click isn't meant as building. */
    boolean freeHanded(P player);

    Slots<I> bag(P player);

    /** The ids of every bank card the player carries. */
    Set<UUID> cards(P player);

    /** Puts a new card in an empty slot, which there is. */
    void giveCard(P player, UUID card);

    /** The registered block ID, empty when the chunk is not loaded. */
    default Optional<String> blockId(ShopLocation block) { return Optional.empty(); }

    default boolean holdsUpgrade(P player, BankConfig config) { return false; }

    /** The tier name stored on a special upgrade stack. */
    default String upgradeTag(I item) { return ""; }

    default I upgradeItem(String name, BankConfig.Upgrade tier, boolean special) { return icon(tier.block()); }

    ShopLocation position(P player);

    // --- Stalls -------------------------------------------------------------------------------------

    Collection<Shop<I>> shops();

    /** Whether the shop still exists. */
    boolean current(Shop<I> shop);

    List<Shop<I>> nearby(ShopLocation block, int range);

    /** Whether the shop's container can hold receipts next to its stock. */
    boolean supported(Shop<I> shop);

    /**
     * The shop's stock, or empty while it isn't loaded, its container is gone or another thread owns it.
     */
    Optional<Slots<I>> stock(Shop<I> shop);

    /** Something that is equal as long as the shop's stock has stayed loaded, or null while it isn't. */
    Object loaded(Shop<I> shop);

    int timesInStock(Shop<I> shop, Offer<I> offer);

    boolean mayManage(P player, Shop<I> shop);

    void edited(Shop<I> shop);

    void openOffers(P player, Shop<I> shop);

    // --- Card readers -------------------------------------------------------------------------------

    /** Whether the block there is the configured reader. Empty while it isn't loaded here. */
    Optional<Boolean> reader(ShopLocation block);

    /** What players call the configured reader block. */
    String readerName();

    // --- Screens ------------------------------------------------------------------------------------

    void show(P player, Panel<I> panel);

    void close(P player);

    /** Asks for one line of text with a sign. The answer is empty if the player typed nothing. */
    void ask(P player, List<String> lines, Consumer<String> answer);
}
