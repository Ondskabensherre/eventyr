package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Four seconds of velocity-driven flight: vanilla collision remains authoritative, no game-mode/gravity changes. */
final class MeteorRide implements MFx.Effect {
    static final int LIFE = 1200;   // owner 2026-11-04: fly until F or Shift again (60 s safety cap)
    private final Player p;
    private final PState state;
    private final Cine.Cast cast;
    private final org.bukkit.World world;
    private final long deadline;
    private BlockDisplay rock, core;
    private Vector steering;
    private boolean finished, slam;

    MeteorRide(Player p, PState state) {
        this.p = p; this.state = state; this.world = p.getWorld();
        cast = new Cine.Cast(p, false);
        steering = p.getEyeLocation().getDirection().setY(0.25).normalize();
        deadline = Bukkit.getCurrentTick() + 1300; // hard bound even under overlapping time stops
    }

    void start() {
        rock = MFx.own(p, Cine.orb(cast, p.getLocation().add(0, -0.5, 0), Material.MAGMA_BLOCK, 1.25f, Skyfire.FIRE));
        core = MFx.own(p, Cine.orb(cast, p.getLocation().add(0, -0.35, 0), Material.SHROOMLIGHT, 0.4f, Skyfire.SUN));
        protectFall();
        MFx.start(p, this);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.3f, 0.65f);
        MFx.sound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.5f);
    }

    static double speed(int age) { return 0.55 + Math.min(1, Math.max(0, age) / 18.0) * 1.25; }

    static Vector steer(Vector previous, Vector look) {
        Vector next = previous.clone().multiply(0.55).add(look.clone().normalize().multiply(0.45));
        return next.lengthSquared() < 1e-6 ? look.clone().normalize() : next.normalize();
    }

    /** Sweeps the whole player body in 0.2-block steps; never loads a chunk or clips a wall/ceiling. */
    static double clearance(Player p, Location from, Vector direction, double distance) {
        BoundingBox body = p.getBoundingBox().clone().expand(0.08, 0, 0.08);
        for (double d = 0.2; d <= distance + 0.2; d += 0.2) {
            double step = Math.min(d, distance);
            Vector offset = direction.clone().multiply(step);
            BoundingBox moved = body.clone().shift(offset);
            if (moved.getMinY() < from.getWorld().getMinHeight() + 1 || moved.getMaxY() >= from.getWorld().getMaxHeight() - 1)
                return Math.max(0, step - 0.2);
            for (int x = (int) Math.floor(moved.getMinX()); x <= (int) Math.floor(moved.getMaxX()); x++)
                for (int z = (int) Math.floor(moved.getMinZ()); z <= (int) Math.floor(moved.getMaxZ()); z++) {
                    if (!from.getWorld().isChunkLoaded(x >> 4, z >> 4)) return Math.max(0, step - 0.2);
                    for (int y = (int) Math.floor(moved.getMinY()); y <= (int) Math.floor(moved.getMaxY()); y++) {
                        var block = from.getWorld().getBlockAt(x, y, z);
                        if (!block.isPassable() && moved.overlaps(block.getBoundingBox())) return Math.max(0, step - 0.2);
                    }
                }
            Location next = from.clone().add(offset);
            if (!from.getWorld().getWorldBorder().isInside(next)) return Math.max(0, step - 0.2);
        }
        return distance;
    }

    @Override public boolean frozen() {
        if (finished || Bukkit.getCurrentTick() >= deadline || p.isSneaking() || MythicLocks.locked(p)) return false;
        boolean frozen = TimeStopWorld.paused(p.getLocation(), p.getUniqueId());
        if (frozen) { p.setVelocity(new Vector()); p.setFallDistance(0); }
        return frozen;
    }

    @Override public boolean tick(int age) {
        if (finished || !Skyfire.valid(p, p.getLocation()) || !world.equals(p.getWorld()) || MythicControl.disabled(p)
                || p.isFlying() || p.isGliding() || p.isInsideVehicle()) return false;
        if (p.isSneaking() || age >= LIFE || Bukkit.getCurrentTick() >= deadline) { slam = true; return false; }
        Location at = p.getLocation();
        steering = steer(steering, p.getEyeLocation().getDirection());
        if (age < 6) steering.setY(Math.max(0.55, steering.getY())).normalize(); // lift clear of the floor before cruising
        double wanted = speed(age);
        double allowed = Math.min(clearance(p, at, steering, wanted + 0.15), wanted);
        if (allowed < 0.15) { slam = true; return false; }
        // Same allegiance and swept sphere-entry policy as Task 25's projectile movers.
        allowed = TimeStopWorld.travel(at, steering, allowed, p.getUniqueId());
        p.setVelocity(steering.clone().multiply(allowed));
        p.setFallDistance(0);
        state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 20);
        Location below = at.clone().add(0, -0.45, 0);
        if (rock != null && rock.isValid()) { rock.teleport(MFx.flat0(below)); Cine.size(rock, 1.25f, age * 0.12f, age * 0.09f, 1); }
        if (core != null && core.isValid()) core.teleport(MFx.flat0(below.clone().add(0, 0.2, 0)));
        Skyfire.flame(below, age, 0.9);
        if (age % 2 == 0) {
            Location tail = below.clone().subtract(steering.clone().multiply(1.6));
            MFx.dust(tail, 0x291318, 1.1f, 1, 0.12);
            MFx.dust(tail.clone().add(0, 0.08, 0), Skyfire.FIRE, 0.65f, 1, 0.08);
        }
        if (age % 8 == 0) {
            MFx.sound(at, Sound.ENTITY_BLAZE_AMBIENT, 0.75f, 0.5f);
            MFx.sound(at, Sound.ENTITY_PHANTOM_SWOOP, 0.7f, 0.6f);
        }
        return true;
    }

    void dismount() { if (!finished) { slam = true; end(); } }
    void cancel() { slam = false; end(); }

    @Override public void end() {
        if (finished) return;
        finished = true;
        if (state.meteorRide == this) state.meteorRide = null;
        MFx.remove(rock); MFx.remove(core);
        p.setFallDistance(0);
        if (!p.isOnline() || p.isDead() || !world.equals(p.getWorld())) return;
        p.setVelocity(new Vector(0, Math.min(0, p.getVelocity().getY()), 0));
        protectFall();
        if (!slam) return;
        // Dismount leaves a falling meteor, not an instant ground hit. Frozen slams hang independently.
        Bolt falling = new Bolt(p, p.getLocation().add(0, 0.15, 0), new Vector(0, -4.5, 0));
        falling.range = 384; falling.radius = 0.65;
        falling.trail = l -> Skyfire.flame(l, 0, 0.7);
        falling.onEnd = (at, hit) -> {
            if (falling.completed() && Skyfire.valid(p, at))
                Skyfire.explode(p, cast, at.clone().add(0, 0.25, 0), Power.of("skyfire_scepter") * 100, 7, true);
        };
        MFx.start(p, falling);
    }

    /** Held-independent safety survives switching weapons and lasts through the first landing. */
    private void protectFall() {
        state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 40);
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!world.equals(p.getWorld()) || age > 2400) return false;
                p.setFallDistance(0);
                state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 10);
                return state.meteorRide != null || !p.isOnGround();
            }
            @Override public void end() {
                // Disable/quit can remove our damage listener while the player is still airborne.
                // A finite vanilla safety effect works even after every plugin task has stopped.
                if (!p.isDead() && world.equals(p.getWorld()) && !p.isOnGround())
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 3600, 0, false, false, true));
            }
        });
    }
}
