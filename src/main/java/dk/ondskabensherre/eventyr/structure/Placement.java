package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One generated structure: its bounding box and the points that need main-thread work once the chunks are loaded
 * (chests to fill, lecterns to dress, the boss altar to register) plus mob spawn points. Persisted in structures.yml.
 */
final class Placement {

    final String id;
    final String world;
    final int x, y, z;
    final int minX, minY, minZ, maxX, maxY, maxZ;
    final List<int[]> chests = new ArrayList<>();
    final List<int[]> spawns = new ArrayList<>();
    final List<int[]> lecterns = new ArrayList<>();
    int[] altar;
    /** Chests filled, lecterns dressed and mimics chosen. */
    boolean finalized;
    /** The altar reached the boss module. */
    boolean altarRegistered;

    // runtime only: spawned mob per spawn point and when it died
    final Map<Integer, UUID> alive = new LinkedHashMap<>();
    final Map<Integer, Long> diedAt = new LinkedHashMap<>();
    final Set<UUID> inside = new HashSet<>();

    Placement(String id, String world, int x, int y, int z, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.id = id; this.world = world; this.x = x; this.y = y; this.z = z;
        this.minX = minX; this.minY = minY; this.minZ = minZ; this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
    }

    String key() {
        return world + ":" + x + ":" + y + ":" + z;
    }

    World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    Location center() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, x + 0.5, y + 1, z + 0.5);
    }

    boolean contains(double px, double py, double pz, double margin) {
        return px >= minX - margin && px <= maxX + 1 + margin && pz >= minZ - margin && pz <= maxZ + 1 + margin
                && py >= minY - margin && py <= maxY + 1 + margin;
    }

    /** Horizontal distance from the center, squared. */
    double dist2(double px, double pz) {
        double dx = px - x, dz = pz - z;
        return dx * dx + dz * dz;
    }

    boolean overlaps(int aMinX, int aMinZ, int aMaxX, int aMaxZ, int margin) {
        return aMinX <= maxX + margin && aMaxX >= minX - margin && aMinZ <= maxZ + margin && aMaxZ >= minZ - margin;
    }

    void save(ConfigurationSection s) {
        s.set("id", id);
        s.set("world", world);
        s.set("pos", List.of(x, y, z));
        s.set("box", List.of(minX, minY, minZ, maxX, maxY, maxZ));
        s.set("chests", flat(chests));
        s.set("spawns", flat(spawns));
        s.set("lecterns", flat(lecterns));
        s.set("altar", altar == null ? null : List.of(altar[0], altar[1], altar[2]));
        s.set("finalized", finalized);
        s.set("altar_registered", altarRegistered);
    }

    static Placement load(ConfigurationSection s) {
        List<Integer> p = s.getIntegerList("pos"), b = s.getIntegerList("box");
        if (p.size() != 3 || b.size() != 6 || s.getString("id") == null) return null;
        Placement pl = new Placement(s.getString("id"), s.getString("world"), p.get(0), p.get(1), p.get(2),
                b.get(0), b.get(1), b.get(2), b.get(3), b.get(4), b.get(5));
        unflat(s.getIntegerList("chests"), pl.chests);
        unflat(s.getIntegerList("spawns"), pl.spawns);
        unflat(s.getIntegerList("lecterns"), pl.lecterns);
        List<Integer> a = s.getIntegerList("altar");
        if (a.size() == 3) pl.altar = new int[]{a.get(0), a.get(1), a.get(2)};
        pl.finalized = s.getBoolean("finalized");
        pl.altarRegistered = s.getBoolean("altar_registered");
        return pl;
    }

    private static List<Integer> flat(List<int[]> pts) {
        List<Integer> out = new ArrayList<>(pts.size() * 3);
        for (int[] v : pts) { out.add(v[0]); out.add(v[1]); out.add(v[2]); }
        return out;
    }

    private static void unflat(List<Integer> in, List<int[]> out) {
        for (int i = 0; i + 2 < in.size(); i += 3) out.add(new int[]{in.get(i), in.get(i + 1), in.get(i + 2)});
    }
}
