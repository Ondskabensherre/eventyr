package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * plugins/Eventyr/colosseum.yml: where the arena is, whether it is built, and the leaderboard (best wave per player,
 * best parties, who already received the Champion's Laurel). Written asynchronously from a snapshot.
 */
final class Store {

    /** Bumped when the arena design changes so existing arenas are rebuilt once. */
    static final int DESIGN = 1;

    record Site(String world, int cx, int floor, int cz, int gx, int gy, int gz) {}
    record Best(UUID id, String name, int wave, long when) {}
    record PartyRun(List<String> names, int wave, long when) {}

    Site site;
    int built;
    boolean domeDirty;
    final Map<UUID, Best> players = new HashMap<>();
    final List<PartyRun> parties = new ArrayList<>();
    final Set<UUID> laurels = new HashSet<>();
    /** Laurel Token balances (the Colosseum currency, task 67). */
    final Map<UUID, Integer> tokens = new HashMap<>();
    /** Fastest kill per champion id. */
    final Map<String, ChampTime> champTimes = new HashMap<>();
    /** Best run score per player (score kept in Best.wave). */
    final Map<UUID, Best> scores = new HashMap<>();

    record ChampTime(String names, long ticks, long when) {}

    private final Path file = Eventyr.get().getDataPath().resolve("colosseum.yml");
    private long revision, writtenRevision, sequence;
    private boolean writable = true;
    record Receipt(long sequence, UUID owner, String items, int xp, String title) {}
    final Map<String, Receipt> pending = new java.util.LinkedHashMap<>();
    private final Set<String> receipts = new HashSet<>();

    /** Debit/credit, deduplication receipt and delivery payload commit in the SAME file replacement. */
    boolean transact(String key, UUID owner, int debit, int credit, String items, int xp, String title,
                     boolean trophy, String name, int score) {
        if (!writable || debit < 0 || credit < 0 || xp < 0) return false;
        if (receipts.contains(key)) return true;
        if (tokens(owner) < debit) return false;
        Integer oldTokens = tokens.get(owner);
        Best oldScore = scores.get(owner);
        boolean hadLaurel = laurels.contains(owner);
        long previous = sequence;
        tokens.put(owner, Math.addExact(tokens(owner) - debit, credit));
        if (trophy) laurels.add(owner);
        if (score > 0) score(owner, name, score);
        receipts.add(key);
        pending.put(key, new Receipt(++sequence, owner, items, xp, title));
        if (saveNow()) return true;
        pending.remove(key);
        receipts.remove(key);
        sequence = previous;
        if (oldTokens == null) tokens.remove(owner); else tokens.put(owner, oldTokens);
        if (oldScore == null) scores.remove(owner); else scores.put(owner, oldScore);
        if (!hadLaurel) laurels.remove(owner);
        return false;
    }

    boolean available() { return writable; }

    boolean acknowledge(String key) {
        Receipt receipt = pending.remove(key);
        if (receipt == null) return true;
        if (saveNow()) return true;
        pending.put(key, receipt);
        return false;
    }

    void load() {
        if (!Files.exists(file)) return;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "colosseum.yml could not be read; economy disabled to protect receipts", e);
            writable = false;
            return;
        }
        try {
            sequence = y.getLong("delivery_sequence");
            receipts.addAll(y.getStringList("receipts"));
            ConfigurationSection deliveries = y.getConfigurationSection("deliveries");
            if (deliveries != null) for (String key : deliveries.getKeys(false)) {
                ConfigurationSection r = deliveries.getConfigurationSection(key);
                if (r == null || !receipts.contains(key) || !r.isLong("sequence") && !r.isInt("sequence")
                        || r.getLong("sequence") <= 0 || r.getLong("sequence") > sequence || r.getString("items") == null)
                    throw new IllegalStateException("invalid delivery receipt " + key);
                pending.put(key, new Receipt(r.getLong("sequence"), UUID.fromString(r.getString("owner")),
                        r.getString("items"), r.getInt("xp"), r.getString("title")));
            }
        } catch (RuntimeException e) {
            writable = false;
            Eventyr.get().getLogger().log(Level.SEVERE, "Colosseum receipts unreadable; economy disabled", e);
            return;
        }
        ConfigurationSection s = y.getConfigurationSection("site");
        if (s != null) site = new Site(s.getString("world"), s.getInt("cx"), s.getInt("floor"), s.getInt("cz"),
                s.getInt("gx"), s.getInt("gy"), s.getInt("gz"));
        built = y.getInt("built", 0);
        domeDirty = y.getBoolean("dome_dirty", false);
        ConfigurationSection ps = y.getConfigurationSection("players");
        if (ps != null) for (String k : ps.getKeys(false)) {
            try {
                UUID id = UUID.fromString(k);
                players.put(id, new Best(id, ps.getString(k + ".name", "?"), ps.getInt(k + ".wave"), ps.getLong(k + ".when")));
            } catch (IllegalArgumentException ignored) {
                // skip broken rows
            }
        }
        for (Map<?, ?> m : y.getMapList("parties")) {
            Object names = m.get("names"), wave = m.get("wave"), when = m.get("when");
            if (!(names instanceof List<?> l) || !(wave instanceof Number w)) continue;
            List<String> n = new ArrayList<>();
            for (Object o : l) n.add(String.valueOf(o));
            parties.add(new PartyRun(n, w.intValue(), when instanceof Number t ? t.longValue() : 0));
        }
        ConfigurationSection ts = y.getConfigurationSection("tokens");
        if (ts != null) for (String k : ts.getKeys(false)) {
            try { tokens.put(UUID.fromString(k), ts.getInt(k)); } catch (IllegalArgumentException ignored) { /* skip */ }
        }
        ConfigurationSection cs = y.getConfigurationSection("champion_times");
        if (cs != null) for (String k : cs.getKeys(false))
            champTimes.put(k, new ChampTime(cs.getString(k + ".names", "?"), cs.getLong(k + ".ticks"), cs.getLong(k + ".when")));
        ConfigurationSection ss = y.getConfigurationSection("scores");
        if (ss != null) for (String k : ss.getKeys(false)) {
            try {
                UUID id = UUID.fromString(k);
                scores.put(id, new Best(id, ss.getString(k + ".name", "?"), ss.getInt(k + ".score"), ss.getLong(k + ".when")));
            } catch (IllegalArgumentException ignored) { /* skip */ }
        }
        for (String s2 : y.getStringList("laurels")) {
            try { laurels.add(UUID.fromString(s2)); } catch (IllegalArgumentException ignored) { /* skip */ }
        }
    }

    /** Snapshots on the main thread, writes off it. */
    void save() {
        if (!writable) return;
        String text = snapshot();
        long version = ++revision;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.Store").runTaskAsynchronously(Eventyr.get(), () -> write(version, text));
    }

    /** Synchronous save for disable (async tasks may not run any more). */
    boolean saveNow() {
        return writable && write(++revision, snapshot());
    }

    private String snapshot() {
        YamlConfiguration y = new YamlConfiguration();
        if (site != null) {
            y.set("site.world", site.world());
            y.set("site.cx", site.cx());
            y.set("site.floor", site.floor());
            y.set("site.cz", site.cz());
            y.set("site.gx", site.gx());
            y.set("site.gy", site.gy());
            y.set("site.gz", site.gz());
        }
        y.set("delivery_sequence", sequence);
        y.set("receipts", new ArrayList<>(receipts));
        for (var entry : pending.entrySet()) {
            String path = "deliveries." + entry.getKey();
            Receipt r = entry.getValue();
            y.set(path + ".sequence", r.sequence());
            y.set(path + ".owner", r.owner().toString());
            y.set(path + ".items", r.items());
            y.set(path + ".xp", r.xp());
            y.set(path + ".title", r.title());
        }
        y.set("built", built);
        y.set("dome_dirty", domeDirty);
        for (Best b : players.values()) {
            y.set("players." + b.id() + ".name", b.name());
            y.set("players." + b.id() + ".wave", b.wave());
            y.set("players." + b.id() + ".when", b.when());
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (PartyRun p : parties) list.add(Map.of("names", p.names(), "wave", p.wave(), "when", p.when()));
        y.set("parties", list);
        y.set("laurels", laurels.stream().map(UUID::toString).toList());
        for (Map.Entry<UUID, Integer> t : tokens.entrySet()) y.set("tokens." + t.getKey(), t.getValue());
        for (Map.Entry<String, ChampTime> c : champTimes.entrySet()) {
            y.set("champion_times." + c.getKey() + ".names", c.getValue().names());
            y.set("champion_times." + c.getKey() + ".ticks", c.getValue().ticks());
            y.set("champion_times." + c.getKey() + ".when", c.getValue().when());
        }
        for (Best b : scores.values()) {
            y.set("scores." + b.id() + ".name", b.name());
            y.set("scores." + b.id() + ".score", b.wave());
            y.set("scores." + b.id() + ".when", b.when());
        }
        return y.saveToString();
    }

    private boolean write(long version, String text) {
        long perfStart = System.nanoTime();
        try {
            synchronized (this) {
                // Async lock acquisition can be reversed. Never roll back a newer balance.
                if (version <= writtenRevision) return true;
                try {
                    Files.createDirectories(file.getParent());
                    Path tmp = file.resolveSibling("colosseum.yml.tmp");
                    Files.writeString(tmp, text, StandardCharsets.UTF_8);
                    try (var channel = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE)) { channel.force(true); }
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    writtenRevision = version;
                    return true;
                } catch (IOException e) {
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not save colosseum.yml", e);
                    return false;
                }
            }
        } finally { dk.ondskabensherre.eventyr.Perf.counter("io/Colosseum/journal").add(System.nanoTime() - perfStart); }
    }

    // ------------------------------------------------------------------ leaderboard

    /** Records a cleared wave for a player; returns true if it is a new personal best. */
    boolean record(UUID id, String name, int wave) {
        Best old = players.get(id);
        if (old != null && old.wave() >= wave) {
            if (!old.name().equals(name)) players.put(id, new Best(id, name, old.wave(), old.when()));
            return false;
        }
        players.put(id, new Best(id, name, wave, System.currentTimeMillis()));
        return true;
    }

    void recordParty(List<String> names, int wave) {
        if (wave <= 0) return;
        parties.add(new PartyRun(List.copyOf(names), wave, System.currentTimeMillis()));
        parties.sort(Comparator.comparingInt(PartyRun::wave).reversed().thenComparingLong(PartyRun::when));
        while (parties.size() > 20) parties.remove(parties.size() - 1);
    }

    int tokens(UUID id) {
        return tokens.getOrDefault(id, 0);
    }

    void addTokens(UUID id, int n) {
        if (n != 0) tokens.merge(id, n, Integer::sum);
    }

    /** Takes {@code n} tokens if the player has them. */
    boolean spend(UUID id, int n) {
        int have = tokens(id);
        if (have < n) return false;
        tokens.put(id, have - n);
        return true;
    }

    /** Records a champion kill time (ticks from spawn); true if it is the new fastest. */
    boolean champTime(String champ, String names, long ticks) {
        ChampTime old = champTimes.get(champ);
        if (old != null && old.ticks() <= ticks) return false;
        champTimes.put(champ, new ChampTime(names, ticks, System.currentTimeMillis()));
        return true;
    }

    /** Records a run score (stored in Best.wave); true if it is a new personal best. */
    boolean score(UUID id, String name, int score) {
        Best old = scores.get(id);
        if (old != null && old.wave() >= score) return false;
        scores.put(id, new Best(id, name, score, System.currentTimeMillis()));
        return true;
    }

    List<Best> topScores(int n) {
        return scores.values().stream().sorted(Comparator.comparingInt(Best::wave).reversed().thenComparingLong(Best::when)).limit(n).toList();
    }

    int best(UUID id) {
        Best b = players.get(id);
        return b == null ? 0 : b.wave();
    }

    List<Best> topPlayers(int n) {
        return players.values().stream()
                .sorted(Comparator.comparingInt(Best::wave).reversed().thenComparingLong(Best::when))
                .limit(n).toList();
    }
}
