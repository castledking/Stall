package codes.castled.banking;

import codes.castled.stall.store.StoreLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BankConfigTest
{
    @TempDir
    private Path folder;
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
    void asksForAnObserverReaderWithFiveStallsByDefault() throws IOException
    {
        BankConfig config = BankConfig.load(folder, log);
        assertEquals(BankConfig.defaults(), config);
        assertTrue(config.readerRequired());
        assertEquals("minecraft:observer", config.readerBlock());
        assertEquals(5, config.maxStalls());
        assertEquals("minecraft:paper", config.cardItem());
        assertTrue(Files.exists(folder.resolve("config.yml")));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void keepsCustomIdsAndLimitsNumbers() throws IOException
    {
        Files.writeString(folder.resolve("config.yml"), """
                config-version: 1
                card-reader:
                  required: false
                  block: "Nexo:card_reader"
                  radius: 5000
                card:
                  item: "craftengine:shops:bank_card"
                """);
        BankConfig config = BankConfig.load(folder, log);
        assertFalse(config.readerRequired());
        assertEquals("nexo:card_reader", config.readerBlock());
        assertEquals("craftengine:shops:bank_card", config.cardItem());
        assertEquals(64, config.radius());
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("card-reader.radius"));
    }

    @Test
    void carriesOverTheFirstVersionsSettings() throws IOException
    {
        Files.writeString(folder.resolve("banking.properties"), """
                currency=€
                max-total-cents=2500000
                reader-name=Card reader
                reader-item=tripwire_hook
                require-online-mode=false
                """);
        BankConfig config = BankConfig.load(folder, log);
        assertEquals("€", config.currency());
        assertEquals(2500000, config.maxPayment());
        assertFalse(config.requireOnlineMode());
        assertTrue(config.readerRequired());
        assertTrue(Files.notExists(folder.resolve("banking.properties")));
        assertEquals(config, BankConfig.load(folder, log));
    }

    @Test
    void customUpgradeNamesSurviveSchemaUpdates() throws IOException
    {
        var original = BankConfig.load(folder, log);
        assertEquals(new BankConfig.Upgrade("heavy_weighted_pressure_plate", 32, 10), original.upgrades().get("iron"));
        assertEquals(new BankConfig.Upgrade("light_weighted_pressure_plate", 64, 20), original.upgrades().get("gold"));
        assertTrue(original.specialItems());
        Files.writeString(folder.resolve("config.yml"), """
                card-reader:
                  block: lectern
                  upgrades:
                    special-items: false
                    deluxe:
                      block: gold_block
                      radius: 48
                      max-stalls: 13
                """);
        var loaded = BankConfig.load(folder, log);
        assertEquals("minecraft:lectern", loaded.readerBlock());
        assertFalse(loaded.specialItems());
        assertEquals(java.util.Map.of("deluxe", new BankConfig.Upgrade("gold_block", 48, 13)), loaded.upgrades());
        assertEquals(loaded, BankConfig.load(folder, log));
    }

    @Test
    void updatesOlderPromptsAndPreservesTranslations() throws IOException
    {
        Path file = folder.resolve("lang.yml");
        Files.writeString(file, """
                config-version: 1
                reader:
                  label-owner: "&7Click to choose its stalls"
                  label-empty: "Meine Zahlungen"
                command:
                  help:
                    - "Historie /stallbank history"
                """);
        var lang = Banking.language(folder, log);
        assertEquals("§7Click for sales and settings", lang.text("reader.label-owner"));
        assertEquals("Meine Zahlungen", lang.text("reader.label-empty"));
        assertTrue(Files.readString(file).contains("Historie /bank history"));
        Banking.language(folder, log);
        assertEquals(1, Files.readAllLines(file).stream().filter(line -> line.contains("/bank reader")).count());
    }

    @Test
    void everyMessageHasADefault()
    {
        var lang = Banking.language(folder, log);
        assertEquals("§aAdded to your cart! §7Use §e/cart §7to finish checkout.", lang.chat("cart.added"));
        for (String key : List.of("reader.label", "cart-menu.pay", "price.set", "pay.done", "card.name", "problem.no-reader"))
        {
            assertFalse(lang.text(key).equals(key), key);
        }
    }
}
