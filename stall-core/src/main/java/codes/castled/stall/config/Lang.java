package codes.castled.stall.config;

import codes.castled.stall.store.StoreLog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A language file's texts. Strings already have their {@code &} color codes turned into {@code §} codes.
 * {@link #chat(String, String...)} puts {@code prefix} in front of a chat message, or returns {@code ""} when
 * the message was set to {@code ""} to silence it; {@link #text(String, String...)} leaves {@code prefix} off,
 * for menu titles, item names and lore.
 */
public class Lang
{
    private final Map<String, String> strings;
    private final Map<String, List<String>> lists;
    private final String prefix;

    protected Lang(Map<String, Object> values)
    {
        Map<String, String> strings = new LinkedHashMap<>();
        Map<String, List<String>> lists = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet())
        {
            String key = entry.getKey();
            Object raw = entry.getValue();
            if (raw instanceof List<?> list)
            {
                List<String> translated = new ArrayList<>(list.size());
                for (Object item : list)
                {
                    if (item != null)
                    {
                        translated.add(LegacyText.translate(item.toString()));
                    }
                }
                lists.put(key, Collections.unmodifiableList(translated));
                strings.put(key, String.join("\n", translated));
            }
            else
            {
                String text = raw == null ? "" : LegacyText.translate(raw.toString());
                strings.put(key, text);
                lists.put(key, text.isEmpty() ? List.of() : List.of(text.split("\n", -1)));
            }
        }
        this.strings = Collections.unmodifiableMap(strings);
        this.lists = Collections.unmodifiableMap(lists);
        this.prefix = strings.getOrDefault("prefix", "");
    }

    /** Loads an add-on's language file, creating or updating it from its bundled {@code template} if needed. */
    public static Lang load(Path file, String template, StoreLog log)
    {
        return load(file, template, List.of(), log);
    }

    /** Applies an add-on's migrations before filling in newly introduced language keys. */
    public static Lang load(Path file, String template, List<Migration> migrations, StoreLog log)
    {
        return new Lang(ConfigFile.load(file, template, migrations, log));
    }

    /**
     * A raw message or menu text for {@code key}, with {@code {name}} placeholders replaced by the pairs in
     * {@code placeholders}, without {@code prefix}.
     */
    public String text(String key, String... placeholders)
    {
        return replace(strings.getOrDefault(key, key), placeholders);
    }

    /**
     * A chat message for {@code key}, with {@code prefix} in front of each of its lines. Empty when the
     * message itself is empty, so setting a message to {@code ""} in {@code lang.yml} silences it even when
     * {@code prefix} is set.
     */
    public String chat(String key, String... placeholders)
    {
        String body = text(key, placeholders);
        if (body.isEmpty())
        {
            return "";
        }
        return prefix.isEmpty() ? body : prefix + body.replace("\n", "\n" + prefix);
    }

    /** A list of lines for {@code key}, with {@code {name}} placeholders replaced in each line. */
    public List<String> lines(String key, String... placeholders)
    {
        List<String> raw = lists.getOrDefault(key, List.of());
        if (placeholders.length == 0 || raw.isEmpty())
        {
            return raw;
        }
        List<String> out = new ArrayList<>(raw.size());
        for (String line : raw)
        {
            out.add(replace(line, placeholders));
        }
        return out;
    }

    private static String replace(String template, String... placeholders)
    {
        if (placeholders.length == 0 || template.indexOf('{') < 0)
        {
            return template;
        }
        String result = template;
        for (int i = 0; i + 1 < placeholders.length; i += 2)
        {
            result = result.replace("{" + placeholders[i] + "}", placeholders[i + 1]);
        }
        return result;
    }
}
