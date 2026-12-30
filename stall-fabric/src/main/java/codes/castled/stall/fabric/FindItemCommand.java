package codes.castled.stall.fabric;

import codes.castled.stall.config.StallLang;
import codes.castled.stall.offer.Offer;
import codes.castled.stall.shop.ItemSearch;
import codes.castled.stall.shop.Shop;
import codes.castled.stall.shop.ShopLocation;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@code /finditem buy|sell <item>}, and the teleport behind the coordinates it prints. */
final class FindItemCommand
{
    private static final String NAME = "finditem";
    private static final ItemSearch<ItemStack> SEARCH = new ItemSearch<>(FindItemCommand::names);

    private FindItemCommand()
    {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, FabricShops shops)
    {
        if (!shops.config().findItem()) return;
        dispatcher.register(Commands.literal(NAME).requires(StallPermissions.FIND_COMMAND)
                .executes(context -> usage(context.getSource(), shops))
                .then(side(shops, "buy", true))
                .then(side(shops, "sell", false))
                // What clicking a shop's coordinates runs. A requirement here would make the client ask for
                // confirmation first, so the permission is checked when it runs.
                .then(Commands.argument("shop", CommandArguments.word())
                        .executes(context -> teleport(context.getSource(), shops,
                                StringArgumentType.getString(context, "shop")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> side(FabricShops shops, String name, boolean buying)
    {
        return Commands.literal(name)
                .executes(context -> usage(context.getSource(), shops))
                .then(Commands.argument("item", CommandArguments.greedyString())
                        .suggests(CommandArguments.names(server ->
                                SEARCH.ids(shops.registry().all(), shop -> offers(server, shops, shop), buying)))
                        .executes(context -> find(context.getSource(), shops, buying,
                                StringArgumentType.getString(context, "item"))));
    }

    private static int usage(CommandSourceStack source, FabricShops shops)
    {
        FabricText.sendFailure(source, shops.lang().chat("commands.finditem.usage"));
        return 0;
    }

    // Search results are player-facing chat, including when command feedback is disabled.
    private static void reply(CommandSourceStack source, Component message)
    {
        if (source.getPlayer() != null) source.getPlayer().sendSystemMessage(message);
        else source.sendSuccess(() -> message, false);
    }

    private static void reply(CommandSourceStack source, String message)
    {
        if (!message.isEmpty()) reply(source, FabricText.chat(message));
    }

    private static int find(CommandSourceStack source, FabricShops shops, boolean buying, String query)
    {
        StallLang lang = shops.lang();
        MinecraftServer server = source.getServer();
        String wanted = query.replaceAll("[§\\p{Cntrl}]", "").strip();
        var hits = SEARCH.find(shops.registry().all(), shop -> offers(server, shops, shop), buying, wanted,
                shop -> stock(server, shops, shop),
                FabricShops.locate(source.getLevel(), BlockPos.containing(source.getPosition())));
        if (hits.isEmpty())
        {
            reply(source, lang.chat(buying ? "commands.finditem.none-buy" : "commands.finditem.none-sell",
                    "item", wanted));
            return 0;
        }
        reply(source, lang.chat(buying ? "commands.finditem.buy-header" : "commands.finditem.sell-header",
                "item", wanted, "count", String.valueOf(hits.size())));
        boolean travel = source.getPlayer() != null && StallPermissions.has(source, StallPermissions.FIND_TELEPORT);
        int shown = Math.min(hits.size(), shops.config().findItemResults());
        for (var hit : hits.subList(0, shown))
        {
            Component line = line(source, shops, lang, hit, travel);
            reply(source, line);
        }
        if (shown < hits.size())
        {
            reply(source, lang.text("commands.finditem.more", "count", String.valueOf(hits.size() - shown)));
        }
        return hits.size();
    }

    private static Component line(CommandSourceStack source, FabricShops shops, StallLang lang,
            ItemSearch.Hit<ItemStack> hit, boolean travel)
    {
        Shop<ItemStack> shop = hit.shop();
        ShopLocation at = shop.location();
        boolean here = at.world().equals(source.getLevel().dimension().identifier().toString());
        Component location = FabricText.chat(lang.text(here ? "commands.finditem.location" : "commands.finditem.location-elsewhere",
                "x", String.valueOf(at.x()), "y", String.valueOf(at.y()), "z", String.valueOf(at.z()),
                "world", at.world().replaceFirst("^minecraft:", "")));
        if (travel)
        {
            location = Component.empty().append(location).withStyle(style -> style
                    .withClickEvent(new ClickEvent.RunCommand("/" + NAME + " " + shop.id()))
                    .withHoverEvent(new HoverEvent.ShowText(FabricText.chat(lang.text("commands.finditem.teleport-hint")))));
        }
        Offer<ItemStack> offer = hit.offer();
        Component pay = shops.extension(shop).flatMap(extension -> extension.price(offer))
                .<Component>map(FabricText::chat).orElseGet(() -> StallCommands.items(lang, offer.costs().items()));
        String text = lang.text("commands.finditem.entry", "shop", shop.title(), "owner", shop.ownerName(),
                "stock", hit.left() == ItemSearch.UNKNOWN ? "" : hit.left() == 0 ? lang.text("commands.finditem.sold-out")
                        : lang.text("commands.finditem.stock", "count", String.valueOf(hit.left())));
        return FabricText.fill(text, Map.of("get", StallCommands.items(lang, offer.rewards().items()), "pay", pay, "location", location));
    }

    /** What buyers can choose from right now. A shop that is paused, broken or can't take money has nothing. */
    private static List<Offer<ItemStack>> offers(MinecraftServer server, FabricShops shops, Shop<ItemStack> shop)
    {
        if (!shop.appearance().open()) return List.of();
        if (!shop.trades())
        {
            var extension = shops.extension(shop);
            if (extension.isEmpty() || extension.get().closed(shop).isPresent()) return List.of();
        }
        var level = loadedLevel(server, shop);
        return level.isPresent() && !shops.isActive(level.get(), shop) ? List.of() : shops.selling(shop);
    }

    private static java.util.function.ToIntFunction<Offer<ItemStack>> stock(MinecraftServer server, FabricShops shops, Shop<ItemStack> shop)
    {
        var level = loadedLevel(server, shop);
        if (level.isEmpty()) return offer -> ItemSearch.UNKNOWN;
        return offer -> shops.timesInStock(level.get(), shop, offer);
    }

    private static Optional<ServerLevel> level(MinecraftServer server, Shop<ItemStack> shop)
    {
        for (ServerLevel level : server.getAllLevels())
        {
            if (level.dimension().identifier().toString().equals(shop.location().world())) return Optional.of(level);
        }
        return Optional.empty();
    }

    private static Optional<ServerLevel> loadedLevel(MinecraftServer server, Shop<ItemStack> shop)
    {
        ShopLocation at = shop.location();
        return level(server, shop).filter(level -> level.isLoaded(new BlockPos(at.x(), at.y(), at.z())));
    }

    /** Everything an item can be found by: its id, what it is called, and its enchantments. */
    private static List<String> names(ItemStack stack)
    {
        List<String> names = new ArrayList<>();
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        names.add(id.getNamespace().equals("minecraft") ? id.getPath() : id.toString());
        names.add(id.getPath());
        names.add(stack.getHoverName().getString());
        EnchantmentHelper.getEnchantmentsForCrafting(stack).entrySet().forEach(entry ->
                entry.getKey().unwrapKey().map(key -> key.identifier().getPath()).ifPresent(name ->
                {
                    names.add(name);
                    names.add(name + " " + entry.getIntValue());
                }));
        return names;
    }

    private static int teleport(CommandSourceStack source, FabricShops shops, String id) throws CommandSyntaxException
    {
        StallLang lang = shops.lang();
        UUID wanted = uuid(id);
        if (wanted == null) return usage(source, shops);
        ServerPlayer player = source.getPlayerOrException();
        if (!StallPermissions.has(player, StallPermissions.FIND_TELEPORT))
        {
            FabricText.sendFailure(source, lang.chat("commands.no-permission"));
            return 0;
        }
        Shop<ItemStack> shop = shops.registry().all().stream().filter(s -> s.id().equals(wanted)).findFirst().orElse(null);
        ServerLevel level = shop == null ? null : level(source.getServer(), shop).orElse(null);
        if (level == null || offers(source.getServer(), shops, shop).isEmpty())
        {
            FabricText.sendFailure(source, lang.chat("commands.finditem.gone"));
            return 0;
        }
        BlockPos at = new BlockPos(shop.location().x(), shop.location().y(), shop.location().z());
        Vec3 spot = spot(level, player, at, shop.sign().orElse(null));
        if (!shops.isActive(level, shop))
        {
            FabricText.sendFailure(source, lang.chat("commands.finditem.gone"));
            return 0;
        }
        if (spot == null)
        {
            FabricText.sendFailure(source, lang.chat("commands.finditem.no-room"));
            return 0;
        }
        Vec3 look = Vec3.atCenterOf(at).subtract(spot.x, spot.y + player.getEyeHeight(), spot.z);
        if (!player.teleportTo(level, spot.x, spot.y, spot.z, Set.of(),
                (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z))), true)) return 0;
        FabricText.send(player, lang.chat("commands.finditem.teleported", "shop", shop.title(), "owner", shop.ownerName()));
        return 1;
    }

    private static UUID uuid(String text)
    {
        try
        {
            return UUID.fromString(text);
        }
        catch (IllegalArgumentException wrong)
        {
            return null;
        }
    }

    /** Somewhere near {@code shop} with room to stand on solid ground, on the side of its sign or its front if possible. */
    private static Vec3 spot(ServerLevel level, ServerPlayer player, BlockPos shop, ShopLocation sign)
    {
        BlockState state = level.getBlockState(shop);
        BlockPos front = sign != null ? new BlockPos(sign.x(), shop.getY(), sign.z())
                : state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
                        .or(() -> state.getOptionalValue(BlockStateProperties.FACING).filter(facing -> facing.getAxis().isHorizontal()))
                        .map(shop::relative).orElse(shop);
        Vec3 best = null;
        double nearest = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(shop.offset(-2, -2, -2), shop.offset(2, 1, 2)))
        {
            if (pos.getX() == shop.getX() && pos.getZ() == shop.getZ()) continue;
            Vec3 feet = Vec3.atBottomCenterOf(pos);
            double distance = pos.distSqr(front) + pos.distSqr(shop) * .5 + (pos.getY() == shop.getY() ? 0 : 1);
            if (distance >= nearest || !level.getWorldBorder().isWithinBounds(pos)
                    || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), net.minecraft.core.Direction.UP)
                    || level.getBlockState(pos.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    || !level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())
                    || !level.noCollision(player, player.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(feet)))
            {
                continue;
            }
            nearest = distance;
            best = feet;
        }
        return best;
    }
}
