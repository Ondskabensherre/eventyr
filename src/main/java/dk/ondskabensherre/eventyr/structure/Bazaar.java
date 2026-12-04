package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable;

import static org.bukkit.Material.*;

/**
 * The Sunmarket, an abandoned caravanserai in the desert: a square sandstone court with domed corner towers and a
 * slim minaret, a great pointed gate, a shaded arcade with a row of shops behind it (weaver, potter, smith, spice
 * seller, scribe, moneylender), striped stalls and palms around a tiled fountain, and a camel pen outside. Under the
 * moneylender's rug is a hatch to the strongroom.
 */
final class Bazaar {

    private Bazaar() {}

    private static final Material[][] STRIPES = {
            {RED_WOOL, WHITE_WOOL}, {ORANGE_WOOL, YELLOW_WOOL}, {BLUE_WOOL, WHITE_WOOL}, {GREEN_WOOL, LIME_WOOL},
            {PURPLE_WOOL, MAGENTA_WOOL}, {CYAN_WOOL, WHITE_WOOL}};

    static void sunmarket(Builder b, int cx, int y, int cz, int reach) {
        int hs = Math.min(15, reach - 3);
        Plot p = new Plot(b, cx, y, cz, b.r.nextInt(4));

        // ground: a tiled court inside, packed sand outside
        for (int u = -hs - 2; u <= hs + 2; u++) {
            for (int v = -hs - 2; v <= hs + 6 && v <= reach - 1; v++) {
                boolean inside = Math.abs(u) < hs && Math.abs(v) < hs;
                Material top;
                if (inside) top = court(b, p, u, v);
                else top = b.cluster(p.x(u, v), y, p.z(u, v), 0.3, 2, 31) ? SANDSTONE : SAND;
                p.footing(u, v, top, SANDSTONE);
                p.clearColumn(u, v, 1, 16);
            }
        }
        walls(b, p, hs);
        arcade(b, p, hs);
        for (int su : new int[]{-1, 1}) {
            for (int sv : new int[]{-1, 1}) {
                if (su == 1 && sv == -1) minaret(b, p, su * hs, sv * hs);
                else tower(b, p, su * hs, sv * hs);
            }
        }
        gate(b, p, hs);
        fountain(b, p);
        // stalls and palms around the fountain
        int k = b.r.nextInt(STRIPES.length);
        stall(b, p, -7, -6, STRIPES[k % STRIPES.length], false);
        stall(b, p, 5, -6, STRIPES[(k + 1) % STRIPES.length], true);
        stall(b, p, -7, 4, STRIPES[(k + 2) % STRIPES.length], false);
        stall(b, p, 5, 4, STRIPES[(k + 3) % STRIPES.length], false);
        palm(b, p, -4, -3);
        palm(b, p, 4, 3);
        palm(b, p, -4, 4);
        camelPen(b, p, hs, reach);

        p.spawn(0, 1, -5);
        p.spawn(-6, 1, 0);
        p.spawn(6, 1, 0);
        p.spawn(0, 1, 7);
    }

    /** Court tiles: smooth sandstone with a terracotta star pattern and drifts of sand. */
    private static Material court(Builder b, Plot p, int u, int v) {
        int x = p.x(u, v), z = p.z(u, v);
        if (b.cluster(x, p.y, z, 0.1, 2.2, 32)) return SAND;
        int au = Math.abs(u), av = Math.abs(v);
        if ((au + av) % 6 == 0 && (au % 3 == 0)) return ORANGE_TERRACOTTA;
        if (au == av && au % 2 == 0) return BLUE_TERRACOTTA;
        return (au + av & 1) == 0 ? SMOOTH_SANDSTONE : CUT_SANDSTONE;
    }

    private static Material wallBlock(Builder b, Plot p, int u, int h, int v) {
        if (h == 1) return SANDSTONE;
        if (h == 5) return ORANGE_TERRACOTTA;
        if (b.cluster(p.x(u, v), p.y + h, p.z(u, v), 0.12, 2.4, 33)) return SANDSTONE;
        return CUT_SANDSTONE;
    }

    /** Outer wall, 6 high, an orange band and alternating merlons; small windows into the shops. */
    private static void walls(Builder b, Plot p, int hs) {
        for (int u = -hs; u <= hs; u++) {
            for (int v = -hs; v <= hs; v++) {
                if (Math.abs(u) != hs && Math.abs(v) != hs) continue;
                for (int h = 1; h <= 6; h++) p.set(u, h, v, wallBlock(b, p, u, h, v));
                if ((u + v & 1) == 0) p.set(u, 7, v, CHISELED_SANDSTONE);
                else p.slab(u, 7, v, SANDSTONE_SLAB, false);
                int along = Math.abs(u) == hs ? v : u;
                if (along % 5 == 0 && Math.abs(along) < hs - 3) p.set(u, 3, v, IRON_BARS);
            }
        }
    }

    /**
     * Shaded arcade on all four sides: pillars every three blocks with stepped arches, a slab roof walk above, and the
     * shops between arcade and outer wall, each with its own trade.
     */
    private static void arcade(Builder b, Plot p, int hs) {
        int in = hs - 4;
        for (int u = -hs + 1; u <= hs - 1; u++) {
            for (int v = -hs + 1; v <= hs - 1; v++) {
                int au = Math.abs(u), av = Math.abs(v);
                if (au < in && av < in) continue;
                p.slab(u, 5, v, SMOOTH_SANDSTONE_SLAB, true);
                boolean colLine = au == in && av <= in || av == in && au <= in;
                if (!colLine) continue;
                int along = au == in ? v : u;
                if (Math.floorMod(along, 3) == 0 || au == in && av == in) {
                    for (int h = 1; h <= 4; h++) p.set(u, h, v, h == 1 || h == 4 ? CHISELED_SANDSTONE : CUT_SANDSTONE);
                } else {
                    BlockFace toPillar = au == in ? (Math.floorMod(along, 3) == 1 ? BlockFace.NORTH : BlockFace.SOUTH)
                            : (Math.floorMod(along, 3) == 1 ? BlockFace.WEST : BlockFace.EAST);
                    p.stairs(u, 4, v, SMOOTH_SANDSTONE_STAIRS, toPillar, true);
                }
            }
        }
        // shop partitions: a wall from the outer wall to the arcade every 6 blocks, with a hanging lantern per shop
        String[] trades = {"weaver", "potter", "smith", "spice", "scribe", "lender"};
        int shop = 0;
        int lender = p.b.r.nextInt(4);
        boolean smithChest = false;
        for (int side = 0; side < 4; side++) {
            for (int a = -in + 1; a <= in - 1; a += 6) {
                int a2 = Math.min(a + 4, in - 1);
                for (int d = in + 1; d <= hs - 1; d++) partition(p, side, a - 1, d);
                if (a2 >= in - 1) for (int d = in + 1; d <= hs - 1; d++) partition(p, side, in, d);
                if (side == 2 && a <= 1 && a2 >= -1) continue; // the gate passage
                String trade = side == lender && a == -in + 1 ? "lender" : trades[(shop++ + side) % 5];
                boolean chest = trade.equals("smith") && !smithChest;
                if (chest) smithChest = true;
                shopInterior(b, p, side, a, a2, in, hs, trade, chest);
            }
        }
        // stairs up to the roof walk
        for (int k = 0; k < 5; k++) {
            p.stairs(-in + 1 + k, 1 + k, in - 1, SANDSTONE_STAIRS, BlockFace.EAST, false);
            for (int h = 1; h < 1 + k; h++) p.set(-in + 1 + k, h, in - 1, SANDSTONE);
        }
    }

    /** Local (u, v) of a point "a along, d deep" on one side of the square (0 north, 1 east, 2 south, 3 west). */
    private static int su(int side, int a, int d) {
        return switch (side) {
            case 1 -> d;
            case 3 -> -d;
            default -> a;
        };
    }

    private static int sv(int side, int a, int d) {
        return switch (side) {
            case 0 -> -d;
            case 2 -> d;
            default -> a;
        };
    }

    private static void partition(Plot p, int side, int a, int d) {
        for (int h = 1; h <= 4; h++) p.set(su(side, a, d), h, sv(side, a, d), SMOOTH_SANDSTONE);
    }

    /** Facing from the shop back wall toward the court. */
    private static BlockFace outward(int side) {
        return switch (side) {
            case 0 -> BlockFace.SOUTH;
            case 1 -> BlockFace.WEST;
            case 2 -> BlockFace.NORTH;
            default -> BlockFace.EAST;
        };
    }

    private static void shopInterior(Builder b, Plot p, int side, int a1, int a2, int in, int hs, String trade, boolean chest) {
        int back = hs - 1, front = in + 1;
        BlockFace out = outward(side);
        int mid = (a1 + a2) / 2;
        // rug
        Material rug = switch (trade) {
            case "lender" -> RED_CARPET;
            case "weaver" -> MAGENTA_CARPET;
            case "spice" -> ORANGE_CARPET;
            default -> b.chance(0.5) ? BROWN_CARPET : YELLOW_CARPET;
        };
        for (int a = a1; a <= a2; a++) for (int d = front; d <= back; d++) {
            if (b.chance(0.12)) continue;
            p.set(su(side, a, d), 1, sv(side, a, d), rug);
        }
        p.hang(su(side, mid, back - 1), 5, sv(side, mid, back - 1), 0, IRON_CHAIN, LANTERN);
        switch (trade) {
            case "weaver" -> {
                p.facing(su(side, a1, back), 1, sv(side, a1, back), LOOM, out);
                p.facing(su(side, a1 + 1, back), 1, sv(side, a1 + 1, back), LOOM, out);
                for (int a = a1 + 2; a <= a2; a++) {
                    Material[] bolts = {RED_WOOL, YELLOW_WOOL, BLUE_WOOL, WHITE_WOOL, PURPLE_WOOL};
                    p.set(su(side, a, back), 1, sv(side, a, back), bolts[Math.floorMod(a, bolts.length)]);
                    if (b.chance(0.6)) p.set(su(side, a, back), 2, sv(side, a, back), bolts[Math.floorMod(a + 2, bolts.length)]);
                }
            }
            case "potter" -> {
                for (int a = a1; a <= a2; a++) {
                    p.set(su(side, a, back), 1, sv(side, a, back), DECORATED_POT);
                    if ((a & 1) == 0) p.set(su(side, a, back - 1), 1, sv(side, a, back - 1), DECORATED_POT);
                }
                p.set(su(side, a2, front), 1, sv(side, a2, front), FLOWER_POT);
            }
            case "smith" -> {
                p.facing(su(side, a1, back), 1, sv(side, a1, back), ANVIL, BlockFace.EAST);
                p.attached(su(side, a1 + 1, back), 1, sv(side, a1 + 1, back), GRINDSTONE, FaceAttachable.AttachedFace.FLOOR, out);
                p.set(su(side, a1 + 2, back), 1, sv(side, a1 + 2, back), SMITHING_TABLE);
                p.lit(su(side, a1 + 3, back), 1, sv(side, a1 + 3, back), BLAST_FURNACE, false);
                p.cauldron(su(side, a2, back), 1, sv(side, a2, back), WATER_CAULDRON, 2);
                if (chest) p.chest(su(side, a2, back - 1), 1, sv(side, a2, back - 1), out);
                else p.facing(su(side, a2, back - 1), 1, sv(side, a2, back - 1), BARREL, out);
            }
            case "spice" -> {
                Material[] spice = {ORANGE_CONCRETE_POWDER, RED_CONCRETE_POWDER, YELLOW_CONCRETE_POWDER, BROWN_CONCRETE_POWDER, GREEN_CONCRETE_POWDER};
                for (int a = a1; a <= a2; a++) {
                    p.facing(su(side, a, back), 1, sv(side, a, back), BARREL, BlockFace.UP);
                    p.set(su(side, a, back), 2, sv(side, a, back), spice[Math.floorMod(a * 3 + side, spice.length)]);
                }
                p.set(su(side, mid, front), 1, sv(side, mid, front), COMPOSTER);
            }
            case "scribe" -> {
                for (int a = a1; a <= a2; a++) {
                    p.set(su(side, a, back), 1, sv(side, a, back), (a & 1) == 0 ? BOOKSHELF : CHISELED_BOOKSHELF);
                    p.set(su(side, a, back), 2, sv(side, a, back), BOOKSHELF);
                }
                p.set(su(side, mid, front), 1, sv(side, mid, front), CARTOGRAPHY_TABLE);
                p.candles(su(side, mid, back - 1), 1, sv(side, mid, back - 1), CANDLE, 3);
            }
            default -> lender(b, p, side, a1, a2, front, back, out);
        }
    }

    /**
     * The moneylender: a counter with scales of gold, a chained strongbox, and a rug over a trapdoor. Under it a ladder
     * drops into the strongroom: gold, pots and the lender's chest, guarded.
     */
    private static void lender(Builder b, Plot p, int side, int a1, int a2, int front, int back, BlockFace out) {
        for (int a = a1; a <= a2; a++) {
            if (a == a1 + 2) continue;
            p.slab(su(side, a, front + 1), 1, sv(side, a, front + 1), SMOOTH_SANDSTONE_SLAB, true);
        }
        p.set(su(side, a1, back), 1, sv(side, a1, back), HONEYCOMB_BLOCK);
        p.set(su(side, a1 + 1, back), 1, sv(side, a1 + 1, back), DECORATED_POT);
        p.facing(su(side, a2, back), 1, sv(side, a2, back), BARREL, out);
        // the hatch under the rug
        int ha = a1 + 3, hd = back - 1;
        int hu = su(side, ha, hd), hv = sv(side, ha, hd);
        p.trapdoor(hu, 0, hv, SPRUCE_TRAPDOOR, out, true, false);
        p.set(hu, 1, hv, RED_CARPET);
        BlockFace wall = out.getOppositeFace();
        int lu = hu, lv = hv;
        // strongroom: 7 x 5 x 3 under the shops, toward the court
        int du = out.getModX(), dv = out.getModZ();
        int pu = du == 0 ? 1 : 0, pv = dv == 0 ? 1 : 0;
        for (int i = 0; i <= 5; i++) {
            for (int j = -3; j <= 3; j++) {
                int u = lu + du * i + pu * j, v = lv + dv * i + pv * j;
                for (int h = -6; h <= -2; h++) {
                    boolean shell = h == -6 || h == -2 || i == 5 || Math.abs(j) == 3 || i == 0 && j != 0;
                    if (shell) p.set(u, h, v, h == -6 ? SMOOTH_SANDSTONE : CUT_SANDSTONE);
                    else p.air(u, h, v);
                }
            }
        }
        for (int h = -5; h <= -1; h++) {
            p.air(lu, h, lv);
            p.ladder(lu, h, lv, out);
            p.set(lu + wall.getModX(), h, lv + wall.getModZ(), SANDSTONE);
        }
        p.set(lu, -6, lv, SMOOTH_SANDSTONE);
        int ru = lu + du * 4, rv = lv + dv * 4;
        p.chest(ru, -5, rv, wall);
        p.set(ru + pu * 2, -5, rv + pv * 2, HONEYCOMB_BLOCK);
        p.set(ru - pu * 2, -5, rv - pv * 2, YELLOW_TERRACOTTA);
        p.set(ru + pu * 2 - du, -5, rv + pv * 2 - dv, DECORATED_POT);
        p.set(ru - pu * 2 - du, -5, rv - pv * 2 - dv, DECORATED_POT);
        p.set(lu + du * 2 + pu * 2, -5, lv + dv * 2 + pv * 2, COBWEB);
        p.hang(lu + du * 2, -2, lv + dv * 2, 0, IRON_CHAIN, SOUL_LANTERN);
        p.spawn(lu + du * 2 - pu, -5, lv + dv * 2 - pv);
    }

    /** Corner tower 5x5, 11 high, with an onion-ish dome of blue tiles and a gold finial. */
    private static void tower(Builder b, Plot p, int tu, int tv) {
        int su = Integer.signum(tu), sv = Integer.signum(tv);
        for (int du = -2; du <= 2; du++) {
            for (int dv = -2; dv <= 2; dv++) {
                int u = tu + du, v = tv + dv;
                p.footing(u, v, SANDSTONE, SANDSTONE);
                boolean edge = Math.abs(du) == 2 || Math.abs(dv) == 2;
                for (int h = 1; h <= 11; h++) {
                    if (edge) p.set(u, h, v, h == 10 ? ORANGE_TERRACOTTA : wallBlock(b, p, u, h, v));
                    else p.set(u, h, v, h == 5 || h == 11 ? SMOOTH_SANDSTONE : AIR);
                }
            }
        }
        dome(p, tu, 12, tv, 2.6, CYAN_TERRACOTTA);
        // arrow slits and a ladder from the roof walk
        for (BlockFace f : Builder.CARDINAL) p.set(tu + f.getModX() * 2, 8, tv + f.getModZ() * 2, IRON_BARS);
        p.hang(tu, 11, tv, 0, IRON_CHAIN, LANTERN);
        p.air(tu - su * 2, 6, tv - sv);
        p.air(tu - su * 2, 7, tv - sv);
        p.set(tu - su * 2, 5, tv - sv, SMOOTH_SANDSTONE);
    }

    private static void dome(Plot p, int u0, int h0, int v0, double r, Material tile) {
        int ir = (int) Math.ceil(r);
        for (int du = -ir; du <= ir; du++) {
            for (int dv = -ir; dv <= ir; dv++) {
                for (int dh = 0; dh <= ir + 1; dh++) {
                    double q = Math.sqrt(du * du + dv * dv + dh * dh * 0.7);
                    if (q > r + 0.4) continue;
                    p.set(u0 + du, h0 + dh, v0 + dv, q > r - 0.6 ? tile : AIR);
                }
            }
        }
        int top = h0 + ir + 1;
        while (p.type(u0, top, v0).isAir() && top > h0) top--;
        p.set(u0, top + 1, v0, HONEYCOMB_BLOCK);
        p.set(u0, top + 2, v0, LIGHTNING_ROD);
    }

    /** The minaret: a slim shaft with a ladder from the tower room, a railed balcony, a small dome; the lookout's chest. */
    private static void minaret(Builder b, Plot p, int tu, int tv) {
        tower(b, p, tu, tv);
        int top = 22, bh = top - 4;
        for (int h = 12; h <= top; h++) {
            for (int du = -1; du <= 1; du++) {
                for (int dv = -1; dv <= 1; dv++) {
                    boolean edge = du != 0 || dv != 0;
                    p.set(tu + du, h, tv + dv, edge ? (h % 4 == 0 ? ORANGE_TERRACOTTA : SMOOTH_SANDSTONE) : AIR);
                }
            }
        }
        for (int du = -3; du <= 3; du++) {
            for (int dv = -3; dv <= 3; dv++) {
                if (Math.abs(du) <= 1 && Math.abs(dv) <= 1) continue;
                boolean rim = Math.abs(du) == 3 || Math.abs(dv) == 3;
                p.set(tu + du, bh, tv + dv, SMOOTH_SANDSTONE);
                if (rim) p.set(tu + du, bh + 1, tv + dv, SANDSTONE_WALL);
            }
        }
        for (int h = 6; h <= bh; h++) {
            p.set(tu, h, tv - 1, SMOOTH_SANDSTONE);
            p.air(tu, h, tv);
            p.ladder(tu, h, tv, BlockFace.SOUTH);
        }
        for (int h = bh + 1; h <= bh + 3; h++) p.air(tu, h, tv + 1);
        p.chest(tu + 2, bh + 1, tv + 2, BlockFace.WEST);
        p.lantern(tu - 2, bh + 1, tv + 2, LANTERN, false);
        p.lantern(tu + 2, bh + 1, tv - 2, LANTERN, false);
        dome(p, tu, top + 1, tv, 1.6, LIGHT_BLUE_TERRACOTTA);
        p.spawn(tu - 2, bh + 1, tv);
    }

    /** The great gate: a pointed arch through the south wall, chiseled jambs, open doors, banners and lamps. */
    private static void gate(Builder b, Plot p, int hs) {
        int in = hs - 4;
        for (int u = -1; u <= 1; u++) for (int h = 1; h <= 4; h++) for (int v = in; v <= hs; v++) if (h < 4 || v >= hs - 1) p.air(u, h, v);
        for (int v = in + 1; v <= hs - 1; v++) for (int h = 1; h <= 4; h++) for (int s : new int[]{-2, 2}) p.set(s, h, v, SMOOTH_SANDSTONE);
        p.hang(0, 5, in + 2, 0, IRON_CHAIN, LANTERN);
        for (int v = hs - 1; v <= hs + 1; v++) {
            p.stairs(-1, 5, v, SANDSTONE_STAIRS, BlockFace.WEST, true);
            p.stairs(1, 5, v, SANDSTONE_STAIRS, BlockFace.EAST, true);
            p.set(0, 5, v, CHISELED_SANDSTONE);
        }
        for (int s : new int[]{-2, 2}) {
            for (int h = 1; h <= 8; h++) p.set(s, h, hs + 1, h == 8 ? CHISELED_SANDSTONE : h % 3 == 0 ? ORANGE_TERRACOTTA : CUT_SANDSTONE);
            p.banner(s, 5, hs + 2, ORANGE_WALL_BANNER, BlockFace.SOUTH);
            p.set(s * 2, 1, hs + 2, SANDSTONE_WALL);
            p.lantern(s * 2, 2, hs + 2, LANTERN, false);
        }
        for (int u = -2; u <= 2; u++) for (int h = 6; h <= 8; h++) if (Math.abs(u) < 2) p.set(u, h, hs + 1, CUT_SANDSTONE);
        p.set(0, 9, hs + 1, CHISELED_SANDSTONE);
        p.door(-1, 1, hs - 1, JUNGLE_DOOR, BlockFace.SOUTH, true);
        p.door(1, 1, hs - 1, JUNGLE_DOOR, BlockFace.SOUTH, true);
    }

    /** Octagonal fountain: stepped rim, blue tiles under the water, a spout pillar with a basin on top. */
    private static void fountain(Builder b, Plot p) {
        for (int u = -4; u <= 4; u++) {
            for (int v = -4; v <= 4; v++) {
                int au = Math.abs(u), av = Math.abs(v);
                if (au + av > 6) continue;
                boolean rim = au == 4 || av == 4 || au + av == 6;
                if (rim) {
                    p.set(u, 0, v, SMOOTH_SANDSTONE);
                    p.slab(u, 1, v, SMOOTH_SANDSTONE_SLAB, false);
                } else {
                    p.set(u, -1, v, LIGHT_BLUE_TERRACOTTA);
                    p.set(u, 0, v, WATER);
                    p.set(u, -2, v, SANDSTONE);
                }
            }
        }
        for (int h = 0; h <= 2; h++) p.set(0, h, 0, h == 2 ? CHISELED_SANDSTONE : CUT_SANDSTONE);
        for (BlockFace f : Builder.CARDINAL) p.stairs(f.getModX(), 3, f.getModZ(), SMOOTH_SANDSTONE_STAIRS, f, false);
        p.set(0, 3, 0, WATER);
        for (int s : new int[]{-1, 1}) {
            p.set(s * 3, 1, s * 3, FLOWER_POT);
            p.set(s * 3, 1, -s * 3, FLOWER_POT);
        }
    }

    /** A market stall: fence posts, a counter, a striped canopy that sags at the front, goods and a lantern. */
    private static void stall(Builder b, Plot p, int u0, int v0, Material[] stripe, boolean withChest) {
        for (int du = 0; du <= 2; du++) {
            for (int dv = 0; dv <= 2; dv++) {
                boolean post = (du == 0 || du == 2) && (dv == 0 || dv == 2);
                if (post) for (int h = 1; h <= 2; h++) p.set(u0 + du, h, v0 + dv, JUNGLE_FENCE);
                p.set(u0 + du, 3, v0 + dv, stripe[du & 1]);
            }
            p.slab(u0 + du, 3, v0 + 3, stripe[du & 1] == WHITE_WOOL ? BIRCH_SLAB : JUNGLE_SLAB, true);
        }
        p.slab(u0 + 1, 1, v0 + 2, JUNGLE_SLAB, true);
        p.set(u0 + 1, 1, v0, b.chance(0.5) ? MELON : PUMPKIN);
        p.facing(u0 + 2, 1, v0 + 1, BARREL, BlockFace.UP);
        p.set(u0 + 1, 2, v0 + 2, b.chance(0.5) ? DECORATED_POT : FLOWER_POT);
        p.hang(u0 + 1, 3, v0 + 1, 0, IRON_CHAIN, LANTERN);
        if (withChest) p.chest(u0, 1, v0 + 1, BlockFace.SOUTH);
        else p.set(u0, 1, v0 + 1, HAY_BLOCK);
    }

    /** A palm: a curved jungle-log trunk and drooping fronds of leaves, with coconuts (cocoa). */
    private static void palm(Builder b, Plot p, int u0, int v0) {
        p.set(u0, 0, v0, GRASS_BLOCK);
        int h = 6 + b.r.nextInt(2);
        int lean = b.r.nextInt(4);
        BlockFace lf = Builder.CARDINAL[lean];
        int tu = u0, tv = v0;
        for (int k = 1; k <= h; k++) {
            if (k == h - 2) { tu += lf.getModX(); tv += lf.getModZ(); }
            p.axis(tu, k, tv, JUNGLE_LOG, Axis.Y);
        }
        p.leaves(tu, h + 1, tv, JUNGLE_LEAVES);
        for (BlockFace f : Builder.CARDINAL) {
            for (int s = 1; s <= 3; s++) {
                int hh = s == 3 ? h - 1 : h;
                p.leaves(tu + f.getModX() * s, hh, tv + f.getModZ() * s, JUNGLE_LEAVES);
            }
            BlockFace g = Builder.CARDINAL[(indexOf(f) + 1) & 3];
            p.leaves(tu + f.getModX() + g.getModX(), h, tv + f.getModZ() + g.getModZ(), JUNGLE_LEAVES);
        }
    }

    private static int indexOf(BlockFace f) {
        for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == f) return i;
        return 0;
    }

    /** Camel pen outside the gate: a fence ring, hay, a trough, a tethering post. */
    private static void camelPen(Builder b, Plot p, int hs, int reach) {
        int u0 = 5, v0 = hs + 2, v1 = Math.min(hs + 6, reach - 1);
        if (v1 - v0 < 3) return;
        for (int u = u0; u <= u0 + 7; u++) {
            for (int v = v0; v <= v1; v++) {
                boolean edge = u == u0 || u == u0 + 7 || v == v0 || v == v1;
                if (edge && !(u == u0 && v == v0 + 1)) p.set(u, 1, v, ACACIA_FENCE);
            }
        }
        p.openable(u0, 1, v0 + 1, ACACIA_FENCE_GATE, BlockFace.WEST, true);
        p.axis(u0 + 6, 1, v1 - 1, HAY_BLOCK, Axis.Y);
        p.axis(u0 + 5, 1, v1 - 1, HAY_BLOCK, Axis.X);
        p.cauldron(u0 + 2, 1, v1 - 1, WATER_CAULDRON, 3);
        p.cauldron(u0 + 3, 1, v1 - 1, WATER_CAULDRON, 3);
    }
}
