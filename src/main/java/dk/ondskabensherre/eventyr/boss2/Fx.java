package dk.ondskabensherre.eventyr.boss2;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/** Particle, sound and geometry shorthands for the boss2 package (bursts stay within the DEV.md budgets). */
final class Fx {
    private Fx() {}

    static final Color WHITE = Color.WHITE;

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    static void p(Location l, Particle p, int count, double spread, double speed) {
        l.getWorld().spawnParticle(p, l, Math.min(150, count), spread, spread, spread, speed, null, true);
    }

    static void p(Location l, Particle p, int count, double dx, double dy, double dz, double speed) {
        l.getWorld().spawnParticle(p, l, Math.min(150, count), dx, dy, dz, speed, null, true);
    }

    static <T> void p(Location l, Particle p, int count, double spread, double speed, T data) {
        l.getWorld().spawnParticle(p, l, Math.min(150, count), spread, spread, spread, speed, data, true);
    }

    static void dust(Location l, Color c, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, Math.min(150, count), spread, spread, spread, 0,
                new Particle.DustOptions(c, size), true);
    }

    static void sound(Location l, Sound s, float volume, float pitch) {
        l.getWorld().playSound(l, s, SoundCategory.HOSTILE, volume, pitch);
    }

    static void ring(Location c, double r, Color color, float size) {
        int n = (int) Math.max(12, Math.min(64, 2 * Math.PI * r / 0.6));
        Particle.DustOptions d = new Particle.DustOptions(color, size);
        World w = c.getWorld();
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, d, true);
        }
    }

    static void ring(Location c, double r, Particle p, int n) {
        World w = c.getWorld();
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            w.spawnParticle(p, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, null, true);
        }
    }

    static void line(Location a, Location b, Color color, float size, double step) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-3) return;
        d.multiply(1 / len);
        Particle.DustOptions o = new Particle.DustOptions(color, size);
        int n = (int) Math.min(80, len / step);
        for (int i = 0; i <= n; i++) {
            Location p = a.clone().add(d.clone().multiply(i * step));
            p.getWorld().spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, o, true);
        }
    }

    static void line(Location a, Location b, Particle particle, double step) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-3) return;
        d.multiply(1 / len);
        int n = (int) Math.min(80, len / step);
        for (int i = 0; i <= n; i++) a.getWorld().spawnParticle(particle, a.clone().add(d.clone().multiply(i * step)), 1, 0, 0, 0, 0, null, true);
    }

    /**
     * A ground warning that fills up: the outer ring in {@code color}, a growing inner ring, the last six ticks white.
     * Call every 2 ticks with {@code left} ticks to go of {@code total}.
     */
    static void warn(Location c, double r, Color color, int left, int total) {
        boolean hot = left <= 6;
        ring(c, r, hot ? WHITE : color, hot ? 2.0f : 1.5f);
        double prog = 1.0 - (double) left / Math.max(1, total);
        ring(c, Math.max(0.4, r * prog), color, 1.1f);
    }

    /** A lane warning from a toward b with half-width w. */
    static void lane(Location a, Location b, double w, Color color, boolean hot) {
        Vector d = b.toVector().subtract(a.toVector()).setY(0);
        if (d.lengthSquared() < 1e-4) return;
        d.normalize();
        Vector side = new Vector(-d.getZ(), 0, d.getX()).multiply(w);
        line(a.clone().add(side), b.clone().add(side), hot ? WHITE : color, hot ? 1.8f : 1.4f, 0.9);
        line(a.clone().subtract(side), b.clone().subtract(side), hot ? WHITE : color, hot ? 1.8f : 1.4f, 0.9);
    }

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        e.addPotionEffect(new PotionEffect(type, ticks, amp, false, true, true));
    }

    static Location center(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    /** Standing spot at or just below {@code l}: the first solid block's top within 12 blocks down (else l). */
    static Location ground(Location l) {
        World w = l.getWorld();
        int x = l.getBlockX(), z = l.getBlockZ();
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return l.clone();
        for (int y = l.getBlockY() + 2; y > l.getBlockY() - 12 && y > w.getMinHeight(); y--) {
            Block b = w.getBlockAt(x, y - 1, z);
            if ((b.getType().isSolid() || b.isLiquid()) && w.getBlockAt(x, y, z).isPassable() && !w.getBlockAt(x, y, z).isLiquid()) {
                return new Location(w, l.getX(), y + (b.isLiquid() ? -0.1 : 0), l.getZ());
            }
        }
        return l.clone();
    }

    /** Y of the water surface in the column at l (the first non-water block above water), or NaN without water. */
    static double waterTop(Location l, int search) {
        World w = l.getWorld();
        int x = l.getBlockX(), z = l.getBlockZ();
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return Double.NaN;
        for (int y = l.getBlockY() + search; y >= l.getBlockY() - search; y--) {
            if (w.getBlockAt(x, y, z).getType() == Material.WATER && w.getBlockAt(x, y + 1, z).getType() != Material.WATER) return y + 1.0;
        }
        return Double.NaN;
    }

    static Vector flat(Location from, Location to) {
        Vector d = to.toVector().subtract(from.toVector()).setY(0);
        if (d.lengthSquared() < 1e-4) d = from.getDirection().setY(0);
        if (d.lengthSquared() < 1e-4) d = new Vector(0, 0, 1);
        return d.normalize();
    }

    static float yaw(Vector dir) {
        return (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
    }

    /** Point on a parabola from a to b at t in 0..1 with an apex {@code h} above the straight line. */
    static Location arc(Location a, Location b, double t, double h) {
        Location p = a.clone().add(b.toVector().subtract(a.toVector()).multiply(t));
        p.add(0, 4 * h * t * (1 - t), 0);
        return p;
    }
}
