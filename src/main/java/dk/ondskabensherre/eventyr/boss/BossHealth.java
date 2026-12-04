package dk.ondskabensherre.eventyr.boss;

/**
 * Owner 2026-11-06: "all things have too much hp including world bosses". One global multiplier on every boss health
 * pool (structure bosses, world bosses, End guardians, the dragon and the Hydra). Config balance.boss_health, default 0.6.
 */
public final class BossHealth {
    private BossHealth() {}

    public static double mult() {
        double v = dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getDouble("balance.boss_health", 0.6);
        return Double.isFinite(v) && v > 0 ? v : 0.6;
    }
}
