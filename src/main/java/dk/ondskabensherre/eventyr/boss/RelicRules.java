package dk.ondskabensherre.eventyr.boss;

/** Pure Task76 tuning and placement lattice, shared with the offline regression harness. */
public final class RelicRules {
    private RelicRules() {}
    public static double health(double seconds, double partyDps) {
        return Math.max(10, Double.isFinite(partyDps) ? partyDps : 10) * Math.clamp(seconds, 180, 300);
    }
    public static boolean centre(int x, int z) { return Math.floorMod(x, 24) == 12 && Math.floorMod(z, 24) == 12; }
    public static boolean inFootprint(int x, int z) { return Math.abs(x) <= 31 && Math.abs(z) <= 31; }
}
