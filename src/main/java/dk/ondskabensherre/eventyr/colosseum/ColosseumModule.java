package dk.ondskabensherre.eventyr.colosseum;

import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The Colosseum: an endless wave arena floating high above the world (content/colosseum.json).
 *
 * Builds the arena once (batched), runs the gate / brazier / descend fixtures, owns the current {@link Run} and every
 * anti-cheese rule around it: protected blocks, no teleports/pearls/flight/elytra/commands for fighters, no outside
 * interference, spectators kept in the upper stands, enemies leashed to the ring, no drops from arena enemies.
 *
 * Other modules: {@link #protects(Location)} (e.g. the Heliarch must not target it) and {@link #inRun(Player)}.
 * Deaths in a run carry player PDC {@code eventyr:colosseum_death = 1} and keepInventory is set, so no corpse.
 */
public final class ColosseumModule implements Module, Listener {

    static final NamespacedKey DEATH = Keys.key("colosseum_death");
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor SAND = TextColor.color(0xE8D3A0);
    // EnumSet: in 26.3 CHORUS_FRUIT is an alias of CONSUMABLE_EFFECT, which Set.of rejects as a duplicate
    private static final Set<PlayerTeleportEvent.TeleportCause> BANNED = java.util.EnumSet.of(PlayerTeleportEvent.TeleportCause.ENDER_PEARL,
            PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT, PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT,
            PlayerTeleportEvent.TeleportCause.COMMAND, PlayerTeleportEvent.TeleportCause.SPECTATE,
            PlayerTeleportEvent.TeleportCause.NETHER_PORTAL, PlayerTeleportEvent.TeleportCause.END_PORTAL,
            PlayerTeleportEvent.TeleportCause.END_GATEWAY);

    private ColosseumDef def = new ColosseumDef();
    final Store store = new Store();
    final Delivery delivery = new Delivery(store);
    final Waves waves = new Waves();
    ArenaShape shape;
    ArenaBuilder builder;
    Fixtures fixtures;
    private ColosseumSignatures sigs;
    private Run run;
    private boolean built;
    private final Map<UUID, Long> allowedTeleports = new HashMap<>();
    private final Set<UUID> respawnAtGate = new HashSet<>();
    private final List<BukkitTask> tasks = new ArrayList<>();

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        loadDef();
        store.load();
        waves.reload(Eventyr.get().content());
        sigs = new ColosseumSignatures(this);
        sigs.register(AbilityModule.get());
        Bukkit.getPluginManager().registerEvents(sigs, Eventyr.get());
        registerCommands();
        registerTitles();
        for (Player p : Bukkit.getOnlinePlayers()) delivery.deliver(p);
        dk.ondskabensherre.eventyr.util.Targets.addAllies(allies);
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.ColosseumModule").runTaskTimer(Eventyr.get(), this::maintain, 40L, 10L));
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.ColosseumModule").runTaskLater(Eventyr.get(), this::setup, 40L);
    }

    /** Fighters in the same run are allies even across teams: their abilities never hit each other. */
    private final java.util.function.BiPredicate<Player, Player> allies = (a, b) -> fighter(a) && fighter(b);

    @Override
    public void disable() {
        dk.ondskabensherre.eventyr.util.Targets.removeAllies(allies);
        for (BukkitTask t : tasks) t.cancel();
        tasks.clear();
        if (run != null) {
            run.shutdown();
            run = null;
            if (builder != null) builder.domeOffNow();
        }
        if (builder != null) builder.cancel();
        if (fixtures != null) fixtures.remove();
        if (sigs != null) sigs.clear();
        CFx.shutdown();
        store.saveNow();
        for (Player p : Bukkit.getOnlinePlayers()) if (delivery.blocked(p))
            p.kick(Component.text("Colosseum inventory recovery is pending. Rejoin to retry safely."));
    }

    @Override
    public void reload() {
        loadDef();
        waves.reload(Eventyr.get().content());
        registerTitles();
        refreshBoard();
    }

    /** Champion first-kill titles and the shrine's titles (task 67). */
    private void registerTitles() {
        for (ColosseumDef.Champion c : def.champions)
            if (c.title_id != null) dk.ondskabensherre.eventyr.title.TitleModule.register(c.title_id, c.title_name, c.title_color, "Defeat " + c.name + " in the Colosseum.");
        for (ColosseumDef.ShopEntry e : def.shop)
            if (e.title_id != null) dk.ondskabensherre.eventyr.title.TitleModule.register(e.title_id, e.title_name, e.title_color,
                    "Bought at the Colosseum's Laurel Shrine (" + e.price + " laurels, best wave " + e.min_wave + "+).");
    }

    void openShop(Player p) {
        if (inRun(p)) { p.sendActionBar(Component.text("The shrine waits until your run is over.", SAND)); return; }
        p.openInventory(new Shop(this, p).getInventory());
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.8f, 1.2f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onShopClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Shop s) s.click(e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onShopDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Shop) e.setCancelled(true);
    }

    ColosseumDef def() {
        return def;
    }

    Run run() {
        return run;
    }

    /** Reads content/colosseum.json (copying it from the jar when missing or older than the jar's version). */
    private void loadDef() {
        Path file = Eventyr.get().contentDir().resolve("colosseum.json");
        try {
            String jar = null;
            try (InputStream in = Eventyr.get().getResource("content/colosseum.json")) {
                if (in != null) jar = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            boolean copy = !Files.exists(file);
            if (!copy && jar != null) {
                int have = version(Files.readString(file, StandardCharsets.UTF_8)), ship = version(jar);
                copy = ship > have;
            }
            if (copy && jar != null) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, jar, StandardCharsets.UTF_8);
            }
            def = Content.parse(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)), ColosseumDef.class);
            if (def == null) def = new ColosseumDef();
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "content/colosseum.json could not be loaded; using defaults", e);
            if (def == null) def = new ColosseumDef();
        }
    }

    private static int version(String json) {
        try {
            return JsonParser.parseString(json).getAsJsonObject().get("version").getAsInt();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Picks the site on first start, then builds (or repairs a dome left behind by a crash). */
    private void setup() {
        World main = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
        if (main == null) return;
        if (store.site == null) {
            Eventyr.get().getLogger().info("Colosseum: choosing a site...");
            ArenaBuilder.chooseSite(main, def, site -> {
                store.site = site;
                store.save();
                makeShape();
                startBuild();
            });
            return;
        }
        makeShape();
        if (shape == null) return;
        if (store.built < Store.DESIGN) startBuild();
        else {
            built = true;
            if (store.domeDirty) builder.repair(() -> { store.domeDirty = false; store.save(); });
            refreshBoard();
        }
    }

    private void makeShape() {
        Store.Site s = store.site;
        World w = Bukkit.getWorld(s.world());
        if (w == null) {
            Eventyr.get().getLogger().warning("Colosseum world '" + s.world() + "' is not loaded; the Colosseum is offline.");
            return;
        }
        shape = new ArenaShape(w, s.cx(), s.floor(), s.cz(), s.gx(), s.gy(), s.gz());
        builder = new ArenaBuilder(shape);
        fixtures = new Fixtures(shape);
    }

    private void startBuild() {
        if (shape == null) return;
        built = false;
        Eventyr.get().getLogger().info("Colosseum: building at " + shape.cx + " " + shape.floor + " " + shape.cz
                + " (gate " + shape.gx + " " + shape.gy + " " + shape.gz + ")");
        long started = System.currentTimeMillis();
        builder.build(() -> {
            built = true;
            store.built = Store.DESIGN;
            store.domeDirty = false;
            store.save();
            refreshBoard();
            Eventyr.get().getLogger().info("Colosseum: built in " + (System.currentTimeMillis() - started) / 1000 + " s");
        });
    }

    /** Every 10 ticks: fixtures, falling players, expired teleport passes. */
    private void maintain() {
        for (Player p : Bukkit.getOnlinePlayers()) delivery.deliver(p);
        if (shape == null || !built) return;
        long now = Bukkit.getCurrentTick();
        allowedTeleports.values().removeIf(until -> until < now);
        if (now % 100 < 10) fixtures.ensure(brazierLine(), boardText());
        Location probe = new Location(shape.world, shape.cx + 0.5, shape.floor - 30, shape.cz + 0.5);
        for (Player p : probe.getNearbyPlayers(100, 50)) {
            if (p.getLocation().getY() > shape.floor - 25 || p.isFlying() || p.isGliding() || p.getVelocity().getY() > -0.6) continue;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            p.sendActionBar(Component.text("The Herald's winds carry you down.", SAND));
            toGate(p, null);
        }
    }

    // ------------------------------------------------------------------ services for Run

    void music(Player p, String track) {
        if (track == null || track.isEmpty()) return;
        try {
            Class<?> c = Class.forName("dk.ondskabensherre.eventyr.audio.AudioModule");
            Method m = c.getMethod("music", Player.class, String.class);
            m.invoke(null, p, track);
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            // audio module not built
        } catch (ReflectiveOperationException e) {
            Eventyr.get().getLogger().fine("Colosseum music call failed: " + e);
        }
    }

    void allowTeleport(Player p) {
        allowedTeleports.put(p.getUniqueId(), (long) Bukkit.getCurrentTick() + 200);
    }

    /** Sends a player to the ground gate; {@code after} runs once they arrived. */
    void toGate(Player p, Runnable after) {
        if (shape == null) return;
        allowTeleport(p);
        p.setFallDistance(0);
        if (dk.ondskabensherre.eventyr.util.Travel.teleport(p, shape.gateSpot()) && after != null) after.run();
    }

    /** Outsiders may watch from the upper stands but never stand in or near the ring during a run; pets are sent away. */
    void kickOutsiders(Run r) {
        for (Player p : shape.center().getNearbyPlayers(ArenaShape.ISLAND_R + 2, 40)) {
            if (r.isFighter(p.getUniqueId()) || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (!shape.tooClose(p.getLocation(), def.spectators.min_distance)) continue;
            allowTeleport(p);
            p.teleport(shape.spectatorSpot());
            p.sendActionBar(Component.text(def.spectators.text, SAND));
        }
        for (Entity e : shape.world.getNearbyEntities(shape.center().add(0, 10, 0), 32, 14, 32,
                en -> en instanceof Tameable t && t.isTamed())) {
            if (shape.inInterior(e.getLocation())) e.teleport(shape.gateSpot());
        }
    }

    void runEnded(Run r) {
        if (run != r) return;
        run = null;
        builder.repair(() -> { store.domeDirty = false; store.save(); });
        refreshBoard();
    }

    // ------------------------------------------------------------------ public API

    private static ColosseumModule instance() {
        Eventyr e = Eventyr.get();
        return e == null ? null : e.module(ColosseumModule.class);
    }

    /** True if blocks at {@code l} belong to the Colosseum (arena, islands, ground gate): never destroy them. */
    public static boolean protects(Location l) {
        ColosseumModule m = instance();
        return m != null && m.shape != null && l != null && m.shape.protects(l);
    }

    /** Conservative horizontal protection for large authored blasts, including the ground gate. */
    public static boolean protectsBlast(Location at,double margin) {
        ColosseumModule m=instance();
        if(m==null||m.shape==null||!at.getWorld().equals(m.shape.world))return false;
        ArenaShape a=m.shape;
        return Math.hypot(at.getX()-(a.cx+.5),at.getZ()-(a.cz+.5))<=76+margin
            ||Math.abs(at.getX()-a.gx)<=7+margin&&Math.abs(at.getZ()-a.gz)<=7+margin;
    }

    /** The highest wave this player has reached (0 if never, or the module is off). For the wiki leaderboard. */
    public static int bestWave(java.util.UUID player) {
        ColosseumModule m = instance();
        return m == null || m.store == null ? 0 : m.store.best(player);
    }

    /** One leaderboard row (best wave ever), for the trophy hall. */
    public record BestWave(java.util.UUID id, String name, int wave, long when) {}

    /** Every player's best wave; empty while the module is off. */
    public static java.util.List<BestWave> board() {
        ColosseumModule m = instance();
        if (m == null || m.store == null) return java.util.List.of();
        return m.store.players.values().stream().map(b -> new BestWave(b.id(), b.name(), b.wave(), b.when())).toList();
    }

    /** True while the player fights in a Colosseum run. */
    public static boolean inRun(Player p) {
        ColosseumModule m = instance();
        return m != null && m.run != null && m.run.isFighter(p.getUniqueId());
    }

    private boolean fighter(Player p) {
        return run != null && run.isFighter(p.getUniqueId());
    }

    private Waves.Enemy enemy(Entity e) {
        return run == null || e == null ? null : run.enemies.get(e.getUniqueId());
    }

    // ------------------------------------------------------------------ starting / fixtures

    /** Admission is deliberately limited to a ready, idle arena floor; no mid-run wave changes. */
    public String ticketProblem(Player player) {
        if(shape==null || !built || builder==null || builder.busy() || !store.available())return "The arena is not ready.";
        if(run!=null || inRun(player))return "A run is already in progress. Your ticket stays.";
        if(!player.isOnline() || player.isDead() || player.isInsideVehicle()
                || player.getGameMode()!=GameMode.SURVIVAL && player.getGameMode()!=GameMode.ADVENTURE)return "Leave your vehicle and enter survival/adventure.";
        if(!shape.onFloor(player.getLocation()))return "Stand on the arena floor before using the ticket.";
        if(delivery.blocked(player))return "Your previous reward delivery must finish first.";
        return null;
    }
    public boolean startTicket(Player starter,int firstWave,java.util.function.BooleanSupplier receipt,Runnable cancelled) {
        if(firstWave!=20 && firstWave!=40 || ticketProblem(starter)!=null)return false;
        return startRun(starter,false,firstWave,receipt,cancelled);
    }
    private void startRun(Player starter, boolean force) { startRun(starter,force,1,null,null); }
    private boolean startRun(Player starter, boolean force,int firstWave,java.util.function.BooleanSupplier receipt,Runnable cancelled) {
        if (shape == null || !built || builder.busy()) {
            starter.sendMessage(Component.text("The Colosseum is still being prepared.", SAND));
            return false;
        }
        if (run != null) return false;
        if (!force && !shape.onFloor(starter.getLocation())) {
            starter.sendMessage(Component.text("Stand on the arena floor to begin.", SAND));
            return false;
        }
        List<Player> floor = new ArrayList<>();
        Location c = shape.center();
        for (Player p : c.getNearbyPlayers(ArenaShape.INNER + 1, 8)) {
            if (p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (shape.onFloor(p.getLocation())) floor.add(p);
        }
        if (floor.isEmpty()) {
            starter.sendMessage(Component.text("Nobody is standing on the arena floor.", SAND));
            return false;
        }
        floor.sort(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(c)));
        if (floor.remove(starter)) floor.addFirst(starter);
        List<Player> party = new ArrayList<>(floor.subList(0, Math.min(def.party.max_players, floor.size())));
        for (Player extra : floor.subList(party.size(), floor.size())) {
            extra.sendMessage(Component.text("The party is full (" + def.party.max_players + "). You watch from the stands.", SAND));
            allowTeleport(extra);
            extra.teleport(shape.spectatorSpot());
        }
        run = new Run(this, shape);
        if(firstWave>1)run.paidStart(firstWave,receipt,cancelled);
        run.start(party);
        fixtures.setBrazierText(Component.text("The games begin...", GOLD));
        return true;
    }

    private void useGate(Player p) {
        if (shape == null || !built) {
            p.sendMessage(Component.text("The Colosseum is still being raised. Try again in a moment.", SAND));
            return;
        }
        if (run != null) {
            allowTeleport(p);
            p.teleport(shape.spectatorSpot());
            p.sendMessage(Component.text("A run is in progress (wave " + run.wave + "). You take a seat in the upper stands.", SAND));
            return;
        }
        List<Player> going = new ArrayList<>();
        going.add(p);
        // the clicker, teammates nearby and anyone standing on the gate platform with them
        for (Player o : p.getLocation().getNearbyPlayers(8)) {
            if (o.equals(p) || o.isDead() || o.getGameMode() == GameMode.SPECTATOR) continue;
            boolean onPlatform = Math.abs(o.getLocation().getBlockX() - shape.gx) <= 5 && Math.abs(o.getLocation().getBlockZ() - shape.gz) <= 5;
            if (dk.ondskabensherre.eventyr.util.Targets.teammates(p, o) || onPlatform) going.add(o);
        }
        for (Player o : going) {
            allowTeleport(o);
            o.teleport(shape.arrival());
            o.setFallDistance(0);
            o.playSound(o.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.4f);
            CFx.p(o.getLocation().add(0, 1, 0), Particle.END_ROD, 30, 0.4, 0.05);
            o.sendMessage(Component.text("The Colosseum. Right-click the Herald's Brazier in the middle to begin a run.", GOLD));
        }
    }

    private void useBrazier(Player p) {
        if (run == null) startRun(p, false);
        else if (run.isFighter(p.getUniqueId())) run.continueVote(p);
        else p.sendActionBar(Component.text("A run is already in progress.", SAND));
    }

    private void useDescend(Player p) {
        if (fighter(p)) {
            p.sendActionBar(Component.text("Claim your spoils between waves to leave.", SAND));
            return;
        }
        toGate(p, null);
    }

    private Component brazierLine() {
        if (run != null && run.state == Run.State.BREATHER)
            return Component.text("Wave " + run.wave + " cleared", GOLD).append(Component.newline()).append(Component.text("right-click to fight on", SAND));
        if (run != null) return Component.text(run.state == Run.State.COUNTDOWN ? "The games begin..." : "Wave " + run.wave, GOLD);
        return Component.text("Herald's Brazier", GOLD).decorate(TextDecoration.BOLD).append(Component.newline())
                .append(Component.text("right-click to begin a run (up to " + def.party.max_players + " fighters)", SAND));
    }

    private Component boardText() {
        var b = Component.text().append(Component.text("Hall of Champions", GOLD).decorate(TextDecoration.BOLD));
        int i = 1;
        for (Store.PartyRun pr : store.parties) {
            if (i > 5) break;
            b.append(Component.newline()).append(Component.text(i++ + ". Wave " + pr.wave() + "  ", GOLD))
                    .append(Component.text(String.join(", ", pr.names()), NamedTextColor.WHITE));
        }
        if (i == 1) b.append(Component.newline()).append(Component.text("No runs yet. Be the first!", SAND));
        List<Store.Best> top = store.topPlayers(3);
        if (!top.isEmpty()) {
            b.append(Component.newline()).append(Component.text("Best fighters", SAND));
            for (Store.Best best : top) b.append(Component.newline()).append(titleOf(best.wave())).append(Component.text(best.name() + " - wave " + best.wave(), NamedTextColor.WHITE));
        }
        List<Store.Best> scores = store.topScores(3);
        if (!scores.isEmpty()) {
            b.append(Component.newline()).append(Component.text("Best run scores", SAND));
            for (Store.Best s : scores) b.append(Component.newline()).append(Component.text(s.name() + " - " + s.wave(), NamedTextColor.WHITE));
        }
        boolean header = false;
        for (ColosseumDef.Champion c : def.champions) {
            Store.ChampTime ct = store.champTimes.get(c.id);
            if (ct == null) continue;
            if (!header) { b.append(Component.newline()).append(Component.text("Fastest champion kills", SAND)); header = true; }
            b.append(Component.newline()).append(Component.text(c.name + " ", TextColor.color(CFx.color(c.color, Color.WHITE).asRGB())))
                    .append(Component.text(String.format(Locale.ROOT, "%.1fs  ", ct.ticks() / 20.0), GOLD))
                    .append(Component.text(ct.names(), NamedTextColor.WHITE));
        }
        return b.build();
    }

    private Component titleOf(int wave) {
        ColosseumDef.Title best = null;
        for (ColosseumDef.Title t : def.titles) if (wave >= t.wave && (best == null || t.wave > best.wave)) best = t;
        return best == null ? Component.empty()
                : Component.text("[" + best.title + "] ", TextColor.color(CFx.color(best.color, Color.WHITE).asRGB()));
    }

    private void refreshBoard() {
        if (fixtures != null && built) fixtures.ensure(brazierLine(), boardText());
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        var admin = (java.util.function.Predicate<CommandSourceStack>) s -> s.getSender().hasPermission("eventyr.admin");
        CommandHub.register(Commands.literal("colosseum")
                .executes(c -> { info(c.getSource().getSender()); return 1; })
                .then(Commands.literal("info").executes(c -> { info(c.getSource().getSender()); return 1; }))
                .then(Commands.literal("top").executes(c -> { top(c.getSource().getSender()); return 1; }))
                .then(Commands.literal("affixes").executes(c -> { affixes(c.getSource().getSender()); return 1; }))
                .then(Commands.literal("pot").executes(c -> { pot(c); return 1; }))
                .then(Commands.literal("continue").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p && run != null) run.continueVote(p);
                    return 1;
                }))
                .then(Commands.literal("claim").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) {
                        if (run != null && run.fighters.containsKey(p.getUniqueId())) run.claim(p);
                        else delivery.deliver(p);
                    }
                    return 1;
                }))
                .then(Commands.literal("vote").then(Commands.argument("option", IntegerArgumentType.integer(1, 3)).executes(c -> {
                    if (c.getSource().getSender() instanceof Player p && run != null) run.vote(p, IntegerArgumentType.getInteger(c, "option"));
                    return 1;
                })))
                .then(Commands.literal("shop").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) {
                        boolean near = shape != null && p.getWorld().equals(shape.world)
                                && (p.getLocation().distanceSquared(shape.gateSpot()) < 400 || shape.inArena(p.getLocation()));
                        if (near || p.hasPermission("eventyr.admin")) openShop(p);
                        else p.sendMessage(Component.text("The Laurel Shrine stands at the Colosseum gate (/colosseum info).", SAND));
                    }
                    return 1;
                }))
                .then(Commands.literal("laurels").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p)
                        p.sendMessage(Component.text("Laurel Tokens: " + store.tokens(p.getUniqueId()), TextColor.color(0x9FE07A)));
                    return 1;
                }))
                .then(Commands.literal("givelaurels").requires(admin).then(Commands.argument("n", IntegerArgumentType.integer(-100000, 100000)).executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) {
                        store.addTokens(p.getUniqueId(), IntegerArgumentType.getInteger(c, "n"));
                        store.save();
                        p.sendMessage("Laurel Tokens: " + store.tokens(p.getUniqueId()));
                    }
                    return 1;
                })))
                .then(Commands.literal("build").requires(admin).executes(c -> {
                    if (run != null) { c.getSource().getSender().sendMessage("End the run first (/colosseum reset)."); return 0; }
                    if (shape == null) setup(); else startBuild();
                    c.getSource().getSender().sendMessage("Colosseum build started.");
                    return 1;
                }))
                .then(Commands.literal("reset").requires(admin).executes(c -> {
                    if (run != null) run.end("The run was ended by an admin.");
                    else if (builder != null) builder.repair(() -> { });
                    c.getSource().getSender().sendMessage("Colosseum reset.");
                    return 1;
                }))
                .then(Commands.literal("start").requires(admin).executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) startRun(p, true);
                    return 1;
                }))
                .then(Commands.literal("tp").requires(admin).executes(c -> {
                    if (c.getSource().getSender() instanceof Player p && shape != null) { allowTeleport(p); dk.ondskabensherre.eventyr.util.Travel.teleport(p, shape.arrival()); }
                    return 1;
                }))
                .then(Commands.literal("wave").requires(admin)
                        .then(Commands.argument("n", IntegerArgumentType.integer(1, 999)).executes(c -> {
                            int n = IntegerArgumentType.getInteger(c, "n");
                            if (run == null) { c.getSource().getSender().sendMessage("No run in progress."); return 0; }
                            run.jumpTo(n);
                            c.getSource().getSender().sendMessage("Jumped to wave " + n + ".");
                            return 1;
                        }))), "The Colosseum: endless wave arena (info, top, affixes, pot, continue, claim, vote, shop, laurels)");
    }

    private void info(CommandSender s) {
        s.sendMessage(Component.text(def.name, GOLD).decorate(TextDecoration.BOLD));
        if (shape == null) {
            s.sendMessage(Component.text("The Colosseum has not been raised yet.", SAND));
            return;
        }
        s.sendMessage(Component.text("Gate: " + shape.gx + ", " + shape.gy + ", " + shape.gz + "  (follow the golden light pillar)", SAND));
        s.sendMessage(Component.text("Arena: " + shape.cx + ", " + (shape.floor + 1) + ", " + shape.cz + (built ? "" : "  - still being built"), SAND));
        if (s instanceof Player p) {
            int best = store.best(p.getUniqueId());
            s.sendMessage(Component.text("Your best: ", SAND).append(titleOf(best)).append(Component.text("wave " + best, NamedTextColor.WHITE)));
        }
        if (run != null) s.sendMessage(Component.text("Run in progress: wave " + run.wave + " (" + run.fighters.size() + " fighting)", SAND));
        s.sendMessage(Component.text("Up to " + def.party.max_players + " fighters. Waves never end; claim between waves or lose it all when you fall. "
                + "/colosseum top, /colosseum affixes", NamedTextColor.GRAY));
    }

    private void top(CommandSender s) {
        s.sendMessage(Component.text("Colosseum - best parties", GOLD).decorate(TextDecoration.BOLD));
        int i = 1;
        for (Store.PartyRun pr : store.parties) {
            if (i > 10) break;
            s.sendMessage(Component.text(i++ + ". wave " + pr.wave() + "  ", GOLD).append(Component.text(String.join(", ", pr.names()), NamedTextColor.WHITE)));
        }
        s.sendMessage(Component.text("Best fighters", GOLD).decorate(TextDecoration.BOLD));
        i = 1;
        for (Store.Best b : store.topPlayers(10)) {
            s.sendMessage(Component.text(i++ + ". ", GOLD).append(titleOf(b.wave())).append(Component.text(b.name() + " - wave " + b.wave(), NamedTextColor.WHITE)));
        }
    }

    private void affixes(CommandSender s) {
        s.sendMessage(Component.text("Elite affixes", GOLD).decorate(TextDecoration.BOLD));
        for (ColosseumDef.Affix a : def.affixes) {
            s.sendMessage(Component.text(a.name, TextColor.color(CFx.color(a.color, Color.WHITE).asRGB()))
                    .append(Component.text(" (wave " + a.min_wave + "+): " + a.description, NamedTextColor.GRAY)));
        }
        s.sendMessage(Component.text("Arena conditions (from wave " + def.modifiers.from_wave + ")", GOLD).decorate(TextDecoration.BOLD));
        for (ColosseumDef.Modifier m : def.modifiers.list) {
            s.sendMessage(Component.text(m.name, TextColor.color(CFx.color(m.color, Color.WHITE).asRGB()))
                    .append(Component.text(": " + m.text, NamedTextColor.GRAY)));
        }
    }

    private void pot(CommandContext<CommandSourceStack> c) {
        if (!(c.getSource().getSender() instanceof Player p)) return;
        Run.Fighter f = run == null ? null : run.fighters.get(p.getUniqueId());
        if (f == null) p.sendMessage(Component.text("You are not in a run.", SAND));
        else p.sendMessage(Component.text("Wave " + run.wave + ": ", SAND).append(f.pot.summary()));
    }

    // ------------------------------------------------------------------ interaction

    @EventHandler(priority = EventPriority.LOW)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        String role = Fixtures.role(e.getRightClicked());
        if (role == null || "text".equals(role)) return;
        e.setCancelled(true);
        Input.claim(e.getPlayer()); // the use-item click that may follow is not an ability
        switch (role) {
            case "brazier" -> useBrazier(e.getPlayer());
            case "gate" -> useGate(e.getPlayer());
            case "shrine" -> openShop(e.getPlayer());
            case "descend" -> useDescend(e.getPlayer());
            default -> { }
        }
    }

    /** A world station (LOWEST): brazier and gate win over held items, except a sneaking player's own item use. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || shape == null || !shape.protects(b.getLocation())) return;
        Player p = e.getPlayer();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getHand() == EquipmentSlot.HAND && !Input.skip(p) && !Input.sneakUse(p)) {
            Location l = b.getLocation();
            if (l.equals(shape.brazierBlock()) || (l.getBlockX() == shape.cx && l.getBlockZ() == shape.cz && Math.abs(l.getBlockY() - shape.floor - 3) <= 2)) {
                e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                Input.claim(p);
                useBrazier(p);
                return;
            }
            if (b.getType() == Material.BEACON && l.getBlockX() == shape.gx && l.getBlockZ() == shape.gz) {
                e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                Input.claim(p);
                useGate(p);
                return;
            }
        }
        if (p.getGameMode() != GameMode.CREATIVE) e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
    }

    // ------------------------------------------------------------------ block protection

    private boolean guarded(Location l, Player p) {
        return shape != null && shape.protects(l) && (p == null || p.getGameMode() != GameMode.CREATIVE || fighter(p));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingPlaceEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (guarded(e.getBlock().getLocation(), null)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (guarded(e.getBlock().getLocation(), null) && e.getNewState().getType() == Material.FIRE) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (guarded(e.getToBlock().getLocation(), null)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent e) {
        if (guarded(e.getBlock().getLocation(), e.getEntity() instanceof Player p ? p : null)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (shape != null) e.blockList().removeIf(b -> shape.protects(b.getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (shape != null) e.blockList().removeIf(b -> shape.protects(b.getLocation()));
    }

    // ------------------------------------------------------------------ movement rules

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        Long pass = allowedTeleports.remove(p.getUniqueId());
        if (pass != null && pass >= Bukkit.getCurrentTick()) return;
        if (run == null || shape == null) return;
        if (fighter(p)) {
            if (BANNED.contains(e.getCause()) || !shape.inInterior(e.getTo())) {
                e.setCancelled(true);
                p.sendActionBar(Component.text("The dome holds you in the ring.", SAND));
            }
            return;
        }
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        if (shape.tooClose(e.getTo(), def.spectators.min_distance)) {
            e.setCancelled(true);
            p.sendActionBar(Component.text(def.spectators.text, SAND));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityTeleport(EntityTeleportEvent e) {
        if (run == null || e.getTo() == null) return;
        if (enemy(e.getEntity()) != null && !shape.inInterior(e.getTo())) e.setCancelled(true);
        else if (e.getEntity() instanceof Tameable t && t.isTamed() && shape.inArena(e.getTo())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (run == null || !(e.getEntity().getShooter() instanceof Player p)) return;
        if (fighter(p)) {
            if (e.getEntity() instanceof EnderPearl) {
                e.setCancelled(true);
                p.sendActionBar(Component.text("Ender pearls do not work in the arena.", SAND));
            }
        } else if (shape.inArena(p.getLocation()) && p.getGameMode() != GameMode.CREATIVE) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("Spectators cannot interfere.", SAND));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        if (fighter(e.getPlayer()) && e.getItem().getType() == Material.CHORUS_FRUIT) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Component.text("Chorus fruit does not work in the arena.", SAND));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && fighter(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFlight(PlayerToggleFlightEvent e) {
        if (e.isFlying() && fighter(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().setFlying(false);
            e.getPlayer().sendActionBar(Component.text("No flying in the ring.", SAND));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMount(EntityMountEvent e) {
        if (e.getEntity() instanceof Player p && fighter(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!fighter(e.getPlayer())) return;
        String label = e.getMessage().length() > 1 ? e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT) : "";
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        if (def.allowed_commands.contains(label)) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(Component.text("That command is blocked while you fight in the Colosseum. Claim between waves to leave.", SAND));
    }

    // ------------------------------------------------------------------ combat rules

    /** The player responsible for an attack (directly, by projectile, by ability damage source or as a summon's owner). */
    private static Player responsible(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Player p) return p;
        if (d instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        Entity cause = e.getDamageSource().getCausingEntity();
        if (cause instanceof Player p) return p;
        UUID owner = Waves.ownerOf(d);
        if (owner == null && d instanceof Tameable t && t.isTamed()) owner = t.getOwnerUniqueId();
        return owner == null ? null : Bukkit.getPlayer(owner);
    }

    private Waves.Enemy source(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        Waves.Enemy en = enemy(d);
        if (en == null && d instanceof Projectile pr && pr.getShooter() instanceof Entity s) en = enemy(s);
        if (en == null) en = enemy(e.getDamageSource().getCausingEntity());
        return en;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamageFilter(EntityDamageByEntityEvent e) {
        if (run == null) return;
        Entity victim = e.getEntity();
        Waves.Enemy targetEnemy = enemy(victim);
        Waves.Enemy from = source(e);
        Player who = responsible(e);
        if (targetEnemy != null) {
            if (from != null) e.setCancelled(true); // no infighting
            else if (who == null || !fighter(who)) e.setCancelled(true); // outsiders cannot help
            return;
        }
        if (victim instanceof Player vp) {
            if (fighter(vp)) {
                if (from == null && who != null && !vp.equals(who)) e.setCancelled(true); // no friendly fire, no outsiders
                else if (from == null && who == null && !Affixes.internal) e.setCancelled(true);
            } else if (from != null) {
                e.setCancelled(true); // spectators are never hit
            }
        } else if (from != null && shape.inArena(victim.getLocation()) && !(victim instanceof Tameable t && t.isTamed() && fighterOwned(t))) {
            UUID owner = Waves.ownerOf(victim);
            if (owner == null || !run.isFighter(owner)) e.setCancelled(true);
        }
    }

    private boolean fighterOwned(Tameable t) {
        return t.getOwnerUniqueId() != null && run != null && run.isFighter(t.getOwnerUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamageScale(EntityDamageByEntityEvent e) {
        if (run == null || Affixes.internal) return;
        Waves.Enemy from = source(e);
        if (from != null && e.getEntity() instanceof Player) {
            e.setDamage(e.getDamage() * from.damageMult * from.rage);
            return;
        }
        Waves.Enemy target = enemy(e.getEntity());
        Player who = responsible(e);
        if (target != null && who != null && target.has("warded")) {
            e.setDamage(e.getDamage() * Affixes.ward(target, who.getLocation().distance(target.e.getLocation())));
        }
        if (target != null && who != null) {
            double m = run.incomingMult(target, who);
            if (m != 1) e.setDamage(e.getDamage() * m);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageDone(EntityDamageByEntityEvent e) {
        if (run == null) return;
        Waves.Enemy target = enemy(e.getEntity());
        if (target != null) {
            Player who = responsible(e);
            run.enemyHurt(target, who != null && fighter(who) ? who : null, e.getFinalDamage());
            return;
        }
        Waves.Enemy from = source(e);
        if (from != null && e.getEntity() instanceof Player p && fighter(p) && !Affixes.internal) Affixes.onDealt(from, p, e.getFinalDamage());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Waves.Enemy en = enemy(dead);
        if (en != null) {
            run.enemyDied(en, e);
            return;
        }
        if (dead.getPersistentDataContainer().has(Waves.ENEMY)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (run == null || enemy(e.getEntity()) == null || e.getTarget() == null) return;
        if (e.getTarget() instanceof Player p && fighter(p)) return;
        UUID owner = Waves.ownerOf(e.getTarget());
        if (owner != null && run.isFighter(owner)) return;
        if (e.getTarget() instanceof Tameable t && t.isTamed() && fighterOwned(t)) return;
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        if (e instanceof EntityCombustByEntityEvent || e instanceof EntityCombustByBlockEvent) return;
        if (enemy(e.getEntity()) != null) e.setCancelled(true); // no burning in the sun
    }

    @EventHandler(ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        if (run == null || !(e.getEntity().getShooter() instanceof Player thrower) || fighter(thrower)) return;
        for (LivingEntity le : List.copyOf(e.getAffectedEntities())) {
            if (enemy(le) != null || (le instanceof Player p && fighter(p))) e.setIntensity(le, 0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent e) {
        if (run == null || !(e.getEntity().getSource() instanceof Player thrower) || fighter(thrower)) return;
        e.getAffectedEntities().removeIf(le -> enemy(le) != null || (le instanceof Player p && fighter(p)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (shape == null || !shape.inArena(e.getLocation())) return;
        switch (e.getSpawnReason()) {
            case NATURAL, CHUNK_GEN, PATROL, SPAWNER, TRIAL_SPAWNER, REINFORCEMENTS, JOCKEY, MOUNT, VILLAGE_INVASION, RAID -> {
                e.setCancelled(true);
                return;
            }
            default -> { }
        }
        if (run == null || !(e.getEntity() instanceof Enemy) || !shape.inInterior(e.getLocation())) return;
        LivingEntity le = e.getEntity();
        Run r = run;
        CFx.later(1, () -> {
            if (r != run || !le.isValid() || r.enemies.containsKey(le.getUniqueId())) return;
            UUID owner = Waves.ownerOf(le);
            if (owner != null && (r.isFighter(owner) || Bukkit.getPlayer(owner) != null)) return;
            r.adopt(le);
        });
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            String id = en.getPersistentDataContainer().get(Waves.ENEMY, PersistentDataType.STRING);
            if (id != null && (run == null || !run.id.equals(id))) en.remove();
        }
    }

    // ------------------------------------------------------------------ death / join / quit

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!fighter(p)) return;
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setShouldDropExperience(false);
        p.getPersistentDataContainer().set(DEATH, PersistentDataType.BYTE, (byte) 1);
        respawnAtGate.add(p.getUniqueId());
        run.died(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (!respawnAtGate.remove(p.getUniqueId()) || shape == null) return;
        e.setRespawnLocation(shape.gateSpot());
        p.getPersistentDataContainer().remove(DEATH);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        allowedTeleports.remove(p.getUniqueId());
        if (fighter(p)) run.forfeit(p, "disconnected");
    }

    // A player-data save can fail after an inventory mutation. Keep that inventory closed to transfers
    // until the queued delivery has successfully saved the same progress again.
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && delivery.blocked(p)) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && delivery.blocked(p)) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryDrop(org.bukkit.event.player.PlayerDropItemEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && delivery.blocked(p)) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryInteract(PlayerInteractEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryEntity(PlayerInteractEntityEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryCommand(PlayerCommandPreprocessEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryPlace(BlockPlaceEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryBreak(BlockBreakEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryDeath(PlayerDeathEvent e) {
        if (!delivery.blocked(e.getEntity())) return;
        e.getDrops().clear(); e.setDroppedExp(0); e.setKeepInventory(true); e.setKeepLevel(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryBucket(PlayerBucketEmptyEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliveryBucket(PlayerBucketFillEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void deliverySwap(org.bukkit.event.player.PlayerSwapHandItemsEvent e) {
        if (delivery.blocked(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.getPersistentDataContainer().has(Run.IN_RUN)) { delivery.deliver(p); return; }
        p.getPersistentDataContainer().remove(Run.IN_RUN);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.ColosseumModule").runTaskLater(Eventyr.get(), () -> {
            if (!p.isOnline() || shape == null) return;
            p.sendMessage(Component.text("You left the Colosseum mid-run; your spoils from that run are gone.", SAND));
            toGate(p, () -> delivery.deliver(p));
        }, 5L);
    }
}
