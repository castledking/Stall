package codes.castled.banking;

import codes.castled.banking.Checkout.Line;
import codes.castled.banking.Checkout.Order;
import codes.castled.banking.Checkout.Phase;
import codes.castled.banking.Checkout.Refusal;
import codes.castled.banking.Checkout.Refused;
import codes.castled.banking.Readers.Reader;
import codes.castled.stall.config.LegacyText;
import codes.castled.stall.config.Lang;
import codes.castled.stall.config.Migration;
import codes.castled.stall.menu.Management.Control;
import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.menu.HistoryPanel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Appearance;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.StoreLog;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Stalls that sell for money: their prices, every player's cart, card readers and paying. Everything here is
 * the same on every platform; {@link Host} does what differs.
 *
 * <p>Buyers put offers in their cart from Stall's own menu. Paying makes one {@link Checkout} order per
 * stall, so each seller's money and goods settle on their own and one refusal doesn't undo the others.
 *
 * @param <P> the platform's player type
 * @param <I> the platform's item stack type
 */
public final class Banking<P, I> implements MarketExtension<P, I>
{
    public static final String TYPE = "bank";

    /** How much farther than its stalls a reader may be from someone paying, so it works from beside any of them. */
    private static final int REACH = 4;
    private static final int MOST_OF_ONE = 64;

    /** An offer in a cart, at the price the buyer last saw. */
    private record Pick<I>(Shop<I> shop, UUID offer, int quantity, long price, Offer<I> displayed)
    {
        String id()
        {
            return offer.toString();
        }

        Pick<I> times(int count)
        {
            return new Pick<>(shop, offer, count, price, displayed);
        }
    }

    /** A pick checked against the live stall. {@code problem} is why it can't be paid for now, or null. */
    private record Row<I>(Pick<I> pick, Offer<I> offer, long price, String problem)
    {
        long cost()
        {
            return Math.multiplyExact(price, pick.quantity());
        }
    }

    private final Host<P, I> host;
    private final EconomyProvider economy;
    private final Checkout checkout;
    private final Readers readers;
    private final ReaderUpgrades<P,I> upgrades;
    private final StoreLog log;
    private volatile BankConfig config;
    private volatile Lang lang;
    private volatile Money money;
    private volatile boolean active;
    private final Map<UUID, List<Pick<I>>> carts = new ConcurrentHashMap<>();
    private final Map<UUID, WeakReference<Object>> recovered = new ConcurrentHashMap<>();
    private final Set<UUID> blocked = ConcurrentHashMap.newKeySet();

    /**
     * @param folder where payments, prices, cards and readers are saved, inside the world's folder
     */
    public Banking(Host<P, I> host, EconomyProvider economy, Path folder, BankConfig config, Lang lang, StoreLog log)
            throws IOException
    {
        this.host = host;
        this.economy = economy;
        this.log = log;
        this.checkout = new Checkout(folder, economy, config.maxPayment(), config.cardRequired());
        this.readers = new Readers(folder);
        this.upgrades = new ReaderUpgrades<>(host, folder);
        configure(config, lang);
        this.active = economy.active();
    }

    /** Loads the add-on's {@code lang.yml}. */
    public static Lang language(Path folder, StoreLog log)
    {
        var history = new Migration(2, values -> {
            values.replace("reader.label-owner", "&7Click to choose its stalls", "&7Click for sales and settings");
            values.replace("reader.label-empty", "&7Pay for your cart here", "&7Click for your history");
            values.replace("reader.summary", "&7{linked} of {max} stalls linked", "&7{linked} of {max} stalls linked · {radius} blocks");
            values.replaceAll((key, value) -> value instanceof List<?> lines
                    ? lines.stream().map(Banking::updateCommand).toList() : updateCommand(value));
        });
        var setup = Migration.appendLine(2, "command.help", "/bank reader", "&7/bank reader - manage the reader you look at");
        return Lang.load(folder.resolve("lang.yml"), BankConfig.bundled("stall-banking-lang.yml"), List.of(history, setup), log);
    }

    private static Object updateCommand(Object value)
    {
        return value instanceof String line ? line.replace("/stallbank ", "/bank ") : value;
    }

    public void configure(BankConfig config, Lang lang)
    {
        this.config = config;
        this.lang = lang;
        this.money = new Money(config.currency());
        checkout.configure(config.maxPayment(), config.cardRequired());
    }

    public Lang lang()
    {
        return lang;
    }

    public void stop()
    {
        active = false;
        carts.clear();
    }

    // --- Shop type ----------------------------------------------------------------------------------

    @Override
    public String type()
    {
        return TYPE;
    }

    @Override
    public boolean available(P player)
    {
        return active && checkout.healthy() && host.present(player);
    }

    private static boolean sellsForMoney(Shop<?> shop)
    {
        return TYPE.equals(shop.appearance().type());
    }

    private boolean convertible(P player, Shop<I> shop)
    {
        return host.allowed(player, "manage") && shop.isOwner(host.id(player)) && host.supported(shop)
                && (shop.trades() || sellsForMoney(shop));
    }

    @Override
    public List<Control> controls(P player, Shop<I> shop)
    {
        if (!convertible(player, shop)) return List.of();
        boolean sells = sellsForMoney(shop);
        var type = new Control(32, "bank-type", sells ? "gold_ingot" : "emerald",
                LegacyText.strip(lang.text(sells ? "shop.type-money" : "shop.type-items")),
                LegacyText.strip(lang.text(sells ? "shop.type-money-hint" : "shop.type-items-hint")));
        if (!sells || !config.readerRequired()) return List.of(type);
        boolean linked = readerOf(shop).isPresent();
        return List.of(type, new Control(34, "bank-reader", linked ? "observer" : "redstone_torch",
                LegacyText.strip(lang.text(linked ? "shop.reader-linked" : "shop.reader-missing")),
                LegacyText.strip(lang.text(linked ? "shop.reader-linked-hint" : "shop.reader-missing-hint"))));
    }

    @Override
    public void manage(P player, Shop<I> shop, String action)
    {
        if (!available(player) || !host.mayManage(player, shop) || !convertible(player, shop)) return;
        if (action.equals("bank-type"))
        {
            switchType(player, shop);
        }
        else if (action.equals("bank-reader") && sellsForMoney(shop))
        {
            Optional<Reader> reader = readerOf(shop);
            if (reader.isPresent() && near(player, reader.get().block()))
            {
                host.show(player, new Setup(player, reader.get().block(), reader.get().owner()));
                return;
            }
            host.close(player);
            host.tell(player, lang.chat("reader.how", "reader", host.readerName(), "radius", String.valueOf(config.radius())));
        }
    }

    private void switchType(P player, Shop<I> shop)
    {
        boolean sell = shop.trades();
        shop.customize(shop.appearance().kind(sell ? TYPE : Appearance.TRADE));
        host.edited(shop);
        if (!sell)
        {
            store(player, () -> readers.unlink(shop.id()));
            forget(shop);
            host.tell(player, lang.chat("shop.money-off"));
            return;
        }
        host.tell(player, lang.chat("shop.money-on"));
        if (config.readerRequired())
        {
            host.tell(player, lang.chat("shop.money-on-reader", "reader", host.readerName(),
                    "radius", String.valueOf(config.radius())));
        }
        // Setting prices is the next thing to do, so go straight there.
        host.openOffers(player, shop);
    }

    @Override
    public Optional<String> closed(Shop<I> shop)
    {
        return config.readerRequired() && readerOf(shop).isEmpty() ? Optional.of(problem("no-reader")) : Optional.empty();
    }

    /**
     * Locks a stall while a payment of its is unsettled, and once after its stock loads, until the receipts
     * in its container agree with the payments on record.
     */
    @Override
    public boolean locked(Shop<I> shop)
    {
        if (!active || !checkout.healthy()) return true;
        Object loaded = host.loaded(shop);
        if (loaded == null) return true;
        WeakReference<Object> checked = recovered.get(shop.id());
        if (checked != null && loaded.equals(checked.get()) && !checkout.pending(shop.id())) return false;
        try
        {
            Optional<Slots<I>> stock = host.stock(shop);
            if (stock.isPresent() && checkout.recoverShop(shop.id(), goods(stock.get(), null)))
            {
                recovered.put(shop.id(), new WeakReference<>(loaded));
                blocked.remove(shop.id());
                return false;
            }
        }
        catch (IOException | RuntimeException failure)
        {
            if (!blocked.contains(shop.id())) log.warn("Could not settle the last payment of shop " + shop.id(), failure);
        }
        if (blocked.add(shop.id()))
        {
            log.warn("Shop " + shop.id() + " at " + shop.location() + " stays locked until its stock and payments agree.", null);
        }
        return true;
    }

    @Override
    public void removed(Shop<I> shop)
    {
        forget(shop);
        recovered.remove(shop.id());
        blocked.remove(shop.id());
        store(null, () ->
        {
            readers.unlink(shop.id());
            checkout.clearPrices(shop.offers().stream().map(Offer::id).toList());
        });
    }

    /** Takes a stall's offers out of every cart. */
    private void forget(Shop<I> shop)
    {
        for (UUID player : carts.keySet())
        {
            keep(player, carts.getOrDefault(player, List.of()).stream().filter(pick -> pick.shop() != shop).toList());
        }
    }

    /** Settles whatever is still open. Called every few seconds. */
    public void heartbeat()
    {
        active = economy.active();
        if (!active || blocked.isEmpty() && checkout.unresolved().isEmpty()) return;
        for (Shop<I> shop : host.shops())
        {
            if (sellsForMoney(shop) && host.loaded(shop) != null) locked(shop);
        }
    }

    /** Whether some buyer may still have to receive goods. */
    public boolean unsettled()
    {
        return active && !checkout.unresolved().isEmpty();
    }

    // --- Prices -------------------------------------------------------------------------------------

    @Override
    public Optional<String> price(Offer<I> offer)
    {
        long cents = checkout.price(offer.id());
        return cents == 0 ? Optional.empty() : Optional.of(money.format(cents));
    }

    @Override
    public void editPrice(P player, Shop<I> shop, UUID offer)
    {
        if (!available(player) || !host.allowed(player, "manage") || !host.mayManage(player, shop) || !sellsForMoney(shop)) return;
        String current = shop.offer(offer).flatMap(this::price).map(price -> lang.text("price.sign-current", "price", price))
                .orElse(lang.text("price.sign-example"));
        var lines = new ArrayList<>(lang.lines("price.sign", "current", current));
        while (lines.size() < 4) lines.add("");
        host.ask(player, lines.subList(0, 4), typed ->
        {
            if (!typed.isBlank()) setPrice(player, shop, offer, typed);
            if (available(player)) host.openOffers(player, shop);
        });
    }

    /** Sets a price from what the owner typed. Zero takes the offer off sale. */
    private boolean setPrice(P player, Shop<I> shop, UUID offer, String typed)
    {
        if (!available(player) || !host.allowed(player, "manage") || !host.mayManage(player, shop) || !sellsForMoney(shop) || shop.offer(offer).isEmpty()) return false;
        OptionalLong cents = money.parse(typed);
        if (cents.isEmpty() || cents.getAsLong() > checkout.maxTotal())
        {
            host.tell(player, lang.chat("price.invalid", "max", money.format(checkout.maxTotal())));
            return false;
        }
        long price = cents.getAsLong();
        boolean saved = store(player, () ->
        {
            if (price == 0) checkout.clearPrices(List.of(offer));
            else checkout.price(offer, price);
        });
        if (!saved) return false;
        host.edited(shop);
        host.tell(player, price == 0 ? lang.chat("price.cleared") : lang.chat("price.set", "price", money.format(price)));
        return true;
    }

    /** {@code /bank price}, for players without a sign editor. */
    public boolean priceCommand(P player, Shop<I> shop, int number, String typed)
    {
        if (!available(player)) return unavailable(player);
        if (shop == null || !host.mayManage(player, shop) || !sellsForMoney(shop) || number < 1 || number > shop.offers().size())
        {
            host.tell(player, lang.chat("price.usage"));
            return false;
        }
        return setPrice(player, shop, shop.offers().get(number - 1).id(), typed);
    }

    // --- Carts --------------------------------------------------------------------------------------

    private void keep(UUID player, List<Pick<I>> picks)
    {
        if (picks.isEmpty()) carts.remove(player);
        else carts.put(player, List.copyOf(picks));
    }

    @Override
    public void buy(P player, Shop<I> shop, int revision, UUID offerId)
    {
        if (!available(player) || !host.allowed(player, "buy"))
        {
            unavailable(player);
            return;
        }
        String refusal = refusalToAdd(player, shop, revision, offerId);
        if (refusal != null)
        {
            host.tell(player, refusal);
            return;
        }
        UUID id = host.id(player);
        var picks = new ArrayList<>(carts.getOrDefault(id, List.of()));
        long price = checkout.price(offerId);
        int at = indexOf(picks, offerId);
        Offer<I> offer = shop.offer(offerId).orElseThrow();
        if (at < 0) picks.add(new Pick<>(shop, offerId, 1, price, offer));
        else
        {
            Pick<I> previous = picks.get(at);
            // Repricing must still require confirmation for the units that were already in the cart.
            picks.set(at, previous.displayed().equals(offer) ? previous.times(previous.quantity() + 1)
                    : new Pick<>(shop, offerId, 1, price, offer));
        }
        keep(id, picks);
        host.tell(player, lang.chat("cart.added"));
    }

    private String refusalToAdd(P player, Shop<I> shop, int revision, UUID offerId)
    {
        if (shop.isOwner(host.id(player))) return lang.chat("cart.own-shop");
        Optional<Offer<I>> offer = shop.offer(offerId);
        if (!host.current(shop) || !shop.appearance().open() || revision != shop.revision() || offer.isEmpty() || !sellsForMoney(shop)) return lang.chat("cart.changed");
        if (checkout.price(offerId) == 0) return lang.chat("cart.no-price");
        Optional<String> closed = closed(shop);
        if (closed.isPresent()) return "§e" + closed.get() + ".";
        var picks = carts.getOrDefault(host.id(player), List.of());
        int at = indexOf(picks, offerId), has = at < 0 ? 0 : picks.get(at).quantity();
        if (has >= MOST_OF_ONE) return lang.chat("cart.too-many");
        if (at < 0 && picks.size() >= Panel.MAX_ENTRIES) return lang.chat("cart.full");
        int stock = host.timesInStock(shop, offer.get());
        if (stock == 0) return lang.chat("cart.out-of-stock");
        return stock <= has ? lang.chat("cart.no-more-stock", "count", String.valueOf(stock)) : null;
    }

    private static int indexOf(List<? extends Pick<?>> picks, UUID offer)
    {
        for (int i = 0; i < picks.size(); i++) if (picks.get(i).offer().equals(offer)) return i;
        return -1;
    }

    /** The player's cart checked against the live stalls, dropping what is no longer for sale. */
    private List<Row<I>> rows(P player)
    {
        UUID id = host.id(player);
        var picks = carts.getOrDefault(id, List.of());
        if (picks.isEmpty()) return List.of();
        var rows = new ArrayList<Row<I>>(picks.size());
        for (Pick<I> pick : picks)
        {
            Offer<I> offer = pick.shop().offer(pick.offer()).orElse(null);
            long price = checkout.price(pick.offer());
            if (!pick.displayed().equals(offer) || price == 0 || offer.rewards().isEmpty() || !sellsForMoney(pick.shop()) || !host.current(pick.shop())) continue;
            rows.add(new Row<>(pick, offer, price, problem(player, pick, offer)));
        }
        if (rows.size() < picks.size())
        {
            keep(id, rows.stream().map(Row::pick).toList());
            host.tell(player, lang.chat("cart.gone"));
        }
        return rows;
    }

    private String problem(P player, Pick<I> pick, Offer<I> offer)
    {
        Shop<I> shop = pick.shop();
        if (!shop.appearance().open()) return problem("paused");
        Optional<Reader> reader = readerOf(shop);
        if (config.readerRequired() && reader.isEmpty()) return problem("no-reader");
        boolean close = reader.isPresent() && near(player, reader.get().block()) && host.reader(reader.get().block()).orElse(false)
                || !config.readerRequired() && near(player, shop.location());
        if (!close) return problem(reader.isPresent() ? "too-far" : "too-far-shop", "shop", shop.title());
        if (locked(shop)) return problem("locked");
        int stock = host.timesInStock(shop, offer);
        return stock < pick.quantity() ? problem("stock", "count", String.valueOf(stock)) : null;
    }

    private String problem(String key, String... placeholders)
    {
        return lang.text("problem." + key, placeholders);
    }

    private boolean near(P player, ShopLocation block)
    {
        int radius = readers.at(block).map(r -> upgrades.limits(config, block, r.owner()).radius()).orElse(config.radius());
        return Readers.within(host.position(player), block, radius + REACH);
    }

    private static long total(List<? extends Row<?>> rows)
    {
        return rows.stream().mapToLong(Row::cost).reduce(0, Math::addExact);
    }

    /** {@code /cart}. */
    public boolean openCart(P player)
    {
        if (!available(player) || !host.allowed(player, "buy")) return unavailable(player);
        if (rows(player).isEmpty())
        {
            host.tell(player, lang.chat("cart.empty"));
            return false;
        }
        host.show(player, new CartPanel(player));
        return true;
    }

    public void clearCart(P player)
    {
        carts.remove(host.id(player));
        host.tell(player, lang.chat("cart.cleared"));
    }

    private void takeOut(P player, String id, boolean all)
    {
        UUID owner = host.id(player);
        var picks = new ArrayList<>(carts.getOrDefault(owner, List.of()));
        for (int i = 0; i < picks.size(); i++)
        {
            Pick<I> pick = picks.get(i);
            if (!pick.id().equals(id)) continue;
            if (all || pick.quantity() == 1) picks.remove(i);
            else picks.set(i, pick.times(pick.quantity() - 1));
            break;
        }
        keep(owner, picks);
    }

    // --- Paying -------------------------------------------------------------------------------------

    private boolean unavailable(P player)
    {
        host.tell(player, active && !host.allowed(player, "buy") ? lang.chat("command.no-permission") : lang.chat("pay.unavailable"));
        return false;
    }

    /** Pays for everything in the cart that can be paid for from here. */
    public void pay(P player)
    {
        if (!available(player) || !host.allowed(player, "buy"))
        {
            unavailable(player);
            return;
        }
        List<Row<I>> rows = rows(player);
        if (rows.isEmpty())
        {
            host.tell(player, lang.chat("cart.empty"));
            return;
        }
        UUID buyer = host.id(player);
        if (rows.stream().anyMatch(row -> row.price() != row.pick().price()))
        {
            keep(buyer, rows.stream().map(row -> new Pick<>(row.pick().shop(), row.pick().offer(), row.pick().quantity(), row.price(), row.offer())).toList());
            host.tell(player, lang.chat("pay.price-changed", "total", money.format(total(rows))));
            return;
        }
        List<Row<I>> payable = rows.stream().filter(row -> row.problem() == null).toList();
        if (payable.isEmpty())
        {
            host.tell(player, "§e" + rows.getFirst().problem() + ".");
            return;
        }
        long total = total(payable);
        OptionalLong balance = economy.balance(buyer);
        if (balance.isPresent() && balance.getAsLong() < total)
        {
            host.tell(player, lang.chat("pay.not-enough", "total", money.format(total), "balance", money.format(balance.getAsLong())));
            return;
        }
        UUID card = null;
        if (config.cardRequired())
        {
            card = carriedCard(player);
            if (card == null) return;
        }
        var byShop = new LinkedHashMap<Shop<I>, List<Row<I>>>();
        for (Row<I> row : payable) byShop.computeIfAbsent(row.pick().shop(), shop -> new ArrayList<>()).add(row);
        long paid = 0;
        boolean stopped = false;
        for (var stall : byShop.entrySet())
        {
            Boolean settled = payShop(player, stall.getKey(), stall.getValue(), card);
            if (settled == null)
            {
                stopped = true;
                break;
            }
            if (settled) paid += total(stall.getValue());
        }
        if (paid > 0) host.tell(player, lang.chat("pay.done", "total", money.format(paid)));
        if (stopped) return;
        rows.stream().filter(row -> row.problem() != null).findFirst()
                .ifPresent(row -> host.tell(player, lang.chat("pay.left", "reason", row.problem())));
    }

    /**
     * Pays one stall and takes its offers out of the cart.
     *
     * @return whether the goods arrived, or null if nothing was paid; the player has been told why
     */
    private Boolean payShop(P player, Shop<I> shop, List<Row<I>> rows, UUID card)
    {
        UUID buyer = host.id(player);
        UUID id = UUID.randomUUID();
        try
        {
            Goods<I> goods = goods(host.stock(shop).orElse(null), player);
            List<Line> lines = rows.stream().map(row -> new Line(row.pick().offer(), row.pick().quantity(), row.price())).toList();
            var changes = goods.plan(shop, lines);
            if (changes.isEmpty()) return refuse(player, Refusal.STOCK);
            Phase phase = checkout.pay(new Order(id, shop.id(), shop.owner(), buyer, lines, changes.get(), shop.title(), shop.location()), card, goods);
            if (phase == Phase.CANCELLED)
            {
                host.tell(player, lang.chat("pay.declined"));
                return null;
            }
            drop(buyer, rows);
            host.edited(shop);
            host.tell(shop.owner(), lang.chat("pay.sold", "buyer", host.name(player), "total", money.format(total(rows))));
            if (phase == Phase.COMPLETE) return true;
            host.tell(player, lang.chat("pay.pending"));
            return false;
        }
        catch (Refused refused)
        {
            return refuse(player, refused.reason());
        }
        catch (IOException | RuntimeException failure)
        {
            log.warn("Payment " + id + " by " + buyer + " at shop " + shop.id() + " was interrupted", failure);
            if (!checkout.recorded(id))
            {
                host.tell(player, lang.chat("pay.unavailable"));
                return null;
            }
            // The outcome is unknown, so the goods must not stay in the cart to be paid for again.
            drop(buyer, rows);
            host.tell(player, lang.chat("pay.pending"));
            return false;
        }
    }

    private void drop(UUID buyer, List<Row<I>> rows)
    {
        Set<UUID> offers = rows.stream().map(row -> row.pick().offer()).collect(Collectors.toSet());
        keep(buyer, carts.getOrDefault(buyer, List.of()).stream().filter(pick -> !offers.contains(pick.offer())).toList());
    }

    private Boolean refuse(P player, Refusal reason)
    {
        host.tell(player, switch (reason)
        {
            case CARD -> lang.chat("pay.no-card");
            case PRICE -> lang.chat("cart.changed");
            case LIMIT -> lang.chat("pay.too-much", "max", money.format(checkout.maxTotal()));
            case PENDING -> lang.chat("pay.busy");
            case STOCK -> lang.chat("pay.no-stock");
            case SPACE -> lang.chat("pay.no-space");
        });
        return null;
    }

    private Goods<I> goods(Slots<I> stock, P buyer)
    {
        return new Goods<>(host.rules(), host.codec(), stock, buyer == null ? null : host.bag(buyer),
                buyer == null ? null : host.id(buyer));
    }

    /** Gives the player what they paid for earlier but haven't received. */
    public void collect(P player, boolean asked, boolean remind)
    {
        if (!active)
        {
            if (asked) unavailable(player);
            return;
        }
        try
        {
            if (checkout.recoverBuyer(host.id(player), goods(null, player)))
            {
                if (asked) host.tell(player, lang.chat("pay.collected"));
            }
            else if (remind)
            {
                host.tell(player, lang.chat("pay.waiting"));
            }
        }
        catch (IOException | RuntimeException failure)
        {
            log.warn("Could not deliver a purchase to " + host.id(player), failure);
            if (remind) host.tell(player, lang.chat("pay.waiting"));
        }
    }

    // --- Bank cards ---------------------------------------------------------------------------------

    /** The working card the player carries. The first one is free and comes with the first payment. */
    private UUID carriedCard(P player)
    {
        UUID id = host.id(player);
        for (UUID card : host.cards(player)) if (checkout.authorized(id, card)) return card;
        if (checkout.card(id).isPresent())
        {
            host.tell(player, lang.chat("pay.no-card"));
            return null;
        }
        return issue(player, "card.given") ? checkout.card(id).orElse(null) : null;
    }

    private boolean issue(P player, String message)
    {
        if (!host.allowed(player, "card"))
        {
            host.tell(player, lang.chat("command.no-permission"));
            return false;
        }
        Slots<I> bag = host.bag(player);
        boolean room = false;
        for (int slot = 0; slot < bag.size() && !room; slot++) room = host.rules().isEmpty(bag.get(slot));
        if (!room)
        {
            host.tell(player, lang.chat("card.no-space"));
            return false;
        }
        return store(player, () -> host.giveCard(player, checkout.issue(host.id(player)))) && tell(player, message);
    }

    private boolean tell(P player, String key)
    {
        host.tell(player, lang.chat(key));
        return true;
    }

    /** {@code /bank card}. */
    public boolean newCard(P player)
    {
        if (!available(player)) return unavailable(player);
        return issue(player, checkout.card(host.id(player)).isPresent() ? "card.replaced" : "card.given");
    }

    public boolean revokeCard(P player)
    {
        return store(player, () -> checkout.revoke(host.id(player))) && tell(player, "card.revoked");
    }

    /** All purchases and sales for this player, across all stalls. */
    public void history(P player)
    {
        if (host.present(player)) host.show(player, new History(player, null));
    }

    private final class History implements HistoryPanel<I>
    {
        private static final int PER_PAGE = 4;
        private final P player;
        private final Reader reader;
        private final List<Checkout.Entry> entries;
        private List<HistoryPanel.Row<I>> displayed;
        private int page;

        History(P player, Reader reader)
        {
            this.player = player;
            this.reader = reader;
            UUID id = host.id(player);
            entries = checkout.history(id).reversed().stream()
                    .filter(e -> e.phase() != Phase.CANCELLED && e.phase() != Phase.PREPARED)
                    .filter(e -> reader == null || e.order().seller().equals(id) && reader.shops().contains(e.order().shop()))
                    .toList();
        }

        private int pages() { return Math.max(1, (entries.size() + PER_PAGE - 1) / PER_PAGE); }

        @Override public String title() { return lang.text(reader == null ? "history.title" : "history.sales"); }
        @Override public String empty() { return lang.text("history.empty"); }
        @Override public String summary()
        {
            return lang.text("history.summary", "count", String.valueOf(entries.size()),
                    "page", String.valueOf(page + 1), "pages", String.valueOf(pages()));
        }

        @Override public List<HistoryPanel.Row<I>> payments()
        {
            if (displayed == null) displayed = entries.stream().skip((long) page * PER_PAGE).limit(PER_PAGE)
                    .map(this::payment).toList();
            return displayed;
        }

        private HistoryPanel.Row<I> payment(Checkout.Entry entry)
        {
            Order order = entry.order();
            var products = new LinkedHashMap<String, Integer>();
            I icon = null;
            for (var change : order.goods())
            {
                String name = change.item().id();
                try
                {
                    I item = host.codec().decode(change.item());
                    if (icon == null) icon = item;
                    name = host.describe(item).replaceAll("[&§\\p{Cntrl}]", "");
                }
                catch (codes.castled.stall.store.ItemDecodeException | RuntimeException missing) { /* Old mod item. */ }
                products.merge(name, change.before() - change.after(), Integer::sum);
            }
            String product = products.entrySet().stream().map(e -> e.getValue() + "× " + e.getKey())
                    .collect(Collectors.joining(" + "));
            var location = order.location();
            String shopName = order.shopName();
            if (location == null || shopName == null)
            {
                var current = host.shops().stream().filter(s -> s.id().equals(order.shop())).findFirst().orElse(null);
                shopName = current == null ? lang.text("history.removed") : current.title();
                location = current == null ? null : current.location();
            }
            String where = location == null ? lang.text("history.unknown") : location.x() + ", " + location.y() + ", "
                    + location.z() + " · " + location.world().replaceFirst("^minecraft:", "");
            boolean spent = order.buyer().equals(host.id(player));
            String price = (spent ? "§c−" : "§a+") + money.format(order.total());
            String when = entry.phase() == Phase.COMPLETE
                    ? lang.text("history.time", "when", ago(System.currentTimeMillis() - entry.created()))
                    : lang.text("history.pending");
            return new HistoryPanel.Row<>(order.id().toString(), icon == null ? host.icon("paper") : icon,
                    product, shopName, where, price, when);
        }

        @Override public List<Action> actions()
        {
            var actions = new ArrayList<Action>();
            if (page > 0) actions.add(new Action("previous", 0, "arrow", lang.text("history.previous"), List.of()));
            if (reader != null) actions.add(new Action("setup", 4, "observer", lang.text("history.setup"), List.of()));
            if (page + 1 < pages()) actions.add(new Action("next", 8, "arrow", lang.text("history.next"), List.of()));
            return actions;
        }

        @Override public Result click(String id, boolean all)
        {
            if (!valid()) return Result.CLOSE;
            if (id.equals("setup") && reader != null)
                return openSetup(player, reader.block()) ? Result.REPLACED : Result.CLOSE;
            if (id.equals("previous") && page > 0) page--;
            if (id.equals("next") && page + 1 < pages()) page++;
            displayed = null;
            return Result.REDRAW;
        }

        @Override public boolean valid()
        {
            return host.present(player) && (reader == null || runs(player, reader.owner()) && near(player, reader.block())
                    && readerAt(reader.block()).filter(reader::equals).isPresent());
        }
    }

    private static String ago(long millis)
    {
        long minutes = Math.max(0, millis / 60_000);
        return minutes < 1 ? "moments" : minutes < 60 ? minutes + " min" : minutes < 2880 ? minutes / 60 + " h" : minutes / 1440 + " days";
    }

    public List<String> grants()
    {
        var names = new ArrayList<String>();
        names.add("card");
        if (config.upgradesEnabled()) names.addAll(config.upgrades().keySet());
        return List.copyOf(names);
    }

    /** Admin grants never drop items. Multiple copies share the same active account card. */
    public boolean give(P player, String name, int amount)
    {
        if (!host.admin(player)) { host.tell(player, lang.chat("command.no-permission")); return false; }
        if (!available(player)) return unavailable(player);
        if (amount < 1 || amount > 64 || !grants().contains(name)) { host.tell(player, lang.chat("command.give-usage")); return false; }
        var bag = host.bag(player);
        var free = new ArrayList<Integer>();
        for (int i = 0; i < bag.size(); i++) if (host.rules().isEmpty(bag.get(i))) free.add(i);
        boolean card = name.equals("card");
        I stack = card ? null : host.upgradeItem(name, config.upgrades().get(name), config.specialItems());
        int max = card ? 1 : Math.min(bag.slotLimit(), host.rules().maxStackSize(stack));
        if (max < 1 || free.size() * max < amount) { host.tell(player, lang.chat("command.give-full")); return false; }
        if (card)
        {
            if (!store(player, () -> {
                var current = checkout.card(host.id(player));
                UUID id = current.isPresent() ? current.get() : checkout.issue(host.id(player));
                for (int n = 0; n < amount; n++) host.giveCard(player, id);
            })) return false;
        }
        else
        {
            int left = amount;
            for (int index : free)
            {
                int count = Math.min(max, left);
                bag.set(index, host.rules().withCount(stack, count));
                if ((left -= count) == 0) break;
            }
            bag.changed();
        }
        host.tell(player, lang.chat("command.given", "amount", String.valueOf(amount), "name", name));
        return true;
    }

    // --- Card readers -------------------------------------------------------------------------------

    /** The reader a stall is linked to, unless its block is known to be gone. */
    private Optional<Reader> readerOf(Shop<I> shop)
    {
        return readers.of(shop.id()).filter(reader -> {
            var limits = upgrades.limits(config, reader.block(), reader.owner());
            return shop.isOwner(reader.owner()) && reader.shops().indexOf(shop.id()) < limits.maxStalls()
                    && Readers.within(shop.location(), reader.block(), limits.radius()) && host.reader(reader.block()).orElse(true);
        });
    }

    private Optional<Reader> readerAt(ShopLocation block)
    {
        return readers.at(block).filter(reader -> host.reader(block).orElse(false));
    }

    private boolean runs(P player, UUID owner)
    {
        return owner.equals(host.id(player)) && host.allowed(player, "manage");
    }

    private List<Shop<I>> stallsNear(ShopLocation block, UUID owner)
    {
        int radius = upgrades.limits(config, block, owner).radius();
        return host.nearby(block, radius).stream().filter(shop -> shop.isOwner(owner) && sellsForMoney(shop)
                && Readers.within(block, shop.location(), radius)).toList();
    }

    @Override
    public boolean useBlock(P player, ShopLocation block, boolean sneaking)
    {
        Optional<Reader> reader = readerAt(block);
        if (reader.isEmpty()) return false;
        if (!available(player))
        {
            unavailable(player);
            return true;
        }
        if ((sneaking || runs(player, reader.get().owner())) && host.holdsUpgrade(player, config)) return false;
        if (sneaking)
        {
            boolean empty = rows(player).isEmpty();
            // With nothing to pay for, sneaking with a block in hand is building.
            if (empty && !host.freeHanded(player)) return false;
            if (config.quickPay() || empty) pay(player);
            else openCart(player);
        }
        else if (runs(player, reader.get().owner()))
        {
            host.show(player, new History(player, reader.get()));
        }
        else if (rows(player).isEmpty())
        {
            history(player);
        }
        else
        {
            openCart(player);
        }
        return true;
    }

    /** The owner's click on a block that isn't a reader yet. */
    @Override
    public boolean claimBlock(P player, ShopLocation block, boolean sneaking)
    {
        if (sneaking || !available(player) || !host.freeHanded(player) || !host.reader(block).orElse(false)
                || readers.at(block).isPresent() || !host.allowed(player, "manage")
                || stallsNear(block, host.id(player)).isEmpty()) return false;
        host.show(player, new Setup(player, block, host.id(player)));
        return true;
    }

    @Override
    public void placed(P player, ShopLocation block, I item)
    {
        if (item != null && !store(player, () -> upgrades.placed(player, block, item, config))) return;
        placed(player, block);
        if (!config.upgradesEnabled() || !host.allowed(player, "manage")) return;
        String id = host.blockId(block).orElse("");
        if (config.upgrades().values().stream().noneMatch(upgrade -> upgrade.block().equals(id))) return;
        for (var neighbor : ReaderUpgrades.neighbors(block))
        {
            if (readerAt(neighbor).filter(r -> runs(player, r.owner())).isEmpty()) continue;
            var limits = upgrades.limits(config, neighbor, host.id(player));
            if (limits.name().isEmpty()) continue;
            host.tell(player, lang.chat("reader.upgraded", "name", limits.name(), "radius", String.valueOf(limits.radius()),
                    "max", String.valueOf(limits.maxStalls())));
        }
    }

    /** A reader block placed near a stall that needs one is most likely meant for it. */
    @Override
    public void placed(P player, ShopLocation block)
    {
        if (!available(player) || !host.allowed(player, "manage") || !host.reader(block).orElse(false)) return;
        // Whatever was linked to a block that used to be here is gone.
        if (readers.at(block).isPresent()) store(player, () -> readers.remove(block));
        UUID owner = host.id(player);
        if (stallsNear(block, owner).stream().anyMatch(shop -> readerOf(shop).isEmpty()))
        {
            host.show(player, new Setup(player, block, owner));
        }
    }

    /** {@code /bank reader}, which also lets administrators change someone else's. */
    public boolean openSetup(P player, ShopLocation block)
    {
        Optional<Reader> reader = readerAt(block);
        if (!available(player) || reader.isEmpty()) return false;
        if (!runs(player, reader.get().owner()) && !host.admin(player))
        {
            host.tell(player, lang.chat("reader.belongs-to"));
            return false;
        }
        host.show(player, new Setup(player, block, reader.get().owner()));
        return true;
    }

    @Override
    public boolean owns(ShopLocation block)
    {
        return readerAt(block).isPresent() || upgrades.marked(block);
    }

    @Override
    public boolean mayBreak(P player, ShopLocation block)
    {
        Optional<Reader> reader = readerAt(block);
        if (upgrades.mayBreak(player, block) && (reader.isEmpty() || reader.get().owner().equals(host.id(player)) || host.admin(player))) return true;
        host.tell(player, lang.chat("reader.belongs-to"));
        return false;
    }

    @Override
    public void broken(P player, ShopLocation block)
    {
        store(player, () -> upgrades.remove(block));
        Optional<Reader> reader = readers.at(block);
        if (reader.isEmpty()) return;
        store(player, () -> readers.remove(block));
        if (config.readerRequired())
        {
            host.tell(player, lang.chat("reader.removed", "count", String.valueOf(reader.get().shops().size())));
        }
    }

    @Override
    public List<Marker> markers(P player, int range)
    {
        if (!config.label() || !active) return List.of();
        var markers = new ArrayList<Marker>();
        for (Reader reader : readers.near(host.position(player), range))
        {
            if (!host.reader(reader.block()).orElse(false)) continue;
            var lines = new ArrayList<String>();
            lines.add(lang.text("reader.label"));
            var picks = carts.getOrDefault(host.id(player), List.of());
            if (!picks.isEmpty())
            {
                long total = picks.stream().mapToLong(pick -> Math.multiplyExact(pick.price(), pick.quantity())).sum();
                lines.add(lang.text("reader.label-cart", "total", money.format(total)));
                if (config.quickPay()) lines.add(lang.text("reader.label-quick"));
            }
            else
            {
                lines.add(lang.text(runs(player, reader.owner()) ? "reader.label-owner" : "reader.label-empty"));
            }
            lines.removeIf(String::isEmpty);
            markers.add(new Marker(reader.block(), lines));
        }
        return markers;
    }

    // --- Panels -------------------------------------------------------------------------------------

    /** Every item an offer gives, for {@code times} of it: {@code 32× Diamond + 2× Bread}. */
    private String contents(Offer<I> offer, int times)
    {
        return offer.rewards().items().stream().map(item -> item.amount() * times + "× " + host.describe(item.item()))
                .collect(Collectors.joining(" + "));
    }

    private final class CartPanel implements Panel<I>
    {
        private final P player;
        private List<Row<I>> rows;

        private CartPanel(P player)
        {
            this.player = player;
            this.rows = rows(player);
        }

        @Override
        public String title()
        {
            return lang.text("cart-menu.title");
        }

        @Override
        public String summary()
        {
            return lang.text("cart-menu.summary", "total", money.format(total(rows)));
        }

        @Override
        public String empty()
        {
            return lang.text("cart-menu.empty");
        }

        /** Asked first on every redraw, so the other parts describe the same state. */
        @Override
        public List<Entry<I>> entries()
        {
            rows = rows(player);
            return rows.stream().map(this::entry).toList();
        }

        private Entry<I> entry(Row<I> row)
        {
            Pick<I> pick = row.pick();
            String cost = money.format(row.cost());
            var lore = new ArrayList<>(lang.lines("cart-menu.lore", "shop", pick.shop().title(),
                    "quantity", String.valueOf(pick.quantity()), "price", money.format(row.price()), "total", cost));
            if (row.price() != pick.price())
            {
                lore.add("§e" + problem("price", "price", money.format(row.price()), "old", money.format(pick.price())));
            }
            if (row.problem() != null) lore.add("§e" + row.problem());
            if (pick.quantity() > 1) lore.add(lang.text("cart-menu.lore-remove-all"));
            lore.add(lang.text("cart-menu.lore-remove"));
            var first = row.offer().rewards().items().getFirst();
            return new Entry<>(pick.id(), first.item(), first.amount() * pick.quantity(), "§f" + contents(row.offer(), pick.quantity()),
                    (row.problem() == null ? "§6" : "§e") + cost, lore, false);
        }

        @Override
        public List<Action> actions()
        {
            if (rows.isEmpty()) return List.of();
            List<Row<I>> payable = rows.stream().filter(row -> row.problem() == null).toList();
            var clear = new Action("clear", 0, "barrier", lang.text("cart-menu.clear"), List.of(lang.text("cart-menu.clear-lore")));
            if (payable.isEmpty())
            {
                return List.of(clear, new Action("pay", 8, "gray_dye", lang.text("cart-menu.pay-blocked"),
                        List.of("§e" + rows.getFirst().problem())));
            }
            OptionalLong balance = economy.balance(host.id(player));
            return List.of(clear, new Action("pay", 8, "lime_dye", lang.text("cart-menu.pay", "total", money.format(total(payable))),
                    List.of(balance.isPresent() ? lang.text("cart-menu.pay-lore", "balance", money.format(balance.getAsLong()))
                            : lang.text("cart-menu.pay-lore-plain"))));
        }

        @Override
        public Result click(String id, boolean all)
        {
            switch (id)
            {
                case "clear" -> clearCart(player);
                case "pay" -> pay(player);
                default -> takeOut(player, id, all);
            }
            return carts.containsKey(host.id(player)) ? Result.REDRAW : Result.CLOSE;
        }

        @Override
        public boolean valid()
        {
            return available(player);
        }
    }

    /** Chooses which of the owner's stalls a card reader serves. */
    private final class Setup implements Panel<I>
    {
        private final P player;
        private final ShopLocation block;
        private final UUID owner;

        private Setup(P player, ShopLocation block, UUID owner)
        {
            this.player = player;
            this.block = block;
            this.owner = owner;
        }

        private ReaderUpgrades.Limits limits() { return upgrades.limits(config, block, owner); }

        private List<UUID> linked()
        {
            return readers.at(block).map(Reader::shops).orElse(List.of());
        }

        /** The stalls in range, and any linked before the range was made smaller. */
        private List<Shop<I>> stalls()
        {
            var linked = linked();
            var stalls = new ArrayList<>(stallsNear(block, owner));
            if (linked.stream().anyMatch(id -> stalls.stream().noneMatch(shop -> shop.id().equals(id))))
            {
                host.shops().stream().filter(shop -> linked.contains(shop.id()) && !stalls.contains(shop)).forEach(stalls::add);
            }
            stalls.sort(java.util.Comparator.comparingInt((Shop<I> shop) -> distance(shop)).thenComparing(Shop::created));
            return stalls;
        }

        private int distance(Shop<I> shop)
        {
            ShopLocation at = shop.location();
            double x = (double) at.x() - block.x(), y = (double) at.y() - block.y(), z = (double) at.z() - block.z();
            return (int) Math.ceil(Math.sqrt(x * x + y * y + z * z));
        }

        @Override
        public String title()
        {
            return lang.text("reader.title");
        }

        @Override
        public String summary()
        {
            var current = limits();
            return lang.text("reader.summary", "linked", String.valueOf(linked().size()), "max", String.valueOf(current.maxStalls()),
                    "radius", String.valueOf(current.radius()), "tier", current.name());
        }

        @Override
        public String empty()
        {
            return lang.text("reader.empty", "radius", String.valueOf(limits().radius()));
        }

        @Override
        public List<Entry<I>> entries()
        {
            var linked = linked();
            return stalls().stream().limit(MAX_ENTRIES).map(shop ->
            {
                boolean here = linked.contains(shop.id());
                boolean elsewhere = !here && readerOf(shop).isPresent();
                String state = lang.text(here ? "reader.linked" : elsewhere ? "reader.elsewhere" : "reader.unlinked");
                I item = shop.offers().stream().filter(offer -> !offer.rewards().isEmpty()).findFirst()
                        .map(offer -> offer.rewards().items().getFirst().item()).orElse(host.icon("barrel"));
                return new Entry<>(shop.id().toString(), item, 1, "§f" + shop.title(), state, List.of(state,
                        lang.text("reader.lore-place", "distance", String.valueOf(distance(shop))),
                        lang.text(here ? "reader.lore-unlink" : elsewhere ? "reader.lore-move" : "reader.lore-link")), here);
            }).toList();
        }

        @Override
        public List<Action> actions()
        {
            var actions = new ArrayList<Action>();
            var linked = linked();
            if (stalls().size() > linked.size() && linked.size() < limits().maxStalls())
            {
                actions.add(new Action("link-all", 0, "lime_dye", lang.text("reader.link-all"), List.of(lang.text("reader.link-all-lore"))));
            }
            if (carts.containsKey(host.id(player)))
            {
                actions.add(new Action("cart", 4, "chest_minecart", lang.text("reader.open-cart"), List.of(lang.text("reader.open-cart-lore"))));
            }
            if (!linked.isEmpty())
            {
                actions.add(new Action("unlink-all", 8, "barrier", lang.text("reader.unlink-all"), List.of(lang.text("reader.unlink-all-lore"))));
            }
            return actions;
        }

        @Override
        public Result click(String id, boolean all)
        {
            if (!valid()) return Result.CLOSE;
            switch (id)
            {
                case "cart" ->
                {
                    return openCart(player) ? Result.REPLACED : Result.REDRAW;
                }
                case "unlink-all" ->
                {
                    var shops = linked();
                    store(player, () -> readers.remove(block));
                    shops.forEach(this::redraw);
                }
                case "link-all" ->
                {
                    for (Shop<I> shop : stalls())
                    {
                        if (readerOf(shop).isEmpty() && linked().size() < limits().maxStalls()) link(shop);
                    }
                }
                default -> stalls().stream().filter(shop -> shop.id().toString().equals(id)).findFirst().ifPresent(this::toggle);
            }
            return Result.REDRAW;
        }

        private void toggle(Shop<I> shop)
        {
            if (!linked().contains(shop.id())) link(shop);
            else if (store(player, () -> readers.unlink(shop.id()))) host.edited(shop);
        }

        private void link(Shop<I> shop)
        {
            if (!valid() || !shop.isOwner(owner) || !Readers.within(block, shop.location(), limits().radius())) return;
            boolean[] linked = {false};
            if (!store(player, () -> linked[0] = readers.link(block, owner, shop.id(), limits().maxStalls()))) return;
            host.tell(player, linked[0] ? lang.chat("reader.linked-one", "shop", shop.title())
                    : lang.chat("reader.full", "max", String.valueOf(limits().maxStalls())));
            if (linked[0]) host.edited(shop);
        }

        /** Buyers may have the stall open, where the buy button says whether it has a reader. */
        private void redraw(UUID id)
        {
            host.shops().stream().filter(shop -> shop.id().equals(id)).forEach(host::edited);
        }

        @Override
        public boolean valid()
        {
            return available(player) && near(player, block) && host.reader(block).orElse(false)
                    && (runs(player, owner) || host.admin(player))
                    && readers.at(block).map(reader -> reader.owner().equals(owner)).orElse(true);
        }
    }

    // --- Saving -------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Write
    {
        void run() throws IOException;
    }

    /** Saves something, telling {@code player} if that fails. */
    private boolean store(P player, Write write)
    {
        try
        {
            write.run();
            return true;
        }
        catch (IOException failure)
        {
            log.warn("Could not save Stall-Banking data", failure);
            if (player != null) host.tell(player, lang.chat("command.storage"));
            return false;
        }
    }
}
