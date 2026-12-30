package codes.castled.stall.fabric;

import codes.castled.stall.shop.Shop;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** A menu about one shop. It is redrawn whenever that shop changes and closes when the shop is gone. */
abstract class StallMenu extends DisplayMenu
{
    protected final Shop<ItemStack> shop;
    private int revision;

    /**
     * @param carried what the player held on the cursor in the menu this one replaces, if any
     */
    StallMenu(int containerId, ServerPlayer viewer, Shop<ItemStack> shop, int rows, ItemStack carried, FabricShops shops)
    {
        super(containerId, viewer, rows, shops);
        this.shop = shop;
        // Set before the menu opens, so the client gets it with the menu's first contents.
        setCarried(carried);
    }

    Shop<ItemStack> shop()
    {
        return shop;
    }

    /** The shop revision this menu was last drawn from. */
    int revision()
    {
        return revision;
    }

    /** Starts a redraw: remembers the revision being drawn and empties the display. */
    protected void beginRender()
    {
        revision = shop.revision();
        clearDisplay();
    }

    @Override
    public boolean stillValid(Player player)
    {
        return shops.stillValid(this, player);
    }

    @Override
    public void removed(Player player)
    {
        super.removed(player);
        shops.closed(this);
    }
}
