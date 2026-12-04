package dk.ondskabensherre.eventyr.creature;

import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * The custom behaviour of one live creature. The module calls {@link #tick} every server tick (brains throttle their
 * own heavier checks), forwards combat events and calls {@link #cleanup} when the creature dies or leaves. Shared
 * helpers: rig clips that never own the gameplay timing (the effect always runs on its own timer, the clip is only
 * the picture), player searches, steering.
 */
abstract class Brain {

    final CreatureModule module;
    final Mob mob;
    final String id;
    long age;

    Brain(CreatureModule module, Mob mob, String id) {
        this.module = module;
        this.mob = mob;
        this.id = id;
    }

    /** Called every tick while the creature is valid. */
    abstract void tick();

    /** The creature was damaged by {@code attacker} (a player or a player's projectile's shooter). */
    void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {}

    /** The creature's own melee hit landed on a player. */
    void onDealt(EntityDamageByEntityEvent e, Player victim) {}

    /** Death or removal: undo anything this brain changed outside the creature (holds, boss bars, displays). */
    void cleanup() {}

    /** Optional name of a boss bar shown while fighting (null = none). */
    String bar() {
        return null;
    }

    // ------------------------------------------------------------------ helpers

    boolean valid() {
        return mob.isValid() && !mob.isDead();
    }

    Rig rig() {
        RigModule r = RigModule.get();
        return r == null ? null : r.of(mob);
    }

    /**
     * Plays clip {@code name} so its impact lands in {@code hitIn} ticks and runs {@code then} at that moment on its
     * own timer (an interrupted clip never cancels the gameplay).
     */
    void clip(String name, int hitIn, Runnable then) {
        Rig r = rig();
        if (r != null && r.has(name)) r.playOnce(name, Math.max(1, hitIn), null);
        if (then != null) CFx.later(Math.max(1, hitIn), () -> { if (valid()) then.run(); });
    }

    /** Holds a looping or sustained clip for {@code ticks}. */
    void hold(String name, int ticks) {
        Rig r = rig();
        if (r != null && r.has(name)) r.playFor(name, ticks);
    }

    void look(Entity e) {
        Rig r = rig();
        if (r != null) r.look(e);
    }

    Location bone(String name) {
        Rig r = rig();
        return r == null ? CFx.center(mob) : r.bone(name);
    }

    static boolean huntable(Player p) {
        return p.isValid() && !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    List<Player> players(double radius) {
        List<Player> out = new ArrayList<>();
        for (Player p : mob.getWorld().getNearbyPlayers(mob.getLocation(), radius)) if (huntable(p)) out.add(p);
        return out;
    }

    Player nearest(double radius, java.util.function.Predicate<Player> filter) {
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player p : players(radius)) {
            if (!filter.test(p)) continue;
            double d = p.getLocation().distanceSquared(mob.getLocation());
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    static boolean wet(Player p) {
        return p.isInWater() || p.getVehicle() instanceof Boat || p.getLocation().getBlock().getType() == Material.WATER
                || p.getLocation().add(0, -0.6, 0).getBlock().getType() == Material.WATER;
    }

    static boolean inBoat(Player p) {
        return p.getVehicle() instanceof Boat;
    }

    double dist(Entity e) {
        return e.getWorld() == mob.getWorld() ? e.getLocation().distance(mob.getLocation()) : Double.MAX_VALUE;
    }

    double flatDist(Location a, Location b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    void target(LivingEntity t) {
        if (mob.getTarget() != t) mob.setTarget(t);
    }

    void face(Location at) {
        MobModule.face(mob, at);
    }

    /** Pushes the creature toward a point at {@code speed} blocks/tick (water creatures, dashes). */
    void push(Location to, double speed) {
        Vector v = to.toVector().subtract(mob.getLocation().toVector());
        if (v.lengthSquared() < 1e-4) return;
        mob.setVelocity(v.normalize().multiply(speed));
        face(to);
    }

    void moveTo(Location to, double speed) {
        mob.getPathfinder().moveTo(to, speed);
    }

    void hit(LivingEntity t, double damage) {
        Damage.deal(mob, t, damage);
    }

    /** Pushes {@code t} away from the creature. */
    void knock(LivingEntity t, double strength, double up) {
        Damage.knock(t, mob.getLocation(), strength, up);
    }

    /** A point {@code ahead} blocks in front of the creature at height {@code up}. */
    Location front(double ahead, double up) {
        Location l = mob.getLocation();
        double yaw = Math.toRadians(mob.getBodyYaw());
        return l.clone().add(-Math.sin(yaw) * ahead, up, Math.cos(yaw) * ahead);
    }
}
