package dk.ondskabensherre.eventyr.vanilla;

import java.util.List;

/** One entry of content/replacements.json. Field names match the JSON. */
public final class ReplacementDef {
    public String source;
    public String replaces;
    public List<Give> gives = List.of();
    public String note;

    public static final class Give {
        public String item;
        public double chance;
        public int min = 1;
        public int max = 1;
    }
}
