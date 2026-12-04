package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * The block layout of a temporary world-boss arena, relative to its center (floor surface at dy = 0). Four styles:
 * a grassy sky island with ruined pillars and drifting satellite rocks, a copper storm wheel with lightning-rod masts,
 * a basalt caldera bowl with magma veins, and an obsidian eclipse altar with an eight-point star and lantern pillars.
 * Also knows the standing height of every floor column (for spawns and ground telegraphs) and a few anchor points.
 */
final class ArenaPlan {

    static final int NONE = Integer.MIN_VALUE;

    final String style;
    final int radius;
    /** Horizontal half-size of everything incl. decorations (for the emptiness check). */
    int extent;
    int minDy = 0, maxDy = 0;
    final Map<Long, BlockData> blocks = new LinkedHashMap<>();
    /** Relative anchor points (pillar feet, vents) as {dx, dy, dz}. */
    final List<int[]> anchors = new ArrayList<>();
    private final int[] surface;
    private final int size;
    private final SplittableRandom rnd;
    private final long seed;

    private ArenaPlan(String style, int radius, long seed) {
        this.style = style;
        this.radius = radius;
        this.seed = seed;
        this.rnd = new SplittableRandom(seed);
        this.size = 2 * radius + 5;
        this.surface = new int[size * size];
        Arrays.fill(surface, NONE);
        this.extent = radius + 2;
    }

    static ArenaPlan create(String style, long seed) {
        ArenaPlan p = switch (style) {
            case "storm_platform" -> new ArenaPlan(style, 19, seed).storm();
            case "crater" -> new ArenaPlan(style, 20, seed).crater();
            case "eclipse_altar" -> new ArenaPlan(style, 18, seed).altar();
            case "sun_court", "war_court", "twin_court" -> new ArenaPlan(style, 20, seed).court();
            case "wreck_sea", "scorched_badlands" -> new ArenaPlan(style, 22, seed).spectacle();
            default -> new ArenaPlan("sky_island", 20, seed).island();
        };
        return p;
    }

    /** Exact authored layouts also feed the offline voxel renders; SkyArena owns placement and restoration. */
    private ArenaPlan spectacle() {
        try (var in = dk.ondskabensherre.eventyr.Eventyr.get().getResource("worldboss87_arenas.json")) {
            if (in == null) throw new IllegalStateException("missing worldboss87_arenas.json");
            var plans = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            for (var row : plans.getAsJsonArray(style)) {
                var b = row.getAsJsonArray();
                int x=b.get(0).getAsInt(), y=b.get(1).getAsInt(), z=b.get(2).getAsInt();
                Material m=Material.valueOf(b.get(3).getAsString());
                if(b.get(4).getAsBoolean()) floor(x,y,z,m); else put(x,y,z,m);
            }
        } catch (java.io.IOException e) { throw new IllegalStateException("Cannot read spectacle arena",e); }
        return this;
    }

    // ------------------------------------------------------------------ access

    /** Flat duelling courts keep body tells readable and leave space to flank and jump the chain. */
    private ArenaPlan court() {
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            double r = Math.hypot(x, z);
            if (r > radius) continue;
            Material top = switch (style) {
                case "sun_court" -> r > radius - 1 || r > 8 && r < 9 ? Material.GOLD_BLOCK : Material.SMOOTH_QUARTZ;
                case "twin_court" -> x < 0 ? Material.LIGHT_BLUE_TERRACOTTA : Material.ORANGE_TERRACOTTA;
                default -> r > radius - 1 || (Math.abs(x) < 1 || Math.abs(z) < 1) ? Material.RED_NETHER_BRICKS : Material.POLISHED_BLACKSTONE_BRICKS;
            };
            floor(x, 0, z, top);
            for (int y = -1; y >= -3; y--) put(x, y, z, Material.DEEPSLATE_TILES);
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int x = (int) Math.round(Math.cos(a) * 19), z = (int) Math.round(Math.sin(a) * 19);
            for (int y = 1; y <= 4; y++) put(x, y, z, style.equals("sun_court") ? Material.QUARTZ_PILLAR : Material.CHISELED_POLISHED_BLACKSTONE);
            put(x, 5, z, style.equals("twin_court") && x < 0 ? Material.SEA_LANTERN : Material.SHROOMLIGHT);
            anchors.add(new int[]{x, 1, z});
        }
        return this;
    }

    /** Standing surface (dy of the top floor block) of a column, or {@link #NONE}. */
    int surface(int dx, int dz) {
        int ix = dx + radius + 2, iz = dz + radius + 2;
        if (ix < 0 || iz < 0 || ix >= size || iz >= size) return NONE;
        return surface[ix * size + iz];
    }

    static long pack(int dx, int dy, int dz) {
        return ((long) (dx + 1024) << 22) | ((long) (dy + 1024) << 11) | (dz + 1024);
    }

    static int ux(long p) { return (int) ((p >> 22) & 2047) - 1024; }
    static int uy(long p) { return (int) ((p >> 11) & 2047) - 1024; }
    static int uz(long p) { return (int) (p & 2047) - 1024; }

    // ------------------------------------------------------------------ writing

    private void floor(int dx, int dy, int dz, BlockData d) {
        put(dx, dy, dz, d);
        int ix = dx + radius + 2, iz = dz + radius + 2;
        if (ix >= 0 && iz >= 0 && ix < size && iz < size) surface[ix * size + iz] = Math.max(surface[ix * size + iz], dy);
    }

    private void floor(int dx, int dy, int dz, Material m) {
        floor(dx, dy, dz, m.createBlockData());
    }

    private void put(int dx, int dy, int dz, BlockData d) {
        blocks.put(pack(dx, dy, dz), d);
        minDy = Math.min(minDy, dy);
        maxDy = Math.max(maxDy, dy);
        extent = Math.max(extent, Math.max(Math.abs(dx), Math.abs(dz)) + 2);
    }

    private void put(int dx, int dy, int dz, Material m) {
        put(dx, dy, dz, m.createBlockData());
    }

    private void deco(int dx, int dy, int dz, String data) {
        if (!blocks.containsKey(pack(dx, dy, dz))) put(dx, dy, dz, Bukkit.createBlockData(data));
    }

    private boolean has(int dx, int dy, int dz) {
        return blocks.containsKey(pack(dx, dy, dz));
    }

    // ------------------------------------------------------------------ noise

    private double noise(double a, int octave) {
        // smooth periodic noise around the rim (sum of seeded sines)
        long s = seed * 31 + octave;
        double v = 0;
        for (int i = 1; i <= 3; i++) {
            double ph = ((s * (i * 7919L)) & 0xFFFF) / 65535.0 * Math.PI * 2;
            v += Math.sin(a * (i * 2 + octave) + ph) / i;
        }
        return v / 1.8;
    }

    private double hash(int x, int z, int salt) {
        long h = seed ^ (x * 73856093L) ^ (z * 19349663L) ^ (salt * 83492791L);
        h = (h ^ (h >>> 13)) * 0x5bd1e995L;
        h ^= h >>> 15;
        return (h & 0xFFFFFF) / (double) 0xFFFFFF;
    }

    private Material pick(double r, Object... weighted) {
        double total = 0;
        for (int i = 1; i < weighted.length; i += 2) total += ((Number) weighted[i]).doubleValue();
        double t = r * total;
        for (int i = 0; i < weighted.length; i += 2) {
            t -= ((Number) weighted[i + 1]).doubleValue();
            if (t <= 0) return (Material) weighted[i];
        }
        return (Material) weighted[0];
    }

    // ------------------------------------------------------------------ sky island

    private ArenaPlan island() {
        int r = radius;
        for (int dx = -r - 1; dx <= r + 1; dx++) for (int dz = -r - 1; dz <= r + 1; dz++) {
            double d = Math.sqrt(dx * dx + dz * dz);
            double edge = r - 1.5 + noise(Math.atan2(dz, dx), 1) * 2.2;
            if (d > edge) continue;
            double h = hash(dx, dz, 1);
            Material top = d < 3.2 ? (d < 1.5 ? Material.CHISELED_STONE_BRICKS : Material.MOSSY_STONE_BRICKS)
                    : h < 0.10 ? Material.MOSS_BLOCK : h < 0.15 ? Material.ROOTED_DIRT : h < 0.19 ? Material.COARSE_DIRT : Material.GRASS_BLOCK;
            floor(dx, 0, dz, top);
            put(dx, -1, dz, hash(dx, dz, 2) < 0.2 ? Material.ROOTED_DIRT : Material.DIRT);
            put(dx, -2, dz, Material.DIRT);
            double t = 1 - d / edge;
            int depth = 3 + (int) Math.round(Math.pow(Math.max(0, t), 0.75) * 12 + hash(dx, dz, 3) * 2.5);
            for (int dy = -3; dy >= -depth; dy--) {
                put(dx, dy, dz, pick(hash(dx * 3 + dy, dz, 4), Material.STONE, 60, Material.ANDESITE, 14, Material.TUFF, 10,
                        Material.COBBLESTONE, 9, Material.MOSSY_COBBLESTONE, 5, Material.COPPER_ORE, 1.2, Material.IRON_ORE, 0.8));
            }
            if (hash(dx, dz, 5) < 0.14) deco(dx, -depth - 1, dz, "minecraft:hanging_roots");
            if (top == Material.GRASS_BLOCK) {
                double f = hash(dx, dz, 6);
                if (f < 0.16) deco(dx, 1, dz, "minecraft:short_grass");
                else if (f < 0.19) deco(dx, 1, dz, "minecraft:fern");
                else if (f < 0.205) deco(dx, 1, dz, "minecraft:dandelion");
                else if (f < 0.215) deco(dx, 1, dz, "minecraft:cornflower");
                else if (f < 0.225) deco(dx, 1, dz, "minecraft:azure_bluet");
            } else if (top == Material.MOSS_BLOCK && hash(dx, dz, 7) < 0.3) deco(dx, 1, dz, "minecraft:moss_carpet");
        }
        // ruined pillars on a ring
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3 + rnd.nextDouble() * 0.3;
            int px = (int) Math.round(Math.cos(a) * 14), pz = (int) Math.round(Math.sin(a) * 14);
            if (surface(px, pz) == NONE) continue;
            int hgt = 2 + rnd.nextInt(5);
            for (int y = 1; y <= hgt; y++) {
                Material m = pick(rnd.nextDouble(), Material.STONE_BRICKS, 5, Material.MOSSY_STONE_BRICKS, 4, Material.CRACKED_STONE_BRICKS, 3);
                put(px, y, pz, m);
            }
            if (rnd.nextBoolean()) deco(px, hgt + 1, pz, "minecraft:stone_brick_slab[type=bottom]");
            anchors.add(new int[]{px, 1, pz});
        }
        // azalea shrubs
        for (int i = 0; i < 4; i++) {
            int x = rnd.nextInt(-12, 13), z = rnd.nextInt(-12, 13);
            if (Math.abs(x) < 5 && Math.abs(z) < 5) continue;
            if (surface(x, z) == 0 && !has(x, 1, z)) put(x, 1, z, rnd.nextBoolean() ? Material.FLOWERING_AZALEA : Material.AZALEA);
        }
        // drifting satellite rocks
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2 + 0.6 + rnd.nextDouble() * 0.6;
            double dist = r + 5 + rnd.nextInt(3);
            int cx = (int) Math.round(Math.cos(a) * dist), cz = (int) Math.round(Math.sin(a) * dist);
            int cy = -4 + rnd.nextInt(9);
            int rr = 2 + rnd.nextInt(2);
            for (int x = -rr; x <= rr; x++) for (int z = -rr; z <= rr; z++) for (int y = -rr; y <= 0; y++) {
                double dd = Math.sqrt(x * x + z * z) + Math.abs(y) * 0.9;
                if (dd > rr + 0.3) continue;
                put(cx + x, cy + y, cz + z, y == 0 ? Material.GRASS_BLOCK : pick(hash(x, z, y), Material.STONE, 3, Material.MOSSY_COBBLESTONE, 1));
            }
        }
        return this;
    }

    // ------------------------------------------------------------------ storm wheel

    private ArenaPlan storm() {
        int r = radius;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > r + 0.4) continue;
            double a = Math.toDegrees(Math.atan2(dz, dx));
            double spoke = Math.abs(((a % 45) + 45) % 45 - 22.5);
            Material m;
            if (d >= 16.5) m = Material.WAXED_OXIDIZED_CUT_COPPER;
            else if (d >= 15.5) m = Material.WAXED_OXIDIZED_COPPER;
            else if (d < 2.5) m = Material.WAXED_CHISELED_COPPER;
            else if (d < 4.5) m = Material.WAXED_COPPER_GRATE;
            else if (spoke > 19.5) m = Material.WAXED_CUT_COPPER;
            else m = ((dx + dz) & 1) == 0 ? Material.POLISHED_DEEPSLATE : Material.DEEPSLATE_TILES;
            floor(dx, 0, dz, m);
            if (d < 18) put(dx, -1, dz, Material.POLISHED_DEEPSLATE);
            if (d < 12) put(dx, -2, dz, Material.DEEPSLATE_TILES);
            if (d < 6.5) put(dx, -3, dz, Material.WAXED_COPPER_BLOCK);
            if (d < 3) put(dx, -4, dz, Material.WAXED_OXIDIZED_COPPER);
            if (d < 1.5) put(dx, -5, dz, Material.WAXED_OXIDIZED_COPPER);
        }
        // masts with lightning rods
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 4 + i * Math.PI / 2;
            int px = (int) Math.round(Math.cos(a) * 17), pz = (int) Math.round(Math.sin(a) * 17);
            for (int y = 1; y <= 3; y++) put(px, y, pz, Material.WAXED_OXIDIZED_CUT_COPPER);
            deco(px, 4, pz, "minecraft:waxed_oxidized_lightning_rod[facing=up]");
            anchors.add(new int[]{px, 1, pz});
        }
        // hanging chains with lanterns under the spokes
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int px = (int) Math.round(Math.cos(a) * 15), pz = (int) Math.round(Math.sin(a) * 15);
            int len = 2 + (i % 3);
            for (int y = -2; y >= -1 - len; y--) deco(px, y, pz, "minecraft:iron_chain[axis=y]");
            deco(px, -2 - len, pz, "minecraft:lantern[hanging=true]");
        }
        return this;
    }

    // ------------------------------------------------------------------ caldera

    private ArenaPlan crater() {
        int r = radius;
        for (int dx = -r - 1; dx <= r + 1; dx++) for (int dz = -r - 1; dz <= r + 1; dz++) {
            double d = Math.sqrt(dx * dx + dz * dz);
            double ang = Math.atan2(dz, dx);
            double edge = r - 1 + noise(ang, 2) * 1.6;
            if (d > edge) continue;
            double t = d / edge;
            int top = -(int) Math.round(3 * (1 - t * t));
            boolean rim = d > edge - 2.2;
            if (rim) top = 1 + (hash(dx, dz, 8) < 0.45 ? 1 : 0);
            double vein = Math.abs(Math.sin(ang * 3 + noise(ang, 3) * 0.8 + d * 0.18));
            Material m;
            if (d < 2.2) m = Material.MAGMA_BLOCK;
            else if (d < 3.4) m = Material.OBSIDIAN;
            else if (!rim && vein < 0.07 && d < edge - 3) m = Material.MAGMA_BLOCK;
            else if (rim) m = pick(hash(dx, dz, 9), Material.BASALT, 4, Material.POLISHED_BASALT, 2, Material.BLACKSTONE, 2);
            else m = pick(hash(dx, dz, 10), Material.BLACKSTONE, 40, Material.SMOOTH_BASALT, 18, Material.BASALT, 22,
                        Material.CRACKED_POLISHED_BLACKSTONE_BRICKS, 8, Material.TUFF, 12);
            floor(dx, top, dz, m);
            int depth = 3 + (int) Math.round(Math.pow(Math.max(0, 1 - t), 0.7) * 10 + hash(dx, dz, 11) * 2);
            for (int dy = top - 1; dy >= top - depth; dy--) {
                put(dx, dy, dz, pick(hash(dx, dz * 5 + dy, 12), Material.BLACKSTONE, 5, Material.BASALT, 3, Material.TUFF, 2, Material.MAGMA_BLOCK, 0.4));
            }
            if (rim && hash(dx, dz, 13) < 0.12) {
                int spike = 1 + (int) (hash(dx, dz, 14) * 3);
                for (int y = 1; y <= spike; y++) put(dx, top + y, dz, Material.BASALT);
            }
            if (!rim && m != Material.MAGMA_BLOCK && hash(dx, dz, 15) < 0.025) deco(dx, top + 1, dz, "minecraft:pointed_dripstone[vertical_direction=up,thickness=tip]");
        }
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2 + Math.PI / 4;
            int px = (int) Math.round(Math.cos(a) * 10), pz = (int) Math.round(Math.sin(a) * 10);
            int s = surface(px, pz);
            if (s == NONE) continue;
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (surface(px + x, pz + z) == s) floor(px + x, s, pz + z, Material.MAGMA_BLOCK);
            anchors.add(new int[]{px, s + 1, pz});
        }
        return this;
    }

    // ------------------------------------------------------------------ eclipse altar

    private ArenaPlan altar() {
        int r = radius;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            int ax = Math.abs(dx), az = Math.abs(dz);
            double oct = Math.max(Math.max(ax, az), (ax + az) / 1.38);
            if (oct > r) continue;
            double d = Math.sqrt(dx * dx + dz * dz);
            double a = Math.toDegrees(Math.atan2(dz, dx));
            double ray = Math.abs(((a % 45) + 45) % 45 - 22.5);
            boolean onRay = ray > 22.5 - Math.toDegrees(Math.asin(Math.min(1, 0.7 / Math.max(1, d))));
            Material m;
            if (oct > r - 2) m = Material.OBSIDIAN;
            else if (onRay && d > 4.5 && d < r - 2) m = Material.CRYING_OBSIDIAN;
            else if (d >= 6 && d < 7) m = Material.GILDED_BLACKSTONE;
            else m = hash(dx, dz, 16) < 0.12 ? Material.CRACKED_POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_BLACKSTONE_BRICKS;
            floor(dx, 0, dz, m);
            if (d < 4.2) floor(dx, 1, dz, d < 1.5 ? Material.CRYING_OBSIDIAN : Material.CHISELED_POLISHED_BLACKSTONE);
            int depth = 2 + (int) Math.round(Math.max(0, 1 - oct / r) * 7);
            for (int dy = -1; dy >= -depth; dy--) put(dx, dy, dz, (dy == -1 || hash(dx, dz, dy) < 0.7) ? Material.BLACKSTONE : Material.OBSIDIAN);
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int px = (int) Math.round(Math.cos(a) * 14.5), pz = (int) Math.round(Math.sin(a) * 14.5);
            for (int y = 1; y <= 5; y++) put(px, y, pz, y == 5 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
            deco(px, 6, pz, "minecraft:soul_lantern[hanging=false]");
            anchors.add(new int[]{px, 1, pz});
            if (i % 2 == 0) {
                int ux = (int) Math.round(Math.cos(a + 0.4) * 9), uz = (int) Math.round(Math.sin(a + 0.4) * 9);
                int bottom = -2 - (int) Math.round(Math.max(0, 1 - 9.0 / r) * 7);
                for (int y = bottom - 1; y >= bottom - 3; y--) deco(ux, y, uz, "minecraft:end_rod[facing=down]");
            }
        }
        return this;
    }
}
