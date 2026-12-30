package codes.castled.banking.fabric;

import codes.castled.banking.Checkout;
import codes.castled.stall.fabric.*;
import codes.castled.stall.menu.Management.Control;
import codes.castled.stall.menu.MarketExtension;
import codes.castled.stall.shop.Shop;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;

public final class Banking implements ModInitializer, MarketExtension<ServerPlayer,ItemStack> {
    private static final Logger LOG = LoggerFactory.getLogger("Stall-Banking");
    private static final String CARD = "stall_banking_card";
    private final Map<UUID,BarrelBlockEntity> recovered = new HashMap<>();
    private final Set<UUID> blocked = new HashSet<>();
    private record Review(UUID id, UUID shop, int revision, List<Checkout.Line> lines, int expires) {}
    private final Map<UUID,Review> waiting = new HashMap<>();
    private MinecraftServer server;
    private AlliumProvider provider;
    StallMarket market;
    Checkout bank;
    FabricItemCodec codec;
    String currency, readerName;
    Item readerItem;
    private long maximum;
    private boolean operational;
    private boolean nativeActive;

    @Override public void onInitialize() {
        Inventories.register();
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { operational = false; recovered.clear(); blocked.clear(); waiting.clear(); });
        ServerPlayConnectionEvents.DISCONNECT.register((listener,s) -> waiting.remove(listener.player.getUUID()));
        ServerPlayConnectionEvents.JOIN.register((listener,sender,s) -> {
            if (operational) collect(listener.player,false,true);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((world,chunk) -> {
            if (operational) recovered.values().removeIf(b -> b.getLevel() == world
                    && chunk.getPos().equals(new net.minecraft.world.level.ChunkPos(b.getBlockPos().getX() >> 4, b.getBlockPos().getZ() >> 4)));
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (!operational || s.getTickCount()%100 != 0) return;
            recovered.values().removeIf(BarrelBlockEntity::isRemoved);
            waiting.values().removeIf(review -> s.getTickCount()-review.expires() >= 0);
            nativeActive = provider.active();
            if (nativeActive && (!blocked.isEmpty() || !bank.unresolved().isEmpty())) recover();
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            var root = Commands.literal("stallbank");
            for (String cmd : List.of("card","revoke","history","reclaim","type","cart")) {
                root.then(Commands.literal(cmd).executes(ctx -> command(ctx,cmd)));
            }
            root.then(Commands.literal("price")
                    .then(Commands.argument("offer",CommandArguments.integer(1,6))
                    .then(Commands.argument("cents",CommandArguments.integer(1,Integer.MAX_VALUE))
                    .executes(ctx -> command(ctx,"price")))));
            dispatcher.register(root);
        });
    }
    private void start(MinecraftServer s) {
        server = s;
        market = StallFabric.market();
        try {
            Path dir = Files.createDirectories(FabricLoader.getInstance().getConfigDir().resolve("stall-banking"));
            Path file = dir.resolve("banking.properties");
            if (Files.notExists(file)) Files.writeString(file, """
                    currency=$
                    max-total-cents=100000000
                    reader-name=Card reader
                    reader-item=tripwire_hook
                    require-online-mode=true
                    """);
            Properties props = new Properties();
            try (var reader = Files.newBufferedReader(file)) { props.load(reader); }
            if (!s.usesAuthentication() && !"false".equals(props.getProperty("require-online-mode","true")))
                throw new IllegalStateException("Authenticated accounts required");
            if (!FabricLoader.getInstance().isModLoaded("allium")) throw new IllegalStateException("Allium is absent");
            currency = props.getProperty("currency","$");
            maximum = Long.parseLong(props.getProperty("max-total-cents","100000000"));
            readerName = props.getProperty("reader-name","Card reader");
            readerItem = BuiltInRegistries.ITEM.getValue(Identifier.parse(props.getProperty("reader-item","tripwire_hook")));
            if (readerItem == null || readerItem == Items.AIR) throw new IllegalArgumentException("Invalid reader item");
            provider = new AlliumProvider(s);
            codec = new FabricItemCodec(s.registryAccess());
            bank = new Checkout(s.getWorldPath(LevelResource.ROOT).resolve("stall-banking"),provider,maximum);
            market.register(this);
            operational = nativeActive = true;
            recover();
            LOG.info("Stall-Banking ready with Allium native transfers");
        } catch (Exception | LinkageError error) {
            operational = false;
            LOG.warn("Banking disabled. Existing banking shops stay locked.",error);
        }
    }
    private void recover() {
        for (var shop : market.shops()) {
            if (!shop.appearance().type().equals(type())) continue;
            recovered.remove(shop.id());
            locked(shop);
        }
        for (var buyer : server.getPlayerList().getPlayers()) collect(buyer,false,false);
    }
    private void collect(ServerPlayer player, boolean notify, boolean remind) {
        try {
            if (!bank.recoverBuyer(player.getUUID(),new Inventories(codec,null,player))) {
                if (remind) message(player,"Pending purchase. Make space and use /stallbank reclaim. The shop may need to load.");
            } else if (notify) message(player,"All settled purchases collected.");
        } catch (IOException | RuntimeException failure) {
            LOG.error("Cannot confirm delivery for {}",player.getUUID(),failure);
            message(player,"Purchase pending. Use /stallbank reclaim later.");
        }
    }
    static boolean allowed(ServerPlayer p, String action) {
        return p.checkPermission(Identifier.fromNamespaceAndPath("stall","banking."+action),true);
    }
    static void message(ServerPlayer p, String text) { p.sendSystemMessage(Component.literal(text)); }
    String money(long amount) { return currency + BigDecimal.valueOf(amount,2).toPlainString(); }
    @Override public String type() { return "bank"; }
    @Override public boolean available(ServerPlayer p) {
        return operational && nativeActive && bank.healthy() && p.isAlive() && !p.isSpectator() && !p.isRemoved();
    }
    private BarrelBlockEntity barrel(Level level, Shop<ItemStack> shop) {
        if (shop.largeStock() || !market.isActive(level,shop)) return null;
        return market.anchorEntity(level,shop).filter(BarrelBlockEntity.class::isInstance)
                .map(BarrelBlockEntity.class::cast).orElse(null);
    }
    @Override public boolean locked(Shop<ItemStack> shop) {
        if (!operational || !nativeActive || !bank.healthy()) return true;
        BarrelBlockEntity stock = null;
        for (var level : server.getAllLevels()) {
            if (level.dimension().identifier().toString().equals(shop.location().world())) stock = barrel(level,shop);
        }
        if (stock == null || stock.isRemoved()) return true;
        if (recovered.get(shop.id()) == stock && !bank.pending(shop.id())) return false;
        try {
            if (bank.recoverShop(shop.id(),new Inventories(codec,stock,null))) {
                recovered.put(shop.id(),stock);
                blocked.remove(shop.id());
                return false;
            }
        } catch (IOException | RuntimeException error) {
            if (!blocked.contains(shop.id())) LOG.error("Payment recovery pending for {}",shop.id(),error);
        }
        if (blocked.add(shop.id())) LOG.warn("Locked shop {} until stock and payment receipts agree",shop.id());
        return true;
    }
    @Override public List<Control> controls(ServerPlayer p, Shop<ItemStack> shop) {
        if (!allowed(p,"manage") || !shop.isOwner(p.getUUID()) || barrel(p.level(),shop) == null) return List.of();
        boolean bankShop = shop.appearance().type().equals(type());
        if (!bankShop && !shop.appearance().type().equals("trade")) return List.of();
        var selector = new Control(32,"bank-type","gold_ingot",bankShop?"Banking":"Item trading",
                bankShop?"Switch to item trading":"Switch to currency prices");
        if (!bankShop) return List.of(selector);
        return List.of(selector,new Control(34,"bank-prices","paper","Set prices","/stallbank price <offer> <cents>"));
    }
    @Override public void manage(ServerPlayer p, Shop<ItemStack> shop, String action) {
        if (!available(p) || !market.mayManage(p,shop)
                || controls(p,shop).stream().noneMatch(c -> c.action().equals(action))) return;
        p.closeContainer();
        if (action.equals("bank-type")) {
            boolean toBank = !shop.appearance().type().equals(type());
            shop.customize(shop.appearance().kind(toBank?type():"trade"));
            market.edited(shop);
            message(p,toBank ? "Banking enabled. Set each reward price with /stallbank price <offer> <cents>."
                    : "Item trading enabled. Existing barter costs apply again.");
        } else {
            int i = 0;
            for (var offer : shop.offers()) {
                long price = bank.price(offer.id());
                message(p,"#"+(++i)+"  "+(price==0?"Unpriced":money(price)));
            }
            message(p,"Aim at the barrel and use /stallbank price <offer> <cents>.");
        }
    }
    boolean canShop(ServerPlayer p, Shop<ItemStack> shop) {
        return available(p) && allowed(p,"buy") && type().equals(shop.appearance().type()) && market.mayBuy(p,shop);
    }
    @Override public Optional<Indicator<ItemStack>> indicator(Shop<ItemStack> shop) {
        return operational ? Optional.of(new Indicator<>(new ItemStack(readerItem),readerName)) : Optional.empty();
    }
    void review(ServerPlayer p, Shop<ItemStack> shop, int revision, UUID id, List<Checkout.Line> lines) {
        if (!canShop(p,shop) || revision!=shop.revision()) return;
        waiting.put(p.getUUID(),new Review(id,shop.id(),revision,List.copyOf(lines),server.getTickCount()+600));
        message(p,"Hold your card and tap this barrel within 30 seconds to pay "
                + money(lines.stream().mapToLong(Checkout.Line::cost).sum())+".");
    }
    @Override public boolean useReader(ServerPlayer p, Shop<ItemStack> shop) {
        var review = waiting.get(p.getUUID());
        if (review==null || !review.shop().equals(shop.id()) || card(p.getMainHandItem())==null) return false;
        waiting.remove(p.getUUID());
        if (server.getTickCount()-review.expires()>=0) { message(p,"Review the cart again before paying."); return true; }
        pay(p,shop,review.revision(),review.id(),review.lines());
        return true;
    }
    @Override public void browse(ServerPlayer p, Shop<ItemStack> shop) {
        waiting.remove(p.getUUID());
        if (!canShop(p,shop)) { message(p,"This checkout is unavailable."); return; }
        p.openMenu(new SimpleMenuProvider((id,inv,player) -> new Cart(id,this,p,shop),
                Component.literal(shop.title()+" • Checkout")));
    }
    private static UUID card(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !stack.is(Items.PAPER)) return null;
        try { return UUID.fromString(data.copyTag().getStringOr(CARD,"")); }
        catch (IllegalArgumentException invalid) { return null; }
    }
    private void issue(ServerPlayer p) throws IOException {
        if (!allowed(p,"card")) { message(p,"Card permission required."); return; }
        var inventory = p.getInventory();
        int slot=0;
        while (slot<36 && !inventory.getItem(slot).isEmpty()) slot++;
        if (slot == 36) { message(p,"Free an inventory slot before issuing a card."); return; }
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("◆  Stall credit card  •  "+p.getPlainTextName()));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
        var tag = new CompoundTag();
        tag.putString(CARD,bank.issue(p.getUUID()).toString());
        stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
        inventory.setItem(slot,stack);
        message(p,"All older cards revoked. Hold this card when you use the reader.");
    }
    void pay(ServerPlayer p, Shop<ItemStack> shop, int revision, UUID id, List<Checkout.Line> lines) {
        if (!canShop(p,shop) || shop.revision()!=revision || shop.isOwner(p.getUUID())) {
            message(p,"The shop changed or you cannot buy here."); return;
        }
        var held = card(p.getMainHandItem());
        if (!bank.authorized(p.getUUID(),held)) {
            message(p,"Hold your active card. Use /stallbank card to replace it."); return;
        }
        var stock = barrel(p.level(),shop);
        if (stock == null) { message(p,"This barrel is unavailable."); return; }
        var inventories = new Inventories(codec,stock,p);
        try {
            var order = new Checkout.Order(id,shop.id(),shop.owner(),p.getUUID(),lines,inventories.plan(shop,lines));
            var phase = bank.pay(order,held,inventories);
            message(p,switch (phase) {
                case COMPLETE -> "Paid "+money(order.total())+". Receipt "+id;
                case CANCELLED -> "Transfer declined. Check your balance.";
                default -> "Purchase pending. Use /stallbank reclaim.";
            });
        } catch (IllegalStateException | IllegalArgumentException | NoSuchElementException | ArithmeticException failure) {
            message(p,"Check stock, free space, prices and transaction history before retrying.");
        } catch (IOException error) {
            LOG.error("Checkout {} needs reconciliation",id,error);
            message(p,"Payment status pending. Check /stallbank history. Receipt "+id);
        }
    }
    private int command(CommandContext<CommandSourceStack> ctx,String cmd) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        if (!available(p)) { message(p,"Stall-Banking is unavailable."); return 0; }
        try {
            switch (cmd) {
                case "card" -> issue(p);
                case "revoke" -> { bank.revoke(p.getUUID()); message(p,"Your cards are revoked."); }
                case "reclaim" -> collect(p,true,true);
                case "history" -> {
                    var history = bank.history(p.getUUID());
                    for (var e : history.subList(Math.max(0,history.size()-10),history.size())) {
                        var order = e.order();
                        message(p,order.id()+"  "+(order.buyer().equals(p.getUUID())?"−":"+")+money(order.total())+"  "+e.phase());
                    }
                    if (history.isEmpty()) message(p,"No transactions yet.");
                }
                default -> {
                    var shop = market.target(p).orElse(null);
                    if (shop == null) { message(p,"Aim at a Stall barrel."); return 0; }
                    if (cmd.equals("cart")) { browse(p,shop); return 1; }
                    if (controls(p,shop).isEmpty() || !market.mayManage(p,shop)) {
                        message(p,"Use your own standard Stall barrel with banking permission."); return 0;
                    }
                    if (cmd.equals("type")) { manage(p,shop,"bank-type"); return 1; }
                    int index = IntegerArgumentType.getInteger(ctx,"offer")-1;
                    int price = IntegerArgumentType.getInteger(ctx,"cents");
                    if (!shop.appearance().type().equals(type()) || index>=shop.offers().size()
                            || shop.offers().get(index).rewards().isEmpty() || price>maximum) {
                        message(p,"Choose a banking reward and a price up to "+money(maximum)+"."); return 0;
                    }
                    bank.price(shop.offers().get(index).id(),price);
                    message(p,"Offer "+(index+1)+" now costs "+money(price)+".");
                }
            }
            return 1;
        } catch (IOException error) {
            LOG.error("Banking configuration could not be stored",error);
            message(p,"Cannot save banking data. Contact an administrator.");
            return 0;
        }
    }
}
