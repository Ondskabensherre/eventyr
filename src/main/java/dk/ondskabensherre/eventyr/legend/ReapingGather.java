package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Hollowmoon Reaper (scythe, shadow), right-click: "Gravetide Harvest". Shadow chains hook every foe in a wide cone
 * and drag them into one heap in front of the wielder; a giant phantom scythe spins once through the heap. Every
 * reaped foe keeps a hollow scar that caves in a second later (or bursts where it died).
 */
final class ReapingGather {
    private ReapingGather() {}

    private static final Color INK = Color.fromRGB(0x2A1440);
    private static final Color VIOLET = Color.fromRGB(0x9A5CFF);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 10);
        double cone = Math.cos(Math.toRadians(ctx.num("cone", 110) / 2));
        double damage = ctx.num("damage", 20);
        double scarDamage = ctx.num("scar_damage", 10);
        int pull = (int) Math.max(4, ctx.num("pull_ticks", 10));
        int maxTargets = (int) ctx.num("max_targets", 8);
        int scarDelay = (int) ctx.num("scar_delay", 20);
        String id = ctx.def() != null ? ctx.def().id : "hollowmoon_reaper";

        Vector f = LFx.flat(ctx);
        Location eye = c.getEyeLocation();
        List<LivingEntity> caught = new ArrayList<>();
        for (LivingEntity e : LFx.near(c, c.getLocation(), range)) {
            Vector to = e.getLocation().toVector().subtract(c.getLocation().toVector()).setY(0);
            if (to.lengthSquared() > 0.25 && to.normalize().dot(f) < cone) continue;
            if (!c.hasLineOfSight(e)) continue;
            caught.add(e);
            if (caught.size() >= maxTargets) break;
        }
        if (caught.isEmpty()) {
            if (ctx.player() != null) LFx.title(ctx.player(), "No foe within reach of the chains", 0x9A8AB0);
            return false;
        }

        Location heap = LFx.ground(c.getLocation().add(f.clone().multiply(2.6))).add(0, 0.6, 0);
        LFx.sound(eye, Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR, 1.2f, 0.6f);
        LFx.sound(eye, Sound.PARTICLE_SOUL_ESCAPE, 1.5f, 0.5f);
        for (LivingEntity e : caught) LFx.effect(e, PotionEffectType.DARKNESS, 40, 0);

        List<ItemDisplay> displays = new ArrayList<>();
        int windup = 6;
        int reapAt = windup + pull;
        int spin = 7;
        LFx.loop(0, 1, t -> {
            if (!c.isValid() || !heap.isChunkLoaded()) return false;
            Location hand = c.getLocation().add(0, 1.6, 0);
            if (t < windup) {
                // the wielder raises the scythe; shadow gathers
                for (int k = 0; k < 4; k++) {
                    double a = t * 0.9 + k * Math.PI / 2;
                    LFx.dust(hand.clone().add(Math.cos(a) * 1.1, t * 0.12, Math.sin(a) * 1.1), INK, 1.6f, 1, 0);
                }
                LFx.p(hand, Particle.SQUID_INK, 2, 0.4, 0.02);
                return true;
            }
            if (t < reapAt) {
                if (t == windup) LFx.sound(hand, Sound.BLOCK_CHAIN_PLACE, 1.6f, 0.5f);
                for (LivingEntity e : caught) {
                    if (!e.isValid() || e.isDead()) continue;
                    Location at = LFx.center(e);
                    LFx.line(hand, at, 0.7, l -> LFx.dust(l, (int) (l.getX() * 3 + l.getZ() * 3) % 2 == 0 ? INK : VIOLET, 0.9f, 1, 0));
                    if (!LFx.isBoss(e)) {
                        Vector want = heap.toVector().subtract(e.getLocation().toVector());
                        double d = want.length();
                        if (d > 0.8) e.setVelocity(want.normalize().multiply(Math.min(1.1, 0.35 + d * 0.18)).setY(Math.min(0.35, want.getY() * 0.2 + 0.12)));
                    }
                }
                if (t % 3 == 0) LFx.sound(hand, Sound.BLOCK_CHAIN_PLACE, 1.0f, 0.7f + (t - windup) * 0.05f);
                return true;
            }
            int s = t - reapAt;
            if (s == 0) {
                ItemDisplay scythe = LFx.itemDisplay(heap.clone().add(0, 0.6, 0), LFx.itemModel(id), 4.6f);
                LFx.glow(scythe, VIOLET);
                displays.add(scythe);
                LFx.sound(heap, Sound.ENTITY_WITHER_SHOOT, 1.2f, 0.7f);
            }
            if (s < spin && !displays.isEmpty()) {
                double a = Math.atan2(f.getZ(), f.getX()) + s * (2 * Math.PI / spin);
                Vector out = new Vector(Math.cos(a), 0, Math.sin(a));
                LFx.morph(displays.get(0), new Vector3f(), LFx.alongDir(out, true), new Vector3f(4.6f, 4.6f, 4.6f), 1);
                for (double r = 0.8; r <= 3.6; r += 0.7) LFx.dust(heap.clone().add(out.clone().multiply(r)), r > 3 ? VIOLET : INK, 1.8f, 1, 0.05);
                LFx.p(heap.clone().add(out.clone().multiply(3.2)), Particle.SWEEP_ATTACK, 1, 0, 0);
                if (s % 2 == 0) LFx.sound(heap, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.55f);
                if (s == spin - 1) reap(ctx, heap, caught, damage, scarDamage, scarDelay);
                return true;
            }
            if (s == spin && !displays.isEmpty()) {
                LFx.morph(displays.get(0), new Vector3f(), new Quaternionf(displays.get(0).getTransformation().getLeftRotation()),
                        new Vector3f(0.01f, 0.01f, 0.01f), 8);
            }
            return s < spin + 9;
        }, () -> LFx.killAll(displays));
        return true;
    }

    private static void reap(AbilityContext ctx, Location heap, List<LivingEntity> caught, double damage, double scarDamage, int delay) {
        LivingEntity c = ctx.caster();
        LFx.p(heap, Particle.SQUID_INK, 40, 1.6, 0.4, 1.6, 0.05);
        LFx.p(heap, Particle.REVERSE_PORTAL, 40, 1.4, 0.6, 1.4, 0.05);
        LFx.flash(heap, VIOLET);
        LFx.sound(heap, Sound.ENTITY_WITHER_BREAK_BLOCK, 0.7f, 1.4f);
        List<LivingEntity> victims = LFx.near(c, heap, 4.2);
        for (LivingEntity e : caught) if (!victims.contains(e) && e.isValid() && e.getLocation().distanceSquared(heap) < 64) victims.add(e);
        for (LivingEntity e : victims) {
            LFx.hurt(c, e, damage);
            LFx.effect(e, PotionEffectType.WITHER, 60, 1);
            scar(c, e, scarDamage, delay);
        }
    }

    /** A hollow scar on the victim that caves in after {@code delay} ticks (or bursts where it died). */
    private static void scar(LivingEntity c, LivingEntity victim, double damage, int delay) {
        Location[] last = {victim.getLocation()};
        LFx.loop(1, 1, t -> {
            boolean alive = victim.isValid() && !victim.isDead();
            if (alive) last[0] = victim.getLocation();
            Location at = last[0].clone().add(0, alive ? victim.getHeight() / 2 : 0.6, 0);
            if (!at.isChunkLoaded()) return false;
            double r = 1.2 * (1 - t / (double) delay) + 0.2;
            if (t % 2 == 0) LFx.ringDust(at, r, t % 4 == 0 ? VIOLET : INK, 1.0f);
            if (t < delay && alive) return true;
            // implode
            LFx.p(at, Particle.REVERSE_PORTAL, 30, 0.2, 0.6);
            LFx.p(at, Particle.SQUID_INK, 12, 0.3, 0.08);
            LFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f);
            LFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.9f, 1.2f);
            if (!c.isValid()) return false;
            if (alive) {
                LFx.hurt(c, victim, damage);
            } else {
                for (LivingEntity e : LFx.near(c, at, 3)) {
                    LFx.hurt(c, e, damage);
                    LFx.push(e, LFx.away(at, e, -0.5, 0.2));
                }
                LFx.flash(at, VIOLET);
            }
            return false;
        }, null);
    }
}
