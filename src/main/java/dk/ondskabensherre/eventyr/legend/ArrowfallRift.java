package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Riftweaver Longbow (bow, void), on a fully drawn shot: "Rift of Falling Arrows". The arrow trails void light; where
 * it lands a rift tears open in the sky above and pours a storm of spectral arrows onto the area for a few seconds.
 * The rift then collapses into one giant arrow that spears the centre. Half-drawn shots are normal shots.
 */
final class ArrowfallRift {
    private ArrowfallRift() {}

    private static final Color VOID = Color.fromRGB(0x7A2AD0);
    private static final Color PALE = Color.fromRGB(0xE8C8FF);
    private static final Color BLACK = Color.fromRGB(0x120818);

    /** One spectral arrow falling out of the rift. */
    private static final class Shaft {
        final Location pos;
        final Vector vel;
        Shaft(Location pos, Vector vel) { this.pos = pos; this.vel = vel; }
    }

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        float force = ctx.event() instanceof EntityShootBowEvent ev ? ev.getForce() : 1f;
        if (force < ctx.num("min_force", 0.9)) return false;
        Projectile arrow = ctx.projectile();
        if (arrow == null) return false;
        double radius = ctx.num("radius", 5);
        double height = ctx.num("height", 9);
        int duration = (int) Math.max(20, ctx.num("duration", 60));
        int perTick = (int) Math.max(1, Math.min(4, ctx.num("arrows_per_tick", 2)));
        double arrowDamage = ctx.num("arrow_damage", 4);
        double spearDamage = ctx.num("spear_damage", 24);
        int maxFlight = (int) ctx.num("delay", 30);

        LFx.sound(c.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.5f, 1.8f);
        Location[] landed = {null};
        // follow the arrow until it lands (or after maxFlight ticks)
        LFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> arrow.getLocation(), t -> {
            boolean stuck = arrow instanceof AbstractArrow a && a.isInBlock();
            if (arrow.isValid() && !stuck && t < maxFlight) {
                Location l = arrow.getLocation();
                LFx.dust(l, VOID, 1.2f, 1, 0.02);
                LFx.p(l, Particle.REVERSE_PORTAL, 2, 0.05, 0.02);
                landed[0] = l;
                return true;
            }
            Location at = landed[0] != null ? landed[0] : arrow.getLocation();
            if (arrow.isValid() && arrow instanceof AbstractArrow) arrow.remove();
            open(c, LFx.ground(at), radius, height, duration, perTick, arrowDamage, spearDamage);
            return false;
        }), null);
        return true;
    }

    private static void open(LivingEntity c, Location at, double radius, double height, int duration, int perTick,
                             double arrowDamage, double spearDamage) {
        if (!at.isChunkLoaded()) return;
        Location sky = at.clone().add(0, height, 0);
        double clear = LFx.clear(at.clone().add(0, 0.5, 0), new Vector(0, 1, 0), height);
        if (clear < height - 0.5) sky = at.clone().add(0, Math.max(3, clear - 0.5), 0);
        Location rift = sky;
        Vector axis = new Vector(LFx.rnd().nextGaussian(), 0, LFx.rnd().nextGaussian());
        if (axis.lengthSquared() < 1e-3) axis = new Vector(1, 0, 0);
        axis.normalize();
        float yaw = (float) Math.atan2(-axis.getZ(), axis.getX());
        List<Display> displays = new ArrayList<>();
        BlockDisplay tear = LFx.blockDisplay(rift, Material.BLACK_CONCRETE.createBlockData(), new Vector3f(0.1f, 0.12f, 0.1f));
        BlockDisplay rim = LFx.blockDisplay(rift, Material.PURPLE_STAINED_GLASS.createBlockData(), new Vector3f(0.1f, 0.1f, 0.1f));
        LFx.glow(rim, VOID);
        displays.add(tear);
        displays.add(rim);
        Quaternionf q = new Quaternionf().rotationY(yaw);
        float len = (float) (radius * 2);
        LFx.morphCentered(tear, new Quaternionf(q), new Vector3f(len, 0.12f, 1.1f), 10);
        LFx.morphCentered(rim, new Quaternionf(q), new Vector3f(len + 0.6f, 0.08f, 1.8f), 10);
        LFx.sound(rift, Sound.BLOCK_END_PORTAL_SPAWN, 0.6f, 1.6f);
        LFx.sound(at, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.6f, 1.6f);

        List<Shaft> shafts = new ArrayList<>();
        boolean[] spearDone = {false};
        int openTicks = 10;
        int collapseAt = openTicks + duration;
        Vector ax = axis;
        LFx.loop(0, 1, t -> {
            if (!at.isChunkLoaded()) return false;
            // rift edges crackle
            if (t % 2 == 0) {
                for (int k = 0; k < 6; k++) {
                    double u = (LFx.rnd().nextDouble() - 0.5) * radius * 2 * Math.min(1, (t + 1) / (double) openTicks);
                    Location p = rift.clone().add(ax.clone().multiply(u)).add(0, -0.1, 0);
                    LFx.dust(p, k % 2 == 0 ? VOID : PALE, 1.5f, 1, 0.15);
                }
                LFx.p(rift, Particle.REVERSE_PORTAL, 6, radius * 0.6, 0.1, radius * 0.6, 0.02);
            }
            if (t < openTicks) {
                if (t % 3 == 0) LFx.ringDust(at.clone().add(0, 0.1, 0), radius, VOID, 1.1f);
                return true;
            }
            if (t < collapseAt) {
                for (int k = 0; k < perTick && shafts.size() < 28; k++) {
                    double u = (LFx.rnd().nextDouble() - 0.5) * radius * 1.8;
                    Location from = rift.clone().add(ax.clone().multiply(u)).add(0, -0.3, 0);
                    double a = LFx.rnd().nextDouble() * Math.PI * 2, r = Math.sqrt(LFx.rnd().nextDouble()) * radius;
                    Location to = at.clone().add(Math.cos(a) * r, 0.2, Math.sin(a) * r);
                    Vector v = to.toVector().subtract(from.toVector());
                    double ticks = Math.max(3, v.length() / 1.7);
                    shafts.add(new Shaft(from, v.multiply(1 / ticks)));
                }
                if (t % 3 == 0) LFx.sound(rift, Sound.ENTITY_ARROW_SHOOT, 0.9f, 0.5f + LFx.rnd().nextFloat() * 0.4f);
                if (t % 4 == 0) LFx.ringDust(at.clone().add(0, 0.1, 0), radius, VOID, 0.9f);
            }
            stepShafts(c, shafts, arrowDamage, t);
            if (t == collapseAt) {
                LFx.morphCentered(tear, new Quaternionf(q), new Vector3f(0.05f, 0.1f, 0.05f), 6);
                LFx.morphCentered(rim, new Quaternionf(q), new Vector3f(0.05f, 0.08f, 0.05f), 6);
                LFx.sound(rift, Sound.BLOCK_PORTAL_TRIGGER, 0.8f, 0.5f);
                ItemDisplay spear = LFx.itemDisplay(rift.clone().add(0, 2, 0), new ItemStack(Material.ARROW), 5.5f);
                LFx.morph(spear, new Vector3f(), LFx.alongDir(new Vector(0, -1, 0.001), false), new Vector3f(5.5f, 5.5f, 5.5f), 1);
                LFx.glow(spear, PALE);
                spear.setTeleportDuration(1);
                displays.add(spear);
                Location from = spear.getLocation(), to = at.clone().add(0, 2.2, 0);
                LFx.loop(4, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), spear::getLocation, flight -> {
                    if (!spear.isValid() || !to.isChunkLoaded()) { spearDone[0] = true; return false; }
                    if (flight < 3) {
                        spear.teleport(from.clone().add(to.toVector().subtract(from.toVector()).multiply((flight + 1) / 3.0)));
                        return true;
                    }
                    spearDone[0] = true;
                    spear(c, at, radius, spearDamage);
                    LFx.later(11, () -> LFx.morph(spear, new Vector3f(), new Quaternionf(spear.getTransformation().getLeftRotation()), new Vector3f(0.01f), 8));
                    return false;
                }), null);
            }
            if (t > collapseAt + 7 && t < collapseAt + 26 && t % 2 == 0) {
                // the scar pulls inward a little
                LFx.ringDust(at.clone().add(0, 0.2, 0), radius * (1 - (t - collapseAt - 7) / 20.0), VOID, 1.3f);
                for (LivingEntity e : LFx.near(c, at, radius)) {
                    if (!LFx.isBoss(e)) e.setVelocity(e.getVelocity().add(LFx.away(at, e, -0.08, 0)));
                }
            }
            return t < collapseAt + 28 || !shafts.isEmpty() || !spearDone[0];
        }, () -> LFx.killAll(displays));
    }

    private static void stepShafts(LivingEntity c, List<Shaft> shafts, double damage, int t) {
        Set<UUID> hitThisTick = new HashSet<>();
        for (int i = shafts.size() - 1; i >= 0; i--) {
            Shaft s = shafts.get(i);
            if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(s.pos, c.getUniqueId())) { dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.hang(s.pos); continue; }
            Location next = s.pos.clone().add(s.vel);
            Location tail = s.pos.clone().subtract(s.vel.clone().multiply(0.6));
            LFx.line(tail, next, 0.9, l -> LFx.dust(l, PALE, 0.8f, 1, 0));
            LFx.dust(next, VOID, 1.0f, 1, 0);
            boolean done = false;
            if (c.isValid()) {
                for (LivingEntity e : LFx.near(c, next, 1.3)) {
                    if (!hitThisTick.add(e.getUniqueId())) continue;
                    LFx.hurt(c, e, damage);
                    LFx.p(LFx.center(e), Particle.CRIT, 4, 0.2, 0.1);
                    done = true;
                    break;
                }
            }
            if (!done && (!next.getBlock().isPassable() || next.getY() < s.pos.getY() - 30)) done = true;
            if (!done && next.getY() <= LFx.ground(next).getY() + 0.1) done = true;
            if (done) {
                LFx.p(next, Particle.REVERSE_PORTAL, 3, 0.1, 0.05);
                if (t % 3 == 0) LFx.sound(next, Sound.ENTITY_ARROW_HIT, 0.6f, 0.8f);
                shafts.remove(i);
            } else {
                s.pos.setX(next.getX());
                s.pos.setY(next.getY());
                s.pos.setZ(next.getZ());
            }
        }
    }

    private static void spear(LivingEntity c, Location at, double radius, double damage) {
        Location mid = at.clone().add(0, 0.6, 0);
        LFx.flash(mid, VOID);
        LFx.p(mid, Particle.REVERSE_PORTAL, 80, 1.2, 0.4);
        LFx.p(mid, Particle.EXPLOSION, 2, 0.5, 0);
        LFx.block(at, LFx.groundData(at), 40, 1.5);
        LFx.ringDust(at.clone().add(0, 0.2, 0), 3, PALE, 2.0f);
        LFx.ringDust(at.clone().add(0, 0.2, 0), radius, BLACK, 2.0f);
        LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.8f);
        LFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.6f, 0.6f);
        LFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 0.8f, 1.6f);
        if (!c.isValid()) return;
        for (LivingEntity e : LFx.near(c, mid, 3.2)) {
            LFx.hurt(c, e, damage);
            LFx.push(e, LFx.away(at, e, 0.5, 0.6));
        }
    }
}
