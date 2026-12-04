package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.Bell;
import org.bukkit.block.data.type.Candle;
import org.bukkit.block.data.type.Switch;

/**
 * Three boss halls with their own silhouettes: the Hushed Amphitheater (tiered seating around a sunken orchestra
 * facing an ancient-city stage), Anvilheart's Crucible (round forge floor inside a contained lava moat and basalt
 * pillars) and the Silent Assembly (a rectangular factory hall with assembly lines and a central console).
 * The fight floors are flat and open; tall things stand only at the rim.
 */
final class Halls {

    private Halls() {}

    // ------------------------------------------------------------------ helpers

    private static void lit(Builder b, int x, int y, int z, Material m) {
        BlockData d = m.createBlockData();
        if (d instanceof Lightable l) l.setLit(true);
        b.set(x, y, z, d);
    }

    /** Yellow/black diagonal hazard stripes in world coordinates. */
    private static void hazard(Builder b, int x, int y, int z) {
        b.set(x, y, z, Math.floorMod(x + z, 4) < 2 ? Material.YELLOW_CONCRETE : Material.BLACK_CONCRETE);
    }

    private static void candles(Builder b, int x, int y, int z, int n) {
        BlockData d = Material.CANDLE.createBlockData();
        if (d instanceof Candle c) c.setCandles(Math.max(1, Math.min(4, n)));
        if (d instanceof Lightable l) l.setLit(true);
        b.set(x, y, z, d);
    }

    private static void vein(Builder b, int x, int y, int z) {
        BlockData d = Material.SCULK_VEIN.createBlockData();
        if (d instanceof MultipleFacing mf) mf.setFace(BlockFace.DOWN, true);
        b.set(x, y, z, d);
    }

    private static void lever(Builder b, int x, int y, int z, BlockFace out) {
        BlockData d = Material.LEVER.createBlockData();
        if (d instanceof Switch s) {
            s.setAttachedFace(FaceAttachable.AttachedFace.WALL);
            s.setFacing(out);
        }
        b.set(x, y, z, d);
    }

    /** Round dais of stairs climbing to the centre: outer ring at y + 1. */
    private static void stairRing(Builder b, int cx, int y, int cz, double inner, double outer, Material stairs) {
        int ir = (int) Math.ceil(outer);
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > inner && d <= outer)
                    b.stairs(cx + dx, y, cz + dz, stairs, Builder.facingTo(cx + dx, cz + dz, cx, cz), false);
            }
        }
    }

    // ------------------------------------------------------------------ hushed amphitheater

    /**
     * An ancient-city theatre in a carved cavern: a flat orchestra (the fight floor) with the altar in the middle,
     * four stepped tiers of seats with aisles around three quarters of it, and a raised stage with the iconic
     * reinforced-deepslate frame and the Hushed Bell on the open side. Sculk creeps over everything in patches.
     */
    static void hushedAmphitheater(Builder b, int cx, int y, int cz, int reach) {
        int rad = Math.max(12, Math.min(22, reach - 1));
        int r0 = Math.max(8, rad - 8);
        int tiers = Math.max(2, Math.min(4, (rad - r0) / 2));
        double dome = rad + 3.0;
        double aisleStep = Math.toRadians(36);
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5) continue;
                int x = cx + dx, z = cz + dz;
                if (d > rad + 0.5) {
                    b.wallColumn(x, z, y, y + 9, true);
                    continue;
                }
                int h = (int) Math.round(14 * Math.sqrt(Math.max(0, 1 - d * d / (dome * dome)))) + 6;
                for (int yy = 1; yy <= h; yy++) b.air(x, y + yy, z);
                boolean stageSide = dz > 0 && dz > d * 0.6;
                if (d <= r0 || stageSide) {
                    // orchestra: chiseled rim, two inlaid rings joined by spokes
                    int role = 0;
                    if (d <= r0 && d > r0 - 1) role = 2;
                    else if (Math.abs(d - r0 * 0.4) < 0.5 || Math.abs(d - r0 * 0.72) < 0.5) role = 1;
                    else if ((dx == 0 || dz == 0 || Math.abs(dx) == Math.abs(dz)) && d > r0 * 0.4 && d < r0 * 0.72) role = 1;
                    b.pave(x, y, z, role);
                    sculk(b, x, y, z, role == 0);
                    continue;
                }
                // seating: each tier is a seat (stairs) and a tread, aisles step up in half blocks
                b.floor(x, y, z);
                int k = Math.min(tiers - 1, (int) ((d - r0) / 2.0));
                boolean inner = (d - r0) - k * 2 <= 1.0;
                int top = y + k + 1;
                for (int yy = y + 1; yy < top; yy++) b.wall(x, yy, z);
                double a = Math.atan2(dx, -dz);
                boolean aisle = Math.abs(a - Math.round(a / aisleStep) * aisleStep) * d < 0.75;
                BlockFace away = Builder.facingTo(cx, cz, x, z);
                if (aisle) {
                    if (inner) {
                        b.stairs(x, top, z, Material.POLISHED_DEEPSLATE_STAIRS, away, false);
                    } else {
                        b.set(x, top, z, Material.DEEPSLATE_BRICKS);
                        if (k < tiers - 1) b.slab(x, top + 1, z, Material.POLISHED_DEEPSLATE_SLAB, false);
                    }
                } else if (inner) {
                    b.stairs(x, top, z, b.p.roofStairs, away, false);
                } else {
                    b.inlay(x, top, z);
                    sculk(b, x, top, z, true);
                    if (b.type(x, top + 1, z).isAir() && b.cluster(x, top, z, 0.08, 2.5, 23))
                        candles(b, x, top + 1, z, 1 + (int) (b.noise(x, top, z, 1.5, 24) * 3.5));
                }
            }
        }
        // back-wall pilasters
        for (int k = 0; k < 12; k++) {
            double a = k * Math.PI / 6 + Math.PI / 12;
            int px = cx + (int) Math.round(Math.cos(a) * (rad + 1)), pz = cz + (int) Math.round(Math.sin(a) * (rad + 1));
            b.pillar(px, y + 1, pz, y + 9);
            b.set(px, y + 10, pz, b.p.accent);
            int lx = cx + (int) Math.round(Math.cos(a) * (rad - 0.6)), lz = cz + (int) Math.round(Math.sin(a) * (rad - 0.6));
            if (b.type(lx, y + tiers + 1, lz).isAir() && b.type(lx, y + tiers, lz).isSolid()) b.light(lx, y + tiers + 1, lz, false);
        }
        // soul lanterns on chains above the tiers
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4 + Math.PI / 8;
            int lx = cx + (int) Math.round(Math.cos(a) * (r0 + 4)), lz = cz + (int) Math.round(Math.sin(a) * (r0 + 4));
            double d = Math.sqrt((lx - cx) * (lx - cx) + (lz - cz) * (lz - cz));
            int ceil = y + (int) Math.round(14 * Math.sqrt(Math.max(0, 1 - d * d / (dome * dome)))) + 7;
            b.hangLight(lx, ceil, lz, Math.max(2, Math.min(7, ceil - (y + 10))));
        }
        // a few sculk sensors listening from the treads (no shriekers)
        for (double deg : new double[]{-52, 20, 92, -110}) {
            double a = Math.toRadians(deg);
            double d = r0 + 3.6;
            int sx = cx + (int) Math.round(Math.sin(a) * d), sz = cz - (int) Math.round(Math.cos(a) * d);
            int top = y + 2;
            Material under = b.type(sx, top, sz);
            if ((under == b.p.inlay || under == Material.SCULK) && b.type(sx, top + 1, sz).isAir())
                b.set(sx, top + 1, sz, Material.SCULK_SENSOR);
        }
        stage(b, cx, y, cz, rad, r0);
        // altar dais in the middle of the orchestra
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) b.floorAccent(cx + dx, y + 1, cz + dz);
        stairRing(b, cx, y + 1, cz, 1.5, 2.5, b.p.stairs);
        b.altar(cx, y + 1, cz);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) candles(b, cx + sx, y + 2, cz + sz, 3);
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (r0 - 4)), y + 1, cz + (int) Math.round(Math.sin(a) * (r0 - 4)));
        }
        Generators.shaft(b, cx + rad - 1, y + tiers + 1, cz);
    }

    /** Sculk overgrowth on a walking surface: blocks in patches, veins creeping around their edges. */
    private static void sculk(Builder b, int x, int y, int z, boolean plain) {
        if (plain && b.cluster(x, y, z, 0.13, 4.5, 21)) b.set(x, y, z, Material.SCULK);
        else if (b.cluster(x, y, z, 0.24, 4.5, 21) && b.type(x, y + 1, z).isAir()) vein(b, x, y + 1, z);
    }

    /** Raised stage on the open side: front steps, the ancient-city frame, the bell, the hoard. */
    private static void stage(Builder b, int cx, int y, int cz, int rad, int r0) {
        int front = cz + r0 - 2, back = cz + rad - 2, half = Math.min(9, rad - 8);
        for (int x = cx - half; x <= cx + half; x++) {
            for (int z = front; z <= back; z++) {
                double d = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
                if (d > rad - 0.5) continue;
                if (z == front) b.stairs(x, y + 1, z, b.p.stairs, BlockFace.SOUTH, false);
                else if (x == cx - half) b.stairs(x, y + 1, z, b.p.stairs, BlockFace.EAST, false);
                else if (x == cx + half) b.stairs(x, y + 1, z, b.p.stairs, BlockFace.WEST, false);
                else if (z == front + 1) b.floorAccent(x, y + 1, z);
                else b.inlay(x, y + 1, z);
            }
        }
        // the frame: polished outer legs, reinforced inner legs and lintel, stepped inner corners
        int fz = cz + rad - 4, top = y + 11;
        for (int s : new int[]{-1, 1}) {
            for (int yy = y + 2; yy <= top; yy++) {
                b.set(cx + s * 6, yy, fz, b.p.base);
                b.set(cx + s * 5, yy, fz, Material.REINFORCED_DEEPSLATE);
            }
            b.set(cx + s * 6, top + 1, fz, b.p.base);
            b.set(cx + s * 6, top + 2, fz, b.p.accent);
            b.light(cx + s * 6, top + 3, fz, false);
            b.stairs(cx + s * 4, top - 1, fz, b.p.roofStairs, s < 0 ? BlockFace.WEST : BlockFace.EAST, true);
            b.set(cx + s * 7, y + 2, fz, b.p.accent);
            b.light(cx + s * 7, y + 3, fz, false);
        }
        for (int x = cx - 4; x <= cx + 4; x++) b.set(x, top, fz, Material.REINFORCED_DEEPSLATE);
        for (int x = cx - 5; x <= cx + 5; x++) b.set(x, top + 1, fz, b.p.base);
        b.set(cx, top + 2, fz, b.p.accent);
        for (int x = cx - 3; x <= cx + 3; x++) b.set(x, y + 2, fz, x == cx ? Material.SCULK_CATALYST : Material.SCULK);
        // the Hushed Bell between two posts at the stage front
        int bz = front + 2;
        for (int s : new int[]{-1, 1}) {
            for (int yy = y + 2; yy <= y + 4; yy++) b.set(cx + s, yy, bz, b.p.fence);
            b.slab(cx + s, y + 5, bz, Material.POLISHED_DEEPSLATE_SLAB, false);
        }
        b.slab(cx, y + 5, bz, Material.POLISHED_DEEPSLATE_SLAB, false);
        BlockData bell = Material.BELL.createBlockData();
        if (bell instanceof Bell bl) {
            bl.setAttachment(Bell.Attachment.DOUBLE_WALL);
            bl.setFacing(BlockFace.EAST);
        }
        b.set(cx, y + 4, bz, bell);
        // hoard on the stage, lectern at the front
        b.chest(cx - 8 + (half < 9 ? 1 : 0), y + 2, fz - 1, BlockFace.NORTH);
        b.chest(cx + 8 - (half < 9 ? 1 : 0), y + 2, fz - 1, BlockFace.NORTH);
        candles(b, cx - half + 1, y + 2, front + 1, 2);
        candles(b, cx + half - 1, y + 2, front + 1, 2);
        b.lectern(cx + 3, y + 2, front + 2, BlockFace.NORTH);
    }

    // ------------------------------------------------------------------ anvilheart's crucible

    /**
     * A round forge floor (polished blackstone with brick rings, a chiseled cross and gilded studs) around the
     * anvil-altar, ringed by a contained lava moat crossed by four bridges, a forge rim with working stations,
     * two smoking chimneys and an outer wall of tall basalt pillars with hanging lanterns.
     */
    static void crucible(Builder b, int cx, int y, int cz, int reach) {
        int rad = Math.max(12, Math.min(22, reach - 1));
        int f = rad - 6, moat = f + 3;
        Generators.level(b, cx, y, cz, rad + 1.5, 18, null);
        double r1 = f * 0.38, r2 = f * 0.69;
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5) continue;
                int x = cx + dx, z = cz + dz;
                boolean gate = Math.abs(dx) <= 2 || Math.abs(dz) <= 2;
                if (d <= f) {
                    boolean ring = Math.abs(d - r1) < 0.5 || Math.abs(d - r2) < 0.5;
                    boolean cross = (dx == 0 || dz == 0) && d > 3.5 && d <= f - 1;
                    if (ring && cross) b.set(x, y, z, b.p.accent);
                    else if (d > f - 1 || cross) b.floorAccent(x, y, z);
                    else if (ring) b.inlay(x, y, z);
                    else b.set(x, y, z, b.cluster(x, y, z, 0.07, 2.6, 31) ? Material.BLACKSTONE : b.p.floor);
                } else if (d <= moat) {
                    b.set(x, y - 1, z, Material.BLACKSTONE);
                    if (gate) {
                        // bridge deck, walls on the outer lanes
                        boolean rail = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                        boolean lane = Math.abs(dx) <= 1 || Math.abs(dz) <= 1;
                        b.inlay(x, y, z);
                        if (rail && !lane) b.set(x, y + 1, z, b.p.fence);
                    } else {
                        b.set(x, y, z, Material.LAVA);
                    }
                } else if (d <= rad + 0.5) {
                    if (d <= moat + 1) {
                        b.trim(x, y, z);
                        if (!gate) b.set(x, y + 1, z, b.p.fence);
                    } else {
                        b.set(x, y, z, b.cluster(x, y, z, 0.08, 3, 41) ? Material.BLACKSTONE : b.p.inlay);
                    }
                } else {
                    boolean door = Math.abs(dx) <= 1 || Math.abs(dz) <= 1;
                    b.base(x, y, z);
                    for (int yy = 1; yy <= 6; yy++) {
                        if (door && yy <= 4) b.air(x, y + yy, z);
                        else if (yy == 6 || (door && yy == 5)) b.trim(x, y + yy, z);
                        else b.wall(x, y + yy, z);
                    }
                    if (((x + z) & 1) == 0) b.wall(x, y + 7, z);
                }
            }
        }
        // gate posts: basalt columns either side of each opening, lantern on top
        for (BlockFace g : Builder.CARDINAL) {
            int gx = g.getModX(), gz = g.getModZ(), px = -gz, pz = gx;
            for (int s : new int[]{-2, 2}) {
                int x = cx + gx * (rad + 1) + px * s, z = cz + gz * (rad + 1) + pz * s;
                b.pillar(x, y + 1, z, y + 8);
                b.trim(x, y + 9, z);
                b.lantern(x, y + 10, z, Material.SOUL_LANTERN, false);
            }
        }
        // twelve tall basalt pillars in the wall, magma caps, lanterns hanging from arms over the rim
        for (int k = 0; k < 12; k++) {
            double a = Math.toRadians(15 + 30 * k);
            int px = cx + (int) Math.round(Math.cos(a) * (rad + 1)), pz = cz + (int) Math.round(Math.sin(a) * (rad + 1));
            b.trim(px, y + 1, pz);
            b.pillar(px, y + 2, pz, y + 11);
            b.set(px, y + 12, pz, Material.MAGMA_BLOCK);
            int ax = cx + (int) Math.round(Math.cos(a) * rad), az = cz + (int) Math.round(Math.sin(a) * rad);
            b.stairs(ax, y + 11, az, b.p.stairs, Builder.facingTo(cx, cz, ax, az), true);
            b.chain(ax, y + 8, az, y + 10);
            b.lantern(ax, y + 7, az, k % 2 == 0 ? Material.SOUL_LANTERN : Material.LANTERN, true);
        }
        // forge stations on the rim between the pillars (no wood near the lava)
        Material[][] stations = {
                {Material.LAVA_CAULDRON, Material.BLAST_FURNACE, Material.ANVIL},
                {Material.CHIPPED_ANVIL, Material.STONECUTTER, Material.LAVA_CAULDRON},
                {Material.BLAST_FURNACE, Material.LAVA_CAULDRON, Material.BLAST_FURNACE},
                {Material.ANVIL, Material.BLAST_FURNACE, Material.DAMAGED_ANVIL}};
        int n = 0;
        for (int k = 0; k < 12; k++) {
            if (k % 3 == 0) continue; // gates at 0, 90, 180, 270 degrees
            double a = Math.toRadians(30 * k);
            double sd = rad - 1.5;
            int sx = cx + (int) Math.round(Math.cos(a) * sd), sz = cz + (int) Math.round(Math.sin(a) * sd);
            int tx = (int) Math.round(-Math.sin(a)), tz = (int) Math.round(Math.cos(a));
            if (tx != 0 && tz != 0) tz = 0;
            Material[] set = stations[n++ % stations.length];
            BlockFace in = Builder.facingTo(sx, sz, cx, cz);
            for (int i = -1; i <= 1; i++) b.facing(sx + tx * i, y + 1, sz + tz * i, set[i + 1], i == 0 ? in : rotate(in));
            if (k == 4 || k == 8) chimney(b, cx + (int) Math.round(Math.cos(a) * (rad + 1)), y, cz + (int) Math.round(Math.sin(a) * (rad + 1)));
        }
        // the anvil-altar: two stepped rings, anvils flanking the lodestone
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.4) continue;
                int x = cx + dx, z = cz + dz;
                if (d > 2.4) {
                    b.stairs(x, y + 1, z, b.p.stairs, Builder.facingTo(x, z, cx, cz), false);
                    continue;
                }
                b.inlay(x, y + 1, z);
                if (d > 1.42) b.stairs(x, y + 2, z, b.p.stairs, Builder.facingTo(x, z, cx, cz), false);
                else if (dx != 0 && dz != 0) b.set(x, y + 2, z, b.p.accent);
                else if (dz != 0) b.floorAccent(x, y + 2, z);
                else if (dx != 0) b.facing(x, y + 2, z, Material.ANVIL, BlockFace.NORTH);
            }
        }
        b.altar(cx, y + 2, cz);
        b.chest(cx - 2, y + 1, cz - f + 2, BlockFace.SOUTH);
        b.chest(cx + 2, y + 1, cz - f + 2, BlockFace.SOUTH);
        b.lectern(cx, y + 1, cz + f - 3, BlockFace.NORTH);
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (f - 6)), y + 1, cz + (int) Math.round(Math.sin(a) * (f - 6)));
        }
    }

    private static BlockFace rotate(BlockFace f) {
        return switch (f) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            default -> BlockFace.NORTH;
        };
    }

    /** A 3x3 brick chimney with trim bands and a smoking campfire in its mouth. */
    private static void chimney(Builder b, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean core = dx == 0 && dz == 0;
                for (int yy = 1; yy <= 14; yy++) {
                    if (yy == 14) {
                        if (core) b.set(x, y + yy, z, Material.CAMPFIRE);
                        else b.slab(x + dx, y + yy, z + dz, false);
                    } else if (yy == 1 || yy == 7 || yy == 13) {
                        b.trim(x + dx, y + yy, z + dz);
                    } else {
                        b.wall(x + dx, y + yy, z + dz);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ silent assembly

    /**
     * A rectangular factory hall: hazard-striped walkway lines, a plated floor grid, assembly lines along both long
     * walls (machines, rail conveyors, half-built robot frames), banners between copper-trimmed basalt pilasters,
     * gantry beams with hanging lamps, a sealed blast door, an empty docking cradle and the console in the middle.
     */
    static void silentAssembly(Builder b, int cx, int y, int cz, int reach) {
        int w = Math.max(12, Math.min(22, reach - 1));
        int d = Math.max(10, w - 6);
        int top = y + 12;
        for (int x = -w; x <= w; x++) {
            for (int z = -d; z <= d; z++) {
                int X = cx + x, Z = cz + z;
                boolean edge = Math.abs(x) == w || Math.abs(z) == d;
                if (edge) {
                    if (Math.abs(x) == w && Math.abs(z) == d) b.pillar(X, y, Z, top - 1);
                    else b.wallColumn(X, Z, y, top - 1, true);
                    b.roof(X, top, Z);
                    continue;
                }
                int cheb = Math.max(Math.abs(x), Math.abs(z));
                boolean benchLine = Math.abs(z) == d - 4 && Math.abs(x) <= w - 3;
                if (cheb == 5 || cheb == 6 || benchLine) hazard(b, X, y, Z);
                else if (x % 6 == 0 && z % 6 == 0) b.floorAccent(X, y, Z);
                else if (x % 6 == 0 || z % 6 == 0) b.inlay(X, y, Z);
                else b.floor(X, y, Z);
                for (int yy = y + 1; yy < top; yy++) b.air(X, yy, Z);
                b.roof(X, top, Z);
            }
        }
        // gantry: basalt beams across the hall over each pilaster pair, an iron spine, lamps on chains
        for (int x = -w + 1; x <= w - 1; x++) b.set(cx + x, top - 1, cz, Material.IRON_BLOCK);
        for (int k = -(w / 6); k <= w / 6; k++) {
            int X = cx + k * 6;
            if (Math.abs(k * 6) >= w - 1) continue;
            for (int z = -d + 1; z <= d - 1; z++) if (z != 0) b.axis(X, top - 1, cz + z, b.p.pillar, Axis.Z);
            for (int s : new int[]{-1, 1}) {
                b.hangLight(X, top - 1, cz + s * 8, 3);
                pilaster(b, X, y, cz + s * (d - 1), top);
            }
        }
        for (int s : new int[]{-1, 1}) {
            for (int z : new int[]{-12, -6, 6, 12}) if (Math.abs(z) < d - 1) pilaster(b, cx + s * (w - 1), y, cz + z, top);
            assemblyLine(b, cx, y, cz + s * d, s, w);
        }
        // banners between the pilasters, orange and black in turn
        for (int k = -(w / 6); k < w / 6; k++) {
            int X = cx + k * 6 + 3;
            if (Math.abs(X - cx) > w - 3) continue;
            for (int s : new int[]{-1, 1}) {
                Material m = Math.floorMod(k, 2) == 0 ? b.p.banner : Material.BLACK_WALL_BANNER;
                b.banner(X, y + 8, cz + s * (d - 1), m, s > 0 ? BlockFace.NORTH : BlockFace.SOUTH);
            }
        }
        blastDoor(b, cx - w, y, cz);
        cradle(b, cx + w, y, cz);
        // the console on its dais
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int cheb = Math.max(Math.abs(x), Math.abs(z)), X = cx + x, Z = cz + z;
                if (cheb == 3) b.stairs(X, y + 1, Z, b.p.stairs, Builder.facingTo(X, Z, cx, cz), false);
                else if (cheb == 2) b.trim(X, y + 1, Z);
                else b.set(X, y + 1, Z, b.p.floor);
            }
        }
        b.altar(cx, y + 2, cz);
        for (int s : new int[]{-1, 1}) {
            b.facing(cx + s, y + 2, cz, Material.OBSERVER, s > 0 ? BlockFace.EAST : BlockFace.WEST);
            lever(b, cx + 2 * s, y + 2, cz, s > 0 ? BlockFace.EAST : BlockFace.WEST);
            b.set(cx, y + 2, cz + s, Material.DAYLIGHT_DETECTOR);
            for (int t : new int[]{-1, 1}) lit(b, cx + s, y + 2, cz + t, Material.REDSTONE_LAMP);
        }
        b.chest(cx + w - 2, y + 1, cz - 6, BlockFace.WEST);
        b.chest(cx + w - 2, y + 1, cz + 6, BlockFace.WEST);
        b.lectern(cx - 4, y + 1, cz, BlockFace.EAST);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) b.spawn(cx + sx * 12, y + 1, cz + sz * 7);
        Generators.shaft(b, cx - w + 1, y + 1, cz + 9);
    }

    /** Basalt pilaster with copper base, capital and a lit copper bulb at eye height. */
    private static void pilaster(Builder b, int x, int y, int z, int top) {
        b.trim(x, y + 1, z);
        b.pillar(x, y + 2, z, top - 2);
        lit(b, x, y + 6, z, Material.WAXED_COPPER_BULB);
        b.trim(x, top - 1, z);
    }

    /** One long-wall assembly line: machine bays against the wall, a rail conveyor bench, robots half built on it. */
    private static void assemblyLine(Builder b, int cx, int y, int wallZ, int s, int w) {
        int mz = wallZ - s, conv = wallZ - 2 * s;
        BlockFace in = s > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
        for (int x = -(w - 3); x <= w - 3; x++) {
            int X = cx + x, m = Math.floorMod(x, 6);
            b.set(X, y + 1, conv, Material.SMOOTH_STONE);
            if (m == 3) {
                b.set(X, y + 2, conv, Material.IRON_BARS);
                b.set(X, y + 3, conv, Material.IRON_BLOCK);
                b.facing(X, y + 4, conv, Material.OBSERVER, in);
                b.set(X - 1, y + 3, conv, Material.IRON_BARS);
                b.set(X + 1, y + 3, conv, Material.IRON_BARS);
            } else {
                BlockData rail = Material.RAIL.createBlockData();
                if (rail instanceof Rail r) r.setShape(Rail.Shape.EAST_WEST);
                b.set(X, y + 2, conv, rail);
            }
            if (m == 0) continue; // pilaster bay line
            switch (m) {
                case 1, 5 -> b.set(X, y + 1, mz, Material.CRAFTER);
                case 2, 4 -> {
                    b.facing(X, y + 1, mz, Material.PISTON, in);
                    b.set(X, y + 2, mz, Material.IRON_BARS);
                }
                default -> {
                    b.facing(X, y + 1, mz, Material.BLAST_FURNACE, in);
                    b.set(X, y + 2, mz, Material.WAXED_EXPOSED_COPPER_GRATE);
                }
            }
        }
        for (int e : new int[]{-1, 1}) {
            int X = cx + e * (w - 2);
            b.set(X, y + 1, conv, Material.IRON_BLOCK);
            b.set(X, y + 2, conv, Material.IRON_BLOCK);
            b.set(X, y + 3, conv, Material.WAXED_EXPOSED_COPPER_GRATE);
        }
    }

    /** Sealed blast door set into the west wall: iron frame, copper leaves, a seam and hazard stripes. */
    private static void blastDoor(Builder b, int x, int y, int cz) {
        for (int z = -3; z <= 3; z++) {
            for (int yy = 1; yy <= 9; yy++) {
                int Z = cz + z;
                if (yy == 9) hazard(b, x, y + yy, Z);
                else if (Math.abs(z) == 3 || yy == 8) b.set(x, y + yy, Z, Material.IRON_BLOCK);
                else if (z == 0) b.set(x, y + yy, Z, b.p.base);
                else if (yy == 1) hazard(b, x, y + yy, Z);
                else b.trim(x, y + yy, Z);
            }
        }
        b.set(x + 1, y + 6, cz - 4, Material.REDSTONE_LAMP);
        b.set(x + 1, y + 6, cz + 4, Material.REDSTONE_LAMP);
    }

    /** The empty docking cradle on the east wall where the last war engine was assembled. */
    private static void cradle(Builder b, int x, int y, int cz) {
        for (int s : new int[]{-1, 1}) {
            int Z = cz + 4 * s;
            for (int yy = 1; yy <= 9; yy++) b.set(x - 1, y + yy, Z, Material.IRON_BLOCK);
            b.set(x - 2, y + 9, Z, Material.IRON_BLOCK);
            b.set(x - 3, y + 9, Z, Material.IRON_BLOCK);
            b.chain(x - 3, y + 6, Z, y + 8);
            b.lantern(x - 3, y + 5, Z, b.p.light, true);
            b.facing(x - 2, y + 4, Z, Material.PISTON, BlockFace.WEST);
        }
        for (int dx = 1; dx <= 3; dx++) for (int z = -3; z <= 3; z++) hazard(b, x - dx, y, cz + z);
        for (int z = -2; z <= 2; z++) b.set(x - 1, y + 1, cz + z, Material.WAXED_EXPOSED_COPPER_GRATE);
    }
}
