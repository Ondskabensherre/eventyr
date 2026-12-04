package dk.ondskabensherre.eventyr.mythic;

/** Server-free rules shared by the director and its regression tests. HP is virtual, like the Twin Wardens. */
final class WatcherRules {
    static final double HEALTH = 50_000, HIT_CAP = 240;
    private WatcherRules() {}
    static boolean night(long time) { long t = Math.floorMod(time, 24000); return t >= 13000 && t <= 23000; }
    static int phase(double hp) { return hp > HEALTH * .7 ? 0 : hp > HEALTH * .35 ? 1 : 2; }
    static double radius(int phase, int age) { return phase == 0 ? 20 : phase == 1 ? 17 : Math.max(12, 15 - age / 6000.0); }
    static double take(double hp, double damage) { return Double.isFinite(damage) ? Math.min(hp, Math.max(0, Math.min(HIT_CAP, damage))) : 0; }
}
