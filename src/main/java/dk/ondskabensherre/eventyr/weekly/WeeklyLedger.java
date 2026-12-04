package dk.ondskabensherre.eventyr.weekly;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** All progress, claims and reward obligations commit together; a failed write rolls back and fails closed. */
public final class WeeklyLedger {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    public record Reward(String receipt, String player, String week, int slot, int tokens, boolean crest) {}
    static final class Data {
        String week = "";
        List<String> goals = new ArrayList<>();
        Map<String, Integer> progress = new HashMap<>();
        Map<String, Set<String>> distinct = new HashMap<>();
        Set<String> claims = new HashSet<>(), participants = new HashSet<>(), events = new HashSet<>();
        Map<String, Integer> weeklyTokens = new HashMap<>();
        Map<String, Set<String>> cosmetics = new HashMap<>();
        Map<String, Reward> pending = new LinkedHashMap<>();
    }
    private final Path path;
    private Data data = new Data();
    private boolean writable = true;

    public WeeklyLedger(Path path) throws IOException {
        this.path = path;
        if (Files.exists(path)) try {
            var raw = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            for (String required : List.of("week", "goals", "progress", "distinct", "claims", "participants", "events", "weeklyTokens", "cosmetics", "pending"))
                if (!raw.has(required) || raw.get(required).isJsonNull()) throw new IOException("Missing weekly ledger field: " + required);
            data = JSON.fromJson(raw, Data.class);
            if (data == null || data.week == null || data.goals == null || data.progress == null || data.distinct == null
                || data.claims == null || data.participants == null || data.events == null || data.weeklyTokens == null
                || data.cosmetics == null || data.pending == null) throw new IOException("Incomplete weekly ledger");
            if (!data.week.isEmpty()) LocalDate.parse(data.week);
            if (!data.goals.isEmpty() && (data.goals.size() != 6 || new HashSet<>(data.goals).size() != 6))
                throw new IOException("Invalid weekly draw");
            data.goals.forEach(Challenges::find);
        } catch (RuntimeException e) { throw new IOException("Invalid weekly ledger; refusing to erase claims", e); }
    }
    /** Same local 06:00 boundary as Task59, then previous-or-same Monday (no fixed 168-hour DST arithmetic). */
    public static String week(ZonedDateTime now) {
        LocalDate day = now.getHour() < 6 ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
    }
    public static ZonedDateTime nextReset(ZonedDateTime now) {
        return LocalDate.parse(week(now)).plusWeeks(1).atTime(6, 0).atZone(now.getZone());
    }
    private Data copy() { return JSON.fromJson(JSON.toJson(data), Data.class); }
    private void commit(Data before) {
        if (!writable) { data = before; throw new IllegalStateException("Weekly ledger is read-only"); }
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            byte[] bytes = JSON.toJson(data).getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                var buffer = java.nio.ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            try { Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { data = before; writable = false; throw new IllegalStateException("Could not commit weekly ledger", e); }
    }
    public boolean reset(ZonedDateTime now, Random random) {
        String week = week(now);
        // Clock corrections must never reopen a previously paid week.
        if (!data.week.isEmpty() && week.compareTo(data.week) <= 0) return false;
        Data before = copy();
        data.week = week; data.goals = Challenges.draw(random);
        data.progress.clear(); data.distinct.clear(); data.claims.clear(); data.participants.clear();
        data.events.clear(); data.weeklyTokens.clear();
        // Undelivered rewards and permanent cosmetic unlocks survive the reset.
        commit(before); return true;
    }
    public String week() { return data.week; }
    public List<Challenges.Goal> goals() { return data.goals.stream().map(Challenges::find).toList(); }
    private String key(Challenges.Goal g, UUID player) { return g.id() + ":" + (g.group() ? "group" : player); }
    public int progress(Challenges.Goal g, UUID player) { return data.progress.getOrDefault(key(g, player), 0); }
    public boolean claimed(UUID player, int slot) { return data.claims.contains(player + ":" + slot); }
    public boolean eligible(UUID player) { return data.participants.contains(player.toString()); }

    /** One source event may credit several fighters, but shared progress increments only once. */
    public List<Integer> record(String metric, int value, String detail, Collection<UUID> players, String receipt) {
        if (value <= 0 || players.isEmpty() || data.goals.isEmpty() || receipt == null) return List.of();
        String event = metric + ":" + receipt;
        if (data.events.contains(event)) return List.of();
        Data before = copy();
        Set<UUID> unique = new HashSet<>(players);
        unique.forEach(p -> data.participants.add(p.toString()));
        List<Integer> changed = new ArrayList<>();
        for (int i = 0; i < data.goals.size(); i++) {
            Challenges.Goal g = Challenges.find(data.goals.get(i));
            if (!g.metric().equals(metric)) continue;
            for (UUID p : unique) {
                String k = key(g, p);
                int old = data.progress.getOrDefault(k, 0);
                int next = switch (g.mode()) {
                    case SUM -> (int)Math.min(g.target(), (long)old + value);
                    case MAX -> Math.min(g.target(), Math.max(old, value));
                    case DISTINCT -> {
                        Set<String> set = data.distinct.computeIfAbsent(k, ignored -> new HashSet<>());
                        if (detail != null && Set.of("keelwarden", "cantor_of_absence").contains(detail)) set.add(detail);
                        yield Math.min(g.target(), set.size());
                    }
                };
                if (old != next) { data.progress.put(k, next); if (!changed.contains(i)) changed.add(i); }
                if (g.group()) break;
            }
        }
        data.events.add(event);
        commit(before); return changed;
    }
    public boolean claim(UUID player, int slot, String expectedWeek) {
        if (!data.week.equals(expectedWeek) || slot < 0 || slot >= data.goals.size() || claimed(player, slot)) return false;
        Challenges.Goal g = Challenges.find(data.goals.get(slot));
        if (progress(g, player) < g.target()) return false;
        Data before = copy();
        boolean crest = data.claims.stream().noneMatch(s -> s.startsWith(player + ":"));
        data.claims.add(player + ":" + slot);
        int tokens = (slot == 0 || slot == 3) && data.weeklyTokens.getOrDefault(player.toString(), 0) < 2 ? 1 : 0;
        data.weeklyTokens.merge(player.toString(), tokens, Integer::sum);
        String receipt = "weekly:" + data.week + ":" + player + ":" + slot;
        data.pending.put(receipt, new Reward(receipt, player.toString(), data.week, slot, tokens, crest));
        Set<String> owned = data.cosmetics.computeIfAbsent(player.toString(), ignored -> new HashSet<>());
        if (slot == 2) owned.add("weekly_wayfarer");
        if (slot == 5) owned.add("gold_trail");
        if (java.util.stream.IntStream.range(0, 6).allMatch(i -> claimed(player, i))) {
            owned.add("sixfold_challenger"); owned.add("prism_trail");
        }
        commit(before); return true;
    }
    public Set<String> cosmetics(UUID player) { return Set.copyOf(data.cosmetics.getOrDefault(player.toString(), Set.of())); }
    public List<Reward> pending() { return List.copyOf(data.pending.values()); }
    public void delivered(String receipt) {
        if (!data.pending.containsKey(receipt)) return;
        Data before = copy(); data.pending.remove(receipt); commit(before);
    }
}
