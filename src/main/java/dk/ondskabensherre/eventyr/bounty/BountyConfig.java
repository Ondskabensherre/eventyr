package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tuning from content/bounties.json (every field optional; the defaults below are the shipped values). Read from the
 * data folder's content/ first, then from the jar, so the board works even before the file is installed.
 */
final class BountyConfig {

    Settings settings = new Settings();
    Rewards rewards = new Rewards();
    List<Rank> ranks = List.of(new Rank(0, "Newcomer"), new Rank(10, "Bounty Hunter"), new Rank(40, "Tracker"),
            new Rank(100, "Bounty Master"), new Rank(200, "Legend of the Board"));
    Map<String, Integer> daily_weights = Map.of("kill", 30, "fish", 16, "mine", 20, "cook", 12, "explore", 10, "boss", 4);
    Kill kill = new Kill();
    Fish fish = new Fish();
    int cook_need = 3;
    int explore_need = 1;
    int boss_need = 1;
    List<Ore> ores = new ArrayList<>();
    List<Weekly> weekly = new ArrayList<>();

    static final class Settings {
        /** Local server time (hour) when dailies refresh; the weekly refreshes at the same hour on weekly_reset_day. */
        int reset_hour = 6;
        String weekly_reset_day = "MONDAY";
        int daily_count = 3;
        int rerolls_per_day = 1;
        /** Players this close to an Eventyr kill share the bounty credit (teams of two hunt together). */
        double assist_radius = 12;
        /** Everyone this close to a dying boss gets boss credit. */
        double boss_radius = 64;
        /** Menu icons use the pack's eventyr:bounty_* models (false = plain vanilla items). */
        boolean custom_icons = true;
    }

    static final class Rewards {
        /** Indexed by difficulty 0 (easy), 1, 2 (hard). */
        int[] emeralds = {3, 5, 8};
        int[] xp = {40, 70, 110};
        int[] rep = {1, 2, 3};
        double[] crate_chance = {0.05, 0.10, 0.18};
        double[] rare_crate_chance = {0.0, 0.02, 0.05};
        /** Extra for turning in all of the day's bounties. */
        int all_daily_emeralds = 4;
        int all_daily_rep = 1;
        double all_daily_crate_chance = 0.25;
        int weekly_emeralds = 24;
        int weekly_xp = 400;
        int weekly_rep = 8;
        String weekly_crate = "loot_crate_rare";
        String weekly_better_crate = "loot_crate_epic";
        double weekly_better_crate_chance = 0.12;
    }

    static final class Rank {
        int rep;
        String name;

        Rank() {}

        Rank(int rep, String name) {
            this.rep = rep;
            this.name = name;
        }
    }

    static final class Kill {
        /** Never asked for (structure guards, robots, gentle giants, mini-bosses). */
        List<String> exclude = List.of();
        /** Spawn in the wild although replace_chance is 0 (creatures, gangs). */
        List<String> natural = List.of();
        /** How many to hunt, by the mob's tier 0-8. */
        int[] need_by_tier = {8, 8, 6, 5, 4, 3, 2, 2, 1};
        int max_tier_daily = 4;
    }

    static final class Fish {
        int need_common = 3;
        int need_uncommon = 2;
        int need_any = 6;
        int need_rare = 1;
    }

    /** One ore a "mine" bounty can ask for: vanilla block names and/or a custom ore (OreModule.Ore name). */
    static final class Ore {
        String id;
        String name;
        List<String> blocks = List.of();
        String custom;
        int need = 8;
        int diff;
        /** Biome words the board must match (empty = any board). */
        List<String> biomes = List.of();
        boolean daily = true;
    }

    /** A weekly big bounty template: type kill (min_tier..max_tier), fish (target "rarity:rare"), mine, cook, explore, boss. */
    static final class Weekly {
        String type;
        String target;
        int need = 1;
        int min_tier = 3;
        int max_tier = 5;
    }

    static BountyConfig load() {
        JsonElement json = null;
        Path f = Eventyr.get().contentDir().resolve("bounties.json");
        try {
            if (Files.exists(f)) json = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
            else try (InputStream in = Eventyr.get().getResource("content/bounties.json")) {
                if (in != null) json = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Eventyr.get().getLogger().warning("bounties.json could not be read (" + e.getMessage() + "); bounties use defaults");
        }
        BountyConfig c = null;
        if (json != null && json.isJsonObject()) {
            JsonObject o = json.getAsJsonObject().deepCopy();
            o.remove("titles");                 // read by the title module
            try {
                c = new Gson().fromJson(o, BountyConfig.class);
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().warning("bounties.json has a wrong shape (" + e.getMessage() + "); bounties use defaults");
            }
        }
        if (c == null) c = new BountyConfig();
        if (c.ores.isEmpty()) c.ores = defaultOres();
        if (c.weekly.isEmpty()) c.weekly = defaultWeekly();
        return c;
    }

    private static Ore ore(String id, String name, int need, int diff, String... blocks) {
        Ore o = new Ore();
        o.id = id;
        o.name = name;
        o.need = need;
        o.diff = diff;
        o.blocks = List.of(blocks);
        return o;
    }

    private static List<Ore> defaultOres() {
        List<Ore> l = new ArrayList<>();
        l.add(ore("coal", "Coal Ore", 16, 0, "COAL_ORE", "DEEPSLATE_COAL_ORE"));
        l.add(ore("copper", "Copper Ore", 16, 0, "COPPER_ORE", "DEEPSLATE_COPPER_ORE"));
        l.add(ore("iron", "Iron Ore", 12, 0, "IRON_ORE", "DEEPSLATE_IRON_ORE"));
        l.add(ore("gold", "Gold Ore", 6, 1, "GOLD_ORE", "DEEPSLATE_GOLD_ORE"));
        l.add(ore("redstone", "Redstone Ore", 10, 1, "REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE"));
        l.add(ore("lapis", "Lapis Ore", 6, 1, "LAPIS_ORE", "DEEPSLATE_LAPIS_ORE"));
        l.add(ore("diamond", "Diamond Ore", 3, 2, "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE"));
        return l;
    }

    private static List<Weekly> defaultWeekly() {
        Weekly w = new Weekly();
        w.type = "boss";
        w.need = 2;
        return List.of(w);
    }
}
