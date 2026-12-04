package dk.ondskabensherre.eventyr.cooking;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmokingRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Plain cooking of caught fish in furnaces, smokers and campfires. Fish carry Eventyr ids, so the vanilla result would
 * be blocked by the recipe module; here the result of a cook event is replaced by "Cooked &lt;species&gt;" with hunger
 * scaled by the catch weight. Fish that are not food stay raw. Recipes are registered for the base items listed in
 * meals.json (cook_bases), so it works whatever base item the fishing module gives its fish.
 */
final class FireCooking {

    private final CookingModule module;
    private final List<NamespacedKey> keys = new ArrayList<>();

    FireCooking(CookingModule module) {
        this.module = module;
    }

    void register() {
        for (String name : module.meals().settings.cook_bases) {
            Material base = Material.matchMaterial(name.toLowerCase(Locale.ROOT));
            if (base == null || !base.isItem()) continue;
            ItemStack placeholder = ItemStack.of(Material.COOKED_COD);
            add(new FurnaceRecipe(key("furnace", name), placeholder, base, 0.35f, 200));
            add(new SmokingRecipe(key("smoker", name), placeholder, base, 0.35f, 100));
            add(new CampfireRecipe(key("campfire", name), placeholder, base, 0.35f, 600));
        }
    }

    private static NamespacedKey key(String station, String base) {
        return Keys.key("cook_fish_" + station + "_" + base.toLowerCase(Locale.ROOT));
    }

    private void add(org.bukkit.inventory.CookingRecipe<?> recipe) {
        if (Bukkit.addRecipe(recipe, false)) keys.add(recipe.getKey());
    }

    void unregister() {
        for (NamespacedKey k : keys) Bukkit.removeRecipe(k, false);
        keys.clear();
    }

    /**
     * Runs after the recipe module has cancelled cooking of Eventyr items (it handles HIGH): a catch from the fishing
     * module is allowed through with its cooked result instead.
     */
    void onCook(BlockCookEvent e) {
        Fish.Species sp = module.meals().fish.of(e.getSource());
        if (sp == null) return;
        if (!sp.food()) {
            e.setCancelled(true);
            return;
        }
        double kg = Fish.weightKg(e.getSource(), sp);
        e.setCancelled(false);
        e.setResult(module.meals().buildCooked(sp, kg, Fish.variantOf(e.getSource())));
    }
}
