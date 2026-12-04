package dk.ondskabensherre.eventyr.journal;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/** Reads and writes {@link JournalData} files (plugins/Eventyr/journal/&lt;uuid&gt;.json). Writes run on one IO thread. */
final class JournalStore {

    private static final Gson GSON = new Gson();

    private final Plugin plugin;
    private final Path dir;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Eventyr-journal");
        t.setDaemon(true);
        return t;
    });

    JournalStore(Plugin plugin, Path dir) {
        this.plugin = plugin;
        this.dir = dir;
    }

    /** Reads a player's file (any thread). A missing or broken file gives empty data. */
    JournalData load(UUID id) {
        Path f = dir.resolve(id + ".json");
        if (!Files.exists(f)) return new JournalData();
        try {
            JournalData d = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), JournalData.class);
            if (d == null) return new JournalData();
            if (d.waypoints == null) d.waypoints = new java.util.ArrayList<>();
            if (d.structures == null) d.structures = new java.util.LinkedHashMap<>();
            if (d.secrets == null) d.secrets = new java.util.LinkedHashSet<>();
            d.waypoints.removeIf(w -> w == null || w.name == null || w.world == null);
            return d;
        } catch (IOException | JsonParseException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read journal data " + f, e);
            return new JournalData();
        }
    }

    /** Serializes on the calling (main) thread, writes on the IO thread. */
    void save(UUID id, JournalData data) {
        data.dirty = false;
        String json = GSON.toJson(data);
        Path f = dir.resolve(id + ".json");
        io.execute(() -> {
            try {
                Files.createDirectories(dir);
                Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                Files.writeString(tmp, json, StandardCharsets.UTF_8);
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save journal data " + f, e);
            }
        });
    }

    void shutdown() {
        io.shutdown();
        try {
            if (!io.awaitTermination(10, TimeUnit.SECONDS)) plugin.getLogger().warning("Journal data did not finish saving in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
