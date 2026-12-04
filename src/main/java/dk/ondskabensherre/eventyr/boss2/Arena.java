package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * Owner of short-lived effect state: timed jobs (ticked by the owner, so they stop with it), temporary entities
 * (displays, parts) and temporary blocks (restored on cleanup). A boss fight is an Arena; player-cast boss weapon
 * abilities use the module's shared one. Everything is removed by {@link #cleanup()}.
 */
class Arena {

    /** Scoreboard tag on every display / part this package spawns (strays are removed on enable and chunk load). */
    static final String TAG = "eventyr_boss2";

    private record Job(int[] i, int period, int[] hold, IntPredicate step, Runnable end) {}

    private final List<Job> jobs = new ArrayList<>();
    private final List<Job> added = new ArrayList<>();
    final Set<Entity> temps = new HashSet<>();
    private final Map<Block, BlockData> blocks = new LinkedHashMap<>();
    private boolean ticking, closing;

    // ------------------------------------------------------------------ jobs

    /** Runs {@code step(i)} every {@code period} ticks after {@code delay} (i = 0, 1, ...) until it returns false. */
    void every(int delay, int period, IntPredicate step, Runnable end) {
        if (closing) return;
        Job j = new Job(new int[]{0}, Math.max(1, period), new int[]{Math.max(0, delay)}, step, end);
        if (ticking) added.add(j);
        else jobs.add(j);
    }

    void later(int delay, Runnable r) {
        every(delay, 1, i -> {
            r.run();
            return false;
        }, null);
    }

    void tickJobs() {
        ticking = true;
        try {
            for (int k = 0; k < jobs.size(); k++) {
                Job j = jobs.get(k);
                if (j.hold()[0] > 0) {
                    j.hold()[0]--;
                    continue;
                }
                boolean go;
                try {
                    go = j.step().test(j.i()[0]++);
                } catch (Throwable t) {
                    Eventyr.get().getLogger().warning("boss2 effect failed: " + t);
                    go = false;
                }
                if (go) {
                    j.hold()[0] = j.period() - 1;
                    continue;
                }
                jobs.remove(k--);
                if (j.end() != null) {
                    try { j.end().run(); } catch (Throwable t) { Eventyr.get().getLogger().warning("boss2 effect end failed: " + t); }
                }
            }
        } finally {
            ticking = false;
        }
        jobs.addAll(added);
        added.clear();
    }

    int jobCount() {
        return jobs.size() + added.size();
    }

    // ------------------------------------------------------------------ temporary entities and blocks

    <T extends Entity> T temp(T e) {
        if (this instanceof Fight f && f.shadowOwner != null) dk.ondskabensherre.eventyr.mythic.ShadowArmy.link(e, f.boss);
        e.setPersistent(false);
        e.addScoreboardTag(TAG);
        temps.add(e);
        return e;
    }

    void kill(Entity e) {
        if (e == null) return;
        temps.remove(e);
        if (e.isValid()) e.remove();
    }

    /** Display entities this owner shows: its own displays plus 3 per rigged part (tentacle rigs have 3 bones). */
    int displayCount() {
        temps.removeIf(e -> !e.isValid());
        int n = 0;
        for (Entity e : temps) {
            if (e instanceof Display) n++;
            else if (e instanceof org.bukkit.entity.Squid) n += 3;
        }
        return n;
    }

    /**
     * True while fewer than 24 display entities stand within 32 blocks of {@code at}. Boss rigs, minion rigs and props
     * all share that budget, so purely visual extras (a flying TNT model) are skipped once it is full.
     */
    static boolean displayRoom(Location at) {
        int n = 0;
        for (Entity e : at.getWorld().getNearbyEntities(at, 32, 32, 32, e -> e instanceof Display)) if (++n >= 24) return false;
        return true;
    }

    BlockDisplay block(Location at, BlockData data, float sx, float sy, float sz, boolean bright) {
        return temp(at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setBlock(data);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setViewRange(2f);
            if (bright) d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(-sx / 2, 0, -sz / 2), new AxisAngle4f(),
                    new Vector3f(sx, sy, sz), new AxisAngle4f()));
        }));
    }

    ItemDisplay item(Location at, ItemStack stack, float scale, boolean bright) {
        return temp(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setItemStack(stack);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setViewRange(2f);
            d.setBillboard(Display.Billboard.FIXED);
            if (bright) d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale),
                    new AxisAngle4f()));
        }));
    }

    /** Places a temporary block (only into air, water or plants) and remembers what to put back. */
    boolean tempBlock(Block b, BlockData data) {
        if (blocks.containsKey(b)) return true;
        if (!b.isPassable() && !b.isLiquid()) return false;
        blocks.put(b, b.getBlockData());
        b.setBlockData(data, false);
        Boss2Module m = Boss2Module.get();
        if (m != null) m.tempBlocks().add(b, blocks.get(b));
        return true;
    }

    void restoreBlocks() {
        Boss2Module m = Boss2Module.get();
        for (Map.Entry<Block, BlockData> e : blocks.entrySet()) {
            Block b = e.getKey();
            // also in an unloaded chunk (loads it, once per fight end): skipping it left a barrier deck in the sky for good
            b.setBlockData(e.getValue(), false);
            if (m != null) m.tempBlocks().remove(b);
        }
        blocks.clear();
    }

    /** Stops every job (running its end, e.g. unfreezing a player), removes every temporary entity and restores every block. */
    void cleanup() {
        List<Job> pending = new ArrayList<>(jobs);
        pending.addAll(added);
        jobs.clear();
        added.clear();
        closing = true;   // an end that starts a follow-up effect (Kraken ink) must not leave a job behind
        try {
            for (Job j : pending) {
                if (j.end() == null) continue;
                try { j.end().run(); } catch (Throwable t) { Eventyr.get().getLogger().warning("boss2 effect end failed: " + t); }
            }
        } finally {
            closing = false;
        }
        for (Entity e : new ArrayList<>(temps)) if (e.isValid()) e.remove();
        temps.clear();
        restoreBlocks();
    }

    // ------------------------------------------------------------------ targets

    /**
     * Who an attack of {@code caster} may hit around {@code c}: for players the shared rules ({@link Targets});
     * for a boss only fighting players and their pets/summons (never its own minions, parts or other mobs).
     */
    static List<LivingEntity> victims(LivingEntity caster, Location c, double r) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : Targets.near(caster, c, r)) if (hittable(caster, e)) out.add(e);
        return out;
    }

    static boolean hittable(LivingEntity caster, Entity e) {
        if (!(e instanceof LivingEntity le) || !Targets.canHit(caster, le)) return false;
        if (caster instanceof Player || dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(caster)) return !isPart(e);
        if (e instanceof Player p) return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
        PersistentDataContainer pdc = e.getPersistentDataContainer();
        if (pdc.has(BossModule.MINION) || pdc.has(BossModule.BOSS) || isPart(e)) return false;
        return (e instanceof Tameable t && t.isTamed()) || pdc.has(MobModule.OWNER);
    }

    static boolean isPart(Entity e) {
        return e.getScoreboardTags().contains(TAG);
    }

    /** Victims within {@code width} of the segment a-b. */
    static List<LivingEntity> along(LivingEntity caster, Location a, Location b, double width) {
        List<LivingEntity> out = new ArrayList<>();
        Vector ab = b.toVector().subtract(a.toVector());
        double len = ab.length();
        if (len < 1e-3) return victims(caster, a, width);
        Location mid = a.clone().add(ab.clone().multiply(0.5));
        for (LivingEntity e : victims(caster, mid, len / 2 + width + 1)) {
            Vector p = e.getLocation().add(0, e.getHeight() / 2, 0).toVector().subtract(a.toVector());
            double t = Math.max(0, Math.min(len, p.dot(ab) / len));
            Vector closest = ab.clone().multiply(t / len);
            if (p.distance(closest) <= width + e.getWidth() / 2) out.add(e);
        }
        return out;
    }

    static Particle.DustOptions dust(Color c, float size) {
        return new Particle.DustOptions(c, size);
    }

    /** Applies {@code fn} to every hit target once (by UUID) across calls sharing {@code seen}. */
    static void once(Set<UUID> seen, List<LivingEntity> hits, Consumer<LivingEntity> fn) {
        for (LivingEntity e : hits) if (seen.add(e.getUniqueId())) fn.accept(e);
    }
}
