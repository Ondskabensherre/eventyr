package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffectType;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Stormbell Maul (hammer, storm), right-click: "Stormbell". Storm clouds gather over the aim point and a giant
 * copper bell crashes down out of them. Lightning strikes its rod and it tolls three times; every toll sends a ring
 * of thunder outward that stuns and arcs lightning into nearby foes. Then the bell cracks apart.
 */
final class StormbellToll {
    private StormbellToll() {}

    private static final Color SPARK = Color.fromRGB(0xD8F0FF);
    private static final Color CLOUD = Color.fromRGB(0x3A4458);
    private static final Color TEAL = Color.fromRGB(0x5FD3C0);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 22);
        double radius = ctx.num("radius", 6);
        double damage = ctx.num("damage", 14);
        double slam = ctx.num("slam_damage", 22);
        int tolls = (int) Math.max(1, Math.min(5, ctx.num("tolls", 3)));
        int interval = (int) Math.max(8, ctx.num("interval", 14));
        int stun = (int) ctx.num("stun", 30);
        double bolt = ctx.num("lightning_damage", 10);
        int arcs = (int) ctx.num("arcs", 3);

        Location at = LFx.ground(LFx.aim(ctx, range));
        if (!at.isChunkLoaded()) return false;
        int windup = 14;
        int fall = 6;
        double dropH = 14;
        List<BlockDisplay> bell = new ArrayList<>();
        int landAt = windup + fall;
        int end = landAt + tolls * interval + 18;
        LFx.sound(c.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.9f, 0.7f);

        LFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> bell.isEmpty() ? null : bell.getFirst().getLocation(), t -> {
            if (!at.isChunkLoaded()) return false;
            if (t < windup) {
                // clouds gather above, warning ring below
                Location sky = at.clone().add(0, dropH + 2, 0);
                for (int k = 0; k < 6; k++) {
                    double a = LFx.rnd().nextDouble() * Math.PI * 2, r = LFx.rnd().nextDouble() * (2 + t * 0.25);
                    LFx.dust(sky.clone().add(Math.cos(a) * r, LFx.rnd().nextGaussian() * 0.4, Math.sin(a) * r), CLOUD, 3.5f, 1, 0.1);
                }
                if (t % 2 == 0) LFx.p(sky, Particle.CLOUD, 4, 2.0, 0.3, 2.0, 0.01);
                if (t % 3 == 0) LFx.ringDust(at.clone().add(0, 0.15, 0), radius, SPARK, 1.2f);
                LFx.ringDust(at.clone().add(0, 0.15, 0), 2.4, TEAL, 1.0f);
                if (t == 4) LFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 0.6f);
                if (t == windup - 1) spawnBell(at.clone().add(0, dropH, 0), bell);
                return true;
            }
            if (t < landAt) {
                double k = (t - windup + 1) / (double) fall;
                double y = dropH * (1 - k * k);
                for (BlockDisplay d : bell) d.teleport(at.clone().add(0, y, 0));
                LFx.p(at.clone().add(0, y + 4, 0), Particle.CLOUD, 3, 0.8, 0.2);
                return true;
            }
            if (t == landAt) land(c, at, slam);
            int s = t - landAt;
            if (s > 0 && s % interval == 0 && s / interval <= tolls) toll(c, at, bell, radius, damage, stun, bolt, arcs, s / interval == tolls);
            // ring travels outward for 8 ticks after each toll
            int since = s % interval;
            if (s > 0 && s / interval >= 1 && s / interval <= tolls && since > 0 && since <= 8 && !(s / interval == tolls && since == 0)) {
                double r = radius * since / 8.0;
                LFx.ring(at.clone().add(0, 0.6, 0), r, Math.max(12, (int) (r * 7)), l -> {
                    LFx.dust(l, SPARK, 1.4f, 1, 0.05);
                    if (LFx.rnd().nextInt(5) == 0) LFx.p(l, Particle.ELECTRIC_SPARK, 1, 0.1, 0.05);
                });
            }
            // swing settles back
            if (s % interval == 5) for (BlockDisplay d : bell) LFx.morphBase(d, new Quaternionf(), d.getTransformation().getScale(), 6);
            if (s == tolls * interval + 10) shatter(at, bell);
            return t < end;
        }), () -> LFx.killAll(bell));
        return true;
    }

    private static void spawnBell(Location top, List<BlockDisplay> bell) {
        bell.add(LFx.pillar(top, Material.COPPER_BLOCK.createBlockData(), new Vector3f(4.6f, 0.7f, 4.6f)));
        BlockDisplay body = LFx.pillar(top, Material.OXIDIZED_CUT_COPPER.createBlockData(), new Vector3f(3.6f, 3.4f, 3.6f));
        bell.add(body);
        BlockDisplay crown = LFx.pillar(top, Material.WEATHERED_COPPER.createBlockData(), new Vector3f(2.4f, 4.4f, 2.4f));
        bell.add(crown);
        bell.add(LFx.pillar(top, Material.LIGHTNING_ROD.createBlockData(), new Vector3f(1.4f, 6.6f, 1.4f)));
        for (BlockDisplay d : bell) d.setTeleportDuration(1);
        LFx.glow(body, TEAL);
    }

    private static void land(LivingEntity c, Location at, double slam) {
        LFx.sound(at, Sound.BLOCK_ANVIL_LAND, 2.0f, 0.5f);
        LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.6f);
        LFx.p(at.clone().add(0, 0.5, 0), Particle.EXPLOSION, 3, 1.2, 0);
        LFx.block(at, LFx.groundData(at), 50, 2.4);
        LFx.p(at, Particle.CLOUD, 30, 2.4, 0.1, 2.4, 0.08);
        if (!c.isValid()) return;
        for (LivingEntity e : LFx.cylinder(c, at.clone().add(0, 1, 0), 2.6, 3.5)) {
            LFx.hurt(c, e, slam);
            LFx.push(e, LFx.away(at, e, 1.1, 0.5));
        }
    }

    private static void toll(LivingEntity c, Location at, List<BlockDisplay> bell, double radius, double damage, int stun,
                             double bolt, int arcs, boolean last) {
        Location top = at.clone().add(0, 6.8, 0);
        at.getWorld().strikeLightningEffect(top);
        LFx.sound(at, Sound.BLOCK_BELL_USE, 3.0f, last ? 0.5f : 0.6f);
        LFx.sound(at, Sound.BLOCK_BELL_RESONATE, 2.5f, 0.7f);
        if (last) LFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.6f, 0.8f);
        LFx.p(at.clone().add(0, 2, 0), Particle.SONIC_BOOM, 1, 0, 0);
        LFx.flash(top, SPARK);
        // the bell swings
        float tilt = (float) Math.toRadians(LFx.rnd().nextBoolean() ? 11 : -11);
        for (BlockDisplay d : bell) LFx.morphBase(d, new Quaternionf().rotateX(tilt).rotateZ(tilt * 0.6f), d.getTransformation().getScale(), 4);
        if (!c.isValid()) return;
        List<LivingEntity> foes = LFx.near(c, at.clone().add(0, 1, 0), radius);
        Set<UUID> arced = new HashSet<>();
        for (LivingEntity e : foes) {
            LFx.hurt(c, e, damage * (last ? 1.4 : 1));
            LHold.pin(e, stun);
            LFx.effect(e, PotionEffectType.NAUSEA, 60, 0);
            LFx.effect(e, PotionEffectType.WEAKNESS, 60, 0);
            LFx.push(e, LFx.away(at, e, 0.5, 0.25));
        }
        for (LivingEntity e : foes) {
            if (arced.size() >= arcs) break;
            arced.add(e.getUniqueId());
            Location to = LFx.center(e);
            LFx.arc(top, to, SPARK, 1.1f, 0.35);
            LFx.p(to, Particle.ELECTRIC_SPARK, 10, 0.3, 0.1);
            LFx.hurt(c, e, bolt);
        }
    }

    private static void shatter(Location at, List<BlockDisplay> bell) {
        LFx.sound(at, Sound.BLOCK_DEEPSLATE_BREAK, 2.0f, 0.5f);
        LFx.sound(at, Sound.BLOCK_BELL_RESONATE, 1.5f, 0.4f);
        for (BlockDisplay d : bell) {
            LFx.block(d.getLocation().add(0, 2, 0), d.getBlock(), 30, 1.6);
            Vector3f s = d.getTransformation().getScale();
            LFx.morphBase(d, new Quaternionf().rotateY(0.6f), new Vector3f(s.x * 0.2f, s.y * 0.2f, s.z * 0.2f), 6);
        }
        LFx.p(at.clone().add(0, 2, 0), Particle.ELECTRIC_SPARK, 40, 1.6, 0.2);
    }
}
