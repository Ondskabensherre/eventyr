package dk.ondskabensherre.eventyr.mage;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** content/mage.json: spawn rules, spells, the (empty by default) kill reward and the weighted stock tables. */
final class MageConfig {

    static final String FILE = "mage.json";

    Settings settings = new Settings();
    Spells spells = new Spells();
    OnKill on_kill = new OnKill();
    Stock stock = new Stock();
    Lines lines = new Lines();

    static final class Settings {
        int check_seconds = 60;
        double chance_per_check = 0.035;
        int first_check_delay_seconds = 300;
        int cooldown_minutes = 90;
        int player_cooldown_minutes = 120;
        int stay_seconds = 600;
        int warn_seconds = 60;
        double min_distance = 14, max_distance = 22;
        double spawn_radius = 300;
        double border_margin = 64;
        double colosseum_margin = 24;
        double announce_radius = 96;
        double roam_radius = 8;
        double health = 160;
        double speed = 0.17;
        int angry_seconds = 10;
        int[] spell_interval_ticks = {28, 44};
        double max_viewers_distance = 8;
    }

    static final class Spell {
        int weight = 1;
        int telegraph_ticks = 15;
        double damage = 5, speed = 0.9, range = 24, radius = 3, knock_up = 0.6, knock = 1.2;
    }

    static final class Spells {
        Spell bolt = new Spell(), rune = new Spell(), repulse = new Spell();
    }

    static final class OnKill {
        int emeralds_min, emeralds_max;
        double stock_item_chance;
        List<String> trophies = new ArrayList<>();
        int xp;
        String message = "The Wandering Mage crumbles into violet dust. His wares crumble with him. You got nothing.";
    }

    /** One stock line: exactly one of item ("eventyr:x" / "minecraft:x"), enchant (book) or map (structure id). */
    static final class Entry {
        String item, enchant, map;
        int level = 1;
        int weight = 1;
        int[] qty = {1, 1};
        int price = 1;

        int rollQty() {
            int lo = qty == null || qty.length == 0 ? 1 : Math.max(1, qty[0]);
            int hi = qty == null || qty.length < 2 ? lo : Math.max(lo, qty[1]);
            return ThreadLocalRandom.current().nextInt(lo, hi + 1);
        }

        String key() {
            return item != null ? "item:" + item : enchant != null ? "book:" + enchant + ":" + level : "map:" + map;
        }
    }

    static final class Stock {
        int[] common_rolls = {5, 7};
        double epic_chance = 0.22;
        double legendary_chance = 0.125;
        List<Entry> common = new ArrayList<>(), epic = new ArrayList<>(), legendary = new ArrayList<>();
    }

    static final class Lines {
        List<String> arrive = new ArrayList<>();
        String leave_warn = "The Wandering Mage starts packing his satchel. One minute left!";
        String leave = "The Wandering Mage tips his hat and vanishes in a puff of violet smoke.";
        String angry = "HOW DARE YOU. No wares for anyone!";
        String angry_leave = "The Wandering Mage storms off in a furious flash. The shop is gone.";
        String sold_out = "Sold out, I'm afraid.";
        String poor = "Not enough emeralds, friend. Blocks count too.";
        String legendary = "Ohh, you have a keen eye. That one fell from the very stars.";
    }

    static MageConfig load() throws IOException {
        Path file = Eventyr.get().contentDir().resolve(FILE);
        if (!Files.exists(file)) throw new IOException("content/" + FILE + " is missing");
        MageConfig c = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), MageConfig.class);
        if (c == null) throw new IOException("content/" + FILE + " is empty");
        if (c.settings == null) c.settings = new Settings();
        if (c.spells == null) c.spells = new Spells();
        if (c.on_kill == null) c.on_kill = new OnKill();
        if (c.stock == null) c.stock = new Stock();
        if (c.lines == null) c.lines = new Lines();
        return c;
    }

    /** Weighted pick (weights &lt;= 0 never win); null for an empty list. */
    static Entry pick(List<Entry> from) {
        int total = 0;
        for (Entry e : from) total += Math.max(0, e.weight);
        if (total <= 0) return null;
        int r = ThreadLocalRandom.current().nextInt(total);
        for (Entry e : from) {
            r -= Math.max(0, e.weight);
            if (r < 0) return e;
        }
        return null;
    }
}
