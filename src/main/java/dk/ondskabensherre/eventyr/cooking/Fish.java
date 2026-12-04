package dk.ondskabensherre.eventyr.cooking;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the cooking module knows about fishing fish. The table comes from the snapshot in meals.json and is overlaid with
 * content/fishing.json when that file exists, so new species are cookable without touching this module.
 * A fish stack is recognised by its item id: fishing:fish_&lt;species&gt; (fishing:&lt;species&gt; is accepted too).
 */
final class Fish {

    static final List<String> RARITIES = List.of("trash", "common", "uncommon", "rare", "legendary", "mythical", "exotic");

    /** One species. {@code food} species can be cooked on a fire; every non-trash species can go into the pot. */
    record Species(String id, String name, String rarity, Set<String> tags, boolean food, int nutrition,
                   double saturation, double minKg, double maxKg, String shape) {

        int rarityIndex() {
            return RARITIES.indexOf(rarity);
        }
    }

    /** PDC keys the fishing module may write on a caught fish (weight in kg, variant id). */
    private static final List<NamespacedKey> WEIGHT_KEYS = List.of(Keys.key("fish_weight"), Keys.key("weight"));
    private static final List<NamespacedKey> VARIANT_KEYS = List.of(Keys.key("fish_variant"), Keys.key("variant"));

    private final Map<String, Species> species = new LinkedHashMap<>();

    /** Builds the table from meals.json's snapshot, then overlays fishing.json from {@code contentDir}. */
    static Fish load(Map<String, Meals.SpeciesDef> snapshot, Path contentDir) {
        Fish f = new Fish();
        if (snapshot != null) {
            snapshot.forEach((id, d) -> f.species.put(id, new Species(id, d.name, d.rarity, new HashSet<>(d.tags),
                    d.food, d.nutrition, d.saturation, d.weight[0], d.weight[1], d.shape)));
        }
        Path file = contentDir.resolve("fishing.json");
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                JsonElement root = JsonParser.parseReader(r);
                JsonArray arr = root.isJsonObject() && root.getAsJsonObject().has("species")
                        ? root.getAsJsonObject().getAsJsonArray("species") : null;
                if (arr != null) for (JsonElement e : arr) f.overlay(e.getAsJsonObject());
            } catch (IOException | RuntimeException ignored) {
                // a broken fishing.json leaves the snapshot in place
            }
        }
        return f;
    }

    private void overlay(JsonObject o) {
        String id = o.get("id").getAsString();
        Species old = species.get(id);
        Set<String> tags = new HashSet<>();
        if (old != null) tags.addAll(old.tags);
        if (o.has("tags")) o.getAsJsonArray("tags").forEach(t -> tags.add(t.getAsString()));
        JsonObject food = o.has("food") && o.get("food").isJsonObject() ? o.getAsJsonObject("food") : null;
        JsonArray w = o.has("weight") ? o.getAsJsonArray("weight") : null;
        double min = w != null ? w.get(0).getAsDouble() : old != null ? old.minKg : 1;
        double max = w != null ? w.get(1).getAsDouble() : old != null ? old.maxKg : min;
        if (max <= 0.5) tags.add("tiny");
        species.put(id, new Species(id, o.get("name").getAsString(), o.get("rarity").getAsString(), tags,
                food != null, food != null ? food.get("nutrition").getAsInt() : 0,
                food != null ? food.get("saturation").getAsDouble() : 0, min, max, old != null ? old.shape : "fish"));
    }

    Species get(String id) {
        return species.get(id);
    }

    int size() {
        return species.size();
    }

    /** The species of a fish stack, or null for anything else (including trash fished up, which is not a species). */
    Species of(ItemStack stack) {
        String id = ItemModule.idOf(stack);
        if (id == null || !id.startsWith("fishing:")) return null;
        String key = id.substring(8);
        Species s = species.get(key);
        if (s == null && key.startsWith("fish_")) s = species.get(key.substring(5));
        return s;
    }

    /** Weight of a caught fish in kg; the middle of the species range when the stack does not say. */
    static double weightKg(ItemStack stack, Species sp) {
        PersistentDataContainerView pdc = stack.getPersistentDataContainer();
        for (NamespacedKey k : WEIGHT_KEYS) {
            Double d = pdc.get(k, PersistentDataType.DOUBLE);
            if (d != null) return d;
            Float f = pdc.get(k, PersistentDataType.FLOAT);
            if (f != null) return f;
        }
        return (sp.minKg + sp.maxKg) / 2;
    }

    /** Position of a weight inside the species range, 0..1. */
    static double sizeFactor(double kg, Species sp) {
        double span = sp.maxKg - sp.minKg;
        return span <= 0 ? 0.5 : Math.max(0, Math.min(1, (kg - sp.minKg) / span));
    }

    /** Variant id of a caught fish (shiny, giant, ...), or null for a normal one. */
    static String variantOf(ItemStack stack) {
        PersistentDataContainerView pdc = stack.getPersistentDataContainer();
        for (NamespacedKey k : VARIANT_KEYS) {
            String v = pdc.get(k, PersistentDataType.STRING);
            if (v != null && !v.isEmpty() && !v.equals("normal") && !v.equals("none")) return v;
        }
        return null;
    }
}
