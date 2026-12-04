package dk.ondskabensherre.eventyr.mythic;

/** Configured rotation estimates, shared with HydraPower. These are not live damage measurements. */
public final class Mythic77Balance {
    private Mythic77Balance() {}

    /** Existing HydraPower samples for two burst outliers; audited stationary profiles for Branch and Gjallar. */
    public static double scale(String id) {
        // Owner 2026-11-06 ("is skyfire nerfed?", "he cant 1 tap sheeps"): TASK77 silently cut Skyfire to 29%,
        // Whisperwind to 18%, Branch and Gjallar to 27% of their kit damage. Removed: every mythic hits at full damage.
        // The calibration below is kept only as a record and is no longer applied.
        if (true) return 1;
        if (id == null) return 1;
        return switch (id) {
            case "skyfire_scepter" -> 80.0 / 272.48;
            case "whisperwind" -> 80.0 / 447.65;
            // Three-hit cadence, Grasp/10s, ten Grove pulses/20s, one complete crown/60s.
            case "world_tree_branch" -> 82.0 / ((54+54+92)*1.25/1.05 + 170*1.25/10
                    + 10*42*1.25/20 + 20*52*1.25/60);
            case "gjallar_horn_of_ending" -> 82.0 / gjallarRotation();
            default -> 1;
        };
    }

    private static double gjallarRotation() {
        return (45+45+78)*.96/1.05 + 6*10*(22+3*4)*.96/18
                + (5*50+4*18)*.96/18 + 100*.96/20 + (8*75+4*80+420)*.96/60;
    }

    /** Do not let Hydra fall back to base item stats for weapons with a completely scripted kit. */
    public static double rotation(String id, double previous) {
        double raw = switch(id) {
            // Documented conservative stationary profiles in tools/mythic77_audit.py.
            case "astraeons_verdict" -> ((23.4*.9*2+23.4*1.25+2*14*.65)*1.30)/1.8
                    +23.4/3.5+20.8/20+(300+42+240+30)*.65/60;
            case "serpentcoil_whip" -> (16.5*(.9+.9+.6+.8)+2*8*.75)/1.2
                    +5+24.0/3+18.0/10+33*.75/10+460*.75/60;
            case "eclipse_tome" -> 70*.8/1.2*1.2+10+11.2*3/20+16*.8/30+(240*.8+5*11.2*1.5)/60;
            case "collapsing_star" -> 60*.8/1.2+14.4*2+122*.8/30+(300+6*8)*.8/60;
            case "world_tree_branch" -> (54+54+92)*1.25/1.05+170*1.25/10
                    +10*42*1.25/20+20*52*1.25/60;
            case "gjallar_horn_of_ending" -> gjallarRotation();
            default -> previous;
        };
        return raw * scale(id);
    }
}
