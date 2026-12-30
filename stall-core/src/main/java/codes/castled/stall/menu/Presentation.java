package codes.castled.stall.menu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

public record Presentation(String mode, boolean enabled, boolean customize, int range, int cycle, double size) {
    public static final Presentation DEFAULT = new Presentation("INVENTORY", true, true, 24, 80, 1);
    public static Presentation load(Path dir) {
        var props = new Properties();
        Path file = dir.resolve("display.properties");
        try {
            Files.createDirectories(dir);
            if (Files.notExists(file)) Files.writeString(file, """
                    # INVENTORY or TEXT_DISPLAY. Unsupported renderers use the inventory.
                    menu=INVENTORY
                    glass=true
                    owner-customization=true
                    view-distance=24
                    cycle-ticks=80
                    screen-scale=1.0
                    """);
            try (var in = Files.newBufferedReader(file)) { props.load(in); }
            double scale = Double.parseDouble(props.getProperty("screen-scale", "1"));
            return new Presentation(props.getProperty("menu","INVENTORY").strip().toUpperCase(Locale.ROOT),
                    Boolean.parseBoolean(props.getProperty("glass","true")),
                    Boolean.parseBoolean(props.getProperty("owner-customization","true")),
                    Math.clamp(Integer.parseInt(props.getProperty("view-distance","24")), 4, 64),
                    Math.clamp(Integer.parseInt(props.getProperty("cycle-ticks","80")), 40, 1200),
                    Double.isFinite(scale) ? Math.clamp(scale,.55,1.2) : 1);
        } catch (IOException e) { throw new UncheckedIOException(e); }
        catch (IllegalArgumentException bad) { return DEFAULT; }
    }
}
