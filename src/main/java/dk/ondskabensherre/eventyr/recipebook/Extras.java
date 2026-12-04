package dk.ondskabensherre.eventyr.recipebook;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.tags.EnchantmentTagKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The optional content that other modules own: backpacks.json, fishing.json, meals.json and the custom enchantments.
 * Every reader is defensive; a file that is missing or shaped differently only means fewer entries.
 */
final class Extras {
    private Extras() {}

    private static final List<String> FILES = List.of("backpacks", "fishing", "meals", "colosseum", "worldbosses");

    private static final Map<String, String> ENCHANT_EFFECTS = Map.ofEntries(
            Map.entry("echo", "Melee hits sometimes strike a second time a moment later for a part of the damage."),
            Map.entry("frostbite", "Melee hits chill the target with Slowness and a frost overlay. Never freezes solid."),
            Map.entry("lifebloom", "Killing a monster heals you."),
            Map.entry("stormcaller", "Critical hits sometimes call a lightning bolt that also hurts nearby enemies. It sets nothing on fire."),
            Map.entry("ricochet", "Arrows that hit bounce to the next visible enemy nearby for reduced damage."),
            Map.entry("springheel", "Jump higher and survive longer falls."),
            Map.entry("magnetism", "Drops and experience from mined blocks go straight into your inventory."),
            Map.entry("prospector", "Ores sometimes yield an extra Eventyr material."),
            Map.entry("vein_seeker", "Sneak to make nearby ores glow through walls for a few seconds."),
            Map.entry("second_wind", "Once every two minutes a lethal hit leaves you with two hearts and a burst of regeneration."),
            Map.entry("swiftcast", "The abilities of this staff, wand or tome recharge faster."),
            Map.entry("soul_siphon", "Ability damage heals you a little."),
            Map.entry("overcharge", "Every kill takes time off the weapon's ability cooldowns."),
            Map.entry("anglers_fortune", "Better luck on every cast with a fishing rod."));
    private static final Map<String, String> APPLIES = Map.ofEntries(
            Map.entry("enchantable/melee", "Melee weapons"), Map.entry("enchantable/ranged", "Bows and crossbows"),
            Map.entry("enchantable/martial", "Melee weapons, bows and crossbows"),
            Map.entry("enchantable/magic", "Staffs, wands, tomes and throwing weapons"),
            Map.entry("enchantable/any_weapon", "Any weapon"), Map.entry("enchantable/tools", "Mining tools"),
            Map.entry("enchantable/pickaxes", "Pickaxes"), Map.entry("enchantable/chest", "Chestplates"),
            Map.entry("enchantable/boots", "Boots"), Map.entry("enchantable/fishing", "Fishing rods"));

    /** Changes whenever one of the optional files changes, so the catalog knows to rebuild. */
    static String stamp() {
        StringBuilder sb = new StringBuilder();
        for (String name : FILES) {
            Path file = Eventyr.get().contentDir().resolve(name + ".json");
            try {
                sb.append(Files.exists(file) ? Files.getLastModifiedTime(file).toMillis() + ":" + Files.size(file) : "-").append(',');
            } catch (IOException e) {
                sb.append('?').append(',');
            }
        }
        return sb.toString();
    }

    static void add(Catalog cat, Content c) {
        guard("backpacks", () -> backpacks(cat));
        guard("fishing", () -> fishing(cat));
        guard("meals", () -> meals(cat));
        guard("enchantments", () -> enchants(cat));
    }

    private static void guard(String what, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().warning("Recipe browser: skipped " + what + ": " + e);
        }
    }

    // ------------------------------------------------------------------ backpacks

    private static void backpacks(Catalog cat) {
        JsonObject root = Json.obj(Json.content("backpacks"));
        if (root == null) return;
        int rank = 0;
        for (JsonElement el : Json.arr(root, "tiers")) {
            JsonObject t = Json.obj(el);
            if (t == null || !t.has("id")) continue;
            String id = Json.str(t, "id", "");
            Entry e = new Entry("backpack:" + id, Json.str(t, "name", Json.title(id)), Entry.Kind.BACKPACK);
            e.cat = Entry.Cat.BACKPACKS;
            e.rarity = Json.str(t, "rarity", "common");
            e.rarityRank = Items.rank(e.rarity);
            e.tier = rank++;
            e.type = "backpack";
            e.search = (e.name + " backpack bag storage " + e.rarity).toLowerCase(Locale.ROOT);
            int slots = Json.integer(t, "slots", 9);
            int upgrades = Json.integer(t, "upgrade_slots", 0);
            List<Component> lore = new ArrayList<>();
            lore.add(Icons.line("Backpack · " + slots + " slots", Icons.DARK));
            lore.addAll(Icons.wrap(Json.str(t, "description", ""), Icons.GREY, true));
            if (upgrades > 0) lore.add(Icons.line("Upgrade slots: " + upgrades, Icons.GOLD));
            e.factory = () -> Icons.custom(Material.PAPER, e.name, cat.color(e.rarity), "eventyr:backpack_" + id, lore);
            cat.add(e);
            for (JsonElement r : Json.arr(t, "recipes")) {
                JsonObject ro = Json.obj(r);
                if (ro != null) cat.recipe(Recipe.parseShaped(Recipe.Station.CRAFTING, e.ref, 1, ro));
            }
        }
        for (JsonElement el : Json.arr(root, "upgrades")) {
            JsonObject u = Json.obj(el);
            if (u == null || !u.has("id")) continue;
            String id = Json.str(u, "id", "");
            Entry e = new Entry("upgrade:" + id, Json.str(u, "name", Json.title(id)), Entry.Kind.UPGRADE);
            e.cat = Entry.Cat.BACKPACKS;
            e.rarity = Json.str(u, "rarity", "uncommon");
            e.rarityRank = Items.rank(e.rarity);
            e.tier = 9;
            e.type = "upgrade";
            e.search = (e.name + " backpack upgrade " + e.rarity).toLowerCase(Locale.ROOT);
            List<Component> lore = new ArrayList<>();
            lore.add(Icons.line("Backpack upgrade", Icons.DARK));
            lore.addAll(Icons.wrap(Json.str(u, "description", ""), Icons.GREY, true));
            lore.add(Component.empty());
            lore.add(Icons.line("Craft it together with a backpack to install it.", Icons.KEY));
            e.factory = () -> Icons.custom(Material.PAPER, e.name, cat.color(e.rarity), "eventyr:backpack_upgrade_" + id, lore);
            cat.add(e);
            for (JsonElement r : Json.arr(u, "recipes")) {
                JsonObject ro = Json.obj(r);
                if (ro != null) cat.recipe(Recipe.parseShaped(Recipe.Station.CRAFTING, e.ref, 1, ro));
            }
        }
    }

    // ------------------------------------------------------------------ fishing

    private static void fishing(Catalog cat) {
        JsonObject root = Json.obj(Json.content("fishing"));
        if (root == null) return;
        for (JsonElement el : Json.arr(root, "rarities")) {
            JsonObject r = Json.obj(el);
            if (r == null) continue;
            try {
                cat.rarityColors.put(Json.str(r, "id", ""), Integer.parseInt(Json.str(r, "color", "#FFFFFF").replace("#", ""), 16));
            } catch (NumberFormatException ignored) {
                // keep the default colour
            }
        }
        Map<String, String> setOf = new HashMap<>();
        Map<String, JsonObject> sets = new HashMap<>();
        for (JsonElement el : Json.arr(root, "sets")) {
            JsonObject s = Json.obj(el);
            if (s == null) continue;
            sets.put(Json.str(s, "id", ""), s);
            for (JsonElement p : Json.arr(s, "pieces")) setOf.put(p.getAsString(), Json.str(s, "id", ""));
        }
        for (JsonElement el : Json.arr(root, "species")) species(cat, Json.obj(el));
        for (JsonElement el : Json.arr(root, "rods")) rod(cat, Json.obj(el));
        for (JsonElement el : Json.arr(root, "baits")) bait(cat, Json.obj(el));
        for (JsonElement el : Json.arr(root, "gear")) gear(cat, Json.obj(el), setOf, sets);
    }

    private static void species(Catalog cat, JsonObject s) {
        if (s == null || !s.has("id")) return;
        String id = Json.str(s, "id", "");
        Entry e = new Entry("fishing:fish_" + id, Json.str(s, "name", Json.title(id)), Entry.Kind.FISH);
        cat.alias("fishing:" + id, e.ref);
        e.cat = Entry.Cat.FISH;
        e.rarity = Json.str(s, "rarity", "common");
        e.rarityRank = Items.rank(e.rarity);
        e.tier = e.rarityRank;
        e.type = Json.str(s, "kind", "fish");
        e.search = (e.name + " fish fishing " + e.rarity + " " + e.type + " " + String.join(" ", whereOf(s))).toLowerCase(Locale.ROOT);
        double lo = 0, hi = 0;
        JsonElement w = s.get("weight");
        if (w != null && w.isJsonArray() && w.getAsJsonArray().size() == 2) {
            lo = w.getAsJsonArray().get(0).getAsDouble();
            hi = w.getAsJsonArray().get(1).getAsDouble();
        }
        List<Component> lore = new ArrayList<>();
        lore.add(Icons.line("Fish · " + ItemModule.cap(e.rarity) + " · " + ItemModule.cap(e.type), Icons.DARK));
        lore.addAll(Icons.wrap(Json.str(s, "description", ""), Icons.GREY, true));
        lore.add(Component.empty());
        if (hi > 0) lore.add(Icons.line("Weight " + trim(lo) + " - " + trim(hi) + " kg", Icons.GREY));
        lore.add(Icons.line("Difficulty " + trim(Json.num(s, "difficulty", 1)) + " · " + ItemModule.cap(Json.str(s, "behaviour", "calm")), Icons.GREY));
        JsonObject food = Json.obj(s, "food");
        if (food != null) lore.add(Icons.line("Food · " + trim(Json.num(food, "nutrition", 0)) + " hunger", Icons.GREEN));
        e.factory = () -> Icons.custom(Material.COD, e.name, cat.color(e.rarity), "eventyr:fish_" + id, lore);
        cat.add(e);
    }

    private static List<String> whereOf(JsonObject s) {
        List<String> out = new ArrayList<>();
        for (JsonElement w : Json.arr(s, "where")) out.add(Json.title(w.getAsString()));
        return out;
    }

    private static void rod(Catalog cat, JsonObject r) {
        if (r == null || !r.has("id")) return;
        String id = Json.str(r, "id", "");
        Entry e = new Entry("fishing:rod_" + id, Json.str(r, "name", Json.title(id)), Entry.Kind.ROD);
        cat.alias("fishing:" + id, e.ref);
        e.cat = Entry.Cat.FISHING;
        int tier = Json.integer(r, "tier", 0);
        boolean treasure = r.has("treasure_only") && r.get("treasure_only").getAsBoolean();
        e.rarity = treasure ? "legendary" : tier <= 0 ? "common" : tier == 1 ? "uncommon" : tier <= 3 ? "rare" : tier <= 5 ? "epic" : "legendary";
        e.rarityRank = Items.rank(e.rarity);
        e.tier = tier;
        e.type = "rod";
        e.search = (e.name + " fishing rod " + Json.str(r, "perk", "") + " " + Json.str(r, "perk_text", "")).toLowerCase(Locale.ROOT);
        List<Component> lore = new ArrayList<>();
        lore.add(Icons.line("Fishing rod · " + ItemModule.stage(tier), Icons.DARK));
        lore.addAll(Icons.wrap(Json.str(r, "description", ""), Icons.GREY, true));
        lore.add(Component.empty());
        lore.add(Icons.line("Lure " + trim(Json.num(r, "lure", 0)) + " · Luck " + trim(Json.num(r, "luck", 0)), Icons.GREY));
        lore.add(Icons.line("Control " + trim(Json.num(r, "control", 0)) + " · Resilience " + trim(Json.num(r, "resilience", 0)), Icons.GREY));
        lore.add(Icons.line("Reels up to " + trim(Json.num(r, "max_weight", 0)) + " kg", Icons.GREY));
        String perk = Json.str(r, "perk_text", "");
        if (!perk.isEmpty()) {
            lore.add(Component.empty());
            lore.addAll(Icons.wrap(perk, Icons.GOLD, false));
        }
        e.factory = () -> Icons.custom(Material.FISHING_ROD, e.name, cat.color(e.rarity), "eventyr:rod_" + id, lore);
        cat.add(e);
        craft(cat, e.ref, Json.obj(r, "recipe"));
    }

    private static void bait(Catalog cat, JsonObject b) {
        if (b == null || !b.has("id")) return;
        String id = Json.str(b, "id", "");
        Entry e = new Entry("fishing:bait_" + id, Json.str(b, "name", Json.title(id)), Entry.Kind.BAIT);
        cat.alias("fishing:" + id, e.ref);
        e.cat = Entry.Cat.FISHING;
        e.rarity = Json.str(b, "rarity", "common");
        e.rarityRank = Items.rank(e.rarity);
        e.type = "bait";
        e.search = (e.name + " fishing bait " + e.rarity).toLowerCase(Locale.ROOT);
        List<Component> lore = new ArrayList<>();
        lore.add(Icons.line("Fishing bait", Icons.DARK));
        lore.addAll(Icons.wrap(Json.str(b, "description", ""), Icons.GREY, true));
        lore.add(Component.empty());
        lore.add(Icons.line("Lure +" + trim(Json.num(b, "lure", 0)) + " · Luck +" + trim(Json.num(b, "luck", 0)), Icons.GREY));
        List<String> targets = new ArrayList<>();
        for (JsonElement t : Json.arr(b, "targets")) targets.add(Json.title(t.getAsString()));
        if (!targets.isEmpty()) lore.add(Icons.line("Attracts: " + String.join(", ", targets), Icons.GREEN));
        e.factory = () -> Icons.custom(Material.PAPER, e.name, cat.color(e.rarity), "eventyr:bait_" + id, lore);
        cat.add(e);
        craft(cat, e.ref, Json.obj(b, "recipe"));
    }

    private static void gear(Catalog cat, JsonObject g, Map<String, String> setOf, Map<String, JsonObject> sets) {
        if (g == null || !g.has("id") || "internal".equals(Json.str(g, "type", ""))) return;
        String id = Json.str(g, "id", "");
        String type = Json.str(g, "type", "charm");
        Entry e = new Entry("fishing:" + id, Json.str(g, "name", Json.title(id)), Entry.Kind.GEAR);
        e.cat = Entry.Cat.FISHING;
        e.rarity = Json.str(g, "rarity", "common");
        e.rarityRank = Items.rank(e.rarity);
        e.tier = Math.max(0, e.rarityRank - 1);
        e.type = type;
        JsonObject set = sets.get(setOf.get(id));
        if (set != null) {
            e.group = Json.str(set, "name", "");
            e.slot = Math.max(0, List.of("helmet", "chestplate", "leggings", "boots").indexOf(type));
        }
        e.search = (e.name + " fishing " + type + " " + e.rarity + " " + e.group).toLowerCase(Locale.ROOT);
        List<Component> lore = new ArrayList<>();
        lore.add(Icons.line("Fishing " + type.replace('_', ' ') + " · " + ItemModule.cap(e.rarity), Icons.DARK));
        lore.addAll(Icons.wrap(Json.str(g, "description", ""), Icons.GREY, true));
        JsonObject stats = Json.obj(g, "stats");
        if (stats != null && !stats.isEmpty()) {
            lore.add(Component.empty());
            for (Map.Entry<String, JsonElement> st : stats.entrySet()) {
                if (st.getValue().isJsonPrimitive()) lore.add(Icons.line(Json.title(st.getKey()) + " " + trim(st.getValue().getAsDouble()), Icons.GREY));
            }
        }
        if (set != null) {
            lore.add(Component.empty());
            lore.add(Icons.line("Set: " + Json.str(set, "name", ""), Icons.GOLD));
            lore.addAll(Icons.wrap(Json.str(set, "bonus_text", ""), Icons.GREY, false));
        }
        Material base = switch (type) {
            case "helmet" -> Material.IRON_HELMET;
            case "chestplate" -> Material.IRON_CHESTPLATE;
            case "leggings" -> Material.IRON_LEGGINGS;
            case "boots" -> Material.IRON_BOOTS;
            case "tool" -> Material.COMPASS;
            case "mount" -> Material.CARROT_ON_A_STICK;
            case "food" -> Material.COOKED_COD;
            default -> Material.PAPER;
        };
        e.factory = () -> Icons.custom(base, e.name, cat.color(e.rarity), "eventyr:fishing/" + id, lore);
        cat.add(e);
        craft(cat, e.ref, Json.obj(g, "recipe"));
    }

    /** A fishing recipe: shape + key, or a shapeless ingredient list with an optional yield count. */
    private static void craft(Catalog cat, String result, JsonObject recipe) {
        if (recipe == null) return;
        int count = Json.integer(recipe, "count", 1);
        if (recipe.has("shapeless")) {
            List<List<String>> ingredients = new ArrayList<>();
            for (JsonElement i : Json.arr(recipe, "shapeless")) ingredients.add(Recipe.alternatives(i));
            cat.recipe(Recipe.shapeless(Recipe.Station.CRAFTING, result, count, ingredients));
        } else {
            cat.recipe(Recipe.parseShaped(Recipe.Station.CRAFTING, result, count, recipe));
        }
    }

    // ------------------------------------------------------------------ meals

    private static void meals(Catalog cat) {
        JsonElement root = Json.content("meals");
        if (root == null) return;
        Iterable<JsonElement> list = root.isJsonArray() ? root.getAsJsonArray() : Json.arr(Json.obj(root), "meals");
        for (JsonElement el : list) {
            JsonObject m = Json.obj(el);
            if (m == null || !m.has("id")) continue;
            String id = Json.str(m, "id", "");
            Entry e = new Entry("meal:" + id, Json.str(m, "name", Json.title(id)), Entry.Kind.MEAL);
            e.cat = Entry.Cat.MEALS;
            e.rarity = Json.str(m, "rarity", "uncommon");
            e.rarityRank = Items.rank(e.rarity);
            e.tier = Json.integer(m, "tier", e.rarityRank);
            e.type = "meal";
            e.search = (e.name + " meal food cooking " + e.rarity + " " + Json.str(m, "description", "")).toLowerCase(Locale.ROOT);
            List<Component> lore = new ArrayList<>();
            lore.add(Icons.line("Meal · " + ItemModule.cap(e.rarity), Icons.DARK));
            lore.addAll(Icons.wrap(Json.str(m, "description", ""), Icons.GREY, true));
            JsonElement buffs = m.get("buffs");
            if (buffs != null && buffs.isJsonArray() && !buffs.getAsJsonArray().isEmpty()) {
                lore.add(Component.empty());
                for (JsonElement b : buffs.getAsJsonArray()) lore.add(Icons.line("+ " + buffText(b), Icons.GREEN));
            }
            e.factory = () -> Icons.custom(Material.BOWL, e.name, cat.color(e.rarity), "eventyr:meal_" + id, lore);
            cat.add(e);
            mealRecipe(cat, e.ref, m);
        }
    }

    private static void mealRecipe(Catalog cat, String result, JsonObject m) {
        JsonObject holder = m.has("recipe") && m.get("recipe").isJsonObject() ? Json.obj(m, "recipe") : m;
        Recipe.Station station = Recipe.Station.of(Json.str(holder, "station", Json.str(m, "station", "cooking pot")));
        int count = Json.integer(holder, "count", Json.integer(holder, "yield", 1));
        if (holder.has("pattern") || holder.has("shape")) {
            cat.recipe(Recipe.parseShaped(station, result, count, holder));
            return;
        }
        JsonElement ing = holder.get("ingredients");
        if (ing == null) return;
        List<List<String>> out = new ArrayList<>();
        if (ing.isJsonArray()) {
            for (JsonElement i : ing.getAsJsonArray()) {
                JsonObject io = Json.obj(i);
                List<String> alts;
                int n = 1;
                if (io == null) {
                    alts = Recipe.alternatives(i);
                } else {
                    alts = Recipe.alternatives(io.has("item") ? io.get("item") : io.has("id") ? io.get("id") : io.get("ref"));
                    n = Math.max(1, Json.integer(io, "count", Json.integer(io, "amount", 1)));
                }
                if (alts.isEmpty()) continue;
                for (int k = 0; k < n; k++) out.add(new ArrayList<>(alts));
            }
        } else if (ing.isJsonObject()) {
            for (Map.Entry<String, JsonElement> i : ing.getAsJsonObject().entrySet()) {
                int n = i.getValue().isJsonPrimitive() ? Math.max(1, i.getValue().getAsInt()) : 1;
                for (int k = 0; k < n; k++) out.add(new ArrayList<>(List.of(i.getKey())));
            }
        }
        cat.recipe(Recipe.shapeless(station, result, count, out));
    }

    private static String firstString(JsonObject o, String... keys) {
        for (String k : keys) if (o.has(k) && o.get(k).isJsonPrimitive()) return o.get(k).getAsString();
        return null;
    }

    private static String buffText(JsonElement b) {
        if (b.isJsonPrimitive()) return b.getAsString();
        JsonObject o = Json.obj(b);
        if (o == null) return b.toString();
        String text = firstString(o, "text", "description");
        if (text != null) return text;
        String name = firstString(o, "name", "effect", "type", "id");
        StringBuilder sb = new StringBuilder(name == null ? "Buff" : Json.title(name));
        String amount = firstString(o, "amount", "percent", "value", "level");
        if (amount != null) sb.append(' ').append(amount);
        String seconds = firstString(o, "seconds", "duration");
        if (seconds != null) sb.append(" for ").append(seconds).append('s');
        return sb.toString();
    }

    // ------------------------------------------------------------------ enchantments

    private static void enchants(Catalog cat) {
        Registry<Enchantment> reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        Collection<Enchantment> table = reg.hasTag(EnchantmentTagKeys.IN_ENCHANTING_TABLE)
                ? reg.getTagValues(EnchantmentTagKeys.IN_ENCHANTING_TABLE) : List.of();
        reg.stream().filter(en -> en.getKey().getNamespace().equals("eventyr")).forEach(en -> {
            String id = en.getKey().getKey();
            String name = PlainTextComponentSerializer.plainText().serialize(en.description());
            Entry e = new Entry("enchant:" + id, name.isEmpty() ? Json.title(id) : name, Entry.Kind.ENCHANT);
            e.cat = Entry.Cat.ENCHANTS;
            boolean inTable = table.contains(en);
            e.rarity = inTable ? "epic" : "legendary";
            e.rarityRank = Items.rank(e.rarity);
            e.tier = en.getMaxLevel();
            e.type = "enchantment";
            String applies = en.getSupportedItems() instanceof io.papermc.paper.registry.tag.Tag<?> t
                    ? APPLIES.getOrDefault(t.tagKey().key().value(), Json.title(t.tagKey().key().value())) : "Certain items";
            String effect = ENCHANT_EFFECTS.getOrDefault(id, "");
            e.search = (e.name + " enchantment enchant book " + effect + " " + applies).toLowerCase(Locale.ROOT);
            List<Component> lore = new ArrayList<>();
            lore.add(Icons.line("Custom enchantment · max level " + en.getMaxLevel(), Icons.DARK));
            lore.addAll(Icons.wrap(effect, Icons.GREY, true));
            lore.add(Component.empty());
            lore.add(Icons.line("Applies to: " + applies, Icons.GREY));
            e.factory = () -> {
                ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
                book.editMeta(EnchantmentStorageMeta.class, meta -> meta.addStoredEnchant(en, 1, true));
                book.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
                return book;
            };
            cat.add(e);
            List<String> where = new ArrayList<>();
            if (inTable) where.add("The enchanting table");
            if (en.isTradeable()) where.add("Villager trades");
            if (en.isDiscoverable()) where.add("Loot chests");
            if (where.isEmpty()) where.add("Not obtainable normally");
            where.add("Combine books on an anvil");
            e.found.add(new Source(Material.ENCHANTING_TABLE, "Enchantment sources", Source.PURPLE, where, null));
        });
    }

    static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v)
                : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
