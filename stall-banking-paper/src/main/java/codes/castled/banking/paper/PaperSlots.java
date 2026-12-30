package codes.castled.banking.paper;

import codes.castled.banking.Slots;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Barrel;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.persistence.PersistentDataType;

/** The receipt lives in the same save as the inventory. A snapshot update must not overwrite live stock. */
final class PaperSlots implements Slots<ItemStack> {
    private final Inventory inventory;
    private final PersistentDataHolder holder;
    private final NamespacedKey key;

    PaperSlots(Player owner, NamespacedKey key) {
        this.inventory = owner.getInventory();
        this.holder = owner;
        this.key = key;
    }

    PaperSlots(Barrel barrel, NamespacedKey key) {
        this.inventory = barrel.getSnapshotInventory();
        this.holder = barrel;
        this.key = key;
    }

    @Override public boolean available() {
        return holder instanceof Player player ? player.isOnline() && !player.isDead()
                : ((Barrel) holder).getBlock().getType() == org.bukkit.Material.BARREL;
    }
    @Override public int size() { return holder instanceof Player ? 36 : inventory.getSize(); }
    @Override public ItemStack get(int slot) {
        var item = inventory.getItem(slot);
        return item == null ? null : item.clone();
    }
    @Override public void set(int slot, ItemStack item) {
        inventory.setItem(slot, item == null || item.getAmount() == 0 ? null : item.clone());
    }
    @Override public int slotLimit() { return inventory.getMaxStackSize(); }
    @Override public long receipt() {
        return holder.getPersistentDataContainer().getOrDefault(key, PersistentDataType.LONG, 0L);
    }
    @Override public void receipt(long sequence) {
        holder.getPersistentDataContainer().set(key, PersistentDataType.LONG, sequence);
    }
    @Override public void changed() {
        if (holder instanceof Barrel barrel && !barrel.update(false, false))
            throw new IllegalStateException("The stock barrel was replaced");
    }
}
