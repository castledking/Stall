package codes.castled.stall.fabric;

import codes.castled.stall.offer.*;
import codes.castled.stall.shop.Shop;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;

/** Disposable integration server only. Drive two connected test accounts and assert actual server state. */
public final class TestMarket implements ModInitializer {
    private static final BlockPos POS = new BlockPos(0,80,2);
    private Shop<ItemStack> shop;
    public void onInitialize() {
        if (!Boolean.getBoolean("stall.probe")) throw new IllegalStateException("Never install on a live server");
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }
    private void tick(MinecraftServer server) {
        Path step = Path.of("probe-step");
        if (!Files.exists(step)) return;
        try {
            String action = Files.readString(step).strip();
            Files.delete(step);
            var owner = Objects.requireNonNull(server.getPlayerList().getPlayerByName("OwnerProbe"));
            var buyer = Objects.requireNonNull(server.getPlayerList().getPlayerByName("BuyerProbe"));
            var market = (FabricShops) StallFabric.market();
            var world = owner.level();
            if (action.equals("create")) {
                world.setBlockAndUpdate(POS,Blocks.BARREL.defaultBlockState());
                market.create(owner,world,POS,FabricTokens.create(1));
            }
            shop = market.shopAt(world,POS).orElseThrow();
            var barrel = (Container)world.getBlockEntity(POS);
            switch (action) {
                case "create" -> {
                    shop.customize(shop.appearance().rename("Copper and Co"));
                    shop.addOffer(offer(Items.DIAMOND,2));
                    shop.addOffer(offer(Items.GOLD_INGOT,3));
                    market.edited(shop);
                    barrel.setItem(0,new ItemStack(Items.DIAMOND,20));
                    barrel.setItem(1,new ItemStack(Items.GOLD_INGOT,15));
                    owner.closeContainer();
                    market.openBuyerMenu(buyer,shop);
                    check(buyer.containerMenu == buyer.inventoryMenu, "projected buyer");
                    check(owner.containerMenu == owner.inventoryMenu, "projected owner");
                    setBalance(buyer,"100.00"); setBalance(owner,"0.00");
                }
                case "select" -> {
                    buyer.getInventory().setItem(0,new ItemStack(Items.EMERALD));
                    buyer.setXRot((float)(30 - Math.toDegrees(Math.atan(20 * .0046))));
                    check(StallFabric.useScreen(buyer),"buyer screen session");
                    check(count(buyer,Items.DIAMOND)==0 && count(buyer,Items.EMERALD)==1,
                            "first click must not purchase");
                }
                case "close" -> {
                    check(StallFabric.useScreen(buyer),"confirm projected purchase");
                    check(count(buyer,Items.DIAMOND)==2 && count(buyer,Items.EMERALD)==0,
                            "second click exchanges the offer");
                    check(barrel.getItem(0).getCount()==18 && count(barrel,Items.EMERALD)==1,"barter stock");
                    // Reset the fixture before testing the independent banking shop.
                    buyer.getInventory().clearContent();
                    buyer.setXRot(30);
                    barrel.clearContent();
                    barrel.setItem(0,new ItemStack(Items.DIAMOND,20));
                    barrel.setItem(1,new ItemStack(Items.GOLD_INGOT,15));
                    var forward = owner.getLookAngle();
                    double yaw = Math.toRadians(owner.getYRot());
                    var right = new net.minecraft.world.phys.Vec3(-Math.cos(yaw),0,-Math.sin(yaw));
                    var ray = forward.add(right.scale(-98*.0046)).add(right.cross(forward).scale(39*.0046)).normalize();
                    owner.setYRot((float) Math.toDegrees(Math.atan2(-ray.x,ray.z)));
                    owner.setXRot((float) -Math.toDegrees(Math.asin(ray.y)));
                    owner.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                            ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN,0));
                    check(!shop.appearance().open(),"owner screen swap-key action");
                    market.manage(owner,shop,"status");
                    owner.setYRot((float)Math.toDegrees(yaw));
                    owner.setXRot((float)-Math.toDegrees(Math.asin(forward.y)));
                    owner.closeContainer(); buyer.closeContainer();
                }
                // Switch to INVENTORY and reload Stall after the projected barter check.
                case "bank" -> {
                    market.manage(owner,shop,"bank-type");
                    check(shop.appearance().type().equals("bank"),"bank type");
                    world.setBlockAndUpdate(POS.east(),Blocks.OBSERVER.defaultBlockState());
                    market.extension(shop).orElseThrow().placed(owner,FabricShops.locate(world,POS.east()));
                }
                case "link" -> {
                    // Panel opens are deferred to the end of a tick.
                    check(owner.containerMenu instanceof PanelMenu,"reader setup panel");
                    ((PanelMenu) owner.containerMenu).panel().click("link-all",false);
                    check(market.extension(shop).orElseThrow().owns(FabricShops.locate(world,POS.east())),"linked observer");
                    owner.closeContainer();
                }
                case "cart" -> {
                    check(shop.appearance().type().equals("bank"),"bank type");
                    check(market.config().buyCooldownTicks()==0, "fixture requires zero buy cooldown");
                    market.inventory(buyer,shop,false);
                    var cart=buyer.containerMenu;
                    check(cart instanceof BuyerMenu,"regular buyer menu");
                    for (var input:ContainerInput.values()) if (input!=ContainerInput.PICKUP)
                        cart.clicked(0,0,input,buyer);
                    check(count(buyer,Items.DIAMOND)==0 && cart.getCarried().isEmpty(),"no preview extraction");
                    for (int slot : new int[]{8,8,17}) cart.clicked(slot,0,ContainerInput.PICKUP,buyer);
                    buyer.closeContainer();
                    var bank = market.extension(shop).orElseThrow();
                    check(bank.useBlock(buyer,FabricShops.locate(world,POS.east()),false),"open linked reader");
                }
                case "summary" -> {
                    check(buyer.containerMenu instanceof PanelMenu,"cart panel");
                }
                case "invalid-card", "full", "sold-out", "changed-price", "insufficient" -> {
                    var cart=buyer.containerMenu;
                    var inv=buyer.getInventory();
                    var old=new ArrayList<ItemStack>();
                    for(int i=0;i<36;i++) old.add(inv.getItem(i).copy());
                    var stock=barrel.getItem(0).copy();
                    if (action.equals("invalid-card")) inv.setItem(0,new ItemStack(Items.PAPER));
                    if (action.equals("full")) for(int i=1;i<36;i++) inv.setItem(i,new ItemStack(Items.STONE,64));
                    if (action.equals("sold-out")) { barrel.setItem(0,ItemStack.EMPTY); barrel.setItem(1,ItemStack.EMPTY); }
                    if (action.equals("insufficient")) setBalance(buyer,"0.00");
                    var before=balance(buyer);
                    check(cart instanceof PanelMenu, "cart panel");
                    ((PanelMenu) cart).panel().click("pay",false);
                    check(count(buyer,Items.DIAMOND)==0 && count(buyer,Items.GOLD_INGOT)==0,"unearned goods");
                    check(balance(buyer).compareTo(before)==0 && balance(owner).signum()==0,"incorrect payment");
                    check(barrel.getItem(1).getCount()==(action.equals("sold-out")?0:15),"stock changed on refusal");
                    if (action.equals("sold-out")) barrel.setItem(1,new ItemStack(Items.GOLD_INGOT,15));
                    if (!action.equals("sold-out")) check(barrel.getItem(0).getCount()==20,"first stock changed on refusal");
                    for(int i=0;i<36;i++) inv.setItem(i,old.get(i));
                    if (action.equals("insufficient")) setBalance(buyer,"100.00");
                    barrel.setItem(0,stock);
                    ((PanelMenu) cart).panel().click("clear",false);
                    buyer.closeContainer();
                }
                case "reader" -> {
                    buyer.closeContainer();
                    var bank = market.extension(shop).orElseThrow();
                    var reader = FabricShops.locate(world,POS.east());
                    check(count(buyer,Items.DIAMOND)==0,"no delivery until reader tap");
                    check(bank.useBlock(buyer,reader,true),"reader accepts sneak checkout");
                    var paid = balance(buyer);
                    check(paid.compareTo(new BigDecimal("91.25")) == 0,"quick checkout amount");
                    bank.useBlock(buyer,reader,true);
                    check(paid.compareTo(balance(buyer))==0,"reader cannot pay twice");
                }
                case "pay" -> {
                    var cart=buyer.containerMenu;
                    for (int i=0;i<2;i++) cart.clicked(26,0,ContainerInput.PICKUP,buyer);
                }
                case "verified" -> {
                    check(count(buyer,Items.DIAMOND)==4 && count(buyer,Items.GOLD_INGOT)==3,"one delivery");
                    check(barrel.getItem(0).getCount()==16 && barrel.getItem(1).getCount()==12,"stock");
                    check(balance(buyer).compareTo(new BigDecimal("91.25"))==0,"one debit");
                    check(balance(owner).compareTo(new BigDecimal("8.75"))==0,"one credit");
                    check(shop.title().equals("Copper and Co"),"title persisted");
                }
                default -> throw new IllegalArgumentException(action);
            }
            Files.writeString(Path.of("probe-ok"),action);
        } catch (Throwable failure) {
            failure.printStackTrace();
            try { Files.writeString(Path.of("probe-failed"),failure.toString()); } catch (Exception ignored) {}
        }
    }
    private static Offer<ItemStack> offer(net.minecraft.world.item.Item item,int amount) {
        return new Offer<>(UUID.randomUUID(),OfferSlots.costs(List.of(new OfferItem<>(new ItemStack(Items.EMERALD),1))),
                OfferSlots.rewards(List.of(new OfferItem<>(new ItemStack(item),amount))));
    }
    private static int count(Container container,net.minecraft.world.item.Item item) {
        int n=0;
        for(int i=0; i<container.getContainerSize(); i++)
            if(container.getItem(i).is(item)) n+=container.getItem(i).getCount();
        return n;
    }
    private static int count(ServerPlayer p,net.minecraft.world.item.Item item) {
        int count=0;
        for(int i=0;i<36;i++) if(p.getInventory().getItem(i).is(item)) count+=p.getInventory().getItem(i).getCount();
        return count;
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static Class<?> api() throws Exception { return Class.forName("codes.castled.allium.portable.AlliumEconomyApi"); }
    private static BigDecimal balance(ServerPlayer p) throws Exception {
        return (BigDecimal) api().getMethod("getBalance",Path.class,UUID.class).invoke(null,Path.of("world"),p.getUUID());
    }
    private static void setBalance(ServerPlayer p,String target) throws Exception {
        var delta = new BigDecimal(target).subtract(balance(p));
        if (delta.signum()==0) return;
        boolean ok = (Boolean) api().getMethod(delta.signum()>0?"deposit":"withdraw",Path.class,UUID.class,String.class,BigDecimal.class)
                .invoke(null,Path.of("world"),p.getUUID(),p.getPlainTextName(),delta.abs());
        check(ok,"funding");
    }
}
