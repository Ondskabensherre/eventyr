package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;

import static org.bukkit.Material.*;

/**
 * Ironvale Halt, an abandoned railway stop: a straight line through the land with sleepers and buffer stops, a
 * raised platform under a canopy with benches and a station bell, a two-storey station house (waiting room with a
 * hearth, ticket office behind bars, the stationmaster's room upstairs), a water tower, a signal post, a goods shed
 * with a crane, a siding with a loaded ore wagon, and a train that never left: engine with a smoking stack, tender,
 * and a boxcar with the strongbox still aboard.
 */
final class RailHalt {

    private RailHalt() {}

    static void ironvaleHalt(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int end = reach - 1;
        for (int u = -end; u <= end; u++) {
            for (int v = -14; v <= 9; v++) {
                boolean core = Math.abs(u) <= 19 || v >= 0 && v <= 4;
                if (!core) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material top = v >= 1 && v <= 3 || v >= 5 && v <= 7 && u >= -10 && u <= 13 ? GRAVEL
                        : b.cluster(x, y, z, 0.2, 2.2, 101) ? COARSE_DIRT : Generators.ground(b, x, y, z);
                p.footing(u, v, top, STONE);
                p.clearColumn(u, v, 1, v <= -5 && Math.abs(u) <= 9 ? 16 : 9);
            }
        }
        track(b, p, 2, -end, end);
        track(b, p, 6, -10, 13);
        platform(b, p);
        stationHouse(b, p);
        waterTower(b, p, 16, -8);
        signal(p, 18, 0);
        goodsShed(b, p, -19, -11);
        train(b, p);
        oreWagon(b, p, 5, 6);

        p.spawn(-6, 2, -3);
        p.spawn(6, 2, -2);
        p.spawn(0, 2, -10);
        p.spawn(1, 3, 2);
        p.spawn(12, 1, -4);
    }

    /** World rail shape for a straight run along local u. */
    private static Rail.Shape along(Plot p) {
        return p.axis(Axis.X) == Axis.X ? Rail.Shape.EAST_WEST : Rail.Shape.NORTH_SOUTH;
    }

    /** Ballast, sleepers crossing under the rail every other block, rails, and a buffer stop at both ends. */
    private static void track(Builder b, Plot p, int v, int u1, int u2) {
        for (int u = u1; u <= u2; u++) {
            p.set(u, 0, v - 1, b.cluster(p.x(u, v - 1), p.y, p.z(u, v - 1), 0.3, 2, 102) ? ANDESITE : GRAVEL);
            p.set(u, 0, v + 1, b.cluster(p.x(u, v + 1), p.y, p.z(u, v + 1), 0.3, 2, 102) ? ANDESITE : GRAVEL);
            if ((u & 1) == 0) {
                p.axis(u, 0, v - 1, STRIPPED_SPRUCE_LOG, Axis.Z);
                p.axis(u, 0, v, STRIPPED_SPRUCE_LOG, Axis.Z);
                p.axis(u, 0, v + 1, STRIPPED_SPRUCE_LOG, Axis.Z);
            } else p.set(u, 0, v, GRAVEL);
            if (u == u1 || u == u2) continue;
            BlockData rail = RAIL.createBlockData();
            if (rail instanceof Rail r) r.setShape(along(p));
            p.set(u, 1, v, rail);
        }
        for (int u : new int[]{u1, u2}) {
            p.set(u, 1, v - 1, DARK_OAK_FENCE);
            p.set(u, 1, v + 1, DARK_OAK_FENCE);
            for (int dv = -1; dv <= 1; dv++) p.axis(u, 2, v + dv, STRIPPED_DARK_OAK_LOG, Axis.Z);
            p.set(u, 1, v, RED_TERRACOTTA);
        }
    }

    /** Raised platform with an edge line, a canopy on posts, benches, lamps, the station bell and lost luggage. */
    private static void platform(Builder b, Plot p) {
        for (int u = -14; u <= 14; u++) {
            for (int v = -5; v <= -1; v++) {
                Material m = v == -1 ? POLISHED_ANDESITE : v == -2 ? YELLOW_TERRACOTTA : (u + v & 1) == 0 ? SMOOTH_STONE : STONE_BRICKS;
                p.set(u, 1, v, m);
                p.set(u, 0, v, STONE_BRICKS);
                if (v >= -4) p.slab(u, 5, v, DARK_OAK_SLAB, false);
            }
            p.stairs(u, 5, 0, SPRUCE_STAIRS, BlockFace.NORTH, false);
            p.stairs(u, 5, -5, SPRUCE_STAIRS, BlockFace.SOUTH, false);
        }
        for (int s : new int[]{-1, 1}) for (int v = -5; v <= -1; v++) p.stairs(s * 15, 1, v, STONE_BRICK_STAIRS, s < 0 ? BlockFace.EAST : BlockFace.WEST, false);
        for (int u = -12; u <= 12; u += 6) {
            for (int h = 2; h <= 4; h++) p.axis(u, h, -3, DARK_OAK_LOG, Axis.Y);
            p.hang(u + 3, 5, -3, 0, IRON_CHAIN, LANTERN);
            // benches between the posts, facing the line
            p.stairs(u + 1, 2, -4, SPRUCE_STAIRS, BlockFace.NORTH, false);
            p.stairs(u + 2, 2, -4, SPRUCE_STAIRS, BlockFace.NORTH, false);
            p.slab(u + 3, 2, -4, SPRUCE_SLAB, false);
        }
        p.bell(-9, 4, -2, BlockFace.SOUTH);
        // lost luggage: trunks (barrels), a hat box and the one chest nobody claimed
        p.facing(9, 2, -4, BARREL, BlockFace.UP);
        p.facing(10, 2, -4, BARREL, BlockFace.NORTH);
        p.facing(9, 3, -4, BARREL, BlockFace.EAST);
        p.chest(10, 2, -5, BlockFace.SOUTH);
        p.set(11, 2, -4, BROWN_WOOL);
        p.set(11, 3, -4, BROWN_CARPET);
        p.set(-13, 2, -2, FLOWER_POT);
    }

    private static Material tuff(Builder b, Plot p, int u, int h, int v) {
        if (h == 1) return POLISHED_TUFF;
        if (b.cluster(p.x(u, v), p.y + h, p.z(u, v), 0.12, 2, 103)) return TUFF;
        return TUFF_BRICKS;
    }

    /**
     * The station house behind the platform: tuff walls framed in spruce, a gable roof, a clock over the door.
     * Waiting room with a hearth to the west, the ticket office behind bars to the east, a stair to the
     * stationmaster's room under the roof.
     */
    private static void stationHouse(Builder b, Plot p) {
        int u1 = -8, u2 = 8, v1 = -13, v2 = -6;
        for (int u = u1; u <= u2; u++) {
            for (int v = v1; v <= v2; v++) {
                boolean edge = u == u1 || u == u2 || v == v1 || v == v2;
                boolean corner = (u == u1 || u == u2) && (v == v1 || v == v2);
                p.set(u, 1, v, edge ? POLISHED_TUFF : SPRUCE_PLANKS);
                for (int h = 2; h <= 9; h++) {
                    if (corner) p.axis(u, h, v, STRIPPED_SPRUCE_LOG, Axis.Y);
                    else if (edge) {
                        boolean window = (h == 3 || h == 4 || h == 7) && Math.floorMod(u + v, 3) == 0 && !(v == v2 && Math.abs(u) <= 1);
                        if (h == 5) p.axis(u, h, v, STRIPPED_SPRUCE_LOG, u == u1 || u == u2 ? Axis.Z : Axis.X);
                        else p.set(u, h, v, window ? GLASS_PANE : tuff(b, p, u, h, v));
                    } else if (h == 5) p.set(u, h, v, SPRUCE_PLANKS);
                    else p.air(u, h, v);
                }
            }
        }
        // gable roof, ridge along u
        for (int k = 0; v1 - 1 + k <= v2 + 1 - k; k++) {
            for (int u = u1 - 1; u <= u2 + 1; u++) {
                if (v1 - 1 + k == v2 + 1 - k) p.slab(u, 9 + k, v1 - 1 + k, DEEPSLATE_TILE_SLAB, false);
                else {
                    p.stairs(u, 9 + k, v1 - 1 + k, DEEPSLATE_TILE_STAIRS, BlockFace.SOUTH, false);
                    p.stairs(u, 9 + k, v2 + 1 - k, DEEPSLATE_TILE_STAIRS, BlockFace.NORTH, false);
                }
            }
            for (int v = v1 + k; v <= v2 - k; v++) {
                p.set(u1, 9 + k, v, SPRUCE_PLANKS);
                p.set(u2, 9 + k, v, SPRUCE_PLANKS);
            }
        }
        // front doors and the clock above them
        p.door(-1, 2, v2, SPRUCE_DOOR, BlockFace.SOUTH, false);
        p.door(1, 2, v2, SPRUCE_DOOR, BlockFace.SOUTH, false);
        p.air(0, 2, v2);
        p.air(0, 3, v2);
        p.set(0, 4, v2, STRIPPED_SPRUCE_LOG);
        for (int du = -1; du <= 1; du++) for (int dh = -1; dh <= 1; dh++) p.set(du, 7 + dh, v2, du == 0 && dh == 0 ? BLACK_CONCRETE : SMOOTH_QUARTZ);
        p.set(0, 8, v2, BLACK_CONCRETE);
        p.set(1, 7, v2, BLACK_CONCRETE);
        p.lantern(-3, 2, v2 + 1, LANTERN, false);
        p.lantern(3, 2, v2 + 1, LANTERN, false);
        for (int s : new int[]{-3, 3}) p.set(s, 1, v2 + 1, POLISHED_ANDESITE);

        // waiting room (west): benches, a brick hearth, the chimney outside the north wall
        for (int v = -11; v <= -8; v++) p.stairs(-6, 2, v, SPRUCE_STAIRS, BlockFace.WEST, false);
        p.stairs(-4, 2, -10, SPRUCE_STAIRS, BlockFace.EAST, false);
        p.stairs(-4, 2, -9, SPRUCE_STAIRS, BlockFace.EAST, false);
        p.set(-3, 2, v1 + 1, CAMPFIRE);
        p.set(-4, 2, v1 + 1, BRICKS);
        p.set(-2, 2, v1 + 1, BRICKS);
        for (int u = -4; u <= -2; u++) p.set(u, 3, v1 + 1, BRICKS);
        p.slab(-3, 4, v1 + 1, BRICK_SLAB, false);
        for (int h = 1; h <= 15; h++) p.set(-3, h, v1 - 1, h == 15 ? CAMPFIRE : BRICKS);
        p.set(-5, 2, -7, FLOWER_POT);
        p.hang(-4, 5, -9, 1, IRON_CHAIN, LANTERN);
        // the barred ticket counter (east)
        for (int v = -12; v <= -7; v++) {
            for (int h = 2; h <= 4; h++) p.set(2, h, v, h == 3 && (v == -10 || v == -8) ? IRON_BARS : SPRUCE_PLANKS);
        }
        p.air(2, 2, -11);
        p.air(2, 3, -11);
        p.slab(1, 3, -10, SPRUCE_SLAB, true);
        p.slab(1, 3, -8, SPRUCE_SLAB, true);
        p.set(7, 2, -12, BOOKSHELF);
        p.set(7, 3, -12, BOOKSHELF);
        p.set(4, 2, -9, CARTOGRAPHY_TABLE);
        p.stairs(4, 2, -8, SPRUCE_STAIRS, BlockFace.NORTH, false);
        p.facing(7, 2, -7, BARREL, BlockFace.WEST);
        p.hang(5, 5, -10, 1, IRON_CHAIN, LANTERN);
        // stair up along the north wall of the office
        for (int k = 0; k < 4; k++) {
            int u = 3 + k;
            p.stairs(u, 2 + k, -12, SPRUCE_STAIRS, BlockFace.EAST, false);
            for (int h = 2; h < 2 + k; h++) p.set(u, h, -12, SPRUCE_PLANKS);
            if (k >= 1 && k <= 2) p.air(u, 5, -12);
        }
        // stationmaster's room
        p.bed(-6, 6, -11, BLUE_BED, BlockFace.NORTH);
        p.chest(-6, 6, -8, BlockFace.EAST);
        p.slab(-2, 6, -12, SPRUCE_SLAB, true);
        p.slab(-1, 6, -12, SPRUCE_SLAB, true);
        p.candles(-2, 7, -12, CANDLE, 2);
        p.stairs(-1, 6, -11, SPRUCE_STAIRS, BlockFace.NORTH, false);
        p.set(0, 6, -9, GREEN_CARPET);
        p.set(-1, 6, -9, GREEN_CARPET);
        p.set(0, 6, -10, GREEN_CARPET);
        p.hang(0, 13, -9, 3, IRON_CHAIN, LANTERN);
    }

    /** Water tower: four log legs, a ladder up the back, a banded plank tank full of water, a spout over the line. */
    private static void waterTower(Builder b, Plot p, int tu, int tv) {
        for (int du : new int[]{-1, 1}) for (int dv : new int[]{-1, 1}) for (int h = 1; h <= 6; h++)
            p.axis(tu + du, h, tv + dv, SPRUCE_LOG, Axis.Y);
        for (int h = 1; h <= 6; h++) p.axis(tu, h, tv - 2, SPRUCE_LOG, Axis.Y);
        for (int du = -2; du <= 2; du++) {
            for (int dv = -2; dv <= 2; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > 2.5) continue;
                p.set(tu + du, 7, tv + dv, SPRUCE_PLANKS);
                for (int h = 8; h <= 11; h++) {
                    if (d > 1.5) p.set(tu + du, h, tv + dv, h == 9 ? STRIPPED_SPRUCE_WOOD : SPRUCE_PLANKS);
                    else p.set(tu + du, h, tv + dv, WATER);
                }
                p.slab(tu + du, 12, tv + dv, SPRUCE_SLAB, false);
            }
        }
        for (int h = 1; h <= 12; h++) p.ladder(tu, h, tv - 3, BlockFace.NORTH);
        for (int v = tv + 3; v <= 0; v++) p.axis(tu, 9, v, IRON_CHAIN, Axis.Z);
        p.axis(tu, 8, 0, IRON_CHAIN, Axis.Y);
    }

    /** Signal post: a pole, a torch that keeps the red lamp lit, a crossarm. */
    private static void signal(Plot p, int u, int v) {
        for (int h = 1; h <= 5; h++) p.set(u, h, v, DARK_OAK_FENCE);
        p.set(u, 6, v, REDSTONE_TORCH);
        p.lit(u, 7, v, REDSTONE_LAMP, true);
        p.set(u, 8, v, DARK_OAK_SLAB);
        p.axis(u - 1, 5, v, STRIPPED_DARK_OAK_LOG, Axis.X);
        p.axis(u + 1, 5, v, STRIPPED_DARK_OAK_LOG, Axis.X);
    }

    /** Goods shed: open-fronted, crates and sacks, a coal heap, a jib crane with a hook. */
    private static void goodsShed(Builder b, Plot p, int u0, int v0) {
        for (int du = 0; du <= 5; du++) {
            for (int dv = 0; dv <= 4; dv++) {
                int u = u0 + du, v = v0 + dv;
                boolean post = (du == 0 || du == 5) && (dv == 0 || dv == 4);
                boolean back = dv == 0;
                p.set(u, 0, v, SPRUCE_PLANKS);
                for (int h = 1; h <= 4; h++) {
                    if (post) p.axis(u, h, v, SPRUCE_LOG, Axis.Y);
                    else if (back) p.set(u, h, v, SPRUCE_PLANKS);
                }
                p.slab(u, 5, v, SPRUCE_SLAB, dv < 2);
            }
        }
        for (int du = 1; du <= 4; du++) {
            p.facing(u0 + du, 1, v0 + 1, BARREL, Builder.CARDINAL[(du * 3) & 3]);
            if (du % 2 == 1) p.facing(u0 + du, 2, v0 + 1, BARREL, BlockFace.UP);
        }
        p.set(u0 + 2, 1, v0 + 3, BROWN_WOOL);
        p.set(u0 + 3, 1, v0 + 3, WHITE_WOOL);
        p.set(u0 + 1, 1, v0 + 2, COAL_BLOCK);
        p.slab(u0 + 1, 2, v0 + 2, BLACKSTONE_SLAB, false);
        p.hang(u0 + 3, 5, v0 + 2, 0, IRON_CHAIN, LANTERN);
        // jib crane by the line
        int cu = u0 + 2, cv = v0 + 7;
        for (int h = 1; h <= 6; h++) p.axis(cu, h, cv, SPRUCE_LOG, Axis.Y);
        for (int dv = 1; dv <= 2; dv++) p.axis(cu, 6, cv + dv, STRIPPED_SPRUCE_LOG, Axis.Z);
        p.axis(cu, 5, cv + 2, IRON_CHAIN, Axis.Y);
        p.axis(cu, 4, cv + 2, IRON_CHAIN, Axis.Y);
        p.set(cu, 3, cv + 2, IRON_BARS);
    }

    /** The stopped train on the main line: engine, tender and boxcar, westbound. */
    private static void train(Builder b, Plot p) {
        engine(b, p, -16);
        tender(p, -6);
        p.axis(-3, 2, 2, IRON_CHAIN, Axis.X);
        boxcar(b, p, -2);
    }

    private static void wheels(Plot p, int u1, int u2) {
        for (int u = u1; u <= u2; u++) {
            p.set(u, 1, 2, u == u1 || u == u2 ? DARK_OAK_PLANKS : POLISHED_BLACKSTONE);
            if ((u - u1) % 2 == 0) {
                p.trapdoor(u, 1, 1, DARK_OAK_TRAPDOOR, BlockFace.NORTH, false, true);
                p.trapdoor(u, 1, 3, DARK_OAK_TRAPDOOR, BlockFace.SOUTH, false, true);
            }
        }
    }

    /**
     * The engine: a black boiler with brass bands, smokebox and headlamp at the front, a cow-catcher, a stack that
     * still smokes, a steam dome and a cab with the firebox.
     */
    private static void engine(Builder b, Plot p, int u0) {
        wheels(p, u0, u0 + 9);
        for (int u = u0; u <= u0 + 6; u++) {
            for (int dv = -1; dv <= 1; dv++) {
                for (int dh = -1; dh <= 1; dh++) {
                    if (Math.abs(dv) + Math.abs(dh) == 2) continue;
                    boolean band = (u - u0) % 3 == 1;
                    p.set(u, 3 + dh, 2 + dv, u == u0 ? POLISHED_BLACKSTONE : band ? WAXED_CUT_COPPER : BLACK_CONCRETE);
                }
            }
            p.slab(u, 2, 1, POLISHED_BLACKSTONE_SLAB, true);
            p.slab(u, 2, 3, POLISHED_BLACKSTONE_SLAB, true);
        }
        p.lit(u0 - 1, 3, 2, REDSTONE_LAMP, false);
        p.set(u0 - 1, 4, 2, LANTERN);
        for (int dv = 1; dv <= 3; dv++) p.stairs(u0 - 1, 1, dv, POLISHED_BLACKSTONE_STAIRS, BlockFace.EAST, false);
        p.set(u0 - 1, 2, 2, IRON_BARS);
        // stack, dome, whistle
        p.set(u0 + 1, 5, 2, POLISHED_BLACKSTONE_WALL);
        p.set(u0 + 1, 6, 2, POLISHED_BLACKSTONE_WALL);
        p.set(u0 + 1, 7, 2, CAMPFIRE);
        p.set(u0 + 4, 5, 2, WAXED_COPPER_BLOCK);
        p.set(u0 + 6, 5, 2, LIGHTNING_ROD);
        // cab
        for (int u = u0 + 7; u <= u0 + 9; u++) {
            for (int dv = -1; dv <= 1; dv++) {
                for (int h = 2; h <= 5; h++) {
                    boolean wall = u == u0 + 9 || Math.abs(dv) == 1;
                    boolean window = h == 4 && wall && (u == u0 + 8 || dv == 0);
                    if (wall && !(h <= 3 && u == u0 + 8 && Math.abs(dv) == 1)) p.set(u, h, 2 + dv, window ? GLASS_PANE : DARK_OAK_PLANKS);
                    else p.air(u, h, 2 + dv);
                }
                p.slab(u, 6, 2 + dv, DARK_OAK_SLAB, false);
            }
        }
        p.lit(u0 + 7, 2, 2, FURNACE, false);
        p.set(u0 + 7, 3, 2, BLACK_CONCRETE);
        p.attached(u0 + 8, 3, 2, LEVER, org.bukkit.block.data.FaceAttachable.AttachedFace.WALL, BlockFace.WEST);
        p.hang(u0 + 8, 6, 2, 0, IRON_CHAIN, LANTERN);
    }

    private static void tender(Plot p, int u0) {
        wheels(p, u0, u0 + 2);
        for (int u = u0; u <= u0 + 2; u++) {
            for (int dv = -1; dv <= 1; dv++) {
                p.set(u, 2, 2 + dv, DARK_OAK_PLANKS);
                p.set(u, 3, 2 + dv, Math.abs(dv) == 1 || u != u0 + 1 ? DARK_OAK_PLANKS : COAL_BLOCK);
                p.set(u, 4, 2 + dv, COAL_BLOCK);
            }
        }
        p.slab(u0 + 1, 5, 2, BLACKSTONE_SLAB, false);
    }

    /** Boxcar with a sliding door open toward the platform; inside, sacks, hay and the strongbox. */
    private static void boxcar(Builder b, Plot p, int u0) {
        wheels(p, u0, u0 + 6);
        for (int u = u0; u <= u0 + 6; u++) {
            for (int dv = -1; dv <= 1; dv++) {
                p.set(u, 2, 2 + dv, SPRUCE_PLANKS);
                for (int h = 3; h <= 5; h++) {
                    boolean wall = u == u0 || u == u0 + 6 || Math.abs(dv) == 1;
                    boolean frame = (u == u0 || u == u0 + 6 || u == u0 + 3) && Math.abs(dv) == 1;
                    boolean door = dv == -1 && (u == u0 + 2 || u == u0 + 3 || u == u0 + 4) && h <= 4;
                    if (door) p.air(u, h, 2 + dv);
                    else if (frame) p.axis(u, h, 2 + dv, STRIPPED_DARK_OAK_LOG, Axis.Y);
                    else if (wall) p.set(u, h, 2 + dv, h == 5 ? DARK_OAK_PLANKS : RED_TERRACOTTA);
                    else p.air(u, h, 2 + dv);
                }
                p.slab(u, 6, 2 + dv, DARK_OAK_SLAB, false);
            }
        }
        p.chest(u0 + 5, 3, 2, BlockFace.WEST);
        p.axis(u0 + 1, 3, 2, HAY_BLOCK, Axis.X);
        p.set(u0 + 1, 4, 2, BROWN_WOOL);
        p.facing(u0 + 5, 3, 3, BARREL, BlockFace.UP);
        p.set(u0 + 3, 3, 3, WHITE_WOOL);
        p.hang(u0 + 3, 6, 2, 0, IRON_CHAIN, LANTERN);
        // a plank laid from the platform edge to the door
        for (int u = u0 + 2; u <= u0 + 4; u++) p.slab(u, 2, 0, SPRUCE_SLAB, false);
    }

    /** An open ore wagon on the siding, heaped with coal and raw copper. */
    private static void oreWagon(Builder b, Plot p, int u0, int v) {
        for (int u = u0; u <= u0 + 4; u++) {
            for (int dv = -1; dv <= 1; dv++) {
                boolean wall = u == u0 || u == u0 + 4 || Math.abs(dv) == 1;
                p.set(u, 2, v + dv, POLISHED_DIORITE);
                p.set(u, 3, v + dv, wall ? WAXED_EXPOSED_CUT_COPPER : b.chance(0.6) ? COAL_BLOCK : TERRACOTTA);
                if (!wall && b.chance(0.5)) p.set(u, 4, v + dv, b.chance(0.5) ? COAL_BLOCK : GRANITE);
            }
            if ((u - u0) % 2 == 0) {
                p.trapdoor(u, 1, v - 1, DARK_OAK_TRAPDOOR, BlockFace.NORTH, false, true);
                p.trapdoor(u, 1, v + 1, DARK_OAK_TRAPDOOR, BlockFace.SOUTH, false, true);
            }
        }
    }
}
