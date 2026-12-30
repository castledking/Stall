package codes.castled.stall.fabric;

import codes.castled.stall.config.StallConfig;
import codes.castled.stall.shop.ShopLimits;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.PermissionLevel;

import java.util.function.Predicate;

/**
 * Stall's permissions through Fabric API's permission API. {@code stall:limit.5} is the node LuckPerms
 * reads as {@code stall.limit.5}, so permissions are written the same way as on Paper. Without a
 * permission mod, the defaults below apply: everyone may use and make shops, operators may administer.
 */
final class StallPermissions
{
    static final String USE = "use";
    static final String CREATE = "create";
    static final String CREATE_SIGN = "create.sign";
    static final String TOKEN = "token";
    static final String ADMIN = "admin";
    static final String FIND = "finditem";
    static final String FIND_TELEPORT = "finditem.teleport";
    /** Barrel shops hold 54 slots of stock. A perk to hand out, so nobody has it by default. */
    static final String LARGE_BARREL = "barrel.large";
    /** Shulker box shops hold 54 slots of stock. A perk to hand out, so nobody has it by default. */
    static final String LARGE_SHULKER = "shulker.large";

    // Fabric 26.4+ validates the predicate itself when registering commands. Pass these directly
    // to Brigadier so Fabric can also evaluate permissions when building command suggestions.
    static final Predicate<CommandSourceStack> ADMIN_COMMAND = PermissionPredicates.require(
            Identifier.fromNamespaceAndPath(StallFabric.MOD_ID, ADMIN), PermissionLevel.GAMEMASTERS);
    static final Predicate<CommandSourceStack> TOKEN_COMMAND = PermissionPredicates.require(
            Identifier.fromNamespaceAndPath(StallFabric.MOD_ID, TOKEN), true);
    static final Predicate<CommandSourceStack> FIND_COMMAND = PermissionPredicates.require(
            Identifier.fromNamespaceAndPath(StallFabric.MOD_ID, FIND), true);

    private StallPermissions()
    {
    }

    /**
     * @param path the permission without its {@code stall.} prefix
     */
    static boolean has(PermissionContextOwner subject, String path)
    {
        Identifier node = Identifier.fromNamespaceAndPath(StallFabric.MOD_ID, path);
        return switch (path)
        {
            case USE, CREATE, TOKEN, FIND, "display" -> subject.checkPermission(node, true);
            case ADMIN, CREATE_SIGN, FIND_TELEPORT, ShopLimits.UNLIMITED_PERMISSION -> subject.checkPermission(node, PermissionLevel.GAMEMASTERS);
            default -> subject.checkPermission(node, false);
        };
    }

    static int shopLimit(PermissionContextOwner subject, StallConfig config)
    {
        return ShopLimits.limitFor(path -> has(subject, path), config.defaultShopLimit(), config.maxLimitTier());
    }

    static int maxOffers(PermissionContextOwner subject, int defaultOffers)
    {
        if (subject == null)
        {
            return defaultOffers;
        }
        return ShopLimits.offersFor(path -> has(subject, path), defaultOffers);
    }
}
