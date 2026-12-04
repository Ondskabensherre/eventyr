package dk.ondskabensherre.eventyr.cooking;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The recipe book: every meal, cheapest first, 45 per page. Dishes the player has cooked show their ingredients; the
 * rest show ??? and a hint. Opened from the pot (with a way back) or by /meal recipes.
 */
final class BookMenu implements InventoryHolder {

    private static final int SIZE = 54;
    private static final int PAGE = 45;
    private static final int PREV = 47;
    private static final int COUNT = 49;
    private static final int NEXT = 51;
    private static final int BACK = 53;

    private final CookingModule module;
    private final Player player;
    private final PotMenu from;
    private final Inventory inv;
    private final List<MealDef> sorted;
    private int page;
    private boolean done;

    BookMenu(CookingModule module, Player player, PotMenu from) {
        this.module = module;
        this.player = player;
        this.from = from;
        this.inv = Bukkit.createInventory(this, SIZE, Component.text("Recipe Book"));
        this.sorted = new ArrayList<>(module.meals().byId.values());
        sorted.sort(Comparator.comparingInt(MealDef::rarityIndex));
        fill();
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    void open() {
        player.openInventory(inv);
    }

    private int pages() {
        return Math.max(1, (sorted.size() + PAGE - 1) / PAGE);
    }

    private void fill() {
        int known = 0;
        for (MealDef d : sorted) if (module.knows(player, d.id)) known++;
        for (int i = 0; i < SIZE; i++) inv.setItem(i, null);
        for (int i = 0; i < PAGE; i++) {
            int idx = page * PAGE + i;
            if (idx >= sorted.size()) break;
            MealDef d = sorted.get(idx);
            inv.setItem(i, module.knows(player, d.id) ? knownEntry(d) : unknownEntry(d));
        }
        for (int i = PAGE; i < SIZE; i++) inv.setItem(i, Gui.filler(Material.BLACK_STAINED_GLASS_PANE));
        inv.setItem(COUNT, Gui.button(Material.WRITABLE_BOOK, Gui.text("Recipes known: " + known + " / " + sorted.size(), Gui.GOLD),
                Gui.lines(Gui.GREY, "Cook a dish once to learn it.", "Page " + (page + 1) + " / " + pages())));
        if (pages() > 1) {
            inv.setItem(PREV, Gui.button(Material.ARROW, Gui.text("Previous page", Gui.GOLD), null));
            inv.setItem(NEXT, Gui.button(Material.ARROW, Gui.text("Next page", Gui.GOLD), null));
        }
        inv.setItem(BACK, Gui.button(Material.BARRIER, Gui.text(from != null ? "Back to the pot" : "Close", Gui.GOLD), null));
    }

    private ItemStack knownEntry(MealDef d) {
        ItemStack s = module.meals().build(d, 0, 1);
        List<Component> lore = new ArrayList<>(s.getData(DataComponentTypes.LORE).lines());
        lore.add(Component.empty());
        lore.add(Gui.text("Recipe", Gui.GOLD));
        for (Ingredients.Req r : d.reqs) {
            lore.add(Gui.text("  ", Gui.GREY).append(Ingredients.describe(r, module.meals().fish).color(Gui.GREY)));
        }
        lore.add(Gui.text("Cooks in " + Math.max(1, d.cook_ticks / 20) + "s, makes " + d.servings, Gui.DARK));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    private ItemStack unknownEntry(MealDef d) {
        List<Component> lore = new ArrayList<>();
        lore.add(Gui.text(dk.ondskabensherre.eventyr.item.ItemModule.cap(d.rarity) + (d.feast ? " feast" : " dish"), Gui.DARK));
        lore.add(Component.empty());
        lore.add(Gui.text("Ingredients: ???", Gui.GREY));
        for (String l : dk.ondskabensherre.eventyr.item.ItemModule.wrap("Hint: " + d.hint, 36)) lore.add(Gui.text(l, Gui.GOLD));
        return Gui.button(Material.GRAY_DYE, Gui.text("???", Meals.color(d.rarity)), lore);
    }

    void click(InventoryClickEvent e) {
        e.setCancelled(true);
        int raw = e.getRawSlot();
        if (raw == BACK) {
            done = true;
            if (from != null) from.reopen();
            else player.closeInventory();
        } else if (raw == NEXT && pages() > 1) {
            page = (page + 1) % pages();
            fill();
        } else if (raw == PREV && pages() > 1) {
            page = (page + pages() - 1) % pages();
            fill();
        }
    }

    /** Called when the book closes by itself (ESC): go back to the pot. */
    void closed() {
        if (done) return;
        done = true;
        if (from != null) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.BookMenu").runTask(module.plugin(), from::reopen);
    }
}
