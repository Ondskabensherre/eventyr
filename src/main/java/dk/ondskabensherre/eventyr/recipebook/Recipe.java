package dk.ondskabensherre.eventyr.recipebook;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * One way to make an item: a 3x3 layout of cells, each cell a list of acceptable references (several for
 * "any of these" ingredients). Shaped recipes are anchored top-left like the vanilla recipe book does.
 */
final class Recipe {

    enum Station {
        CRAFTING("Crafting Table", Material.CRAFTING_TABLE), COOKING("Cooking Pot", Material.CAULDRON),
        FURNACE("Furnace", Material.FURNACE), SMITHING("Smithing Table", Material.SMITHING_TABLE),
        ANYWHERE("Anywhere", Material.PAPER);

        final String label;
        final Material icon;

        Station(String label, Material icon) {
            this.label = label;
            this.icon = icon;
        }

        static Station of(String name) {
            String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
            if (n.contains("pot") || n.contains("cook")) return COOKING;
            if (n.contains("furnace") || n.contains("smelt") || n.contains("smoker") || n.contains("campfire")) return FURNACE;
            if (n.contains("smith")) return SMITHING;
            if (n.isEmpty() || n.contains("craft")) return CRAFTING;
            return ANYWHERE;
        }
    }

    final Station station;
    final String result;
    final int count;
    final boolean shaped;
    @SuppressWarnings("unchecked")
    final List<String>[][] cells = new List[3][3];
    String note;

    private Recipe(Station station, String result, int count, boolean shaped) {
        this.station = station;
        this.result = result;
        this.count = Math.max(1, count);
        this.shaped = shaped;
    }

    /** A pattern/key recipe; null if the pattern is empty, wider than 3x3 or uses a key without an ingredient. */
    static Recipe shaped(Station station, String result, int count, List<String> pattern, Map<Character, List<String>> key) {
        int minR = 9, maxR = -1, minC = 9, maxC = -1;
        for (int r = 0; r < pattern.size(); r++) {
            String row = pattern.get(r);
            for (int c = 0; c < row.length(); c++) {
                if (row.charAt(c) == ' ') continue;
                minR = Math.min(minR, r); maxR = Math.max(maxR, r);
                minC = Math.min(minC, c); maxC = Math.max(maxC, c);
            }
        }
        if (maxR < 0 || maxR - minR > 2 || maxC - minC > 2) return null;
        Recipe out = new Recipe(station, result, count, true);
        for (int r = minR; r <= maxR; r++) {
            String row = pattern.get(r);
            for (int c = minC; c <= maxC; c++) {
                char ch = c < row.length() ? row.charAt(c) : ' ';
                if (ch == ' ') continue;
                List<String> alts = key.get(ch);
                if (alts == null || alts.isEmpty()) return null;
                out.cells[r - minR][c - minC] = new ArrayList<>(alts);
            }
        }
        return out;
    }

    /** An ingredient list in no particular layout; null if empty. More than nine ingredients are cut off. */
    static Recipe shapeless(Station station, String result, int count, List<List<String>> ingredients) {
        if (ingredients.isEmpty()) return null;
        Recipe out = new Recipe(station, result, count, false);
        for (int i = 0; i < Math.min(9, ingredients.size()); i++) out.cells[i / 3][i % 3] = new ArrayList<>(ingredients.get(i));
        if (ingredients.size() > 9) out.note = "Shows the first 9 of " + ingredients.size() + " ingredients.";
        return out;
    }

    /** Parses {"pattern"|"shape": [...], "key": {...}} where each key is one reference or a list of them. */
    static Recipe parseShaped(Station station, String result, int count, JsonObject o) {
        JsonArray rows = o.has("pattern") ? Json.arr(o, "pattern") : Json.arr(o, "shape");
        List<String> pattern = new ArrayList<>();
        for (JsonElement row : rows) pattern.add(row.getAsString());
        JsonObject keys = Json.obj(o, "key");
        if (keys == null) return null;
        Map<Character, List<String>> key = new java.util.HashMap<>();
        for (String k : keys.keySet()) {
            if (!k.isEmpty()) key.put(k.charAt(0), alternatives(keys.get(k)));
        }
        return shaped(station, result, count, pattern, key);
    }

    /** One reference or an array of references. */
    static List<String> alternatives(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e == null) return out;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) if (x.isJsonPrimitive()) out.add(x.getAsString());
        } else if (e.isJsonPrimitive()) {
            out.add(e.getAsString());
        }
        return out;
    }

    boolean fillable() {
        return station == Station.CRAFTING;
    }

    /** Every distinct reference that appears in any cell. */
    Set<String> refs() {
        Set<String> out = new LinkedHashSet<>();
        for (List<String>[] row : cells) for (List<String> cell : row) if (cell != null) out.addAll(cell);
        return out;
    }

    /** Replaces every cell reference with its canonical form. */
    void canonicalize(UnaryOperator<String> canon) {
        for (List<String>[] row : cells) {
            for (List<String> cell : row) {
                if (cell != null) cell.replaceAll(canon);
            }
        }
    }

    /** Cells in grid order (row by row), null for empty. */
    List<List<String>> flat() {
        List<List<String>> out = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) out.add(cells[i / 3][i % 3]);
        return out;
    }
}
