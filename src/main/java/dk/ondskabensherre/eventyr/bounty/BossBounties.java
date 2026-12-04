package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.util.*;

/** Shared real-day boss hunts. Tokens are a durable, non-tradeable wallet shown on every board and at the Forge. */
public final class BossBounties implements Module, Listener {
    private record Target(String id, String name, String arena, boolean world, boolean enabled) {}
    private final Map<String, Target> bosses = new LinkedHashMap<>();
    private BossBountyLedger ledger;
    private BukkitTask task;
    private List<String> targets = List.of();
    public static BossBounties get() { return Eventyr.get().module(BossBounties.class); }

    @Override public void enable() {
        try { ledger = new BossBountyLedger(Eventyr.get().getDataPath().resolve("boss-bounties.json")); }
        catch (IOException e) { throw new IllegalStateException("Boss bounties could not load safely", e); }
        loadDefinitions();
        // Paper exposes offline PDC read-only. Migrate the whole small group's previous progress, not just today's logins.
        for (OfflinePlayer p : Bukkit.getOfflinePlayers()) observe(p);
        refresh();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.bounty.BossBounties").runTaskTimer(Eventyr.get(), () -> {
            for (Player p : Bukkit.getOnlinePlayers()) observe(p);
            refresh();
        }, 100L, 100L);
        CommandHub.register(Commands.literal("bounty").executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p) show(p);
            return 1;
        }), "Today's shared boss bounties and Armor Tokens");
    }
    @Override public void disable() { if (task != null) task.cancel(); }
    @Override public void reload() { loadDefinitions(); refresh(); }

    private void loadDefinitions() {
        bosses.clear();
        for (String file : List.of("bosses", "worldbosses")) {
            JsonElement raw = Eventyr.get().content().raw(file);
            if (raw == null) continue;
            var list = raw.isJsonArray() ? raw.getAsJsonArray() : raw.getAsJsonObject().getAsJsonArray("bosses");
            if (list == null) continue;
            for (JsonElement e : list) {
                var b = e.getAsJsonObject();
                String id = b.get("id").getAsString();
                bosses.put(id, new Target(id, b.has("name") ? b.get("name").getAsString() : id,
                        b.has("arena") ? b.get("arena").getAsString() : null,
                        file.equals("worldbosses"), !b.has("enabled") || b.get("enabled").getAsBoolean()));
            }
        }
    }
    private void observe(OfflinePlayer player) {
        var pdc = player.getPersistentDataContainer();
        Set<String> kills = new HashSet<>(), unlocked = new HashSet<>();
        for (String key : List.of("unique_bosses", "unique_worldbosses")) {
            String raw = pdc.getOrDefault(Keys.key("set_" + key), PersistentDataType.STRING, "");
            if (!raw.isBlank()) kills.addAll(List.of(raw.split(",")));
        }
        String structures = pdc.getOrDefault(Keys.key("set_unique_structures"), PersistentDataType.STRING, "");
        Set<String> found = new HashSet<>(List.of(structures.split(",")));
        for (Target t : bosses.values()) if (t.arena != null && found.contains(t.arena)) unlocked.add(t.id);
        ledger.discover(unlocked, kills);
    }
    private void refresh() {
        List<String> released = bosses.values().stream().filter(t -> BossReserve.enabled(t.id, t.enabled, t.world))
                .map(Target::id).toList();
        targets = ledger.draw(BossBountyLedger.day(ZonedDateTime.now()), released, new Random());
    }
    /** Encounter announcements unlock world bosses without requiring a first kill. */
    public static void unlock(String boss) {
        BossBounties m = get();
        if (m != null) { m.ledger.discover(List.of(boss), List.of()); m.refresh(); }
    }
    public static void victory(String boss, Map<UUID, Double> damage) {
        BossBounties m = get();
        if (m == null) return;
        m.refresh();
        Set<UUID> contributors = new HashSet<>();
        damage.forEach((id, dealt) -> { if (Double.isFinite(dealt) && dealt > 0) contributors.add(id); });
        for (UUID id : m.ledger.victory(boss, contributors)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "tokens", 1);
                p.sendMessage(Component.text("Boss bounty complete! +1 Armor Token (" + m.ledger.balance(id) + " total).", NamedTextColor.GOLD));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .7f, 1.4f);
            }
        }
        m.refresh();
    }
    public static int tokens(Player p) { BossBounties m = get(); return m == null ? 0 : m.ledger.balance(p.getUniqueId()); }
    public static boolean weeklyTokens(UUID player, String receipt, int amount) {
        BossBounties m = get();
        if (m == null) return false;
        m.ledger.creditWeekly(player, receipt, amount); return true;
    }
    public static boolean spend(Player p) { BossBounties m = get(); return m != null && m.ledger.spend(p.getUniqueId()); }
    public static boolean killed(String boss) { BossBounties m = get(); return m == null || m.ledger.killed(boss); }

    public List<Component> lines(Player p) {
        refresh();
        List<Component> out = new ArrayList<>();
        out.add(Component.text("Boss bounties reset daily at 06:00 server time.", NamedTextColor.GRAY));
        for (String id : targets) {
            Target b = bosses.get(id);
            boolean claimed = ledger.claimed(id, p.getUniqueId());
            out.add(Component.text(b.name + (claimed ? " - token claimed today" : " - contribute for 1 Armor Token"),
                    claimed ? NamedTextColor.GREEN : NamedTextColor.GOLD));
        }
        if (targets.size() < 2) out.add(Component.text("Discover more released boss arenas to unlock the remaining hunt.", NamedTextColor.GRAY));
        out.add(Component.text("Armor Tokens: " + tokens(p) + " | 3 = one guaranteed Forge tier in your chosen slot (up to T8).", NamedTextColor.YELLOW));
        return out;
    }
    private void show(Player p) { lines(p).forEach(p::sendMessage); }
    @EventHandler public void join(PlayerJoinEvent e) { observe(e.getPlayer()); }

    /** Temporary gold locator targets; the journal owns marker lifecycle, and no saved waypoint slots are used. */
    public static Map<String, Location> locations(Player p) {
        BossBounties m = get();
        if (m == null) return Map.of();
        Map<String, Location> out = new LinkedHashMap<>();
        StructureModule sm = StructureModule.get();
        WorldBossModule wb = WorldBossModule.get();
        for (String id : m.targets) {
            Target t = m.bosses.get(id);
            if (t == null || m.ledger.claimed(id, p.getUniqueId()) || !BossReserve.enabled(id, t.enabled, t.world)) continue;
            Location nearest = t.world ? wb == null ? null : wb.bountyLocation(id) : sm == null || t.arena == null ? null
                    : sm.locations(t.arena).stream().filter(l -> l.getWorld() == p.getWorld())
                    .min(Comparator.comparingDouble(l -> l.distanceSquared(p.getLocation()))).orElse(null);
            if (nearest != null && nearest.getWorld() == p.getWorld()) out.put("Bounty: " + t.name, nearest);
        }
        return out;
    }
}
