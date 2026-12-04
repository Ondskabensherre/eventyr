package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import static org.bukkit.Material.*;

/**
 * Cinderwick Lanternworks, a lantern-makers' workshop in the Nether: a blackstone terrace with a gilded hall
 * (glass furnaces, racks of hanging lanterns at every length, lava wick vats, a mezzanine office), a lava channel
 * crossed by one bridge, lantern trees around the edge, and the Great Lantern, a glowing cage the size of a house
 * hung from a gantry. Under the hall a ladder drops into the kiln vault, whose magma floor burns anyone who does not
 * sneak across it to the chest.
 */
final class Lanternworks {

    private Lanternworks() {}

    private static final Material[] LAMPS = {LANTERN, SOUL_LANTERN, WAXED_COPPER_LANTERN, LANTERN, SOUL_LANTERN};

    static void cinderwickLanternworks(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int rad = Math.min(13, reach - 2);
        for (int u = -rad - 1; u <= rad + 1; u++) {
            for (int v = -rad - 1; v <= rad + 1; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d > rad + 0.5) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material top = d > rad - 0.5 ? POLISHED_BLACKSTONE_BRICKS : b.cluster(x, y, z, 0.25, 2.2, 131) ? BLACKSTONE
                        : b.cluster(x, y, z, 0.15, 1.8, 132) ? BASALT : POLISHED_BLACKSTONE;
                p.footing(u, v, top, BLACKSTONE);
                p.clearColumn(u, v, 1, 16);
            }
        }
        hall(b, p);
        lavaChannel(b, p, rad);
        greatLantern(b, p, 0, 7);
        for (int[] t : new int[][]{{-10, 5}, {10, 5}, {-7, 10}, {7, 10}, {-11, -6}, {11, -6}}) lanternTree(b, p, t[0], t[1]);
        // crates of finished lanterns by the Great Lantern, one of them still locked
        for (int[] c : new int[][]{{3, 10}, {4, 10}, {3, 11}}) p.facing(c[0], 1, c[1], BARREL, BlockFace.UP);
        p.facing(3, 2, 10, BARREL, BlockFace.NORTH);
        p.chest(4, 1, 11, BlockFace.WEST);
        p.lantern(4, 2, 10, SOUL_LANTERN, false);

        p.spawn(0, 1, -6);
        p.spawn(-5, 1, 4);
        p.spawn(5, 1, 5);
        p.spawn(0, 6, -11);
    }

    private static Material wall(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (b.cluster(x, yy, z, 0.12, 2.0, 133)) return CRACKED_POLISHED_BLACKSTONE_BRICKS;
        return POLISHED_BLACKSTONE_BRICKS;
    }

    /**
     * The hall: gilded pilasters, barred windows, a stepped roof, a pointed doorway; glass furnaces down the west side,
     * lantern racks down the east, wick vats of lava at the back under the office mezzanine.
     */
    private static void hall(Builder b, Plot p) {
        int u1 = -8, u2 = 8, v1 = -12, v2 = -2;
        for (int u = u1; u <= u2; u++) {
            for (int v = v1; v <= v2; v++) {
                boolean edge = u == u1 || u == u2 || v == v1 || v == v2;
                boolean pilaster = edge && ((u - u1) % 4 == 0 && (v == v1 || v == v2) || (v - v1) % 5 == 0 && (u == u1 || u == u2));
                p.set(u, 0, v, (u + v & 1) == 0 ? POLISHED_BLACKSTONE : floorAccent(u, v));
                for (int h = 1; h <= 8; h++) {
                    if (pilaster) p.set(u, h, v, h == 8 ? GILDED_BLACKSTONE : h == 1 ? BLACKSTONE : POLISHED_BASALT);
                    else if (edge) {
                        boolean window = h >= 4 && h <= 6 && (u == u1 || u == u2) && (v - v1) % 5 != 0;
                        p.set(u, h, v, window ? IRON_BARS : h == 7 ? GILDED_BLACKSTONE : wall(b, p, u, h, v));
                    } else p.air(u, h, v);
                }
                // stepped roof
                int inset = Math.min(Math.min(u - u1, u2 - u), Math.min(v - v1, v2 - v));
                if (inset == 0) p.slab(u, 9, v, NETHER_BRICK_SLAB, false);
                else if (inset <= 2) p.set(u, 9, v, NETHER_BRICKS);
                else p.slab(u, 10, v, NETHER_BRICK_SLAB, false);
                if (inset > 2) p.set(u, 9, v, AIR);
            }
        }
        // doorway
        for (int u = -1; u <= 1; u++) for (int h = 1; h <= 4; h++) p.air(u, h, v2);
        p.stairs(-1, 5, v2, POLISHED_BLACKSTONE_BRICK_STAIRS, BlockFace.WEST, true);
        p.stairs(1, 5, v2, POLISHED_BLACKSTONE_BRICK_STAIRS, BlockFace.EAST, true);
        p.set(0, 5, v2, GILDED_BLACKSTONE);
        for (int s : new int[]{-2, 2}) p.lantern(s, 4, v2 + 1, LANTERN, true);
        p.set(-2, 5, v2 + 1, POLISHED_BLACKSTONE_SLAB);
        p.set(2, 5, v2 + 1, POLISHED_BLACKSTONE_SLAB);
        // glass furnaces under a hood on the west side
        for (int v = -7; v <= -4; v += 3) {
            p.lit(-7, 1, v, BLAST_FURNACE, true);
            p.set(-7, 2, v, TINTED_GLASS);
            p.set(-6, 1, v, SMITHING_TABLE);
            p.set(-7, 1, v + 1, b.chance(0.5) ? ORANGE_STAINED_GLASS : TINTED_GLASS);
        }
        for (int v = -8; v <= -3; v++) p.stairs(-7, 5, v, POLISHED_BLACKSTONE_BRICK_STAIRS, BlockFace.WEST, true);
        // lantern racks on the east side: beams on posts, lanterns hanging on chains of every length
        for (int v = -7; v <= -4; v += 3) {
            for (int u = 3; u <= 7; u++) p.axis(u, 6, v, STRIPPED_CRIMSON_STEM, Axis.X);
            for (int h = 1; h <= 5; h++) p.set(3, h, v, CRIMSON_FENCE);
            for (int u = 4; u <= 7; u++) {
                int len = (u + v) & 3;
                for (int k = 1; k <= len; k++) p.axis(u, 6 - k, v, IRON_CHAIN, Axis.Y);
                p.lantern(u, 5 - len, v, LAMPS[Math.floorMod(u * 3 + v, LAMPS.length)], true);
            }
        }
        // the mezzanine office across the back, wick vats of lava and an anvil under it
        for (int u = -7; u <= 7; u++) {
            for (int v = -11; v <= -10; v++) p.set(u, 5, v, CRIMSON_PLANKS);
            if (u != 0) p.set(u, 6, -9, CRIMSON_FENCE);
        }
        p.cauldron(-3, 1, -11, LAVA_CAULDRON, 3);
        p.cauldron(-2, 1, -11, LAVA_CAULDRON, 3);
        p.facing(-5, 1, -11, ANVIL, BlockFace.EAST);
        for (int h = 1; h <= 4; h++) p.set(0, h, -10, CRIMSON_PLANKS);
        for (int h = 1; h <= 5; h++) p.ladder(0, h, -9, BlockFace.SOUTH);
        p.chest(6, 6, -11, BlockFace.SOUTH);
        p.set(3, 6, -11, CARTOGRAPHY_TABLE);
        p.slab(4, 6, -11, CRIMSON_SLAB, true);
        p.candles(4, 7, -11, ORANGE_CANDLE, 3);
        p.stairs(4, 6, -10, CRIMSON_STAIRS, BlockFace.NORTH, false);
        p.set(-3, 6, -11, BOOKSHELF);
        p.set(-4, 6, -11, BOOKSHELF);
        p.hang(2, 9, -10, 1, IRON_CHAIN, LANTERN);
        p.hang(-5, 9, -10, 1, IRON_CHAIN, SOUL_LANTERN);
        // central chandelier
        p.hang(0, 10, -6, 2, IRON_CHAIN, SOUL_LANTERN);
        vault(b, p);
    }

    /** Floor accent of the hall: chiseled blackstone on a sparse grid. */
    private static Material floorAccent(int u, int v) {
        return (Math.floorMod(u, 4) == 0 && Math.floorMod(v, 4) == 0) ? CHISELED_POLISHED_BLACKSTONE : POLISHED_BLACKSTONE_BRICKS;
    }

    /**
     * The kiln vault under the hall's west end: a ladder from a trapdoor, a magma floor that burns anyone who does not
     * sneak, lava glowing behind bars in the walls, and the kiln-master's chest on a basalt step at the far end.
     */
    private static void vault(Builder b, Plot p) {
        int top = -1, bot = -6;
        for (int u = -7; u <= -1; u++) {
            for (int v = -11; v <= -7; v++) {
                for (int h = bot; h <= top; h++) {
                    boolean shell = u == -7 || u == -1 || v == -11 || v == -7 || h == bot || h == top;
                    if (!shell) p.air(u, h, v);
                    else if (h == bot) p.set(u, h, v, MAGMA_BLOCK);
                    else p.set(u, h, v, POLISHED_BLACKSTONE_BRICKS);
                }
            }
        }
        // lava slots behind bars in the long walls
        for (int u = -6; u <= -2; u += 2) {
            p.set(u, -3, -12, LAVA);
            p.set(u, -3, -11, IRON_BARS);
            p.set(u, -2, -12, POLISHED_BLACKSTONE_BRICKS);
            p.set(u, -4, -12, POLISHED_BLACKSTONE_BRICKS);
            p.set(u - 1, -3, -12, POLISHED_BLACKSTONE_BRICKS);
            p.set(u + 1, -3, -12, POLISHED_BLACKSTONE_BRICKS);
            p.set(u, -3, -13, POLISHED_BLACKSTONE_BRICKS);
        }
        // ladder down from a trapdoor in the hall floor, landing on a safe block
        for (int h = -5; h <= -1; h++) {
            p.air(-2, h, -8);
            p.ladder(-2, h, -8, BlockFace.NORTH);
        }
        p.set(-2, -6, -8, BASALT);
        p.trapdoor(-2, 0, -8, CRIMSON_TRAPDOOR, BlockFace.NORTH, true, false);
        p.set(-6, -5, -9, POLISHED_BASALT);
        p.chest(-6, -4, -9, BlockFace.EAST);
        p.hang(-4, -1, -9, 0, IRON_CHAIN, SOUL_LANTERN);
        p.spawn(-4, -5, -9);
    }

    /** The lava channel across the terrace, walled at both ends, with one bridge and parapets. */
    private static void lavaChannel(Builder b, Plot p, int rad) {
        for (int u = -rad; u <= rad; u++) {
            for (int v = 1; v <= 2; v++) {
                p.set(u, -1, v, BLACKSTONE);
                if (Math.abs(u) <= 1) {
                    p.set(u, 0, v, POLISHED_BLACKSTONE_BRICKS);
                    continue;
                }
                p.set(u, 0, v, LAVA);
            }
            p.set(u, -1, 0, BLACKSTONE);
            p.set(u, -1, 3, BLACKSTONE);
        }
        for (int v = 1; v <= 2; v++) {
            p.set(-rad - 1, 0, v, POLISHED_BLACKSTONE_BRICKS);
            p.set(rad + 1, 0, v, POLISHED_BLACKSTONE_BRICKS);
            p.set(-rad - 1, 1, v, POLISHED_BLACKSTONE_BRICK_WALL);
            p.set(rad + 1, 1, v, POLISHED_BLACKSTONE_BRICK_WALL);
            p.set(-2, 1, v, POLISHED_BLACKSTONE_BRICK_WALL);
            p.set(2, 1, v, POLISHED_BLACKSTONE_BRICK_WALL);
        }
        p.lantern(-2, 2, 1, LANTERN, false);
        p.lantern(2, 2, 2, SOUL_LANTERN, false);
    }

    /**
     * The Great Lantern: a gantry of basalt pillars and a beam, a chain, and a house-sized lantern hanging from it:
     * a capped cage of bars around orange glass and a shroomlight heart.
     */
    private static void greatLantern(Builder b, Plot p, int u0, int v0) {
        for (int s : new int[]{-4, 4}) for (int h = 1; h <= 13; h++) p.axis(u0 + s, h, v0, POLISHED_BASALT, Axis.Y);
        for (int du = -4; du <= 4; du++) p.axis(u0 + du, 14, v0, POLISHED_BASALT, Axis.X);
        p.axis(u0, 13, v0, IRON_CHAIN, Axis.Y);
        p.axis(u0, 12, v0, IRON_CHAIN, Axis.Y);
        for (int du = -2; du <= 2; du++) {
            for (int dv = -2; dv <= 2; dv++) {
                int u = u0 + du, v = v0 + dv;
                boolean rim = Math.abs(du) == 2 || Math.abs(dv) == 2;
                boolean corner = Math.abs(du) == 2 && Math.abs(dv) == 2;
                p.slab(u, 3, v, POLISHED_BLACKSTONE_SLAB, true);
                for (int h = 4; h <= 9; h++) {
                    if (corner) p.set(u, h, v, GILDED_BLACKSTONE);
                    else if (rim) p.set(u, h, v, IRON_BARS);
                    else if (du == 0 && dv == 0) p.set(u, h, v, SHROOMLIGHT);
                    else p.set(u, h, v, (h & 1) == 0 ? ORANGE_STAINED_GLASS : YELLOW_STAINED_GLASS);
                }
                int cap = 10 + (2 - Math.max(Math.abs(du), Math.abs(dv)));
                for (int h = 10; h <= cap; h++) p.set(u, h, v, h == cap && rim ? POLISHED_BLACKSTONE_SLAB : POLISHED_BLACKSTONE);
            }
        }
        p.set(u0, 11, v0, GILDED_BLACKSTONE);
        p.lantern(u0, 2, v0, LANTERN, true);
    }

    /** A lantern tree: a crimson post with three arms, a lantern hanging from each. */
    private static void lanternTree(Builder b, Plot p, int u, int v) {
        for (int h = 1; h <= 5; h++) p.set(u, h, v, CRIMSON_FENCE);
        for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.WEST}) {
            int au = u + f.getModX(), av = v + f.getModZ();
            p.set(au, 5, av, CRIMSON_FENCE);
            p.lantern(au, 4, av, LAMPS[Math.floorMod(au * 7 + av, LAMPS.length)], true);
        }
        p.lantern(u, 6, v, SOUL_LANTERN, false);
    }
}
