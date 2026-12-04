package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.Biome;

import java.util.Arrays;
import java.util.Random;

/**
 * Finds the floor height for a structure according to its y_mode (surface, underground, sky, ocean_floor) and rejects
 * sites that are too steep, flooded, over the void or in the wrong biome.
 */
final class Sites {

    record Site(int y, boolean wet) {}

    static final int SEA_LEVEL = 62;
    private static final int LIQUID = Integer.MIN_VALUE + 1;
    private static final int NONE = Integer.MIN_VALUE;

    private Sites() {}

    static Site find(Canvas c, StructureDef def, int cx, int cz, Random r, String dim) {
        int spread = def.generator != null && (def.generator.equals("arena") || def.generator.equals("citadel")
                || def.generator.equals("sky_temple")) ? 14 : 8;
        Site s = switch (def.y_mode == null ? "surface" : def.y_mode) {
            case "underground" -> underground(c, def, cx, cz, r);
            case "sky" -> sky(c, cx, cz, r, dim);
            case "ocean_floor" -> oceanFloor(c, cx, cz, spread);
            default -> "nether".equals(dim) ? netherFloor(c, cx, cz, spread) : surface(c, cx, cz, spread, "end".equals(dim));
        };
        if (s == null) return null;
        return biomeOk(c, def, cx, s.y, cz) ? s : null;
    }

    private static boolean biomeOk(Canvas c, StructureDef def, int x, int y, int z) {
        if (def.anyBiome()) return true;
        if (matches(def, c.biome(x, Math.min(c.maxY() - 1, y + 1), z))) return true;
        // underground and sky sites: also accept the biome of the surface column
        int top = topGround(c, x, z);
        return top > NONE + 1 && matches(def, c.biome(x, top + 1, z));
    }

    private static boolean matches(StructureDef def, Biome b) {
        return b != null && def.biomes.contains(b.getKey().toString());
    }

    // ------------------------------------------------------------------ y modes

    private static int[][] samples(int cx, int cz, int rad) {
        int d = (int) Math.round(rad * 0.7);
        return new int[][]{{cx, cz}, {cx + rad, cz}, {cx - rad, cz}, {cx, cz + rad}, {cx, cz - rad},
                {cx + d, cz + d}, {cx - d, cz + d}, {cx + d, cz - d}, {cx - d, cz - d}};
    }

    private static Site surface(Canvas c, int cx, int cz, int rad, boolean end) {
        int[] ys = new int[9];
        int n = 0, liquid = 0, missing = 0;
        for (int[] s : samples(cx, cz, rad)) {
            int y = topGround(c, s[0], s[1]);
            if (y == LIQUID) liquid++;
            else if (y == NONE) missing++;
            else ys[n++] = y;
        }
        if (liquid > 1 || (end ? missing > 2 : missing > 0) || n < 6) return null;
        int[] got = Arrays.copyOf(ys, n);
        Arrays.sort(got);
        if (got[n - 1] - got[0] > (end ? 9 : 7)) return null;
        return new Site(got[n / 2], false);
    }

    private static Site netherFloor(Canvas c, int cx, int cz, int rad) {
        for (int y = 33; y < 100; y++) {
            Material at = c.type(cx, y, cz);
            if (!Builder.solidGround(at) || at == Material.BEDROCK) continue;
            boolean open = true;
            for (int k = 1; k <= 6 && open; k++) open = c.type(cx, y + k, cz).isAir();
            if (!open) continue;
            int ok = 0;
            for (int[] s : samples(cx, cz, rad)) {
                for (int dy = -5; dy <= 5; dy++) {
                    Material m = c.type(s[0], y + dy, s[1]);
                    if (Builder.solidGround(m) && c.type(s[0], y + dy + 1, s[1]).isAir()) { ok++; break; }
                }
            }
            if (ok >= 5) return new Site(y, false);
        }
        return null;
    }

    private static Site underground(Canvas c, StructureDef def, int cx, int cz, Random r) {
        boolean deep = def.biomes != null && def.biomes.contains("minecraft:deep_dark")
                || "deepslate".equals(def.palette) || "arena".equals(def.generator);
        int top = topGround(c, cx, cz);
        int surface = top > NONE + 1 ? top : SEA_LEVEL;
        int lo, hi;
        if (deep) {
            lo = Math.max(c.minY() + 10, -52);
            hi = Math.min(surface - 30, -12);
        } else if ("vault".equals(def.generator)) {
            lo = Math.max(c.minY() + 10, -40);
            hi = Math.min(surface - 20, 20);
        } else {
            lo = Math.max(c.minY() + 10, surface - 30);
            hi = surface - 16;
        }
        if (hi < lo) return null;
        for (int attempt = 0; attempt < 4; attempt++) {
            int y = lo + r.nextInt(hi - lo + 1);
            if (rock(c, cx, y, cz) && rock(c, cx, y + 5, cz) && rock(c, cx + 4, y + 2, cz + 4) && rock(c, cx - 4, y + 2, cz - 4))
                return new Site(y, false);
        }
        return null;
    }

    private static boolean rock(Canvas c, int x, int y, int z) {
        Material m = c.type(x, y, z);
        return m.isSolid() && m != Material.BEDROCK;
    }

    private static Site sky(Canvas c, int cx, int cz, Random r, String dim) {
        if ("end".equals(dim)) return new Site(105 + r.nextInt(31), false);
        int top = topGround(c, cx, cz);
        int ground = top > NONE + 1 ? top : SEA_LEVEL;
        int y = Math.max(ground + 45, 160);
        y = Math.min(y, c.maxY() - 25);
        return y <= ground + 20 ? null : new Site(y, false);
    }

    private static Site oceanFloor(Canvas c, int cx, int cz, int rad) {
        int[] ys = new int[9];
        int n = 0;
        for (int[] s : samples(cx, cz, rad)) {
            int floor = seabed(c, s[0], s[1]);
            if (floor != NONE) ys[n++] = floor;
        }
        if (n < 7) return null;
        int[] got = Arrays.copyOf(ys, n);
        Arrays.sort(got);
        if (got[n - 1] - got[0] > 8) return null;
        return new Site(got[n / 2], true);
    }

    // ------------------------------------------------------------------ column scans

    /** Ground under the open sky (trees and plants skipped); LIQUID if water/lava is on top, NONE over the void. */
    static int topGround(Canvas c, int x, int z) {
        int start = c.highest(x, z);
        if (start <= c.minY() || start >= c.maxY()) start = c.maxY() - 1;
        for (int y = Math.min(start + 1, c.maxY() - 1); y > c.minY(); y--) {
            Material m = c.type(x, y, z);
            if (m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN) return LIQUID;
            if (m == Material.ICE || (m == Material.PACKED_ICE && y < SEA_LEVEL + 2)) return LIQUID;
            if (Builder.solidGround(m)) return y;
        }
        return NONE;
    }

    /** Sea floor under at least 6 blocks of water, else NONE. */
    private static int seabed(Canvas c, int x, int z) {
        int start = Math.min(c.maxY() - 1, Math.max(c.highest(x, z), SEA_LEVEL));
        int y = start;
        while (y > c.minY() && c.type(x, y, z).isAir()) y--;
        int water = 0;
        while (y > c.minY()) {
            Material m = c.type(x, y, z);
            if (m == Material.WATER || m == Material.KELP || m == Material.KELP_PLANT || m == Material.SEAGRASS
                    || m == Material.TALL_SEAGRASS || m == Material.BUBBLE_COLUMN) {
                water++;
                y--;
                continue;
            }
            break;
        }
        return water >= 6 && Builder.solidGround(c.type(x, y, z)) ? y : NONE;
    }
}
