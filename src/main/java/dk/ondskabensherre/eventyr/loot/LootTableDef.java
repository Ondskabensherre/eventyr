package dk.ondskabensherre.eventyr.loot;

import java.util.List;

/** One entry of content/loot_tables.json. Field names match the JSON. */
public final class LootTableDef {
    public String id;
    public int armor_tier;
    public int[] rolls = {1, 1};
    public List<Entry> entries = List.of();
    public List<String> vanilla_tables;

    public static final class Entry {
        public String item;
        public int weight = 1;
        public int min = 1;
        public int max = 1;
    }
}
