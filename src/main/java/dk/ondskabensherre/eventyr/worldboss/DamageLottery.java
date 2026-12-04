package dk.ondskabensherre.eventyr.worldboss;

import java.util.Map;
import java.util.UUID;

/** One half-open interval per contributor: a single draw can produce at most one signature. */
final class DamageLottery {
    private DamageLottery() {}

    static UUID pick(Map<UUID, Double> damage, double roll) {
        double total = damage.values().stream().filter(d -> Double.isFinite(d) && d > 0).mapToDouble(Double::doubleValue).sum();
        if (total <= 0 || !Double.isFinite(total)) return null;
        double remaining = Math.max(0, Math.min(Math.nextDown(1.0), roll)) * total;
        UUID last = null;
        for (var e : damage.entrySet()) {
            if (!Double.isFinite(e.getValue()) || e.getValue() <= 0) continue;
            last = e.getKey();
            remaining -= e.getValue();
            if (remaining < 0) return last;
        }
        return last;
    }
}
