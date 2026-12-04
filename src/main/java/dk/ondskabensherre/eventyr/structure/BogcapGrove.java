package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import static org.bukkit.Material.*;

/**
 * Mooncap Hollow, the bogcaps' village: giant mushrooms hollowed into homes around a fairy ring. The elder's tall
 * red cap has two rooms in the stem and an attic under the cap lit by shroomlights, with the elder's brewing and
 * chest; a trapdoor under her rug opens the root cellar. Four squat brown caps, a spore cauldron on a mossy ring,
 * stepping stones, toadstools and fireflies fill the rest.
 */
final class BogcapGrove {

    private BogcapGrove() {}

    static void mooncapHollow(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int rad = Math.min(15, reach - 2);
        for (int u = -rad; u <= rad; u++) {
            for (int v = -rad; v <= rad; v++) {
                if (u * u + v * v > rad * rad) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material top = b.cluster(x, y, z, 0.35, 2.6, 121) ? MYCELIUM : b.cluster(x, y, z, 0.3, 2.2, 122) ? PODZOL
                        : b.cluster(x, y, z, 0.15, 2.0, 123) ? MOSS_BLOCK : Generators.ground(b, x, y, z);
                if (top == WATER || top == GRASS_BLOCK && b.chance(0.5)) top = MOSS_BLOCK;
                p.footing(u, v, top, DIRT);
                p.clearColumn(u, v, 1, 20);
            }
        }
        elderCap(b, p, 0, -6);
        int k = 0;
        for (int[] h : new int[][]{{-9, 2}, {8, 1}, {-6, 9}, {7, 9}}) squatCap(b, p, h[0], h[1], k++ == 1);
        fairyRing(b, p, 0, 4);
        // toadstools, stepping stones, fireflies, mushrooms on dark soil
        for (int u = -rad + 1; u <= rad - 1; u++) {
            for (int v = -rad + 1; v <= rad - 1; v++) {
                if (u * u + v * v > (rad - 1) * (rad - 1) || !p.open(u, 1, v)) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material ground = p.type(u, 0, v);
                if (b.cluster(x, y, z, 0.03, 1.2, 124) && u * u + v * v > 36) toadstool(b, p, u, v);
                else if ((ground == MYCELIUM || ground == PODZOL) && b.cluster(x, y + 1, z, 0.15, 1.5, 125))
                    p.set(u, 1, v, b.chance(0.5) ? RED_MUSHROOM : BROWN_MUSHROOM);
                else if (b.cluster(x, y + 1, z, 0.04, 1.5, 126)) p.set(u, 1, v, FIREFLY_BUSH);
                else if (b.cluster(x, y + 1, z, 0.2, 1.8, 127)) p.set(u, 1, v, b.chance(0.5) ? FERN : SHORT_GRASS);
            }
        }
        for (int v = 1; v <= rad - 1; v += 2) p.set(v % 4 == 1 ? 0 : 1, 0, v + 4 > rad ? rad - 1 : v, MOSSY_COBBLESTONE);

        p.spawn(0, 1, -6);
        p.spawn(-4, 1, 4);
        p.spawn(4, 1, 4);
        p.spawn(0, 1, 10);
    }

    /** A dome of {@code m}: a shell, hollow inside, flattened by {@code squash}; spots of stem block and lamps. */
    private static void cap(Builder b, Plot p, int u0, int h0, int v0, double r, double squash, Material m, boolean hollow) {
        int ir = (int) Math.ceil(r);
        for (int du = -ir - 1; du <= ir + 1; du++) {
            for (int dv = -ir - 1; dv <= ir + 1; dv++) {
                for (int dh = 0; dh <= ir; dh++) {
                    double q = Math.sqrt(du * du + dv * dv + (dh / squash) * (dh / squash));
                    if (q > r + 0.5) continue;
                    int u = u0 + du, v = v0 + dv, h = h0 + dh;
                    boolean shell = q > r - 0.7 || dh == 0 && q > r - 1.6;
                    if (shell) {
                        boolean spot = m == RED_MUSHROOM_BLOCK && b.cluster(p.x(u, v), p.y + h, p.z(u, v), 0.1, 1.2, 128);
                        p.set(u, h, v, spot ? MUSHROOM_STEM : m);
                    } else if (hollow) p.air(u, h, v);
                    else p.set(u, h, v, m);
                }
            }
        }
    }

    /** Hollow stem: a ring of stem blocks with a door gap and round windows. */
    private static void stem(Plot p, int u0, int v0, double r, int h1, int h2, BlockFace door) {
        int ir = (int) Math.ceil(r);
        for (int du = -ir; du <= ir; du++) {
            for (int dv = -ir; dv <= ir; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > r + 0.5) continue;
                for (int h = h1; h <= h2; h++) {
                    if (d > r - 0.5) p.set(u0 + du, h, v0 + dv, (h == 3 || h == 7) && dv == 0 ? GLASS_PANE : MUSHROOM_STEM);
                    else p.air(u0 + du, h, v0 + dv);
                }
                p.set(u0 + du, h1 - 1, v0 + dv, d > r - 0.5 ? MUSHROOM_STEM : SPRUCE_PLANKS);
            }
        }
        int dr = (int) Math.round(r);
        int dx = door.getModX() * dr, dz = door.getModZ() * dr;
        p.door(u0 + dx, h1, v0 + dz, SPRUCE_DOOR, door, false);
        p.set(u0 + dx + door.getModX(), h1 - 1, v0 + dz + door.getModZ(), MOSSY_COBBLESTONE);
    }

    /**
     * The elder's red cap: a tall stem with two rooms (hearth and kitchen below, bunks above) and a ladder, the attic
     * under the dome with shroomlights, a brewing corner and her chest; a hatch under the rug to the root cellar.
     */
    private static void elderCap(Builder b, Plot p, int u0, int v0) {
        stem(p, u0, v0, 2.6, 1, 9, BlockFace.SOUTH);
        // floors
        for (int du = -2; du <= 2; du++) for (int dv = -2; dv <= 2; dv++) if (du * du + dv * dv <= 4.5) p.set(u0 + du, 5, v0 + dv, SPRUCE_PLANKS);
        cap(b, p, u0, 10, v0, 6.5, 0.75, RED_MUSHROOM_BLOCK, true);
        for (int du = -5; du <= 5; du++) for (int dv = -5; dv <= 5; dv++) if (du * du + dv * dv <= 30) p.set(u0 + du, 10, v0 + dv, du * du + dv * dv <= 9 ? SPRUCE_PLANKS : MUSHROOM_STEM);
        // ladder up the north wall through both floors
        for (int h = 1; h <= 10; h++) {
            p.air(u0, h, v0 - 2);
            p.ladder(u0, h, v0 - 2, BlockFace.SOUTH);
        }
        // ground room: a cauldron of stew, a smoker, a stool
        p.cauldron(u0 - 1, 1, v0 + 1, WATER_CAULDRON, 2);
        p.lit(u0 + 1, 1, v0 - 1, SMOKER, false);
        p.set(u0 + 1, 1, v0 + 1, BROWN_MUSHROOM_BLOCK);
        p.hang(u0 + 1, 5, v0, 0, IRON_CHAIN, LANTERN);
        // the rug and the hatch to the root cellar
        p.trapdoor(u0 - 1, 0, v0, SPRUCE_TRAPDOOR, BlockFace.EAST, true, false);
        p.set(u0 - 1, 1, v0, LIME_CARPET);
        for (int h = -5; h <= -1; h++) {
            p.air(u0 - 1, h, v0);
            p.set(u0 - 1, h, v0 - 1, DIRT);
            p.ladder(u0 - 1, h, v0, BlockFace.SOUTH);
        }
        for (int du = -4; du <= 1; du++) {
            for (int dv = 0; dv <= 4; dv++) {
                for (int h = -6; h <= -2; h++) {
                    boolean shell = h == -6 || h == -2 || du == -4 || du == 1 || dv == 4;
                    if (du == -1 && dv == 0) continue;
                    if (shell) p.set(u0 + du, h, v0 + dv, h == -6 ? PODZOL : ROOTED_DIRT);
                    else p.air(u0 + du, h, v0 + dv);
                }
            }
        }
        p.set(u0 - 1, -6, v0, PODZOL);
        p.chest(u0 - 3, -5, v0 + 3, BlockFace.EAST);
        p.set(u0, -5, v0 + 3, BROWN_MUSHROOM_BLOCK);
        p.set(u0 - 3, -5, v0 + 1, RED_MUSHROOM);
        p.set(u0 - 2, -5, v0 + 1, BROWN_MUSHROOM);
        p.set(u0, -2, v0 + 2, SHROOMLIGHT);
        p.set(u0 - 2, -3, v0 + 3, HANGING_ROOTS);
        // upper room: bunks
        p.set(u0 - 1, 6, v0 + 1, MOSS_BLOCK);
        p.set(u0 + 1, 6, v0 + 1, GREEN_CARPET);
        p.set(u0 + 1, 6, v0, GREEN_CARPET);
        p.facing(u0 - 1, 6, v0, BARREL, BlockFace.UP);
        // the attic: shroomlights in the dome, brewing, her chest
        for (BlockFace f : Builder.CARDINAL) p.set(u0 + f.getModX() * 4, 14, v0 + f.getModZ() * 4, SHROOMLIGHT);
        p.set(u0, 15, v0, SHROOMLIGHT);
        p.facing(u0 + 2, 11, v0 - 2, BREWING_STAND, BlockFace.NORTH);
        p.cauldron(u0 + 2, 11, v0 + 2, WATER_CAULDRON, 3);
        p.chest(u0 - 2, 11, v0 + 2, BlockFace.EAST);
        p.set(u0 - 2, 11, v0 - 2, BOOKSHELF);
        p.set(u0 - 3, 11, v0, BOOKSHELF);
        p.candles(u0 + 3, 11, v0, LIME_CANDLE, 3);
    }

    /** A squat brown cap on a short stem: a single room with a bed of moss, a lamp, and maybe a stash. */
    private static void squatCap(Builder b, Plot p, int u0, int v0, boolean stash) {
        BlockFace door = Builder.facingTo(u0, v0, 0, 3);
        stem(p, u0, v0, 2.2, 1, 4, door);
        cap(b, p, u0, 5, v0, 4.6, 0.5, BROWN_MUSHROOM_BLOCK, false);
        for (int du = -1; du <= 1; du++) for (int dv = -1; dv <= 1; dv++) p.set(u0 + du, 5, v0 + dv, du == 0 && dv == 0 ? SHROOMLIGHT : SPRUCE_PLANKS);
        BlockFace back = door.getOppositeFace();
        p.set(u0 + back.getModX(), 1, v0 + back.getModZ(), MOSS_BLOCK);
        BlockFace side = Builder.CARDINAL[(indexOf(door) + 1) & 3];
        if (stash) p.chest(u0 + side.getModX(), 1, v0 + side.getModZ(), side.getOppositeFace());
        else p.facing(u0 + side.getModX(), 1, v0 + side.getModZ(), BARREL, BlockFace.UP);
        p.set(u0 - side.getModX(), 1, v0 - side.getModZ(), FLOWER_POT);
        p.lantern(u0 + door.getModX() * 3, 1, v0 + door.getModZ() * 3, LANTERN, false);
    }

    private static int indexOf(BlockFace f) {
        for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == f) return i;
        return 0;
    }

    /** The fairy ring: mushrooms in a circle on mycelium, a mossy stone ring, the spore cauldron on a low fire. */
    private static void fairyRing(Builder b, Plot p, int u0, int v0) {
        for (int du = -5; du <= 5; du++) {
            for (int dv = -5; dv <= 5; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                if (d > 5.5) continue;
                int u = u0 + du, v = v0 + dv;
                if (d > 4.5) {
                    p.set(u, 0, v, MYCELIUM);
                    p.set(u, 1, v, (du + dv & 1) == 0 ? RED_MUSHROOM : BROWN_MUSHROOM);
                } else if (d > 2.5 && d <= 3.5) p.set(u, 0, v, MOSSY_COBBLESTONE);
                else if (d <= 2.5) p.set(u, 0, v, MOSS_BLOCK);
            }
        }
        p.set(u0, 0, v0, CAMPFIRE);
        p.cauldron(u0, 1, v0, WATER_CAULDRON, 3);
        for (BlockFace f : Builder.CARDINAL) {
            p.set(u0 + f.getModX() * 3, 1, v0 + f.getModZ() * 3, MOSSY_COBBLESTONE_WALL);
            p.lantern(u0 + f.getModX() * 3, 2, v0 + f.getModZ() * 3, SOUL_LANTERN, false);
        }
    }

    /** A toadstool: a short stem and a little red cap. */
    private static void toadstool(Builder b, Plot p, int u, int v) {
        int h = 1 + b.r.nextInt(2);
        for (int k = 1; k <= h; k++) p.set(u, k, v, MUSHROOM_STEM);
        for (int du = -1; du <= 1; du++) for (int dv = -1; dv <= 1; dv++)
            if (Math.abs(du) + Math.abs(dv) < 2 || b.chance(0.5)) p.set(u + du, h + 1, v + dv, RED_MUSHROOM_BLOCK);
    }
}
