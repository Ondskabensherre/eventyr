package dk.ondskabensherre.eventyr.immortal;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * plugins/Eventyr/immortal.yml: the one-copy state of the Axiom (serial, holder, lineage, when it was first owned) and
 * a copy waiting for an offline holder. Same rules as mythics.yml: main thread only, written async from a snapshot.
 */
final class AxiomStore {

    static final String UNCLAIMED = "unclaimed";
    static final String HELD = "held";

    private final Path file;
    String serial;
    String status = UNCLAIMED;
    UUID holder;
    String holderName = "";
    long lastSeen;
    /** Millis of the first claim ever (0 = never owned: the wiki keeps it "Secret: ???"). */
    long firstOwned;
    /** "name;uuid;how;millis", oldest first. how = forged | took | lapsed. */
    final List<String> lineage = new ArrayList<>();
    /** A serialized Axiom waiting for its offline holder (Base64), or null. */
    String pending;
    UUID pendingFor;
    private boolean dirty;
    private long snapshots, written;
    private final Object writeLock = new Object();

    AxiomStore(Path file) {
        this.file = file;
    }

    boolean held() {
        return HELD.equals(status) && holder != null;
    }

    void dirty() {
        dirty = true;
    }

    static String newSerial() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    void addLineage(String name, UUID uuid, String how) {
        lineage.add(name + ";" + (uuid == null ? "" : uuid) + ";" + how + ";" + System.currentTimeMillis());
        dirty = true;
    }

    /** Names of the last {@code n} holders, oldest first. */
    List<String> lastHolders(int n) {
        List<String> names = new ArrayList<>();
        for (String l : lineage) {
            String[] p = l.split(";", -1);
            if (p.length < 3 || p[2].equals("lapsed")) continue;
            if (names.isEmpty() || !names.getLast().equals(p[0])) names.add(p[0]);
        }
        return names.size() <= n ? names : names.subList(names.size() - n, names.size());
    }

    void setPending(UUID who, ItemStack s) {
        pendingFor = who;
        pending = Base64.getEncoder().encodeToString(s.serializeAsBytes());
        dirty = true;
    }

    ItemStack takePending(UUID who) {
        if (pending == null || !who.equals(pendingFor)) return null;
        String raw = pending;
        pending = null;
        pendingFor = null;
        dirty = true;
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(raw));
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Dropping a broken pending Axiom", e);
            return null;
        }
    }

    void load() {
        if (!Files.exists(file)) return;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "immortal.yml is broken; keeping a copy and starting empty", e);
            try { Files.copy(file, file.resolveSibling("immortal.broken.yml"), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            return;
        }
        serial = y.getString("axiom.serial");
        status = y.getString("axiom.status", UNCLAIMED);
        holder = uuid(y.getString("axiom.holder"));
        holderName = y.getString("axiom.holder_name", "");
        lastSeen = y.getLong("axiom.last_seen");
        firstOwned = y.getLong("axiom.first_owned");
        lineage.clear();
        lineage.addAll(y.getStringList("axiom.lineage"));
        pending = y.getString("axiom.pending");
        pendingFor = uuid(y.getString("axiom.pending_for"));
    }

    void save(boolean async) {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        y.set("axiom.serial", serial);
        y.set("axiom.status", status);
        y.set("axiom.holder", holder == null ? null : holder.toString());
        y.set("axiom.holder_name", holderName);
        y.set("axiom.last_seen", lastSeen);
        y.set("axiom.first_owned", firstOwned);
        y.set("axiom.lineage", lineage);
        y.set("axiom.pending", pending);
        y.set("axiom.pending_for", pendingFor == null ? null : pendingFor.toString());
        String text = y.saveToString();
        long mine = ++snapshots;
        Runnable write = () -> {
            synchronized (writeLock) {
                if (mine < written) return;
                written = mine;
                try {
                    Files.createDirectories(file.getParent());
                    Path tmp = file.resolveSibling("immortal.yml.tmp");
                    Files.writeString(tmp, text, StandardCharsets.UTF_8);
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not save immortal.yml", e);
                }
            }
        };
        if (async && Eventyr.get().isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.immortal.AxiomStore").runTaskAsynchronously(Eventyr.get(), write);
        else write.run();
    }

    private static UUID uuid(String s) {
        if (s == null || s.isEmpty()) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
    }
}
