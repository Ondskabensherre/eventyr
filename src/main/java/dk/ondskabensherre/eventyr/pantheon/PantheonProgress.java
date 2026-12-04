package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ReturnTickets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * Player-side Pantheon state: the attunement earned by spending a Hydra shard, the god ladder
 * (weakest first, enum order) and the single reward path for a real (non-practice) clear.
 */
public final class PantheonProgress {
    /** Set once a Shard of the Sealed Gate has been spent at the End fountain. Re-entry is free afterwards. */
    static final NamespacedKey ATTUNED = Keys.key("pantheon_attuned");
    /** Comma list of god ids this player helped defeat for real. */
    static final NamespacedKey CLEARED = Keys.key("pantheon_cleared");
    /** A contributor needs at least this share of all credited damage to receive loot and a ladder clear. */
    static final double MIN_SHARE = 0.002;   // owner 2026-11-06 "drops dont work": one heavy hitter pushed everyone else under 3%

    private PantheonProgress() {
    }

    public static boolean attuned(Player p) {
        // Owner 2026-11-06: "make everyone unlock it ... no matter where they are" (config pantheon.open_to_all).
        if (dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getBoolean("pantheon.open_to_all", true)) return true;
        return p.getPersistentDataContainer().has(ATTUNED);
    }

    static void attune(Player p) {
        p.getPersistentDataContainer().set(ATTUNED, PersistentDataType.BYTE, (byte) 1);
        p.saveData();
    }

    public static Set<String> cleared(Player p) {
        String raw = p.getPersistentDataContainer().get(CLEARED, PersistentDataType.STRING);
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String s : raw.split(",")) {
                if (PantheonGod.find(s) != null) out.add(s);
            }
        }
        return out;
    }

    static boolean cleared(Player p, PantheonGod g) {
        return cleared(p).contains(g.id());
    }

    /** The ladder: a god can be challenged once every weaker god has been cleared by this player. */
    static boolean unlocked(Player p, PantheonGod g) {
        Set<String> done = cleared(p);
        for (PantheonGod before : PantheonGod.values()) {
            if (before == g) return true;
            if (!done.contains(before.id())) return false;
        }
        return true;
    }

    /** The next god on this player's ladder, or null when all seven are cleared. */
    static PantheonGod next(Player p) {
        Set<String> done = cleared(p);
        return Arrays.stream(PantheonGod.values()).filter(g -> !done.contains(g.id())).findFirst().orElse(null);
    }

    static void markCleared(Player p, PantheonGod g) {
        Set<String> done = cleared(p);
        if (done.add(g.id())) {
            p.getPersistentDataContainer().set(CLEARED, PersistentDataType.STRING, String.join(",", done));
            p.saveData();
        }
    }

    /**
     * Runs exactly once per real clear (callers guard with their own flag). Online contributors with at least
     * MIN_SHARE of the credited damage get the god's loot through ReturnTickets (full inventories are safe) and
     * a ladder clear. Offline contributors get nothing; there is no delivery queue for Pantheon loot.
     */
    static void award(PantheonGod god, Map<UUID, Double> contributions) {
        award(god, contributions, Double.POSITIVE_INFINITY);
    }

    static void award(PantheonGod god, Map<UUID, Double> contributions, double seconds) {
        if (!PantheonModule.enabled()) return;
        double total = contributions.values().stream().filter(v -> v != null && v > 0).mapToDouble(Double::doubleValue).sum();
        if (total <= 0) return;
        var fighters = contributions.entrySet().stream().filter(e -> e.getValue() != null && e.getValue() / total >= MIN_SHARE)
            .map(e -> Bukkit.getPlayer(e.getKey())).filter(java.util.Objects::nonNull).toList();
        String receipt = UUID.randomUUID().toString();
        dk.ondskabensherre.eventyr.weekly.WeeklyModule.event("god", 1, god.id(), fighters, receipt);
        if (seconds > 0 && seconds < 360 && fighters.stream().allMatch(dk.ondskabensherre.eventyr.weekly.WeeklyModule::clean))
            dk.ondskabensherre.eventyr.weekly.WeeklyModule.event("fast_god", 1, god.id(), fighters, receipt);
        // Owner 2026-11-06 "must show percentage after": everyone in the fight sees each fighter's share of the damage.
        java.util.List<Map.Entry<UUID, Double>> board = contributions.entrySet().stream()
            .filter(x -> x.getValue() != null && x.getValue() > 0)
            .sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).toList();
        Component header = Component.text(god.display + " - damage dealt", NamedTextColor.GOLD);
        java.util.List<Component> rows = new java.util.ArrayList<>();
        for (var x : board) {
            String name = Bukkit.getOfflinePlayer(x.getKey()).getName();
            rows.add(Component.text(String.format(java.util.Locale.ROOT, "  %-16s %5.1f%%  (%,.0f)", name == null ? "?" : name,
                100 * x.getValue() / total, x.getValue()), NamedTextColor.YELLOW));
        }
        for (var x : board) {
            Player viewer = Bukkit.getPlayer(x.getKey());
            if (viewer == null) continue;
            viewer.sendMessage(header);
            rows.forEach(viewer::sendMessage);
        }
        Random random = new Random();
        for (Map.Entry<UUID, Double> e : contributions.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || e.getValue() == null || e.getValue() / total < MIN_SHARE) continue;
            boolean first = !cleared(p, god);
            Map<String, Integer> loot = switch (god) {
                case THOR -> ThorRewards.roll(random);
                case ZEUS -> ZeusRewards.roll(random);
                default -> GodRewards.roll(god, random);
            };
            loot.forEach((item, count) -> {
                var stack = ItemModule.get().create(item, count);
                if (stack != null) ReturnTickets.give(p, stack);
            });
            markCleared(p, god);
            dk.ondskabensherre.eventyr.trophy.Records.god(p, god.id(), god.display);
            if (god == PantheonGod.STEVE) {
                dk.ondskabensherre.eventyr.title.TitleModule.grant(p, "the_last_player");
            }
            String got = loot.entrySet().stream().map(x -> x.getValue() + "x " + x.getKey().replace('_', ' ')).collect(Collectors.joining(", "));
            p.sendMessage(Component.text(god.display + " defeated. Reward: " + got + ".", NamedTextColor.GOLD));
            if (first) {
                PantheonGod next = next(p);
                p.sendMessage(Component.text(next == null
                        ? "Every throne in the Hall remembers your name. The ladder is complete."
                        : "First clear recorded. Next on your ladder: " + next.display + " (/pantheon road " + next.id() + ").",
                    NamedTextColor.LIGHT_PURPLE));
            }
        }
    }
}
