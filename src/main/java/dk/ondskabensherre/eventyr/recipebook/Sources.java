package dk.ondskabensherre.eventyr.recipebook;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Works out "Found in" (mob drops, bosses, chests, quests, fishing, the Colosseum, world bosses, vanilla mobs) and the
 * non-recipe "Used in" (boss summons, quest steps) for every item from the content files, so nothing is typed twice.
 */
final class Sources {
    private Sources() {}

    private static final int WRAP = 40;

    static void derive(Catalog cat, Content c) {
        Map<String, JsonObject> structures = new HashMap<>();
        for (JsonElement s : array(c.raw("structures"))) {
            JsonObject o = Json.obj(s);
            if (o != null) structures.put(Json.str(o, "id", ""), o);
        }
        Map<String, JsonObject> bosses = new HashMap<>();
        for (JsonElement b : array(c.raw("bosses"))) {
            JsonObject o = Json.obj(b);
            if (o != null) bosses.put(Json.str(o, "id", ""), o);
        }
        step("mobs", () -> mobs(cat, c, structures));
        step("bosses", () -> bosses(cat, c, structures));
        step("loot", () -> loot(cat, c, structures, bosses));
        step("quests", () -> quests(cat, c));
        step("replacements", () -> replacements(cat, c));
        step("fishing", () -> fishing(cat));
        step("colosseum", () -> colosseum(cat));
        step("world bosses", () -> worldBosses(cat));
        step("armor forge", () -> forge(cat, c));
        step("fallbacks", () -> fallbacks(cat, c));
    }

    private static void forge(Catalog cat, Content c) {
        for(var d:c.items.values())if(d.isArmor())add(cat,"eventyr:"+d.id,new Source(Material.BLAST_FURNACE,"Armor Forge",Source.TEAL,
                List.of("Upgrade this same worn piece one step at a time.","Keeps set, gems, reforge, enchants and name.","The forge shows the exact cost and protection gain."),"eventyr:armor_forge"));
        for(JsonElement el:array(c.raw("bosses")))gearSource(cat,c,Json.obj(el));
        JsonObject worlds=Json.obj(Json.content("worldbosses"));
        if(worlds!=null)for(JsonElement el:Json.arr(worlds,"bosses"))gearSource(cat,c,Json.obj(el));
    }

    private static void gearSource(Catalog cat, Content c, JsonObject boss) {
        if(boss==null||boss.has("enabled")&&!boss.get("enabled").getAsBoolean())return;
        String id=Json.str(boss,"id",""), name=Json.str(boss,"name",id);
        String crate="eventyr:boss_crate_"+id;
        add(cat,crate,new Source(Material.ENDER_CHEST,name+" victory",Source.PURPLE,List.of("Personal boss crate for eligible contributors."),null));
        JsonObject gear=Json.obj(boss,"gear");if(gear==null)return;
        List<String> lines=List.of("15% gear chance per roll: a whole set OR a tool.","First two eligible crates: three rolls, one gear prize at most.",
                "Award strength: "+ItemModule.tierName(Json.integer(gear,"tier",6)));
        Source source=new Source(Material.ENDER_CHEST,name+" Boss Crate",Source.PURPLE,lines,crate);
        var set=c.sets.get(Json.str(gear,"armor_set",""));
        if(set!=null)for(String piece:set.pieces)add(cat,"eventyr:"+piece,source);
        String tool=Json.str(gear,"tool","");if(!tool.isEmpty())add(cat,"eventyr:"+tool,source);
    }

    private static void step(String what, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().warning("Recipe browser: could not derive " + what + " sources: " + e);
        }
    }

    private static JsonArray array(JsonElement e) {
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    static void add(Catalog cat, String itemRef, Source s) {
        Entry e = cat.find(itemRef);
        if (e != null) e.found.add(s);
    }

    static Material egg(String entity) {
        String n = entity == null ? "" : entity.toUpperCase(Locale.ROOT).replace("MINECRAFT:", "");
        Material m = Material.matchMaterial(n + "_SPAWN_EGG");
        return m != null ? m : Material.SKELETON_SKULL;
    }

    // ------------------------------------------------------------------ mobs and bosses

    private static void mobs(Catalog cat, Content c, Map<String, JsonObject> structures) {
        for (JsonElement el : array(c.raw("mobs"))) {
            JsonObject m = Json.obj(el);
            if (m == null) continue;
            String name = Json.str(m, "name", Json.title(Json.str(m, "id", "")));
            for (JsonElement d : Json.arr(m, "drops")) {
                JsonObject drop = Json.obj(d);
                if (drop == null) continue;
                List<String> lines = new ArrayList<>();
                lines.add("Mob drop · " + Json.pct(Json.num(drop, "chance", 1)) + " · " + amount(drop));
                lines.add(dk.ondskabensherre.eventyr.item.ItemModule.stage(Json.integer(m, "tier", 1)) + " · " + region(Json.obj(m, "region"), structures));
                lines.addAll(wrapped(Json.str(m, "description", ""), 2));
                add(cat, Json.str(drop, "item", ""), new Source(egg(Json.str(m, "base", "")), name, Source.RED, lines, null));
            }
        }
    }

    private static String region(JsonObject region, Map<String, JsonObject> structures) {
        if (region == null) return "Overworld";
        List<String> parts = new ArrayList<>();
        String dim = Json.str(region, "dimension", "overworld");
        if (!dim.equals("overworld")) parts.add("the " + Json.title(dim));
        List<String> structs = new ArrayList<>();
        for (JsonElement s : Json.arr(region, "structures")) {
            JsonObject so = structures.get(s.getAsString());
            structs.add(so == null ? Json.title(s.getAsString()) : Json.str(so, "name", Json.title(s.getAsString())));
        }
        if (!structs.isEmpty()) parts.add(String.join(", ", structs));
        List<String> biomes = new ArrayList<>();
        for (JsonElement b : Json.arr(region, "biomes")) if (!b.getAsString().equals("*")) biomes.add(Json.title(b.getAsString()));
        if (!biomes.isEmpty()) {
            parts.add(String.join(", ", biomes.subList(0, Math.min(3, biomes.size()))) + (biomes.size() > 3 ? " +" + (biomes.size() - 3) : ""));
        }
        return parts.isEmpty() ? "Anywhere in the " + Json.title(dim) : String.join(" · ", parts);
    }

    private static void bosses(Catalog cat, Content c, Map<String, JsonObject> structures) {
        for (JsonElement el : array(c.raw("bosses"))) {
            JsonObject b = Json.obj(el);
            if (b == null) continue;
            String name = Json.str(b, "name", Json.title(Json.str(b, "id", "")));
            String title = Json.str(b, "title", "");
            String summon = Json.str(b, "summon_item", "");
            JsonObject arena = structures.get(Json.str(b, "arena", ""));
            String arenaName = arena == null ? Json.title(Json.str(b, "arena", "")) : Json.str(arena, "name", "");
            for (JsonElement d : Json.arr(b, "drops")) {
                JsonObject drop = Json.obj(d);
                if (drop == null) continue;
                List<String> lines = new ArrayList<>();
                lines.add("Boss drop · " + Json.pct(Json.num(drop, "chance", 1)) + " · " + amount(drop));
                lines.add("Tier " + Json.integer(b, "tier", 1) + " · " + Extras.trim(Json.num(b, "health", 0)) + " health");
                if (!arenaName.isEmpty()) lines.add("Arena: " + arenaName);
                Entry summonEntry = summon.isEmpty() ? null : cat.find(summon);
                if (summonEntry != null) lines.add("Summon with: " + summonEntry.name);
                add(cat, Json.str(drop, "item", ""), new Source(egg(Json.str(b, "base", "")),
                        title.isEmpty() ? name : name + ", " + title, Source.PURPLE, lines, summonEntry == null ? null : summonEntry.ref));
            }
            Entry summonEntry = summon.isEmpty() ? null : cat.find(summon);
            if (summonEntry != null) {
                List<String> lines = new ArrayList<>();
                lines.add("Summons the boss " + name + (title.isEmpty() ? "" : ", " + title));
                if (!arenaName.isEmpty()) lines.add("Use it in: " + arenaName);
                summonEntry.uses.add(new Source(egg(Json.str(b, "base", "")), "Boss summon: " + name, Source.PURPLE, lines, null));
            }
        }
    }

    // ------------------------------------------------------------------ chests

    private static void loot(Catalog cat, Content c, Map<String, JsonObject> structures, Map<String, JsonObject> bosses) {
        Map<String, List<JsonObject>> usersOf = new HashMap<>();
        for (JsonObject s : structures.values()) {
            String table = Json.str(s, "loot_table", "");
            if (!table.isEmpty()) usersOf.computeIfAbsent(table, k -> new ArrayList<>()).add(s);
        }
        for (JsonElement el : array(c.raw("loot_tables"))) {
            JsonObject t = Json.obj(el);
            if (t == null) continue;
            String id = Json.str(t, "id", "");
            if (id.equals("colosseum_rewards")) continue;
            double[] rolls = rolls(t);
            JsonArray entries = Json.arr(t, "entries");
            double total = 0;
            for (JsonElement e : entries) total += Json.num(Json.obj(e), "weight", 1);
            if (total <= 0) continue;
            for (JsonElement e : entries) {
                JsonObject entry = Json.obj(e);
                if (entry == null) continue;
                double p = Json.num(entry, "weight", 1) / total;
                double perChest = 1 - Math.pow(1 - p, (rolls[0] + rolls[1]) / 2);
                String chance = "~" + Json.pct(perChest) + " per chest · " + amount(entry);
                String rolled = "Rolled " + Json.range((int) rolls[0], (int) rolls[1]) + " times per chest";
                String item = Json.str(entry, "item", "");
                List<JsonObject> users = usersOf.getOrDefault(id, List.of());
                if (id.startsWith("inject_")) {
                    List<String> vanilla = new ArrayList<>();
                    for (JsonElement v : Json.arr(t, "vanilla_tables")) vanilla.add(Json.title(v.getAsString()));
                    List<String> lines = new ArrayList<>(List.of(chance, rolled));
                    if (!vanilla.isEmpty()) lines.addAll(wrapped("Added to: " + String.join(", ", vanilla), 3));
                    add(cat, item, new Source(Material.CHEST, Json.title(id.substring(7)) + " chests", Source.GOLD, lines, null));
                } else if (id.equals("worldboss_rewards")) {
                    add(cat, item, new Source(Material.DRAGON_HEAD, "World boss rewards", Source.RED, List.of(chance, rolled), null));
                } else if (users.isEmpty()) {
                    add(cat, item, new Source(Material.CHEST, Json.title(id), Source.GOLD, List.of(chance, rolled), null));
                } else {
                    for (JsonObject s : users) {
                        boolean boss = !Json.str(s, "boss", "").isEmpty() && bosses.containsKey(Json.str(s, "boss", ""));
                        List<String> lines = new ArrayList<>(List.of(chance, rolled));
                        lines.add("Found in the " + Json.title(Json.str(s, "dimension", "overworld")));
                        add(cat, item, new Source(boss ? Material.ENDER_CHEST : Material.CHEST,
                                Json.str(s, "name", Json.title(Json.str(s, "id", ""))) + (boss ? " hoard" : " chests"), Source.GOLD, lines, null));
                    }
                }
            }
        }
    }

    private static double[] rolls(JsonObject t) {
        JsonElement r = t.get("rolls");
        if (r != null && r.isJsonArray() && r.getAsJsonArray().size() >= 2) {
            return new double[]{r.getAsJsonArray().get(0).getAsDouble(), r.getAsJsonArray().get(1).getAsDouble()};
        }
        double n = r != null && r.isJsonPrimitive() ? r.getAsDouble() : 1;
        return new double[]{n, n};
    }

    // ------------------------------------------------------------------ quests

    private static void quests(Catalog cat, Content c) {
        for (JsonElement el : array(c.raw("quests"))) {
            JsonObject q = Json.obj(el);
            if (q == null) continue;
            String name = Json.str(q, "name", Json.title(Json.str(q, "id", "")));
            List<String> steps = new ArrayList<>();
            for (JsonElement s : Json.arr(q, "steps")) {
                JsonObject so = Json.obj(s);
                if (so == null) continue;
                steps.add("• " + Json.str(so, "text", Json.title(Json.str(so, "target", ""))));
                if ("collect".equals(Json.str(so, "type", ""))) {
                    Entry target = cat.find(Json.str(so, "target", ""));
                    if (target != null) {
                        target.uses.add(new Source(Material.WRITABLE_BOOK, "Quest: " + name, Source.BLUE,
                                List.of("Collect " + Json.integer(so, "amount", 1) + " of it", "Given by: " + Json.str(q, "giver", "a quest lectern")), null));
                    }
                }
            }
            List<String> lines = new ArrayList<>();
            lines.add("Quest reward · from " + Json.str(q, "giver", "a quest lectern"));
            lines.addAll(steps.subList(0, Math.min(5, steps.size())));
            if (steps.size() > 5) lines.add("• ... " + (steps.size() - 5) + " more steps");
            add(cat, Json.str(q, "reward", ""), new Source(Material.WRITABLE_BOOK, name, Source.BLUE, lines, null));
        }
    }

    // ------------------------------------------------------------------ vanilla mobs

    private static void replacements(Catalog cat, Content c) {
        JsonElement root = c.raw("replacements");
        for (JsonElement el : array(root)) {
            JsonObject r = Json.obj(el);
            if (r == null) continue;
            String mob = Json.str(r, "source", "");
            for (JsonElement g : Json.arr(r, "gives")) {
                JsonObject give = Json.obj(g);
                if (give == null) continue;
                List<String> lines = new ArrayList<>();
                lines.add("Drop chance " + Json.pct(Json.num(give, "chance", 1)) + " · " + amount(give));
                String replaces = Json.str(r, "replaces", "");
                if (!replaces.isEmpty()) lines.addAll(wrapped("Takes the place of: " + replaces, 2));
                lines.addAll(wrapped(Json.str(r, "note", ""), 2));
                add(cat, Json.str(give, "item", ""), new Source(egg(mob), Json.title(mob) + " (vanilla)", Source.RED, lines, null));
            }
        }
    }

    // ------------------------------------------------------------------ fishing

    private static void fishing(Catalog cat) {
        JsonObject root = Json.obj(Json.content("fishing"));
        if (root == null) return;
        for (JsonElement el : Json.arr(root, "species")) {
            JsonObject s = Json.obj(el);
            if (s == null) continue;
            String id = Json.str(s, "id", "");
            String name = Json.str(s, "name", Json.title(id));
            List<String> where = new ArrayList<>();
            for (JsonElement w : Json.arr(s, "where")) where.add(Json.title(w.getAsString()));
            List<String> cond = new ArrayList<>();
            for (String k : List.of("time", "weather", "depth")) {
                String v = Json.str(s, k, "any");
                if (!v.equals("any")) cond.add(k + ": " + v);
            }
            List<String> lines = new ArrayList<>();
            lines.add(ItemModule.cap(Json.str(s, "rarity", "common")) + " catch");
            lines.addAll(wrapped("Waters: " + String.join(", ", where), 2));
            if (!cond.isEmpty()) lines.add(String.join(" · ", cond));
            Entry fish = cat.find("fishing:fish_" + id);
            if (fish != null) fish.found.add(new Source(Material.FISHING_ROD, "Fishing", Source.TEAL, lines, null));
            for (JsonElement y : Json.arr(s, "yields")) {
                JsonObject yo = Json.obj(y);
                if (yo == null) continue;
                add(cat, Json.str(yo, "item", ""), new Source(Material.FISHING_ROD, "Reeled in: " + name, Source.TEAL,
                        List.of(Json.pct(Json.num(yo, "chance", 1)) + " per fish · " + amount(yo), "Catch it in: " + String.join(", ", where.subList(0, Math.min(4, where.size())))),
                        "fishing:fish_" + id));
            }
        }
        JsonObject treasure = Json.obj(root, "treasure");
        if (treasure != null) {
            double total = 0;
            for (JsonElement e : Json.arr(treasure, "entries")) total += Json.num(Json.obj(e), "weight", 1);
            for (JsonElement e : Json.arr(treasure, "entries")) {
                JsonObject entry = Json.obj(e);
                if (entry == null || total <= 0) continue;
                String chance = "~" + Json.pct(Json.num(entry, "weight", 1) / total) + " of treasure · " + amount(entry);
                add(cat, Json.str(entry, "item", ""), new Source(Material.FISHING_ROD, "Fishing treasure", Source.TEAL,
                        List.of(chance, "Treasure replaces a fish on about " + Json.pct(Json.num(treasure, "chance", 0.03)) + " of casts"), null));
            }
        }
    }

    // ------------------------------------------------------------------ colosseum and world bosses

    private interface Visitor {
        void item(String ref, String context, double chance, JsonObject entry);
    }

    private static void colosseum(Catalog cat) {
        JsonObject root = Json.obj(Json.content("colosseum"));
        if (root == null) return;
        walk(root.get("rewards"), "", "The Colosseum", (ref, ctx, chance, entry) -> {
            List<String> lines = new ArrayList<>();
            lines.add(ctx.isEmpty() ? "Colosseum reward" : "Reward for " + ctx);
            lines.add((chance > 0 ? "~" + Json.pct(chance) + " per reward roll · " : "") + amount(entry));
            lines.add("Fight on after each wave for bigger rewards");
            add(cat, ref, new Source(Material.GOLDEN_HELMET, "The Colosseum", Source.GOLD, lines, null));
        });
    }

    private static void worldBosses(Catalog cat) {
        JsonElement root = Json.content("worldbosses");
        if (root == null) return;
        walk(root, "", "World boss", (ref, ctx, chance, entry) -> {
            List<String> lines = new ArrayList<>();
            lines.add("World boss reward" + (chance > 0 ? " · ~" + Json.pct(chance) : ""));
            lines.add("Appears at random in a sky arena");
            add(cat, ref, new Source(Material.DRAGON_HEAD, ctx.isEmpty() ? "World boss" : ctx, Source.RED, lines, null));
        });
    }

    /**
     * Walks a reward structure looking for item references. Entry arrays with weights give per-roll chances; the
     * nearest wave range or named object becomes the context.
     */
    private static void walk(JsonElement e, String ctx, String fallback, Visitor v) {
        walk(e, "", ctx, fallback, v);
    }

    private static void walk(JsonElement e, String key, String ctx, String fallback, Visitor v) {
        if (e == null) return;
        if (e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            double total = 0;
            for (JsonElement x : a) if (x.isJsonObject() && x.getAsJsonObject().has("weight")) total += Json.num(x.getAsJsonObject(), "weight", 0);
            for (JsonElement x : a) {
                JsonObject o = Json.obj(x);
                if (o != null && o.has("item") && o.get("item").isJsonPrimitive()) {
                    double chance = total > 0 && o.has("weight") ? Json.num(o, "weight", 0) / total : Json.num(o, "chance", 0);
                    v.item(Json.str(o, "item", ""), ctx.isEmpty() ? fallback : ctx, chance, o);
                } else if (x.isJsonPrimitive() && rewardKey(key)) {
                    v.item(x.getAsString(), ctx.isEmpty() ? fallback : ctx, 0, new JsonObject());
                } else {
                    walk(x, key, ctx, fallback, v);
                }
            }
        } else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            String next = ctx;
            if (o.has("from") && o.has("to")) next = "waves " + Json.integer(o, "from", 1) + "-" + Json.integer(o, "to", 1);
            else if (o.has("wave")) next = "wave " + Json.integer(o, "wave", 1);
            else if (o.has("id") && o.has("name") && o.get("name").isJsonPrimitive()) next = Json.str(o, "name", ctx);
            for (Map.Entry<String, JsonElement> en : o.entrySet()) walk(en.getValue(), en.getKey(), next, fallback, v);
        } else if (e.isJsonPrimitive() && key.equals("item")) {
            v.item(e.getAsString(), ctx.isEmpty() ? fallback : ctx, 0, new JsonObject());
        }
    }

    private static boolean rewardKey(String key) {
        return switch (key) {
            case "rewards", "drops", "loot", "guaranteed", "exclusive", "items", "reward" -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ everything left

    private static void fallbacks(Catalog cat, Content c) {
        for (ItemDef d : c.items.values()) {
            Entry e = cat.find("eventyr:" + d.id);
            if (e == null) continue;
            JsonObject secret = Json.obj(d.source, "secret");
            if (secret != null) {
                List<String> lines = new ArrayList<>(wrapped(Json.str(secret, "how", ""), 3));
                String hint = Json.str(secret, "hint", "");
                if (!hint.isEmpty()) lines.addAll(wrapped("Hint: " + hint, 3));
                lines.add("Chance when you do it: " + Json.pct(Json.num(secret, "chance", 1)));
                e.found.add(new Source(Material.ENDER_EYE, "A secret", Source.PURPLE, lines, null));
                continue;
            }
            if (!e.found.isEmpty()) continue;
            String kind = d.sourceKind();
            if (List.of("eshop","colosseum","colosseum_jackpot","fishing").contains(kind)) {
                String title=switch(kind) { case "eshop"->"Peak Treasury /eshop"; case "colosseum"->"Colosseum depth / Laurel Shrine";
                    case "colosseum_jackpot"->"Colosseum jackpot (0.1–0.2% per wave)"; default->"Giant / whale fishing"; };
                e.found.add(new Source(kind.equals("eshop")?Material.EMERALD_BLOCK:Material.GOLDEN_HELMET,title,Source.GOLD,wrapped(d.lore,5),null));
                continue;
            }
            if (kind.isEmpty() || kind.equals("craft")) continue;
            e.found.add(new Source(Material.PAPER, "Known source", Source.GREY,
                    List.of(ItemModule.cap(kind) + ": " + Json.title(String.valueOf(d.sourceValue()).replaceAll("[\\[\\]\"]", ""))), null));
        }
        for (MaterialDef m : c.materials.values()) {
            Entry e = cat.find("eventyr:" + m.id);
            if (e == null || !e.found.isEmpty() || m.source == null || m.source.isEmpty()) continue;
            e.found.add(new Source(Material.PAPER, "Where to find it", Source.GREY, wrapped(m.source, 4), null));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String amount(JsonObject o) {
        return "x" + Json.range(Json.integer(o, "min", 1), Json.integer(o, "max", Json.integer(o, "min", 1)));
    }

    private static List<String> wrapped(String text, int maxLines) {
        if (text == null || text.isEmpty()) return List.of();
        List<String> lines = ItemModule.wrap(text, WRAP);
        return lines.size() <= maxLines ? lines : new ArrayList<>(lines.subList(0, maxLines));
    }
}
