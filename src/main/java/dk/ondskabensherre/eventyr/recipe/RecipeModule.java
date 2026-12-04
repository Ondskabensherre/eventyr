package dk.ondskabensherre.eventyr.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.quest.QuestModule;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.BrewingStandFuelEvent;
import org.bukkit.event.inventory.FurnaceBurnEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareInventoryResultEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRecipeDiscoverEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.recipe.CraftingBookCategory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Shaped crafting recipes for every item with {@code source.craft}, visible in the vanilla recipe book (search and
 * click-to-fill work): Eventyr ingredients are ExactChoices of the current ItemModule stack, vanilla ones
 * MaterialChoices. Every grid is also matched by PDC id, so a stale or worn Eventyr ingredient (older content version,
 * damaged upgrade base) still crafts — that path is crafted by hand here because vanilla has no recipe to consume
 * the grid — and a vanilla item never stands in for an Eventyr one. Eventyr items are kept out of every vanilla
 * recipe: crafting, crafter, smithing, anvil, grindstone, cartography/loom, furnaces, campfires and brewing.
 */
public final class RecipeModule implements Module, Listener {
    private static final NamespacedKey KNAP_FLINT = Keys.key("knap_flint");

    /** A deterministic first tool: two plain gravel make one flint, in the player's 2x2 grid too. */
    static ShapelessRecipe flintRecipe() {
        return flintRecipe(new ItemStack(Material.FLINT));
    }

    static ShapelessRecipe flintRecipe(ItemStack result) {
        return new ShapelessRecipe(KNAP_FLINT, result).addIngredient(2, Material.GRAVEL);
    }

    /** One registered recipe, trimmed to its bounding box: refs[row][col] is "eventyr:x", "minecraft:x" or null. */
    private record Craft(NamespacedKey key, String itemId, String[][] refs, int width, int height) {}

    private final Map<NamespacedKey, Craft> crafts = new LinkedHashMap<>();
    private final Map<Integer, List<Craft>> bySize = new HashMap<>();
    private List<ItemStack> materialBases = List.of();
    private final Map<NamespacedKey, Recipe> affectedVanilla = new LinkedHashMap<>();
    private final Set<UUID> pendingRecipeChecks = new HashSet<>();

    public static RecipeModule get() {
        return Eventyr.get().module(RecipeModule.class);
    }

    @Override
    public void enable() {
        register();
    }

    @Override
    public void disable() {
        unregister();
    }

    @Override
    public void reload() {
        unregister();
        register();
        Bukkit.updateRecipes();
        for (Player p : Bukkit.getOnlinePlayers()) p.undiscoverRecipes(crafts.keySet());   // owner 2026-11-05: no fake recipes in the vanilla book; /recipes shows them
    }

    /** True for anything Eventyr made (items, materials, scrolls, journals): it never counts as a vanilla ingredient. */
    public static boolean isEventyr(ItemStack s) {
        if (s == null || s.isEmpty() || !s.hasItemMeta()) return false;
        for (NamespacedKey k : s.getPersistentDataContainer().getKeys()) if (Keys.NS.equals(k.getNamespace())) return true;
        return false;
    }

    // ------------------------------------------------------------------ registration

    private void register() {
        Content c = Eventyr.get().content();
        // Mirror ItemModule's PAPER fallback, and rebuild when content changes.
        materialBases = c.materials.values().stream().map(d -> {
            Material base = d.base == null ? null : Material.matchMaterial(d.base);
            return base == null || !base.isItem() ? Material.PAPER : base;
        }).distinct().map(ItemStack::of).toList();
        ItemModule items = ItemModule.get();
        if (items == null) return;
        List<Recipe> recipes = new ArrayList<>();
        for (ItemDef d : c.items.values()) {
            if (!"craft".equals(d.sourceKind())) continue;
            try {
                ShapedRecipe r = add(d, items);
                if (r != null) recipes.add(r);
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Recipe for " + d.id + " is invalid: " + e.getMessage());
            }
        }
        Bukkit.addRecipes(recipes);
        Bukkit.addRecipe(flintRecipe());
        // drop anything the server refused (duplicate key, bad shape) so matching never offers it
        crafts.keySet().removeIf(k -> !Bukkit.hasRecipe(k));
        bySize.values().forEach(l -> l.removeIf(cr -> !crafts.containsKey(cr.key)));
        indexVanillaBook();
        Eventyr.get().getLogger().info("Registered " + crafts.size() + " crafting recipes");
    }

    private ShapedRecipe add(ItemDef d, ItemModule items) {
        JsonObject craft = d.sourceValue().getAsJsonObject();
        List<String> pattern = new ArrayList<>();
        for (JsonElement row : craft.getAsJsonArray("pattern")) pattern.add(row.getAsString());
        JsonObject key = craft.getAsJsonObject("key");
        ItemStack result = items.create(d.id, 1);
        if (result == null || pattern.isEmpty()) return null;
        NamespacedKey nk = Keys.key(d.id);
        ShapedRecipe r = new ShapedRecipe(nk, result);
        r.shape(pattern.toArray(String[]::new));
        Map<Character, String> refs = new HashMap<>();
        for (String k : key.keySet()) {
            String ref = key.get(k).getAsString();
            if (ref.startsWith("eventyr:")) {
                ItemStack exact = items.template(ref.substring(8), 1);
                if (exact == null) throw new IllegalArgumentException("unknown ingredient " + ref);
                ItemDef baseDef = Eventyr.get().content().items.get(ref.substring(8));
                if (d.isArmor() && baseDef != null && baseDef.isArmor() && baseDef.tier + 1 == d.tier
                        && baseDef.type.equals(d.type)) {
                    List<ItemStack> choices = Eventyr.get().content().items.values().stream()
                            .filter(other -> armorBase(d, baseDef, other)).map(other -> items.create(other.id, 1)).toList();
                    r.setIngredient(k.charAt(0), new RecipeChoice.ExactChoice(choices));
                } else r.setIngredient(k.charAt(0), RecipeChoice.exactChoice(exact));
            } else {
                Material base = vanilla(ref);
                if (base == null) throw new IllegalArgumentException("unknown ingredient " + ref);
                r.setIngredient(k.charAt(0), new RecipeChoice.MaterialChoice(base));
            }
            refs.put(k.charAt(0), ref.contains(":") ? ref : "minecraft:" + ref);
        }
        r.setCategory(d.isArmor() || d.isWeapon() || d.isTool() ? CraftingBookCategory.EQUIPMENT : CraftingBookCategory.MISC);
        // armor pieces of one set share a recipe-book button; everything else is its own searchable entry
        if (d.set != null) r.setGroup("eventyr_set_" + d.set);
        Craft cr = trim(nk, d.id, pattern, refs);
        crafts.put(nk, cr);
        bySize.computeIfAbsent(cr.width * 4 + cr.height, k -> new ArrayList<>()).add(cr);
        return r;
    }

    private void unregister() {
        Bukkit.removeRecipe(KNAP_FLINT);
        Bukkit.removeRecipes(new ArrayList<>(crafts.keySet()));
        crafts.clear();
        bySize.clear();
        materialBases = List.of();
        affectedVanilla.clear();
        pendingRecipeChecks.clear();
    }

    private static Material vanilla(String ref) {
        Material m = Material.matchMaterial(ref);
        return m == null || !m.isItem() || m.isAir() ? null : m;
    }

    private static Craft trim(NamespacedKey key, String id, List<String> pattern, Map<Character, String> refs) {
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
        String[][] grid = new String[h][w];
        for (int r = 0; r < h; r++) {
            String row = pattern.get(minR + r);
            for (int col = 0; col < w; col++) {
                int ci = minC + col;
                char ch = ci < row.length() ? row.charAt(ci) : ' ';
                grid[r][col] = ch == ' ' ? null : refs.get(ch);
            }
        }
        return new Craft(key, id, grid, w, h);
    }

    // ------------------------------------------------------------------ matching

    /** Finds the Eventyr recipe whose exact ingredients (by id) lie in this grid, mirrored shapes included. */
    private Craft match(ItemStack[] matrix) {
        int size = matrix.length == 4 ? 2 : 3;
        if (matrix.length != size * size) return null;
        int minR = 9, maxR = -1, minC = 9, maxC = -1;
        for (int i = 0; i < matrix.length; i++) {
            if (matrix[i] == null || matrix[i].isEmpty()) continue;
            int r = i / size, c = i % size;
            minR = Math.min(minR, r); maxR = Math.max(maxR, r);
            minC = Math.min(minC, c); maxC = Math.max(maxC, c);
        }
        if (maxR < 0) return null;
        int h = maxR - minR + 1, w = maxC - minC + 1;
        List<Craft> candidates = bySize.get(w * 4 + h);
        if (candidates == null) return null;
        for (Craft cr : candidates) {
            if (fits(cr, matrix, size, minR, minC, false) || fits(cr, matrix, size, minR, minC, true)) return cr;
        }
        return null;
    }

    private static boolean fits(Craft cr, ItemStack[] matrix, int size, int r0, int c0, boolean mirror) {
        for (int r = 0; r < cr.height; r++) {
            for (int c = 0; c < cr.width; c++) {
                String ref = cr.refs[r][mirror ? cr.width - 1 - c : c];
                ItemStack in = matrix[(r0 + r) * size + c0 + c];
                if (!matches(ref, in) && !armorIngredient(cr.itemId, ref, in)) return false;
            }
        }
        return true;
    }

    private static boolean matches(String ref, ItemStack s) {
        boolean empty = s == null || s.isEmpty();
        if (ref == null) return empty;
        if (empty) return false;
        if (ref.startsWith("eventyr:")) return ref.substring(8).equals(ItemModule.idOf(s));
        if (isEventyr(s)) return false;
        return s.getType().getKey().toString().equals(ref.toLowerCase(Locale.ROOT));
    }

    static boolean armorBase(ItemDef result, ItemDef expected, ItemDef actual) {
        return result != null && expected != null && actual != null && result.isArmor() && expected.isArmor()
                && actual.isArmor() && result.tier == expected.tier + 1 && actual.tier == expected.tier
                && result.type.equals(expected.type) && result.type.equals(actual.type);
    }

    private static boolean armorIngredient(String resultId, String ref, ItemStack stack) {
        if (ref == null || !ref.startsWith("eventyr:") || stack == null || stack.isEmpty()) return false;
        var items = Eventyr.get().content().items;
        return armorBase(items.get(resultId), items.get(ref.substring(8)), ItemModule.defOf(stack));
    }

    private boolean isOurs(Recipe r) {
        return r instanceof Keyed k && crafts.containsKey(k.getKey());
    }

    private static boolean anyEventyr(ItemStack[] items) {
        for (ItemStack s : items) if (isEventyr(s)) return true;
        return false;
    }

    // ------------------------------------------------------------------ crafting grid / crafter

    /** Consume an id-matched grid when ExactChoice has no native recipe (old versions, worn rods, filled packs). */
    public static void takePrepared(InventoryClickEvent e, ItemStack made) {
        if (made == null || e.isCancelled() || !(e.getInventory() instanceof CraftingInventory inv)
                || inv.getRecipe() != null || e.getSlotType() != InventoryType.SlotType.RESULT
                || !(e.getWhoClicked() instanceof Player p)) return;
        e.setCancelled(true);
        if (e.isShiftClick()) {
            if (p.getInventory().firstEmpty() < 0) return;
            p.getInventory().addItem(made);
        } else if (e.getAction() == InventoryAction.PICKUP_ALL || e.getAction() == InventoryAction.PICKUP_HALF) {
            if (!p.getItemOnCursor().isEmpty()) return;
            p.setItemOnCursor(made);
        } else return;
        ItemStack[] matrix = inv.getMatrix();
        for (int i = 0; i < matrix.length; i++) {
            ItemStack s = matrix[i]; if (s == null || s.isEmpty()) continue;
            Material remainder = s.getType().getCraftingRemainingItem();
            if (s.getAmount() > 1) {
                s.setAmount(s.getAmount()-1);
                if (remainder != null) p.getInventory().addItem(new ItemStack(remainder)).values()
                        .forEach(over -> p.getWorld().dropItem(p.getLocation(), over));
            } else matrix[i] = remainder == null ? null : new ItemStack(remainder);
        }
        inv.setMatrix(matrix);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent e) {
        CraftingInventory inv = e.getInventory();
        ItemStack[] matrix = inv.getMatrix();
        Recipe r = e.getRecipe();
        boolean custom = anyEventyr(matrix);
        if (r == null && !custom) return;
        if (!custom && !isOurs(r)) return;
        Craft match = match(matrix);
        if (match != null) {
            inv.setResult(ItemModule.get().create(match.itemId, 1));
            return;
        }
        if (custom || isOurs(r)) inv.setResult(null);
    }

    /**
     * Taking a result that only our id matching produced (no vanilla recipe matched, e.g. a damaged or stale
     * ingredient): vanilla would hand it out without consuming the grid, so the craft is done here instead.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTakeResult(InventoryClickEvent e) {
        if (!(e.getInventory() instanceof CraftingInventory inv) || e.getSlotType() != InventoryType.SlotType.RESULT) return;
        if (inv.getRecipe() != null || !(e.getWhoClicked() instanceof Player p)) return;
        ItemStack result = inv.getResult();
        String id = ItemModule.idOf(result);
        if (id == null) return;
        Craft match = match(inv.getMatrix());
        if (match == null || !match.itemId.equals(id)) return;
        e.setCancelled(true);
        ItemStack made = dk.ondskabensherre.eventyr.reforge.ReforgeModule.withUpgrades(ItemModule.get().create(match.itemId, 1), inv.getMatrix());
        if (made == null) return;
        if (e.isShiftClick()) {
            if (p.getInventory().firstEmpty() < 0) return;
            p.getInventory().addItem(made);
        } else if (e.getAction() == InventoryAction.PICKUP_ALL || e.getAction() == InventoryAction.PICKUP_HALF) {
            ItemStack cursor = p.getItemOnCursor();
            if (cursor != null && !cursor.isEmpty()) return;
            p.setItemOnCursor(made);
        } else {
            return;
        }
        ItemStack[] grid = inv.getMatrix();
        for (int i = 0; i < grid.length; i++) {
            ItemStack s = grid[i];
            if (s == null || s.isEmpty()) continue;
            Material remainder = s.getType().getCraftingRemainingItem();
            if (s.getAmount() > 1) {
                s.setAmount(s.getAmount() - 1);
                if (remainder != null) p.getInventory().addItem(new ItemStack(remainder)).values()
                        .forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
            } else {
                grid[i] = remainder == null ? null : new ItemStack(remainder);
            }
        }
        inv.setMatrix(grid);
        p.getWorld().playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.2f);
        QuestModule q = QuestModule.get();
        if (q != null) q.onCrafted(p, made);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onCrafter(CrafterCraftEvent e) {
        BlockState state = e.getBlock().getState(false);
        if (!(state instanceof Container container)) return;
        ItemStack[] matrix = container.getInventory().getContents();
        boolean custom = anyEventyr(matrix);
        boolean ours = isOurs(e.getRecipe());
        if (!custom && !ours) return;
        Craft match = matrix.length == 9 ? match(matrix) : null;
        if (match != null) e.setResult(dk.ondskabensherre.eventyr.reforge.ReforgeModule.withUpgrades(ItemModule.get().create(match.itemId, 1), matrix));
        else e.setCancelled(true);
    }

    /** Custom stacks must not trigger vanilla inventory-based recipe unlocks. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onRecipeDiscover(PlayerRecipeDiscoverEvent e) {
        if (Keys.NS.equals(e.getRecipe().getNamespace()) && !KNAP_FLINT.equals(e.getRecipe())) { e.setCancelled(true); return; }
        if (!NamespacedKey.MINECRAFT.equals(e.getRecipe().getNamespace())) return;
        Recipe recipe = Bukkit.getRecipe(e.getRecipe());
        if (!VanillaRecipeBook.mayDiscover(recipe, e.getPlayer().getInventory().getContents())) e.setCancelled(true);
    }

    private void indexVanillaBook() {
        affectedVanilla.clear();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            Recipe recipe = it.next();
            if (VanillaRecipeBook.isAffected(recipe, materialBases) && recipe instanceof Keyed k)
                affectedVanilla.put(k.getKey(), recipe);
        }
    }

    /** Rebuild after VanillaPurge removes gear recipes from the new datapack registry. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcesReloaded(ServerResourcesReloadedEvent e) {
        indexVanillaBook();
    }

    /**
     * A cancelled unlock (or a join-time re-lock) can leave its recipe advancement completed. Retry affected
     * recipes when a plain ingredient arrives, after the inventory mutation finishes, so they can unlock again.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventorySlotChange(PlayerInventorySlotChangeEvent e) {
        ItemStack stack = e.getNewItemStack();
        if (stack.isEmpty() || isEventyr(stack)) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (!pendingRecipeChecks.add(id)) return;
        p.getScheduler().run(Eventyr.get(), dk.ondskabensherre.eventyr.Perf.entity("dk.ondskabensherre.eventyr.recipe.RecipeModule", task -> {
            pendingRecipeChecks.remove(id);
            if (p.isOnline()) restoreVanillaBook(p);
        }), dk.ondskabensherre.eventyr.Perf.timed("task/RecipeModule/entity-retired", () -> pendingRecipeChecks.remove(id)));
    }

    private void restoreVanillaBook(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        List<NamespacedKey> discover = new ArrayList<>();
        for (var entry : affectedVanilla.entrySet()) {
            if (!p.hasDiscoveredRecipe(entry.getKey()) && VanillaRecipeBook.mayDiscover(entry.getValue(), contents))
                discover.add(entry.getKey());
        }
        if (!discover.isEmpty()) p.discoverRecipes(discover);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        p.discoverRecipe(KNAP_FLINT);
        p.undiscoverRecipes(crafts.keySet());   // the client cannot check Eventyr items: the book showed fake recipes
        // Run after the normal join inventory refresh/purge. Only affected vanilla recipes are reconsidered.
        ItemStack[] contents = p.getInventory().getContents();
        List<NamespacedKey> forget = new ArrayList<>();
        for (NamespacedKey key : p.getDiscoveredRecipes()) {
            if (Keys.NS.equals(key.getNamespace()) && !key.equals(KNAP_FLINT)) { forget.add(key); continue; }
            if (!NamespacedKey.MINECRAFT.equals(key.getNamespace())) continue;
            if (VanillaRecipeBook.shouldForget(Bukkit.getRecipe(key), materialBases, contents)) forget.add(key);
        }
        if (!forget.isEmpty()) p.undiscoverRecipes(forget);
        restoreVanillaBook(p);
    }

    // ------------------------------------------------------------------ other vanilla stations

    /** Anvil, smithing table, grindstone, cartography table, loom, stonecutter. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareResult(PrepareInventoryResultEvent e) {
        if (bookOnGear(e.getInventory())) return;   // owner 2026-11-04: enchanted books on Eventyr gear are allowed
        if (anyEventyr(e.getInventory().getContents())) e.setResult(null);
    }

    /**
     * Owner 2026-11-05 "make mythics enchantable": vanilla refuses most books on mythic bases (carrot-on-a-stick,
     * mace...), so for a mythic + enchanted book the anvil result is built here: every stored enchantment is added
     * (upgrading lower levels), cost 10 levels.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMythicAnvil(org.bukkit.event.inventory.PrepareAnvilEvent e) {
        var a = e.getInventory();
        ItemStack left = a.getFirstItem(), right = a.getSecondItem();
        if (left == null || right == null || left.getAmount() != 1 || right.getType() != Material.ENCHANTED_BOOK || isEventyr(right)) return;
        var def = ItemModule.defOf(left);
        if (def == null || !def.isMythic()) return;
        if (!(right.getItemMeta() instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book) || book.getStoredEnchants().isEmpty()) return;
        ItemStack out = left.clone();
        boolean changed = false;
        for (var en : book.getStoredEnchants().entrySet()) {
            int have = out.getEnchantmentLevel(en.getKey());
            int lvl = have == en.getValue() ? Math.min(have + 1, en.getKey().getMaxLevel()) : Math.max(have, en.getValue());
            if (lvl > have) { out.addUnsafeEnchantment(en.getKey(), lvl); changed = true; }
        }
        if (!changed) return;
        e.setResult(out);
        e.getView().setRepairCost(10);
    }

    /** An anvil with one Eventyr weapon/tool/armor piece on the left and a plain enchanted book on the right. */
    private static boolean bookOnGear(org.bukkit.inventory.Inventory inv) {
        if (!(inv instanceof org.bukkit.inventory.AnvilInventory a)) return false;
        ItemStack left = a.getFirstItem(), right = a.getSecondItem();
        if (left == null || right == null || right.getType() != Material.ENCHANTED_BOOK || isEventyr(right)) return false;
        String id = ItemModule.idOf(left);
        if (left.getType() == Material.FISHING_ROD && left.getAmount() == 1) return true;   // owner 2026-11-05: every fishing rod can be enchanted
        return id != null && left.getAmount() == 1 && dk.ondskabensherre.eventyr.Eventyr.get().content().items.containsKey(id);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onSmith(SmithItemEvent e) {
        if (anyEventyr(e.getInventory().getContents())) e.setCancelled(true);
    }

    /** Furnaces, smokers, blast furnaces and campfires. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onCook(BlockCookEvent e) {
        if (isEventyr(e.getSource())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onFuel(FurnaceBurnEvent e) {
        if (isEventyr(e.getFuel())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBrew(BrewEvent e) {
        if (anyEventyr(e.getContents().getContents())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBrewFuel(BrewingStandFuelEvent e) {
        if (isEventyr(e.getFuel())) e.setCancelled(true);
    }
}
