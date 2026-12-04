package dk.ondskabensherre.eventyr.worldboss;

/** Fractional knight health survives participant rescaling; the inclusive ten-second kill window uses fight ticks. */
final class TwinHealth {
    private final double[] hp = {1, 1};
    private long deadline = -1;
    boolean merged;

    double fraction(int knight) { return hp[knight]; }
    double total() { return merged ? hp[0] : (hp[0] + hp[1]) / 2; }
    long remaining(long now) { return deadline < 0 ? 0 : Math.max(0, deadline - now); }
    boolean fallen() { return !merged && (hp[0] <= 0 || hp[1] <= 0); }

    /** Returns actual credited damage, excluding overkill and hits on the fallen. */
    double damage(int knight, double amount, double pool, long now) {
        if (merged && knight != 0 || amount <= 0 || !Double.isFinite(amount)) return 0;
        revive(now);
        double max = merged ? pool : pool / 2;
        double dealt = Math.min(hp[knight] * max, amount);
        hp[knight] = Math.max(0, hp[knight] - dealt / max);
        if (!merged && hp[knight] <= 0 && deadline < 0) deadline = now + 200;
        return dealt;
    }

    /** Exactly 200 ticks remains inside the kill window; revival happens on tick 201. */
    boolean revive(long now) {
        if (merged || deadline < 0 || now <= deadline || total() <= 0) return false;
        for (int i = 0; i < 2; i++) if (hp[i] <= 0) hp[i] = 0.4;
        deadline = -1;
        return true;
    }

    boolean merge() {
        if (merged || fallen()) return false;
        hp[0] = total(); hp[1] = 0; merged = true; deadline = -1;
        return true;
    }
}
