package dk.ondskabensherre.eventyr.ability.sig;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A simulated projectile: moves a point (and optionally a display) every tick, sweeping for blocks and valid
 * victims, and calls {@link Impact} once when it hits something or runs out of range. No vanilla projectile is
 * involved, so nothing can be deflected, picked up or break blocks.
 */
final class TwoMissile {

    /** {@code hit} is the victim or null; {@code face} is the block face when a block stopped it (else null). */
    interface Impact {
        void at(Location where, LivingEntity hit, BlockFace face);
    }

    private final LivingEntity caster;
    private final Location pos;
    private Vector dir;
    private double speed = 1.5;
    private double range = 30;
    private double radius = 0.5;
    private double gravity;
    private double turn;
    private LivingEntity homing;
    private Set<LivingEntity> ignore = Set.of();
    private Predicate<Entity> filter;
    private Consumer<Location> trail = l -> { };
    private Display visual;
    private boolean orient;
    private boolean throughBlocks;
    private Impact impact = (l, h, f) -> { };

    TwoMissile(LivingEntity caster, Location start, Vector dir) {
        this.caster = caster;
        this.pos = start.clone();
        this.dir = dir.clone().normalize();
    }

    TwoMissile speed(double s) { this.speed = Math.max(0.1, s); return this; }
    TwoMissile range(double r) { this.range = r; return this; }
    TwoMissile radius(double r) { this.radius = r; return this; }
    TwoMissile gravity(double g) { this.gravity = g; return this; }
    TwoMissile trail(Consumer<Location> t) { this.trail = t; return this; }
    TwoMissile ignore(Set<LivingEntity> s) { this.ignore = s; return this; }
    TwoMissile filter(Predicate<Entity> f) { this.filter = f; return this; }
    TwoMissile throughBlocks() { this.throughBlocks = true; return this; }
    TwoMissile impact(Impact i) { this.impact = i; return this; }

    /** Display that follows the missile; {@code orient} turns its +Z (item tip) along the flight direction. */
    TwoMissile visual(Display d, boolean orient) { this.visual = d; this.orient = orient; return this; }

    /** Steers toward {@code target}; {@code turn} 0..1 is how much of the direction changes per tick. */
    TwoMissile homing(LivingEntity target, double turn) { this.homing = target; this.turn = turn; return this; }

    Location position() { return pos.clone(); }

    void launch() {
        double[] travelled = {0};
        World w = pos.getWorld();
        Vector vel = dir.clone().multiply(speed);
        TwoFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster == null ? null : caster.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded() || (caster != null && !caster.isValid() && !(caster instanceof org.bukkit.entity.Player))) return false;
            if (homing != null && homing.isValid() && !homing.isDead() && homing.getWorld().equals(w)) {
                Vector want = TwoFx.center(homing).toVector().subtract(pos.toVector());
                if (want.lengthSquared() > 1e-4) {
                    Vector cur = vel.clone().normalize();
                    cur.multiply(1 - turn).add(want.normalize().multiply(turn));
                    if (cur.lengthSquared() > 1e-6) vel.copy(cur.normalize().multiply(speed));
                }
            }
            if (gravity > 0) vel.setY(vel.getY() - gravity);
            double step = vel.length();
            Vector d = vel.clone().normalize();
            RayTraceResult br = throughBlocks ? null : w.rayTraceBlocks(pos, d, step, FluidCollisionMode.NEVER, true);
            double len = br != null ? br.getHitPosition().distance(pos.toVector()) : step;
            double clear = len;
            len = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.travel(pos, d, len, caster == null ? null : caster.getUniqueId());
            if (len < clear) br = null;
            Predicate<Entity> f = filter != null ? filter : e -> e instanceof LivingEntity && TwoFx.foe(caster, e);
            RayTraceResult er = len > 0.01 ? w.rayTraceEntities(pos, d, len, radius,
                    e -> f.test(e) && !ignore.contains(e)) : null;
            if (er != null && er.getHitEntity() instanceof LivingEntity victim) {
                Location at = er.getHitPosition().toLocation(w);
                TwoFx.line(pos, at, 0.4, trail);
                move(at, d);
                impact.at(at, victim, null);
                return false;
            }
            Location next = pos.clone().add(d.clone().multiply(len));
            TwoFx.line(pos, next, 0.4, trail);
            move(next, d);
            if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(pos, caster == null ? null : caster.getUniqueId())) return true;
            if (br != null) {
                impact.at(pos.clone().subtract(d.clone().multiply(0.15)), null, br.getHitBlockFace() == null ? BlockFace.UP : br.getHitBlockFace());
                return false;
            }
            travelled[0] += len;
            if (travelled[0] >= range) {
                impact.at(pos.clone(), null, null);
                return false;
            }
            return true;
        }), null);
    }

    private void move(Location to, Vector d) {
        pos.setX(to.getX());
        pos.setY(to.getY());
        pos.setZ(to.getZ());
        if (visual != null && visual.isValid()) {
            Location l = pos.clone();
            if (orient) {
                l.setDirection(d);
            } else {
                l.setYaw(0);
                l.setPitch(0);
            }
            visual.teleport(l);
        }
    }
}
