package dk.ondskabensherre.eventyr.content;

import java.util.List;
import java.util.Map;

/** One entry of content/sets.json: four armor pieces and the bonus for wearing all of them. */
public final class SetDef {
    public String id;
    public String name;
    public int tier;
    public List<String> pieces = List.of();
    public String bonus_text;
    public Bonus bonus = new Bonus();

    public static final class Bonus {
        public List<AbilityRef> abilities = List.of();
        public Map<String, Double> stats = Map.of();
    }
}
