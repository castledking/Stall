package codes.castled.banking.fabric;

import codes.castled.banking.BankConfig;
import codes.castled.banking.Banking;
import codes.castled.banking.Host;
import codes.castled.banking.Slots;
import codes.castled.stall.fabric.FabricItemCodec;
import codes.castled.stall.fabric.StallMarket;
import codes.castled.stall.menu.Panel;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import codes.castled.stall.store.ItemCodec;
import codes.castled.stall.trade.StackRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** The Fabric server for {@link Banking}. Server thread only. */
final class FabricHost implements Host<ServerPlayer, ItemStack>
{
    private static final String CARD = "stall_banking_card";

    private final MinecraftServer server;
    private final StallMarket market;
    private final FabricItemCodec codec;
    private Block reader;
    private Item card;
    private Banking<ServerPlayer, ItemStack> banking;

    FabricHost(MinecraftServer server, StallMarket market)
    {
        this.server = server;
        this.market = market;
        this.codec = new FabricItemCodec(server.registryAccess());
    }

    /** Resolves the configured reader block and card item, failing on ids this server doesn't have. */
    void configure(BankConfig config)
    {
        var blockType = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(config.readerBlock())).filter(block -> block != Blocks.AIR)
                .orElseThrow(() -> new IllegalArgumentException("card-reader.block: there is no block " + config.readerBlock()));
        var cardType = BuiltInRegistries.ITEM.getOptional(Identifier.parse(config.cardItem())).filter(item -> item != Items.AIR)
                .orElseThrow(() -> new IllegalArgumentException("card.item: there is no item " + config.cardItem()));
        if (config.upgradesEnabled()) for (var tier : config.upgrades().values())
        {
            var block = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(tier.block()));
            if (block.isEmpty() || block.get().asItem() == Items.AIR)
                throw new IllegalArgumentException("Unknown upgrade block " + tier.block());
        }
        reader = blockType;
        card = cardType;
    }

    void attach(Banking<ServerPlayer, ItemStack> banking)
    {
        this.banking = banking;
    }

    @Override
    public StackRules<ItemStack> rules()
    {
        return market.stackRules();
    }

    @Override
    public ItemCodec<ItemStack> codec()
    {
        return codec;
    }

    @Override
    public ItemStack icon(String id)
    {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)));
    }

    @Override
    public String describe(ItemStack item)
    {
        return item.getHoverName().getString().replaceAll("[§\\p{Cntrl}]", "");
    }

    // --- Players ------------------------------------------------------------------------------------

    @Override
    public UUID id(ServerPlayer player)
    {
        return player.getUUID();
    }

    @Override
    public String name(ServerPlayer player)
    {
        return player.getPlainTextName();
    }

    @Override
    public boolean present(ServerPlayer player)
    {
        return player.isAlive() && !player.isSpectator() && !player.isRemoved() && !player.hasDisconnected();
    }

    @Override
    public boolean allowed(ServerPlayer player, String action)
    {
        return (!action.equals("buy") || player.checkPermission(Identifier.fromNamespaceAndPath("stall", "use"), true))
                && player.checkPermission(Identifier.fromNamespaceAndPath("stall", "banking." + action), true);
    }

    @Override
    public boolean admin(ServerPlayer player)
    {
        return player.checkPermission(Identifier.fromNamespaceAndPath("stall", "admin"), PermissionLevel.GAMEMASTERS);
    }

    @Override
    public void tell(ServerPlayer player, String message)
    {
        market.tell(player, message);
    }

    @Override
    public void tell(UUID player, String message)
    {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) market.tell(online, message);
    }

    @Override
    public boolean freeHanded(ServerPlayer player)
    {
        return !(player.getMainHandItem().getItem() instanceof BlockItem) && !(player.getOffhandItem().getItem() instanceof BlockItem);
    }

    @Override
    public Slots<ItemStack> bag(ServerPlayer player)
    {
        return Receipts.of(player);
    }

    @Override
    public Set<UUID> cards(ServerPlayer player)
    {
        var cards = new HashSet<UUID>();
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++)
        {
            var data = inventory.getItem(slot).get(DataComponents.CUSTOM_DATA);
            if (data == null) continue;
            String id = data.copyTag().getStringOr(CARD, "");
            if (id.isEmpty()) continue;
            try
            {
                cards.add(UUID.fromString(id));
            }
            catch (IllegalArgumentException notOurs)
            {
                // Someone else's data under the same name is not a card.
            }
        }
        return cards;
    }

    @Override
    public void giveCard(ServerPlayer player, UUID id)
    {
        var stack = new ItemStack(card);
        stack.set(DataComponents.CUSTOM_NAME, market.itemText(banking.lang().text("card.name", "player", name(player))));
        List<Component> lore = new ArrayList<>();
        for (String line : banking.lang().lines("card.lore", "player", name(player))) lore.add(market.itemText(line));
        stack.set(DataComponents.LORE, new ItemLore(lore));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        var tag = new CompoundTag();
        tag.putString(CARD, id.toString());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        var bag = bag(player);
        for (int slot = 0; slot < bag.size(); slot++)
        {
            if (!bag.get(slot).isEmpty()) continue;
            bag.set(slot, stack);
            return;
        }
    }

    @Override
    public ShopLocation position(ServerPlayer player)
    {
        return locate(player.level(), player.blockPosition());
    }

    static ShopLocation locate(ServerLevel level, BlockPos pos)
    {
        return new ShopLocation(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    // --- Stalls -------------------------------------------------------------------------------------

    private Optional<ServerLevel> level(ShopLocation block)
    {
        for (ServerLevel level : server.getAllLevels())
        {
            if (level.dimension().identifier().toString().equals(block.world())) return Optional.of(level);
        }
        return Optional.empty();
    }

    @Override
    public Collection<Shop<ItemStack>> shops()
    {
        return market.shops();
    }

    @Override
    public boolean current(Shop<ItemStack> shop)
    {
        return market.isCurrent(shop);
    }

    @Override
    public List<Shop<ItemStack>> nearby(ShopLocation block, int range)
    {
        return market.nearby(block, range);
    }

    private Optional<BarrelBlockEntity> barrel(Shop<ItemStack> shop)
    {
        if (shop.largeStock()) return Optional.empty();
        return level(shop.location()).filter(level -> market.isActive(level, shop)).flatMap(level -> market.anchorEntity(level, shop))
                .filter(BarrelBlockEntity.class::isInstance).map(BarrelBlockEntity.class::cast).filter(barrel -> !barrel.isRemoved());
    }

    @Override
    public boolean supported(Shop<ItemStack> shop)
    {
        return barrel(shop).isPresent();
    }

    @Override
    public Optional<Slots<ItemStack>> stock(Shop<ItemStack> shop)
    {
        return barrel(shop).map(Receipts::of);
    }

    @Override
    public Object loaded(Shop<ItemStack> shop)
    {
        return barrel(shop).orElse(null);
    }

    @Override
    public int timesInStock(Shop<ItemStack> shop, Offer<ItemStack> offer)
    {
        return level(shop.location()).map(level -> market.timesInStock(level, shop, offer)).orElse(0);
    }

    @Override
    public boolean mayManage(ServerPlayer player, Shop<ItemStack> shop)
    {
        return market.mayManage(player, shop);
    }

    @Override
    public void edited(Shop<ItemStack> shop)
    {
        market.edited(shop);
    }

    @Override
    public void openOffers(ServerPlayer player, Shop<ItemStack> shop)
    {
        market.openOffers(player, shop);
    }

    @Override public Optional<String> blockId(ShopLocation at)
    {
        BlockPos pos = new BlockPos(at.x(), at.y(), at.z());
        return level(at).filter(world -> world.isLoaded(pos))
                .map(world -> BuiltInRegistries.BLOCK.getKey(world.getBlockState(pos).getBlock()).toString());
    }

    @Override public String upgradeTag(ItemStack stack)
    {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getStringOr("stall_reader_upgrade", "");
    }

    @Override public boolean holdsUpgrade(ServerPlayer player, BankConfig config)
    {
        if (!config.upgradesEnabled()) return false;
        for (var stack : List.of(player.getMainHandItem(), player.getOffhandItem()))
        {
            if (!(stack.getItem() instanceof BlockItem item)) continue;
            String id = BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString();
            if (config.upgrades().values().stream().anyMatch(t -> t.block().equals(id))) return true;
        }
        return false;
    }

    @Override public ItemStack upgradeItem(String name, BankConfig.Upgrade tier, boolean special)
    {
        var stack = new ItemStack(BuiltInRegistries.BLOCK.getOptional(Identifier.parse(tier.block())).orElseThrow().asItem());
        if (!special) return stack;
        String title = name.substring(0,1).toUpperCase(java.util.Locale.ROOT) + name.substring(1).replace('_', ' ');
        stack.set(DataComponents.CUSTOM_NAME, market.itemText(banking.lang().text("upgrade.name", "name", title)));
        stack.set(DataComponents.LORE, new ItemLore(banking.lang().lines("upgrade.lore", "radius",
                String.valueOf(tier.radius()), "max", String.valueOf(tier.maxStalls())).stream().map(market::itemText).toList()));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        var tag = new CompoundTag();
        tag.putString("stall_reader_upgrade", name);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    // --- Card readers -------------------------------------------------------------------------------

    @Override
    public Optional<Boolean> reader(ShopLocation block)
    {
        var pos = new BlockPos(block.x(), block.y(), block.z());
        return level(block).filter(level -> level.isLoaded(pos)).map(level -> level.getBlockState(pos).is(reader));
    }

    @Override
    public String readerName()
    {
        return reader.getName().getString();
    }

    // --- Screens ------------------------------------------------------------------------------------

    @Override
    public void show(ServerPlayer player, Panel<ItemStack> panel)
    {
        market.show(player, panel);
    }

    @Override
    public void close(ServerPlayer player)
    {
        player.closeContainer();
    }

    @Override
    public void ask(ServerPlayer player, List<String> lines, Consumer<String> answer)
    {
        market.ask(player, lines, answer);
    }
}
