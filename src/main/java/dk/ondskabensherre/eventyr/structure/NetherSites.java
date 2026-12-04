package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import static org.bukkit.Material.*;

/** Three Nether destinations. Fixed walkable floors; glass light wells contain no lava or fire. */
final class NetherSites {
    private NetherSites() {}

    static void hospice(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        terrace(p, Math.min(12, reach - 1), 14, SMOOTH_QUARTZ);
        // Six curved ribs and a blue spine: recognisable from the entrance, open on both ends.
        for (int v = -10; v <= 10; v += 4) {
            for (int u = -10; u <= 10; u++) {
                int h = 11 - (u * u / 12);
                p.set(u, h, v, QUARTZ_PILLAR);
                if (Math.abs(u) < 9) p.set(u, h - 1, v, LIGHT_BLUE_STAINED_GLASS);
            }
            for (int u : new int[]{-10, 10}) p.box(u, 1, v, u, 3, v, QUARTZ_BRICKS);
        }
        p.box(0, 11, -11, 0, 11, 11, SEA_LANTERN);
        for (int v = -9; v <= 9; v += 3) {
            p.set(-4, 0, v, SEA_LANTERN);
            p.set(4, 0, v, SEA_LANTERN);
            p.set(-4, 1, v, LIGHT_BLUE_STAINED_GLASS_PANE);
            p.set(4, 1, v, LIGHT_BLUE_STAINED_GLASS_PANE);
        }
        // Two sheltered side aisles and a raised, reachable reliquary at the back.
        for (int u : new int[]{-9, 9}) {
            p.box(u, 1, -5, u, 1, 7, QUARTZ_SLAB);
            p.lantern(u, 2, -5, SOUL_LANTERN, false);
            p.chest(u, 2, 7, u < 0 ? BlockFace.EAST : BlockFace.WEST);
        }
        p.box(-2, 1, 9, 2, 1, 11, QUARTZ_BRICKS);
        for (int u = -2; u <= 2; u++) p.stairs(u, 1, 8, QUARTZ_STAIRS, BlockFace.SOUTH, false);
        p.chest(0, 2, 10, BlockFace.NORTH);
        p.bell(0, 8, 9, BlockFace.NORTH);
        p.box(0, 9, 9, 0, 11, 9, IRON_CHAIN);
        p.spawn(-7, 1, -5);
        p.spawn(7, 1, -1);
        p.spawn(0, 1, 7);
    }

    static void loom(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int rad = Math.min(17, reach - 1);
        terrace(p, rad, 15, POLISHED_BLACKSTONE_BRICKS);
        // A central hall framed by giant bobbins; threads are overhead, never across player movement.
        for (int u : new int[]{-12, 12}) {
            p.box(u - 3, 1, -3, u + 3, 2, 3, POLISHED_BASALT);
            p.box(u - 1, 3, -1, u + 1, 10, 1, BASALT);
            p.box(u - 3, 10, -3, u + 3, 11, 3, POLISHED_BASALT);
            for (int h = 3; h <= 9; h += 2) {
                p.box(u - 2, h, -2, u + 2, h, -2, ORANGE_STAINED_GLASS);
                p.box(u - 2, h, 2, u + 2, h, 2, ORANGE_STAINED_GLASS);
            }
            p.set(u, 12, 0, SHROOMLIGHT);
        }
        for (int v = -10; v <= 10; v += 5) {
            for (int u : new int[]{-7, 7}) p.box(u, 1, v, u, 7, v, POLISHED_BASALT);
            p.box(-7, 7, v, 7, 7, v, CHISELED_POLISHED_BLACKSTONE);
        }
        for (int u = -5; u <= 5; u += 2) {
            p.box(u, 8, -10, u, 8, 10, ORANGE_STAINED_GLASS);
            p.box(u, 0, -11, u, 0, 11, BASALT);
        }
        for (int v : new int[]{-8, 8}) {
            p.box(-4, 1, v, 4, 1, v, POLISHED_BLACKSTONE_SLAB);
            p.set(-4, 2, v, SMITHING_TABLE);
            p.set(4, 2, v, LOOM);
            p.lantern(0, 6, v, SOUL_LANTERN, true);
        }
        p.chest(-12, 3, 2, BlockFace.SOUTH);
        p.chest(12, 3, 2, BlockFace.SOUTH);
        // Short stairs to both bobbin caches.
        for (int u : new int[]{-12, 12}) for (int h = 1; h <= 2; h++)
            p.stairs(u, h, 6 - h, POLISHED_BLACKSTONE_STAIRS, BlockFace.NORTH, false);
        p.chest(0, 1, 13, BlockFace.NORTH);
        p.spawn(-4, 1, -4);
        p.spawn(4, 1, -4);
        p.spawn(-5, 1, 4);
        p.spawn(5, 1, 4);
    }

    static void court(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int rad = Math.min(21, reach - 1);
        terrace(p, rad, 18, POLISHED_BLACKSTONE);
        // White inlaid sword line on an uninterrupted 29-block fighting floor.
        for (int u = -14; u <= 14; u++) for (int v = -11; v <= 17; v++) {
            if (u * u + (v - 3) * (v - 3) < 196)
                p.set(u, 0, v, (Math.abs(u) == 10 || Math.abs(v - 3) == 10) ? SMOOTH_QUARTZ : POLISHED_BASALT);
        }
        // Broken flame arch: the tips frame the warrior instead of obstructing the court.
        for (int u : new int[]{-17, 17}) {
            p.box(u - 1, 1, 12, u + 1, 11, 14, BLACKSTONE);
            for (int k = 0; k < 6; k++) {
                int toward = u < 0 ? u + k : u - k;
                p.box(toward, 12 + k / 2, 12, toward, 13 + k / 2, 14, k % 2 == 0 ? CUT_COPPER : ORANGE_STAINED_GLASS);
            }
            p.set(u, 12, 13, SHROOMLIGHT);
        }
        for (int u : new int[]{-18, 18}) {
            p.chest(u, 1, 4, u < 0 ? BlockFace.EAST : BlockFace.WEST);
            p.lantern(u, 2, 7, SOUL_LANTERN, false);
        }
        // Entry swords, a clear central entrance and side galleries behind low fixed railings.
        for (int u : new int[]{-7, 7}) {
            p.box(u, 1, -15, u, 8, -15, SMOOTH_QUARTZ);
            p.box(u - 2, 3, -15, u + 2, 3, -15, CUT_COPPER);
            p.set(u, 9, -15, OCHRE_FROGLIGHT);
        }
        b.altar(p.x(0, 3), y, p.z(0, 3));
        p.spawn(-17, 1, -17);
        p.spawn(17, 1, -17);
    }

    private static void terrace(Plot p, int rad, int clear, Material floor) {
        for (int u = -rad; u <= rad; u++) for (int v = -rad; v <= rad; v++) {
            p.footing(u, v, floor, BLACKSTONE);
            p.clearColumn(u, v, 1, clear);
            boolean edge = Math.abs(u) == rad || Math.abs(v) == rad;
            // Three-wide entrances at front/back. Solid low walls protect against the lava outside.
            if (edge && !(Math.abs(u) <= 1 && Math.abs(v) == rad)) p.set(u, 1, v, POLISHED_BLACKSTONE_WALL);
            if (edge && (u + v) % 7 == 0 && Math.abs(u) > 1) p.lantern(u, 2, v, SOUL_LANTERN, false);
        }
    }
}
