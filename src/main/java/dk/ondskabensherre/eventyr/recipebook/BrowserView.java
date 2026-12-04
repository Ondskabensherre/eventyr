package dk.ondskabensherre.eventyr.recipebook;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * One player's recipe browser: a 54-slot window that is only ever a picture. Every click is cancelled by the module
 * and routed to the handler registered for that slot while drawing; nothing in here can be taken out.
 *
 * Layout. Browse: tabs on the top row, 36 items, controls on the bottom row. Recipe: the item on top, the 3x3 grid,
 * result, station and fill button on the left, "found in" on the right, "used in" underneath. Used/Found: full pages.
 */
final class BrowserView implements InventoryHolder {

    enum Mode { BROWSE, RECIPE, USED, FOUND }

    private record Tab(String name, Material icon, List<Entry.Cat> subs) {}

    private interface Click {
        void on(ClickType type);
    }

    /** A row of the used-in list: a recipe result that consumes the item, or a plain use (a boss summon, a quest). */
    private record Use(Entry result, int recipe, Source other) {}

    static final class State {
        Mode mode = Mode.BROWSE;
        int tab;
        final int[] sub = new int[TABS.size()];
        int page;
        int sort;
        int recipe;
        String query = "";
        String type = "";
        String ref = "";

        State copy() {
            State s = new State();
            s.mode = mode; s.tab = tab; s.page = page; s.sort = sort; s.recipe = recipe;
            s.query = query; s.type = type; s.ref = ref;
            System.arraycopy(sub, 0, s.sub, 0, sub.length);
            return s;
        }

        boolean same(State o) {
            return mode == o.mode && tab == o.tab && page == o.page && sort == o.sort && recipe == o.recipe
                    && query.equals(o.query) && type.equals(o.type) && ref.equals(o.ref) && Arrays.equals(sub, o.sub);
        }
    }

    static final List<Tab> TABS = List.of(
            new Tab("Weapons", Material.IRON_SWORD, List.of(Entry.Cat.WEAPONS)),
            new Tab("Tools", Material.IRON_PICKAXE, List.of(Entry.Cat.TOOLS)),
            new Tab("Armor Sets", Material.IRON_CHESTPLATE, List.of(Entry.Cat.ARMOR)),
            new Tab("Accessories & Totems", Material.TOTEM_OF_UNDYING, List.of(Entry.Cat.ACCESSORIES)),
            new Tab("Consumables & Summons", Material.HONEY_BOTTLE, List.of(Entry.Cat.CONSUMABLES)),
            new Tab("Materials", Material.AMETHYST_SHARD, List.of(Entry.Cat.MATERIALS)),
            new Tab("Meals & Fishing", Material.COOKED_SALMON, List.of(Entry.Cat.MEALS, Entry.Cat.FISHING, Entry.Cat.FISH)),
            new Tab("Backpacks & Enchantments", Material.ENCHANTED_BOOK, List.of(Entry.Cat.BACKPACKS, Entry.Cat.ENCHANTS)),
            new Tab("Mythics & Secrets", Material.NETHER_STAR, List.of(Entry.Cat.MYTHICS, Entry.Cat.SECRET)));

    private static final String[] SORTS = {"Tier, then rarity", "Rarity, then tier", "Name (A-Z)"};
    private static final int PER_PAGE = 36;
    private static final int[] GRID = {10, 11, 12, 19, 20, 21, 28, 29, 30};
    private static final int[] FOUND_PREVIEW = {15, 16, 17, 24, 25, 26, 33, 34, 35};
    private static final int[] USED_PREVIEW = {37, 38, 39, 40, 41, 42, 43};
    private static final int MAX_HISTORY = 50;
    private static final int GOLD = Icons.GOLD;
    private static final String INITIAL_TITLE = "Recipes";

    final RecipeBrowserModule module;
    final UUID player;
    final Inventory inventory;
    final State state = new State();
    /** Where the player sneak-clicked a crafting table, if they did; the fill button reuses it. */
    final Location table;
    /** Set while the search anvil is open; null otherwise. */
    Inventory anvilTop;
    /** True while this view is being swapped for another window on purpose (not a real close). */
    boolean transition;
    /** True once a search was chosen in the anvil, so closing it does not bring the old window back. */
    boolean submitted;

    private final Deque<State> history = new ArrayDeque<>();
    private State lastBrowse = new State();
    private final Click[] clicks = new Click[54];
    private int phase;
    private boolean cycling;
    private String shownTitle;
    private Entry shownEntry;
    private Recipe shownRecipe;

    BrowserView(RecipeBrowserModule module, Player p, Location table) {
        this.module = module;
        this.player = p.getUniqueId();
        this.table = table;
        this.shownTitle = INITIAL_TITLE;
        this.inventory = Bukkit.createInventory(this, 54, Component.text(shownTitle));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /** Shows the window, with the title of the page it is on. */
    void open(Player p) {
        p.openInventory(inventory);
        if (!shownTitle.equals(INITIAL_TITLE)) p.getOpenInventory().setTitle(shownTitle);
    }

    private Player me() {
        return Bukkit.getPlayer(player);
    }

    // ------------------------------------------------------------------ navigation

    private void go(java.util.function.Consumer<State> change) {
        State before = state.copy();
        change.accept(state);
        state.page = 0;
        if (before.same(state)) return;
        history.push(before);
        while (history.size() > MAX_HISTORY) history.removeLast();
        render();
    }

    void showSearch(String query) {
        go(s -> {
            s.mode = Mode.BROWSE;
            s.query = query == null ? "" : query.trim();
            s.type = "";
        });
    }

    void showRecipe(String ref) {
        go(s -> {
            s.mode = Mode.RECIPE;
            s.ref = ref;
            s.recipe = 0;
        });
    }

    void showRecipe(String ref, int recipe) {
        go(s -> {
            s.mode = Mode.RECIPE;
            s.ref = ref;
            s.recipe = recipe;
        });
    }

    void showUsed(String ref) {
        go(s -> {
            s.mode = Mode.USED;
            s.ref = ref;
        });
    }

    private void showMode(Mode mode) {
        go(s -> s.mode = mode);
    }

    private void back() {
        Player p = me();
        if (p == null) return;
        if (history.isEmpty()) {
            p.closeInventory();
            return;
        }
        restore(history.pop());
        render();
    }

    private void home() {
        if (state.mode == Mode.BROWSE) return;
        history.push(state.copy());
        while (history.size() > MAX_HISTORY) history.removeLast();
        restore(lastBrowse);
        render();
    }

    private void restore(State from) {
        state.mode = from.mode; state.tab = from.tab; state.page = from.page; state.sort = from.sort;
        state.recipe = from.recipe; state.query = from.query; state.type = from.type; state.ref = from.ref;
        System.arraycopy(from.sub, 0, state.sub, 0, from.sub.length);
    }

    // ------------------------------------------------------------------ clicks

    void click(int slot, ClickType type) {
        if (slot < 0 || slot >= clicks.length || clicks[slot] == null) return;
        Player p = me();
        if (p != null) p.playSound(p.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, org.bukkit.SoundCategory.MASTER, 0.25f, 1.4f);
        clicks[slot].on(type);
    }

    private void set(int slot, ItemStack item, Click click) {
        inventory.setItem(slot, item);
        clicks[slot] = click;
    }

    private void set(int slot, ItemStack item) {
        set(slot, item, null);
    }

    private boolean admin(Player p) {
        return p.hasPermission("eventyr.admin");
    }

    /** What a click on an item does: open it, open its uses, or (admins, shift) hand one over. */
    private Click open(Entry e) {
        return t -> {
            Player p = me();
            if (p == null) return;
            if (t.isShiftClick() && admin(p)) {
                module.give(p, e, t.isRightClick());
            } else if (t.isRightClick()) {
                showUsed(e.ref);
            } else {
                showRecipe(e.ref);
            }
        };
    }

    // ------------------------------------------------------------------ drawing

    void render() {
        Player p = me();
        if (p == null) return;
        Catalog cat = Catalog.get();
        inventory.clear();
        Arrays.fill(clicks, null);
        cycling = false;
        shownEntry = null;
        shownRecipe = null;
        String title;
        if (state.mode == Mode.BROWSE) {
            title = renderBrowse(p, cat);
        } else {
            Entry e = cat.find(state.ref);
            if (e == null) {
                state.mode = Mode.BROWSE;
                title = renderBrowse(p, cat);
            } else if (Icons.locked(p, e)) {
                title = renderLocked(p, e);
            } else {
                title = switch (state.mode) {
                    case RECIPE -> renderRecipe(p, cat, e);
                    case USED -> renderUsed(p, cat, e);
                    default -> renderFound(p, cat, e);
                };
            }
        }
        if (!title.equals(shownTitle)) {
            shownTitle = title;
            if (p.getOpenInventory().getTopInventory() == inventory) p.getOpenInventory().setTitle(title);
        }
    }

    /** Called once a second: rotates the "any of these" ingredients. */
    void cycle() {
        if (!cycling || state.mode != Mode.RECIPE || shownRecipe == null || shownEntry == null) return;
        Player p = me();
        if (p == null || p.getOpenInventory().getTopInventory() != inventory) return;
        phase++;
        drawCells(p, Catalog.get(), shownRecipe);
    }

    private ItemStack filler(Material m) {
        return Icons.filler(m);
    }

    private void fillBottom() {
        for (int i = 45; i < 54; i++) inventory.setItem(i, filler(Material.BLACK_STAINED_GLASS_PANE));
    }

    private void navButtons(Player p, boolean paged, int page, int pages) {
        fillBottom();
        boolean canGoBack = !history.isEmpty();
        set(45, Icons.ui(canGoBack ? Material.ARROW : Material.BARRIER, canGoBack ? "Back" : "Close", canGoBack ? Icons.GREEN : Icons.RED,
                List.of(Icons.line(canGoBack ? "Return to where you were." : "Close the browser.", Icons.GREY))), t -> back());
        set(53, Icons.ui(Material.BARRIER, "Close", Icons.RED, List.of()), t -> p.closeInventory());
        if (paged) {
            if (page > 0) {
                set(46, Icons.ui(Material.SPECTRAL_ARROW, "Previous page", GOLD, List.of(Icons.line("Shift-click: first page", Icons.GREY))), t -> {
                    state.page = t.isShiftClick() ? 0 : page - 1;
                    render();
                });
            }
            if (page + 1 < pages) {
                set(52, Icons.ui(Material.SPECTRAL_ARROW, "Next page", GOLD, List.of(Icons.line("Shift-click: last page", Icons.GREY))), t -> {
                    state.page = t.isShiftClick() ? pages - 1 : page + 1;
                    render();
                });
            }
        }
    }

    // ------------------------------------------------------------------ browse

    private List<Entry.Cat> activeSubs(Catalog cat, Tab tab) {
        List<Entry.Cat> out = new ArrayList<>();
        for (Entry.Cat c : tab.subs) if (!cat.byCat.get(c).isEmpty()) out.add(c);
        return out;
    }

    private Entry.Cat currentCat(Catalog cat) {
        List<Entry.Cat> subs = activeSubs(cat, TABS.get(state.tab));
        return subs.isEmpty() ? null : subs.get(state.sub[state.tab] % subs.size());
    }

    private List<Entry> baseList(Player p, Catalog cat) {
        if (!state.query.isEmpty()) return search(p, cat, state.query);
        Entry.Cat c = currentCat(cat);
        return c == null ? List.of() : cat.byCat.get(c);
    }

    private List<Entry> search(Player p, Catalog cat, String query) {
        String[] tokens = query.toLowerCase(Locale.ROOT).split("\\s+");
        List<Entry> hits = new ArrayList<>();
        for (Entry e : cat.browsable) {
            String text = Icons.locked(p, e) ? "secret ???" : e.name.toLowerCase(Locale.ROOT) + " " + e.search;
            boolean all = true;
            for (String t : tokens) {
                if (!text.contains(t)) {
                    all = false;
                    break;
                }
            }
            if (all) hits.add(e);
        }
        String first = tokens[0];
        hits.sort(Comparator.comparingInt((Entry e) -> {
            String n = Icons.locked(p, e) ? "???" : e.name.toLowerCase(Locale.ROOT);
            return n.startsWith(first) ? 0 : n.contains(first) ? 1 : 2;
        }).thenComparing(Catalog.DEFAULT_ORDER));
        return hits;
    }

    private String renderBrowse(Player p, Catalog cat) {
        List<Entry> base = baseList(p, cat);
        TreeSet<String> types = new TreeSet<>();
        for (Entry e : base) if (!e.type.isEmpty()) types.add(e.type);
        if (!state.type.isEmpty() && !types.contains(state.type)) state.type = "";
        List<Entry> list = new ArrayList<>();
        for (Entry e : base) if (state.type.isEmpty() || state.type.equals(e.type)) list.add(e);
        if (state.query.isEmpty()) {
            if (state.sort == 1) list.sort(Comparator.comparingInt((Entry e) -> e.rarityRank).thenComparingInt(e -> e.tier).thenComparing(e -> e.name));
            else if (state.sort == 2) list.sort(Comparator.comparing((Entry e) -> e.name));
        }
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        state.page = Math.max(0, Math.min(state.page, pages - 1));
        int page = state.page;
        lastBrowse = state.copy();

        for (int i = 0; i < TABS.size(); i++) drawTab(cat, i);

        boolean isAdmin = admin(p);
        for (int i = 0; i < PER_PAGE; i++) {
            int idx = page * PER_PAGE + i;
            if (idx >= list.size()) break;
            Entry e = list.get(idx);
            set(9 + i, Icons.listIcon(e, p, isAdmin), open(e));
        }
        if (list.isEmpty()) {
            boolean searching = !state.query.isEmpty();
            set(22, Icons.ui(Material.BARRIER, searching ? "Nothing matches \"" + state.query + "\"" : "Nothing here yet", Icons.RED, List.of(
                    Icons.line(searching ? "Try a shorter word, or clear the search." : "Content for this section is not loaded.", Icons.GREY))));
        }

        navButtons(p, true, page, pages);
        List<String> typeOptions = new ArrayList<>();
        typeOptions.add("");
        typeOptions.addAll(types);
        if (typeOptions.size() > 2) {
            int at = typeOptions.indexOf(state.type);
            List<Component> lore = new ArrayList<>();
            for (String t : typeOptions) lore.add(Icons.line((t.equals(state.type) ? "> " : "  ") + (t.isEmpty() ? "Everything" : Json.title(t)), t.equals(state.type) ? Icons.GREEN : Icons.GREY));
            lore.add(Component.empty());
            lore.add(Icons.line("Left-click: next type", Icons.KEY));
            lore.add(Icons.line("Right-click: previous type", Icons.KEY));
            set(47, Icons.ui(Material.COMPASS, "Filter: " + (state.type.isEmpty() ? "Everything" : Json.title(state.type)), GOLD, lore), t -> {
                int n = typeOptions.size();
                state.type = typeOptions.get(Math.floorMod(at + (t.isRightClick() ? -1 : 1), n));
                state.page = 0;
                render();
            });
        }
        List<Component> searchLore = new ArrayList<>();
        searchLore.add(Icons.line(state.query.isEmpty() ? "Find items by name, ability, type or element." : "Showing results for \"" + state.query + "\".", Icons.GREY));
        searchLore.add(Component.empty());
        searchLore.add(Icons.line("Left-click: type a search", Icons.KEY));
        searchLore.add(Icons.line("Or use /recipes <words>", Icons.DARK));
        set(48, Icons.ui(Material.NAME_TAG, state.query.isEmpty() ? "Search" : "Search: " + state.query, GOLD, searchLore), t -> module.beginSearch(this));
        set(49, Icons.ui(Material.BOOK, "Page " + (page + 1) + " of " + pages, Icons.WHITE, List.of(
                Icons.line(list.size() + (list.size() == 1 ? " entry" : " entries"), Icons.GREY),
                Icons.line("Click an item for its recipe.", Icons.DARK),
                Icons.line("Right-click it for what it is used in.", Icons.DARK))));
        if (state.query.isEmpty()) {
            List<Component> sortLore = new ArrayList<>();
            for (int i = 0; i < SORTS.length; i++) sortLore.add(Icons.line((i == state.sort ? "> " : "  ") + SORTS[i], i == state.sort ? Icons.GREEN : Icons.GREY));
            sortLore.add(Component.empty());
            sortLore.add(Icons.line("Click: change the order", Icons.KEY));
            set(50, Icons.ui(Material.HOPPER, "Sort: " + SORTS[state.sort], GOLD, sortLore), t -> {
                state.sort = (state.sort + 1) % SORTS.length;
                state.page = 0;
                render();
            });
        }
        if (!state.query.isEmpty()) {
            set(51, Icons.ui(Material.STRUCTURE_VOID, "Clear search", Icons.RED, List.of(Icons.line("Back to the categories.", Icons.GREY))), t -> {
                state.query = "";
                state.type = "";
                state.page = 0;
                render();
            });
        }
        if (!state.query.isEmpty()) return "Recipes - search: " + clip(state.query, 20);
        Entry.Cat c = currentCat(cat);
        return "Recipes - " + (c == null ? TABS.get(state.tab).name : c.label);
    }

    private void drawTab(Catalog cat, int i) {
        Tab tab = TABS.get(i);
        List<Entry.Cat> subs = activeSubs(cat, tab);
        boolean selected = state.query.isEmpty() && state.tab == i;
        int count = 0;
        for (Entry.Cat c : subs) count += cat.byCat.get(c).size();
        List<Component> lore = new ArrayList<>();
        if (subs.isEmpty()) {
            lore.add(Icons.line("Nothing here yet.", Icons.DARK));
        } else if (subs.size() > 1) {
            int cur = state.sub[i] % subs.size();
            for (int k = 0; k < subs.size(); k++) {
                boolean on = selected && k == cur;
                lore.add(Icons.line((on ? "> " : "  ") + subs.get(k).label + " (" + cat.byCat.get(subs.get(k)).size() + ")", on ? Icons.GREEN : Icons.GREY));
            }
            lore.add(Component.empty());
            lore.add(Icons.line(selected ? "Click: next section" : "Click: open", Icons.KEY));
        } else {
            lore.add(Icons.line(count + " entries", Icons.GREY));
            lore.add(Component.empty());
            lore.add(Icons.line(selected ? "You are here" : "Click: open", selected ? Icons.GREEN : Icons.KEY));
        }
        ItemStack icon = Icons.ui(tab.icon, tab.name, selected ? Icons.GREEN : GOLD, lore);
        set(i, selected ? Icons.glowing(icon) : icon, t -> {
            if (state.tab == i && state.query.isEmpty()) {
                if (subs.size() > 1) state.sub[i] = (state.sub[i] + 1) % subs.size();
            } else {
                state.tab = i;
            }
            state.query = "";
            state.type = "";
            state.page = 0;
            render();
        });
    }

    // ------------------------------------------------------------------ recipe view

    private void frame(Entry e) {
        ItemStack pane = filler(Icons.pane(e.rarity));
        for (int i = 0; i < 9; i++) inventory.setItem(i, pane);
        for (int s : new int[]{9, 18, 27}) inventory.setItem(s, pane);
    }

    private String renderLocked(Player p, Entry e) {
        frame(e);
        set(4, Icons.lockedIcon(e));
        set(22, Icons.ui(Material.PAPER, "Not discovered yet", Icons.GREY, List.of(
                Icons.line("Nothing is known about how to get this.", Icons.GREY),
                Icons.line("Do what the hint says, and it is yours.", Icons.DARK))));
        navButtons(p, false, 0, 1);
        set(50, homeButton(), t -> home());
        return "Recipes - ???";
    }

    private ItemStack homeButton() {
        return Icons.ui(Material.CHEST, "All items", GOLD, List.of(Icons.line("Back to the category list.", Icons.GREY)));
    }

    private void entryTabs(int usedCount, int foundCount) {
        set(47, mode(Material.CRAFTING_TABLE, "Recipe", Mode.RECIPE, List.of(Icons.line("The recipe and a short summary.", Icons.GREY))), t -> showMode(Mode.RECIPE));
        set(48, mode(Material.BOOK, "Used in (" + usedCount + ")", Mode.USED, List.of(Icons.line("Every recipe and use that needs it.", Icons.GREY))), t -> showMode(Mode.USED));
        set(49, mode(Material.COMPASS, "Found in (" + foundCount + ")", Mode.FOUND, List.of(Icons.line("Drops, chests, quests, fishing...", Icons.GREY))), t -> showMode(Mode.FOUND));
        set(50, homeButton(), t -> home());
        set(51, Icons.ui(Material.NAME_TAG, "Search", GOLD, List.of(Icons.line("Look something else up.", Icons.GREY))), t -> module.beginSearch(this));
    }

    private ItemStack mode(Material m, String name, Mode mode, List<Component> lore) {
        ItemStack s = Icons.ui(m, name, state.mode == mode ? Icons.GREEN : GOLD, lore);
        return state.mode == mode ? Icons.glowing(s) : s;
    }

    private List<Source> foundOf(Entry e) {
        if (!e.found.isEmpty()) return e.found;
        if (e.kind == Entry.Kind.VANILLA || e.kind == Entry.Kind.TAG) {
            return List.of(new Source(Material.GRASS_BLOCK, "A vanilla item", Source.GREY, List.of("Gather it the way you normally would."), null));
        }
        return List.of();
    }

    private List<Use> usesOf(Catalog cat, Entry e) {
        Map<String, Use> byResult = new LinkedHashMap<>();
        List<Recipe> recipes = new ArrayList<>(e.usedIn);
        recipes.sort(Comparator.comparing((Recipe r) -> {
            Entry re = cat.find(r.result);
            return re == null ? "" : re.name;
        }));
        for (Recipe r : recipes) {
            Entry result = cat.find(r.result);
            if (result == null || byResult.containsKey(result.ref)) continue;
            byResult.put(result.ref, new Use(result, Math.max(0, result.recipes.indexOf(r)), null));
        }
        List<Use> out = new ArrayList<>(byResult.values());
        out.sort(Comparator.comparing((Use u) -> u.result, Catalog.DEFAULT_ORDER));
        for (Source s : e.uses) out.add(new Use(null, 0, s));
        return out;
    }

    private String renderRecipe(Player p, Catalog cat, Entry e) {
        frame(e);
        set(4, Icons.info(e, p), t -> {
            if (t.isShiftClick() && admin(p)) module.give(p, e, t.isRightClick());
        });
        shownEntry = e;
        List<Use> uses = usesOf(cat, e);
        List<Source> found = foundOf(e);
        navButtons(p, false, 0, 1);
        entryTabs(uses.size(), e.found.size());

        for (int slot : GRID) inventory.setItem(slot, filler(Material.GRAY_STAINED_GLASS_PANE));
        if (e.recipes.isEmpty()) {
            set(20, Icons.ui(Material.PAPER, "No crafting recipe", Icons.GREY, List.of(
                    Icons.line("This is not crafted.", Icons.GREY),
                    Icons.line("See where it comes from on the right.", Icons.DARK))));
        } else {
            state.recipe = Math.max(0, Math.min(state.recipe, e.recipes.size() - 1));
            Recipe r = e.recipes.get(state.recipe);
            shownRecipe = r;
            drawCells(p, cat, r);
            drawRecipeControls(p, cat, e, r);
            set(52, Icons.glowing(Icons.ui(Material.NETHER_STAR, "★ Track this", GOLD, List.of(
                    Icons.line("Shows what you still need in your sidebar,", Icons.GREY),
                    Icons.line("down to the raw materials, until you craft it.", Icons.GREY)))), t -> {
                dk.ondskabensherre.eventyr.track.TrackModule tm = dk.ondskabensherre.eventyr.track.TrackModule.get();
                if (tm == null) return;
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.recipebook.BrowserView").runTask(dk.ondskabensherre.eventyr.Eventyr.get(), () -> {
                    p.closeInventory();
                    tm.track(p, e.ref);
                });
            });
        }

        // found in, preview
        for (int i = 0; i < FOUND_PREVIEW.length; i++) {
            int slot = FOUND_PREVIEW[i];
            if (i >= found.size()) break;
            if (i == FOUND_PREVIEW.length - 1 && found.size() > FOUND_PREVIEW.length) {
                set(slot, Icons.ui(Material.COMPASS, "... and " + (found.size() - i) + " more", GOLD,
                        List.of(Icons.line("Click to see every source.", Icons.GREY))), t -> showMode(Mode.FOUND));
                break;
            }
            sourceSlot(slot, cat, found.get(i));
        }

        // used in, preview
        inventory.setItem(36, Icons.ui(Material.BOOK, "Used in", GOLD, List.of(
                Icons.line(uses.isEmpty() ? "Nothing uses this." : uses.size() + (uses.size() == 1 ? " use" : " uses"), Icons.GREY),
                Icons.line("Click to see them all.", Icons.DARK))));
        clicks[36] = t -> showMode(Mode.USED);
        for (int i = 0; i < USED_PREVIEW.length; i++) {
            if (i >= uses.size()) break;
            if (i == USED_PREVIEW.length - 1 && uses.size() > USED_PREVIEW.length) {
                set(44, Icons.ui(Material.BOOK, "... and " + (uses.size() - i) + " more", GOLD,
                        List.of(Icons.line("Click to see every use.", Icons.GREY))), t -> showMode(Mode.USED));
                break;
            }
            useSlot(USED_PREVIEW[i], p, cat, uses.get(i));
        }
        return "Recipe - " + clip(e.name, 24);
    }

    private void drawRecipeControls(Player p, Catalog cat, Entry e, Recipe r) {
        // arrow, result, station
        set(22, Icons.ui(Material.ARROW, "Makes", Icons.WHITE, List.of(Icons.line(r.station == Recipe.Station.CRAFTING ? "Crafted at a crafting table." : "Made at: " + r.station.label, Icons.GREY))));
        ItemStack result = Icons.icon(e);
        result.setAmount(Math.min(r.count, result.getMaxStackSize()));
        set(23, result, t -> {
            if (t.isShiftClick() && admin(p)) module.give(p, e, t.isRightClick());
            else if (t.isRightClick()) showUsed(e.ref);
        });
        List<Component> station = new ArrayList<>();
        station.add(Icons.line(r.shaped ? "Place the ingredients exactly as shown." : "The ingredients can go in any slots.", Icons.GREY));
        if (r.count > 1) station.add(Icons.line("Makes " + r.count + " at a time.", Icons.GREEN));
        if (r.note != null) station.add(Icons.line(r.note, Icons.DARK));
        set(31, Icons.ui(r.station.icon, r.station.label, GOLD, station));
        if (e.recipes.size() > 1) {
            int total = e.recipes.size();
            int at = state.recipe;
            set(13, Icons.ui(Material.PAPER, "Recipe " + (at + 1) + " of " + total, GOLD, List.of(
                    Icons.line("Several ways to make this.", Icons.GREY), Component.empty(),
                    Icons.line("Left-click: next recipe", Icons.KEY), Icons.line("Right-click: previous recipe", Icons.KEY))), t -> {
                state.recipe = Math.floorMod(at + (t.isRightClick() ? -1 : 1), total);
                render();
            });
        }
        if (r.fillable()) drawFill(p, cat, r);
    }

    private void drawFill(Player p, Catalog cat, Recipe r) {
        int max = Filler.maxCrafts(cat, p, r);
        List<Component> lore = new ArrayList<>();
        ItemStack button;
        if (max > 0) {
            lore.add(Icons.line("You have everything.", Icons.GREEN));
            lore.add(Component.empty());
            lore.add(Icons.line("Click: put the ingredients in a crafting table", Icons.KEY));
            lore.add(Icons.line("Shift-click: fill for as many crafts as you can (" + max + ")", Icons.KEY));
            button = Icons.glowing(Icons.ui(Material.LIME_STAINED_GLASS, "Fill crafting grid", Icons.GREEN, lore));
        } else {
            lore.add(Icons.line("You are missing:", Icons.RED));
            for (String m : Filler.missing(cat, p, r)) lore.add(Icons.line(" - " + m, Icons.RED));
            lore.add(Component.empty());
            lore.add(Icons.line("Nothing is moved until you have it all.", Icons.DARK));
            button = Icons.ui(Material.RED_STAINED_GLASS, "Fill crafting grid", Icons.RED, lore);
        }
        set(32, button, t -> module.fill(this, r, t.isShiftClick()));
    }

    private void drawCells(Player p, Catalog cat, Recipe r) {
        cycling = false;
        for (int i = 0; i < 9; i++) {
            List<String> alts = r.cells[i / 3][i % 3];
            int slot = GRID[i];
            if (alts == null) {
                set(slot, filler(Material.GRAY_STAINED_GLASS_PANE));
                continue;
            }
            if (Icons.variants(cat, alts) > 1) cycling = true;
            String shown = Icons.pick(cat, alts, phase);
            Entry target = cat.find(shown);
            set(slot, Icons.cell(cat, p, alts, shown, 1), t -> {
                if (target == null) return;
                if (t.isShiftClick() && admin(p)) module.give(p, target, t.isRightClick());
                else if (t.isRightClick()) showUsed(target.ref);
                else if (!target.ref.equals(state.ref)) showRecipe(target.ref);
            });
        }
    }

    private void sourceSlot(int slot, Catalog cat, Source s) {
        Entry target = s.link() == null ? null : cat.find(s.link());
        set(slot, Icons.source(cat, s), target == null ? null : t -> showRecipe(target.ref));
    }

    private void useSlot(int slot, Player p, Catalog cat, Use u) {
        if (u.other != null) {
            sourceSlot(slot, cat, u.other);
            return;
        }
        ItemStack icon = Icons.listIcon(u.result, p, admin(p));
        Recipe r = u.result.recipes.isEmpty() ? null : u.result.recipes.get(Math.min(u.recipe, u.result.recipes.size() - 1));
        set(slot, icon, t -> {
            if (t.isShiftClick() && admin(p)) module.give(p, u.result, t.isRightClick());
            else if (t.isRightClick()) showUsed(u.result.ref);
            else showRecipe(u.result.ref, r == null ? 0 : u.recipe);
        });
    }

    // ------------------------------------------------------------------ full lists

    private String renderUsed(Player p, Catalog cat, Entry e) {
        frame(e);
        set(4, Icons.info(e, p));
        List<Use> uses = usesOf(cat, e);
        int pages = Math.max(1, (uses.size() + PER_PAGE - 1) / PER_PAGE);
        state.page = Math.max(0, Math.min(state.page, pages - 1));
        navButtons(p, true, state.page, pages);
        entryTabs(uses.size(), e.found.size());
        if (uses.isEmpty()) {
            set(22, Icons.ui(Material.PAPER, "Nothing uses this", Icons.GREY, List.of(Icons.line("It is not part of any recipe.", Icons.DARK))));
        }
        for (int i = 0; i < PER_PAGE; i++) {
            int idx = state.page * PER_PAGE + i;
            if (idx >= uses.size()) break;
            useSlot(9 + i, p, cat, uses.get(idx));
        }
        return "Used in - " + clip(e.name, 24);
    }

    private String renderFound(Player p, Catalog cat, Entry e) {
        frame(e);
        set(4, Icons.info(e, p));
        List<Source> found = foundOf(e);
        int pages = Math.max(1, (found.size() + PER_PAGE - 1) / PER_PAGE);
        state.page = Math.max(0, Math.min(state.page, pages - 1));
        navButtons(p, true, state.page, pages);
        entryTabs(usesOf(cat, e).size(), e.found.size());
        if (found.isEmpty()) {
            set(22, Icons.ui(Material.PAPER, "No known source", Icons.GREY, List.of(Icons.line("Nothing in the world gives this yet.", Icons.DARK))));
        }
        for (int i = 0; i < PER_PAGE; i++) {
            int idx = state.page * PER_PAGE + i;
            if (idx >= found.size()) break;
            sourceSlot(9 + i, cat, found.get(idx));
        }
        return "Found in - " + clip(e.name, 24);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
