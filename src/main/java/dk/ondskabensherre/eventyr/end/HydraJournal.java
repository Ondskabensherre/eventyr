package dk.ondskabensherre.eventyr.end;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Write before freezing the dragon; never delete a pending handoff until the dragon is restored or dying. */
public final class HydraJournal {
    public record Entry(UUID world, UUID dragon, int chunkX, int chunkZ, boolean victory) {}
    private static final Gson JSON = new Gson();
    private final Path file;
    private final Path terrainFile;
    public record Terrain(UUID world, int x, int y, int z, String before, String after) {
        String key() { return world+":"+x+":"+y+":"+z; }
    }
    private final Map<String, Terrain> terrain = new LinkedHashMap<>();
    private boolean terrainReadable = true;
    public static final int TERRAIN_LIMIT = 384;
    public final Map<UUID, Entry> entries = new LinkedHashMap<>();
    public HydraJournal(Path file) { this.file = file; this.terrainFile = file.resolveSibling("hydra-terrain.json"); }
    public void load() throws IOException {
        // Read the dragon handoff independently: a damaged terrain file must not hide a held dragon.
        if (Files.exists(file)) {
            Entry[] rows = JSON.fromJson(Files.readString(file), Entry[].class);
            if (rows == null) throw new IOException("Empty Hydra handoff journal");
            for (Entry e : rows) {
                if (e == null || e.world == null || e.dragon == null) throw new IOException("Invalid Hydra handoff");
                entries.put(e.world, e);
            }
        }
        terrainReadable = false;
        if (Files.exists(terrainFile)) {
            Terrain[] rows = JSON.fromJson(Files.readString(terrainFile), Terrain[].class);
            if (rows == null) throw new IOException("Empty Hydra terrain journal");
            Map<String, Terrain> loaded = new LinkedHashMap<>();
            for (Terrain e : rows) {
                if (e == null || e.world == null || e.before == null || e.after == null)
                    throw new IOException("Invalid Hydra terrain journal");
                loaded.put(e.key(), e);
            }
            terrain.putAll(loaded);
        }
        terrainReadable = true;
    }
    public void put(Entry entry) throws IOException {
        Entry previous = entries.put(entry.world, entry);
        try { save(); } catch (IOException ex) {
            if (previous == null) entries.remove(entry.world); else entries.put(entry.world, previous);
            throw ex;
        }
    }
    public void remove(UUID world) throws IOException {
        Entry previous = entries.remove(world);
        try { save(); } catch (IOException ex) { if (previous != null) entries.put(world, previous); throw ex; }
    }
    private void save() throws IOException {
        atomicWrite(file, entries.values());
    }
    private static void atomicWrite(Path file, Object rows) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName()+".tmp");
        Files.writeString(temp, JSON.toJson(rows));
        try (var channel = java.nio.channels.FileChannel.open(temp, StandardOpenOption.WRITE)) { channel.force(true); }
        try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException ex) { Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING); }
    }

    /** Only natural, non-inventory surfaces. No air removal, real fire, fluid updates or block drops. */
    public static boolean natural(org.bukkit.Material m) {
        return switch (m) {
            case END_STONE, STONE, DEEPSLATE, SAND, GRAVEL, DIRT, GRASS_BLOCK, WATER -> true;
            default -> false;
        };
    }
    public boolean protects(org.bukkit.block.Block b) {
        return terrain.containsKey(b.getWorld().getUID()+":"+b.getX()+":"+b.getY()+":"+b.getZ());
    }
    public boolean protectsBlast(org.bukkit.Location at,double margin) {
        if(!terrainReadable)return true;
        return terrain.values().stream().anyMatch(t->t.world.equals(at.getWorld().getUID())
            &&Math.abs(t.x-at.getX())<=margin+1&&Math.abs(t.z-at.getZ())<=margin+1);
    }
    public boolean pending(UUID world) { return terrain.values().stream().anyMatch(t -> t.world.equals(world)); }

    /** One atomic write per batch, BEFORE any world mutation. Existing scars never overwrite their original. */
    public void paint(Map<org.bukkit.block.Block, org.bukkit.Material> changes) throws IOException {
        if (!terrainReadable) throw new IOException("Hydra terrain journal is unreadable; refusing to overwrite it");
        Map<String, Terrain> added = new LinkedHashMap<>();
        for (var entry : changes.entrySet()) {
            var b = entry.getKey();
            if (!b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) || !natural(b.getType())) continue;
            var t = new Terrain(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ(),
                    b.getBlockData().getAsString(), entry.getValue().createBlockData().getAsString());
            long count = terrain.values().stream().filter(v -> v.world.equals(t.world)).count();
            if (!terrain.containsKey(t.key()) && count < TERRAIN_LIMIT) {
                terrain.put(t.key(), t); added.put(t.key(), t);
            }
        }
        if (added.isEmpty()) return;
        try { atomicWrite(terrainFile, terrain.values()); }
        catch (IOException ex) { added.keySet().forEach(terrain::remove); throw ex; }
        for (Terrain t : added.values()) {
            var w = org.bukkit.Bukkit.getWorld(t.world);
            w.getBlockAt(t.x, t.y, t.z).setBlockData(org.bukkit.Bukkit.createBlockData(t.after), false);
        }
    }
    /** Restore loaded chunks only; unloaded chunks stay journaled until ChunkLoadEvent. Idempotent after a crash. */
    public void restoreTerrain(UUID world) throws IOException {
        if (!terrainReadable) throw new IOException("Hydra terrain journal is unreadable; refusing to overwrite it");
        var w = org.bukkit.Bukkit.getWorld(world);
        if (w == null) return;
        List<Terrain> done = new ArrayList<>();
        for (Terrain t : terrain.values()) {
            if (!t.world.equals(world) || !w.isChunkLoaded(t.x >> 4, t.z >> 4)) continue;
            var b = w.getBlockAt(t.x, t.y, t.z);
            // Preserve unrelated player/plugin edits. Protection handlers normally keep scars untouched.
            if (b.getBlockData().getAsString().equals(t.after))
                b.setBlockData(org.bukkit.Bukkit.createBlockData(t.before), false);
            done.add(t);
        }
        if (done.isEmpty()) return;
        done.forEach(t -> terrain.remove(t.key()));
        try { atomicWrite(terrainFile, terrain.values()); }
        catch (IOException ex) { done.forEach(t -> terrain.put(t.key(), t)); throw ex; }
    }
}
