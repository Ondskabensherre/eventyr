package dk.ondskabensherre.eventyr.stats;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Perf;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/** At most one running and one pending wiki snapshot; a shutdown snapshot supersedes every older write. */
final class StatsWriter {
    private final Path file;
    private final Logger log;
    private final Gson gson;
    private final Object disk = new Object();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Eventyr-stats"); t.setDaemon(true); return t;
    });
    private record Snapshot(long version, JsonObject root) {}
    private Snapshot pending;
    private long revision, written;
    private boolean running, closed;

    StatsWriter(Path file, Logger log, Gson gson) { this.file = file; this.log = log; this.gson = gson; }

    synchronized void submit(JsonObject root) {
        if (closed) return;
        pending = new Snapshot(++revision, root);
        if (!running) { running = true; worker.execute(this::drain); }
    }

    private void drain() {
        while (true) {
            Snapshot next;
            synchronized (this) {
                next = pending; pending = null;
                if (next == null) { running = false; return; }
            }
            write(next);
        }
    }

    /** First-kill history and explicit admin edits keep their original synchronous persistence boundary. */
    void flush(JsonObject root) {
        Snapshot next;
        synchronized (this) {
            if (closed) return;
            pending = null;
            next = new Snapshot(++revision, root);
        }
        write(next);
    }

    void close(JsonObject root) {
        Snapshot last;
        synchronized (this) { closed = true; pending = null; last = new Snapshot(++revision, root); }
        // The disk lock also joins any in-flight rename. An older queued write cannot overwrite this one.
        write(last);
        worker.shutdown();
    }

    private void write(Snapshot snapshot) {
        synchronized (disk) {
            if (snapshot.version <= written) return;
            long start = System.nanoTime();
            Path tmp = file.resolveSibling("stats.json.tmp");
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(tmp, gson.toJson(snapshot.root));
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                written = snapshot.version;
            } catch (IOException e) { log.log(Level.WARNING, "Could not save stats.json", e); }
            finally { Perf.counter("io/Stats/write").add(System.nanoTime() - start); }
        }
    }
}
