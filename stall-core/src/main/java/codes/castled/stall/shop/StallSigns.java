package codes.castled.stall.shop;

import codes.castled.stall.config.LegacyText;
import codes.castled.stall.trade.SlotInventory;
import codes.castled.stall.trade.StackRules;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Sign creation requests and the text shown on a shop's sign. */
public final class StallSigns
{
    public static final int RANGE = 12;
    public static final int UPDATE_TICKS = 5;
    public static final int DEFAULT_SCROLL_STEP_TICKS = 10;
    public static final int DEFAULT_SCROLL_PAUSE_TICKS = 60;
    public static final int DEFAULT_SCROLL_WIDTH = 14;
    private static final long REQUEST_LIFETIME = TimeUnit.SECONDS.toNanos(30);
    private final ConcurrentHashMap<UUID, Request> pending = new ConcurrentHashMap<>();

    private record Request(ShopLocation sign, long created) {}

    public static boolean isHeader(String text)
    {
        return text != null && "[Stall]".equalsIgnoreCase(text.trim());
    }

    public void begin(UUID player, ShopLocation sign)
    {
        pending.put(player, new Request(sign, System.nanoTime()));
    }

    public void forget(UUID player)
    {
        pending.remove(player);
    }

    public ShopLocation takeAdjacent(UUID player, ShopLocation container)
    {
        Request request = pending.get(player);
        if (request == null) return null;
        if (System.nanoTime() - request.created() >= REQUEST_LIFETIME
                || !container.world().equals(request.sign().world()))
        {
            pending.remove(player, request);
            return null;
        }
        return container.isAdjacentTo(request.sign()) && pending.remove(player, request) ? request.sign() : null;
    }

    public record Display(String owner, List<String> items, long stock)
    {
        public List<String> lines(List<String> templates, String sellingFormat, boolean scroll, long ticks)
        {
            return lines(templates, sellingFormat, scroll, DEFAULT_SCROLL_STEP_TICKS, DEFAULT_SCROLL_PAUSE_TICKS,
                    DEFAULT_SCROLL_WIDTH, ticks);
        }

        public List<String> lines(List<String> templates, String sellingFormat, boolean scroll,
                int scrollStepTicks, int scrollPauseTicks, int scrollWidth, long ticks)
        {
            List<String> lines = new ArrayList<>(4);
            int countLine = -1;
            String countColor = "";
            for (String template : templates)
            {
                String translated = LegacyText.translate(template);
                if (countLine < 0 && translated.contains("{items}"))
                {
                    countLine = lines.size();
                    countColor = leadingFormat(translated);
                }
                lines.add(translated.replace("{owner}", owner)
                        .replace("{items}", Integer.toString(items.size())).replace("{stock}", Long.toString(stock)));
            }
            // Plain text in the {items} line's color: scrolling could otherwise split a color code.
            String selling = sellingFormat.replace("{item_list}", String.join(", ", items));
            // The {items} line shows the count for scrollPauseTicks, then scrolls the list one character at a
            // time every scrollStepTicks, and repeats. A layout without {items} keeps every line steady.
            int[] characters = selling.codePoints().toArray();
            int width = Math.max(1, scrollWidth);
            long step = Math.max(1, scrollStepTicks);
            long pause = Math.max(0, scrollPauseTicks);
            long scrollTicks = step * Math.max(1, characters.length - width + 1);
            long frame = Math.floorMod(ticks, pause + scrollTicks);
            if (scroll && countLine >= 0 && !items.isEmpty() && frame >= pause)
            {
                int start = (int) ((frame - pause) / step);
                lines.set(countLine, countColor + new String(characters, start, Math.min(width, characters.length - start)));
            }
            return List.copyOf(lines);
        }

        /** The color and style codes a line starts with, such as {@code \u00a70} for {@code &0{items} Item(s)}. */
        private static String leadingFormat(String line)
        {
            int end = 0;
            while (end + 1 < line.length() && line.charAt(end) == '\u00a7') end += 2;
            return line.substring(0, end);
        }
    }

    public static <I> Display summarize(Shop<I> shop, SlotInventory<I> stock, StackRules<I> rules,
            Function<I, String> name)
    {
        List<I> types = new ArrayList<>();
        for (var offer : shop.completeOffers())
        {
            for (int slot = 0; slot < offer.rewards().size(); slot++)
            {
                var reward = offer.rewards().get(slot);
                if (reward != null && types.stream().noneMatch(item -> rules.sameItem(item, reward.item())))
                {
                    types.add(reward.item());
                }
            }
        }
        long count = types.stream().mapToLong(item -> stock.countMatching(item, rules)).sum();
        return new Display(shop.ownerName(), types.stream().map(name).toList(), count);
    }
}
