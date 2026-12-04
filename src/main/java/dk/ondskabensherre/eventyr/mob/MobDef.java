package dk.ondskabensherre.eventyr.mob;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One entry of content/mobs.json. Field names match the JSON. */
public final class MobDef {

    public String id;
    public String name;
    public String base;
    public int tier;
    public Region region = new Region();
    public double replace_chance;
    public double health = 20;
    public double damage = 3;
    public double speed = 0.25;
    public double scale = 1.0;
    public double armor;
    public String glow_color;
    /** Optional heraldic display accents for regional champions (two displays). */
    public boolean crest;
    /** The look of gear without adding its player attributes or item procs to the mob's configured stats. */
    public boolean cosmetic_equipment;
    public Map<String, String> equipment = Map.of();
    public List<MobAbility> abilities = List.of();
    public List<Drop> drops = List.of();
    public int xp = 5;
    public String description;

    /** Where a mob may replace natural spawns. */
    public static final class Region {
        public String dimension = "overworld";
        public List<String> biomes = List.of("*");
        public int min_y = -64;
        public int max_y = 320;
        public List<String> structures = List.of();

        private transient Set<String> biomeSet;
        private transient boolean anyBiome;

        void prepare() {
            biomeSet = new HashSet<>(biomes == null ? List.of() : biomes);
            anyBiome = biomeSet.isEmpty() || biomeSet.contains("*");
        }

        /** True if a spawn in {@code dim} ("overworld|nether|end"), biome key and y fits this region. */
        public boolean allows(String dim, String biome, int y) {
            if (!dimension.equals(dim) || y < min_y || y > max_y) return false;
            return anyBiome || biomeSet.contains(biome);
        }
    }

    void prepare() {
        if (region == null) region = new Region();
        region.prepare();
        if (equipment == null) equipment = Map.of();
        if (abilities == null) abilities = List.of();
        if (drops == null) drops = List.of();
    }
}
