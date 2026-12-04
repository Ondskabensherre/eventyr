package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.bounty.BountyState.Bounty;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Draws bounties. Dailies are personal (seeded by day, player and the board's biome): a team of two never races for
 * the same kills and six players do not empty one area. The weekly big bounty is seeded by the week only, so everyone
 * on the server shares it and can compare. Kill targets come from mobs.json regions (the board's biome first, then
 * mobs of the same kind of land, then common wild mobs); fish from fishing.json species that bite in that kind of
 * water at any time and weather; ores from the bounties.json table.
 */
final class Generator {

    record Mob(String id, String name, int tier, Set<String> biomes, boolean natural) {}

    record Fish(String id, String name, String rarity, List<String> where) {}

    /** Rarity order for "rarity:x or better". */
    static final List<String> FISH_RARITY = List.of("trash", "common", "uncommon", "rare", "legendary", "mythical", "exotic");

    private final BountyConfig cfg;
    final Map<String, Mob> mobs = new LinkedHashMap<>();
    final Map<String, Fish> fish = new LinkedHashMap<>();

    Generator(BountyConfig cfg, JsonElement mobsJson, JsonElement fishingJson) {
        this.cfg = cfg;
        if (mobsJson != null && mobsJson.isJsonArray()) {
            for (JsonElement e : mobsJson.getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                String id = o.get("id").getAsString();
                JsonObject r = o.has("region") && o.get("region").isJsonObject() ? o.getAsJsonObject("region") : new JsonObject();
                if (!"overworld".equals(str(r, "dimension")) || cfg.kill.exclude.contains(id)) continue;
                Set<String> biomes = new java.util.HashSet<>();
                if (r.has("biomes")) for (JsonElement b : r.getAsJsonArray("biomes")) biomes.add(b.getAsString());
                double replace = o.has("replace_chance") ? o.get("replace_chance").getAsDouble() : 0;
                mobs.put(id, new Mob(id, str(o, "name"), o.has("tier") ? o.get("tier").getAsInt() : 1, biomes,
                        replace > 0 || cfg.kill.natural.contains(id)));
            }
        }
        if (fishingJson != null && fishingJson.isJsonObject() && fishingJson.getAsJsonObject().has("species")) {
            for (JsonElement e : fishingJson.getAsJsonObject().getAsJsonArray("species")) {
                JsonObject o = e.getAsJsonObject();
                List<String> where = new ArrayList<>();
                if (o.has("where")) for (JsonElement w : o.getAsJsonArray("where")) where.add(w.getAsString());
                boolean anytime = "any".equals(str(o, "time")) && "any".equals(str(o, "weather"));
                Fish f = new Fish(str(o, "id"), str(o, "name"), str(o, "rarity"), where);
                fish.put(f.id(), f);
                if (!anytime) fish.put(f.id(), new Fish(f.id(), f.name(), f.rarity(), List.of()));   // never asked for by kind
            }
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    // ------------------------------------------------------------------ dailies

    List<Bounty> daily(long seed, String biome, int count) {
        Random r = new Random(seed);
        Map<String, Integer> weights = new HashMap<>(cfg.daily_weights);
        List<Bounty> out = new ArrayList<>();
        while (out.size() < count && !weights.isEmpty()) {
            String type = pick(r, weights);
            weights.remove(type);
            Bounty b = make(type, r, biome);
            if (b != null) out.add(b);
        }
        return out;
    }

    /** A fresh daily of a type none of {@code others} has (for a reroll); null if nothing fits. */
    Bounty reroll(long seed, String biome, List<Bounty> others) {
        Random r = new Random(seed);
        Map<String, Integer> weights = new HashMap<>(cfg.daily_weights);
        for (Bounty b : others) weights.remove(b.type);
        while (!weights.isEmpty()) {
            String type = pick(r, weights);
            weights.remove(type);
            Bounty b = make(type, r, biome);
            if (b != null) return b;
        }
        return null;
    }

    private static String pick(Random r, Map<String, Integer> weights) {
        int total = 0;
        List<String> keys = new ArrayList<>(weights.keySet());
        keys.sort(null);                                   // stable order: the same seed gives the same set
        for (String k : keys) total += Math.max(0, weights.get(k));
        int x = total <= 0 ? 0 : r.nextInt(total);
        for (String k : keys) {
            x -= Math.max(0, weights.get(k));
            if (x < 0) return k;
        }
        return keys.get(0);
    }

    private Bounty make(String type, Random r, String biome) {
        return switch (type) {
            case "kill" -> killFor(r, biome);
            case "fish" -> fishFor(r, biome);
            case "mine" -> mineFor(r, biome);
            case "cook" -> simple("cook", cfg.cook_need, 0, 1);
            case "explore" -> simple("explore", cfg.explore_need, 1, 1);
            case "boss" -> simple("boss", cfg.boss_need, 2, 2);
            default -> null;
        };
    }

    private static Bounty simple(String type, int need, int diff, double mult) {
        Bounty b = new Bounty();
        b.type = type;
        b.target = "any";
        b.need = Math.max(1, need);
        b.diff = diff;
        b.mult = mult;
        b.label = label(b, null);
        return b;
    }

    private Bounty killFor(Random r, String biome) {
        List<Mob> exact = new ArrayList<>(), kin = new ArrayList<>(), common = new ArrayList<>();
        String fam = family(biome);
        for (Mob m : sorted()) {
            if (!m.natural() || m.tier() > cfg.kill.max_tier_daily) continue;
            if (m.biomes().contains(biome)) exact.add(m);
            else if (fam != null && m.biomes().stream().anyMatch(b -> fam.equals(family(b)))) kin.add(m);
            if (m.tier() <= 2) common.add(m);
        }
        List<Mob> pool = exact.size() >= 2 ? exact : !exact.isEmpty() || !kin.isEmpty() ? concat(exact, kin) : common;
        if (pool.isEmpty()) return null;
        return kill(pool.get(r.nextInt(pool.size())), 0);
    }

    private Bounty kill(Mob m, int need) {
        Bounty b = new Bounty();
        b.type = "kill";
        b.target = m.id();
        int[] by = cfg.kill.need_by_tier;
        b.need = need > 0 ? need : by[Math.max(0, Math.min(by.length - 1, m.tier()))];
        b.diff = m.tier() <= 2 ? 0 : m.tier() <= 4 ? 1 : 2;
        b.label = label(b, m.name());
        return b;
    }

    private List<Mob> sorted() {
        List<Mob> l = new ArrayList<>(mobs.values());
        l.sort((a, b) -> a.id().compareTo(b.id()));
        return l;
    }

    private static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private Bounty fishFor(Random r, String biome) {
        Set<String> tags = waterTags(biome);
        List<Fish> pool = new ArrayList<>();
        for (Fish f : fish.values()) {
            if (!"common".equals(f.rarity()) && !"uncommon".equals(f.rarity())) continue;
            for (String w : f.where()) if (tags.contains(w)) { pool.add(f); break; }
        }
        pool.sort((a, b) -> a.id().compareTo(b.id()));
        Bounty b = new Bounty();
        b.type = "fish";
        int roll = r.nextInt(5);
        if (!pool.isEmpty() && roll < 3) {
            Fish f = pool.get(r.nextInt(pool.size()));
            b.target = f.id();
            boolean common = "common".equals(f.rarity());
            b.need = common ? cfg.fish.need_common : cfg.fish.need_uncommon;
            b.diff = common ? 0 : 1;
            b.label = label(b, f.name());
        } else if (roll == 3) {
            b.target = "rarity:rare";
            b.need = cfg.fish.need_rare;
            b.diff = 2;
            b.label = label(b, null);
        } else {
            b.target = "any";
            b.need = cfg.fish.need_any;
            b.diff = 0;
            b.label = label(b, null);
        }
        return b;
    }

    private Bounty mineFor(Random r, String biome) {
        List<BountyConfig.Ore> pool = new ArrayList<>();
        for (BountyConfig.Ore o : cfg.ores) {
            if (!o.daily) continue;
            if (o.biomes.isEmpty() || o.biomes.stream().anyMatch(biome::contains)) pool.add(o);
        }
        if (pool.isEmpty()) return null;
        return mine(pool.get(r.nextInt(pool.size())), 0);
    }

    private static Bounty mine(BountyConfig.Ore o, int need) {
        Bounty b = new Bounty();
        b.type = "mine";
        b.target = o.id;
        b.need = need > 0 ? need : Math.max(1, o.need);
        b.diff = o.diff;
        b.label = label(b, o.name);
        return b;
    }

    // ------------------------------------------------------------------ weekly

    /** The shared weekly big bounty (null if the table is empty or nothing fits). */
    Bounty weekly(long seed) {
        if (cfg.weekly.isEmpty()) return null;
        Random r = new Random(seed);
        for (int tries = 0; tries < 8; tries++) {
            BountyConfig.Weekly w = cfg.weekly.get(r.nextInt(cfg.weekly.size()));
            Bounty b = switch (w.type == null ? "" : w.type) {
                case "kill" -> {
                    List<Mob> pool = new ArrayList<>();
                    for (Mob m : sorted()) if (m.natural() && m.tier() >= w.min_tier && m.tier() <= w.max_tier) pool.add(m);
                    yield pool.isEmpty() ? null : kill(pool.get(r.nextInt(pool.size())), w.need);
                }
                case "mine" -> {
                    BountyConfig.Ore o = cfg.ores.stream().filter(x -> x.id.equals(w.target)).findFirst().orElse(null);
                    yield o == null ? null : mine(o, w.need);
                }
                case "fish" -> {
                    Bounty f = new Bounty();
                    f.type = "fish";
                    f.target = w.target == null ? "any" : w.target;
                    f.need = Math.max(1, w.need);
                    Fish sp = fish.get(f.target);
                    f.label = label(f, sp == null ? null : sp.name());
                    yield f;
                }
                case "cook", "explore", "boss" -> simple(w.type, w.need, 2, 1);
                default -> null;
            };
            if (b != null) {
                b.diff = 2;
                b.mult = 1;
                return b;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ text

    static String label(Bounty b, String name) {
        int n = b.need;
        return switch (b.type) {
            case "kill" -> "Hunt " + n + " " + (n == 1 ? name : plural(name));
            case "fish" -> b.target.equals("any") ? "Catch " + n + " fish"
                    : b.target.startsWith("rarity:") ? "Catch " + n + " " + b.target.substring(7) + " (or rarer) fish"
                    : "Catch " + n + " " + name;
            case "mine" -> "Mine " + n + " " + name;
            case "cook" -> "Cook " + n + " meal" + (n == 1 ? "" : "s");
            case "explore" -> n == 1 ? "Find a place you have never been" : "Find " + n + " places you have never been";
            case "boss" -> n == 1 ? "Defeat a boss" : "Defeat " + n + " bosses";
            default -> b.type;
        };
    }

    static String plural(String s) {
        if (s == null || s.isEmpty()) return "";
        String l = s.toLowerCase();
        if (l.endsWith("wolf")) return s.substring(0, s.length() - 1) + "ves";
        if (l.endsWith("y") && l.length() > 1 && "aeiou".indexOf(l.charAt(l.length() - 2)) < 0) return s.substring(0, s.length() - 1) + "ies";
        if (l.endsWith("s") || l.endsWith("x") || l.endsWith("sh") || l.endsWith("ch")) return s + "es";
        return s + "s";
    }

    // ------------------------------------------------------------------ land and water

    private static final String[][] FAMILIES = {
            {"snow", "snowy", "frozen", "ice", "grove", "jagged", "frozen_peaks"},
            {"desert"}, {"badlands"}, {"savanna"}, {"jungle", "bamboo"}, {"swamp", "mangrove"},
            {"taiga"}, {"cherry"}, {"dark_forest", "pale_garden"}, {"peaks", "slopes", "windswept", "stony"},
            {"ocean"}, {"beach"}, {"river"}, {"mushroom"}, {"forest", "birch"}, {"plains", "meadow", "sunflower"}};

    /** A rough "kind of land" for a biome key, or null. */
    static String family(String biome) {
        if (biome == null) return null;
        String b = biome.substring(biome.indexOf(':') + 1);
        for (String[] f : FAMILIES) for (String w : f) if (b.contains(w)) return f[0];
        return null;
    }

    /** fishing.json "where" tags that bite near a board in this biome. */
    static Set<String> waterTags(String biome) {
        String b = biome == null ? "" : biome.substring(biome.indexOf(':') + 1);
        Set<String> t = new java.util.HashSet<>();
        if (b.contains("ocean")) {
            t.add("ocean");
            if (b.contains("warm") || b.contains("lukewarm")) t.add("warm_ocean");
            if (b.contains("cold") || b.contains("frozen")) t.add("cold_ocean");
        }
        if (b.contains("beach")) { t.add("beach"); t.add("ocean"); }
        if (b.contains("swamp")) t.add("swamp");
        if (b.contains("mangrove")) { t.add("mangrove"); t.add("swamp"); }
        if (b.contains("jungle") || b.contains("bamboo")) t.add("jungle");
        if (b.contains("snow") || b.contains("frozen") || b.contains("ice")) t.add("frozen");
        if (b.contains("cherry")) { t.add("cherry"); t.add("lake"); }
        if (b.contains("mushroom")) t.add("mushroom");
        // every village has a pond, a river or the sea somewhere near
        t.add("river");
        t.add("lake");
        t.add("freshwater");
        return t;
    }

    static int rarityRank(String r) {
        return FISH_RARITY.indexOf(r == null ? "" : r);
    }
}
