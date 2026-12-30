package codes.castled.banking.fabric;

import codes.castled.banking.BankConfig;
import codes.castled.banking.Banking;
import codes.castled.stall.fabric.CommandArguments;
import codes.castled.stall.fabric.StallFabric;
import codes.castled.stall.store.StoreLog;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

/** Stall-Banking for Fabric, on Allium's economy. */
public final class BankingMod implements ModInitializer
{
    private static final Logger LOG = LoggerFactory.getLogger("Stall-Banking");
    private static final int HEARTBEAT_TICKS = 100;

    /** What a player's command does. */
    @FunctionalInterface
    private interface Action
    {
        void run(Banking<ServerPlayer, ItemStack> banking, ServerPlayer player, CommandContext<CommandSourceStack> context);
    }

    private FabricHost host;
    private Banking<ServerPlayer, ItemStack> banking;

    @Override
    public void onInitialize()
    {
        Receipts.register();
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
        {
            if (banking != null) banking.stop();
        });
        ServerPlayConnectionEvents.JOIN.register((listener, sender, server) ->
        {
            if (banking != null) banking.collect(listener.player, false, true);
        });
        ServerTickEvents.END_SERVER_TICK.register(server ->
        {
            if (banking == null || server.getTickCount() % HEARTBEAT_TICKS != 0) return;
            banking.heartbeat();
            if (!banking.unsettled()) return;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) banking.collect(player, false, false);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
        {
            for (String name : List.of("cart", "checkout"))
            {
                dispatcher.register(Commands.literal(name).executes(command((bank, player, ctx) -> bank.openCart(player)))
                        .then(action("pay", (bank, player, ctx) -> bank.pay(player)))
                        .then(action("clear", (bank, player, ctx) -> bank.clearCart(player))));
            }
            Predicate<CommandSourceStack> admin = PermissionPredicates.require(
                    Identifier.fromNamespaceAndPath("stall", "admin"), PermissionLevel.GAMEMASTERS);
            for (var name : List.of("bank", "stallbank"))
            dispatcher.register(Commands.literal(name)
                    .then(Commands.literal("give").requires(admin)
                            .executes(command((bank, player, ctx) -> host.tell(player, bank.lang().chat("command.give-usage"))))
                            .then(Commands.argument("item", CommandArguments.word())
                                    .suggests(CommandArguments.names(server -> banking == null ? List.of() : banking.grants()))
                                    .executes(command((bank, player, ctx) -> bank.give(player,
                                            StringArgumentType.getString(ctx, "item"), 1)))
                                    .then(Commands.argument("count", CommandArguments.integer(1, 64))
                                            .executes(command((bank, player, ctx) -> bank.give(player,
                                                    StringArgumentType.getString(ctx, "item"), IntegerArgumentType.getInteger(ctx, "count")))))))
                    .executes(command((bank, player, ctx) -> StallFabric.market().tell(player, bank.lang().chat("command.help"))))
                    .then(action("card", (bank, player, ctx) -> bank.newCard(player)))
                    .then(action("revoke", (bank, player, ctx) -> bank.revokeCard(player)))
                    .then(action("history", (bank, player, ctx) -> bank.history(player)))
                    .then(action("reclaim", (bank, player, ctx) -> bank.collect(player, true, true)))
                    .then(action("reader", (bank, player, ctx) ->
                    {
                        if (player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                        {
                            bank.openSetup(player, FabricHost.locate(player.level(), hit.getBlockPos()));
                        }
                    }))
                    .then(Commands.literal("price").then(Commands.argument("offer", CommandArguments.integer(1, 6))
                            .then(Commands.argument("amount", CommandArguments.word()).executes(command((bank, player, ctx) ->
                                    bank.priceCommand(player, StallFabric.market().target(player).orElse(null),
                                            IntegerArgumentType.getInteger(ctx, "offer"), StringArgumentType.getString(ctx, "amount")))))))
                    .then(Commands.literal("reload").requires(admin).executes(this::reload)));
        });
    }

    private LiteralArgumentBuilder<CommandSourceStack> action(String name, Action action)
    {
        return Commands.literal(name).executes(command(action));
    }

    private com.mojang.brigadier.Command<CommandSourceStack> command(Action action)
    {
        return context ->
        {
            ServerPlayer player = context.getSource().getPlayerOrException();
            if (banking == null)
            {
                StallFabric.market().tell(player, "§eMoney payments aren't available right now.");
                return 0;
            }
            action.run(banking, player, context);
            return 1;
        };
    }

    private static Path folder() throws IOException
    {
        return Files.createDirectories(FabricLoader.getInstance().getConfigDir().resolve("stall-banking"));
    }

    private BankConfig readConfig(MinecraftServer server) throws IOException
    {
        BankConfig config = BankConfig.load(folder(), STORE_LOG);
        if (!server.usesAuthentication() && config.requireOnlineMode())
            throw new IllegalStateException("Offline server. Check money.require-online-mode in config.yml.");
        return config;
    }

    private void start(MinecraftServer server)
    {
        banking = null;
        try
        {
            BankConfig config = readConfig(server);
            if (!FabricLoader.getInstance().isModLoaded("allium")) throw new IllegalStateException("Allium isn't installed");
            var provider = new AlliumProvider(server);
            host = new FabricHost(server, StallFabric.market());
            host.configure(config);
            var opened = new Banking<>(host, provider, server.getWorldPath(LevelResource.ROOT).resolve("stall-banking"), config,
                    Banking.language(folder(), STORE_LOG), STORE_LOG);
            host.attach(opened);
            StallFabric.market().register(opened);
            banking = opened;
            banking.heartbeat();
            LOG.info("Stall-Banking is ready, using Allium's economy.");
        }
        catch (Exception | LinkageError failure)
        {
            LOG.warn("Stall-Banking is off, so stalls that sell for money stay locked: {}", failure.getMessage(), failure);
        }
    }

    private int reload(CommandContext<CommandSourceStack> context)
    {
        if (banking == null) return 0;
        try
        {
            BankConfig config = readConfig(context.getSource().getServer());
            var language = Banking.language(folder(), STORE_LOG);
            host.configure(config);
            banking.configure(config, language);
            context.getSource().sendSuccess(() -> StallFabric.market().itemText(banking.lang().text("command.reloaded")), true);
            return 1;
        }
        catch (IOException | RuntimeException failure)
        {
            LOG.warn("Could not reload Stall-Banking", failure);
            context.getSource().sendFailure(StallFabric.market().itemText(banking.lang().text("command.reload-failed")));
            return 0;
        }
    }

    private static final StoreLog STORE_LOG = new StoreLog()
    {
        @Override
        public void info(String message)
        {
            LOG.info(message);
        }

        @Override
        public void warn(String message, Throwable error)
        {
            LOG.warn(message, error);
        }
    };
}
