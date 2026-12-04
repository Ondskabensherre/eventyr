package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Winterline Arbalest (crossbow, frost), on shoot: "Winterline". The bolt becomes a lance of frost that pierces
 * everything in a long line and leaves a row of ice crystals hanging in the air behind it. The crystals hum and
 * shiver; a moment later they all shatter at once and everything near the line is cut and frozen.
 */
final class Winterline {
    private Winterline() {}

    private static final Color ICE = Color.fromRGB(0xBDEBFF);
    private static final Color DEEP = Color.fromRGB(0x4FA8E8);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 40);
        double damage = ctx.num("damage", 12);
        double shatter = ctx.num("shatter_damage", 16);
        double width = ctx.num("width", 2.2);
        int delay = (int) Math.max(10, ctx.num("delay", 24));
        int freeze = (int) ctx.num("freeze", 60);
        int crystals = (int) Math.max(4, Math.min(16, ctx.num("crystals", 14)));
        Projectile bolt = ctx.projectile();
        Location eye = c.getEyeLocation();
        Vector dir = bolt != null && bolt.getVelocity().lengthSquared() > 0.01 ? bolt.getVelocity().normalize() : LFx.dir(ctx);
        if (bolt != null) {
            bolt.setSilent(true);
            LFx.later(1, () -> { if (bolt.isValid()) bolt.remove(); });   // the lance replaces the bolt
        }
        double len = Math.max(2, LFx.clear(eye, dir, range));
        Location start = eye.clone().add(dir.clone().multiply(0.6));
        Location endPt = eye.clone().add(dir.clone().multiply(len));

        LFx.sound(eye, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.2f, 0.6f);
        LFx.sound(eye, Sound.ITEM_TRIDENT_THROW, 1.2f, 0.6f);
        LFx.sound(eye, Sound.BLOCK_GLASS_BREAK, 0.6f, 1.8f);
        List<BlockDisplay> ice = new ArrayList<>();
        Set<UUID> pierced = new HashSet<>();
        double speed = 6;
        int travel = (int) Math.ceil(len / speed);
        int shatterAt = travel + delay;
        double spacing = len / crystals;
        LFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(),
                age -> age <= travel ? start.clone().add(dir.clone().multiply(Math.min(len, age * speed))) : null, t -> {
            if (!start.isChunkLoaded()) return false;
            if (t <= travel) {
                // the lance flies, piercing and seeding crystals behind it
                double a = Math.min(len, t * speed), b = Math.min(len, (t + 1) * speed);
                Location pa = start.clone().add(dir.clone().multiply(a));
                Location pb = start.clone().add(dir.clone().multiply(b));
                LFx.line(pa, pb, 0.5, l -> LFx.dust(l, ICE, 1.3f, 1, 0.03));
                LFx.p(pb, Particle.SNOWFLAKE, 6, 0.15, 0.04);
                if (c.isValid()) {
                    for (LivingEntity e : LFx.line(c, pa, dir, b - a, 0.9)) {
                        if (!pierced.add(e.getUniqueId())) continue;
                        LFx.hurt(c, e, damage);
                        chill(e, freeze / 2);
                        LFx.p(LFx.center(e), Particle.ITEM_SNOWBALL, 8, 0.3, 0.1);
                    }
                }
                for (int k = 0; k < crystals; k++) {
                    double s = (k + 0.5) * spacing;
                    if (s >= a && s < b) ice.add(crystal(start.clone().add(dir.clone().multiply(s)), 0.55f + LFx.rnd().nextFloat() * 0.25f));
                }
                if (t == travel) {
                    ice.add(crystal(endPt.clone().subtract(dir.clone().multiply(0.4)), 1.2f));
                    LFx.sound(endPt, Sound.BLOCK_GLASS_BREAK, 1.0f, 1.2f);
                    LFx.p(endPt, Particle.SNOWFLAKE, 20, 0.4, 0.1);
                }
                return true;
            }
            int s = t - travel;
            if (s < delay) {
                // the line hums: crystals shiver, frost threads join them
                double tension = s / (double) delay;
                for (BlockDisplay d : ice) {
                    float sc = d.getTransformation().getScale().x;
                    float j = (float) (0.06 + 0.25 * tension);
                    LFx.morphCentered(d, new Quaternionf().rotateY(t * 0.3f).rotateX(0.785f + (LFx.rnd().nextFloat() - 0.5f) * j)
                            .rotateZ(0.615f), new Vector3f(sc, sc, sc), 1);
                }
                if (s % 2 == 0) {
                    for (int k = 0; k + 1 < ice.size(); k += 2) {
                        LFx.line(ice.get(k).getLocation(), ice.get(k + 1).getLocation(), 0.7, l -> LFx.dust(l, DEEP, 0.7f, 1, 0.02));
                    }
                }
                if (s % 4 == 0) LFx.sound(start, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.0f, (float) (1.0 + tension));
                return true;
            }
            if (s == delay) shatter(c, ice, start, dir, len, shatter, width, freeze);
            if (s > delay && s < delay + 20 && s % 3 == 0) {
                for (int k = 0; k < 6; k++) {
                    Location p = start.clone().add(dir.clone().multiply(LFx.rnd().nextDouble() * len));
                    LFx.p(p, Particle.WHITE_ASH, 2, 0.6, 0.01);
                }
            }
            return s < delay + 20;
        }), () -> LFx.killAll(ice));
        return true;
    }

    private static BlockDisplay crystal(Location at, float scale) {
        BlockDisplay d = LFx.blockDisplay(at, (LFx.rnd().nextBoolean() ? Material.BLUE_ICE : Material.PACKED_ICE).createBlockData(),
                new Vector3f(0.05f, 0.05f, 0.05f));
        LFx.morphCentered(d, new Quaternionf().rotateX(0.785f).rotateZ(0.615f), new Vector3f(scale, scale, scale), 3);
        LFx.glow(d, ICE);
        return d;
    }

    private static void chill(LivingEntity e, int ticks) {
        e.setFreezeTicks(Math.max(e.getFreezeTicks(), e.getMaxFreezeTicks() + ticks));
        LFx.effect(e, PotionEffectType.SLOWNESS, ticks, 2);
    }

    private static void shatter(LivingEntity c, List<BlockDisplay> ice, Location start, Vector dir, double len,
                                double damage, double width, int freeze) {
        LFx.sound(start, Sound.BLOCK_GLASS_BREAK, 2.0f, 0.6f);
        LFx.sound(start.clone().add(dir.clone().multiply(len / 2)), Sound.BLOCK_GLASS_BREAK, 2.0f, 0.8f);
        LFx.sound(start.clone().add(dir.clone().multiply(len)), Sound.BLOCK_AMETHYST_BLOCK_BREAK, 2.0f, 0.6f);
        LFx.sound(start, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.6f, 0.5f);
        for (BlockDisplay d : ice) {
            Location l = d.getLocation();
            LFx.block(l, Material.PACKED_ICE.createBlockData(), 8, 0.3);
            for (int k = 0; k < 2; k++) {
                Vector out = new Vector(LFx.rnd().nextGaussian(), LFx.rnd().nextGaussian() * 0.5, LFx.rnd().nextGaussian()).normalize();
                LFx.move(l, Particle.SNOWFLAKE, out, 0.5);
            }
            float sc = d.getTransformation().getScale().x * 1.8f;
            LFx.morphCentered(d, new Quaternionf().rotateX(0.785f).rotateZ(0.615f), new Vector3f(sc, 0.02f, sc), 3);
        }
        LFx.flash(start.clone().add(dir.clone().multiply(len / 2)), ICE);
        if (!c.isValid()) return;
        for (LivingEntity e : LFx.line(c, start, dir, len, width)) {
            LFx.hurt(c, e, damage);
            chill(e, freeze);
            LFx.p(LFx.center(e), Particle.ITEM_SNOWBALL, 12, 0.4, 0.15);
        }
    }
}
