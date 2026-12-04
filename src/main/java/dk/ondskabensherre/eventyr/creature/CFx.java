package dk.ondskabensherre.eventyr.creature;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;

/**
 * Small effect toolkit for the creature package: timed loops that are all cancelled on disable, temporary display
 * entities that are all removed on disable (and never saved with a chunk), and particle / sound shorthands.
 */
final class CFx {
    private CFx() {}

    private static final List<BukkitTask> TASKS = new ArrayList<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static final List<Runnable> ENDS = new ArrayList<>();

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    /**
     * Runs {@code step} every {@code period} ticks after {@code delay} with a counter starting at 0 until it returns
     * false; {@code end} (may be null) runs once afterwards, also when the module shuts down.
     */
    static void loop(long delay, long period, IntPredicate step, Runnable end) {
        int[] i = {0};
        BukkitTask[] self = new BukkitTask[1];
        Runnable[] fin = new Runnable[1];
        fin[0] = () -> {
            if (end != null) {
                try { end.run(); } catch (Throwable t) { Eventyr.get().getLogger().warning("creature effect end failed: " + t); }
            }
        };
        self[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.creature.CFx").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try {
                go = step.test(i[0]++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().warning("creature effect failed: " + t);
                go = false;
            }
            if (!go) {
                self[0].cancel();
                TASKS.remove(self[0]);
                ENDS.remove(fin[0]);
                fin[0].run();
            }
        }, Math.max(0, delay), Math.max(1, period));
        TASKS.add(self[0]);
        ENDS.add(fin[0]);
    }

    static void later(long delay, Runnable r) {
        loop(delay, 1, i -> { r.run(); return false; }, null);
    }

    /** Cancels every loop (running its end), removes every temporary entity. */
    static void shutdown() {
        for (BukkitTask t : new ArrayList<>(TASKS)) t.cancel();
        TASKS.clear();
        for (Runnable r : new ArrayList<>(ENDS)) r.run();
        ENDS.clear();
        for (Entity e : TEMP) if (e.isValid()) e.remove();
        TEMP.clear();
    }

    static <T extends Entity> T temp(T e) {
        e.setPersistent(false);
        TEMP.add(e);
        return e;
    }

    static void kill(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        if (e.isValid()) e.remove();
    }

    static int tempCount() {
        TEMP.removeIf(e -> !e.isValid());
        return TEMP.size();
    }

    // ------------------------------------------------------------------ displays

    static BlockDisplay block(Location at, BlockData data, float sx, float sy, float sz, boolean bright) {
        return temp(at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(data);
            d.setTeleportDuration(2);
            d.setInterpolationDuration(2);
            d.setViewRange(1.2f);
            if (bright) d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(-sx / 2, 0, -sz / 2), new AxisAngle4f(),
                    new Vector3f(sx, sy, sz), new AxisAngle4f()));
        }));
    }

    static ItemDisplay item(Location at, ItemStack stack, float scale, boolean bright) {
        return temp(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(stack);
            d.setTeleportDuration(2);
            d.setInterpolationDuration(2);
            d.setViewRange(1.2f);
            d.setBillboard(Display.Billboard.FIXED);
            if (bright) d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale),
                    new AxisAngle4f()));
        }));
    }

    /** Smoothly changes a display's transformation over {@code ticks}. */
    static void morph(Display d, Transformation t, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(Math.max(1, ticks));
        d.setTransformation(t);
    }

    // ------------------------------------------------------------------ particles, sounds, helpers

    static void p(Location l, Particle p, int count, double spread, double speed) {
        l.getWorld().spawnParticle(p, l, count, spread, spread, spread, speed);
    }

    static void p(Location l, Particle p, int count, double dx, double dy, double dz, double speed) {
        l.getWorld().spawnParticle(p, l, count, dx, dy, dz, speed);
    }

    static void dust(Location l, Color c, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, spread, spread, 0, new Particle.DustOptions(c, size));
    }

    static void blockDust(Location l, BlockData data, int count, double spread) {
        l.getWorld().spawnParticle(Particle.BLOCK, l, count, spread, spread * 0.5, spread, 0, data);
    }

    static void sound(Location l, Sound s, float volume, float pitch) {
        l.getWorld().playSound(l, s, volume, pitch);
    }

    /** A flat ring of particles (telegraphs). */
    static void ring(Location c, double r, Particle p, int points) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            c.getWorld().spawnParticle(p, c.getX() + Math.cos(a) * r, c.getY() + 0.1, c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0);
        }
    }

    static void dustRing(Location c, double r, Color color, float size, int points) {
        Particle.DustOptions o = new Particle.DustOptions(color, size);
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            c.getWorld().spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY() + 0.15, c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, o);
        }
    }

    /** A line of particles between two points (at most {@code max} particles). */
    static void line(Location a, Location b, Particle p, int max) {
        double len = a.distance(b);
        int n = (int) Math.min(max, Math.max(2, len * 2));
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            a.getWorld().spawnParticle(p, a.getX() + (b.getX() - a.getX()) * t, a.getY() + (b.getY() - a.getY()) * t,
                    a.getZ() + (b.getZ() - a.getZ()) * t, 1, 0, 0, 0, 0);
        }
    }

    static void dustLine(Location a, Location b, Color c, float size, int max) {
        double len = a.distance(b);
        int n = (int) Math.min(max, Math.max(2, len * 2));
        Particle.DustOptions o = new Particle.DustOptions(c, size);
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            a.getWorld().spawnParticle(Particle.DUST, a.getX() + (b.getX() - a.getX()) * t, a.getY() + (b.getY() - a.getY()) * t,
                    a.getZ() + (b.getZ() - a.getZ()) * t, 1, 0, 0, 0, 0, o);
        }
    }

    static Location center(Entity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        e.addPotionEffect(new PotionEffect(type, ticks, amp, false, true, true));
    }

    static void heal(LivingEntity e, double amount) {
        var max = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        if (!e.isDead()) e.setHealth(Math.min(cap, e.getHealth() + amount));
    }

    static double healthFraction(LivingEntity e) {
        var max = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        return cap <= 0 ? 1 : e.getHealth() / cap;
    }

    /** The surface (top solid or liquid block + 1) under a location, searching up to 6 blocks up/down. */
    static Location ground(Location l) {
        Location s = l.clone();
        for (int i = 0; i < 6 && !solid(s.getBlock()); i++) s.add(0, -1, 0);
        for (int i = 0; i < 6 && solid(s.getBlock()); i++) s.add(0, 1, 0);
        s.setY(Math.floor(s.getY()));
        return s;
    }

    static boolean solid(Block b) {
        return b.getType().isSolid() || b.isLiquid();
    }

    static BlockData groundData(Location l) {
        Block b = l.clone().add(0, -1, 0).getBlock();
        return b.getType().isAir() ? Material.DIRT.createBlockData() : b.getBlockData();
    }
}
