package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.LimitedRegion;

/**
 * Where a generator draws: a world-generation {@link LimitedRegion} (off the main thread, new chunks only) or a loaded
 * {@link World} (admin /structure place, main thread). Writes outside the accessible area are dropped.
 */
interface Canvas {

    Material type(int x, int y, int z);

    void set(int x, int y, int z, BlockData data);

    boolean contains(int x, int y, int z);

    Biome biome(int x, int y, int z);

    int minY();

    int maxY();

    /** Highest non-air block of the column (may be a tree or water). */
    int highest(int x, int z);

    /** Largest distance from the center block that is still writable on every side. */
    int reach();

    static Canvas of(LimitedRegion region, int minY, int maxY) {
        int reach = Math.min(23, 7 + region.getBuffer());
        return new Canvas() {
            public Material type(int x, int y, int z) {
                return region.isInRegion(x, y, z) ? region.getType(x, y, z) : Material.AIR;
            }
            public void set(int x, int y, int z, BlockData d) {
                if (y >= minY && y < maxY && region.isInRegion(x, y, z)) region.setBlockData(x, y, z, d);
            }
            public boolean contains(int x, int y, int z) {
                return y >= minY && y < maxY && region.isInRegion(x, y, z);
            }
            public Biome biome(int x, int y, int z) {
                return region.getBiome(x, y, z);
            }
            public int minY() { return minY; }
            public int maxY() { return maxY; }
            public int highest(int x, int z) {
                if (!region.isInRegion(x, minY, z)) return minY;
                try {
                    return region.getHighestBlockYAt(x, z);
                } catch (RuntimeException e) {
                    return minY; // heightmap not available during generation: callers scan the column instead
                }
            }
            public int reach() {
                return reach;
            }
        };
    }

    static Canvas of(World world) {
        return new Canvas() {
            public Material type(int x, int y, int z) {
                return world.getType(x, y, z);
            }
            public void set(int x, int y, int z, BlockData d) {
                if (y >= world.getMinHeight() && y < world.getMaxHeight()) world.getBlockAt(x, y, z).setBlockData(d, false);
            }
            public boolean contains(int x, int y, int z) {
                return y >= world.getMinHeight() && y < world.getMaxHeight();
            }
            public Biome biome(int x, int y, int z) {
                return world.getBiome(x, y, z);
            }
            public int minY() { return world.getMinHeight(); }
            public int maxY() { return world.getMaxHeight(); }
            public int highest(int x, int z) {
                return world.getHighestBlockYAt(x, z);
            }
            public int reach() {
                return 23;
            }
        };
    }
}
