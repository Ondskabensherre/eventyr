package dk.ondskabensherre.eventyr.colosseum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The Colosseum as a pure function of position: {@link #at(int, int, int)} returns the block that belongs at a spot
 * relative to the arena centre (null = not part of the arena, {@link #AIR} = must be air). Building, repairing after a
 * run and the barrier dome are all derived from it, so the arena can always be restored exactly.
 *
 * Layout (d = horizontal distance from the centre, ry = height above the floor):
 * floor d &lt; 30.5 (sand with quartz/blackstone rings, gilded spokes, froglights), interior air up to a domed ceiling,
 * the Herald's Brazier on a dais in the middle, 8 summoning sigils at d 26, the Descend sigil east at d 27.5, a rim
 * wall to 32.5 with 16 quartz columns (fire braziers and lanterns on top) and banners, 6 tiers of seats to 44.5, an
 * outer crenellated wall, a floating island underneath and 6 small satellite islands.
 */
final class ArenaShape {

    static final double INNER = 30.5;
    static final double WALL_OUT = 32.5;
    static final double STANDS_OUT = 44.5;
    static final double OUTER_WALL = 46.0;
    static final double ISLAND_R = 47.0;
    static final double GATE_RING = 26.0;
    static final int GATES = 8;
    static final double COL_D = 32.2;
    static final double COL_R = 1.25;
    static final int COLUMNS = 16;
    static final double DESCEND_D = 27.5;
    static final int TOP = 26;
    static final int BOTTOM = -32;

    final World world;
    final int cx, cz, floor;
    final int gx, gy, gz;

    final BlockData AIR = Material.AIR.createBlockData();
    private final Map<Long, BlockData> features = new HashMap<>();
    private final List<Island> islands = new ArrayList<>();
    private final long seed;
    private int[] shell;

    record Island(int x, int z, int top, double r) {}

    /** A box of positions relative to the centre (inclusive). */
    record Box(int x0, int x1, int y0, int y1, int z0, int z1) {
    }

    ArenaShape(World world, int cx, int floor, int cz, int gx, int gy, int gz) {
        this.world = world;
        this.cx = cx;
        this.cz = cz;
        this.floor = floor;
        this.gx = gx;
        this.gy = gy;
        this.gz = gz;
        this.seed = (cx * 73856093L) ^ (cz * 19349663L) ^ world.getSeed();
        buildFeatures();
        buildIslands();
    }

    // ------------------------------------------------------------------ geometry queries

    static int ceiling(double d) {
        double f = Math.max(0, 1 - (d / INNER) * (d / INNER));
        return (int) (14 + 10 * Math.sqrt(f));
    }

    static boolean interiorRel(double d, int ry) {
        return d < INNER && ry >= 1 && ry <= ceiling(d);
    }

    /** True if the location is inside the fighting volume (floor to dome). */
    boolean inInterior(Location l) {
        if (l.getWorld() != world) return false;
        double dx = l.getX() - (cx + 0.5), dz = l.getZ() - (cz + 0.5);
        double d = Math.sqrt(dx * dx + dz * dz);
        double ry = l.getY() - (floor + 1);
        // lenient by design: the barrier dome is the real wall, this only catches anything that got past it
        return d < INNER + 0.8 && ry >= -0.6 && ry <= ceiling(Math.min(d, INNER - 0.01)) + 1.2;
    }

    /** True if standing on the arena floor (used to pick the party). */
    boolean onFloor(Location l) {
        if (l.getWorld() != world) return false;
        double dx = l.getX() - (cx + 0.5), dz = l.getZ() - (cz + 0.5);
        double ry = l.getY() - (floor + 1);
        return dx * dx + dz * dz < INNER * INNER && ry >= -0.6 && ry <= 5;
    }

    /** The whole arena including stands (outsiders are removed from here during a run). */
    boolean inArena(Location l) {
        if (l.getWorld() != world) return false;
        double dx = l.getX() - (cx + 0.5), dz = l.getZ() - (cz + 0.5);
        double ry = l.getY() - floor;
        return dx * dx + dz * dz < (ISLAND_R + 1) * (ISLAND_R + 1) && ry >= BOTTOM - 2 && ry <= 42;
    }

    /** Blocks here are never changed by players or explosions (arena, islands and the ground gate). */
    boolean protects(Location l) {
        if (l.getWorld() != world) return false;
        if (Math.abs(l.getBlockX() - gx) <= 6 && Math.abs(l.getBlockZ() - gz) <= 6 && l.getBlockY() >= gy - 16 && l.getBlockY() <= gy + 9) return true;
        double dx = l.getX() - (cx + 0.5), dz = l.getZ() - (cz + 0.5);
        double ry = l.getY() - floor;
        return dx * dx + dz * dz < 76 * 76 && ry >= -45 && ry <= 42;
    }

    Location center() {
        return new Location(world, cx + 0.5, floor + 1, cz + 0.5);
    }

    /** Where players arrive on the arena floor (east side, facing the brazier). */
    Location arrival() {
        return new Location(world, cx + 23.5, floor + 1, cz + 0.5, 90f, 0f);
    }

    /** Where spectators watch a run from: the fourth tier of seats, east side. */
    Location spectatorSpot() {
        return new Location(world, cx + 40.5, floor + 8, cz + 0.5, 90f, 10f);
    }

    /** True for spots spectators may not be in during a run (the ring and the lower seats). */
    boolean tooClose(Location l, double minDistance) {
        if (l.getWorld() != world) return false;
        double ry = l.getY() - floor;
        return ry > -2 && ry < 30 && (distance(l) < minDistance || inInterior(l));
    }

    Location descendPad() {
        return new Location(world, cx + DESCEND_D + 0.5, floor + 1, cz + 0.5);
    }

    /** Where players stand after leaving (on the ground gate platform, facing the arch). */
    Location gateSpot() {
        return new Location(world, gx + 2.5, gy + 1, gz + 0.5, 90f, 0f);
    }

    Location gateBlock() {
        return new Location(world, gx + 0.5, gy + 1, gz + 0.5);
    }

    /** Summoning sigil {@code i} (0-7) on the floor, at the height enemies spawn. */
    Location sigil(int i) {
        double a = Math.toRadians(22.5 + 45 * i);
        return new Location(world, cx + 0.5 + Math.cos(a) * GATE_RING, floor + 1, cz + 0.5 + Math.sin(a) * GATE_RING);
    }

    /** A random spot on the open floor at most {@code maxD} from the centre and at least 4 from it. */
    Location randomFloor(double maxD) {
        Random r = new Random();
        double a = r.nextDouble() * Math.PI * 2, d = 4 + r.nextDouble() * Math.max(0, maxD - 4);
        return new Location(world, cx + 0.5 + Math.cos(a) * d, floor + 1, cz + 0.5 + Math.sin(a) * d);
    }

    double distance(Location l) {
        double dx = l.getX() - (cx + 0.5), dz = l.getZ() - (cz + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    // ------------------------------------------------------------------ regions

    /** Everything that is built: main body, satellites and the ground gate (relative to the arena centre). */
    List<Box> buildBoxes() {
        List<Box> out = new ArrayList<>();
        int r = (int) Math.ceil(ISLAND_R);
        out.add(new Box(-r, r, BOTTOM, TOP, -r, r));
        for (Island is : islands) {
            int ir = (int) Math.ceil(is.r) + 2;
            out.add(new Box(is.x - ir, is.x + ir, is.top - (int) (is.r * 2.2) - 4, is.top + 4, is.z - ir, is.z + ir));
        }
        out.add(gateBox());
        return out;
    }

    /** The fighting volume (repaired after every run). */
    Box interiorBox() {
        int r = (int) Math.ceil(WALL_OUT);
        return new Box(-r, r, 0, TOP, -r, r);
    }

    Box gateBox() {
        int ox = gx - cx, oz = gz - cz, oy = gy - floor;
        return new Box(ox - 6, ox + 6, oy - 16, oy + 9, oz - 6, oz + 6);
    }

    /** Block positions of the barrier dome, packed with {@link #pack}. */
    int[] shell() {
        if (shell != null) return shell;
        List<Integer> list = new ArrayList<>();
        int r = (int) Math.ceil(INNER) + 1;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int ry = 1; ry <= TOP; ry++) {
                    if (interior(dx, ry, dz)) continue;
                    if (!(interior(dx + 1, ry, dz) || interior(dx - 1, ry, dz) || interior(dx, ry + 1, dz) || interior(dx, ry - 1, dz)
                            || interior(dx, ry, dz + 1) || interior(dx, ry, dz - 1))) continue;
                    BlockData b = at(dx, ry, dz);
                    if (b == null || b.getMaterial() == Material.AIR) list.add(pack(dx, ry, dz));
                }
            }
        }
        shell = list.stream().mapToInt(Integer::intValue).toArray();
        return shell;
    }

    private static boolean interior(int dx, int ry, int dz) {
        return interiorRel(Math.sqrt(dx * dx + dz * dz), ry);
    }

    static int pack(int dx, int ry, int dz) {
        return ((dx + 512) << 20) | ((ry + 512) << 10) | (dz + 512);
    }

    static int unpackX(int p) { return ((p >> 20) & 1023) - 512; }
    static int unpackY(int p) { return ((p >> 10) & 1023) - 512; }
    static int unpackZ(int p) { return (p & 1023) - 512; }

    // ------------------------------------------------------------------ the shape

    /** The block at a position relative to the centre: null = not ours, AIR = must be air. */
    BlockData at(int dx, int ry, int dz) {
        BlockData f = features.get(key(dx, ry, dz));
        if (f != null) return f;
        int ox = gx - cx, oz = gz - cz;
        if (Math.abs(dx - ox) <= 6 && Math.abs(dz - oz) <= 6 && ry <= 9 + (gy - floor) && ry >= gy - floor - 16) return gate(dx - ox, ry - (gy - floor), dz - oz);
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d >= ISLAND_R) return satellite(dx, ry, dz);
        if (ry < 0) return underside(dx, ry, dz, d);
        if (ry > TOP) return null;
        if (d < INNER) return ry == 0 ? floor(dx, dz, d) : AIR;
        if (d < WALL_OUT) {
            if (ry <= 2) return b(Material.POLISHED_BLACKSTONE_BRICKS);
            if (ry == 3) return b(Material.GILDED_BLACKSTONE);
            return AIR;
        }
        if (d < STANDS_OUT) {
            int k = (int) ((d - WALL_OUT) / 2);
            int top = 4 + k;
            if (ry < top) return b(Material.STONE_BRICKS);
            if (ry == top) return ((d - WALL_OUT) % 2) < 1 ? stairs(dx, dz) : b(Material.SMOOTH_QUARTZ);
            return ry <= TOP ? AIR : null;
        }
        if (d < OUTER_WALL) {
            if (ry <= 10) return b(Material.STONE_BRICKS);
            if (ry <= 12) return b(ry == 12 ? Material.GILDED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS);
            if (ry == 13) {
                double deg = Math.toDegrees(Math.atan2(dz, dx)) + 360;
                return ((int) (deg / 5)) % 2 == 0 ? b(Material.POLISHED_BLACKSTONE_BRICKS) : AIR;
            }
            return null;
        }
        return null;
    }

    private BlockData floor(int dx, int dz, double d) {
        if (d < 2.5) return b(Material.POLISHED_BLACKSTONE);
        if (d < 6) {
            if (Math.abs(d - 5.5) < 0.5) return b(Material.CHISELED_QUARTZ_BLOCK);
            return ((dx + dz) & 1) == 0 ? b(Material.QUARTZ_BRICKS) : b(Material.SMOOTH_QUARTZ);
        }
        if (d >= 29) return b(Material.POLISHED_BLACKSTONE);
        for (double ring : new double[]{12, 20}) {
            if (Math.abs(d - ring) < 0.55) {
                double deg = Math.toDegrees(Math.atan2(dz, dx)) + 360;
                double off = deg % 30;
                double arc = Math.min(off, 30 - off) * Math.PI / 180 * d;
                return arc < 0.6 ? b(Material.OCHRE_FROGLIGHT) : b(Material.POLISHED_BLACKSTONE_BRICKS);
            }
        }
        double a = Math.atan2(dz, dx);
        double spoke = Math.round(a / (Math.PI / 4)) * (Math.PI / 4);
        if (Math.abs(Math.sin(a - spoke)) * d < 0.55) return b(Material.GILDED_BLACKSTONE);
        int h = hash(dx, 0, dz) % 100;
        return h < 80 ? b(Material.SMOOTH_SANDSTONE) : h < 92 ? b(Material.SANDSTONE) : b(Material.CUT_SANDSTONE);
    }

    private BlockData underside(int dx, int ry, int dz, double d) {
        double f = Math.max(0, 1 - (d / ISLAND_R) * (d / ISLAND_R));
        double depth = 3 + 24 * Math.pow(f, 1.2) + noise(dx, dz) * 4 * Math.min(1, f * 3);
        int down = -ry;
        if (down > depth) return null;
        if (down == 1) return d > STANDS_OUT && hash(dx, ry, dz) % 3 == 0 ? b(Material.MOSSY_STONE_BRICKS) : b(Material.STONE_BRICKS);
        if (down >= depth - 1) return b(Material.COBBLED_DEEPSLATE);
        int h = hash(dx, ry, dz) % 1000;
        if (h < 8) return b(Material.GOLD_ORE);
        if (h < 12) return b(Material.AMETHYST_BLOCK);
        double frac = down / Math.max(1, depth);
        if (d > ISLAND_R - 3 && down <= 4 && h < 300) return b(Material.MOSS_BLOCK);
        if (frac > 0.6) return h < 450 ? b(Material.DEEPSLATE) : h < 750 ? b(Material.TUFF) : b(Material.COBBLED_DEEPSLATE);
        return h < 500 ? b(Material.STONE) : h < 700 ? b(Material.ANDESITE) : h < 850 ? b(Material.TUFF) : b(Material.COBBLED_DEEPSLATE);
    }

    private BlockData satellite(int dx, int ry, int dz) {
        for (Island is : islands) {
            double di = Math.hypot(dx - is.x, dz - is.z);
            if (di >= is.r) continue;
            double f2 = 1 - (di / is.r) * (di / is.r);
            int depth = (int) (is.r * 2.0 * Math.pow(f2, 0.8) + noise(dx, dz) * 2) + 1;
            int down = is.top - ry;
            if (down < 0 || down > depth) return null;
            if (down == 0) return hash(dx, ry, dz) % 4 == 0 ? b(Material.MOSS_BLOCK) : b(Material.GRASS_BLOCK);
            if (down <= 2) return b(Material.DIRT);
            return hash(dx, ry, dz) % 5 == 0 ? b(Material.ANDESITE) : b(Material.STONE);
        }
        return null;
    }

    /** The ground gate, relative to the gate column (gy = ground). */
    private BlockData gate(int x, int y, int z) {
        boolean plat = Math.abs(x) <= 5 && Math.abs(z) <= 5;
        if (y < 0) return plat ? (y == -1 ? b(Material.STONE_BRICKS) : null) : null;
        if (y == 0) {
            if (!plat) return null;
            if (Math.abs(x) <= 1 && Math.abs(z) <= 1) return b(Material.GOLD_BLOCK);
            if (Math.abs(x) == 5 || Math.abs(z) == 5) return b(Material.GILDED_BLACKSTONE);
            return ((x + z) & 1) == 0 ? b(Material.POLISHED_BLACKSTONE_BRICKS) : b(Material.POLISHED_BLACKSTONE);
        }
        if (x == 0 && z == 0) {
            if (y == 1) return b(Material.BEACON);
            if (y == 2) return b(Material.YELLOW_STAINED_GLASS);
            return AIR;
        }
        if (x == -4 && Math.abs(z) == 3 && y <= 6) return y == 1 ? b(Material.CHISELED_POLISHED_BLACKSTONE) : y == 6 ? b(Material.CHISELED_QUARTZ_BLOCK)
                : data("minecraft:quartz_pillar[axis=y]");
        if (x == -4 && Math.abs(z) <= 3 && y == 7) return Math.abs(z) == 3 ? b(Material.GILDED_BLACKSTONE) : b(Material.CHISELED_QUARTZ_BLOCK);
        if (x == -4 && z == 0 && y == 8) return b(Material.GILDED_BLACKSTONE);
        if (Math.abs(x) == 5 && Math.abs(z) == 5) {
            if (y == 1) return b(Material.CHISELED_POLISHED_BLACKSTONE);
            if (y == 2) return b(Material.GILDED_BLACKSTONE);
            if (y == 3) return b(Material.LANTERN);
        }
        return plat && y <= 8 ? AIR : null;
    }

    private BlockData stairs(int dx, int dz) {
        String facing = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? "east" : "west") : (dz > 0 ? "south" : "north");
        return data("minecraft:quartz_stairs[facing=" + facing + ",half=bottom,shape=straight]");
    }

    // ------------------------------------------------------------------ sparse features

    private void buildFeatures() {
        // dais and brazier
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < 2.5) put(dx, 1, dz, b(Material.POLISHED_BLACKSTONE_BRICKS));
                else if (d < 3.5) put(dx, 1, dz, data("minecraft:polished_blackstone_brick_slab[type=bottom]"));
            }
        }
        put(0, 2, 0, b(Material.CHISELED_POLISHED_BLACKSTONE));
        put(0, 3, 0, b(Material.GOLD_BLOCK));
        put(0, 4, 0, brazier(false));
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                put(sx, 2, sz, b(Material.GILDED_BLACKSTONE));
                put(sx, 3, sz, b(Material.LANTERN));
            }
        }
        // summoning sigils and the descend pad
        for (int i = 0; i < GATES; i++) {
            double a = Math.toRadians(22.5 + 45 * i);
            sigilAt(Math.cos(a) * GATE_RING, Math.sin(a) * GATE_RING, Material.CRYING_OBSIDIAN, Material.CHISELED_POLISHED_BLACKSTONE);
        }
        sigilAt(DESCEND_D, 0, Material.LODESTONE, Material.GILDED_BLACKSTONE);
        // columns with braziers / lanterns
        for (int k = 0; k < COLUMNS; k++) {
            double a = Math.toRadians(k * (360.0 / COLUMNS));
            double px = Math.cos(a) * COL_D, pz = Math.sin(a) * COL_D;
            int rx = (int) Math.round(px), rz = (int) Math.round(pz);
            for (int dx = rx - 3; dx <= rx + 3; dx++) {
                for (int dz = rz - 3; dz <= rz + 3; dz++) {
                    double dd = Math.hypot(dx - px, dz - pz);
                    if (dd < COL_R + 0.45) put(dx, 13, dz, b(Material.GILDED_BLACKSTONE));
                    if (dd >= COL_R) continue;
                    put(dx, 1, dz, b(Material.POLISHED_BLACKSTONE));
                    for (int y = 2; y <= 11; y++) put(dx, y, dz, data("minecraft:quartz_pillar[axis=y]"));
                    put(dx, 12, dz, b(Material.CHISELED_QUARTZ_BLOCK));
                }
            }
            if (k % 2 == 0) {
                put(rx, 14, rz, b(Material.NETHERRACK));
                put(rx, 15, rz, b(Material.FIRE));
            } else {
                put(rx, 14, rz, b(Material.LANTERN));
            }
        }
        // banners on the rim wall (between columns) and on the outer wall
        for (int k = 0; k < COLUMNS; k++) banner(Math.toRadians(k * 22.5 + 11.25), 29.9, 3, INNER, WALL_OUT, k % 2 == 0 ? "red" : "yellow");
        for (int k = 0; k < 24; k++) banner(Math.toRadians(k * 15 + 7.5), STANDS_OUT - 0.4, 11, STANDS_OUT, OUTER_WALL, k % 2 == 0 ? "yellow" : "red");
    }

    private void sigilAt(double px, double pz, Material center, Material ring) {
        int rx = (int) Math.round(px), rz = (int) Math.round(pz);
        for (int dx = rx - 2; dx <= rx + 2; dx++) {
            for (int dz = rz - 2; dz <= rz + 2; dz++) {
                double dd = Math.hypot(dx - px, dz - pz);
                if (dx == rx && dz == rz) put(dx, 0, dz, b(center));
                else if (dd < 1.6) put(dx, 0, dz, b(ring));
            }
        }
    }

    private void banner(double a, double d, int ry, double wallIn, double wallOut, String color) {
        int x = (int) Math.round(Math.cos(a) * d), z = (int) Math.round(Math.sin(a) * d);
        // face toward the centre along the dominant axis; the block behind must be wall
        String facing;
        int bx = x, bz = z;
        if (Math.abs(x) >= Math.abs(z)) { facing = x > 0 ? "west" : "east"; bx += x > 0 ? 1 : -1; }
        else { facing = z > 0 ? "north" : "south"; bz += z > 0 ? 1 : -1; }
        double here = Math.hypot(x, z), behind = Math.hypot(bx, bz);
        if (here >= wallIn || behind < wallIn || behind >= wallOut) return;
        put(x, ry, z, data("minecraft:" + color + "_wall_banner[facing=" + facing + "]"));
    }

    private void buildIslands() {
        Random r = new Random(seed);
        int made = 0, tries = 0;
        while (made < 6 && tries++ < 60) {
            double deg = 30 + r.nextDouble() * 300; // keep the east side (light pillar) clear
            double a = Math.toRadians(deg);
            double d = 54 + r.nextDouble() * 12;
            int x = (int) Math.round(Math.cos(a) * d), z = (int) Math.round(Math.sin(a) * d);
            double rad = 4 + r.nextDouble() * 3;
            boolean clash = false;
            for (Island o : islands) if (Math.hypot(o.x - x, o.z - z) < o.r + rad + 6) clash = true;
            if (clash) continue;
            int top = -8 - r.nextInt(13);
            Island is = new Island(x, z, top, rad);
            islands.add(is);
            made++;
            if (r.nextInt(3) == 0) {
                int h = 2 + r.nextInt(3);
                for (int y = 1; y <= h; y++) put(x, top + y, z, data("minecraft:quartz_pillar[axis=y]"));
                if (h >= 4) put(x, top + h + 1, z, b(Material.LANTERN));
            } else if (r.nextBoolean()) {
                put(x, top + 1, z, b(Material.LANTERN));
            }
        }
    }

    private void put(int dx, int ry, int dz, BlockData data) {
        features.put(key(dx, ry, dz), data);
    }

    private static long key(int dx, int ry, int dz) {
        return ((long) (dx + 1024) << 32) | ((long) (ry + 1024) << 16) | (dz + 1024);
    }

    // ------------------------------------------------------------------ materials

    private final Map<Material, BlockData> cache = new HashMap<>();

    private final Map<String, BlockData> parsed = new HashMap<>();

    private BlockData b(Material m) {
        return cache.computeIfAbsent(m, Material::createBlockData);
    }

    private BlockData data(String s) {
        return parsed.computeIfAbsent(s, Bukkit::createBlockData);
    }

    BlockData brazier(boolean soul) {
        return data("minecraft:" + (soul ? "soul_campfire" : "campfire") + "[lit=true,signal_fire=false]");
    }

    Location brazierBlock() {
        return new Location(world, cx, floor + 4, cz);
    }

    private int hash(int x, int y, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return (int) (h & 0x7fffffff);
    }

    /** Smooth value noise in [-1, 1], scale ~6 blocks. */
    private double noise(int x, int z) {
        double fx = x / 6.0, fz = z / 6.0;
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        double tx = fx - x0, tz = fz - z0;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double a = lattice(x0, z0), b = lattice(x0 + 1, z0), c = lattice(x0, z0 + 1), e = lattice(x0 + 1, z0 + 1);
        return (a + (b - a) * tx) + ((c + (e - c) * tx) - (a + (b - a) * tx)) * tz;
    }

    private double lattice(int x, int z) {
        return (hash(x * 31, 7, z * 17) % 2001) / 1000.0 - 1;
    }
}
