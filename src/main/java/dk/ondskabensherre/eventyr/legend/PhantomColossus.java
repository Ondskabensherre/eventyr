package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Sunderwake (greatsword, fire), right-click: "Colossus Sweep". A burning giant copy of the greatsword rises behind
 * the wielder, then sweeps a huge arc in front of them. The arc it cut stays on the ground as a line of fire for a
 * few seconds, and the giant blade finishes by plunging into the ground and bursting.
 */
final class PhantomColossus {
    private PhantomColossus() {}

    private static final Color EMBER = Color.fromRGB(0xFF7A1A);
    private static final Color CORE = Color.fromRGB(0xFFE08A);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double damage = ctx.num("damage", 24);
        double reach = ctx.num("reach", 9);
        double arc = Math.toRadians(Math.max(60, Math.min(300, ctx.num("arc", 200))));
        int windup = (int) Math.max(6, ctx.num("windup", 12));
        int sweep = (int) Math.max(4, ctx.num("sweep", 8));
        int burn = (int) (20 * ctx.num("burn_seconds", 5));
        int wake = (int) (20 * ctx.num("wake_seconds", 3));
        double wakeDamage = ctx.num("wake_damage", 4);
        double knock = ctx.num("knockback", 1.4);
        String id = ctx.def() != null ? ctx.def().id : "sunderwake";

        Vector f = LFx.flat(ctx);
        double baseYaw = Math.atan2(f.getZ(), f.getX());
        float scale = (float) (reach * 0.74);
        Location origin = c.getLocation();
        Location behind = origin.clone().subtract(f.clone().multiply(1.6)).add(0, 3.2, 0);
        ItemDisplay blade = LFx.itemDisplay(behind, LFx.itemModel(id), 0.5f);
        LFx.glow(blade, EMBER);
        List<ItemDisplay> displays = new ArrayList<>(List.of(blade));
        Set<UUID> hit = new HashSet<>();
        List<Location> wakeLine = new ArrayList<>();
        double[] lastAng = {baseYaw - arc / 2};

        LFx.sound(origin, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.6f);
        LFx.sound(origin, Sound.ITEM_FIRECHARGE_USE, 1.0f, 0.5f);
        int plungeAt = windup + sweep + 6;
        int end = plungeAt + Math.max(wake, 16);

        LFx.loop(0, 1, t -> {
            if (!c.isValid() || !origin.isChunkLoaded()) return false;
            Location here = c.getLocation();
            if (t < windup) {
                // rise: the giant blade grows behind the wielder, tip up
                float s = 0.5f + (scale - 0.5f) * Math.min(1f, (t + 1) / (float) (windup - 2));
                Location at = here.clone().subtract(f.clone().multiply(1.6)).add(0, 1.0 + s * 0.45, 0);
                blade.teleport(at);
                Quaternionf up = new Quaternionf().rotationY((float) Math.atan2(-f.getZ(), f.getX())).rotateZ((float) (Math.PI / 4));
                LFx.morph(blade, new Vector3f(), up, new Vector3f(s, s, s), 1);
                for (int k = 0; k < 6; k++) {
                    Location p = at.clone().add(LFx.rnd().nextGaussian() * 0.6, (LFx.rnd().nextDouble() - 0.5) * s, LFx.rnd().nextGaussian() * 0.6);
                    LFx.p(p, Particle.FLAME, 1, 0.05, 0.02);
                }
                LFx.p(at, Particle.LAVA, 1, 0.4, 0);
                if (t % 3 == 0) LFx.sound(at, Sound.BLOCK_FIRE_AMBIENT, 1.4f, 0.6f + t * 0.05f);
                if (t == windup - 1) LFx.sound(here, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.8f, 1.6f);
                return true;
            }
            int s = t - windup;
            if (s < sweep) {
                double a0 = lastAng[0];
                double a1 = baseYaw - arc / 2 + arc * (s + 1) / sweep;
                lastAng[0] = a1;
                Vector out = new Vector(Math.cos(a1), 0, Math.sin(a1));
                Location mid = here.clone().add(out.clone().multiply(reach * 0.52)).add(0, 1.1, 0);
                blade.teleport(mid);
                LFx.morph(blade, new Vector3f(), LFx.alongDir(out, true), new Vector3f(scale, scale, scale), 1);
                // fire along the edge and in the swept wedge
                for (double r = 1.5; r <= reach; r += 0.9) {
                    Location p = here.clone().add(out.clone().multiply(r)).add(0, 1.0, 0);
                    LFx.p(p, Particle.FLAME, 1, 0.1, 0.03);
                    if (r > reach - 1.5) LFx.p(p, Particle.SWEEP_ATTACK, 1, 0, 0);
                }
                Location tip = here.clone().add(out.clone().multiply(reach)).add(0, 1, 0);
                LFx.dust(tip, CORE, 2.2f, 2, 0.2);
                if (s % 2 == 0) {
                    LFx.sound(here, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.5f);
                    LFx.sound(tip, Sound.ENTITY_BLAZE_SHOOT, 0.9f, 0.6f);
                }
                for (int k = 0; k < 3; k++) {
                    double aa = a0 + (a1 - a0) * k / 2.0;
                    wakeLine.add(LFx.ground(here.clone().add(Math.cos(aa) * reach * 0.72, 0.5, Math.sin(aa) * reach * 0.72)));
                }
                for (LivingEntity e : LFx.near(c, here.clone().add(0, 1, 0), reach + 0.8)) {
                    if (hit.contains(e.getUniqueId())) continue;
                    Vector to = e.getLocation().toVector().subtract(here.toVector()).setY(0);
                    if (to.lengthSquared() < 0.01) continue;
                    double ang = Math.atan2(to.getZ(), to.getX());
                    if (!between(ang, a0 - 0.15, a1 + 0.15) || Math.abs(e.getLocation().getY() - here.getY()) > 4) continue;
                    hit.add(e.getUniqueId());
                    LFx.hurt(c, e, damage);
                    e.setFireTicks(Math.max(e.getFireTicks(), burn));
                    LFx.push(e, to.normalize().multiply(knock).setY(0.45));
                    LFx.p(LFx.center(e), Particle.LAVA, 4, 0.3, 0);
                    LFx.p(LFx.center(e), Particle.CRIT, 12, 0.3, 0.3);
                }
                return true;
            }
            // the blade lifts and turns tip-down over the wake, then plunges
            Location plunge = LFx.ground(here.clone().add(f.clone().multiply(reach * 0.55)));
            if (t < plungeAt) {
                blade.setTeleportDuration(2);
                blade.teleport(plunge.clone().add(0, scale * 0.9 + 2, 0));
                LFx.morph(blade, new Vector3f(), LFx.alongDir(new Vector(0, -1, 0.001), false), new Vector3f(scale, scale, scale), 4);
                LFx.p(blade.getLocation(), Particle.FLAME, 6, 0.6, 0.02);
            } else if (t == plungeAt) {
                blade.setTeleportDuration(2);
                blade.teleport(plunge.clone().add(0, scale * 0.45, 0));
                LFx.later(2, () -> burst(ctx, plunge, damage * 0.5, burn));
            } else if (t == plungeAt + 10) {
                LFx.morph(blade, new Vector3f(), LFx.alongDir(new Vector(0, -1, 0.001), false), new Vector3f(0.01f, 0.01f, 0.01f), 10);
            }
            // the burning wake
            if (t % 5 == 0 && !wakeLine.isEmpty()) {
                for (int k = 0; k < wakeLine.size(); k += 2) {
                    Location w = wakeLine.get(k);
                    LFx.p(w.clone().add(0, 0.2, 0), Particle.FLAME, 2, 0.25, 0.1, 0.25, 0.01);
                    if (k % 6 == 0) LFx.p(w, Particle.SMOKE, 1, 0.2, 0.02);
                }
                if (t % 10 == 0) {
                    Set<UUID> burned = new HashSet<>();
                    for (Location w : wakeLine) {
                        for (LivingEntity e : LFx.near(c, w.clone().add(0, 0.6, 0), 1.3)) {
                            if (!burned.add(e.getUniqueId())) continue;
                            LFx.hurt(c, e, wakeDamage);
                            e.setFireTicks(Math.max(e.getFireTicks(), 60));
                        }
                    }
                    LFx.sound(wakeLine.get(wakeLine.size() / 2), Sound.BLOCK_FIRE_AMBIENT, 1.0f, 0.8f);
                }
            }
            return t < end;
        }, () -> LFx.killAll(displays));
        return true;
    }

    private static void burst(AbilityContext ctx, Location at, double damage, int burn) {
        LivingEntity c = ctx.caster();
        Location mid = at.clone().add(0, 0.8, 0);
        LFx.p(mid, Particle.EXPLOSION, 2, 0.6, 0);
        LFx.p(mid, Particle.FLAME, 50, 1.2, 0.3, 1.2, 0.12);
        LFx.p(mid, Particle.LAVA, 14, 1.0, 0);
        LFx.block(at, LFx.groundData(at), 30, 1.4);
        LFx.flash(mid, EMBER);
        LFx.ringDust(at.clone().add(0, 0.2, 0), 3.5, EMBER, 2.0f);
        LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.7f);
        LFx.sound(at, Sound.BLOCK_ANVIL_LAND, 1.2f, 0.5f);
        if (c.isValid()) {
            for (LivingEntity e : LFx.near(c, mid, 3.5)) {
                LFx.hurt(c, e, damage);
                e.setFireTicks(Math.max(e.getFireTicks(), burn));
                LFx.push(e, LFx.away(at, e, 0.6, 0.7));
            }
        }
    }

    /** True if angle {@code a} lies in [lo, hi] (all radians, any winding). */
    private static boolean between(double a, double lo, double hi) {
        double span = hi - lo;
        double d = a - lo;
        d = ((d % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
        return d <= span;
    }
}
