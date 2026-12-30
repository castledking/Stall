package codes.castled.banking;

import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.offer.OfferItem;
import codes.castled.stall.offer.OfferSlots;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.store.StoreLog;
import codes.castled.stall.store.StoredItem;
import codes.castled.stall.trade.SlotInventory;
import codes.castled.stall.trade.StackRules;
import codes.castled.stall.trade.TradePlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owners and buyers going through pricing, carts, card readers and paying on a pretend server. */
final class BankingTest
{
    private static final ShopLocation READER = at(3);
    private static final StoreLog QUIET = new StoreLog()
    {
        @Override
        public void info(String message)
        {
        }

        @Override
        public void warn(String message, Throwable error)
        {
        }
    };

    record Stack(String id, int count) {}

    enum Rules implements StackRules<Stack>
    {
        RULES;

        @Override
        public boolean isEmpty(Stack stack)
        {
            return stack == null || stack.count() <= 0;
        }

        @Override
        public boolean sameItem(Stack a, Stack b)
        {
            return a.id().equals(b.id());
        }

        @Override
        public int count(Stack stack)
        {
            return stack.count();
        }

        @Override
        public int maxStackSize(Stack stack)
        {
            return 64;
        }

        @Override
        public Stack withCount(Stack stack, int count)
        {
            return new Stack(stack.id(), count);
        }
    }

    static final class Player
    {
        final UUID id = UUID.randomUUID();
        final String name;
        final Box bag = new Box(9);
        final List<String> messages = new ArrayList<>();
        final Set<UUID> cards = new HashSet<>();
        ShopLocation position = at(0);
        boolean building, admin;
        Panel<Stack> panel;
        Shop<Stack> offers;
        Consumer<String> prompt;

        Player(String name)
        {
            this.name = name;
        }

        String last()
        {
            return messages.isEmpty() ? "" : messages.getLast();
        }
    }

    static final class Box implements Slots<Stack>
    {
        final Stack[] slots;
        long receipt;

        Box(int size)
        {
            slots = new Stack[size];
        }

        @Override
        public boolean available()
        {
            return true;
        }

        @Override
        public int size()
        {
            return slots.length;
        }

        @Override
        public Stack get(int slot)
        {
            return slots[slot];
        }

        @Override
        public void set(int slot, Stack item)
        {
            slots[slot] = Rules.RULES.isEmpty(item) ? null : item;
        }

        @Override
        public int slotLimit()
        {
            return 64;
        }

        @Override
        public long receipt()
        {
            return receipt;
        }

        @Override
        public void receipt(long sequence)
        {
            receipt = sequence;
        }

        int count(String id)
        {
            int total = 0;
            for (Stack stack : slots) if (stack != null && stack.id().equals(id)) total += stack.count();
            return total;
        }
    }

    /** One world, one thread. */
    final class World implements Host<Player, Stack>
    {
        final Map<Shop<Stack>, Box> stalls = new HashMap<>();
        final Set<ShopLocation> readerBlocks = new HashSet<>();
        final Map<ShopLocation,String> blocks = new HashMap<>();

        @Override public Optional<String> blockId(ShopLocation block) { return Optional.ofNullable(blocks.get(block)); }
        @Override public String upgradeTag(Stack item) {
            return item.id().startsWith("special:") ? item.id().substring(8) : "";
        }
        @Override public Stack upgradeItem(String name, BankConfig.Upgrade tier, boolean special) {
            return new Stack(special ? "special:" + name : tier.block(), 1);
        }
        final Map<UUID, Player> online = new HashMap<>();

        @Override
        public StackRules<Stack> rules()
        {
            return Rules.RULES;
        }

        @Override
        public ItemCodec<Stack> codec()
        {
            return new ItemCodec<>()
            {
                @Override
                public StoredItem encode(Stack item)
                {
                    return new StoredItem(item.id(), item.id());
                }

                @Override
                public Stack decode(StoredItem stored)
                {
                    return new Stack(stored.id(), 1);
                }
            };
        }

        @Override
        public Stack icon(String id)
        {
            return new Stack(id, 1);
        }

        @Override
        public String describe(Stack item)
        {
            return item.id();
        }

        @Override
        public UUID id(Player player)
        {
            return player.id;
        }

        @Override
        public String name(Player player)
        {
            return player.name;
        }

        @Override
        public boolean present(Player player)
        {
            return true;
        }

        @Override
        public boolean allowed(Player player, String action)
        {
            return true;
        }

        @Override
        public boolean admin(Player player)
        {
            return player.admin;
        }

        @Override
        public void tell(Player player, String message)
        {
            if (!message.isEmpty()) player.messages.add(message);
        }

        @Override
        public void tell(UUID player, String message)
        {
            if (online.containsKey(player)) tell(online.get(player), message);
        }

        @Override
        public boolean freeHanded(Player player)
        {
            return !player.building;
        }

        @Override
        public Slots<Stack> bag(Player player)
        {
            return player.bag;
        }

        @Override
        public Set<UUID> cards(Player player)
        {
            return player.cards;
        }

        @Override
        public void giveCard(Player player, UUID card)
        {
            player.cards.add(card);
        }

        @Override
        public ShopLocation position(Player player)
        {
            return player.position;
        }

        @Override
        public Collection<Shop<Stack>> shops()
        {
            return stalls.keySet();
        }

        @Override
        public boolean current(Shop<Stack> shop)
        {
            return stalls.containsKey(shop);
        }

        @Override
        public List<Shop<Stack>> nearby(ShopLocation block, int range)
        {
            return stalls.keySet().stream().filter(shop -> Readers.within(shop.location(), block, range)).toList();
        }

        @Override
        public boolean supported(Shop<Stack> shop)
        {
            return true;
        }

        @Override
        public Optional<Slots<Stack>> stock(Shop<Stack> shop)
        {
            return Optional.ofNullable(stalls.get(shop));
        }

        @Override
        public Object loaded(Shop<Stack> shop)
        {
            return stalls.get(shop);
        }

        @Override
        public int timesInStock(Shop<Stack> shop, Offer<Stack> offer)
        {
            var slots = new ArrayList<Stack>();
            for (Stack stack : stalls.get(shop).slots) slots.add(stack);
            return new TradePlanner<>(Rules.RULES).timesInStock(offer, SlotInventory.of(slots, Rules.RULES, 64));
        }

        @Override
        public boolean mayManage(Player player, Shop<Stack> shop)
        {
            return shop.isOwner(player.id) || player.admin;
        }

        @Override
        public void edited(Shop<Stack> shop)
        {
        }

        @Override
        public void openOffers(Player player, Shop<Stack> shop)
        {
            player.offers = shop;
        }

        @Override
        public Optional<Boolean> reader(ShopLocation block)
        {
            return Optional.of(readerBlocks.contains(block));
        }

        @Override
        public String readerName()
        {
            return "Observer";
        }

        @Override
        public void show(Player player, Panel<Stack> panel)
        {
            player.panel = panel;
        }

        @Override
        public void close(Player player)
        {
            player.panel = null;
        }

        @Override
        public void ask(Player player, List<String> lines, Consumer<String> answer)
        {
            assertEquals(4, lines.size());
            player.prompt = answer;
        }
    }

    /** Balances that settle at once, unless told to lose the reply. */
    static final class Accounts implements EconomyProvider
    {
        final Map<UUID, Long> balances = new HashMap<>();
        final Map<UUID, Outcome> receipts = new HashMap<>();
        boolean lostReply;

        @Override
        public Outcome settle(UUID id, UUID payer, UUID payee, long cents, boolean lookup) throws IOException
        {
            if (lookup) return receipts.getOrDefault(id, Outcome.ABSENT);
            boolean enough = balances.getOrDefault(payer, 0L) >= cents;
            if (enough)
            {
                balances.merge(payer, -cents, Long::sum);
                balances.merge(payee, cents, Long::sum);
            }
            receipts.put(id, enough ? Outcome.PAID : Outcome.DECLINED);
            if (lostReply) throw new IOException("lost reply");
            return receipts.get(id);
        }

        @Override
        public OptionalLong balance(UUID player)
        {
            return OptionalLong.of(balances.getOrDefault(player, 0L));
        }
    }

    @TempDir
    private Path folder;
    private final World world = new World();
    private final Accounts accounts = new Accounts();
    private final Player owner = join("Owner"), buyer = join("Buyer");
    private Banking<Player, Stack> banking;

    static ShopLocation at(int x)
    {
        return new ShopLocation("minecraft:overworld", x, 64, 0);
    }

    private Player join(String name)
    {
        var player = new Player(name);
        world.online.put(player.id, player);
        accounts.balances.put(player.id, 10_000L);
        return player;
    }

    @BeforeEach
    void start() throws IOException
    {
        configure(true, 5);
    }

    private void configure(boolean readerRequired, int stalls) throws IOException
    {
        var config = new BankConfig(readerRequired, "observer", 16, stalls, true, true, true, "paper", "$", 1_000_000, true);
        banking = new Banking<>(world, accounts, folder.resolve("data"), config, Banking.language(folder, QUIET), QUIET);
    }

    /** A money stall of {@code owner}'s selling {@code amount} of an item for {@code price}, with {@code stock} in it. */
    private Shop<Stack> stall(int x, String item, int amount, String price, int stock)
    {
        var shop = new Shop<Stack>(UUID.randomUUID(), owner.id, owner.name, at(x), true);
        shop.addOffer(new Offer<>(UUID.randomUUID(), OfferSlots.empty(true),
                OfferSlots.rewards(List.of(new OfferItem<>(new Stack(item, 1), amount)))));
        var box = new Box(27);
        box.set(0, new Stack(item, stock));
        world.stalls.put(shop, box);
        banking.manage(owner, shop, "bank-type");
        assertEquals(shop, owner.offers, "setting prices comes next");
        banking.editPrice(owner, shop, shop.offers().getFirst().id());
        owner.prompt.accept(price);
        return shop;
    }

    private void link(Shop<Stack> shop)
    {
        world.readerBlocks.add(READER);
        if (!banking.openSetup(owner, READER)) assertTrue(banking.claimBlock(owner, READER, false));
        assertEquals(Panel.Result.REDRAW, owner.panel.click(shop.id().toString(), false));
    }

    private void add(Shop<Stack> shop)
    {
        banking.buy(buyer, shop, shop.revision(), shop.offers().getFirst().id());
    }

    private static long marked(Panel<Stack> panel)
    {
        return panel.entries().stream().filter(Panel.Entry::marked).count();
    }

    @Test
    void buyersPayAtTheLinkedReader()
    {
        var shop = stall(0, "diamond", 16, "2.50", 64);
        assertEquals(Optional.of("$2.50"), banking.price(shop.offers().getFirst()));
        add(shop);
        assertEquals("§eThis shop has no card reader yet.", buyer.last());

        link(shop);
        add(shop);
        assertEquals("§aAdded to your cart! §7Use §e/cart §7to finish checkout.", buyer.last());
        add(shop);
        assertTrue(banking.useBlock(buyer, READER, false));
        var entry = buyer.panel.entries().getFirst();
        assertEquals("§f32× diamond", entry.title());
        assertEquals("§6$5.00", entry.detail());
        assertEquals(Panel.Result.CLOSE, buyer.panel.click("pay", false));

        assertEquals("§aPaid $5.00. §7Enjoy!", buyer.last());
        assertEquals(1, buyer.cards.size(), "the first card comes with the first payment");
        assertEquals(32, buyer.bag.count("diamond"));
        assertEquals(32, world.stalls.get(shop).count("diamond"));
        assertEquals(9500, accounts.balances.get(buyer.id));
        assertEquals(10500, accounts.balances.get(owner.id));
        assertEquals("§aBuyer paid you $5.00.", owner.last());
    }

    @Test
    void aSneakClickPaysForTheWholeCartAcrossStalls()
    {
        var diamonds = stall(0, "diamond", 1, "3", 5);
        var bread = stall(1, "bread", 2, "0.75", 6);
        link(diamonds);
        link(bread);
        add(diamonds);
        add(bread);
        assertTrue(banking.useBlock(buyer, READER, true));
        assertEquals("§aPaid $3.75. §7Enjoy!", buyer.last());
        assertEquals(1, buyer.bag.count("diamond"));
        assertEquals(2, buyer.bag.count("bread"));
        assertNull(buyer.panel, "no menu in between");

        assertTrue(banking.useBlock(buyer, READER, true));
        assertEquals("§7Your cart is empty.", buyer.last());
        buyer.building = true;
        assertFalse(banking.useBlock(buyer, READER, true), "building against a reader still works");
    }

    @Test
    void thingsCanBeTakenOutOfTheCart()
    {
        var shop = stall(0, "diamond", 1, "3", 5);
        link(shop);
        for (int i = 0; i < 3; i++) add(shop);
        assertTrue(banking.openCart(buyer));
        String id = buyer.panel.entries().getFirst().id();
        buyer.panel.click(id, false);
        assertEquals("§6$6.00", buyer.panel.entries().getFirst().detail());
        assertEquals(Panel.Result.CLOSE, buyer.panel.click(id, true));
        assertFalse(banking.openCart(buyer));
        assertEquals("§7Your cart is empty.", buyer.last());
        assertEquals(10_000, accounts.balances.get(buyer.id));
    }

    @Test
    void quickPayCannotBuyAnEditedRewardWithTheSameOfferId()
    {
        var shop = stall(0, "diamond", 5, "3", 5);
        link(shop);
        add(shop);
        var old = shop.offers().getFirst();
        shop.replaceOffer(0, old.withSide(false, OfferSlots.rewards(List.of(new OfferItem<>(new Stack("diamond", 1), 1)))));
        banking.useBlock(buyer, READER, true);
        assertEquals(10_000, accounts.balances.get(buyer.id));
        assertEquals(0, buyer.bag.count("diamond"));
        assertFalse(banking.openCart(buyer));
    }

    @Test
    void radiusIsSphericalAndExistingLinksRespectReloads()
    {
        assertFalse(Readers.within(at(0), new ShopLocation(at(0).world(), 12, 64, 12), 16));
        var shop = stall(0, "diamond", 1, "3", 5);
        link(shop);
        add(shop);
        banking.configure(new BankConfig(true, "observer", 2, 5, true, true, true, "paper", "$", 1_000_000, true), banking.lang());
        assertTrue(banking.closed(shop).isPresent());
        banking.pay(buyer);
        assertEquals(10_000, accounts.balances.get(buyer.id));
    }

    @Test
    void nobodyPaysMoreThanTheySaw()
    {
        var shop = stall(0, "diamond", 1, "3", 5);
        link(shop);
        add(shop);
        banking.priceCommand(owner, shop, 1, "50");
        banking.useBlock(buyer, READER, true);
        assertEquals("§eA price changed. Your cart now costs $50.00. Pay again to accept it.", buyer.last());
        assertEquals(10_000, accounts.balances.get(buyer.id));
        banking.useBlock(buyer, READER, true);
        assertEquals(5_000, accounts.balances.get(buyer.id));
    }

    @Test
    void refusalsSayWhyAndKeepTheCart()
    {
        var shop = stall(0, "diamond", 1, "60", 3);
        link(shop);
        add(shop);
        add(shop);
        banking.pay(buyer);
        assertEquals("§cYou need $120.00, but you have $100.00.", buyer.last());

        accounts.balances.put(buyer.id, 50_000L);
        for (int slot = 0; slot < 9; slot++) buyer.bag.set(slot, new Stack("stone", 64));
        banking.pay(buyer);
        assertEquals("§cFree one inventory slot for your bank card first.", buyer.last());
        buyer.cards.clear();
        buyer.bag.set(0, null);
        banking.pay(buyer);
        assertEquals(2, buyer.bag.count("diamond"));

        add(shop);
        buyer.cards.clear();
        banking.pay(buyer);
        assertTrue(buyer.last().startsWith("§cYou don't have your bank card with you."), buyer.last());
        buyer.bag.set(0, null);
        banking.newCard(buyer);
        buyer.bag.set(0, new Stack("stone", 64));
        banking.pay(buyer);
        assertTrue(buyer.last().startsWith("§cYour inventory doesn't have room"), buyer.last());

        world.stalls.get(shop).set(0, null);
        banking.pay(buyer);
        assertEquals("§eOnly 0 left.", buyer.last());
        buyer.position = at(200);
        banking.pay(buyer);
        assertEquals("§eGo to Owner's shop's card reader to pay.", buyer.last());
        assertTrue(banking.openCart(buyer));
        assertEquals(1, buyer.panel.entries().size());
    }

    @Test
    void whatCannotBePaidStaysInTheCart()
    {
        var near = stall(0, "diamond", 1, "3", 5);
        var other = stall(1, "bread", 1, "1", 1);
        link(near);
        link(other);
        add(near);
        add(other);
        world.stalls.get(other).set(0, null);
        banking.pay(buyer);
        assertEquals(List.of("§aPaid $3.00. §7Enjoy!", "§eStill in your cart: Only 0 left"),
                buyer.messages.subList(buyer.messages.size() - 2, buyer.messages.size()));
        assertTrue(banking.openCart(buyer));
        assertEquals(1, buyer.panel.entries().size());
    }

    @Test
    void addingChecksOwnerStockAndRevision()
    {
        var shop = stall(0, "diamond", 2, "3", 4);
        link(shop);
        banking.buy(owner, shop, shop.revision(), shop.offers().getFirst().id());
        assertEquals("§cThat's your own shop.", owner.last());
        banking.buy(buyer, shop, shop.revision() - 1, shop.offers().getFirst().id());
        assertEquals("§eThis shop just changed. Check its offers again.", buyer.last());
        for (int i = 0; i < 3; i++) add(shop);
        assertEquals("§cThere are only 2 of these in stock, and they're all in your cart.", buyer.last());
    }

    @Test
    void aReaderServesALimitedNumberOfStallsInRange() throws IOException
    {
        configure(true, 2);
        var a = stall(0, "diamond", 1, "1", 1);
        var b = stall(1, "bread", 1, "1", 1);
        var c = stall(2, "stone", 1, "1", 1);
        stall(100, "dirt", 1, "1", 1);
        link(a);
        assertEquals(3, owner.panel.entries().size(), "the far one isn't offered");
        link(b);
        link(c);
        assertEquals("§cOne card reader can serve 2 stalls at most.", owner.last());
        assertEquals(2, marked(owner.panel));
        assertTrue(banking.closed(c).isPresent());

        owner.panel.click(a.id().toString(), false);
        assertEquals(1, marked(owner.panel));
        owner.panel.click("link-all", false);
        assertEquals(2, marked(owner.panel));
        owner.panel.click("unlink-all", false);
        assertFalse(banking.owns(READER));
        assertTrue(banking.claimBlock(owner, READER, false), "it is an ordinary block again");
    }

    @Test
    void placingAReaderBlockNextToAStallThatNeedsOneOpensItsSetup()
    {
        world.readerBlocks.add(READER);
        banking.placed(owner, READER);
        assertNull(owner.panel, "no stall needs it");
        var shop = stall(0, "diamond", 1, "1", 1);
        banking.placed(buyer, READER);
        assertNull(buyer.panel, "not their stall");
        banking.placed(owner, READER);
        owner.panel.click(shop.id().toString(), false);
        assertTrue(banking.owns(READER));
        owner.panel = null;
        banking.placed(owner, at(5));
        assertNull(owner.panel, "every stall has a reader");
    }

    @Test
    void readersAreProtectedAndSurviveARestart() throws IOException
    {
        var shop = stall(0, "diamond", 1, "1", 1);
        link(shop);
        start();
        assertTrue(banking.owns(READER));
        assertFalse(banking.mayBreak(buyer, READER));
        assertTrue(banking.mayBreak(owner, READER));
        assertFalse(banking.openSetup(buyer, READER));
        buyer.admin = true;
        assertTrue(banking.openSetup(buyer, READER));
        world.readerBlocks.remove(READER);
        assertTrue(banking.closed(shop).isPresent(), "the block is gone");
        banking.broken(owner, READER);
        assertEquals("§eCard reader removed. 1 stall(s) can't take payments until you link another.", owner.last());
        start();
        world.readerBlocks.add(READER);
        assertFalse(banking.owns(READER));
    }

    @Test
    void withoutRequiredReadersBuyersPayNearTheStall() throws IOException
    {
        configure(false, 5);
        var shop = stall(0, "diamond", 1, "1", 5);
        add(shop);
        assertTrue(banking.closed(shop).isEmpty());
        buyer.position = at(100);
        banking.pay(buyer);
        assertEquals("§eGo to Owner's shop to pay.", buyer.last());
        buyer.position = at(10);
        banking.pay(buyer);
        assertEquals(1, buyer.bag.count("diamond"));
    }

    @Test
    void ordinaryBlocksAndTradesAreLeftAlone()
    {
        world.readerBlocks.add(READER);
        assertFalse(banking.useBlock(buyer, READER, false));
        assertFalse(banking.claimBlock(owner, READER, false), "no money stalls");
        var shop = stall(0, "diamond", 1, "1", 5);
        assertFalse(banking.claimBlock(buyer, READER, false));
        owner.building = true;
        assertFalse(banking.claimBlock(owner, READER, false));
        owner.building = false;
        link(shop);
        add(shop);
        banking.manage(owner, shop, "bank-type");
        assertTrue(shop.trades());
        assertFalse(banking.owns(READER));
        assertFalse(banking.openCart(buyer), "a trade can't be paid with money");
    }

    @Test
    void removingAStallCleansUpAfterIt()
    {
        var shop = stall(0, "diamond", 1, "1", 5);
        link(shop);
        add(shop);
        world.stalls.remove(shop);
        banking.removed(shop);
        assertFalse(banking.owns(READER));
        assertFalse(banking.openCart(buyer));
        assertTrue(banking.price(shop.offers().getFirst()).isEmpty());
    }

    @Test
    void aLostReplyNeverChargesTwice() throws IOException
    {
        var shop = stall(0, "diamond", 1, "10", 5);
        link(shop);
        add(shop);
        accounts.lostReply = true;
        banking.pay(buyer);
        assertTrue(buyer.last().startsWith("§eYour payment is being checked."), buyer.last());
        assertFalse(banking.openCart(buyer), "it can't be paid for again");
        assertEquals(9_000, accounts.balances.get(buyer.id));
        accounts.lostReply = false;
        start();
        banking.heartbeat();
        banking.collect(buyer, true, true);
        assertEquals("§aYou have everything you paid for.", buyer.last());
        assertEquals(1, buyer.bag.count("diamond"));
        assertEquals(4, world.stalls.get(shop).count("diamond"));
        assertEquals(9_000, accounts.balances.get(buyer.id));
    }

    @Test
    void pricesFollowTheSignAndTheCommand()
    {
        var shop = stall(0, "diamond", 1, "2,50", 5);
        var offer = shop.offers().getFirst();
        banking.editPrice(owner, shop, offer.id());
        owner.prompt.accept("");
        assertEquals("$2.50", banking.price(offer).orElseThrow(), "an empty sign keeps the price");
        owner.prompt.accept("lots");
        assertEquals("§cThat isn't a price. Type an amount such as 2.50, up to $10,000.00.", owner.last());
        assertFalse(banking.priceCommand(owner, shop, 2, "5"));
        assertFalse(banking.priceCommand(buyer, shop, 1, "5"));
        assertTrue(banking.priceCommand(owner, shop, 1, "5k"));
        assertEquals("$5,000.00", banking.price(offer).orElseThrow());
        assertEquals(List.of(offer), MarketExtension.selling(shop, banking));
        assertTrue(banking.priceCommand(owner, shop, 1, "0"));
        assertTrue(MarketExtension.selling(shop, banking).isEmpty());
    }

    @Test
    void topUpgradeBeatsAdjacentAndSpecialPlacementSurvivesReload() throws IOException
    {
        var reader = READER;
        var top = new ShopLocation(reader.world(), reader.x(), 65, 0);
        var below = new ShopLocation(reader.world(), reader.x(), 63, 0);
        var close = stall(0, "bread", 1, "1", 6);
        var far = stall(60, "stone", 1, "2.50", 6);
        link(close);
        world.blocks.put(below, "minecraft:light_weighted_pressure_plate");
        banking.placed(owner, below, new Stack("light_weighted_pressure_plate", 1));
        banking.openSetup(owner, reader);
        assertEquals(1, owner.panel.entries().size(), "unmarked plates must not count");
        banking.placed(owner, below, new Stack("special:gold", 1));
        assertEquals(2, owner.panel.entries().size());
        assertTrue(owner.panel.summary().contains("20"));
        link(far);
        assertTrue(banking.closed(far).isEmpty());
        start();
        assertTrue(banking.closed(far).isEmpty());
        assertFalse(banking.mayBreak(buyer, below));
        world.blocks.put(top, "minecraft:heavy_weighted_pressure_plate");
        banking.placed(owner, top, new Stack("special:iron", 1));
        assertTrue(banking.closed(far).isPresent(), "top iron takes priority");
        banking.openSetup(owner, reader);
        assertTrue(owner.panel.summary().contains("10"));
        banking.broken(owner, top);
        assertTrue(banking.closed(far).isEmpty(), "use the one underneath again");
        banking.broken(owner, below);
        assertTrue(banking.closed(far).isPresent());
        assertTrue(banking.closed(close).isEmpty());
    }

    @Test
    void vanillaLimitsApplyToTheSixFacesAndDowngradesPauseExcessLinks() throws IOException
    {
        var normal = new BankConfig(true, "observer", 16, 1, true, true, true, "paper", "$",
                100_000, true, true, false, Map.of("vault", new BankConfig.Upgrade("gold_block", 44, 2)));
        banking.configure(normal, banking.lang());
        var left = stall(0, "bread", 1, "1", 3);
        var right = stall(1, "iron", 1, "1", 3);
        world.blocks.put(new ShopLocation(READER.world(), 4, 65, 0), "minecraft:gold_block");
        link(left);
        link(right);
        assertTrue(banking.closed(right).isPresent(), "diagonal blocks are ignored");
        world.blocks.put(at(4), "minecraft:gold_block");
        link(right);
        assertTrue(banking.closed(right).isEmpty());
        world.blocks.remove(at(4));
        assertTrue(banking.closed(right).isPresent());
        assertTrue(banking.closed(left).isEmpty());
    }

    @Test
    void historyIsPrivateAndUsesShopAndItemSnapshots() throws IOException
    {
        var first = stall(1, "diamond", 2, "3.50", 24);
        var second = stall(2, "bread", 3, "1", 20);
        first.customize(first.appearance().rename("First"));
        link(first);
        link(second);
        add(first);
        add(second);
        banking.useBlock(buyer, READER, false);
        assertFalse(buyer.panel instanceof codes.castled.stall.menu.HistoryPanel<?>);
        banking.pay(buyer);
        first.customize(first.appearance().rename("Later"));
        banking.openSetup(owner, READER);
        owner.panel.click(second.id().toString(), false);
        start();
        assertTrue(banking.useBlock(owner, READER, false));
        var sales = assertInstanceOf(codes.castled.stall.menu.HistoryPanel.class, owner.panel);
        assertEquals(1, sales.entries().size());
        assertEquals("2× diamond", owner.panel.entries().getFirst().title());
        assertTrue(owner.panel.entries().getFirst().lore().contains("First"));
        assertTrue(owner.panel.entries().getFirst().lore().get(1).contains("1, 64, 0"));
        assertEquals("§a+$3.50", owner.panel.entries().getFirst().detail());
        assertEquals(Panel.Result.REPLACED, owner.panel.click("setup", false));
        banking.history(owner);
        assertEquals(2, owner.panel.entries().size());
        assertTrue(banking.useBlock(buyer, READER, false));
        assertInstanceOf(codes.castled.stall.menu.HistoryPanel.class, buyer.panel);
        assertEquals(2, buyer.panel.entries().size());
        assertEquals("§c−$1.00", buyer.panel.entries().getFirst().detail());
        var other = join("Bystander");
        banking.useBlock(other, READER, false);
        assertTrue(other.panel.entries().isEmpty());
        for (int i=0; i<4; i++) { add(first); banking.pay(buyer); }
        banking.history(buyer);
        assertEquals(4, buyer.panel.entries().size());
        buyer.panel.click("next", false);
        assertEquals(2, buyer.panel.entries().size());
        buyer.panel.click("previous", false);
        assertEquals(4, buyer.panel.entries().size());
    }

    @Test
    void givesRequireAdminAndMultipleCardsShareTheActiveId()
    {
        assertFalse(banking.give(buyer, "iron", 1));
        owner.admin = true;
        assertTrue(banking.give(owner, "card", 2));
        assertEquals(1, owner.cards.size());
        assertFalse(banking.give(owner, "unknown", 1));
        assertFalse(banking.give(owner, "gold", 65));
        assertTrue(banking.give(owner, "gold", 5));
        assertEquals(5, owner.bag.count("special:gold"));
    }

    @Test
    void theLabelShowsEachViewerTheirOwnCart()
    {
        var shop = stall(0, "diamond", 1, "3", 5);
        link(shop);
        assertEquals("§7Click for your history", banking.markers(buyer, 24).getFirst().lines().get(1));
        assertEquals("§7Click for sales and settings", banking.markers(owner, 24).getFirst().lines().get(1));
        add(shop);
        assertEquals("§eYour cart: $3.00", banking.markers(buyer, 24).getFirst().lines().get(1));
        buyer.position = at(500);
        assertTrue(banking.markers(buyer, 24).isEmpty());
        assertInstanceOf(List.class, banking.controls(owner, shop));
        assertEquals(2, banking.controls(owner, shop).size());
        assertTrue(banking.controls(buyer, shop).isEmpty());
    }
}
