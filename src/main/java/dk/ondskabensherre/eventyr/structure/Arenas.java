package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.SeaPickle;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Speleothem;

import static org.bukkit.Material.*;

/**
 * Four boss arenas that are landmarks rather than masonry rings: a web-choked cave den, a mountaintop ring of ice
 * spikes around a frozen throne, a cathedral geode and a sunken colosseum whose rim is a jaw of teeth. Each keeps the
 * shared arena contract: a flat open floor of the usual radius, features only in the outer ring, the altar on a low
 * dais in the middle, two hoard chests behind it near the rim and four guard spawns.
 */
final class Arenas {

    private Arenas() {}

    private static int radius(int reach) {
        return Math.max(12, Math.min(22, reach - 1));
    }

    // ------------------------------------------------------------------ shared pieces

    /** Round dais of radius ~3: stairs rising toward the centre around a top surface; the altar goes on top. */
    private static void dais(Builder b, int cx, int y, int cz, Material stairs, Material top, Material centre) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.4) continue;
                int x = cx + dx, z = cz + dz;
                if (d > 2.4) b.stairs(x, y + 1, z, stairs, Builder.facingTo(x, z, cx, cz), false);
                else b.set(x, y + 1, z, d < 1.5 && centre != null ? centre : top);
            }
        }
        b.altar(cx, y + 2, cz);
    }

    /** Two hoard chests behind (north of) the altar, near the rim. */
    private static void hoard(Builder b, int cx, int y, int cz, int fromRim) {
        b.chest(cx - 2, y + 1, cz - fromRim, BlockFace.SOUTH);
        b.chest(cx + 2, y + 1, cz - fromRim, BlockFace.SOUTH);
    }

    private static void guards(Builder b, int cx, int y, int cz, int rad) {
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (rad - 7)), y + 1, cz + (int) Math.round(Math.sin(a) * (rad - 7)));
        }
    }

    /**
     * A tapering spike from (x0, y0, z0) upward: radius {@code r0} at the base down to a single block, its axis bent
     * by (lx, lz) at the top (quadratic, so it curves). Blocks from {@code tipFrom} (0..1 of the height) use {@code tip}.
     */
    private static void spike(Builder b, double x0, int y0, double z0, int h, double r0, double lx, double lz,
                              Material body, Material tip, double tipFrom) {
        for (int k = 0; k < h; k++) {
            double t = k / (double) h;
            double rr = r0 * (1 - t) + 0.3;
            double ox = x0 + lx * t * t, oz = z0 + lz * t * t;
            Material m = t >= tipFrom ? tip : body;
            int bx = (int) Math.round(ox), bz = (int) Math.round(oz);
            if (rr < 0.75) {
                b.set(bx, y0 + k, bz, m);
                continue;
            }
            int ir = (int) Math.ceil(rr);
            for (int i = -ir; i <= ir; i++) {
                for (int j = -ir; j <= ir; j++) {
                    double dd = Math.hypot(bx + i - ox, bz + j - oz);
                    if (dd <= rr + 0.15) b.set(bx + i, y0 + k, bz + j, m);
                }
            }
        }
    }

    private static BlockFace cardinal(double vx, double vz) {
        if (Math.abs(vx) > Math.abs(vz)) return vx > 0 ? BlockFace.EAST : BlockFace.WEST;
        return vz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    // ------------------------------------------------------------------ Silkhollow Den

    /** A natural cave arena: wobbly dome, moss and dirt floor, webs and roots at the edges, a ribcage over a bone altar. */
    static void silkhollowDen(Builder b, int cx, int y, int cz, int reach) {
        int rad = radius(reach);
        int out = rad + 5;
        int[][] ceil = new int[out * 2 + 1][out * 2 + 1];
        for (int dx = -out; dx <= out; dx++) {
            for (int dz = -out; dz <= out; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                double a = Math.atan2(dz, dx);
                double wob = b.noise(cx + Math.cos(a) * 6, y, cz + Math.sin(a) * 6, 2.5, 11);
                double wallR = rad + 0.5 + wob * 3.0;
                if (d > wallR + 1.5) continue;
                int x = cx + dx, z = cz + dz;
                double span = wallR + 2;
                if (d <= wallR) {
                    double n = b.noise(x, y, z, 5, 15);
                    b.set(x, y, z, n < 0.42 ? COARSE_DIRT : n < 0.64 ? MOSS_BLOCK : ROOTED_DIRT);
                    int h = (int) Math.round(13 * Math.sqrt(Math.max(0, 1 - d * d / (span * span)))
                            + 3 + b.noise(x, y + 10, z, 4, 12) * 3);
                    for (int yy = 1; yy <= h; yy++) b.air(x, y + yy, z);
                    b.set(x, y + h + 1, z, denRock(b, x, y + h + 1, z));
                    ceil[dx + out][dz + out] = h;
                    // webs thicken toward the cave wall
                    if (d >= wallR - 2.5) {
                        for (int yy = 1; yy <= Math.min(h, 6); yy++)
                            if (b.cluster(x, y + yy, z, 0.24, 2.5, 18)) b.set(x, y + yy, z, COBWEB);
                    }
                } else {
                    int h = (int) Math.round(13 * Math.sqrt(Math.max(0, 1 - wallR * wallR / (span * span)))) + 9;
                    for (int yy = 0; yy <= h; yy++) b.set(x, y + yy, z, denRock(b, x, y + yy, z));
                }
            }
        }
        // the ceiling: stalactites, glow berries, hanging roots and webs (never right above the altar)
        for (int dx = -out; dx <= out; dx++) {
            for (int dz = -out; dz <= out; dz++) {
                int h = ceil[dx + out][dz + out];
                if (h == 0) continue;
                double d = Math.sqrt(dx * dx + dz * dz);
                int x = cx + dx, z = cz + dz, top = y + h;
                Material roof = b.type(x, top + 1, z);
                if (d < 5) continue;
                if (roof != MOSS_BLOCK && h >= 8 && b.cluster(x, top, z, 0.05, 1.6, 17)) {
                    b.set(x, top + 1, z, DRIPSTONE_BLOCK);
                    stalactite(b, x, top, z, 1 + (int) (b.noise(x, top, z, 2, 19) * 4));
                } else if (roof == MOSS_BLOCK && h >= 6 && b.cluster(x, top, z, 0.12, 2, 16)) {
                    glowVine(b, x, top, z, 2 + (int) (b.noise(x, top, z, 2, 20) * 4));
                } else if (roof == MOSS_BLOCK && b.cluster(x, top, z, 0.35, 2.5, 21)) {
                    b.set(x, top, z, HANGING_ROOTS);
                } else if (d >= rad - 7 && b.cluster(x, top, z, 0.3, 3, 22)) {
                    b.set(x, top, z, COBWEB);
                    if (h > 4 && b.cluster(x, top - 1, z, 0.3, 3, 22)) b.set(x, top - 1, z, COBWEB);
                }
            }
        }
        // bone altar under an open ribcage
        dais(b, cx, y, cz, MOSSY_COBBLESTONE_STAIRS, BONE_BLOCK, null);
        b.set(cx - 1, y + 2, cz - 1, CANDLE);
        b.set(cx + 1, y + 2, cz + 1, CANDLE);
        b.facing(cx - 2, y + 2, cz, SKELETON_SKULL, BlockFace.SOUTH);
        b.facing(cx + 2, y + 2, cz, SKELETON_SKULL, BlockFace.SOUTH);
        for (int zo : new int[]{-3, 0, 3}) {
            for (int s : new int[]{-1, 1}) {
                int prev = Integer.MIN_VALUE;
                for (int k = 0; k <= 7; k++) {
                    int lat = (int) Math.round(6.5 - k * k / 12.0);
                    int yy = y + 1 + k;
                    if (prev != Integer.MIN_VALUE)
                        for (int f = lat + 1; f < prev; f++) b.axis(cx + s * f, yy, cz + zo, BONE_BLOCK, Axis.X);
                    b.axis(cx + s * lat, yy, cz + zo, BONE_BLOCK, Axis.Y);
                    prev = lat;
                }
            }
        }
        // silk cocoons and old bones near the rim
        for (int k = 0; k < 7; k++) {
            double a = k * Math.PI * 2 / 7 + 0.4;
            int x = cx + (int) Math.round(Math.cos(a) * (rad - 2)), z = cz + (int) Math.round(Math.sin(a) * (rad - 2));
            int tall = 2 + (k & 1);
            for (int yy = 1; yy <= tall; yy++) b.set(x, y + yy, z, WHITE_WOOL);
            b.set(x, y + tall + 1, z, COBWEB);
            for (BlockFace f : Builder.CARDINAL)
                if (b.chance(0.6)) b.set(x + f.getModX(), y + 1 + b.r.nextInt(tall), z + f.getModZ(), COBWEB);
        }
        for (int k = 0; k < 12; k++) {
            double a = b.r.nextDouble() * Math.PI * 2, d = rad - 6 + b.r.nextDouble() * 5;
            int x = cx + (int) Math.round(Math.cos(a) * d), z = cz + (int) Math.round(Math.sin(a) * d);
            if (!b.type(x, y + 1, z).isAir()) continue;
            switch (k % 3) {
                case 0 -> b.axis(x, y + 1, z, BONE_BLOCK, (k & 2) == 0 ? Axis.X : Axis.Z);
                case 1 -> b.facing(x, y + 1, z, SKELETON_SKULL, Builder.CARDINAL[b.r.nextInt(4)]);
                default -> b.set(x, y + 1, z, MOSS_CARPET);
            }
        }
        // a few lanterns hung by the old hunters over the outer ring
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2;
            int dx = (int) Math.round(Math.cos(a) * (rad - 5)), dz = (int) Math.round(Math.sin(a) * (rad - 5));
            int h = ceil[dx + out][dz + out];
            if (h >= 8) b.hangLight(cx + dx, y + h + 1, cz + dz, h - 6);
        }
        hoard(b, cx, y, cz, rad - 3);
        b.axis(cx - 3, y + 1, cz - rad + 3, BONE_BLOCK, Axis.X);
        b.set(cx + 3, y + 1, cz - rad + 3, COBWEB);
        b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        guards(b, cx, y, cz, rad);
        Generators.shaft(b, cx + rad - 1, y + 1, cz);
    }

    private static Material denRock(Builder b, int x, int y, int z) {
        if (b.cluster(x, y, z, 0.30, 4, 13)) return MOSS_BLOCK;
        if (b.cluster(x, y, z, 0.18, 3, 14)) return TUFF;
        return DEEPSLATE;
    }

    private static void stalactite(Builder b, int x, int yTop, int z, int len) {
        for (int k = 0; k < len; k++) {
            BlockData d = POINTED_DRIPSTONE.createBlockData();
            if (d instanceof Speleothem s) {
                s.setVerticalDirection(BlockFace.DOWN);
                s.setThickness(k == len - 1 ? Speleothem.Thickness.TIP : k == len - 2 ? Speleothem.Thickness.FRUSTUM
                        : k == 0 ? Speleothem.Thickness.BASE : Speleothem.Thickness.MIDDLE);
            }
            b.set(x, yTop - k, z, d);
        }
    }

    private static void glowVine(Builder b, int x, int yTop, int z, int len) {
        for (int k = 0; k < len; k++) {
            BlockData d = (k == len - 1 ? CAVE_VINES : CAVE_VINES_PLANT).createBlockData();
            if (d instanceof CaveVinesPlant v) v.setBerries(b.chance(0.5));
            b.set(x, yTop - k, z, d);
        }
    }

    // ------------------------------------------------------------------ The Glacial Seat

    /** Mountaintop ring of leaning ice spikes around a snow floor with an ice inlay and a frozen throne. */
    static void glacialSeat(Builder b, int cx, int y, int cz, int reach) {
        int rad = radius(reach);
        Generators.level(b, cx, y, cz, rad + 1.5, 16, null);
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5) continue;
                int x = cx + dx, z = cz + dz, band = (int) Math.round(d);
                if (d > rad + 0.5) {
                    // low rim of snow on a diorite course, open at the four gates and where it has crumbled
                    b.set(x, y, z, SNOW_BLOCK);
                    boolean gate = Math.abs(dx) <= 1 || Math.abs(dz) <= 1;
                    if (gate || b.cluster(x, y + 1, z, 0.15, 3, 24)) continue;
                    b.base(x, y + 1, z);
                    if (b.cluster(x, y + 2, z, 0.45, 3.5, 25)) b.set(x, y + 2, z, SNOW_BLOCK);
                } else if (d > rad - 0.5) {
                    b.trim(x, y, z);
                } else if (band == rad / 2 || band == rad - 4) {
                    b.inlay(x, y, z);
                } else if ((dx == 0 || dz == 0) && d > 4) {
                    b.set(x, y, z, POLISHED_DIORITE);
                } else {
                    b.set(x, y, z, SNOW_BLOCK);
                }
            }
        }
        // twelve ice spikes, never on the gate lines, leaning out over the cliff
        for (int k = 0; k < 12; k++) {
            double a = (k + 0.5) * Math.PI / 6;
            double ca = Math.cos(a), sa = Math.sin(a), rr = rad - 2.2;
            double x0 = cx + ca * rr, z0 = cz + sa * rr;
            int h = 8 + (int) (b.noise(x0, y, z0, 3, 26) * 9);
            for (int i = -2; i <= 2; i++)
                for (int j = -2; j <= 2; j++)
                    if (i * i + j * j <= 5) b.trim((int) Math.round(x0) + i, y + 1, (int) Math.round(z0) + j);
            spike(b, x0, y + 2, z0, h, 1.6, ca * 1.8, sa * 1.8, PACKED_ICE, BLUE_ICE, 0.68);
        }
        // soul lantern posts between the spikes (gates stay clear)
        for (int k = 0; k < 12; k++) {
            double a = k * Math.PI / 6;
            int dx = (int) Math.round(Math.cos(a) * (rad - 1)), dz = (int) Math.round(Math.sin(a) * (rad - 1));
            if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) continue;
            b.set(cx + dx, y + 1, cz + dz, b.p.fence);
            b.light(cx + dx, y + 2, cz + dz, false);
        }
        // the dais and the frozen throne behind it
        dais(b, cx, y, cz, POLISHED_DIORITE_STAIRS, POLISHED_DIORITE, PACKED_ICE);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -6; dz <= -4; dz++) b.set(cx + dx, y + 1, cz + dz, POLISHED_DIORITE);
        }
        b.stairs(cx, y + 2, cz - 5, POLISHED_DIORITE_STAIRS, BlockFace.NORTH, false);
        b.set(cx - 1, y + 2, cz - 5, PACKED_ICE);
        b.set(cx + 1, y + 2, cz - 5, PACKED_ICE);
        b.slab(cx - 1, y + 3, cz - 5, POLISHED_DIORITE_SLAB, false);
        b.slab(cx + 1, y + 3, cz - 5, POLISHED_DIORITE_SLAB, false);
        int[] back = {5, 8, 11, 8, 5};
        for (int i = -2; i <= 2; i++) {
            int top = y + 1 + back[i + 2];
            for (int yy = y + 2; yy <= top; yy++) b.set(cx + i, yy, cz - 6, yy > top - 2 ? BLUE_ICE : PACKED_ICE);
            for (int yy = y + 2; yy <= top - 3; yy++) b.set(cx + i, yy, cz - 7, PACKED_ICE);
        }
        // crown of icicle horns on the backrest
        for (int sx : new int[]{-3, 3}) {
            for (int yy = y + 2; yy <= y + 7; yy++) b.set(cx + sx, yy, cz - 6, yy > y + 5 ? BLUE_ICE : POLISHED_DIORITE);
            b.set(cx + sx, y + 8, cz - 6, BLUE_ICE);
        }
        b.set(cx, y + 13, cz - 6, BLUE_ICE);
        b.set(cx, y + 14, cz - 6, BLUE_ICE);
        b.banner(cx - 2, y + 3, cz - 5, BlockFace.SOUTH);
        b.banner(cx + 2, y + 3, cz - 5, BlockFace.SOUTH);
        b.light(cx - 2, y + 2, cz - 4, false);
        b.light(cx + 2, y + 2, cz - 4, false);
        hoard(b, cx, y, cz, rad - 3);
        b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        guards(b, cx, y, cz, rad);
        // drifted snow in clusters (it hides the inlay in places, as a real drift would)
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5 || d < 4.5) continue;
                int x = cx + dx, z = cz + dz;
                int g = b.type(x, y + 2, z).isAir() ? (b.type(x, y + 1, z).isAir() ? y + 1 : y + 2) : Integer.MIN_VALUE;
                if (g == Integer.MIN_VALUE || !b.type(x, g - 1, z).isOccluding()) continue;
                if (!b.cluster(x, y, z, 0.2, 3.5, 23)) continue;
                BlockData s = SNOW.createBlockData();
                if (s instanceof Snow sn) sn.setLayers(d > rad - 3 ? 2 : 1);
                b.set(x, g, z, s);
            }
        }
    }

    // ------------------------------------------------------------------ Geode Sanctum

    /** A cathedral-sized geode: basalt, calcite and amethyst shells, crystal spires and a patterned tuff floor. */
    static void geodeSanctum(Builder b, int cx, int y, int cz, int reach) {
        int rad = radius(reach);
        double rin = rad + 0.5, hin = 18;
        int out = rad + 4;
        for (int dx = -out; dx <= out; dx++) {
            for (int dz = -out; dz <= out; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rin + 3.5) continue;
                int x = cx + dx, z = cz + dz;
                if (d <= rin) geodeFloor(b, x, y, z, dx, dz, d, rad);
                for (int yy = d <= rin ? 1 : 0; yy <= hin + 4; yy++) {
                    double s = shell(b, cx, y, cz, x, yy, z, rin, hin);
                    int at = y + yy;
                    if (s <= 0 && yy == 0) {
                        b.set(x, at, z, TUFF_BRICKS);
                    } else if (s <= 0) {
                        if (yy >= 4 && shell(b, cx, y, cz, x, yy + 1, z, rin, hin) > 0 && b.cluster(x, at, z, 0.22, 2, 33)) {
                            b.facing(x, at, z, bud(b, x, at, z), BlockFace.DOWN);
                            continue;
                        }
                        BlockFace in = Builder.facingTo(x, z, cx, cz);
                        if (yy <= 7 && d > rin - 3 && shell(b, cx, y, cz, x - in.getModX(), yy, z - in.getModZ(), rin, hin) > 0
                                && b.cluster(x, at, z, 0.2, 2, 34)) {
                            b.facing(x, at, z, bud(b, x, at, z), in);
                            continue;
                        }
                        b.air(x, at, z);
                    } else if (s <= 1) {
                        b.set(x, at, z, b.cluster(x, at, z, 0.05, 1.5, 32) ? BUDDING_AMETHYST : AMETHYST_BLOCK);
                    } else if (s <= 2) {
                        b.set(x, at, z, CALCITE);
                    } else if (s <= 3) {
                        b.set(x, at, z, SMOOTH_BASALT);
                    } else {
                        break;
                    }
                }
            }
        }
        // leaning crystal spires around the outer ring
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4 + Math.PI / 8;
            double ca = Math.cos(a), sa = Math.sin(a), rr = rad - 2.5;
            double x0 = cx + ca * rr, z0 = cz + sa * rr;
            int h = 7 + (int) (b.noise(x0, y, z0, 3, 35) * 4);
            for (int i = -2; i <= 2; i++)
                for (int j = -2; j <= 2; j++)
                    if (i * i + j * j <= 5) b.set((int) Math.round(x0) + i, y + 1, (int) Math.round(z0) + j, CALCITE);
            double tx = -ca * 2.5 + -sa * 0.8, tz = -sa * 2.5 + ca * 0.8;
            spike(b, x0, y + 2, z0, h, 1.5, tx, tz, AMETHYST_BLOCK, AMETHYST_BLOCK, 1.0);
            double tt = (h - 1.0) / h;
            b.facing((int) Math.round(x0 + tx * tt * tt), y + 2 + h, (int) Math.round(z0 + tz * tt * tt), AMETHYST_CLUSTER, BlockFace.UP);
        }
        // lanterns on chains from the vault, between the spires
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            int x = cx + (int) Math.round(Math.cos(a) * (rad - 6)), z = cz + (int) Math.round(Math.sin(a) * (rad - 6));
            int top = 1;
            while (top < hin + 4 && shell(b, cx, y, cz, x, top, z, rin, hin) <= 0) top++;
            if (top >= 9) b.hangLight(x, y + top, z, top - 7);
        }
        dais(b, cx, y, cz, TUFF_BRICK_STAIRS, CALCITE, AMETHYST_BLOCK);
        b.set(cx - 1, y + 2, cz - 1, CANDLE);
        b.set(cx + 1, y + 2, cz + 1, CANDLE);
        b.facing(cx - 2, y + 2, cz, AMETHYST_CLUSTER, BlockFace.UP);
        b.facing(cx + 2, y + 2, cz, AMETHYST_CLUSTER, BlockFace.UP);
        hoard(b, cx, y, cz, rad - 4);
        b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        guards(b, cx, y, cz, rad);
        Generators.shaft(b, cx + rad - 3, y + 1, cz);
    }

    /** Signed distance (blocks, outward positive) from the lumpy inner surface of the geode. */
    private static double shell(Builder b, int cx, int y, int cz, int x, int yy, int z, double rin, double hin) {
        double dx = x - cx, dz = z - cz, d2 = dx * dx + dz * dz;
        double e = Math.sqrt(d2 / (rin * rin) + yy * (double) yy / (hin * hin));
        double g = Math.sqrt(d2 / (rin * rin * rin * rin) + yy * (double) yy / (hin * hin * hin * hin)) / Math.max(e, 1e-6);
        double s = (e - 1) / Math.max(g, 1e-6);
        return s - (b.noise(x, y + yy, z, 4, 31) - 0.5) * 1.6;
    }

    private static Material bud(Builder b, int x, int y, int z) {
        double n = b.noise(x, y, z, 2, 36);
        return n > 0.6 ? AMETHYST_CLUSTER : n > 0.45 ? LARGE_AMETHYST_BUD : MEDIUM_AMETHYST_BUD;
    }

    private static void geodeFloor(Builder b, int x, int y, int z, int dx, int dz, double d, int rad) {
        int band = (int) Math.round(d);
        int adx = Math.abs(dx), adz = Math.abs(dz);
        if (d > rad - 0.5) b.set(x, y, z, TUFF_BRICKS);
        else if (band == 10 || band == rad - 6) b.inlay(x, y, z);
        else if (d >= 3.5 && d <= 9 && (dx == 0 || dz == 0)) b.floorAccent(x, y, z);
        else if (d >= 3.5 && d <= 6.5 && adx == adz) b.floorAccent(x, y, z);
        else if (band == 4 || band == 5) b.set(x, y, z, b.p.floor);
        else b.floor(x, y, z);
    }

    // ------------------------------------------------------------------ Leviathan's Maw

    /** A sunken two-tier colosseum; its rim carries two jaws of curved teeth, the altar sits in the throat. */
    static void leviathansMaw(Builder b, int cx, int y, int cz, int reach) {
        int rad = radius(reach);
        int fr = rad - 1;
        double wallMid = fr + 1.5;
        for (int dx = -fr - 3; dx <= fr + 3; dx++) {
            for (int dz = -fr - 3; dz <= fr + 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > fr + 2.5) continue;
                int x = cx + dx, z = cz + dz;
                b.foundation(x, y, z);
                b.clearAbove(x, y + 1, z, 16);
                if (d > fr + 0.5) {
                    b.base(x, y, z);
                    colosseumWall(b, cx, y, cz, x, z, dx, dz, wallMid);
                    continue;
                }
                int band = (int) Math.round(d);
                boolean spoke = dx == 0 || dz == 0 || Math.abs(dx) == Math.abs(dz);
                if (d < 6.5) b.inlay(x, y, z);
                else if (d > fr - 0.5) b.trim(x, y, z);
                else if (band % 4 == 0) {
                    if (spoke) b.floorAccent(x, y, z);
                    else b.inlay(x, y, z);
                } else b.floor(x, y, z);
            }
        }
        // the jaws: east and west halves of the rim, tall teeth in the middle, small ones toward the corners
        for (int row = 0; row < 2; row++) {
            int n = row == 0 ? 9 : 8;
            double dBase = row == 0 ? fr - 1.2 : fr - 4;
            for (int side = 0; side < 2; side++) {
                for (int k = 0; k < n; k++) {
                    double t = (k + (row == 0 ? 0.5 : 1.0)) / (row == 0 ? n : n + 1);
                    double a = Math.toRadians(-70 + 140 * t) + (side == 0 ? 0 : Math.PI);
                    double ca = Math.cos(a), sa = Math.sin(a);
                    double x0 = cx + ca * dBase, z0 = cz + sa * dBase;
                    double big = Math.abs(ca);
                    int h = row == 0 ? 4 + (int) Math.round(6 * big) : 3 + (int) Math.round(2 * big);
                    double curl = h * 0.45;
                    spike(b, x0, y + 1, z0, h, row == 0 ? 1.3 : 0.9, -ca * curl, -sa * curl, BONE_BLOCK, CALCITE, 0.75);
                }
            }
        }
        dais(b, cx, y, cz, PRISMARINE_BRICK_STAIRS, DARK_PRISMARINE, DARK_PRISMARINE);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) b.set(cx + sx, y + 1, cz + sz, SEA_LANTERN);
        // rubble under collapsed wall sections, kelp along the wall, seagrass and pickles on the floor
        for (int dx = -fr; dx <= fr; dx++) {
            for (int dz = -fr; dz <= fr; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > fr + 0.5 || d < 7) continue;
                int x = cx + dx, z = cz + dz;
                if (b.type(x, y + 1, z) != WATER) continue;
                double a = Math.atan2(dz, dx);
                if (d > fr - 2.5 && collapsed(b, cx, y, cz, a, wallMid) && b.chance(0.3)) {
                    Generators.rubble(b, x, y + 1, z);
                } else if (d > fr - 2.5 && b.cluster(x, y + 1, z, 0.3, 3, 43)) {
                    int len = 2 + (int) (b.noise(x, y, z, 2, 45) * 5);
                    for (int k = 1; k <= len; k++) b.set(x, y + k, z, k == len ? KELP : KELP_PLANT);
                } else if (b.cluster(x, y + 1, z, 0.12, 2.5, 44)) {
                    if (b.noise(x, y, z, 1.5, 46) > 0.62) {
                        BlockData p = SEA_PICKLE.createBlockData();
                        if (p instanceof SeaPickle sp) sp.setPickles(1 + b.r.nextInt(4));
                        b.set(x, y + 1, z, p);
                    } else {
                        b.decor(x, y + 1, z);
                    }
                }
            }
        }
        hoard(b, cx, y, cz, fr - 3);
        b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        guards(b, cx, y, cz, rad);
    }

    private static boolean collapsed(Builder b, int cx, int y, int cz, double a, double wallMid) {
        int mx = cx + (int) Math.round(Math.cos(a) * wallMid), mz = cz + (int) Math.round(Math.sin(a) * wallMid);
        return b.cluster(mx, y, mz, 0.28, 6, 41);
    }

    /** One column of the two-tier arcade: piers every 7 blocks of arc, round-headed openings, cornices, a parapet. */
    private static void colosseumWall(Builder b, int cx, int y, int cz, int x, int z, int dx, int dz, double wallMid) {
        double a = Math.atan2(dz, dx);
        double s = (a + Math.PI) * wallMid;
        int piers = (int) Math.round(2 * Math.PI * wallMid / 7);
        double period = 2 * Math.PI * wallMid / piers;
        double seg = s % period, seg2 = (s + period / 2) % period;
        boolean pier = seg < 2.2, pier2 = seg2 < 2.2;
        int mx = cx + (int) Math.round(Math.cos(a) * wallMid), mz = cz + (int) Math.round(Math.sin(a) * wallMid);
        boolean broken = collapsed(b, cx, y, cz, a, wallMid);
        int top = broken ? 1 + (int) (b.noise(mx, y, mz, 3, 42) * 4) : 11;
        double tx = -Math.sin(a), tz = Math.cos(a);
        for (int yy = 1; yy <= top; yy++) {
            int at = y + yy;
            if (yy == 5 || yy == 10) {
                b.trim(x, at, z);
            } else if (yy == 11) {
                if (pier2) b.set(x, at, z, b.p.fence);
                else b.slab(x, at, z, b.p.roofSlab, false);
            } else if (yy <= 4 && !pier) {
                if (yy <= 3) b.air(x, at, z);
                else if (seg < 3.2) b.stairs(x, at, z, cardinal(-tx, -tz), true);
                else if (seg > period - 1.0) b.stairs(x, at, z, cardinal(tx, tz), true);
                else b.wall(x, at, z);
            } else if (yy >= 6 && yy <= 9 && !pier2) {
                if (yy <= 8) b.air(x, at, z);
                else if (seg2 < 3.2) b.stairs(x, at, z, cardinal(-tx, -tz), true);
                else if (seg2 > period - 1.0) b.stairs(x, at, z, cardinal(tx, tz), true);
                else b.wall(x, at, z);
            } else if (yy == 1) {
                b.base(x, at, z);
            } else {
                b.wall(x, at, z);
            }
        }
        double d = Math.sqrt(dx * dx + dz * dz);
        if (!broken && d < wallMid && seg2 >= 0.6 && seg2 < 1.6) b.brazier(x, y + 12, z);
    }
}
