package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** One durable group draw and token wallet; offline contributors never need a physical reward copy. */
public final class BossBountyLedger {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    static final class Data {
        String day = "";
        List<String> targets = new ArrayList<>();
        Set<String> unlocked = new HashSet<>(), killed = new HashSet<>(), claims = new HashSet<>();
        Map<String, Integer> tokens = new HashMap<>();
        Set<String> weeklyReceipts = new HashSet<>();
    }
    private final Path path;
    private Data data = new Data();
    private boolean writable = true;

    public BossBountyLedger(Path path) throws IOException {
        this.path = path;
        if (Files.exists(path)) {
            try {
                data = JSON.fromJson(Files.readString(path), Data.class);
                if (data == null || data.targets == null || data.unlocked == null || data.killed == null
                        || data.claims == null || data.tokens == null || data.day == null || data.weeklyReceipts == null) throw new IOException("Invalid bounty ledger");
            } catch (RuntimeException e) { throw new IOException("Invalid bounty ledger; refusing to reset wallets", e); }
        }
    }

    public static String day(ZonedDateTime now) {
        return (now.getHour() < 6 ? now.toLocalDate().minusDays(1) : now.toLocalDate()).toString();
    }

    private void commit(Data before) {
        if (!writable) { data = before; throw new IllegalStateException("Bounty ledger is read-only"); }
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, JSON.toJson(data));
            try { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) {
            data = before;
            writable = false;
            throw new IllegalStateException("Could not commit bounty ledger", e);
        }
    }
    private Data copy() { return JSON.fromJson(JSON.toJson(data), Data.class); }

    public void discover(Collection<String> unlocked, Collection<String> killed) {
        if (data.unlocked.containsAll(unlocked) && data.killed.containsAll(killed)) return;
        Data before = copy();
        data.unlocked.addAll(unlocked); data.unlocked.addAll(killed); data.killed.addAll(killed);
        commit(before);
    }

    /** Fill vacant slots as the group discovers more bosses; never reroll a surviving target mid-day. */
    public List<String> draw(String day, Collection<String> released, Random random) {
        Data before = copy();
        if (!day.equals(data.day)) { data.day = day; data.targets.clear(); data.claims.clear(); }
        data.targets.removeIf(id -> !released.contains(id));
        List<String> pool = new ArrayList<>(released);
        pool.removeIf(id -> !data.unlocked.contains(id) || data.targets.contains(id));
        Collections.shuffle(pool, random);
        for (String id : pool) { if (data.targets.size() >= 2) break; data.targets.add(id); }
        if (!JSON.toJson(before).equals(JSON.toJson(data))) commit(before);
        return List.copyOf(data.targets);
    }

    public Set<UUID> victory(String boss, Collection<UUID> contributors) {
        Data before = copy();
        data.unlocked.add(boss); data.killed.add(boss);
        Set<UUID> paid = new HashSet<>();
        if (data.targets.contains(boss)) for (UUID id : contributors) {
            if (data.claims.add(boss + ":" + id)) {
                data.tokens.merge(id.toString(), 1, Integer::sum); paid.add(id);
            }
        }
        commit(before);
        return paid;
    }
    public boolean killed(String boss) { return data.killed.contains(boss); }
    /** Receipt survives daily resets; replaying the weekly reward outbox never mints more tokens. */
    public void creditWeekly(UUID player, String receipt, int amount) {
        if (amount < 1 || amount > 2 || !receipt.startsWith("weekly:")) throw new IllegalArgumentException("Invalid weekly token credit");
        if (data.weeklyReceipts.contains(receipt)) return;
        Data before = copy();
        data.weeklyReceipts.add(receipt);
        data.tokens.merge(player.toString(), amount, Integer::sum);
        commit(before);
    }
    public boolean claimed(String boss, UUID id) { return data.claims.contains(boss + ":" + id); }
    public int balance(UUID id) { return Math.max(0, data.tokens.getOrDefault(id.toString(), 0)); }
    public boolean spend(UUID id) {
        if (balance(id) < 3) return false;
        Data before = copy(); data.tokens.put(id.toString(), balance(id) - 3); commit(before); return true;
    }
    public static int scoutPrice(int normal, boolean killed) { return killed ? normal : (normal + 1) / 2; }
}
