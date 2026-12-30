package codes.castled.banking;

import codes.castled.stall.config.ConfigFile;
import codes.castled.stall.store.StoreLog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.LinkedHashMap;
import java.util.Collections;
import codes.castled.stall.config.Yaml;
import codes.castled.stall.config.YamlException;

/**
 * Stall-Banking's {@code config.yml}.
 *
 * @param readerRequired whether a stall needs a linked card reader before anyone can pay
 * @param readerBlock the reader's block id: vanilla ({@code minecraft:observer}) or a custom block's
 * @param radius blocks between a reader and its stalls
 * @param maxStalls stalls per reader
 * @param quickPay whether a sneak-click on a reader pays at once
 * @param label whether readers have floating text
 * @param cardRequired whether buyers must carry their card
 * @param cardItem the card's item id, vanilla or custom
 * @param maxPayment the most one payment can be, in cents
 */
public record BankConfig(boolean readerRequired, String readerBlock, int radius, int maxStalls, boolean quickPay,
        boolean label, boolean cardRequired, String cardItem, String currency, long maxPayment, boolean requireOnlineMode,
        boolean upgradesEnabled, boolean specialItems, Map<String, Upgrade> upgrades)
{
    public record Upgrade(String block, int radius, int maxStalls)
    {
        public Upgrade
        {
            if (block == null || block.isBlank() || radius < 1 || radius > 64 || maxStalls < 1 || maxStalls > 45)
                throw new IllegalArgumentException("Invalid reader upgrade block, radius or stall limit");
            block = id(block, "");
        }
    }

    private static final String PREFIX = "card-reader.upgrades.";

    public BankConfig(boolean readerRequired, String readerBlock, int radius, int maxStalls, boolean quickPay,
            boolean label, boolean cardRequired, String cardItem, String currency, long maxPayment, boolean requireOnlineMode)
    {
        this(readerRequired, readerBlock, radius, maxStalls, quickPay, label, cardRequired, cardItem, currency,
                maxPayment, requireOnlineMode, true, true, defaults().upgrades());
    }

    public static final String FILE_NAME = "config.yml";
    private static final String TEMPLATE = bundled("stall-banking-config.yml");

    public BankConfig
    {
        readerBlock = id(readerBlock, "observer");
        cardItem = id(cardItem, "paper");
        upgrades = Collections.unmodifiableMap(new LinkedHashMap<>(upgrades));
    }

    public static BankConfig defaults()
    {
        return read(ConfigFile.defaults(TEMPLATE), null);
    }

    /** Loads {@code config.yml} from {@code folder}, carrying over the first version's {@code banking.properties}. */
    public static BankConfig load(Path folder, StoreLog log) throws IOException
    {
        Path file = folder.resolve(FILE_NAME);
        Path old = folder.resolve("banking.properties");
        if (Files.notExists(file) && Files.exists(old))
        {
            try
            {
                Files.writeString(file, imported(old));
                Files.move(old, folder.resolve("banking.properties.old"));
                log.info("Moved the settings in banking.properties to " + FILE_NAME + ".");
            }
            catch (IOException | IllegalArgumentException failure)
            {
                log.warn("Could not read " + old + "; its settings were not carried over.", failure);
            }
        }
        return read(ConfigFile.load(file, templateFor(file), List.of(), log), log);
    }

    // ConfigFile rebuilds unknown sections from its template. Use the configured tier names as
    // the schema so a reload keeps custom tiers and does not resurrect removed defaults.
    private static String templateFor(Path file) throws IOException
    {
        if (!Files.exists(file)) return TEMPLATE;
        try
        {
            Object reader = Yaml.parse(Files.readString(file)).get("card-reader");
            if (!(reader instanceof Map<?, ?> map) || !(map.get("upgrades") instanceof Map<?, ?> tiers)) return TEMPLATE;
            StringBuilder schema = new StringBuilder();
            for (var entry : tiers.entrySet())
            {
                String name = entry.getKey().toString();
                if (name.equals("enabled") || name.equals("special-items")) continue;
                if (!name.matches("[a-z][a-z0-9_-]{0,31}") || name.equals("card") ||
                        !(entry.getValue() instanceof Map<?, ?> fields) ||
                        !(fields.get("block") instanceof String block) || block.isBlank() ||
                        !(fields.get("radius") instanceof Number) || !(fields.get("max-stalls") instanceof Number))
                    throw new IOException("Define block, radius and max-stalls for reader upgrade " + name);
                schema.append("    ").append(name).append(":\n      block: \"observer\"\n      radius: 16\n      max-stalls: 5\n");
            }
            return TEMPLATE.substring(0, TEMPLATE.indexOf("    iron:")) + schema
                    + TEMPLATE.substring(TEMPLATE.indexOf("\n  # Whether sneaking"));
        }
        catch (YamlException invalid) { throw new IOException("Invalid banking config", invalid); }
    }

    private static String imported(Path old) throws IOException
    {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(old))
        {
            properties.load(reader);
        }
        String currency = properties.getProperty("currency", "$").replace("\\", "").replace("\"", "");
        long most = Math.max(1, Long.parseLong(properties.getProperty("max-total-cents", "100000000").strip()) / 100);
        boolean online = !"false".equals(properties.getProperty("require-online-mode", "true").strip());
        return TEMPLATE.replace("currency: \"$\"", "currency: \"" + currency + "\"")
                .replace("max-payment: 1000000", "max-payment: " + most)
                .replace("require-online-mode: true", "require-online-mode: " + online);
    }

    private static BankConfig read(Map<String, Object> values, StoreLog log)
    {
        var tiers = new LinkedHashMap<String, Upgrade>();
        for (String key : values.keySet())
        {
            if (!key.startsWith(PREFIX) || !key.endsWith(".block")) continue;
            String base = key.substring(0, key.length() - "block".length());
            String name = base.substring(PREFIX.length(), base.length() - 1);
            tiers.put(name, new Upgrade(text(values, key), (int) number(values, base + "radius", 1, 64, log),
                    (int) number(values, base + "max-stalls", 1, 45, log)));
        }
        return new BankConfig((Boolean) values.get("card-reader.required"), text(values, "card-reader.block"),
                (int) number(values, "card-reader.radius", 1, 64, log), (int) number(values, "card-reader.max-stalls", 1, 45, log),
                (Boolean) values.get("card-reader.quick-pay"), (Boolean) values.get("card-reader.label"),
                (Boolean) values.get("card.required"), text(values, "card.item"), text(values, "money.currency"),
                number(values, "money.max-payment", 1, 10_000_000_000L, log) * 100, (Boolean) values.get("money.require-online-mode"),
                (Boolean) values.get(PREFIX + "enabled"), (Boolean) values.get(PREFIX + "special-items"), tiers);
    }

    private static String text(Map<String, Object> values, String key)
    {
        return String.valueOf(values.get(key));
    }

    private static long number(Map<String, Object> values, String key, long least, long most, StoreLog log)
    {
        long value = ((Number) values.get(key)).longValue();
        long used = Math.clamp(value, least, most);
        if (used != value && log != null)
        {
            log.warn(key + " must be from " + least + " to " + most + "; using " + used + ".", null);
        }
        return used;
    }

    private static String id(String text, String fallback)
    {
        String id = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) id = fallback;
        return id.contains(":") ? id : "minecraft:" + id;
    }

    static String bundled(String resource)
    {
        try (InputStream stream = BankConfig.class.getResourceAsStream("/" + resource))
        {
            if (stream == null) throw new IllegalStateException("Missing bundled resource /" + resource);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException failure)
        {
            throw new IllegalStateException("Could not read bundled resource /" + resource, failure);
        }
    }
}
