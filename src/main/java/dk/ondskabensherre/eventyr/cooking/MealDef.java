package dk.ondskabensherre.eventyr.cooking;

import java.util.List;

/** One meal of content/meals.json (field names are the JSON keys). */
final class MealDef {

    static final class Ing {
        String item;
        int count = 1;
    }

    static final class Buff {
        String type;
        double amount;
    }

    String id;
    String name;
    String rarity = "common";
    String description = "";
    String hint = "";
    List<Ing> ingredients = List.of();
    int nutrition = 6;
    float saturation = 6f;
    /** Base buff duration in seconds. */
    int seconds = 300;
    /** Ticks the pot needs to cook it. */
    int cook_ticks = 80;
    /** Items one cooking run produces (feasts: a single feast item). */
    int servings = 1;
    List<Buff> buffs = List.of();
    /** Can be set out as a shared table (right-click a block). */
    boolean feast;
    /** Gives back a bowl when eaten. */
    boolean bowl;
    boolean drink;

    /** Parsed ingredient requirements; rebuilt whenever meals.json is loaded. */
    transient List<Ingredients.Req> reqs = List.of();
    /** Sum of the requirement specificities: the pot prefers the more specific of two matching recipes. */
    transient int specificity;

    int rarityIndex() {
        return Meals.rarityIndex(rarity);
    }
}
