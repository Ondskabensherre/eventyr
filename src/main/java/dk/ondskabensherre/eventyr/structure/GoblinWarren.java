package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.PointedDripstone;

import static org.bukkit.Material.*;

/**
 * Gutterfang Warren, a goblin camp: a crooked stake fence around a giant hollow stump (the chief's hall with a junk
 * throne, a loft and a lookout), patched-together huts, a stilt hut joined to the stump by a rope bridge, a stew pot
 * over the fire, a trophy totem of skulls and grinning pumpkins, a spike pit with a cage hung over it, and a burrow
 * that slopes down into the hoard den.
 */
final class GoblinWarren {

    private GoblinWarren() {}

    private static final Material[] FENCES = {OAK_FENCE, SPRUCE_FENCE, DARK_OAK_FENCE, BIRCH_FENCE};
    private static final Material[] PLANKS = {OAK_PLANKS, SPRUCE_PLANKS, BIRCH_PLANKS, DARK_OAK_PLANKS, JUNGLE_PLANKS};

    static void gutterfangWarren(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        int rad = Math.min(13, reach - 2);
        // trampled ground
        for (int u = -rad - 1; u <= rad + 1; u++) {
            for (int v = -rad - 1; v <= rad + 1; v++) {
                if (u * u + v * v > (rad + 1.5) * (rad + 1.5)) continue;
                int x = p.x(u, v), z = p.z(u, v);
                Material top = b.cluster(x, y, z, 0.35, 2.4, 71) ? COARSE_DIRT : b.cluster(x, y, z, 0.2, 2.0, 72) ? PODZOL
                        : b.cluster(x, y, z, 0.1, 1.8, 73) ? MUD : Generators.ground(b, x, y, z);
                p.footing(u, v, top, DIRT);
                p.clearColumn(u, v, 1, 12);
            }
        }
        for (int v = 1; v <= rad; v++) p.set(v % 4 == 0 ? 1 : 0, 0, v, DIRT_PATH);

        stakes(b, p, rad);
        stump(b, p, 0, -4);
        stiltHut(b, p, -10, -7);
        shack(b, p, 7, -8, 5, 4, BlockFace.WEST);
        shack(b, p, 8, 2, 4, 4, BlockFace.WEST);
        stewPot(p, -4, 4);
        totem(b, p, 3, 10);
        spikePit(b, p, 3, 5);
        burrow(b, p, -9, 7);
        junk(b, p, rad);

        p.spawn(-2, 1, 3);
        p.spawn(3, 1, 2);
        p.spawn(0, 1, -4);
        p.spawn(-9, 5, -6);
        p.spawn(9, 1, 0);
    }

    /** Ring of uneven sharpened stakes with gaps, a skull-pike gate and a bone arch. */
    private static void stakes(Builder b, Plot p, int rad) {
        for (int u = -rad - 1; u <= rad + 1; u++) {
            for (int v = -rad - 1; v <= rad + 1; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d <= rad - 0.5 || d > rad + 0.5) continue;
                if (v > 0 && Math.abs(u) <= 1) continue;
                int x = p.x(u, v), z = p.z(u, v);
                if (b.cluster(x, p.y, z, 0.12, 2, 74)) continue;
                int h = 1 + (int) (b.noise(x, p.y, z, 1.7, 75) * 2.6);
                for (int k = 1; k < h; k++) p.axis(u, k, v, b.chance(0.5) ? OAK_LOG : SPRUCE_LOG, Axis.Y);
                p.set(u, h, v, FENCES[(int) (b.noise(x, 0, z, 3, 76) * FENCES.length * 0.999)]);
            }
        }
        for (int s : new int[]{-2, 2}) {
            for (int k = 1; k <= 4; k++) p.set(s, k, rad, k == 4 ? BONE_BLOCK : SPRUCE_FENCE);
            p.rotated(s, 5, rad, SKELETON_SKULL, BlockFace.SOUTH);
        }
        for (int u = -1; u <= 1; u++) p.axis(u, 4, rad, BONE_BLOCK, Axis.X);
        p.banner(0, 3, rad + 1, GREEN_WALL_BANNER, BlockFace.SOUTH);
        p.set(0, 3, rad, BONE_BLOCK);
        p.set(-3, 1, rad + 1, JACK_O_LANTERN);
    }

    /**
     * The chief's hall: a hollow stump, bark outside and stripped wood inside, flared roots, a ragged rim, a loft
     * with a ladder and a lookout flag. Inside: the junk throne, barrels, a skull shelf and the chief's chest.
     */
    private static void stump(Builder b, Plot p, int su, int sv) {
        double r = 4.6;
        for (int du = -6; du <= 6; du++) {
            for (int dv = -6; dv <= 6; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                int u = su + du, v = sv + dv;
                int x = p.x(u, v), z = p.z(u, v);
                if (d > r + 0.5) continue;
                if (d > r - 0.8) {
                    int top = 6 + (int) Math.round(b.noise(x, p.y, z, 1.8, 77) * 4);
                    for (int h = 1; h <= top; h++) {
                        Material m = b.cluster(x, p.y + h, z, 0.2, 2, 78) ? DARK_OAK_WOOD
                                : b.cluster(x, p.y + h, z, 0.12, 2, 79) ? MOSS_BLOCK : OAK_WOOD;
                        p.set(u, h, v, m);
                    }
                    if (b.chance(0.3)) p.set(u, top + 1, v, b.chance(0.5) ? MOSS_CARPET : SHORT_GRASS);
                } else {
                    p.set(u, 0, v, d < 1.5 ? MOSS_BLOCK : STRIPPED_OAK_WOOD);
                    for (int h = 1; h <= 10; h++) p.air(u, h, v);
                }
            }
        }
        // roots flaring out along six directions
        for (int k = 0; k < 6; k++) {
            double a = Math.toRadians(k * 60 + 20);
            if (Math.abs(Math.sin(a)) < 0.3 && Math.cos(a) > 0) continue;
            for (int s = 0; s <= 2; s++) {
                double rr = r + 0.6 + s;
                int u = su + (int) Math.round(Math.sin(a) * rr), v = sv + (int) Math.round(Math.cos(a) * rr);
                Axis ax = Math.abs(Math.sin(a)) > Math.abs(Math.cos(a)) ? Axis.X : Axis.Z;
                p.axis(u, s == 2 ? 0 : 1, v, OAK_LOG, ax);
                if (s == 0) p.axis(u, 2, v, OAK_LOG, ax);
            }
        }
        // doorway on the south side
        for (int du = -1; du <= 1; du++) for (int h = 1; h <= 3; h++) for (int dv = 3; dv <= 5; dv++) if (du == 0 || h < 3) p.air(su + du, h, sv + dv);
        p.set(su - 2, 2, sv + 5, JACK_O_LANTERN);
        // loft on the north half
        for (int du = -4; du <= 4; du++) {
            for (int dv = -4; dv <= 0; dv++) {
                if (du * du + dv * dv > (r - 0.8) * (r - 0.8)) continue;
                p.set(su + du, 4, sv + dv, PLANKS[Math.floorMod(du * 3 + dv, PLANKS.length)]);
            }
        }
        for (int h = 1; h <= 4; h++) {
            p.air(su + 3, h, sv - 1);
            p.ladder(su + 3, h, sv - 1, BlockFace.WEST);
        }
        // the throne: stairs between a skull and a banner, against the north wall
        p.stairs(su, 1, sv - 3, SPRUCE_STAIRS, BlockFace.NORTH, false);
        p.stairs(su - 1, 1, sv - 3, SPRUCE_STAIRS, BlockFace.EAST, false);
        p.stairs(su + 1, 1, sv - 3, SPRUCE_STAIRS, BlockFace.WEST, false);
        p.rotated(su - 1, 2, sv - 3, SKELETON_SKULL, BlockFace.SOUTH);
        p.banner(su, 2, sv - 4, GREEN_WALL_BANNER, BlockFace.SOUTH);
        p.set(su + 2, 1, sv - 2, YELLOW_TERRACOTTA);
        p.chest(su - 2, 1, sv - 2, BlockFace.EAST);
        p.facing(su - 3, 1, sv, BARREL, BlockFace.UP);
        p.facing(su - 3, 1, sv + 1, BARREL, BlockFace.EAST);
        p.set(su - 3, 2, sv, b.chance(0.5) ? CANDLE : FLOWER_POT);
        p.hang(su, 4, sv, 1, IRON_CHAIN, LANTERN);
        p.hang(su - 1, 4, sv - 2, 0, IRON_CHAIN, LANTERN);
        // loft: hay bed, a looted pot, a hole in the wall toward the bridge
        p.axis(su - 2, 5, sv - 2, HAY_BLOCK, Axis.X);
        p.axis(su - 1, 5, sv - 2, HAY_BLOCK, Axis.X);
        p.set(su + 2, 5, sv - 2, DECORATED_POT);
        for (int du = -5; du <= -4; du++) {
            p.set(su + du, 4, sv - 1, SPRUCE_PLANKS);
            p.air(su + du, 5, sv - 1);
            p.air(su + du, 6, sv - 1);
        }
        // lookout: a flagpole on the rim
        int fu = su + 2, fv = sv - 3;
        for (int h = 5; h <= 13; h++) p.set(fu, h, fv, h <= 10 ? OAK_FENCE : SPRUCE_FENCE);
        p.rotated(fu, 14, fv, GREEN_BANNER, BlockFace.SOUTH);
    }

    /** A patched shack: mismatched planks and cobble, a lopsided slab roof, a doorway, a bedroll and junk. */
    private static void shack(Builder b, Plot p, int u0, int v0, int w, int l, BlockFace door) {
        for (int du = 0; du < w; du++) {
            for (int dv = 0; dv < l; dv++) {
                int u = u0 + du, v = v0 + dv;
                boolean edge = du == 0 || dv == 0 || du == w - 1 || dv == l - 1;
                p.set(u, 0, v, edge ? COBBLESTONE : COARSE_DIRT);
                int x = p.x(u, v), z = p.z(u, v);
                for (int h = 1; h <= 3; h++) {
                    if (!edge) p.air(u, h, v);
                    else if (b.cluster(x, p.y + h, z, 0.1, 1.5, 80)) p.air(u, h, v);
                    else if (b.cluster(x, p.y + h, z, 0.25, 1.6, 81)) p.set(u, h, v, MOSSY_COBBLESTONE);
                    else p.set(u, h, v, PLANKS[(int) (b.noise(x, p.y + h, z, 1.4, 82) * PLANKS.length * 0.999)]);
                }
                int roofH = 4 + (du * 2 / w);
                p.slab(u, roofH, v, (du + dv & 1) == 0 ? SPRUCE_SLAB : OAK_SLAB, false);
            }
        }
        int du = door == BlockFace.WEST ? 0 : w - 1;
        p.air(u0 + du, 1, v0 + l / 2);
        p.air(u0 + du, 2, v0 + l / 2);
        p.set(u0 + 1, 1, v0 + l - 2, b.chance(0.5) ? BROWN_CARPET : RED_CARPET);
        p.set(u0 + 2, 1, v0 + l - 2, BROWN_CARPET);
        p.facing(u0 + w - 2, 1, v0 + 1, BARREL, BlockFace.UP);
        p.set(u0 + 1, 1, v0 + 1, COMPOSTER);
        p.hang(u0 + w / 2, 4, v0 + l / 2, 0, IRON_CHAIN, LANTERN);
        p.set(u0 + du - 1, 1, v0 + l / 2 + 1, OAK_FENCE);
        p.set(u0 + du - 1, 2, v0 + l / 2 + 1, JACK_O_LANTERN);
    }

    /** A plank hut on log stilts, ladder up, joined to the stump's loft by a rope bridge; holds a hidden stash. */
    private static void stiltHut(Builder b, Plot p, int u0, int v0) {
        int floor = 4;
        for (int du = 0; du <= 3; du++) {
            for (int dv = 0; dv <= 3; dv++) {
                int u = u0 + du, v = v0 + dv;
                boolean corner = (du == 0 || du == 3) && (dv == 0 || dv == 3);
                boolean edge = du == 0 || du == 3 || dv == 0 || dv == 3;
                if (corner) for (int h = 1; h < floor; h++) p.axis(u, h, v, SPRUCE_LOG, Axis.Y);
                p.set(u, floor, v, PLANKS[(du + dv) % PLANKS.length]);
                for (int h = floor + 1; h <= floor + 3; h++) {
                    if (corner) p.axis(u, h, v, SPRUCE_LOG, Axis.Y);
                    else if (edge) p.set(u, h, v, h == floor + 2 && (du + dv) % 3 == 0 ? AIR : PLANKS[(du * 2 + dv + h) % PLANKS.length]);
                    else p.air(u, h, v);
                }
                p.stairs(u, floor + 4, v, SPRUCE_STAIRS, dv < 2 ? BlockFace.SOUTH : BlockFace.NORTH, false);
            }
        }
        for (int h = 1; h <= floor; h++) {
            if (h < floor) p.axis(u0 + 1, h, v0 + 3, SPRUCE_LOG, Axis.Y);
            p.ladder(u0 + 1, h, v0 + 4, BlockFace.SOUTH);
        }
        p.air(u0 + 1, floor + 1, v0 + 3);
        p.air(u0 + 1, floor + 2, v0 + 3);
        // door toward the stump and the bridge: from the hut's east wall to the stump's west opening
        p.air(u0 + 3, floor + 1, v0 + 3 - 1);
        p.air(u0 + 3, floor + 2, v0 + 3 - 1);
        int bv = v0 + 2;
        for (int u = u0 + 4; u <= -5; u++) {
            p.slab(u, floor, bv, SPRUCE_SLAB, true);
            p.set(u, floor + 1, bv - 1, OAK_FENCE);
            p.set(u, floor + 1, bv + 1, OAK_FENCE);
        }
        p.chest(u0 + 2, floor + 1, v0 + 1, BlockFace.WEST);
        p.axis(u0 + 1, floor + 1, v0 + 1, HAY_BLOCK, Axis.Z);
        p.hang(u0 + 2, floor + 4, v0 + 2, 0, IRON_CHAIN, LANTERN);
    }

    /** Stew pot: a cauldron on the cookfire, log seats and a spit with a roast. */
    private static void stewPot(Plot p, int u, int v) {
        p.set(u, 1, v, CAMPFIRE);
        p.cauldron(u, 2, v, WATER_CAULDRON, 3);
        for (int s : new int[]{-2, 2}) {
            p.axis(u + s, 1, v, SPRUCE_LOG, Axis.Z);
            p.axis(u, 1, v + s, SPRUCE_LOG, Axis.X);
        }
        p.set(u + 3, 1, v - 1, SPRUCE_FENCE);
        p.set(u + 3, 1, v + 1, SPRUCE_FENCE);
        p.axis(u + 3, 2, v, IRON_CHAIN, Axis.Z);
        p.set(u + 3, 1, v, CAMPFIRE);
        p.set(u + 3, 2, v - 1, SPRUCE_FENCE);
        p.set(u + 3, 2, v + 1, SPRUCE_FENCE);
    }

    /** The trophy totem: a post stacked with skulls and grinning pumpkins under a ragged banner. */
    private static void totem(Builder b, Plot p, int u, int v) {
        p.set(u, 1, v, MOSSY_COBBLESTONE);
        p.set(u, 2, v, JACK_O_LANTERN);
        p.set(u, 3, v, BONE_BLOCK);
        p.rotated(u, 4, v, SKELETON_SKULL, BlockFace.SOUTH);
        p.set(u, 5, v, JACK_O_LANTERN);
        p.set(u, 6, v, SPRUCE_FENCE);
        p.rotated(u, 7, v, GREEN_BANNER, BlockFace.SOUTH);
        for (BlockFace f : Builder.CARDINAL) p.set(u + f.getModX(), 1, v + f.getModZ(), b.chance(0.5) ? BONE_BLOCK : COBWEB);
    }

    /**
     * The spike pit: a sheer drop onto upturned dripstone, a single plank across, and a rusty cage hung over it from a
     * gallows with an old prisoner inside.
     */
    private static void spikePit(Builder b, Plot p, int u0, int v0) {
        for (int du = 0; du <= 4; du++) {
            for (int dv = 0; dv <= 2; dv++) {
                int u = u0 + du, v = v0 + dv;
                for (int h = -4; h <= 0; h++) p.air(u, h, v);
                p.set(u, -5, v, COBBLESTONE);
                spike(p, u, -4, v, 1 + (du + dv) % 2);
            }
        }
        for (int du = -1; du <= 5; du++) for (int dv = -1; dv <= 3; dv++) {
            if (du >= 0 && du <= 4 && dv >= 0 && dv <= 2) continue;
            for (int h = -5; h <= -1; h++) if (!Builder.solidGround(p.type(u0 + du, h, v0 + dv))) p.set(u0 + du, h, v0 + dv, DIRT);
        }
        for (int du = 0; du <= 4; du++) p.slab(u0 + du, 0, v0 + 1, SPRUCE_SLAB, true);
        // gallows and cage
        for (int h = 1; h <= 6; h++) p.axis(u0 - 1, h, v0 + 1, SPRUCE_LOG, Axis.Y);
        for (int du = -1; du <= 2; du++) p.axis(u0 + du, 7, v0 + 1, SPRUCE_LOG, Axis.X);
        p.axis(u0 + 2, 6, v0 + 1, IRON_CHAIN, Axis.Y);
        p.set(u0 + 2, 5, v0 + 1, IRON_BARS);
        for (int dv = 0; dv <= 2; dv += 2) {
            p.set(u0 + 2, 3, v0 + dv, IRON_BARS);
            p.set(u0 + 2, 4, v0 + dv, IRON_BARS);
        }
        p.set(u0 + 1, 3, v0 + 1, IRON_BARS);
        p.set(u0 + 3, 3, v0 + 1, IRON_BARS);
        p.set(u0 + 1, 4, v0 + 1, IRON_BARS);
        p.set(u0 + 3, 4, v0 + 1, IRON_BARS);
        p.set(u0 + 2, 2, v0 + 1, IRON_BARS);
        p.rotated(u0 + 2, 3, v0 + 1, SKELETON_SKULL, BlockFace.WEST);
    }

    private static void spike(Plot p, int u, int h, int v, int len) {
        for (int k = 0; k < len; k++) {
            BlockData d = POINTED_DRIPSTONE.createBlockData();
            if (d instanceof PointedDripstone pd) {
                pd.setVerticalDirection(BlockFace.UP);
                pd.setThickness(k == len - 1 ? PointedDripstone.Thickness.TIP : PointedDripstone.Thickness.FRUSTUM);
            }
            p.set(u, h + k, v, d);
        }
    }

    /** A grassy mound with a dark hole; a sloping tunnel leads down to the hoard den under the camp. */
    private static void burrow(Builder b, Plot p, int mu, int mv) {
        for (int du = -4; du <= 4; du++) {
            for (int dv = -4; dv <= 4; dv++) {
                double d = Math.sqrt(du * du + dv * dv);
                int hh = (int) Math.round(3.2 - d * 0.8);
                for (int h = 1; h <= hh; h++) p.set(mu + du, h, mv + dv, h == hh ? (b.chance(0.3) ? MOSS_BLOCK : GRASS_BLOCK) : DIRT);
            }
        }
        // tunnel: entrance on the south face, descending northward one block per step
        int floor = 0;
        for (int dv = 3; dv >= -3; dv--) {
            int v = mv + dv;
            if (dv < 3) floor--;
            for (int du = -1; du <= 1; du++) {
                p.set(mu + du, floor, v, du == 0 ? ROOTED_DIRT : COARSE_DIRT);
                for (int h = floor + 1; h <= floor + 3; h++) {
                    if (du == 0 || h <= floor + 2) p.air(mu + du, h, v);
                }
                p.set(mu + du, floor + 4, v, DIRT);
            }
            p.set(mu - 2, floor + 1, v, DIRT);
            p.set(mu + 2, floor + 1, v, DIRT);
            if (dv < 3) p.stairs(mu, floor, v + 0, MUD_BRICK_STAIRS, BlockFace.SOUTH, false);
        }
        p.set(mu - 1, 2, mv + 4, OAK_FENCE);
        p.set(mu - 1, 3, mv + 4, JACK_O_LANTERN);
        // the den: 7 x 5 x 3 at the bottom
        int dfloor = floor;
        int dv0 = mv - 4;
        for (int du = -3; du <= 3; du++) {
            for (int dv = -5; dv <= 0; dv++) {
                int u = mu + du, v = dv0 + dv;
                for (int h = dfloor; h <= dfloor + 4; h++) {
                    boolean shell = h == dfloor || h == dfloor + 4 || Math.abs(du) == 3 || dv == -5;
                    if (shell) p.set(u, h, v, h == dfloor ? COARSE_DIRT : b.chance(0.2) ? COBBLESTONE : DIRT);
                    else p.air(u, h, v);
                }
            }
        }
        for (int h = dfloor + 1; h <= dfloor + 2; h++) p.air(mu, h, dv0 + 1);
        p.chest(mu, dfloor + 1, dv0 - 4, BlockFace.SOUTH);
        p.set(mu + 1, dfloor + 1, dv0 - 4, GRANITE);
        p.set(mu - 1, dfloor + 1, dv0 - 4, DECORATED_POT);
        p.axis(mu - 2, dfloor + 1, dv0 - 2, HAY_BLOCK, Axis.Z);
        p.axis(mu - 2, dfloor + 1, dv0 - 3, HAY_BLOCK, Axis.Z);
        p.set(mu + 2, dfloor + 1, dv0 - 1, COBWEB);
        p.set(mu + 2, dfloor + 3, dv0 - 4, COBWEB);
        p.set(mu + 2, dfloor + 1, dv0 - 3, BONE_BLOCK);
        p.hang(mu, dfloor + 4, dv0 - 2, 0, IRON_CHAIN, LANTERN);
        p.spawn(mu + 1, dfloor + 1, dv0 - 2);
    }

    /** Heaps of rubbish against the stakes: barrels, cobble, gravel, cobwebs, chipped anvils, bones. */
    private static void junk(Builder b, Plot p, int rad) {
        for (int u = -rad + 1; u <= rad - 1; u++) {
            for (int v = -rad + 1; v <= rad - 1; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d < rad - 3 || d > rad - 1) continue;
                if (!p.open(u, 1, v) || Math.abs(u) <= 2 && v > 0) continue;
                int x = p.x(u, v), z = p.z(u, v);
                if (!b.cluster(x, p.y, z, 0.18, 1.6, 83)) continue;
                double o = b.noise(x, p.y, z, 1.2, 84);
                Material m = o < 0.2 ? COBBLESTONE : o < 0.35 ? GRAVEL : o < 0.5 ? BARREL : o < 0.62 ? COBWEB
                        : o < 0.72 ? CHIPPED_ANVIL : o < 0.85 ? BONE_BLOCK : MOSSY_COBBLESTONE;
                if (m == BARREL) p.facing(u, 1, v, BARREL, Builder.CARDINAL[b.r.nextInt(4)]);
                else p.set(u, 1, v, m);
            }
        }
    }
}
