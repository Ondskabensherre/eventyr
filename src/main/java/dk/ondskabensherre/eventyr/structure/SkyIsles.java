package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.PointedDripstone;

import java.util.HashMap;
import java.util.Map;

import static org.bukkit.Material.*;

/**
 * Driftstone Isles: a main island and three smaller ones hanging high over the land, each a grassy top on a ragged
 * cone of dirt, stone and ore. The hermit's round hut with its brass telescope sits on the main island, a giant nest
 * full of eggs on one islet, a broken wind shrine with chimes on another, and the third hides a crystal hollow under
 * a trapdoor in the grass. Sagging rope bridges join them (one has lost its middle planks), and a rope crane lowers
 * a glow-berry vine all the way to the ground, so the isles can be climbed without wings.
 */
final class SkyIsles {

    private SkyIsles() {}

    private record Isle(int x, int z, int top, double rad, int salt) {}

    /** Column data: top y, depth, island index. */
    private static final class Cols {
        final Map<Long, int[]> map = new HashMap<>();

        int[] at(int x, int z) {
            return map.get(((long) x << 32) ^ (z & 0xffffffffL));
        }

        void put(int x, int z, int[] v) {
            map.put(((long) x << 32) ^ (z & 0xffffffffL), v);
        }
    }

    static void driftstoneIsles(Builder b, int cx, int y, int cz, int reach) {
        int free = b.r.nextInt(4);
        BlockFace fd = Builder.CARDINAL[free];
        double mainRad = Math.min(8.0, reach * 0.36);
        Isle[] isles = new Isle[4];
        isles[0] = new Isle(cx, cz, y, mainRad, 40);
        int[] kinds = new int[4];
        int n = 1;
        for (int k = 1; k <= 3; k++) {
            BlockFace d = Builder.CARDINAL[(free + k) & 3];
            double rad = k == 2 ? 4.8 : 4.2 + b.r.nextDouble() * 0.6;
            int dist = (int) Math.min(16, reach - 1 - rad * 1.14);
            int jit = b.between(-2, 2);
            BlockFace side = Builder.CARDINAL[(free + k + 1) & 3];
            int ix = cx + d.getModX() * dist + side.getModX() * jit, iz = cz + d.getModZ() * dist + side.getModZ() * jit;
            isles[n] = new Isle(ix, iz, y + b.between(-1, 1), rad, 40 + k * 7);
            kinds[n] = k;
            n++;
        }
        Cols cols = new Cols();
        for (int i = 0; i < isles.length; i++) carve(b, isles[i], i, cols);

        // the crystal hollow (kind 2) is cut before anything is built on top
        for (int i = 1; i < 4; i++) if (kinds[i] == 2) hollow(b, isles[i], cols);

        hut(b, cx + fd.getModX() * 3, y, cz + fd.getModZ() * 3, free);
        BlockFace perp = Builder.CARDINAL[(free + 1) & 3];
        tree(b, cx - fd.getModX() * 4 + perp.getModX() * 4, y, cz - fd.getModZ() * 4 + perp.getModZ() * 4);
        pond(b, cx - fd.getModX() * 3 - perp.getModX() * 3, y, cz - fd.getModZ() * 3 - perp.getModZ() * 3, cols);
        for (int i = 1; i < 4; i++) {
            Isle s = isles[i];
            switch (kinds[i]) {
                case 1 -> nest(b, s, cols);
                case 2 -> hollowMarker(b, s);
                default -> windShrine(b, s, Builder.facingTo(s.x, s.z, cx, cz));
            }
            BlockFace d = Builder.CARDINAL[(free + kinds[i]) & 3];
            bridge(b, isles[0], s, d, cols, kinds[i] == 2);
        }
        crane(b, isles[0], fd, perp, cols);
        decorate(b, cols);
        clouds(b, cx, y, cz, reach, fd);

        b.spawn(cx - fd.getModX() * 2 + perp.getModX() * 2, y + 1, cz - fd.getModZ() * 2 + perp.getModZ() * 2);
        b.spawn(cx - perp.getModX() * 3, y + 1, cz - perp.getModZ() * 3);
    }

    // ------------------------------------------------------------------ terrain

    private static double edge(Builder b, Isle s, int x, int z) {
        return s.rad * (0.78 + 0.36 * b.noise(x, s.top, z, 3.0, s.salt));
    }

    /** Grass top, dirt, then stone with ore seams, tapering to a ragged point; roots and drips underneath. */
    private static void carve(Builder b, Isle s, int index, Cols cols) {
        int ir = (int) Math.ceil(s.rad * 1.15);
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                int x = s.x + dx, z = s.z + dz;
                double d = Math.sqrt(dx * dx + dz * dz), e = edge(b, s, x, z);
                if (d > e) continue;
                int depth = (int) Math.round(2 + Math.pow(1 - d / e, 0.85) * s.rad * 1.3 + b.noise(x, 0, z, 2.2, s.salt + 1) * 3);
                cols.put(x, z, new int[]{s.top, depth, index});
                for (int k = 0; k < depth; k++) {
                    int yy = s.top - k;
                    Material m;
                    if (k == 0) m = b.cluster(x, yy, z, 0.12, 2.5, s.salt + 2) ? MOSS_BLOCK : GRASS_BLOCK;
                    else if (k <= 2) m = b.cluster(x, yy, z, 0.25, 2.0, s.salt + 3) ? ROOTED_DIRT : DIRT;
                    else if (b.cluster(x, yy, z, 0.05, 1.3, s.salt + 4)) {
                        double o = b.noise(x, yy, z, 5, s.salt + 5);
                        m = o < 0.4 ? COAL_ORE : o < 0.65 ? COPPER_ORE : o < 0.85 ? IRON_ORE : GOLD_ORE;
                    } else if (b.cluster(x, yy, z, 0.3, 3.0, s.salt + 6)) m = ANDESITE;
                    else if (b.cluster(x, yy, z, 0.2, 2.5, s.salt + 7)) m = TUFF;
                    else m = STONE;
                    b.set(x, yy, z, m);
                }
                int bottom = s.top - depth + 1;
                if (depth <= 4 && b.chance(0.35)) b.set(x, bottom - 1, z, HANGING_ROOTS);
                else if (depth > 6 && b.chance(0.12)) drip(b, x, bottom - 1, z, 1 + b.r.nextInt(2));
                for (int k = 1; k <= 6; k++) if (!b.type(x, s.top + k, z).isAir()) b.air(x, s.top + k, z);
            }
        }
    }

    private static void drip(Builder b, int x, int y, int z, int len) {
        for (int k = 0; k < len; k++) {
            BlockData d = POINTED_DRIPSTONE.createBlockData();
            if (d instanceof PointedDripstone p) {
                p.setVerticalDirection(BlockFace.DOWN);
                p.setThickness(k == len - 1 ? PointedDripstone.Thickness.TIP
                        : len == 2 ? PointedDripstone.Thickness.FRUSTUM : PointedDripstone.Thickness.BASE);
            }
            b.set(x, y - k, z, d);
        }
    }

    /** Flowers, grass, bushes and fireflies on open grass, in clusters. */
    private static void decorate(Builder b, Cols cols) {
        Material[] flowers = {DANDELION, POPPY, CORNFLOWER, AZURE_BLUET, OXEYE_DAISY, ALLIUM};
        for (Map.Entry<Long, int[]> en : cols.map.entrySet()) {
            int x = (int) (en.getKey() >> 32), z = en.getKey().intValue();
            int top = en.getValue()[0];
            Material ground = b.type(x, top, z);
            if ((ground != GRASS_BLOCK && ground != MOSS_BLOCK) || !b.type(x, top + 1, z).isAir()) continue;
            if (b.cluster(x, top, z, 0.12, 2.0, 60)) b.set(x, top + 1, z, flowers[(int) (b.noise(x, 0, z, 6, 61) * flowers.length * 0.999)]);
            else if (b.cluster(x, top, z, 0.35, 1.6, 62)) b.set(x, top + 1, z, SHORT_GRASS);
            else if (b.cluster(x, top, z, 0.05, 1.5, 63)) b.set(x, top + 1, z, b.chance(0.5) ? FIREFLY_BUSH : BUSH);
            else if (b.cluster(x, top, z, 0.1, 2.0, 64)) b.set(x, top + 1, z, FERN);
        }
    }

    /** Three flat cloud banks drifting under the isles, away from the vine. */
    private static void clouds(Builder b, int cx, int y, int cz, int reach, BlockFace keepClear) {
        for (int k = 0; k < 3; k++) {
            double a = Math.toRadians(45 + k * 120 + b.r.nextInt(40));
            int px = cx + (int) Math.round(Math.cos(a) * reach * 0.6), pz = cz + (int) Math.round(Math.sin(a) * reach * 0.6);
            if (Integer.signum(px - cx) == keepClear.getModX() && keepClear.getModX() != 0
                    || Integer.signum(pz - cz) == keepClear.getModZ() && keepClear.getModZ() != 0) continue;
            int py = y - 14 - b.r.nextInt(6);
            for (int dx = -5; dx <= 5; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    for (int dy = 0; dy <= 1; dy++) {
                        double q = dx * dx / 25.0 + dz * dz / 16.0 + dy * 0.6;
                        if (q > 1 || !b.cluster(px + dx, py + dy, pz + dz, 0.55, 2.2, 70)) continue;
                        if (b.type(px + dx, py + dy, pz + dz).isAir()) b.set(px + dx, py + dy, pz + dz, dy == 0 ? LIGHT_GRAY_WOOL : WHITE_WOOL);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ the hermit's hut

    /** Round stone-and-plank hut with a cone roof, bed, books, a brass telescope at the window and the hermit's chest. */
    private static void hut(Builder b, int hx, int y, int hz, int rot) {
        Plot p = new Plot(b, hx, y, hz, rot);
        for (int u = -4; u <= 4; u++) {
            for (int v = -4; v <= 4; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d > 3.5) continue;
                p.set(u, 0, v, SPRUCE_PLANKS);
                for (int k = 1; k <= 3; k++) if (p.open(u, -k, v)) p.set(u, -k, v, COBBLESTONE);
                boolean ring = d > 2.5;
                boolean post = ring && Math.abs(u) == Math.abs(v);
                for (int h = 1; h <= 4; h++) {
                    if (!ring) p.air(u, h, v);
                    else if (post) p.axis(u, h, v, STRIPPED_SPRUCE_LOG, Axis.Y);
                    else if (h == 1) p.set(u, h, v, b.cluster(p.x(u, v), y + h, p.z(u, v), 0.4, 1.5, 41) ? MOSSY_COBBLESTONE : COBBLESTONE);
                    else if (h == 3 && (u == 0 || v == 0)) p.set(u, h, v, GLASS_PANE);
                    else p.set(u, h, v, SPRUCE_PLANKS);
                }
            }
        }
        // cone roof of stairs climbing to the middle on a plank wall plate, a cap and a weather vane
        for (int k = 0; k <= 3; k++) {
            double rad = 4.2 - k;
            for (int u = -5; u <= 5; u++) {
                for (int v = -5; v <= 5; v++) {
                    double d = Math.sqrt(u * u + v * v);
                    if (d > rad + 0.5) continue;
                    if (d > rad - 0.5) p.stairs(u, 5 + k, v, k % 2 == 0 ? SPRUCE_STAIRS : DARK_OAK_STAIRS, Builder.facingTo(u, v, 0, 0), false);
                    else if (k == 0 && d > 2.5) p.set(u, 5, v, SPRUCE_PLANKS);
                    else p.air(u, 5 + k, v);
                }
            }
        }
        p.set(0, 9, 0, SPRUCE_PLANKS);
        p.set(0, 10, 0, SPRUCE_FENCE);
        p.set(0, 11, 0, LIGHTNING_ROD);
        p.hang(0, 9, 0, 2, IRON_CHAIN, LANTERN);
        p.door(0, 1, 3, SPRUCE_DOOR, BlockFace.NORTH, false);
        p.lantern(1, 1, 4, LANTERN, false);
        // furniture
        p.bed(-2, 1, 0, LIGHT_BLUE_BED, BlockFace.NORTH);
        p.set(-1, 1, 2, RED_CARPET);
        p.set(0, 1, 1, RED_CARPET);
        p.set(0, 1, 0, BROWN_CARPET);
        p.set(2, 1, -1, BOOKSHELF);
        p.set(2, 2, -1, BOOKSHELF);
        p.set(2, 1, 1, CRAFTING_TABLE);
        p.candles(2, 2, 1, WHITE_CANDLE, 2);
        p.chest(1, 1, -2, BlockFace.SOUTH);
        p.facing(-1, 1, -2, BARREL, BlockFace.UP);
        p.set(-1, 2, -2, FLOWER_POT);
        // the telescope: a tripod by the north window with a brass tube aimed at the sky
        p.set(0, 1, -2, SPRUCE_FENCE);
        p.set(0, 2, -2, SPRUCE_FENCE);
        p.facing(0, 3, -2, LIGHTNING_ROD, BlockFace.NORTH);
    }

    private static void tree(Builder b, int x, int y, int z) {
        int h = 5 + b.r.nextInt(2);
        for (int k = 1; k <= h; k++) b.axis(x, y + k, z, OAK_LOG, Axis.Y);
        Plot p = new Plot(b, x, y, z, 0);
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++)
                for (int dy = -2; dy <= 2; dy++) {
                    double q = (dx * dx + dz * dz) / 7.5 + dy * dy / 3.0;
                    if (q > 1 || dx == 0 && dz == 0 && dy <= 0) continue;
                    if (q > 0.7 && !b.chance(0.6)) continue;
                    if (b.type(x + dx, y + h + dy, z + dz).isAir())
                        p.leaves(dx, h + dy, dz, b.chance(0.12) ? FLOWERING_AZALEA_LEAVES : OAK_LEAVES);
                }
        p.leaves(0, h + 1, 0, OAK_LEAVES);
    }

    /** Spring pond: a sunken basin of water with a moss rim and lily pads. */
    private static void pond(Builder b, int x, int y, int z, Cols cols) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 2.4 || cols.at(x + dx, z + dz) == null) continue;
                boolean held = cols.at(x + dx + 1, z + dz) != null && cols.at(x + dx - 1, z + dz) != null
                        && cols.at(x + dx, z + dz + 1) != null && cols.at(x + dx, z + dz - 1) != null;
                if (d < 1.6 && held) {
                    b.set(x + dx, y, z + dz, WATER);
                    b.set(x + dx, y - 1, z + dz, CLAY);
                    if (b.chance(0.2)) b.set(x + dx, y + 1, z + dz, LILY_PAD);
                } else {
                    b.set(x + dx, y, z + dz, b.chance(0.5) ? MOSS_BLOCK : MUD);
                    if (b.chance(0.3)) b.set(x + dx, y + 1, z + dz, b.chance(0.5) ? SUGAR_CANE : SHORT_GRASS);
                }
            }
        }
    }

    // ------------------------------------------------------------------ the islets

    /** A giant nest of woven logs and hay with four great eggs and the hoard of shiny things in the middle. */
    private static void nest(Builder b, Isle s, Cols cols) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                int x = s.x + dx, z = s.z + dz;
                if (d > 3.6 || cols.at(x, z) == null) continue;
                if (d > 2.6) {
                    boolean along = Math.abs(dx) > Math.abs(dz);
                    b.axis(x, s.top + 1, z, (dx + dz & 1) == 0 ? STRIPPED_OAK_LOG : OAK_LOG, along ? Axis.Z : Axis.X);
                    if (b.chance(0.55)) b.axis(x, s.top + 2, z, b.chance(0.5) ? HAY_BLOCK : STRIPPED_SPRUCE_LOG, along ? Axis.Z : Axis.X);
                    else b.air(x, s.top + 2, z);
                } else {
                    b.axis(x, s.top, z, HAY_BLOCK, Axis.Y);
                    b.air(x, s.top + 1, z);
                    b.air(x, s.top + 2, z);
                    if (b.chance(0.4)) b.set(x, s.top + 1, z, b.chance(0.5) ? WHITE_CARPET : BROWN_CARPET);
                }
            }
        }
        int[][] eggs = {{-1, -1}, {1, -1}, {-1, 1}};
        for (int[] e : eggs) {
            b.set(s.x + e[0], s.top + 1, s.z + e[1], CALCITE);
            b.set(s.x + e[0], s.top + 2, s.z + e[1], b.chance(0.5) ? DIORITE_WALL : CALCITE);
        }
        b.set(s.x + 2, s.top + 1, s.z, SMOOTH_QUARTZ);
        b.chest(s.x + 1, s.top + 1, s.z + 1, BlockFace.NORTH);
        b.set(s.x, s.top + 1, s.z, HONEYCOMB_BLOCK);
        b.set(s.x - 2, s.top + 1, s.z + 1, downTuft(b));
        b.spawn(s.x, s.top + 2, s.z - 2);
    }

    /** Feathers are not a block: a tuft of pale wool stands in for down. */
    private static Material downTuft(Builder b) {
        return b.chance(0.5) ? WHITE_WOOL : LIGHT_GRAY_WOOL;
    }

    /** A geode-lined cave inside the islet with ore, crystals and a chest; reached by a ladder under a trapdoor. */
    private static void hollow(Builder b, Isle s, Cols cols) {
        int[] col = cols.at(s.x, s.z);
        if (col == null || col[1] < 7) return;
        int cyy = s.top - 4;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    double q = (dx * dx + dz * dz) / 5.5 + dy * dy / 3.2;
                    int x = s.x + dx, yy = cyy + dy, z = s.z + dz;
                    int[] c = cols.at(x, z);
                    if (c == null || yy <= s.top - c[1] + 1 || yy >= s.top - 1) continue;
                    if (q <= 1) b.air(x, yy, z);
                    else if (q <= 1.9) {
                        double o = b.noise(x, yy, z, 1.6, 81);
                        b.set(x, yy, z, o > 0.7 ? BUDDING_AMETHYST : o > 0.45 ? AMETHYST_BLOCK : o > 0.3 ? CALCITE
                                : o > 0.22 ? LAPIS_ORE : SMOOTH_BASALT);
                    }
                }
            }
        }
        // crystals on the inner faces, a chest and a soul lantern
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int x = s.x + dx, z = s.z + dz;
                for (int dy = -2; dy <= 2; dy++) {
                    int yy = cyy + dy;
                    if (!b.type(x, yy, z).isAir()) continue;
                    if (b.type(x, yy - 1, z) == AMETHYST_BLOCK || b.type(x, yy - 1, z) == BUDDING_AMETHYST) {
                        if (b.chance(0.5)) crystal(b, x, yy, z, BlockFace.UP);
                    } else if (b.type(x, yy + 1, z) == AMETHYST_BLOCK && b.chance(0.4)) crystal(b, x, yy, z, BlockFace.DOWN);
                }
            }
        }
        int floorY = cyy;
        while (floorY > cyy - 3 && b.type(s.x - 1, floorY - 1, s.z).isAir()) floorY--;
        b.set(s.x - 1, floorY - 1, s.z, SMOOTH_BASALT);
        b.chest(s.x - 1, floorY, s.z, BlockFace.EAST);
        b.lantern(s.x, cyy + 2, s.z - 1, SOUL_LANTERN, true);
        b.spawn(s.x, cyy, s.z);
        // the shaft: from the grass down into the hollow, ladder on its north wall
        for (int yy = cyy; yy <= s.top; yy++) {
            if (yy < s.top) b.air(s.x + 1, yy, s.z + 1);
            b.set(s.x + 1, yy, s.z, yy == s.top ? MOSSY_COBBLESTONE : STONE);
            if (yy < s.top) Generators.ladder(b, s.x + 1, yy, s.z + 1, BlockFace.SOUTH);
        }
        BlockData hatch = SPRUCE_TRAPDOOR.createBlockData();
        if (hatch instanceof org.bukkit.block.data.type.TrapDoor t) {
            t.setHalf(org.bukkit.block.data.Bisected.Half.TOP);
            t.setFacing(BlockFace.SOUTH);
            t.setOpen(false);
        }
        b.set(s.x + 1, s.top, s.z + 1, hatch);
    }

    private static void crystal(Builder b, int x, int y, int z, BlockFace f) {
        BlockData d = (b.chance(0.4) ? AMETHYST_CLUSTER : b.chance(0.5) ? LARGE_AMETHYST_BUD : MEDIUM_AMETHYST_BUD).createBlockData();
        if (d instanceof Directional dir) dir.setFacing(f);
        b.set(x, y, z, d);
    }

    /** The only hint of the hollow: a ring of red mushrooms and a mossy cairn beside the hidden hatch. */
    private static void hollowMarker(Builder b, Isle s) {
        int[][] ring = {{0, 0}, {2, 0}, {2, 2}, {0, 2}, {1, 3}, {3, 1}};
        for (int[] m : ring) {
            int x = s.x + m[0], z = s.z + m[1];
            if (!b.type(x, s.top + 1, z).isAir() || x == s.x + 1 && z == s.z + 1 || b.type(x, s.top, z) != GRASS_BLOCK) continue;
            b.set(x, s.top, z, PODZOL);
            b.set(x, s.top + 1, z, RED_MUSHROOM);
        }
        b.set(s.x - 1, s.top + 1, s.z - 2, MOSSY_COBBLESTONE);
        b.set(s.x - 1, s.top + 2, s.z - 2, MOSSY_COBBLESTONE_WALL);
        b.set(s.x - 2, s.top + 1, s.z - 2, MOSSY_COBBLESTONE_SLAB);
        b.spawn(s.x - 2, s.top + 1, s.z + 1);
    }

    /** A broken ring of pale pillars under a cracked lintel; amethyst chimes hang from it on chains. */
    private static void windShrine(Builder b, Isle s, BlockFace face) {
        for (int k = 0; k < 6; k++) {
            double a = Math.toRadians(k * 60 + 15);
            int x = s.x + (int) Math.round(Math.cos(a) * 2.6), z = s.z + (int) Math.round(Math.sin(a) * 2.6);
            int h = k == 2 ? 1 : k == 4 ? 2 : 4;
            for (int yy = 1; yy <= h; yy++) b.set(x, s.top + yy, z, yy == 1 ? CHISELED_STONE_BRICKS : yy == h && h == 4 ? CHISELED_QUARTZ_BLOCK : QUARTZ_PILLAR);
            if (h < 4) b.set(x + (k & 1), s.top + 1, z + 1 - (k & 1), b.chance(0.5) ? QUARTZ_SLAB : SMOOTH_QUARTZ_STAIRS);
        }
        for (int dx = -2; dx <= 2; dx++) {
            b.set(s.x + dx, s.top + 5, s.z, dx == 2 ? QUARTZ_SLAB : SMOOTH_QUARTZ);
            if (Math.abs(dx) <= 1) {
                b.axis(s.x + dx, s.top + 4, s.z, IRON_CHAIN, Axis.Y);
                BlockData c = AMETHYST_CLUSTER.createBlockData();
                if (c instanceof Directional d) d.setFacing(BlockFace.DOWN);
                b.set(s.x + dx, s.top + 3, s.z, c);
            }
        }
        b.set(s.x - 2, s.top + 4, s.z, QUARTZ_PILLAR);
        b.set(s.x + 2, s.top + 4, s.z, QUARTZ_PILLAR);
        for (int yy = 1; yy <= 3; yy++) {
            b.set(s.x - 2, s.top + yy, s.z, QUARTZ_PILLAR);
            b.set(s.x + 2, s.top + yy, s.z, yy == 3 ? CHISELED_QUARTZ_BLOCK : QUARTZ_PILLAR);
        }
        b.set(s.x, s.top, s.z + 1, CHISELED_STONE_BRICKS);
        b.set(s.x, s.top + 1, s.z + 1, shrineStand(b));
        b.facing(s.x - 1, s.top + 1, s.z - 2, BARREL, face);
        b.spawn(s.x + 1, s.top + 1, s.z + 2);
    }

    /** The shrine's stand: an empty brewing stand or a candle on a block, never a boss altar. */
    private static Material shrineStand(Builder b) {
        return b.chance(0.5) ? BREWING_STAND : CHISELED_TUFF;
    }

    // ------------------------------------------------------------------ bridges and the rope lift

    /**
     * A sagging plank bridge from the main island toward {@code s} along {@code d}, with rope rails and dangling
     * ropes. Heights are tracked in half blocks, so it is built from top and bottom slabs and never needs a jump.
     */
    private static void bridge(Builder b, Isle main, Isle s, BlockFace d, Cols cols, boolean broken) {
        BlockFace side = Builder.CARDINAL[(indexOf(d) + 1) & 3];
        int lat = (s.x - main.x) * side.getModX() + (s.z - main.z) * side.getModZ();
        lat = lat / 2;
        int dist = Math.abs((s.x - main.x) * d.getModX() + (s.z - main.z) * d.getModZ());
        int t0 = -1, t1 = -1;
        for (int t = 0; t <= dist; t++) {
            int x = main.x + d.getModX() * t + side.getModX() * lat, z = main.z + d.getModZ() * t + side.getModZ() * lat;
            int[] c = cols.at(x, z);
            if (c != null && c[2] == 0) t0 = t;
            if (c != null && c[2] != 0 && t1 < 0 && t > t0) t1 = t;
        }
        if (t0 < 0 || t1 < 0 || t1 - t0 < 2) return;
        int n = t1 - t0;
        int s0 = 2 * (main.top + 1), s1 = 2 * (s.top + 1);
        double sag = n < 6 ? 1 : 2;
        int[] hs = new int[n + 1];
        hs[0] = s0;
        for (int i = 1; i < n; i++) {
            double f = (double) i / n;
            int want = (int) Math.round(s0 + (s1 - s0) * f - sag * Math.sin(Math.PI * f));
            hs[i] = Math.max(hs[i - 1] - 1, Math.min(hs[i - 1] + 1, want));
        }
        int gapA = n / 2 - 1, gapB = n / 2;
        for (int i = 1; i < n; i++) {
            int t = t0 + i;
            int x = main.x + d.getModX() * t + side.getModX() * lat, z = main.z + d.getModZ() * t + side.getModZ() * lat;
            int sh = hs[i];
            boolean gone = broken && n >= 4 && (i == gapA || i == gapB);
            int fenceY = sh / 2;
            if (gone) {
                if (b.chance(0.7)) b.axis(x, fenceY - 1, z, IRON_CHAIN, Axis.Y);
                continue;
            }
            if ((sh & 1) == 1) b.slab(x, (sh - 1) / 2, z, SPRUCE_SLAB, false);
            else b.slab(x, sh / 2 - 1, z, SPRUCE_SLAB, true);
            for (int sgn : new int[]{-1, 1}) {
                int fx = x + side.getModX() * sgn, fz = z + side.getModZ() * sgn;
                if (cols.at(fx, fz) == null) b.set(fx, fenceY, fz, SPRUCE_FENCE);
            }
            if (i % 3 == 0) b.axis(x, ((sh & 1) == 1 ? (sh - 1) / 2 : sh / 2 - 1) - 1, z, IRON_CHAIN, Axis.Y);
            if (i == 1 || i == n - 1) {
                int px = x + side.getModX(), pz = z + side.getModZ();
                if (cols.at(px, pz) == null) b.lantern(px, fenceY + 1, pz, LANTERN, false);
            }
        }
    }

    private static int indexOf(BlockFace f) {
        for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == f) return i;
        return 0;
    }

    /**
     * A rope crane at the main island's free edge: a post and a beam reaching out over the drop, a landing plank, and
     * a glow-berry vine hanging from the beam to the ground below. Climb it, then step onto the plank.
     */
    private static void crane(Builder b, Isle main, BlockFace d, BlockFace perp, Cols cols) {
        int ox = main.x + perp.getModX() * 2, oz = main.z + perp.getModZ() * 2;
        int t = 0;
        while (t < 20 && cols.at(ox + d.getModX() * (t + 1), oz + d.getModZ() * (t + 1)) != null) t++;
        if (cols.at(ox + d.getModX() * (t + 2), oz + d.getModZ() * (t + 2)) != null
                || cols.at(ox + d.getModX() * (t + 3), oz + d.getModZ() * (t + 3)) != null) return;
        int ex = ox + d.getModX() * t, ez = oz + d.getModZ() * t;
        int lx = ex + d.getModX(), lz = ez + d.getModZ();
        int vx = lx + d.getModX(), vz = lz + d.getModZ();
        int top = main.top;
        for (int k = 1; k <= 3; k++) b.axis(ex, top + k, ez, SPRUCE_LOG, Axis.Y);
        Axis along = d.getModX() != 0 ? Axis.X : Axis.Z;
        b.axis(ex, top + 4, ez, SPRUCE_LOG, along);
        b.axis(lx, top + 4, lz, STRIPPED_SPRUCE_LOG, along);
        b.axis(vx, top + 4, vz, STRIPPED_SPRUCE_LOG, along);
        b.lantern(lx, top + 3, lz, LANTERN, true);
        b.set(lx, top, lz, SPRUCE_PLANKS);
        b.set(ex, top, ez, SPRUCE_PLANKS);
        BlockData grind = GRINDSTONE.createBlockData();
        if (grind instanceof org.bukkit.block.data.FaceAttachable fa) fa.setAttachedFace(org.bukkit.block.data.FaceAttachable.AttachedFace.FLOOR);
        if (grind instanceof Directional g) g.setFacing(perp);
        b.set(ex + perp.getModX(), top + 1, ez + perp.getModZ(), grind);
        // the vine: from just under the beam down to one block above the ground (or water)
        int yy = top + 3;
        int ground = yy - 1;
        while (ground > b.c.minY() + 1 && b.type(vx, ground, vz).isAir()) ground--;
        for (int k = yy; k > ground; k--) {
            boolean tip = k == ground + 1;
            BlockData v = (tip ? CAVE_VINES : CAVE_VINES_PLANT).createBlockData();
            if (v instanceof CaveVinesPlant cv) cv.setBerries(b.chance(0.3));
            b.set(vx, k, vz, v);
        }
    }
}
