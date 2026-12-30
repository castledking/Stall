package codes.castled.banking;

import codes.castled.banking.Checkout.*;
import codes.castled.stall.store.StoredItem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class CheckoutTest {
    @TempDir Path folder;
    final UUID buyer=UUID.randomUUID(), seller=UUID.randomUUID(), shop=UUID.randomUUID(), offer=UUID.randomUUID();
    final Map<UUID,EconomyProvider.Outcome> receipts=new HashMap<>();
    int transfers;
    boolean timeout, decline, absent;
    final EconomyProvider economy = (id,from,to,cents,lookup) -> {
        if (lookup) return receipts.getOrDefault(id,EconomyProvider.Outcome.ABSENT);
        if (absent) throw new IOException("before transfer");
        assertEquals(buyer,from);
        assertEquals(seller,to);
        assertEquals(275,cents);
        transfers++;
        var result=decline?EconomyProvider.Outcome.DECLINED:EconomyProvider.Outcome.PAID;
        receipts.put(id,result);
        if (timeout) throw new IOException("after transfer");
        return result;
    };
    private static final class Stock implements Checkout.Inventory {
        long reserved, received;
        boolean room=true, online=true, crash, lostReply;
        int stock=5, bag;
        public Optional<Refusal> obstacle(Order order) {
            return stock!=5 ? Optional.of(Refusal.STOCK) : room && online ? Optional.empty() : Optional.of(Refusal.SPACE);
        }
        public boolean reserve(Entry e) throws IOException {
            if (reserved>=e.sequence()) return true;
            if (stock!=5) return false;
            stock-=3; reserved=e.sequence();
            if (crash) throw new IOException("reserve interrupted");
            return true;
        }
        public boolean deliver(Entry e) throws IOException {
            if (received>=e.sequence()) return true;
            if (!room || !online) return false;
            bag+=3; received=e.sequence();
            if (lostReply) throw new IOException("after insertion");
            return true;
        }
    }
    final Stock stock=new Stock();
    Checkout checkout;
    UUID card;
    Order order() {
        return new Order(UUID.randomUUID(),shop,seller,buyer,List.of(new Line(offer,1,275)),
                List.of(new Change(0,new StoredItem("minecraft:emerald","fixture"),5,2)));
    }
    Checkout restart() throws IOException { return checkout = new Checkout(folder,economy,1000,true); }
    @BeforeEach void setup() throws IOException { restart(); card=checkout.issue(buyer); checkout.price(offer,275); }

    Refusal refusal(Order order, UUID card) {
        return assertThrows(Refused.class,()->checkout.pay(order,card,stock)).reason();
    }

    @Test void cardsCanBeOptional() throws IOException {
        checkout.configure(1000,false);
        assertEquals(Phase.COMPLETE,checkout.pay(order(),null,stock));
    }
    @Test void aRemovedShopsPricesAreForgotten() throws IOException {
        checkout.clearPrices(List.of(offer,UUID.randomUUID()));
        assertEquals(0,restart().price(offer));
    }
    @Test void replayAndCopiedOrRevokedCards() throws IOException {
        var order=order();
        assertEquals(Refusal.CARD,refusal(order,UUID.randomUUID()));
        assertFalse(checkout.authorized(seller,card));
        assertEquals(Phase.COMPLETE,checkout.pay(order,card,stock));
        assertEquals(Phase.COMPLETE,restart().pay(order,card,stock));
        assertEquals(1,transfers);
        assertEquals(3,stock.bag);
        UUID next=checkout.issue(buyer);
        assertFalse(restart().authorized(buyer,card));
        checkout.revoke(buyer);
        assertFalse(restart().authorized(buyer,next));
    }
    @Test void noTransferOnPriceStockOrCapacityChange() throws IOException {
        var order=order();
        assertThrows(IllegalArgumentException.class,()->checkout.price(offer,0));
        assertThrows(IllegalArgumentException.class,()->checkout.price(offer,1001));
        checkout.price(offer,300);
        assertEquals(Refusal.PRICE,refusal(order,card));
        checkout.price(offer,275);
        checkout.configure(200,true);
        assertEquals(Refusal.LIMIT,refusal(order,card));
        checkout.configure(1000,true);
        stock.room=false;
        assertEquals(Refusal.SPACE,refusal(order,card));
        stock.room=true; stock.stock=2;
        assertEquals(Refusal.STOCK,refusal(order,card));
        assertFalse(checkout.recorded(order.id()));
        assertEquals(0,transfers);
    }
    @Test void insufficientBalanceAndDisconnectedProvider() throws IOException {
        decline=true;
        assertEquals(Phase.CANCELLED,checkout.pay(order(),card,stock));
        absent=true;
        assertThrows(IOException.class,()->checkout.pay(order(),card,stock));
        assertTrue(restart().recoverShop(shop,stock));
        assertTrue(checkout.unresolved().isEmpty());
        assertEquals(5,stock.stock);
        assertEquals(0,stock.bag);
        assertEquals(1,transfers);
    }
    @Test void ambiguousResponseBlocksConflictingSaleAndResumesAfterLogin() throws IOException {
        timeout=true;
        assertThrows(IOException.class,()->checkout.pay(order(),card,stock));
        assertTrue(restart().pending(shop));
        assertEquals(Refusal.PENDING,refusal(order(),card));
        stock.stock=1;
        assertFalse(checkout.recoverShop(shop,stock));
        assertFalse(checkout.recoverBuyer(buyer,stock));
        stock.stock=5; stock.online=false;
        assertTrue(restart().recoverShop(shop,stock));
        assertFalse(checkout.recoverBuyer(buyer,stock));
        stock.online=true;
        assertTrue(restart().recoverBuyer(buyer,stock));
        assertEquals(3,stock.bag);
        assertEquals(2,stock.stock);
        assertEquals(1,transfers);
    }
    @Test void interruptedAtEitherInventoryWrite() throws IOException {
        stock.crash=true;
        assertThrows(IOException.class,()->checkout.pay(order(),card,stock));
        assertTrue(restart().recoverShop(shop,stock));
        stock.lostReply=true;
        assertThrows(IOException.class,()->checkout.recoverBuyer(buyer,stock));
        assertTrue(restart().recoverBuyer(buyer,stock));
        assertEquals(3,stock.bag);
        assertEquals(2,stock.stock);
        assertTrue(checkout.unresolved().isEmpty());
    }
    @Test void olderChunkAndPlayerSaveAreReplayedOnce() throws IOException {
        assertEquals(Phase.COMPLETE,checkout.pay(order(),card,stock));
        Stock restored = new Stock();
        for(int n=0;n<3;n++) {
            assertTrue(restart().recoverShop(shop,restored));
            assertTrue(checkout.recoverBuyer(buyer,restored));
        }
        assertEquals(2,restored.stock);
        assertEquals(3,restored.bag);
        assertEquals(1,transfers);
    }
    @Test void concurrentLastStock() throws Exception {
        try (var pool=Executors.newFixedThreadPool(6)) {
            List<Callable<Boolean>> attempts = new ArrayList<>();
            for(int n=0;n<20;n++) attempts.add(()->{
                try { return checkout.pay(order(),card,stock)==Phase.COMPLETE; }
                catch (IllegalStateException unavailable) { return false; }
            });
            int success=0;
            for (var future: pool.invokeAll(attempts)) if (future.get()) success++;
            assertEquals(1,success);
        }
        assertEquals(1,transfers);
        assertEquals(2,stock.stock);
        assertEquals(3,stock.bag);
    }
}
