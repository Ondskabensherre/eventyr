package dk.ondskabensherre.eventyr.recipebook;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "Fill crafting grid": finds the ingredients of a recipe in the player's inventory and moves them into a crafting
 * table in the recipe's layout. Ingredients are matched the way the crafting itself does (Eventyr items by id, vanilla
 * items only when they are not Eventyr items). Moving is two-phase: the items leave the inventory first and are
 * only then placed; if placing fails for any reason every removed item is handed back.
 */
final class Filler {
    private Filler() {}

    /** Items taken from one inventory slot. {@code proto} is a one-item copy of what was taken, for checking and giving back. */
    record Take(int slot, int amount, ItemStack proto) {}

    /** What to move: {@code cells[i]} is the stack for grid cell i (null = empty), {@code takes} where it comes from. */
    record Plan(int crafts, ItemStack[] cells, List<Take> takes) {}

    private record Allocation(ItemStack proto, List<Take> takes) {}

    private static final int MAX_CRAFTS = 64;

    // ------------------------------------------------------------------ matching

    static boolean matches(Catalog cat, String ref, ItemStack s) {
        if (s == null || s.isEmpty() || Icons.isUi(s)) return false;
        if (ref.startsWith("backpack:")) return ref.substring(9).equals(string(s, "backpack"));
        if (ref.startsWith("upgrade:")) return ref.substring(8).equals(string(s, "backpack_upgrade"));
        String id = ItemModule.idOf(s);
        if (ref.startsWith("eventyr:")) return ref.substring(8).equals(id);
        if (ref.startsWith("fishing:") || ref.startsWith("meal:")) return id != null && ref.equals(cat.canon(id));
        if (dk.ondskabensherre.eventyr.recipe.RecipeModule.isEventyr(s)) return false;
        if (ref.startsWith("#")) {
            Entry tag = cat.find(ref);
            return tag != null && tag.members.contains(s.getType());
        }
        return ref.equals(s.getType().getKey().toString());
    }

    private static String string(ItemStack s, String key) {
        return s.hasItemMeta() ? s.getPersistentDataContainer().get(Keys.key(key), PersistentDataType.STRING) : null;
    }

    /** How many of the item (any of the alternatives) the player carries in the main inventory and hotbar. */
    static int count(Catalog cat, Player p, List<String> alts) {
        int total = 0;
        for (ItemStack s : p.getInventory().getStorageContents()) {
            if (s == null || s.isEmpty()) continue;
            for (String a : alts) {
                if (matches(cat, a, s)) {
                    total += s.getAmount();
                    break;
                }
            }
        }
        return total;
    }

    // ------------------------------------------------------------------ planning

    private static int[] order(Catalog cat, Recipe r) {
        List<Integer> cells = new ArrayList<>();
        for (int i = 0; i < 9; i++) if (r.cells[i / 3][i % 3] != null) cells.add(i);
        cells.sort(Comparator.comparingInt((Integer i) -> Icons.variants(cat, r.cells[i / 3][i % 3])));
        return cells.stream().mapToInt(Integer::intValue).toArray();
    }

    /** A plan to fill {@code crafts} crafts, or null if the inventory cannot cover it. */
    static Plan plan(Catalog cat, Player p, Recipe r, int crafts) {
        ItemStack[] inv = p.getInventory().getStorageContents();
        int[] avail = new int[inv.length];
        for (int i = 0; i < inv.length; i++) avail[i] = inv[i] == null || inv[i].isEmpty() ? 0 : inv[i].getAmount();
        ItemStack[] cells = new ItemStack[9];
        List<Take> takes = new ArrayList<>();
        for (int idx : order(cat, r)) {
            Allocation a = allocate(cat, r.cells[idx / 3][idx % 3], crafts, inv, avail);
            if (a == null) return null;
            ItemStack cell = a.proto.clone();
            cell.setAmount(crafts);
            cells[idx] = cell;
            takes.addAll(a.takes);
        }
        return new Plan(crafts, cells, takes);
    }

    /** The most crafts the inventory covers (up to 64 and the ingredients' stack size), 0 if even one is impossible. */
    static int maxCrafts(Catalog cat, Player p, Recipe r) {
        if (plan(cat, p, r, 1) == null) return 0;
        int lo = 1, hi = MAX_CRAFTS;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (plan(cat, p, r, mid) != null) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /** Reserves {@code n} identical items for one cell from the first group of matching stacks that is big enough. */
    private static Allocation allocate(Catalog cat, List<String> alts, int n, ItemStack[] inv, int[] avail) {
        for (String alt : alts) {
            List<List<Integer>> groups = new ArrayList<>();
            for (int i = 0; i < inv.length; i++) {
                if (avail[i] <= 0 || !matches(cat, alt, inv[i])) continue;
                boolean placed = false;
                for (List<Integer> g : groups) {
                    if (inv[g.getFirst()].isSimilar(inv[i])) {
                        g.add(i);
                        placed = true;
                        break;
                    }
                }
                if (!placed) groups.add(new ArrayList<>(List.of(i)));
            }
            for (List<Integer> g : groups) {
                ItemStack proto = inv[g.getFirst()].asOne();
                if (n > proto.getMaxStackSize()) continue;
                int total = 0;
                for (int slot : g) total += avail[slot];
                if (total < n) continue;
                List<Take> takes = new ArrayList<>();
                int left = n;
                for (int slot : g) {
                    int t = Math.min(avail[slot], left);
                    if (t <= 0) continue;
                    takes.add(new Take(slot, t, proto));
                    avail[slot] -= t;
                    left -= t;
                    if (left == 0) break;
                }
                return new Allocation(proto, takes);
            }
        }
        return null;
    }

    /** What is missing for one craft, e.g. "2x Hollow Silk". Empty when nothing is. */
    static List<String> missing(Catalog cat, Player p, Recipe r) {
        ItemStack[] inv = p.getInventory().getStorageContents();
        int[] avail = new int[inv.length];
        for (int i = 0; i < inv.length; i++) avail[i] = inv[i] == null || inv[i].isEmpty() ? 0 : inv[i].getAmount();
        Map<String, Integer> lacking = new LinkedHashMap<>();
        for (int idx : order(cat, r)) {
            List<String> alts = r.cells[idx / 3][idx % 3];
            if (allocate(cat, alts, 1, inv, avail) == null) lacking.merge(label(cat, alts), 1, Integer::sum);
        }
        List<String> out = new ArrayList<>();
        lacking.forEach((name, n) -> out.add(n + "x " + name));
        return out;
    }

    private static String label(Catalog cat, List<String> alts) {
        List<String> names = new ArrayList<>();
        for (String a : alts) {
            Entry e = cat.find(a);
            names.add(e == null ? a : e.name);
            if (names.size() == 3) break;
        }
        return String.join(" / ", names) + (alts.size() > 3 ? " / ..." : "");
    }

    // ------------------------------------------------------------------ doing it

    /**
     * Opens a crafting table and fills it from the player's inventory.
     * @return true if the grid was filled; on false the inventory is exactly as before (the player has been told why)
     */
    static boolean fill(Plugin plugin, Catalog cat, Player p, Recipe r, boolean many, Location table) {
        if (!r.fillable()) return false;
        if (p.getGameMode() == GameMode.SPECTATOR) {
            tell(p, "Spectators cannot craft.");
            return false;
        }
        int n = many ? maxCrafts(cat, p, r) : 1;
        Plan plan = n > 0 ? plan(cat, p, r, n) : null;
        if (plan == null) {
            List<String> lacking = missing(cat, p, r);
            tell(p, lacking.isEmpty() ? "You cannot fill this recipe right now." : "Missing: " + String.join(", ", lacking));
            return false;
        }
        InventoryView view = p.openWorkbench(table, true);
        if (view == null || !(view.getTopInventory() instanceof CraftingInventory grid)) {
            tell(p, "Could not open a crafting table.");
            return false;
        }
        PlayerInventory inv = p.getInventory();
        if (!stillThere(inv, plan)) {
            p.closeInventory();
            tell(p, "Your inventory changed, try again.");
            return false;
        }
        List<Take> removed = new ArrayList<>();
        try {
            for (Take t : plan.takes) {
                ItemStack cur = inv.getItem(t.slot);
                int left = cur.getAmount() - t.amount;
                if (left <= 0) {
                    inv.setItem(t.slot, null);
                } else {
                    ItemStack rest = cur.clone();
                    rest.setAmount(left);
                    inv.setItem(t.slot, rest);
                }
                removed.add(t);
            }
            for (int i = 0; i < 9; i++) if (plan.cells[i] != null) grid.setItem(i + 1, plan.cells[i].clone());
            for (int i = 0; i < 9; i++) {
                ItemStack want = plan.cells[i];
                ItemStack got = grid.getItem(i + 1);
                boolean ok = want == null ? got == null || got.isEmpty()
                        : got != null && got.getAmount() == want.getAmount() && got.isSimilar(want);
                if (!ok) throw new IllegalStateException("crafting grid cell " + i + " did not take the items");
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Recipe browser: fill failed, giving the items back: " + e.getMessage());
            rollback(p, grid, removed);
            tell(p, "Something went wrong, your items were given back.");
            return false;
        }
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.2f);
        p.sendActionBar(Component.text("Crafting grid filled" + (n > 1 ? " for " + n + " crafts" : ""), NamedTextColor.GREEN));
        int first = 0;
        while (first < 9 && plan.cells[first] == null) first++;
        int touch = first + 1;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.Filler").runTask(plugin, () -> {
            if (p.isOnline() && p.getOpenInventory().getTopInventory() == grid) {
                grid.setItem(touch, grid.getItem(touch));
                p.updateInventory();
            }
        });
        return true;
    }

    /** Every taken slot must still hold enough of the same item. */
    private static boolean stillThere(PlayerInventory inv, Plan plan) {
        Map<Integer, Integer> need = new HashMap<>();
        for (Take t : plan.takes) need.merge(t.slot, t.amount, Integer::sum);
        for (Take t : plan.takes) {
            ItemStack cur = inv.getItem(t.slot);
            if (cur == null || cur.isEmpty() || !cur.isSimilar(t.proto) || cur.getAmount() < need.get(t.slot)) return false;
        }
        return true;
    }

    private static void rollback(Player p, CraftingInventory grid, List<Take> removed) {
        for (int i = 1; i <= 9; i++) {
            try {
                grid.setItem(i, null);
            } catch (RuntimeException ignored) {
                // the grid is gone with the window; the items then come back through the normal close
            }
        }
        for (Take t : removed) {
            ItemStack back = t.proto.clone();
            back.setAmount(t.amount);
            for (ItemStack left : p.getInventory().addItem(back).values()) p.getWorld().dropItem(p.getLocation(), left);
        }
    }

    static void tell(Player p, String message) {
        p.sendMessage(Component.text(message, NamedTextColor.RED));
        p.sendActionBar(Component.text(message, NamedTextColor.RED));
    }
}
