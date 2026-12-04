package dk.ondskabensherre.eventyr.cooking;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.UseRemainder;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The meal catalog loaded from content/meals.json (copied from the jar on first start): recipes, settings, the fish
 * table, and the factories for meal, cooked-fish and Cooking Pot item stacks.
 */
final class Meals {

    // ------------------------------------------------------------------ JSON shape

    static final class SpeciesDef {
        String name;
        String rarity = "common";
        String shape = "fish";
        List<String> tags = List.of();
        boolean food;
        int nutrition;
        double saturation;
        double[] weight = {1, 1};
    }

    static final class Quality {
        Map<String, Double> rarity = Map.of();
        double variant = 0.1;
        double max = 0.6;
        int max_seconds = 900;
    }

    static final class PotRecipe {
        List<String> shape = List.of();
        Map<String, String> key = Map.of();
    }

    static final class Settings {
        int feast_servings = 4;
        int feast_minutes = 12;
        double feast_radius = 3.5;
        int max_units = 6;
        Quality quality = new Quality();
        Map<String, Double> caps = Map.of();
        List<String> cook_bases = List.of();
        PotRecipe pot = new PotRecipe();
    }

    static final class CookedRule {
        double nutrition_mult = 1.35;
        double nutrition_bonus = 4;
        double saturation_mult = 1.5;
        double saturation_bonus = 5;
        int max_nutrition = 12;
        double max_saturation = 14.4;
    }

    private static final class File {
        Settings settings = new Settings();
        CookedRule cooked = new CookedRule();
        Map<String, SpeciesDef> fish = Map.of();
        List<MealDef> meals = List.of();
    }

    // ------------------------------------------------------------------ constants

    static final List<String> RARITIES = List.of("common", "uncommon", "rare", "legendary", "mythical", "exotic");
    private static final Map<String, TextColor> COLORS = Map.of(
            "common", TextColor.color(0xE8E8E8), "uncommon", TextColor.color(0x55D86B), "rare", TextColor.color(0x55A6FF),
            "legendary", TextColor.color(0xFFAA22), "mythical", TextColor.color(0xFF4D6D), "exotic", TextColor.color(0x7DF9FF));
    private static final TextColor GREY = TextColor.color(0xA8A8A8);
    private static final TextColor DARK = TextColor.color(0x707070);
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor GREEN = TextColor.color(0x7CE08A);

    static final String PREFIX = "meal:";
    static final String POT_ID = PREFIX + "cooking_pot";
    static final String COOKED_PREFIX = PREFIX + "cooked_";

    private static final Gson GSON = new Gson();

    // ------------------------------------------------------------------ state

    final Settings settings;
    final CookedRule cooked;
    final Fish fish;
    final Map<String, MealDef> byId = new LinkedHashMap<>();

    private Meals(File f, Fish fish) {
        this.settings = f.settings;
        this.cooked = f.cooked;
        this.fish = fish;
    }

    /** Loads meals.json from the plugin data folder (copying the jar's version first if it is missing). */
    static Meals load(Eventyr plugin) throws IOException {
        Path dir = plugin.contentDir();
        Path file = dir.resolve("meals.json");
        if (!Files.exists(file)) {
            Files.createDirectories(dir);
            try (InputStream in = plugin.getResource("content/meals.json")) {
                if (in == null) throw new IOException("content/meals.json missing from the jar");
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        File f;
        try (Reader r = Files.newBufferedReader(file)) {
            f = GSON.fromJson(r, File.class);
        }
        if (f == null) throw new IOException("meals.json is empty");
        Fish fish = Fish.load(f.fish, dir);
        Meals m = new Meals(f, fish);
        for (MealDef d : f.meals) {
            if (d.id == null || d.name == null) continue;
            List<Ingredients.Req> reqs = new ArrayList<>();
            int units = 0;
            boolean ok = true;
            for (MealDef.Ing ing : d.ingredients) {
                Ingredients.Req req = Ingredients.parse(ing.item, Math.max(1, ing.count), fish);
                if (req == null) {
                    plugin.getLogger().warning("Meal " + d.id + " skipped: unknown ingredient " + ing.item);
                    ok = false;
                    break;
                }
                reqs.add(req);
                units += req.count();
            }
            if (!ok || reqs.isEmpty() || units > f.settings.max_units) {
                if (ok) plugin.getLogger().warning("Meal " + d.id + " skipped: " + units + " ingredient units (max " + f.settings.max_units + ")");
                continue;
            }
            d.reqs = List.copyOf(reqs);
            d.specificity = reqs.stream().mapToInt(Ingredients.Req::specificity).sum() * 10 + units;
            m.byId.put(d.id, d);
        }
        return m;
    }

    static int rarityIndex(String rarity) {
        return Math.max(0, RARITIES.indexOf(rarity));
    }

    static TextColor color(String rarity) {
        return COLORS.getOrDefault(rarity, NamedTextColor.WHITE);
    }

    /** Buff duration in seconds after the quality bonus, never above the quality cap. */
    int duration(MealDef d, double quality) {
        return (int) Math.min(settings.quality.max_seconds, Math.round(d.seconds * (1 + quality)));
    }

    // ------------------------------------------------------------------ matching

    /** A full match of the pot contents. */
    record Match(MealDef def, int[] used, double quality) {}

    /** The recipe the given ingredient slots make, or null. The most specific of several matching recipes wins. */
    Match match(ItemStack[] slots) {
        MealDef best = null;
        int[] bestUsed = null;
        for (MealDef d : byId.values()) {
            int[] used = Ingredients.assign(d.reqs, slots);
            if (used == null) continue;
            if (best == null || d.specificity > best.specificity
                    || d.specificity == best.specificity && d.rarityIndex() > best.rarityIndex()) {
                best = d;
                bestUsed = used;
            }
        }
        return best == null ? null : new Match(best, bestUsed, quality(best, slots, bestUsed));
    }

    /** How many recipes the current contents could still grow into (used for the pot's "promising" hint). */
    int promising(ItemStack[] slots) {
        int n = 0;
        for (MealDef d : byId.values()) if (Ingredients.compatible(d.reqs, slots)) n++;
        return n;
    }

    /**
     * Quality of a dish: rarer fish from generic selectors and mutated fish lengthen the buff. Species-specific
     * recipes already price their fish in, so only mutations count there.
     */
    private double quality(MealDef d, ItemStack[] slots, int[] used) {
        double q = 0;
        for (int s = 0; s < slots.length; s++) {
            if (used[s] == 0) continue;
            Fish.Species sp = fish.of(slots[s]);
            if (sp == null) continue;
            boolean generic = false;
            for (Ingredients.Req r : d.reqs) if (r.generic() && r.test().test(slots[s])) generic = true;
            if (generic) q += settings.quality.rarity.getOrDefault(sp.rarity(), 0.0) * used[s];
            if (Fish.variantOf(slots[s]) != null) q += settings.quality.variant * used[s];
        }
        return Math.min(settings.quality.max, q);
    }

    // ------------------------------------------------------------------ item ids

    /** Meal id of a stack ("fisherman_stew"), or null if it is not a prepared meal. */
    static String mealId(ItemStack s) {
        String id = ItemModule.idOf(s);
        if (id == null || !id.startsWith(PREFIX) || id.equals(POT_ID) || id.startsWith(COOKED_PREFIX)) return null;
        return id.substring(PREFIX.length());
    }

    static boolean isPot(ItemStack s) {
        return POT_ID.equals(ItemModule.idOf(s));
    }

    static boolean isCooked(ItemStack s) {
        String id = ItemModule.idOf(s);
        return id != null && id.startsWith(COOKED_PREFIX);
    }

    static double qualityOf(ItemStack s) {
        return s.getPersistentDataContainer().getOrDefault(Buffs.QUALITY, PersistentDataType.DOUBLE, 0.0);
    }

    // ------------------------------------------------------------------ factories

    ItemStack build(MealDef d, double quality, int amount) {
        Material base = d.drink ? Material.HONEY_BOTTLE : d.bowl ? Material.MUSHROOM_STEW : Material.COOKED_BEEF;
        ItemStack s = ItemStack.of(base, Math.max(1, amount));
        TextColor color = color(d.rarity);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(d.name, color));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "meal_" + d.id));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, d.feast ? 4 : 16);
        s.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(d.nutrition).saturation(d.saturation)
                .canAlwaysEat(true).build());
        s.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds(d.feast ? 2.4f : d.bowl ? 2.0f : 1.6f)
                .animation(d.drink ? ItemUseAnimation.DRINK : ItemUseAnimation.EAT)
                .sound(Key.key("minecraft", d.drink ? "entity.generic.drink" : "entity.generic.eat"))
                .hasConsumeParticles(true).build());
        if (d.bowl) s.setData(DataComponentTypes.USE_REMAINDER, UseRemainder.useRemainder(ItemStack.of(Material.BOWL)));
        else s.unsetData(DataComponentTypes.USE_REMAINDER);
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, rarityIndex(d.rarity) >= 3);
        s.setData(DataComponentTypes.LORE, ItemLore.lore(mealLore(d, quality)));
        s.editPersistentDataContainer(pdc -> {
            pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, PREFIX + d.id);
            if (quality > 0) pdc.set(Buffs.QUALITY, PersistentDataType.DOUBLE, quality);
        });
        return s;
    }

    private List<Component> mealLore(MealDef d, double quality) {
        List<Component> out = new ArrayList<>();
        out.add(ItemModule.plain((d.feast ? "Feast" : d.drink ? "Drink" : "Meal") + " · " + ItemModule.cap(d.rarity), DARK));
        out.add(Component.empty());
        ItemModule.wrap(d.description, 38).forEach(l -> out.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        out.add(Component.empty());
        out.add(ItemModule.plain("Restores " + d.nutrition + " hunger", GREY));
        int secs = duration(d, quality);
        out.add(ItemModule.plain("Meal buff · " + Buffs.clock(secs), GOLD));
        for (MealDef.Buff b : d.buffs) {
            double cap = settings.caps.getOrDefault(b.type, Double.MAX_VALUE);
            out.add(ItemModule.plain("  " + Buffs.describe(b.type, Math.min(b.amount, cap)), GREEN));
        }
        if (quality > 0) {
            out.add(ItemModule.plain("Superb: +" + Math.round(quality * 100) + "% buff duration", TextColor.color(0xFFE36B)));
        }
        out.add(Component.empty());
        out.add(ItemModule.plain("Only one meal buff at a time; a new meal replaces it.", DARK));
        if (d.feast) {
            out.add(ItemModule.plain("Right-click a block to set the table for " + settings.feast_servings + ".", DARK));
        }
        return out;
    }

    /** "Cooked <species>" from a raw catch: the hunger it restores grows with the catch weight inside the species range. */
    ItemStack buildCooked(Fish.Species sp, double kg, String variant) {
        double f = Fish.sizeFactor(kg, sp);
        int nutrition = (int) Math.min(cooked.max_nutrition, Math.round(sp.nutrition() * cooked.nutrition_mult + cooked.nutrition_bonus * f));
        float saturation = (float) Math.min(cooked.max_saturation, sp.saturation() * cooked.saturation_mult + cooked.saturation_bonus * f);
        ItemStack s = ItemStack.of(Material.COOKED_COD);
        String prefix = variant == null ? "" : ItemModule.cap(variant.replace('_', ' ')) + " ";
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(prefix + "Cooked " + sp.name(), color(sp.rarity().equals("trash") ? "common" : sp.rarity())));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "meal_cooked_" + sp.shape()));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 16);
        s.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(nutrition).saturation(saturation).build());
        s.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable().consumeSeconds(1.6f).animation(ItemUseAnimation.EAT)
                .sound(Key.key("minecraft", "entity.generic.eat")).hasConsumeParticles(true).build());
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain("Cooked fish · " + ItemModule.cap(sp.rarity()), DARK));
        lore.add(ItemModule.plain(String.format(Locale.ROOT, "%.1f kg", kg) + (variant == null ? "" : " · " + ItemModule.cap(variant.replace('_', ' '))), GREY));
        lore.add(Component.empty());
        lore.add(ItemModule.plain("Restores " + nutrition + " hunger", GREY));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> {
            pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, COOKED_PREFIX + sp.id());
            pdc.set(Keys.key("fish_weight"), PersistentDataType.DOUBLE, kg);
            if (variant != null) pdc.set(Keys.key("fish_variant"), PersistentDataType.STRING, variant);
        });
        return s;
    }

    ItemStack buildPot() {
        ItemStack s = ItemStack.of(Material.CAMPFIRE);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text("Cooking Pot", GOLD));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "meal_cooking_pot"));
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain("Station · Cooking", DARK));
        lore.add(Component.empty());
        for (String l : ItemModule.wrap("Set it down, light the fire and right-click it. Fish, mob drops and garden produce "
                + "become meals with a buff. Unknown recipes stay ??? until you cook them once.", 38)) {
            lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, POT_ID));
        return s;
    }
}
