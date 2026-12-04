package dk.ondskabensherre.eventyr.eshop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** content/eshop.json. Field names match the JSON; {@link EshopModule#validate} checks every value before use. */
final class EshopDef {

    int version;
    Settings settings = new Settings();
    List<Category> categories = new ArrayList<>();
    List<Entry> entries = new ArrayList<>();
    Books books = new Books();
    Deals deals = new Deals();
    Crate crate = new Crate();
    List<Exclusive> exclusives = new ArrayList<>();

    static final class Settings {
        /** Purchases above this many emeralds ask for a confirmation click. */
        int confirm_above = 64;
        /** Time zone that decides when a "day" (caps, books, deals) starts. */
        String zone = "Europe/Copenhagen";
        /** Milliseconds between two shop clicks of one player. */
        int click_ms = 250;
    }

    static final class Category {
        String id, name, icon, color = "#55FF55", blurb = "";
    }

    /**
     * One thing for sale. {@code item} is "eventyr:x", "minecraft:x", "fishing:bait_x", "meal:x", "potion:x",
     * "exclusive:x", "title:x", "trail:x", "crate:emerald", "book:x" (set by the daily rotation only).
     */
    static final class Entry {
        String id, category, item, note = "";
        int amount = 1, price, daily_cap, lifetime_cap;
        /** Lets a boss-rarity item through the guard; only for the owner's explicit vehicle request. */
        boolean allow_boss;
        /** May show up in the daily deals row. */
        boolean deal = true;
    }

    static final class Books {
        int per_day = 7, daily_cap = 2;
        /** Price by level, index 0 = level I. */
        List<Integer> prices = List.of(8, 16, 32, 48, 64);
        List<Book> pool = new ArrayList<>();
    }

    static final class Book {
        String enchant;
        int max = 1;
        /** Fixed price for every level (e.g. Mending); 0 = the level table. */
        int price;
    }

    static final class Deals {
        int count = 3;
        double discount = 0.25;
        /** Per player, per deal, per day at the deal price. */
        int per_player = 1;
    }

    static final class Crate {
        String name = "Emerald Crate";
        int price = 56, daily_cap = 5;
        List<Prize> odds = new ArrayList<>();
    }

    static final class Prize {
        String item;
        int amount = 1, weight;
    }

    static final class Exclusive {
        String id, name, base, kind;
        List<String> lore = new ArrayList<>();
        Map<String, Double> values = Map.of();
    }
}
