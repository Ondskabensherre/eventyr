package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Starlace Shuriken (throwing, none), sneak + right-click: "Star Lattice". The star flies out and sticks in the
 * first foe; from it, sparks leap to the nearest foes one by one and stitch them together with lines of starlight.
 * The lattice glows brighter and brighter, then pulls tight: every linked foe is yanked to its middle and the stars
 * burst together.
 */
final class StarLattice {
    private StarLattice() {}

    private static final Color SILVER = Color.fromRGB(0xE8F0FF);
    private static final Color BLUE = Color.fromRGB(0x8FB8FF);

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 26);
        double damage = ctx.num("damage", 10);
        int links = (int) Math.max(1, Math.min(6, ctx.num("links", 6)));
        double linkRange = ctx.num("link_range", 12);
        double collapse = ctx.num("collapse_damage", 14);
        int delay = (int) Math.max(10, ctx.num("delay", 30));
        double pullPower = ctx.num("pull", 1.2);
        String id = ctx.def() != null ? ctx.def().id : "starlace_shuriken";

        Location pos = c.getEyeLocation().add(0, -0.2, 0);
        Vector dir = LFx.dir(ctx);
        ItemDisplay star = LFx.itemDisplay(pos, LFx.itemModel(id), 0.9f);
        LFx.glow(star, SILVER);
        List<ItemDisplay> displays = new ArrayList<>(List.of(star));
        List<LivingEntity> marked = new ArrayList<>();
        LFx.sound(pos, Sound.ITEM_TRIDENT_THROW, 1.2f, 1.6f);
        LFx.sound(pos, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.8f);

        double speed = 1.8;
        int[] phase = {0};          // 0 flying, 1 linking, 2 shining, 3 collapse, 4 done
        int[] phaseStart = {0};
        double[] flown = {0};
        LFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded()) return false;
            float spin = t * 0.9f;
            if (phase[0] == 0) {
                RayTraceResult br = pos.getWorld().rayTraceBlocks(pos, dir, speed, FluidCollisionMode.NEVER, true);
                double len = br != null ? br.getHitPosition().distance(pos.toVector()) : speed;
                RayTraceResult er = len > 0.01 ? pos.getWorld().rayTraceEntities(pos, dir, len, 0.6, e -> e instanceof LivingEntity && LFx.foe(c, e)) : null;
                Location next = pos.clone().add(dir.clone().multiply(len));
                LFx.line(pos, next, 0.5, l -> LFx.dust(l, SILVER, 0.9f, 1, 0));
                pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
                star.teleport(pos);
                LFx.morph(star, new Vector3f(), new Quaternionf().rotateX((float) (Math.PI / 2)).rotateZ(spin), new Vector3f(0.9f, 0.9f, 0.9f), 1);
                flown[0] += len;
                if (er != null && er.getHitEntity() instanceof LivingEntity first && c.isValid()) {
                    LFx.hurt(c, first, damage);
                    struck(first);
                    marked.add(first);
                    phase[0] = 1;
                    phaseStart[0] = t;
                    return true;
                }
                if (br != null || flown[0] >= range) {
                    LFx.p(pos, Particle.END_ROD, 8, 0.2, 0.05);
                    LFx.sound(pos, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.0f, 1.6f);
                    return false;
                }
                return true;
            }
            // the star rides its first victim
            LivingEntity host = marked.get(0);
            if (host.isValid() && !host.isDead()) {
                star.teleport(LFx.center(host).add(0, host.getHeight() / 2 + 0.4, 0));
                LFx.morph(star, new Vector3f(), new Quaternionf().rotateY(spin * 0.5f), new Vector3f(0.9f, 0.9f, 0.9f), 1);
            }
            int s = t - phaseStart[0];
            if (phase[0] == 1) {
                // one spark every 4 ticks to the nearest unlinked foe of the last link
                if (s % 4 == 0) {
                    LivingEntity from = marked.get(marked.size() - 1);
                    LivingEntity next = null;
                    if (marked.size() <= links && c.isValid() && from.isValid()) {
                        for (LivingEntity e : LFx.near(c, LFx.center(from), linkRange)) {
                            if (!marked.contains(e) && from.hasLineOfSight(e)) { next = e; break; }
                        }
                    }
                    if (next == null) {
                        phase[0] = 2;
                        phaseStart[0] = t;
                        LFx.sound(LFx.center(host), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.8f);
                    } else {
                        LFx.trail(LFx.center(from), LFx.center(next), SILVER, 4);
                        LFx.hurt(c, next, damage * 0.6);
                        struck(next);
                        marked.add(next);
                        ItemDisplay mini = LFx.itemDisplay(LFx.center(next), LFx.itemModel(id), 0.45f);
                        LFx.glow(mini, BLUE);
                        displays.add(mini);
                        LFx.sound(LFx.center(next), Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.0f, 1.2f + marked.size() * 0.12f);
                    }
                }
                drawLattice(marked, displays, 0.3, spin);
                return true;
            }
            if (phase[0] == 2) {
                double glow = s / (double) delay;
                drawLattice(marked, displays, 0.3 + glow, spin);
                if (s % 5 == 0) LFx.sound(LFx.center(host), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.0f, (float) (1.0 + glow));
                if (s >= delay) { phase[0] = 3; phaseStart[0] = t; }
                return true;
            }
            if (phase[0] == 3) {
                Location mid = centroid(marked);
                if (s == 0) LFx.sound(mid, Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR, 1.2f, 1.6f);
                for (LivingEntity e : marked) {
                    if (!e.isValid() || e.isDead() || LFx.isBoss(e)) continue;
                    Vector to = mid.toVector().subtract(e.getLocation().toVector());
                    if (to.lengthSquared() > 1.2) e.setVelocity(to.normalize().multiply(Math.min(pullPower, 0.25 + to.length() * 0.2)).setY(0.15));
                }
                drawLattice(marked, displays, 1.4, spin);
                if (s >= 6) {
                    burst(c, mid, marked, collapse);
                    return false;
                }
                return true;
            }
            return false;
        }), () -> LFx.killAll(displays));
        return true;
    }

    private static void struck(LivingEntity e) {
        Location l = LFx.center(e);
        LFx.p(l, Particle.END_ROD, 8, 0.2, 0.08);
        LFx.p(l, Particle.CRIT, 6, 0.3, 0.2);
    }

    /** Lines of starlight between consecutive links (and back to the first), little stars on each foe. */
    private static void drawLattice(List<LivingEntity> marked, List<ItemDisplay> displays, double bright, float spin) {
        int n = marked.size();
        for (int i = 0; i < n; i++) {
            LivingEntity a = marked.get(i);
            if (!a.isValid()) continue;
            Location la = LFx.center(a);
            if (i > 0 && i < displays.size()) {
                ItemDisplay d = displays.get(i);
                d.teleport(la.clone().add(0, a.getHeight() / 2 + 0.3, 0));
                LFx.morph(d, new Vector3f(), new Quaternionf().rotateY(-spin), new Vector3f(0.45f, 0.45f, 0.45f), 1);
            }
            LivingEntity b = marked.get((i + 1) % n);
            if (n < 2 || (i == n - 1 && n < 3) || !b.isValid()) continue;
            double step = bright > 1 ? 0.6 : 0.8;
            float size = (float) Math.min(1.6, 0.6 + bright * 0.7);
            LFx.line(la, LFx.center(b), step, l -> LFx.dust(l, LFx.rnd().nextInt(4) == 0 ? BLUE : SILVER, size, 1, 0));
        }
    }

    private static Location centroid(List<LivingEntity> marked) {
        Vector sum = new Vector();
        int n = 0;
        Location any = null;
        for (LivingEntity e : marked) {
            if (!e.isValid()) continue;
            sum.add(e.getLocation().toVector());
            any = e.getLocation();
            n++;
        }
        if (any == null) return marked.get(0).getLocation();
        return sum.multiply(1.0 / n).toLocation(any.getWorld()).add(0, 0.8, 0);
    }

    private static void burst(LivingEntity c, Location mid, List<LivingEntity> marked, double damage) {
        LFx.flash(mid, SILVER);
        LFx.p(mid, Particle.FIREWORK, 50, 0.6, 0.25);
        LFx.p(mid, Particle.END_ROD, 30, 0.4, 0.3);
        LFx.sound(mid, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 2.0f, 0.8f);
        LFx.sound(mid, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 2.0f, 0.6f);
        LFx.ringDust(mid, 3.0, SILVER, 1.8f);
        if (!c.isValid()) return;
        for (LivingEntity e : marked) {
            if (!e.isValid() || e.isDead()) continue;
            LFx.hurt(c, e, damage);
            LFx.push(e, LFx.away(mid, e, 0.5, 0.45));
        }
    }
}
