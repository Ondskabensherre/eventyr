package dk.ondskabensherre.eventyr.reforge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Reforge prefixes. Each belongs to one gear category and has a quality (1 fine, 2 superb, 3 masterwork); the item's
 * rarity sets the odds of each quality. Bonuses stay small (about 4-12%) so the base item still matters.
 */
record Prefix(String id, String name, Category cat, int quality, Map<Stat, Double> stats) {

    static final List<Prefix> ALL = List.of(
            // ---- melee
            new Prefix("sharp", "Sharp", Category.MELEE, 1, Map.of(Stat.DAMAGE, 0.04)),
            new Prefix("light", "Light", Category.MELEE, 1, Map.of(Stat.ATTACK_SPEED, 0.05)),
            new Prefix("lucky", "Lucky", Category.MELEE, 1, Map.of(Stat.LUCK, 1.0)),
            new Prefix("keen", "Keen", Category.MELEE, 2, Map.of(Stat.CRIT, 0.07)),
            new Prefix("brutal", "Brutal", Category.MELEE, 2, Map.of(Stat.DAMAGE, 0.08)),
            new Prefix("swift", "Swift", Category.MELEE, 2, Map.of(Stat.ATTACK_SPEED, 0.08)),
            new Prefix("hungry", "Hungry", Category.MELEE, 2, Map.of(Stat.LIFESTEAL, 0.03)),
            new Prefix("vicious", "Vicious", Category.MELEE, 3, Map.of(Stat.DAMAGE, 0.06, Stat.CRIT, 0.05)),
            new Prefix("ruthless", "Ruthless", Category.MELEE, 3, Map.of(Stat.DAMAGE, 0.12)),
            new Prefix("tempered", "Tempered", Category.MELEE, 3, Map.of(Stat.DAMAGE, 0.05, Stat.ATTACK_SPEED, 0.06)),
            // ---- bows and crossbows
            new Prefix("sighted", "Sighted", Category.RANGED, 1, Map.of(Stat.DAMAGE, 0.04)),
            new Prefix("lucky", "Lucky", Category.RANGED, 1, Map.of(Stat.LUCK, 1.0)),
            new Prefix("keen", "Keen", Category.RANGED, 2, Map.of(Stat.CRIT, 0.07)),
            new Prefix("brutal", "Brutal", Category.RANGED, 2, Map.of(Stat.DAMAGE, 0.08)),
            new Prefix("hunting", "Hunting", Category.RANGED, 2, Map.of(Stat.SLAYER, 0.10)),
            new Prefix("deadeye", "Deadeye", Category.RANGED, 3, Map.of(Stat.DAMAGE, 0.06, Stat.CRIT, 0.05)),
            new Prefix("ruthless", "Ruthless", Category.RANGED, 3, Map.of(Stat.DAMAGE, 0.12)),
            // ---- staffs, wands, tomes, throwing weapons
            new Prefix("charged", "Charged", Category.MAGIC, 1, Map.of(Stat.ABILITY, 0.04)),
            new Prefix("lucky", "Lucky", Category.MAGIC, 1, Map.of(Stat.LUCK, 1.0)),
            new Prefix("mystic", "Mystic", Category.MAGIC, 2, Map.of(Stat.ABILITY, 0.08)),
            new Prefix("hunting", "Hunting", Category.MAGIC, 2, Map.of(Stat.SLAYER, 0.10)),
            new Prefix("arcane", "Arcane", Category.MAGIC, 3, Map.of(Stat.ABILITY, 0.12)),
            new Prefix("sage", "Sage", Category.MAGIC, 3, Map.of(Stat.ABILITY, 0.08, Stat.LUCK, 1.0)),
            // ---- armor (per piece)
            new Prefix("padded", "Padded", Category.ARMOR, 1, Map.of(Stat.ARMOR, 0.05)),
            new Prefix("lucky", "Lucky", Category.ARMOR, 1, Map.of(Stat.LUCK, 0.5)),
            new Prefix("sturdy", "Sturdy", Category.ARMOR, 2, Map.of(Stat.ARMOR, 0.09)),
            new Prefix("hale", "Hale", Category.ARMOR, 2, Map.of(Stat.MAX_HEALTH, 0.5)),
            new Prefix("nimble", "Nimble", Category.ARMOR, 2, Map.of(Stat.MOVE_SPEED, 0.02)),
            new Prefix("fortified", "Fortified", Category.ARMOR, 3, Map.of(Stat.ARMOR, 0.12, Stat.TOUGHNESS, 0.5)),
            new Prefix("stalwart", "Stalwart", Category.ARMOR, 3, Map.of(Stat.ARMOR, 0.08, Stat.KNOCKBACK_RES, 0.05)),
            // ---- tools
            new Prefix("polished", "Polished", Category.TOOL, 1, Map.of(Stat.MINING_SPEED, 0.05)),
            new Prefix("lucky", "Lucky", Category.TOOL, 1, Map.of(Stat.LUCK, 1.0)),
            new Prefix("efficient", "Efficient", Category.TOOL, 2, Map.of(Stat.MINING_SPEED, 0.10)),
            new Prefix("fortunate", "Fortunate", Category.TOOL, 2, Map.of(Stat.LUCK, 1.5)),
            new Prefix("masterwork", "Masterwork", Category.TOOL, 3, Map.of(Stat.MINING_SPEED, 0.12, Stat.LUCK, 0.5)));

    static final String[] QUALITY = {"", "Fine", "Superb", "Masterwork"};

    /** Odds of quality 1, 2, 3 by item rarity. */
    static int[] odds(String rarity) {
        return switch (rarity == null ? "" : rarity) {
            case "uncommon" -> new int[]{50, 40, 10};
            case "rare" -> new int[]{40, 45, 15};
            case "epic" -> new int[]{30, 50, 20};
            case "legendary", "boss" -> new int[]{20, 50, 30};
            default -> new int[]{60, 35, 5};
        };
    }

    /** The prefix {@code id} for gear of category {@code c}; null if unknown or not for that gear (safely ignored). */
    static Prefix get(Category c, String id) {
        if (c == null || id == null) return null;
        for (Prefix p : ALL) if (p.cat == c && p.id.equals(id)) return p;
        return null;
    }

    static List<Prefix> pool(Category c) {
        List<Prefix> out = new ArrayList<>();
        for (Prefix p : ALL) if (p.cat == c) out.add(p);
        return out;
    }

    /** Chance (0..1) to roll {@code p} on an item of this rarity, with {@code exclude} (the current prefix) left out. */
    static double chance(Prefix p, String rarity, String exclude) {
        double total = 0, mine = 0;
        int[] o = odds(rarity);
        for (int q = 1; q <= 3; q++) {
            List<Prefix> in = new ArrayList<>();
            for (Prefix x : pool(p.cat)) if (x.quality == q && !x.id.equals(exclude)) in.add(x);
            if (in.isEmpty()) continue;
            total += o[q - 1];
            if (in.contains(p)) mine = o[q - 1] / (double) in.size();
        }
        return total <= 0 ? 0 : mine / total;
    }

    /** Rolls a new prefix (never the current one), weighted by rarity. */
    static Prefix roll(Category c, String rarity, String exclude, Random r) {
        List<Prefix> pool = pool(c);
        pool.removeIf(p -> p.id.equals(exclude));
        if (pool.isEmpty()) return null;
        double x = r.nextDouble(), acc = 0;
        for (Prefix p : pool) {
            acc += chance(p, rarity, exclude);
            if (x < acc) return p;
        }
        return pool.get(pool.size() - 1);
    }

    String summary() {
        StringBuilder b = new StringBuilder();
        for (Stat s : Stat.values()) {
            Double v = stats.get(s);
            if (v == null) continue;
            if (!b.isEmpty()) b.append(", ");
            b.append(s.text(v));
        }
        return b.toString();
    }
}
