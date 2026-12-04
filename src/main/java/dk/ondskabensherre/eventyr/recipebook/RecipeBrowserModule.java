package dk.ondskabensherre.eventyr.recipebook;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A JEI-style recipe browser in a chest GUI: every Eventyr item, material, backpack, fish, meal and enchantment with
 * its recipe, where it drops and what uses it, plus a button that moves the ingredients into a crafting table.
 *
 * Opened with sneak + right-click on a crafting table (with no placeable block in either hand), {@code /recipes [words]}
 * or {@code /recipes show <item>}. The window is only a picture: every click is cancelled, the items on it are
 * look-alikes without a real item id, and anything that still got out is swept from the player's inventory.
 */
public final class RecipeBrowserModule implements Module, Listener {

    private final Map<UUID, BrowserView> views = new HashMap<>();
    private Eventyr plugin;
    private BukkitTask ticker;
    private BukkitTask warmer;

    public static RecipeBrowserModule get() {
        return Eventyr.get().module(RecipeBrowserModule.class);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        plugin = Eventyr.get();
        ticker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTaskTimer(plugin, this::tick, 20L, 20L);
        CommandHub.register(tree(), "Browse every item, its recipe and where to find it");
        warm();
    }

    @Override
    public void disable() {
        if (ticker != null) ticker.cancel();
        if (warmer != null) warmer.cancel();
        for (BrowserView v : List.copyOf(views.values())) {
            Player p = Bukkit.getPlayer(v.player);
            if (p == null) continue;
            if (v.anvilTop != null) v.anvilTop.clear();
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top == v.inventory || top.equals(v.anvilTop)) p.closeInventory();
            Icons.scrub(p);
        }
        views.clear();
        Catalog.clear();
    }

    @Override
    public void reload() {
        Catalog.clear();
        warm();
        for (BrowserView v : views.values()) v.render();
    }

    /** Builds the index shortly after start, then the item icons a few per tick, so the first open is instant. */
    private void warm() {
        if (warmer != null) warmer.cancel();
        warmer = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTaskLater(plugin, () -> {
            Iterator<Entry> it = Catalog.get().browsable.iterator();
            warmer = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTaskTimer(plugin, () -> {
                long deadline = System.nanoTime() + 2_000_000L;
                for (int i = 0; i < 30 && it.hasNext(); i++) {
                    try {
                        Icons.icon(it.next());
                    } catch (RuntimeException ignored) {
                        // a broken item shows as a barrier when it is first opened
                    }
                    // Paper item/component creation stays on the main thread. One slow icon may
                    // exceed the budget; always make at least one step before yielding.
                    if (System.nanoTime() >= deadline) break;
                }
                if (!it.hasNext()) warmer.cancel();
            }, 1L, 1L);
        }, 60L);
    }

    private void tick() {
        for (BrowserView v : views.values()) v.cycle();
    }

    // ------------------------------------------------------------------ public API

    /** Opens the browser on the category list. */
    public void open(Player p) {
        launch(p, null).render();
        views.get(p.getUniqueId()).open(p);
    }

    /** Opens the browser showing the results of a search. */
    public void openSearch(Player p, String query) {
        BrowserView v = launch(p, null);
        v.state.query = query == null ? "" : query.trim();
        v.render();
        v.open(p);
    }

    /** Opens the recipe view of an item reference ("eventyr:x", "minecraft:x", an item name). False if nothing matches. */
    public boolean show(Player p, String what, boolean uses) {
        Entry e = resolve(what);
        if (e == null) return false;
        BrowserView v = launch(p, null);
        v.state.mode = uses ? BrowserView.Mode.USED : BrowserView.Mode.RECIPE;
        v.state.ref = e.ref;
        v.render();
        v.open(p);
        return true;
    }

    private Entry resolve(String what) {
        Catalog cat = Catalog.get();
        Entry e = cat.find(what);
        if (e != null) return e;
        String n = what.trim().toLowerCase(Locale.ROOT);
        for (Entry x : cat.browsable) if (x.name.toLowerCase(Locale.ROOT).equals(n) || x.id().equals(n)) return x;
        return null;
    }

    private BrowserView launch(Player p, Location table) {
        BrowserView old = views.get(p.getUniqueId());
        if (old != null) old.transition = true;
        BrowserView v = new BrowserView(this, p, table);
        views.put(p.getUniqueId(), v);
        return v;
    }

    // ------------------------------------------------------------------ actions from the window

    /** Admins only: hand over a real copy of the item. Mythics are never handed out: there is only one of each. */
    void give(Player p, Entry e, boolean stack) {
        if (!p.hasPermission("eventyr.admin")) return;
        ItemStack item = null;
        if (e.kind == Entry.Kind.ITEM || e.kind == Entry.Kind.MATERIAL) {
            if (e.rarityRank == Items.rank("mythic")) {
                p.sendMessage(Component.text(e.name + " exists only once in the world, so it cannot be handed out from here.", NamedTextColor.RED));
                return;
            }
            item = ItemModule.get().create(e.id(), stack ? 64 : 1);
        } else if (e.kind == Entry.Kind.VANILLA) {
            Material m = Material.matchMaterial(e.ref);
            if (m != null) item = new ItemStack(m, stack ? m.getMaxStackSize() : 1);
        }
        if (item == null) {
            p.sendMessage(Component.text("This one is created by its own module, see /fish give or /backpack give.", NamedTextColor.RED));
            return;
        }
        int amount = item.getAmount();
        if (!p.getInventory().addItem(item).isEmpty()) {
            p.sendMessage(Component.text("Your inventory is full.", NamedTextColor.RED));
            return;
        }
        p.sendMessage(Component.text("Gave you " + amount + " x " + e.name + ".", NamedTextColor.GREEN));
        plugin.getLogger().info(p.getName() + " took " + amount + " x " + e.ref + " from the recipe browser");
    }

    /** Fills a crafting table from the player's inventory; runs next tick, outside the click. */
    void fill(BrowserView v, Recipe r, boolean many) {
        Player p = Bukkit.getPlayer(v.player);
        if (p == null) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> {
            if (p.isOnline()) Filler.fill(plugin, Catalog.get(), p, r, many, v.table);
        });
    }

    /** Swaps the window for an anvil whose rename box is the search field. */
    void beginSearch(BrowserView v) {
        Player p = Bukkit.getPlayer(v.player);
        if (p == null) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> {
            if (!p.isOnline() || views.get(v.player) != v) return;
            v.transition = true;
            InventoryView av = p.openAnvil(null, true);
            if (av == null || !(av.getTopInventory() instanceof AnvilInventory anvil)) {
                v.transition = false;
                return;
            }
            v.anvilTop = anvil;
            v.submitted = false;
            ItemStack paper = Icons.ui(Material.PAPER, "Search", Icons.GOLD, List.of(
                    Icons.line("Type what you look for in the box above,", Icons.GREY),
                    Icons.line("then click the result on the right.", Icons.GREY),
                    Icons.line("Press Escape to go back.", Icons.DARK)));
            paper.setData(DataComponentTypes.CUSTOM_NAME, Component.text(v.state.query.isEmpty() ? " " : v.state.query));
            anvil.setItem(0, paper);
        });
    }

    // ------------------------------------------------------------------ commands

    private LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("recipes")
                .executes(ctx -> player(ctx, p -> open(p)))
                .then(Commands.literal("show")
                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> {
                                    String typed = b.getRemainingLowerCase();
                                    for (String ref : Catalog.get().refs()) if (ref.startsWith(typed)) b.suggest(ref);
                                    return b.buildFuture();
                                })
                                .executes(ctx -> player(ctx, p -> lookup(p, StringArgumentType.getString(ctx, "item"), false)))))
                .then(Commands.literal("uses")
                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> {
                                    String typed = b.getRemainingLowerCase();
                                    for (String ref : Catalog.get().refs()) if (ref.startsWith(typed)) b.suggest(ref);
                                    return b.buildFuture();
                                })
                                .executes(ctx -> player(ctx, p -> lookup(p, StringArgumentType.getString(ctx, "item"), true)))))
                .then(Commands.argument("search", StringArgumentType.greedyString())
                        .executes(ctx -> player(ctx, p -> openSearch(p, StringArgumentType.getString(ctx, "search")))));
    }

    private void lookup(Player p, String what, boolean uses) {
        if (!show(p, what, uses)) openSearch(p, what);
    }

    private static int player(CommandContext<CommandSourceStack> ctx, java.util.function.Consumer<Player> action) {
        if (!(ctx.getSource().getSender() instanceof Player p)) {
            ctx.getSource().getSender().sendMessage(Component.text("Only players can open the recipe browser.", NamedTextColor.RED));
            return 0;
        }
        action.accept(p);
        return 1;
    }

    // ------------------------------------------------------------------ opening from a crafting table

    /**
     * A world station (LOWEST): sneak + right-click a crafting table. A block in either hand is placed instead, and a
     * held item with its own sneak use (an ability, a mythic) keeps it; a plain right-click is the vanilla table.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTable(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        if (e.getClickedBlock().getType() != Material.CRAFTING_TABLE) return;
        Player p = e.getPlayer();
        if (!p.isSneaking() || placesBlock(p.getInventory().getItemInMainHand()) || placesBlock(p.getInventory().getItemInOffHand())) return;
        if (Input.skip(p) || Input.sneakUse(p)) return;
        Input.claim(p);
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);
        BrowserView v = launch(p, e.getClickedBlock().getLocation());
        v.render();
        v.open(p);
    }

    /** Sneaking next to a table with a block in hand is how you build, so that stays untouched. */
    private static boolean placesBlock(ItemStack s) {
        return s != null && !s.isEmpty() && s.getType().isBlock();
    }

    // ------------------------------------------------------------------ nothing leaves the window

    private BrowserView viewOf(InventoryView view) {
        return view.getTopInventory().getHolder(false) instanceof BrowserView v ? v : null;
    }

    private BrowserView anvilOf(Player p, Inventory top) {
        BrowserView v = views.get(p.getUniqueId());
        return v != null && v.anvilTop != null && v.anvilTop.equals(top) ? v : null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        BrowserView v = viewOf(e.getView());
        if (v != null) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory()) v.click(e.getRawSlot(), e.getClick());
            return;
        }
        BrowserView search = anvilOf(p, e.getView().getTopInventory());
        if (search != null) {
            e.setCancelled(true);
            if (e.getRawSlot() == 2 && !search.submitted && e.getView() instanceof AnvilView av) submit(search, p, av.getRenameText());
            return;
        }
        if (Icons.isUi(e.getCurrentItem()) || Icons.isUi(e.getCursor())) {
            e.setCancelled(true);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> Icons.scrub(p));
        }
    }

    private void submit(BrowserView v, Player p, String text) {
        v.submitted = true;
        String query = text == null ? "" : text.trim();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> {
            if (!p.isOnline() || views.get(p.getUniqueId()) != v) return;
            v.state.query = query;
            v.state.type = "";
            v.state.mode = BrowserView.Mode.BROWSE;
            v.state.page = 0;
            v.render();
            v.open(p);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (viewOf(e.getView()) != null || anvilOf(p, e.getView().getTopInventory()) != null
                || Icons.isUi(e.getOldCursor())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCreative(InventoryCreativeEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (viewOf(e.getView()) != null || anvilOf(p, e.getView().getTopInventory()) != null
                || Icons.isUi(e.getCursor()) || Icons.isUi(e.getCurrentItem())) {
            e.setCancelled(true);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> Icons.scrub(p));
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        UUID id = p.getUniqueId();
        BrowserView mine = views.get(id);
        if (mine != null && mine.anvilTop != null && mine.anvilTop.equals(e.getInventory())) {
            e.getInventory().clear();
            mine.anvilTop = null;
            boolean submitted = mine.submitted;
            mine.submitted = false;
            if (e.getReason() == InventoryCloseEvent.Reason.PLAYER && !submitted) {
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> {
                    if (p.isOnline() && views.get(id) == mine) mine.open(p);
                });
            }
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> Icons.scrub(p));
            return;
        }
        if (e.getInventory().getHolder(false) instanceof BrowserView v) {
            if (v.transition) {
                v.transition = false;
                return;
            }
            if (views.get(id) == v) views.remove(id);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.RecipeBrowserModule").runTask(plugin, () -> Icons.scrub(p));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        BrowserView v = views.remove(e.getPlayer().getUniqueId());
        if (v != null && v.anvilTop != null) v.anvilTop.clear();
        Icons.scrub(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Icons.scrub(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (Icons.isUi(e.getItemDrop().getItemStack())) {
            e.getItemDrop().remove();
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (Icons.isUi(e.getItem().getItemStack())) {
            e.getItem().remove();
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ the search anvil

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnvil(PrepareAnvilEvent e) {
        if (!(e.getView().getPlayer() instanceof Player p) || anvilOf(p, e.getView().getTopInventory()) == null) return;
        String text = e.getView().getRenameText();
        text = text == null ? "" : text.trim();
        e.setResult(Icons.ui(Material.NAME_TAG, text.isEmpty() ? "Show everything" : "Search: " + text, Icons.GREEN,
                List.of(Icons.line("Click to search.", Icons.GREY))));
        e.getView().setRepairCost(0);
    }
}
