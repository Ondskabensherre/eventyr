package dk.ondskabensherre.eventyr.mastery;

/** Item-local progression. Identical thresholds and perk scale apply to ordinary and mythic weapons. */
public final class MasteryRules {
    private MasteryRules() {}
    public static double threshold(int level) { return 75.0 * (level - 1) * (level - 1); }
    public static int level(double xp) {
        if (!Double.isFinite(xp)) return 1;
        return Math.clamp(1 + (int) Math.sqrt(Math.max(0, xp) / 75), 1, 10);
    }
    public static double add(double old, double gain) {
        if (!Double.isFinite(old) || old < 0) old = 0;
        return Double.isFinite(gain) && gain > 0 ? Math.min(threshold(10), old + gain) : old;
    }
    public static String perk(String type) {
        return switch (type) {
            case "spear", "whip" -> "+1 block melee reach";
            case "dagger", "gauntlet", "sword", "axe", "greatsword", "scythe", "hammer", "mace" -> "+5% attack speed";
            default -> "+5% ranged / spell damage";
        };
    }
}
