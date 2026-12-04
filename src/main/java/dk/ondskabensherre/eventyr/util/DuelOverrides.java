package dk.ondskabensherre.eventyr.util;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Pairs of teammates who may hurt each other right now (accepted /duel). Expires automatically. */
public final class DuelOverrides {
    private DuelOverrides() {}

    private static final Map<Set<UUID>, Long> UNTIL = new ConcurrentHashMap<>();

    public static void allow(Player a, Player b, long millis) {
        UNTIL.put(Set.of(a.getUniqueId(), b.getUniqueId()), System.currentTimeMillis() + millis);
    }

    public static void end(Player a, Player b) {
        end(a.getUniqueId(), b.getUniqueId());
    }

    /** Cleanup also works after one player has disconnected. */
    public static void end(UUID a, UUID b) { UNTIL.remove(Set.of(a, b)); }

    public static boolean allowed(Player a, Player b) {
        if (a.equals(b)) return false;
        Long until = UNTIL.get(Set.of(a.getUniqueId(), b.getUniqueId()));
        if (until == null) return false;
        if (until < System.currentTimeMillis()) { end(a, b); return false; }
        return true;
    }

    /** Includes the countdown: companion utility must already be asleep before the first duel hit. */
    public static boolean active(UUID player) {
        long now = System.currentTimeMillis();
        return UNTIL.entrySet().stream().anyMatch(e -> e.getValue() >= now && e.getKey().contains(player));
    }
}
