package dk.ondskabensherre.eventyr.rig;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * ModelEngine-style skeletal models on ItemDisplays (format: tasks/rig_format.md).
 *
 * Rig files come from the jar ({@code rigs/<id>.json}) and may be overridden by {@code plugins/Eventyr/rigs/<id>.json}
 * for live iteration; {@code /eventyr reload content} re-reads them and swaps the definition of every live rig in
 * place (a broken file is reported and its previous version stays). {@link #spawn} attaches a rig to a base entity;
 * the module ticks every rig, flashes it on damage, plays "attack" on melee hits, plays "death" when the base dies
 * and drops it when the base leaves the world. On enable the pure math (easing, sampling, bone composition,
 * event timing, look angles) is self-checked and every rig is checked against the contract.
 */
public final class RigModule implements Module, Listener {

    private static final float ELITE_SCALE = 1.12f;

    private Map<String, RigDef> defs = Map.of();
    private final Map<UUID, Rig> rigs = new HashMap<>();
    private BukkitTask task;
    private int failures;
    private static java.util.concurrent.CompletableFuture<Map<String, RigDef>> prepared;

    /** Called by the host with a captured path; the worker reads files and computes animation data only. */
    public static void prepare(Path directory) {
        var logger = Eventyr.get().getLogger();
        boolean debug = Eventyr.get().debug();
        prepared = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            long start = System.nanoTime();
            try { return new RigModule().load(Map.of(), directory); }
            finally {
                long elapsed = System.nanoTime() - start;
                dk.ondskabensherre.eventyr.Perf.counter("startup/rig parse worker").add(elapsed);
                if (debug) logger.info(String.format(java.util.Locale.ROOT,
                        "[perf82 startup] rig parse worker %.3f ms", elapsed / 1e6));
            }
        });
    }

    /** The running module, or null if it is not built/enabled. */
    public static RigModule get() {
        return Eventyr.get().module(RigModule.class);
    }

    /** True if a rig file with this id is loaded (and the module runs). */
    public static boolean exists(String rigId) {
        RigModule m = get();
        return m != null && rigId != null && m.has(rigId);
    }

    @Override
    public void enable() {
        for (World w : Bukkit.getWorlds()) {
            for (ItemDisplay d : w.getEntitiesByClass(ItemDisplay.class)) {
                if (d.getScoreboardTags().contains(Rig.ENGINE_TAG)) d.remove();
            }
        }
        if (prepared != null) {
            try { defs = prepared.join(); }
            finally { prepared = null; }
        } else defs = load(Map.of());
        List<String> broken = RigSelfTest.run();
        for (String b : broken) warn("self-check failed: " + b);
        if (broken.isEmpty()) Eventyr.get().getLogger().info("Rig engine self-check ok; " + defs.size() + " rigs: " + defs.keySet());
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.rig.RigModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        CommandHub.register(Commands.literal("eventyr").then(command()), "Eventyr admin commands");
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        task = null;
        for (Rig r : new ArrayList<>(rigs.values())) {
            r.kill();
            if (r.base().getScoreboardTags().contains(PREVIEW)) r.base().remove();
        }
        rigs.clear();
    }

    @Override
    public void reload() {
        defs = load(defs);
        for (Rig r : new ArrayList<>(rigs.values())) {
            RigDef d = defs.get(r.id());
            if (d == null) r.kill();
            else r.redefine(d);
        }
    }

    // ------------------------------------------------------------------ API

    public boolean has(String rigId) {
        return defs.containsKey(rigId);
    }

    /** Ids of every loaded rig. */
    public java.util.Set<String> ids() {
        return defs.keySet();
    }

    /**
     * Attaches rig {@code rigId} to {@code base} (replacing a rig it already has) and hides the base unless the rig
     * sets "hide_base": false. Elites (PDC eventyr:elite) are drawn 12 % larger. Null if the rig is unknown.
     */
    public Rig spawn(String rigId, LivingEntity base) {
        boolean elite = base.getPersistentDataContainer().has(Keys.key("elite"));
        return spawn(rigId, base, elite ? ELITE_SCALE : 1f);
    }

    /** Like {@link #spawn(String, LivingEntity)} with an extra size factor on top of the rig's own scale. */
    public Rig spawn(String rigId, LivingEntity base, float extraScale) {
        RigDef d = defs.get(rigId);
        if (d == null || base == null || !base.isValid() || base.isDead()) return null;
        Rig old = rigs.get(base.getUniqueId());
        if (old != null) old.kill();
        if (d.hideBase) base.setInvisible(true);
        Rig r = new Rig(this, d, base, extraScale > 0 ? extraScale : 1f);
        rigs.put(base.getUniqueId(), r);
        return r;
    }

    /** The live rig on {@code base}, or null. */
    public Rig of(Entity base) {
        if (base == null) return null;
        Rig r = rigs.get(base.getUniqueId());
        return r != null && r.valid() ? r : null;
    }

    /** Number of live rigs and of their spawned displays (for diagnostics). */
    public int[] stats() {
        int d = 0;
        for (Rig r : rigs.values()) d += r.displays();
        return new int[]{rigs.size(), d};
    }

    void forget(Rig r) {
        rigs.remove(r.base().getUniqueId(), r);
    }

    void warn(String msg) {
        Eventyr.get().getLogger().warning("[rig] " + msg);
    }

    // ------------------------------------------------------------------ ticking and events

    private void tick() {
        for (Rig r : new ArrayList<>(rigs.values())) {
            try {
                r.tick();
            } catch (Throwable t) {
                if (failures++ < 20) warn("rig " + r.id() + " tick failed: " + t);
                r.kill();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getFinalDamage() <= 0) return;
        Rig r = rigs.get(e.getEntity().getUniqueId());
        if (r != null) r.hurt();
    }

    /** The generic melee swing of a rigged attacker. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        Rig r = rigs.get(e.getDamager().getUniqueId());
        if (r != null && !r.busy() && r.has("attack")) r.playOnce("attack");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent e) {
        Rig r = rigs.get(e.getEntity().getUniqueId());
        if (r != null) r.die();
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        Rig r = rigs.get(e.getEntity().getUniqueId());
        // a dying rig keeps playing where the base fell; anything else leaves with its base (unload, despawn, removal)
        if (r != null && r.base() == e.getEntity() && !r.dying()) r.remove();
    }

    // ------------------------------------------------------------------ loading

    /** Reads every rig file; a file that fails to parse keeps its entry from {@code previous} (if any). */
    private Map<String, RigDef> load(Map<String, RigDef> previous) {
        return load(previous, Eventyr.get().getDataPath().resolve("rigs"));
    }

    private Map<String, RigDef> load(Map<String, RigDef> previous, Path dir) {
        Map<String, String> sources = new TreeMap<>();
        Map<String, JsonObject> raw = new TreeMap<>();
        readJar(raw, sources);
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path f : files) {
                    String id = strip(f.getFileName().toString());
                    try (Reader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                        raw.put(id, JsonParser.parseReader(in).getAsJsonObject());
                        sources.put(id, "plugins/Eventyr/rigs/" + f.getFileName());
                    } catch (IOException | RuntimeException ex) {
                        warn(f.getFileName() + ": " + ex.getMessage());
                    }
                }
            } catch (IOException ex) {
                warn("cannot list " + dir + ": " + ex.getMessage());
            }
        }
        Map<String, RigDef> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonObject> en : raw.entrySet()) {
            String file = en.getKey();
            try {
                RigDef d = RigDef.parse(file, en.getValue());
                out.put(d.id, d);
                for (String w : d.warnings()) warn(d.id + ": " + w);
            } catch (RuntimeException ex) {
                warn(sources.getOrDefault(file, file) + " is broken: " + ex.getMessage()
                        + (previous.containsKey(file) ? " (keeping the previous version)" : ""));
                if (previous.containsKey(file)) out.put(file, previous.get(file));
            }
        }
        return Map.copyOf(out);
    }

    /** Rig files shipped in this module's own jar (or classes folder in a dev run). */
    private void readJar(Map<String, JsonObject> raw, Map<String, String> sources) {
        try {
            URL loc = RigModule.class.getProtectionDomain().getCodeSource().getLocation();
            Path p = Path.of(loc.toURI());
            if (Files.isRegularFile(p)) {
                try (JarFile jar = new JarFile(p.toFile())) {
                    Enumeration<JarEntry> it = jar.entries();
                    while (it.hasMoreElements()) {
                        JarEntry e = it.nextElement();
                        String n = e.getName();
                        if (e.isDirectory() || !n.startsWith("rigs/") || !n.endsWith(".json") || n.indexOf('/', 5) >= 0) continue;
                        String id = strip(n.substring(5));
                        try (InputStream in = jar.getInputStream(e); Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                            raw.put(id, JsonParser.parseReader(r).getAsJsonObject());
                            sources.put(id, n);
                        } catch (IOException | RuntimeException ex) {
                            warn(n + ": " + ex.getMessage());
                        }
                    }
                }
            } else if (Files.isDirectory(p.resolve("rigs"))) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(p.resolve("rigs"), "*.json")) {
                    for (Path f : files) {
                        try (Reader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                            raw.put(strip(f.getFileName().toString()), JsonParser.parseReader(in).getAsJsonObject());
                            sources.put(strip(f.getFileName().toString()), "rigs/" + f.getFileName());
                        }
                    }
                }
            }
        } catch (Exception ex) {
            warn("cannot read the rigs shipped in the jar: " + ex);
        }
    }

    private static String strip(String file) {
        return file.endsWith(".json") ? file.substring(0, file.length() - 5) : file;
    }

    // ------------------------------------------------------------------ admin command

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> command() {
        SuggestionProvider<CommandSourceStack> rigIds = (ctx, b) -> {
            defs.keySet().forEach(b::suggest);
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> anims = (ctx, b) -> {
            Rig r = ctx.getSource().getSender() instanceof Player p ? nearest(p) : null;
            if (r != null) r.clips().forEach(b::suggest);
            return b.buildFuture();
        };
        return Commands.literal("rig")
                .requires(s -> s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> info(ctx.getSource().getSender()))
                .then(Commands.literal("list").executes(ctx -> info(ctx.getSource().getSender())))
                .then(Commands.literal("test").executes(ctx -> test(ctx.getSource().getSender())))
                .then(Commands.literal("reload").executes(ctx -> {
                    reload();
                    say(ctx.getSource().getSender(), "Reloaded " + defs.size() + " rigs: " + defs.keySet(), NamedTextColor.GREEN);
                    return 1;
                }))
                .then(Commands.literal("spawn").then(Commands.argument("id", StringArgumentType.word()).suggests(rigIds)
                        .executes(this::preview)))
                .then(Commands.literal("play").then(Commands.argument("animation", StringArgumentType.word()).suggests(anims)
                        .executes(ctx -> play(ctx, false))))
                .then(Commands.literal("loop").then(Commands.argument("animation", StringArgumentType.word()).suggests(anims)
                        .executes(ctx -> play(ctx, true))))
                .then(Commands.literal("stop").executes(ctx -> {
                    Rig r = ctx.getSource().getSender() instanceof Player p ? nearest(p) : null;
                    if (r != null) r.stop();
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    int n = 0;
                    for (Rig r : new ArrayList<>(rigs.values())) {
                        if (r.base() instanceof ArmorStand a && a.getScoreboardTags().contains(PREVIEW)) {
                            r.kill();
                            a.remove();
                            n++;
                        }
                    }
                    say(ctx.getSource().getSender(), "Removed " + n + " rig previews.", NamedTextColor.GRAY);
                    return 1;
                }));
    }

    private static final String PREVIEW = "eventyr_rig_preview";

    private int info(CommandSender s) {
        int[] st = stats();
        say(s, "Rigs loaded: " + defs.keySet() + "  live: " + st[0] + "  displays: " + st[1], NamedTextColor.GOLD);
        for (RigDef d : defs.values()) {
            say(s, " " + d.id + ": " + d.bones.size() + " bones, " + d.displayCount + " displays, clips " + d.anims.keySet(), NamedTextColor.GRAY);
        }
        return 1;
    }

    private int test(CommandSender s) {
        List<String> broken = RigSelfTest.run();
        if (broken.isEmpty()) say(s, "Rig engine self-check: all checks ok.", NamedTextColor.GREEN);
        for (String b : broken) say(s, "FAIL " + b, NamedTextColor.RED);
        for (RigDef d : defs.values()) for (String w : d.warnings()) say(s, d.id + ": " + w, NamedTextColor.YELLOW);
        return 1;
    }

    /** Spawns a rig on a still, invisible marker-less armor stand in front of the player (cleared by /eventyr rig clear). */
    private int preview(CommandContext<CommandSourceStack> ctx) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        String id = StringArgumentType.getString(ctx, "id");
        if (!has(id)) {
            say(p, "Unknown rig " + id, NamedTextColor.RED);
            return 0;
        }
        Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(4));
        at.setYaw(p.getLocation().getYaw() + 180);
        at.setPitch(0);
        ArmorStand stand = p.getWorld().spawn(at, ArmorStand.class, a -> {
            a.setPersistent(false);
            a.setGravity(false);
            a.setInvisible(true);
            a.setInvulnerable(true);
            a.addScoreboardTag(PREVIEW);
        });
        Rig r = spawn(id, stand, 1f);
        if (r != null) r.look(p);
        say(p, "Spawned rig " + id + ". /eventyr rig play <clip> plays on the nearest rig.", NamedTextColor.GREEN);
        return 1;
    }

    private int play(CommandContext<CommandSourceStack> ctx, boolean loop) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        Rig r = nearest(p);
        String clip = StringArgumentType.getString(ctx, "animation");
        if (r == null) {
            say(p, "No rig within 32 blocks.", NamedTextColor.RED);
            return 0;
        }
        boolean ok = loop ? r.play(clip) : r.playOnce(clip, () -> say(p, clip + ": hit", NamedTextColor.GRAY));
        say(p, ok ? "Playing " + clip + " on " + r.id() + " (" + r.length(clip) + " ticks)" : r.id() + " has no clip " + clip,
                ok ? NamedTextColor.GREEN : NamedTextColor.RED);
        return ok ? 1 : 0;
    }

    private Rig nearest(Player p) {
        Rig best = null;
        double bd = 32 * 32;
        for (Rig r : rigs.values()) {
            if (!r.valid() || r.base().getWorld() != p.getWorld()) continue;
            double d = r.base().getLocation().distanceSquared(p.getLocation());
            if (d < bd) {
                bd = d;
                best = r;
            }
        }
        return best;
    }

    private static void say(CommandSender s, String msg, NamedTextColor c) {
        s.sendMessage(Component.text(msg, c));
    }
}
