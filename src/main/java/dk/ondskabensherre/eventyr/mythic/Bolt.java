package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A spell projectile without an entity: a point that flies, draws its own trail and ray-traces blocks and valid
 * targets every tick. Used by the caster mythics' combo shots.
 */
final class Bolt implements MFx.Effect {

    final Player caster;
    Location pos;
    Vector vel;
    double range = 32;
    double radius = 0.45;
    boolean pierce;
    /** 0 = flies straight; otherwise how strongly it bends toward {@link #seek} each tick. */
    double turn;
    LivingEntity seek;
    Consumer<Location> trail = l -> {};
    BiConsumer<LivingEntity, Location> onHit = (e, l) -> {};
    /** Called once when the bolt stops; the flag is true if it hit at least one target. */
    BiConsumer<Location, Boolean> onEnd = (l, b) -> {};
    /** Called once per tick after the bolt moved (for displays that ride along). */
    Consumer<Bolt> each = b -> {};
    private final Set<UUID> hit = new HashSet<>();
    private double travelled;
    private boolean done;

    /** False when owner/disable cleanup ends a shot before its movement reaches an endpoint. */
    boolean completed() { return done; }

    Bolt(Player caster, Location from, Vector velocity) {
        this.caster = caster;
        this.pos = from.clone();
        this.vel = velocity.clone();
    }

    Bolt fire() {
        MFx.start(this);
        return this;
    }

    @Override
    public boolean frozen() {
        boolean held = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(pos, caster.getUniqueId());
        if (held) dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.hang(pos);
        return held;
    }

    @Override
    public boolean tick(int age) {
        if (done || !caster.isOnline() || !pos.getWorld().equals(caster.getWorld()) || !pos.isChunkLoaded()) return finish();
        if (turn > 0 && seek != null && seek.isValid() && !seek.isDead()) {
            Vector want = MFx.center(seek).toVector().subtract(pos.toVector()).normalize().multiply(vel.length());
            vel = vel.multiply(1 - turn).add(want.multiply(turn));
        }
        double speed = vel.length();
        if (speed < 1e-4) return finish();
        Vector dir = vel.clone().multiply(1 / speed);
        double left = Math.min(speed, range - travelled);
        double allowed = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.travel(pos, dir, left, caster.getUniqueId());
        boolean enteringStop = allowed < left;
        left = allowed;
        Location start = pos.clone();
        while (left > 1e-3) {
            RayTraceResult r = pos.getWorld().rayTrace(pos, dir, left, FluidCollisionMode.NEVER, true, radius,
                    e -> Targets.canHit(caster, e) && !hit.contains(e.getUniqueId()));
            if (r == null) {
                pos.add(dir.clone().multiply(left));
                travelled += left;
                left = 0;
                break;
            }
            Location at = r.getHitPosition().toLocation(pos.getWorld());
            double d = at.distance(pos);
            travelled += d;
            left -= d;
            pos = at;
            if (r.getHitEntity() instanceof LivingEntity le) {
                hit.add(le.getUniqueId());
                onHit.accept(le, at.clone());
                if (!pierce) { done = true; break; }
                pos.add(dir.clone().multiply(0.3));
            } else {
                done = true;
                break;
            }
        }
        MFx.line(start, pos, 0.5, trail);
        each.accept(this);
        if (enteringStop && !done) return true;
        if (done || travelled >= range - 1e-3) return finish();
        return true;
    }

    private boolean finish() {
        done = true;
        return false;
    }

    @Override
    public void end() {
        onEnd.accept(pos.clone(), !hit.isEmpty());
    }
}
