package codes.castled.banking.fabric;

import codes.castled.banking.Slots;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** A barrel's and a player's slots, with their receipts kept as attachments that are saved along with them. */
final class Receipts
{
    private static final AttachmentType<Long> STOCK = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("stall_banking", "reserved"), builder -> builder.persistent(Codec.LONG));
    private static final AttachmentType<Long> RECEIVED = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("stall_banking", "received"), builder -> builder.persistent(Codec.LONG).copyOnDeath());

    /** A player's storage slots, without armor and offhand. */
    private static final int BAG_SIZE = 36;

    private Receipts()
    {
    }

    /** Attachments have to exist before any world loads. */
    static void register()
    {
    }

    static Slots<ItemStack> of(BarrelBlockEntity barrel)
    {
        return new Slots<>()
        {
            @Override
            public boolean available()
            {
                return !barrel.isRemoved();
            }

            @Override
            public int size()
            {
                return barrel.getContainerSize();
            }

            @Override
            public ItemStack get(int slot)
            {
                return barrel.getItem(slot).copy();
            }

            @Override
            public void set(int slot, ItemStack item)
            {
                barrel.setItem(slot, item.copy());
            }

            @Override
            public int slotLimit()
            {
                return barrel.getMaxStackSize();
            }

            @Override
            public long receipt()
            {
                return barrel.getAttachedOrElse(STOCK, 0L);
            }

            @Override
            public void receipt(long sequence)
            {
                barrel.setAttached(STOCK, sequence);
            }

            @Override
            public void changed()
            {
                barrel.setChanged();
            }
        };
    }

    static Slots<ItemStack> of(ServerPlayer player)
    {
        var inventory = player.getInventory();
        return new Slots<>()
        {
            @Override
            public boolean available()
            {
                return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.hasDisconnected();
            }

            @Override
            public int size()
            {
                return BAG_SIZE;
            }

            @Override
            public ItemStack get(int slot)
            {
                return inventory.getItem(slot).copy();
            }

            @Override
            public void set(int slot, ItemStack item)
            {
                inventory.setItem(slot, item.copy());
            }

            @Override
            public int slotLimit()
            {
                return inventory.getMaxStackSize();
            }

            @Override
            public long receipt()
            {
                return player.getAttachedOrElse(RECEIVED, 0L);
            }

            @Override
            public void receipt(long sequence)
            {
                player.setAttached(RECEIVED, sequence);
            }

            @Override
            public void changed()
            {
                inventory.setChanged();
            }
        };
    }
}
