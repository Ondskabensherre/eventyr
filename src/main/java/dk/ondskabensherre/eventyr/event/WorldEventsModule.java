package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/** Configurable, single-event scheduler with countdowns, safe scenery and durable crate payouts. */
public final class WorldEventsModule implements Module, Listener {
    static final NamespacedKey ENTITY = Keys.key("world_event_entity");
    static final NamespacedKey MAP = Keys.key("world_event_map");
    private final Map<String, Owed> owed = new LinkedHashMap<>();
    private final Set<Player> viewers = new HashSet<>();
    private final BossBar bar = BossBar.bossBar(Component.text("World event"), 1, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
    private BukkitTask task;
    private EventRun active;
    private String queued;
    private int countdown, clock, rotation;
    private int configuredInterval;
    private long next;
    private boolean writable = true;
    private Path file;
    private record Owed(UUID player, String event) {}

    @Override public void enable() {
        file = Eventyr.get().getDataPath().resolve("world-events.yml");
        load();
        configuredInterval = interval();
        WorldEventModule legacy = Eventyr.get().module(WorldEventModule.class);
        if (legacy != null && (legacy.current().equals("blood_moon") || legacy.current().equals("starfall"))) legacy.end();
        if (next == 0) { next = EventRules.next(now(), interval()); save(); }
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.event.WorldEventsModule").runTaskTimer(Eventyr.get(), this::tick, 1, 1);
        CommandHub.register(Commands.literal("events").executes(ctx -> {
            ctx.getSource().getSender().sendMessage(Component.text(status(), NamedTextColor.LIGHT_PURPLE)); return 1;
        }).then(Commands.literal("map").executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p && active instanceof TreasureEvent treasure) treasure.giveMap(p);
            else ctx.getSource().getSender().sendMessage("No Treasure Hunt is running.");
            return 1;
        })), "World-event status; /events map collects the shared treasure map");
        // Only already loaded entities are inspected, once at enable; never load a chunk for cleanup.
        for (World w : Bukkit.getWorlds()) for (org.bukkit.Chunk chunk : w.getLoadedChunks()) cleanup(chunk.getEntities());
        for (Player p : Bukkit.getOnlinePlayers()) cleanMaps(p);
    }

    @Override public void disable() {
        if (task != null) task.cancel();
        stop(false);
        for (Player p : new ArrayList<>(viewers)) p.hideBossBar(bar);
        viewers.clear();
    }

    @Override public void reload() {
        Eventyr.get().reloadConfig();
        if (configuredInterval != interval()) { configuredInterval = interval(); next = EventRules.next(now(), interval()); save(); }
        if (!automatic()) stop(true);
    }

    static WorldEventsModule get() { return Eventyr.get().module(WorldEventsModule.class); }
    static boolean scheduledBlood(World w) {
        WorldEventsModule module = get();
        return module != null && module.active instanceof BloodMoonEvent && module.active.world.equals(w) && !module.active.done;
    }
    boolean automatic() { return Eventyr.get().getConfig().getBoolean("world_events.enabled", true); }
    boolean busy() { return active != null || queued != null; }
    private int interval() { return Eventyr.get().getConfig().getInt("world_events.interval_seconds", 10800); }
    int duration(String id, int fallback) { return Math.clamp(Eventyr.get().getConfig().getInt("world_events.duration_seconds." + id, fallback), 60, 1800); }
    int bloodMinimum() { return Math.clamp(Eventyr.get().getConfig().getInt("world_events.blood_minimum_outside_seconds", 180), 60, 480); }
    private int minimum() { return Math.clamp(Eventyr.get().getConfig().getInt("world_events.minimum_players", 2), 1, 6); }
    private int countdownLength() { return Math.clamp(Eventyr.get().getConfig().getInt("world_events.countdown_seconds", 60), 10, 300); }
    private boolean bloodReady(World w) { return EventRules.bloodStart(w.getTime()) && EventRules.bloodFits(w.getTime(), countdownLength(), bloodMinimum()); }
    private static long now() { return System.currentTimeMillis() / 1000; }

    World world() {
        String configured = Eventyr.get().getConfig().getString("world_events.world", "");
        if (!configured.isBlank()) {
            World w = Bukkit.getWorld(configured);
            return w != null && w.getEnvironment() == World.Environment.NORMAL ? w : null;
        }
        return Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst().orElse(null);
    }

    static boolean playing(Player p) {
        return p.isOnline() && !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }
    List<Player> players(World w) { return w.getPlayers().stream().filter(WorldEventsModule::playing).toList(); }
    static boolean outside(Player p) { return p.getLocation().getBlock().getLightFromSky() >= 12 && !p.isInsideVehicle(); }

    private void tick() {
        try {
            if (active != null && !active.done) active.tick();
            if (++clock % 20 == 0) second();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "World event aborted safely", e);
            stop(true);
        }
    }

    private void second() {
        if (clock % 100 == 0 && writable) pay();
        World w = world();
        if (active != null) {
            if (active.world != w || players(active.world).isEmpty()) { stop(true); return; }
            active.seconds++;
            active.second();
            if (active.done) { stop(false); return; }
            show(active.world, title(active.id) + " • " + active.seconds + "s | /events", 1);
            return;
        }
        if (w == null || !writable) return;
        if (queued != null) {
            if (players(w).size() < minimum()) { queued = null; hide(); next = now() + 300; save(); announce("World event postponed: not enough players remain. Retrying in five minutes."); return; }
            if (--countdown >= 0) {
                if (countdown == 60 || countdown == 30 || countdown == 10 || countdown <= 5) announce(title(queued) + " begins in " + countdown + "s!");
                show(w, title(queued) + " in " + countdown + "s", Math.clamp(countdown / 60f, 0, 1));
            }
            if (countdown <= 0) { String id = queued; queued = null; launch(id, w); }
            return;
        }
        WorldEventModule legacy = Eventyr.get().module(WorldEventModule.class);
        boolean busy = legacy != null && !"none".equals(legacy.current());
        if (!automatic() || !EventRules.ready(now(), next, players(w).size(), minimum(), busy)) return;
        List<String> enabled = enabledEvents();
        if (enabled.isEmpty()) return;
        String id = enabled.get(Math.floorMod(rotation, enabled.size()));
        if (id.equals("blood_moon") && !bloodReady(w)) return;
        rotation++;
        next = EventRules.next(now(), interval());
        if (!save()) return;
        queue(id);
    }

    /** Removed by the owner 2026-11-05 ("all trash"): never scheduled or requested again, whatever a config says. */
    static final java.util.Set<String> REMOVED = java.util.Set.of("meteor_shower", "blood_moon", "treasure_hunt", "rift_surge"); // rift_surge removed by owner 2026-11-06

    private List<String> enabledEvents() {
        List<String> configured = Eventyr.get().getConfig().getStringList("world_events.events");
        List<String> base = Eventyr.get().getConfig().contains("world_events.events") ? configured : EventRules.IDS;
        return base.stream().map(EventRules::canonical).filter(EventRules.IDS::contains)
            .filter(id -> !REMOVED.contains(id)).distinct().toList();
    }

    public boolean request(String id) {
        if (id == null || REMOVED.contains(EventRules.canonical(id))) return false;
        id = EventRules.canonical(id);
        World w = world();
        if (!EventRules.IDS.contains(id) || w == null || !writable || players(w).size() < minimum()) return false;
        if (id.equals("blood_moon") && !bloodReady(w)) return false;
        stop(true);
        WorldEventModule legacy = Eventyr.get().module(WorldEventModule.class);
        if (legacy != null) legacy.end();
        next = EventRules.next(now(), interval());
        if (!save()) return false;
        queue(id); return true;
    }

    private void queue(String id) {
        queued = id;
        countdown = countdownLength();
        announce(title(id) + " in " + countdown + "s. " + instructions(id));
    }

    private void launch(String id, World w) {
        hide();
        if (id.equals("blood_moon") && !EventRules.bloodFits(w.getTime(), 0, bloodMinimum())) { announce("Blood Moon postponed: not enough night remains for a fair survival reward."); return; }
        active = switch (id) {
            case "meteor_shower" -> new MeteorEvent(this, w);
            case "blood_moon" -> new BloodMoonEvent(this, w);
            case "merchant_caravan" -> new CaravanEvent(this, w);
            case "rift_surge" -> new RiftEvent(this, w);
            case "treasure_hunt" -> new TreasureEvent(this, w);
            default -> throw new IllegalArgumentException(id);
        };
        if (!active.start()) { announce(title(id) + " postponed: no safe loaded site is available."); stop(false); next = now() + 300; save(); return; }
        announce(title(id) + " has begun! " + instructions(id));
        for (Player p : players(w)) p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.7f, 0.7f);
    }

    public void stop(boolean announce) {
        queued = null;
        if (active != null) {
            if (announce && !active.done) announce(title(active.id) + " ended without a completion reward.");
            EventRun ending = active;
            active = null; // Removal events cannot re-enter a run while its entities are being destroyed.
            ending.done = true;
            ending.close();
        }
        hide();
        for (Player p : Bukkit.getOnlinePlayers()) cleanMaps(p);
    }

    public String status() {
        if (active != null) return title(active.id) + ": " + instructions(active.id);
        if (queued != null) return title(queued) + " in " + countdown + "s.";
        if (!writable) return "World events paused: the reward journal is unavailable.";
        if (!automatic()) return "Automatic world events are disabled.";
        if (enabledEvents().isEmpty()) return "No automatic world events are configured.";
        return "Next world event in " + Math.max(0, next - now()) + "s (needs " + minimum() + " players; Blood Moon waits for dusk).";
    }
    static String title(String id) {
        return switch (id) {
            case "meteor_shower" -> "Meteor Shower"; case "blood_moon" -> "Blood Moon";
            case "merchant_caravan" -> "Merchant Caravan"; case "rift_surge" -> "Rift Surge";
            case "treasure_hunt" -> "Treasure Hunt"; default -> id;
        };
    }
    private static String instructions(String id) {
        return switch (id) {
            case "meteor_shower" -> "Race to the announced impacts; click glowing ore to mine it!";
            case "blood_moon" -> "Survive outside until dawn (75% outdoors, no deaths or leaving). Hostile drops are doubled.";
            case "merchant_caravan" -> "Escort the wagon along its marked route and defeat its raiders.";
            case "rift_surge" -> "Stand near a rift and sneak to seal it; close every portal!";
            case "treasure_hunt" -> "Use /events map. First to dig at the map's X wins!";
            default -> "";
        };
    }
    void announce(String text) { Bukkit.broadcast(Component.text("[World Event] " + text, NamedTextColor.LIGHT_PURPLE)); }
    static String coords(Location at) { return at.getWorld().getName() + " " + at.getBlockX() + ", " + at.getBlockY() + ", " + at.getBlockZ(); }

    private void show(World w, String text, float progress) {
        bar.name(Component.text(text)); bar.progress(progress);
        for (Player p : new ArrayList<>(viewers)) if (!p.isOnline() || !p.getWorld().equals(w)) { p.hideBossBar(bar); viewers.remove(p); }
        for (Player p : w.getPlayers()) if (viewers.add(p)) p.showBossBar(bar);
    }
    private void hide() { for (Player p : viewers) p.hideBossBar(bar); viewers.clear(); }

    /** Sample natural, exposed ground in loaded chunks only; no chunk generation or teleportation. */
    Location site(Player anchor, double min, double max) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 64; i++) {
            double angle = random.nextDouble(Math.PI * 2), radius = random.nextDouble(min, max);
            Location at = surface(anchor.getWorld(), (int) Math.floor(anchor.getX() + Math.cos(angle) * radius),
                    (int) Math.floor(anchor.getZ() + Math.sin(angle) * radius));
            if (at != null) return at;
        }
        return null;
    }
    Location surface(World w, int x, int z) {
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return null;
        Location probe = new Location(w, x + 0.5, w.getMinHeight() + 1, z + 0.5);
        if (!w.getWorldBorder().isInside(probe)) return null;
        Block ground = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (!Set.of(Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.PODZOL, Material.MYCELIUM,
                Material.STONE, Material.SAND, Material.RED_SAND, Material.GRAVEL, Material.SNOW_BLOCK, Material.MOSS_BLOCK).contains(ground.getType())) return null;
        if (ground.getY() >= w.getMaxHeight() - 5) return null;
        Location at = ground.getLocation().add(0.5, 1, 0.5);
        if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable() || at.getBlock().isLiquid()
                || at.getBlock().getLightFromSky() < 12) return null;
        return at;
    }

    void reward(UUID run, UUID player, String event) {
        String receipt = run + ":" + player;
        if (!writable || owed.containsKey(receipt)) return;
        owed.put(receipt, new Owed(player, event));
        if (!save()) return;
        pay();
    }
    private void pay() {
        boolean changed = false;
        for (var entry : new ArrayList<>(owed.entrySet())) {
            Owed payment = entry.getValue();
            if (CrateModule.awardEvent(payment.player(), payment.event(), entry.getKey())) { owed.remove(entry.getKey()); changed = true; }
        }
        if (changed) save();
    }
    private boolean save() {
        if (!writable) return false;
        YamlConfiguration y = new YamlConfiguration();
        y.set("next", next); y.set("rotation", rotation);
        for (var entry : owed.entrySet()) {
            String path = "owed." + entry.getKey(); y.set(path + ".player", entry.getValue().player().toString()); y.set(path + ".event", entry.getValue().event());
        }
        try {
            Files.createDirectories(file.getParent()); Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, y.saveToString()); Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); return true;
        } catch (IOException | RuntimeException e) { storageFailure(e); return false; }
    }
    private void load() {
        if (!Files.exists(file)) return;
        try {
            YamlConfiguration y = new YamlConfiguration(); y.load(file.toFile()); next = y.getLong("next"); rotation = y.getInt("rotation");
            var pending = y.getConfigurationSection("owed");
            if (pending != null) for (String receipt : pending.getKeys(false)) {
                String path = "owed." + receipt; String id = y.getString(path + ".event");
                if (!EventRules.IDS.contains(id)) throw new IOException("Unknown event reward " + id);
                owed.put(receipt, new Owed(UUID.fromString(y.getString(path + ".player")), id));
            }
        } catch (Exception e) { storageFailure(e); }
    }
    private void storageFailure(Exception e) {
        writable = false; Eventyr.get().getLogger().log(Level.SEVERE, "World-event journal unavailable; scheduling/payouts paused until code reload", e);
    }

    private boolean ours(Entity e) { return e != null && e.getPersistentDataContainer().has(ENTITY); }
    private void cleanup(Entity[] entities) { for (Entity entity : entities) if (ours(entity)) entity.remove(); }
    private void cleanMaps(Player p) {
        for (int slot = 0; slot < p.getInventory().getSize(); slot++) {
            var item = p.getInventory().getItem(slot);
            if (item == null) continue;
            String token = item.getPersistentDataContainer().get(MAP, PersistentDataType.STRING);
            if (token != null && (active == null || !token.equals(active.token.toString()))) p.getInventory().setItem(slot, null);
        }
    }
    @EventHandler public void join(PlayerJoinEvent e) { cleanMaps(e.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent e) { if (active != null) active.lost(e.getPlayer()); viewers.remove(e.getPlayer()); }
    @EventHandler public void death(PlayerDeathEvent e) {
        if (active != null) active.lost(e.getEntity());
        e.getDrops().removeIf(s -> s.getPersistentDataContainer().has(MAP));
    }
    @EventHandler public void changeWorld(PlayerChangedWorldEvent e) { if (active != null) active.lost(e.getPlayer()); cleanMaps(e.getPlayer()); }
    @EventHandler(ignoreCancelled = true) public void bed(PlayerBedEnterEvent e) {
        if (scheduledBlood(e.getPlayer().getWorld())) { e.setCancelled(true); e.getPlayer().sendMessage("The Blood Moon keeps you awake until dawn."); }
    }
    @EventHandler public void loadChunk(ChunkLoadEvent e) { cleanup(e.getChunk().getEntities()); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR) public void unloadChunk(ChunkUnloadEvent e) {
        if (active != null && active.entities.stream().anyMatch(n -> n.isValid() && n.getLocation().getBlockX() >> 4 == e.getChunk().getX()
                && n.getLocation().getBlockZ() >> 4 == e.getChunk().getZ() && n.getWorld().equals(e.getWorld()))) stop(true);
        cleanup(e.getChunk().getEntities());
    }
    @EventHandler(ignoreCancelled = true) public void unloadWorld(WorldUnloadEvent e) { if (active != null && active.world.equals(e.getWorld())) stop(true); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void interact(PlayerInteractEntityEvent e) {
        if (!ours(e.getRightClicked())) return;
        e.setCancelled(true);
        if (active != null && e.getHand() == EquipmentSlot.HAND && !Input.skip(e.getPlayer())) { Input.claim(e.getPlayer()); active.use(e.getPlayer(), e.getRightClicked()); }
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void attack(PrePlayerAttackEntityEvent e) {
        if (!ours(e.getAttacked()) || e.getAttacked() instanceof LivingEntity) return;
        e.setCancelled(true);
        if (active != null && !Input.skip(e.getPlayer())) { Input.claim(e.getPlayer()); active.use(e.getPlayer(), e.getAttacked()); }
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void dig(BlockDamageEvent e) {
        if (active instanceof TreasureEvent treasure && treasure.at(e.getBlock())) { e.setCancelled(true); active.dig(e.getPlayer(), e.getBlock()); }
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void click(PlayerInteractEvent e) {
        if (active instanceof TreasureEvent treasure && e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.LEFT_CLICK_BLOCK
                && e.useInteractedBlock() != org.bukkit.event.Event.Result.DENY && e.getClickedBlock() != null && treasure.at(e.getClickedBlock())) {
            e.setCancelled(true); active.dig(e.getPlayer(), e.getClickedBlock());
        }
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR) public void spawn(CreatureSpawnEvent e) {
        if (active instanceof BloodMoonEvent blood && e.getEntity() instanceof Monster mob && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) blood.strengthen(mob);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void mobDeath(EntityDeathEvent e) {
        if (!ours(e.getEntity())) return;
        if (active != null && e.getEntity().getKiller() != null) active.killed(e.getEntity().getKiller(), e.getEntity());
        e.getDrops().clear(); e.setDroppedExp(0);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void damage(EntityDamageByEntityEvent e) {
        Entity source = e.getDamager();
        if (source instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) source = shooter;
        // The hard night threatens players; pets, villagers and decorative entities stay safe.
        if (source instanceof Monster && scheduledBlood(source.getWorld()) && !(e.getEntity() instanceof Player) && !ours(e.getEntity())) {
            e.setCancelled(true); return;
        }
        if (ours(source)) {
            if (e.getEntity() instanceof Player p) {
                if (source instanceof org.bukkit.entity.IronGolem || active == null || !active.participant(p)) e.setCancelled(true);
                else if (e.getDamage() > 6) e.setDamage(6);
            } else if (!ours(e.getEntity())) e.setCancelled(true);
        }
        if (ours(e.getEntity()) && source instanceof Player p && (active == null || !active.participant(p))) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST) public void target(EntityTargetLivingEntityEvent e) {
        if (!ours(e.getEntity()) || e.getTarget() == null) return;
        if (e.getTarget() instanceof Player p) { if (e.getEntity() instanceof org.bukkit.entity.IronGolem || active == null || !active.participant(p)) e.setCancelled(true); }
        else if (!ours(e.getTarget())) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void explode(EntityExplodeEvent e) {
        if (ours(e.getEntity()) || scheduledBlood(e.getLocation().getWorld())) e.blockList().clear();
    }
    @EventHandler(ignoreCancelled = true) public void changeBlock(EntityChangeBlockEvent e) {
        if (ours(e.getEntity()) || (e.getEntity() instanceof Monster && scheduledBlood(e.getBlock().getWorld()))) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void trample(EntityInteractEvent e) {
        if (ours(e.getEntity()) || (e.getEntity() instanceof Monster && scheduledBlood(e.getBlock().getWorld()))) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void pickup(EntityPickupItemEvent e) { if (ours(e.getEntity())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void drop(EntityDropItemEvent e) { if (ours(e.getEntity())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void combust(EntityCombustEvent e) { if (ours(e.getEntity())) e.setCancelled(true); }
}
