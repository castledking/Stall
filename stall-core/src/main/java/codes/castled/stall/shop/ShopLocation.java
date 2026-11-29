package codes.castled.stall.shop;

import java.util.Objects;

/**
 * Where a shop's container is.
 *
 * @param world the dimension key, such as {@code minecraft:overworld}, which Paper and Fabric name alike
 */
public record ShopLocation(String world, int x, int y, int z)
{
    public ShopLocation
    {
        Objects.requireNonNull(world, "world");
    }

    public boolean isAdjacentTo(ShopLocation other)
    {
        return world.equals(other.world) && Math.abs((long) x - other.x)
                + Math.abs((long) y - other.y) + Math.abs((long) z - other.z) == 1;
    }

    @Override
    public String toString()
    {
        return world + " " + x + " " + y + " " + z;
    }
}
