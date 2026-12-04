package dk.ondskabensherre.eventyr.recipe;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.StonecuttingRecipe;

import java.util.ArrayList;
import java.util.List;

/** Recipe-book eligibility; crafting still checks the complete grid in RecipeModule. */
final class VanillaRecipeBook {
    private VanillaRecipeBook() {}

    static boolean mayDiscover(Recipe recipe, ItemStack[] contents) {
        if (!isVanilla(recipe)) return true;
        List<RecipeChoice> choices = ingredients(recipe);
        // Special/dynamic recipes expose no ingredients through Bukkit; leave their vanilla unlock rules alone.
        return choices.isEmpty() || hasPlainIngredient(choices, contents);
    }

    static boolean shouldForget(Recipe recipe, List<ItemStack> materialBases, ItemStack[] contents) {
        return isAffected(recipe, materialBases) && !mayDiscover(recipe, contents);
    }

    static boolean isAffected(Recipe recipe, List<ItemStack> materialBases) {
        if (!isVanilla(recipe)) return false;
        List<RecipeChoice> choices = ingredients(recipe);
        for (RecipeChoice choice : choices) {
            for (ItemStack base : materialBases) {
                if (choice.test(base)) return true;
            }
        }
        return false;
    }

    private static boolean isVanilla(Recipe recipe) {
        return recipe instanceof Keyed k && NamespacedKey.MINECRAFT.equals(k.getKey().getNamespace());
    }

    private static boolean hasPlainIngredient(List<RecipeChoice> choices, ItemStack[] contents) {
        // getContents includes the offhand and worn slots, as well as storage/hotbar. Containers are not unpacked.
        for (ItemStack stack : contents) {
            if (stack == null || stack.isEmpty() || RecipeModule.isEventyr(stack)) continue;
            for (RecipeChoice choice : choices) if (choice.test(stack)) return true;
        }
        return false;
    }

    private static List<RecipeChoice> ingredients(Recipe recipe) {
        List<RecipeChoice> choices = new ArrayList<>();
        if (recipe instanceof ShapedRecipe shaped) choices.addAll(shaped.getChoiceMap().values());
        else if (recipe instanceof ShapelessRecipe shapeless) choices.addAll(shapeless.getChoiceList());
        else if (recipe instanceof CookingRecipe<?> cooking) choices.add(cooking.getInputChoice());
        else if (recipe instanceof StonecuttingRecipe cutting) choices.add(cutting.getInputChoice());
        else if (recipe instanceof SmithingRecipe smithing) {
            choices.add(smithing.getBase());
            choices.add(smithing.getAddition());
            if (smithing instanceof SmithingTransformRecipe transform) choices.add(transform.getTemplate());
            else if (smithing instanceof SmithingTrimRecipe trim) choices.add(trim.getTemplate());
        }
        choices.removeIf(choice -> choice == null || choice == RecipeChoice.empty());
        return choices;
    }
}
