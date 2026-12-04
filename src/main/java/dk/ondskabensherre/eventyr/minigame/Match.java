package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.bossbar.BossBar;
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
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One running minigame. The module vaults every player first (see {@link Vault}); a match only ever deals with kit
 * players in adventure mode inside {@link MiniWorld}, takes no damage (the module cancels all of it) and ends with a
 * ranking. Subclasses build their arena in {@link #setup()} and clear it in {@link #teardown()}.
 */
abstract class Match {
    static final NamespacedKey KIT = Keys.key("minigame_kit");

    final MinigameModule module;
    final Game game;
    final World world;
    final boolean ranked;
    /** Everyone who started (name kept for the results even after a quit). */
    final Map<UUID, String> names = new LinkedHashMap<>();
    /** Players still in the match. */
    final Set<UUID> active = new HashSet<>();
    final Map<UUID, Integer> score = new HashMap<>();
    final String weeklyReceipt = UUID.randomUUID().toString();
    final List<Entity> spawned = new ArrayList<>();
    final BossBar bar;
    private BukkitTask task;
    int age;
    private int endIn = -1;
    private List<UUID> result;
    TextDisplay board;

    Match(MinigameModule module, Game game, boolean ranked) {
        this.module = module;
        this.game = game;
        this.world = MiniWorld.get();
        this.ranked = ranked;
        this.bar = BossBar.bossBar(Component.text(game.display, game.color), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
    }

    // ------------------------------------------------------------------ lifecycle

    /** Players are already vaulted; teleports them in. */
    final void begin(List<Player> players) {
        setup();
        for (Player p : players) {
            names.put(p.getUniqueId(), p.getName());
            active.add(p.getUniqueId());
            score.put(p.getUniqueId(), 0);
        }
        int i = 0;
        for (Player p : players) {
            prep(p);
            if (!Travel.teleport(p, spawn(p, i++))) {
                module.drop(this, p, "Could not reach the arena.");
                continue;
            }
            p.showBossBar(bar);
            title(p, game.display, game.blurb, game.color);
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.4f);
        }
        if (active.isEmpty()) {
            stop();
            return;
        }
        started();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.Match").runTaskTimer(Eventyr.get(), this::step, 1L, 1L);
    }

    private void step() {
        try {
            age++;
            if (endIn >= 0) {
                celebrate();
                if (--endIn <= 0) {
                    List<UUID> r = result;
                    stop();
                    module.complete(this, r);
                }
                return;
            }
            for (Player p : players()) {
                if (!MiniWorld.inside(p)) module.drop(this, p, null);
            }
            if (active.isEmpty()) {
                stop();
                module.complete(this, List.of());
                return;
            }
            tick();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(java.util.logging.Level.WARNING, game.display + " tick failed; ending the match", e);
            stop();
            module.complete(this, List.of());
        }
    }

    /** Ends the match with a ranking (best first); everyone is returned after a short victory moment. */
    final void finish(List<UUID> ranking) {
        if (endIn >= 0) return;
        result = ranking;
        endIn = 80;
        String winner = ranking.isEmpty() ? null : winnerLabel(ranking);
        for (Player p : players()) {
            p.getInventory().clear();
            if (winner != null) title(p, winner + " wins!", game.display, game.color);
            else title(p, "Draw", game.display, game.color);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1f);
        }
        bar.name(Component.text(winner == null ? "Draw" : winner + " wins " + game.display, game.color, TextDecoration.BOLD));
        bar.progress(1f);
    }

    private void celebrate() {
        if (result == null || result.isEmpty() || age % 6 != 0) return;
        Player w = Bukkit.getPlayer(result.get(0));
        if (w == null || !active.contains(w.getUniqueId())) return;
        Location at = w.getLocation().add(0, 1, 0);
        world.spawnParticle(Particle.TOTEM_OF_UNDYING, at, 14, 0.4, 0.8, 0.4, 0.25);
        world.spawnParticle(Particle.FIREWORK, at.clone().add(0, 1.5, 0), 6, 0.6, 0.4, 0.6, 0.05);
        if (age % 18 == 0) world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1f, 1.1f);
    }

    /** Stops ticking, removes everything this match spawned and clears the arena. Does not move players. */
    final void stop() {
        if (task != null) task.cancel();
        task = null;
        for (Player p : players()) p.hideBossBar(bar);
        for (Entity e : spawned) if (e.isValid()) e.remove();
        spawned.clear();
        if (board != null && board.isValid()) board.remove();
        try {
            teardown();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(java.util.logging.Level.WARNING, game.display + " teardown failed", e);
        }
    }

    boolean ending() { return endIn >= 0; }

    /** A player left (quit, /minigame leave, teleported away). The module has already returned them. */
    void removed(Player p) {
        p.hideBossBar(bar);
        active.remove(p.getUniqueId());
        if (endIn < 0 && active.size() < (ranked ? 2 : 1)) {
            // last one standing after the rest left: they win only by default, no rewards (ranked=false via module)
            List<UUID> r = new ArrayList<>(active);
            finishForfeit(r);
        }
    }

    void finishForfeit(List<UUID> r) {
        if (r.isEmpty()) return;
        forfeit = true;
        for (Player p : players()) p.sendMessage(Component.text("Everyone else left; the match ends here (no rewards).", NamedTextColor.GRAY));
        finish(r);
    }

    boolean forfeit;

    // ------------------------------------------------------------------ hooks

    abstract void setup();
    abstract void teardown();
    abstract Location spawn(Player p, int index);
    /** Called once after everyone arrived. */
    abstract void started();
    abstract void tick();
    /** A melee swing at another match player (vanilla damage is already cancelled). */
    void attack(Player attacker, Player victim) {}
    void attackEntity(Player attacker, Entity victim) {}
    boolean won(UUID id, List<UUID> ranking) { return !ranking.isEmpty() && id.equals(ranking.get(0)); }
    String winnerLabel(List<UUID> ranking) { return name(ranking.get(0)); }
    /** Right/left click with an item. */
    void interact(Player p, ItemStack item, PlayerInteractEvent e) {}
    /** A projectile thrown by {@code shooter} hit a block or a player. */
    void projectile(Player shooter, org.bukkit.entity.Projectile proj, org.bukkit.block.Block block, Player victim) {}

    // ------------------------------------------------------------------ helpers

    List<Player> players() {
        List<Player> out = new ArrayList<>();
        for (UUID id : active) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) out.add(p);
        }
        return out;
    }

    boolean has(Player p) { return active.contains(p.getUniqueId()); }

    void prep(Player p) {
        p.closeInventory();
        p.setItemOnCursor(null);
        p.getInventory().clear();
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        p.setGameMode(GameMode.ADVENTURE);
        p.setAllowFlight(false);
        p.setFlying(false);
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFoodLevel(20);
        p.setSaturation(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setGlowing(false);
        p.setLevel(0);
        p.setExp(0);
        if (p.isInsideVehicle()) p.leaveVehicle();
    }

    static ItemStack kit(Material m, int amount, String name, TextColor color, String... lore) {
        ItemStack s = new ItemStack(m, amount);
        ItemMeta meta = s.getItemMeta();
        meta.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
        List<Component> lines = new ArrayList<>();
        for (String l : lore) lines.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        lines.add(Component.text("Minigame kit · stays in the arena", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        meta.lore(lines);
        meta.getPersistentDataContainer().set(KIT, PersistentDataType.BYTE, (byte) 1);
        s.setItemMeta(meta);
        return s;
    }

    static boolean isKit(ItemStack s, Material m) {
        return s != null && s.getType() == m && s.hasItemMeta() && s.getItemMeta().getPersistentDataContainer().has(KIT);
    }

    void msg(String text, TextColor color) {
        for (Player p : players()) p.sendMessage(Component.text("[" + game.display + "] ", game.color).append(Component.text(text, color)));
    }

    void title(Player p, String main, String sub, TextColor color) {
        p.showTitle(Title.title(Component.text(main, color, TextDecoration.BOLD), Component.text(sub, NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1600), Duration.ofMillis(400))));
    }

    void titleAll(String main, String sub, TextColor color) {
        for (Player p : players()) title(p, main, sub, color);
    }

    void soundAll(Sound s, float vol, float pitch) {
        for (Player p : players()) p.playSound(p.getLocation(), s, vol, pitch);
    }

    void action(Player p, String text, TextColor color) {
        p.sendActionBar(Component.text(text, color));
    }

    String name(UUID id) { return names.getOrDefault(id, "?"); }

    /** Ranking by score (ties: earlier joiners first, stable). */
    List<UUID> byScore() {
        List<UUID> r = new ArrayList<>(names.keySet());
        r.removeIf(id -> !active.contains(id));
        r.sort(Comparator.comparingInt((UUID id) -> score.getOrDefault(id, 0)).reversed());
        return r;
    }

    void add(UUID id, int pts) { score.merge(id, pts, Integer::sum); }

    /** The floating scoreboard above the arena. */
    void board(Location at, String heading) {
        if (board == null || !board.isValid()) {
            board = world.spawn(at, TextDisplay.class, d -> {
                d.setBillboard(Display.Billboard.CENTER);
                d.setPersistent(false);
                d.setLineWidth(220);
                d.setBackgroundColor(Color.fromARGB(150, 10, 8, 20));
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(),
                        new org.joml.Vector3f(1.6f, 1.6f, 1.6f), new org.joml.AxisAngle4f()));
            });
        }
        Component text = Component.text(heading + "\n", game.color, TextDecoration.BOLD);
        int rank = 1;
        for (UUID id : byScore()) {
            text = text.append(Component.text(rank++ + ". " + name(id) + "  ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(score.getOrDefault(id, 0) + "\n", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false));
        }
        board.text(text);
    }

    <T extends Entity> T spawnTracked(Location at, Class<T> type, Consumer<T> init) {
        T e = world.spawn(at, type, x -> {
            x.setPersistent(false);
            init.accept(x);
        });
        spawned.add(e);
        return e;
    }

    static void ring(World w, Location c, double r, Particle.DustOptions dust, int points) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, dust);
        }
    }
}
