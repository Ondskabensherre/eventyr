package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * Crafting recipes for rods, bait and fishing gear (keys eventyr:fishing_*). Eventyr/fishing ingredients use a
 * material choice; the exact ids are checked when the grid is prepared ({@link #result}). Cooking caught fish is the
 * cooking module's job.
 */
final class FishRecipes {

    /** A registered crafting recipe: shaped grid (trimmed) or a shapeless ingredient list. */
    record Craft(String result, int count, List<String> shape, Map<Character, String> key, List<String> shapeless) {}

    final Map<NamespacedKey, Craft> crafts = new LinkedHashMap<>();

    void register(FishingData d) {
        unregister();
        for (FishingData.Rod r : d.rods) if (r.recipe != null) add(d, "rod_" + r.id, r.recipe);
        for (FishingData.Bait b : d.baits) if (b.recipe != null) add(d, "bait_" + b.id, b.recipe);
        for (FishingData.Gear g : d.gear) if (g.recipe != null) add(d, g.id, g.recipe);
        Bukkit.updateRecipes();
        for (Player p : Bukkit.getOnlinePlayers()) p.undiscoverRecipes(crafts.keySet());
    }

    void unregister() {
        for (NamespacedKey k : crafts.keySet()) Bukkit.removeRecipe(k, false);
        crafts.clear();
    }

    private void add(FishingData d, String id, FishingData.Recipe r) {
        NamespacedKey key = Keys.key("fishing_" + id);
        ItemStack result = FishItems.resolve(d, FishItems.PREFIX + id, r.count);
        if (result == null) return;
        try {
            if (r.shape != null && r.key != null) {
                ShapedRecipe sr = new ShapedRecipe(key, result);
                sr.shape(r.shape.toArray(new String[0]));
                Map<Character, String> keyMap = new LinkedHashMap<>();
                for (var e : r.key.entrySet()) {
                    char c = e.getKey().charAt(0);
                    keyMap.put(c, e.getValue());
                    sr.setIngredient(c, choice(d, e.getValue()));
                }
                Bukkit.addRecipe(sr, false);
                crafts.put(key, new Craft(id, r.count, r.shape, keyMap, null));
            } else if (r.shapeless != null) {
                ShapelessRecipe sl = new ShapelessRecipe(key, result);
                for (String ing : r.shapeless) sl.addIngredient(choice(d, ing));
                Bukkit.addRecipe(sl, false);
                crafts.put(key, new Craft(id, r.count, null, null, r.shapeless));
            }
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Fishing recipe " + id + " is invalid: " + e.getMessage());
        }
    }

    /**
     * The ingredient the client sees: the exact Eventyr material (so the recipe book shows the real item and the grid
     * never previews a result for a plain vanilla look-alike), the plain material for vanilla ingredients. Rods and gear
     * used as ingredients stay a material choice (their wear differs); {@link #result} checks their ids anyway.
     */
    private static RecipeChoice choice(FishingData d, String ref) {
        if (ref.startsWith("eventyr:") && dk.ondskabensherre.eventyr.item.ItemModule.get() != null) {
            ItemStack exact = dk.ondskabensherre.eventyr.item.ItemModule.get().template(ref.substring(8), 1);
            if (exact != null) return RecipeChoice.exactChoice(exact);
            throw new IllegalArgumentException("unknown Eventyr ingredient " + ref);
        }
        if (ref.startsWith(FishItems.PREFIX)) {
            ItemStack exact = FishItems.resolve(d, ref, 1);
            if (exact == null) throw new IllegalArgumentException("unknown fishing ingredient " + ref);
            return RecipeChoice.exactChoice(exact);
        }
        return new RecipeChoice.MaterialChoice(FishItems.baseOf(d, ref));
    }

    Craft craft(Recipe r) {
        return r instanceof Keyed k ? crafts.get(k.getKey()) : null;
    }

    Craft find(ItemStack[] matrix) {
        for (Craft c : crafts.values()) if (c.shapeless != null ? shapeless(c.shapeless, matrix)
                : shaped(c, matrix, matrix.length == 4 ? 2 : 3)) return c;
        return null;
    }

    /** The result for a crafting grid that the server matched to one of our recipes, or null if an id is wrong. */
    ItemStack result(FishingData d, Craft c, ItemStack[] matrix) {
        int size = matrix.length == 4 ? 2 : 3;
        boolean ok = c.shapeless != null ? shapeless(c.shapeless, matrix) : shaped(c, matrix, size);
        return ok ? dk.ondskabensherre.eventyr.reforge.ReforgeModule.withUpgrades(FishItems.resolve(d, FishItems.PREFIX + c.result, c.count), matrix) : null;
    }

    private static boolean shapeless(List<String> refs, ItemStack[] matrix) {
        List<String> left = new ArrayList<>(refs);
        for (ItemStack s : matrix) {
            if (s == null || s.isEmpty()) continue;
            boolean found = false;
            for (int i = 0; i < left.size(); i++) {
                if (FishItems.matches(left.get(i), s)) { left.remove(i); found = true; break; }
            }
            if (!found) return false;
        }
        return left.isEmpty();
    }

    private static boolean shaped(Craft c, ItemStack[] matrix, int size) {
        int h = c.shape.size(), w = 0;
        for (String row : c.shape) w = Math.max(w, row.length());
        for (int r0 = 0; r0 + h <= size; r0++)
            for (int c0 = 0; c0 + w <= size; c0++)
                for (boolean mirror : new boolean[]{false, true})
                    if (fits(c, w, h, matrix, size, r0, c0, mirror)) return true;
        return false;
    }

    private static boolean fits(Craft c, int w, int h, ItemStack[] m, int size, int r0, int c0, boolean mirror) {
        for (int r = 0; r < size; r++) {
            for (int col = 0; col < size; col++) {
                ItemStack s = m[r * size + col];
                int rr = r - r0, cc = col - c0;
                String ref = null;
                if (rr >= 0 && rr < h && cc >= 0 && cc < w) {
                    String row = c.shape.get(rr);
                    int idx = mirror ? w - 1 - cc : cc;
                    char ch = idx < row.length() ? row.charAt(idx) : ' ';
                    ref = ch == ' ' ? null : c.key.get(ch);
                }
                boolean empty = s == null || s.isEmpty();
                if (ref == null ? !empty : !FishItems.matches(ref, s)) return false;
            }
        }
        return true;
    }
}
