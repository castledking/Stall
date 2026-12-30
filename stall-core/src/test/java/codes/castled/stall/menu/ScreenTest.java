package codes.castled.stall.menu;

import codes.castled.stall.shop.*;
import codes.castled.stall.offer.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ScreenTest {
    @Test void projectionIgnoresWindowAndFov() {
        var button=Screen.tile("select",2);
        for (double scale : new double[]{.55,1,1.2}) {
            double pixel=.0085*scale;
            var point=Screen.intersect(.1,0,0,(98*pixel-.1)/2.35,39*pixel/2.35,1,2.35,pixel);
            assertEquals("select",Screen.hit(List.of(button),point).orElseThrow());
        }
        assertTrue(Screen.intersect(0,0,0,0,0,-1,2,.01).isEmpty());
        assertTrue(Screen.intersect(0,0,0,1,0,0,2,.01).isEmpty());
        assertTrue(Screen.intersect(0,0,0,0,0,Double.NaN,2,.01).isEmpty());
    }
    @Test void sixDisplaysAndBoundaries() {
        var shop=new Shop<Integer>(UUID.randomUUID(),UUID.randomUUID(),"owner",new ShopLocation("world",0,64,0),true);
        assertNull(Showcase.frame(shop,0,80));
        for (int i=0;i<6;i++) shop.addOffer(new Offer<>(UUID.randomUUID(),OfferSlots.empty(true),
                OfferSlots.rewards(List.of(new OfferItem<>(i,1)))));
        for (int i=0;i<7;i++) {
            assertEquals(i%6,Showcase.frame(shop,80*i,80).item());
            assertTrue(Showcase.frame(shop,80*i+76,80).small());
        }
        assertThrows(IllegalArgumentException.class,()->shop.appearance().rename("bad\nname"));
        assertThrows(IllegalArgumentException.class,()->shop.appearance().rename("a".repeat(33)));
        assertTrue(Management.controls(shop,false).stream().noneMatch(c->c.action().equals("glass")));
    }
    @Test void allRowsLeaveRoomForDetailsAndNavigation() {
        var rows = new ArrayList<Screen.Button>();
        for (int i = 0; i < 6; i++) {
            var offer = Screen.offer("offer-" + i, i);
            assertTrue(offer.y() + offer.height()/2 < 53);
            assertTrue(offer.y() - offer.height()/2 > -50);
            rows.add(offer);
        }
        for (var row : rows) {
            assertEquals(1, rows.stream().filter(r -> r.contains(new Screen.Point(0, row.y()))).count());
            assertEquals(row.id(), Screen.hit(rows, Optional.of(new Screen.Point(125, row.y()))).orElseThrow());
        }
        for (int i = 0; i < 9; i++) {
            var tile = Screen.tile("control", i);
            assertTrue(tile.y() - tile.height()/2 > -59);
            assertTrue(tile.y() + tile.height()/2 < 59);
        }
    }
}
