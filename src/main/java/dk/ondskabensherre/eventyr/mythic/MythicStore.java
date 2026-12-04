package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * plugins/Eventyr/mythics.yml: the one-copy state of every mythic (serial, status, holder, lineage, legend kills,
 * the last holder death for kill-to-take) and mythics waiting for offline holders. Main thread only; the file is
 * written asynchronously from a snapshot.
 */
final class MythicStore {

    static final String UNCLAIMED = "unclaimed";
    static final String HELD = "held";
    static final String LAPSED = "lapsed";
    static final String WORLD = "world";

    /** One mythic's record. */
    static final class Rec {
        final String item;
        String serial;
        String status = UNCLAIMED;
        UUID holder;
        String holderName = "";
        long lastSeen;
        long legendKills;
        boolean awakened;
        /** "name;uuid;how;millis", oldest first. how = claimed | took | lapsed. */
        final List<String> lineage = new ArrayList<>();
        UUID deathVictim;
        UUID deathKiller;
        long deathTime;

        Rec(String item) {
            this.item = item;
        }

        Rec copy() {
            Rec r = new Rec(item);
            r.serial = serial; r.status = status; r.holder = holder; r.holderName = holderName;
            r.lastSeen = lastSeen; r.legendKills = legendKills; r.awakened = awakened;
            r.lineage.addAll(lineage);
            r.deathVictim = deathVictim; r.deathKiller = deathKiller; r.deathTime = deathTime;
            return r;
        }

        boolean held() {
            return HELD.equals(status) && holder != null;
        }

        boolean everOwned() { return held() || !lineage.isEmpty(); }

        /** Names of the last {@code n} holders, oldest first. */
        List<String> lastHolders(int n) {
            List<String> names = new ArrayList<>();
            for (String l : lineage) {
                String[] p = l.split(";", -1);
                if (p.length < 3 || p[2].equals(LAPSED)) continue;
                if (names.isEmpty() || !names.getLast().equals(p[0])) names.add(p[0]);
            }
            return names.size() <= n ? names : names.subList(names.size() - n, names.size());
        }

        void addLineage(String name, UUID uuid, String how) {
            lineage.add(name + ";" + (uuid == null ? "" : uuid) + ";" + how + ";" + System.currentTimeMillis());
        }

        void clearDeath() {
            deathVictim = null;
            deathKiller = null;
            deathTime = 0;
        }
    }

    private final Path file;
    private final Map<String, Rec> recs = new LinkedHashMap<>();
    private final Map<UUID, List<String>> pending = new LinkedHashMap<>();
    final java.util.Set<UUID> crateGuarantees = new java.util.HashSet<>();
    final java.util.Set<UUID> openedCrates = new java.util.HashSet<>();
    private final Object writeLock = new Object();
    private boolean dirty;
    private volatile boolean writable = true;

    boolean writable() { return writable; }
    /** Snapshot numbers, so an older async write never overwrites a newer one. */
    private long snapshots;
    private long written;

    MythicStore(Path file) {
        this.file = file;
    }

    Rec get(String item) {
        return recs.computeIfAbsent(item, Rec::new);
    }

    Map<String, Rec> all() {
        return recs;
    }

    void dirty() {
        dirty = true;
    }

    static String newSerial() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** One commit for all Axiom sacrifices. A failed write restores every record and pending return in memory. */
    boolean release(Set<String> items, UUID holder, String name, String how) {
        if (!writable || items.isEmpty()) return false;
        Map<String, Rec> before = new LinkedHashMap<>();
        for (String id : items) {
            Rec r = recs.get(id);
            if (r == null || !r.held() || !holder.equals(r.holder)) return false;
            before.put(id, r.copy());
        }
        Map<UUID, List<String>> owed = new LinkedHashMap<>();
        pending.forEach((player, stacks) -> owed.put(player, new ArrayList<>(stacks)));
        try {
            for (String id : items) {
                Rec r = recs.get(id);
                r.addLineage(name, holder, how);
                r.serial = newSerial();
                r.status = UNCLAIMED;
                r.holder = null;
                r.holderName = "";
                r.clearDeath();
                dropPending(id);
            }
            dirty();
            if (save(false)) return true;
        } catch (RuntimeException e) {
            writable = false;
            Eventyr.get().getLogger().log(Level.SEVERE, "Mythic release transaction failed for " + items, e);
        }
        recs.putAll(before);
        pending.clear();
        pending.putAll(owed);
        dirty();
        Eventyr.get().getLogger().severe("Mythic releases rolled back for " + items + "; retain the Axiom Shard and do not forge an Axiom");
        return false;
    }

    // ------------------------------------------------------------------ pending returns

    boolean hasPending(UUID player) { return pending.containsKey(player); }

    void addPending(UUID player, ItemStack stack) {
        String id = MythicModule.mythicId(stack);
        if (id != null) dropPending(id); // rescue/retry must never journal a second copy
        pending.computeIfAbsent(player, u -> new ArrayList<>()).add(Base64.getEncoder().encodeToString(stack.serializeAsBytes()));
        dirty = true;
    }

    /** Removes and returns the stacks waiting for a player. */
    List<ItemStack> takePending(UUID player) {
        List<String> raw = pending.remove(player);
        if (raw == null) return List.of();
        dirty = true;
        List<ItemStack> out = new ArrayList<>();
        for (String r : raw) {
            try {
                out.add(ItemStack.deserializeBytes(Base64.getDecoder().decode(r)));
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Dropping a broken pending mythic for " + player, e);
            }
        }
        return out;
    }

    /** Forgets every pending stack of one mythic (its serial was rotated). */
    void dropPending(String itemId) {
        boolean changed = false;
        for (List<String> list : pending.values()) {
            changed |= list.removeIf(r -> {
                try {
                    return itemId.equals(MythicModule.mythicId(ItemStack.deserializeBytes(Base64.getDecoder().decode(r))));
                } catch (RuntimeException e) {
                    return true;
                }
            });
        }
        pending.values().removeIf(List::isEmpty);
        if (changed) dirty = true;
    }

    // ------------------------------------------------------------------ file

    void load() {
        writable = true;
        recs.clear();
        pending.clear();
        crateGuarantees.clear();
        openedCrates.clear();
        if (!Files.exists(file)) return;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (Exception e) {
            writable = false;
            Eventyr.get().getLogger().log(Level.SEVERE, "mythics.yml is broken; mythic issuance is disabled until it is repaired", e);
            try { Files.copy(file, file.resolveSibling(file.getFileName().toString().replace(".yml", ".broken.yml")), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            return;
        }
        for (String id : y.getStringList("crate_guarantees")) {
            UUID player = uuid(id);
            if (player != null) crateGuarantees.add(player);
        }
        for (String id : y.getStringList("opened_crates")) { UUID crate = uuid(id); if (crate != null) openedCrates.add(crate); }
        ConfigurationSection ms = y.getConfigurationSection("mythics");
        if (ms != null) {
            for (String id : ms.getKeys(false)) {
                ConfigurationSection s = ms.getConfigurationSection(id);
                if (s == null) continue;
                Rec r = get(id);
                r.serial = s.getString("serial");
                r.status = s.getString("status", UNCLAIMED);
                r.holder = uuid(s.getString("holder"));
                r.holderName = s.getString("holder_name", "");
                r.lastSeen = s.getLong("last_seen");
                r.legendKills = s.getLong("legend_kills");
                r.awakened = s.getBoolean("awakened");
                r.lineage.addAll(s.getStringList("lineage"));
                r.deathVictim = uuid(s.getString("death.victim"));
                r.deathKiller = uuid(s.getString("death.killer"));
                r.deathTime = s.getLong("death.time");
                if (!java.util.Set.of(UNCLAIMED, HELD, LAPSED, WORLD).contains(r.status)
                        || (r.held() || HELD.equals(r.status) || WORLD.equals(r.status))
                        && (r.serial == null || r.serial.isBlank() || HELD.equals(r.status) && r.holder == null)) {
                    writable = false;
                    Eventyr.get().getLogger().severe("Invalid mythic ownership record for " + id + "; issuance disabled");
                }
            }
        }
        ConfigurationSection ps = y.getConfigurationSection("pending");
        if (ps != null) {
            for (String k : ps.getKeys(false)) {
                UUID u = uuid(k);
                if (u != null) pending.put(u, new ArrayList<>(ps.getStringList(k)));
            }
        }
    }

    /** Writes the file if anything changed; {@code async} writes off the main thread. */
    boolean save(boolean async) {
        if (!writable) return false;
        if (!dirty) return true;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        y.set("crate_guarantees", crateGuarantees.stream().map(UUID::toString).sorted().toList());
        y.set("opened_crates", openedCrates.stream().map(UUID::toString).sorted().toList());
        for (Rec r : recs.values()) {
            String b = "mythics." + r.item + ".";
            y.set(b + "serial", r.serial);
            y.set(b + "status", r.status);
            y.set(b + "holder", r.holder == null ? null : r.holder.toString());
            y.set(b + "holder_name", r.holderName);
            y.set(b + "last_seen", r.lastSeen);
            y.set(b + "legend_kills", r.legendKills);
            y.set(b + "awakened", r.awakened);
            y.set(b + "lineage", r.lineage);
            if (r.deathVictim != null) {
                y.set(b + "death.victim", r.deathVictim.toString());
                y.set(b + "death.killer", r.deathKiller == null ? null : r.deathKiller.toString());
                y.set(b + "death.time", r.deathTime);
            }
        }
        for (Map.Entry<UUID, List<String>> e : pending.entrySet()) y.set("pending." + e.getKey(), e.getValue());
        String text = y.saveToString();
        long mine = ++snapshots;
        Runnable write = () -> {
            synchronized (writeLock) {
                if (mine < written) return;
                try {
                    Files.createDirectories(file.getParent());
                    Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                    Files.writeString(tmp, text, StandardCharsets.UTF_8);
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    written = mine;
                } catch (IOException e) {
                    writable = false;
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not save mythics.yml", e);
                }
            }
        };
        if (async && Eventyr.get().isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.MythicStore").runTaskAsynchronously(Eventyr.get(), write);
        else write.run();
        return writable;
    }

    private static UUID uuid(String s) {
        if (s == null || s.isEmpty()) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
    }
}
