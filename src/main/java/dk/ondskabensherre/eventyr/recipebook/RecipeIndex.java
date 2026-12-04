package dk.ondskabensherre.eventyr.recipebook;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Read-only view of the recipe browser's index for other packages (the goal tracker): the same entries, recipes and
 * "Found in" sources the browser shows, without re-parsing any content. Main thread only; never cache the returned
 * objects across a content reload (compare {@link #version()}).
 */
public final class RecipeIndex {
    private RecipeIndex() {}

    /** One way to make an item: the station, how many it makes and every filled cell (its acceptable references). */
    public record Craft(String station, boolean crafting, int count, List<List<String>> cells) {}

    /** An item: display name, rarity colour, the recipes that make it and a short "where to find it" hint. */
    public record Node(String ref, String name, int rgb, String type, int tier, boolean vanilla, List<Craft> recipes, String hint) {}

    /** Changes whenever the browser rebuilt its index (content reload, extra content file edited). */
    public static Object version() {
        return Catalog.get();
    }

    /** Canonical form of a reference ("iron_ingot" becomes "minecraft:iron_ingot", aliases resolved). */
    public static String canon(String ref) {
        return Catalog.get().canon(ref);
    }

    /** The node of a reference, or null if the browser does not know it. */
    public static Node node(String ref) {
        Catalog cat = Catalog.get();
        Entry e = cat.find(ref);
        if (e == null) return null;
        List<Craft> crafts = new ArrayList<>(e.recipes.size());
        for (Recipe r : e.recipes) {
            List<List<String>> cells = new ArrayList<>();
            for (List<String> cell : r.flat()) if (cell != null && !cell.isEmpty()) cells.add(List.copyOf(cell));
            if (!cells.isEmpty()) crafts.add(new Craft(r.station.label, r.station == Recipe.Station.CRAFTING, r.count, List.copyOf(cells)));
        }
        boolean vanilla = !e.browsable();
        return new Node(e.ref, e.name, cat.color(e.rarity), e.type, e.tier, vanilla, List.copyOf(crafts), hint(e));
    }

    /** True if the stack counts as this reference (tags match their members), exactly like the "Fill" button. */
    public static boolean matches(String ref, ItemStack s) {
        return Filler.matches(Catalog.get(), ref, s);
    }

    /** Every browsable item with at least one recipe, secrets left out, in the browser's order. */
    public static List<String> craftable() {
        List<String> out = new ArrayList<>();
        for (Entry e : Catalog.get().browsable) if (!e.recipes.isEmpty() && e.secretId == null) out.add(e.ref);
        return out;
    }

    /** A reference, an id ("hellforged_ingot") or an exact item name; null if nothing matches. */
    public static String resolve(String what) {
        if (what == null || what.isBlank()) return null;
        Catalog cat = Catalog.get();
        String n = what.trim().toLowerCase(Locale.ROOT);
        for (Entry x : cat.browsable) if (x.ref.equals(n) || x.id().equals(n) || x.name.toLowerCase(Locale.ROOT).equals(n)) return x.ref;
        Entry e = cat.find(what);
        return e == null ? null : e.ref;
    }

    /**
     * The obvious next tier of an item: something of the same type (sword, helmet, ...) made from it, otherwise a
     * craftable item of the same type exactly one tier higher. Null when there is none.
     */
    public static String nextTier(String ref) {
        Catalog cat = Catalog.get();
        Entry e = cat.find(ref);
        if (e == null || e.type.isEmpty() || e.type.equals("material") || e.kind != Entry.Kind.ITEM) return null;
        Entry best = null;
        for (Recipe r : e.usedIn) {
            Entry x = cat.find(r.result);
            if (x == null || x == e || !x.type.equals(e.type) || x.tier < e.tier || x.secretId != null) continue;
            if (best == null || Catalog.DEFAULT_ORDER.compare(x, best) < 0) best = x;
        }
        if (best != null) return best.ref;
        return cat.browsable.stream()
                .filter(x -> x.kind == Entry.Kind.ITEM && x.type.equals(e.type) && x.tier == e.tier + 1 && !x.recipes.isEmpty()
                        && x.secretId == null && (e.group.isEmpty() || x.group.isEmpty() || x.cat == e.cat))
                .min(Catalog.DEFAULT_ORDER.thenComparing((Entry x) -> x.ref, Comparator.naturalOrder()))
                .map(x -> x.ref).orElse(null);
    }

    /** The first "Found in" source as a few words: a mob, boss, structure, ore, fishing ... */
    private static String hint(Entry e) {
        if (!e.browsable()) return "vanilla";
        for (Source s : e.found) {
            String t = s.title();
            if ((t.equals("Known source") || t.equals("Where to find it")) && !s.lines().isEmpty()) t = s.lines().getFirst();
            if (t == null || t.isBlank()) continue;
            t = t.strip();
            return t.length() <= 22 ? t : t.substring(0, 21).strip() + "…";
        }
        return "";
    }
}
