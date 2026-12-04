package dk.ondskabensherre.eventyr.worldboss;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** One world boss of content/worldbosses.json plus the file's schedule/scaling sections. Field names match the JSON. */
public final class WorldBossDef {

    /** The whole file. */
    public static final class File {
        public Schedule schedule = new Schedule();
        public Scaling scaling = new Scaling();
        public String rewards_table = "worldboss_rewards";
        public List<WorldBossDef> bosses = List.of();
    }

    public static final class Schedule {
        public List<String> rotation = List.of();
        public double interval_minutes = 90;
        public double min_hours = 1.5;
        public double max_hours = 1.5;
        public double warning_minutes = 10;
        public double fight_minutes = 30;
        public int victory_grace_seconds = 50;
        public int min_players = 1;
        public int min_distance = 60;
        public int max_distance = 200;
        public double empowered_chance = 0.1;
    }

    public static final class Scaling {
        public int max_players = 6;
        public double health_per_player = 0.5;
        public double damage_per_player = 0.06;
        public double minions_per_player = 0.5;
        public double reward_share = 0.03;
        public double range = 72;
    }

    public static final class Phase {
        public double hp_below = 1.0;
        public String name = "Phase";
        public double speed_mult = 1.0;
        public List<AttackDef> attacks = List.of();
    }

    /** One attack: telegraphed for {@code telegraph} ticks, then resolved; usable again after {@code cooldown}. */
    public static final class AttackDef {
        public String id;
        public int cooldown = 200;
        public int telegraph = 30;
        public JsonObject params;

        public double num(String key, double fallback) {
            JsonElement e = params == null ? null : params.get(key);
            return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
        }

        public String str(String key, String fallback) {
            JsonElement e = params == null ? null : params.get(key);
            return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
        }
    }

    public static final class Stack {
        public String item;
        public int min = 1;
        public int max = 1;
        /** Drop chance inside a boss crate (2026-11-06: crates used to give every material every time). */
        public double chance = 1;
    }

    public static final class Rewards {
        public List<String> rare_signature = List.of();
        public double rare_signature_chance = .07;
        public String mobility_signature;
        public double mobility_signature_chance = .025;
        /** Separate armor roll: never replaces the damage-share signature lottery. */
        public List<String> armor = List.of();
        /** Rolled once across all positive damage contributors, independently of ordinary loot. */
        public String signature;
        public int xp = 400;
        public List<Stack> materials = List.of();
        public List<Stack> bonus = List.of();
        public List<String> exclusives = List.of();
        public double exclusive_chance = 0.28;
        public double legendary_chance = 0.04;
    }

    public String id;
    public dk.ondskabensherre.eventyr.forge.BossGear.Family gear;
    public int loot_armor_tier;
    public String trophy;
    /** Optional encounter-specific party scaling. Duskmother retains the file's original scaling. */
    public Double health_per_player, damage_per_player;
    public boolean enabled = true;
    public boolean gear_aware;
    public String name;
    public String title;
    public String arena_name;
    public String style = "sky_island";
    public String placement = "near_spawn";
    public String base = "IRON_GOLEM";
    public boolean flying;
    public int tier = 7;
    public double health = 2500;
    public double damage = 15;
    public double armor = 0.15;
    public double scale = 2.0;
    public double speed = 0.25;
    public String boss_bar_color = "RED";
    public String color = "#FFFFFF";
    public String music;
    public int max_minions = 4;
    public List<String> minions = List.of();
    public String description;
    public List<Phase> phases = List.of();
    public Rewards rewards = new Rewards();
    public Map<String, String> dialogue = Map.of();

    public String displayName() {
        return name == null ? id : name;
    }

    public String fullName() {
        return title == null ? displayName() : displayName() + ", " + title;
    }

    public String arenaName() {
        return arena_name == null ? displayName() + "'s Arena" : arena_name;
    }

    public String line(String key) {
        return dialogue == null ? null : dialogue.get(key);
    }

    void prepare() {
        if (minions == null) minions = List.of();
        if (rewards == null) rewards = new Rewards();
        if (rewards.materials == null) rewards.materials = List.of();
        if (rewards.bonus == null) rewards.bonus = List.of();
        if (rewards.exclusives == null) rewards.exclusives = List.of();
        if (dialogue == null) dialogue = Map.of();
        List<Phase> p = new ArrayList<>(phases == null ? List.of() : phases);
        for (Phase ph : p) {
            if (ph.attacks == null) ph.attacks = List.of();
            ph.attacks = ph.attacks.stream().filter(a -> a.id != null).toList();
        }
        p.sort(Comparator.comparingDouble((Phase ph) -> ph.hp_below).reversed());
        if (p.isEmpty()) p.add(new Phase());
        phases = List.copyOf(p);
    }
}
