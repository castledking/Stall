package codes.castled.stall.shop;

import codes.castled.stall.store.StoreLog;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each player's own choice of which Stall chat messages they see, saved in {@value #FILE_NAME}. Every
 * message is on until its player turns it off, and only players who turned something off are saved.
 *
 * <p>Safe to use from several threads at once: on Folia, players' commands and trades run in different
 * regions. Each change is written straight away; the file is small and changes are rare.
 */
public final class PlayerSettings
{
    public static final String FILE_NAME = "player-settings.json";
    static final int SCHEMA = 1;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** A chat message a player can turn off for themselves. */
    public enum Message
    {
        /** The confirmation after each of the player's own purchases. */
        PURCHASES("purchase-messages"),
        /** The note that someone bought from one of the player's shops. */
        SALES("sale-messages");

        private final String key;

        Message(String key)
        {
            this.key = key;
        }

        /** The name this setting is saved under. */
        public String key()
        {
            return key;
        }
    }

    private final Path file;
    private final StoreLog log;
    /** The messages each player turned off. Values are never changed in place, and never empty. */
    private final Map<UUID, Set<Message>> hidden = new ConcurrentHashMap<>();
    private final Object saveLock = new Object();
    /** Set when an unreadable file could not be moved aside, so saving would destroy it. */
    private volatile boolean readOnly;

    /** Settings saved in {@code file}, read from it now if it exists. */
    public PlayerSettings(Path file, StoreLog log)
    {
        this.file = file;
        this.log = log;
        load();
    }

    /** Settings that are never saved, for tests. */
    public static PlayerSettings inMemory()
    {
        return new PlayerSettings(null, null);
    }

    /** Whether {@code player} sees {@code message}. */
    public boolean shows(UUID player, Message message)
    {
        Set<Message> off = hidden.get(player);
        return off == null || !off.contains(message);
    }

    /** Turns {@code message} on or off for {@code player}, and returns whether they see it now. */
    public boolean toggle(UUID player, Message message)
    {
        boolean[] shown = new boolean[1];
        hidden.compute(player, (id, off) ->
        {
            EnumSet<Message> next = off == null ? EnumSet.noneOf(Message.class) : EnumSet.copyOf(off);
            shown[0] = !next.add(message);
            if (shown[0])
            {
                next.remove(message);
            }
            return next.isEmpty() ? null : Set.copyOf(next);
        });
        save();
        return shown[0];
    }

    /**
     * Turns every message off for {@code player} if they see any of them, or back on if they see none.
     * Returns whether they see them now.
     */
    public boolean toggleAll(UUID player)
    {
        boolean[] shown = new boolean[1];
        hidden.compute(player, (id, off) ->
        {
            shown[0] = off != null && off.size() == Message.values().length;
            return shown[0] ? null : Set.of(Message.values());
        });
        save();
        return shown[0];
    }

    private void load()
    {
        if (file == null || !Files.exists(file))
        {
            return;
        }
        JsonObject players;
        try
        {
            JsonObject root = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
            if (root == null || !root.has("players") || !root.get("players").isJsonObject())
            {
                throw new JsonParseException("no players object");
            }
            players = root.getAsJsonObject("players");
        }
        catch (IOException | JsonParseException | IllegalStateException | ClassCastException unreadable)
        {
            setAside(unreadable);
            return;
        }
        for (Map.Entry<String, JsonElement> member : players.entrySet())
        {
            UUID player;
            try
            {
                player = UUID.fromString(member.getKey());
            }
            catch (IllegalArgumentException notAPlayer)
            {
                continue;
            }
            if (!member.getValue().isJsonObject())
            {
                continue;
            }
            JsonObject values = member.getValue().getAsJsonObject();
            EnumSet<Message> off = EnumSet.noneOf(Message.class);
            for (Message message : Message.values())
            {
                JsonElement value = values.get(message.key());
                if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                        && !value.getAsBoolean())
                {
                    off.add(message);
                }
            }
            if (!off.isEmpty())
            {
                hidden.put(player, Set.copyOf(off));
            }
        }
    }

    /** Keeps an unreadable file for its owner to look at, so the next save does not overwrite it. */
    private void setAside(Exception problem)
    {
        Path aside = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
        try
        {
            Files.move(file, aside);
            warn(file.getFileName() + " could not be read (" + problem.getMessage() + "). It was moved to "
                    + aside.getFileName() + " and every player's messages are on again.", null);
        }
        catch (IOException failure)
        {
            readOnly = true;
            warn(file.getFileName() + " could not be read (" + problem.getMessage() + ") or moved aside, so "
                    + "players' message settings won't be saved until it is fixed or removed.", failure);
        }
    }

    private void save()
    {
        if (file == null || readOnly)
        {
            return;
        }
        // The snapshot is taken under the lock, so whichever save runs last writes every change so far.
        synchronized (saveLock)
        {
            JsonObject players = new JsonObject();
            Map<String, Set<Message>> sorted = new TreeMap<>();
            hidden.forEach((player, off) -> sorted.put(player.toString(), off));
            sorted.forEach((player, off) ->
            {
                JsonObject values = new JsonObject();
                for (Message message : Message.values())
                {
                    if (off.contains(message))
                    {
                        values.addProperty(message.key(), false);
                    }
                }
                players.add(player, values);
            });
            JsonObject root = new JsonObject();
            root.addProperty("schema", SCHEMA);
            root.add("players", players);
            try
            {
                Path parent = file.toAbsolutePath().getParent();
                if (parent != null)
                {
                    Files.createDirectories(parent);
                }
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temp, GSON.toJson(root) + System.lineSeparator(), StandardCharsets.UTF_8);
                try
                {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
                catch (AtomicMoveNotSupportedException notAtomic)
                {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            catch (IOException failure)
            {
                warn("Could not save " + file + ": " + failure.getMessage(), failure);
            }
        }
    }

    private void warn(String message, Throwable error)
    {
        if (log != null)
        {
            log.warn(message, error);
        }
    }
}
