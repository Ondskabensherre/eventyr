package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;

import static org.bukkit.Material.*;

/**
 * The Toppled Spire: a wizard's tower that broke in half. The stump still stands, ragged and lower on the side that
 * gave way, with the alchemy lab on a rune floor and half an upper room clinging to the wall. The top of the tower
 * lies across the clearing as a hollow tube you can walk through, cracked in the middle and ending in the fallen
 * cone roof, where the star room's chest survived. Torn pieces of wall still hang in the air above the stump, and a
 * binding circle of candles waits at the edge of the scorched ground; something was buried under it.
 */
final class WizardRuin {

    private WizardRuin() {}

    private static final int SU = 0, SV = -4; // stump centre

    static void toppledSpire(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        // scorched clearing
        for (int u = -14; u <= 14; u++) {
            for (int v = -17; v <= 19; v++) {
                double d = Math.sqrt(u * u + (v - 1) * (v - 1) * 0.55);
                if (d > 14) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material top = b.cluster(x, y, z, 0.3, 2.2, 111) ? COARSE_DIRT : b.cluster(x, y, z, 0.2, 2.0, 112) ? PODZOL
                        : b.cluster(x, y, z, 0.12, 1.8, 113) ? SOUL_SOIL : Generators.ground(b, x, y, z);
                p.footing(u, v, top, DIRT);
                p.clearColumn(u, v, 1, 24);
                if (b.cluster(x, y + 1, z, 0.04, 1.4, 114)) crystal(p, u, 1, v, BlockFace.UP, b);
            }
        }
        stump(b, p);
        fallen(b, p);
        debris(b, p);
        circle(b, p, 0, -14);

        p.spawn(2, 1, -4);
        p.spawn(0, 1, 7);
        p.spawn(1, 1, 15);
        p.spawn(3, 1, -13);
    }

    private static Material stone(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (h % 5 == 0) return AMETHYST_BLOCK;
        if (b.cluster(x, yy, z, 0.16, 2.2, 115)) return CRACKED_DEEPSLATE_BRICKS;
        if (b.cluster(x, yy, z, 0.18, 2.6, 116)) return TUFF_BRICKS;
        return DEEPSLATE_BRICKS;
    }

    private static void crystal(Plot p, int u, int h, int v, BlockFace f, Builder b) {
        BlockData d = (b.chance(0.5) ? SMALL_AMETHYST_BUD : MEDIUM_AMETHYST_BUD).createBlockData();
        if (d instanceof Directional dir) dir.setFacing(p.f(f));
        p.set(u, h, v, d);
    }

    /**
     * The stump: round walls, jagged and lower toward the fall, a rune floor with the alchemy bench, shelves on the
     * curve, a spiral of stairs to half an upper room (bed, desk, the wizard's chest).
     */
    private static void stump(Builder b, Plot p) {
        double r = 5.2;
        for (int du = -6; du <= 6; du++) {
            for (int dv = -6; dv <= 6; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > r + 0.5) continue;
                int u = SU + du, v = SV + dv;
                int x = p.x(u, v), z = p.z(u, v);
                if (d > r - 0.6) {
                    int top = 10 + (int) Math.round(b.noise(x, p.y, z, 1.6, 117) * 5) - Math.max(0, dv) * 2;
                    boolean gap = dv >= 4 && Math.abs(du) <= 2;
                    for (int h = 1; h <= Math.max(1, top); h++) {
                        if (gap && h > 0) break;
                        p.set(u, h, v, h == 1 ? POLISHED_DEEPSLATE : stone(b, p, u, h, v));
                    }
                } else {
                    boolean ring = Math.abs(d - 2.5) < 0.5;
                    p.set(u, 0, v, d < 0.8 ? CRYING_OBSIDIAN : ring ? CHISELED_DEEPSLATE : (du + dv & 1) == 0 ? POLISHED_DEEPSLATE : DEEPSLATE_TILES);
                    for (int h = 1; h <= 16; h++) p.air(u, h, v);
                }
            }
        }
        // north door
        p.door(SU, 1, SV - 5, DARK_OAK_DOOR, BlockFace.NORTH, false);
        p.lantern(SU - 1, 3, SV - 6, SOUL_LANTERN, false);
        p.set(SU - 1, 2, SV - 6, DEEPSLATE_BRICK_WALL);
        p.set(SU - 1, 1, SV - 6, DEEPSLATE_BRICK_WALL);
        // shelves on the inner curve, the alchemy bench, the enchanting nook over the rune ring
        for (int du = -4; du <= 4; du++) {
            for (int dv = -4; dv <= 4; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d <= r - 1.6 || d > r - 0.6 || dv > 1) continue;
                if (du == 0 && dv < 0) continue;
                for (int h = 1; h <= 3; h++) p.set(SU + du, h, SV + dv, b.chance(0.25) ? CHISELED_BOOKSHELF : BOOKSHELF);
            }
        }
        p.set(SU, 1, SV, ENCHANTING_TABLE);
        p.facing(SU - 3, 1, SV + 2, BREWING_STAND, BlockFace.NORTH);
        p.cauldron(SU - 3, 1, SV + 3, WATER_CAULDRON, 2);
        p.set(SU + 3, 1, SV + 2, CAULDRON);
        p.set(SU + 2, 1, SV + 3, b.chance(0.5) ? GLASS : TINTED_GLASS);
        p.candles(SU + 3, 2, SV + 2, PURPLE_CANDLE, 3);
        // spiral stairs up the west wall to the broken upper floor
        int[][] steps = {{-4, 1}, {-4, 0}, {-4, -1}, {-3, -2}, {-3, -3}, {-2, -4}, {-1, -4}};
        BlockFace[] up = {BlockFace.NORTH, BlockFace.NORTH, BlockFace.NORTH, BlockFace.NORTH, BlockFace.NORTH, BlockFace.EAST, BlockFace.EAST};
        for (int i = 0; i < steps.length; i++) {
            int u = SU + steps[i][0], v = SV + steps[i][1];
            p.stairs(u, 1 + i, v, DARK_OAK_STAIRS, up[i], false);
            for (int h = 1; h < 1 + i; h++) p.set(u, h, v, DEEPSLATE_BRICKS);
            for (int h = 2 + i; h <= 4 + i; h++) p.air(u, h, v);
        }
        // the upper floor, north half only, with a broken edge
        for (int du = -4; du <= 4; du++) {
            for (int dv = -4; dv <= 0; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > r - 0.6) continue;
                int u = SU + du, v = SV + dv;
                boolean stairwell = du == -3 && dv == -3 || du == -2 && dv == -4 || du == -1 && dv == -4;
                if (dv == 0 && b.chance(0.5) || stairwell) continue;
                p.set(u, 7, v, DARK_OAK_PLANKS);
            }
        }
        p.bed(SU + 2, 8, SV - 3, PURPLE_BED, BlockFace.WEST);
        p.chest(SU + 1, 8, SV - 4, BlockFace.SOUTH);
        p.slab(SU + 3, 8, SV - 1, DARK_OAK_SLAB, true);
        p.candles(SU + 3, 9, SV - 1, WHITE_CANDLE, 2);
        p.set(SU + 1, 8, SV - 1, PURPLE_CARPET);
        p.set(SU, 8, SV - 2, PURPLE_CARPET);
        p.hang(SU, 7, SV - 2, 0, IRON_CHAIN, SOUL_LANTERN);
        // amethyst taking over the cracks
        for (int du = -5; du <= 5; du++) for (int dv = -5; dv <= 5; dv++) {
            int u = SU + du, v = SV + dv;
            if (p.type(u, 1, v).isAir() && Math.sqrt(du * du + dv * dv) > 3.6 && b.chance(0.15)) crystal(p, u, 1, v, BlockFace.UP, b);
        }
    }

    /**
     * The fallen top: a hollow stone tube on its side from the stump's gap to the south, a plank walkway along its
     * bottom, a crack across the middle, then the cone roof lying on its side with the star room inside.
     */
    private static void fallen(Builder b, Plot p) {
        int axisH = 4, v0 = 2, v1 = 13;
        double r = 4.2;
        for (int v = v0; v <= v1; v++) {
            boolean crack = v == 8 || v == 9;
            for (int du = -5; du <= 5; du++) {
                for (int dh = -5; dh <= 5; dh++) {
                    double d = Math.sqrt(du * du + dh * dh);
                    int h = axisH + dh;
                    if (d > r + 0.5 || h < -1) continue;
                    int u = SU + du;
                    if (d > r - 0.7) {
                        if (crack && (b.chance(0.55) || dh > 0)) {
                            if (dh <= -3) p.set(u, h, v, b.chance(0.5) ? COBBLED_DEEPSLATE : GRAVEL);
                            continue;
                        }
                        boolean window = dh == 0 && (v - v0) % 4 == 2;
                        p.set(u, h, v, window ? AIR : stone(b, p, u, h + 3, v));
                    } else if (h >= 1) {
                        p.air(u, h, v);
                    } else {
                        p.set(u, h, v, h == 0 && Math.abs(du) <= 1 ? DARK_OAK_PLANKS : DEEPSLATE_BRICKS);
                    }
                }
            }
            // what was the floor of each storey now stands as a wall across the tube
            if ((v - v0) % 5 == 4 && !crack) {
                for (int du = -3; du <= 3; du++) for (int dh = -3; dh <= 3; dh++) {
                    if (du * du + dh * dh > 9 || Math.abs(du) <= 1 && dh <= 1 && dh >= -3) continue;
                    p.set(SU + du, axisH + dh, v, DARK_OAK_PLANKS);
                }
            }
        }
        // sideways furniture: shelves on what is now the west side, a lantern on what was the ceiling
        for (int v = v0 + 1; v <= v1 - 1; v += 1) {
            if (v == 8 || v == 9 || (v - v0) % 5 == 4) continue;
            if (b.chance(0.6)) p.set(SU - 3, 3, v, BOOKSHELF);
            if (b.chance(0.4)) p.set(SU - 3, 4, v, BOOKSHELF);
        }
        p.lantern(SU + 2, 1, v0 + 2, SOUL_LANTERN, false);
        // the cone roof, lying on its side, tip to the south
        int c0 = v1 + 1;
        for (int k = 0; k <= 5; k++) {
            double rr = r + 0.3 - k * 0.85;
            int v = c0 + k;
            for (int du = -5; du <= 5; du++) {
                for (int dh = -5; dh <= 5; dh++) {
                    double d = Math.sqrt(du * du + dh * dh);
                    int h = axisH + dh;
                    if (d > rr + 0.5 || h < -1) continue;
                    if (d > rr - 0.8 || rr < 1.2) p.set(SU + du, h, v, (k + du + dh & 1) == 0 ? PURPLE_TERRACOTTA : MAGENTA_TERRACOTTA);
                    else if (h >= 1) p.air(SU + du, h, v);
                    else p.set(SU + du, h, v, h == 0 ? DEEPSLATE_TILES : DEEPSLATE_BRICKS);
                }
            }
        }
        // the star room: star chart carpet, the brass telescope on its side, the chest
        p.set(SU, 1, c0, BLUE_CARPET);
        p.set(SU + 1, 1, c0 + 1, BLUE_CARPET);
        p.set(SU - 1, 1, c0, WHITE_CARPET);
        p.chest(SU - 1, 1, c0 + 1, BlockFace.NORTH);
        p.facing(SU + 1, 1, c0, LIGHTNING_ROD, BlockFace.EAST);
        p.set(SU, 3, c0 + 1, END_ROD);
    }

    /** Pieces of the broken top still held in the air above the stump, in a loose spiral. */
    private static void debris(Builder b, Plot p) {
        for (int k = 0; k < 12; k++) {
            double a = k * 0.9;
            double rad = 3 + k * 0.35;
            int u = SU + (int) Math.round(Math.cos(a) * rad), v = SV + (int) Math.round(Math.sin(a) * rad);
            int h = 15 + k;
            p.set(u, h, v, k % 3 == 0 ? AMETHYST_BLOCK : stone(b, p, u, h, v));
            if (k % 2 == 0) p.set(u + 1, h, v, stone(b, p, u + 1, h, v));
            if (k % 4 == 1) p.set(u, h + 1, v, END_ROD);
            if (k % 5 == 2) p.set(u, h - 1, v, CRYING_OBSIDIAN);
        }
    }

    /** A binding circle of candle posts on blackstone, crying obsidian in the middle; something lies buried beneath. */
    private static void circle(Builder b, Plot p, int cu, int cv) {
        for (int du = -3; du <= 3; du++) {
            for (int dv = -3; dv <= 3; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > 3.4) continue;
                p.set(cu + du, 0, cv + dv, d > 2.5 ? POLISHED_BLACKSTONE : d < 0.8 ? CRYING_OBSIDIAN : BLACKSTONE);
            }
        }
        for (int k = 0; k < 6; k++) {
            double a = Math.toRadians(k * 60);
            int u = cu + (int) Math.round(Math.sin(a) * 3), v = cv + (int) Math.round(Math.cos(a) * 3);
            p.set(u, 1, v, POLISHED_BLACKSTONE_WALL);
            p.candles(u, 2, v, k % 2 == 0 ? PURPLE_CANDLE : BLACK_CANDLE, 1 + k % 3);
        }
        p.set(cu, 1, cv, END_ROD);
        // the buried chest, two blocks under the obsidian
        p.set(cu, -1, cv, DIRT);
        p.chest(cu, -2, cv, BlockFace.NORTH);
        p.set(cu, -3, cv, DEEPSLATE_BRICKS);
    }
}
