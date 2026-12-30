package codes.castled.stall.fabric;

import codes.castled.stall.menu.Screen;
import codes.castled.stall.menu.Screen.Button;
import codes.castled.stall.offer.OfferItem;
import codes.castled.stall.shop.Shop;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import java.util.*;
import java.util.stream.Collectors;

final class ShopScreen {
    private final double distance;
    private static final int NAVY = 0xf4142030, TEAL = 0xff206765, TILE = 0xfa22384b, HOT = 0xff395d71;
    private final FabricShops shops;
    private final ServerPlayer player;
    private final Shop<ItemStack> shop;
    private final boolean owner;
    private final Vec3 eye, forward, right, up;
    private final double unit;
    private final PacketSurface surface;
    private final List<Button> buttons = new ArrayList<>();
    private final int start;
    private int revision, lastDraw, nextClick;
    private UUID confirm;
    private int confirmUntil;
    private String hover = "";
    private String footer;
    private boolean released;

    ShopScreen(FabricShops shops, ServerPlayer player, Shop<ItemStack> shop, boolean owner) {
        this.shops = shops;
        this.player = player;
        this.shop = shop;
        this.owner = owner;
        this.eye = player.getEyePosition();
        this.forward = player.getLookAngle().normalize();
        double yaw = Math.toRadians(player.getYRot());
        this.right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        this.up = right.cross(forward).normalize();
        var loc = shop.location();
        distance = Math.clamp(eye.distanceTo(new Vec3(loc.x()+.5,loc.y()+.5,loc.z()+.5))*.55,.62,1.55);
        this.unit = .00355 * distance * shops.presentation.size();
        var rotation = new Quaternionf().rotationYXZ((float)(Math.PI - yaw),
                (float)-Math.toRadians(player.getXRot()), 0);
        surface = new PacketSurface(player, rotation);
        start = now();
        nextClick = start+4;
    }
    private int now() { return player.level().getServer().getTickCount(); }
    boolean valid() {
        return player.containerMenu == player.inventoryMenu && eye.distanceToSqr(player.getEyePosition()) < 1.5
                && (owner ? shops.mayManage(player, shop) : shops.mayBuy(player, shop)
                && shop.appearance().type().equals("trade"));
    }
    boolean expired() {
        if (!player.isShiftKeyDown()) released = true;
        return now()-start > 1200 || (released && player.isShiftKeyDown());
    }
    void close() { surface.close(); }
    private Vec3 at(double x,double y,double depth) {
        return eye.add(forward.scale(distance-depth*unit)).add(right.scale(x*unit)).add(up.scale(y*unit));
    }
    private String target() {
        Vec3 offset = player.getEyePosition().subtract(eye), look = player.getLookAngle();
        return Screen.hit(buttons, Screen.intersect(offset.dot(right),offset.dot(up),offset.dot(forward),
                look.dot(right),look.dot(up),look.dot(forward),distance,unit)).orElse("");
    }
    private void label(String id, double x, double y, String text, double size) {
        surface.text(id,at(x,y-size*4.5,2), FabricText.chat(text), 0, unit*40*size,unit*40*size);
    }
    private void panel(String id, double x,double y,double width,double height,int color,double z) {
        surface.text(id,at(x,y-height/2,z),net.minecraft.network.chat.Component.literal("    "),color,
                unit*40*width/17,unit*40*height/10);
    }
    private boolean button(Button b) {
        boolean selected = b.id().equals(hover);
        buttons.add(b);
        panel("panel"+b.id(),b.x(),b.y(),b.width(),b.height(),selected?HOT:TILE,1);
        return selected;
    }
    void update(boolean force) {
        String next = target();
        int tick = now();
        if (!force && next.equals(hover) && revision == shop.revision() && tick-lastDraw < 10) return;
        if (revision != shop.revision() || tick >= confirmUntil) confirm = null;
        lastDraw = tick;
        revision = shop.revision();
        hover = next;
        buttons.clear();
        panel("frame",0,0,308,188,NAVY,0);
        panel("band",0,76,304,30,TEAL,1);
        label("title",0,81,"&f&l"+shop.title(),1.03);
        label("owner",0,69,(owner?"&bMANAGE  &f•  ":"&bSHOP  &f•  ")+shop.ownerName(),.79);
        footer = "&bAim + F &7• &fUse";
        if (owner) ownerTiles(); else offers();
        button(new Button("inventory",-107,-78,80,18));
        button(new Button("close",107,-78,80,18));
        label("fallback",-107,-78,"&fInventory",.9);
        label("help",0,-78,footer,.79);
        label("dismiss",107,-78,"&fClose",.9);
        surface.finish();
    }
    private void ownerTiles() {
        int i=0;
        for (var c: shops.controls(player,shop)) {
            if (i==9) break;
            var b = Screen.tile(c.action(), i++);
            boolean hot = button(b);
            var icon = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(c.icon())));
            if (c.action().equals("glass")) {
                var frame = codes.castled.stall.menu.Showcase.frame(shop,now(),shops.presentation.cycle());
                if (frame != null) icon = frame.item().copyWithCount(1);
            }
            surface.item("icon"+c.action(),at(b.x(),b.y()+7,4),icon,unit*(hot?19:15));
            label("action"+c.action(),b.x(),b.y()-9,(hot?"&b":"&f")+c.title(),.78);
            if (hot) label("hint",0,-62,"&b"+c.hint(),.76);
        }
    }
    private static String describe(List<OfferItem<ItemStack>> items, int budget) {
        // Preserve every quantity, even when the first product has a long custom name.
        int width = (budget - 3 * (items.size() - 1)) / items.size();
        return items.stream().map(i -> fit(i.amount()+"× "+i.item().getHoverName().getString().replaceAll("[§&\\p{Cntrl}]",""),width))
                .collect(Collectors.joining(" + "));
    }
    private static String fit(String s, int limit) {
        return s.codePointCount(0,s.length()) > limit ? s.substring(0,s.offsetByCodePoints(0,limit-1))+"…" : s;
    }
    private void offers() {
        var stock = shops.stock(player.level(),shop).map(FabricShops::stockSlots).orElse(null);
        var offers = shop.completeOffers().stream().limit(6).toList();
        if (offers.isEmpty()) label("empty",0,0,"&7No offers yet",1.15);
        if (!offers.isEmpty()) {
            label("products",-81,56,"&bYOU GET",.67);
            label("payment",25,56,"&6YOU PAY",.67);
            label("available",86,56,"&bSTOCK",.67);
        }
        int row=0;
        for (var offer: offers) {
            String key = offer.id().toString();
            var rowButton = Screen.offer(key,row++);
            double y = rowButton.y();
            boolean hot = button(rowButton);
            int n = stock == null ? 0 : shops.planner().timesInStock(offer,stock);
            String status = stock == null ? "Unavailable" :
                    shops.planner().status(offer,FabricShops.buyerSlots(player),stock).label();
            var rewards = offer.rewards().items();
            var costs = offer.costs().items();
            surface.item("reward"+key,at(-135,y,4),rewards.getFirst().item(),unit*(hot?16:13));
            surface.item("cost"+key,at(-24,y,4),costs.getFirst().item(),unit*13);
            label("get"+key,-81,y,"&f"+describe(rewards,19),.77);
            label("pay"+key,25,y,"&6"+describe(costs,17),.76);
            label("stock"+key,86,y,(n>0?"&b":"&c")+n+" left",.7);
            label("buy"+key,125,y,offer.id().equals(confirm)?"&aConfirm":"&fBuy",.74);
            if (hot) {
                label("rewardDetail",0,-54,"&bGet  &f"+describe(rewards,62),.69);
                label("costDetail",0,-63,"&6Pay  &f"+describe(costs,62),.69);
                footer = offer.id().equals(confirm) ? "&aPress F to confirm" : "&f"+status;
            }
        }
    }
    /** Return true only if this session should stay open. */
    boolean click() {
        if (now() < nextClick) return true;
        nextClick = now()+5;
        String id = target();
        if (revision != shop.revision()) { update(true); return true; }
        if (id.isEmpty()) return true;
        if (id.equals("close")) return false;
        if (id.equals("inventory")) {
            shops.inventory(player,shop,owner);
            return false;
        }
        if (owner) {
            shops.manage(player,shop,id);
            if (!List.of("status","glass","speed").contains(id)) return false;
        } else {
            UUID offer = UUID.fromString(id);
            if (offer.equals(confirm) && now() < confirmUntil) {
                confirm = null;
                shops.buy(player,shop,revision,offer);
            } else {
                confirm = offer;
                confirmUntil = now()+80;
            }
        }
        update(true);
        return true;
    }
}
