package dk.ondskabensherre.eventyr.cooking;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The Cooking Pot screen of one player: six free ingredient slots, a preview of what they would make, a COOK button,
 * the result slot and a progress bar. Nothing is stored in the pot: closing returns every item, and a dish that is
 * not taken is handed over too.
 */
final class PotMenu implements InventoryHolder {

    static final int SIZE = 36;
    static final int[] ING = {10, 11, 12, 19, 20, 21};
    static final int COOK = 14;
    static final int RESULT = 16;
    static final int PREVIEW = 23;
    static final int BOOK = 25;
    static final int INFO = 4;
    static final int BAR = 27;
    private static final Set<InventoryAction> RESULT_TAKE = Set.of(InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF,
            InventoryAction.PICKUP_SOME, InventoryAction.PICKUP_ONE, InventoryAction.MOVE_TO_OTHER_INVENTORY,
            InventoryAction.DROP_ALL_SLOT, InventoryAction.DROP_ONE_SLOT);

    private final CookingModule module;
    private final Player player;
    private final Block pot;
    private final Inventory inv;
    private boolean cooking;
    private boolean closed;
    private boolean suspended;
    private int progress;
    private int total;
    private Meals.Match pending;
    private BukkitTask task;

    PotMenu(CookingModule module, Player player, Block pot) {
        this.module = module;
        this.player = player;
        this.pot = pot;
        this.inv = Bukkit.createInventory(this, SIZE, Component.text("Cooking Pot"));
        for (int i = 0; i < SIZE; i++) inv.setItem(i, Gui.filler(i >= BAR ? Material.GRAY_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE));
        for (int s : ING) inv.setItem(s, null);
        inv.setItem(RESULT, null);
        inv.setItem(BOOK, Gui.button(Material.BOOK, Gui.text("Recipe book", Gui.GOLD),
                Gui.lines(Gui.GREY, "Every dish you know, and hints", "for the ones you do not.")));
        inv.setItem(INFO, Gui.button(Material.CAMPFIRE, Gui.text("Cooking Pot", Gui.GOLD), Gui.lines(Gui.GREY,
                "Put the ingredients in the six slots.", "Every item you add has to belong", "to the dish, or nothing is cooked.")));
        refresh();
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    Player player() {
        return player;
    }

    Block pot() {
        return pot;
    }

    void open() {
        player.openInventory(inv);
        player.playSound(pot.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_CAMPFIRE_CRACKLE, 0.6f, 1f);
    }

    private ItemStack[] ingredients() {
        ItemStack[] out = new ItemStack[ING.length];
        for (int i = 0; i < ING.length; i++) out[i] = inv.getItem(ING[i]);
        return out;
    }

    private boolean resultTaken() {
        return !Ingredients.filled(inv.getItem(RESULT));
    }

    // ------------------------------------------------------------------ preview / buttons

    /** Updates the preview and COOK button from the slot contents. */
    void refresh() {
        if (closed) return;
        ItemStack[] slots = ingredients();
        Meals meals = module.meals();
        boolean any = false;
        for (ItemStack s : slots) any |= Ingredients.filled(s);
        Meals.Match m = any ? meals.match(slots) : null;
        ItemStack preview;
        ItemStack cook;
        if (cooking) {
            preview = Gui.button(Material.CAMPFIRE, Gui.text("Simmering...", Gui.GOLD), Gui.lines(Gui.GREY, "Keep the lid on."));
            cook = Gui.button(Material.CAMPFIRE, Gui.text("Cooking...", Gui.GOLD), null);
        } else if (m != null) {
            boolean known = module.knows(player, m.def().id);
            if (known) {
                preview = meals.build(m.def(), m.quality(), 1);
                List<Component> lore = new ArrayList<>(preview.getData(DataComponentTypes.LORE).lines());
                lore.add(Component.empty());
                lore.add(Gui.text("Makes " + m.def().servings + " serving" + (m.def().servings == 1 ? "" : "s"), Gui.GREEN));
                preview.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
            } else {
                preview = Gui.button(Material.KNOWLEDGE_BOOK, Gui.text("??? A new recipe", Meals.color(m.def().rarity)), Gui.lines(Gui.GREY,
                        "You have never cooked this.", "It feels like a " + m.def().rarity + " dish.", "Cook it to learn the recipe."));
            }
            if (!resultTaken()) {
                cook = Gui.button(Material.BARRIER, Gui.text("Take the finished dish first", Gui.RED), null);
            } else {
                cook = Gui.button(Material.CAMPFIRE, Gui.text("Cook!", Gui.GREEN),
                        Gui.lines(Gui.GREY, "Takes " + Math.max(1, m.def().cook_ticks / 20) + " seconds."));
            }
        } else if (!any) {
            preview = Gui.button(Material.PAPER, Gui.text("Nothing in the pot", Gui.GREY),
                    Gui.lines(Gui.DARK, "Try fish, meat, roots, mushrooms,", "berries and what monsters drop."));
            cook = Gui.button(Material.BARRIER, Gui.text("Add ingredients", Gui.GREY), null);
        } else {
            int promising = meals.promising(slots);
            List<Component> lore = promising > 0
                    ? Gui.lines(Gui.GOLD, "Promising: " + promising + (promising == 1 ? " dish starts" : " dishes start") + " like this.",
                            "Add or swap an ingredient.")
                    : Gui.lines(Gui.DARK, "Nothing is cooked from this mix.");
            preview = Gui.button(promising > 0 ? Material.PAPER : Material.STRUCTURE_VOID,
                    Gui.text(promising > 0 ? "Not quite yet" : "That is not a dish", promising > 0 ? Gui.GOLD : Gui.RED), lore);
            cook = Gui.button(Material.BARRIER, Gui.text("These do not make a dish", Gui.RED), null);
        }
        inv.setItem(PREVIEW, preview);
        inv.setItem(COOK, cook);
        if (!cooking) drawBar(0);
    }

    private void drawBar(int cells) {
        for (int i = 0; i < 9; i++) {
            inv.setItem(BAR + i, Gui.filler(i < cells ? Material.ORANGE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE));
        }
    }

    // ------------------------------------------------------------------ clicks

    void click(InventoryClickEvent e) {
        int raw = e.getRawSlot();
        InventoryAction action = e.getAction();
        if (action == InventoryAction.COLLECT_TO_CURSOR) {
            e.setCancelled(true);
            return;
        }
        if (raw >= SIZE) {
            if (action == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
                e.setCancelled(true);
                if (cooking) return;
                ItemStack from = e.getCurrentItem();
                if (!Ingredients.filled(from)) return;
                ItemStack left = insert(from.clone());
                from.setAmount(left == null ? 0 : left.getAmount());
                e.setCurrentItem(from.getAmount() <= 0 ? null : from);
                later();
            }
            return;
        }
        if (isIngredient(raw)) {
            if (cooking) e.setCancelled(true);
            else later();
            return;
        }
        e.setCancelled(true);
        if (raw == COOK) startCooking();
        else if (raw == BOOK) {
            if (!cooking) module.openBook(player, this);
        } else if (raw == RESULT && !resultTaken() && RESULT_TAKE.contains(action) && !Ingredients.filled(e.getCursor())) {
            e.setCancelled(false);
            later();
        }
    }

    void drag(InventoryDragEvent e) {
        for (int raw : e.getRawSlots()) {
            if (raw < SIZE && (cooking || !isIngredient(raw))) {
                e.setCancelled(true);
                return;
            }
        }
        later();
    }

    private static boolean isIngredient(int raw) {
        for (int s : ING) if (s == raw) return true;
        return false;
    }

    private void later() {
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.PotMenu").runTask(module.plugin(), this::refresh);
    }

    /** Puts a stack into the ingredient slots (merging first); returns what did not fit. */
    private ItemStack insert(ItemStack stack) {
        for (int s : ING) {
            ItemStack cur = inv.getItem(s);
            if (!Ingredients.filled(cur) || !cur.isSimilar(stack)) continue;
            int room = cur.getMaxStackSize() - cur.getAmount();
            int move = Math.min(room, stack.getAmount());
            if (move <= 0) continue;
            cur.setAmount(cur.getAmount() + move);
            stack.setAmount(stack.getAmount() - move);
            if (stack.getAmount() <= 0) return null;
        }
        for (int s : ING) {
            if (Ingredients.filled(inv.getItem(s))) continue;
            inv.setItem(s, stack);
            return null;
        }
        return stack;
    }

    // ------------------------------------------------------------------ cooking

    private void startCooking() {
        if (cooking || closed || !resultTaken()) return;
        if (!module.pots().lit(pot)) {
            player.sendActionBar(Component.text("The fire under the pot has gone out.", NamedTextColor.RED));
            player.closeInventory();
            return;
        }
        ItemStack[] slots = ingredients();
        Meals.Match m = module.meals().match(slots);
        if (m == null) return;
        pending = m;
        cooking = true;
        progress = 0;
        total = Math.max(20, m.def().cook_ticks);
        refresh();
        player.playSound(pot.getLocation().add(0.5, 0.5, 0.5), Sound.ITEM_BUCKET_EMPTY, 0.5f, 1.4f);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.PotMenu").runTaskTimer(module.plugin(), this::step, 2L, 2L);
    }

    private void step() {
        if (closed || !player.isOnline() || !module.pots().isPot(pot) || !module.pots().lit(pot)) {
            abort("The pot lost its fire.");
            return;
        }
        progress += 2;
        drawBar(Math.min(9, progress * 9 / total));
        Location c = pot.getLocation().add(0.5, 0.85, 0.5);
        c.getWorld().spawnParticle(Particle.BUBBLE_POP, c, 3, 0.2, 0.05, 0.2, 0.01);
        if (progress % 8 == 0) c.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, c.clone().add(0, 0.3, 0), 0, 0, 0.06, 0, 1);
        if (progress % 10 == 0) c.getWorld().playSound(c, Sound.BLOCK_LAVA_POP, 0.35f, 1.5f + (progress % 20) * 0.01f);
        if (progress % 24 == 0) module.pots().pulse(pot);
        if (progress >= total) finish();
    }

    private void finish() {
        stopTask();
        ItemStack[] slots = ingredients();
        Meals.Match m = module.meals().match(slots);
        cooking = false;
        if (m == null || m.def() != pending.def()) {
            pending = null;
            player.sendActionBar(Component.text("The ingredients changed; nothing was cooked.", NamedTextColor.RED));
            refresh();
            return;
        }
        pending = null;
        List<ItemStack> empties = new ArrayList<>();
        for (int i = 0; i < ING.length; i++) {
            ItemStack s = slots[i];
            if (!Ingredients.filled(s) || m.used()[i] == 0) continue;
            Material back = CookingModule.container(s.getType());
            if (back != null) empties.add(ItemStack.of(back, m.used()[i]));
            s.setAmount(s.getAmount() - m.used()[i]);
            inv.setItem(ING[i], s.getAmount() <= 0 ? null : s);
        }
        Gui.give(player, empties.toArray(new ItemStack[0]));
        ItemStack dish = module.meals().build(m.def(), m.quality(), m.def().servings);
        inv.setItem(RESULT, dish);
        boolean fresh = module.learn(player, m.def());
        module.pots().reveal(pot, module.meals().build(m.def(), m.quality(), 1));
        drawBar(9);
        Location c = pot.getLocation().add(0.5, 1.0, 0.5);
        c.getWorld().playSound(c, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.7f);
        c.getWorld().playSound(c, Sound.BLOCK_BREWING_STAND_BREW, 0.8f, 1.2f);
        c.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, c, 10, 0.3, 0.2, 0.3, 0);
        if (fresh) {
            player.showTitle(Title.title(Component.text("New recipe!", Gui.GOLD), Component.text(m.def().name, Meals.color(m.def().rarity)),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1800), Duration.ofMillis(500))));
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
        } else if (m.quality() > 0) {
            player.sendActionBar(Component.text("Superb! +" + Math.round(m.quality() * 100) + "% buff duration", NamedTextColor.YELLOW));
        }
        refresh();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.PotMenu").runTaskLater(module.plugin(), () -> { if (!closed) drawBar(0); }, 30L);
    }

    private void abort(String why) {
        stopTask();
        cooking = false;
        pending = null;
        if (player.isOnline()) player.sendActionBar(Component.text(why, NamedTextColor.RED));
        if (player.isOnline() && !closed) player.closeInventory();
        else close();
    }

    private void stopTask() {
        if (task != null) task.cancel();
        task = null;
    }

    /** Hands everything back and stops cooking; safe to call twice. */
    void close() {
        if (closed) return;
        closed = true;
        stopTask();
        List<ItemStack> back = new ArrayList<>();
        for (int s : ING) {
            ItemStack it = inv.getItem(s);
            if (Ingredients.filled(it)) back.add(it);
            inv.setItem(s, null);
        }
        ItemStack dish = inv.getItem(RESULT);
        if (Ingredients.filled(dish)) back.add(dish);
        inv.setItem(RESULT, null);
        if (player.isOnline()) Gui.give(player, back.toArray(new ItemStack[0]));
        else for (ItemStack it : back) pot.getWorld().dropItemNaturally(pot.getLocation().add(0.5, 1, 0.5), it);
        module.forget(this);
    }

    /** The recipe book is about to replace this screen: keep the contents until it hands back. */
    void suspend() {
        suspended = true;
    }

    boolean suspended() {
        return suspended;
    }

    /** Re-opens this screen after the recipe book. */
    void reopen() {
        suspended = false;
        if (!closed) player.openInventory(inv);
    }
}
