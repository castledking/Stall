package codes.castled.stall.menu;

import codes.castled.stall.shop.Shop;

/** A renderer may decline a particular session. The caller then opens the standard inventory. */
@FunctionalInterface
public interface MenuRenderer<P,I> {
    boolean open(P player, Shop<I> shop, boolean owner);
}
