package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Switch;
import org.bukkit.block.data.type.Wall;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.bukkit.Material.*;

/**
 * Floating temples and End spires, each with its own silhouette: the storm temple under its hovering eye, the starfall
 * sanctum around a meteor crater, the orbital relay deck with dishes and masts, the crooked voidspire and the spire
 * wrapped by a stone serpent.
 */
final class Skies {

    private static final double TAU = Math.PI * 2;
    private static final Material[] STORM_ROCK = {STONE, ANDESITE, TUFF};
    private static final Material[] VOID_ROCK = {END_STONE, END_STONE, BLACKSTONE};
    /** Star map constellations (offsets from the centre), drawn as lines between their stars. */
    private static final int[][][] CONSTELLATIONS = {
            {{5, -2}, {7, -4}, {6, -7}, {3, -8}},
            {{-5, -3}, {-7, -1}, {-8, 2}, {-6, 5}},
            {{3, 6}, {5, 4}, {7, 5}, {8, 2}},
            {{-4, 5}, {-2, 8}},
            {{-4, 5}, {-6, 7}}};
    private static final int[][] LONE_STARS = {{1, -6}, {8, -1}, {-1, 7}, {-7, -5}};

    private Skies() {}

    // ------------------------------------------------------------------ eye of the tempest

    static void eyeOfTheTempest(Builder b, int cx, int y, int cz, int reach) {
        int plat = Math.max(13, Math.min(20, reach - 1));
        Set<Long> rail = new HashSet<>();
        for (int dx = -plat; dx <= plat; dx++) {
            for (int dz = -plat; dz <= plat; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plat + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                underside(b, x, y, z, depth(b, x, z, plat, d), b.p.foundation, STORM_ROCK);
                if (d > plat - 0.5) {
                    b.trim(x, y, z);
                    rail.add(key(x, z));
                } else {
                    b.pave(x, y, z, tempestFloor(dx, dz, d, plat));
                }
            }
        }
        rails(b, rail, y + 1, b.p.fence);
        clouds(b, cx, y, cz, plat, reach);
        // colonnade: lightning rods on every column, architraves with lanterns over every other bay
        int ring = plat - 3, cols = 12;
        int[][] cp = new int[cols][];
        for (int k = 0; k < cols; k++) {
            double a = k * TAU / cols;
            int px = cx + (int) Math.round(Math.cos(a) * ring), pz = cz + (int) Math.round(Math.sin(a) * ring);
            cp[k] = new int[]{px, pz};
            b.column(px, y + 1, pz, y + 7);
            b.set(px, y + 8, pz, LIGHTNING_ROD);
            BlockFace in = Builder.facingTo(px, pz, cx, cz);
            b.banner(px + in.getModX(), y + 5, pz + in.getModZ(), in);
            b.light(px - in.getModX(), y + 1, pz - in.getModZ(), false);
        }
        for (int k = 0; k < cols; k += 2) {
            int[] p1 = cp[k], p2 = cp[k + 1];
            line(b, p1[0], y + 7, p1[1], p2[0], y + 7, p2[1], b.p.trim);
            b.hangLight((p1[0] + p2[0]) / 2, y + 7, (p1[1] + p2[1]) / 2, 1);
        }
        // the eye: a ring standing over the centre with a glass iris and a glowing pupil
        int ey = y + 21;
        for (int dx = -7; dx <= 7; dx++) {
            for (int dv = -7; dv <= 7; dv++) {
                double r = Math.sqrt(dx * dx + dv * dv);
                int x = cx + dx, yy = ey + dv;
                if (r > 4.5 && r <= 6.5) {
                    if (r > 5.6) for (int dz = -1; dz <= 1; dz++) b.trim(x, yy, cz + dz);
                    else b.floorAccent(x, yy, cz);
                } else if (r > 2.2 && r <= 3.2) {
                    b.set(x, yy, cz, LIGHT_BLUE_STAINED_GLASS);
                } else if (r <= 1.2) {
                    b.set(x, yy, cz, SEA_LANTERN);
                }
            }
        }
        b.hangLight(cx - 2, ey - 6, cz, 2);
        b.hangLight(cx + 2, ey - 6, cz, 2);
        dais(b, cx, y, cz, b.p.stairs, b.p.accent);
        b.altar(cx, y + 2, cz);
        b.chest(cx - 2, y + 1, cz - plat + 2, BlockFace.SOUTH);
        b.chest(cx + 2, y + 1, cz - plat + 2, BlockFace.SOUTH);
        b.lectern(cx, y + 1, cz + 6, BlockFace.SOUTH);
        diagonalSpawns(b, cx, y, cz, ring - 2);
    }

    /** Floor roles: inlay border, lapis rings and a four-armed spiral of wind lines. */
    private static int tempestFloor(int dx, int dz, double d, int plat) {
        if (d > plat - 1.5) return 1;
        if (Math.abs(d - (plat - 2)) < 0.5 || Math.abs(d - 4.5) < 0.5) return 2;
        if (d > 5.5 && d < plat - 3.5) {
            double s = Math.atan2(dz, dx) * 4 + d * 0.55;
            double ph = ((s % TAU) + TAU) % TAU;
            if (Math.abs(ph - Math.PI) * d / 4 < 0.6) return 1;
        }
        return 0;
    }

    /** Wool cloud banks clinging to the rim and drifting under the island: white tops, grey bellies. */
    private static void clouds(Builder b, int cx, int y, int cz, int plat, int reach) {
        int outer = Math.min(plat + 3, reach);
        double max = Math.min(plat + 2.5, reach - 0.5);
        for (int dx = -outer; dx <= outer; dx++) {
            for (int dz = -outer; dz <= outer; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > max || d < plat - 7) continue;
                for (int yy = -9; yy <= 0; yy++) {
                    boolean skirt = yy >= -4 && d > plat - 1.5;
                    boolean bank = yy <= -6 && d < plat + 1;
                    if (!skirt && !bank || yy == 0 && d <= plat + 0.5) continue;
                    int x = cx + dx, z = cz + dz;
                    if (!b.cluster(x, y + yy, z, 0.3, 2.8, 30) || !b.type(x, y + yy, z).isAir()) continue;
                    b.set(x, y + yy, z, yy >= -2 || yy == -6 ? WHITE_WOOL : LIGHT_GRAY_WOOL);
                }
            }
        }
    }

    // ------------------------------------------------------------------ starfall sanctum

    static void starfallSanctum(Builder b, int cx, int y, int cz, int reach) {
        int plat = Math.max(13, Math.min(20, reach - 1));
        double craterR = Math.min(5.5, plat * 0.3);
        int ccx = cx, ccz = cz - (int) Math.round(plat - craterR - 0.5);
        Set<Long> rail = new HashSet<>();
        for (int dx = -plat; dx <= plat; dx++) {
            for (int dz = -plat; dz <= plat; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plat + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                underside(b, x, y, z, depth(b, x, z, plat, d), b.p.base, VOID_ROCK);
                if (d > plat - 0.5) {
                    b.base(x, y, z);
                    rail.add(key(x, z));
                } else if (d > plat - 1.5) {
                    b.trim(x, y, z);
                } else if (Math.abs(d - (plat - 2)) < 0.5 || Math.abs(d - 10) < 0.5 || Math.abs(d - 4.3) < 0.5) {
                    b.floorAccent(x, y, z);
                } else if (d < 9.5) {
                    b.set(x, y, z, POLISHED_BLACKSTONE);
                } else {
                    double a = Math.atan2(dz, dx), step = TAU / 12;
                    double off = Math.abs(a / step - Math.round(a / step)) * step * d;
                    b.pave(x, y, z, off < 0.5 ? 1 : 0);
                }
            }
        }
        rails(b, rail, y + 1, b.p.fence);
        // the star map: white constellation lines between glowing stars
        for (int[][] c : CONSTELLATIONS) {
            for (int i = 0; i + 1 < c.length; i++)
                line(b, cx + c[i][0], y, cz + c[i][1], cx + c[i + 1][0], y, cz + c[i + 1][1], SMOOTH_QUARTZ);
            for (int[] s : c) b.set(cx + s[0], y, cz + s[1], GLOWSTONE);
        }
        for (int[] s : LONE_STARS) b.set(cx + s[0], y, cz + s[1], GLOWSTONE);
        crater(b, cx, y, cz, ccx, ccz, craterR, plat);
        meteor(b, ccx, y, ccz);
        // colonnade with gold capitals, broken off where the meteor struck
        int ring = plat - 3, cols = 12;
        for (int k = 0; k < cols; k++) {
            double a = k * TAU / cols;
            int px = cx + (int) Math.round(Math.cos(a) * ring), pz = cz + (int) Math.round(Math.sin(a) * ring);
            if (Math.hypot(px - ccx, pz - ccz) < craterR + 2.5) continue;
            b.column(px, y + 1, pz, y + 6);
            b.set(px, y + 7, pz, b.p.accent);
            b.facing(px, y + 8, pz, END_ROD, BlockFace.UP);
            BlockFace in = Builder.facingTo(px, pz, cx, cz);
            b.banner(px + in.getModX(), y + 5, pz + in.getModZ(), in);
        }
        dais(b, cx, y, cz, b.p.stairs, b.p.trim);
        b.set(cx, y + 1, cz, GOLD_BLOCK);
        b.altar(cx, y + 2, cz);
        b.chest(cx - 7, y + 1, cz - 13, BlockFace.SOUTH);
        b.chest(cx + 7, y + 1, cz - 13, BlockFace.SOUTH);
        b.lectern(cx, y + 1, cz + 6, BlockFace.SOUTH);
        diagonalSpawns(b, cx, y, cz, 14);
    }

    /** Impact bowl at the island edge: obsidian and magma core, blackstone slopes, a gilded rim and thrown ejecta. */
    private static void crater(Builder b, int cx, int y, int cz, int ccx, int ccz, double r, int plat) {
        int ir = (int) Math.ceil(r + 2.2);
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                double dc = Math.sqrt(dx * dx + dz * dz);
                int x = ccx + dx, z = ccz + dz;
                double d = Math.hypot(x - cx, z - cz);
                if (dc > r) {
                    if (dc <= r + 2.2 && d >= 10.5 && d <= plat - 1.5 && b.cluster(x, y, z, 0.45, 1.8, 41))
                        b.set(x, y, z, dc < r + 1 ? GILDED_BLACKSTONE : BLACKSTONE);
                    continue;
                }
                int dep = (int) Math.round(4.2 * (1 - (dc / r) * (dc / r)));
                if (dep <= 0) continue;
                for (int yy = y - dep + 1; yy <= y; yy++) b.air(x, yy, z);
                Material s = dc < r * 0.45 ? (b.cluster(x, y, z, 0.35, 2, 40) ? MAGMA_BLOCK : OBSIDIAN)
                        : dc < r * 0.8 ? BLACKSTONE : GILDED_BLACKSTONE;
                b.set(x, y - dep, z, s);
                b.set(x, y - dep - 1, z, BLACKSTONE);
                b.set(x, y - dep - 2, z, BLACKSTONE);
            }
        }
    }

    /** A blackstone meteor core bristling with tilted star-metal shards (gold and crying obsidian) tipped with light. */
    private static void meteor(Builder b, int ccx, int y, int ccz) {
        double mx = ccx + 0.5, my = y - 2.0, mz = ccz + 0.5;
        int ir = 3;
        for (int dx = -ir; dx <= ir; dx++)
            for (int dy = -ir; dy <= ir; dy++)
                for (int dz = -ir; dz <= ir; dz++) {
                    int x = ccx + dx, yy = (int) Math.floor(my) + dy, z = ccz + dz;
                    double d = Math.sqrt(Math.pow(x + 0.5 - mx, 2) + Math.pow(yy + 0.5 - my, 2) + Math.pow(z + 0.5 - mz, 2));
                    if (d <= 2.3) b.set(x, yy, z, b.cluster(x, yy, z, 0.3, 1.5, 42) ? CRYING_OBSIDIAN : BLACKSTONE);
                }
        int shards = 6;
        double start = b.r.nextDouble() * TAU;
        for (int i = 0; i < shards; i++) {
            double az = start + i * TAU / shards + b.r.nextDouble() * 0.4;
            boolean towardAltar = Math.sin(az) > 0.5;
            double tilt = Math.toRadians(towardAltar ? 8 : 18 + b.r.nextDouble() * 18);
            double len = towardAltar ? 5 : 7 + b.r.nextInt(5);
            double ux = Math.cos(az) * Math.sin(tilt), uy = Math.cos(tilt), uz = Math.sin(az) * Math.sin(tilt);
            double sx = mx + Math.cos(az), sy = my, sz = mz + Math.sin(az);
            for (double t = 0; t <= len; t += 0.5) {
                double f = t / len;
                Material m = i % 2 == 0 ? (f > 0.7 ? GOLD_BLOCK : RAW_GOLD_BLOCK) : (f > 0.7 ? AMETHYST_BLOCK : CRYING_OBSIDIAN);
                ball(b, sx + ux * t, sy + uy * t, sz + uz * t, 1.2 * (1 - f) + 0.6, m);
            }
            double tl = len + 0.9;
            b.facing((int) Math.floor(sx + ux * tl), (int) Math.floor(sy + uy * tl), (int) Math.floor(sz + uz * tl), END_ROD, BlockFace.UP);
        }
        for (int[] o : new int[][]{{1, 1}, {-1, 0}, {0, -1}, {-2, 1}}) {
            int x = ccx + o[0], z = ccz + o[1];
            for (int yy = y + 1; yy >= y - 5; yy--) {
                if (b.type(x, yy, z).isAir()) continue;
                if (yy < y + 1) b.facing(x, yy + 1, z, AMETHYST_CLUSTER, BlockFace.UP);
                break;
            }
        }
    }

    // ------------------------------------------------------------------ orbital relay station

    static void orbitalRelay(Builder b, int cx, int y, int cz, int reach) {
        int s = 11, c = 16;
        Set<Long> rail = new HashSet<>();
        // deck: quartz panels between light-grey seams, gold border, sea lanterns at the corners
        for (int dx = -s; dx <= s; dx++) {
            for (int dz = -s; dz <= s; dz++) {
                if (!oct(dx, dz, s, c)) continue;
                int x = cx + dx, z = cz + dz;
                boolean edge = !oct(dx + 1, dz, s, c) || !oct(dx - 1, dz, s, c) || !oct(dx, dz + 1, s, c) || !oct(dx, dz - 1, s, c);
                if (edge) {
                    b.trim(x, y, z);
                    rail.add(key(x, z));
                } else {
                    b.pave(x, y, z, dx % 4 == 0 || dz % 4 == 0 ? 1 : 0);
                }
            }
        }
        rails(b, rail, y + 1, b.p.fence);
        for (int[] l : new int[][]{{10, 4}, {10, -4}, {-10, 4}, {-10, -4}, {4, 10}, {-4, 10}, {4, -10}, {-4, -10}})
            b.set(cx + l[0], y, cz + l[1], SEA_LANTERN);
        hull(b, cx, y, cz, s, c);
        solarWings(b, cx, y, cz, Math.min(21, reach - 2));
        landingPad(b, cx, y, cz + 6);
        controlHut(b, cx, y, cz);
        mast(b, cx - 8, y, cz - 6, 16);
        mast(b, cx + 8, y, cz - 6, 12);
        dish(b, cx - 7, y, cz + 2, -1);
        dish(b, cx + 7, y, cz + 2, 1);
        // cargo by the pad
        b.chest(cx + 5, y + 1, cz + 8, BlockFace.WEST);
        for (int[] o : new int[][]{{6, 1, 8}, {5, 1, 9}, {5, 2, 9}, {-5, 1, 8}, {-6, 1, 8}, {-5, 1, 9}, {-5, 2, 8}})
            b.facing(cx + o[0], y + o[1], cz + o[2], BARREL, BlockFace.UP);
        b.spawn(cx - 5, y + 1, cz - 1);
        b.spawn(cx + 5, y + 1, cz - 1);
        b.spawn(cx, y + 1, cz + 6);
        b.spawn(cx, y + 1, cz - 6);
        b.spawn(cx - 8, y + 1, cz + 7);
    }

    private static boolean oct(int dx, int dz, int s, int c) {
        return Math.abs(dx) <= s && Math.abs(dz) <= s && Math.abs(dx) + Math.abs(dz) <= c;
    }

    /** Stepped mechanical hull under the deck: iron rim, grey plating, a glowing core, thrusters and dangling chains. */
    private static void hull(Builder b, int cx, int y, int cz, int s, int c) {
        for (int k = 1; k <= 6; k++) {
            int sk = s - k, ck = c - (int) Math.round(k * 1.6);
            for (int dx = -sk; dx <= sk; dx++) {
                for (int dz = -sk; dz <= sk; dz++) {
                    if (!oct(dx, dz, sk, ck)) continue;
                    boolean edge = !oct(dx + 1, dz, sk, ck) || !oct(dx - 1, dz, sk, ck) || !oct(dx, dz + 1, sk, ck) || !oct(dx, dz - 1, sk, ck);
                    Material m = k == 1 ? IRON_BLOCK : edge && k % 2 == 0 ? WHITE_CONCRETE : LIGHT_GRAY_CONCRETE;
                    b.set(cx + dx, y - k, cz + dz, m);
                    if (k == 1 && !oct(dx, dz, s - 2, c - 3) && Math.floorMod(dx * 7 + dz * 3, 9) == 0)
                        b.chain(cx + dx, y - 2, cz + dz, y - 3 - Math.floorMod(dx + dz, 3));
                }
            }
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) b.set(cx + dx, y - 6, cz + dz, SEA_LANTERN);
        b.facing(cx, y - 7, cz, END_ROD, BlockFace.DOWN);
        for (int[] t : new int[][]{{3, 3}, {-3, 3}, {3, -3}, {-3, -3}}) b.facing(cx + t[0], y - 7, cz + t[1], LIGHTNING_ROD, BlockFace.DOWN);
    }

    /** Two solar wings of daylight detectors on iron spars, with a navigation light at each tip. */
    private static void solarWings(Builder b, int cx, int y, int cz, int end) {
        for (int side : new int[]{-1, 1}) {
            for (int dz = -1; dz <= 1; dz++) {
                b.set(cx + side * 12, y, cz + dz, IRON_BLOCK);
                b.set(cx + side * 12, y - 1, cz + dz, IRON_BLOCK);
            }
            for (int dx = 13; dx <= end; dx++) {
                int x = cx + side * dx;
                b.set(x, y - 1, cz, IRON_BLOCK);
                for (int dz = -3; dz <= 3; dz++) {
                    b.set(x, y, cz + dz, DAYLIGHT_DETECTOR);
                    if ((dx - 13) % 4 == 0 && dz != 0) b.set(x, y - 1, cz + dz, LIGHT_GRAY_CONCRETE);
                }
            }
            b.facing(cx + side * (end + 1), y - 1, cz, END_ROD, side > 0 ? BlockFace.EAST : BlockFace.WEST);
        }
    }

    /** Grey pad with a yellow border, a white H and lit corners. */
    private static void landingPad(Builder b, int px, int y, int pz) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int ax = Math.abs(dx), az = Math.abs(dz);
                Material m;
                if (ax == 3 && az == 3) m = SEA_LANTERN;
                else if (ax == 3 || az == 3) m = YELLOW_CONCRETE;
                else if (ax == 2 || dz == 0) m = WHITE_CONCRETE;
                else m = GRAY_CONCRETE;
                b.set(px + dx, y, pz + dz, m);
            }
        }
    }

    /** Control hut: quartz walls on an iron course, glass sides, screens and levers inside, an iron door with buttons. */
    private static void controlHut(Builder b, int cx, int y, int cz) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -9; dz <= -4; dz++) {
                int x = cx + dx, z = cz + dz;
                boolean edgeX = Math.abs(dx) == 3, edgeZ = dz == -9 || dz == -4;
                b.roof(x, y + 5, z);
                for (int yy = 1; yy <= 4; yy++) {
                    if (!edgeX && !edgeZ) b.air(x, y + yy, z);
                    else if (edgeX && edgeZ) b.axis(x, y + yy, z, b.p.pillar, Axis.Y);
                    else if (dz == -4 && dx == 0) {
                        if (yy >= 3) b.wall(x, y + yy, z);
                    } else if (yy == 1) b.base(x, y + yy, z);
                    else if (yy == 4) b.wall(x, y + yy, z);
                    else if (dz == -9) b.set(x, y + yy, z, TINTED_GLASS);
                    else if (dz == -4 && Math.abs(dx) == 1) b.wall(x, y + yy, z);
                    else if (edgeZ) connect(b, x, y + yy, z, b.p.window, BlockFace.EAST, BlockFace.WEST);
                    else connect(b, x, y + yy, z, b.p.window, BlockFace.NORTH, BlockFace.SOUTH);
                }
            }
        }
        for (int dx = -4; dx <= 4; dx++)
            for (int dz = -10; dz <= -3; dz++)
                if (Math.abs(dx) == 4 || dz == -10 || dz == -3) b.slab(cx + dx, y + 5, cz + dz, false);
        b.set(cx, y + 5, cz - 6, SEA_LANTERN);
        for (int half = 0; half < 2; half++) {
            BlockData d = IRON_DOOR.createBlockData();
            if (d instanceof Door door) {
                door.setFacing(BlockFace.SOUTH);
                door.setHalf(half == 0 ? Bisected.Half.BOTTOM : Bisected.Half.TOP);
                door.setHinge(Door.Hinge.LEFT);
            }
            b.set(cx, y + 1 + half, cz - 4, d);
        }
        attached(b, cx + 1, y + 2, cz - 3, POLISHED_BLACKSTONE_BUTTON, FaceAttachable.AttachedFace.WALL, BlockFace.SOUTH);
        attached(b, cx + 1, y + 2, cz - 5, POLISHED_BLACKSTONE_BUTTON, FaceAttachable.AttachedFace.WALL, BlockFace.NORTH);
        // console desk with levers under the screens, a chest at each end
        for (int dx = -1; dx <= 1; dx++) b.base(cx + dx, y + 1, cz - 8);
        attached(b, cx - 1, y + 2, cz - 8, LEVER, FaceAttachable.AttachedFace.FLOOR, BlockFace.SOUTH);
        attached(b, cx + 1, y + 2, cz - 8, LEVER, FaceAttachable.AttachedFace.FLOOR, BlockFace.SOUTH);
        b.chest(cx - 2, y + 1, cz - 8, BlockFace.SOUTH);
        b.chest(cx + 2, y + 1, cz - 8, BlockFace.SOUTH);
        b.banner(cx - 3, y + 3, cz - 3, BlockFace.SOUTH);
        b.banner(cx + 3, y + 3, cz - 3, BlockFace.SOUTH);
        for (int k = 6; k <= 10; k++) b.set(cx + 2, y + k, cz - 8, IRON_BARS);
        b.set(cx + 2, y + 11, cz - 8, LIGHTNING_ROD);
        b.facing(cx + 2, y + 12, cz - 8, END_ROD, BlockFace.UP);
    }

    /** Antenna mast on a stepped plinth: iron bar lattice with cross arms, a lightning rod and a beacon light. */
    private static void mast(Builder b, int x, int y, int z, int h) {
        b.set(x, y + 1, z, IRON_BLOCK);
        for (BlockFace f : Builder.CARDINAL) b.stairs(x + f.getModX(), y + 1, z + f.getModZ(), QUARTZ_STAIRS, f.getOppositeFace(), false);
        for (int k = 2; k <= h; k++) {
            if (k % 4 == 0) {
                connect(b, x, y + k, z, IRON_BARS, BlockFace.EAST, BlockFace.WEST);
                connect(b, x + 1, y + k, z, IRON_BARS, BlockFace.WEST);
                connect(b, x - 1, y + k, z, IRON_BARS, BlockFace.EAST);
            } else {
                b.set(x, y + k, z, IRON_BARS);
            }
        }
        b.set(x, y + h + 1, z, LIGHTNING_ROD);
        b.facing(x, y + h + 2, z, END_ROD, BlockFace.UP);
    }

    /** Parabolic dish on a pillar mount, tilted up and outward, with a feed horn on its axis. */
    private static void dish(Builder b, int x, int y, int z, int side) {
        b.set(x, y + 1, z, IRON_BLOCK);
        b.pillar(x, y + 2, z, y + 4);
        // a shallow parabolic bowl tilted towards {@code side}: white face, light gray rim, no holes between steps
        int r = 4;
        double[][] h = new double[2 * r + 3][2 * r + 3];
        for (int dx = -r - 1; dx <= r + 1; dx++)
            for (int dz = -r - 1; dz <= r + 1; dz++)
                h[dx + r + 1][dz + r + 1] = 0.22 * (dx * dx + dz * dz) - 0.45 * dx * side;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > r + 0.3) continue;
                int i = dx + r + 1, k = dz + r + 1;
                int top = (int) Math.round(h[i][k]);
                int low = top;
                for (int[] n : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) low = Math.min(low, (int) Math.round(h[i + n[0]][k + n[1]]) + 1);
                Material m = d > r - 0.8 ? LIGHT_GRAY_CONCRETE : WHITE_CONCRETE;
                for (int yy = Math.min(low, top); yy <= top; yy++) b.set(x + dx, y + 5 + yy, z + dz, m);
            }
        }
        b.set(x, y + 5, z, IRON_BLOCK);
        b.set(x, y + 6, z, IRON_BARS);
        b.set(x, y + 7, z, IRON_BARS);
        b.facing(x, y + 8, z, END_ROD, BlockFace.UP);
    }

    // ------------------------------------------------------------------ voidspire

    static void voidspire(Builder b, int cx, int y, int cz, int reach) {
        int plaza = 9;
        Generators.level(b, cx, y, cz, plaza + 0.5, 10, null);
        Set<Long> rail = new HashSet<>();
        for (int dx = -plaza; dx <= plaza; dx++) {
            for (int dz = -plaza; dz <= plaza; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plaza + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                if (d > plaza - 0.5) {
                    b.base(x, y, z);
                    rail.add(key(x, z));
                } else if (Math.abs(d - 7) < 0.5) {
                    b.pave(x, y, z, dx == 0 || dz == 0 ? 2 : 1);
                } else if (Math.abs(dx) <= 1 && dz > 4) {
                    b.inlay(x, y, z);
                }
            }
        }
        rails(b, rail, y + 1, b.p.fence);
        railLights(b, rail, cx, y, cz, plaza, 8);
        // the crooked tower: leans as it rises, swells into the chamber, then hooks over at the tip
        int height = b.between(30, 36), chamber = height - 12, top = chamber + 4;
        int sz = b.chance(0.5) ? 1 : -1, hx = b.chance(0.5) ? 1 : -1;
        List<int[]> rods = new ArrayList<>();
        double ccx = cx + 0.5, ccz = cz + 0.5, tx = ccx, tz = ccz;
        for (int h = 1; h <= height; h++) {
            double ox, oz, rad;
            if (h < chamber) {
                double t = (double) h / chamber;
                ox = 0.8 * Math.sin(Math.PI * t);
                oz = sz * 1.3 * Math.pow(t, 1.5);
                rad = 5.5 - 2.5 * t;
            } else if (h <= top) {
                ox = 0;
                oz = sz * 1.3;
                rad = 3.6;
            } else {
                double t = (double) (h - top) / (height - top);
                ox = hx * 2.6 * t * t;
                oz = sz * (1.3 + 0.9 * t);
                rad = 2.8 * (1 - t) + 0.6;
            }
            double sx = cx + 0.5 + ox, sz2 = cz + 0.5 + oz;
            boolean hollow = h < top;
            int row = (int) Math.floor(sz2);
            for (int x = cx - 9; x <= cx + 9; x++) {
                for (int z = cz - 9; z <= cz + 9; z++) {
                    double ddx = x + 0.5 - sx, ddz = z + 0.5 - sz2, d = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (d > rad + 0.3) continue;
                    boolean shell = !hollow || d > rad - 0.8;
                    if (x == cx && z == cz && h <= chamber) b.pillar(x, y + h, z, y + h);
                    else if (h <= 3 && x == cx && z > cz + 1) b.air(x, y + h, z);
                    else if (!shell) {
                        if (h == chamber) b.floor(x, y + h, z);
                        else b.air(x, y + h, z);
                    } else if (h > chamber && h <= chamber + 2 && z == row) b.air(x, y + h, z);
                    else if (h == 1) b.base(x, y + h, z);
                    else if (vein(ddx, ddz, d, h)) {
                        b.set(x, y + h, z, h % 7 == 0 ? CRYING_OBSIDIAN : OBSIDIAN);
                        if (h % 6 == 3 && d > rad - 0.8) rods.add(new int[]{x, y + h, z, (int) Math.signum(ddx * 10), (int) Math.signum(ddz * 10)});
                    } else b.wall(x, y + h, z);
                }
            }
            if (h < chamber) Generators.ladder(b, cx + 1, y + h, cz, BlockFace.EAST);
            if (h == chamber) {
                ccx = sx;
                ccz = sz2;
            }
            tx = sx;
            tz = sz2;
        }
        b.air(cx + 1, y + chamber, cz);
        Generators.ladder(b, cx + 1, y + chamber, cz, BlockFace.EAST);
        for (int[] rd : rods) {
            BlockFace f = cardinal(rd[3], rd[4]);
            int x = rd[0] + f.getModX(), z = rd[2] + f.getModZ();
            if (b.type(x, rd[1], z).isAir()) b.facing(x, rd[1], z, END_ROD, f);
        }
        b.facing((int) Math.floor(tx), y + height + 1, (int) Math.floor(tz), END_ROD, BlockFace.UP);
        balcony(b, ccx, ccz, y + chamber, 3.6);
        int fx = (int) Math.floor(ccx), fz = (int) Math.floor(ccz);
        b.chest(fx - 1, y + chamber + 1, fz, BlockFace.EAST);
        b.chain(fx + 1, y + chamber + 3, fz - 1, y + chamber + 3);
        b.lantern(fx + 1, y + chamber + 2, fz - 1, SOUL_LANTERN, true);
        b.spawn(fx, y + chamber + 1, fz);
        // broken chunks drifting around the top
        for (int k = 0; k < 4; k++) {
            double a = k * TAU / 4 + b.r.nextDouble() * 0.8, dist = 6 + b.r.nextDouble() * 1.5;
            chunk(b, ccx + Math.cos(a) * dist, y + chamber + 3 + k * 2, ccz + Math.sin(a) * dist);
        }
        b.lectern(cx - 2, y + 1, cz + 2, BlockFace.SOUTH);
        b.lantern(cx - 2, y + 1, cz - 2, SOUL_LANTERN, false);
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + 0.6;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (plaza - 2)), y + 1, cz + (int) Math.round(Math.sin(a) * (plaza - 2)));
        }
    }

    /** Two obsidian bands spiralling up the shell. */
    private static boolean vein(double ddx, double ddz, double d, int h) {
        double s = 2 * Math.atan2(ddz, ddx) + h * 0.42;
        double ph = ((s % TAU) + TAU) % TAU;
        return Math.abs(ph - Math.PI) * d / 2 < 1.1;
    }

    /** A torn-off lump of tower floating in the air: brick top, raw end stone below, a light hanging underneath. */
    private static void chunk(Builder b, double px, int py, double pz) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int x = (int) Math.floor(px) + dx, z = (int) Math.floor(pz) + dz;
                    double ex = (x + 0.5 - px) / 1.6, ey = dy / 1.1, ez = (z + 0.5 - pz) / 1.4;
                    if (ex * ex + ey * ey + ez * ez > 1) continue;
                    b.set(x, py + dy, z, dy >= 0 ? END_STONE_BRICKS : END_STONE);
                }
            }
        }
        b.facing((int) Math.floor(px), py - 2, (int) Math.floor(pz), END_ROD, BlockFace.DOWN);
    }

    // ------------------------------------------------------------------ serpent's spire

    static void serpentsSpire(Builder b, int cx, int y, int cz, int reach) {
        int plaza = Math.max(12, Math.min(19, reach - 1));
        int bz = cz - plaza / 2, az = cz + plaza / 2 + 1;
        Generators.level(b, cx, y, cz, plaza + 0.5, 12, null);
        Set<Long> rail = new HashSet<>();
        for (int dx = -plaza; dx <= plaza; dx++) {
            for (int dz = -plaza; dz <= plaza; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plaza + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                double da = Math.hypot(dx, z - az);
                if (d > plaza - 0.5) {
                    b.base(x, y, z);
                    rail.add(key(x, z));
                } else if (Math.abs(d - (plaza - 2)) < 0.5) {
                    b.inlay(x, y, z);
                } else if (Math.abs(da - 5) < 0.5) {
                    b.floorAccent(x, y, z);
                } else if (Math.abs(dx) <= 1 && z > bz + 5 && z < az - 3) {
                    b.inlay(x, y, z);
                }
            }
        }
        rails(b, rail, y + 1, b.p.fence);
        railLights(b, rail, cx, y, cz, plaza, 12);
        // the fight floor: a low dais with the altar, end rods either side, obelisks only out at the edge
        dais(b, cx, y, az, b.p.stairs, b.p.trim);
        b.altar(cx, y + 2, az);
        b.light(cx - 4, y + 1, az, false);
        b.light(cx + 4, y + 1, az, false);
        for (int deg : new int[]{45, -45, 100, -100}) {
            double a = Math.toRadians(deg);
            int ox = cx + (int) Math.round(Math.sin(a) * (plaza - 3)), oz = cz + (int) Math.round(Math.cos(a) * (plaza - 3));
            b.column(ox, y + 1, oz, y + 6);
            b.facing(ox, y + 7, oz, END_ROD, BlockFace.UP);
            BlockFace in = Builder.facingTo(ox, oz, cx, cz);
            b.banner(ox + in.getModX(), y + 4, oz + in.getModZ(), in);
        }
        int height = b.between(40, 44), chamber = height - 14;
        spireBody(b, cx, y, bz, height, chamber);
        serpent(b, cx, y, bz, height);
        crown(b, cx, y + height, bz);
        b.chest(cx - 1, y + chamber + 1, bz, BlockFace.EAST);
        b.chain(cx, y + chamber + 3, bz - 1, y + chamber + 3);
        b.lantern(cx, y + chamber + 2, bz - 1, SOUL_LANTERN, true);
        b.spawn(cx, y + chamber + 1, bz + 1);
        b.chest(cx + 2, y + 1, bz + 7, BlockFace.SOUTH);
        b.lantern(cx - 2, y + 1, bz + 7, SOUL_LANTERN, false);
        b.lectern(cx - 2, y + 1, bz + 2, BlockFace.SOUTH);
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + 0.6;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (plaza - 3)), y + 1, cz + (int) Math.round(Math.sin(a) * (plaza - 3)));
        }
    }

    /** Fluted tapering spire: purpur ribs, purpur bands every six courses, inner ladder shaft and a balconied chamber. */
    private static void spireBody(Builder b, int bx, int y, int bz, int height, int chamber) {
        for (int h = 1; h <= height; h++) {
            double rad = 6.0 - 3.6 * h / height;
            int ir = (int) Math.ceil(rad);
            for (int dx = -ir; dx <= ir; dx++) {
                for (int dz = -ir; dz <= ir; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > rad + 0.3) continue;
                    int x = bx + dx, z = bz + dz;
                    boolean outer = d > rad - 0.8, shell = outer || h > chamber + 3;
                    if (dx == 0 && dz == 0 && h <= chamber) b.pillar(x, y + h, z, y + h);
                    else if (h <= 3 && dx == 0 && dz > 0) b.air(x, y + h, z);
                    else if (!shell) {
                        if (h == chamber) b.floor(x, y + h, z);
                        else b.air(x, y + h, z);
                    } else if (h > chamber && h <= chamber + 2 && dz == 0 && Math.abs(dx) >= 2) b.air(x, y + h, z);
                    else if (h == 1) b.base(x, y + h, z);
                    else if (h % 6 == 0) b.trim(x, y + h, z);
                    else if (outer && d > 0 && rib(dx, dz, d)) b.axis(x, y + h, z, b.p.pillar, Axis.Y);
                    else b.wall(x, y + h, z);
                }
            }
            if (h < chamber) Generators.ladder(b, bx + 1, y + h, bz, BlockFace.EAST);
        }
        b.air(bx + 1, y + chamber, bz);
        Generators.ladder(b, bx + 1, y + chamber, bz, BlockFace.EAST);
        balcony(b, bx + 0.5, bz + 0.5, y + chamber, 6.0 - 3.6 * chamber / height);
    }

    private static boolean rib(int dx, int dz, double d) {
        double step = Math.PI / 4, a = Math.atan2(dz, dx);
        return Math.abs(a / step - Math.round(a / step)) * step * d < 0.5;
    }

    /** The stone serpent: a thick striped body coiling up the spire from a tapering tail to a fanged head. */
    private static void serpent(Builder b, int bx, int y, int bz, int height) {
        double turns = 2.4, th0 = Math.PI / 2 + 0.8, total = turns * TAU, hEnd = height - 7.0;
        double ax = bx + 0.5, az = bz + 0.5;
        double th = th0, s = 0, nextSpine = 3;
        double px = ax, py = y, pz = az;
        while (th < th0 + total) {
            double t = (th - th0) / total;
            double h = 1.5 + t * (hEnd - 1.5);
            double ring = 6.0 - 3.6 * h / height + 1.7;
            double br = t < 0.12 ? 0.55 + 0.95 * t / 0.12 : t > 0.93 ? 1.7 : 1.5;
            px = ax + Math.cos(th) * ring;
            py = y + h;
            pz = az + Math.sin(th) * ring;
            int stripe = (int) (s / 1.4) % 3;
            int ir = (int) Math.ceil(br);
            for (int dx = -ir; dx <= ir; dx++) {
                for (int dy = -ir; dy <= ir; dy++) {
                    for (int dz = -ir; dz <= ir; dz++) {
                        int x = (int) Math.floor(px) + dx, yy = (int) Math.floor(py) + dy, z = (int) Math.floor(pz) + dz;
                        double ex = x + 0.5 - px, ey = yy + 0.5 - py, ez = z + 0.5 - pz;
                        if (ex * ex + ey * ey + ez * ez > br * br) continue;
                        if (Math.hypot(x + 0.5 - ax, z + 0.5 - az) < ring - 0.4) b.set(x, yy, z, END_STONE_BRICKS);
                        else if (stripe == 0) b.axis(x, yy, z, PURPUR_PILLAR, Axis.Y);
                        else b.set(x, yy, z, PURPUR_BLOCK);
                    }
                }
            }
            if (s >= nextSpine && t > 0.1 && t < 0.92) {
                nextSpine += 2.8;
                int sx = (int) Math.floor(px), sy = (int) Math.floor(py + br - 0.5) + 1, sz = (int) Math.floor(pz);
                if (b.type(sx, sy, sz).isAir() && !b.type(sx, sy - 1, sz).isAir()) b.set(sx, sy, sz, END_STONE_BRICK_WALL);
            }
            th += 0.35 / ring;
            s += 0.35;
        }
        head(b, (int) Math.floor(px), (int) Math.floor(py), (int) Math.floor(pz), cardinal(-Math.sin(th), Math.cos(th)));
    }

    /** Serpent head: open jaw with end-rod fangs, crying obsidian eyes with glints, a sloped snout and two horns. */
    private static void head(Builder b, int ox, int oy, int oz, BlockFace f) {
        int lx = -f.getModZ(), lz = f.getModX();
        for (int l = 0; l <= 4; l++) {
            for (int w = -1; w <= 1; w++) {
                int x = ox + f.getModX() * l + lx * w, z = oz + f.getModZ() * l + lz * w;
                b.set(x, oy - 2, z, END_STONE_BRICKS);
                if (l <= 1) b.set(x, oy - 1, z, PURPUR_BLOCK);
                else if (l == 4 && w != 0) b.facing(x, oy - 1, z, END_ROD, BlockFace.DOWN);
                else b.air(x, oy - 1, z);
                b.set(x, oy, z, PURPUR_BLOCK);
                if (l <= 3) b.set(x, oy + 1, z, l == 3 && w != 0 ? CRYING_OBSIDIAN : PURPUR_BLOCK);
                else b.stairs(x, oy + 1, z, PURPUR_STAIRS, f.getOppositeFace(), false);
                if (l <= 2) b.slab(x, oy + 2, z, PURPUR_SLAB, false);
            }
        }
        for (int w : new int[]{-1, 1}) {
            int x = ox + lx * w, z = oz + lz * w;
            b.set(x, oy + 2, z, END_STONE_BRICK_WALL);
            b.set(x, oy + 3, z, END_STONE_BRICK_WALL);
            int gx = ox + f.getModX() * 3 + lx * w * 2, gz = oz + f.getModZ() * 3 + lz * w * 2;
            b.facing(gx, oy + 1, gz, END_ROD, w > 0 ? cardinal(lx, lz) : cardinal(-lx, -lz));
        }
    }

    /** Ring-shaped summit: a torus crown on four spokes around a crying-obsidian socket. */
    private static void crown(Builder b, int bx, int top, int bz) {
        b.axis(bx, top + 1, bz, PURPUR_PILLAR, Axis.Y);
        b.axis(bx, top + 2, bz, PURPUR_PILLAR, Axis.Y);
        b.set(bx, top + 3, bz, CRYING_OBSIDIAN);
        b.facing(bx, top + 4, bz, END_ROD, BlockFace.UP);
        int cy = top + 2;
        double major = 4.5, minor = 1.15;
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    double q = Math.hypot(Math.hypot(dx, dz) - major, dy);
                    if (q > minor) continue;
                    b.set(bx + dx, cy + dy, bz + dz, dy > 0 ? PURPUR_BLOCK : END_STONE_BRICKS);
                }
            }
        }
        for (BlockFace f : Builder.CARDINAL) {
            Axis axis = f.getModX() != 0 ? Axis.X : Axis.Z;
            for (int k = 1; k <= 3; k++) b.axis(bx + f.getModX() * k, cy, bz + f.getModZ() * k, PURPUR_PILLAR, axis);
        }
        for (int k = 0; k < 8; k++) {
            double a = k * TAU / 8;
            int x = bx + (int) Math.round(Math.cos(a) * major), z = bz + (int) Math.round(Math.sin(a) * major);
            int yy = cy + 1;
            while (yy < cy + 3 && !b.type(x, yy, z).isAir()) yy++;
            if (b.type(x, yy, z).isAir()) b.facing(x, yy, z, END_ROD, BlockFace.UP);
        }
    }

    // ------------------------------------------------------------------ shared helpers

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** Railing (walls, fences or bars) on the given columns at height y, joined to its neighbours. */
    private static void rails(Builder b, Set<Long> cells, int y, Material m) {
        for (long k : cells) {
            int x = (int) (k >> 32), z = (int) k;
            boolean n = cells.contains(key(x, z - 1)), s = cells.contains(key(x, z + 1));
            boolean e = cells.contains(key(x + 1, z)), w = cells.contains(key(x - 1, z));
            BlockData d = m.createBlockData();
            if (d instanceof Wall wall) {
                if (n) wall.setHeight(BlockFace.NORTH, Wall.Height.LOW);
                if (s) wall.setHeight(BlockFace.SOUTH, Wall.Height.LOW);
                if (e) wall.setHeight(BlockFace.EAST, Wall.Height.LOW);
                if (w) wall.setHeight(BlockFace.WEST, Wall.Height.LOW);
                wall.setUp(!(n && s && !e && !w || e && w && !n && !s));
            } else if (d instanceof MultipleFacing mf) {
                face(mf, BlockFace.NORTH, n);
                face(mf, BlockFace.SOUTH, s);
                face(mf, BlockFace.EAST, e);
                face(mf, BlockFace.WEST, w);
            }
            b.set(x, y, z, d);
        }
    }

    /** End rods on top of {@code count} evenly spaced rail posts. */
    private static void railLights(Builder b, Set<Long> rail, int cx, int y, int cz, int rad, int count) {
        for (int k = 0; k < count; k++) {
            double a = k * TAU / count;
            int x = cx + (int) Math.round(Math.cos(a) * rad), z = cz + (int) Math.round(Math.sin(a) * rad);
            if (rail.contains(key(x, z))) b.facing(x, y + 2, z, END_ROD, BlockFace.UP);
        }
    }

    private static void face(MultipleFacing mf, BlockFace f, boolean on) {
        if (mf.getAllowedFaces().contains(f)) mf.setFace(f, on);
    }

    /** A pane, bar or fence joined toward the given sides. */
    private static void connect(Builder b, int x, int y, int z, Material m, BlockFace... faces) {
        BlockData d = m.createBlockData();
        if (d instanceof MultipleFacing mf) for (BlockFace f : faces) face(mf, f, true);
        b.set(x, y, z, d);
    }

    /** A button or lever on a wall or floor. */
    private static void attached(Builder b, int x, int y, int z, Material m, FaceAttachable.AttachedFace on, BlockFace f) {
        BlockData d = m.createBlockData();
        if (d instanceof Switch sw) {
            sw.setAttachedFace(on);
            sw.setFacing(f);
        }
        b.set(x, y, z, d);
    }

    /** Island underside: horizontal rock strata (gently waved) under a first course of {@code first}. */
    private static void underside(Builder b, int x, int y, int z, int depth, Material first, Material[] strata) {
        int wob = (int) (b.noise(x, 0, z, 6, 21) * 3);
        for (int k = 1; k <= depth; k++) b.set(x, y - k, z, k == 1 ? first : strata[Math.floorMod((k + wob) / 3, strata.length)]);
    }

    /** Depth of the inverted island cone under (x, z), deepest in the middle. */
    private static int depth(Builder b, int x, int z, double plat, double d) {
        return (int) Math.round((plat - d) * 0.9 + 1 + b.noise(x, 0, z, 4, 22) * 3);
    }

    /** Low round dais: one ring of stairs facing in around a flat top. */
    private static void dais(Builder b, int cx, int y, int cz, Material stairs, Material top) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.4) continue;
                if (d > 2.4) b.stairs(cx + dx, y + 1, cz + dz, stairs, Builder.facingTo(cx + dx, cz + dz, cx, cz), false);
                else b.set(cx + dx, y + 1, cz + dz, top);
            }
        }
    }

    /** Balcony around a spire chamber: a slab ledge with a railing on its outer edge. */
    private static void balcony(Builder b, double ccx, double ccz, int y, double r) {
        Set<Long> rail = new HashSet<>();
        int fx = (int) Math.floor(ccx), fz = (int) Math.floor(ccz), ir = (int) Math.ceil(r + 2);
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                int x = fx + dx, z = fz + dz;
                double d = Math.hypot(x + 0.5 - ccx, z + 0.5 - ccz);
                if (d <= r + 0.3 || d > r + 1.9) continue;
                b.slab(x, y, z, false);
                if (d > r + 1.0) rail.add(key(x, z));
            }
        }
        rails(b, rail, y + 1, b.p.fence);
    }

    private static void line(Builder b, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int n = Math.max(Math.abs(x2 - x1), Math.max(Math.abs(y2 - y1), Math.abs(z2 - z1)));
        for (int i = 0; i <= n; i++) {
            double t = n == 0 ? 0 : (double) i / n;
            b.set((int) Math.round(x1 + (x2 - x1) * t), (int) Math.round(y1 + (y2 - y1) * t), (int) Math.round(z1 + (z2 - z1) * t), m);
        }
    }

    /** Every block whose centre lies within {@code r} of the point. */
    private static void ball(Builder b, double px, double py, double pz, double r, Material m) {
        int ir = (int) Math.ceil(r);
        for (int dx = -ir; dx <= ir; dx++)
            for (int dy = -ir; dy <= ir; dy++)
                for (int dz = -ir; dz <= ir; dz++) {
                    int x = (int) Math.floor(px) + dx, y = (int) Math.floor(py) + dy, z = (int) Math.floor(pz) + dz;
                    double ex = x + 0.5 - px, ey = y + 0.5 - py, ez = z + 0.5 - pz;
                    if (ex * ex + ey * ey + ez * ez <= r * r) b.set(x, y, z, m);
                }
    }

    private static BlockFace cardinal(double dx, double dz) {
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? BlockFace.EAST : BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    private static void diagonalSpawns(Builder b, int cx, int y, int cz, int rad) {
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * rad), y + 1, cz + (int) Math.round(Math.sin(a) * rad));
        }
    }
}
