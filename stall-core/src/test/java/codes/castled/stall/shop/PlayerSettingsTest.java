package codes.castled.stall.shop;

import codes.castled.stall.shop.PlayerSettings.Message;
import codes.castled.stall.store.StoreLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerSettingsTest
{
    @TempDir
    Path folder;

    private final List<String> warnings = new ArrayList<>();
    private final StoreLog log = new StoreLog()
    {
        @Override
        public void info(String message)
        {
        }

        @Override
        public void warn(String message, Throwable error)
        {
            warnings.add(message);
        }
    };

    @Test
    void everyMessageIsOnUntilItsPlayerTurnsItOff()
    {
        PlayerSettings settings = PlayerSettings.inMemory();
        UUID player = UUID.randomUUID();
        for (Message message : Message.values())
        {
            assertTrue(settings.shows(player, message));
        }
    }

    @Test
    void togglingOneMessageLeavesTheOtherAlone()
    {
        PlayerSettings settings = PlayerSettings.inMemory();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        assertFalse(settings.toggle(player, Message.PURCHASES));
        assertFalse(settings.shows(player, Message.PURCHASES));
        assertTrue(settings.shows(player, Message.SALES));
        assertTrue(settings.shows(other, Message.PURCHASES));

        assertTrue(settings.toggle(player, Message.PURCHASES));
        assertTrue(settings.shows(player, Message.PURCHASES));
    }

    @Test
    void toggleAllTurnsEverythingOffWhileAnyMessageIsStillOn()
    {
        PlayerSettings settings = PlayerSettings.inMemory();
        UUID player = UUID.randomUUID();

        settings.toggle(player, Message.SALES);
        assertFalse(settings.toggleAll(player), "one message still on, so everything goes off");
        assertFalse(settings.shows(player, Message.PURCHASES));
        assertFalse(settings.shows(player, Message.SALES));

        assertTrue(settings.toggleAll(player), "everything off, so everything comes back on");
        assertTrue(settings.shows(player, Message.PURCHASES));
        assertTrue(settings.shows(player, Message.SALES));
    }

    @Test
    void choicesSurviveARestart()
    {
        Path file = folder.resolve(PlayerSettings.FILE_NAME);
        UUID quiet = UUID.randomUUID();
        UUID salesOnly = UUID.randomUUID();
        UUID changedBack = UUID.randomUUID();
        PlayerSettings settings = new PlayerSettings(file, log);
        settings.toggleAll(quiet);
        settings.toggle(salesOnly, Message.PURCHASES);
        settings.toggle(changedBack, Message.SALES);
        settings.toggle(changedBack, Message.SALES);

        PlayerSettings reloaded = new PlayerSettings(file, log);
        assertFalse(reloaded.shows(quiet, Message.PURCHASES));
        assertFalse(reloaded.shows(quiet, Message.SALES));
        assertFalse(reloaded.shows(salesOnly, Message.PURCHASES));
        assertTrue(reloaded.shows(salesOnly, Message.SALES));
        assertTrue(reloaded.shows(changedBack, Message.SALES));
        assertFalse(readFile(file).contains(changedBack.toString()), "players with nothing turned off aren't saved");
        assertTrue(warnings.isEmpty(), warnings::toString);
    }

    @Test
    void anUnreadableFileIsMovedAsideInsteadOfOverwritten() throws IOException
    {
        Path file = folder.resolve(PlayerSettings.FILE_NAME);
        Files.writeString(file, "{ not json", StandardCharsets.UTF_8);

        PlayerSettings settings = new PlayerSettings(file, log);
        UUID player = UUID.randomUUID();
        assertTrue(settings.shows(player, Message.PURCHASES));
        assertEquals(1, warnings.size());
        try (Stream<Path> files = Files.list(folder))
        {
            Path aside = files.filter(path -> path.getFileName().toString().startsWith(PlayerSettings.FILE_NAME + ".broken-"))
                    .findFirst().orElseThrow();
            assertEquals("{ not json", readFile(aside));
        }

        settings.toggle(player, Message.SALES);
        assertFalse(new PlayerSettings(file, log).shows(player, Message.SALES));
    }

    @Test
    void unknownPlayersAndSettingsAreIgnored() throws IOException
    {
        Path file = folder.resolve(PlayerSettings.FILE_NAME);
        UUID player = UUID.randomUUID();
        Files.writeString(file, """
                {
                  "schema": 1,
                  "players": {
                    "not-a-uuid": { "purchase-messages": false },
                    "%s": { "purchase-messages": false, "sale-messages": "no", "future-setting": false }
                  }
                }
                """.formatted(player), StandardCharsets.UTF_8);

        PlayerSettings settings = new PlayerSettings(file, log);
        assertFalse(settings.shows(player, Message.PURCHASES));
        assertTrue(settings.shows(player, Message.SALES));
        assertTrue(warnings.isEmpty(), warnings::toString);
    }

    private static String readFile(Path file)
    {
        try
        {
            return Files.readString(file, StandardCharsets.UTF_8);
        }
        catch (IOException failure)
        {
            throw new AssertionError(failure);
        }
    }
}
