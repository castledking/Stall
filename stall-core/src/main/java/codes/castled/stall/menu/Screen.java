package codes.castled.stall.menu;

import java.util.List;
import java.util.Optional;

/** Local coordinates in logical pixels, measured from the eye-facing centre, positive Y up. */
public final class Screen {
    private Screen() {}
    public record Point(double x, double y) {}
    public record Button(String id, double x, double y, double width, double height) {
        public boolean contains(Point point) {
            return Math.abs(point.x - x) < width / 2 && Math.abs(point.y - y) < height / 2;
        }
    }
    /** Origin and ray expressed in the orthonormal right/up/forward basis of the original camera. */
    public static Optional<Point> intersect(double x, double y, double z, double dx, double dy, double dz,
                                            double distance, double pixel) {
        if (!(dz > .001 && pixel > 0)) return Optional.empty();
        double t = (distance - z) / dz;
        if (!(t > 0 && t < 6)) return Optional.empty();
        var point = new Point((x + t * dx) / pixel, (y + t * dy) / pixel);
        return Math.abs(point.x) <= 155 && Math.abs(point.y) <= 96 ? Optional.of(point) : Optional.empty();
    }
    public static Optional<String> hit(List<Button> buttons, Optional<Point> point) {
        return point.flatMap(p -> buttons.stream().filter(b -> b.contains(p)).map(Button::id).findFirst());
    }
    public static Button tile(String action, int index) {
        return new Button(action, (index % 3 - 1) * 98, 39 - (index / 3) * 39, 94, 36);
    }
    /** Most rows a list shows at once. */
    public static final int ROWS = 6;
    /** Whether {@code count} rows leave room for big ones. */
    public static boolean large(int count) { return count <= 3; }
    /** Row {@code row} of a list of {@code count}: up to three large ones in the middle, or six that fill the screen. */
    public static Button offer(String id, int row, int count) {
        return large(count) ? new Button(id, 0, (count - 1) * 20 - row * 40, 300, 37)
                : new Button(id, 0, 49 - row * 20.6, 300, 19);
    }
    /** Button {@code index} of {@code count} along the bottom edge. */
    public static Button footer(String id, int index, int count) {
        double room = 304.0 / count;
        return new Button(id, -152 + (index + .5) * room, -79, Math.min(room - 4, 120), 22);
    }
}
