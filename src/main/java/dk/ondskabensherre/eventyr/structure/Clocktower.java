package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Rail;

import static org.bukkit.Material.*;

/**
 * The Gearwright's Clockworks: a brick clock tower with a copper face on every side (all four stopped at the same
 * hour), a pendulum chain through its floors, a drawing office, a clock room full of giant gears around the caged
 * mainspring chest, and an open belfry under a copper spire. A saw-tooth workshop hall leans against it: forges, an
 * assembly line of crafters on a rail belt, an overhead crane, a flywheel, the foreman's office and a smoking chimney.
 */
final class Clocktower {

    private Clocktower() {}

    private static final int T0 = -12, T1 = -4; // tower spans v T0..T1, u -4..4

    static void gearwrightsClockworks(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        for (int u = -9; u <= 9; u++) {
            for (int v = -14; v <= 13; v++) {
                Material top = b.cluster(p.x(u, v), y, p.z(u, v), 0.3, 2.2, 91) ? GRAVEL
                        : b.cluster(p.x(u, v), y, p.z(u, v), 0.25, 2.0, 92) ? COBBLESTONE : Generators.ground(b, p.x(u, v), y, p.z(u, v));
                p.footing(u, v, top, STONE_BRICKS);
                p.clearColumn(u, v, 1, Math.abs(u) <= 5 && v <= T1 + 1 ? 38 : 14);
            }
        }
        int hour = b.r.nextInt(12), minute = b.r.nextInt(12);
        tower(b, p, hour, minute);
        workshop(b, p);
        yard(b, p);

        p.spawn(-3, 1, 2);
        p.spawn(3, 1, 6);
        p.spawn(0, 9, -7);
        p.spawn(1, 17, -6);
        p.spawn(-1, 25, -8);
    }

    private static Material brick(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (h == 8 || h == 16 || h == 24) return WAXED_CUT_COPPER;
        if (b.cluster(x, yy, z, 0.1, 2.2, 93)) return MUD_BRICKS;
        return BRICKS;
    }

    // ------------------------------------------------------------------ the tower

    private static void tower(Builder b, Plot p, int hour, int minute) {
        for (int u = -4; u <= 4; u++) {
            for (int v = T0; v <= T1; v++) {
                boolean edge = Math.abs(u) == 4 || v == T0 || v == T1;
                boolean corner = Math.abs(u) == 4 && (v == T0 || v == T1);
                for (int h = 1; h <= 24; h++) {
                    if (corner) p.set(u, h, v, h % 8 == 0 ? WAXED_CUT_COPPER : POLISHED_ANDESITE);
                    else if (edge) {
                        boolean window = (h % 8 >= 3 && h % 8 <= 5) && h < 16 && (u == 0 || v == (T0 + T1) / 2);
                        p.set(u, h, v, window ? GLASS_PANE : brick(b, p, u, h, v));
                    } else if (h == 8 || h == 16 || h == 24) p.set(u, h, v, h == 24 ? SMOOTH_STONE : SPRUCE_PLANKS);
                    else p.air(u, h, v);
                }
            }
        }
        // entrance from the workshop
        for (int h = 1; h <= 3; h++) p.air(0, h, T1);
        // flights: west wall up to the office, east wall up to the clock room
        for (int k = 1; k <= 7; k++) {
            int v = T1 - k;
            p.stairs(-3, k, v, SPRUCE_STAIRS, BlockFace.NORTH, false);
            for (int h = 1; h < k; h++) p.set(-3, h, v, BRICKS);
        }
        p.stairs(-2, 8, T0 + 1, SPRUCE_STAIRS, BlockFace.EAST, false);
        p.air(-3, 8, T0 + 2);
        p.air(-3, 8, T0 + 1);
        for (int k = 1; k <= 7; k++) {
            int v = T0 + k;
            p.stairs(3, 8 + k, v, SPRUCE_STAIRS, BlockFace.SOUTH, false);
            for (int h = 9; h < 8 + k; h++) p.set(3, h, v, BRICKS);
        }
        p.stairs(2, 16, T1 - 1, SPRUCE_STAIRS, BlockFace.WEST, false);
        p.air(3, 16, T1 - 2);
        p.air(3, 16, T1 - 1);
        for (int h = 17; h <= 24; h++) p.ladder(-3, h, T1 - 1, BlockFace.NORTH);
        // pendulum through the floors
        for (int h = 3; h <= 23; h++) p.axis(0, h, -8, IRON_CHAIN, Axis.Y);
        p.set(0, 2, -8, HONEYCOMB_BLOCK);

        groundFloor(b, p);
        office(b, p);
        clockRoom(b, p);
        belfry(b, p);
        // the four faces
        faces(p, hour, minute);
    }

    private static void groundFloor(Builder b, Plot p) {
        if (b.def.quest_lectern != null) p.lectern(2, 1, -10, BlockFace.SOUTH);
        else p.set(2, 1, -10, CRAFTING_TABLE);
        p.facing(3, 1, -10, ANVIL, BlockFace.EAST);
        p.attached(3, 1, -7, GRINDSTONE, FaceAttachable.AttachedFace.FLOOR, BlockFace.NORTH);
        p.facing(3, 1, -6, BARREL, BlockFace.WEST);
        p.facing(3, 2, -6, BARREL, BlockFace.UP);
        p.lit(-1, 1, -11, WAXED_COPPER_BULB, true);
        p.lit(1, 7, -11, WAXED_COPPER_BULB, true);
        p.hang(2, 8, -8, 1, WAXED_COPPER_CHAIN, WAXED_COPPER_LANTERN);
    }

    /** The drawing office: plans on a map table, shelves, a desk with candles, the gearwright's chest. */
    private static void office(Builder b, Plot p) {
        p.set(-2, 9, -5, CARTOGRAPHY_TABLE);
        p.stairs(-2, 9, -6, SPRUCE_STAIRS, BlockFace.NORTH, false);
        for (int v = -9; v <= -6; v++) {
            p.set(-3, 9, v, BOOKSHELF);
            p.set(-3, 10, v, v % 2 == 0 ? CHISELED_BOOKSHELF : BOOKSHELF);
        }
        p.slab(0, 9, -6, SPRUCE_SLAB, true);
        p.slab(1, 9, -6, SPRUCE_SLAB, true);
        p.candles(0, 10, -6, CANDLE, 2);
        p.chest(1, 9, -5, BlockFace.NORTH);
        p.set(-1, 9, -7, RED_CARPET);
        p.set(-1, 9, -8, RED_CARPET);
        p.hang(-1, 16, -9, 1, WAXED_COPPER_CHAIN, WAXED_COPPER_LANTERN);
    }

    /** Giant gears turning nothing, chain drives, copper bulbs, and the mainspring chest in a grate cage. */
    private static void clockRoom(Builder b, Plot p) {
        gear(p, -2, 20, -8, 2.5, true, WAXED_COPPER_BLOCK, WAXED_EXPOSED_CUT_COPPER);
        gear(p, 2, 20, -8, 2.5, true, WAXED_EXPOSED_COPPER, WAXED_CUT_COPPER);
        for (int u = -1; u <= 1; u++) p.axis(u, 23, -10, IRON_CHAIN, Axis.X);
        // flat crown wheel in the floor
        for (int u = -3; u <= 3; u++) for (int v = T0 + 1; v <= T1 - 1; v++) {
            double d = Math.sqrt(u * u + (v + 8) * (v + 8));
            if (d > 1.5 && d <= 2.5) p.set(u, 16, v, WAXED_COPPER_BLOCK);
            else if (d > 2.5 && d <= 3.2 && ((u + v) & 1) == 0) p.set(u, 16, v, WAXED_CUT_COPPER);
        }
        // the mainspring chest in a copper grate cage, against the north wall
        p.chest(0, 17, T0 + 1, BlockFace.SOUTH);
        for (int u = -1; u <= 1; u++) {
            p.set(u, 18, T0 + 1, WAXED_COPPER_GRATE);
            p.set(u, 17, T0 + 2, WAXED_COPPER_GRATE);
        }
        p.set(-1, 17, T0 + 1, WAXED_COPPER_GRATE);
        p.set(1, 17, T0 + 1, WAXED_COPPER_GRATE);
        p.lit(2, 23, -6, WAXED_COPPER_BULB, true);
        p.lit(-2, 23, -10, WAXED_COPPER_BULB, true);
        p.facing(-1, 17, -5, OBSERVER, BlockFace.UP);
    }

    /** Open belfry with arches on every side, a bell, a railing and a stepped copper spire with a lightning rod. */
    private static void belfry(Builder b, Plot p) {
        for (int u = -4; u <= 4; u++) {
            for (int v = T0; v <= T1; v++) {
                boolean edge = Math.abs(u) == 4 || v == T0 || v == T1;
                boolean corner = Math.abs(u) == 4 && (v == T0 || v == T1);
                for (int h = 25; h <= 29; h++) {
                    if (corner) p.set(u, h, v, POLISHED_ANDESITE);
                    else if (h == 29) p.set(u, h, v, BRICKS);
                    else if (!edge) p.air(u, h, v);
                    else if (h == 25) p.set(u, h, v, BRICK_WALL);
                    else if (h == 28) p.stairs(u, h, v, BRICK_STAIRS, inward(u, v), true);
                    else p.air(u, h, v);
                }
            }
        }
        p.bell(0, 28, -8, BlockFace.SOUTH);
        // spire: stepped copper pyramid
        for (int k = 0; k <= 4; k++) {
            int s = 5 - k;
            Material m = k % 2 == 0 ? WAXED_CUT_COPPER_STAIRS : WAXED_WEATHERED_CUT_COPPER_STAIRS;
            for (int u = -s; u <= s; u++) {
                for (int v = -8 - s; v <= -8 + s; v++) {
                    boolean ring = Math.abs(u) == s || Math.abs(v + 8) == s;
                    if (ring) p.stairs(u, 30 + k, v, m, inward(u, v), false);
                    else if (k < 4) p.air(u, 30 + k, v);
                }
            }
        }
        p.set(0, 35, -8, WAXED_COPPER_BLOCK);
        p.set(0, 36, -8, LIGHTNING_ROD);
    }

    /** The local direction from a point on the tower's edge toward its axis (0, -8). */
    private static BlockFace inward(int u, int v) {
        return Builder.facingTo(u, v, 0, -8);
    }

    /**
     * Clock faces on all four sides: a copper rim, a quartz dial with four marks, gold hub, an hour and a minute
     * hand in black stone. Drawn in the wall plane around height 20.
     */
    private static void faces(Plot p, int hour, int minute) {
        for (int side = 0; side < 4; side++) {
            for (int a = -3; a <= 3; a++) {
                for (int dh = -3; dh <= 3; dh++) {
                    double d = Math.sqrt(a * a + dh * dh);
                    if (d > 3.5) continue;
                    Material m = d > 2.5 ? WAXED_COPPER_BLOCK : SMOOTH_QUARTZ;
                    if (d > 1.5 && d <= 2.5 && (a == 0 || dh == 0)) m = BLACK_CONCRETE;
                    face(p, side, a, 20 + dh, m);
                }
            }
            hand(p, side, hour * 30, 2, POLISHED_BLACKSTONE);
            hand(p, side, minute * 30, 3, BLACK_CONCRETE);
            face(p, side, 0, 20, HONEYCOMB_BLOCK);
        }
    }

    private static void hand(Plot p, int side, int degrees, int len, Material m) {
        double rad = Math.toRadians(degrees);
        for (int k = 1; k <= len; k++) {
            int a = (int) Math.round(Math.sin(rad) * k), dh = (int) Math.round(Math.cos(rad) * k);
            if (a * a + dh * dh <= 7) face(p, side, a, 20 + dh, m);
        }
    }

    /** A point on one tower face: {@code a} runs left to right as seen from outside. */
    private static void face(Plot p, int side, int a, int h, Material m) {
        switch (side) {
            case 0 -> p.set(-a, h, T0, m);
            case 1 -> p.set(4, h, -8 - a, m);
            case 2 -> p.set(a, h, T1, m);
            default -> p.set(-4, h, -8 + a, m);
        }
    }

    /** A gear wheel standing upright: ring, eight teeth, four spokes and a lit hub. {@code alongV}: the wheel's plane. */
    private static void gear(Plot p, int cu, int ch, int cv, double r, boolean alongV, Material rim, Material teeth) {
        int ir = (int) Math.ceil(r + 1);
        for (int a = -ir; a <= ir; a++) {
            for (int dh = -ir; dh <= ir; dh++) {
                double d = Math.sqrt(a * a + dh * dh);
                Material m = null;
                if (d > r - 0.5 && d <= r + 0.5) m = rim;
                else if (d > r + 0.5 && d <= r + 1.5 && (a == 0 || dh == 0 || Math.abs(a) == Math.abs(dh))) m = teeth;
                else if (d <= r - 0.5 && (a == 0 || dh == 0)) m = POLISHED_DIORITE;
                if (m == null) continue;
                if (alongV) p.set(cu, ch + dh, cv + a, m);
                else p.set(cu + a, ch + dh, cv, m);
            }
        }
        p.lit(cu, ch, cv, WAXED_COPPER_BULB, true);
    }

    // ------------------------------------------------------------------ the workshop hall

    /** Saw-tooth hall from the tower to the yard: brick walls, glass in each roof step, machines inside. */
    private static void workshop(Builder b, Plot p) {
        int v0 = T1 + 1, v1 = 9;
        for (int u = -7; u <= 7; u++) {
            for (int v = v0; v <= v1; v++) {
                boolean edge = Math.abs(u) == 7 || v == v0 || v == v1;
                int tt = Math.floorMod(v - v0, 4);
                int roofH = 7 + tt;
                p.set(u, 0, v, (u + v & 1) == 0 ? POLISHED_ANDESITE : STONE_BRICKS);
                for (int h = 1; h < roofH; h++) {
                    if (edge) {
                        boolean window = h >= 3 && h <= 4 && (Math.abs(u) == 7 ? Math.floorMod(v, 3) == 0 : Math.floorMod(u, 3) == 0);
                        p.set(u, h, v, window ? GLASS_PANE : h == 6 ? WAXED_CUT_COPPER : brick(b, p, u, h, v));
                    } else p.air(u, h, v);
                }
                p.stairs(u, roofH, v, WAXED_EXPOSED_CUT_COPPER_STAIRS, BlockFace.SOUTH, false);
                if (tt == 0 && v > v0) for (int h = 8; h <= 10; h++) p.set(u, h, v, edge ? BRICKS : GLASS);
            }
        }
        // the way into the tower
        for (int h = 1; h <= 3; h++) p.air(0, h, v0);
        // big doors to the yard
        for (int u = -1; u <= 1; u++) for (int h = 1; h <= 4; h++) p.air(u, h, v1);
        p.door(-1, 1, v1, WAXED_COPPER_DOOR, BlockFace.NORTH, true);
        p.door(1, 1, v1, WAXED_COPPER_DOOR, BlockFace.NORTH, true);
        p.lit(-2, 3, v1, WAXED_COPPER_BULB, true);
        p.lit(2, 3, v1, WAXED_COPPER_BULB, true);

        // assembly line: a rail belt between crafters and pistons
        for (int v = v0 + 2; v <= v1 - 3; v++) {
            p.set(0, 0, v, POLISHED_ANDESITE);
            org.bukkit.block.data.BlockData rail = RAIL.createBlockData();
            if (rail instanceof Rail r) r.setShape(p.axis(Axis.Z) == Axis.Z ? Rail.Shape.NORTH_SOUTH : Rail.Shape.EAST_WEST);
            p.set(0, 1, v, rail);
            if ((v & 1) == 0) {
                p.facing(1, 1, v, CRAFTER, BlockFace.WEST);
                p.facing(-1, 1, v, PISTON, BlockFace.EAST);
            }
        }
        // forges along the west wall
        for (int v = v0 + 1; v <= v0 + 5; v++) p.lit(-6, 1, v, (v & 1) == 0 ? BLAST_FURNACE : FURNACE, false);
        for (int v = v0 + 1; v <= v0 + 5; v++) p.set(-6, 2, v, BRICKS);
        p.facing(-5, 1, v0 + 7, ANVIL, BlockFace.NORTH);
        p.facing(-5, 1, v0 + 8, CHIPPED_ANVIL, BlockFace.EAST);
        p.set(-6, 1, v0 + 7, SMITHING_TABLE);
        p.cauldron(-6, 1, v0 + 8, WATER_CAULDRON, 3);
        // flywheel on the east wall, crane over the line
        gear(p, 6, 4, 0, 2.5, true, WAXED_COPPER_BLOCK, WAXED_EXPOSED_COPPER);
        for (int u = -6; u <= 6; u++) p.set(u, 6, 5, POLISHED_DIORITE);
        p.axis(0, 5, 5, IRON_CHAIN, Axis.Y);
        p.axis(0, 4, 5, IRON_CHAIN, Axis.Y);
        p.set(0, 3, 5, IRON_BARS);
        // foreman's office in the south-east corner
        for (int v = 6; v <= 8; v++) for (int h = 1; h <= 3; h++) p.set(3, h, v, h == 2 && v == 7 ? GLASS_PANE : SPRUCE_PLANKS);
        for (int u = 4; u <= 6; u++) for (int h = 1; h <= 3; h++) p.set(u, h, 5, u == 4 && h <= 2 ? AIR : SPRUCE_PLANKS);
        p.slab(5, 1, 8, SMOOTH_STONE_SLAB, true);
        p.set(6, 1, 8, CARTOGRAPHY_TABLE);
        p.set(6, 1, 6, BOOKSHELF);
        p.chest(6, 1, 7, BlockFace.WEST);
        p.lit(5, 3, 8, WAXED_COPPER_BULB, true);
        // lights
        for (int v = v0 + 2; v <= v1 - 1; v += 4) {
            int roof = 7 + Math.floorMod(v - v0, 4);
            p.hang(-3, roof, v, 2, WAXED_COPPER_CHAIN, WAXED_COPPER_LANTERN);
            p.hang(3, roof, v, 2, WAXED_COPPER_CHAIN, WAXED_COPPER_LANTERN);
        }
        // chimney in the north-west corner
        for (int h = 1; h <= 16; h++) {
            for (int du = 0; du <= 1; du++) for (int dv = 0; dv <= 1; dv++) {
                boolean core = du == 0 && dv == 1;
                p.set(-8 + du, h, v0 + dv, core && h > 1 ? (h == 16 ? CAMPFIRE : AIR) : BRICKS);
            }
        }
    }

    /** Scrap heaps, crates and a broken gear outside the doors. */
    private static void yard(Builder b, Plot p) {
        for (int u = -8; u <= 8; u++) {
            for (int v = 10; v <= 13; v++) {
                if (Math.abs(u) <= 2) continue;
                int x = p.x(u, v), z = p.z(u, v);
                if (!b.cluster(x, p.y, z, 0.25, 1.6, 94)) continue;
                double o = b.noise(x, p.y, z, 1.4, 95);
                Material m = o < 0.3 ? WAXED_EXPOSED_COPPER : o < 0.5 ? IRON_BARS : o < 0.7 ? BARREL : o < 0.85 ? GRAVEL : WAXED_COPPER_GRATE;
                p.set(u, 1, v, m);
                if (o < 0.3 && b.chance(0.4)) p.set(u, 2, v, WAXED_EXPOSED_CUT_COPPER_SLAB);
            }
        }
        gear(p, -6, 0, 12, 1.5, false, WAXED_WEATHERED_COPPER, WAXED_WEATHERED_CUT_COPPER);
        for (int u = -8; u <= -4; u++) p.set(u, 0, 12, Generators.ground(b, p.x(u, 12), p.y, p.z(u, 12)));
        p.set(4, 1, 11, POLISHED_DIORITE);
        p.set(4, 2, 11, IRON_BARS);
        p.lantern(4, 3, 11, WAXED_COPPER_LANTERN, false);
    }
}
