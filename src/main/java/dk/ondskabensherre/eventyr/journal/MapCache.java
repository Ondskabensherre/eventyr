package dk.ondskabensherre.eventyr.journal;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Explored-terrain cache behind the journal map.
 *
 * Chunks near players are photographed on the main thread (ChunkSnapshot, a few per tick) and turned into colours on
 * one worker thread: 8x8 shaded samples per chunk (detail, loaded per 32x32-chunk region on demand) plus one colour,
 * height and biome per chunk (overview, always in memory). Files live in plugins/Eventyr/mapcache/&lt;world&gt;/.
 * Which chunks a player has explored is a per-player bitset (mapcache/explored/&lt;uuid&gt;.dat), mutated on the main
 * thread only.
 */
final class MapCache {

    static final int SAMPLES = 8;
    private static final int SAMPLE_BYTES = SAMPLES * SAMPLES * 3;
    private static final int EXPLORE_RADIUS = 5;
    private static final int CAPTURES_PER_TICK = 3;
    private static final long RECAPTURE_MS = 10 * 60_000L;
    private static final long DETAIL_IDLE_MS = 5 * 60_000L;

    private final Plugin plugin;
    private final Path dir;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Eventyr-map");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, WorldData> worlds = new ConcurrentHashMap<>();
    // main thread only
    private final Map<UUID, Explored> explored = new HashMap<>();
    private final Set<CaptureKey> queue = new LinkedHashSet<>();
    private final Map<String, Map<Long, Long>> capturedAt = new HashMap<>();

    MapCache(Plugin plugin, Path dir) {
        this.plugin = plugin;
        this.dir = dir;
    }

    void start() {
        for (World w : Bukkit.getWorlds()) world(w.getName());
    }

    // ------------------------------------------------------------------ main thread: exploring + capture

    /** Marks the loaded chunks around a player as explored and queues the ones whose colours are missing or old. */
    void explore(Player p) {
        Explored e = explored.get(p.getUniqueId());
        if (e == null) return;
        World w = p.getWorld();
        int pcx = p.getLocation().getBlockX() >> 4, pcz = p.getLocation().getBlockZ() >> 4;
        long now = System.currentTimeMillis();
        Map<Long, Long> captured = capturedAt.computeIfAbsent(w.getName(), k -> new HashMap<>());
        for (int dx = -EXPLORE_RADIUS; dx <= EXPLORE_RADIUS; dx++) {
            for (int dz = -EXPLORE_RADIUS; dz <= EXPLORE_RADIUS; dz++) {
                int cx = pcx + dx, cz = pcz + dz;
                if (!w.isChunkLoaded(cx, cz)) continue;
                e.mark(w.getName(), cx, cz);
                Long at = captured.get(chunkKey(cx, cz));
                if (at == null || now - at > RECAPTURE_MS) queue.add(new CaptureKey(w.getName(), cx, cz));
            }
        }
    }

    /** Called every tick: photographs a few queued chunks and hands them to the worker. */
    void tick() {
        Iterator<CaptureKey> it = queue.iterator();
        int n = 0;
        while (it.hasNext() && n < CAPTURES_PER_TICK) {
            CaptureKey k = it.next();
            it.remove();
            World w = Bukkit.getWorld(k.world);
            if (w == null || !w.isChunkLoaded(k.cx, k.cz)) continue;
            Chunk c = w.getChunkAt(k.cx, k.cz);
            ChunkSnapshot snap = c.getChunkSnapshot(true, true, false);
            capturedAt.computeIfAbsent(k.world, x -> new HashMap<>()).put(chunkKey(k.cx, k.cz), System.currentTimeMillis());
            boolean nether = w.getEnvironment() == World.Environment.NETHER;
            int minY = w.getMinHeight();
            world(k.world);
            worker.execute(() -> process(k.world, snap, nether, minY));
            n++;
        }
    }

    // ------------------------------------------------------------------ explored sets

    void loadExplored(UUID id) {
        Path file = dir.resolve("explored").resolve(id + ".dat");
        worker.execute(() -> {
            Explored e = new Explored();
            if (Files.exists(file)) {
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
                    int worldsCount = in.readInt();
                    for (int i = 0; i < worldsCount; i++) {
                        String w = in.readUTF();
                        Map<Long, long[]> regions = new HashMap<>();
                        int n = in.readInt();
                        for (int j = 0; j < n; j++) {
                            long key = in.readLong();
                            long[] bits = new long[16];
                            for (int b = 0; b < 16; b++) bits[b] = in.readLong();
                            regions.put(key, bits);
                        }
                        e.worlds.put(w, regions);
                    }
                } catch (IOException ex) {
                    plugin.getLogger().log(Level.WARNING, "Could not read explored map of " + id, ex);
                }
            }
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.journal.MapCache").runTask(plugin, () -> {
                if (Bukkit.getPlayer(id) != null) explored.putIfAbsent(id, e);
            });
        });
    }

    void unloadExplored(UUID id) {
        Explored e = explored.remove(id);
        if (e != null && e.dirty) saveExplored(id, e);
    }

    Explored explored(UUID id) {
        return explored.get(id);
    }

    private void saveExplored(UUID id, Explored e) {
        e.dirty = false;
        Map<String, Map<Long, long[]>> copy = new HashMap<>();
        e.worlds.forEach((w, regions) -> {
            Map<Long, long[]> r = new HashMap<>();
            regions.forEach((k, v) -> r.put(k, v.clone()));
            copy.put(w, r);
        });
        Path file = dir.resolve("explored").resolve(id + ".dat");
        worker.execute(() -> write(file, out -> {
            out.writeInt(copy.size());
            for (Map.Entry<String, Map<Long, long[]>> w : copy.entrySet()) {
                out.writeUTF(w.getKey());
                out.writeInt(w.getValue().size());
                for (Map.Entry<Long, long[]> r : w.getValue().entrySet()) {
                    out.writeLong(r.getKey());
                    for (long l : r.getValue()) out.writeLong(l);
                }
            }
        }));
    }

    // ------------------------------------------------------------------ lookups (main thread)

    /** Shaded colour of the 2x2-block sample at a block position, or -1 if the detail is not in memory. */
    int detail(String world, int bx, int bz) {
        WorldData wd = worlds.get(world);
        if (wd == null) return -1;
        int cx = bx >> 4, cz = bz >> 4;
        Region r = wd.regions.get(regionKey(cx >> 5, cz >> 5));
        if (r == null) return -1;
        r.lastUsed = System.currentTimeMillis();
        byte[] d = r.detail;
        int idx = chunkIndex(cx, cz);
        if (d == null) {
            if (r.detailOnDisk && !r.loading) {
                r.loading = true;
                worker.execute(() -> { ensureDetail(wd, r); r.loading = false; });
            }
            return -1;
        }
        if (r.overview[idx] == 0) return -1;
        int i = ((bx & 15) >> 1), j = ((bz & 15) >> 1);
        int o = idx * SAMPLE_BYTES + (j * SAMPLES + i) * 3;
        return ((d[o] & 0xFF) << 16) | ((d[o + 1] & 0xFF) << 8) | (d[o + 2] & 0xFF);
    }

    /** Chunk colour shaded against the chunk to the north, or -1 if never captured. */
    int overview(String world, int cx, int cz) {
        WorldData wd = worlds.get(world);
        if (wd == null) return -1;
        Region r = wd.regions.get(regionKey(cx >> 5, cz >> 5));
        if (r == null) return -1;
        int idx = chunkIndex(cx, cz);
        int c = r.overview[idx];
        if (c == 0) return -1;
        int h = r.height[idx];
        int north = height(wd, cx, cz - 1);
        double f = north == Integer.MIN_VALUE || Math.abs(h - north) < 3 ? 0.94 : h > north ? 1.06 : 0.82;
        return MapColors.shade(c & 0xFFFFFF, f);
    }

    /** Biome key of a captured chunk ("minecraft:plains"), or null. */
    String biome(String world, int cx, int cz) {
        WorldData wd = worlds.get(world);
        if (wd == null) return null;
        Region r = wd.regions.get(regionKey(cx >> 5, cz >> 5));
        if (r == null || r.overview[chunkIndex(cx, cz)] == 0) return null;
        int b = r.biome[chunkIndex(cx, cz)];
        return b >= 0 && b < wd.biomes.size() ? wd.biomes.get(b) : null;
    }

    private int height(WorldData wd, int cx, int cz) {
        Region r = wd.regions.get(regionKey(cx >> 5, cz >> 5));
        if (r == null || r.overview[chunkIndex(cx, cz)] == 0) return Integer.MIN_VALUE;
        return r.height[chunkIndex(cx, cz)];
    }

    // ------------------------------------------------------------------ worker: colours

    private void process(String world, ChunkSnapshot s, boolean nether, int minY) {
        WorldData wd = worlds.get(world);
        if (wd == null) return;
        int cx = s.getX(), cz = s.getZ();
        Region r = wd.regions.computeIfAbsent(regionKey(cx >> 5, cz >> 5), k -> new Region(cx >> 5, cz >> 5));
        ensureDetail(wd, r);
        if (r.detail == null) r.detail = new byte[1024 * SAMPLE_BYTES];
        int idx = chunkIndex(cx, cz);
        int[] base = new int[SAMPLES * SAMPLES];
        int[] heights = new int[SAMPLES * SAMPLES];
        int[] water = new int[SAMPLES * SAMPLES];
        String centerBiome = null;
        for (int j = 0; j < SAMPLES; j++) {
            for (int i = 0; i < SAMPLES; i++) {
                int lx = i * 2 + 1, lz = j * 2 + 1;
                int k = j * SAMPLES + i;
                sample(s, lx, lz, nether, minY, base, heights, water, k);
                if (i == SAMPLES / 2 && j == SAMPLES / 2) centerBiome = biomeKey(s.getBiome(lx, Math.max(minY, heights[k]), lz));
            }
        }
        // shade against the sample to the north (vanilla map style)
        byte[] d = r.detail;
        Map<Integer, Integer> counts = new HashMap<>();
        long heightSum = 0;
        for (int j = 0; j < SAMPLES; j++) {
            for (int i = 0; i < SAMPLES; i++) {
                int k = j * SAMPLES + i;
                int c = base[k];
                int shaded;
                if (water[k] > 0) {
                    shaded = MapColors.shade(c, water[k] <= 2 ? 1.0 : water[k] <= 5 ? 0.9 : water[k] <= 10 ? 0.8 : 0.7);
                } else {
                    int north = j > 0 ? heights[k - SAMPLES] : heights[k];
                    int dh = heights[k] - north;
                    shaded = MapColors.shade(c, dh > 0 ? 1.08 : dh < 0 ? 0.8 : 0.94);
                }
                int o = idx * SAMPLE_BYTES + k * 3;
                d[o] = (byte) (shaded >> 16);
                d[o + 1] = (byte) (shaded >> 8);
                d[o + 2] = (byte) shaded;
                counts.merge(c, 1, Integer::sum);
                heightSum += heights[k];
            }
        }
        int mode = counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(MapColors.VOID);
        r.overview[idx] = 0xFF000000 | mode;
        r.height[idx] = (short) (heightSum / base.length);
        r.biome[idx] = (short) wd.biomeIndex(centerBiome == null ? "minecraft:the_void" : centerBiome);
        r.dirty = true;
    }

    private static void sample(ChunkSnapshot s, int lx, int lz, boolean nether, int minY,
                               int[] base, int[] heights, int[] water, int k) {
        int top = s.getHighestBlockYAt(lx, lz);
        int y = nether ? Math.min(top, 120) : top;
        boolean open = !nether;
        int depth = 0;
        for (int steps = 0; y >= minY && steps < 96; y--, steps++) {
            Material m = s.getBlockType(lx, y, lz);
            if (!open) {
                if (m.isAir()) open = true;
                continue;
            }
            if (m == Material.WATER || m == Material.BUBBLE_COLUMN || m == Material.KELP || m == Material.KELP_PLANT
                    || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS) {
                if (depth == 0) heights[k] = y;
                depth++;
                if (depth >= 12) break;
                continue;
            }
            if (depth > 0) break;
            if (m == Material.LAVA) { base[k] = MapColors.LAVA; heights[k] = y; return; }
            int c = MapColors.of(m);
            if (c < 0) continue;
            if (m == Material.GRASS_BLOCK) c = MapColors.grass(biomeKey(s.getBiome(lx, y, lz)));
            base[k] = c;
            heights[k] = y;
            return;
        }
        if (depth > 0) { base[k] = MapColors.WATER; water[k] = depth; return; }
        base[k] = MapColors.VOID;
        heights[k] = minY;
    }

    private static String biomeKey(Biome b) {
        return b == null ? "minecraft:the_void" : b.getKey().toString();
    }

    // ------------------------------------------------------------------ worker: files

    private WorldData world(String name) {
        return worlds.computeIfAbsent(name, n -> {
            WorldData wd = new WorldData(n);
            worker.execute(() -> loadWorld(wd));
            return wd;
        });
    }

    private void loadWorld(WorldData wd) {
        Path wdir = dir.resolve(safe(wd.name));
        if (!Files.isDirectory(wdir)) return;
        try {
            Path pal = wdir.resolve("biomes.txt");
            if (Files.exists(pal)) {
                try (InputStream in = new GZIPInputStream(Files.newInputStream(pal))) {
                    for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n"))
                        if (!line.isBlank()) wd.biomeIndex(line.trim());
                }
            }
            wd.biomesDirty = false;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(wdir, "r.*.ov")) {
                for (Path f : ds) {
                    String[] parts = f.getFileName().toString().split("\\.");
                    long key = regionKey(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                    Region r = new Region(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                    try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(f))))) {
                        int n = in.readInt();
                        for (int i = 0; i < n; i++) {
                            int idx = in.readShort();
                            r.overview[idx] = in.readInt();
                            r.height[idx] = in.readShort();
                            r.biome[idx] = in.readShort();
                        }
                    }
                    r.detailOnDisk = Files.exists(wdir.resolve(f.getFileName().toString().replace(".ov", ".dt")));
                    Region live = wd.regions.putIfAbsent(key, r);
                    if (live != null) merge(live, r);
                }
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the map cache of " + wd.name, e);
        }
    }

    /** A chunk captured before the files were read wins over the stored copy. */
    private static void merge(Region live, Region stored) {
        for (int i = 0; i < 1024; i++) {
            if (live.overview[i] != 0 || stored.overview[i] == 0) continue;
            live.overview[i] = stored.overview[i];
            live.height[i] = stored.height[i];
            live.biome[i] = stored.biome[i];
        }
        live.detailOnDisk |= stored.detailOnDisk;
    }

    private void ensureDetail(WorldData wd, Region r) {
        if (r.detail != null || !r.detailOnDisk) return;
        Path f = regionFile(wd, r, ".dt");
        byte[] d = new byte[1024 * SAMPLE_BYTES];
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f))) {
            int off = 0;
            while (off < d.length) {
                int n = in.read(d, off, d.length - off);
                if (n < 0) break;
                off += n;
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read map detail " + f, e);
        }
        r.detail = d;
    }

    /** Saves dirty regions and drops detail nobody looked at for a while. Runs on the worker. */
    private void flush(boolean evict) {
        long now = System.currentTimeMillis();
        for (WorldData wd : worlds.values()) {
            for (Region r : wd.regions.values()) {
                if (r.dirty) saveRegion(wd, r);
                if (evict && r.detail != null && now - r.lastUsed > DETAIL_IDLE_MS && r.detailOnDisk) r.detail = null;
            }
            if (wd.biomesDirty) {
                wd.biomesDirty = false;
                List<String> copy = new ArrayList<>(wd.biomes);
                write(dir.resolve(safe(wd.name)).resolve("biomes.txt"), out -> out.write(String.join("\n", copy).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
        }
    }

    private void saveRegion(WorldData wd, Region r) {
        r.dirty = false;
        int n = 0;
        for (int c : r.overview) if (c != 0) n++;
        int count = n;
        write(regionFile(wd, r, ".ov"), out -> {
            out.writeInt(count);
            for (int i = 0; i < 1024; i++) {
                if (r.overview[i] == 0) continue;
                out.writeShort(i);
                out.writeInt(r.overview[i]);
                out.writeShort(r.height[i]);
                out.writeShort(r.biome[i]);
            }
        });
        byte[] d = r.detail;
        if (d != null) {
            write(regionFile(wd, r, ".dt"), out -> out.write(d));
            r.detailOnDisk = true;
        }
    }

    private Path regionFile(WorldData wd, Region r, String ext) {
        return dir.resolve(safe(wd.name)).resolve("r." + r.rx + "." + r.rz + ext);
    }

    private interface Writer { void write(DataOutputStream out) throws IOException; }

    /** Writes a gzip file atomically (tmp + move). */
    private void write(Path file, Writer body) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream os = Files.newOutputStream(tmp);
                 DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(os)))) {
                body.write(out);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not write " + file, e);
        }
    }

    // ------------------------------------------------------------------ lifecycle

    /** Periodic save (main thread): explored sets of online players + dirty regions. */
    void save(boolean evict) {
        explored.forEach((id, e) -> { if (e.dirty) saveExplored(id, e); });
        worker.execute(() -> flush(evict));
    }

    void shutdown() {
        save(false);
        explored.clear();
        worker.shutdown();
        try {
            if (!worker.awaitTermination(15, TimeUnit.SECONDS)) plugin.getLogger().warning("Map cache did not finish saving in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ data

    static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static long regionKey(int rx, int rz) {
        return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
    }

    private static int chunkIndex(int cx, int cz) {
        return (cx & 31) | ((cz & 31) << 5);
    }

    private static String safe(String world) {
        return world.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private record CaptureKey(String world, int cx, int cz) {}

    /** Which chunks one player has seen, per world, as 1024-bit region masks. */
    static final class Explored {
        final Map<String, Map<Long, long[]>> worlds = new HashMap<>();
        boolean dirty;

        boolean has(String world, int cx, int cz) {
            Map<Long, long[]> regions = worlds.get(world);
            if (regions == null) return false;
            long[] bits = regions.get(regionKey(cx >> 5, cz >> 5));
            if (bits == null) return false;
            int i = chunkIndex(cx, cz);
            return (bits[i >> 6] & (1L << (i & 63))) != 0;
        }

        void mark(String world, int cx, int cz) {
            long[] bits = worlds.computeIfAbsent(world, k -> new HashMap<>()).computeIfAbsent(regionKey(cx >> 5, cz >> 5), k -> new long[16]);
            int i = chunkIndex(cx, cz);
            long mask = 1L << (i & 63);
            if ((bits[i >> 6] & mask) == 0) { bits[i >> 6] |= mask; dirty = true; }
        }
    }

    private static final class WorldData {
        final String name;
        final Map<Long, Region> regions = new ConcurrentHashMap<>();
        final List<String> biomes = new CopyOnWriteArrayList<>();
        final Map<String, Integer> biomeIds = new ConcurrentHashMap<>();
        volatile boolean biomesDirty;

        WorldData(String name) { this.name = name; }

        int biomeIndex(String key) {
            Integer i = biomeIds.get(key);
            if (i != null) return i;
            biomes.add(key);
            biomeIds.put(key, biomes.size() - 1);
            biomesDirty = true;
            return biomes.size() - 1;
        }
    }

    private static final class Region {
        final int[] overview = new int[1024];
        final short[] height = new short[1024];
        final short[] biome = new short[1024];
        volatile byte[] detail;
        volatile boolean detailOnDisk;
        volatile boolean loading;
        volatile boolean dirty;
        volatile long lastUsed = System.currentTimeMillis();
        final int rx, rz;

        Region(int rx, int rz) { this.rx = rx; this.rz = rz; }
    }
}
