package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/** Ragnarok's visual vocabulary. These timelines are cosmetic; combat clocks live in Gjallar. */
final class GjallarFx {
    private GjallarFx() {}
    static final int EMBER = 0xFF6835, CORE = 0xFFE3A1, SOOT = 0x20151B;

    /** Three open pressure fronts perpendicular to the horn, with a warm core inside a soot edge. */
    static void horn(Cine.Cast cast, Location origin, Vector direction, double reach, int life) {
        Location at = origin.clone();
        Vector forward = direction.clone();
        if (forward.lengthSquared() < 0.001) forward.setZ(1);
        forward.normalize();
        Vector side = forward.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 0.001) side.setX(1);
        side.normalize();
        Vector up = side.clone().crossProduct(forward).normalize();
        MFx.sound(at, Sound.ITEM_GOAT_HORN_SOUND_0, 0.9f, 0.65f);
        MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.55f, 1.3f);
        MFx.start(cast.p, age -> {
            if (cast.cancelled || age >= life || !at.isChunkLoaded()) return false;
            for (int front = 0; front < 3; front++) {
                double f = (age - front * 2) / (double) life;
                if (f < 0) continue;
                double radius = 0.3 + f * reach * 0.48;
                Location center = at.clone().add(forward.clone().multiply(0.8 + f * reach));
                for (int i = 0; i < 20; i++) {
                    double a = i * Math.PI / 10;
                    Location edge = center.clone().add(side.clone().multiply(Math.cos(a) * radius))
                            .add(up.clone().multiply(Math.sin(a) * radius * 0.62));
                    MFx.dust(edge, SOOT, 0.95f, 1, 0);
                    MFx.dust(edge.clone().add(forward.clone().multiply(0.04)), front == 0 ? CORE : EMBER, 0.5f, 1, 0);
                }
            }
            return true;
        });
    }

    /** Broken molten runes contract before a release; the ground remains visible between strokes. */
    static void seal(Cine.Cast cast, Location origin, double radius, int life) {
        Location at = origin.clone().add(0, 0.1, 0);
        MFx.start(cast.p, age -> {
            if (cast.cancelled || age >= life || !at.isChunkLoaded()) return false;
            if (age % 2 == 0) for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                double r = radius * (1 - age / (double) life * 0.35);
                Location tip = at.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
                MFx.line(tip, tip.clone().add(Math.cos(a + 0.5) * 0.5, 0.25, Math.sin(a + 0.5) * 0.5),
                        0.18, l -> MFx.dust(l, EMBER, 0.6f, 1, 0));
            }
            return true;
        });
    }

    static void wave(Cine.Cast cast, Location origin, double radius, int life) {
        Location at = origin.clone().add(0, 0.12, 0);
        MFx.start(cast.p, age -> {
            if (cast.cancelled || age >= life || !at.isChunkLoaded()) return false;
            double r = radius * (age + 1) / life;
            MFx.ring(at, r, 32, l -> {
                MFx.dust(l, SOOT, 1.15f, 1, 0);
                MFx.dust(l.clone().add(0, 0.06, 0), EMBER, 0.65f, 1, 0);
            });
            if (age == life / 2) MFx.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 0.7f, 0.65f);
            return true;
        });
    }

    /** Native black wolf anatomy, swept fire mane, paired eye embers and trailing cinders; no glowing outline. */
    static void wolf(Wolf wolf, int age, int phase) {
        Location feet = wolf.getLocation();
        Vector forward = MFx.flat(feet.getDirection()), side = MFx.right(feet);
        if ((age + phase) % 2 == 0) {
            for (int i = 0; i < 4; i++) {
                Location mane = feet.clone().add(forward.clone().multiply(0.35 - i * 0.2)).add(0, 0.9 + Math.sin(age * 0.4 + i) * 0.1, 0);
                MFx.dust(mane, SOOT, 1.15f, 1, 0);
                MFx.fx(i % 2 == 0 ? Particle.SOUL_FIRE_FLAME : Particle.SMALL_FLAME, mane, 1, 0.035, 0.005);
            }
            for (int sign : new int[]{-1, 1}) {
                Location eye = wolf.getEyeLocation().add(forward.clone().multiply(0.22)).add(side.clone().multiply(sign * 0.15));
                MFx.dust(eye, CORE, 0.45f, 1, 0);
                Location paw = feet.clone().add(side.clone().multiply(sign * 0.23)).add(0, 0.08, 0);
                MFx.fx(Particle.SMOKE, paw, 1, 0.03, 0.005);
            }
        }
        if (age % 5 == phase) MFx.dust(feet.clone().subtract(forward.multiply(0.65)).add(0, 0.35, 0), EMBER, 0.7f, 2, 0.08);
    }

    /** Diagonal scorched core with a pointed hot leading edge; sparse tail follows the actual flight tangent. */
    static void meteor(Location at, double scale) {
        Vector back = new Vector(5, 22, 0).normalize();
        MFx.dust(at, SOOT, (float) (scale * 1.5), 2, 0.12);
        MFx.dust(at.clone().subtract(back.clone().multiply(scale * 0.5)), CORE, 0.8f, 1, 0);
        for (int i = 1; i <= 5; i++) {
            Location tail = at.clone().add(back.clone().multiply(i * 0.7));
            MFx.dust(tail, i < 3 ? EMBER : SOOT, (float) (1.1 - i * 0.12), 1, 0.06);
            if (i % 2 == 0) MFx.fx(Particle.SMALL_FLAME, tail, 1, 0.08, 0.01);
        }
    }

    // Connected anatomy: tapered trunk, shoulders, articulated arms, splayed legs, crown horns and a long sword.
    // Local x/y coordinates keep the silhouette legible from the caster's side of the battlefield.
    private static final double[][] BONES = {
            {-1.1, 11, 0, 1.1, 11, 0, 2.2}, {-0.7, 8, 0, 0.7, 8, 0, 1.8}, {0, 8, 0, 0, 12, 0, 2.0},
            {-3.2, 12, 0, 3.2, 12, 0, 1.2}, {0, 13, 0, 0, 15, 0, 1.7},
            {-3, 12, 0, -5, 9, 0.3, 1.1}, {-5, 9, 0.3, -4.6, 6.5, 1, 0.8},
            {3, 12, 0, 4.5, 10, 0.4, 1.1}, {4.5, 10, 0.4, 6.1, 12, 1, 0.8},
            {-0.8, 7.5, 0, -1.8, 4, 0, 1.25}, {-1.8, 4, 0, -2.5, 0.5, 0.4, 0.85},
            {0.8, 7.5, 0, 1.8, 4, 0, 1.25}, {1.8, 4, 0, 2.5, 0.5, 0.4, 0.85},
            {-0.8, 15, 0, -2.1, 16, 0, 0.42}, {0.8, 15, 0, 2.1, 16, 0, 0.42},
            {6.1, 10.5, 1, 6.1, 20, 1, 0.48},
            {-2.1, 16, 0, -1.8, 17.7, 0, 0.22}, {2.1, 16, 0, 1.8, 17.7, 0, 0.22},
            {4.8, 12.4, 1, 7.4, 12.4, 1, 0.3}, {0, 15.2, 0, 0, 16.7, 0, 0.3}
    };

    static Runnable giant(Cine.Cast cast, Location origin, Vector facing) {
        List<Display> bones = new ArrayList<>();
        Vector forward = MFx.flat(facing), right = new Vector(forward.getZ(), 0, -forward.getX());
        Location base = origin.clone().add(forward.clone().multiply(11)).add(0, 5, 0);
        for (int i = 0; i < 16 && cast.room(1); i++) {
            Display bone = Mythic77Fx.prop(cast.p, MFx.flat0(base), "ruin", i == 15 ? "sword" : i == 4 ? "mask" : "armor", 0.01f, 0.01f, 0.01f);
            bone.setViewRange(4);
            bones.add(bone);
        }
        boolean[] active = {true};
        MFx.start(cast.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!active[0] || cast.cancelled || age >= 170 || !base.isChunkLoaded()) return false;
                if (age % 2 != 0) return true;
                double emerge = Math.min(1, (age + 2) / 20.0);
                double breath = Math.sin(age * 0.055) * 0.18;
                // The sword descends in the last warning beat; no extra damage clock is introduced here.
                double swing = Math.max(0, (age - 140) / 20.0);
                for (int i = 0; i < bones.size(); i++) {
                    double[] b = BONES[i];
                    Location a = joint(base, right, forward, b[0], b[1] * emerge + breath, b[2]);
                    Location z = joint(base, right, forward, b[3] - (i == 15 ? swing * 7 : 0),
                            b[4] * emerge + breath - (i == 15 ? swing * 9 : 0), b[5]);
                    MFx.stretch(bones.get(i), a, z, (float) b[6], 2);
                    if (age % 4 == 0) {
                        // A fine seam follows one side, leaving the charred bulk dark and readable.
                        Vector edge = forward.clone().multiply(0.5 * b[6] + 0.04);
                        MFx.line(a.clone().subtract(edge), z.clone().subtract(edge), 0.65,
                                l -> MFx.dust(l, iColor(b), 0.65f, 1, 0));
                    }
                }
                if (age % 4 == 0) for (int sign : new int[]{-1, 1})
                    MFx.dust(joint(base, right, forward, sign * 0.45, 14.2 * emerge + breath, -0.9), CORE, 0.8f, 1, 0);
                if (age == 16) MFx.sound(base, Sound.ENTITY_WITHER_AMBIENT, 1.6f, 0.5f);
                return true;
            }
            @Override public void end() { bones.forEach(MFx::remove); }
        });
        return () -> { active[0] = false; bones.forEach(MFx::remove); };
    }

    private static int iColor(double[] bone) { return bone[4] == 20 ? CORE : EMBER; }
    private static Location joint(Location base, Vector right, Vector forward, double x, double y, double z) {
        return base.clone().add(right.clone().multiply(x)).add(0, y, 0).add(forward.clone().multiply(z));
    }
}
