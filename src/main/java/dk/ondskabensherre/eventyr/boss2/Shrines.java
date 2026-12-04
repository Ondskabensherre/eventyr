package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Summoning shrines for the five bosses. Tonight's structure generators place no altar, so this class finds every
 * placed Drowned Athenaeum, Gutterfang Warren, Driftstone Isles, Gearwright's Clockworks and Saltfang Hold (read from
 * the structure module's placement store by reflection) when a player comes near, builds a small shrine beside or
 * inside it (only into air, plants or open sea; never over player blocks) and registers its altar block with the boss
 * module. Built shrines are remembered in plugins/Eventyr/boss2_shrines.yml.
 */
final class Shrines {

    static final Map<String, String> STRUCTURE_BOSS = Map.of(
            "drowned_athenaeum", "kraken", "gutterfang_warren", "goblin_king", "driftstone_isles", "sky_tyrant",
            "gearwrights_clockworks", "clockwork_colossus", "saltfang_hold", "pirate_captain");

    record Site(String key, String structure, String world, int x, int y, int z, int minX, int minY, int minZ,
                int maxX, int maxY, int maxZ) {}

    private final Map<String, String> built = new LinkedHashMap<>();
    private final Set<String> failed = new HashSet<>();
    private List<Site> sites = List.of();
    private long ticks, lastScan = -100000;
    private boolean warned;

    void enable() {
        load();
        BossModule bm = BossModule.get();
        if (bm == null) return;
        for (Map.Entry<String, String> e : built.entrySet()) {
            Location l = parse(e.getValue());
            if (l != null) bm.registerAltar(l, bossOf(e.getValue()));
        }
    }

    void disable() {
        save(false);
    }

    int count() {
        return built.size();
    }

    /** Every 5 s: build the shrine of one structure near an online player, if it has none yet. */
    void tick() {
        if (++ticks % 100 != 0) return;
        if (ticks - lastScan >= 1200) {
            lastScan = ticks;
            sites = read();
        }
        for (Site s : sites) {
            if (built.containsKey(s.key()) || failed.contains(s.key())) continue;
            World w = Bukkit.getWorld(s.world());
            if (w == null || !near(w, s)) continue;
            if (!w.isChunkLoaded(s.x() >> 4, s.z() >> 4)) continue;
            Block altar = build(STRUCTURE_BOSS.get(s.structure()), w, s);
            if (altar == null) {
                failed.add(s.key());
                Eventyr.get().getLogger().info("boss2: no room for a shrine at " + s.structure() + " " + s.x() + " " + s.y() + " " + s.z());
                continue;
            }
            register(s.key(), altar, STRUCTURE_BOSS.get(s.structure()));
            return;
        }
    }

    private static boolean near(World w, Site s) {
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            if (Math.abs(l.getX() - s.x()) < 112 && Math.abs(l.getZ() - s.z()) < 112) return true;
        }
        return false;
    }

    void register(String key, Block altar, String bossId) {
        String v = altar.getWorld().getName() + ";" + altar.getX() + ";" + altar.getY() + ";" + altar.getZ() + ";" + bossId;
        built.put(key, v);
        BossModule bm = BossModule.get();
        if (bm != null) bm.registerAltar(altar.getLocation(), bossId);
        save(true);
        Eventyr.get().getLogger().info("boss2: shrine of " + bossId + " built at " + v);
    }

    // ------------------------------------------------------------------ reading placements (reflection, read only)

    private List<Site> read() {
        List<Site> out = new ArrayList<>();
        StructureModule sm = StructureModule.get();
        if (sm == null) return out;
        try {
            Method storeM = StructureModule.class.getDeclaredMethod("store");
            storeM.setAccessible(true);
            Object store = storeM.invoke(sm);
            if (store == null) return out;
            Method all = store.getClass().getDeclaredMethod("all");
            all.setAccessible(true);
            for (Object p : (List<?>) all.invoke(store)) {
                String id = (String) get(p, "id");
                if (!STRUCTURE_BOSS.containsKey(id)) continue;
                String world = (String) get(p, "world");
                int x = (int) get(p, "x"), y = (int) get(p, "y"), z = (int) get(p, "z");
                out.add(new Site(world + ":" + x + ":" + y + ":" + z, id, world, x, y, z, (int) get(p, "minX"), (int) get(p, "minY"),
                        (int) get(p, "minZ"), (int) get(p, "maxX"), (int) get(p, "maxY"), (int) get(p, "maxZ")));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!warned) {
                warned = true;
                Eventyr.get().getLogger().log(Level.WARNING, "boss2: could not read structure placements; use /boss2 shrine", e);
            }
        }
        return out;
    }

    private static Object get(Object o, String name) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    // ------------------------------------------------------------------ building

    /** Builds the shrine of {@code bossId} for the structure at {@code s}; returns the altar block or null. */
    Block build(String bossId, World w, Site s) {
        return switch (bossId) {
            case "kraken" -> sea(w, s.x(), s.z(), 18);
            case "sky_tyrant" -> land(w, s, true, 4, bossId);
            case "clockwork_colossus" -> land(w, s, false, 8, bossId);
            default -> {
                Block b = land(w, s, true, 4, bossId);
                yield b != null ? b : land(w, s, false, 4, bossId);
            }
        };
    }

    /** Builds a shrine right here (admin). */
    Block buildAt(String bossId, Location at) {
        World w = at.getWorld();
        if ("kraken".equals(bossId)) {
            Block b = sea(w, at.getBlockX(), at.getBlockZ(), 24);
            if (b != null) return b;
        }
        Block ground = w.getBlockAt(at.getBlockX(), at.getBlockY() - 1, at.getBlockZ());
        return decorate(bossId, ground, true);
    }

    private Block land(World w, Site s, boolean inside, int clear, String bossId) {
        List<int[]> cand = new ArrayList<>();
        if (inside) {
            int rx = (s.maxX() - s.minX()) / 2, rz = (s.maxZ() - s.minZ()) / 2;
            for (int r = 0; r <= Math.max(rx, rz); r += 2)
                for (int dx = -r; dx <= r; dx += 2) for (int dz = -r; dz <= r; dz += 2)
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == r) cand.add(new int[]{s.x() + dx, s.z() + dz});
        } else {
            double ext = Math.max(s.maxX() - s.minX(), s.maxZ() - s.minZ()) / 2.0 + 6;
            for (int k = 0; k < 24; k++) {
                double a = Math.PI * 2 * k / 24;
                cand.add(new int[]{(int) Math.round(s.x() + Math.cos(a) * ext), (int) Math.round(s.z() + Math.sin(a) * ext)});
            }
        }
        for (int[] c : cand) {
            if (!loaded(w, c[0], c[1], 3)) continue;   // flat()/open() look a few blocks around: never load a neighbour
            Block top = w.getHighestBlockAt(c[0], c[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
            // inside a camp, fort or on the isles only the floor level counts (never a roof or a tree)
            int up = inside ? 3 : 6;
            if (top.getY() < s.y() - 4 || top.getY() > s.y() + up) continue;
            if (!ground(top) || !flat(w, top, 2) || !open(top, clear, inside ? 2 : 3)) continue;
            Block altar = decorate(bossId, top, false);
            if (altar != null) return altar;
        }
        return null;
    }

    /** True if every chunk within {@code r} blocks of x/z is loaded. */
    private static boolean loaded(World w, int x, int z, int r) {
        return w.isChunkLoaded((x - r) >> 4, (z - r) >> 4) && w.isChunkLoaded((x + r) >> 4, (z + r) >> 4)
                && w.isChunkLoaded((x - r) >> 4, (z + r) >> 4) && w.isChunkLoaded((x + r) >> 4, (z - r) >> 4);
    }

    private static boolean ground(Block b) {
        Material m = b.getType();
        if (!m.isSolid() || b.isLiquid() || Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m)) return false;
        return !(b.getState(false) instanceof org.bukkit.block.Container) && m != Material.BARRIER && m != Material.LODESTONE;
    }

    private static boolean flat(World w, Block top, int r) {
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            Block t = w.getHighestBlockAt(top.getX() + dx, top.getZ() + dz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (Math.abs(t.getY() - top.getY()) > 1) return false;
        }
        return true;
    }

    private static boolean open(Block top, int height, int r) {
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int y = 1; y <= height; y++) {
            Block b = top.getRelative(dx, y, dz);
            if (!b.isPassable() || b.isLiquid()) return false;
        }
        return true;
    }

    /** The altar on top of {@code ground} plus four corner posts (only into air or plants). */
    private static Block decorate(String bossId, Block ground, boolean force) {
        Block altar = ground.getRelative(0, 1, 0);
        if (!force && !replaceable(altar)) return null;
        Material altarM, post, cap;
        switch (bossId) {
            case "goblin_king" -> { altarM = Material.GOLD_BLOCK; post = Material.SPRUCE_FENCE; cap = Material.LANTERN; }
            case "pirate_captain" -> { altarM = Material.BARREL; post = Material.DARK_OAK_FENCE; cap = Material.SOUL_LANTERN; }
            case "sky_tyrant" -> { altarM = Material.HAY_BLOCK; post = Material.BIRCH_FENCE; cap = Material.WHITE_CANDLE; }
            case "clockwork_colossus" -> { altarM = Material.WAXED_COPPER_BULB; post = Material.WAXED_COPPER_GRATE; cap = Material.LIGHTNING_ROD; }
            default -> { altarM = Material.LODESTONE; post = Material.STONE_BRICK_WALL; cap = Material.LANTERN; }
        }
        BlockData data = altarM.createBlockData();
        if (data instanceof org.bukkit.block.data.Lightable l) l.setLit(true);
        altar.setBlockData(data, false);
        for (int[] c : new int[][]{{2, 2}, {2, -2}, {-2, 2}, {-2, -2}}) {
            Block p = altar.getRelative(c[0], 0, c[1]), q = p.getRelative(0, 1, 0);
            if (!replaceable(p) || !replaceable(q) || !p.getRelative(0, -1, 0).getType().isSolid()) continue;
            p.setType(post, true);
            BlockData capData = cap.createBlockData();
            if (capData instanceof org.bukkit.block.data.Lightable l) l.setLit(true);
            q.setBlockData(capData, true);
        }
        if ("sky_tyrant".equals(bossId)) {
            for (int[] c : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                Block n = altar.getRelative(c[0], 0, c[1]);
                if (replaceable(n)) n.setType(Material.HAY_BLOCK, false);
            }
        }
        return altar;
    }

    private static boolean replaceable(Block b) {
        return b.getType().isAir() || (b.isPassable() && !b.isLiquid() && !(b.getState(false) instanceof org.bukkit.block.TileState));
    }

    /** A 5x5 prismarine raft on open sea (deep water), a bell on top: the Kraken's shrine. */
    private static Block sea(World w, int cx, int cz, int radius) {
        int sy = w.getSeaLevel() - 1;
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                int x = cx + dx, z = cz + dz;
                if (!loaded(w, x, z, 3) || !openSea(w, x, sy, z)) continue;
                for (int ox = -2; ox <= 2; ox++) for (int oz = -2; oz <= 2; oz++) {
                    boolean edge = Math.abs(ox) == 2 || Math.abs(oz) == 2;
                    w.getBlockAt(x + ox, sy, z + oz).setType(edge ? Material.DARK_PRISMARINE : Material.PRISMARINE_BRICKS, false);
                }
                for (int[] c : new int[][]{{2, 2}, {2, -2}, {-2, 2}, {-2, -2}}) {
                    w.getBlockAt(x + c[0], sy + 1, z + c[1]).setType(Material.PRISMARINE_WALL, true);
                    w.getBlockAt(x + c[0], sy + 2, z + c[1]).setType(Material.SEA_LANTERN, false);
                }
                Block bell = w.getBlockAt(x, sy + 1, z);
                bell.setType(Material.BELL, false);
                return bell;
            }
        }
        return null;
    }

    private static boolean openSea(World w, int x, int sy, int z) {
        for (int ox = -3; ox <= 3; ox++) for (int oz = -3; oz <= 3; oz++) {
            if (w.getBlockAt(x + ox, sy, z + oz).getType() != Material.WATER) return false;
            if (!w.getBlockAt(x + ox, sy + 1, z + oz).getType().isAir()) return false;
        }
        int depth = 0;
        for (int y = sy; y > sy - 12 && w.getBlockAt(x, y, z).getType() == Material.WATER; y--) depth++;
        return depth >= 8;
    }

    // ------------------------------------------------------------------ persistence

    private static Path file() {
        return Eventyr.get().getDataPath().resolve("boss2_shrines.yml");
    }

    private void load() {
        built.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
        for (String line : y.getStringList("shrines")) {
            int cut = line.indexOf('=');
            if (cut > 0) built.put(line.substring(0, cut), line.substring(cut + 1));
        }
    }

    private void save(boolean async) {
        YamlConfiguration y = new YamlConfiguration();
        List<String> lines = new ArrayList<>();
        built.forEach((k, v) -> lines.add(k + "=" + v));
        y.set("shrines", lines);
        String text = y.saveToString();
        Runnable write = () -> {
            try {
                Files.createDirectories(file().getParent());
                Files.writeString(file(), text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not save boss2_shrines.yml", e);
            }
        };
        if (async && Eventyr.get().isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss2.Shrines").runTaskAsynchronously(Eventyr.get(), write);
        else write.run();
    }

    private static Location parse(String v) {
        String[] p = v.split(";");
        if (p.length != 5) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String bossOf(String v) {
        return v.substring(v.lastIndexOf(';') + 1);
    }

    List<String> describe() {
        List<String> out = new ArrayList<>();
        built.forEach((k, v) -> out.add(bossOf(v) + " at " + v.substring(0, v.lastIndexOf(';')).replace(';', ' ')));
        return out;
    }
}
