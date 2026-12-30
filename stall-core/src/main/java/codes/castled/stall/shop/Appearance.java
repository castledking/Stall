package codes.castled.stall.shop;

import java.util.Objects;

/** Stored with the shop. An unavailable type never silently falls back to bartering. */
public record Appearance(String name, boolean glass, boolean open, int period, String type) {
    /** The built-in type: items for items. */
    public static final String TRADE = "trade";
    public static final Appearance DEFAULT = new Appearance("", true, true, 0, TRADE);
    public Appearance {
        name = Objects.requireNonNull(name).strip();
        if (name.codePointCount(0, name.length()) > 32 || name.codePoints().anyMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == '&' || c == 167))
            throw new IllegalArgumentException("Use up to 32 plain characters");
        if (period != 0 && (period < 40 || period > 1200)) throw new IllegalArgumentException("Display interval");
        if (type == null || !type.matches("[a-z][a-z0-9_-]{0,31}")) throw new IllegalArgumentException("Shop type");
    }
    public Appearance rename(String value) { return new Appearance(value, glass, open, period, type); }
    public Appearance kind(String value) { return new Appearance(name, glass, open, period, value); }
    public Appearance toggle() { return new Appearance(name, glass, !open, period, type); }
    public Appearance showcase() { return new Appearance(name, !glass, open, period, type); }
    public Appearance speed() { return new Appearance(name, glass, open, switch (period) {
        case 0 -> 40; case 40 -> 80; case 80 -> 160; default -> 0;
    }, type); }
}
