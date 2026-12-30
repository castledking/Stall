package codes.castled.stall.config;

import codes.castled.stall.offer.OfferStatus;
import codes.castled.stall.shop.ShopContainers;
import codes.castled.stall.shop.ShopLimits;
import codes.castled.stall.store.StoreLog;
import codes.castled.stall.trade.TradeFailure;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Every message, menu item name, lore line and title Stall shows, read from {@code lang.yml}. A fresh
 * {@code StallLang} is built on startup and on {@code /stall admin reload}.
 */
public final class StallLang extends Lang
{
    public static final String FILE_NAME = "lang.yml";

    private static final String TEMPLATE = StallConfig.readBundled(FILE_NAME);
    private static final List<Migration> MIGRATIONS = List.of(
            Migration.appendLine(3, "commands.help.lines", "/stall messages",
                    "&7/stall messages [purchases|sales] - turn purchase or sale messages off or on"));
    private static final StallLang DEFAULTS = new StallLang(ConfigFile.defaults(TEMPLATE));

    private StallLang(Map<String, Object> values)
    {
        super(values);
    }

    /** The bundled defaults, with no file needed. */
    public static StallLang defaults()
    {
        return DEFAULTS;
    }

    /** Loads {@code lang.yml} from {@code directory}, creating or updating it if needed. */
    public static StallLang load(Path directory, StoreLog log)
    {
        return new StallLang(ConfigFile.load(directory.resolve(FILE_NAME), TEMPLATE, MIGRATIONS, log));
    }

    /** What players call a container block: "barrel", "chest", "trapped chest" or "shulker box". */
    public String container(String id)
    {
        if (ShopContainers.isShulkerBox(id))
        {
            return text("containers.shulker-box");
        }
        return switch (id)
        {
            case ShopContainers.CHEST -> text("containers.chest");
            case ShopContainers.TRAPPED_CHEST -> text("containers.trapped-chest");
            default -> text("containers.barrel");
        };
    }

    /** A container's name with {@code large } in front when {@code large} is true. */
    public String container(String id, boolean large)
    {
        return (large ? text("containers.large-prefix") : "") + container(id);
    }

    /** A player's shop limit as shown in chat. */
    public String limit(int limit)
    {
        return limit == ShopLimits.UNLIMITED ? text("limits.unlimited") : String.valueOf(limit);
    }

    /** The name of an offer's status in the shop menu. */
    public String status(OfferStatus status)
    {
        return switch (status)
        {
            case AVAILABLE -> text("menu.status.available");
            case OUT_OF_STOCK -> text("menu.status.out-of-stock");
            case CANNOT_AFFORD -> text("menu.status.cannot-afford");
            case INVENTORY_FULL -> text("menu.status.inventory-full");
            case SHOP_FULL -> text("menu.status.shop-full");
            case INCOMPLETE -> text("menu.status.incomplete");
            case UNAVAILABLE -> text("menu.status.unavailable");
        };
    }

    /** The chat message explaining why a trade could not happen. */
    public String tradeFailure(TradeFailure failure)
    {
        return switch (failure)
        {
            case OUT_OF_STOCK -> chat("trades.out-of-stock");
            case CANNOT_AFFORD -> chat("trades.cannot-afford");
            case INVENTORY_FULL -> chat("trades.inventory-full");
            case SHOP_FULL -> chat("trades.shop-full");
            case INCOMPLETE -> chat("trades.incomplete");
            case TOO_LARGE -> chat("trades.too-large");
        };
    }
}
