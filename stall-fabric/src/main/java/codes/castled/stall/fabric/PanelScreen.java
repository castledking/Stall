package codes.castled.stall.fabric;

import codes.castled.stall.menu.Panel;
import codes.castled.stall.menu.HistoryPanel;
import codes.castled.stall.menu.Screen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A {@link Panel} as a projected screen, six entries at a time. */
final class PanelScreen extends ProjectedScreen
{
    private static final String ENTRY = "entry:", ACTION = "action:";

    private final Panel<ItemStack> panel;
    private int page;

    PanelScreen(FabricShops shops, ServerPlayer player, Panel<ItemStack> panel)
    {
        super(shops, player, 1.25);
        this.panel = panel;
    }

    @Override
    boolean permitted()
    {
        return panel.valid();
    }

    /** A panel checks its own clicks against live state, so an old one can't do anything wrong. */
    @Override
    int version()
    {
        return 0;
    }

    @Override
    void draw()
    {
        if (panel instanceof HistoryPanel<ItemStack> history)
        {
            int row = 0;
            String summary = history.summary();
            var payments = history.payments();
            if (payments.isEmpty()) label("empty", 0, 0, history.empty(), 1.3);
            for (var payment : payments)
            {
                String key = payment.id();
                int y = 46 - 31 * row++;
                boolean hot = button(new Screen.Button(ENTRY + key, 0, y, 300, 29));
                item("icon" + key, -135, y, payment.item(), hot ? 23 : 20);
                var names = payment.productLines();
                label("item" + key, -75, names.size() == 1 ? y : y + 5, "&f" + names.getFirst(), .93);
                if (names.size() > 1) label("more" + key, -75, y - 6, "&f" + names.getLast(), .82);
                label("shop" + key, 27, y + 5, "&b" + HistoryPanel.fit(payment.shop(), 20), .91);
                label("at" + key, 27, y - 6, "&7" + HistoryPanel.fit(payment.location(), 32), .66);
                label("price" + key, 118, y + 5, payment.price(), Math.min(.97, 10d / payment.price().length()));
                label("age" + key, 118, y - 6, payment.when(), .72);
                if (hot) summary = "&f" + HistoryPanel.fit(payment.product() + " · " + payment.shop(), 51);
            }
            buttons(summary, 1);
            return;
        }
        var entries = panel.entries();
        int pages = Math.max(1, (entries.size() + Screen.ROWS - 1) / Screen.ROWS);
        page = Math.floorMod(page, pages);
        var shown = entries.subList(page * Screen.ROWS, Math.min(entries.size(), (page + 1) * Screen.ROWS));
        String subtitle = panel.summary();
        if (shown.isEmpty()) label("empty", 0, 0, panel.empty(), 1.3);
        boolean large = Screen.large(shown.size());
        double text = large ? 1.25 : 1;
        for (int row = 0; row < shown.size(); row++)
        {
            var entry = shown.get(row);
            var button = Screen.offer(ENTRY + entry.id(), row, shown.size());
            boolean hot = button(button);
            item("icon" + entry.id(), -134, button.y(), entry.item(), (large ? 24 : 15) + (hot ? 3 : 0));
            label("title" + entry.id(), -48, button.y(), (entry.marked() ? "&a" : "&f") + entry.title(), text);
            label("detail" + entry.id(), 92, button.y(), entry.detail(), text);
            if (hot && !entry.lore().isEmpty()) subtitle = entry.lore().getLast();
        }
        buttons(subtitle, pages);
    }

    private void buttons(String subtitle, int pages)
    {
        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
        for (var action : panel.actions().stream().sorted(Comparator.comparingInt(Panel.Action::column)).toList())
        {
            ids.add(ACTION + action.id());
            labels.add(action.title());
            if (hovering(ACTION + action.id()) && !action.lore().isEmpty()) subtitle = action.lore().getLast();
        }
        if (pages > 1)
        {
            ids.add("page");
            labels.add("More (" + (page + 1) + "/" + pages + ")");
        }
        ids.add("close");
        labels.add("Close");
        footer(ids, labels);
        title(panel.title(), subtitle);
    }

    @Override
    boolean press(String id)
    {
        if (id.equals("close")) return false;
        if (id.equals("page"))
        {
            page++;
            return true;
        }
        String target = id.substring(id.indexOf(':') + 1);
        return panel.click(target, false) == Panel.Result.REDRAW;
    }
}
