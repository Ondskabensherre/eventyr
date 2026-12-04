package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Worldbreaker Bisento's signature, sky_quake: the wielder gathers the quake into a fist and punches the air itself.
 * The air cracks like glass (white shard lines radiating from the impact point), then a quake cone rips 16 blocks
 * forward: enemies are hit hard and hurled, the ground in the cone jumps, and blasts go off along the cone.
 * Budget: 10 crack shards + 8 ground chunks, all removed within 1.5 s.
 */
public final class SixQuake {

    private static final Color QUAKE = Color.fromRGB(0xF2F6FF);
    private static final Color DUST = Color.fromRGB(0xB9A27A);

    private SixQuake() {}

    public static void register(AbilityModule m) {
        m.registerSignature("sky_quake", SixQuake::skyQuake);
    }

    private static boolean skyQuake(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 16), dmg = ctx.num("damage", 18), push = ctx.num("knockback", 2.4);
        Vector d = TwoFx.dir(ctx).normalize();
        Location fist = c.getEyeLocation().add(d.clone().multiply(1.8)).subtract(0, 0.2, 0);
        Vector right = d.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = right.clone().crossProduct(d).normalize();
        Vector rgt = right;
        // windup: the quake gathers in the fist
        TwoFx.sound(fist, Sound.BLOCK_BEACON_POWER_SELECT, 0.9f, 0.6f);
        TwoFx.sound(fist, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.7f, 1.4f);
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            if (t < 8) {
                for (int i = 0; i < 6; i++) {
                    double a = Math.PI * 2 * i / 6 + t * 0.5, r = 1.6 - t * 0.18;
                    TwoFx.dust(fist.clone().add(rgt.clone().multiply(Math.cos(a) * r)).add(up.clone().multiply(Math.sin(a) * r)), QUAKE, 1.3f, 1, 0);
                }
                if (t % 2 == 0) TwoFx.sound(fist, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 0.8f + t * 0.1f);
                return true;
            }
            crack(fist, d, rgt, up);
            quake(c, fist, d, range, dmg, push);
            return false;
        }, null);
        return true;
    }

    /** The air breaks like glass: thin white shards radiating from the punch, fading out. */
    private static void crack(Location at, Vector d, Vector right, Vector up) {
        TwoFx.flash(at, QUAKE);
        TwoFx.sound(at, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.5f);
        TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.6f);
        TwoFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 1f, 0.8f);
        TwoFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 0.7f);
        TwoFx.p(at, Particle.SONIC_BOOM, 1, 0, 0);
        BlockData glass = Material.WHITE_STAINED_GLASS.createBlockData();
        List<BlockDisplay> shards = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            double a = Math.PI * 2 * i / 10 + TwoFx.rnd().nextDouble() * 0.4;
            float len = (float) (1.4 + TwoFx.rnd().nextDouble() * 1.6);
            Vector radial = right.clone().multiply(Math.cos(a)).add(up.clone().multiply(Math.sin(a))).normalize();
            Location mid = at.clone().add(radial.clone().multiply(len / 2));
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0),
                    new Vector3f((float) radial.getX(), (float) radial.getY(), (float) radial.getZ()));
            Vector3f scale = new Vector3f(0.07f, len, 0.03f);
            Vector3f tr = q.transform(new Vector3f(-scale.x / 2, -scale.y / 2, -scale.z / 2));
            BlockDisplay b = TwoFx.blockDisplay(mid, glass, scale);
            b.setTransformation(new Transformation(tr, q, scale, new Quaternionf()));
            b.setBrightness(new Display.Brightness(15, 15));
            b.setGlowing(true);
            b.setGlowColorOverride(QUAKE);
            shards.add(b);
        }
        TwoFx.later(18, () -> {
            for (BlockDisplay b : shards) {
                if (!b.isValid()) continue;
                Transformation tf = b.getTransformation();
                b.setInterpolationDelay(0);
                b.setInterpolationDuration(10);
                b.setTransformation(new Transformation(tf.getTranslation(), tf.getLeftRotation(), new Vector3f(0.01f, tf.getScale().y * 1.3f, 0.01f), new Quaternionf()));
            }
        });
        TwoFx.later(30, () -> shards.forEach(TwoFx::kill));
    }

    /** The quake cone: enemies are hurled, the ground jumps, blasts walk out along the cone. */
    private static void quake(LivingEntity c, Location fist, Vector d, double range, double dmg, double push) {
        Vector flat = d.clone().setY(0);
        if (flat.lengthSquared() < 1e-4) flat = new Vector(0, 0, 1);
        flat.normalize();
        for (LivingEntity v : TwoFx.near(c, fist, range)) {
            Vector to = TwoFx.center(v).toVector().subtract(fist.toVector());
            if (to.length() > 1.5 && to.clone().normalize().dot(d) < 0.55) continue;
            Damage.deal(c, v, TwoFx.isBoss(v) ? dmg * 0.6 : dmg);
            if (!TwoFx.isBoss(v)) v.setVelocity(d.clone().multiply(push).setY(Math.max(0.55, d.getY() * push + 0.4)));
            TwoFx.p(TwoFx.center(v), Particle.CRIT, 12, 0.3, 0.3);
        }
        List<BlockDisplay> chunks = new ArrayList<>();
        for (int k = 1; k <= 4; k++) {
            int kk = k;
            Vector fl = flat;
            TwoFx.later(k * 2L, () -> {
                Location at = fist.clone().add(d.clone().multiply(range * kk / 4.0));
                TwoFx.p(at, Particle.EXPLOSION, 1, 0.2, 0);
                TwoFx.dust(at, QUAKE, 2f, 6, 0.6);
                TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 0.8f + kk * 0.1f);
                for (int s = -1; s <= 1; s += 2) {
                    if (chunks.size() >= 8) break;
                    Location side = TwoFx.ground(c.getLocation().add(fl.clone().multiply(range * kk / 4.0))
                            .add(new Vector(-fl.getZ(), 0, fl.getX()).multiply(s * (0.6 + kk * 0.5))));
                    BlockData data = TwoFx.groundData(side);
                    if (data == null || data.getMaterial().isAir()) continue;
                    BlockDisplay b = TwoFx.blockDisplay(side.clone().add(0, 0.5, 0), data, 0.95f);
                    chunks.add(b);
                    TwoFx.block(side.clone().add(0, 1, 0), data, 10, 0.4);
                    TwoFx.dust(side.clone().add(0, 1, 0), DUST, 1.6f, 4, 0.4);
                    b.setInterpolationDelay(0);
                    b.setInterpolationDuration(5);
                    b.setTransformation(new Transformation(new Vector3f(-0.475f, 0.9f, -0.475f),
                            new Quaternionf().rotateXYZ(0.3f * s, 0.2f, 0.25f * s), new Vector3f(0.95f), new Quaternionf()));
                    TwoFx.later(7, () -> {
                        if (!b.isValid()) return;
                        b.setInterpolationDelay(0);
                        b.setInterpolationDuration(5);
                        b.setTransformation(new Transformation(new Vector3f(-0.475f, -0.2f, -0.475f), new Quaternionf(), new Vector3f(0.95f), new Quaternionf()));
                    });
                    TwoFx.later(14, () -> TwoFx.kill(b));
                }
            });
        }
    }
}
