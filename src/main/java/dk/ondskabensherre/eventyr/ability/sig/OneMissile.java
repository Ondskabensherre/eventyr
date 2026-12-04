package dk.ondskabensherre.eventyr.ability.sig;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A simple scripted projectile for part-one signatures: moves every tick (optional gravity and homing), ray-traces
 * blocks and victims ({@link OneFx#foe}), draws a trail, carries an optional display and calls {@code impact} once
 * with the hit location and the victim (null when it hit a block or ran out of range).
 */
final class OneMissile {

    private final LivingEntity caster;
    private final Location pos;
    private Vector vel;
    private double speed = 1.5;
    private double gravity;
    private double range = 32;
    private double width = 0.4;
    private LivingEntity homing;
    private double turn = 0.25;
    private Display visual;
    private Consumer<Location> trail = l -> {};
    private BiConsumer<Location, LivingEntity> impact = (l, e) -> {};

    OneMissile(LivingEntity caster, Location start, Vector dir) {
        this.caster = caster;
        this.pos = start.clone();
        this.vel = dir.clone().normalize();
    }

    OneMissile speed(double s) { speed = s; return this; }
    OneMissile gravity(double g) { gravity = g; return this; }
    OneMissile range(double r) { range = r; return this; }
    OneMissile width(double w) { width = w; return this; }
    OneMissile homing(LivingEntity target, double turnRate) { homing = target; turn = turnRate; return this; }
    OneMissile visual(Display d) { visual = d; return this; }
    OneMissile trail(Consumer<Location> t) { trail = t; return this; }
    OneMissile impact(BiConsumer<Location, LivingEntity> i) { impact = i; return this; }

    void launch() {
        vel.multiply(speed);
        double[] travelled = {0};
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded() || travelled[0] >= range) {
                impact.accept(pos.clone(), null);
                return false;
            }
            if (homing != null && homing.isValid() && !homing.isDead() && homing.getWorld().equals(pos.getWorld())) {
                Vector want = OneFx.center(homing).toVector().subtract(pos.toVector()).normalize().multiply(vel.length());
                vel = vel.multiply(1 - turn).add(want.multiply(turn));
                if (vel.lengthSquared() < 1e-4) vel = want;
                vel.normalize().multiply(speed);
            }
            vel.setY(vel.getY() - gravity);
            double len = vel.length();
            Vector dir = vel.clone().normalize();
            double clear = len;
            len = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.travel(pos, dir, len, caster.getUniqueId());
            List<LivingEntity> hits = OneFx.line(caster, pos, dir, len, width);
            RayTraceResult block = pos.getWorld().rayTraceBlocks(pos, dir, len, FluidCollisionMode.NEVER, true);
            double blockDist = block == null ? Double.MAX_VALUE : block.getHitPosition().distance(pos.toVector());
            for (LivingEntity e : hits) {
                if (e.getLocation().distance(pos) - e.getWidth() <= blockDist) {
                    impact.accept(OneFx.center(e), e);
                    return false;
                }
            }
            if (block != null) {
                impact.accept(block.getHitPosition().toLocation(pos.getWorld()), null);
                return false;
            }
            pos.add(dir.clone().multiply(len));
            travelled[0] += len;
            Location look = pos.clone();
            look.setDirection(dir);
            if (visual != null && visual.isValid()) visual.teleport(look);
            trail.accept(pos.clone());
            return len < clear || t < 400;
        }), () -> OneFx.kill(visual));
    }
}
