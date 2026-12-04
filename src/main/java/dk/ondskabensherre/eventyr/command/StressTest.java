package dk.ondskabensherre.eventyr.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * /eventyr stress abilities|bosses|all. Runs on sky platforms far from spawn (chunks held by plugin tickets, platform
 * blocks restored afterwards).
 *
 * <p>Abilities: four test zones work in lockstep, each ability takes a multiple of {@value #JOB} ticks: one probe
 * cast (displays per cast), then a 30-tick burst where 5 still zombie casters each fire it every tick (cooldowns
 * reset) at 20 still targets, then settling for max(10 s, the longest duration/window/lifetime the ability declares);
 * then the casters are removed (summons and caster-bound effects must end with their summoner) and 2 s later
 * anything the test or an ability spawned that is still in the zone is a leak. Everything but players and dummies is
 * removed; natural spawns and plain drops (no plugin spawn reason, no Eventyr marker) are not counted. Zones start
 * {@value #STAGGER} ticks apart so bursts never overlap and MSPT stays attributable.
 *
 * <p>Displays are counted without mob/boss bodies (scoreboard tag "eventyr_rig"), which are reported separately as
 * bodyDisplays; a boss body's own budget is checked by BossModule#testFight.
 *
 * <p>Bosses: one at a time, BossModule#testFight(bossId, location, 45) (reflective), then 10 s of settling.
 *
 * <p>Results: plugins/Eventyr/stress-report.txt and one "EVENTYR-STRESS" log line per ability/boss plus a summary.
 */
final class StressTest {

    private static final int JOB = 300, PROBE_END = 20, BURST_END = 50, MEASURE_END = 70, STAGGER = 60, ZONES = 4;
    private static final int BOSS_SECONDS = 45, SETTLE = 200, ORPHAN = 40;
    /** Params that say how long an ability's effect or summons last (ticks). */
    private static final String[] DURATIONS = {"duration", "window", "lifetime"};
    /** Spawn reasons of entities no ability made (natural spawns, plain drops). */
    private static final Set<SpawnReason> NATURAL = EnumSet.of(SpawnReason.NATURAL, SpawnReason.CHUNK_GEN, SpawnReason.DEFAULT,
            SpawnReason.BREEDING, SpawnReason.EGG, SpawnReason.SPAWNER, SpawnReason.PATROL, SpawnReason.RAID, SpawnReason.VILLAGE_DEFENSE);
    private static final double RADIUS = 48, HEIGHT = 96, MSPT_BUDGET = 30, DISPLAY_BUDGET = 24;
    private static final int PLATFORM_Y = 200, PLATFORM_R = 18;

    private final CommandSender sender;
    private final Runnable done;
    private final boolean abilities, bosses;
    private final Logger log = Eventyr.get().getLogger();
    private final World world = Bukkit.getWorlds().getFirst();
    private final List<String> lines = new ArrayList<>();
    private final List<String> flagged = new ArrayList<>();
    private final Map<Block, BlockData> restore = new LinkedHashMap<>();
    private final List<Chunk> tickets = new ArrayList<>();
    private final Deque<TestAbilities.Case> queue = new ArrayDeque<>();
    private final List<Zone> zones = new ArrayList<>();
    private final Deque<String> bossQueue = new ArrayDeque<>();
    private TestAbilities.LogTap tap;
    private BukkitTask task;
    private long[] lastTimes;
    private double lastMspt;
    private int clock;
    private BossRun boss;
    private int abilityCount, bossCount;

    StressTest(CommandSender sender, String what, Runnable done) {
        this.sender = sender;
        this.done = done;
        this.abilities = what.equals("abilities") || what.equals("all");
        this.bosses = what.equals("bosses") || what.equals("all");
    }

    void start() {
        if (abilities) queue.addAll(TestAbilities.cases());
        if (bosses) bossQueue.addAll(bossIds());
        abilityCount = queue.size();
        bossCount = bossQueue.size();
        for (int i = 0; i < (abilities ? ZONES : 1); i++) {
            Location c = new Location(world, 1600 + 128 * i + 0.5, PLATFORM_Y, 1600.5);
            platform(c);
            zones.add(new Zone(c, -i * STAGGER - 100));
        }
        tap = new TestAbilities.LogTap().install();
        lastTimes = Bukkit.getServer().getTickTimes().clone();
        say("EVENTYR-STRESS start: " + abilityCount + " abilities in " + zones.size() + " zones (~"
                + (abilityCount * JOB / ZONES / 20 + 10) + "+ s), " + bossCount + " bosses (~" + bossCount * (BOSS_SECONDS + 10) + " s)");
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.command.StressTest").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    void cancel() {
        if (task != null) task.cancel();
        cleanup();
    }

    // ------------------------------------------------------------------ setup

    private void platform(Location center) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Chunk ch = world.getChunkAt((center.getBlockX() >> 4) + dx, (center.getBlockZ() >> 4) + dz);
                if (ch.addPluginChunkTicket(Eventyr.get())) tickets.add(ch);
            }
        }
        for (int dx = -PLATFORM_R; dx <= PLATFORM_R; dx++) {
            for (int dz = -PLATFORM_R; dz <= PLATFORM_R; dz++) {
                if (dx * dx + dz * dz > PLATFORM_R * PLATFORM_R) continue;
                Block b = world.getBlockAt(center.getBlockX() + dx, PLATFORM_Y - 1, center.getBlockZ() + dz);
                restore.putIfAbsent(b, b.getBlockData());
                b.setType(Material.SMOOTH_STONE, false);
            }
        }
    }

    private static List<String> bossIds() {
        List<String> out = new ArrayList<>();
        var raw = Eventyr.get().content().raw("bosses");
        if (raw == null || !raw.isJsonArray()) return out;
        for (var e : raw.getAsJsonArray()) if (e.isJsonObject() && e.getAsJsonObject().has("id")) out.add(e.getAsJsonObject().get("id").getAsString());
        return out;
    }

    // ------------------------------------------------------------------ main loop

    private void tick() {
        clock++;
        sampleMspt();
        boolean busy = false;
        for (Zone z : zones) busy |= z.tick();
        if (!busy && boss == null && bosses && !bossQueue.isEmpty()) boss = new BossRun(bossQueue.poll(), zones.getFirst().center);
        if (boss != null) {
            busy = true;
            if (boss.tick()) boss = null;
        }
        if (!busy && queue.isEmpty() && bossQueue.isEmpty()) finish();
    }

    /** MSPT of the tick that just finished: the entries of getTickTimes() that changed since last tick. */
    private void sampleMspt() {
        long[] now = Bukkit.getServer().getTickTimes();
        long max = 0;
        for (int i = 0; i < now.length && i < lastTimes.length; i++) if (now[i] != lastTimes[i]) max = Math.max(max, now[i]);
        lastTimes = now.clone();
        lastMspt = max / 1_000_000.0;
    }

    private List<Entity> around(Location c) {
        return new ArrayList<>(world.getNearbyEntities(c, RADIUS, HEIGHT, RADIUS));
    }

    /** Effect displays: every display but mob and boss bodies. */
    private static int displays(List<Entity> list) {
        int n = 0;
        for (Entity e : list) if (e instanceof Display && !body(e)) n++;
        return n;
    }

    private static int bodies(List<Entity> list) {
        int n = 0;
        for (Entity e : list) if (body(e)) n++;
        return n;
    }

    private static boolean body(Entity e) {
        return e instanceof Display && e.getScoreboardTags().contains(dk.ondskabensherre.eventyr.mob.Rig.TAG);
    }

    /**
     * True for entities a test can have caused: plugin spawns (displays, projectiles, falling blocks, anything with
     * a non-natural spawn reason) and anything carrying an Eventyr PDC key or tag. Naturally spawned animals and
     * plain item/xp drops that wandered into or loaded inside the zone are not leaks.
     */
    private static boolean ours(Entity e) {
        if (e instanceof Display || e instanceof Projectile || e instanceof FallingBlock || e instanceof TNTPrimed
                || e instanceof AreaEffectCloud || e instanceof Interaction) return true;
        if (!NATURAL.contains(e.getEntitySpawnReason())) return true;
        for (NamespacedKey k : e.getPersistentDataContainer().getKeys()) if (k.getNamespace().equals("eventyr")) return true;
        for (String tag : e.getScoreboardTags()) if (tag.startsWith("eventyr")) return true;
        return false;
    }

    /** Longest duration/window/lifetime (ticks) the ability declares in its params (signatures: signatures.json), or 0. */
    private static int declared(TestAbilities.Case c) {
        JsonObject params = c.ref().params;
        if (c.id().startsWith("sig:")) {
            SignatureDef s = Eventyr.get().content().signatures.get(c.id().substring(4));
            if (s != null && s.params != null) params = s.params;
        }
        if (params == null) return 0;
        int best = 0;
        for (String k : DURATIONS) {
            JsonElement v = params.get(k);
            if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) best = Math.max(best, (int) Math.ceil(v.getAsDouble()));
        }
        return best;
    }

    private static int foreign(List<Entity> list) {
        int n = 0;
        for (Entity e : list) if (TestAbilities.foreign(e)) n++;
        return n;
    }

    /** Removes everything but players and dummies from a zone; returns what of it {@link #ours} was there, by type. */
    private Map<String, Integer> sweep(Location c) {
        Map<String, Integer> found = new TreeMap<>();
        for (Entity e : around(c)) {
            if (!TestAbilities.foreign(e)) continue;
            if (ours(e)) found.merge(e.getType().name().toLowerCase(Locale.ROOT), 1, Integer::sum);
            e.remove();
        }
        return found;
    }

    // ------------------------------------------------------------------ ability zones

    /** One test area running one ability at a time. */
    private final class Zone {
        final Location center;
        final Zombie[] casters = new Zombie[5];
        final Zombie[] targets = new Zombie[20];
        TestAbilities.Case job;
        int t;
        /** Tick the casters are removed, tick the leaks are counted, ticks the job occupies (a multiple of JOB). */
        int orphanAt, sweepAt, length;
        int errorsAtStart, ran, declined, peakEntities, peakDisplays, peakBodies, probeDisplays, baseDisplays, baseBodies, samples;
        double msptSum, msptMax;

        Zone(Location center, int startOffset) {
            this.center = center;
            this.t = startOffset;
        }

        /** True while this zone still has or gets work. */
        boolean tick() {
            if (t < 0) {
                t++;
                return !queue.isEmpty();
            }
            if (job == null) {
                if (queue.isEmpty()) return false;
                begin(queue.poll());
            }
            t++;
            List<Entity> near = t <= MEASURE_END ? around(center) : null;
            if (near != null) {
                peakEntities = Math.max(peakEntities, foreign(near));
                int d = displays(near) - baseDisplays;
                peakDisplays = Math.max(peakDisplays, d);
                peakBodies = Math.max(peakBodies, bodies(near) - baseBodies);
                if (t <= PROBE_END) probeDisplays = Math.max(probeDisplays, d);
            }
            if (t == 1) fire(0);
            else if (t > PROBE_END && t <= BURST_END) for (int i = 0; i < casters.length; i++) fire(i);
            if (t > PROBE_END && t <= MEASURE_END) {
                msptSum += lastMspt;
                msptMax = Math.max(msptMax, lastMspt);
                samples++;
            }
            if (t == orphanAt) orphan();
            if (t >= sweepAt) end();
            return true;
        }

        /** The summoner is gone: removes the casters (fresh ones are spawned for the next job). */
        private void orphan() {
            for (int i = 0; i < casters.length; i++) {
                if (casters[i] != null) casters[i].remove();
                casters[i] = null;
            }
        }

        private void begin(TestAbilities.Case c) {
            job = c;
            t = 0;
            orphanAt = BURST_END + Math.max(SETTLE, declared(c));
            sweepAt = orphanAt + ORPHAN;
            length = (sweepAt + JOB - 1) / JOB * JOB;
            ran = declined = peakEntities = peakDisplays = peakBodies = probeDisplays = samples = 0;
            msptSum = msptMax = 0;
            sweep(center);
            for (int i = 0; i < casters.length; i++) {
                Location at = center.clone().add(-4 + 2 * i, 0, -3);
                at.setYaw(0);
                casters[i] = fresh(casters[i], at, 200);
            }
            for (int i = 0; i < targets.length; i++) {
                Location at = center.clone().add(-4 + 2 * (i % 5), 0, 4 + 2 * (i / 5));
                targets[i] = fresh(targets[i], at, 1000);
            }
            List<Entity> before = around(center);
            baseDisplays = displays(before);
            baseBodies = bodies(before);
            errorsAtStart = tap.caught.size();
        }

        /** Reuses a dummy (healed, put back) or spawns a new one. */
        private Zombie fresh(Zombie z, Location at, double hp) {
            if (z == null || !z.isValid() || z.isDead()) return TestAbilities.dummy(at, hp);
            z.teleport(at);
            z.setFireTicks(0);
            z.clearActivePotionEffects();
            var max = z.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (max != null) z.setHealth(max.getValue());
            return z;
        }

        private void fire(int i) {
            AbilityModule am = AbilityModule.get();
            Zombie caster = casters[i];
            if (am == null || caster == null || !caster.isValid()) return;
            Zombie target = null;
            for (int k = 0; k < targets.length && target == null; k++) {
                Zombie z = targets[(i * 4 + k) % targets.length];
                if (z != null && z.isValid() && !z.isDead()) target = z;
            }
            am.resetCooldowns(caster);
            tap.current = job.id();
            try {
                if (am.fire(caster, job.ref(), job.ref().trigger, null, null, target, null, null)) ran++;
                else declined++;
            } catch (Throwable th) {
                tap.caught.add(job.id() + " | " + th);
            }
        }

        private void end() {
            Map<String, Integer> leaks = sweep(center);
            int errors = 0;
            String firstError = null;
            for (int i = errorsAtStart; i < tap.caught.size(); i++) {
                String line = tap.caught.get(i);
                if (!line.startsWith(job.id() + " | ")) continue;
                errors++;
                if (firstError == null) firstError = line.substring(job.id().length() + 3);
            }
            double avg = samples == 0 ? 0 : msptSum / samples;
            List<String> flags = new ArrayList<>();
            if (errors > 0) flags.add("THREW");
            if (avg > MSPT_BUDGET) flags.add("MSPT");
            if (probeDisplays > DISPLAY_BUDGET) flags.add("DISPLAYS");
            if (!leaks.isEmpty()) flags.add("LEAK");
            String line = String.format(Locale.ROOT,
                    "EVENTYR-STRESS ability=%s ran=%d declined=%d threw=%d msptAvg=%.1f msptMax=%.1f peakEntities=%d "
                            + "peakDisplays=%d bodyDisplays=%d displaysPerCast=%d settle=%ds leaks=%s flags=%s%s",
                    job.id(), ran, declined, errors, avg, msptMax, peakEntities, peakDisplays, peakBodies, probeDisplays,
                    (sweepAt - BURST_END) / 20,
                    leaks.isEmpty() ? "none" : leaks, flags.isEmpty() ? "ok" : String.join(",", flags),
                    firstError == null ? "" : " error=" + firstError);
            record(line, !flags.isEmpty());
            job = null;
            t = sweepAt - length; // idle to the end of the job's slot so the zones stay in lockstep
            if (queue.isEmpty()) {
                for (Zombie z : casters) if (z != null) z.remove();
                for (Zombie z : targets) if (z != null) z.remove();
            }
        }
    }

    // ------------------------------------------------------------------ bosses

    /** One boss fight through BossModule#testFight. */
    private final class BossRun {
        final String id;
        final Location at;
        int t, errorsAtStart, peakDisplays, peakBodies, peakEntities, samples, baseDisplays, baseBodies;
        double msptSum, msptMax;
        String failure;

        BossRun(String id, Location at) {
            this.id = id;
            this.at = at;
            sweep(at);
            List<Entity> before = around(at);
            baseDisplays = displays(before);
            baseBodies = bodies(before);
            errorsAtStart = tap.caught.size();
            tap.current = "boss:" + id;
            failure = startFight();
        }

        private String startFight() {
            try {
                Class<?> cls = Class.forName("dk.ondskabensherre.eventyr.boss.BossModule");
                Method m = cls.getMethod("testFight", String.class, Location.class, int.class);
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object module = Eventyr.get().module((Class) cls);
                if (module == null && !java.lang.reflect.Modifier.isStatic(m.getModifiers())) return "BossModule not enabled";
                m.invoke(module, id, at.clone(), BOSS_SECONDS);
                return null;
            } catch (ClassNotFoundException e) {
                return "BossModule missing";
            } catch (NoSuchMethodException e) {
                return "BossModule.testFight(String, Location, int) missing";
            } catch (ReflectiveOperationException | RuntimeException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                tap.caught.add("boss:" + id + " | " + cause);
                return null;
            }
        }

        /** True when finished. */
        boolean tick() {
            t++;
            if (failure != null) {
                record("EVENTYR-STRESS boss=" + id + " skipped=\"" + failure + "\" flags=MISSING", true);
                return true;
            }
            if (t <= BOSS_SECONDS * 20) {
                List<Entity> near = around(at);
                peakDisplays = Math.max(peakDisplays, displays(near) - baseDisplays);
                peakBodies = Math.max(peakBodies, bodies(near) - baseBodies);
                peakEntities = Math.max(peakEntities, foreign(near));
                msptSum += lastMspt;
                msptMax = Math.max(msptMax, lastMspt);
                samples++;
                return false;
            }
            if (t < BOSS_SECONDS * 20 + SETTLE) return false;
            Map<String, Integer> leaks = sweep(at);
            int errors = 0;
            String firstError = null;
            String prefix = "boss:" + id + " | ";
            for (int i = errorsAtStart; i < tap.caught.size(); i++) {
                String line = tap.caught.get(i);
                if (!line.startsWith(prefix)) continue;
                errors++;
                if (firstError == null) firstError = line.substring(prefix.length());
            }
            double avg = samples == 0 ? 0 : msptSum / samples;
            List<String> flags = new ArrayList<>();
            if (errors > 0) flags.add("THREW");
            if (avg > MSPT_BUDGET) flags.add("MSPT");
            if (peakDisplays > DISPLAY_BUDGET) flags.add("DISPLAYS");
            if (!leaks.isEmpty()) flags.add("LEAK");
            record(String.format(Locale.ROOT,
                    "EVENTYR-STRESS boss=%s seconds=%d threw=%d msptAvg=%.1f msptMax=%.1f peakEntities=%d peakDisplays=%d bodyDisplays=%d leaks=%s flags=%s%s",
                    id, BOSS_SECONDS, errors, avg, msptMax, peakEntities, peakDisplays, peakBodies, leaks.isEmpty() ? "none" : leaks,
                    flags.isEmpty() ? "ok" : String.join(",", flags), firstError == null ? "" : " error=" + firstError), !flags.isEmpty());
            return true;
        }
    }

    // ------------------------------------------------------------------ report

    private void record(String line, boolean flag) {
        lines.add(line);
        if (flag) flagged.add(line);
        log.info(line);
        if (flag && !(sender instanceof ConsoleCommandSender)) sender.sendMessage(Component.text(line, NamedTextColor.RED));
    }

    private void finish() {
        task.cancel();
        cleanup();
        String summary = "EVENTYR-STRESS summary abilities=" + abilityCount + " bosses=" + bossCount + " flagged=" + flagged.size()
                + " (budgets: msptAvg<=" + (int) MSPT_BUDGET + "ms, displaysPerCast<=" + (int) DISPLAY_BUDGET + ", no leaks, no exceptions)";
        lines.add(summary);
        Path file = Eventyr.get().getDataPath().resolve("stress-report.txt");
        List<String> out = new ArrayList<>();
        out.add("Eventyr stress report, " + java.time.LocalDateTime.now().withNano(0));
        out.add(summary);
        out.add("");
        out.add("Flagged:");
        out.addAll(flagged.isEmpty() ? List.of("  none") : flagged.stream().map(l -> "  " + l).toList());
        out.add("");
        out.add("All:");
        out.addAll(lines.stream().map(l -> "  " + l).toList());
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, out);
        } catch (IOException e) {
            log.warning("Could not write " + file + ": " + e);
        }
        say(summary + " -> " + file);
        done.run();
    }

    private void cleanup() {
        if (tap != null) tap.uninstall();
        for (Zone z : zones) {
            for (Entity e : around(z.center)) if (TestAbilities.foreign(e) || TestAbilities.isDummy(e)) e.remove();
        }
        for (Map.Entry<Block, BlockData> e : restore.entrySet()) e.getKey().setBlockData(e.getValue(), false);
        restore.clear();
        for (Chunk c : tickets) c.removePluginChunkTicket(Eventyr.get());
        tickets.clear();
    }

    private void say(String line) {
        log.info(line);
        if (!(sender instanceof ConsoleCommandSender)) sender.sendMessage(Component.text(line, NamedTextColor.GRAY));
    }
}
