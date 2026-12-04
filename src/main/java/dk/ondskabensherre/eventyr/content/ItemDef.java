package dk.ondskabensherre.eventyr.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** One entry of content/items.json. Field names match the JSON. */
public final class ItemDef {

    public static final Set<String> MELEE = Set.of("sword", "greatsword", "dagger", "axe", "spear", "scythe", "hammer", "mace", "gauntlet", "whip");
    public static final Set<String> RANGED = Set.of("bow", "crossbow", "staff", "wand", "tome", "throwing");
    public static final Set<String> TOOLS = Set.of("pickaxe", "drill", "shovel", "hoe", "woodaxe");
    public static final Set<String> ARMOR = Set.of("helmet", "chestplate", "leggings", "boots");

    public String id;
    public String name;
    public String type;
    public int tier;
    public String rarity;
    public String element;
    public Map<String, Double> stats = Map.of();
    public List<AbilityRef> abilities = List.of();
    public JsonObject source;
    public String lore;
    /** Armor set id; filled from sets.json when content loads. */
    public String set;
    public String credit;
    /** Dedicated world finds are excluded from broad rarity-based gear pools. */
    public boolean rng_only;

    public double stat(String key, double fallback) {
        Double v = stats == null ? null : stats.get(key);
        return v == null ? fallback : v;
    }

    public boolean isMelee() { return MELEE.contains(type); }
    public boolean isRanged() { return RANGED.contains(type); }
    public boolean isWeapon() { return isMelee() || isRanged(); }
    public boolean isTool() { return TOOLS.contains(type); }
    public boolean isArmor() { return ARMOR.contains(type); }
    public boolean isMythic() { return "mythic".equals(rarity); }
    /** Ascend Forge weapons: hand-built for one player, never rolled, sold or crated (owner 2026-11-06). */
    public boolean isAscended() { return "ascended".equals(rarity); }

    /** "craft", "loot", "drop", "boss" or "quest". */
    public String sourceKind() {
        return source == null || source.isEmpty() ? "" : source.keySet().iterator().next();
    }

    public JsonElement sourceValue() {
        return source == null ? null : source.get(sourceKind());
    }
}
