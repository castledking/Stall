package codes.castled.banking.fabric;

import codes.castled.banking.Checkout.Line;
import codes.castled.stall.shop.Shop;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemLore;
import java.util.*;

/** Every displayed product is a detached copy in a non-interactive slot. The server owns the quote. */
final class Cart extends AbstractContainerMenu {
    private final UUID id = UUID.randomUUID();
    private final Banking addon;
    private final ServerPlayer player;
    private final Shop<ItemStack> shop;
    private final int revision;
    private final SimpleContainer view = new SimpleContainer(54);
    private final long[] prices = new long[6];
    private final int[] amounts = new int[6];
    private boolean submitted;

    Cart(int containerId, Banking addon, ServerPlayer player, Shop<ItemStack> shop) {
        super(MenuType.GENERIC_9x6,containerId);
        this.addon=addon; this.player=player; this.shop=shop; this.revision=shop.revision();
        for (int i=0; i<54; i++) addSlot(new NonInteractiveResultSlot(view,i,8+18*(i%9),18+18*(i/9)));
        addStandardInventorySlots(player.getInventory(),8,139);
        int i=0;
        for (var offer : shop.offers().stream().limit(6).toList()) prices[i++] = addon.bank.price(offer.id());
        render();
    }
    private ItemStack label(Item icon, String title, int count) {
        var stack = new ItemStack(icon,count);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal(title));
        return stack;
    }
    private void render() {
        view.clearContent();
        long total=0;
        int i=0;
        for (var offer : shop.offers().stream().limit(6).toList()) {
            int row=i*9;
            int column=0;
            for (var reward : offer.rewards().items()) {
                var preview = reward.item().copyWithCount(Math.min(reward.amount(),reward.item().getMaxStackSize()));
                preview.set(DataComponents.LORE,new ItemLore(List.of(Component.literal("Per set ×"+reward.amount()))));
                view.setItem(row+column++,preview);
            }
            if (prices[i]>0 && column>0) {
                total=Math.addExact(total,Math.multiplyExact(prices[i],amounts[i]));
                view.setItem(row+3,label(Items.GOLD_NUGGET,addon.money(prices[i])+" / set",1));
                view.setItem(row+4,label(Items.REDSTONE,"− Remove a set",1));
                view.setItem(row+5,label(Items.PAPER,amounts[i]+" selected  •  "+addon.money(prices[i]*amounts[i]),Math.max(1,amounts[i])));
                view.setItem(row+6,label(Items.EMERALD,"+ Add a set",1));
            } else view.setItem(row+3,label(Items.COAL,"Unavailable",1));
            i++;
        }
        view.setItem(8,label(Items.BARRIER,"Cancel",1));
        view.setItem(35,label(Items.COMPASS,"Review, then tap the barrel with your card",1));
        view.setItem(44,label(Items.GOLD_INGOT,"Cart total  •  "+addon.money(total),1));
        var reader = label(addon.readerItem,addon.readerName+"  •  Pay "+addon.money(total),1);
        reader.set(DataComponents.LORE,new ItemLore(List.of(Component.literal("Hold your active card in your main hand."),
                Component.literal("Click to confirm the entire order."))));
        view.setItem(53,reader);
    }
    @Override public void clicked(int slot,int button,ContainerInput input,Player source) {
        if (input==ContainerInput.SWAP && button==Inventory.SLOT_OFFHAND) {
            var inv = player.inventoryMenu;
            player.connection.send(new ClientboundContainerSetSlotPacket(inv.containerId,inv.incrementStateId(),
                    InventoryMenu.SHIELD_SLOT,inv.getSlot(InventoryMenu.SHIELD_SLOT).getItem().copy()));
        }
        if (!stillValid(source) || player.containerMenu!=this || input!=ContainerInput.PICKUP || button!=0 || slot<0 || slot>=54) return;
        if (slot==8) { player.closeContainer(); return; }
        if (slot==53 || slot==35) {
            var lines=new ArrayList<Line>();
            for (int i=0;i<Math.min(6,shop.offers().size());i++) if (amounts[i]>0)
                lines.add(new Line(shop.offers().get(i).id(),amounts[i],prices[i]));
            if (lines.isEmpty()) return;
            submitted=true;
            player.closeContainer();
            if (slot==35) addon.review(player,shop,revision,id,lines);
            else addon.pay(player,shop,revision,id,lines);
            return;
        }
        int i=slot/9;
        if (prices[i]==0 || i>=shop.offers().size() || shop.offers().get(i).rewards().isEmpty()) return;
        if (slot%9==4 || slot%9==6) {
            amounts[i]=Math.clamp(amounts[i]+(slot%9==6?1:-1),0,64);
            render();
        }
    }
    @Override public boolean stillValid(Player source) {
        return !submitted && source==player && shop.revision()==revision && addon.canShop(player,shop);
    }
    @Override public ItemStack quickMoveStack(Player p,int slot) { return ItemStack.EMPTY; }
    @Override public boolean canDragTo(Slot slot) { return false; }
    @Override public boolean canTakeItemForPickAll(ItemStack stack,Slot slot) { return false; }
}
