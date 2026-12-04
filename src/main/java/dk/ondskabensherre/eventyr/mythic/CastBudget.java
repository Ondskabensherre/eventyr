package dk.ondskabensherre.eventyr.mythic;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One damage allowance per victim for the entire move, including delayed and summoned hits. */
final class CastBudget {
    private final Map<UUID, Double> spent = new HashMap<>();

    double take(UUID target, double maximum, double amount) {
        if (!Double.isFinite(amount) || !Double.isFinite(maximum) || amount <= 0 || maximum <= 0) return 0;
        double used = spent.getOrDefault(target, 0.0);
        double give = Math.max(0, Math.min(amount, maximum - used));
        if (give > 0) spent.put(target, used + give);
        return give;
    }
}
