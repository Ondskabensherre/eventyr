package dk.ondskabensherre.eventyr.ability.lib;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.function.Consumer;

/**
 * A simulated projectile: moves a point (and optionally a display entity) every tick, sweeping for blocks and
 * valid victims, and calls {@link Impact} once when it hits something or runs out of range. No vanilla projectile
 * is involved, so nothing can be deflected, picked up or break blocks.
 */
final class Missile {

    /** Called once: {@code hit} is the victim or null, {@code block} is true when a block stopped it. */
    interface Impact {
        void at(Location where, LivingEntity hit, boolean block);
    }

    private final LivingEntity caster;
    private final Location pos;
    private Vector dir;
    private double speed = 1.5;
    private double range = 30;
    private double radius = 0.5;
    private double turn;
    private LivingEntity homing;
    private Consumer<Location> trail = l -> { };
    private Display visual;
    private Impact impact = (l, h, b) -> { };

    Missile(LivingEntity caster, Location start, Vector dir) {
        this.caster = caster;
        this.pos = start.clone();
        this.dir = dir.clone().normalize();
    }

    Missile speed(double s) { this.speed = Math.max(0.2, s); return this; }
    Missile range(double r) { this.range = r; return this; }
    Missile radius(double r) { this.radius = r; return this; }
    Missile trail(Consumer<Location> t) { this.trail = t; return this; }
    Missile visual(Display d) { this.visual = d; return this; }
    Missile impact(Impact i) { this.impact = i; return this; }

    /** Steers toward {@code target}; {@code turn} 0..1 is how much of the direction changes per tick. */
    Missile homing(LivingEntity target, double turn) { this.homing = target; this.turn = turn; return this; }

    void launch() {
        double[] travelled = {0};
        World w = pos.getWorld();
        Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded()) return false;
            if (homing != null && homing.isValid() && !homing.isDead() && homing.getWorld().equals(w)) {
                Vector want = Fx.center(homing).toVector().subtract(pos.toVector());
                if (want.lengthSquared() > 1e-4) dir = dir.multiply(1 - turn).add(want.normalize().multiply(turn)).normalize();
            }
            RayTraceResult br = w.rayTraceBlocks(pos, dir, speed, FluidCollisionMode.NEVER, true);
            double len = br != null ? br.getHitPosition().distance(pos.toVector()) : speed;
            double clear = len;
            len = TimeStopWorld.travel(pos, dir, len, caster.getUniqueId());
            if (len < clear) br = null;
            RayTraceResult er = len > 0.01 ? w.rayTraceEntities(pos, dir, len, radius, e -> e instanceof LivingEntity && Fx.foe(caster, e)) : null;
            if (er != null && er.getHitEntity() instanceof LivingEntity victim) {
                Location at = er.getHitPosition().toLocation(w);
                Fx.line(pos, at, 0.4, trail);
                impact.at(at, victim, false);
                return false;
            }
            Location next = pos.clone().add(dir.clone().multiply(len));
            Fx.line(pos, next, 0.4, trail);
            pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
            if (visual != null && visual.isValid()) visual.teleport(pos);
            if (TimeStopWorld.frozen(pos, caster.getUniqueId())) return true;
            if (br != null) {
                impact.at(pos.clone().subtract(dir.clone().multiply(0.2)), null, true);
                return false;
            }
            travelled[0] += len;
            if (travelled[0] >= range) {
                impact.at(pos.clone(), null, false);
                return false;
            }
            return t < 600;
        }), () -> Fx.kill(visual));
    }
}
