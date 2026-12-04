package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Candle;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.block.data.type.SeaPickle;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;

import static org.bukkit.Material.*;

/**
 * The Drowned Athenaeum: a domed library on the sea floor. A round reading hall lined with shelves on two levels, a
 * ring gallery, desks around a great lectern under a chandelier, a cracked glass dome with stone ribs, and one side
 * caved in under sand and rubble where kelp now grows. Behind a door on the far side lies the Dry Archive, a sealed
 * room the sea never reached: dry air, candles and the archivist's chest.
 */
final class SunkenLibrary {

    private SunkenLibrary() {}

    private static final int R = 9;

    static void drownedAthenaeum(Builder b, int cx, int y, int cz, int reach) {
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));
        double fallAt = Math.toRadians(-60 + b.r.nextInt(120)); // collapse sector, centred toward local north
        int wallTop = 12;

        // platform and hall floor
        for (int u = -R - 2; u <= R + 2; u++) {
            for (int v = -R - 2; v <= R + 2; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d > R + 1.5) continue;
                p.footing(u, v, floorTile(b, p, u, v, d), STONE_BRICKS);
                for (int h = 1; h <= wallTop + 9; h++) {
                    Material want = b.wet && y + h <= b.seaLevel ? WATER : AIR;
                    if (p.type(u, h, v) != want) p.air(u, h, v);
                }
            }
        }
        // the rotunda wall with pilasters, shelf rings and the gallery
        for (int u = -R - 1; u <= R + 1; u++) {
            for (int v = -R - 1; v <= R + 1; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d > R + 0.5) continue;
                double ang = Math.atan2(u, -v);
                boolean fallen = inFall(ang, fallAt);
                int top = fallen ? 2 + (int) (b.noise(p.x(u, v), y, p.z(u, v), 2.5, 50) * 4) : wallTop;
                if (d > R - 0.5) {
                    boolean pilaster = isPilaster(u, v);
                    for (int h = 1; h <= top; h++) {
                        if (pilaster) p.set(u, h, v, h == 1 || h == top ? CHISELED_STONE_BRICKS : DARK_PRISMARINE);
                        else if (h == 6 || h == top) p.set(u, h, v, POLISHED_ANDESITE);
                        else p.set(u, h, v, wallBlock(b, p, u, h, v));
                    }
                } else if (d > R - 1.5 && !fallen) {
                    for (int h = 1; h <= 10; h++) {
                        if (h == 5 || h == 6) continue;
                        if (h <= 4 || h >= 7) p.set(u, h, v, shelf(b, p, u, h, v));
                    }
                } else if (d > R - 3.5 && !fallen) {
                    if (d > R - 2.5) p.set(u, 6, v, DARK_OAK_PLANKS);
                    else p.slab(u, 6, v, DARK_OAK_SLAB, true);
                    if (d <= R - 2.5) p.set(u, 7, v, DARK_OAK_FENCE);
                }
            }
        }
        // gallery posts and a stair up along the wall
        for (int k = 0; k < 8; k++) {
            double a = Math.toRadians(k * 45 + 22.5);
            int u = (int) Math.round(Math.sin(a) * (R - 3)), v = (int) Math.round(-Math.cos(a) * (R - 3));
            if (inFall(Math.atan2(u, -v), fallAt)) continue;
            for (int h = 1; h <= 5; h++) p.axis(u, h, v, DARK_OAK_LOG, Axis.Y);
        }
        galleryStair(b, p);
        dome(b, p, wallTop, fallAt);
        chandelier(b, p, wallTop);
        readingRoom(b, p);
        collapse(b, p, fallAt);
        dryArchive(b, p);
        seaLife(b, p);

        // a chest in the gallery, between the shelves
        int gu = 0, gv = R - 2;
        p.set(gu, 6, gv, DARK_OAK_PLANKS);
        p.air(gu, 7, gv);
        p.chest(gu, 7, gv, BlockFace.NORTH);

        p.spawn(3, 1, 2);
        p.spawn(-3, 1, -2);
        p.spawn(-(R - 2), 7, 0);
        p.spawn(4, 1, -4);
    }

    private static boolean inFall(double ang, double fallAt) {
        double d = Math.abs(Math.atan2(Math.sin(ang - fallAt), Math.cos(ang - fallAt)));
        return d < Math.toRadians(32);
    }

    private static boolean isPilaster(int u, int v) {
        return u == 0 || v == 0 || Math.abs(u) == Math.abs(v);
    }

    private static Material wallBlock(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (b.cluster(x, yy, z, 0.18, 2.6, 51)) return PRISMARINE_BRICKS;
        if (b.cluster(x, yy, z, 0.2, 2.2, 52)) return MOSSY_STONE_BRICKS;
        if (b.cluster(x, yy, z, 0.1, 1.8, 53)) return CRACKED_STONE_BRICKS;
        return STONE_BRICKS;
    }

    private static Material shelf(Builder b, Plot p, int u, int h, int v) {
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (b.cluster(x, yy, z, 0.12, 1.6, 54)) return b.chance(0.5) ? AIR : DARK_OAK_PLANKS;
        return b.cluster(x, yy, z, 0.35, 1.4, 55) ? CHISELED_BOOKSHELF : BOOKSHELF;
    }

    /** Floor: polished andesite with a compass rose of dark prismarine and diorite, drifts of sand and gravel. */
    private static Material floorTile(Builder b, Plot p, int u, int v, double d) {
        int x = p.x(u, v), z = p.z(u, v);
        if (d > R - 0.5) return STONE_BRICKS;
        if (b.cluster(x, p.y, z, 0.18, 2.6, 56)) return b.chance(0.7) ? SAND : GRAVEL;
        if (d < 1.5) return CHISELED_STONE_BRICKS;
        if (Math.abs(d - 4) < 0.5 || Math.abs(d - 7) < 0.5) return DARK_PRISMARINE;
        if ((u == 0 || v == 0) && d < 7) return POLISHED_DIORITE;
        return POLISHED_ANDESITE;
    }

    /** Stairs climbing along the inside of the wall to the gallery, opposite the collapse. */
    private static void galleryStair(Builder b, Plot p) {
        for (int k = 0; k < 6; k++) {
            int u = -2 + k, v = R - 3;
            p.stairs(u, 1 + k, v, DARK_OAK_STAIRS, BlockFace.EAST, false);
            for (int h = 1; h < 1 + k; h++) p.set(u, h, v, DARK_OAK_PLANKS);
            p.air(u, 2 + k, v);
            p.air(u, 3 + k, v);
        }
    }

    /** Ribbed glass dome; the glass is cracked through in clusters and gone above the collapse; a lit oculus. */
    private static void dome(Builder b, Plot p, int base, double fallAt) {
        for (int u = -R; u <= R; u++) {
            for (int v = -R; v <= R; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d > R + 0.5) continue;
                boolean fallen = inFall(Math.atan2(u, -v), fallAt);
                for (int h = 1; h <= R; h++) {
                    double q = Math.sqrt(d * d + h * h * 1.4);
                    if (q > R + 0.5 || q <= R - 0.5) continue;
                    int x = p.x(u, v), yy = p.y + base + h, z = p.z(u, v);
                    boolean rib = isPilaster(u, v);
                    if (fallen || !rib && b.cluster(x, yy, z, 0.18, 1.8, 57)) p.air(u, base + h, v);
                    else if (rib) p.set(u, base + h, v, STONE_BRICKS);
                    else p.set(u, base + h, v, b.cluster(x, yy, z, 0.25, 2.2, 58) ? LIGHT_BLUE_STAINED_GLASS : GLASS);
                }
            }
        }
        p.set(0, apex(base), 0, SEA_LANTERN);
    }

    /** Height of the dome's highest block over the centre. */
    private static int apex(int base) {
        return base + (int) Math.floor((R + 0.5) / Math.sqrt(1.4));
    }

    /** A chain-hung ring of lanterns over the reading tables. */
    private static void chandelier(Builder b, Plot p, int base) {
        for (int h = 9; h < apex(base); h++) p.axis(0, h, 0, IRON_CHAIN, Axis.Y);
        p.set(0, 8, 0, SEA_LANTERN);
        for (BlockFace f : Builder.CARDINAL) {
            p.set(f.getModX(), 8, f.getModZ(), DARK_OAK_FENCE);
            p.set(f.getModX() * 2, 8, f.getModZ() * 2, DARK_OAK_FENCE);
            p.lantern(f.getModX() * 2, 7, f.getModZ() * 2, LANTERN, true);
        }
    }

    /** Desks with stools in a ring around the great lectern; sea pickles burn where the candles were. */
    private static void readingRoom(Builder b, Plot p) {
        if (b.def.quest_lectern != null) p.lectern(0, 1, 0, BlockFace.SOUTH);
        else p.facing(0, 1, 0, LECTERN, BlockFace.SOUTH);
        for (int k = 0; k < 6; k++) {
            double a = Math.toRadians(k * 60 + 30);
            int u = (int) Math.round(Math.sin(a) * 4.5), v = (int) Math.round(-Math.cos(a) * 4.5);
            BlockFace toCenter = Builder.facingTo(u, v, 0, 0);
            p.slab(u, 1, v, DARK_OAK_SLAB, true);
            int su = u - toCenter.getModX(), sv = v - toCenter.getModZ();
            p.stairs(su, 1, sv, SPRUCE_STAIRS, toCenter.getOppositeFace(), false);
            if (k % 2 == 0) pickles(p, u, 2, v, 1 + b.r.nextInt(3));
        }
        for (BlockFace f : Builder.CARDINAL) p.set(f.getModX() * 2, 1, f.getModZ() * 2, DARK_OAK_SLAB);
    }

    private static void pickles(Plot p, int u, int h, int v, int n) {
        BlockData d = SEA_PICKLE.createBlockData();
        if (d instanceof SeaPickle sp) sp.setPickles(Math.max(1, Math.min(4, n)));
        p.set(u, h, v, d);
    }

    /** The caved-in side: a rubble slope of wall blocks and sand through the gap, spilled books, a buried chest. */
    private static void collapse(Builder b, Plot p, double fallAt) {
        double su = Math.sin(fallAt), sv = -Math.cos(fallAt);
        for (int u = -R - 4; u <= R + 4; u++) {
            for (int v = -R - 4; v <= R + 4; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d < R - 5 || d > R + 4) continue;
                if (!inFall(Math.atan2(u, -v), fallAt)) continue;
                double peak = 4.5 - Math.abs(d - R) * 0.9;
                int h = (int) Math.round(peak + b.noise(p.x(u, v), p.y, p.z(u, v), 2, 59) * 2 - 1);
                for (int k = 1; k <= h; k++) {
                    Material m = k == h ? (b.chance(0.5) ? SAND : GRAVEL) : b.chance(0.5) ? STONE_BRICKS : MOSSY_STONE_BRICKS;
                    p.set(u, k, v, m);
                }
                if (h >= 1 && h < 4 && b.chance(0.12)) p.set(u, h + 1, v, BOOKSHELF);
            }
        }
        // the buried chest: just inside the gap, under a slab of fallen wall, with an air (water) pocket in front
        int bu = (int) Math.round(su * (R - 3)), bv = (int) Math.round(sv * (R - 3));
        p.set(bu, 2, bv, CRACKED_STONE_BRICKS);
        p.chest(bu, 1, bv, Builder.facingTo(bu, bv, 0, 0));
        int fu = bu - Integer.signum(bu), fv = bv - Integer.signum(bv);
        p.air(fu, 1, fv);
    }

    /**
     * The Dry Archive: a sealed stone room through a short passage at local south. Its door holds the sea back, so it
     * is full of air: lanterns and candles burn, and the archivist's chest is here. Blocks are set directly on the
     * canvas so nothing inside is waterlogged.
     */
    private static void dryArchive(Builder b, Plot p) {
        int v0 = R + 1, v1 = R + 7;
        // passage through the wall (water), roofed
        for (int v = R - 1; v <= v0; v++) {
            for (int u = -2; u <= 2; u++) {
                for (int h = 0; h <= 4; h++) {
                    boolean shell = Math.abs(u) == 2 || h == 0 || h == 4;
                    if (shell) p.set(u, h, v, h == 0 ? STONE_BRICKS : wallBlock(b, p, u, h, v));
                    else p.air(u, h, v);
                }
            }
        }
        // the archive box: walls, floor and ceiling of stone, dry inside
        for (int u = -3; u <= 3; u++) {
            for (int v = v0 + 1; v <= v1; v++) {
                p.footing(u, v, STONE_BRICKS, STONE_BRICKS);
                for (int h = 0; h <= 5; h++) {
                    boolean shell = Math.abs(u) == 3 || v == v0 + 1 || v == v1 || h == 0 || h == 5;
                    if (shell) p.set(u, h, v, h == 5 ? POLISHED_ANDESITE : wallBlock(b, p, u, h, v));
                    else dry(b, p, u, h, v, AIR.createBlockData());
                }
            }
        }
        // the door that keeps the water out
        for (boolean upper : new boolean[]{false, true}) {
            BlockData d = DARK_OAK_DOOR.createBlockData();
            if (d instanceof Door door) {
                door.setFacing(p.f(BlockFace.SOUTH));
                door.setHalf(upper ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
                door.setOpen(false);
            }
            dry(b, p, 0, upper ? 2 : 1, v0 + 1, d);
        }
        // shelves, a desk with candles, a lantern, the chest
        for (int u = -2; u <= 2; u++) {
            for (int h = 1; h <= 3; h++) dry(b, p, u, h, v1 - 1, (h == 2 && u == 0 ? CHISELED_BOOKSHELF : BOOKSHELF).createBlockData());
        }
        for (int v = v0 + 3; v <= v1 - 2; v++) {
            dry(b, p, -2, 1, v, BOOKSHELF.createBlockData());
            dry(b, p, -2, 2, v, BOOKSHELF.createBlockData());
        }
        BlockData desk = DARK_OAK_SLAB.createBlockData();
        if (desk instanceof Slab s) s.setType(Slab.Type.TOP);
        dry(b, p, 2, 1, v0 + 3, desk.clone());
        dry(b, p, 2, 1, v0 + 4, desk);
        BlockData candle = CANDLE.createBlockData();
        if (candle instanceof Candle c) {
            c.setCandles(3);
            c.setLit(true);
        }
        dry(b, p, 2, 2, v0 + 3, candle);
        BlockData stool = SPRUCE_STAIRS.createBlockData();
        if (stool instanceof Stairs st) st.setFacing(p.f(BlockFace.EAST));
        dry(b, p, 1, 1, v0 + 4, stool);
        BlockData lamp = LANTERN.createBlockData();
        if (lamp instanceof Lantern l) l.setHanging(true);
        dry(b, p, 0, 4, v0 + 4, lamp);
        BlockData chest = CHEST.createBlockData();
        if (chest instanceof Directional dir) dir.setFacing(p.f(BlockFace.WEST));
        dry(b, p, 2, 1, v1 - 2, chest);
        if (b.def.loot_table != null) b.chests.add(new int[]{p.x(2, v1 - 2), p.y + 1, p.z(2, v1 - 2)});
        dry(b, p, -1, 1, v0 + 3, ENCHANTING_TABLE.createBlockData());
        b.spawn(p.x(0, v0 + 4), p.y + 1, p.z(0, v0 + 4));
    }

    /** Sets a block straight on the canvas, never waterlogged (the Builder would waterlog it below sea level). */
    private static void dry(Builder b, Plot p, int u, int h, int v, BlockData d) {
        if (d instanceof Waterlogged w) w.setWaterlogged(false);
        int x = p.x(u, v), yy = p.y + h, z = p.z(u, v);
        if (b.c.contains(x, yy, z)) b.c.set(x, yy, z, d);
    }

    /** Kelp, seagrass and pickles on the sand inside and around the hall. */
    private static void seaLife(Builder b, Plot p) {
        for (int u = -R - 3; u <= R + 3; u++) {
            for (int v = -R - 3; v <= R + 3; v++) {
                if (u >= -3 && u <= 3 && v > R - 2) continue; // keep the archive passage clear
                int x = p.x(u, v), z = p.z(u, v);
                int h = 1;
                while (h < 8 && !p.open(u, h, v) && p.type(u, h, v) != WATER) h++;
                Material below = p.type(u, h - 1, v);
                if (p.type(u, h, v) != WATER || !(below == SAND || below == GRAVEL || below == STONE_BRICKS && Math.abs(u) > R)) continue;
                if (b.cluster(x, p.y, z, 0.12, 2, 60)) {
                    int len = 3 + b.r.nextInt(6);
                    for (int k = 0; k < len; k++) {
                        boolean last = k == len - 1 || p.type(u, h + k + 2, v) != WATER;
                        p.set(u, h + k, v, last ? KELP : KELP_PLANT);
                        if (last) break;
                    }
                } else if (b.cluster(x, p.y, z, 0.25, 1.5, 61)) {
                    p.set(u, h, v, SEAGRASS);
                } else if (b.cluster(x, p.y, z, 0.05, 1.5, 62)) {
                    pickles(p, u, h, v, 2 + b.r.nextInt(3));
                }
            }
        }
    }
}
