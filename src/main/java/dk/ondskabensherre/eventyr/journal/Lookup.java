package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.MythicDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import net.kyori.adventure.text.format.TextColor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Everything the journal derives from content, built once per content snapshot (and rebuilt on reload):
 * id → JSON maps for the raw files, the "Used in" / "Found in" cross references, and the list of every wiki entry
 * (for the A–Z index and search). Links between entries are "targets" such as {@code item:flintblade} or
 * {@code boss:skarnveil}, opened with /wiki &lt;target&gt;.
 */
final class Lookup {

    final Content content;
    final Extras extras;
    final Map<String, JsonObject> mobs = new LinkedHashMap<>();
    final Map<String, JsonObject> bosses = new LinkedHashMap<>();
    final Map<String, JsonObject> structures = new LinkedHashMap<>();
    final Map<String, JsonObject> quests = new LinkedHashMap<>();
    final Map<String, JsonObject> lootTables = new LinkedHashMap<>();
    final Map<String, JsonObject> discoveries = new LinkedHashMap<>();
    final Map<String, JsonObject> fish = new LinkedHashMap<>();
    final Map<String, JsonObject> fishRarities = new LinkedHashMap<>();
    final Map<String, JsonObject> fishVariants = new LinkedHashMap<>();
    final Map<String, JsonObject> rods = new LinkedHashMap<>();
    final Map<String, JsonObject> baits = new LinkedHashMap<>();
    final Map<String, JsonObject> gear = new LinkedHashMap<>();
    final Map<String, JsonObject> meals = new LinkedHashMap<>();
    final Map<String, JsonObject> worldBosses = new LinkedHashMap<>();
    final Map<String, JsonObject> packs = new LinkedHashMap<>();
    final Map<String, JsonObject> upgrades = new LinkedHashMap<>();
    final Map<String, Extras.Ench> enchants = new LinkedHashMap<>();
    /** loot table id → structure ids whose chests use it. */
    final Map<String, List<String>> lootSites = new HashMap<>();
    /** structure id → boss id fought there. */
    final Map<String, String> arenaBoss = new HashMap<>();
    /** quest id → structure ids with its lectern. */
    final Map<String, List<String>> questSites = new HashMap<>();
    /** ingredient ref ("eventyr:x", "minecraft:x") → what it is used in. */
    final Map<String, Set<Ref>> usedIn = new HashMap<>();
    /** item ref → where it can be found. */
    final Map<String, Set<Ref>> foundIn = new HashMap<>();
    /** target → chapter key. */
    final Map<String, String> chapterOf = new HashMap<>();
    /** Every entry, for A–Z and search. */
    final List<Entry> entries = new ArrayList<>();

    /** A link to a wiki entry with a short note ("50%", "chests", …). */
    record Ref(String target, String name, String note) {}

    record Entry(String name, String target, String chapter, TextColor color) {}

    Lookup(Content c, Extras x) {
        this.content = c;
        this.extras = x;
        index(c.raw("mobs"), mobs);
        index(c.raw("bosses"), bosses);
        index(c.raw("structures"), structures);
        index(c.raw("quests"), quests);
        index(c.raw("loot_tables"), lootTables);
        index(c.raw("discoveries"), discoveries);
        if (x.fishing != null) {
            index(x.fishing.get("species"), fish);
            index(x.fishing.get("rarities"), fishRarities);
            index(x.fishing.get("variants"), fishVariants);
            index(x.fishing.get("rods"), rods);
            index(x.fishing.get("baits"), baits);
            index(x.fishing.get("gear"), gear);
        }
        for (JsonObject m : x.meals) meals.put(str(m, "id", "?"), m);
        for (JsonObject b : x.worldBosses) worldBosses.put(str(b, "id", "?"), b);
        if (x.backpacks != null) {
            index(x.backpacks.get("tiers"), packs);
            index(x.backpacks.get("upgrades"), upgrades);
        }
        for (Extras.Ench e : x.enchants) enchants.put(e.id(), e);
        for (JsonObject s : structures.values()) {
            String id = str(s, "id", "?");
            String table = str(s, "loot_table", null);
            if (table != null) lootSites.computeIfAbsent(table, k -> new ArrayList<>()).add(id);
            String q = str(s, "quest_lectern", null);
            if (q != null) questSites.computeIfAbsent(q, k -> new ArrayList<>()).add(id);
        }
        for (Map.Entry<String, JsonObject> b : bosses.entrySet()) {
            String arena = str(b.getValue(), "arena", null);
            if (arena != null) arenaBoss.put(arena, b.getKey());
        }
        crossReferences();
        entries();
    }

    private static void index(JsonElement json, Map<String, JsonObject> into) {
        if (json == null || !json.isJsonArray()) return;
        for (JsonElement e : json.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String id = str(o, "id", null);
            if (id != null) into.put(id, o);
        }
    }

    // ------------------------------------------------------------------ cross references

    private void crossReferences() {
        for (ItemDef d : content.items.values()) {
            if ("craft".equals(d.sourceKind()) && d.sourceValue() != null && d.sourceValue().isJsonObject())
                for (String ref : keyRefs(d.sourceValue().getAsJsonObject().get("key"))) use(ref, targetOf(d), d.name, "craft");
        }
        for (JsonObject p : packs.values()) for (JsonObject r : objects(p, "recipes"))
            for (String ref : keyRefs(r.get("key"))) use(ref, "pack:" + str(p, "id", "?"), str(p, "name", "?"), "backpack");
        for (JsonObject u : upgrades.values()) for (JsonObject r : objects(u, "recipes"))
            for (String ref : keyRefs(r.get("key"))) use(ref, "upgrade:" + str(u, "id", "?"), str(u, "name", "?"), "upgrade");
        for (Map.Entry<String, Map<String, JsonObject>> e : Map.of("rod", rods, "bait", baits, "gear", gear).entrySet()) {
            for (JsonObject o : e.getValue().values()) {
                JsonObject r = o.has("recipe") && o.get("recipe").isJsonObject() ? o.getAsJsonObject("recipe") : null;
                if (r == null) continue;
                Set<String> refs = new LinkedHashSet<>(keyRefs(r.get("key")));
                refs.addAll(strings(r, "shapeless"));
                for (String ref : refs) use(ref, e.getKey() + ":" + str(o, "id", "?"), str(o, "name", "?"), "fishing");
            }
        }
        for (JsonObject m : meals.values()) {
            Set<String> refs = new LinkedHashSet<>();
            collectRefs(m, refs);
            for (String ref : refs) use(ref, "meal:" + str(m, "id", "?"), str(m, "name", "?"), "meal");
        }
        for (Map.Entry<String, JsonObject> m : mobs.entrySet())
            for (JsonObject d : objects(m.getValue(), "drops"))
                found(str(d, "item", null), "mob:" + m.getKey(), str(m.getValue(), "name", "?"), percent(num(d, "chance", 1)));
        for (Map.Entry<String, JsonObject> b : bosses.entrySet())
            for (JsonObject d : objects(b.getValue(), "drops"))
                found(str(d, "item", null), "boss:" + b.getKey(), str(b.getValue(), "name", "?"), "boss · " + percent(num(d, "chance", 1)));
        for (Map.Entry<String, JsonObject> t : lootTables.entrySet()) {
            List<String> sites = lootSites.getOrDefault(t.getKey(), List.of());
            for (JsonObject en : objects(t.getValue(), "entries")) {
                String item = str(en, "item", null);
                for (String s : sites) found(item, "structure:" + s, structureName(s), "chests");
                if (sites.isEmpty() && t.getValue().has("vanilla_tables")) found(item, null, "Vanilla " + pretty(t.getKey().replace("inject_", "")).toLowerCase(Locale.ROOT) + " chests", null);
            }
        }
        for (Map.Entry<String, JsonObject> f : fish.entrySet())
            for (JsonObject y : objects(f.getValue(), "yields"))
                found(str(y, "item", null), "fish:" + f.getKey(), str(f.getValue(), "name", "?"), "fishing");
        for (JsonObject b : extras.worldBosses) {
            Set<String> refs = new LinkedHashSet<>();
            collectRefs(b, refs);
            for (String ref : refs) found(ref, "wboss:" + str(b, "id", "?"), str(b, "name", "?"), "world boss");
        }
        if (extras.colosseum != null && extras.colosseum.has("rewards") && extras.colosseum.get("rewards").isJsonObject())
            for (JsonObject br : objects(extras.colosseum.getAsJsonObject("rewards"), "brackets"))
                for (JsonObject en : objects(br, "entries"))
                    found(str(en, "item", null), "chapter:colosseum", "Colosseum",
                            "waves " + (int) num(br, "from", 1) + "–" + (int) num(br, "to", 1));
        for (ItemDef d : content.items.values()) {
            switch (d.sourceKind()) {
                case "eshop" -> found("eventyr:"+d.id,null,"Peak Treasury /eshop","emerald purchase");
                case "colosseum" -> found("eventyr:"+d.id,"chapter:colosseum","Colosseum depth milestone / Laurel Shrine","exclusive");
                case "colosseum_jackpot" -> found("eventyr:"+d.id,"chapter:colosseum","Colosseum jackpot","0.1–0.2% per wave");
                case "fishing" -> found("eventyr:"+d.id,"chapter:fish","Giant fishing","exclusive artifact");
                case "boss" -> found("eventyr:" + d.id, "boss:" + d.sourceValue().getAsString(), mobName(d.sourceValue().getAsString()), "boss");
                case "quest" -> found("eventyr:" + d.id, "quest:" + d.sourceValue().getAsString(), questName(d.sourceValue().getAsString()), "reward");
                default -> { }
            }
        }
    }

    private void use(String ref, String target, String name, String note) {
        if (ref == null) return;
        usedIn.computeIfAbsent(norm(ref), k -> new LinkedHashSet<>()).add(new Ref(target, name, note));
    }

    private void found(String ref, String target, String name, String note) {
        if (ref == null) return;
        foundIn.computeIfAbsent(norm(ref), k -> new LinkedHashSet<>()).add(new Ref(target, name, note));
    }

    /** Ingredient refs of a recipe "key" object whose values are a ref or a list of refs. */
    static List<String> keyRefs(JsonElement key) {
        List<String> out = new ArrayList<>();
        if (key == null || !key.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> e : key.getAsJsonObject().entrySet()) {
            JsonElement v = e.getValue();
            if (v.isJsonPrimitive()) out.add(v.getAsString());
            else if (v.isJsonArray()) for (JsonElement x : (JsonArray) v) if (x.isJsonPrimitive()) out.add(x.getAsString());
        }
        return out;
    }

    private static void collectRefs(JsonElement e, Set<String> into) {
        if (e == null) return;
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            String s = e.getAsString();
            if (s.startsWith("eventyr:") || s.startsWith("fishing:") || (s.startsWith("minecraft:") && s.indexOf(' ') < 0)) into.add(s);
        } else if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) collectRefs(x, into);
        } else if (e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet())
                if (!x.getKey().equals("id") && !x.getKey().equals("sound") && !x.getKey().equals("music")) collectRefs(x.getValue(), into);
        }
    }

    static String norm(String ref) {
        String r = ref.toLowerCase(Locale.ROOT);
        return r.contains(":") ? r : "eventyr:" + r;
    }

    // ------------------------------------------------------------------ entries

    private void entries() {
        Map<String, String> secretOf = new HashMap<>();
        for (ItemDef d : content.items.values()) {
            String chapter = chapterOfItem(d);
            chapterOf.put(targetOf(d), chapter);
            if (!("secret".equals(d.rarity) || "immortal".equals(d.rarity))) entries.add(new Entry(d.name, targetOf(d), chapter, Tip.PAGE_RARITY.get(d.rarity)));
            else secretOf.put(d.id, chapter);
        }
        for (MaterialDef m : content.materials.values()) add(m.name, "material:" + m.id, "materials", Tip.PAGE_RARITY.get(m.rarity));
        for (SetDef s : content.sets.values()) add(s.name, "set:" + s.id, "armor", Ui.SET);
        for (Map.Entry<String, JsonObject> e : mobs.entrySet()) add(str(e.getValue(), "name", e.getKey()), "mob:" + e.getKey(), "enemies", Ui.MOB);
        for (Map.Entry<String, JsonObject> e : bosses.entrySet()) add(str(e.getValue(), "name", e.getKey()), "boss:" + e.getKey(), "bosses", Ui.BOSS);
        for (Map.Entry<String, JsonObject> e : structures.entrySet()) add(str(e.getValue(), "name", e.getKey()), "structure:" + e.getKey(), "structures", Ui.PLACE);
        for (Map.Entry<String, JsonObject> e : quests.entrySet()) add(str(e.getValue(), "name", e.getKey()), "quest:" + e.getKey(), "quests", Tip.LINK);
        for (Map.Entry<String, JsonObject> e : fish.entrySet()) chapterOf.put("fish:" + e.getKey(), "fish");
        for (String k : rods.keySet()) add(str(rods.get(k), "name", k), "rod:" + k, "fish", Ui.WATER);
        for (String k : baits.keySet()) add(str(baits.get(k), "name", k), "bait:" + k, "fish", Ui.WATER);
        for (String k : gear.keySet()) add(str(gear.get(k), "name", k), "gear:" + k, "fish", Ui.WATER);
        for (Map.Entry<String, JsonObject> e : meals.entrySet()) chapterOf.put("meal:" + e.getKey(), "meals");
        for (Map.Entry<String, JsonObject> e : worldBosses.entrySet()) add(str(e.getValue(), "name", e.getKey()), "wboss:" + e.getKey(), "worldbosses", Ui.BOSS);
        for (Map.Entry<String, JsonObject> e : packs.entrySet()) add(str(e.getValue(), "name", e.getKey()), "pack:" + e.getKey(), "backpacks", Ui.PLACE);
        for (Map.Entry<String, JsonObject> e : upgrades.entrySet()) add(str(e.getValue(), "name", e.getKey()), "upgrade:" + e.getKey(), "backpacks", Ui.PLACE);
        for (Extras.Ench e : enchants.values()) add(e.name(), "ench:" + e.id(), "enchantments", Ui.ARCANE);
        for (MythicDef m : content.mythics.values()) chapterOf.put("mythic:" + m.item, "mythics");
        for (String id : discoveries.keySet()) chapterOf.put("secret:" + id, "secrets");
        entries.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
    }

    private void add(String name, String target, String chapter, TextColor color) {
        chapterOf.put(target, chapter);
        entries.add(new Entry(name, target, chapter, color == null ? Tip.INK : color));
    }

    static String chapterOfItem(ItemDef d) {
        if (("secret".equals(d.rarity) || "immortal".equals(d.rarity))) return "secret";
        if (d.isMythic() && !"summon".equals(d.type)) return "mythics";
        if (d.isWeapon()) return "weapons";
        if (d.isTool()) return "tools";
        if (d.isArmor()) return "armor";
        if ("accessory".equals(d.type)) return "accessories";
        return "consumables";
    }

    /** The wiki target of an item (mythics open their mythic page). */
    String targetOf(ItemDef d) {
        return content.mythics.containsKey(d.id) ? "mythic:" + d.id : "item:" + d.id;
    }

    /** The wiki target of an ingredient or drop ref, or null for plain vanilla things. */
    String targetOfRef(String ref) {
        if (ref == null) return null;
        String r = norm(ref);
        if (r.startsWith("eventyr:")) {
            String id = r.substring(8);
            ItemDef d = content.items.get(id);
            if (d != null) return targetOf(d);
            if (content.materials.containsKey(id)) return "material:" + id;
            return null;
        }
        if (r.startsWith("backpack:") && packs.containsKey(r.substring(9))) return "pack:" + r.substring(9);
        if (r.startsWith("upgrade:") && upgrades.containsKey(r.substring(8))) return "upgrade:" + r.substring(8);
        if (r.startsWith("fishing:")) {
            String id = r.substring(8);
            if (id.startsWith("fish_") && fish.containsKey(id.substring(5))) return "fish:" + id.substring(5);
            if (fish.containsKey(id)) return "fish:" + id;
        }
        return null;
    }

    // ------------------------------------------------------------------ names

    /** Display name of "eventyr:x", "minecraft:x", "fishing:fish_x" or a bare Eventyr id. */
    String refName(String ref) {
        if (ref == null) return "?";
        if (ref.startsWith("#")) return "any " + pretty(ref.substring(ref.indexOf(':') + 1)).toLowerCase(Locale.ROOT);
        String id = ref.startsWith("eventyr:") ? ref.substring(8) : ref;
        if (!id.contains(":")) {
            ItemDef i = content.items.get(id);
            if (i != null) return i.name;
            MaterialDef m = content.materials.get(id);
            if (m != null) return m.name;
        }
        if (ref.startsWith("fishing:")) {
            String t = targetOfRef(ref);
            if (t != null) return str(fish.get(t.substring(5)), "name", pretty(t.substring(5)));
        }
        if (ref.startsWith("backpack:")) return str(packs.get(ref.substring(9)), "name", pretty(ref.substring(9)));
        if (ref.startsWith("upgrade:")) return str(upgrades.get(ref.substring(8)), "name", pretty(ref.substring(8)));
        return pretty(id.substring(id.indexOf(':') + 1));
    }

    String mobName(String id) {
        JsonObject m = mobs.get(id);
        if (m != null) return str(m, "name", pretty(id));
        JsonObject b = bosses.get(id);
        if (b != null) return str(b, "name", pretty(id));
        return pretty(id.substring(id.indexOf(':') + 1));
    }

    String mobTarget(String id) {
        return mobs.containsKey(id) ? "mob:" + id : bosses.containsKey(id) ? "boss:" + id : null;
    }

    String structureName(String id) {
        JsonObject s = structures.get(id);
        return s == null ? pretty(id) : str(s, "name", pretty(id));
    }

    String questName(String id) {
        JsonObject q = quests.get(id);
        return q == null ? pretty(id) : str(q, "name", pretty(id));
    }

    /** Where the chests of a loot table are: structure names, or the vanilla chests it is mixed into. */
    List<String> lootPlaces(String table) {
        List<String> out = new ArrayList<>();
        for (String s : lootSites.getOrDefault(table, List.of())) out.add(structureName(s));
        JsonObject t = lootTables.get(table);
        if (t != null && t.has("vanilla_tables") && t.get("vanilla_tables").isJsonArray()) {
            for (JsonElement v : t.getAsJsonArray("vanilla_tables")) {
                String path = v.getAsString();
                path = path.substring(path.lastIndexOf('/') + 1);
                out.add("vanilla " + pretty(path).toLowerCase(Locale.ROOT));
            }
        }
        if (out.isEmpty()) out.add(pretty(table.replace("_loot", "")));
        return out;
    }

    /** Fish rarity colour readable on the page. */
    TextColor fishColor(String rarity, boolean onPage) {
        JsonObject r = fishRarities.get(rarity);
        int rgb = 0x707070;
        try {
            if (r != null) rgb = Integer.parseInt(str(r, "color", "#707070").substring(1), 16);
        } catch (RuntimeException ignored) {
            // keep grey
        }
        return TextColor.color(onPage ? Ui.darken(rgb) : rgb);
    }

    // ------------------------------------------------------------------ json helpers

    static String str(JsonObject o, String key, String fallback) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    static double num(JsonObject o, String key, double fallback) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    static List<String> strings(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = o == null ? null : o.get(key);
        if (e == null || !e.isJsonArray()) return out;
        for (JsonElement x : (JsonArray) e) if (x.isJsonPrimitive()) out.add(x.getAsString());
        return out;
    }

    static List<JsonObject> objects(JsonObject o, String key) {
        List<JsonObject> out = new ArrayList<>();
        JsonElement e = o == null ? null : o.get(key);
        if (e == null || !e.isJsonArray()) return out;
        for (JsonElement x : (JsonArray) e) if (x.isJsonObject()) out.add(x.getAsJsonObject());
        return out;
    }

    /** "old_growth_birch_forest" → "Old Growth Birch Forest". */
    static String pretty(String id) {
        if (id == null || id.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String w : id.replace(':', ' ').split("[_ ]")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    static String percent(double chance) {
        double p = chance * 100;
        if (p >= 10 || p == Math.floor(p)) return fmt(Math.round(p * 10) / 10.0) + "%";
        return String.format(Locale.ROOT, p < 1 ? "%.2f" : "%.1f", p) + "%";
    }
}
