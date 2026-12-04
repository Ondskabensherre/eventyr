package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;

/** Small particle/sound/task helpers for the Colosseum. Tracks its loops and temporary entities so disable can clean up. */
final class CFx {
    private CFx() {}

    private static final Set<BukkitTask> LOOPS = new HashSet<>();
    private static final Set<Entity> TEMP = new HashSet<>();

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    /** Runs {@code step} every {@code period} ticks with a counter until it returns false. */
    static void loop(long delay, long period, IntPredicate step) {
        int[] t = {0};
        BukkitTask[] self = new BukkitTask[1];
        self[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.CFx").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try { go = step.test(t[0]++); } catch (Throwable ex) { go = false; Eventyr.get().getLogger().warning("Colosseum fx loop threw: " + ex); }
            if (!go) { self[0].cancel(); LOOPS.remove(self[0]); }
        }, delay, period);
        LOOPS.add(self[0]);
    }

    static void later(long delay, Runnable r) {
        loop(delay, 1, t -> { r.run(); return false; });
    }

    static <T extends Entity> T temp(T e) {
        TEMP.add(e);
        return e;
    }

    static void kill(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        if (e.isValid()) e.remove();
    }

    static void shutdown() {
        for (BukkitTask t : LOOPS) t.cancel();
        LOOPS.clear();
        for (Entity e : TEMP) if (e.isValid()) e.remove();
        TEMP.clear();
    }

    static void sound(Location l, Sound s, float volume, float pitch) {
        l.getWorld().playSound(l, s, volume, pitch);
    }

    static void p(Location l, Particle p, int count, double spread, double speed) {
        l.getWorld().spawnParticle(p, l, count, spread, spread, spread, speed);
    }

    static void p(Location l, Particle p, int count, double dx, double dy, double dz, double speed) {
        l.getWorld().spawnParticle(p, l, count, dx, dy, dz, speed);
    }

    static <T> void p(Location l, Particle p, int count, double spread, double speed, T data) {
        l.getWorld().spawnParticle(p, l, count, spread, spread, spread, speed, data);
    }

    static <T> void p(Location l, Particle p, int count, double dx, double dy, double dz, double speed, T data) {
        l.getWorld().spawnParticle(p, l, count, dx, dy, dz, speed, data);
    }

    static void dust(Location l, Color c, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, spread, spread, 0, new Particle.DustOptions(c, size));
    }

    /** A flat ring of dust (points spread evenly). */
    static void ring(Location c, double r, int points, Color color, float size) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            dust(c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r), color, size, 1, 0);
        }
    }

    static void ringParticle(Location c, double r, int points, Particle particle) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            c.getWorld().spawnParticle(particle, c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r), 1, 0, 0, 0, 0);
        }
    }

    static Location center(Entity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        PotionEffect cur = e.getPotionEffect(type);
        if (cur != null && cur.getAmplifier() > amp) return;
        e.addPotionEffect(new PotionEffect(type, ticks, amp, false, true, true));
    }

    static double maxHealth(LivingEntity e) {
        var a = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    static void heal(LivingEntity e, double amount) {
        if (amount <= 0 || e.isDead()) return;
        e.setHealth(Math.min(maxHealth(e), e.getHealth() + amount));
    }

    static Color color(String hex, Color fallback) {
        try {
            return Color.fromRGB(Integer.parseInt(hex.replace("#", ""), 16));
        } catch (RuntimeException ex) {
            return fallback;
        }
    }
}
