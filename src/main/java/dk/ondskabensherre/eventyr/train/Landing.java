package dk.ondskabensherre.eventyr.train;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a sky train lets a rider drop: the highest safe block at the asked spot, or the nearest one within
 * {@link #RADIUS} blocks when the spot is water, lava or something that hurts. Only called with the chunks loaded.
 */
final class Landing {
    private Landing() {}

    static final int RADIUS = 8;
    private static final Set<Material> HURTS = EnumSet.of(Material.LAVA, Material.MAGMA_BLOCK, Material.CACTUS, Material.FIRE,
            Material.SOUL_FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.SWEET_BERRY_BUSH, Material.POWDER_SNOW,
            Material.POINTED_DRIPSTONE, Material.WITHER_ROSE, Material.BEDROCK);

    /** Feet position (block top, centred) to land on, or null if nothing within reach is safe (not even water). */
    static Location find(World w, int x, int z) {
        Location water = null;
        for (int r = 0; r <= RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r || dx * dx + dz * dz > RADIUS * RADIUS) continue;
                    Block top = w.getHighestBlockAt(x + dx, z + dz, HeightMap.MOTION_BLOCKING);
                    if (top.getY() <= w.getMinHeight()) continue;
                    Material m = top.getType();
                    if (m == Material.WATER) {
                        if (water == null && r == 0) water = top.getLocation().add(0.5, 1, 0.5);
                        continue;
                    }
                    if (top.isLiquid() || HURTS.contains(m) || !m.isSolid()) continue;
                    if (!top.getRelative(0, 1, 0).isPassable() || !top.getRelative(0, 2, 0).isPassable()) continue;
                    return top.getLocation().add(0.5, 1, 0.5);
                }
            }
        }
        return water;
    }

    /** Highest ground (block top) at x, z, or the world bottom; for clearance along the glide. */
    static int ground(World w, int x, int z) {
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return w.getMinHeight();
        return w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING) + 1;
    }
}
