package dk.ondskabensherre.eventyr.backpack;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Input;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Recipe;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Backpacks: stack-size-1 items that store a whole inventory in their own PDC and open from the hand or straight from
 * the inventory screen (right-click). While a backpack is open it is locked: it cannot be moved, dropped, swapped,
 * cloned or opened a second time, every click is written back into that exact item (found by its id) one tick later
 * and on close, and if the item ever vanishes the window is simply closed. Auto-pickup, void, magnet and feeding
 * upgrades live in {@link PackUpgrades}; tier and upgrade recipes in {@link BackpackRecipes}.
 */
public final class BackpackModule implements Module, Listener {

    private static final NamespacedKey COLOSSEUM_DEATH = Keys.key("colosseum_death");

    private final Map<UUID, PackView> views = new HashMap<>();
    private final BackpackRecipes recipes = new BackpackRecipes();

    /** /backpack crafttest: the satchel grid (string + leather) through the server's recipe lookup and our matcher. */
    String craftTest() {
        ItemStack s = new ItemStack(org.bukkit.Material.STRING), l = new ItemStack(org.bukkit.Material.LEATHER);
        ItemStack[] m = {s, l, s, l, null, l, l, l, l};
        org.bukkit.inventory.Recipe r = Bukkit.getCraftingRecipe(m, Bukkit.getWorlds().getFirst());
        ItemStack ours = recipes.result(m, cfg, true);
        String line = "EVENTYR-BPTEST server recipe=" + (r instanceof org.bukkit.Keyed k ? k.getKey() : String.valueOf(r))
                + " ours=" + (ours == null ? "null" : Backpacks.tierOf(ours)) + " eventyrLeather=" + dk.ondskabensherre.eventyr.recipe.RecipeModule.isEventyr(l);
        Eventyr.get().getLogger().info(line);
        return line;
    }
    private BackpackConfig cfg = BackpackConfig.empty();
    private PackUpgrades upgrades;
    private WornBackpacks onBack;
    private BukkitTask watchdog;

    public static BackpackModule get() {
        Eventyr plugin = Eventyr.get();
        return plugin == null ? null : plugin.module(BackpackModule.class);
    }

    BackpackConfig config() {
        return cfg;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        Eventyr plugin = Eventyr.get();
        loadConfig();
        recipes.register(cfg);
        Bukkit.updateRecipes();
        discoverAll();
        upgrades = new PackUpgrades(this);
        Bukkit.getPluginManager().registerEvents(upgrades, plugin);
        upgrades.start();
        onBack = new WornBackpacks(this);
        Bukkit.getPluginManager().registerEvents(onBack, plugin);
        onBack.start();
        CommandHub.register(PackCommand.tree(this), "Open the backpack you hold, or (admins) give backpacks");
        watchdog = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTaskTimer(plugin, this::watch, 20L, 10L);
    }

    @Override
    public void disable() {
        if (watchdog != null) watchdog.cancel();
        closeAll();
        if (upgrades != null) {
            upgrades.stop();
            HandlerList.unregisterAll(upgrades);
        }
        if (onBack != null) {
            onBack.stop();
            HandlerList.unregisterAll(onBack);
        }
        recipes.unregister();
    }

    @Override
    public void reload() {
        closeAll();
        loadConfig();
        recipes.register(cfg);
        Bukkit.updateRecipes();
        discoverAll();
        for (Player p : Bukkit.getOnlinePlayers()) {
            refresh(p);
            onBack.refresh(p);
        }
    }

    private void loadConfig() {
        try {
            cfg = BackpackConfig.load();
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Backpacks: " + e.getMessage() + (cfg.tiers.isEmpty() ? "" : " (keeping the old settings)"));
        }
    }

    private void discoverAll() {
        for (Player p : Bukkit.getOnlinePlayers()) p.undiscoverRecipes(recipes.bookKeys());
    }

    /** Saves and closes every open backpack window (hot reload, shutdown). */
    private void closeAll() {
        for (PackView v : new ArrayList<>(views.values())) {
            Player p = Bukkit.getPlayer(v.player);
            end(v, p, true);
            if (p != null) p.closeInventory();
        }
        views.clear();
    }

    /** Re-renders the backpacks and upgrade items of a player after the json changed. */
    private void refresh(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack worn = Backpacks.back(p);
        if (worn != null && !isLocked(worn)) {
            Backpacks.render(worn, cfg, Backpacks.used(Backpacks.read(worn, 0)));
            Backpacks.setBack(p, worn);
        }
        for (int i = 0; i <= 40; i++) {
            ItemStack s = inv.getItem(i);
            if (s == null) continue;
            if (Backpacks.isBackpack(s)) {
                Backpacks.render(s, cfg, Backpacks.used(Backpacks.read(s, 0)));
                inv.setItem(i, s);
                continue;
            }
            BackpackConfig.UpgradeDef def = cfg.upgrade(Backpacks.upgradeOf(s));
            if (def == null) continue;
            ItemStack fresh = Backpacks.createUpgrade(def);
            fresh.setAmount(s.getAmount());
            inv.setItem(i, fresh);
        }
    }

    /** True while a window of this backpack is open for anyone. */
    boolean isLocked(UUID packId) {
        if (packId == null) return false;
        for (PackView v : views.values()) {
            if (v.ended || !v.packId.equals(packId)) continue;
            Player viewer = Bukkit.getPlayer(v.player);
            if (viewer == null || viewer.getOpenInventory().getTopInventory().getHolder(false) == null) { v.ended = true; continue; } // stale lock
            return true;
        }
        return false;
    }

    /** True while this player has a window open on the worn backpack. */
    boolean backOpen(Player p) {
        PackView v = views.get(p.getUniqueId());
        return v != null && !v.ended && v.slot == PackView.BACK;
    }

    boolean isLocked(ItemStack s) {
        return Backpacks.isBackpack(s) && isLocked(Backpacks.idOf(s));
    }

    BackpackConfig.Tier tierFor(ItemStack pack) {
        String id = Backpacks.tierOf(pack);
        BackpackConfig.Tier t = cfg.tier(id);
        return t != null ? t : BackpackConfig.unknownTier(id, Backpacks.read(pack, 0).length);
    }

    // ------------------------------------------------------------------ views

    /** Opens the backpack in a player-inventory slot (0-40), as storage or as its settings. */
    void open(Player p, int slot, boolean settings) {
        if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR || slot < PackView.BACK || slot > 40) return;
        PlayerInventory inv = p.getInventory();
        ItemStack pack = stackAt(p, slot);
        if (!Backpacks.isBackpack(pack)) return;
        UUID id = Backpacks.ensureId(pack);
        PackView existing = views.get(p.getUniqueId());
        if (existing != null && !existing.ended && existing.packId.equals(id)) return;
        if (isLocked(id)) {
            notice(p, "That backpack is already open.");
            return;
        }
        for (int i = 0; i <= 40; i++) {
            // a cloned copy (creative middle-click) must not share the id, or the two would overwrite each other
            ItemStack other = i == slot ? null : inv.getItem(i);
            if (!Backpacks.isPack(other, id)) continue;
            other.editPersistentDataContainer(pdc -> pdc.remove(Backpacks.ID));
            inv.setItem(i, other);
        }
        put(p, slot, pack);

        BackpackConfig.Tier t = tierFor(pack);
        PackView view;
        if (settings) {
            SettingsMenu m = new SettingsMenu(p.getUniqueId(), id, slot, Component.text(t.name + " · Settings"));
            m.render(p, pack, cfg);
            view = m;
        } else {
            ItemStack[] contents = Backpacks.read(pack, t.slots);
            view = new BackpackMenu(p.getUniqueId(), id, slot, Component.text(t.name), contents, contents.length);
        }
        views.put(p.getUniqueId(), view);
        if (p.openInventory(view.inv) == null) {
            view.ended = true;
            views.remove(p.getUniqueId(), view);
            return;
        }
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, SoundCategory.PLAYERS, 0.7f, 0.9f + 0.04f * Math.max(0, t.rank));
    }

    /** Switches between the storage and the settings window on the next tick. */
    private void swap(Player p, PackView old, boolean toSettings) {
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTask(Eventyr.get(), () -> {
            if (old.ended || views.get(p.getUniqueId()) != old) return;
            if (old instanceof BackpackMenu m && !flush(p, m, true)) {
                abort(p, old);
                return;
            }
            int slot = old.slot;
            old.ended = true;
            views.remove(p.getUniqueId(), old);
            open(p, slot, toSettings);
        });
    }

    /** The backpack item of a view: its slot first, else anywhere in the inventory. Null if it is gone. */
    private ItemStack locate(Player p, PackView v) {
        if (v.slot == PackView.BACK) {
            ItemStack worn = Backpacks.back(p);
            return Backpacks.isPack(worn, v.packId) ? worn : null;
        }
        PlayerInventory inv = p.getInventory();
        ItemStack at = inv.getItem(v.slot);
        if (Backpacks.isPack(at, v.packId)) return at;
        for (int i = 0; i <= 40; i++) {
            ItemStack s = inv.getItem(i);
            if (!Backpacks.isPack(s, v.packId)) continue;
            v.slot = i;
            return s;
        }
        return null;
    }

    private static ItemStack stackAt(Player p, int slot) {
        return slot == PackView.BACK ? Backpacks.back(p) : p.getInventory().getItem(slot);
    }

    /** Puts a stack into an inventory slot or the back slot. */
    private static void put(Player p, int slot, ItemStack pack) {
        if (slot == PackView.BACK) Backpacks.setBack(p, pack);
        else p.getInventory().setItem(slot, pack);
    }

    /**
     * Writes the visible contents into the item. False (nothing written) if the item is gone. The back slot always
     * commits, because its stack is a copy.
     */
    private boolean flush(Player p, BackpackMenu m, boolean commit) {
        ItemStack pack = locate(p, m);
        if (pack == null) return false;
        m.pull();
        Backpacks.write(pack, m.all, cfg);
        if (commit || m.slot == PackView.BACK) put(p, m.slot, pack);
        return true;
    }

    private void end(PackView v, Player p, boolean save) {
        if (v.ended) return;
        if (save && p != null && v instanceof BackpackMenu m) flush(p, m, true);
        v.ended = true;
        views.remove(v.player, v);
    }

    /** The backpack vanished (command, creative, another plugin): close the window, the item took its contents along. */
    private void abort(Player p, PackView v) {
        v.ended = true;
        views.remove(v.player, v);
        if (p != null && viewOf(p.getOpenInventory().getTopInventory()) == v) p.closeInventory();
    }

    private void markDirty(Player p, BackpackMenu m) {
        if (m.dirty) return;
        m.dirty = true;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTask(Eventyr.get(), () -> {
            m.dirty = false;
            if (m.ended || views.get(p.getUniqueId()) != m) return;
            if (flush(p, m, true)) m.refreshInfo();
            else abort(p, m);
        });
    }

    private void watch() {
        for (PackView v : new ArrayList<>(views.values())) {
            Player p = Bukkit.getPlayer(v.player);
            if (p == null) {
                v.ended = true;
                views.remove(v.player, v);
            } else if (viewOf(p.getOpenInventory().getTopInventory()) != v) {
                end(v, p, true);
            } else if (locate(p, v) == null) {
                notice(p, "Your backpack is gone.");
                abort(p, v);
            }
        }
    }

    private static void notice(Player p, String text) {
        ActionBar.message(p, Component.text(text, NamedTextColor.RED));
    }

    private static void deny(Player p) {
        notice(p, "That cannot go in a backpack.");
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_INSERT_FAIL, SoundCategory.PLAYERS, 0.6f, 1f);
    }

    private PackView viewOf(Inventory top) {
        return top.getHolder() instanceof PackView v ? v : null;
    }

    // ------------------------------------------------------------------ opening

    /** Held-item tier (LOW): a station, or a main-hand mythic/weapon that used this click, wins over the pack. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (!Backpacks.isBackpack(item) || e.getHand() == null) return;
        Player p = e.getPlayer();
        if (isLocked(item)) {
            e.setCancelled(true);
            return;
        }
        if (Input.skip(p) || Input.blockFirst(e)) return;
        Input.claim(p);
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);
        int slot = e.getHand() == EquipmentSlot.HAND ? p.getInventory().getHeldItemSlot() : 40;
        if (p.isSneaking()) equipFromSlot(p, slot);
        else open(p, slot, false);
    }

    /** Right-click a backpack in the inventory screen: open it; with an item on the cursor: put that item in. */
    private void openFromInventory(InventoryClickEvent e, Player p) {
        ClickType ct = e.getClick();
        // a plugin screen that already took this click (fishing minigame, recipe browser, cooking book) keeps it
        if ((ct != ClickType.RIGHT && ct != ClickType.SHIFT_RIGHT) || e.isCancelled() || !(e.getClickedInventory() instanceof PlayerInventory)) return;
        ItemStack pack = e.getCurrentItem();
        if (!Backpacks.isBackpack(pack)) return;
        e.setCancelled(true);
        int slot = e.getSlot();
        ItemStack cursor = e.getCursor();
        if (ct == ClickType.RIGHT && !cursor.isEmpty()) {
            insertCursor(e, p, pack, slot);
            return;
        }
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTask(Eventyr.get(), () -> open(p, slot, ct == ClickType.SHIFT_RIGHT));
    }

    private void insertCursor(InventoryClickEvent e, Player p, ItemStack pack, int slot) {
        ItemStack cursor = e.getCursor();
        if (Backpacks.forbidden(cursor)) {
            deny(p);
            return;
        }
        UUID id = Backpacks.ensureId(pack);
        if (isLocked(id)) return;
        ItemStack[] contents = Backpacks.read(pack, tierFor(pack).slots);
        int left = Backpacks.insert(contents, cursor, contents.length);
        if (left == cursor.getAmount()) {
            p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_INSERT_FAIL, SoundCategory.PLAYERS, 0.6f, 1f);
            notice(p, "No room in the backpack.");
            return;
        }
        Backpacks.write(pack, contents, cfg);
        p.getInventory().setItem(slot, pack);
        e.getView().setCursor(left == 0 ? null : cursor.asQuantity(left));
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_INSERT, SoundCategory.PLAYERS, 0.6f, 1f);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTask(Eventyr.get(), p::updateInventory);
    }

    // ------------------------------------------------------------------ clicks

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        PackView view = viewOf(e.getView().getTopInventory());
        if (view == null) {
            openFromInventory(e, p);
            return;
        }
        if (view.ended || !p.getUniqueId().equals(view.player) || touchesLocked(e, p, view)) {
            e.setCancelled(true);
            return;
        }
        if (view instanceof SettingsMenu s) {
            e.setCancelled(true);
            settingsClick(e, p, s);
        } else {
            storageClick(e, p, (BackpackMenu) view);
        }
    }

    /** Any click that would move, drop, swap or clone the open backpack. */
    private static boolean touchesLocked(InventoryClickEvent e, Player p, PackView view) {
        UUID id = view.packId;
        if (Backpacks.isPack(e.getCurrentItem(), id) || Backpacks.isPack(e.getCursor(), id)) return true;
        PlayerInventory inv = p.getInventory();
        return switch (e.getClick()) {
            case NUMBER_KEY -> e.getHotbarButton() >= 0 && Backpacks.isPack(inv.getItem(e.getHotbarButton()), id);
            case SWAP_OFFHAND -> Backpacks.isPack(inv.getItemInOffHand(), id);
            default -> false;
        };
    }

    private void storageClick(InventoryClickEvent e, Player p, BackpackMenu m) {
        int raw = e.getRawSlot();
        boolean inTop = raw >= 0 && raw < m.inv.getSize();
        if (inTop && m.isUi(raw)) {
            e.setCancelled(true);
            switch (raw) {
                case BackpackMenu.PREV -> m.turn(-1);
                case BackpackMenu.NEXT -> m.turn(1);
                case BackpackMenu.SETTINGS -> swap(p, m, true);
                default -> { }
            }
            return;
        }
        boolean blocked = false;
        if (inTop) {
            PlayerInventory inv = p.getInventory();
            blocked = Backpacks.forbidden(e.getCursor());
            if (e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0) blocked |= Backpacks.forbidden(inv.getItem(e.getHotbarButton()));
            if (e.getClick() == ClickType.SWAP_OFFHAND) blocked |= Backpacks.forbidden(inv.getItemInOffHand());
        } else if (e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            blocked = Backpacks.forbidden(e.getCurrentItem());
        }
        if (blocked) {
            e.setCancelled(true);
            deny(p);
            return;
        }
        markDirty(p, m);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        PackView view = viewOf(e.getView().getTopInventory());
        if (view == null) return;
        if (!(view instanceof BackpackMenu m) || m.ended) {
            e.setCancelled(true);
            return;
        }
        boolean forbidden = Backpacks.forbidden(e.getOldCursor());
        for (int raw : e.getRawSlots()) {
            if (raw < 0 || raw >= m.inv.getSize()) continue;
            if (m.isUi(raw) || forbidden) {
                e.setCancelled(true);
                if (forbidden) deny(p);
                return;
            }
        }
        markDirty(p, m);
    }

    /** Creative clicks (middle-click clone, set-slot) never touch the locked backpack or the buttons. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCreative(InventoryCreativeEvent e) {
        PackView view = viewOf(e.getView().getTopInventory());
        if (view == null) return;
        if (!(view instanceof BackpackMenu m) || m.ended || Backpacks.isPack(e.getCurrentItem(), view.packId)
                || Backpacks.isPack(e.getCursor(), view.packId) || Backpacks.isUi(e.getCurrentItem()) || Backpacks.isUi(e.getCursor())
                || Backpacks.forbidden(e.getCursor())) {
            e.setCancelled(true);
            return;
        }
        if (e.getWhoClicked() instanceof Player p) markDirty(p, m);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        PackView v = viewOf(e.getInventory());
        if (v == null || v.ended) return;
        Player p = e.getPlayer() instanceof Player pl ? pl : null;
        end(v, p, true);
        if (p != null) p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, SoundCategory.PLAYERS, 0.5f, 0.8f);
    }

    // ------------------------------------------------------------------ settings

    private void settingsClick(InventoryClickEvent e, Player p, SettingsMenu v) {
        ItemStack pack = locate(p, v);
        if (pack == null) {
            abort(p, v);
            return;
        }
        int raw = e.getRawSlot();
        boolean changed = false;
        if (raw >= v.inv.getSize()) {
            ItemStack it = e.getCurrentItem();
            if (e.getClickedInventory() instanceof PlayerInventory && it != null && !it.isEmpty()) {
                if (Backpacks.isBackpack(it)) changed = equipFromSlot(p, e.getSlot());
                else if (v.voidInstalled) changed = addFilter(p, pack, it);
            }
        } else if (raw == SettingsMenu.SORT) {
            Backpacks.write(pack, Backpacks.sorted(Backpacks.read(pack, tierFor(pack).slots)), cfg);
            changed = true;
        } else if (raw == SettingsMenu.OPEN) {
            swap(p, v, false);
        } else if (raw == SettingsMenu.BACK_SLOT) {
            changed = backSlotClick(e, p, v);
        } else if (raw == SettingsMenu.SHOW) {
            Backpacks.setShowOnBack(p, !Backpacks.showOnBack(p));
            onBack.refresh(p);
            changed = true;
        } else if (raw >= SettingsMenu.FIRST_UPGRADE && raw <= SettingsMenu.LAST_UPGRADE) {
            changed = upgradeClick(e, p, v, pack, v.shown[raw - SettingsMenu.FIRST_UPGRADE]);
        } else if (v.voidInstalled && raw >= SettingsMenu.FIRST_FILTER && raw < SettingsMenu.FIRST_FILTER + Backpacks.FILTER_SLOTS) {
            changed = filterClick(e, p, pack, raw - SettingsMenu.FIRST_FILTER);
        }
        if (!changed) return;
        Backpacks.render(pack, cfg, Backpacks.used(Backpacks.read(pack, 0)));
        put(p, v.slot, pack);
        v.render(p, pack, cfg);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.PLAYERS, 0.5f, 1.3f);
    }

    private boolean upgradeClick(InventoryClickEvent e, Player p, SettingsMenu v, ItemStack pack, String id) {
        if (id == null) return false;
        Map<String, Boolean> ups = Backpacks.upgrades(pack);
        if (!ups.containsKey(id)) return true; // stale button: just redraw
        if (e.isShiftClick()) {
            BackpackConfig.UpgradeDef def = cfg.upgrade(id);
            if (def == null) {
                notice(p, "That upgrade no longer exists.");
                return false;
            }
            ups.remove(id);
            give(p, Backpacks.createUpgrade(def));
        } else {
            ups.put(id, !ups.get(id));
        }
        Backpacks.setUpgrades(pack, ups);
        return true;
    }

    private boolean filterClick(InventoryClickEvent e, Player p, ItemStack pack, int index) {
        ItemStack[] ghosts = Backpacks.filter(pack);
        ItemStack cursor = e.getCursor();
        if (cursor.isEmpty()) {
            ghosts[index] = null;
        } else if (Backpacks.forbidden(cursor)) {
            deny(p);
            return false;
        } else {
            ghosts[index] = cursor.asOne();
        }
        Backpacks.setFilter(pack, ghosts);
        return true;
    }

    /** Shift/any click on an inventory item while the void filter is shown: add it to the first free filter slot. */
    private boolean addFilter(Player p, ItemStack pack, ItemStack item) {
        if (Backpacks.forbidden(item)) {
            deny(p);
            return false;
        }
        ItemStack[] ghosts = Backpacks.filter(pack);
        int free = -1;
        for (int i = 0; i < ghosts.length; i++) {
            if (ghosts[i] != null && Backpacks.filterMatches(ghosts[i], item)) return false;
            if (ghosts[i] == null && free < 0) free = i;
        }
        if (free < 0) {
            notice(p, "The filter is full.");
            return false;
        }
        ghosts[free] = item.asOne();
        Backpacks.setFilter(pack, ghosts);
        return true;
    }

    private static void give(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    // ------------------------------------------------------------------ back slot

    /** Wears the backpack in an inventory slot; a pack already worn takes its place in that slot. */
    boolean equipFromSlot(Player p, int slot) {
        PlayerInventory inv = p.getInventory();
        ItemStack src = inv.getItem(slot);
        if (!Backpacks.isBackpack(src) || isLocked(src)) return false;
        ItemStack old = Backpacks.back(p);
        if (old != null && isLocked(old)) {
            notice(p, "Close your worn backpack first.");
            return false;
        }
        Backpacks.ensureId(src);
        ItemStack worn = src.asOne();
        Backpacks.markWorn(worn, true, cfg);
        Backpacks.setBack(p, worn);
        if (old == null) {
            inv.setItem(slot, null);
        } else {
            Backpacks.markWorn(old, false, cfg);
            inv.setItem(slot, old);
        }
        wornSound(p);
        onBack.refresh(p);
        return true;
    }

    /** Settings window: the back-slot button. A backpack on the cursor is worn (swapping), empty-handed takes it off. */
    private boolean backSlotClick(InventoryClickEvent e, Player p, SettingsMenu v) {
        ItemStack cursor = e.getCursor();
        ItemStack old = Backpacks.back(p);
        if (old != null && isLocked(old)) {
            notice(p, v.packId.equals(Backpacks.idOf(old)) ? "This is the backpack you are viewing." : "Close your worn backpack first.");
            return false;
        }
        if (Backpacks.isBackpack(cursor) && !isLocked(cursor)) {
            Backpacks.ensureId(cursor);
            ItemStack worn = cursor.asOne();
            Backpacks.markWorn(worn, true, cfg);
            Backpacks.setBack(p, worn);
            if (old != null) Backpacks.markWorn(old, false, cfg);
            e.getView().setCursor(old);
            wornSound(p);
            onBack.refresh(p);
            return true;
        }
        if (cursor.isEmpty() && old != null) return unequip(p);
        return false;
    }

    /** Takes the worn backpack off into the inventory (dropped at the feet if it is full). */
    boolean unequip(Player p) {
        ItemStack worn = Backpacks.back(p);
        if (worn == null) return false;
        if (isLocked(worn)) {
            notice(p, "Close your worn backpack first.");
            return false;
        }
        Backpacks.markWorn(worn, false, cfg);
        Backpacks.setBack(p, null);
        give(p, worn);
        wornSound(p);
        onBack.refresh(p);
        return true;
    }

    private static void wornSound(Player p) {
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, SoundCategory.PLAYERS, 0.8f, 1.1f);
    }

    // ------------------------------------------------------------------ dropped backpacks

    /** A dropped backpack never despawns, burns or gets picked up by mobs: its contents are not worth losing to a timer. */
    @EventHandler(ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent e) {
        Item item = e.getEntity();
        ItemStack s = item.getItemStack();
        if (Backpacks.isBackpack(s)) {
            item.setUnlimitedLifetime(true);
            item.setInvulnerable(true);
            item.setCanMobPickup(false);
        } else if (Backpacks.upgradeOf(s) != null) {
            item.setCanMobPickup(false);
        }
    }

    // ------------------------------------------------------------------ locked-item guards

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onDrop(PlayerDropItemEvent e) {
        if (isLocked(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onSwapHands(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (p.isSneaking() && p.getInventory().getItemInMainHand().isEmpty() && Backpacks.back(p) != null) {
            e.setCancelled(true);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.BackpackModule").runTask(Eventyr.get(), () -> open(p, PackView.BACK, false));
            return;
        }
        if (isLocked(e.getMainHandItem()) || isLocked(e.getOffHandItem())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (isLocked(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ player lifecycle

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        p.undiscoverRecipes(recipes.bookKeys());   // owner 2026-11-05: no fake recipes
        // a starter satchel on the very first join, so new players learn backpacks without hunting the recipe
        if (!p.hasPlayedBefore()) {
            ItemStack starter = create("satchel");
            if (starter != null) {
                give(p, starter);
                p.sendMessage(net.kyori.adventure.text.Component.text("You got a Leather Satchel! Right-click to open it, sneak + right-click to wear it, /backpack off to take it off.",
                        net.kyori.adventure.text.format.NamedTextColor.GOLD));
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        PackView v = views.get(e.getPlayer().getUniqueId());
        if (v != null) end(v, e.getPlayer(), true);
    }

    /**
     * Death, step 1 (LOWEST): the open contents are written into the backpack before anything else looks at the
     * inventory or the drops. The write goes into the existing stacks in place, because the drop list shares them.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        PackView v = views.get(p.getUniqueId());
        if (v != null) {
            if (v instanceof BackpackMenu m && flush(p, m, false)) {
                for (ItemStack drop : e.getDrops()) if (Backpacks.isPack(drop, m.packId)) Backpacks.write(drop, m.all, cfg);
            }
            v.ended = true;
            views.remove(p.getUniqueId(), v);
            p.closeInventory();
        }
    }

    /**
     * Death, step 2 (NORMAL, after every keepInventory decision: Colosseum at LOWEST, Kept Soul totem at LOW): the worn
     * backpack goes into the death drops exactly once (CorpseModule at HIGHEST turns every drop that is not a copy of an
     * inventory stack into corpse loot) and the back slot is emptied. Colosseum deaths and keepInventory keep it worn.
     */
    @EventHandler
    public void onDeathWorn(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (e.getKeepInventory() || p.getPersistentDataContainer().has(COLOSSEUM_DEATH)) return;
        ItemStack worn = Backpacks.back(p);
        if (worn == null) return;
        Backpacks.setBack(p, null);
        Backpacks.markWorn(worn, false, cfg);
        e.getDrops().add(worn);
    }

    // ------------------------------------------------------------------ crafting

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareItemCraftEvent e) {
        CraftingInventory inv = e.getInventory();
        ItemStack[] matrix = inv.getMatrix();
        ItemStack ours = recipes.result(matrix, cfg, true);
        if (ours != null) { // a backpack grid wins even if the server matched another plugin recipe of the same shape
            inv.setResult(ours);
            return;
        }
        if (!isOurs(e.getRecipe()) && !BackpackRecipes.involvesPack(matrix)) return;
        // only clear a backpack result: another module (e.g. a chestplate of the same shape) may have set its own
        if (inv.getResult() == null || Backpacks.isBackpack(inv.getResult())) inv.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void takePrepared(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (e.getInventory() instanceof CraftingInventory inv && inv.getRecipe() == null)
            dk.ondskabensherre.eventyr.recipe.RecipeModule.takePrepared(e, recipes.result(inv.getMatrix(), cfg, true));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onCraft(CraftItemEvent e) {
        ItemStack[] matrix = e.getInventory().getMatrix();
        if (!isOurs(e.getRecipe()) && !BackpackRecipes.involvesPack(matrix)) return;
        if (recipes.result(matrix, cfg, true) == null && Backpacks.isBackpack(e.getInventory().getResult())) e.setCancelled(true);
    }

    /** Crafters hold no player to carry contents, so only plain recipes work there (no tier-up, no install). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCrafter(CrafterCraftEvent e) {
        BlockState state = e.getBlock().getState(false);
        if (!(state instanceof Container box)) return;
        ItemStack[] matrix = box.getInventory().getContents();
        if (!isOurs(e.getRecipe()) && !BackpackRecipes.involvesPack(matrix)) return;
        ItemStack result = matrix.length == 9 ? recipes.result(matrix, cfg, false) : null;
        if (result == null) {
            e.setCancelled(true);
        } else {
            e.setCancelled(false);
            e.setResult(result);
        }
    }

    private boolean isOurs(Recipe r) {
        return r instanceof Keyed k && recipes.owns(k.getKey());
    }

    /** All backpack ids and upgrade ids, for command suggestions. */
    List<String> giveable() {
        List<String> out = new ArrayList<>();
        for (BackpackConfig.Tier t : cfg.tiers) out.add(t.id);
        for (BackpackConfig.UpgradeDef u : cfg.upgrades) out.add(u.id);
        return out;
    }

    /** A fresh backpack or upgrade item by id, or null. */
    ItemStack create(String id) {
        BackpackConfig.Tier t = cfg.tier(id);
        if (t != null) return Backpacks.create(t, cfg);
        BackpackConfig.UpgradeDef u = cfg.upgrade(id);
        return u == null ? null : Backpacks.createUpgrade(u);
    }

    /** The slot of the backpack in the main hand, else the first one in the inventory, else -2 (none). */
    static int heldOrFirst(Player p) {
        PlayerInventory inv = p.getInventory();
        if (Backpacks.isBackpack(inv.getItemInMainHand())) return inv.getHeldItemSlot();
        for (int i = 0; i <= 40; i++) if (Backpacks.isBackpack(inv.getItem(i))) return i;
        return -2;
    }
}
