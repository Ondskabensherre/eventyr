package dk.ondskabensherre.eventyr.journal;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.WrittenBookContent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Allay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Wayfarer's Journal: a book every player carries that cannot be lost, opened with right-click or /wiki.
 * It is the wiki, the map (drawn with the eventyr:pixel font) and the waypoint list in one, rebuilt on every open.
 * Also owns waypoints (/wp, locator bar, beams, tracking) and the explored-terrain cache behind the map (/map share).
 */
public final class JournalModule implements Module, Listener {

    /** Item PDC: marks the journal (value 1). */
    public static final org.bukkit.NamespacedKey JOURNAL = Keys.key("journal");
    private static final org.bukkit.NamespacedKey SHARE = Keys.key("map_share");
    private static final TextColor INFO = TextColor.color(0xD9C9A3);
    private static final TextColor ACCENT = TextColor.color(0xE8C547);

    private Eventyr plugin;
    private MapCache cache;
    private MapRenderer renderer;
    private JournalStore store;
    private WaypointMarkers markers;
    private final Map<UUID, JournalData> data = new HashMap<>();
    private final Map<UUID, JournalData> preloaded = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> knownStructures = new HashMap<>();
    private final Map<UUID, Long> deathAt = new HashMap<>();
    private final Map<UUID, Map<String, Cached>> books = new HashMap<>();
    private Extras extras;
    private Lookup lookup;

    /** A built wiki book and the state it was built for. */
    private record Cached(String stamp, List<Component> pages) {}
    private final List<BukkitTask> tasks = new ArrayList<>();
    private long ticks;

    public static JournalModule get() {
        return Eventyr.get().module(JournalModule.class);
    }

    @Override
    public void enable() {
        plugin = Eventyr.get();
        Hooks.reset();
        Path root = plugin.getDataPath();
        cache = new MapCache(plugin, root.resolve("mapcache"));
        cache.start();
        renderer = new MapRenderer(cache);
        loadExtras();
        store = new JournalStore(plugin, root.resolve("journal"));
        markers = new WaypointMarkers(plugin);
        for (Player p : Bukkit.getOnlinePlayers()) join(p, store.load(p.getUniqueId()));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.journal.JournalModule").runTaskTimer(plugin, this::tick, 1L, 1L));
        commands();
    }

    @Override
    public void disable() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        markers.removeAll();
        data.forEach(store::save);
        data.clear();
        store.shutdown();
        cache.shutdown();
    }

    @Override
    public void reload() {
        Hooks.reset();
        loadExtras();
    }

    private void loadExtras() {
        extras = Extras.load(plugin.content(), plugin.contentDir(), plugin.getLogger());
        lookup = null;
        books.clear();
    }

    // ------------------------------------------------------------------ public API

    /** Gives the journal unless the player already carries one. Called by the world module on first join. */
    public void giveJournal(Player p) {
        PlayerInventory inv = p.getInventory();
        int found = 0;
        for (int i = 0; i < inv.getSize(); i++) {
            if (!isJournal(inv.getItem(i))) continue;
            if (found++ > 0) inv.setItem(i, null);
        }
        if (isJournal(p.getItemOnCursor())) found++;
        if (found > 0) return;
        Map<Integer, ItemStack> left = inv.addItem(journalItem());
        if (!left.isEmpty()) {
            ItemStack slot8 = inv.getItem(8);
            inv.setItem(8, journalItem());
            if (slot8 != null && !slot8.isEmpty()) p.getWorld().dropItemNaturally(p.getLocation(), slot8);
        }
    }

    public static boolean isJournal(ItemStack s) {
        return s != null && !s.isEmpty() && s.getPersistentDataContainer().has(JOURNAL);
    }

    /** Opens the journal (optionally with the page about {@code topic} first). */
    public void open(Player p, String topic) {
        scanSecrets(p);
        long t0 = System.nanoTime();
        List<Component> pages = topic == null || topic.isBlank() ? JournalBook.hub(this, p) : JournalBook.topic(this, p, topic);
        p.openBook(JournalBook.book(p, pages));
        if (plugin.debug()) plugin.getLogger().info("Journal " + (topic == null ? "hub" : topic) + " for " + p.getName() + ": "
                + pages.size() + " pages in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1f);
        AdvancementModule.event(p, "open_journal");
    }

    /** Adds (or moves) a waypoint for a player. Returns the name it was saved under, or null if the list is full. */
    public String addWaypoint(Player p, String name, Location at, String color) {
        JournalData d = data(p);
        if (d == null) return null;
        JournalData.Waypoint existing = d.find(name);
        if (existing != null && !"Marker".equalsIgnoreCase(name) && existing.auto == null) {
            existing.world = at.getWorld().getName();
            existing.x = at.getX(); existing.y = at.getY(); existing.z = at.getZ();
            if (color != null) existing.color = color;
            d.dirty = true;
            return existing.name;
        }
        if (d.waypoints.size() >= JournalData.MAX_WAYPOINTS) return null;
        String saved = d.freeName(name);
        d.waypoints.add(new JournalData.Waypoint(saved, at, color == null ? JournalData.cycleColor(d.waypoints.size()) : color));
        d.dirty = true;
        AdvancementModule.event(p, "waypoint_set");
        d.firstWaypointDone = true;
        return saved;
    }

    // ------------------------------------------------------------------ package API

    JournalData data(Player p) {
        return data.get(p.getUniqueId());
    }

    MapRenderer renderer() {
        return renderer;
    }

    /** Content views for the current content snapshot (rebuilt after a reload). */
    Lookup lookup() {
        if (lookup == null || lookup.content != plugin.content()) {
            if (extras == null || lookup != null) extras = Extras.load(plugin.content(), plugin.contentDir(), plugin.getLogger());
            lookup = new Lookup(plugin.content(), extras);
            books.clear();
        }
        return lookup;
    }

    Wiki wiki(Lookup look, Progress progress, JournalData d, Player p) {
        return new Wiki(look, progress, d, plugin.getDataPath(), p.getUniqueId());
    }

    /** Cache key part: content, optional files, the player's progress, mythic holders and Colosseum records. */
    String stamp(Progress progress) {
        java.util.Map<String, String> holders = Hooks.mythicHolders();
        long colosseum = 0;
        try {
            java.nio.file.Path f = plugin.getDataPath().resolve("colosseum.yml");
            if (java.nio.file.Files.exists(f)) colosseum = java.nio.file.Files.getLastModifiedTime(f).toMillis();
        } catch (java.io.IOException ignored) {
            // no records file
        }
        return lookup().extras.version + "|" + progress.signature() + "|" + (holders == null ? 0 : holders.hashCode()) + "|" + colosseum;
    }

    /** A wiki book from the per-player cache, built with {@code build} when missing or stale. */
    List<Component> cached(Player p, String key, String stamp, java.util.function.Supplier<List<Component>> build) {
        Map<String, Cached> mine = books.computeIfAbsent(p.getUniqueId(), k -> new java.util.LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                return size() > 24;
            }
        });
        Cached c = mine.get(key);
        if (c != null && c.stamp.equals(stamp)) return c.pages;
        List<Component> pages = build.get();
        mine.put(key, new Cached(stamp, pages));
        return pages;
    }

    boolean sharing(Player p) {
        return p.getPersistentDataContainer().getOrDefault(SHARE, PersistentDataType.BYTE, (byte) 0) == 1;
    }

    /** The explored sets the player's map shows: their own, plus sharing teammates' when sharing is on. */
    List<MapCache.Explored> exploredFor(Player p) {
        List<MapCache.Explored> out = new ArrayList<>();
        MapCache.Explored own = cache.explored(p.getUniqueId());
        if (own != null) out.add(own);
        if (sharing(p)) for (Player mate : Hooks.teammates(p)) {
            MapCache.Explored e = cache.explored(mate.getUniqueId());
            if (e != null && sharing(mate)) out.add(e);
        }
        return out;
    }

    // ------------------------------------------------------------------ item

    private static ItemStack journalItem() {
        ItemStack s = new ItemStack(Material.WRITTEN_BOOK);
        s.setData(DataComponentTypes.WRITTEN_BOOK_CONTENT, WrittenBookContent.writtenBookContent("Wayfarer's Journal", "Eventyr")
                .addPage(Component.text("Right-click to open your journal.")).resolved(true).build());
        s.setData(DataComponentTypes.CUSTOM_NAME, Component.text("Wayfarer's Journal", ACCENT).decoration(TextDecoration.ITALIC, false));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(List.of(
                ItemModule.plain("Map, waypoints and the wiki of this world.", TextColor.color(0xA8A8A8)),
                ItemModule.plain("Right-click to open · /wiki <topic>", TextColor.color(0x707070)),
                ItemModule.plain("Bound to you: it cannot be dropped or lost.", TextColor.color(0x707070)))));
        s.editPersistentDataContainer(pdc -> pdc.set(JOURNAL, PersistentDataType.BYTE, (byte) 1));
        return s;
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        ticks++;
        cache.tick();
        if (ticks % 10 == 0) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                JournalData d = data(p);
                if (d == null) continue;
                autoDeath(p, d);
                markers.update(p, d);
            }
        }
        if (ticks % 40 == 0) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                cache.explore(p);
                structures(p);
            }
        }
        if (ticks % 200 == 0) for (Player p : Bukkit.getOnlinePlayers()) scanSecrets(p);
        if (ticks % 6000 == 0) {
            cache.save(true);
            data.forEach((id, d) -> { if (d.dirty) store.save(id, d); });
        }
    }

    /** Records where newly discovered structures are and adds boss arenas as waypoints. */
    private void structures(Player p) {
        JournalData d = data(p);
        if (d == null) return;
        Set<String> known = knownStructures.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>(Progress.set(p, "unique_structures")));
        List<String> now = Progress.set(p, "unique_structures");
        if (now.size() == known.size()) return;
        Lookup look = lookup();
        for (String id : now) {
            if (!known.add(id) || d.structures.containsKey(id)) continue;
            d.structures.put(id, new JournalData.Spot(p.getLocation()));
            d.dirty = true;
            String boss = look.arenaBoss.get(id);
            if (boss != null && d.auto("arena:" + id) == null && d.waypoints.size() < JournalData.MAX_WAYPOINTS) {
                JournalData.Waypoint w = new JournalData.Waypoint(d.freeName("⚔ " + look.mobName(boss)), p.getLocation(), "#E04040");
                w.auto = "arena:" + id;
                d.waypoints.add(w);
                p.sendMessage(Component.text("Your journal marks the arena of " + look.mobName(boss) + ".", INFO));
            }
        }
    }

    /**
     * One red waypoint per unlooted corpse (owner, 2026-11-02: every past death stays marked until found), on the
     * locator bar and in /wp. The newest is tracked as soon as it appears; looted corpses drop their waypoint.
     */
    private void corpseWaypoints(Player p, JournalData d) {
        java.util.Map<String, Location> spots = Hooks.corpseSpots(p.getUniqueId());
        for (JournalData.Waypoint w : new java.util.ArrayList<>(d.waypoints)) {
            if (w.auto == null) continue;
            if (w.auto.equals("death") || w.auto.startsWith("death:") && !spots.containsKey(w.auto.substring(6))) remove(d, w);
        }
        if (d.hiddenCorpses == null) d.hiddenCorpses = new java.util.LinkedHashSet<>();
        if (d.hiddenCorpses.removeIf(id -> !spots.containsKey(id))) d.dirty = true;
        JournalData.Waypoint newest = null;
        for (java.util.Map.Entry<String, Location> e : spots.entrySet()) {
            if (d.hiddenCorpses.contains(e.getKey())) continue;
            Location at = e.getValue();
            JournalData.Waypoint w = d.auto("death:" + e.getKey());
            if (w == null) {
                w = new JournalData.Waypoint(d.freeName("Corpse"), at, "#FF5A4A");
                w.auto = "death:" + e.getKey();
                d.waypoints.add(w);
                newest = w;
                d.dirty = true;
            } else if (Math.abs(at.getX() - w.x) + Math.abs(at.getZ() - w.z) > 1 || !at.getWorld().getName().equals(w.world)) {
                w.world = at.getWorld().getName();
                w.x = at.getX(); w.y = at.getY(); w.z = at.getZ();
                d.dirty = true;
            }
        }
        if (newest != null) d.tracked = newest.name;
    }

    /** Keeps the "Last death" waypoint on the corpse; it disappears once the corpse is looted. */
    private void autoDeath(Player p, JournalData d) {
        if (Hooks.hasCorpses()) { corpseWaypoints(p, d); return; }
        JournalData.Waypoint w = d.auto("death");
        if (w == null) return;
        long since = System.currentTimeMillis() - deathAt.getOrDefault(p.getUniqueId(), 0L);
        if (Hooks.hasCorpses()) return; // corpse waypoints are synced by corpseWaypoints
        if (d.death != null && p.getWorld().getName().equals(d.death.world) && !p.isDead()
                && p.getLocation().distanceSquared(d.death.location()) < 16 && since > 15_000) {
            remove(d, w);
            d.death = null;
        }
    }

    private static void remove(JournalData d, JournalData.Waypoint w) {
        d.waypoints.remove(w);
        if (w.name.equalsIgnoreCase(d.tracked == null ? "" : d.tracked)) d.tracked = null;
        d.dirty = true;
    }

    private void scanSecrets(Player p) {
        JournalData d = data(p);
        if (d == null) return;
        for (ItemStack s : p.getInventory().getContents()) {
            ItemDef def = ItemModule.defOf(s);
            if (def != null && ("secret".equals(def.rarity) || "immortal".equals(def.rarity)) && d.secrets.add(def.id)) d.dirty = true;
        }
    }

    // ------------------------------------------------------------------ join / quit / death

    @EventHandler
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) preloaded.put(e.getUniqueId(), store.load(e.getUniqueId()));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        JournalData d = preloaded.remove(p.getUniqueId());
        join(p, d != null ? d : store.load(p.getUniqueId()));
        // the book is optional (owner, 2026-11-02): /wiki opens the journal from anywhere, nothing is forced
    }

    private void join(Player p, JournalData d) {
        data.put(p.getUniqueId(), d);
        cache.loadExplored(p.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        markers.remove(id);
        JournalData d = data.remove(id);
        if (d != null) store.save(id, d);
        cache.unloadExplored(id);
        knownStructures.remove(id);
        deathAt.remove(id);
        books.remove(id);
        preloaded.remove(id);
    }

    /** Runs before the corpse module (HIGHEST), which leaves anything in itemsToKeep in the inventory. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        boolean dropped = e.getDrops().removeIf(JournalModule::isJournal);
        if (dropped && !e.getKeepInventory() && e.getItemsToKeep().stream().noneMatch(JournalModule::isJournal))
            e.getItemsToKeep().add(journalItem());
        JournalData d = data(p);
        if (d == null) return;
        Location at = p.getLocation();
        d.death = new JournalData.Spot(at);
        deathAt.put(p.getUniqueId(), System.currentTimeMillis());
        if (Hooks.hasCorpses()) { d.dirty = true; return; }
        JournalData.Waypoint w = d.auto("death");
        if (w == null) {
            if (d.waypoints.size() >= JournalData.MAX_WAYPOINTS) return;
            w = new JournalData.Waypoint(d.freeName("Last death"), at, "#F2EEE4");
            w.auto = "death";
            d.waypoints.add(w);
        } else {
            w.world = at.getWorld().getName();
            w.x = at.getX(); w.y = at.getY(); w.z = at.getZ();
        }
        d.dirty = true;
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        // no book is handed back on respawn: the journal is optional and /wiki always works
    }

    // ------------------------------------------------------------------ opening

    /**
     * Opens the book only when the journal is the item being used: in the main hand, or in the off-hand with an empty
     * main hand. A door or chest clicked with it opens normally; it never goes onto a lectern.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack item = e.getItem();
        if (!isJournal(item)) return;
        e.setUseItemInHand(Event.Result.DENY); // never the vanilla written-book screen
        boolean lectern = e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.LECTERN;
        if (lectern) e.setUseInteractedBlock(Event.Result.DENY);
        if (Input.skip(p) || (Input.blockFirst(e) && !lectern)) return;
        if (e.getHand() == EquipmentSlot.OFF_HAND && !p.getInventory().getItemInMainHand().isEmpty()) return;
        Input.claim(p);
        open(p, null);
    }

    // ------------------------------------------------------------------ cannot be lost

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!isJournal(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(Component.text("Your journal stays with you.", INFO));
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        ItemStack current = e.getCurrentItem(), cursor = e.getCursor();
        ItemStack hotbar = e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0
                ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        boolean involved = isJournal(current) || isJournal(cursor) || isJournal(hotbar)
                || (e.getClick() == ClickType.SWAP_OFFHAND && isJournal(e.getWhoClicked().getInventory().getItemInOffHand()));
        if (!involved) return;
        // never into bundles, and never dropped from the inventory screen
        if (isBundle(current) || isBundle(cursor) || e.getAction() == InventoryAction.DROP_ALL_CURSOR
                || e.getAction() == InventoryAction.DROP_ONE_CURSOR || e.getAction() == InventoryAction.DROP_ALL_SLOT
                || e.getAction() == InventoryAction.DROP_ONE_SLOT || e.getSlotType() == InventoryType.SlotType.OUTSIDE) {
            e.setCancelled(true);
            return;
        }
        if (foreign(e.getView().getTopInventory())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!isJournal(e.getOldCursor())) return;
        int top = e.getView().getTopInventory().getSize();
        if (!foreign(e.getView().getTopInventory())) return;
        for (int raw : e.getRawSlots()) if (raw < top) { e.setCancelled(true); return; }
    }

    /** True for any open container that is not the player's own inventory screen. */
    private static boolean foreign(Inventory top) {
        InventoryType t = top.getType();
        return t != InventoryType.CRAFTING && t != InventoryType.CREATIVE && t != InventoryType.PLAYER;
    }

    private static boolean isBundle(ItemStack s) {
        return s != null && s.getType().name().endsWith("BUNDLE");
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack s : e.getInventory().getMatrix()) {
            if (isJournal(s)) { e.getInventory().setResult(null); return; }
        }
    }

    /** Only entities that would take the book (frames, allays, mannequins); villagers, mounts and corpses work as usual. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (!(t instanceof ItemFrame || t instanceof Allay || t instanceof Mannequin)) return;
        ItemStack hand = e.getPlayer().getInventory().getItem(e.getHand());
        if (isJournal(hand)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (isJournal(e.getPlayerItem())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ commands

    private void commands() {
        CommandHub.register(Commands.literal("wiki")
                .executes(ctx -> player(ctx, p -> open(p, null)))
                .then(Commands.literal("selftest")
                        .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                        .executes(this::selftest))
                .then(Commands.literal("export")
                        .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            Player p = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
                            ctx.getSource().getSender().sendMessage(Component.text(SelfTest.export(this, p,
                                    plugin.getDataFolder().toPath().resolve("journal-export")), NamedTextColor.GREEN));
                            return 1;
                        }))
                .then(Commands.argument("topic", StringArgumentType.greedyString())
                        .suggests(topics())
                        .executes(ctx -> player(ctx, p -> open(p, StringArgumentType.getString(ctx, "topic"))))), "Open the Wayfarer's Journal");

        LiteralArgumentBuilder<CommandSourceStack> wp = Commands.literal("wp")
                .executes(ctx -> player(ctx, this::list))
                .then(Commands.literal("add")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> player(ctx, p -> add(p, StringArgumentType.getString(ctx, "name"), null, null, null)))
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                .executes(ctx -> player(ctx, p -> add(p, StringArgumentType.getString(ctx, "name"),
                                                        DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"), null)))
                                                .then(Commands.argument("color", StringArgumentType.word()).suggests(colors())
                                                        .executes(ctx -> player(ctx, p -> add(p, StringArgumentType.getString(ctx, "name"),
                                                                DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"),
                                                                StringArgumentType.getString(ctx, "color")))))))))
                .then(Commands.literal("list").executes(ctx -> player(ctx, this::list)))
                .then(Commands.literal("remove")
                        .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(waypointNames())
                                .executes(ctx -> player(ctx, p -> remove(p, unquote(StringArgumentType.getString(ctx, "name")))))))
                .then(Commands.literal("track")
                        .executes(ctx -> player(ctx, p -> track(p, null)))
                        .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(waypointNames())
                                .executes(ctx -> player(ctx, p -> track(p, unquote(StringArgumentType.getString(ctx, "name")))))))
                .then(Commands.literal("share")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(shareTargets())
                                .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(waypointNames())
                                        .executes(ctx -> player(ctx, p -> share(p, StringArgumentType.getString(ctx, "target"),
                                                unquote(StringArgumentType.getString(ctx, "name"))))))));
        CommandHub.register(wp, "Waypoints: add, list, remove, share, track");

        CommandHub.register(Commands.literal("map")
                .then(Commands.literal("share")
                        .executes(ctx -> player(ctx, p -> say(p, "Map sharing is " + (sharing(p) ? "on" : "off") + ". /map share on|off")))
                        .then(Commands.literal("on").executes(ctx -> player(ctx, p -> setShare(p, true))))
                        .then(Commands.literal("off").executes(ctx -> player(ctx, p -> setShare(p, false))))), "Share your explored map with your team");
    }

    /** /wiki selftest: builds and checks every journal book for the sender (or the first online player). */
    private int selftest(CommandContext<CommandSourceStack> ctx) {
        Player p = ctx.getSource().getSender() instanceof Player me ? me
                : Bukkit.getOnlinePlayers().stream().findFirst().orElse(null); // null: SelfTest uses a dummy player
        String summary = SelfTest.run(this, p, plugin.getLogger());
        ctx.getSource().getSender().sendMessage(Component.text(summary, summaryOk(summary) ? NamedTextColor.GREEN : NamedTextColor.RED));
        return 1;
    }

    /** Drops the cached books of a player (the self-test's dummy). */
    void forgetBooks(java.util.UUID id) {
        books.remove(id);
    }

    private static boolean summaryOk(String summary) {
        String n = summary.substring(summary.indexOf(": ") + 2, summary.indexOf(" ok"));
        String[] parts = n.split("/");
        return parts.length == 2 && parts[0].equals(parts[1]);
    }

    private interface PlayerAction { void run(Player p); }

    private static int player(CommandContext<CommandSourceStack> ctx, PlayerAction action) {
        if (!(ctx.getSource().getSender() instanceof Player p)) {
            ctx.getSource().getSender().sendMessage(Component.text("Only players can use this.", NamedTextColor.RED));
            return 0;
        }
        action.run(p);
        return 1;
    }

    private static String unquote(String s) {
        String t = s.trim();
        return t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"") ? t.substring(1, t.length() - 1) : t;
    }

    private void say(Player p, String text) {
        p.sendMessage(Component.text(text, INFO));
    }

    private void add(Player p, String name, Double x, Double z, String colorArg) {
        String color = null;
        if (colorArg != null) {
            color = JournalData.parseColor(colorArg);
            if (color == null) { say(p, "Unknown colour. Try: " + String.join(", ", JournalData.COLORS.keySet())); return; }
        }
        if (name.isBlank() || name.length() > 32) { say(p, "Waypoint names are 1 to 32 characters."); return; }
        Location at;
        if (x == null) {
            at = p.getLocation();
        } else {
            World w = p.getWorld();
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            double y = w.isChunkLoaded(bx >> 4, bz >> 4) ? w.getHighestBlockYAt(bx, bz) + 1 : p.getLocation().getY();
            at = new Location(w, x, y, z);
        }
        String saved = addWaypoint(p, name, at, color);
        if (saved == null) { say(p, "Your journal holds at most " + JournalData.MAX_WAYPOINTS + " waypoints. Remove some with /wp remove."); return; }
        JournalData.Waypoint w = data(p).find(saved);
        String quoted = JournalBook.quote(saved);
        p.sendMessage(Component.text("◆ ", TextColor.color(w.rgb()))
                .append(Component.text("Waypoint " + saved + " set at " + at.getBlockX() + ", " + at.getBlockZ() + ". ", INFO))
                .append(Component.text("[Track]", ACCENT).clickEvent(ClickEvent.runCommand("/wp track " + quoted))
                        .hoverEvent(HoverEvent.showText(Component.text("Show it on your action bar")))));
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 0.7f, 1.3f);
    }

    private void list(Player p) {
        JournalData d = data(p);
        if (d == null || d.waypoints.isEmpty()) { say(p, "No waypoints yet. /wp add <name> [x z] [colour]"); return; }
        p.sendMessage(Component.text("Waypoints (" + d.waypoints.size() + "/" + JournalData.MAX_WAYPOINTS + ")", ACCENT).decorate(TextDecoration.BOLD));
        Location me = p.getLocation();
        for (JournalData.Waypoint w : d.waypoints) {
            String quoted = JournalBook.quote(w.name);
            boolean tracked = w.name.equalsIgnoreCase(d.tracked == null ? "" : d.tracked);
            p.sendMessage(Component.text(tracked ? " ➤ " : " ◆ ", TextColor.color(w.rgb()))
                    .append(Component.text(w.name, NamedTextColor.WHITE))
                    .append(Component.text(" " + (int) w.x + ", " + (int) w.z + " · " + JournalBook.where(me, w) + " ", NamedTextColor.GRAY))
                    .append(Component.text("[Track] ", ACCENT).clickEvent(ClickEvent.runCommand("/wp track " + quoted)))
                    .append(Component.text("[Share] ", NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/wp share team " + quoted)))
                    .append(Component.text("[✖]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/wp remove " + quoted))));
        }
    }

    private void remove(Player p, String name) {
        JournalData d = data(p);
        JournalData.Waypoint w = d == null ? null : d.find(name);
        if (w == null) { say(p, "No waypoint called " + name + "."); return; }
        remove(d, w);
        if (w.auto != null && w.auto.equals("death")) d.death = null;
        if (w.auto != null && w.auto.startsWith("death:")) {
            if (d.hiddenCorpses == null) d.hiddenCorpses = new java.util.LinkedHashSet<>();
            d.hiddenCorpses.add(w.auto.substring(6)); // stays hidden; the corpse itself still glows
        }
        say(p, "Removed waypoint " + w.name + ".");
    }

    private void track(Player p, String name) {
        JournalData d = data(p);
        if (d == null) return;
        if (name == null || name.equalsIgnoreCase("off")) {
            d.tracked = null;
            d.dirty = true;
            p.sendActionBar(Component.empty());
            say(p, "Stopped tracking.");
            return;
        }
        JournalData.Waypoint w = d.find(name);
        if (w == null) { say(p, "No waypoint called " + name + "."); return; }
        d.tracked = w.name;
        d.dirty = true;
        say(p, "Tracking " + w.name + ". /wp track off to stop.");
    }

    private void share(Player p, String target, String name) {
        JournalData d = data(p);
        JournalData.Waypoint w = d == null ? null : d.find(name);
        if (w == null) { say(p, "No waypoint called " + name + "."); return; }
        List<Player> to = new ArrayList<>();
        if (target.equalsIgnoreCase("team")) {
            to.addAll(Hooks.teammates(p));
            if (to.isEmpty()) { say(p, "You are not in a team with anyone online."); return; }
        } else {
            Player o = Bukkit.getPlayerExact(target);
            if (o == null || o == p) { say(p, "No player called " + target + " is online."); return; }
            to.add(o);
        }
        int n = 0;
        for (Player o : to) {
            JournalData od = data(o);
            if (od == null || od.waypoints.size() >= JournalData.MAX_WAYPOINTS) continue;
            JournalData.Waypoint copy = w.copy();
            JournalData.Waypoint same = od.find(w.name);
            if (same != null && p.getName().equals(same.from)) od.waypoints.remove(same);
            copy.name = od.freeName(w.name);
            copy.from = p.getName();
            od.waypoints.add(copy);
            od.dirty = true;
            n++;
            o.sendMessage(Component.text("◆ ", TextColor.color(w.rgb()))
                    .append(Component.text(p.getName() + " shared the waypoint " + copy.name + " with you. ", INFO))
                    .append(Component.text("[Track]", ACCENT).clickEvent(ClickEvent.runCommand("/wp track " + JournalBook.quote(copy.name)))));
        }
        say(p, "Shared " + w.name + " with " + n + (n == 1 ? " player." : " players."));
    }

    private void setShare(Player p, boolean on) {
        p.getPersistentDataContainer().set(SHARE, PersistentDataType.BYTE, (byte) (on ? 1 : 0));
        say(p, on ? "Your explored map is now shared with teammates who share theirs." : "You no longer share your explored map.");
    }

    // ------------------------------------------------------------------ suggestions

    private SuggestionProvider<CommandSourceStack> waypointNames() {
        return (ctx, b) -> {
            if (ctx.getSource().getSender() instanceof Player p) {
                JournalData d = data(p);
                String typed = b.getRemaining().toLowerCase(Locale.ROOT);
                if (d != null) for (JournalData.Waypoint w : d.waypoints)
                    if (w.name.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(w.name);
            }
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> colors() {
        return (ctx, b) -> {
            for (String c : JournalData.COLORS.keySet()) if (c.startsWith(b.getRemainingLowerCase())) b.suggest(c);
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> shareTargets() {
        return (ctx, b) -> {
            if ("team".startsWith(b.getRemainingLowerCase())) b.suggest("team");
            for (Player o : Bukkit.getOnlinePlayers())
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(b.getRemainingLowerCase())) b.suggest(o.getName());
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> topics() {
        return (ctx, b) -> {
            String typed = b.getRemainingLowerCase();
            int n = 0;
            for (Ui.Chapter ch : Ui.CHAPTERS) if (ch.key().startsWith(typed)) { b.suggest(ch.key()); n++; }
            for (String t : List.of("map", "next", "start", "az")) if (t.startsWith(typed)) { b.suggest(t); n++; }
            if (typed.length() >= 2) {
                var c = Eventyr.get().content();
                for (ItemDef d : c.items.values()) {
                    if (n >= 30) break;
                    if (("secret".equals(d.rarity) || "immortal".equals(d.rarity))) continue;
                    if (d.name.toLowerCase(Locale.ROOT).startsWith(typed)) { b.suggest(d.name); n++; }
                }
            }
            return b.buildFuture();
        };
    }
}
