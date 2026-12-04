package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.function.Supplier;

/** Thin air ribbons and knife-edge contacts; no clouds or props on the holder's sight line. */
final class WindFx {
    private WindFx() {}
    private static final int WIND = 0xE8F4FF, INK = 0x24323F;

    /** Preserve the projectile's gather/release clock without applying generic windup Slowness to each combo. */
    static void gather(Cine.Cast cast, Supplier<Location> focus, int ticks, Runnable release) {
        MFx.start(cast.p, age -> {
            if (cast.cancelled) return false;
            if (age >= ticks) { release.run(); return false; }
            Location at = focus.get();
            // Looking straight up must not lift the gather onto the holder's camera.
            at.setY(Math.min(at.getY(), cast.p.getLocation().getY() + 1.1));
            double r = 0.45 * (1 - age / (double) ticks);
            for (int i = 0; i < 3; i++) {
                double a = age * 0.8 + i * Math.PI * 2 / 3;
                MFx.dust(at.clone().add(Math.cos(a) * r, -0.25, Math.sin(a) * r), WIND, 0.45f, 1, 0);
            }
            if (age == 0) MFx.sound(at, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.4f, 1.9f);
            return true;
        });
    }

    static void edge(Player player, long now, boolean active) {
        Location base = player.getLocation();
        Vector forward = Whisperwind.horizontal(base), side = MFx.right(base);
        // Ready = two short sheath glints. Active = four fast orbiting silver blades at hip height.
        for (int i = 0; i < (active ? 4 : 2); i++) {
            double angle = now * (active ? 0.32 : 0.06) + i * Math.PI / (active ? 2 : 1);
            Location a = base.clone().add(Math.cos(angle) * (active ? 1 : 0.6), active ? 0.6 : 0.22, Math.sin(angle) * (active ? 1 : 0.6));
            Vector tangent = side.clone().multiply(0.18).add(forward.clone().multiply(active ? -0.5 : -0.15));
            MFx.line(a, a.clone().add(tangent), 0.12, l -> {
                MFx.dust(l, INK, 0.85f, 1, 0);
                MFx.dust(l.clone().add(0, 0.025, 0), WIND, active ? 0.65f : 0.4f, 1, 0);
            });
        }
    }

    /** Two broken corkscrews flow backwards around the runner, clear of the face and feet. */
    static void tailwind(Player player, long now) {
        Location base = player.getLocation();
        Vector forward = Whisperwind.horizontal(base), side = MFx.right(base);
        for (int strand = 0; strand < 2; strand++) for (int i = 0; i < 9; i++) {
            double t = i / 8.0, a = now * 0.3 - t * 2.8 + strand * Math.PI;
            Location curl = base.clone().add(side.clone().multiply(Math.cos(a) * 0.85))
                    .subtract(forward.clone().multiply(0.2 + t * 1.65)).add(0, 0.55 + Math.sin(a) * 0.4, 0);
            MFx.dust(curl, i < 4 ? WIND : 0x9AB8D0, (float) (0.65 - t * 0.3), 1, 0);
        }
    }

    static void flash(Cine.Cast cast, Location a, Location b) {
        Cine.beam(cast, a.clone().add(0, -0.035, 0), b.clone().add(0, -0.035, 0), 0.16f, Material.BLACK_CONCRETE, INK, 2);
        Cine.beam(cast, a, b, 0.045f, Material.WHITE_CONCRETE, WIND, 2);
        MFx.line(a, b, 0.22, l -> MFx.dust(l, WIND, 0.65f, 1, 0));
        MFx.sound(a, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 2f);
    }

    /** One clean slash, then two cut halves separate at the unchanged ten-tick damage frame. */
    static void mark(Cine.Cast cast, Location center, Vector side, int age) {
        Vector diagonal = side.clone().multiply(0.65).add(new Vector(0, 0.55, 0));
        if (age < 10) {
            if (age % 2 == 0) stroke(center.clone().subtract(diagonal), center.clone().add(diagonal), 0.5f);
            if (age == 8) MFx.sound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.35f, 2f);
            return;
        }
        Cine.beam(cast, center.clone().subtract(diagonal.clone().multiply(1.6)), center.clone().add(diagonal.clone().multiply(1.6)),
                0.055f, Material.WHITE_CONCRETE, WIND, 2);
        Location fixed = center.clone();
        MFx.start(cast.p, frame -> {
            if (cast.cancelled || frame >= 6 || !fixed.isChunkLoaded()) return false;
            for (int sign : new int[]{-1, 1}) {
                Location split = fixed.clone().add(side.clone().multiply(sign * (frame + 1) * 0.13));
                stroke(split, split.clone().add(diagonal.clone().multiply(sign * 0.9)), 0.6f - frame * 0.06f);
            }
            return true;
        });
        MFx.sound(center, Sound.ITEM_TRIDENT_HIT, 0.6f, 1.9f);
    }

    private static void stroke(Location a, Location b, float size) {
        MFx.line(a, b, 0.12, l -> {
            MFx.dust(l.clone().add(0, -0.035, 0), INK, size + 0.3f, 1, 0);
            MFx.dust(l, WIND, size, 1, 0);
        });
    }
}
