package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.util.Vector;

/** Particle and sound helpers for world-boss telegraphs (all shapes keep to a few dozen particles per draw). */
final class WFx {
    private WFx() {}

    static Color color(String hex, Color fallback) {
        if (hex == null || !hex.matches("#[0-9A-Fa-f]{6}")) return fallback;
        return Color.fromRGB(Integer.parseInt(hex.substring(1), 16));
    }

    static Particle.DustOptions dust(Color c, float size) {
        return new Particle.DustOptions(c, size);
    }

    /** A ring of dust (at most {@code max} points). */
    static void ring(World w, Location c, double r, Particle.DustOptions dust, int max) {
        int n = (int) Math.max(10, Math.min(max, 2 * Math.PI * r / 0.8));
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, dust, true);
        }
    }

    /** A ring of any particle. */
    static void ring(World w, Location c, double r, Particle p, int max, double speed) {
        int n = (int) Math.max(8, Math.min(max, 2 * Math.PI * r / 1.0));
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            w.spawnParticle(p, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, speed, null, true);
        }
    }

    /** A filled-looking lane: two edge lines and a progress fill along {@code dir} (flat, normalized). */
    static void lane(World w, Location start, Vector dir, double len, double width, double progress,
                     Particle.DustOptions edge, Particle.DustOptions fill) {
        Vector side = new Vector(-dir.getZ(), 0, dir.getX()).multiply(width);
        for (double s = 0.5; s <= len; s += 1.2) {
            Location p = start.clone().add(dir.clone().multiply(s));
            w.spawnParticle(Particle.DUST, p.clone().add(side), 1, 0, 0, 0, 0, edge, true);
            w.spawnParticle(Particle.DUST, p.clone().subtract(side), 1, 0, 0, 0, 0, edge, true);
            if (s <= len * progress) w.spawnParticle(Particle.DUST, p, 1, width * 0.3, 0, width * 0.3, 0, fill, true);
        }
    }

    /** A straight particle line between two points (step ~ {@code step} blocks, at most 40 points). */
    static void line(World w, Location a, Location b, Particle p, Object data, double step) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-3) return;
        d.multiply(1 / len);
        int n = (int) Math.min(40, len / step);
        for (int i = 0; i <= n; i++) {
            Location l = a.clone().add(d.clone().multiply(len * i / Math.max(1, n)));
            w.spawnParticle(p, l, 1, 0, 0, 0, 0, data, true);
        }
    }

    static void sound(Location at, Sound s, float volume, float pitch) {
        at.getWorld().playSound(at, s, SoundCategory.HOSTILE, volume, pitch);
    }

    /** Rising tick sound for a telegraph: pitch climbs as {@code progress} goes to 1. */
    static void tick(Location at, double progress) {
        at.getWorld().playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.HOSTILE, 1.6f, (float) (0.7 + 1.2 * progress));
    }
}
