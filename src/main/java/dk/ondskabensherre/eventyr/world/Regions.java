package dk.ondskabensherre.eventyr.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.item.ItemModule;

import java.util.HashMap;
import java.util.Map;

/**
 * Named regions for the first-visit title ("Mirefen · Tier 1"). Biomes are grouped into regions by name; a region's
 * tier is the lowest tier of the regional enemies in mobs.json that live in any of its biomes. Biomes that no
 * regional enemy lives in have no region (no title).
 */
final class Regions {

    /** Region name per biome key path. Biomes not listed fall back to their own name. */
    private static final Map<String, String> NAMES = new HashMap<>();

    static {
        name("Greenreach", "forest", "birch_forest", "old_growth_birch_forest", "flower_forest", "plains", "sunflower_plains", "meadow");
        name("Blossom Vale", "cherry_grove");
        name("Gloamwood", "dark_forest", "pale_garden");
        name("Needlewood", "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga", "snowy_taiga");
        name("Sunscorch Steppe", "savanna", "savanna_plateau", "windswept_savanna");
        name("Sandsworn Dunes", "desert");
        name("Redmesa", "badlands", "eroded_badlands", "wooded_badlands");
        name("Frostmarch", "snowy_plains", "ice_spikes", "snowy_slopes", "grove", "frozen_river", "snowy_beach");
        name("Galeridge", "windswept_hills", "windswept_forest", "windswept_gravelly_hills");
        name("Skyteeth Peaks", "frozen_peaks", "jagged_peaks", "snowy_peaks", "stony_peaks");
        name("Mirefen", "swamp", "mangrove_swamp");
        name("Vinecoil Jungle", "jungle", "sparse_jungle", "bamboo_jungle");
        name("Brinecoast", "ocean", "lukewarm_ocean", "warm_ocean", "cold_ocean", "frozen_ocean", "beach", "river");
        name("The Abyssal Deep", "deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean");
        name("Lushroot Caverns", "lush_caves");
        name("The Hush", "deep_dark");
        name("Ashen Wastes", "nether_wastes");
        name("Crimson Weald", "crimson_forest");
        name("Warped Hollows", "warped_forest");
        name("Valley of Wails", "soul_sand_valley");
        name("Cinder Deltas", "basalt_deltas");
        name("The Outer Isles", "end_highlands", "end_midlands", "small_end_islands", "end_barrens");
    }

    private static void name(String region, String... biomes) {
        for (String b : biomes) NAMES.put(b, region);
    }

    record Region(String name, int tier) {}

    private final Map<String, Region> byBiome = new HashMap<>();

    Regions(Content content) {
        Map<String, Integer> tierByRegion = new HashMap<>();
        Map<String, String> regionByBiome = new HashMap<>();
        JsonElement mobs = content.raw("mobs");
        if (mobs != null && mobs.isJsonArray()) {
            for (JsonElement el : mobs.getAsJsonArray()) {
                JsonObject mob = el.getAsJsonObject();
                if (!mob.has("region") || !mob.has("tier")) continue;
                JsonElement biomes = mob.getAsJsonObject("region").get("biomes");
                if (biomes == null || !biomes.isJsonArray()) continue;
                int tier = mob.get("tier").getAsInt();
                for (JsonElement b : (JsonArray) biomes) {
                    String key = b.getAsString();
                    if (key.equals("*")) continue;
                    String path = key.substring(key.indexOf(':') + 1);
                    String region = NAMES.getOrDefault(path, ItemModule.cap(path.replace('_', ' ')));
                    regionByBiome.put(path, region);
                    tierByRegion.merge(region, tier, Math::min);
                }
            }
        }
        for (Map.Entry<String, String> e : regionByBiome.entrySet()) {
            byBiome.put(e.getKey(), new Region(e.getValue(), tierByRegion.get(e.getValue())));
        }
    }

    /** The region of a biome (key path like "swamp"), or null. */
    Region of(String biomePath) {
        return byBiome.get(biomePath);
    }
}
