package dk.ondskabensherre.eventyr.content;

import java.util.List;
import java.util.Map;

/** The non-weapon parts of content/mythics.json: controls, meter, combo timing and the ownership rules. */
public final class MythicRules {
    public Map<String, String> controls = Map.of();
    public Meter ultimate_meter = new Meter();
    public Combo combo = new Combo();
    public List<Rule> bond_rules = List.of();

    public static final class Meter {
        public int max = 100;
        public double per_damage_dealt = 1.0;
        public double per_damage_taken = 0.5;
        public int decay_after_seconds_idle = 30;
    }

    public static final class Combo {
        public int window_ticks = 24;
    }

    public static final class Rule {
        public String id;
        public String title;
        public String text;
    }
}
