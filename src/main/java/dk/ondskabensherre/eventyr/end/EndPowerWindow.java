package dk.ondskabensherre.eventyr.end;

import java.util.*;
import java.util.function.*;
import org.bukkit.entity.*;

/** Encounter-local half-second cache. All players in a window share one nearby-allies scan.
 * Gear changes invalidate that player's estimate immediately; ally membership refreshes within ten ticks. */
final class EndPowerWindow {
    private int window = Integer.MIN_VALUE;
    private List<LivingEntity> allies;
    private record Estimate(int gear, double dps) {}
    private final Map<UUID, Estimate> players = new HashMap<>();

    double measure(Player p, int tick, Supplier<List<LivingEntity>> scan) {
        return estimate(p.getUniqueId(), Arrays.hashCode(p.getInventory().getContents()), tick, scan,
                nearby -> HydraPower.measure(p, nearby).dps());
    }

    double estimate(UUID player, int gear, int tick, Supplier<List<LivingEntity>> scan,
                    ToDoubleFunction<List<LivingEntity>> measure) {
        int next = Math.floorDiv(tick, 10);
        if (window != next) { window = next; allies = null; players.clear(); }
        Estimate old = players.get(player);
        if (old != null && old.gear() == gear) return old.dps();
        if (allies == null) allies = List.copyOf(scan.get());
        double dps = measure.applyAsDouble(allies);
        players.put(player, new Estimate(gear, dps));
        return dps;
    }
}
