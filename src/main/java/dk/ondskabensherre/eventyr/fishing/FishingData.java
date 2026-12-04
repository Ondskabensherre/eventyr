package dk.ondskabensherre.eventyr.fishing;

import com.google.gson.Gson;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Snapshot of content/fishing.json (field names are the JSON keys). Rebuilt on every reload; never cache a species
 * or rod across reloads, look it up again through {@link FishingModule#data()}.
 */
public final class FishingData {

    public Settings settings = new Settings();
    public List<Rarity> rarities = new ArrayList<>();
    public Map<String, Group> groups = new LinkedHashMap<>();
    public List<Variant> variants = new ArrayList<>();
    public List<Species> species = new ArrayList<>();
    public List<Rod> rods = new ArrayList<>();
    public List<Bait> baits = new ArrayList<>();
    public List<Gear> gear = new ArrayList<>();
    public List<SetDef> sets = new ArrayList<>();
    public Treasure treasure = new Treasure();
    public EndgameRewards endgame_rewards = new EndgameRewards();

    transient Map<String, Rarity> rarityById;
    transient Map<String, Variant> variantById;
    transient Map<String, Species> speciesById;
    transient Map<String, Rod> rodById;
    transient Map<String, Bait> baitById;
    transient Map<String, Gear> gearById;

    static FishingData load(Path file) throws IOException {
        FishingData d;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            d = new Gson().fromJson(r, FishingData.class);
        } catch (RuntimeException e) {
            throw new IOException("fishing.json is not valid: " + e.getMessage(), e);
        }
        if (d == null) throw new IOException("fishing.json is empty");
        d.index();
        return d;
    }

    private void index() {
        rarityById = new LinkedHashMap<>();
        for (Rarity r : rarities) rarityById.put(r.id, r);
        variantById = new LinkedHashMap<>();
        for (Variant v : variants) variantById.put(v.id, v);
        speciesById = new LinkedHashMap<>();
        for (Species s : species) {
            if (!rarityById.containsKey(s.rarity)) throw new IllegalStateException("fish " + s.id + " has unknown rarity " + s.rarity);
            speciesById.put(s.id, s);
        }
        rodById = new LinkedHashMap<>();
        for (Rod r : rods) rodById.put(r.id, r);
        baitById = new LinkedHashMap<>();
        for (Bait b : baits) baitById.put(b.id, b);
        gearById = new LinkedHashMap<>();
        for (Gear g : gear) gearById.put(g.id, g);
    }

    public Rarity rarity(String id) {
        return rarityById.getOrDefault(id, rarities.isEmpty() ? new Rarity() : rarities.get(0));
    }

    public Species species(String id) {
        return speciesById.get(id);
    }

    public Variant variant(String id) {
        return variantById.get(id);
    }

    public Rod rod(String id) {
        return rodById.get(id);
    }

    public Bait bait(String id) {
        return baitById.get(id);
    }

    public Gear gear(String id) {
        return gearById.get(id);
    }

    public Map<String, Species> speciesMap() {
        return speciesById;
    }

    /** Index of a rarity in the ladder (trash = 0 ... exotic = 6). */
    public int rank(String rarity) {
        for (int i = 0; i < rarities.size(); i++) if (rarities.get(i).id.equals(rarity)) return i;
        return 0;
    }

    // ------------------------------------------------------------------ shapes

    public static final class Settings {
        public int wait_min_ticks = 100, wait_max_ticks = 420, min_wait_ticks = 30;
        public double lure_wait_reduction = 0.006;
        public RodStats basic_rod = new RodStats();
        public double lure_enchant_per_level = 12, luck_enchant_per_level = 15, luck_attribute_mult = 5, anglers_fortune_luck = 15;
        public double level_zone_per_level = 0.002, level_zone_cap = 0.05, level_luck_per_level = 0.5, level_luck_cap = 25;
        public int xp_base = 40, xp_per_level = 14, max_level = 999;
        public Track track = new Track();
        public Shake shake = new Shake();
        public int[] custom_bite_ticks = {120, 360};
        public double double_catch_cap = 0.4;
        public Price price = new Price();
        public Mount mount = new Mount();
        public Monger monger = new Monger();
    }

    public static final class RodStats {
        public double lure, luck, control = 0.2, resilience, max_weight = 15;
    }

    public static final class Track {
        public double start_progress = 0.25, impulse = 0.02, gravity = 0.0026, max_speed = 0.045, bounce = 0.3;
        /** Push to the right per tick while the reel is held (hold = right, let go = gravity pulls left). */
        public double lift = 0.0016;
        /** Multiplier on lift / gravity while the zone still moves the other way (quick turnarounds). */
        public double brake = 3.0;
        public double gain = 0.0085, drain = 0.004, overweight_gain = 0.6, overweight_drain = 1.6, steady_momentum = 0.75;
        public int frame_ticks = 2;
    }

    public static final class Shake {
        /** Off by default (owner, 2026-11-02): a bite goes straight to the reel bar. "enabled": true brings SHAKE back. */
        public boolean enabled = false;
        public int window_ticks = 40, min_window_ticks = 14;
    }

    public static final class Price {
        public double min_size = 0.6, max_size = 1.6, giant_bonus = 0.5, record_mult = 1.5, demand = 0.15;
        public int block_threshold = 81, broadcast_stacks = 10, big_sale_stacks = 5;
    }

    public static final class Mount {
        public double swim_speed = 0.78, back_speed = 0.22, strafe = 0.35, accel = 0.22, leap_speed = 0.9;
        public double energy_max = 100, energy_flight_cost = 1, energy_regen = 1.6, leap_cost = 15, glide_speed = 0.85;
        public int dry_ticks = 120, cooldown_seconds = 8;
    }

    public static final class Monger {
        public int search_radius = 56, player_radius = 64;
        public List<String> names = new ArrayList<>(List.of("Old Maren"));
    }

    public static final class Rarity {
        public String id = "common", name = "Common", color = "#E8E8E8";
        public double weight = 1, luck_factor, price = 1, difficulty = 1;
        public int xp = 10;
    }

    public static final class Group {
        public String dimension;
        public List<String> biomes, contains, also_contains, not_contains;
        public Boolean surface, underground;
        public Integer min_y, max_y;
    }

    public static final class Condition {
        public List<String> groups;
        public String time, weather;
    }

    public static final class Variant {
        public String id, name, color = "#FFFFFF", tint, badge;
        public double chance, price = 1, xp = 1, weight_mult = 1, difficulty = 1;
        public boolean glint;
        public Condition condition = new Condition();
    }

    public static final class Food {
        public int nutrition = 2;
        public float saturation = 1;
    }

    public static final class Yield {
        public String item;
        public int min = 1, max = 1;
        public double chance = 1;
    }

    public static final class Species {
        /** Sharks are filtered by the actual rod, never by luck/enchantment bonuses. */
        public int min_rod_tier = -1;
        public String id, name, rarity = "common", medium = "water", time = "any", weather = "any", depth = "any";
        public List<String> where = new ArrayList<>();
        public double[] weight = {1, 2};
        public String behaviour = "calm", kind = "food", description = "";
        public double difficulty = 3, value = 2;
        public Food food;
        public List<Yield> yields = new ArrayList<>();
        public List<String> tags = new ArrayList<>();
        /** Minimum angler luck before this species can bite at all (the exotic weapons). */
        public double min_luck;
        /** Extra factor on the rarity weight (below 1 = rarer than its rarity). */
        public double roll_mult = 1;
        /** Set for kind "weapon": the catch is a melee weapon instead of a fish. */
        public Weapon weapon;
        /** Giant encounters (tag "giant"): the rig that surfaces during the fight and breaches on landing. */
        public String rig;
        public double rig_scale = 0.6;

        public boolean giant() {
            return tags.contains("giant");
        }

        public boolean isWeapon() {
            return weapon != null;
        }
    }

    /** Stats of a fish you can hit people with. Damage and speed are the main-hand totals, like items.json. */
    public static final class Weapon {
        public double damage = 18, attack_speed = 0.8, slap_damage = 10, slap_range = 6, slap_cooldown = 8;
        public double knockback = 1.5, lift = 0.5, wet_seconds = 3;
        public int durability = 2200;
    }

    public static final class Recipe {
        public List<String> shape;
        public Map<String, String> key;
        public List<String> shapeless;
        public int count = 1;
    }

    public static final class Rod {
        public String id, name, perk, perk_text, description = "";
        public int tier;
        public double lure, luck, control = 0.2, resilience, max_weight = 20;
        /** Line strength 0..0.7 (cuts tension build-up and lengthens the redline grace). Negative = derived from resilience and tier. */
        public double line = -1;
        public Recipe recipe;
        public boolean treasure_only;
        public boolean shop_only;
        public double double_catch, triple_catch, giant_mult = 1;
        /** Quality is independent of acquisition: Brinecrown keeps its original durability after becoming craftable. */
        public boolean legendary;
        public boolean legendaryQuality() { return treasure_only || legendary; }
    }

    public static final class Bait {
        public String id, name, description = "", rarity = "common";
        public double lure, luck, variant_mult = 1, target_mult = 1;
        public List<String> targets = new ArrayList<>();
        public Recipe recipe;
    }

    public static final class Gear {
        public String id, name, type, rarity = "common", description = "";
        public Map<String, Double> stats = new LinkedHashMap<>();
        public Recipe recipe;
        public List<String> contents = new ArrayList<>();
        public int[] rolls = {4, 8};

        public double stat(String key, double fallback) {
            Double v = stats == null ? null : stats.get(key);
            return v == null ? fallback : v;
        }
    }

    public static final class SetBonus {
        public double luck, control, double_catch;
        public List<String> effects = new ArrayList<>();
    }

    public static final class SetDef {
        public String id, name, asset, bonus_text = "";
        public List<String> pieces = new ArrayList<>();
        public SetBonus bonus = new SetBonus();
    }

    public static final class TreasureEntry {
        public String item;
        public double weight = 1;
        public int min = 1, max = 1;
    }

    public static final class Treasure {
        public double chance = 0.03, luck_chance = 0.0004, max_chance = 0.12;
        public int[] rolls = {1, 3};
        public List<TreasureEntry> entries = new ArrayList<>();
    }

    public static final class EndgameRewards {
        public List<ArtifactDrop> artifact_drops = new ArrayList<>();
        public List<Bounty> bounties = new ArrayList<>();
    }
    public static final class ArtifactDrop {
        public String item, tag, min_rarity;
        public boolean giant;
        public double chance;
    }
    public static final class Bounty {
        public String rarity, item;
        public int min = 1, max = 1;
    }
}
