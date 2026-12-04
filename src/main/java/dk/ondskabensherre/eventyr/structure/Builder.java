package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Drawing helpers shared by the generators. Tracks the bounding box of everything it touches and collects the
 * chests, lecterns, spawn points and altar that the module finishes on the main thread later.
 * <p>
 * Materials come from the {@link Palette} roles. Aged blocks (cracked, mossy, snowed) and floor patches are chosen by
 * a smooth 3D value noise, so wear shows up as a few clusters (more near the ground) instead of per-block static.
 */
final class Builder {

    static final BlockFace[] CARDINAL = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    final Canvas c;
    final Random r;
    final Palette p;
    final StructureDef def;
    /** Underwater build: "air" inside the structure becomes water below sea level. */
    final boolean wet;
    final int seaLevel;
    /** Floor level of the structure (set by the module before the generator runs); aging is stronger near it. */
    int baseY;

    private final long seed;
    /** Wall blocks placed (capped), used by the weathering pass. */
    private final List<int[]> walls = new ArrayList<>();
    /** Fences, walls, panes and bars placed (capped); joined to their neighbours by {@link #connect()}. */
    private final List<int[]> joins = new ArrayList<>();
    final List<int[]> chests = new ArrayList<>();
    final List<int[]> spawns = new ArrayList<>();
    final List<int[]> lecterns = new ArrayList<>();
    int[] altar;
    int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
    int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

    Builder(Canvas c, Random r, StructureDef def, boolean wet, int seaLevel) {
        this.c = c;
        this.r = r;
        this.def = def;
        this.p = Palette.forDef(def);
        this.wet = wet;
        this.seaLevel = seaLevel;
        this.seed = r.nextLong();
    }

    // ------------------------------------------------------------------ primitives

    void set(int x, int y, int z, BlockData d) {
        if (!c.contains(x, y, z)) return;
        if (wet && d instanceof Waterlogged w && y <= seaLevel) w.setWaterlogged(true);
        c.set(x, y, z, d);
        if (joins.size() < 6000 && joinKind(d.getMaterial()) != 0) joins.add(new int[]{x, y, z});
        if (x < minX) minX = x;
        if (y < minY) minY = y;
        if (z < minZ) minZ = z;
        if (x > maxX) maxX = x;
        if (y > maxY) maxY = y;
        if (z > maxZ) maxZ = z;
    }

    void set(int x, int y, int z, Material m) {
        set(x, y, z, m.createBlockData());
    }

    /** Empty space: air, or water for underwater builds. */
    void air(int x, int y, int z) {
        set(x, y, z, (wet && y <= seaLevel ? Material.WATER : Material.AIR).createBlockData());
    }

    Material type(int x, int y, int z) {
        return c.type(x, y, z);
    }

    boolean chance(double p) {
        return r.nextDouble() < p;
    }

    int between(int lo, int hi) {
        return hi <= lo ? lo : lo + r.nextInt(hi - lo + 1);
    }

    // ------------------------------------------------------------------ clustered noise

    /** Smooth value noise in [0, 1] with features about {@code scale} blocks wide; {@code salt} picks a layer. */
    double noise(double x, double y, double z, double scale, int salt) {
        x /= scale; y /= scale; z /= scale;
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        double fx = smooth(x - xi), fy = smooth(y - yi), fz = smooth(z - zi);
        double x00 = lerp(fx, lattice(xi, yi, zi, salt), lattice(xi + 1, yi, zi, salt));
        double x10 = lerp(fx, lattice(xi, yi + 1, zi, salt), lattice(xi + 1, yi + 1, zi, salt));
        double x01 = lerp(fx, lattice(xi, yi, zi + 1, salt), lattice(xi + 1, yi, zi + 1, salt));
        double x11 = lerp(fx, lattice(xi, yi + 1, zi + 1, salt), lattice(xi + 1, yi + 1, zi + 1, salt));
        return lerp(fz, lerp(fy, x00, x10), lerp(fy, x01, x11));
    }

    private double lattice(int x, int y, int z, int salt) {
        long h = seed + salt * 0x632BE59BD9B4E019L;
        h ^= x * 0x9E3779B97F4A7C15L;
        h = Long.rotateLeft(h, 27) ^ y * 0xC2B2AE3D27D4EB4FL;
        h = Long.rotateLeft(h, 31) ^ z * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 29;
        return (h >>> 11) * 0x1.0p-53;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double t, double a, double b) {
        return a + (b - a) * t;
    }

    /** Noise threshold that leaves about {@code share} of all blocks above it (measured for the noise above). */
    static double threshold(double share) {
        double[][] t = {{0.0, 1.01}, {0.01, 0.907}, {0.02, 0.866}, {0.03, 0.84}, {0.05, 0.803}, {0.10, 0.744},
                {0.15, 0.702}, {0.20, 0.668}, {0.30, 0.609}, {0.40, 0.555}, {0.50, 0.501}, {1.0, 0.0}};
        if (share <= 0) return 1.01;
        for (int i = 1; i < t.length; i++) {
            if (share <= t[i][0]) {
                double k = (share - t[i - 1][0]) / (t[i][0] - t[i - 1][0]);
                return t[i - 1][1] + (t[i][1] - t[i - 1][1]) * k;
            }
        }
        return 0;
    }

    /** True where a cluster of the given share covers (x, y, z). */
    boolean cluster(int x, int y, int z, double share, double scale, int salt) {
        return share > 0 && noise(x, y, z, scale, salt) > threshold(share);
    }

    private Material pickClustered(Material[] options, int x, int y, int z, int salt) {
        if (options.length == 1) return options[0];
        int i = (int) (noise(x, y, z, 7, salt) * options.length * 1.6 - options.length * 0.3);
        return options[Math.max(0, Math.min(options.length - 1, i))];
    }

    // ------------------------------------------------------------------ palette roles

    /** Main wall block, aged in clusters (twice as likely in the bottom three courses). */
    void wall(int x, int y, int z) {
        double share = p.age;
        int above = y - baseY;
        if (above <= 3) share *= 1.0 + (4 - Math.max(1, above)) * 0.45;
        Material m = p.aged.length > 0 && cluster(x, y, z, share, 3.2, 1) ? pickClustered(p.aged, x, y, z, 2) : p.wall;
        set(x, y, z, m);
        if (walls.size() < 6000) walls.add(new int[]{x, y, z});
    }

    /** Base course (plinth) of a wall. */
    void base(int x, int y, int z) {
        set(x, y, z, p.base);
    }

    /** Edge / cornice block. */
    void trim(int x, int y, int z) {
        set(x, y, z, p.trim);
    }

    /** A wall column: base course at the bottom, trim on top (if {@code cap}), main wall between. */
    void wallColumn(int x, int z, int yFrom, int yTo, boolean cap) {
        for (int y = yFrom; y <= yTo; y++) {
            if (y == yFrom) base(x, y, z);
            else if (cap && y == yTo) trim(x, y, z);
            else wall(x, y, z);
        }
    }

    /** Plain floor with clustered patches (moss, sand, sculk...). */
    void floor(int x, int y, int z) {
        boolean patch = p.patchRate > 0 && cluster(x, y, z, p.patchRate, 2.6, 3);
        set(x, y, z, patch ? pickClustered(p.patch, x, y, z, 4) : p.floor);
    }

    void inlay(int x, int y, int z) {
        set(x, y, z, p.inlay);
    }

    void floorAccent(int x, int y, int z) {
        set(x, y, z, p.floorAccent);
    }

    /** Floor block by pattern role: 0 floor (with patches), 1 inlay, 2 accent. */
    void pave(int x, int y, int z, int role) {
        switch (role) {
            case 1 -> inlay(x, y, z);
            case 2 -> floorAccent(x, y, z);
            default -> floor(x, y, z);
        }
    }

    void roof(int x, int y, int z) {
        set(x, y, z, p.roof);
    }

    void stairs(int x, int y, int z, BlockFace facing, boolean top) {
        stairs(x, y, z, p.stairs, facing, top);
    }

    void stairs(int x, int y, int z, Material m, BlockFace facing, boolean top) {
        BlockData d = m.createBlockData();
        if (d instanceof Stairs s) {
            s.setFacing(facing);
            s.setHalf(top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        }
        set(x, y, z, d);
    }

    void slab(int x, int y, int z, boolean top) {
        slab(x, y, z, p.slab, top);
    }

    void slab(int x, int y, int z, Material m, boolean top) {
        BlockData d = m.createBlockData();
        if (d instanceof Slab s) s.setType(top ? Slab.Type.TOP : Slab.Type.BOTTOM);
        set(x, y, z, d);
    }

    void light(int x, int y, int z, boolean hanging) {
        lantern(x, y, z, p.light, hanging);
    }

    void lantern(int x, int y, int z, Material m, boolean hanging) {
        BlockData d = m.createBlockData();
        if (d instanceof Lantern l) l.setHanging(hanging);
        set(x, y, z, d);
    }

    /** Lantern hanging {@code len} chain links below the ceiling block at {@code ceilY} (chain on the ceiling side). */
    void hangLight(int x, int ceilY, int z, int len) {
        for (int k = 1; k <= len; k++) axis(x, ceilY - k, z, p.chain, Axis.Y);
        light(x, ceilY - len - 1, z, true);
    }

    /** Vertical chain from y1 to y2 inclusive. */
    void chain(int x, int y1, int z, int y2) {
        for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) axis(x, y, z, p.chain, Axis.Y);
    }

    /** Any orientable block (logs, pillars, chains) along an axis. */
    void axis(int x, int y, int z, Material m, Axis axis) {
        BlockData d = m.createBlockData();
        if (d instanceof Orientable o && o.getAxes().contains(axis)) o.setAxis(axis);
        set(x, y, z, d);
    }

    /** Any directional block facing {@code f}. */
    void facing(int x, int y, int z, Material m, BlockFace f) {
        BlockData d = m.createBlockData();
        if (d instanceof Directional dir && dir.getFaces().contains(f)) dir.setFacing(f);
        else if (d instanceof Rotatable rot) rot.setRotation(f);
        set(x, y, z, d);
    }

    /** A wall banner of the palette colour (or {@code m}) hanging on the block behind it, facing {@code f}. */
    void banner(int x, int y, int z, BlockFace f) {
        banner(x, y, z, p.banner, f);
    }

    void banner(int x, int y, int z, Material m, BlockFace f) {
        if (wet && y <= seaLevel) return;
        facing(x, y, z, m, f);
    }

    /** A fire bowl: campfire, or a sea lantern for underwater builds (fire would go out). */
    void brazier(int x, int y, int z) {
        set(x, y, z, wet ? Material.SEA_LANTERN : p.brazier);
    }

    void decor(int x, int y, int z) {
        Material m = p.decor[r.nextInt(p.decor.length)];
        boolean needsWater = m == Material.SEAGRASS || m == Material.SEA_PICKLE;
        if (needsWater && !(wet && y <= seaLevel)) return;
        if (m == Material.IRON_CHAIN) {
            axis(x, y, z, m, Axis.Y);
            return;
        }
        set(x, y, z, m);
    }

    /** One piece of furniture from {@code options}, waterlogged where possible underwater. */
    void furniture(int x, int y, int z, Material... options) {
        Material m = options[r.nextInt(options.length)];
        if (m == Material.DECORATED_POT || m == Material.FLOWER_POT || m.name().startsWith("POTTED_")) {
            set(x, y, z, m);
            return;
        }
        BlockData d = m.createBlockData();
        if (d instanceof Directional dir) dir.setFacing(CARDINAL[r.nextInt(4)]);
        set(x, y, z, d);
    }

    /**
     * Age pass over the placed walls: vines on damp palettes, snow caps on cold ones, sand drifts in the desert,
     * cobwebs in buried rooms. Each sample spreads to its neighbours, so the touches come in small groups.
     */
    void weather(boolean buried) {
        if (walls.isEmpty()) return;
        String id = p.id;
        int samples = Math.min(walls.size() / 12, 40);
        for (int i = 0; i < samples; i++) {
            int[] w = walls.get(r.nextInt(walls.size()));
            for (int k = 0; k < 3; k++) {
                int x = w[0] + (k == 0 ? 0 : between(-1, 1)), y = w[1] - (k == 0 ? 0 : r.nextInt(2)), z = w[2] + (k == 0 ? 0 : between(-1, 1));
                if (!c.contains(x, y, z) || !isWall(type(x, y, z))) continue;
                switch (id) {
                    case "mossy", "mud" -> {
                        if (!buried && !wet) vine(x, y, z);
                    }
                    case "ice" -> {
                        if (type(x, y + 1, z).isAir() && !wet) set(x, y + 1, z, Material.SNOW);
                    }
                    case "sandstone" -> {
                        BlockFace f = CARDINAL[r.nextInt(4)];
                        int sx = x + f.getModX(), sz = z + f.getModZ();
                        if (!buried && type(sx, y, sz).isAir() && solidGround(type(sx, y - 1, sz))) set(sx, y, sz, Material.SAND);
                    }
                    case "stone", "deepslate" -> {
                        if (buried) {
                            BlockFace f = CARDINAL[r.nextInt(4)];
                            int sx = x + f.getModX(), sz = z + f.getModZ();
                            if (type(sx, y, sz).isAir() && !type(sx, y + 1, sz).isAir()) set(sx, y, sz, Material.COBWEB);
                        } else if (!wet && chance(0.5)) {
                            vine(x, y, z);
                        }
                    }
                    default -> { }
                }
            }
        }
    }

    private boolean isWall(Material m) {
        if (m == p.wall) return true;
        for (Material w : p.aged) if (w == m) return true;
        return false;
    }

    /** Vines hanging from the outside face of a wall block, 1–3 long. */
    private void vine(int x, int y, int z) {
        BlockFace f = CARDINAL[r.nextInt(4)];
        int vx = x + f.getModX(), vz = z + f.getModZ();
        for (int k = 0; k < 1 + r.nextInt(3); k++) {
            if (!type(vx, y - k, vz).isAir() || !solidGround(type(x, y - k, z))) break;
            BlockData d = Material.VINE.createBlockData();
            if (d instanceof MultipleFacing mf) mf.setFace(f.getOppositeFace(), true);
            set(vx, y - k, vz, d);
        }
    }

    // ------------------------------------------------------------------ connections

    /** 1 fence, 2 wall, 3 pane or bars, 0 anything else. */
    private static int joinKind(Material m) {
        String n = m.name();
        if (n.endsWith("_FENCE")) return 1;
        if (n.endsWith("_WALL") && !n.endsWith("_WALL_BANNER") && !n.endsWith("_WALL_SIGN") && !n.endsWith("_WALL_HANGING_SIGN")
                && !n.endsWith("_WALL_HEAD") && !n.endsWith("_WALL_SKULL") && !n.endsWith("_WALL_FAN") && !n.endsWith("_WALL_TORCH")) return 2;
        if (n.endsWith("_PANE") || n.endsWith("_BARS")) return 3;
        return 0;
    }

    private boolean joinsTo(int kind, Material n) {
        int k = joinKind(n);
        if (k != 0) return k == kind || (kind != 1 && k != 1);
        if (kind == 1 && n.name().endsWith("_FENCE_GATE")) return true;
        return n.isOccluding();
    }

    /**
     * Joins every fence, wall, pane and bar to its neighbours, like the game does when a player places them (world
     * generation sets blocks without neighbour updates, which would leave lone posts).
     */
    void connect() {
        for (int[] j : joins) {
            int x = j[0], y = j[1], z = j[2];
            Material m = type(x, y, z);
            int kind = joinKind(m);
            if (kind == 0) continue;
            BlockData d = m.createBlockData();
            boolean n = joinsTo(kind, type(x, y, z - 1)), s = joinsTo(kind, type(x, y, z + 1));
            boolean e = joinsTo(kind, type(x + 1, y, z)), w = joinsTo(kind, type(x - 1, y, z));
            if (d instanceof Wall wall) {
                wall.setHeight(BlockFace.NORTH, n ? Wall.Height.LOW : Wall.Height.NONE);
                wall.setHeight(BlockFace.SOUTH, s ? Wall.Height.LOW : Wall.Height.NONE);
                wall.setHeight(BlockFace.EAST, e ? Wall.Height.LOW : Wall.Height.NONE);
                wall.setHeight(BlockFace.WEST, w ? Wall.Height.LOW : Wall.Height.NONE);
                boolean straight = (n && s && !e && !w) || (e && w && !n && !s);
                wall.setUp(!straight || !type(x, y + 1, z).isAir());
            } else if (d instanceof MultipleFacing mf) {
                mf.setFace(BlockFace.NORTH, n);
                mf.setFace(BlockFace.SOUTH, s);
                mf.setFace(BlockFace.EAST, e);
                mf.setFace(BlockFace.WEST, w);
            } else {
                continue;
            }
            if (d instanceof Waterlogged wl) wl.setWaterlogged(type(x, y, z) == m && wet && y <= seaLevel);
            c.set(x, y, z, d);
        }
    }

    // ------------------------------------------------------------------ shapes

    /** A walled room: floor, four walls (base course, gaps with {@code decay}), optional ceiling, cleared inside. */
    void room(int x1, int y1, int z1, int x2, int y2, int z2, double decay, boolean ceiling) {
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                boolean edge = x == x1 || x == x2 || z == z1 || z == z2;
                boolean corner = (x == x1 || x == x2) && (z == z1 || z == z2);
                if (edge) base(x, y1, z);
                else floor(x, y1, z);
                for (int y = y1 + 1; y < y2; y++) {
                    if (corner) set(x, y, z, p.pillar);
                    else if (edge && !chance(decay)) {
                        if (y == y2 - 1 && y2 - y1 > 4) trim(x, y, z);
                        else wall(x, y, z);
                    } else air(x, y, z);
                }
                if (ceiling) roof(x, y2, z);
            }
        }
    }

    /** Solid column under (x, yTop, z) down to the ground, so nothing floats on uneven terrain. */
    void foundation(int x, int yTop, int z) {
        for (int y = yTop, n = 0; y > c.minY() && n < 24; y--, n++) {
            Material t = type(x, y, z);
            if (n > 0 && solidGround(t)) break;
            set(x, y, z, n == 0 ? p.floor : p.foundation);
        }
    }

    /** Clears terrain and plants above a footprint column. */
    void clearAbove(int x, int yFrom, int z, int height) {
        for (int y = yFrom; y < yFrom + height; y++) {
            if (!type(x, y, z).isAir()) air(x, y, z);
        }
    }

    void pillar(int x, int y1, int z, int y2) {
        for (int y = y1; y <= y2; y++) axis(x, y, z, p.pillar, Axis.Y);
    }

    /** A column with a base block, shaft and capital (trim), the way a mason would set one. */
    void column(int x, int y1, int z, int y2) {
        for (int y = y1; y <= y2; y++) {
            if (y == y1 || y == y2) trim(x, y, z);
            else axis(x, y, z, p.pillar, Axis.Y);
        }
    }

    /** Ring of radius {@code rad} (one block thick) at height y. */
    void ring(int cx, int y, int cz, double rad, Material m) {
        for (int x = (int) -Math.ceil(rad); x <= Math.ceil(rad); x++) {
            for (int z = (int) -Math.ceil(rad); z <= Math.ceil(rad); z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d <= rad + 0.5 && d > rad - 0.5) set(cx + x, y, cz + z, m);
            }
        }
    }

    // ------------------------------------------------------------------ special points

    void chest(int x, int y, int z, BlockFace facing) {
        if (!c.contains(x, y, z)) return;   // outside the region the block is not placed: never record a real chest there
        BlockData d = Material.CHEST.createBlockData();
        if (d instanceof Directional dir) dir.setFacing(facing);
        set(x, y, z, d);
        if (def.loot_table != null) chests.add(new int[]{x, y, z});
    }

    void spawn(int x, int y, int z) {
        if (!c.contains(x, y, z)) return;
        if (def.mobs != null && !def.mobs.isEmpty()) spawns.add(new int[]{x, y, z});
    }

    void lectern(int x, int y, int z, BlockFace facing) {
        if (def.quest_lectern == null || !c.contains(x, y, z)) return;
        BlockData d = Material.LECTERN.createBlockData();
        if (d instanceof Directional dir) dir.setFacing(facing);
        set(x, y, z, d);
        lecterns.add(new int[]{x, y, z});
    }

    /** Lodestone on a dais; registered with the boss module once loaded. The two blocks above are kept clear. */
    void altar(int x, int y, int z) {
        set(x, y, z, Material.LODESTONE);
        air(x, y + 1, z);
        air(x, y + 2, z);
        altar = new int[]{x, y, z};
    }

    static boolean solidGround(Material m) {
        if (!m.isSolid() || m.isAir()) return false;
        String n = m.name();
        return !n.endsWith("_LEAVES") && !n.endsWith("_LOG") && !n.endsWith("_WOOD") && !n.endsWith("_STEM")
                && !n.endsWith("_HYPHAE") && m != Material.MUSHROOM_STEM && m != Material.BROWN_MUSHROOM_BLOCK
                && m != Material.RED_MUSHROOM_BLOCK && m != Material.BAMBOO && m != Material.CACTUS
                && m != Material.PUMPKIN && m != Material.MELON;
    }

    static BlockFace facingTo(int fromX, int fromZ, int toX, int toZ) {
        int dx = toX - fromX, dz = toZ - fromZ;
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? BlockFace.EAST : BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }
}
