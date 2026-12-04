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
import java.util.List;

/**
 * Splitmirror Saber (sword, arcane), right-click: "Mirrorbreak". One wide cut cracks the air in front of the wielder
 * like a pane of glass: cracks race outward, shards hang in the air and every foe in the cone is sealed in glass.
 * The wielder sheathes the blade with a click, and the whole pane shatters at once. Foes next to a shattering
 * prison are cut by the flying shards.
 */
final class ShatteredHour {
    private ShatteredHour() {}

    private static final Color GLASS = Color.fromRGB(0xF4E8FF);
    private static final Color ARCANE = Color.fromRGB(0xC060FF);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 10);
        double cone = Math.cos(Math.toRadians(ctx.num("cone", 100) / 2));
        double damage = ctx.num("damage", 22);
        int hold = (int) Math.max(10, ctx.num("hold", 30));
        int shardCount = (int) Math.max(0, Math.min(10, ctx.num("shards", 10)));
        double splash = ctx.num("splash", 0.4);
        int maxPrisons = 12;

        Vector f = LFx.flat(ctx);
        Location origin = c.getLocation().add(0, 1.1, 0);
        List<LivingEntity> sealed = new ArrayList<>();
        for (LivingEntity e : LFx.near(c, origin, range)) {
            Vector to = e.getLocation().toVector().subtract(c.getLocation().toVector()).setY(0);
            if (to.lengthSquared() > 0.25 && to.normalize().dot(f) < cone) continue;
            if (!c.hasLineOfSight(e)) continue;
            sealed.add(e);
            if (sealed.size() >= maxPrisons) break;
        }

        // the cut
        LFx.sound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.4f, 1.5f);
        LFx.sound(origin, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f, 0.8f);
        LFx.sound(origin, Sound.BLOCK_GLASS_HIT, 1.6f, 0.6f);
        double yaw0 = Math.atan2(f.getZ(), f.getX());
        for (int k = -6; k <= 6; k++) {
            double a = yaw0 + k * 0.13;
            LFx.p(origin.clone().add(Math.cos(a) * 2.2, 0, Math.sin(a) * 2.2), Particle.SWEEP_ATTACK, 1, 0, 0);
        }

        // crack paths: jagged rays from the wielder through the cone, each with a side branch
        List<List<Location>> cracks = new ArrayList<>();
        int rays = 7;
        for (int r = 0; r < rays; r++) {
            double a = yaw0 + (r - (rays - 1) / 2.0) * Math.acos(cone) * 2 / (rays - 1);
            List<Location> path = new ArrayList<>();
            Location p = origin.clone();
            double pitch = (LFx.rnd().nextDouble() - 0.5) * 0.5;
            for (int s = 0; s < 8; s++) {
                a += (LFx.rnd().nextDouble() - 0.5) * 0.35;
                p = p.clone().add(new Vector(Math.cos(a), pitch + (LFx.rnd().nextDouble() - 0.5) * 0.4, Math.sin(a)).multiply(range / 8));
                path.add(p);
            }
            cracks.add(path);
        }

        List<BlockDisplay> glass = new ArrayList<>();
        for (int i = 0; i < shardCount; i++) {
            List<Location> path = cracks.get(i % rays);
            Location at = path.get(2 + LFx.rnd().nextInt(path.size() - 2));
            BlockDisplay d = LFx.blockDisplay(at, (i % 3 == 0 ? Material.MAGENTA_STAINED_GLASS : Material.WHITE_STAINED_GLASS).createBlockData(),
                    new Vector3f(0.05f, 0.05f, 0.01f));
            Quaternionf q = new Quaternionf().rotateY(LFx.rnd().nextFloat() * 6.28f).rotateX((LFx.rnd().nextFloat() - 0.5f) * 1.4f);
            float sz = 0.7f + LFx.rnd().nextFloat() * 0.6f;
            LFx.morphCentered(d, q, new Vector3f(sz, sz * (0.7f + LFx.rnd().nextFloat() * 0.6f), 0.04f), 4);
            glass.add(d);
        }
        List<BlockDisplay> prisons = new ArrayList<>();
        for (LivingEntity e : sealed) {
            LHold.pin(e, hold + 6);
            float w = (float) e.getWidth() + 0.5f, h = (float) e.getHeight() + 0.4f;
            BlockDisplay box = LFx.blockDisplay(LFx.center(e), Material.TINTED_GLASS.createBlockData(), new Vector3f(0.1f, 0.1f, 0.1f));
            LFx.morphCentered(box, new Quaternionf(), new Vector3f(w, h, w), 5);
            LFx.glow(box, ARCANE);
            prisons.add(box);
        }
        List<BlockDisplay> all = new ArrayList<>(glass);
        all.addAll(prisons);

        LFx.loop(0, 1, t -> {
            if (!origin.isChunkLoaded()) return false;
            if (t < 8) {
                // cracks race outward
                for (List<Location> path : cracks) {
                    int upto = Math.min(path.size(), t + 1);
                    Location prev = origin;
                    for (int i = 0; i < upto; i++) {
                        Location cur = path.get(i);
                        if (i >= upto - 2) LFx.line(prev, cur, 0.35, l -> LFx.dust(l, GLASS, 0.7f, 1, 0));
                        prev = cur;
                    }
                }
                if (t % 2 == 0) LFx.sound(origin, Sound.BLOCK_GLASS_HIT, 1.2f, 1.0f + t * 0.1f);
                return true;
            }
            int s = t - 8;
            if (s < hold - 8) {
                // the pane holds: faint cracks shimmer, prisons follow their captives
                if (s % 3 == 0) {
                    for (List<Location> path : cracks) {
                        Location a = path.get(LFx.rnd().nextInt(path.size()));
                        LFx.dust(a, LFx.rnd().nextBoolean() ? GLASS : ARCANE, 1.0f, 1, 0.1);
                    }
                }
                for (int i = 0; i < sealed.size() && i < prisons.size(); i++) {
                    LivingEntity e = sealed.get(i);
                    if (e.isValid() && !e.isDead()) prisons.get(i).teleport(LFx.center(e));
                }
                double tension = s / (double) Math.max(1, hold - 8);
                if (s % Math.max(2, (int) (6 - 4 * tension)) == 0) LFx.sound(origin, Sound.BLOCK_GLASS_HIT, 1.0f, (float) (1.2 + tension));
                return true;
            }
            if (s == hold - 8) {
                // the sheathe click
                LFx.sound(c.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 1.4f, 1.8f);
                LFx.sound(c.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1.2f, 1.6f);
                return true;
            }
            if (s == hold - 4) {
                shatter(c, origin, glass, sealed, prisons, damage, splash);
                return true;
            }
            return s < hold + 4;
        }, () -> LFx.killAll(all));
        return true;
    }

    private static void shatter(LivingEntity c, Location origin, List<BlockDisplay> glass, List<LivingEntity> sealed,
                                List<BlockDisplay> prisons, double damage, double splash) {
        LFx.sound(origin, Sound.BLOCK_GLASS_BREAK, 2.0f, 0.5f);
        LFx.sound(origin, Sound.BLOCK_GLASS_BREAK, 2.0f, 0.8f);
        LFx.sound(origin, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 2.0f, 0.6f);
        LFx.sound(origin, Sound.BLOCK_BEACON_DEACTIVATE, 1.2f, 1.6f);
        for (BlockDisplay d : glass) {
            Location l = d.getLocation();
            LFx.block(l, Material.WHITE_STAINED_GLASS.createBlockData(), 6, 0.3);
            LFx.dust(l, ARCANE, 1.2f, 2, 0.3);
            Vector3f sc = d.getTransformation().getScale();
            LFx.morphCentered(d, new Quaternionf(d.getTransformation().getLeftRotation()), new Vector3f(sc.x * 1.6f, sc.y * 1.6f, 0.005f), 3);
        }
        for (BlockDisplay box : prisons) {
            Location l = box.getLocation();
            LFx.block(l, Material.TINTED_GLASS.createBlockData(), 14, 0.5);
            LFx.flash(l, GLASS);
            LFx.morphCentered(box, new Quaternionf(), new Vector3f(0.05f, 0.05f, 0.05f), 3);
        }
        if (!c.isValid()) return;
        List<LivingEntity> splashed = new ArrayList<>();
        for (LivingEntity e : sealed) {
            if (!e.isValid() || e.isDead()) continue;
            LHold.release(e);
            LFx.hurt(c, e, damage);
            LFx.p(LFx.center(e), Particle.ENCHANTED_HIT, 14, 0.3, 0.3);
            for (LivingEntity o : LFx.near(c, LFx.center(e), 2.2)) {
                if (!sealed.contains(o) && !splashed.contains(o)) splashed.add(o);
            }
        }
        for (LivingEntity o : splashed) LFx.hurt(c, o, damage * splash);
    }
}
