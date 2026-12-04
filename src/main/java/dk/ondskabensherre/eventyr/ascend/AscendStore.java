package dk.ondskabensherre.eventyr.ascend;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Durable Ascend Forge ledger: every pact (the full book text and the original book item) and the forge site.
 * One JSON file, written write-then-fsync-then-atomic-rename on every change (same pattern as the placement
 * journal). An unreadable file is never overwritten: the store turns read-only and the forge refuses new pacts.
 */
final class AscendStore {
    static final String PENDING = "pending", APPROVED = "approved", BUILDING = "building", READY = "ready",
        DELIVERED = "delivered", REJECTED = "rejected";
    /** Statuses that still count as the player's one active pact. */
    static final Set<String> ACTIVE = Set.of(PENDING, APPROVED, BUILDING, READY);
    static final Set<String> ALL = Set.of(PENDING, APPROVED, BUILDING, READY, DELIVERED, REJECTED);

    static final class Note {
        long at;
        String status;
        String note;
        Note() {}
        Note(long at, String status, String note) { this.at = at; this.status = status; this.note = note; }
    }

    static final class Pact {
        String id;
        String uuid;
        String name;
        long submittedAt;
        /** The 12-hour promise (owner 2026-11-06): submitted + promise hours. */
        long dueAt;
        String title;
        List<String> pages = new ArrayList<>();
        /** ItemStack.serializeAsBytes of the offered book, base64; returned unchanged on reject. */
        String book;
        String status = PENDING;
        List<Note> history = new ArrayList<>();
        /** Set by /ascend deliver. */
        String itemId;
        long deliveredAt;
        boolean bookReturned;
        /** The receipt could not be handed over (player left mid-ceremony); given on the next join. */
        boolean receiptOwed;
        /** Chat lines for the player that could not be shown because they were offline. */
        List<String> inbox = new ArrayList<>();

        String text() { return String.join("\n\n", pages); }
        UUID owner() { return UUID.fromString(uuid); }
        boolean active() { return ACTIVE.contains(status); }
        boolean overdue(long now) { return active() && !READY.equals(status) && now > dueAt; }
    }

    static final class Site {
        /** Missing on pre-v2 sites: their original arrival stays usable until an owner rebuilds them. */
        int planVersion = 1;
        String world;
        int x, y, z;
        long placedAt;
        String job;
        /** placing | active | removing */
        String state;
        boolean auto;
    }

    static final class Data {
        int version = 1;
        Site forge;
        /** The forge places itself at most once per server; any placement (auto or /ascendforge place) uses it up. */
        boolean autoUsed;
        List<Pact> pacts = new ArrayList<>();
    }

    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private final Path file;
    private Data data = new Data();
    private boolean writable = true;
    private final SecureRandom random = new SecureRandom();

    AscendStore(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            Data d = JSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d == null || d.pacts == null) throw new IOException("empty or invalid");
            for (Pact p : d.pacts) {
                if (p.id == null || p.uuid == null || p.status == null || !ALL.contains(p.status)) throw new IOException("invalid pact " + p.id);
                UUID.fromString(p.uuid);
                if (p.pages == null) p.pages = new ArrayList<>();
                if (p.history == null) p.history = new ArrayList<>();
                if (p.inbox == null) p.inbox = new ArrayList<>();
                if (p.dueAt <= 0) p.dueAt = p.submittedAt + 12L * 3600_000L;
            }
            data = d;
        } catch (Exception e) {
            writable = false;
            dk.ondskabensherre.eventyr.Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE,
                "Ascend Forge ledger " + file + " is unreadable; preserving it and refusing new pacts until it is fixed", e);
        }
    }

    boolean writable() { return writable; }
    Site forge() { return data.forge; }
    List<Pact> pacts() { return data.pacts; }

    Pact find(String id) {
        if (id == null) return null;
        String want = id.trim().toUpperCase(Locale.ROOT);
        if (!want.startsWith("AP-")) want = "AP-" + want;
        for (Pact p : data.pacts) if (p.id.equals(want)) return p;
        return null;
    }

    List<Pact> of(UUID player) {
        return data.pacts.stream().filter(p -> p.uuid.equals(player.toString())).toList();
    }

    long activeCount(UUID player) {
        return data.pacts.stream().filter(p -> p.uuid.equals(player.toString()) && p.active()).count();
    }

    /** Active pacts first ordered by due time, then finished ones newest first. */
    List<Pact> byDue() {
        List<Pact> out = new ArrayList<>(data.pacts);
        out.sort(Comparator.comparing((Pact p) -> !p.active()).thenComparingLong(p -> p.active() ? p.dueAt : -p.submittedAt));
        return out;
    }

    String newId() {
        for (;;) {
            StringBuilder b = new StringBuilder("AP-");
            for (int i = 0; i < 4; i++) b.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            if (find(b.toString()) == null) return b.toString();
        }
    }

    /** Applies a change and commits it durably; on failure the in-memory state is restored and false returned. */
    boolean commit(Runnable change) {
        if (!writable) return false;
        String before = JSON.toJson(data);
        change.run();
        try {
            write(JSON.toJson(data));
            return true;
        } catch (IOException e) {
            data = JSON.fromJson(before, Data.class);
            dk.ondskabensherre.eventyr.Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE, "Could not save the Ascend Forge ledger", e);
            return false;
        }
    }

    private void write(String json) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel ch = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer buf = StandardCharsets.UTF_8.encode(json);
            while (buf.hasRemaining()) ch.write(buf);
            ch.force(true);
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    void setForge(Site s) { data.forge = s; }
    void markAutoUsed() { data.autoUsed = true; }
    boolean autoUsed() { return data.autoUsed; }
}
