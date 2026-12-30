package codes.castled.stall.fabric;

import codes.castled.stall.menu.MenuClick;
import codes.castled.stall.menu.Panel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A {@link Panel} as a chest: its entries from the top left, its buttons in the bottom row. */
final class PanelMenu extends DisplayMenu
{
    private final Panel<ItemStack> panel;
    private final Map<Integer, String> targets = new HashMap<>();

    PanelMenu(int containerId, ServerPlayer viewer, Panel<ItemStack> panel, FabricShops shops)
    {
        super(containerId, viewer, Panel.rows(panel.entries().size()), shops);
        this.panel = panel;
        render();
    }

    Panel<ItemStack> panel()
    {
        return panel;
    }

    @Override
    int wantedRows()
    {
        return Panel.rows(panel.entries().size());
    }

    @Override
    void render()
    {
        clearDisplay();
        targets.clear();
        int buttons = displaySize() - 9;
        int slot = 0;
        var entries = panel.entries();
        for (var entry : entries)
        {
            if (slot == Math.min(buttons, Panel.MAX_ENTRIES)) break;
            targets.put(slot, entry.id());
            display.setItem(slot++, entryItem(entry));
        }
        if (entries.isEmpty())
        {
            display.setItem(4, MenuItems.icon("glass_bottle", panel.empty(), List.of(), false));
        }
        for (var action : panel.actions())
        {
            targets.put(buttons + action.column(), action.id());
            display.setItem(buttons + action.column(), MenuItems.icon(action.icon(), action.title(), action.lore(), false));
        }
    }

    private static ItemStack entryItem(Panel.Entry<ItemStack> entry)
    {
        ItemStack stack = entry.item().copyWithCount(Math.clamp(entry.count(), 1, entry.item().getMaxStackSize()));
        stack.set(DataComponents.CUSTOM_NAME, FabricText.itemLine(entry.title()));
        List<Component> lore = new ArrayList<>(FabricText.itemLines(entry.lore()));
        stack.set(DataComponents.LORE, new ItemLore(lore));
        if (entry.marked()) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return stack;
    }

    @Override
    public void clicked(int slot, int button, ContainerInput input, Player player)
    {
        if (input == ContainerInput.SWAP && button == Inventory.SLOT_OFFHAND)
        {
            resyncOffhand();
            return;
        }
        MenuClick click = menuClick(input, button);
        String target = targets.get(slot);
        if (player != viewer || target == null || click == MenuClick.OTHER) return;
        boolean all = click == MenuClick.SHIFT_LEFT || click == MenuClick.SHIFT_RIGHT || click == MenuClick.DROP;
        shops.panelClick(this, target, all);
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player == viewer && viewer.isAlive() && !viewer.isRemoved() && panel.valid();
    }
}
