package dk.ondskabensherre.eventyr.worldboss;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** plugins/Eventyr/worldboss-state.json: when the next world boss comes, which came last, and spoils owed to offline players. */
final class WbStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Data {
        long next;
        long interval;
        long last;
        String last_boss;
        int kills;
        Map<String, List<String>> pending = new LinkedHashMap<>();
        String arena_world;
        int arena_x, arena_y, arena_z, arena_r;
    }

    private final Path file;
    private Data data = new Data();

    WbStore() {
        this.file = Eventyr.get().getDataPath().resolve("worldboss-state.json");
    }

    void load() {
        if (!Files.exists(file)) return;
        try {
            Data d = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d != null) data = d;
            if (data.pending == null) data.pending = new LinkedHashMap<>();
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().warning("worldboss-state.json unreadable, starting fresh: " + e.getMessage());
        }
    }

    void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(data), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("Could not save worldboss-state.json: " + e.getMessage());
        }
    }

    long next() {
        return data.next;
    }

    void interval(long interval) { data.interval = interval; save(); }
    long interval() { return data.interval; }

    void next(long epochMillis) {
        data.next = epochMillis;
        save();
    }

    String lastBoss() {
        return data.last_boss;
    }

    long last() {
        return data.last;
    }

    int kills() {
        return data.kills;
    }

    void finished(String bossId, boolean victory, long nextMillis) {
        data.last = System.currentTimeMillis();
        data.last_boss = bossId;
        if (victory) data.kills++;
        data.next = nextMillis;
        save();
    }

    /** Remembers where the last arena stood (players who logged out on it are caught when they return). */
    void arena(String world, int x, int y, int z, int r) {
        data.arena_world = world;
        data.arena_x = x;
        data.arena_y = y;
        data.arena_z = z;
        data.arena_r = r;
        save();
    }

    /** True if (world, x, y, z) is in the air column where the last arena stood. */
    boolean nearLastArena(String world, double x, double y, double z) {
        if (data.arena_world == null || !data.arena_world.equals(world)) return false;
        double dx = x - data.arena_x, dz = z - data.arena_z, r = data.arena_r + 12;
        return dx * dx + dz * dz <= r * r && y > data.arena_y - 40 && y < data.arena_y + 40;
    }

    void addPending(UUID player, List<String> items) {
        data.pending.computeIfAbsent(player.toString(), k -> new ArrayList<>()).addAll(items);
        save();
    }

    /** Removes and returns what an offline player is owed (empty if nothing). */
    List<String> takePending(UUID player) {
        List<String> l = data.pending.remove(player.toString());
        if (l != null) save();
        return l == null ? List.of() : l;
    }
}
