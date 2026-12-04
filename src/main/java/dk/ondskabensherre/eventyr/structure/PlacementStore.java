package dk.ondskabensherre.eventyr.structure;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every placed structure, indexed by world and chunk. World generation threads reserve and add placements while the
 * main thread reads them, so every method is synchronized. Saved to plugins/Eventyr/structures.yml.
 */
final class PlacementStore {

    /** A claimed footprint while a structure is being generated (prevents two threads overlapping). */
    record Reservation(String id, String world, int x, int z, int reach) {}

    private final Path file;
    private final Map<String, Placement> byKey = new LinkedHashMap<>();
    private final Map<String, Map<Long, List<Placement>>> index = new HashMap<>();
    private final List<Reservation> reserved = new ArrayList<>();
    private final Object writeLock = new Object();
    private boolean dirty;

    PlacementStore(Path file) {
        this.file = file;
    }

    static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    // ------------------------------------------------------------------ generation side

    /**
     * Claims a footprint if no structure is too close and the content limits allow it
     * (max_per_world, min_spacing, min_distance_from_spawn).
     */
    synchronized Reservation reserve(StructureDef def, String world, int x, int z, int reach) {
        int margin = 12;
        for (Reservation r : reserved) {
            if (r.world.equals(world) && Math.abs(r.x - x) < r.reach + reach + margin && Math.abs(r.z - z) < r.reach + reach + margin) return null;
        }
        int count = 0;
        double spacing = def.min_spacing == null ? 0 : def.min_spacing;
        for (Placement p : byKey.values()) {
            if (!p.world.equals(world)) continue;
            if (p.overlaps(x - reach, z - reach, x + reach, z + reach, margin)) return null;
            if (p.id.equals(def.id)) {
                count++;
                if (spacing > 0 && p.dist2(x, z) < spacing * spacing) return null;
            }
        }
        if (def.max_per_world != null && count >= def.max_per_world) return null;
        if (def.min_distance_from_spawn != null) {
            double d = def.min_distance_from_spawn;
            if ((double) x * x + (double) z * z < d * d) return null;
        }
        Reservation r = new Reservation(def.id, world, x, z, reach);
        reserved.add(r);
        return r;
    }

    synchronized void release(Reservation r) {
        reserved.remove(r);
    }

    synchronized void add(Placement p, Reservation r) {
        if (r != null) reserved.remove(r);
        byKey.put(p.key(), p);
        indexOf(p);
        dirty = true;
    }

    private void indexOf(Placement p) {
        Map<Long, List<Placement>> w = index.computeIfAbsent(p.world, k -> new HashMap<>());
        for (int cx = p.minX >> 4; cx <= p.maxX >> 4; cx++)
            for (int cz = p.minZ >> 4; cz <= p.maxZ >> 4; cz++)
                w.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(2)).add(p);
    }

    // ------------------------------------------------------------------ queries

    synchronized List<Placement> inChunk(String world, int cx, int cz) {
        Map<Long, List<Placement>> w = index.get(world);
        List<Placement> l = w == null ? null : w.get(chunkKey(cx, cz));
        return l == null ? List.of() : List.copyOf(l);
    }

    /** Placements touching any chunk within {@code radius} chunks of block (x, z). */
    synchronized List<Placement> near(String world, int x, int z, int radius) {
        Map<Long, List<Placement>> w = index.get(world);
        if (w == null) return List.of();
        List<Placement> out = new ArrayList<>();
        int ccx = x >> 4, ccz = z >> 4;
        for (int cx = ccx - radius; cx <= ccx + radius; cx++) {
            for (int cz = ccz - radius; cz <= ccz + radius; cz++) {
                List<Placement> l = w.get(chunkKey(cx, cz));
                if (l == null) continue;
                for (Placement p : l) if (!out.contains(p)) out.add(p);
            }
        }
        return out;
    }

    synchronized Placement byKey(String key) {
        return byKey.get(key);
    }

    synchronized List<Placement> all() {
        return List.copyOf(byKey.values());
    }

    synchronized void markDirty() {
        dirty = true;
    }

    // ------------------------------------------------------------------ persistence

    synchronized void load() {
        byKey.clear();
        index.clear();
        if (!Files.exists(file)) return;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException e) {
            throw new IllegalStateException("structures.yml is unreadable: " + e.getMessage(), e);
        }
        ConfigurationSection list = y.getConfigurationSection("placements");
        if (list == null) return;
        for (String k : list.getKeys(false)) {
            ConfigurationSection s = list.getConfigurationSection(k);
            Placement p = s == null ? null : Placement.load(s);
            if (p == null) continue;
            byKey.put(p.key(), p);
            indexOf(p);
        }
    }

    /** Serializes when dirty (call on the main thread); returns null when nothing changed. */
    synchronized String snapshot(boolean force) {
        if (!dirty && !force) return null;
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Placement p : byKey.values()) p.save(y.createSection("placements.p" + i++));
        dirty = false;
        return y.saveToString();
    }

    /** Writes a snapshot; safe to call from any thread (writes are serialized). */
    void write(String yaml) throws IOException {
        synchronized (writeLock) {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, yaml, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
    }
}
