package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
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
 * Ninefold Vigil (spear, holy), right-click: "Nine Pillars". Golden sigils light up one by one in a line ahead of
 * the wielder; then pillars of light fall from the sky onto them in sequence, each pinning whatever stands under it.
 * The ninth pillar is huge. When it lands every standing pillar rings at once and judges the pinned foes again.
 */
final class NinePillars {
    private NinePillars() {}

    private static final Color GOLD = Color.fromRGB(0xFFD86A);
    private static final Color WHITE = Color.fromRGB(0xFFF8E0);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int count = (int) Math.max(3, Math.min(12, ctx.num("count", 9)));
        double spacing = ctx.num("spacing", 2.2);
        double damage = ctx.num("damage", 18);
        double finalDamage = ctx.num("final_damage", 26);
        double radius = ctx.num("radius", 1.8);
        int pin = (int) ctx.num("pin", 50);
        int delay = (int) Math.max(1, ctx.num("delay", 4));
        int windup = (int) Math.max(6, ctx.num("windup", 14));
        double echo = ctx.num("echo", 0.35);

        // the line: grounded points, stopping at walls and cliffs
        Vector f = LFx.flat(ctx);
        Location start = c.getLocation().add(f.clone().multiply(2.4));
        List<Location> pts = new ArrayList<>();
        Location prev = LFx.ground(start);
        for (int i = 0; i < count; i++) {
            Location raw = start.clone().add(f.clone().multiply(i * spacing));
            raw.setY(prev.getY() + 1);
            if (!raw.isChunkLoaded()) break;   // check before reading blocks (getChunk() would load it)
            Location g = LFx.ground(raw);
            if (Math.abs(g.getY() - prev.getY()) > 2.6) break;
            pts.add(g.add(0, 0.05, 0));
            prev = g;
        }
        if (pts.isEmpty()) return false;
        int n = pts.size();

        LFx.sound(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.2f, 1.6f);
        LFx.sound(c.getLocation(), Sound.BLOCK_BELL_RESONATE, 1.0f, 1.4f);
        BlockData glass = Material.YELLOW_STAINED_GLASS.createBlockData();
        BlockData rod = Material.WHITE_STAINED_GLASS.createBlockData();
        List<BlockDisplay> pillars = new ArrayList<>();
        Set<UUID> struck = new HashSet<>();
        List<LivingEntity> pinned = new ArrayList<>();
        int total = windup + (n - 1) * delay + pin + 14;
        boolean[] landed = new boolean[n];

        LFx.loop(0, 1, t -> {
            if (!c.isValid() || !pts.get(0).isChunkLoaded()) return false;
            // windup: the wielder raises the spear, sigils appear one by one
            if (t < windup) {
                Location hand = c.getLocation().add(0, 2.4, 0);
                double a = t * 0.7;
                LFx.dust(hand.clone().add(Math.cos(a) * 0.8, t * 0.05, Math.sin(a) * 0.8), GOLD, 1.3f, 1, 0);
                LFx.p(hand, Particle.END_ROD, 1, 0.3, 0.02);
                if (t % 4 == 0) LFx.sound(hand, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.2f + t * 0.04f);
            }
            int shown = Math.min(n, (int) Math.ceil((t + 1) * n / (double) windup));
            for (int i = 0; i < shown; i++) {
                if (landed[i] || (t + i) % 2 != 0) continue;
                Location s = pts.get(i);
                LFx.ringDust(s, 1.0 + 0.15 * Math.sin(t * 0.5), GOLD, 1.1f);
                LFx.dust(s.clone().add(0, 0.1, 0), WHITE, 1.6f, 1, 0.05);
                if (t == i * windup / n) LFx.sound(s, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.7f, 1.6f);
            }
            // pillars fall
            for (int i = 0; i < n; i++) {
                int land = windup + i * delay;
                boolean last = i == n - 1;
                float w = last ? 2.2f : 0.9f;
                float h = last ? 22f : 14f;
                if (t == land - 3) {
                    Location top = pts.get(i).clone().add(0, h + 2, 0);
                    BlockDisplay d = LFx.pillar(top, last ? rod : glass, new Vector3f(w, h, w));
                    LFx.glow(d, GOLD);
                    d.setTeleportDuration(1);
                    pillars.add(d);
                    Location ground = pts.get(i);
                    int index = i;
                    LFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), d::getLocation, flight -> {
                        if (!d.isValid() || !ground.isChunkLoaded()) { landed[index] = true; return false; }
                        if (flight < 3) {
                            d.teleport(top.clone().add(ground.toVector().subtract(top.toVector()).multiply((flight + 1) / 3.0)));
                            return true;
                        }

                        landed[index] = true;
                        impact(ctx, pts.get(index), last ? radius * 1.9 : radius, last ? finalDamage : damage, pin, last, struck, pinned);
                        if (last) {
                            // every standing pillar rings and judges the pinned again
                            for (BlockDisplay standing : pillars) {
                                Location chime = standing.getLocation().add(0, 3, 0);
                                LFx.sound(chime, Sound.BLOCK_BELL_USE, 1.4f, 0.7f);
                                LFx.p(chime, Particle.END_ROD, 10, 0.3, 0.12);
                            }
                            for (int k = 0; k + 1 < pillars.size(); k++) {
                                Location a = pillars.get(k).getLocation().add(0, 4, 0);
                                Location b = pillars.get(k + 1).getLocation().add(0, 4, 0);
                                LFx.trail(a, b, GOLD, 10);
                            }
                            for (LivingEntity e : pinned) {
                                if (!e.isValid() || e.isDead()) continue;
                                LFx.hurt(c, e, damage * echo);
                                LFx.p(LFx.center(e), Particle.END_ROD, 12, 0.3, 0.08);
                                LFx.flash(LFx.center(e), WHITE);
                            }
                        }
                        return false;
                    }), null);
                }

            }
            // standing pillars shimmer, then dissolve upward
            int fadeAt = windup + (n - 1) * delay + Math.max(10, pin / 2);
            if (t > windup && t < fadeAt && t % 3 == 0) {
                for (BlockDisplay d : pillars) {
                    if (!d.isValid()) continue;
                    Location base = d.getLocation();
                    LFx.p(base.clone().add(0, LFx.rnd().nextDouble() * 6, 0), Particle.END_ROD, 1, 0.25, 0.01);
                    LFx.ringDust(base.clone().add(0, 0.1, 0), 1.2, GOLD, 0.9f);
                }
            }
            if (t == fadeAt && java.util.stream.IntStream.range(0, n).allMatch(i -> landed[i])) {
                for (BlockDisplay d : pillars) {
                    if (!d.isValid()) continue;
                    Vector3f s = d.getTransformation().getScale();
                    LFx.morphBase(d, new Quaternionf(), new Vector3f(0.05f, s.y * 1.3f, 0.05f), 10);
                    LFx.p(d.getLocation().add(0, 2, 0), Particle.END_ROD, 8, 0.2, 1.2, 0.2, 0.15);
                }
                LFx.sound(pts.get(n / 2), Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 1.5f);
            }
            return t < Math.max(total, fadeAt + 12) || java.util.stream.IntStream.range(0, n).anyMatch(i -> !landed[i]);
        }, () -> LFx.killAll(pillars));
        return true;
    }

    private static void impact(AbilityContext ctx, Location at, double radius, double damage, int pin, boolean last,
                               Set<UUID> struck, List<LivingEntity> pinned) {
        LivingEntity c = ctx.caster();
        Location mid = at.clone().add(0, 1, 0);
        LFx.flash(mid, WHITE);
        LFx.p(mid, Particle.END_ROD, last ? 60 : 24, radius * 0.4, 0.5, radius * 0.4, 0.18);
        LFx.ringDust(at.clone().add(0, 0.15, 0), radius, GOLD, 1.8f);
        LFx.block(at, LFx.groundData(at), last ? 40 : 16, radius * 0.5);
        LFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, last ? 2.0f : 1.1f, last ? 0.9f : 1.5f);
        LFx.sound(at, Sound.BLOCK_BELL_RESONATE, last ? 2.0f : 0.9f, last ? 0.6f : 1.3f);
        if (last) {
            LFx.p(mid, Particle.EXPLOSION, 3, 0.8, 0);
            LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 1.3f);
        }
        for (LivingEntity e : LFx.cylinder(c, mid, radius, 3.5)) {
            if (!last && !struck.add(e.getUniqueId())) continue;
            LFx.hurt(c, e, damage);
            LHold.pin(e, pin);
            if (!pinned.contains(e)) pinned.add(e);
            LFx.p(LFx.center(e), Particle.ENCHANTED_HIT, 10, 0.3, 0.1);
        }
    }
}
