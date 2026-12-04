package dk.ondskabensherre.eventyr.end;

/** Stable 512-block provinces; neither population order nor server restarts change their identity. */
public final class EndRegions {
    public static final String[] IDS = {"glasswake_reef", "sunken_firmament", "hush_cathedral"};
    public static final String[] NAMES = {"Glasswake Reef", "The Sunken Firmament", "The Hush Cathedral"};
    public static final String[] MATERIALS = {"glasswake_prism", "fallen_star_pearl", "hush_filament"};
    public static final int[] COLORS = {0x58E9CB, 0xF6BE69, 0xB798EA};
    private EndRegions() {}
    public static int region(int x, int z) {
        return Math.floorMod(Math.floorDiv(x, 512) + 2 * Math.floorDiv(z, 512), 3);
    }
    public static boolean outer(int x, int z) { return (long)x*x + (long)z*z >= 1_048_576L; }
    public static boolean site(int cx, int cz) { return Math.floorMod(cx, 16)==8 && Math.floorMod(cz, 16)==8 && outer(cx*16,cz*16); }
    public static double pool(double dps, int seconds) { return Math.max(100, dps * seconds * dk.ondskabensherre.eventyr.boss.BossHealth.mult()); }
}
