package dk.ondskabensherre.eventyr.backpack;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.recipe.CraftingBookCategory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Backpack, tier-upgrade and upgrade-item recipes from backpacks.json, plus the shapeless "backpack + upgrade item"
 * install recipe. Everything is registered on base materials and validated by id here, so a vanilla string never
 * passes for Hollow Silk and plain paper never passes for a backpack.
 */
final class BackpackRecipes {

    enum Kind { NEW, TIER_UP, UPGRADE_ITEM }

    /** One recipe trimmed to its bounding box: cells[row][col] is the list of accepted refs, or null for empty. */
    record Entry(NamespacedKey key, Kind kind, String target, List<String>[][] cells, int width, int height) {}

    static final NamespacedKey INSTALL = Keys.key("backpack_install_upgrade");

    private final Map<NamespacedKey, Entry> entries = new LinkedHashMap<>();
    private final Set<NamespacedKey> registered = new LinkedHashSet<>();

    boolean owns(NamespacedKey key) {
        return registered.contains(key);
    }

    /** Keys shown in the recipe book (everything but the install helper). */
    Set<NamespacedKey> bookKeys() {
        return entries.keySet();
    }

    // ------------------------------------------------------------------ registration

    void register(BackpackConfig cfg) {
        unregister();
        int ok = 0;
        for (BackpackConfig.Tier t : cfg.tiers) {
            int n = 0;
            for (BackpackConfig.RecipeDef r : t.recipes) {
                NamespacedKey key = Keys.key("backpack_" + t.id + "_" + (++n));
                if (add(key, r, t.id, Backpacks.create(t, cfg), cfg)) ok++;
            }
        }
        for (BackpackConfig.UpgradeDef u : cfg.upgrades) {
            int n = 0;
            for (BackpackConfig.RecipeDef r : u.recipes) {
                NamespacedKey key = Keys.key("backpack_upgrade_" + u.id + "_" + (++n));
                if (add(key, r, u.id, Backpacks.createUpgrade(u), cfg)) ok++;
            }
        }
        if (!cfg.tiers.isEmpty() && !cfg.upgrades.isEmpty()) {
            ShapelessRecipe install = new ShapelessRecipe(INSTALL, Backpacks.create(cfg.tiers.getFirst(), cfg));
            install.addIngredient(new RecipeChoice.ExactChoice(cfg.tiers.stream().map(t -> Backpacks.create(t, cfg)).toList()));
            install.addIngredient(new RecipeChoice.ExactChoice(cfg.upgrades.stream().map(Backpacks::createUpgrade).toList()));
            install.setCategory(CraftingBookCategory.MISC);
            if (Bukkit.addRecipe(install, false)) registered.add(INSTALL);
        }
        Eventyr.get().getLogger().info("Registered " + ok + " backpack recipes");
    }

    void unregister() {
        for (NamespacedKey k : registered) Bukkit.removeRecipe(k, false);
        registered.clear();
        entries.clear();
    }

    private boolean add(NamespacedKey key, BackpackConfig.RecipeDef def, String target, ItemStack result, BackpackConfig cfg) {
        try {
            if (def.pattern == null || def.pattern.isEmpty() || def.pattern.size() > 3) throw new IllegalArgumentException("bad pattern");
            Map<Character, List<String>> refs = new LinkedHashMap<>();
            Kind kind = cfg.tier(target) != null ? Kind.NEW : Kind.UPGRADE_ITEM;
            for (Map.Entry<String, JsonElement> e : def.key.entrySet()) {
                List<String> list = new ArrayList<>();
                if (e.getValue().isJsonArray()) e.getValue().getAsJsonArray().forEach(x -> list.add(normalize(x.getAsString())));
                else list.add(normalize(e.getValue().getAsString()));
                for (String ref : list) {
                    if (ref.startsWith("backpack:")) {
                        if (cfg.tier(ref.substring(9)) == null) throw new IllegalArgumentException("unknown tier " + ref);
                        if (kind == Kind.NEW) kind = Kind.TIER_UP;
                    }
                }
                refs.put(e.getKey().charAt(0), list);
            }
            ShapedRecipe r = new ShapedRecipe(key, result);
            r.shape(def.pattern.toArray(String[]::new));
            for (Map.Entry<Character, List<String>> e : refs.entrySet()) {
                List<ItemStack> exact = new ArrayList<>();
                for (String ref : e.getValue()) {
                    try {
                        if (ref.startsWith("eventyr:")) {
                            ItemStack stack = ItemModule.get().template(ref.substring(8), 1);
                            if (stack == null) throw new IllegalArgumentException("unknown ingredient " + ref);
                            exact.add(stack);
                        } else if (ref.startsWith("backpack:")) exact.add(Backpacks.create(cfg.tier(ref.substring(9)), cfg));
                        else if (ref.startsWith("upgrade:")) exact.add(Backpacks.createUpgrade(cfg.upgrade(ref.substring(8))));
                        else for (Material material : bases(ref)) exact.add(new ItemStack(material));
                    } catch (IllegalArgumentException bad) {
                        Eventyr.get().getLogger().warning("Backpack recipe " + key.getKey() + ": skipping " + bad.getMessage());
                    }
                }
                if (exact.isEmpty()) throw new IllegalArgumentException("no valid ingredient for '" + e.getKey() + "'");
                r.setIngredient(e.getKey(), new RecipeChoice.ExactChoice(exact));
            }
            r.setCategory(CraftingBookCategory.EQUIPMENT);
            r.setGroup(kind == Kind.UPGRADE_ITEM ? "eventyr_backpack_upgrade" : "eventyr_backpack_" + target);
            if (!Bukkit.addRecipe(r, false)) throw new IllegalArgumentException("key already registered");
            registered.add(key);
            entries.put(key, trim(key, kind, target, def.pattern, refs));
            return true;
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Backpack recipe " + key.getKey() + " is invalid: " + e.getMessage());
            return false;
        }
    }

    private static String normalize(String ref) {
        if (ref.startsWith("#") || ref.contains(":")) return ref.toLowerCase(Locale.ROOT);
        return "minecraft:" + ref.toLowerCase(Locale.ROOT);
    }

    /** Base materials a ref can appear as in the grid. */
    private static List<Material> bases(String ref) {
        if (ref.startsWith("backpack:") || ref.startsWith("upgrade:")) return List.of(Backpacks.BASE);
        if (ref.startsWith("#")) {
            Tag<Material> tag = tag(ref);
            return tag == null ? List.of() : new ArrayList<>(tag.getValues());
        }
        if (ref.startsWith("eventyr:")) {
            String id = ref.substring(8);
            var c = Eventyr.get().content();
            ItemDef d = c.items.get(id);
            if (d != null) return List.of(ItemModule.baseMaterial(d));
            MaterialDef m = c.materials.get(id);
            if (m == null) throw new IllegalArgumentException("unknown Eventyr material " + ref);
            Material b = m.base == null ? null : Material.matchMaterial(m.base);
            return List.of(b == null || !b.isItem() ? Material.PAPER : b);
        }
        Material m = Material.matchMaterial(ref);
        if (m == null || !m.isItem() || m.isAir()) throw new IllegalArgumentException("unknown item " + ref);
        return List.of(m);
    }

    private static Tag<Material> tag(String ref) {
        NamespacedKey k = NamespacedKey.fromString(ref.substring(1));
        return k == null ? null : Bukkit.getTag(Tag.REGISTRY_ITEMS, k, Material.class);
    }

    @SuppressWarnings("unchecked")
    private static Entry trim(NamespacedKey key, Kind kind, String target, List<String> pattern, Map<Character, List<String>> refs) {
        int minR = 9, maxR = -1, minC = 9, maxC = -1;
        for (int r = 0; r < pattern.size(); r++) {
            String row = pattern.get(r);
            for (int col = 0; col < row.length(); col++) {
                if (row.charAt(col) == ' ') continue;
                minR = Math.min(minR, r); maxR = Math.max(maxR, r);
                minC = Math.min(minC, col); maxC = Math.max(maxC, col);
            }
        }
        int h = maxR - minR + 1, w = maxC - minC + 1;
        List<String>[][] grid = new List[h][w];
        for (int r = 0; r < h; r++) {
            String row = pattern.get(minR + r);
            for (int col = 0; col < w; col++) {
                int ci = minC + col;
                char ch = ci < row.length() ? row.charAt(ci) : ' ';
                grid[r][col] = ch == ' ' ? null : refs.get(ch);
            }
        }
        return new Entry(key, kind, target, grid, w, h);
    }

    // ------------------------------------------------------------------ matching

    /** Result of crafting this grid with a backpack recipe, or null. {@code allowContents} is false for crafters. */
    ItemStack result(ItemStack[] matrix, BackpackConfig cfg, boolean allowContents) {
        ItemStack install = allowContents ? install(matrix, cfg) : null;
        if (install != null) return install;
        Match m = match(matrix);
        if (m == null) return null;
        Entry e = m.entry;
        return switch (e.kind) {
            case NEW -> Backpacks.create(cfg.tier(e.target), cfg);
            case UPGRADE_ITEM -> {
                BackpackConfig.UpgradeDef u = cfg.upgrade(e.target);
                yield u == null ? null : Backpacks.createUpgrade(u);
            }
            case TIER_UP -> {
                if (!allowContents || m.pack == null) yield null;
                BackpackConfig.Tier to = cfg.tier(e.target);
                yield to == null ? null : Backpacks.convert(m.pack, to, cfg);
            }
        };
    }

    /** Backpack + one upgrade item, nothing else: the backpack with that upgrade installed. */
    private static ItemStack install(ItemStack[] matrix, BackpackConfig cfg) {
        ItemStack pack = null, upgrade = null;
        for (ItemStack s : matrix) {
            if (s == null || s.isEmpty()) continue;
            if (Backpacks.isBackpack(s) && pack == null) pack = s;
            else if (Backpacks.upgradeOf(s) != null && upgrade == null) upgrade = s;
            else return null;
        }
        if (pack == null || upgrade == null) return null;
        String id = Backpacks.upgradeOf(upgrade);
        if (cfg.upgrade(id) == null) return null;
        BackpackConfig.Tier t = cfg.tier(Backpacks.tierOf(pack));
        Map<String, Boolean> ups = Backpacks.upgrades(pack);
        if (t == null || ups.containsKey(id) || ups.size() >= t.upgrade_slots) return null;
        ItemStack out = pack.asOne();
        ups.put(id, true);
        Backpacks.setUpgrades(out, ups);
        Backpacks.render(out, cfg, Backpacks.used(Backpacks.read(out, 0)));
        return out;
    }

    private record Match(Entry entry, ItemStack pack) {}

    private Match match(ItemStack[] matrix) {
        int size = matrix.length == 4 ? 2 : 3;
        if (matrix.length != size * size) return null;
        int minR = 9, maxR = -1, minC = 9, maxC = -1;
        ItemStack pack = null;
        for (int i = 0; i < matrix.length; i++) {
            if (matrix[i] == null || matrix[i].isEmpty()) continue;
            if (Backpacks.isBackpack(matrix[i])) pack = matrix[i];
            int r = i / size, c = i % size;
            minR = Math.min(minR, r); maxR = Math.max(maxR, r);
            minC = Math.min(minC, c); maxC = Math.max(maxC, c);
        }
        if (maxR < 0) return null;
        int h = maxR - minR + 1, w = maxC - minC + 1;
        for (Entry e : entries.values()) {
            if (e.width != w || e.height != h) continue;
            if (fits(e, matrix, size, minR, minC, false) || fits(e, matrix, size, minR, minC, true)) return new Match(e, pack);
        }
        return null;
    }

    private static boolean fits(Entry e, ItemStack[] matrix, int size, int r0, int c0, boolean mirror) {
        for (int r = 0; r < e.height; r++) {
            for (int c = 0; c < e.width; c++) {
                List<String> refs = e.cells[r][mirror ? e.width - 1 - c : c];
                ItemStack s = matrix[(r0 + r) * size + c0 + c];
                boolean empty = s == null || s.isEmpty();
                if (refs == null ? !empty : empty || !matchesAny(refs, s)) return false;
            }
        }
        return true;
    }

    private static boolean matchesAny(List<String> refs, ItemStack s) {
        for (String ref : refs) if (matches(ref, s)) return true;
        return false;
    }

    private static boolean matches(String ref, ItemStack s) {
        if (ref.startsWith("backpack:")) return ref.substring(9).equals(Backpacks.tierOf(s));
        if (ref.startsWith("upgrade:")) return ref.substring(8).equals(Backpacks.upgradeOf(s));
        if (ref.startsWith("eventyr:")) return ref.substring(8).equals(ItemModule.idOf(s));
        if (RecipeModule.isEventyr(s)) return false;
        if (ref.startsWith("#")) {
            Tag<Material> tag = tag(ref);
            return tag != null && tag.isTagged(s.getType());
        }
        return s.getType().getKey().toString().equals(ref);
    }

    /** True if any slot holds a backpack or an upgrade item. */
    static boolean involvesPack(ItemStack[] matrix) {
        for (ItemStack s : matrix) if (Backpacks.isBackpack(s) || Backpacks.upgradeOf(s) != null) return true;
        return false;
    }
}
