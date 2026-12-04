package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.end.HydraPower;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import java.util.*;

/** Gear-aware sizing with a gentle party term. No shrink on departure, gear swap or reconnect. */
final class ProgressionPool {
    private final Map<UUID, Double> output = new HashMap<>();
    double observe(Player p, List<LivingEntity> allies, double armor, double partyGrowth) {
        var estimate = HydraPower.measure(p, allies);
        double dps = Math.clamp(estimate.dps(), 10, 2000);
        double old = output.getOrDefault(p.getUniqueId(), 0d);
        output.merge(p.getUniqueId(), dps, Math::max);
        if (dps > old * 1.05) dk.ondskabensherre.eventyr.Eventyr.get().getLogger().info("[World boss power] " + p.getName() + " " + estimate);
        return budget(output.values(), armor, partyGrowth);
    }
    static double budget(Collection<Double> output, double armor, double partyGrowth) {
        double average = output.stream().mapToDouble(Double::doubleValue).average().orElse(10);
        // 2026-11-06 owner: every boss ~6 minutes for whoever fights it, solo scaled to solo. Party growth 1.0 on the
        // gear-aware bosses keeps the time the same for 1..6 equal fighters.
        return average * 360 * (1 - Math.clamp(armor, 0, .8)) * (1 + partyGrowth * (Math.min(6, output.size()) - 1));
    }
}
