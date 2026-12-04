package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per-player fishing progress in the player's PDC: fishing level + xp, the bestiary sets read by the journal
 * (eventyr:set_fish_caught = "species,...", eventyr:set_fish_variants = "species:variant,..."), catch counts and
 * personal bests ("species:count" / "species:kg" comma lists) and the biggest fish sale.
 */
final class Progress {
    private Progress() {}

    static final NamespacedKey LEVEL = Keys.key("fish_level");
    static final NamespacedKey XP = Keys.key("fish_xp");
    static final NamespacedKey CAUGHT = Keys.key("set_fish_caught");
    static final NamespacedKey VARIANTS = Keys.key("set_fish_variants");
    static final NamespacedKey COUNTS = Keys.key("fish_counts");
    static final NamespacedKey BEST = Keys.key("fish_best");
    static final NamespacedKey BIGGEST_SALE = Keys.key("stat_fish_biggest_sale");
    static final NamespacedKey EARNED = Keys.key("stat_fish_emeralds");

    static int level(Player p) {
        return Math.max(1, p.getPersistentDataContainer().getOrDefault(LEVEL, PersistentDataType.INTEGER, 1));
    }

    static int xp(Player p) {
        return p.getPersistentDataContainer().getOrDefault(XP, PersistentDataType.INTEGER, 0);
    }

    static int needed(FishingData.Settings s, int level) {
        return s.xp_base + s.xp_per_level * level;
    }

    /** Adds xp; returns the number of levels gained. */
    static int addXp(FishingData.Settings s, Player p, int amount) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        int level = level(p), xp = xp(p) + amount, gained = 0;
        while (level < s.max_level && xp >= needed(s, level)) {
            xp -= needed(s, level);
            level++;
            gained++;
        }
        pdc.set(LEVEL, PersistentDataType.INTEGER, level);
        pdc.set(XP, PersistentDataType.INTEGER, xp);
        return gained;
    }

    static Set<String> set(Player p, NamespacedKey key) {
        String raw = p.getPersistentDataContainer().getOrDefault(key, PersistentDataType.STRING, "");
        return raw.isEmpty() ? new LinkedHashSet<>() : new LinkedHashSet<>(List.of(raw.split(",")));
    }

    /** Records a catch in the bestiary; returns true if the species is new for this player. */
    static boolean record(Player p, String species, List<FishingData.Variant> variants) {
        Set<String> caught = set(p, CAUGHT);
        boolean fresh = caught.add(species);
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (fresh) pdc.set(CAUGHT, PersistentDataType.STRING, String.join(",", caught));
        if (!variants.isEmpty()) {
            Set<String> vs = set(p, VARIANTS);
            boolean changed = false;
            for (FishingData.Variant v : variants) changed |= vs.add(species + ":" + v.id);
            if (changed) pdc.set(VARIANTS, PersistentDataType.STRING, String.join(",", vs));
        }
        return fresh;
    }

    static Map<String, Double> map(Player p, NamespacedKey key) {
        Map<String, Double> out = new LinkedHashMap<>();
        String raw = p.getPersistentDataContainer().getOrDefault(key, PersistentDataType.STRING, "");
        if (raw.isEmpty()) return out;
        for (String e : raw.split(",")) {
            int i = e.lastIndexOf(':');
            if (i <= 0) continue;
            try {
                out.put(e.substring(0, i), Double.parseDouble(e.substring(i + 1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static void store(Player p, NamespacedKey key, Map<String, Double> m) {
        StringBuilder sb = new StringBuilder();
        for (var e : m.entrySet()) {
            if (sb.length() > 0) sb.append(',');
            double v = e.getValue();
            sb.append(e.getKey()).append(':').append(v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v));
        }
        p.getPersistentDataContainer().set(key, PersistentDataType.STRING, sb.toString());
    }

    /** Increments the per-species count and returns the new value. */
    static int count(Player p, String species) {
        Map<String, Double> m = map(p, COUNTS);
        int n = (int) (m.getOrDefault(species, 0.0) + 1);
        m.put(species, (double) n);
        store(p, COUNTS, m);
        return n;
    }

    /** Updates the personal best; returns true if beaten. */
    static boolean best(Player p, String species, double kg) {
        Map<String, Double> m = map(p, BEST);
        if (m.getOrDefault(species, 0.0) >= kg) return false;
        m.put(species, kg);
        store(p, BEST, m);
        return true;
    }

    /** Stats are INTEGER like every other eventyr:stat_* key (readable through AdvancementModule.stat). */
    static void sale(Player p, long emeralds) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        int value = (int) Math.min(Integer.MAX_VALUE, emeralds);
        int best = pdc.getOrDefault(BIGGEST_SALE, PersistentDataType.INTEGER, 0);
        if (value > best) pdc.set(BIGGEST_SALE, PersistentDataType.INTEGER, value);
        long earned = (long) pdc.getOrDefault(EARNED, PersistentDataType.INTEGER, 0) + value;
        pdc.set(EARNED, PersistentDataType.INTEGER, (int) Math.min(Integer.MAX_VALUE, earned));
    }

    static int biggestSale(Player p) {
        return p.getPersistentDataContainer().getOrDefault(BIGGEST_SALE, PersistentDataType.INTEGER, 0);
    }
}
