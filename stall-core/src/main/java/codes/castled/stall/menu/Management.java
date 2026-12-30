package codes.castled.stall.menu;

import codes.castled.stall.shop.Shop;
import java.util.ArrayList;
import java.util.List;

/** One owner action model shared by chest and projected screens. */
public final class Management {
    private Management() {}
    public record Control(int slot, String action, String icon, String title, String hint) {}
    public static List<Control> controls(Shop<?> shop, boolean customize) {
        var a = shop.appearance();
        var list = new ArrayList<Control>();
        list.add(new Control(4,"status",a.open()?"lime_dye":"gray_dye",a.open()?"Open for business":"Sales paused","Click to " + (a.open()?"pause":"resume")+" sales"));
        list.add(new Control(12,"stock","barrel","Manage stock","See stock for every offer"));
        list.add(new Control(16,"preview","spyglass","Buyer preview","Check the shop and showcase"));
        var rename = new Control(14,"rename","name_tag","Rename shop","Use /stall rename <name>");
        list.add(customize ? new Control(28,"glass","glass","Glass case",a.glass()?"Visible • click to hide":"Hidden • click to show") : rename);
        // Fifth, so it is the middle tile of a projected screen: what its owner aims at as it opens.
        list.add(new Control(10,"offers","writable_book","Edit offers",shop.offers().size()+" / 6 slots in use"));
        if (customize) {
            list.add(rename);
            list.add(new Control(30,"speed","clock","Cycle speed",a.period()==0?"Server default":a.period()/20+" seconds"));
        }
        return list;
    }
}
