package dk.ondskabensherre.eventyr.trophy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Task 58: /trophyhall, the Hall of Records. A long Norse/marble gallery in its own small world ({@link HallWorld})
 * where every alcove is one record ({@link Exhibits}): the holder's statue with their skin, a live board with the
 * top five, heads of the runners-up. Records live in plugins/Eventyr/trophyhall.json ({@link Ledger}).
 *
 * <p>Only legitimate survival play counts. A player is "clean" unless they are in creative or spectator, used a
 * cheat/admin command (or were named by one, or by the console) in the last five minutes, changed game mode
 * through creative/spectator in the last five minutes, stand in the practice world or in the Hall. Kills of
 * command-summoned creatures never count; test bosses, practice fights and shadow kills never reach the hooks.
 *
 * <p>The week's #1 in each crowned category wears a cosmetic title and a small particle aura for the next week;
 * all-time #1s keep their statue. The Hall world loads on the first visit and unloads a minute after the last
 * visitor leaves; leaving (command, the exit door, quitting, a crash) always returns players where they came from.
 */
public final class TrophyModule implements Module, Listener {

    static final String TAG = "eventyr_trophyhall";
    static final int REFRESH_TICKS = 40;
    private static final long TAINT_MS = 5 * 60_000L;
    private static final long HURT_MS = 8_000L;
    private static final long EMPTY_UNLOAD_MS = 60_000L;
    private static final String MUSIC = "region_hush_cathedral";

    /** Vanilla and Eventyr command roots that cheat or administrate (any use taints the sender and named players). */
    private static final Set<String> ADMIN_ROOTS = Set.of("gamemode", "gm", "gmc", "gms", "gma", "gmsp", "give", "i", "item",
            "summon", "kill", "tp", "teleport", "tphere", "effect", "enchant", "xp", "experience", "attribute", "data",
            "execute", "setblock", "fill", "clone", "loot", "damage", "ride", "fly", "god", "heal", "feed", "invsee",
            "testing", "eventyr", "gmlimit", "gmonly", "owner", "showcase", "cooldown", "stresstest", "place",
            "spreadplayers", "difficulty", "tick");
    /** Sub-commands that spawn, grant or force things when an op or admin runs them. */
    private static final Set<String> ADMIN_WORDS = Set.of("give", "spawn", "summon", "set", "grant", "reset", "force",
            "start", "test", "kill", "tp", "teleport", "fill", "heal", "award", "add", "skip", "win");

    final Ledger ledger = new Ledger(Eventyr.get().getDataPath().resolve("trophyhall.json"));
    private final HallWorld hall = new HallWorld();
    private final List<Exhibits.Stand> stands = new ArrayList<>();
    private final Map<UUID, Long> taint = new HashMap<>();
    private final Map<UUID, Long> hurt = new HashMap<>();
    private final Map<UUID, double[]> glides = new HashMap<>();
    private BukkitTask fast, slow, aura;
    private long emptySince;
    private int page;
    private long refreshes;

    public static TrophyModule get() {
        Eventyr e = Eventyr.get();
        return e == null ? null : e.module(TrophyModule.class);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        ledger.load();
        ledger.roll();
        for (Cat c : Cat.values()) {
            if (c.weekly != null) TitleModule.register(c.titleId(), c.weekly, c.color,
                    "Be #1 in \"" + c.label + "\" for a week (Hall of Records). Lasts the following week.");
        }
        seedGlobal();
        for (Player p : Bukkit.getOnlinePlayers()) {
            seedPlayer(p);
            syncCrowns(p);
        }
        registerCommand();
        fast = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.trophy.TrophyModule").runTaskTimer(Eventyr.get(), this::fastTick, REFRESH_TICKS, REFRESH_TICKS);
        slow = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.trophy.TrophyModule").runTaskTimer(Eventyr.get(), this::slowTick, 20L * 60, 20L * 60);
        aura = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.trophy.TrophyModule").runTaskTimer(Eventyr.get(), this::auraTick, 15L, 10L);
    }

    @Override
    public void disable() {
        for (BukkitTask t : new BukkitTask[]{fast, slow, aura}) if (t != null) t.cancel();
        World w = hall.loaded();
        if (w != null) for (Player p : new ArrayList<>(w.getPlayers())) sendHome(p, true);
        clearStands();
        hall.unload();
        for (var e : glides.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) Records.flight(p, e.getValue()[0], "Elytra");
        }
        glides.clear();
        ledger.save();
    }

    private void clearStands() {
        for (Exhibits.Stand s : stands) s.remove();
        stands.clear();
    }

    // ------------------------------------------------------------------ clean flag

    /** True if what this player does right now may count for a record. */
    public boolean clean(Player p) {
        if (p == null || !p.isOnline()) return false;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return false;
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p) || HallWorld.owns(p.getWorld())
                || "eventyr_minigames".equals(p.getWorld().getName())) return false;
        Long until = taint.get(p.getUniqueId());
        return until == null || until < System.currentTimeMillis();
    }

    private void taint(Player p) {
        if (p != null) taint.put(p.getUniqueId(), System.currentTimeMillis() + TAINT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent e) {
        GameMode to = e.getNewGameMode(), from = e.getPlayer().getGameMode();
        if (to == GameMode.CREATIVE || to == GameMode.SPECTATOR || from == GameMode.CREATIVE || from == GameMode.SPECTATOR)
            taint(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent e) {
        command(e.getPlayer(), e.getMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent e) {
        command(null, e.getCommand());
    }

    /** Taints the sender and every player the command names when it is a cheat or admin command. */
    private void command(Player sender, String line) {
        String[] t = line.trim().replaceFirst("^/", "").split("\\s+");
        if (t.length == 0 || t[0].isEmpty()) return;
        String root = t[0].toLowerCase(Locale.ROOT);
        int colon = root.indexOf(':');
        if (colon >= 0) root = root.substring(colon + 1);
        boolean powerful = sender == null || sender.isOp() || sender.hasPermission("eventyr.admin");
        boolean cheat = ADMIN_ROOTS.contains(root) && (sender == null || powerful || sender.hasPermission("minecraft.command." + root));
        if (!cheat && powerful && !"trophyhall".equals(root)) {
            for (int i = 1; i < t.length; i++) if (ADMIN_WORDS.contains(t[i].toLowerCase(Locale.ROOT))) { cheat = true; break; }
        }
        if (!cheat) return;
        taint(sender);
        for (int i = 1; i < t.length; i++) {
            String a = t[i];
            if (a.startsWith("@a") || a.startsWith("@e") || (sender == null && a.startsWith("@"))) {
                Bukkit.getOnlinePlayers().forEach(this::taint);
            } else {
                Player named = Bukkit.getPlayerExact(a);
                if (named != null) taint(named);
            }
        }
    }

    // ------------------------------------------------------------------ trackers for records nobody else keeps

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (dead instanceof Player) return;
        Player killer = dead.getKiller();
        if (killer == null || !clean(killer)) return;
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(dead)) return;
        if (dead.getEntitySpawnReason() == CreatureSpawnEvent.SpawnReason.COMMAND) return;
        ledger.submit(Cat.MOBS.id, Cat.MOBS.kind, killer.getUniqueId(), killer.getName(), 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        if (e.isCancelled() || !clean(p) || "eventyr_duels".equals(p.getWorld().getName())) return;
        ledger.submit(Cat.DEATHS.id, Cat.DEATHS.kind, p.getUniqueId(), p.getName(), 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMine(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!e.getBlock().getType().isSolid() || !clean(p)) return;
        ledger.submit(Cat.BLOCKS.id, Cat.BLOCKS.kind, p.getUniqueId(), p.getName(), 1, null);
        int y = e.getBlock().getY();
        World main = Bukkit.getWorlds().get(0);
        if (y < 0 && e.getBlock().getWorld() == main) {
            Ledger.Entry best = ledger.get(Cat.DEEPEST.id, p.getUniqueId());
            if (best == null || y < best.v) ledger.submit(Cat.DEEPEST.id, Cat.DEEPEST.kind, p.getUniqueId(), p.getName(), y, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.isGliding()) {
            Location l = p.getLocation();
            glides.put(p.getUniqueId(), new double[]{0, l.getX(), l.getY(), l.getZ()});
        } else {
            double[] g = glides.remove(p.getUniqueId());
            if (g != null) Records.flight(p, g[0] + step(p, g), "Elytra");
        }
    }

    /** Distance since the last sample, or 0 for a jump (teleport, world change). */
    private static double step(Player p, double[] g) {
        Location l = p.getLocation();
        double dx = l.getX() - g[1], dy = l.getY() - g[2], dz = l.getZ() - g[3];
        g[1] = l.getX(); g[2] = l.getY(); g[3] = l.getZ();
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return d > 90 ? 0 : d;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleportGliding(PlayerTeleportEvent e) {
        double[] g = glides.get(e.getPlayer().getUniqueId());
        if (g != null) { g[1] = e.getTo().getX(); g[2] = e.getTo().getY(); g[3] = e.getTo().getZ(); }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && !e.isCancelled()) hurt.put(p.getUniqueId(), System.currentTimeMillis());
    }

    // ------------------------------------------------------------------ seeding (numbers from before the Hall)

    /** Once per player: the totals the server already counted (vanilla statistics and Eventyr counters). */
    private void seedPlayer(Player p) {
        UUID id = p.getUniqueId();
        if (ledger.seeded(id)) return;
        String n = p.getName();
        ledger.seed(Cat.MOBS.id, Ledger.Kind.MAX, id, n, p.getStatistic(Statistic.MOB_KILLS), null);
        ledger.seed(Cat.DEATHS.id, Ledger.Kind.MAX, id, n, p.getStatistic(Statistic.DEATHS), null);
        long mined = 0;
        for (Material m : Material.values()) {
            if (!m.isBlock() || !m.isSolid()) continue;
            try { mined += p.getStatistic(Statistic.MINE_BLOCK, m); } catch (IllegalArgumentException ignored) { }
        }
        ledger.seed(Cat.BLOCKS.id, Ledger.Kind.MAX, id, n, mined, null);
        var pdc = p.getPersistentDataContainer();
        ledger.seed(Cat.FISH_COUNT.id, Ledger.Kind.MAX, id, n, pdc.getOrDefault(Keys.key("stat_fish_caught"), PersistentDataType.INTEGER, 0), null);
        ledger.seed(Cat.WB_KILLS.id, Ledger.Kind.MAX, id, n, pdc.getOrDefault(Keys.key("stat_worldboss_kills"), PersistentDataType.INTEGER, 0), null);
        String bosses = pdc.getOrDefault(Keys.key("set_unique_bosses"), PersistentDataType.STRING, "");
        ledger.seed(Cat.BOSS_KILLS.id, Ledger.Kind.MAX, id, n, bosses.isBlank() ? 0 : bosses.split(",").length, null);
        try {
            Set<String> gods = dk.ondskabensherre.eventyr.pantheon.PantheonProgress.cleared(p);
            ledger.seed(Cat.GODS.id, Ledger.Kind.MAX, id, n, gods.size(), null);
            if (gods.contains("steve") && ledger.get(Cat.LAST_PLAYER.id, id) == null)
                ledger.seed(Cat.LAST_PLAYER.id, Ledger.Kind.MIN, id, n, System.currentTimeMillis() / 1000.0, "before the Hall");
        } catch (Throwable ignored) { }
        playtime(p);
        ledger.markSeeded(id);
    }

    private void playtime(Player p) {
        double hours = Math.round(p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 72_000.0 * 10) / 10.0;
        Ledger.Entry e = ledger.get(Cat.PLAYTIME.id, p.getUniqueId());
        if (e == null || hours > e.v) ledger.seed(Cat.PLAYTIME.id, Ledger.Kind.MAX, p.getUniqueId(), p.getName(), hours, null);
    }

    /** Once per server: fish records, Colosseum bests, the old Hall of Firsts and offline players' wiki snapshots. */
    private void seedGlobal() {
        try {
            if (!ledger.globalSeeded("fish")) {
                var fm = dk.ondskabensherre.eventyr.fishing.FishingModule.get();
                if (fm != null) {
                    for (var r : fm.speciesRecords()) {
                        ledger.seed("fish_species:" + r.species(), Ledger.Kind.MAX, r.uuid(), r.player(), r.kg(), r.speciesName());
                        ledger.seed(Cat.FISH_BIG.id, Ledger.Kind.MAX, r.uuid(), r.player(), r.kg(), r.speciesName());
                    }
                    ledger.markGlobal("fish");
                }
            }
        } catch (Throwable t) { warn("fish records", t); }
        try {
            if (!ledger.globalSeeded("colosseum")) {
                for (var b : dk.ondskabensherre.eventyr.colosseum.ColosseumModule.board())
                    ledger.seed(Cat.COLOSSEUM.id, Ledger.Kind.MAX, b.id(), b.name(), b.wave(), null);
                ledger.markGlobal("colosseum");
            }
        } catch (Throwable t) { warn("colosseum bests", t); }
        try {
            if (!ledger.globalSeeded("firsts")) {
                for (var e : dk.ondskabensherre.eventyr.stats.StatsModule.firstsView().entrySet()) {
                    JsonObject f = e.getValue();
                    UUID u = UUID.fromString(f.get("uuid").getAsString());
                    String n = f.get("player").getAsString();
                    if (ledger.first("boss:" + e.getKey(), u, n, f.get("boss").getAsString(), f.has("at") ? f.get("at").getAsLong() : 0))
                        ledger.seed(Cat.FIRSTS.id, Ledger.Kind.SUM, u, n, 1, null);
                }
                ledger.markGlobal("firsts");
            }
        } catch (Throwable t) { warn("hall of firsts", t); }
        try {
            if (!ledger.globalSeeded("snapshots")) {
                for (JsonObject o : dk.ondskabensherre.eventyr.stats.StatsModule.snapshots()) {
                    UUID u = UUID.fromString(o.get("uuid").getAsString());
                    String n = o.get("name").getAsString();
                    JsonObject s = o.getAsJsonObject("stats");
                    if (s == null) continue;
                    seedNum(s, "mob_kills", Cat.MOBS, u, n);
                    seedNum(s, "fish", Cat.FISH_COUNT, u, n);
                    seedNum(s, "worldbosses", Cat.WB_KILLS, u, n);
                    seedNum(s, "bosses", Cat.BOSS_KILLS, u, n);
                    seedNum(s, "hours", Cat.PLAYTIME, u, n);
                }
                ledger.markGlobal("snapshots");
            }
        } catch (Throwable t) { warn("wiki snapshots", t); }
    }

    private void seedNum(JsonObject s, String key, Cat c, UUID u, String n) {
        JsonElement v = s.get(key);
        if (v != null && v.isJsonPrimitive()) ledger.seed(c.id, Ledger.Kind.MAX, u, n, v.getAsDouble(), null);
    }

    private static void warn(String what, Throwable t) {
        Eventyr.get().getLogger().log(java.util.logging.Level.WARNING, "Trophy hall could not read " + what, t);
    }

    // ------------------------------------------------------------------ weekly crowns

    /** Gives this player exactly the weekly titles they hold now and takes the stale ones back. */
    private void syncCrowns(Player p) {
        Map<String, String> champs = ledger.champions();
        String me = p.getUniqueId().toString();
        for (Cat c : Cat.values()) {
            if (c.weekly == null) continue;
            boolean holds = me.equals(champs.get(c.id));
            boolean has = TitleModule.has(p, c.titleId());
            if (holds && !has) TitleModule.grant(p, c.titleId());
            else if (!holds && has) TitleModule.revoke(p, c.titleId());
        }
    }

    private List<Cat> crownsOf(Player p) {
        List<Cat> out = new ArrayList<>();
        String me = p.getUniqueId().toString();
        for (var e : ledger.champions().entrySet()) {
            if (!me.equals(e.getValue())) continue;
            Cat c = Cat.byId(e.getKey());
            if (c != null) out.add(c);
        }
        return out;
    }

    /** A thin ring of the category's colour at the feet of each weekly champion (two particles every half second). */
    private void auraTick() {
        if (ledger.champions().isEmpty()) return;
        double a = (System.currentTimeMillis() % 4000) / 4000.0 * Math.PI * 2;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR || p.isInvisible()) continue;
            List<Cat> crowns = crownsOf(p);
            if (crowns.isEmpty()) continue;
            Cat c = crowns.get((int) (System.currentTimeMillis() / 4000 % crowns.size()));
            TextColor tc = TextColor.fromHexString(c.color);
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(tc == null ? 0xFFD34D : tc.value()), 0.9f);
            Location l = p.getLocation();
            for (int i = 0; i < 2; i++) {
                double t = a + i * Math.PI;
                p.getWorld().spawnParticle(Particle.DUST, l.getX() + Math.cos(t) * 0.55, l.getY() + 0.15, l.getZ() + Math.sin(t) * 0.55,
                        1, 0, 0, 0, 0, dust);
            }
        }
    }

    // ------------------------------------------------------------------ ticking

    private void fastTick() {
        // elytra distance sampling (every 2 s; the cap in step() ignores teleports)
        for (var it = glides.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.isGliding()) { it.remove(); continue; }
            e.getValue()[0] += step(p, e.getValue());
        }
        World w = hall.loaded();
        if (w == null) return;
        if (w.getPlayers().isEmpty()) {
            if (emptySince == 0) emptySince = System.currentTimeMillis();
            else if (System.currentTimeMillis() - emptySince > EMPTY_UNLOAD_MS) {
                clearStands();
                hall.unload();
                emptySince = 0;
            }
            return;
        }
        emptySince = 0;
        ensureStands(w);
        refreshes++;
        if (refreshes % 3 == 0) page++;
        for (Exhibits.Stand s : stands) {
            try { s.refresh(ledger, page); } catch (Throwable t) { warn("exhibit " + s.spec.id(), t); }
        }
        for (Player p : new ArrayList<>(w.getPlayers())) {
            if (HallWorld.inExit(p.getLocation())) sendHome(p, false);
            else if (p.getLocation().getY() < HallWorld.FLOOR - 4) p.teleport(hall.arrival());
        }
    }

    private void ensureStands(World w) {
        boolean ok = !stands.isEmpty();
        for (Exhibits.Stand s : stands) if (!s.valid() || s.statueAt.getWorld() != w) { ok = false; break; }
        if (ok) return;
        clearStands();
        for (var e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
        for (Exhibits.Spec spec : Exhibits.specs()) {
            Exhibits.Stand s = new Exhibits.Stand(w, spec);
            s.spawn();
            stands.add(s);
        }
    }

    private void slowTick() {
        if (ledger.roll()) {
            Bukkit.broadcast(Component.text("🏆 A new week in the Hall of Records: last week's champions now wear their crowns. /trophyhall",
                    TextColor.color(0xFFD34D)));
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            playtime(p);
            syncCrowns(p);
        }
        long now = System.currentTimeMillis();
        taint.values().removeIf(t -> t < now);
        hurt.values().removeIf(t -> t < now - HURT_MS);
        if (ledger.dirty) ledger.save();
    }

    // ------------------------------------------------------------------ entering and leaving

    private void registerCommand() {
        CommandHub.register(Commands.literal("trophyhall")
                .executes(ctx -> { if (ctx.getSource().getSender() instanceof Player p) enter(p); return 1; })
                .then(Commands.literal("leave").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) {
                        if (HallWorld.owns(p.getWorld())) sendHome(p, false);
                        else p.sendMessage(Component.text("You are not in the Hall of Records.", NamedTextColor.GRAY));
                    }
                    return 1;
                }))
                .then(Commands.literal("top").then(Commands.argument("record", StringArgumentType.word())
                        .suggests((c, b) -> { for (Cat x : Cat.values()) b.suggest(x.id); return b.buildFuture(); })
                        .executes(ctx -> { top(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "record")); return 1; })))
                .then(Commands.literal("status").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> { status(ctx.getSource().getSender()); return 1; })),
                "The Hall of Records: statues and boards of the server's best (leave: /trophyhall leave)");
    }

    private void enter(Player p) {
        if (HallWorld.owns(p.getWorld())) {
            p.sendMessage(Component.text("You are already in the Hall. Walk out through the door, or /trophyhall leave.", NamedTextColor.GRAY));
            return;
        }
        String why = refuse(p);
        if (why != null) {
            p.sendMessage(Component.text(why, NamedTextColor.RED));
            return;
        }
        World w;
        try {
            w = hall.prepare();
        } catch (RuntimeException ex) {
            warn("the hall world", ex);
            p.sendMessage(Component.text("The Hall of Records could not be opened right now.", NamedTextColor.RED));
            return;
        }
        ensureStands(w);
        Location from = p.getLocation();
        Ledger.Back b = new Ledger.Back();
        b.w = from.getWorld().getName();
        b.x = from.getX(); b.y = from.getY(); b.z = from.getZ();
        b.yaw = from.getYaw(); b.pitch = from.getPitch();
        ledger.setReturn(p.getUniqueId(), b);
        emptySince = 0;
        // The shared helper removes riding title/backpack displays before cross-world travel.
        if (!dk.ondskabensherre.eventyr.util.Travel.teleport(p, hall.arrival())) {
            ledger.clearReturn(p.getUniqueId());
            p.sendMessage(Component.text("Something stopped the trip to the Hall.", NamedTextColor.RED));
            return;
        }
        p.showTitle(Title.title(Component.text("Hall of Records", TextColor.color(0xFFD34D)).decorate(TextDecoration.BOLD),
                Component.text("the best of Eventyr, in stone and gold", TextColor.color(0xD8CFC0)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(800))));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.4f);
        p.sendMessage(Component.text("Welcome to the Hall of Records. Walk out through the door behind you, or /trophyhall leave.",
                TextColor.color(0xD8CFC0)));
        AudioModule.music(p, MUSIC);
    }

    /** Why this player may not leave for the Hall right now, or null. */
    private String refuse(Player p) {
        if (p.isDead()) return "Not while dead.";
        if (p.isInsideVehicle()) return "Step out of your ride first.";
        if (p.isGliding()) return "Land first.";
        String world = p.getWorld().getName();
        if (world.startsWith("eventyr_")) return "Leave this place first; the Hall opens from the open world.";
        Long h = hurt.get(p.getUniqueId());
        if (h != null && System.currentTimeMillis() - h < HURT_MS) return "You are in combat. Try again in a few seconds.";
        try {
            if (dk.ondskabensherre.eventyr.colosseum.ColosseumModule.inRun(p)) return "Finish your Colosseum run first.";
        } catch (Throwable ignored) { }
        return null;
    }

    /** Returns a visitor synchronously so a pending trip cannot race quit, disable or another entrance. */
    private void sendHome(Player p, boolean now) {
        Ledger.Back b = ledger.getReturn(p.getUniqueId());
        World w = b == null ? null : Bukkit.getWorld(b.w);
        Location to = w == null ? Bukkit.getWorlds().get(0).getSpawnLocation()
                : new Location(w, b.x, b.y, b.z, b.yaw, b.pitch);
        AudioModule.music(p, "stop");
        if (dk.ondskabensherre.eventyr.util.Travel.teleport(p, to)) {
            ledger.clearReturn(p.getUniqueId());
            if (!now) p.sendMessage(Component.text("You leave the Hall of Records.", NamedTextColor.GRAY));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        seedPlayer(p);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.trophy.TrophyModule").runTaskLater(Eventyr.get(), () -> {
            if (!p.isOnline()) return;
            syncCrowns(p);
            // a crash or a kill-switch left them in (or dropped them out of) the Hall: finish the trip home
            if (ledger.getReturn(p.getUniqueId()) != null || HallWorld.owns(p.getWorld())) sendHome(p, false);
        }, 40L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (HallWorld.owns(p.getWorld())) sendHome(p, true);
        double[] g = glides.remove(p.getUniqueId());
        if (g != null) Records.flight(p, g[0], "Elytra");
        hurt.remove(p.getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        if (HallWorld.owns(e.getFrom()) && !HallWorld.owns(e.getPlayer().getWorld())) {
            ledger.clearReturn(e.getPlayer().getUniqueId());          // left by any route: the trip is over
            AudioModule.music(e.getPlayer(), "stop");
        }
    }

    // ------------------------------------------------------------------ the Hall is a museum: nothing breaks

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (HallWorld.owns(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (HallWorld.owns(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (HallWorld.owns(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (HallWorld.owns(e.getRightClicked().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() != null && HallWorld.owns(e.getClickedBlock().getWorld())) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            if (e.getClickedBlock().getType() == Material.DARK_OAK_DOOR && e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND)
                sendHome(e.getPlayer(), false);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (HallWorld.owns(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (HallWorld.owns(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (HallWorld.owns(e.getEntity().getWorld())) e.blockList().clear();
    }

    // ------------------------------------------------------------------ chat views

    private void top(CommandSender s, String id) {
        Cat c = Cat.byId(id);
        if (c == null) {
            s.sendMessage(Component.text("Unknown record. Try: " + String.join(", ", java.util.Arrays.stream(Cat.values()).map(x -> x.id).toList()), NamedTextColor.GRAY));
            return;
        }
        s.sendMessage(Component.text(c.label, TextColor.fromHexString(c.color)).decorate(TextDecoration.BOLD));
        List<Ledger.Row> rows = ledger.top(c.id, c.kind, 10, false);
        if (rows.isEmpty()) s.sendMessage(Component.text("  Unclaimed.", NamedTextColor.GRAY));
        for (int i = 0; i < rows.size(); i++) {
            Ledger.Entry e = rows.get(i).e();
            s.sendMessage(Component.text("  #" + (i + 1) + " ", NamedTextColor.GOLD).append(Component.text(e.n, NamedTextColor.WHITE))
                    .append(Component.text("  " + c.format(e.v) + (e.x != null && c != Cat.LAST_PLAYER ? "  (" + e.x + ")" : ""), NamedTextColor.GRAY)));
        }
    }

    private void status(CommandSender s) {
        World w = hall.loaded();
        int entities = 0;
        if (w != null) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) entities++;
        s.sendMessage(Component.text("Trophy hall: world " + (w == null ? "unloaded" : "loaded, " + w.getPlayers().size()
                + " visitors, " + entities + " exhibit entities") + "; week " + Ledger.currentWeek() + ", champions from "
                + (ledger.crownedFrom().isEmpty() ? "-" : ledger.crownedFrom()) + ": " + ledger.champions().size()
                + "; boards: " + ledger.sizes().size() + "; tainted now: " + taint.values().stream().filter(t -> t > System.currentTimeMillis()).count(),
                NamedTextColor.GOLD));
    }
}
