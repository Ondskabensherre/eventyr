package dk.ondskabensherre.eventyr.cooking;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Recipe ingredient references and the multiset matching the Cooking Pot does.
 * <pre>
 *   minecraft:potato | eventyr:bog_heart | tag:raw_meat | tag:mushroom
 *   fish:any | fish:rarity:rare | fish:rarity:rare+ | fish:tag:deep | fish:glowtail_eel
 * </pre>
 * A pot matches a recipe when its items can be split into exactly the recipe's units and every filled slot
 * contributes at least one of them (extra quantity stays in the slot). Eventyr items never stand in for vanilla ones.
 */
final class Ingredients {
    private Ingredients() {}

    static final Set<Material> RAW_MEAT = Set.of(Material.BEEF, Material.PORKCHOP, Material.MUTTON, Material.CHICKEN,
            Material.RABBIT);
    static final Set<Material> MUSHROOM = Set.of(Material.BROWN_MUSHROOM, Material.RED_MUSHROOM);

    /**
     * One ingredient line of a recipe.
     * @param generic true for category fish selectors: those are what the fish rarity quality bonus applies to
     */
    record Req(String ref, int count, Predicate<ItemStack> test, int specificity, boolean generic) {}

    /** Parses a reference; null if it names something that does not exist. */
    static Req parse(String ref, int count, Fish fish) {
        String r = ref.toLowerCase(Locale.ROOT);
        if (r.startsWith("fish:")) return parseFish(ref, r.substring(5), count, fish);
        if (r.startsWith("tag:")) {
            Set<Material> set = switch (r.substring(4)) {
                case "raw_meat" -> RAW_MEAT;
                case "mushroom" -> MUSHROOM;
                default -> null;
            };
            if (set == null) return null;
            return new Req(ref, count, s -> !RecipeModule.isEventyr(s) && set.contains(s.getType()), 1, false);
        }
        if (r.startsWith("eventyr:")) {
            String id = r.substring(8);
            return new Req(ref, count, s -> id.equals(ItemModule.idOf(s)), 2, false);
        }
        Material m = Material.matchMaterial(r);
        if (m == null || !m.isItem()) return null;
        return new Req(ref, count, s -> s.getType() == m && !RecipeModule.isEventyr(s), 2, false);
    }

    private static Req parseFish(String ref, String sel, int count, Fish fish) {
        if (sel.equals("any")) return fishReq(ref, count, fish, sp -> sp.rarityIndex() > 0, 1, true);
        if (sel.startsWith("rarity:")) {
            String name = sel.substring(7);
            boolean up = name.endsWith("+");
            int idx = Fish.RARITIES.indexOf(up ? name.substring(0, name.length() - 1) : name);
            if (idx < 1) return null;
            return fishReq(ref, count, fish, sp -> up ? sp.rarityIndex() >= idx : sp.rarityIndex() == idx, 3, true);
        }
        if (sel.startsWith("tag:")) {
            String tag = sel.substring(4);
            return fishReq(ref, count, fish, sp -> sp.rarityIndex() > 0 && sp.tags().contains(tag), 3, true);
        }
        if (fish.get(sel) == null) return null;
        return fishReq(ref, count, fish, sp -> sp.id().equals(sel), 4, false);
    }

    private static Req fishReq(String ref, int count, Fish fish, Predicate<Fish.Species> test, int spec, boolean generic) {
        return new Req(ref, count, s -> {
            Fish.Species sp = fish.of(s);
            return sp != null && test.test(sp);
        }, spec, generic);
    }

    // ------------------------------------------------------------------ matching

    /**
     * Splits the slot contents into the recipe's units.
     * @return units taken from each slot, or null if the recipe does not match this exact set of items
     */
    static int[] assign(List<Req> reqs, ItemStack[] slots) {
        int n = slots.length;
        boolean[][] ok = new boolean[reqs.size()][n];
        for (int q = 0; q < reqs.size(); q++) {
            for (int s = 0; s < n; s++) ok[q][s] = filled(slots[s]) && reqs.get(q).test().test(slots[s]);
        }
        List<Integer> units = new ArrayList<>();
        for (int q = 0; q < reqs.size(); q++) for (int i = 0; i < reqs.get(q).count(); i++) units.add(q);
        int[] used = new int[n];
        return place(units, 0, 0, ok, slots, used) ? used : null;
    }

    private static boolean place(List<Integer> units, int k, int from, boolean[][] ok, ItemStack[] slots, int[] used) {
        if (k == units.size()) {
            for (int s = 0; s < slots.length; s++) if (filled(slots[s]) && used[s] == 0) return false;
            return true;
        }
        int q = units.get(k);
        // units of one requirement are placed in non-decreasing slot order, so equal assignments are tried once
        int start = k > 0 && units.get(k - 1) == q ? from : 0;
        for (int s = start; s < slots.length; s++) {
            if (!ok[q][s] || used[s] >= slots[s].getAmount()) continue;
            used[s]++;
            if (place(units, k + 1, s, ok, slots, used)) return true;
            used[s]--;
        }
        return false;
    }

    /** True if every filled slot could be part of this recipe (the pot holds the start of the dish, or all of it). */
    static boolean compatible(List<Req> reqs, ItemStack[] slots) {
        boolean any = false;
        for (ItemStack s : slots) {
            if (!filled(s)) continue;
            any = true;
            boolean fits = false;
            for (Req r : reqs) if (r.test().test(s)) { fits = true; break; }
            if (!fits) return false;
        }
        return any;
    }

    static boolean filled(ItemStack s) {
        return s != null && !s.isEmpty();
    }

    // ------------------------------------------------------------------ text

    /** Human text of one requirement for the recipe book, e.g. "2x Any fish". */
    static Component describe(Req r, Fish fish) {
        String ref = r.ref().toLowerCase(Locale.ROOT);
        Component name;
        if (ref.startsWith("fish:")) {
            String sel = ref.substring(5);
            if (sel.equals("any")) name = Component.text("Any fish");
            else if (sel.startsWith("rarity:")) {
                String v = sel.substring(7);
                boolean up = v.endsWith("+");
                name = Component.text("Any " + (up ? v.substring(0, v.length() - 1) : v) + " fish" + (up ? " or better" : ""));
            } else if (sel.startsWith("tag:")) name = Component.text(tagName(sel.substring(4)));
            else {
                Fish.Species sp = fish.get(sel);
                name = Component.text(sp == null ? sel : sp.name());
            }
        } else if (ref.equals("tag:raw_meat")) name = Component.text("Any raw meat");
        else if (ref.equals("tag:mushroom")) name = Component.text("Any mushroom");
        else if (ref.startsWith("eventyr:")) {
            MaterialDef m = Eventyr.get().content().materials.get(ref.substring(8));
            name = Component.text(m == null ? ref.substring(8) : m.name);
        } else {
            Material m = Material.matchMaterial(ref);
            name = m == null ? Component.text(ref) : Component.translatable(m.translationKey());
        }
        return r.count() > 1 ? Component.text(r.count() + "x ").append(name) : name;
    }

    private static String tagName(String tag) {
        return switch (tag) {
            case "tiny" -> "Any tiny fish";
            case "koi" -> "Any koi";
            case "eel" -> "Any eel";
            case "shark" -> "Any shark";
            case "ray" -> "Any ray";
            case "squid" -> "Any squid";
            case "crab" -> "Any crab";
            case "deep" -> "Any deep-water fish";
            case "predator" -> "Any predator fish";
            case "bottom" -> "Any bottom-dweller";
            case "reef" -> "Any reef fish";
            case "night" -> "Any night fish";
            case "lava" -> "Any lava fish";
            case "void" -> "Any void fish";
            default -> "Any " + tag + " fish";
        };
    }
}
