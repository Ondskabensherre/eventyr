package dk.ondskabensherre.eventyr.vanilla;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which vanilla items count as removed gear, and the same-tier Eventyr item that replaces each one
 * (wood/stone 0, leather 0, copper 1, iron/chainmail/gold 2, diamond 4, netherite 6).
 */
final class Gear {

    private static final List<String> RARITY_ORDER = List.of("common", "uncommon", "rare", "epic", "legendary");

    /** Vanilla material → Eventyr item type, for every removed vanilla item. */
    private static final Map<Material, String> TYPES = new EnumMap<>(Material.class);
    private static final Map<Material, Integer> TIERS = new EnumMap<>(Material.class);

    static {
        for (Material m : Material.values()) {
            if (m.isLegacy() || !m.isItem()) continue;
            String n = m.name();
            String type = switch (n) {
                case "BOW" -> "bow";
                case "CROSSBOW" -> "crossbow";
                case "MACE" -> "mace";
                case "TRIDENT" -> "spear";
                case "TURTLE_HELMET" -> "helmet";
                default -> suffixType(n);
            };
            if (type == null) continue;
            TYPES.put(m, type);
            TIERS.put(m, tierOf(n));
        }
    }

    private static String suffixType(String n) {
        if (n.endsWith("_HORSE_ARMOR") || n.endsWith("_NAUTILUS_ARMOR")) return null;
        if (n.endsWith("_SWORD")) return "sword";
        if (n.endsWith("_PICKAXE")) return "pickaxe";
        if (n.endsWith("_AXE")) return "woodaxe";
        if (n.endsWith("_SHOVEL")) return "shovel";
        if (n.endsWith("_HOE")) return "hoe";
        if (n.endsWith("_SPEAR")) return "spear";
        if (n.endsWith("_HELMET")) return "helmet";
        if (n.endsWith("_CHESTPLATE")) return "chestplate";
        if (n.endsWith("_LEGGINGS")) return "leggings";
        if (n.endsWith("_BOOTS")) return "boots";
        return null;
    }

    private static int tierOf(String n) {
        if (n.startsWith("WOODEN_") || n.startsWith("STONE_") || n.startsWith("LEATHER_") || n.equals("BOW")) return 0;
        if (n.startsWith("COPPER_") || n.equals("CROSSBOW") || n.equals("TURTLE_HELMET")) return 1;
        if (n.startsWith("IRON_") || n.startsWith("CHAINMAIL_") || n.startsWith("GOLDEN_")) return 2;
        if (n.startsWith("DIAMOND_") || n.equals("TRIDENT") || n.equals("MACE")) return 4;
        if (n.startsWith("NETHERITE_")) return 6;
        return 2;
    }

    /** type → tier → best replacement id; rebuilt from content. */
    private static volatile Map<String, TreeMap<Integer, String>> best = Map.of();

    private Gear() {}

    static boolean isGearType(Material m) {
        return TYPES.containsKey(m);
    }

    /** A removed vanilla item (never an Eventyr item built on the same base). */
    static boolean isVanillaGear(ItemStack s) {
        return s != null && !s.isEmpty() && TYPES.containsKey(s.getType()) && !RecipeModule.isEventyr(s);
    }

    static int tier(Material m) {
        return TIERS.getOrDefault(m, 0);
    }

    static String type(Material m) {
        return TYPES.get(m);
    }

    /** Picks, per type and tier, the most basic Eventyr item: crafted first, then lowest rarity, then file order. */
    static void index() {
        Map<String, TreeMap<Integer, String>> out = new HashMap<>();
        Map<String, Integer> score = new HashMap<>();
        for (ItemDef d : Eventyr.get().content().items.values()) {
            if (d.type == null || d.isMythic() || d.isAscended() || "secret".equals(d.rarity)) continue;
            int r = RARITY_ORDER.indexOf(d.rarity);
            int s = ("craft".equals(d.sourceKind()) ? 0 : 100) + (r < 0 ? 50 : r);
            String slot = d.type + "#" + d.tier;
            Integer old = score.get(slot);
            if (old != null && old <= s) continue;
            score.put(slot, s);
            out.computeIfAbsent(d.type, k -> new TreeMap<>()).put(d.tier, d.id);
        }
        best = out;
    }

    /** The Eventyr item id that replaces a vanilla gear material, or null if content has nothing of that type. */
    static String equivalentId(Material m) {
        String type = TYPES.get(m);
        if (type == null) return null;
        TreeMap<Integer, String> tiers = best.get(type);
        if (tiers == null && type.equals("woodaxe")) tiers = best.get("axe");
        if (tiers == null && type.equals("mace")) tiers = best.get("hammer");
        if (tiers == null || tiers.isEmpty()) return null;
        int tier = tier(m);
        Map.Entry<Integer, String> e = tiers.floorEntry(tier);
        if (e == null) e = tiers.ceilingEntry(tier);
        return e == null ? null : e.getValue();
    }

    /** A fresh Eventyr replacement for a vanilla gear stack (same amount), or null when there is none. */
    static ItemStack equivalent(ItemStack vanilla) {
        String id = equivalentId(vanilla.getType());
        ItemModule items = ItemModule.get();
        if (id == null || items == null) return null;
        return items.create(id, vanilla.getAmount());
    }
}
