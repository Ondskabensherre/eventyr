package dk.ondskabensherre.eventyr.trophy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The Hall's record book, plugins/Eventyr/trophyhall.json. Every board is "category -> player uuid -> entry"; the
 * all-time books never forget, the week books start empty every Monday (Copenhagen time). Only clean events reach
 * {@link #submit} (see TrophyModule#clean); {@link #seed} carries over numbers the server kept before the Hall existed.
 * Also holds first kills ("boss:&lt;id&gt;", "god:&lt;id&gt;"), the weekly champions and the return points of players
 * inside the Hall. Main thread only; written atomically.
 */
final class Ledger {

    enum Kind { SUM, MAX, MIN }

    static final class Entry {
        String n;      // player name at the time
        double v;      // value
        long t;        // when it was last improved (ms)
        String x;      // extra text: boss name, species, party, ...

        Entry copy() {
            Entry e = new Entry();
            e.n = n; e.v = v; e.t = t; e.x = x;
            return e;
        }
    }

    record Row(UUID id, Entry e) {}

    static final class Back {
        String w;
        double x, y, z;
        float yaw, pitch;
    }

    private static final class Data {
        Map<String, Map<String, Entry>> all = new LinkedHashMap<>();
        Map<String, Map<String, Entry>> week = new LinkedHashMap<>();
        String weekId = "";
        /** Champions crowned from the finished week {@link #crownedFrom}: category id -> uuid. */
        Map<String, String> champions = new LinkedHashMap<>();
        String crownedFrom = "";
        Map<String, Entry> firsts = new LinkedHashMap<>();
        Set<String> seeded = new LinkedHashSet<>();
        Set<String> globalSeeds = new LinkedHashSet<>();
        Map<String, Back> returns = new LinkedHashMap<>();
    }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final ZoneId ZONE = ZoneId.of("Europe/Copenhagen");

    private Data d = new Data();
    private final Path file;
    boolean dirty;
    /** Bumped on every change, so the Hall only re-renders boards when something moved. */
    long version;

    Ledger(Path file) {
        this.file = file;
    }

    static String currentWeek() {
        LocalDate now = LocalDate.now(ZONE);
        return now.get(IsoFields.WEEK_BASED_YEAR) + "-W" + String.format("%02d", now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    // ------------------------------------------------------------------ records

    /** A clean event: updates the all-time and the week book. True if it is a new personal best (or a SUM). */
    boolean submit(String cat, Kind kind, UUID id, String name, double value, String extra) {
        boolean best = apply(d.all, cat, kind, id, name, value, extra);
        apply(d.week, cat, kind, id, name, value, extra);
        changed();
        return best;
    }

    /** Old numbers from before the Hall (all-time only, never the week). */
    void seed(String cat, Kind kind, UUID id, String name, double value, String extra) {
        if (value == 0 && kind == Kind.SUM) return;
        apply(d.all, cat, kind, id, name, value, extra);
        changed();
    }

    private static boolean apply(Map<String, Map<String, Entry>> book, String cat, Kind kind, UUID id, String name,
                                 double value, String extra) {
        Map<String, Entry> board = book.computeIfAbsent(cat, k -> new LinkedHashMap<>());
        Entry e = board.get(id.toString());
        long now = System.currentTimeMillis();
        if (e == null) {
            e = new Entry();
            e.n = name; e.v = value; e.t = now; e.x = extra;
            board.put(id.toString(), e);
            return true;
        }
        if (name != null) e.n = name;
        switch (kind) {
            case SUM -> { e.v += value; e.t = now; if (extra != null) e.x = extra; return true; }
            case MAX -> { if (value > e.v) { e.v = value; e.t = now; e.x = extra; return true; } }
            case MIN -> { if (value < e.v) { e.v = value; e.t = now; e.x = extra; return true; } }
        }
        return false;
    }

    /** Best first; ties go to whoever got there first. */
    List<Row> top(String cat, Kind kind, int n, boolean week) {
        Map<String, Entry> board = (week ? d.week : d.all).get(cat);
        if (board == null || board.isEmpty()) return List.of();
        Comparator<Row> by = Comparator.comparingDouble(r -> r.e().v);
        if (kind != Kind.MIN) by = by.reversed();
        by = by.thenComparingLong(r -> r.e().t);
        List<Row> rows = new ArrayList<>(board.size());
        for (var en : board.entrySet()) {
            if (en.getValue().v == 0 && kind == Kind.SUM) continue;
            try { rows.add(new Row(UUID.fromString(en.getKey()), en.getValue())); } catch (IllegalArgumentException ignored) { }
        }
        rows.sort(by);
        return rows.size() > n ? rows.subList(0, n) : rows;
    }

    Entry get(String cat, UUID id) {
        Map<String, Entry> board = d.all.get(cat);
        return board == null ? null : board.get(id.toString());
    }

    /** Category keys starting with {@code prefix} (per-boss times, per-species fish). */
    List<String> keys(String prefix) {
        List<String> out = new ArrayList<>();
        for (String k : d.all.keySet()) if (k.startsWith(prefix)) out.add(k);
        return out;
    }

    // ------------------------------------------------------------------ firsts

    /** Records the first holder of {@code key}; false if someone already holds it. */
    boolean first(String key, UUID id, String name, String label, long at) {
        if (d.firsts.containsKey(key)) return false;
        Entry e = new Entry();
        e.n = name; e.v = 0; e.t = at; e.x = label + "|" + id;
        d.firsts.put(key, e);
        changed();
        return true;
    }

    Map<String, Entry> firsts() {
        return d.firsts;
    }

    static UUID firstHolder(Entry e) {
        int bar = e.x == null ? -1 : e.x.lastIndexOf('|');
        try { return bar < 0 ? null : UUID.fromString(e.x.substring(bar + 1)); } catch (IllegalArgumentException ex) { return null; }
    }

    static String firstLabel(Entry e) {
        int bar = e.x == null ? -1 : e.x.lastIndexOf('|');
        return bar < 0 ? String.valueOf(e.x) : e.x.substring(0, bar);
    }

    // ------------------------------------------------------------------ seeding flags

    boolean seeded(UUID id) { return d.seeded.contains(id.toString()); }
    void markSeeded(UUID id) { d.seeded.add(id.toString()); changed(); }
    boolean globalSeeded(String what) { return d.globalSeeds.contains(what); }
    void markGlobal(String what) { d.globalSeeds.add(what); changed(); }

    // ------------------------------------------------------------------ weeks

    /**
     * Rolls the week over when Monday has come: the #1 of every crowned category in the finished week becomes its
     * champion until the next roll. Returns true if the champions changed.
     */
    boolean roll() {
        String now = currentWeek();
        if (now.equals(d.weekId)) return false;
        if (!d.weekId.isEmpty()) {
            Map<String, String> crowned = new LinkedHashMap<>();
            for (Cat c : Cat.values()) {
                if (c.weekly == null) continue;
                List<Row> top = top(c.id, c.kind, 1, true);
                if (!top.isEmpty()) crowned.put(c.id, top.get(0).id().toString());
            }
            d.champions = crowned;
            d.crownedFrom = d.weekId;
        }
        d.week = new LinkedHashMap<>();
        d.weekId = now;
        changed();
        return true;
    }

    Map<String, String> champions() { return d.champions; }
    String crownedFrom() { return d.crownedFrom; }

    // ------------------------------------------------------------------ returns

    void setReturn(UUID id, Back b) { d.returns.put(id.toString(), b); changed(); save(); }
    Back getReturn(UUID id) { return d.returns.get(id.toString()); }
    void clearReturn(UUID id) { if (d.returns.remove(id.toString()) != null) { changed(); save(); } }

    // ------------------------------------------------------------------ storage

    private void changed() {
        dirty = true;
        version++;
    }

    void load() {
        d = new Data();
        if (!Files.exists(file)) return;
        try {
            Data read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (read != null) d = read;
            if (d.all == null) d.all = new LinkedHashMap<>();
            if (d.week == null) d.week = new LinkedHashMap<>();
            if (d.champions == null) d.champions = new LinkedHashMap<>();
            if (d.firsts == null) d.firsts = new LinkedHashMap<>();
            if (d.seeded == null) d.seeded = new LinkedHashSet<>();
            if (d.globalSeeds == null) d.globalSeeds = new LinkedHashSet<>();
            if (d.returns == null) d.returns = new LinkedHashMap<>();
            if (d.weekId == null) d.weekId = "";
            if (d.crownedFrom == null) d.crownedFrom = "";
        } catch (IOException | JsonParseException e) {
            // keep the broken file for the owner; a fresh book is written next to it only after a rename
            Eventyr.get().getLogger().log(Level.WARNING, "trophyhall.json could not be read; starting a fresh record book", e);
            try { Files.move(file, file.resolveSibling("trophyhall.broken-" + System.currentTimeMillis() + ".json")); } catch (IOException ignored) { }
        }
        version++;
    }

    void save() {
        Path tmp = file.resolveSibling("trophyhall.json.tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(tmp, GSON.toJson(d), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save trophyhall.json", e);
        }
    }

    /** Player count per board, for /trophyhall status. */
    Map<String, Integer> sizes() {
        Map<String, Integer> out = new HashMap<>();
        d.all.forEach((k, v) -> out.put(k, v.size()));
        return out;
    }
}
