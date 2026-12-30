package codes.castled.stall.menu;

import java.util.List;

/** One viewer's page of payments. History always uses a private display when the platform supports it. */
public interface HistoryPanel<I> extends Panel<I> {
    record Row<I>(String id, I item, String product, String shop, String location, String price, String when) {
        /** Keep the quantity and name of a second product together when the order spans two lines. */
        public List<String> productLines() {
            if (product.codePointCount(0, product.length()) <= 17) return List.of(product);
            int end = product.offsetByCodePoints(0, 17);
            int split = product.lastIndexOf(" + ", end);
            if (split > 0) return List.of(product.substring(0, split), fit(product.substring(split + 3), 18));
            split = product.lastIndexOf(' ', end);
            if (split < 5) split = end;
            return List.of(product.substring(0, split), fit(product.substring(split).stripLeading(), 18));
        }
    }
    List<Row<I>> payments();

    /** Inventory fallback for servers that cannot create displays. */
    @Override default List<Entry<I>> entries() {
        return payments().stream().map(row -> new Entry<>(row.id(), row.item(), 1, row.product(), row.price(),
                List.of(row.shop(), row.location(), row.price(), row.when()), false)).toList();
    }

    static String fit(String text, int length) {
        if (text.codePointCount(0, text.length()) <= length) return text;
        return text.substring(0, text.offsetByCodePoints(0, length - 1)) + "…";
    }
}
