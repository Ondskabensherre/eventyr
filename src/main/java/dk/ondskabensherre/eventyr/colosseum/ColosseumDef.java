package dk.ondskabensherre.eventyr.colosseum;

import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;

/** content/colosseum.json (field names = JSON keys). Every field has a fallback so a partial file still works. */
final class ColosseumDef {

    int version = 1;
    String name = "The Colosseum";
    Location location = new Location();
    Party party = new Party();
    Timers timers = new Timers();
    Waves waves = new Waves();
    List<Affix> affixes = List.of();
    Rewards rewards = new Rewards();
    List<Title> titles = List.of();
    Map<String, String> advancement_events = Map.of();
    List<String> allowed_commands = List.of("colosseum", "msg", "tell", "w", "r", "me", "list");
    Music music = new Music();
    Modifiers modifiers = new Modifiers();
    Herald herald = new Herald();
    Spectators spectators = new Spectators();
    List<Champion> champions = List.of();
    SetPieces set_pieces = new SetPieces();
    Laurels laurels = new Laurels();
    Cheer cheer = new Cheer();
    List<ShopEntry> shop = List.of();

    Champion champion(String id) {
        for (Champion c : champions) if (c.id.equals(id)) return c;
        return null;
    }

    Champion championAt(int wave) {
        for (Champion c : champions) if (c.wave == wave) return c;
        return null;
    }

    /** A named Colosseum champion (task 67): a vanilla body with its own kit, intro and rare drop. */
    static final class Champion {
        String id;
        String name;
        String title = "";
        int wave;
        String base = "VINDICATOR";
        double health = 5000;
        double damage = 12;
        double scale = 1.2;
        double speed = 0.3;
        double armor = 10;
        String color = "#FFC94A";
        String set_piece = "";
        int laurels = 10;
        String rare_drop;
        double rare_chance = 0.03;
        String title_id;
        String title_name;
        String title_color = "#FFC94A";
        Map<String, String> equipment = Map.of();
        List<String> intro = List.of();
        JsonObject params = new JsonObject();

        double num(String key, double fallback) {
            return params != null && params.has(key) && params.get(key).isJsonPrimitive() ? params.get(key).getAsDouble() : fallback;
        }
    }

    /** Every Nth wave is a hand-made set piece; champion waves use their champion's set piece. */
    static final class SetPieces {
        int every = 5;
        List<String> rotation = List.of("crowd_vote", "lava_rings", "siege", "beast_gates", "darkness", "sandstorm");
        List<SetPiece> list = List.of();

        SetPiece get(String id) {
            for (SetPiece s : list) if (s.id.equals(id)) return s;
            return null;
        }
    }

    static final class SetPiece {
        String id;
        String name;
        String color = "#FFC94A";
        String text = "";
        int bonus_rolls = 1;
        int laurels = 3;
        List<String> herald = List.of();
        JsonObject params = new JsonObject();

        double num(String key, double fallback) {
            return params != null && params.has(key) && params.get(key).isJsonPrimitive() ? params.get(key).getAsDouble() : fallback;
        }
    }

    /** The Colosseum currency. Earned into the pot (lost on death like the rest), banked on claim. */
    static final class Laurels {
        double per_wave_base = 1;
        int per_waves = 5;
        int max_per_wave = 12;
        int roar = 2;
        int untouchable_cap = 5;
        double emperor_chance_per_wave = 0.003;
        double emperor_chance_max = 0.01;
        int emperor_from_wave = 51;
        String emperor_item = "emperors_aquila";
    }

    /** The crowd's cheer meter: stylish kills fill it, at full the crowd roars and pays out. */
    static final class Cheer {
        double per_kill = 2;
        double multikill = 6;
        int multikill_window_ticks = 60;
        double elite = 8;
        double champion = 40;
        double low_health = 10;
        double low_health_below = 0.3;
        double airborne = 4;
        double decay_per_second = 1.5;
        double roar_at = 100;
        int roar_bonus_rolls = 1;
    }

    static final class ShopEntry {
        String pet;
        String id;
        String item;
        String title_id;
        String title_name;
        String title_color = "#FFC94A";
        int amount = 1;
        int price = 100;
        int min_wave = 0;
        String note = "";
    }

    /** Value for a party of {@code size} from a per-size table (clamped to the last entry). */
    static double bySize(double[] table, int size) {
        if (table == null || table.length == 0) return 1;
        return table[Math.max(0, Math.min(table.length - 1, size - 1))];
    }

    static int bySize(int[] table, int size) {
        if (table == null || table.length == 0) return 0;
        return table[Math.max(0, Math.min(table.length - 1, size - 1))];
    }

    static final class Location {
        int floor_y = 220;
        int min_distance = 650;
        int max_distance = 850;
        int gate_offset = 58;
        int clearance_above_terrain = 40;
    }

    static final class Party {
        int max_players = 6;
        int countdown_seconds = 10;
    }

    static final class Timers {
        int breather_seconds = 8;
        int auto_claim_seconds = 30;
        int sneak_claim_ticks = 30;
        int spawn_telegraph_ticks = 30;
        int boss_telegraph_ticks = 60;
        int stuck_seconds = 10;
    }

    static final class Waves {
        double base_enemies = 4;
        double enemies_per_wave = 1.5;
        int max_enemies = 70;
        double[] party_count_factor = {1.0, 1.45, 1.85, 2.2, 2.5, 2.8};
        double[] party_health_factor = {1.0, 1.15, 1.28, 1.4, 1.5, 1.6};
        int[] party_alive_bonus = {0, 2, 4, 6, 7, 8};
        int max_alive = 14;
        Tier tier = new Tier();
        Curve health = new Curve(0.06, 0.0012);
        Curve damage = new Curve(0.035, 0.0008);
        Capped speed = new Capped(0.004, 0.22);
        Capped knockback_resistance = new Capped(0.01, 0.4);
        Elite elite = new Elite();
        int miniboss_every = 5;
        int boss_every = 10;
        Miniboss miniboss = new Miniboss();
        Boss boss = new Boss();
        double heal_after_boss = 0.5;
        List<String> excluded_mobs = List.of();
        Map<String, Double> mob_weights = Map.of();
    }

    static final class Tier {
        int start = 1;
        int waves_per_tier = 4;
        int cap = 8;
        int spread = 2;
    }

    static final class Curve {
        double linear;
        double quadratic;

        Curve() {}

        Curve(double linear, double quadratic) {
            this.linear = linear;
            this.quadratic = quadratic;
        }

        double at(int wave) {
            int k = Math.max(0, wave - 1);
            return 1 + linear * k + quadratic * k * k;
        }
    }

    static final class Capped {
        double per_wave;
        double cap;

        Capped() {}

        Capped(double perWave, double cap) {
            this.per_wave = perWave;
            this.cap = cap;
        }

        double at(int wave) {
            return Math.min(cap, per_wave * Math.max(0, wave - 1));
        }
    }

    static final class Elite {
        int from_wave = 3;
        double base_chance = 0.08;
        double per_wave = 0.02;
        double max_chance = 0.55;
        double health_mult = 1.8;
        int[] affix_waves = {3, 12, 25, 40};
    }

    static final class Miniboss {
        double boss_health_mult = 0.3;
        double normal_share = 0.6;
        int elite_pack = 3;
        double champion_health_mult = 4.0;
        double champion_scale = 1.3;
    }

    static final class Boss {
        double health_mult = 0.55;
        double growth_exponent = 0.75;
        double adds_share = 0.25;
        int tier_cap_offset = 0;
        int affix_from_wave = 30;
    }

    static final class Affix {
        String id;
        String name;
        String color = "#FFFFFF";
        int min_wave = 3;
        double weight = 10;
        boolean boss_ok = true;
        JsonObject params = new JsonObject();
        String description = "";

        double num(String key, double fallback) {
            return params != null && params.has(key) && params.get(key).isJsonPrimitive() ? params.get(key).getAsDouble() : fallback;
        }
    }

    static final class Rewards {
        double damage_share = .25;
        double infinite_pool_growth = .25;
        List<Milestone> milestones = List.of();
        Jackpot jackpot = new Jackpot();
        double contribution_min = 0.04;
        double[] party_reward_factor = {1.3, 1.15, 1.05, 1.0, 0.95, 0.9};
        double contribution_flat = 20;
        Rolls rolls = new Rolls();
        double amount_scale_per_wave = 0.02;
        double previous_bracket_chance = 0.25;
        Xp xp = new Xp();
        List<Bracket> brackets = List.of();
        Gear gear = new Gear();
        List<Lucky> lucky = List.of();
        List<Exclusive> exclusives = List.of();
        Trophy trophy = new Trophy();
    }

    static final class Rolls {
        int base = 1;
        int per_waves = 5;
        int max = 6;
    }

    static final class Xp {
        int base = 12;
        int per_wave = 4;
    }

    static final class Bracket {
        String name = "Spoils", color = "WHITE";
        int from = 1;
        int to = 9999;
        List<Entry> entries = List.of();
    }

    static final class Milestone {
        int wave;
        List<String> items = List.of();
    }
    static final class Jackpot {
        int min_wave = 1;
        double chance = .001, per_wave = .000002, max_chance = .002;
        List<String> items = List.of();
        double chanceAt(int wave) { return wave<min_wave ? 0 : RewardMath.jackpot(wave,chance,per_wave,max_chance); }
    }

    static final class Entry {
        String item;
        int weight = 1;
        int min = 1;
        int max = 1;
    }

    static final class Gear {
        double base_chance = 0.12;
        double per_wave = 0.012;
        double max_chance = 0.6;
        int tier_window = 1;
        Map<String, double[]> rarity_weights = Map.of();
        List<String> excluded_sources = List.of("boss", "quest", "secret");
        List<String> excluded_types = List.of("summon", "consumable");
    }

    static final class Lucky {
        String id;
        String name;
        int min_wave = 1;
        double chance;
        double per_wave;
        double max_chance = 1;
        int max_per_run = 99;
        String text = "";
        List<String> items = List.of();

        double chanceAt(int wave) {
            return wave < min_wave ? 0 : Math.min(max_chance, chance + per_wave * (wave - min_wave));
        }
    }

    static final class Exclusive {
        String item;
        int min_wave = 10;
        double milestone_chance = 0.2;
        double chance = 0.03;
        double per_wave = 0.002;
        double max_chance = 0.08;

        double chanceAt(int wave) {
            if (wave < min_wave) return 0;
            if (wave == min_wave) return milestone_chance;
            return Math.min(max_chance, chance + per_wave * (wave - min_wave));
        }
    }

    static final class Trophy {
        String item = "champions_laurel";
        int wave = 30;
    }

    static final class Title {
        int wave;
        String title;
        String color = "#FFFFFF";
    }

    static final class Music {
        String start = "colosseum";
        String high_waves = "colosseum_high_waves";
        int high_wave = 25;
    }

    static final class Modifiers {
        int from_wave = 6;
        double chance = 0.35;
        boolean boss_waves = false;
        List<Modifier> list = List.of();
    }

    /** An arena condition that changes a whole wave. */
    static final class Modifier {
        String id;
        String name;
        String color = "#FFFFFF";
        double weight = 1;
        int bonus_rolls;
        JsonObject params = new JsonObject();
        String text = "";

        double num(String key, double fallback) {
            return params != null && params.has(key) && params.get(key).isJsonPrimitive() ? params.get(key).getAsDouble() : fallback;
        }
    }

    /** Lines the Herald calls out (one picked at random). */
    static final class Herald {
        List<String> start = List.of();
        List<String> wave = List.of();
        List<String> boss = List.of();
        List<String> cleared = List.of();
        List<String> fallen = List.of();
        List<String> claim = List.of();
        List<String> roar = List.of();
        List<String> champion_slain = List.of();
    }

    static final class Spectators {
        double min_distance = 37.5;
        String text = "Run in progress: outsiders watch from the upper stands.";
    }
}
