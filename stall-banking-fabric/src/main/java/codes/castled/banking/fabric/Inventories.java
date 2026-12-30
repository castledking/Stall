package codes.castled.banking.fabric;

import codes.castled.banking.Checkout;
import codes.castled.banking.Checkout.*;
import codes.castled.stall.fabric.FabricItemCodec;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.store.ItemDecodeException;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import java.io.IOException;
import java.util.*;

/** One server-thread critical section. Each receipt belongs to the same save unit as its slots. */
final class Inventories implements Checkout.Inventory {
    private static final AttachmentType<Long> STOCK = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("stall_banking","reserved"), b -> b.persistent(Codec.LONG));
    private static final AttachmentType<Long> RECEIVED = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("stall_banking","received"), b -> b.persistent(Codec.LONG).copyOnDeath());
    static void register() {}

    private final FabricItemCodec codec;
    private final BarrelBlockEntity barrel;
    private final ServerPlayer buyer;
    Inventories(FabricItemCodec codec, BarrelBlockEntity barrel, ServerPlayer buyer) {
        this.codec = codec;
        this.barrel = barrel;
        this.buyer = buyer;
    }
    private static List<ItemStack> copy(Container inventory, int size) {
        var slots = new ArrayList<ItemStack>(size);
        for (int i=0; i<size; i++) slots.add(inventory.getItem(i).copy());
        return slots;
    }
    /** Plan all lines on a single copy. Overlapping offers compete for the same physical items. */
    List<Change> plan(Shop<ItemStack> shop, List<Line> lines) {
        var stock = copy(barrel,barrel.getContainerSize());
        var changes = new ArrayList<Change>();
        for (var line : lines) {
            var offer = shop.offer(line.offer()).orElseThrow();
            if (offer.rewards().isEmpty()) throw new IllegalArgumentException("Empty offer");
            for (var reward : offer.rewards().items()) {
                int need = Math.multiplyExact(reward.amount(),line.quantity());
                for (var item : stock) {
                    if (!ItemStack.isSameItemSameComponents(item,reward.item())) continue;
                    int take = Math.min(need,item.getCount());
                    item.shrink(take);
                    need -= take;
                    if (need == 0) break;
                }
                if (need != 0) throw new IllegalArgumentException("Not enough stock");
            }
        }
        for (int i=0; i<stock.size(); i++) {
            ItemStack original = barrel.getItem(i);
            int left = stock.get(i).getCount();
            if (left < original.getCount()) changes.add(new Change(i,codec.encode(original),original.getCount(),left));
        }
        return changes;
    }
    private ItemStack item(Change change) throws IOException {
        try { return codec.decode(change.item()); }
        catch (ItemDecodeException failure) { throw new IOException("Cannot restore purchased item",failure); }
    }
    private boolean available(Order order) {
        return buyer != null && buyer.getUUID().equals(order.buyer()) && !buyer.isRemoved()
                && buyer.isAlive() && !buyer.isSpectator();
    }
    private boolean matches(Order order) throws IOException {
        if (barrel == null || barrel.isRemoved()) return false;
        for (var change : order.goods()) {
            if (change.slot() >= barrel.getContainerSize()) return false;
            var had = barrel.getItem(change.slot());
            if (had.getCount() != change.before() || !ItemStack.isSameItemSameComponents(item(change),had)) return false;
        }
        return true;
    }
    private List<ItemStack> proposed(Order order) throws IOException {
        if (!available(order)) return null;
        var slots = copy(buyer.getInventory(),36);
        for (var change : order.goods()) {
            var item = item(change);
            int need = change.amount();
            int max = Math.min(item.getMaxStackSize(),buyer.getInventory().getMaxStackSize());
            for (int pass=0; pass<2 && need>0; pass++) {
                for (int i=0; i<36 && need>0; i++) {
                    var held = slots.get(i);
                    if (pass == 0 ? !ItemStack.isSameItemSameComponents(held,item) : !held.isEmpty()) continue;
                    int delta = Math.min(need,max-held.getCount());
                    if (delta <= 0) continue;
                    slots.set(i,item.copyWithCount(held.getCount()+delta));
                    need -= delta;
                }
            }
            if (need > 0) return null;
        }
        return slots;
    }
    public boolean ready(Order order) throws IOException { return matches(order) && proposed(order) != null; }
    public boolean reserve(Entry e) throws IOException {
        if (barrel == null || barrel.isRemoved()) return false;
        long cursor = barrel.getAttachedOrElse(STOCK,0L);
        if (cursor >= e.sequence()) return true;
        if (!matches(e.order())) return false;
        var old = copy(barrel,barrel.getContainerSize());
        try {
            for (var change : e.order().goods()) {
                var next = old.get(change.slot()).copyWithCount(change.after());
                barrel.setItem(change.slot(),next);
                if (!ItemStack.matches(barrel.getItem(change.slot()),next)) throw new IllegalStateException("Stock refused change");
            }
            barrel.setAttached(STOCK,e.sequence());
            barrel.setChanged();
            return true;
        } catch (RuntimeException failure) {
            for (var change : e.order().goods()) barrel.setItem(change.slot(),old.get(change.slot()));
            barrel.setAttached(STOCK,cursor);
            barrel.setChanged();
            throw failure;
        }
    }
    public boolean deliver(Entry e) throws IOException {
        if (!available(e.order())) return false;
        long cursor = buyer.getAttachedOrElse(RECEIVED,0L);
        if (cursor >= e.sequence()) return true;
        var next = proposed(e.order());
        if (next == null) return false;
        var inv = buyer.getInventory();
        var old = copy(inv,36);
        try {
            for (int i=0; i<36; i++) {
                if (ItemStack.matches(old.get(i),next.get(i))) continue;
                inv.setItem(i,next.get(i).copy());
                if (!ItemStack.matches(inv.getItem(i),next.get(i))) throw new IllegalStateException("Inventory refused change");
            }
            buyer.setAttached(RECEIVED,e.sequence());
            inv.setChanged();
            return true;
        } catch (RuntimeException failure) {
            for (int i=0;i<36;i++) inv.setItem(i,old.get(i));
            buyer.setAttached(RECEIVED,cursor);
            throw failure;
        }
    }
}
