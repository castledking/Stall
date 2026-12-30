package codes.castled.stall.fabric;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** 26.4 builds separate parse and suggestion trees and requires Minecraft's serializable wrappers. */
public final class CommandArguments
{
    private static final String ARGUMENTS = "net.minecraft.commands.arguments.";
    private static final String SUGGESTIONS = "net.minecraft.commands.suggestions.";
    static final boolean SPLIT_TREES = hasSplitTrees();

    private CommandArguments() {}

    private static boolean hasSplitTrees()
    {
        try
        {
            Class.forName(ARGUMENTS + "SerializableArgument");
            return true;
        }
        catch (ClassNotFoundException legacy)
        {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    public static ArgumentType<String> word()
    {
        if (!SPLIT_TREES) return StringArgumentType.word();
        try
        {
            return (ArgumentType<String>) Class.forName(ARGUMENTS + "StringArgument").getMethod("word").invoke(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException("Could not register player name argument", e);
        }
    }

    @SuppressWarnings("unchecked")
    static ArgumentType<String> greedyString() {
        if (!SPLIT_TREES) return StringArgumentType.greedyString();
        try {
            return (ArgumentType<String>) Class.forName(ARGUMENTS + "StringArgument").getMethod("greedyString").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not register name argument", e);
        }
    }

    @SuppressWarnings("unchecked")
    public static ArgumentType<Integer> integer(int min, int max)
    {
        if (!SPLIT_TREES) return IntegerArgumentType.integer(min, max);
        try
        {
            return (ArgumentType<Integer>) Class.forName(ARGUMENTS + "IntegerArgument")
                    .getMethod("integer", int.class, int.class).invoke(null, min, max);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException("Could not register bounded amount argument", e);
        }
    }

    @SuppressWarnings("unchecked")
    public static SuggestionProvider<CommandSourceStack> names(Function<MinecraftServer, Iterable<String>> names)
    {
        if (!SPLIT_TREES) return (context, builder) -> suggest(names.apply(context.getSource().getServer()), builder);
        try
        {
            Class<?> type = Class.forName(SUGGESTIONS + "ServerOnlyCustomSuggestion");
            Object provider = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
            {
                if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
                return switch (method.getName())
                {
                    case "generate" -> suggest(names.apply((MinecraftServer) args[0]), (SuggestionsBuilder) args[2]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "Stall name suggestions";
                    default -> throw new UnsupportedOperationException(method.toString());
                };
            });
            return (SuggestionProvider<CommandSourceStack>) Class.forName(SUGGESTIONS + "SuggestionProviders")
                    .getMethod("serverOnly", type).invoke(null, provider);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException("Could not register player name suggestions", e);
        }
    }

    private static CompletableFuture<Suggestions> suggest(Iterable<String> names, SuggestionsBuilder builder)
    {
        String prefix = builder.getRemainingLowerCase();
        for (String name : names)
        {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith(prefix) || lower.contains("_" + prefix)) builder.suggest(name);
        }
        return builder.buildFuture();
    }
}
