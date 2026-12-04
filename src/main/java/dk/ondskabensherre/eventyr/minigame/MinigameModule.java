package dk.ondskabensherre.eventyr.minigame;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.title.TitleModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Five minigames for the friend group, sharing the inventory vault and daily rewards.
 *
 * <p>/minigame join &lt;id&gt; queues you (everyone online gets a click-to-join line); with 2+ queued a 15 s lobby
 * countdown starts (5 s once the queue is full at 5). At the start every player is vaulted to disk ({@link Vault}), gets
 * the game's kit in adventure mode and is moved into the separate void world {@link MiniWorld}. Nothing in the survival
 * world is touched. Damage, hunger, block changes, drops, pickups and most commands are blocked inside; the match ends
 * with everyone returned to where they stood with exactly what they had.
 *
 * <p>Rewards are cosmetic first: the first win of each game unlocks its title and its trail (/minigame trail), all three
 * give "Game Master". Material rewards stay small (3 emeralds for the winner, 1 for everyone else who finished) and only
 * for the first 5 finished matches per player per day. A match that ends because everyone else left gives nothing.
 */
public final class MinigameModule implements Module, Listener {
    private static final NamespacedKey TRAIL = Keys.key("minigame_trail");
    private static final NamespacedKey DAY = Keys.key("minigame_day");
    private static final NamespacedKey DAILY = Keys.key("minigame_daily");
    private static final int DAILY_REWARDS = 5, LOBBY = 15, LOBBY_FULL = 5;
    private static final long COMBAT_MS = 10_000;

    private final Map<Game, LinkedHashSet<UUID>> queues = new EnumMap<>(Game.class);
    private final Map<Game, Integer> countdown = new EnumMap<>(Game.class);
    private final Map<Game, Match> matches = new EnumMap<>(Game.class);
    private final Map<UUID, Match> playing = new HashMap<>();
    private final Set<UUID> recovering = new java.util.HashSet<>();
    private final Set<UUID> restoring = new java.util.HashSet<>();
    private record Earned(Game game, boolean won) {}
    private final Map<UUID, Earned> deferredRewards = new HashMap<>();
    private final Map<UUID, Long> recoveryRetry = new HashMap<>();
    private final Map<UUID, Long> combat = new HashMap<>();
    private final Map<UUID, Location> trailLast = new HashMap<>();
    private YamlConfiguration stats = new YamlConfiguration();
    private File statsFile;
    private BukkitTask queueTask, trailTask;

    public static MinigameModule get() {
        return Eventyr.get().module(MinigameModule.class);
    }

    public static boolean inventoryProtected(Player p) {
        MinigameModule m = get();
        // protectedPlayer already includes pending vaults. Do not stat both receipt files twice.
        return m == null ? Vault.pending(p) : m.protectedPlayer(p);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        for (Game g : Game.values()) {
            queues.put(g, new LinkedHashSet<>());
            TitleModule.register(g.titleId, g.titleName, g.titleColor, "Win a game of " + g.display + " (/minigame).");
        }
        TitleModule.register("game_master", "Game Master", "#FF7AE0", "Win Void Floor, Sky Rally and Crown Heist.");
        statsFile = new File(Eventyr.get().getDataFolder(), "minigames.yml");
        stats = YamlConfiguration.loadConfiguration(statsFile);
        LiteralArgumentBuilder<CommandSourceStack> tree = tree("minigame");
        CommandHub.register(tree, "Five minigames (/minigame join <id>)");
        CommandHub.register(tree("mg"), "Short for /minigame");
        // anyone still carrying a vault from a crash or a code reload gets their things back now
        for (Player p : Bukkit.getOnlinePlayers()) recover(p);
        queueTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.MinigameModule").runTaskTimer(Eventyr.get(), this::queueTick, 20L, 20L);
        trailTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.MinigameModule").runTaskTimer(Eventyr.get(), this::trails, 3L, 3L);
    }

    @Override
    public void disable() {
        if (queueTask != null) queueTask.cancel();
        if (trailTask != null) trailTask.cancel();
        for (Match m : new ArrayList<>(matches.values())) {
            m.stop();
            for (UUID id : new ArrayList<>(m.active)) {
                Player p = Bukkit.getPlayer(id);
                playing.remove(id);
                if (p != null) returnPlayer(p, true, false);
            }
        }
        matches.clear();
        playing.clear();
        // Listener protection ends with this module. Do not leave an unresolved kit usable online.
        for (Player p : Bukkit.getOnlinePlayers()) if (protectedPlayer(p))
            p.kick(Component.text("Minigame inventory recovery is pending. Rejoin after recovery is available."));
        queues.values().forEach(Set::clear);
        countdown.clear();
        saveStats();
        MiniWorld.unloadIfIdle(false);
    }

    private boolean protectedPlayer(Player p) {
        return playing.containsKey(p.getUniqueId()) || recovering.contains(p.getUniqueId()) || Vault.pending(p);
    }

    private boolean returnPlayer(Player p, boolean move, boolean retry) {
        UUID id = p.getUniqueId();
        recovering.add(id);
        if (!restoring.add(id)) return false;
        boolean ok;
        try { ok = Vault.restore(p, move, retry); }
        finally { restoring.remove(id); }
        if (ok) {
            recovering.remove(id);
            Earned earned = deferredRewards.remove(id);
            if (earned != null) { reward(p, earned.game(), earned.won()); saveStats(); }
        } else p.sendMessage(Component.text("Your inventory recovery is protected. Resolve the fault, then /minigame recover to retry.", NamedTextColor.RED));
        return ok;
    }

    private void recover(Player p) {
        if (playing.containsKey(p.getUniqueId())) return;
        if (Vault.has(p.getUniqueId())) {
            if (returnPlayer(p, true, false)) p.sendMessage(Component.text("Your minigame kit was put away; you are back with your own things.", NamedTextColor.GRAY));
        } else if (MiniWorld.inside(p)) {
            recovering.add(p.getUniqueId());
            restoring.add(p.getUniqueId());
            try {
                if (dk.ondskabensherre.eventyr.util.Travel.teleport(p, MiniWorld.fallback()) && !MiniWorld.inside(p)) recovering.remove(p.getUniqueId());
            } finally { restoring.remove(p.getUniqueId()); }
        }
    }

    private void retryRecovery(Player p) {
        UUID id = p.getUniqueId();
        if (playing.containsKey(id)) return;
        long now = System.currentTimeMillis();
        if (now - recoveryRetry.getOrDefault(id, 0L) < 3000) return;
        recoveryRetry.put(id, now);
        if (Vault.has(id)) returnPlayer(p, true, true);
        else recover(p);
    }

    // ------------------------------------------------------------------ commands

    private LiteralArgumentBuilder<CommandSourceStack> tree(String root) {
        SuggestionProvider<CommandSourceStack> ids = (c, b) -> {
            for (Game g : Game.values()) if (g.id.startsWith(b.getRemaining().toLowerCase(Locale.ROOT))) b.suggest(g.id);
            return b.buildFuture();
        };
        return Commands.literal(root)
                .executes(c -> { help(c.getSource().getSender()); return 1; })
                .then(Commands.literal("join").then(Commands.argument("game", StringArgumentType.word()).suggests(ids).executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) join(p, Game.of(StringArgumentType.getString(c, "game")));
                    return 1;
                })))
                .then(Commands.literal("leave").executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) leave(p);
                    return 1;
                }))
                .then(Commands.literal("recover").executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) retryRecovery(p);
                    return 1;
                }))
                .then(Commands.literal("list").executes(c -> { help(c.getSource().getSender()); return 1; }))
                .then(Commands.literal("top").executes(c -> { top(c.getSource().getSender(), null); return 1; })
                        .then(Commands.argument("game", StringArgumentType.word()).suggests(ids).executes(c -> {
                            top(c.getSource().getSender(), Game.of(StringArgumentType.getString(c, "game")));
                            return 1;
                        })))
                .then(Commands.literal("trail").executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) trail(p, null);
                    return 1;
                }).then(Commands.argument("which", StringArgumentType.word()).suggests((c, b) -> {
                    b.suggest("off");
                    for (Game g : Game.values()) b.suggest(g.id);
                    return b.buildFuture();
                }).executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) trail(p, StringArgumentType.getString(c, "which"));
                    return 1;
                })))
                .then(Commands.literal("solo").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("game", StringArgumentType.word()).suggests(ids).executes(c -> {
                            if (c.getSource().getExecutor() instanceof Player p) solo(p, Game.of(StringArgumentType.getString(c, "game")));
                            return 1;
                        })))
                .then(Commands.literal("start").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("game", StringArgumentType.word()).suggests(ids).executes(c -> {
                            Game g = Game.of(StringArgumentType.getString(c, "game"));
                            if (g != null && queues.get(g).size() >= Game.MIN) countdown.put(g, 1);
                            else c.getSource().getSender().sendMessage(Component.text("Need at least 2 queued players.", NamedTextColor.RED));
                            return 1;
                        })))
                .then(Commands.literal("stop").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(c -> {
                    for (Match m : new ArrayList<>(matches.values())) abort(m);
                    c.getSource().getSender().sendMessage(Component.text("All minigames stopped; players returned.", NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("status").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(c -> {
                    CommandSender s = c.getSource().getSender();
                    for (Game g : Game.values()) {
                        Match m = matches.get(g);
                        s.sendMessage(Component.text(g.display + ": queue " + queues.get(g).size()
                                + (countdown.containsKey(g) ? " (starts in " + countdown.get(g) + " s)" : "")
                                + (m == null ? "" : ", running with " + m.active.size() + (m.ranked ? "" : " (solo test)")), g.color));
                    }
                    File[] vaults = Vault.dir().listFiles((d, n) -> n.endsWith(".yml"));
                    s.sendMessage(Component.text("Vault files waiting: " + (vaults == null ? 0 : vaults.length), NamedTextColor.GRAY));
                    return 1;
                }));
    }

    private void help(CommandSender s) {
        s.sendMessage(Component.text("Minigames (2-5 players)", NamedTextColor.GOLD, TextDecoration.BOLD));
        for (Game g : Game.values()) {
            Match m = matches.get(g);
            String state = m != null ? "playing now" : queues.get(g).isEmpty() ? "empty queue" : queues.get(g).size() + " queued";
            s.sendMessage(Component.text(" " + g.display, g.color, TextDecoration.BOLD)
                    .append(Component.text(" [" + g.id + "] ", NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(g.blurb + " ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    .append(joinButton(g))
                    .append(Component.text(" " + state, NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, false)));
        }
        s.sendMessage(Component.text("/minigame join <id> · leave · top [id] · trail <id|off>. Your inventory is stored safely and given back exactly.",
                NamedTextColor.GRAY));
    }

    private static Component joinButton(Game g) {
        return Component.text("[Join]", NamedTextColor.GREEN, TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/minigame join " + g.id))
                .hoverEvent(HoverEvent.showText(Component.text("Queue for " + g.display)));
    }

    // ------------------------------------------------------------------ queue

    /** Why {@code p} cannot enter a minigame right now, or null. */
    private String refusal(Player p) {
        if (p.isDead()) return "You are dead.";
        if (playing.containsKey(p.getUniqueId())) return "You are already in a minigame.";
        if (recovering.contains(p.getUniqueId()) || Vault.has(p.getUniqueId())) return "Your inventory recovery is protected; use /minigame recover.";
        if (p.getGameMode() == GameMode.SPECTATOR) return "Not from spectator mode.";
        if ("eventyr_duels".equals(p.getWorld().getName()) || MythicModule.duelSpectator(p)) return "Finish the duel first.";
        if (PracticeRules.inside(p)) return "Leave the practice world first (/testing leave).";
        if (ColosseumModule.inRun(p)) return "Finish your Colosseum run first.";
        Long hit = combat.get(p.getUniqueId());
        if (hit != null && System.currentTimeMillis() - hit < COMBAT_MS) return "You are in combat. Wait a few seconds.";
        return null;
    }

    private void join(Player p, Game g) {
        if (g == null) {
            p.sendMessage(Component.text("Unknown minigame. Try: voidfloor, skyrally, crown, bossrush, mobsiege", NamedTextColor.RED));
            return;
        }
        String no = refusal(p);
        if (no != null) {
            p.sendMessage(Component.text(no, NamedTextColor.RED));
            return;
        }
        LinkedHashSet<UUID> q = queues.get(g);
        if (q.contains(p.getUniqueId())) {
            p.sendMessage(Component.text("You are already queued for " + g.display + ". /minigame leave to cancel.", NamedTextColor.GRAY));
            return;
        }
        if (q.size() >= Game.MAX) {
            p.sendMessage(Component.text(g.display + " is full (5). Try another game.", NamedTextColor.RED));
            return;
        }
        for (LinkedHashSet<UUID> other : queues.values()) other.remove(p.getUniqueId());
        q.add(p.getUniqueId());
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.4f);
        Component line = Component.text("[Minigames] ", NamedTextColor.GOLD)
                .append(Component.text(p.getName() + " wants to play ", NamedTextColor.WHITE))
                .append(Component.text(g.display, g.color, TextDecoration.BOLD))
                .append(Component.text(" (" + q.size() + "/" + Game.MAX + ") ", NamedTextColor.GRAY))
                .append(joinButton(g));
        Bukkit.getOnlinePlayers().forEach(o -> o.sendMessage(line));
        if (matches.containsKey(g)) p.sendMessage(Component.text("A round is running; you are first in line for the next one.", NamedTextColor.GRAY));
        else if (q.size() < Game.MIN) p.sendMessage(Component.text("Waiting for one more player. Your things stay with you until the start.", NamedTextColor.GRAY));
        if (q.size() >= Game.MIN && !countdown.containsKey(g)) countdown.put(g, LOBBY);
        if (q.size() >= Game.MAX) countdown.put(g, Math.min(countdown.getOrDefault(g, LOBBY), LOBBY_FULL));
    }

    private void leave(Player p) {
        Match m = playing.get(p.getUniqueId());
        if (m != null) {
            drop(m, p, "You left " + m.game.display + ".");
            return;
        }
        for (Map.Entry<Game, LinkedHashSet<UUID>> e : queues.entrySet()) {
            if (e.getValue().remove(p.getUniqueId())) {
                p.sendMessage(Component.text("You left the " + e.getKey().display + " queue.", NamedTextColor.GRAY));
                return;
            }
        }
        p.sendMessage(Component.text("You are not in a minigame or a queue.", NamedTextColor.GRAY));
    }

    private void queueTick() {
        long now = System.currentTimeMillis();
        combat.values().removeIf(hit -> now - hit >= COMBAT_MS);
        for (Game g : Game.values()) {
            LinkedHashSet<UUID> q = queues.get(g);
            q.removeIf(id -> Bukkit.getPlayer(id) == null || playing.containsKey(id));
            if (!countdown.containsKey(g)) continue;
            if (matches.containsKey(g)) continue;
            if (q.size() < Game.MIN) {
                countdown.remove(g);
                for (UUID id : q) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) p.sendActionBar(Component.text(g.display + ": waiting for players (" + q.size() + "/" + Game.MIN + ")", g.color));
                }
                continue;
            }
            int left = countdown.get(g) - 1;
            countdown.put(g, left);
            for (UUID id : q) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) continue;
                p.sendActionBar(Component.text(g.display + " starts in " + left + " s  (" + q.size() + "/" + Game.MAX + ")  ·  /minigame leave to cancel", g.color));
                if (left <= 3 && left > 0) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.5f);
            }
            if (left <= 0) {
                countdown.remove(g);
                List<Player> go = new ArrayList<>();
                for (UUID id : new ArrayList<>(q)) {
                    Player p = Bukkit.getPlayer(id);
                    if (p == null) continue;
                    String no = refusal(p);
                    if (no != null) {
                        p.sendMessage(Component.text("Could not start " + g.display + ": " + no + " You stay in the queue.", NamedTextColor.RED));
                        continue;
                    }
                    go.add(p);
                }
                if (go.size() < Game.MIN) {
                    for (Player p : go) p.sendMessage(Component.text("Not enough ready players; waiting.", NamedTextColor.GRAY));
                    countdown.put(g, LOBBY);
                    continue;
                }
                go.forEach(p -> q.remove(p.getUniqueId()));
                start(g, go, true);
            }
        }
        // the world goes away when nothing runs
        if (matches.isEmpty()) MiniWorld.unloadIfIdle(false);
    }

    private void solo(Player p, Game g) {
        if (g == null) return;
        if (matches.containsKey(g)) {
            p.sendMessage(Component.text("That game is running.", NamedTextColor.RED));
            return;
        }
        String no = refusal(p);
        if (no != null) {
            p.sendMessage(Component.text(no, NamedTextColor.RED));
            return;
        }
        for (LinkedHashSet<UUID> q : queues.values()) q.remove(p.getUniqueId());
        p.sendMessage(Component.text("Solo test of " + g.display + ": no rewards, no stats.", NamedTextColor.GRAY));
        start(g, List.of(p), false);
    }

    private void start(Game g, List<Player> players, boolean ranked) {
        Match m;
        try {
            m = switch (g) {
                case VOID_FLOOR -> new VoidFloor(this, ranked);
                case SKY_RALLY -> new SkyRally(this, ranked);
                case CROWN_HEIST -> new CrownHeist(this, ranked);
                case BOSS_RUSH -> new BossRushRelay(this, ranked);
                case MOB_SIEGE -> new MobSiege(this, ranked);
            };
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Minigame world could not be prepared", e);
            players.forEach(p -> p.sendMessage(Component.text("The minigame world could not be prepared. Nothing was changed.", NamedTextColor.RED)));
            return;
        }
        List<Player> in = new ArrayList<>();
        for (Player p : players) {
            if (!Vault.save(p)) {
                p.sendMessage(Component.text("Could not store your inventory safely, so you were not moved. Nothing was changed.", NamedTextColor.RED));
                continue;
            }
            MythicModule.clearArmy(p);
            playing.put(p.getUniqueId(), m);
            in.add(p);
        }
        if (in.isEmpty() || (ranked && in.size() < Game.MIN)) {
            for (Player p : in) {
                playing.remove(p.getUniqueId());
                if (returnPlayer(p, false, false)) queues.get(g).add(p.getUniqueId());
            }
            return;
        }
        matches.put(g, m);
        try {
            m.begin(in);
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, g.display + " failed to start", e);
            abort(m);
        }
    }

    // ------------------------------------------------------------------ ending

    /** Takes {@code p} out of {@code m} and returns them (when still online). */
    void drop(Match m, Player p, String why) {
        if (playing.remove(p.getUniqueId()) == null) return;
        m.removed(p);
        if (p.isOnline()) {
            returnPlayer(p, MiniWorld.inside(p), false);
            if (why != null) p.sendMessage(Component.text(why, NamedTextColor.GRAY));
        }
    }

    /** Stops a match with no result (admin stop, crash in a tick). */
    private void abort(Match m) {
        m.stop();
        complete(m, List.of());
    }

    /** Called by the match after its victory moment (or with an empty ranking when it was cut short). */
    void complete(Match m, List<UUID> ranking) {
        if (matches.get(m.game) == m) matches.remove(m.game);
        List<Player> back = new ArrayList<>();
        for (UUID id : new ArrayList<>(m.active)) {
            if (playing.get(id) != m) continue;
            playing.remove(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;   // offline: the vault returns them on their next join
            p.hideBossBar(m.bar);
            if (returnPlayer(p, true, false)) back.add(p);
        }
        boolean rewards = m.ranked && !m.forfeit && ranking.size() >= Game.MIN;
        if (rewards) dk.ondskabensherre.eventyr.weekly.WeeklyModule.event("wins", 1, m.game.id,
            back.stream().filter(p -> m.won(p.getUniqueId(), ranking)).toList(), m.weeklyReceipt);
        if (m.ranked) {
            for (UUID id : m.names.keySet()) stats.set("players." + id + ".name", m.names.get(id));
            for (UUID id : m.names.keySet()) inc("players." + id + ".played." + m.game.id);
        }
        if (!ranking.isEmpty() && m.ranked) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ranking.size(); i++) sb.append(i == 0 ? "" : ", ").append(i + 1).append(". ").append(m.name(ranking.get(i)));
            Component line = Component.text("[Minigames] ", NamedTextColor.GOLD)
                    .append(Component.text(m.winnerLabel(ranking) + " won " + m.game.display + "! ", m.game.color, TextDecoration.BOLD))
                    .append(Component.text(sb.toString(), NamedTextColor.GRAY));
            Bukkit.getOnlinePlayers().forEach(o -> o.sendMessage(line));
        }
        if (rewards) {
            for (int i = 0; i < ranking.size(); i++) {
                Player p = Bukkit.getPlayer(ranking.get(i));
                if (p == null || !back.contains(p)) {
                    deferredRewards.put(ranking.get(i), new Earned(m.game, m.won(ranking.get(i), ranking)));
                    continue;
                }
                reward(p, m.game, m.won(ranking.get(i), ranking));
            }
        }
        saveStats();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.MinigameModule").runTaskLater(Eventyr.get(), () -> MiniWorld.unloadIfIdle(!matches.isEmpty()), 60L);
        // anyone queued for this game gets a fresh countdown
        if (queues.get(m.game).size() >= Game.MIN) countdown.put(m.game, LOBBY);
    }

    private void reward(Player p, Game g, boolean won) {
        UUID id = p.getUniqueId();
        if (won) {
            int wins = inc("players." + id + ".wins." + g.id);
            if (wins == 1) {
                TitleModule.grant(p, g.titleId);
                p.sendMessage(Component.text("New trail unlocked: " + g.display + ". Wear it with /minigame trail " + g.id, g.color));
            }
            boolean all = true;
            for (Game x : List.of(Game.VOID_FLOOR, Game.SKY_RALLY, Game.CROWN_HEIST)) if (stats.getInt("players." + id + ".wins." + x.id) < 1) all = false;
            if (all) TitleModule.grant(p, "game_master");
        }
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        String today = LocalDate.now().toString();
        int used = today.equals(pdc.get(DAY, PersistentDataType.STRING)) ? pdc.getOrDefault(DAILY, PersistentDataType.INTEGER, 0) : 0;
        if (used >= DAILY_REWARDS) {
            p.sendMessage(Component.text("Daily minigame rewards used up (" + DAILY_REWARDS + "/day); titles and stats still count.", NamedTextColor.GRAY));
            return;
        }
        pdc.set(DAY, PersistentDataType.STRING, today);
        pdc.set(DAILY, PersistentDataType.INTEGER, used + 1);
        ItemStack prize = new ItemStack(Material.EMERALD, won ? 3 : 1);
        for (ItemStack left : p.getInventory().addItem(prize).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        p.sendMessage(Component.text("Reward: " + (won ? 3 : 1) + " emerald" + (won ? "s" : "") + " (" + (used + 1) + "/" + DAILY_REWARDS + " today)",
                won ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, won ? 1.2f : 0.9f);
    }

    private int inc(String path) {
        int v = stats.getInt(path) + 1;
        stats.set(path, v);
        return v;
    }

    private void saveStats() {
        try {
            stats.save(statsFile);
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save minigames.yml", e);
        }
    }

    private void top(CommandSender s, Game only) {
        var section = stats.getConfigurationSection("players");
        s.sendMessage(Component.text("Minigame wins" + (only == null ? "" : " · " + only.display), NamedTextColor.GOLD, TextDecoration.BOLD));
        if (section == null) {
            s.sendMessage(Component.text("Nobody has played yet.", NamedTextColor.GRAY));
            return;
        }
        List<Map.Entry<String, Integer>> rows = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            int w = 0;
            for (Game g : Game.values()) if (only == null || only == g) w += section.getInt(id + ".wins." + g.id);
            rows.add(Map.entry(section.getString(id + ".name", id), w));
        }
        rows.sort((a, b) -> b.getValue() - a.getValue());
        for (int i = 0; i < Math.min(5, rows.size()); i++)
            s.sendMessage(Component.text((i + 1) + ". " + rows.get(i).getKey() + "  " + rows.get(i).getValue(), i == 0 ? NamedTextColor.YELLOW : NamedTextColor.WHITE));
    }

    // ------------------------------------------------------------------ trails (cosmetic)

    private void trail(Player p, String which) {
        if (which == null) {
            StringBuilder sb = new StringBuilder("Your trails: ");
            for (Game g : Game.values()) if (unlocked(p, g)) sb.append(g.id).append(' ');
            p.sendMessage(Component.text(sb + "· /minigame trail <id|off>. Win a game to unlock its trail.", NamedTextColor.GRAY));
            return;
        }
        if (which.equalsIgnoreCase("off")) {
            p.getPersistentDataContainer().remove(TRAIL);
            p.sendMessage(Component.text("Trail off.", NamedTextColor.GRAY));
            return;
        }
        Game g = Game.of(which);
        if (g == null || !unlocked(p, g)) {
            p.sendMessage(Component.text("Win " + (g == null ? "that game" : g.display) + " once to unlock its trail.", NamedTextColor.RED));
            return;
        }
        p.getPersistentDataContainer().set(TRAIL, PersistentDataType.STRING, g.id);
        p.sendMessage(Component.text(g.display + " trail on.", g.color));
    }

    private boolean unlocked(Player p, Game g) {
        return stats.getInt("players." + p.getUniqueId() + ".wins." + g.id) > 0 || p.hasPermission("eventyr.admin");
    }

    private void trails() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            String id = p.getPersistentDataContainer().get(TRAIL, PersistentDataType.STRING);
            if (id == null || playing.containsKey(p.getUniqueId()) || p.getGameMode() == GameMode.SPECTATOR
                    || p.hasPotionEffect(PotionEffectType.INVISIBILITY)) continue;
            Game g = Game.of(id);
            if (g == null) continue;
            Location now = p.getLocation();
            Location last = trailLast.put(p.getUniqueId(), now);
            if (last == null || last.getWorld() != now.getWorld() || last.distanceSquared(now) < 0.01) continue;
            switch (g) {
                case VOID_FLOOR -> p.getWorld().spawnParticle(g.trail, now.clone().add(0, 0.15, 0), 3, 0.15, 0.05, 0.15, 0.02);
                case SKY_RALLY -> p.getWorld().spawnParticle(g.trail, now.clone().add(0, 0.1, 0), 1, 0.1, 0.02, 0.1, 0.005);
                case BOSS_RUSH, MOB_SIEGE, CROWN_HEIST -> p.getWorld().spawnParticle(g.trail, now.clone().add(0, 0.2, 0), 2, 0.15, 0.05, 0.15, 0.3);
            }
        }
    }

    // ------------------------------------------------------------------ listeners: the match

    private Match match(Player p) {
        return playing.get(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        Player a = e.getPlayer();
        if (!MiniWorld.inside(a) && !protectedPlayer(a)) return;
        e.setCancelled(true);                                   // nothing in the arenas takes vanilla damage
        Match m = match(a);
        if (m != null && !m.ending()) {
            if (e.getAttacked() instanceof Player v && match(v) == m) m.attack(a, v);
            else m.attackEntity(a, e.getAttacked());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!MiniWorld.inside(p) && !protectedPlayer(p)) return;
        if (recovering.contains(p.getUniqueId()) || (Vault.has(p.getUniqueId()) && !playing.containsKey(p.getUniqueId()))) { e.setCancelled(true); return; }
        if (e.getAction() == Action.PHYSICAL) {
            e.setCancelled(true);
            return;
        }
        if (e.getClickedBlock() != null) e.setUseInteractedBlock(Event.Result.DENY);
        Match m = match(p);
        if (m != null && !m.ending() && e.getItem() != null) m.interact(p, e.getItem(), e);
    }

    @EventHandler
    public void onProjectile(ProjectileHitEvent e) {
        Projectile proj = e.getEntity();
        if (!MiniWorld.inside(proj) || !(proj.getShooter() instanceof Player s)) return;
        Match m = match(s);
        if (m != null && !m.ending()) m.projectile(s, proj, e.getHitBlock(), e.getHitEntity() instanceof Player v && match(v) == m ? v : null);
        proj.remove();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (MiniWorld.inside(e.getEntity()) || (e.getEntity() instanceof Player p && protectedPlayer(p))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player p) combat.put(p.getUniqueId(), System.currentTimeMillis());
        if (e.getDamager() instanceof Player p) combat.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHunger(FoodLevelChangeEvent e) {
        if (MiniWorld.inside(e.getEntity()) || (e.getEntity() instanceof Player p && protectedPlayer(p))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ listeners: anti-grief

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucket(PlayerBucketFillEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHanging(HangingBreakByEntityEvent e) {
        if (MiniWorld.inside(e.getEntity()) || (e.getEntity() instanceof Player p && protectedPlayer(p))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onStand(PlayerArmorStandManipulateEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityClick(PlayerInteractEntityEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (MiniWorld.inside(e.getPlayer()) || protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (MiniWorld.inside(e.getEntity()) || (e.getEntity() instanceof Player p && protectedPlayer(p))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (protectedPlayer(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !protectedPlayer(p)) return;
        if (!playing.containsKey(p.getUniqueId())) { e.setCancelled(true); return; }
        // the crown and kit stay where they are: no armour slot edits, no container shuffling
        if (e.getSlotType() == InventoryType.SlotType.ARMOR || e.getView().getTopInventory().getType() != InventoryType.CRAFTING)
            e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRecoveryMove(org.bukkit.event.player.PlayerMoveEvent e) {
        if (!e.hasChangedPosition()) return;
        Player p = e.getPlayer();
        if (playing.containsKey(p.getUniqueId()) || restoring.contains(p.getUniqueId()) || !protectedPlayer(p)) return;
        e.setTo(e.getFrom());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && protectedPlayer(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!protectedPlayer(p)) return;
        if (!playing.containsKey(p.getUniqueId())) {
            String command = e.getMessage().toLowerCase(Locale.ROOT).trim();
            if (command.equals("/minigame recover") || command.equals("/mg recover")) return;
            e.setCancelled(true);
            p.sendMessage(Component.text("Inventory recovery is protected. /minigame recover to retry.", NamedTextColor.RED));
            return;
        }
        if (p.hasPermission("eventyr.admin")) return;
        String root = e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        if (root.contains(":")) root = root.substring(root.indexOf(':') + 1);
        if (Set.of("minigame", "mg", "msg", "tell", "w", "r", "reply", "me", "list", "titles", "title").contains(root)) return;
        e.setCancelled(true);
        p.sendMessage(Component.text("Not during a minigame. /minigame leave to go back.", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!protectedPlayer(e.getPlayer())) return;
        if (!playing.containsKey(e.getPlayer().getUniqueId()) && !restoring.contains(e.getPlayer().getUniqueId())) { e.setCancelled(true); return; }
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL || c == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT
                || c == PlayerTeleportEvent.TeleportCause.SPECTATE) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMode(PlayerGameModeChangeEvent e) {
        Player p = e.getPlayer();
        if (!restoring.contains(p.getUniqueId()) && protectedPlayer(p) && e.getNewGameMode() != GameMode.ADVENTURE && (!playing.containsKey(p.getUniqueId()) || !p.hasPermission("eventyr.admin")))
            e.setCancelled(true);
    }

    // ------------------------------------------------------------------ listeners: coming and going

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Match m = match(p);
        if (restoring.contains(p.getUniqueId())) return;
        if (m != null && MiniWorld.owns(e.getFrom()) && !MiniWorld.inside(p)) drop(m, p, "You left the arena; your things are back.");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        queues.values().forEach(q -> q.remove(p.getUniqueId()));
        trailLast.remove(p.getUniqueId());
        recoveryRetry.remove(p.getUniqueId());
        Match m = playing.remove(p.getUniqueId());
        // the vault file stays: they are returned with their things on the next join (even after a restart)
        if (m != null) m.removed(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        recover(p);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!protectedPlayer(p) && !MiniWorld.inside(p)) return;
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Match m = playing.remove(p.getUniqueId());
        if (m == null && !Vault.has(p.getUniqueId())) return;
        if (m != null) m.removed(p);
        Location home = Vault.home(p.getUniqueId());
        e.setRespawnLocation(home != null ? home : MiniWorld.fallback());
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.MinigameModule").runTaskLater(Eventyr.get(), () -> {
            if (p.isOnline()) returnPlayer(p, true, false);
        }, 1L);
    }
}
