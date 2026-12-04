package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Crimson Marionette (whip, blood), right-click: "Puppet Strings". The lash wraps the foe under the crosshair,
 * hoists it into the air on a blood-red string and slams it into the ground left, right and in front of the wielder.
 * Every slam splashes the foes around the impact. The puppet is dropped at the wielder's feet, bleeding, and the
 * wielder drinks a share of the damage. Bosses are too heavy to lift: they take three cracking lashes instead.
 */
final class Marionette {
    private Marionette() {}

    private static final Color BLOOD = Color.fromRGB(0xB0121F);
    private static final Color DARK = Color.fromRGB(0x4A0610);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 14);
        double damage = ctx.num("damage", 10);
        int slams = (int) Math.max(1, Math.min(5, ctx.num("slams", 3)));
        double splash = ctx.num("splash", 6);
        double splashR = ctx.num("splash_radius", 3);
        int bleed = (int) ctx.num("bleed_seconds", 5);
        double height = ctx.num("height", 5);
        double drink = ctx.num("heal_percent", 0.15);
        LivingEntity v = LFx.focus(ctx, range);
        if (v == null) {
            if (ctx.player() != null) LFx.title(ctx.player(), "No foe on the end of the lash", 0xC05060);
            return false;
        }
        LFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 1.8f);
        LFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.2f, 0.6f);
        crackLine(c, v);
        boolean heavy = LFx.isBoss(v) || v.getHeight() > 3.2;
        double[] dealt = {0};
        Vector f = LFx.flat(ctx);
        // slam points: left, right, front (around the wielder)
        Vector[] dirs = {f.clone().rotateAroundY(Math.toRadians(70)), f.clone().rotateAroundY(Math.toRadians(-70)), f.clone()};
        int hoist = 8, per = 9;
        int end = hoist + slams * per + 4;
        Location[] from = {v.getLocation()};
        LFx.loop(1, 1, t -> {
            if (!c.isValid() || !v.isValid() || v.isDead() || !v.getLocation().isChunkLoaded()) return false;
            if (v.getWorld() != c.getWorld() || v.getLocation().distanceSquared(c.getLocation()) > (range + 10) * (range + 10)) return false;
            Location hand = c.getLocation().add(0, 1.4, 0);
            if (t % 2 == 0) LFx.line(hand, LFx.center(v), 0.45, l -> LFx.dust(l, BLOOD, 0.8f, 1, 0));
            if (heavy) {
                if (t % per == 0 && t / per < slams) {
                    crackLine(c, v);
                    hit(c, v, damage * 1.3, splash, splashR, dealt);
                    LFx.p(LFx.center(v), Particle.DAMAGE_INDICATOR, 6, 0.4, 0.1);
                }
                if (t >= slams * per) { finish(c, v, bleed, drink, dealt[0]); return false; }
                return true;
            }
            if (t < hoist) {
                // hoist straight up over the wielder's side
                Location up = from[0].clone().add(0, height * (t + 1) / hoist, 0);
                move(v, up);
                if (t == 0) LFx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.0f, 0.6f);
                LFx.p(LFx.center(v), Particle.DAMAGE_INDICATOR, 1, 0.2, 0.05);
                return true;
            }
            int s = t - hoist;
            int k = s / per;
            int phase = s % per;
            if (k >= slams) {
                finish(c, v, bleed, drink, dealt[0]);
                return false;
            }
            Location here = c.getLocation();
            Location slamAt = LFx.ground(here.clone().add(dirs[k % 3].clone().multiply(3.8)).add(0, 1, 0));
            if (k == slams - 1) slamAt = LFx.ground(here.clone().add(f.clone().multiply(1.8)).add(0, 1, 0));
            if (phase == 0) from[0] = v.getLocation();
            if (phase < 5) {
                // arc over: up then down onto the slam point
                double u = (phase + 1) / 5.0;
                Location p = from[0].clone().multiply(1 - u).add(slamAt.toVector().multiply(u));
                p.add(0, Math.sin(u * Math.PI) * 2.2 + (1 - u) * 0.5, 0);
                move(v, p);
                if (phase == 1) LFx.sound(p, Sound.ENTITY_BREEZE_WIND_BURST, 0.8f, 0.7f);
                LFx.drip(LFx.center(v), org.bukkit.Material.REDSTONE_BLOCK, 1, 0.2);
            } else if (phase == 5) {
                move(v, slamAt);
                v.setFallDistance(0);
                LFx.sound(slamAt, Sound.ENTITY_GENERIC_BIG_FALL, 1.6f, 0.6f);
                LFx.sound(slamAt, Sound.ENTITY_IRON_GOLEM_DAMAGE, 1.2f, 0.6f);
                LFx.block(slamAt, LFx.groundData(slamAt), 24, 0.8);
                LFx.p(slamAt.clone().add(0, 0.3, 0), Particle.EXPLOSION, 1, 0, 0);
                LFx.ringDust(slamAt.clone().add(0, 0.15, 0), splashR, DARK, 1.6f);
                hit(c, v, damage, splash, splashR, dealt);
            } else if (phase == per - 1 && k < slams - 1) {
                v.setVelocity(new Vector(0, 0.75, 0));
            }
            return t < end;
        }, null);
        return true;
    }

    private static void crackLine(LivingEntity c, LivingEntity v) {
        Location hand = c.getLocation().add(0, 1.5, 0);
        Location to = LFx.center(v);
        LFx.arc(hand, to, BLOOD, 1.1f, 0.2);
        LFx.p(to, Particle.CRIT, 10, 0.3, 0.2);
        LFx.sound(to, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.5f);
    }

    /** Moves the puppet, refusing spots inside blocks. */
    private static void move(LivingEntity v, Location to) {
        Location dest = to.clone();
        dest.setYaw(v.getLocation().getYaw());
        dest.setPitch(v.getLocation().getPitch());
        if (!LFx.passable(dest)) return;
        v.teleport(dest);
        v.setVelocity(new Vector(0, 0, 0));
        v.setFallDistance(0);
    }

    private static void hit(LivingEntity c, LivingEntity v, double damage, double splash, double splashR, double[] dealt) {
        double before = v.getHealth();
        LFx.hurt(c, v, damage);
        dealt[0] += Math.max(0, before - (v.isDead() ? 0 : v.getHealth()));
        for (LivingEntity e : LFx.near(c, v.getLocation(), splashR)) {
            if (e.equals(v)) continue;
            LFx.hurt(c, e, splash);
            LFx.push(e, LFx.away(v.getLocation(), e, 0.6, 0.35));
        }
        LFx.p(LFx.center(v), Particle.DAMAGE_INDICATOR, 4, 0.3, 0.1);
    }

    private static void finish(LivingEntity c, LivingEntity v, int bleedSeconds, double drink, double dealt) {
        LFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.8f);
        LFx.heal(c, dealt * drink);
        LFx.p(c.getLocation().add(0, 1, 0), Particle.HEART, 2, 0.4, 0);
        // bleed: one damage pulse per second
        LFx.loop(20, 20, t -> {
            if (!v.isValid() || v.isDead() || !c.isValid()) return false;
            LFx.hurt(c, v, 2);
            LFx.dust(LFx.center(v), BLOOD, 1.4f, 6, 0.3);
            LFx.drip(v.getLocation().add(0, 0.2, 0), org.bukkit.Material.REDSTONE_BLOCK, 3, 0.2);
            return t + 1 < bleedSeconds;
        }, null);
    }
}
