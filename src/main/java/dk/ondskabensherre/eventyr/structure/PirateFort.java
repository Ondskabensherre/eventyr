package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable;

import static org.bukkit.Material.*;

/**
 * Saltfang Hold, a pirate fort on the shore. The plan turns so its sea wall faces the open water: a crenellated
 * curtain wall with round seaward bastions and cannons, a land gate under black flags and skull pikes, a timber
 * crow's-nest tower, the captain's two-storey house, barracks, a barred brig and a powder room. A plank pier runs from
 * the sea gate out over the water to a moored sloop with a sealed hold. Somewhere on the beach a red X marks where
 * the crew buried its share. Without water nearby the sloop lies beached in the sand.
 */
final class PirateFort {

    private PirateFort() {}

    static void saltfangHold(Builder b, int cx, int y, int cz, int reach) {
        int rot = seaSide(b, cx, cz);
        Plot p = new Plot(b, cx, y, cz, rot);
        int dockY = Math.max(Sites.SEA_LEVEL + 1, Math.min(y, Sites.SEA_LEVEL + 2));

        // courtyard: level, trodden ground with paths
        for (int u = -11; u <= 11; u++) {
            for (int v = -13; v <= 3; v++) {
                Material top = b.cluster(p.x(u, v), y, p.z(u, v), 0.35, 2.5, 21) ? GRAVEL
                        : b.cluster(p.x(u, v), y, p.z(u, v), 0.3, 2.0, 22) ? COARSE_DIRT : Generators.ground(b, p.x(u, v), y, p.z(u, v));
                if (top == GRASS_BLOCK || top == SAND && b.chance(0.3)) top = b.chance(0.5) ? COARSE_DIRT : SAND;
                p.footing(u, v, top, COBBLESTONE);
                p.clearColumn(u, v, 1, 14);
            }
        }
        for (int v = -12; v <= 2; v++) p.set(0, 0, v, v % 3 == 0 ? COBBLESTONE : DIRT_PATH);
        for (int u = -9; u <= 3; u++) p.set(u, 0, -4, (u & 3) == 0 ? COBBLESTONE : DIRT_PATH);

        curtain(b, p);
        gate(b, p);
        for (int s : new int[]{-1, 1}) {
            bastion(b, p, s * 10, 2);
            turret(b, p, s * 10, -12);
        }
        lookout(b, p, -6, -6);
        captainsHouse(b, p);
        barracks(b, p);
        brig(b, p);
        powderRoom(b, p);
        // cannons on the sea wall, aimed through the crenels
        for (int u : new int[]{-6, -3, 3, 6}) cannon(p, u, 5, 1, BlockFace.SOUTH, false);
        // cookfire with a spit and benches
        p.set(6, 1, -4, CAMPFIRE);
        p.set(5, 1, -4, SPRUCE_FENCE);
        p.set(7, 1, -4, SPRUCE_FENCE);
        p.set(5, 2, -4, SPRUCE_FENCE);
        p.set(7, 2, -4, SPRUCE_FENCE);
        p.axis(6, 2, -4, IRON_CHAIN, Axis.X);
        p.stairs(6, 1, -3, SPRUCE_STAIRS, BlockFace.SOUTH, false);
        p.stairs(6, 1, -5, SPRUCE_STAIRS, BlockFace.NORTH, false);
        p.facing(8, 1, -3, BARREL, BlockFace.UP);
        p.facing(9, 1, -3, BARREL, BlockFace.WEST);
        // lamp posts in the yard
        for (int[] l : new int[][]{{-3, -9}, {2, -9}, {-8, -4}}) {
            p.set(l[0], 1, l[1], SPRUCE_FENCE);
            p.set(l[0], 2, l[1], SPRUCE_FENCE);
            p.lantern(l[0], 3, l[1], LANTERN, false);
        }

        dock(b, p, dockY);
        sloop(b, p, dockY);
        buriedShare(b, p, reach);

        p.spawn(-2, 1, -7);
        p.spawn(-1, 1, -6);
        p.spawn(-9, 5, -5);
        p.spawn(6, dockY - y + 1, 13);
        p.spawn(6, 1, -8);
    }

    /** Turn the plan so local south faces the side with the most water at sea level; 0 if there is none. */
    private static int seaSide(Builder b, int cx, int cz) {
        int best = 0, bestCount = -1;
        for (int rot = 0; rot < 4; rot++) {
            BlockFace f = Builder.CARDINAL[(2 + rot) & 3];
            BlockFace side = Builder.CARDINAL[(3 + rot) & 3];
            int count = 0;
            for (int d = 10; d <= 22; d += 3) {
                for (int l = -6; l <= 6; l += 6) {
                    int x = cx + f.getModX() * d + side.getModX() * l, z = cz + f.getModZ() * d + side.getModZ() * l;
                    Material m = b.type(x, Sites.SEA_LEVEL, z);
                    if (m == WATER || m == KELP_PLANT || m == SEAGRASS || m == ICE) count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                best = rot;
            }
        }
        return best;
    }

    private static Material stone(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (h <= 1) return b.cluster(x, yy, z, 0.4, 2, 23) ? MOSSY_COBBLESTONE : COBBLESTONE;
        if (b.cluster(x, yy, z, 0.16, 2.6, 24)) return MOSSY_STONE_BRICKS;
        if (b.cluster(x, yy, z, 0.12, 2.2, 25)) return CRACKED_STONE_BRICKS;
        return STONE_BRICKS;
    }

    /** Curtain wall, 5 high, crenels on top, a plank wall walk inside on fence posts. */
    private static void curtain(Builder b, Plot p) {
        for (int u = -10; u <= 10; u++) {
            for (int v = -12; v <= 2; v++) {
                boolean edge = Math.abs(u) == 10 || v == -12 || v == 2;
                if (!edge) continue;
                for (int h = 1; h <= 5; h++) p.set(u, h, v, stone(b, p, u, h, v));
                if (((u + v) & 1) == 0) p.set(u, 6, v, stone(b, p, u, 6, v));
                // wall walk one cell inside
                int iu = u == -10 ? -9 : u == 10 ? 9 : u, iv = v == -12 ? -11 : v == 2 ? 1 : v;
                if (Math.abs(iu) <= 9 && iv >= -11 && iv <= 1) {
                    p.set(iu, 4, iv, SPRUCE_PLANKS);
                    if ((iu + iv) % 4 == 0) for (int h = 1; h <= 3; h++) p.set(iu, h, iv, SPRUCE_FENCE);
                }
            }
        }
        // a ladder up to the walk in the north-west corner (the bastions have their own)
        for (int h = 1; h <= 4; h++) {
            p.air(-8, h, -11);
            p.ladder(-8, h, -11, BlockFace.SOUTH);
        }
        // torches on the outside face of the sea wall
        for (int u = -8; u <= 8; u += 4) p.lantern(u, 3, 3, LANTERN, false);
    }

    /** Land gate: a timber-framed arch, raised portcullis, black flags and skulls on pikes outside. */
    private static void gate(Builder b, Plot p) {
        for (int u = -1; u <= 1; u++) for (int h = 1; h <= 3; h++) p.air(u, h, -12);
        for (int u = -2; u <= 2; u++) p.axis(u, 4, -12, DARK_OAK_LOG, Axis.X);
        for (int h = 1; h <= 3; h++) {
            p.axis(-2, h, -12, DARK_OAK_LOG, Axis.Y);
            p.axis(2, h, -12, DARK_OAK_LOG, Axis.Y);
        }
        for (int u = -1; u <= 1; u++) p.set(u, 3, -12, IRON_BARS);
        p.door(-1, 1, -11, SPRUCE_DOOR, BlockFace.NORTH, true);
        p.door(1, 1, -11, SPRUCE_DOOR, BlockFace.NORTH, true);
        p.banner(-3, 4, -13, BLACK_WALL_BANNER, BlockFace.NORTH);
        p.banner(3, 4, -13, BLACK_WALL_BANNER, BlockFace.NORTH);
        for (int s : new int[]{-1, 1}) {
            int u = s * 4;
            p.footing(u, -15, COARSE_DIRT, COBBLESTONE);
            p.set(u, 1, -15, SPRUCE_FENCE);
            p.set(u, 2, -15, SPRUCE_FENCE);
            p.rotated(u, 3, -15, SKELETON_SKULL, BlockFace.NORTH);
            p.footing(s * 2, -14, COARSE_DIRT, COBBLESTONE);
            p.set(s * 2, 1, -14, SPRUCE_FENCE);
            p.lantern(s * 2, 2, -14, LANTERN, false);
        }
        for (int v = -16; v <= -13; v++) p.footing(0, v, DIRT_PATH, DIRT);
        // the sea gate toward the pier
        for (int u = -1; u <= 1; u++) for (int h = 1; h <= 3; h++) p.air(u, h, 2);
        for (int u = -1; u <= 1; u++) p.set(u, 4, 2, DARK_OAK_PLANKS);
    }

    /** Round seaward bastion: a doorway from the yard, a floor level with the wall walk, a ladder to the cannon deck. */
    private static void bastion(Builder b, Plot p, int bu, int bv) {
        for (int du = -3; du <= 3; du++) {
            for (int dv = -3; dv <= 3; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > 3.3) continue;
                int u = bu + du, v = bv + dv;
                p.footing(u, v, COBBLESTONE, COBBLESTONE);
                for (int h = 1; h <= 7; h++) {
                    if (d > 2.3) p.set(u, h, v, stone(b, p, u, h, v));
                    else if (h == 4 || h == 7) p.set(u, h, v, SPRUCE_PLANKS);
                    else p.air(u, h, v);
                }
                if (d > 2.3 && ((du + dv) & 1) == 0) p.set(u, 8, v, stone(b, p, u, 8, v));
            }
        }
        int inner = bu > 0 ? -1 : 1;
        for (int h : new int[]{1, 2, 5, 6}) p.air(bu + inner * 3, h, bv - 1);
        p.set(bu + inner * 3, 4, bv - 1, SPRUCE_PLANKS);
        for (int h = 1; h <= 7; h++) p.ladder(bu, h, bv - 2, BlockFace.SOUTH);
        cannon(p, bu, 8, bv + 1, BlockFace.SOUTH, true);
        p.hang(bu + inner, 7, bv, 1, IRON_CHAIN, LANTERN);
        p.hang(bu + inner, 4, bv, 0, IRON_CHAIN, LANTERN);
        // a stack of shot
        p.set(bu - inner, 8, bv - 1, COAL_BLOCK);
        p.slab(bu - inner, 9, bv - 1, BLACKSTONE_SLAB, false);
    }

    /** Square landward turret with a lantern. */
    private static void turret(Builder b, Plot p, int tu, int tv) {
        for (int du = -1; du <= 1; du++) {
            for (int dv = -1; dv <= 1; dv++) {
                int u = tu + du, v = tv + dv;
                p.footing(u, v, COBBLESTONE, COBBLESTONE);
                for (int h = 1; h <= 7; h++) p.set(u, h, v, stone(b, p, u, h, v));
                if ((du + dv & 1) == 0) p.set(u, 8, v, stone(b, p, u, 8, v));
            }
        }
        p.lantern(tu, 8, tv, LANTERN, false);
        p.banner(tu, 6, tv + (tv < 0 ? -2 : 2), BLACK_WALL_BANNER, tv < 0 ? BlockFace.NORTH : BlockFace.SOUTH);
    }

    /** A ship's cannon: two blocks of dark barrel on a carriage with trapdoor wheels. */
    private static void cannon(Plot p, int u, int h, int v, BlockFace aim, boolean breech) {
        int du = aim.getModX(), dv = aim.getModZ();
        Axis along = du != 0 ? Axis.X : Axis.Z;
        p.axis(u, h, v, POLISHED_BASALT, along);
        p.axis(u + du, h, v + dv, POLISHED_BASALT, along);
        if (breech) p.slab(u - du, h, v - dv, POLISHED_BLACKSTONE_SLAB, false);
        BlockFace left = Builder.CARDINAL[(indexOf(aim) + 3) & 3];
        p.trapdoor(u + left.getModX(), h, v + left.getModZ(), DARK_OAK_TRAPDOOR, left.getOppositeFace(), false, true);
        p.trapdoor(u - left.getModX(), h, v - left.getModZ(), DARK_OAK_TRAPDOOR, left, false, true);
    }

    private static int indexOf(BlockFace f) {
        for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == f) return i;
        return 0;
    }

    /** Timber lookout: four legs, a ladder, a crow's nest with a railing and a black flag on a pole. */
    private static void lookout(Builder b, Plot p, int lu, int lv) {
        for (int du = 0; du <= 1; du++) for (int dv = 0; dv <= 1; dv++) for (int h = 1; h <= 11; h++)
            p.axis(lu + du, h, lv + dv, SPRUCE_LOG, Axis.Y);
        for (int du = -1; du <= 2; du++) {
            for (int dv = -1; dv <= 2; dv++) {
                p.set(lu + du, 12, lv + dv, SPRUCE_PLANKS);
                boolean rim = du == -1 || du == 2 || dv == -1 || dv == 2;
                if (rim) p.set(lu + du, 13, lv + dv, SPRUCE_FENCE);
            }
        }
        for (int h = 1; h <= 12; h++) p.ladder(lu - 1, h, lv, BlockFace.WEST);
        p.air(lu - 1, 12, lv);
        p.ladder(lu - 1, 12, lv, BlockFace.WEST);
        p.air(lu - 1, 13, lv);
        for (int h = 13; h <= 16; h++) p.set(lu + 1, h, lv + 1, SPRUCE_FENCE);
        p.rotated(lu + 1, 17, lv + 1, BLACK_BANNER, BlockFace.SOUTH);
        p.lantern(lu, 13, lv + 1, LANTERN, false);
    }

    /** The captain's house: stone ground floor, timber upper floor, gable roof; the captain's chest upstairs. */
    private static void captainsHouse(Builder b, Plot p) {
        int u1 = 3, u2 = 9, v1 = -11, v2 = -6;
        for (int u = u1; u <= u2; u++) {
            for (int v = v1; v <= v2; v++) {
                boolean edge = u == u1 || u == u2 || v == v1 || v == v2;
                boolean corner = (u == u1 || u == u2) && (v == v1 || v == v2);
                p.set(u, 0, v, edge ? COBBLESTONE : SPRUCE_PLANKS);
                for (int h = 1; h <= 7; h++) {
                    if (!edge) {
                        p.set(u, h, v, h == 4 ? SPRUCE_PLANKS : AIR);
                        continue;
                    }
                    if (corner) p.axis(u, h, v, DARK_OAK_LOG, Axis.Y);
                    else if (h <= 3) p.set(u, h, v, stone(b, p, u, h, v));
                    else if (h == 4) p.axis(u, h, v, DARK_OAK_LOG, u == u1 || u == u2 ? Axis.Z : Axis.X);
                    else p.set(u, h, v, (h == 6 && (u + v & 1) == 0) ? GLASS_PANE : WHITE_TERRACOTTA);
                }
            }
        }
        // gable roof, ridge along u, with filled gable ends
        for (int k = 0; v1 - 1 + k < v2 + 1 - k; k++) {
            for (int u = u1 - 1; u <= u2 + 1; u++) {
                p.stairs(u, 7 + k, v1 - 1 + k, DARK_OAK_STAIRS, BlockFace.SOUTH, false);
                p.stairs(u, 7 + k, v2 + 1 - k, DARK_OAK_STAIRS, BlockFace.NORTH, false);
            }
            for (int v = v1 + k; v <= v2 - k; v++) {
                p.set(u1, 7 + k, v, WHITE_TERRACOTTA);
                p.set(u2, 7 + k, v, WHITE_TERRACOTTA);
            }
        }
        // door, windows, lights
        p.door(u1, 1, -8, SPRUCE_DOOR, BlockFace.WEST, false);
        p.set(u2, 2, -9, GLASS_PANE);
        p.set(6, 2, v2, GLASS_PANE);
        p.set(u1 - 1, 1, -10, SPRUCE_FENCE);
        p.lantern(u1 - 1, 2, -10, LANTERN, false);
        p.hang(6, 4, -8, 1, IRON_CHAIN, LANTERN);
        p.hang(6, 10, -8, 2, IRON_CHAIN, LANTERN);
        // ground floor: chart table, rum barrels, a stove
        p.set(5, 1, -10, CARTOGRAPHY_TABLE);
        p.stairs(5, 1, -9, SPRUCE_STAIRS, BlockFace.NORTH, false);
        p.facing(8, 1, -10, BARREL, BlockFace.UP);
        p.facing(8, 2, -10, BARREL, BlockFace.WEST);
        p.facing(8, 1, -9, BARREL, BlockFace.WEST);
        p.lit(8, 1, -7, SMOKER, false);
        p.set(4, 1, -7, CRAFTING_TABLE);
        // ladder to the upper floor
        for (int h = 1; h <= 4; h++) p.ladder(4, h, -10, BlockFace.SOUTH);
        p.air(4, 4, -10);
        p.ladder(4, 4, -10, BlockFace.SOUTH);
        // upper floor: bed, books, the captain's chest and his wardrobe
        p.bed(7, 5, -8, RED_BED, BlockFace.EAST);
        p.set(8, 5, -10, BOOKSHELF);
        p.set(7, 5, -10, BOOKSHELF);
        p.chest(8, 5, -7, BlockFace.WEST);
        p.set(5, 5, -7, RED_CARPET);
        p.set(5, 5, -8, RED_CARPET);
        p.set(6, 5, -7, RED_CARPET);
        p.candles(7, 6, -10, WHITE_CANDLE, 3);
        p.set(4, 5, -7, LOOM);
    }

    /** Barracks lean-to against the west wall: bunks, sea chests (barrels), a rack of oars. */
    private static void barracks(Builder b, Plot p) {
        for (int u = -9; u <= -4; u++) {
            for (int v = -11; v <= -8; v++) {
                p.set(u, 0, v, SPRUCE_PLANKS);
                boolean front = v == -8, side = u == -4;
                for (int h = 1; h <= 3; h++) {
                    if ((front || side) && (u == -4 || (u & 1) == 0)) p.axis(u, h, v, STRIPPED_SPRUCE_LOG, Axis.Y);
                    else if (side) p.set(u, h, v, SPRUCE_PLANKS);
                    else p.air(u, h, v);
                }
                p.slab(u, 4, v, SPRUCE_SLAB, false);
            }
        }
        p.bed(-9, 1, -10, WHITE_BED, BlockFace.NORTH);
        p.bed(-7, 1, -10, WHITE_BED, BlockFace.NORTH);
        p.facing(-8, 1, -11, BARREL, BlockFace.UP);
        p.facing(-6, 1, -11, BARREL, BlockFace.UP);
        p.facing(-5, 1, -11, BARREL, BlockFace.SOUTH);
        p.hang(-7, 4, -9, 0, IRON_CHAIN, LANTERN);
        p.set(-5, 1, -9, SPRUCE_FENCE);
        p.set(-5, 2, -9, SPRUCE_FENCE);
    }

    /** The brig: two cells behind iron bars, one with an old prisoner's bones. */
    private static void brig(Builder b, Plot p) {
        for (int u = -6; u <= -2; u++) {
            for (int v = -2; v <= 1; v++) {
                p.set(u, 0, v, COBBLESTONE);
                boolean side = u == -6 || u == -2, front = v == -2, mid = u == -4;
                for (int h = 1; h <= 3; h++) {
                    if (front && !side && !mid) p.set(u, h, v, IRON_BARS);
                    else if (side || mid || front) p.set(u, h, v, stone(b, p, u, h, v));
                    else p.air(u, h, v);
                }
                p.slab(u, 4, v, COBBLESTONE_SLAB, false);
            }
        }
        p.door(-3, 1, -2, IRON_DOOR, BlockFace.NORTH, true);
        p.set(-5, 1, 0, BONE_BLOCK);
        p.rotated(-5, 2, 0, SKELETON_SKULL, BlockFace.NORTH);
        p.set(-5, 3, 1, COBWEB);
        p.set(-3, 1, 1, HAY_BLOCK);
        p.hang(-3, 4, 0, 0, IRON_CHAIN, SOUL_LANTERN);
        p.spawn(-3, 1, 0);
    }

    /** Powder room: a stone store behind an iron door worked by a lever, with kegs and two crates of blasting jelly. */
    private static void powderRoom(Builder b, Plot p) {
        for (int u = 2; u <= 6; u++) {
            for (int v = -2; v <= 1; v++) {
                boolean wall = v == -2 || u == 2 || u == 6;
                p.set(u, 0, v, STONE_BRICKS);
                for (int h = 1; h <= 3; h++) p.set(u, h, v, wall ? stone(b, p, u, h, v) : AIR);
                p.slab(u, 4, v, STONE_BRICK_SLAB, false);
            }
        }
        p.door(4, 1, -2, IRON_DOOR, BlockFace.NORTH, false);
        p.attached(3, 2, -3, LEVER, FaceAttachable.AttachedFace.WALL, BlockFace.NORTH);
        p.set(5, 1, 1, RED_WOOL);
        p.set(5, 1, 0, RED_WOOL);
        for (int[] k : new int[][]{{3, 1}, {4, 1}, {3, 0}, {5, -1}}) p.facing(k[0], 1, k[1], BARREL, BlockFace.UP);
        p.facing(3, 2, 1, BARREL, BlockFace.UP);
        p.hang(4, 4, -1, 0, IRON_CHAIN, LANTERN);
    }

    /** Plank pier on log piles from the sea gate out over the water, with steps if the fort stands higher. */
    private static void dock(Builder b, Plot p, int dockY) {
        int h = 0, want = dockY - p.y;
        for (int v = 3; v <= 20; v++) {
            boolean stepDown = h > want, stepUp = h < want;
            if (stepDown) h--;
            for (int u = -1; u <= 1; u++) {
                if (stepDown) p.stairs(u, h, v, SPRUCE_STAIRS, BlockFace.NORTH, false);
                else if (stepUp) p.stairs(u, h, v, SPRUCE_STAIRS, BlockFace.SOUTH, false);
                else p.set(u, h, v, SPRUCE_PLANKS);
                for (int k = 1; k <= 4; k++) if (!p.open(u, h + k, v)) p.air(u, h + k, v);
            }
            if (stepUp) h++;
            if (v % 3 == 0) {
                for (int u : new int[]{-2, 2}) {
                    for (int k = h; k > h - 24; k--) {
                        if (k < h && Builder.solidGround(p.type(u, k, v))) break;
                        p.axis(u, k, v, SPRUCE_LOG, Axis.Y);
                    }
                    p.set(u, h + 1, v, SPRUCE_FENCE);
                    if (v % 6 == 0) p.lantern(u, h + 2, v, LANTERN, false);
                }
            }
        }
        int end = 20;
        p.set(0, h + 1, end, POLISHED_DIORITE);
        p.axis(0, h + 2, end, IRON_CHAIN, Axis.Y);
        p.facing(-1, h + 1, end, BARREL, BlockFace.UP);
        p.set(1, h + 1, end - 1, COBWEB);
    }

    /**
     * A one-masted sloop moored east of the pier: pointed bow, stern cabin, one square sail on a yard, a gangplank,
     * and a sealed two-high hold under a hatch with the ship's chest.
     */
    private static void sloop(Builder b, Plot p, int dockY) {
        int h = dockY - p.y, cu = 6, v1 = 7, v2 = 19;
        for (int v = v1; v <= v2; v++) {
            int hw = v >= v2 - 1 ? 0 : v >= v2 - 3 ? 1 : 2;
            boolean hold = v >= v1 + 4 && v <= v2 - 4;
            for (int du = -hw - 1; du <= hw + 1; du++) {
                int u = cu + du;
                boolean side = Math.abs(du) == hw + 1 || v == v1;
                if (Math.abs(du) <= hw) p.set(u, h - 3, v, DARK_OAK_PLANKS);
                for (int k = -2; k <= 1; k++) {
                    if (side) p.set(u, h + k, v, k == 1 ? DARK_OAK_FENCE : DARK_OAK_PLANKS);
                    else if (k == 0) p.set(u, h, v, SPRUCE_PLANKS);
                    else if (k == 1) p.set(u, h + 1, v, AIR);
                    else p.set(u, h + k, v, hold ? AIR : DARK_OAK_PLANKS);
                }
            }
            if (hw == 0) p.set(cu, h + 1, v, DARK_OAK_FENCE);
        }
        p.set(cu, h, v2 + 1, DARK_OAK_FENCE);
        // stern cabin
        for (int du = -2; du <= 2; du++) {
            for (int v = v1 + 1; v <= v1 + 3; v++) {
                boolean wall = Math.abs(du) == 2 || v == v1 + 3;
                for (int k = 1; k <= 3; k++) p.set(cu + du, h + k, v, k == 3 ? DARK_OAK_SLAB : wall ? DARK_OAK_PLANKS : AIR);
            }
        }
        p.door(cu, h + 1, v1 + 3, SPRUCE_DOOR, BlockFace.SOUTH, false);
        p.set(cu - 1, h + 1, v1 + 1, CARTOGRAPHY_TABLE);
        p.facing(cu + 1, h + 1, v1 + 1, BARREL, BlockFace.UP);
        p.hang(cu, h + 3, v1 + 2, 0, IRON_CHAIN, LANTERN);
        p.set(cu + 2, h + 2, v1 + 2, GLASS_PANE);
        p.set(cu - 2, h + 2, v1 + 2, GLASS_PANE);
        // the hold under a hatch: barrels and the ship's chest
        p.trapdoor(cu, h, v1 + 4, SPRUCE_TRAPDOOR, BlockFace.SOUTH, true, false);
        p.ladder(cu, h - 1, v1 + 4, BlockFace.SOUTH);
        p.ladder(cu, h - 2, v1 + 4, BlockFace.SOUTH);
        p.chest(cu - 1, h - 2, v1 + 7, BlockFace.EAST);
        p.facing(cu + 1, h - 2, v1 + 7, BARREL, BlockFace.UP);
        p.facing(cu + 1, h - 2, v1 + 5, BARREL, BlockFace.UP);
        p.facing(cu - 1, h - 2, v1 + 5, BARREL, BlockFace.UP);
        p.lantern(cu, h - 2, v1 + 8, LANTERN, false);
        // mast, yard and sail
        int mv = v1 + 8;
        for (int k = 1; k <= 13; k++) p.axis(cu, h + k, mv, SPRUCE_LOG, Axis.Y);
        for (int du = -3; du <= 3; du++) if (du != 0) p.axis(cu + du, h + 12, mv, STRIPPED_SPRUCE_LOG, Axis.X);
        for (int k = 5; k <= 11; k++) {
            for (int du = -3; du <= 3; du++) {
                boolean torn = b.cluster(p.x(cu + du, mv + 1), p.y + h + k, p.z(cu + du, mv + 1), 0.12, 1.5, 26);
                if (!torn) p.set(cu + du, h + k, mv + 1, k == 8 ? BLACK_WOOL : WHITE_WOOL);
            }
        }
        p.set(cu, h + 14, mv, SPRUCE_FENCE);
        p.rotated(cu, h + 15, mv, BLACK_BANNER, BlockFace.SOUTH);
        // gangplank from the pier
        p.slab(2, h, 13, SPRUCE_SLAB, true);
        p.air(3, h + 1, 13);
    }

    /** A red X on the beach outside the wall, the crew's share three blocks under it. */
    private static void buriedShare(Builder b, Plot p, int reach) {
        int su = b.r.nextBoolean() ? -14 : 14, sv = b.between(-8, -2);
        if (Math.abs(su) + 2 > reach) su = Integer.signum(su) * (reach - 2);
        for (int d = -1; d <= 1; d++) {
            p.footing(su + d, sv + d, RED_SAND, SAND);
            p.footing(su + d, sv - d, RED_SAND, SAND);
            p.clearColumn(su + d, sv + d, 1, 3);
            p.clearColumn(su + d, sv - d, 1, 3);
        }
        p.set(su, 0, sv, RED_TERRACOTTA);
        p.set(su, -1, sv, SAND);
        p.set(su, -2, sv, GRAVEL);
        p.chest(su, -3, sv, BlockFace.NORTH);
        p.set(su, -4, sv, COBBLESTONE);
        p.set(su + 2, 1, sv + 1, SPRUCE_FENCE);
        p.rotated(su + 2, 2, sv + 1, SKELETON_SKULL, BlockFace.SOUTH);
    }
}
