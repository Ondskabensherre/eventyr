package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Maelstrom Scepter (staff, water), sneak + right-click: "Drowning Spiral". A whirlpool opens at the aim point and
 * rises into a spinning waterspout. It drags foes in, lifts the ones it catches and spins them round its core while
 * they drown. Then the spout collapses and a ring wave crashes outward from where it stood.
 */
final class Maelstrom {
    private Maelstrom() {}

    private static final Color WATER = Color.fromRGB(0x2F8CFF);
    private static final Color FOAM = Color.fromRGB(0xDDF4FF);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 24);
        double radius = ctx.num("radius", 7);
        int duration = (int) Math.max(20, ctx.num("duration", 50));
        double lift = ctx.num("lift", 3.5);
        double tick = ctx.num("tick_damage", 3);
        double crash = ctx.num("crash_damage", 16);
        double crashR = ctx.num("crash_radius", 8);
        double push = ctx.num("push", 1.5);
        Location at = LFx.ground(LFx.aim(ctx, range));
        if (!at.isChunkLoaded()) return false;
        int windup = 10;
        int collapseAt = windup + duration;
        List<BlockDisplay> vanes = new ArrayList<>();
        Map<UUID, Double> spinAngle = new HashMap<>();
        java.util.Set<UUID> crashed = new java.util.HashSet<>();
        LFx.sound(at, Sound.BLOCK_CONDUIT_ACTIVATE, 1.4f, 0.8f);
        LFx.sound(at, Sound.ITEM_BUCKET_EMPTY, 1.2f, 0.6f);

        LFx.loop(0, 1, t -> {
            if (!at.isChunkLoaded()) return false;
            if (t < windup) {
                // whirlpool opens: spiral inward on the ground
                for (int k = 0; k < 3; k++) {
                    double a = t * 0.8 + k * 2.09;
                    double r = radius * (1 - t / (double) windup) + 0.6;
                    Location p = at.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r);
                    LFx.dust(p, WATER, 1.6f, 1, 0.05);
                    LFx.p(p, Particle.SPLASH, 3, 0.2, 0.05);
                }
                if (t % 3 == 0) LFx.ringDust(at.clone().add(0, 0.12, 0), radius, FOAM, 1.0f);
                if (t == windup - 1) {
                    LFx.sound(at, Sound.BLOCK_BUBBLE_COLUMN_WHIRLPOOL_INSIDE, 2.0f, 0.6f);
                    for (int k = 0; k < 4; k++) {
                        BlockDisplay d = LFx.pillar(at, Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), new Vector3f(0.1f, 0.1f, 0.1f));
                        LFx.glow(d, WATER);
                        vanes.add(d);
                    }
                }
                return true;
            }
            int s = t - windup;
            if (s < duration) {
                double grow = Math.min(1, (s + 1) / 8.0);
                // spinning vanes of the spout
                for (int k = 0; k < vanes.size(); k++) {
                    float ang = (float) (s * 0.45 + k * Math.PI / 2);
                    float h = (float) (7.5 * grow);
                    LFx.morphBase(vanes.get(k), new Quaternionf().rotateY(ang).rotateZ(0.12f), new Vector3f(2.6f - k * 0.3f, h, 0.08f), 1);
                }
                // two helices of water and foam
                for (int k = 0; k < 2; k++) {
                    for (int j = 0; j < 4; j++) {
                        double y = ((s * 0.35 + j * 1.9) % 7.5);
                        double a = s * 0.6 + k * Math.PI + y * 0.9;
                        double r = 0.6 + y * 0.22;
                        Location p = at.clone().add(Math.cos(a) * r, y, Math.sin(a) * r);
                        LFx.dust(p, k == 0 ? WATER : FOAM, 1.5f, 1, 0.05);
                    }
                }
                LFx.p(at.clone().add(0, 1, 0), Particle.SPLASH, 8, 1.0, 0.5, 1.0, 0.1);
                LFx.p(at.clone().add(0, 3, 0), Particle.BUBBLE_POP, 4, 0.8, 1.5, 0.8, 0.02);
                if (s % 2 == 0) LFx.ringDust(at.clone().add(0, 0.12, 0), radius * (0.4 + 0.6 * ((s % 10) / 10.0)), WATER, 0.9f);
                if (s % 10 == 0) LFx.sound(at, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_INSIDE, 2.0f, 0.6f);
                if (s % 14 == 0) LFx.sound(at, Sound.WEATHER_RAIN_ABOVE, 1.6f, 0.6f);
                if (!c.isValid()) return true;
                for (LivingEntity e : LFx.near(c, at.clone().add(0, 1.5, 0), radius + 1)) {
                    Vector to = at.toVector().subtract(e.getLocation().toVector()).setY(0);
                    double d = to.length();
                    boolean boss = LFx.isBoss(e);
                    if (!boss && (d < 2.2 || spinAngle.containsKey(e.getUniqueId()))) {
                        // caught: spin around the core, held up in the spout
                        double a = spinAngle.getOrDefault(e.getUniqueId(), Math.atan2(-to.getZ(), -to.getX())) + 0.45;
                        spinAngle.put(e.getUniqueId(), a);
                        double up = lift * Math.min(1, (s + 1) / 10.0);
                        Location p = at.clone().add(Math.cos(a) * 1.3, up, Math.sin(a) * 1.3);
                        p.setYaw(e.getLocation().getYaw());
                        if (LFx.passable(p)) e.teleport(p);
                        e.setVelocity(new Vector(0, 0, 0));
                        e.setFallDistance(0);
                        if (e.getRemainingAir() > 0) e.setRemainingAir(Math.max(0, e.getRemainingAir() - 12));
                    } else if (d > 0.3) {
                        double pull = boss ? 0.06 : 0.22;
                        e.setVelocity(e.getVelocity().multiply(0.6).add(to.normalize().multiply(pull)));
                    }
                    if (s % 10 == 5) {
                        LFx.hurt(c, e, tick);
                        LFx.p(LFx.center(e), Particle.BUBBLE_POP, 6, 0.3, 0.05);
                    }
                }
                return true;
            }
            if (s == duration) {
                for (BlockDisplay d : vanes) LFx.morphBase(d, d.getTransformation().getLeftRotation(), new Vector3f(3.5f, 0.05f, 0.08f), 5);
                LFx.sound(at, Sound.ENTITY_GENERIC_SPLASH, 3.0f, 0.5f);
                LFx.sound(at, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 2.0f, 0.6f);
                LFx.p(at.clone().add(0, 2, 0), Particle.FALLING_WATER, 60, 1.5, 2.0, 1.5, 0);
                // the caught are dropped
                for (UUID id : spinAngle.keySet()) {
                    var e = org.bukkit.Bukkit.getEntity(id);
                    if (e instanceof LivingEntity le && le.isValid()) le.setVelocity(new Vector(0, -0.6, 0));
                }
            }
            int w = s - duration;
            if (w >= 0 && w < 8) {
                double r = 1 + (crashR - 1) * (w + 1) / 8.0;
                LFx.ring(at.clone().add(0, 0.4, 0), r, Math.max(14, (int) (r * 6)), l -> {
                    LFx.p(l, Particle.SPLASH, 2, 0.1, 0.3, 0.1, 0.1);
                    LFx.dust(l.clone().add(0, 0.6, 0), LFx.rnd().nextBoolean() ? WATER : FOAM, 1.8f, 1, 0.1);
                });
                if (c.isValid()) {
                    for (LivingEntity e : LFx.near(c, at.clone().add(0, 1, 0), r + 0.5)) {
                        if (!crashed.add(e.getUniqueId())) continue;
                        LFx.hurt(c, e, crash);
                        LFx.push(e, LFx.away(at, e, push, 0.45));
                        e.setFireTicks(0);
                    }
                }
            }
            return w < 10;
        }, () -> LFx.killAll(vanes));
        return true;
    }
}
