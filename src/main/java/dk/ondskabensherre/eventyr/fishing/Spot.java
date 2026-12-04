package dk.ondskabensherre.eventyr.fishing;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.List;

/**
 * Where a hook sits when a fish bites: dimension, biome, depth, light, time and weather. Built once per bite and
 * matched against the species' "where" groups and conditions.
 */
record Spot(String dimension, String biome, int y, boolean underground, boolean surface, boolean deep, String medium,
            long time, boolean rain, boolean thunder) {

    static Spot of(Location at, String medium) {
        World w = at.getWorld();
        Block b = at.getBlock();
        String dim = switch (w.getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "the_end";
            default -> "normal";
        };
        int sky = b.getLightFromSky();
        Material fluid = "lava".equals(medium) ? Material.LAVA : Material.WATER;
        int depth = 0;
        Block cur = b;
        while (depth < 12 && cur.getType() == fluid) {
            depth++;
            cur = cur.getRelative(0, -1, 0);
        }
        return new Spot(dim, b.getBiome().getKey().toString(), at.getBlockY(), "normal".equals(dim) && sky < 5,
                sky >= 12, depth >= 6 || "void".equals(medium), medium, w.getTime(), w.hasStorm(), w.isThundering());
    }

    boolean day() {
        return time < 12300 || time > 23700;
    }

    boolean night() {
        return time >= 13000 && time <= 23000;
    }

    boolean dusk() {
        return time >= 11500 && time <= 13800;
    }

    boolean dawn() {
        return time >= 22500 || time <= 1200;
    }

    boolean time(String want) {
        if (want == null || want.equals("any")) return true;
        if (!"normal".equals(dimension)) return true;
        return switch (want) {
            case "day" -> day();
            case "night" -> night();
            case "dusk" -> dusk() || dawn();
            case "dawn" -> dawn() || dusk();
            default -> true;
        };
    }

    boolean weather(String want) {
        if (want == null || want.equals("any")) return true;
        return switch (want) {
            case "clear" -> !rain;
            case "rain" -> rain;
            case "thunder" -> thunder;
            default -> true;
        };
    }

    boolean depth(String want) {
        if (want == null || want.equals("any")) return true;
        return want.equals("deep") == deep;
    }

    boolean in(FishingData d, List<String> groups) {
        if (groups == null || groups.isEmpty()) return true;
        for (String g : groups) if (in(d.groups.get(g))) return true;
        return false;
    }

    boolean in(FishingData.Group g) {
        if (g == null) return false;
        if (g.dimension != null && !g.dimension.equals(dimension)) return false;
        String key = biome;
        String path = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
        if (g.biomes != null && !g.biomes.contains(key)) return false;
        if (g.contains != null && g.contains.stream().noneMatch(path::contains)) return false;
        if (g.also_contains != null && g.also_contains.stream().noneMatch(path::contains)) return false;
        if (g.not_contains != null && g.not_contains.stream().anyMatch(path::contains)) return false;
        if (g.surface != null && g.surface != surface) return false;
        if (g.underground != null && g.underground != underground) return false;
        if (g.min_y != null && y < g.min_y) return false;
        return g.max_y == null || y <= g.max_y;
    }

    String describe() {
        String path = biome.contains(":") ? biome.substring(biome.indexOf(':') + 1) : biome;
        return path.replace('_', ' ') + (deep ? ", deep" : "") + (underground ? ", underground" : "");
    }
}
