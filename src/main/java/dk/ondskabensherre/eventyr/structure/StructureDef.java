package dk.ondskabensherre.eventyr.structure;

import java.util.List;

/** One entry of content/structures.json. Field names match the JSON. */
public final class StructureDef {
    public String id;
    public String name;
    public String generator;
    /** Task76 landmarks are admitted exclusively by RelicLandmarks' fresh-chunk queue. */
    public String placement;
    public String dimension = "overworld";
    public List<String> biomes = List.of("*");
    public int rarity = 400;
    public Integer max_per_world;
    public Integer min_spacing;
    public Integer min_distance_from_spawn;
    public String y_mode = "surface";
    public String palette = "stone";
    public String loot_table;
    public List<String> mobs = List.of();
    /** Optional authored guard for the last (treasury) spawn, without a boss/altar prerequisite. */
    public String guardian;
    public String boss;
    public String quest_lectern;
    public String description;

    /** Boss arenas and other limited structures carry spacing rules. */
    public boolean limited() {
        return max_per_world != null || min_spacing != null || min_distance_from_spawn != null;
    }

    public boolean anyBiome() {
        return biomes == null || biomes.isEmpty() || biomes.contains("*");
    }
}
