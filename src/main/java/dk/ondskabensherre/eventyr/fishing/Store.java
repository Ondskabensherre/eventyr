package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Server-wide fishing data: heaviest fish per species (plugins/Eventyr/fishing.yml "records"), fishmonger villages
 * ("villages") and the ids of every fish already sold (plugins/Eventyr/fishing_sold.txt, append-only).
 * Files are written off the main thread from a snapshot taken on it.
 */
final class Store {
    record Record(double kg, String player, UUID uuid, long time) {}

    /** A village (or dock) that may get a fishmonger. status: pending, none, spawned. */
    static final class Village {
        final String id, world;
        final int x, z;
        String status = "pending";
        UUID monger;

        Village(String id, String world, int x, int z) {
            this.id = id;
            this.world = world;
            this.x = x;
            this.z = z;
        }
    }

    private final Path file, soldFile;
    final Map<String, Record> records = new LinkedHashMap<>();
    final Map<String, Village> villages = new LinkedHashMap<>();
    private final Set<String> sold = new HashSet<>();
    private long revision, written;

    Store(Path dir) {
        this.file = dir.resolve("fishing.yml");
        this.soldFile = dir.resolve("fishing_sold.txt");
    }

    void load() {
        records.clear();
        villages.clear();
        sold.clear();
        if (Files.exists(file)) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());
            ConfigurationSection rs = y.getConfigurationSection("records");
            if (rs != null) for (String k : rs.getKeys(false)) {
                ConfigurationSection r = rs.getConfigurationSection(k);
                if (r == null) continue;
                UUID u = null;
                try { u = UUID.fromString(r.getString("uuid", "")); } catch (IllegalArgumentException ignored) { }
                records.put(k, new Record(r.getDouble("kg"), r.getString("player", "?"), u, r.getLong("time")));
            }
            ConfigurationSection vs = y.getConfigurationSection("villages");
            if (vs != null) for (String k : vs.getKeys(false)) {
                ConfigurationSection v = vs.getConfigurationSection(k);
                if (v == null) continue;
                Village vil = new Village(k, v.getString("world", "world"), v.getInt("x"), v.getInt("z"));
                vil.status = v.getString("status", "pending");
                try { vil.monger = UUID.fromString(v.getString("monger", "")); } catch (IllegalArgumentException ignored) { }
                villages.put(k, vil);
            }
        }
        if (Files.exists(soldFile)) {
            try {
                for (String line : Files.readAllLines(soldFile, StandardCharsets.UTF_8)) if (!line.isBlank()) sold.add(line.trim());
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not read fishing_sold.txt", e);
            }
        }
    }

    /** Writes fishing.yml asynchronously (snapshot taken now). */
    void save() {
        String text = snapshot();
        long seq = ++revision;
        write(() -> { if (seq > written) { atomic(text); written = seq; } }, true);
    }

    /** Synchronous save for shutdown. */
    void saveNow() {
        String text = snapshot();
        long seq = ++revision;
        write(() -> { if (seq > written) { atomic(text); written = seq; } }, false);
    }

    private void atomic(String text) throws IOException {
        Path tmp = file.resolveSibling("fishing.yml.tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    private String snapshot() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : records.entrySet()) {
            String k = "records." + e.getKey();
            Record r = e.getValue();
            y.set(k + ".kg", r.kg());
            y.set(k + ".player", r.player());
            y.set(k + ".uuid", r.uuid() == null ? "" : r.uuid().toString());
            y.set(k + ".time", r.time());
        }
        for (Village v : villages.values()) {
            String k = "villages." + v.id;
            y.set(k + ".world", v.world);
            y.set(k + ".x", v.x);
            y.set(k + ".z", v.z);
            y.set(k + ".status", v.status);
            if (v.monger != null) y.set(k + ".monger", v.monger.toString());
        }
        return y.saveToString();
    }

    boolean sold(String catchId) {
        return catchId != null && sold.contains(catchId);
    }

    void markSold(Iterable<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) if (sold.add(id)) sb.append(id).append('\n');
        if (sb.isEmpty()) return;
        String text = sb.toString();
        write(() -> Files.writeString(soldFile, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND), true);
    }

    private interface IoTask { void run() throws IOException; }

    private static final Object LOCK = new Object();

    private static void write(IoTask task, boolean async) {
        Runnable r = () -> {
            synchronized (LOCK) {
                try {
                    task.run();
                } catch (IOException e) {
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not save fishing data", e);
                }
            }
        };
        Eventyr plugin = Eventyr.get();
        if (async && plugin != null && plugin.isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.fishing.Store").runTaskAsynchronously(plugin, r);
        else r.run();
    }
}
