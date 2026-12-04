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
import java.util.List;

/**
 * Grovewarden's Almanac (tome, nature), sneak + right-click: "Grasping Grove". Roots crack the ground at the aim
 * point, then a giant wooden hand bursts out of it with its fingers spread. It closes into a fist around everything
 * standing there, lifts its catch and squeezes, then slams it into the ground and sinks back into the earth.
 */
final class GraspingGrove {
    private GraspingGrove() {}

    private static final Color LEAF = Color.fromRGB(0x5BD15B);
    private static final Color BARK = Color.fromRGB(0x5A3A1E);
    private static final int FINGERS = 5;

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 22);
        double radius = ctx.num("radius", 3.5);
        double grab = ctx.num("damage", 8);
        int crushTicks = (int) Math.max(20, ctx.num("crush_ticks", 40));
        double crush = ctx.num("crush_damage", 4);
        double slam = ctx.num("slam_damage", 18);
        double height = ctx.num("height", 4);
        Location at = LFx.ground(LFx.aim(ctx, range));
        if (!at.isChunkLoaded()) return false;

        int windup = 14, rise = 10, close = 6;
        int liftEnd = windup + rise + close + crushTicks;
        int slamAt = liftEnd + 4;
        List<BlockDisplay> hand = new ArrayList<>();
        List<LivingEntity> caught = new ArrayList<>();
        double[] y = {-3.5};
        LFx.sound(c.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 1.0f, 0.7f);

        LFx.loop(0, 1, t -> {
            if (!at.isChunkLoaded()) return false;
            if (t < windup) {
                // roots crack the ground in a ring, growing inward
                double r = radius * (1 - t / (double) windup) + 0.6;
                LFx.ring(at.clone().add(0, 0.1, 0), r, 10, l -> LFx.block(l, Material.ROOTED_DIRT.createBlockData(), 1, 0.1));
                LFx.ringDust(at.clone().add(0, 0.15, 0), radius, LEAF, 1.1f);
                if (t % 4 == 0) LFx.sound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.4f, 0.6f);
                if (t == windup - 1) build(at.clone().add(0, y[0], 0), hand);
                return true;
            }
            int s = t - windup;
            Location palm = at.clone().add(0, y[0], 0);
            if (s < rise) {
                // the hand bursts up, fingers spread
                y[0] = -3.5 + 3.8 * (s + 1) / rise;
                pose(hand, at.clone().add(0, y[0], 0), 0.0);
                LFx.block(at.clone().add(0, 0.3, 0), LFx.groundData(at), 12, radius * 0.4);
                if (s == 0) {
                    LFx.sound(at, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.6f, 0.5f);
                    LFx.sound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 2.0f, 0.5f);
                }
                if (s == rise - 1 && c.isValid()) {
                    for (LivingEntity e : LFx.cylinder(c, at.clone().add(0, 1, 0), radius, 3)) {
                        caught.add(e);
                        LFx.hurt(c, e, grab);
                        LHold.pin(e, close + crushTicks + 10);
                        LFx.effect(e, PotionEffectType.POISON, 80, 1);
                    }
                }
                return true;
            }
            if (s < rise + close) {
                double k = (s - rise + 1) / (double) close;
                pose(hand, palm, k);
                if (s == rise) LFx.sound(at, Sound.BLOCK_WOOD_BREAK, 2.0f, 0.5f);
                holdIn(caught, palm.clone().add(0, 1.8, 0));
                return true;
            }
            if (t < liftEnd) {
                // squeeze and lift
                y[0] = Math.min(height, y[0] + 0.15);
                pose(hand, at.clone().add(0, y[0], 0), 1.0 - 0.06 * Math.sin(s * 0.9));
                holdIn(caught, at.clone().add(0, y[0] + 1.8, 0));
                if (s % 10 == 0 && c.isValid()) {
                    LFx.sound(palm, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.0f, 0.7f);
                    for (LivingEntity e : caught) {
                        if (!e.isValid() || e.isDead()) continue;
                        LFx.hurt(c, e, crush);
                        LFx.p(LFx.center(e), Particle.DAMAGE_INDICATOR, 3, 0.3, 0.1);
                    }
                }
                if (s % 3 == 0) LFx.p(palm.clone().add(0, 2, 0), Particle.FALLING_SPORE_BLOSSOM, 2, 1.0, 0.5, 1.0, 0);
                return true;
            }
            if (t < slamAt) {
                y[0] = Math.max(-0.4, y[0] - height / 4.0);
                pose(hand, at.clone().add(0, y[0], 0), 1.0);
                holdIn(caught, at.clone().add(0, Math.max(0.2, y[0] + 1.8), 0));
                return true;
            }
            if (t == slamAt) slam(c, at, radius, slam, caught);
            if (t > slamAt + 6) {
                y[0] -= 0.4;
                pose(hand, at.clone().add(0, y[0], 0), 0.4);
                if (t % 3 == 0) LFx.block(at.clone().add(0, 0.3, 0), LFx.groundData(at), 6, radius * 0.4);
            }
            return t < slamAt + 16;
        }, () -> {
            LFx.killAll(hand);
            for (LivingEntity e : caught) if (e.isValid()) LHold.release(e);
        });
        return true;
    }

    /** Palm, wrist and five fingers (log displays standing on their bases). */
    private static void build(Location palm, List<BlockDisplay> hand) {
        hand.add(LFx.pillar(palm.clone().add(0, -3, 0), Material.DARK_OAK_LOG.createBlockData(), new Vector3f(1.6f, 3.2f, 1.6f)));
        BlockDisplay p = LFx.pillar(palm, Material.OAK_LOG.createBlockData(), new Vector3f(2.8f, 1.0f, 2.8f));
        hand.add(p);
        for (int i = 0; i < FINGERS; i++) {
            BlockDisplay f = LFx.pillar(palm, (i == 0 ? Material.DARK_OAK_LOG : Material.OAK_LOG).createBlockData(), new Vector3f(0.7f, 2.8f, 0.7f));
            hand.add(f);
        }
        hand.add(LFx.pillar(palm, Material.FLOWERING_AZALEA_LEAVES.createBlockData(), new Vector3f(3.2f, 0.6f, 3.2f)));
        for (BlockDisplay d : hand) d.setTeleportDuration(1);
    }

    /** Places the hand with its palm at {@code palm}; {@code closed} 0 = fingers spread, 1 = fist. */
    private static void pose(List<BlockDisplay> hand, Location palm, double closed) {
        if (hand.size() < 3 + FINGERS) return;
        hand.get(0).teleport(palm.clone().add(0, -3, 0));
        hand.get(1).teleport(palm);
        hand.get(hand.size() - 1).teleport(palm.clone().add(0, -0.3, 0));
        for (int i = 0; i < FINGERS; i++) {
            BlockDisplay f = hand.get(2 + i);
            double a = i * Math.PI * 2 / FINGERS;
            double r = 1.15;
            f.teleport(palm.clone().add(Math.cos(a) * r, 0.8, Math.sin(a) * r));
            // spread: lean 35 degrees outward; fist: lean 40 degrees inward over the palm
            float lean = (float) Math.toRadians(35 - 75 * closed);
            Quaternionf q = new Quaternionf().rotateY((float) -a).rotateZ(-lean);
            LFx.morphBase(f, q, new Vector3f(0.7f, i == 0 ? 2.3f : 2.8f, 0.7f), 1);
        }
    }

    private static void holdIn(List<LivingEntity> caught, Location spot) {
        for (LivingEntity e : caught) {
            if (!e.isValid() || e.isDead() || LFx.isBoss(e)) continue;
            Location p = spot.clone();
            p.setYaw(e.getLocation().getYaw());
            p.setPitch(e.getLocation().getPitch());
            if (LFx.passable(p)) e.teleport(p);
            e.setFallDistance(0);
        }
    }

    private static void slam(LivingEntity c, Location at, double radius, double damage, List<LivingEntity> caught) {
        LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.7f);
        LFx.sound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 2.0f, 0.5f);
        LFx.sound(at, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.6f, 0.4f);
        LFx.p(at.clone().add(0, 0.5, 0), Particle.EXPLOSION, 2, 1.0, 0);
        LFx.block(at, LFx.groundData(at), 60, radius * 0.6);
        LFx.block(at.clone().add(0, 1, 0), Material.OAK_LOG.createBlockData(), 20, 1.2);
        LFx.p(at.clone().add(0, 1, 0), Particle.HAPPY_VILLAGER, 20, radius * 0.6, 0.5, radius * 0.6, 0);
        LFx.ringDust(at.clone().add(0, 0.2, 0), radius * 1.5, BARK, 2.0f);
        LFx.ringDust(at.clone().add(0, 0.25, 0), radius, LEAF, 1.6f);
        if (!c.isValid()) return;
        for (LivingEntity e : caught) {
            if (!e.isValid() || e.isDead()) continue;
            LHold.release(e);
            LFx.hurt(c, e, damage);
            LFx.push(e, LFx.away(at, e, 0.3, 0.5));
        }
        for (LivingEntity e : LFx.near(c, at.clone().add(0, 0.8, 0), radius * 1.5)) {
            if (caught.contains(e)) continue;
            LFx.hurt(c, e, damage * 0.6);
            LFx.push(e, LFx.away(at, e, 0.9, 0.5));
        }
    }
}
