package dk.ondskabensherre.eventyr.util;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * Where a visitor (Wandering Mage, Gambler, gangs) can stand near a player. The surface is used when it is close to the
 * player's height; otherwise a cave floor near the player, so a player who is mining underground is as likely to get a
 * visit as one on the surface (owner 2026-11-03: "make it random truly random").
 */
public final class SpawnSpots {

    private SpawnSpots() {}

    /** A standing spot at column x/z within {@code maxDy} blocks of {@code nearY}, or null. */
    public static Location near(World w, int x, int z, int nearY, int maxDy) {
        if (w.getEnvironment() == World.Environment.NORMAL) {
            Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block feet = top.getRelative(0, 1, 0);
            if (top.getType().isSolid() && !top.isLiquid() && stand(feet) && Math.abs(feet.getY() - nearY) <= maxDy) {
                return feet.getLocation().add(0.5, 0, 0.5);
            }
        }
        for (int dy = 0; dy <= maxDy; dy++) {
            for (int sign : new int[]{-1, 1}) {
                int y = nearY + dy * sign;
                if (y <= w.getMinHeight() + 1 || y >= w.getMaxHeight() - 2) continue;
                if (w.getEnvironment() == World.Environment.NETHER && y >= 126) continue;
                Block feet = w.getBlockAt(x, y, z);
                Block floor = feet.getRelative(0, -1, 0);
                if (floor.getType().isSolid() && !floor.isLiquid() && stand(feet)) return feet.getLocation().add(0.5, 0, 0.5);
                if (dy == 0) break;
            }
        }
        return null;
    }

    private static boolean stand(Block feet) {
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable() && !feet.getRelative(0, 1, 0).isLiquid();
    }
}
