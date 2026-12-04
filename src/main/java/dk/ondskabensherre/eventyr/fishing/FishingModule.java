package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Custom fishing with a skill minigame. Vanilla catches are replaced: when a fish bites, a SHAKE screen opens (click the
 * button where it pops up), then the REEL bar on screen (hold right-click to push the catch zone right; keep the fish inside until the bar
 * fills). ESC lets the fish go. Both screens are chest views whose title draws the minigame with the eventyr:fishing font.
 * Also owns rods, bait, charms, the Fathomkeeper set, the tackle bag, the dolphin mount, fishmongers, records and the
 * bestiary. Content: content/fishing.json (loaded here, re-read on reload()).
 */
public final class FishingModule implements Module, Listener {

    /** Holder of the minigame screen. */
    static final class Screen implements InventoryHolder {
        final UUID player;
        Inventory inventory;

        Screen(UUID player) {
            this.player = player;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private Eventyr plugin;
    private volatile FishingData data;
    private Store store;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Set<UUID> hinted = new HashSet<>();
    private final FishRecipes recipes = new FishRecipes();
    private final CatchShow show = new CatchShow();
    private DolphinMount mount;
    private Fishmonger mongers;
    private SellMenu sell;
    private FishWeapons weapons;
    private BukkitTask ticker;
    private int clock;
    private ItemStack blank;

    public static FishingModule get() {
        return Eventyr.get().module(FishingModule.class);
    }

    @Override
    public void enable() {
        plugin = Eventyr.get();
        store = new Store(plugin.getDataPath());
        store.load();
        if (!loadData() && data == null) throw new IllegalStateException("content/fishing.json could not be loaded");
        mount = new DolphinMount(this);
        mongers = new Fishmonger(this);
        sell = new SellMenu(this);
        weapons = new FishWeapons(this);
        recipes.register(data);
        ticker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.fishing.FishingModule").runTaskTimer(plugin, this::tick, 1, 1);
        FishCommands.register(this);
        for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) mongers.scanChunk(c);
    }

    @Override
    public void disable() {
        if (ticker != null) ticker.cancel();
        for (Session s : new ArrayList<>(sessions.values())) {
            Player p = Bukkit.getPlayer(s.player);
            s.phase = Session.Phase.DONE;
            if (p != null && p.getOpenInventory().getTopInventory().getHolder(false) instanceof Screen) {
                p.setItemOnCursor(null);
                p.closeInventory();
            }
            if (s.hook.isValid()) s.hook.remove();
        }
        sessions.clear();
        show.clear();
        if (mount != null) mount.clear();
        if (weapons != null) weapons.clear();
        recipes.unregister();
        if (store != null) store.saveNow();
    }

    @Override
    public void reload() {
        if (loadData()) recipes.register(data);
    }

    /** Reads plugins/Eventyr/content/fishing.json (copied from the jar on first start). Keeps the old data on error. */
    private boolean loadData() {
        Path file = plugin.contentDir().resolve("fishing.json");
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                try (InputStream in = plugin.getResource("content/fishing.json")) {
                    if (in == null) throw new IOException("content/fishing.json missing from the jar");
                    Files.copy(in, file);
                }
            }
            data = FishingData.load(file);
            plugin.getLogger().info("Fishing: " + data.species.size() + " fish, " + data.rods.size() + " rods, "
                    + data.baits.size() + " baits, " + data.variants.size() + " mutations");
            return true;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "fishing.json failed to load" + (data != null ? "; keeping the old one" : ""), e);
            return false;
        }
    }

    public FishingData data() {
        return data;
    }

    Store store() {
        return store;
    }

    /** One server record (heaviest fish of a species), for the trophy hall. */
    public record SpeciesRecord(String species, String speciesName, double kg, String player, java.util.UUID uuid, long time) {}

    /** Every species record the server holds (fishing.yml "records"); empty while the module is not loaded. */
    public java.util.List<SpeciesRecord> speciesRecords() {
        java.util.List<SpeciesRecord> out = new java.util.ArrayList<>();
        if (store == null) return out;
        for (var e : store.records.entrySet()) {
            Store.Record r = e.getValue();
            if (r == null || r.uuid() == null) continue;
            FishingData.Species sp = data == null ? null : data.species(e.getKey());
            out.add(new SpeciesRecord(e.getKey(), sp == null ? e.getKey() : sp.name, r.kg(), r.player(), r.uuid(), r.time()));
        }
        return out;
    }

    Eventyr plugin() {
        return plugin;
    }

    SellMenu sellMenu() {
        return sell;
    }

    Fishmonger mongers() {
        return mongers;
    }

    /** True while the player is in the shake/reel minigame. */
    public boolean playing(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s != null && s.playing();
    }

    /** Fishing level of a player (for other modules). */
    public static int fishingLevel(Player p) {
        return Progress.level(p);
    }

    // ================================================================== vanilla fishing events

    @EventHandler(priority = EventPriority.LOW)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        Session s = sessions.get(p.getUniqueId());
        switch (e.getState()) {
            case FISHING -> cast(p, e.getHook(), e.getHand() == null ? EquipmentSlot.HAND : e.getHand());
            case BITE -> {
                if (s == null || s.phase != Session.Phase.CAST || s.hook != e.getHook() || s.anchor != null) return;
                CatchRoll.Catch c = rollWithPet(p, s, Spot.of(e.getHook().getLocation(), "water"));
                if (c == null) {
                    e.setCancelled(true);
                    hint(p, "Nothing seems to bite here right now...");
                    return;
                }
                s.fish = c;
                e.getHook().setWaitTime(1_000_000, 1_000_001);
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.fishing.FishingModule").runTask(plugin, () -> begin(p, s));
            }
            case CAUGHT_FISH -> {
                // vanilla catches never happen: everything comes from the minigame
                e.setCancelled(true);
                if (s == null || !s.playing()) {
                    e.getHook().remove();
                    sessions.remove(p.getUniqueId());
                }
            }
            case REEL_IN, FAILED_ATTEMPT, IN_GROUND, CAUGHT_ENTITY -> {
                if (s != null && s.playing()) e.setCancelled(true);
                else sessions.remove(p.getUniqueId());
            }
            default -> { }
        }
    }

    private void cast(Player p, FishHook hook, EquipmentSlot hand) {
        if (p.hasCooldown(Material.FISHING_ROD)) { hook.remove(); return; }
        Session old = sessions.get(p.getUniqueId());
        if (old != null && old.playing()) return;
        ItemStack rod = p.getInventory().getItem(hand);
        Angler.Stats st = Angler.compute(data, p, rod, isNight(p.getWorld()));
        FishingData.Settings set = data.settings;
        double f = Math.max(0.25, 1 - st.lure * set.lure_wait_reduction);
        int min = Math.max(set.min_wait_ticks, (int) (set.wait_min_ticks * f));
        int max = Math.max(min + 10, (int) (set.wait_max_ticks * f));
        hook.setApplyLure(false);
        hook.setWaitTime(min, max);
        PeakFishingFx.cast(p, hook.getLocation(), st);
        sessions.put(p.getUniqueId(), new Session(p.getUniqueId(), hook, hand, st));
        hinted.remove(p.getUniqueId());
    }

    private static boolean isNight(World w) {
        long t = w.getTime();
        return w.getEnvironment() == World.Environment.NORMAL && t >= 13000 && t <= 23000;
    }

    private void hint(Player p, String text) {
        if (hinted.add(p.getUniqueId())) p.sendActionBar(Component.text(text, NamedTextColor.GRAY));
    }

    /** A fish is on: splash, then the shake screen (or straight to the reel with an auto-shake rod). */
    private void begin(Player p, Session s) {
        if (!p.isOnline() || sessions.get(p.getUniqueId()) != s || s.phase != Session.Phase.CAST) return;
        Location at = s.hook.isValid() ? s.hook.getLocation() : p.getLocation();
        boolean lava = "lava".equals(s.medium);
        at.getWorld().spawnParticle(lava ? Particle.LAVA : Particle.SPLASH, at, lava ? 8 : 25, 0.25, 0.1, 0.25, 0.1);
        p.playSound(at, lava ? Sound.BLOCK_LAVA_POP : Sound.ENTITY_FISHING_BOBBER_SPLASH, 1f, 1f);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.6f);
        if (s.fish.species() != null && s.fish.species().giant() && !lava) giantHooked(p, s, at);
        if (!data.settings.shake.enabled || s.stats.autoShake()) {
            s.startReel(data.settings.track);
            p.playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.8f, 1.4f);
        } else {
            s.startShake(data.settings.shake);
        }
        render(p, s);
    }

    // ================================================================== tick

    private void tick() {
        clock++;
        if (!sessions.isEmpty()) {
            for (Session s : new ArrayList<>(sessions.values())) {
                Player p = Bukkit.getPlayer(s.player);
                if (p == null) { sessions.remove(s.player); continue; }
                s.age++;
                switch (s.phase) {
                    case CAST -> castTick(p, s);
                    case SHAKE -> shakeTick(p, s);
                    case REEL -> reelTick(p, s);
                    default -> sessions.remove(s.player);
                }
            }
        }
        mount.tick();
        weapons.tick();
        if (clock % 40 == 0) setBonus();
        if (clock % 100 == 0) mongers.tick();
    }

    private void castTick(Player p, Session s) {
        FishHook hook = s.hook;
        if (!hook.isValid()) {
            sessions.remove(s.player);
            return;
        }
        if (s.anchor == null) {
            if (s.stats.has("lava") && hook.getLocation().getBlock().getType() == Material.LAVA) anchorLava(p, s);
            else if (s.stats.has("void") && overVoid(hook)) anchorVoid(p, s);
            return;
        }
        if (hook.getLocation().distanceSquared(s.anchor) > 0.01) hook.teleport(s.anchor);
        hook.setVelocity(new Vector());
        boolean lava = "lava".equals(s.medium);
        if (s.age % 8 == 0) s.anchor.getWorld().spawnParticle(lava ? Particle.SMOKE : Particle.PORTAL, s.anchor, 2, 0.15, 0.05, 0.15, 0.01);
        if (s.biteIn < 0) return;
        if (s.biteIn < 30 && s.age % 4 == 0)
            s.anchor.getWorld().spawnParticle(lava ? Particle.FLAME : Particle.REVERSE_PORTAL, s.anchor, 3, 0.3, 0.05, 0.3, 0.01);
        if (--s.biteIn > 0) return;
        CatchRoll.Catch c = rollWithPet(p, s, Spot.of(s.anchor, s.medium));
        if (c == null) {
            s.biteIn = biteDelay(s);
            return;
        }
        s.fish = c;
        if (!lava) p.playSound(s.anchor, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.6f);
        begin(p, s);
    }

    private void anchorLava(Player p, Session s) {
        Block b = s.hook.getLocation().getBlock();
        while (b.getRelative(0, 1, 0).getType() == Material.LAVA) b = b.getRelative(0, 1, 0);
        s.anchor = b.getLocation().add(0.5, 0.92, 0.5);
        s.medium = "lava";
        startCustom(p, s);
        p.playSound(s.anchor, Sound.BLOCK_LAVA_AMBIENT, 0.6f, 1.2f);
    }

    private boolean overVoid(FishHook hook) {
        World w = hook.getWorld();
        if (w.getEnvironment() != World.Environment.THE_END) return false;
        Location l = hook.getLocation();
        return l.getY() < 48 && w.getHighestBlockYAt(l.getBlockX(), l.getBlockZ()) <= w.getMinHeight();
    }

    private void anchorVoid(Player p, Session s) {
        s.anchor = s.hook.getLocation().clone();
        s.medium = "void";
        startCustom(p, s);
        p.playSound(s.anchor, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 0.6f);
    }

    private void startCustom(Player p, Session s) {
        s.hook.setGravity(false);
        s.hook.setVelocity(new Vector());
        if (CatchRoll.candidates(data, Spot.of(s.anchor, s.medium)).isEmpty()) {
            hint(p, "Nothing seems to live here...");
            return;
        }
        s.biteIn = biteDelay(s);
    }

    private int biteDelay(Session s) {
        int[] r = data.settings.custom_bite_ticks;
        double f = Math.max(0.25, 1 - s.stats.lure * data.settings.lure_wait_reduction);
        return (int) ((r[0] + s.random.nextInt(Math.max(1, r[1] - r[0]))) * f);
    }

    private void shakeTick(Player p, Session s) {
        if (!onScreen(p)) { escape(p, s, "You let the fish go.", false); return; }
        if (++s.shakeTicks > s.shakeWindow) {
            escape(p, s, "The fish slipped the hook...", true);
            return;
        }
        if (s.age % 2 == 0) render(p, s);
    }

    private void reelTick(Player p, Session s) {
        if (!s.hook.isValid()) { escape(p, s, "You let the fish go.", false); return; }
        FishingData.Track t = data.settings.track;
        Long used = reelUse.get(p.getUniqueId());
        // a held use key repeats every 4 ticks; sneak or jump work as a hold too
        s.held = used != null && clock - used <= 5 || p.getCurrentInput().isSneak() || p.getCurrentInput().isJump();
        boolean wasInside = s.wasInside;
        int r = s.tickReel(t);
        if (r > 0) { land(p, s); return; }
        if (r < 0) {
            if (s.snapped) {
                p.setCooldown(Material.FISHING_ROD, 60);
                p.playSound(p, Sound.ENTITY_ITEM_BREAK, 1f, .7f);
            }
            escape(p, s, s.snapped ? "Line snapped! Let the rod recover for 3 seconds."
                    : s.slack ? "Too much slack! The fish slipped the hook." : "The fish got away!", true);
            return;
        }
        Location at = s.hook.isValid() ? s.hook.getLocation() : p.getLocation();
        if (s.tensionFight) tensionCues(p, s, at);
        if (s.wasInside) {
            if (s.age % 4 == 0) p.playSound(p.getLocation(), Sound.BLOCK_TRIPWIRE_CLICK_ON, 0.35f, (float) (1.0 + s.progress * 0.8));
        } else {
            if (wasInside) p.playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.5f, 0.6f);
            if (s.age % 8 == 0) p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_MIDDLE, 0.5f, 0.55f);
        }
        if (s.age % 6 == 0 && s.hook.isValid())
            at.getWorld().spawnParticle("lava".equals(s.medium) ? Particle.LAVA : "void".equals(s.medium) ? Particle.PORTAL : Particle.SPLASH,
                    at, s.wasInside ? 3 : 6, 0.25, 0.05, 0.25, 0.05);
        if (s.age % Math.max(1, t.frame_ticks) == 0) render(p, s);
    }

    private static boolean onScreen(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder(false) instanceof Screen;
    }

    // ================================================================== the minigame screen

    private final Map<UUID, Long> reelUse = new HashMap<>();

    /** Right-clicks while reeling are the hold input (never a recast or a retrieve). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onReelUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.phase != Session.Phase.REEL) return;
        reelUse.put(e.getPlayer().getUniqueId(), (long) clock);
        e.setCancelled(true);
    }

    /** The reel bar on screen (no menu, so holding the mouse works): track in the action bar (finer), progress in the subtitle. */
    private void reelHud(Player p, Session s) {
        int n = s.tensionFight ? 40 : 60;
        int z0 = (int) Math.round(s.zone * n), z1 = Math.max(z0 + 1, (int) Math.round((s.zone + s.zoneW) * n));
        int f = Math.min(n - 1, (int) Math.floor(s.fishPos * n));
        var track = Component.text();
        for (int i = 0; i < n; i++) {
            TextColor c = i == f ? TextColor.color(s.heavy ? 0xFF5A4A : 0xFFD34D)
                    : i >= z0 && i < z1 ? TextColor.color(s.wasInside ? 0x5BE37D : 0x2F9A52) : TextColor.color(0x26303A);
            track.append(Component.text("\u2588", c));
        }
        int pw = 20, filled = (int) Math.round(Math.max(0, Math.min(1, s.progress)) * pw);
        var bar = Component.text();
        bar.append(Component.text(s.fish.treasure() ? "Treasure!  " : s.heavy ? "Too heavy!  " : "",
                s.heavy ? TextColor.color(0xFFC450) : NamedTextColor.WHITE));
        for (int i = 0; i < pw; i++) {
            bar.append(Component.text("\u258C", i < filled ? TextColor.color(s.progress < 0.25 ? 0xFF6A4A : 0x6FD3FF) : TextColor.color(0x34404C)));
        }
        bar.append(Component.text(s.held ? "   \u25B6" : "   \u25C0",
                s.held ? TextColor.color(0x9FE9D8) : TextColor.color(0x8AA0B0)));
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.TIMES,
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(400), java.time.Duration.ofMillis(150)));
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.TITLE, Component.empty());
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.SUBTITLE, bar.build());
        if (s.tensionFight) track.append(Component.text("  ")).append(Hud.tension(s.tension)).append(tensionLabel(s));
        p.sendActionBar(track.build());
    }

    /** Re-opens the 9x6 view with a freshly drawn title (titles cannot carry a custom font through setTitle). */
    private void render(Player p, Session s) {
        if (s.phase == Session.Phase.REEL) {
            if (onScreen(p)) { // coming from the shake screen
                s.reopening = true;
                try { closeScreen(p); } finally { s.reopening = false; }
            }
            reelHud(p, s);
            return;
        }
        Component header;
        Component title;
        if (s.phase == Session.Phase.SHAKE) {
            header = Hud.text("A fish is biting!  ", TextColor.color(0x9FE9D8))
                    .append(Hud.text("Shake " + (s.shakesTotal - s.shakesLeft + 1) + "/" + s.shakesTotal, NamedTextColor.WHITE));
            title = Hud.shake(s.shakeCx, s.shakeRow, 1 - s.shakeTicks / (double) s.shakeWindow, header);
        } else {
            String h = s.fish.treasure() ? "Something glints below..." : s.heavy ? "Too heavy for this rod!" : "Reel it in!";
            header = Hud.text(h, s.heavy ? TextColor.color(0xFFC450) : NamedTextColor.WHITE)
                    .append(Hud.text("   ESC: let go", TextColor.color(0x6A8AA0)));
            title = Hud.reel(s.zone, s.zoneW, s.fishPos, s.dir, s.progress, s.wasInside,
                    !s.wasInside && s.progress < 0.35, s.heavy, header);
        }
        Screen screen = new Screen(p.getUniqueId());
        Inventory inv = Bukkit.createInventory(screen, 54, title);
        screen.inventory = inv;
        s.reopening = true;
        try {
            p.openInventory(inv);
        } finally {
            s.reopening = false;
        }
        p.setItemOnCursor(blank());
    }

    /** Invisible item held on the cursor so hovering the player's own items never shows tooltips over the panel. */
    private ItemStack blank() {
        if (blank == null) {
            FishingData.Gear g = data.gear("blank");
            blank = g == null ? ItemStack.empty() : FishItems.gear(data, g, 1);
        }
        return blank.clone();
    }

    private void closeScreen(Player p) {
        if (onScreen(p)) {
            p.setItemOnCursor(null);
            p.closeInventory();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onScreenClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder(false);
        if (h instanceof Screen screen) {
            e.setCancelled(true);
            Session s = sessions.get(screen.player);
            if (s == null || !(e.getWhoClicked() instanceof Player p) || !e.getClick().isMouseClick()) return;
            if (s.phase == Session.Phase.SHAKE) shakeClick(p, s, e.getRawSlot());
            else if (s.phase == Session.Phase.REEL) reelClick(p, s);
        } else if (h instanceof TackleBag.Holder bag) {
            TackleBag.click(e, bag);
        } else if (h instanceof SellMenu.Holder menu) {
            sell.click(e, menu);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onScreenDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder(false);
        if (h instanceof Screen screen) {
            e.setCancelled(true);
            Session s = sessions.get(screen.player);
            if (s != null && s.phase == Session.Phase.REEL && e.getWhoClicked() instanceof Player p) reelClick(p, s);
        } else if (h instanceof TackleBag.Holder bag) {
            TackleBag.drag(e, bag);
        } else if (h instanceof SellMenu.Holder menu) {
            sell.drag(e, menu);
        }
    }

    @EventHandler
    public void onScreenClose(InventoryCloseEvent e) {
        InventoryHolder h = e.getInventory().getHolder(false);
        if (!(e.getPlayer() instanceof Player p)) return;
        if (h instanceof Screen screen) {
            p.setItemOnCursor(null);
            Session s = sessions.get(screen.player);
            if (s != null && s.playing() && !s.reopening) escape(p, s, "You let the fish go.", false);
        } else if (h instanceof TackleBag.Holder bag) {
            TackleBag.close(p, bag);
        } else if (h instanceof SellMenu.Holder menu) {
            sell.close(p, menu);
        }
    }

    private void shakeClick(Player p, Session s, int raw) {
        if (!s.hitsShake(raw)) {
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 0.7f);
            return;
        }
        s.shakesLeft--;
        p.playSound(p.getLocation(), Sound.UI_HUD_BUBBLE_POP, 1f, 1.4f);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.8f);
        if (s.hook.isValid()) s.hook.getWorld().spawnParticle(Particle.SPLASH, s.hook.getLocation(), 10, 0.2, 0.05, 0.2, 0.1);
        if (s.shakesLeft <= 0) {
            s.startReel(data.settings.track);
            p.playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.9f, 1.3f);
        } else {
            s.nextShake();
        }
        render(p, s);
    }

    private void reelClick(Player p, Session s) {
        s.click(data.settings.track);
        p.playSound(p.getLocation(), Sound.BLOCK_TRIPWIRE_CLICK_OFF, 0.3f, 1.7f);
    }

    // ================================================================== outcomes

    private void escape(Player p, Session s, String message, boolean close) {
        if (s.phase == Session.Phase.REEL) p.clearTitle();
        if (show.giantEnd(p, false) && s.fish != null && s.fish.species() != null)
            Bukkit.broadcast(Component.text("\uD83C\uDF0A The " + s.fish.species().name + " broke away from " + p.getName() + " and sank into the deep.", TextColor.color(0x7FA8C8)));
        s.phase = Session.Phase.DONE;
        sessions.remove(p.getUniqueId());
        if (close) closeScreen(p);
        Location at = s.hook.isValid() ? s.hook.getLocation() : p.getLocation();
        if (s.hook.isValid()) s.hook.remove();
        at.getWorld().spawnParticle(Particle.SPLASH, at, 20, 0.3, 0.1, 0.3, 0.2);
        p.playSound(at, Sound.ENTITY_GENERIC_SPLASH, 0.7f, 0.8f);
        p.showTitle(Title.title(Component.empty(), Component.text(message, NamedTextColor.GRAY),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(400))));
    }

    private void land(Player p, Session s) {
        p.clearTitle();
        s.phase = Session.Phase.DONE;
        sessions.remove(p.getUniqueId());
        closeScreen(p);
        Location at = s.hook.isValid() ? s.hook.getLocation() : p.getLocation().add(p.getLocation().getDirection().multiply(3));
        if (s.hook.isValid()) s.hook.remove();
        ItemStack rod = p.getInventory().getItem(s.hand);
        if (rod.getType() == Material.FISHING_ROD) p.getInventory().setItem(s.hand, rod.damage(1, p));
        useBait(p, s);
        List<ItemStack> got = new ArrayList<>();
        CatchRoll.Catch c = s.fish;
        if (c.treasure()) treasure(p, s, got);
        else fish(p, s, c, got);
        for (ItemStack it : got) p.getInventory().addItem(it.clone()).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        if (!got.isEmpty()) show.pop(p, at, got.get(0), c.treasure() ? 0.9f : displayScale(c));
        if (s.giant) {
            show.giantEnd(p, true);
            giantLanded(p, c);
        } else if (s.shark()) show.breach(p, at);
        p.giveExp(2 + (c.treasure() ? 4 : data.rank(c.species().rarity) * 2));
        Bukkit.getPluginManager().callEvent(new FishCaughtEvent(p, c.treasure() ? null : c.species().id,
                c.treasure() ? "treasure" : c.species().rarity, c.kg(), c.variants().stream().map(v -> v.id).toList(), at, got));
    }

    // ================================================================== TASK69: tension cues and giant encounters

    /** Short status after the tension gauge: what the line is doing and what to do about it. */
    private static Component tensionLabel(Session s) {
        if (s.redline > 0) {
            int left = Math.max(0, s.grace() - s.redline);
            int pips = (int) Math.ceil(5.0 * left / Math.max(1, s.grace()));
            return Component.text(" LINE STRAIN ", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                    .append(Component.text("\u25AE".repeat(pips) + "\u25AF".repeat(5 - pips), TextColor.color(0xFF7A5A)).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(" let go!", NamedTextColor.RED).decoration(TextDecoration.BOLD, false));
        }
        if (s.thrashing) return Component.text(" THRASH! let go", NamedTextColor.RED);
        if (s.warn > 0) return Component.text(" \u25B2 it's about to run, ease off", TextColor.color(0xFFB347));
        if (s.slackTicks > 0) return Component.text(" slack! reel in", TextColor.color(0x8FC8FF));
        if (s.tension > Session.SAFE_HI) return Component.text(" tight", TextColor.color(0xFFD34D));
        if (s.tension < Session.SAFE_LO) return Component.text(" loose", TextColor.color(0x8FC8FF));
        return Component.text(s.giant ? " steady (" + (s.stage + 1) + "/3)" : " steady", TextColor.color(0x7BE08C));
    }

    /** Sounds that track the line: a rising ping when tight, a bass warning before a thrash, a crack while redlining. */
    private void tensionCues(Player p, Session s, Location at) {
        Location ear = p.getLocation();
        if (s.warn == Session.WARN_TICKS || s.warn == Session.WARN_TICKS / 2) {
            p.playSound(ear, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
            p.playSound(ear, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.5f);
        }
        if (s.redline > 0 && s.age % 3 == 0) p.playSound(ear, Sound.ENTITY_ITEM_BREAK, 0.35f, 1.6f + 0.3f * s.redline / Math.max(1, s.grace()));
        else if (s.tension > 0.75 && s.age % 5 == 0) p.playSound(ear, Sound.BLOCK_NOTE_BLOCK_PLING, 0.45f, (float) (0.8 + 1.2 * (s.tension - 0.75) * 4));
        if (s.surged) {
            s.surged = false;
            show.giantSurge(p);
            p.showTitle(Title.title(Component.empty(), Component.text("The " + s.fish.species().name + " surges!", TextColor.color(0xFF9A4A)),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(200))));
        }
        if (s.giant && s.age % 10 == 0)
            at.getWorld().spawnParticle(Particle.BUBBLE_COLUMN_UP, at.clone().add(0, -0.5, 0), 6, 0.8, 0.3, 0.8, 0.05);
    }

    private void giantHooked(Player p, Session s, Location at) {
        FishingData.Species sp = s.fish.species();
        TextColor c = FishItems.color(data.rarity(sp.rarity).color);
        Bukkit.broadcast(Component.text("\uD83C\uDF0A " + p.getName() + " has hooked ", TextColor.color(0x9FE9D8))
                .append(Component.text(sp.name, c).decorate(TextDecoration.BOLD))
                .append(Component.text("! Something enormous is rising...", TextColor.color(0x9FE9D8))));
        for (Player o : at.getWorld().getPlayers())
            if (o.getLocation().distanceSquared(at) < 96 * 96) o.playSound(at, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 1.4f, 0.5f);
        p.showTitle(Title.title(Component.text(sp.name.toUpperCase(java.util.Locale.ROOT), c).decorate(TextDecoration.BOLD),
                Component.text("A giant is on the line. Hold, and ease off when it runs.", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1600), Duration.ofMillis(300))));
        show.giantStart(p, at, sp);
    }

    private void giantLanded(Player p, CatchRoll.Catch c) {
        dk.ondskabensherre.eventyr.gang.PetModule.reward(p, "fishing:giant");
        FishingData.Species sp = c.species();
        TextColor col = FishItems.color(data.rarity(sp.rarity).color);
        if (data.rank(sp.rarity) < data.rank("mythical"))   // mythical+ already get the normal catch broadcast
            Bukkit.broadcast(Component.text("\uD83D\uDC0B " + p.getName() + " landed ", TextColor.color(0x9FE9D8))
                    .append(Component.text(sp.name, col).decorate(TextDecoration.BOLD))
                    .append(Component.text(" at " + FishItems.kg(c.kg()) + "kg!", TextColor.color(0x9FE9D8))));
        for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 0.7f);
        Location l = p.getLocation();
        l.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 1.2, 0), 60, 0.6, 0.8, 0.6, 0.35);
        p.sendMessage(Component.text("Giant landed: a trophy " + sp.name + " (" + FishItems.kg(c.kg()) + "kg). Fillet it for its rare materials.", col));
    }

    /** Query the live aura only while rolling; never bake a pet bonus into a cast's cached stats. */
    private CatchRoll.Catch rollWithPet(Player player, Session session, Spot spot) {
        double luck = session.stats.luck;
        session.stats.luck = luck + Math.max(0, luck) * dk.ondskabensherre.eventyr.gang.PetModule.fishingLuck(player);
        try { return CatchRoll.roll(data, spot, session.stats, session.random); }
        finally { session.stats.luck = luck; }
    }

    private static float displayScale(CatchRoll.Catch c) {
        double t = Math.max(0, Math.min(1.6, FishItems.sizeFraction(c.species(), c.kg())));
        return (float) (0.7 + 0.55 * t);
    }

    private void useBait(Player p, Session s) {
        if (s.stats.bait == null) return;
        String id = "bait_" + s.stats.bait.id;
        PlayerInventory inv = p.getInventory();
        ItemStack off = inv.getItemInOffHand();
        if (id.equals(FishItems.id(off))) {
            off.setAmount(off.getAmount() - 1);
            inv.setItemInOffHand(off.getAmount() <= 0 ? null : off);
            if (off.getAmount() <= 0) p.sendActionBar(Component.text("Out of " + s.stats.bait.name + "!", NamedTextColor.GOLD));
            return;
        }
        TackleBag.consumeBait(p, id);
    }

    private void fish(Player p, Session s, CatchRoll.Catch c, List<ItemStack> got) {
        FishingData.Species sp = c.species();
        FishingData.Rarity rar = data.rarity(sp.rarity);
        int count = Progress.count(p, sp.id);
        boolean fresh = Progress.record(p, sp.id, c.variants());
        boolean personal = Progress.best(p, sp.id, c.kg());
        Store.Record prev = store.records.get(sp.id);
        boolean record = prev == null || c.kg() > prev.kg();
        if (record) {
            store.records.put(sp.id, new Store.Record(c.kg(), p.getName(), p.getUniqueId(), System.currentTimeMillis()));
            store.save();
        }
        ItemStack item = sp.isWeapon() ? FishItems.weapon(data, sp, c.kg(), p, count)
                : FishItems.fish(data, sp, c.kg(), c.variants(), p, count, record && prev != null);
        got.add(item);
        Component name = FishItems.fishName(data, sp, c.kg(), c.variants());
        double multi = s.random.nextDouble();
        int caughtCount = CatchRoll.multiplicity(sp,s.stats,multi);
        boolean twice = caughtCount > 1;
        for (int extra = 1; extra < caughtCount; extra++) {
            List<FishingData.Variant> vs = CatchRoll.variants(data, c.spot(), s.stats, s.random, sp);
            double kg2 = CatchRoll.weight(sp, vs, s.stats, s.random);
            Store.Record secondPrev = store.records.get(sp.id);
            boolean secondRecord = secondPrev == null || kg2 > secondPrev.kg();
            if (secondRecord) {
                store.records.put(sp.id, new Store.Record(kg2, p.getName(), p.getUniqueId(), System.currentTimeMillis()));
                store.save();
            }
            Progress.best(p, sp.id, kg2);
            got.add(FishItems.fish(data, sp, kg2, vs, p, Progress.count(p, sp.id), secondRecord && secondPrev != null));
            Progress.record(p, sp.id, vs);
        }
        extraDrops(got);
        endgameRewards(p, s, sp, got);
        PeakFishingFx.reel(p, s.hook.getLocation(), s.stats, caughtCount);
        // xp + level
        double t = Math.max(0, Math.min(1.5, FishItems.sizeFraction(sp, c.kg())));
        double xp = rar.xp * (1 + 0.5 * t) * s.stats.xpMult;
        for (FishingData.Variant v : c.variants()) xp *= v.xp;
        int gainedXp = (int) Math.max(1, Math.round(xp));
        int levels = Progress.addXp(data.settings, p, gainedXp);
        int level = Progress.level(p);
        // title, chat, sounds
        TextColor rc = FishItems.color(rar.color);
        Component sub = Component.empty().append(Hud.xpBar(Progress.xp(p) / (double) Progress.needed(data.settings, level)))
                .append(Component.text("  +" + gainedXp + "xp  ", TextColor.color(0xFFCE40)))
                .append(Component.text(String.valueOf(level), levels > 0 ? TextColor.color(0x55D86B) : NamedTextColor.WHITE).decorate(TextDecoration.BOLD));
        p.showTitle(Title.title(Component.text("[" + sp.name + "]", rc).decorate(TextDecoration.BOLD), sub,
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2600), Duration.ofMillis(600))));
        String article = startsVowel(c) ? "an " : "a ";
        p.sendMessage(Component.text("You just caught " + article, NamedTextColor.GRAY).append(name)
                .append(Component.text(" at " + FishItems.kg(c.kg()) + "kg!", NamedTextColor.GRAY))
                .append(fresh ? Component.text("  New species!", TextColor.color(0x55D86B)) : Component.empty())
                .append(personal && !fresh ? Component.text("  Personal best!", TextColor.color(0xFFC94A)) : Component.empty()));
        if (twice) p.sendMessage(Component.text((caughtCount==3 ? "Triple catch! Three " : "Double catch! Two ") + sp.name + " landed.", TextColor.color(0x9FE9D8)));
        if (levels > 0) {
            p.sendMessage(Component.text("Fishing level " + level + "!", TextColor.color(0x55D86B)).decorate(TextDecoration.BOLD));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            if (level % 10 == 0) AdvancementModule.event(p, "fish_level_" + level);
        }
        fanfare(p, data.rank(sp.rarity));
        if (record && prev != null) {
            Bukkit.broadcast(Component.text("🏆 " + p.getName() + " set a new record: ", TextColor.color(0xFFC94A))
                    .append(Component.text(sp.name, rc)).append(Component.text(" at " + FishItems.kg(c.kg()) + "kg (was "
                            + FishItems.kg(prev.kg()) + "kg by " + prev.player() + ")", TextColor.color(0xFFC94A))));
            AdvancementModule.event(p, "fish_record");
        }
        if (sp.isWeapon()) {
            weaponBroadcast(p, sp, name, c.kg());
        } else if (data.rank(sp.rarity) >= data.rank("mythical")) {
            Bukkit.broadcast(Component.text("🎣 " + p.getName() + " just caught " + article, TextColor.color(0x9FE9D8)).append(name)
                    .append(Component.text(" at " + FishItems.kg(c.kg()) + "kg!", TextColor.color(0x9FE9D8))));
        }
        // advancements + stats
        AdvancementModule.event(p, "first_catch");
        AdvancementModule.addStat(p, "fish_caught", caughtCount);
        dk.ondskabensherre.eventyr.trophy.Records.fish(p, sp.id, sp.name, c.kg(), caughtCount);
        dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "fish", caughtCount);
        if (data.rank(sp.rarity) >= data.rank("epic")) dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "epic_fish", caughtCount);
        if (sp.giant()) dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "giant", 1);
        AdvancementModule.addUnique(p, "unique_fish", sp.id);
        if (data.rank(sp.rarity) >= data.rank("legendary")) AdvancementModule.event(p, "fish_" + sp.rarity);
        for (FishingData.Variant v : c.variants()) AdvancementModule.addUnique(p, "fish_mutations", v.id);
        if (c.kg() >= 1000) AdvancementModule.event(p, "fish_ton");
    }

    /** One reward roll per landed encounter, never multiplied by double/triple fish or filleting. */
    private void endgameRewards(Player p, Session s, FishingData.Species sp, List<ItemStack> got) {
        for (FishingData.Bounty b : data.endgame_rewards.bounties) {
            if (!b.rarity.equals(sp.rarity)) continue;
            int n = b.min + s.random.nextInt(Math.max(1, b.max-b.min+1));
            if (s.random.nextDouble() < s.stats.trophyBonus) n++;
            ItemStack reward = ItemModule.get().resolve(b.item,n);
            if (reward != null) got.add(reward);
        }
        for (FishingData.ArtifactDrop d : data.endgame_rewards.artifact_drops) {
            if (d.giant && !sp.giant() || d.tag != null && !sp.tags.contains(d.tag)
                    || d.min_rarity != null && data.rank(sp.rarity)<data.rank(d.min_rarity)) continue;
            if (s.random.nextDouble() >= d.chance) continue;
            ItemStack reward = ItemModule.get().create(d.item,1);
            if (reward == null) continue;
            got.add(reward);
            Bukkit.broadcast(Component.text("[Greatwater] " + p.getName() + " landed a " + sp.name + " and found ", TextColor.color(0x66FFD2)).append(reward.effectiveName()));
        }
    }

    /** A fish you can swing: everyone hears about it. */
    private void weaponBroadcast(Player p, FishingData.Species sp, Component name, double kg) {
        TextColor c = TextColor.color(0x7DF9FF);
        Bukkit.broadcast(Component.text("🐟⚔ " + p.getName() + " hauled up ", c).decorate(TextDecoration.BOLD)
                .append(name.decoration(TextDecoration.BOLD, false))
                .append(Component.text(" (" + FishItems.kg(kg) + "kg) — a fish you can fight with!", c).decoration(TextDecoration.BOLD, false)));
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.playSound(o.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 0.8f);
            if (o != p) o.playSound(o.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 0.6f, 0.6f);
        }
        p.sendMessage(Component.text("Hit hard to send them flying · Right-click: Tidal Slap", TextColor.color(0x9FE9D8)));
        AdvancementModule.event(p, "fish_weapon");
    }

    private static boolean startsVowel(CatchRoll.Catch c) {
        String first = c.variants().isEmpty() ? FishItems.sizeWord(FishItems.sizeFraction(c.species(), c.kg())) : c.variants().get(0).name;
        if (first.isEmpty()) first = c.species().name;
        return "AEIOU".indexOf(Character.toUpperCase(first.charAt(0))) >= 0;
    }

    private void fanfare(Player p, int rank) {
        Location l = p.getLocation();
        switch (rank) {
            case 0 -> p.playSound(l, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.8f, 0.8f);
            case 1 -> p.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
            case 2 -> {
                p.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.0f);
                p.playSound(l, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.5f);
            }
            case 3 -> {
                p.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                p.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
            }
            case 4 -> {
                p.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
                l.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 2.4, 0), 30, 0.4, 0.4, 0.4, 0.3);
            }
            default -> {
                p.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                p.playSound(l, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.4f);
                if (rank >= 6) p.playSound(l, Sound.BLOCK_END_PORTAL_SPAWN, 0.35f, 1.6f);
                l.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 2.4, 0), 60, 0.5, 0.6, 0.5, 0.4);
                l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(0, 2.4, 0), 24, 0.6, 0.6, 0.6, 0.05);
            }
        }
    }

    /** The "fishing" entries of content/replacements.json, rolled per catch. */
    private void extraDrops(List<ItemStack> got) {
        try {
            var raw = plugin.content().raw("replacements");
            if (raw == null || !raw.isJsonArray()) return;
            ItemModule im = ItemModule.get();
            if (im == null) return;
            for (var el : raw.getAsJsonArray()) {
                var o = el.getAsJsonObject();
                if (!"fishing".equals(o.has("source") ? o.get("source").getAsString() : null) || !o.has("gives")) continue;
                for (var g : o.getAsJsonArray("gives")) {
                    var go = g.getAsJsonObject();
                    double chance = go.has("chance") ? go.get("chance").getAsDouble() : 0;
                    if (ThreadLocalRandom.current().nextDouble() >= chance) continue;
                    int min = go.has("min") ? go.get("min").getAsInt() : 1, max = go.has("max") ? go.get("max").getAsInt() : min;
                    ItemStack it = im.resolve(go.get("item").getAsString(), min + ThreadLocalRandom.current().nextInt(Math.max(1, max - min + 1)));
                    if (it != null) got.add(it);
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.FINE, "fishing replacements skipped", e);
        }
    }

    private void treasure(Player p, Session s, List<ItemStack> got) {
        FishingData.Treasure tr = data.treasure;
        Random r = s.random;
        int rolls = tr.rolls[0] + r.nextInt(Math.max(1, tr.rolls[1] - tr.rolls[0] + 1));
        List<FishingData.TreasureEntry> pool = tr.entries.stream().filter(e -> {
            if (!dk.ondskabensherre.eventyr.loot.LootPolicy.allows(e.item)) return false;
            if (!e.item.startsWith("fishing:rod_")) return true;
            FishingData.Rod rod = data.rod(e.item.substring("fishing:rod_".length()));
            return rod != null && rod.tier < 4;
        }).toList();
        double total = pool.stream().mapToDouble(e -> e.weight).sum();
        for (int i = 0; i < rolls && total > 0; i++) {
            double pick = r.nextDouble() * total;
            FishingData.TreasureEntry chosen = pool.getLast();
            for (FishingData.TreasureEntry e : pool) {
                pick -= e.weight;
                if (pick <= 0) { chosen = e; break; }
            }
            int n = chosen.min + r.nextInt(Math.max(1, chosen.max - chosen.min + 1));
            ItemStack it = "book".equals(chosen.item) ? book(r) : FishItems.resolve(data, chosen.item, n);
            if (it != null) {
                dk.ondskabensherre.eventyr.loot.RareFinds.mark(it,dk.ondskabensherre.eventyr.loot.RareFinds.chance(chosen.weight,total,tr.rolls[0],tr.rolls[1]));
                got.add(it);
            }
        }
        extraDrops(got);
        Component list = Component.empty();
        for (int i = 0; i < got.size(); i++) {
            ItemStack it = got.get(i);
            Component nm = it.getData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_NAME);
            if (nm == null) nm = Component.translatable(it.translationKey());
            list = list.append(i > 0 ? Component.text(", ", NamedTextColor.GRAY) : Component.empty())
                    .append(Component.text(it.getAmount() > 1 ? it.getAmount() + "x " : "", NamedTextColor.WHITE)).append(nm);
        }
        p.showTitle(Title.title(Component.text("[Sunken Treasure]", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD),
                Component.text("The chest creaks open...", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2400), Duration.ofMillis(600))));
        p.sendMessage(Component.text("You hauled up sunken treasure: ", TextColor.color(0xFFC94A)).append(list));
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.8f, 0.8f);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        AdvancementModule.event(p, "fish_treasure");
        AdvancementModule.addStat(p, "fish_treasures", 1);
        Progress.addXp(data.settings, p, (int) Math.round(40 * s.stats.xpMult));
    }

    private static ItemStack book(Random r) {
        ItemStack b = new ItemStack(Material.BOOK);
        return Bukkit.getItemFactory().enchantWithLevels(b, 15 + r.nextInt(16), true, r);
    }

    // ================================================================== items: whistle, bag, boxes, compass, fillet

    /** Held-item tier (LOW): skips a click a station or the other hand already used, so a box never opens twice. */
    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        String id = FishItems.id(item);
        if (id == null) return;
        Player p = e.getPlayer();
        if (Input.skip(p)) return;
        if (id.startsWith("weapon_")) {
            if (e.getHand() != EquipmentSlot.HAND || Input.blockFirst(e)) return;
            Input.claim(p);
            weapons.slap(p, item);
            return;
        }
        if (id.equals("blank")) {
            e.setCancelled(true);
            item.setAmount(0);
            return;
        }
        if (id.startsWith("fish_")) {
            if (!p.isSneaking()) return;
            FishingData.Species sp = data.species(FishItems.species(item));
            if (sp == null || sp.yields.isEmpty()) return;
            e.setCancelled(true);
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            Input.claim(p);
            fillet(p, item, sp);
            return;
        }
        FishingData.Gear g = data.gear(id);
        if (g == null) return;
        boolean acts = switch (g.type) {
            case "mount", "bag", "bait_box" -> true;
            case "tool" -> id.equals("anglers_compass");
            default -> false; // rods, lines and bait: vanilla fishing
        };
        if (acts) Input.claim(p);
        switch (g.type) {
            case "mount" -> { e.setCancelled(true); if (e.getHand() == EquipmentSlot.HAND) mount.summon(p); }
            case "bag" -> { e.setCancelled(true); if (e.getHand() == EquipmentSlot.HAND) TackleBag.open(p, item); }
            case "bait_box" -> { e.setCancelled(true); openBox(p, item, g); }
            case "tool" -> { if (id.equals("anglers_compass")) { e.setCancelled(true); compass(p); } }
            default -> { }
        }
    }

    private void fillet(Player p, ItemStack item, FishingData.Species sp) {
        Random r = ThreadLocalRandom.current();
        List<ItemStack> out = new ArrayList<>();
        double t = Math.max(0, Math.min(1.5, FishItems.sizeFraction(sp, FishItems.weight(item))));
        for (FishingData.Yield y : sp.yields) {
            if (r.nextDouble() >= y.chance * (1 + 0.3 * t)) continue;
            int n = y.min + r.nextInt(Math.max(1, y.max - y.min + 1)) + (t > 1 ? 1 : 0);
            ItemStack it = FishItems.resolve(data, y.item, n);
            if (it != null) out.add(it);
        }
        item.setAmount(item.getAmount() - 1);
        for (ItemStack it : out) p.getInventory().addItem(it).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        p.playSound(p.getLocation(), Sound.ENTITY_COD_FLOP, 0.8f, 0.9f);
        p.playSound(p.getLocation(), Sound.ITEM_AXE_STRIP, 0.5f, 1.4f);
        p.getWorld().spawnParticle(Particle.ITEM, p.getEyeLocation().add(p.getLocation().getDirection().multiply(0.6)), 10, 0.1, 0.1, 0.1, 0.05, ItemStack.of(Material.COD));
        p.sendActionBar(Component.text("Filleted the " + sp.name + (out.isEmpty() ? " (nothing useful)" : ""), NamedTextColor.GRAY));
    }

    private void openBox(Player p, ItemStack box, FishingData.Gear g) {
        if (g.contents.isEmpty()) return;
        Random r = ThreadLocalRandom.current();
        int n = g.rolls[0] + r.nextInt(Math.max(1, g.rolls[1] - g.rolls[0] + 1));
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) counts.merge(g.contents.get(r.nextInt(g.contents.size())), 1, Integer::sum);
        box.setAmount(box.getAmount() - 1);
        Component list = Component.empty();
        boolean first = true;
        for (var en : counts.entrySet()) {
            FishingData.Bait b = data.bait(en.getKey());
            if (b == null) continue;
            p.getInventory().addItem(FishItems.bait(data, b, en.getValue())).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
            list = list.append(Component.text((first ? "" : ", ") + en.getValue() + "x " + b.name, NamedTextColor.WHITE));
            first = false;
        }
        p.sendMessage(Component.text("The box held: ", TextColor.color(0x9FE9D8)).append(list));
        p.playSound(p.getLocation(), Sound.BLOCK_BARREL_OPEN, 0.8f, 1.2f);
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.0f);
    }

    /** Angler's Compass: lists what can bite at the water the player looks at, right now. */
    private void compass(Player p) {
        RayTraceResult hit = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getLocation().getDirection(), 32, FluidCollisionMode.ALWAYS, true);
        Location at = hit != null && hit.getHitBlock() != null ? hit.getHitBlock().getLocation().add(0.5, 0.5, 0.5) : p.getLocation();
        Material m = at.getBlock().getType();
        String medium = p.getWorld().getEnvironment() == World.Environment.THE_END && m != Material.WATER ? "void"
                : m == Material.LAVA ? "lava" : "water";
        Spot spot = Spot.of(at, medium);
        List<FishingData.Species> list = CatchRoll.candidates(data, spot);
        Set<String> caught = Progress.set(p, Progress.CAUGHT);
        p.sendMessage(Component.text("🧭 " + ItemModule.cap(medium) + " · " + spot.describe(), TextColor.color(0x2EC4B6)));
        if (list.isEmpty()) {
            p.sendMessage(Component.text("  Nothing bites here right now.", NamedTextColor.GRAY));
        } else {
            list.sort((a, b) -> data.rank(a.rarity) - data.rank(b.rarity));
            Component line = Component.text("  ", NamedTextColor.GRAY);
            for (int i = 0; i < list.size(); i++) {
                FishingData.Species sp = list.get(i);
                boolean known = caught.contains(sp.id);
                TextColor c = FishItems.color(data.rarity(sp.rarity).color);
                line = line.append(Component.text((i > 0 ? ", " : "") + (known ? sp.name : "???"), c));
            }
            p.sendMessage(line);
        }
        p.playSound(p.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 0.7f, 1.3f);
    }

    // ================================================================== mount + fishmongers

    @EventHandler(priority = EventPriority.LOW)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (Fishmonger.is(t)) {
            e.setCancelled(true);
            Input.claim(e.getPlayer()); // the use-item click that may follow is not an ability
            if (e.getHand() == EquipmentSlot.HAND) sell.open(e.getPlayer(), (Villager) t);
        } else if (mount.isMount(t)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (Fishmonger.is(e.getEntity()) || mount.isMount(e.getEntity())) e.setCancelled(true);
    }

    /** Fish weapons: the wet slap on melee hits. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent e) {
        weapons.onHit(e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCareer(VillagerCareerChangeEvent e) {
        if (Fishmonger.is(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrade(VillagerAcquireTradeEvent e) {
        if (Fishmonger.is(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent e) {
        if (Fishmonger.is(e.getEntity()) || mount.isMount(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Villager v && Fishmonger.is(v)) mongers.died(v);
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        mongers.scanChunk(e.getChunk());
    }

    /** Mount dolphins are never saved; this catches any left over after a crash. */
    @EventHandler
    public void onEntities(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) if (en instanceof Dolphin && mount.isMount(en) && en.getPassengers().isEmpty()) en.remove();
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && mount.isMount(e.getDismounted()) && !playing(p)) mount.dismiss(p, true);
    }

    // ================================================================== crafting + cooking

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        FishRecipes.Craft c = recipes.craft(e.getRecipe());
        if (c == null) c = recipes.find(e.getInventory().getMatrix());
        if (c == null) return;
        e.getInventory().setResult(recipes.result(data, c, e.getInventory().getMatrix()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void takePrepared(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (!(e.getInventory() instanceof org.bukkit.inventory.CraftingInventory inv) || inv.getRecipe() != null) return;
        FishRecipes.Craft craft = recipes.find(inv.getMatrix());
        if (craft != null) dk.ondskabensherre.eventyr.recipe.RecipeModule.takePrepared(e, recipes.result(data, craft, inv.getMatrix()));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCrafter(CrafterCraftEvent e) {
        FishRecipes.Craft c = recipes.craft(e.getRecipe());
        if (c == null) return;
        if (!(e.getBlock().getState(false) instanceof org.bukkit.block.Container box)) return;
        ItemStack result = recipes.result(data, c, box.getInventory().getContents());
        if (result == null) { e.setCancelled(true); return; }
        e.setCancelled(false);
        e.setResult(result);
    }

    // ================================================================== players

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        p.undiscoverRecipes(recipes.crafts.keySet());   // owner 2026-11-05: no fake recipes
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (FishItems.isBlank(inv.getItem(i))) inv.setItem(i, null);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        end(e.getPlayer());
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        end(e.getPlayer());
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        end(e.getPlayer());
    }

    private void end(Player p) {
        show.giantCancel(p);
        Session s = sessions.remove(p.getUniqueId());
        if (s != null) {
            if (s.phase == Session.Phase.REEL) p.clearTitle();
            s.phase = Session.Phase.DONE;
            if (s.hook.isValid()) s.hook.remove();
            closeScreen(p);
        }
        mount.dismiss(p, false);
        hinted.remove(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (FishItems.isBlank(e.getItemDrop().getItemStack())) e.getItemDrop().remove();
    }

    /** Fathomkeeper full set: water breathing + dolphin's grace (refreshed every 2 s). */
    private void setBonus() {
        for (FishingData.SetDef sd : data.sets) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                int worn = 0;
                for (ItemStack a : p.getInventory().getArmorContents()) {
                    String id = FishItems.id(a);
                    if (id != null && sd.pieces.contains(id)) worn++;
                }
                if (worn < sd.pieces.size()) continue;
                for (String eff : sd.bonus.effects) {
                    PotionEffectType type = switch (eff) {
                        case "water_breathing" -> PotionEffectType.WATER_BREATHING;
                        case "dolphins_grace" -> PotionEffectType.DOLPHINS_GRACE;
                        case "conduit_power" -> PotionEffectType.CONDUIT_POWER;
                        case "night_vision" -> PotionEffectType.NIGHT_VISION;
                        default -> null;
                    };
                    if (type != null) p.addPotionEffect(new PotionEffect(type, 100, 0, true, false, true));
                }
                if (p.isInWater() && clock % 80 == 0) p.getWorld().spawnParticle(Particle.BUBBLE, p.getLocation().add(0, 1, 0), 4, 0.3, 0.5, 0.3, 0.02);
            }
        }
    }

    // ================================================================== admin helpers (commands)

    /** Builds a fish for /fish give. */
    ItemStack adminFish(Player to, FishingData.Species sp, List<FishingData.Variant> vs, Double kg) {
        double w = kg != null ? kg : CatchRoll.weight(sp, vs, new Angler.Stats(), new Random());
        return sp.isWeapon() ? FishItems.weapon(data, sp, w, to, 0) : FishItems.fish(data, sp, w, vs, to, 0, false);
    }

    /** Spawns a fishmonger at a location (admin). */
    Villager spawnMonger(Location at) {
        return mongers.spawn(at, data.settings.monger);
    }
}
