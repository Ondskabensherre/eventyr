package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Old Tock, the Clockwork Colossus: a brass giant (iron golem base, clockwork_colossus rig) that ticks louder and
 * faster as the fight goes on. Gear saws roll along lanes, steam vents erupt under your feet, the pendulum arm sweeps
 * everything in front of it (stand behind it), clock rings freeze whoever is still inside when the hand reaches the
 * top, and its bolts fly back along the path they came. The last phase overclocks it: red-hot, steaming and fast.
 */
final class ColossusFight extends Fight {

    private static final Color BRASS = Color.fromRGB(0xE0A040);
    private boolean tock;

    ColossusFight(Boss2Module mod, LivingEntity boss, double[] thresholds) {
        super(mod, "clockwork_colossus", boss, thresholds, TextColor.color(0xE0A040));
    }

    @Override
    String line(String key) {
        return switch (key) {
            case "intro" -> "TICK. TOCK. INTRUDERS DETECTED. WINDING... UP.";
            case "phase_2" -> "YOUR SECONDS. ARE NOW. MY SECONDS.";
            case "phase_3" -> "OVERCLOCK. OVERCLOCK. OVERCLOCK.";
            case "death" -> "tick... tock... ti...";
            default -> null;
        };
    }

    @Override
    void onTick() {
        int period = phase >= 2 ? 6 : phase == 1 ? 13 : 20;
        if (age % period == 0) {
            tock = !tock;
            Fx.sound(boss.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1.3f, tock ? 0.7f : 1.1f);
        }
        Location chimney = boss.getLocation().add(rot(new Vector(-0.57, 6.4, -0.57), boss.getLocation().getYaw()));
        if (age % (phase >= 2 ? 3 : 10) == 0) {
            Fx.p(chimney, Particle.CAMPFIRE_COSY_SMOKE, 1, 0.1, 0.03);
            if (phase >= 2) Fx.dust(chimney, Color.fromRGB(0xFF4A1C), 1.6f, 2, 0.2);
        }
        if (phase >= 2 && age % 5 == 0) {
            Location vent = boss.getLocation().add(rot(new Vector(0, 3.8, -0.9), boss.getLocation().getYaw()));
            Fx.p(vent, Particle.FLAME, 2, 0.2, 0.01);
        }
    }

    private static Vector rot(Vector v, float yaw) {
        return v.clone().rotateAroundY(-Math.toRadians(yaw));
    }

    @Override
    void onPhase(int p) {
        Rig r = rig();
        if (p == 2) {
            rage = 1.15;
            if (r != null) r.outline(0xFF4A1C);
            Fx.p(boss.getLocation().add(0, 3, 0), Particle.LAVA, 30, 1.5, 0.1);
            Fx.sound(boss.getLocation(), Sound.BLOCK_BELL_USE, 3f, 0.5f);
        }
    }

    // ------------------------------------------------------------------ attacks

    @Override
    boolean cast(String abilityId, AbilityContext ctx) {
        LivingEntity t = ctx.target() != null ? ctx.target() : target();
        switch (abilityId) {
            case "b2_gear_saw" -> {
                if (t == null) return false;
                Rig r = rig();
                List<Location> from = new ArrayList<>();
                if (r != null) {
                    from.add(r.bone("gear_l"));
                    from.add(r.bone("gear_r"));
                } else from.add(boss.getLocation().add(0, boss.getHeight() * 0.7, 0));
                Moves.gearSaws(this, boss, from, Fx.flat(boss.getLocation(), t.getLocation()), (int) ctx.num("count", 3), 50,
                        ctx.num("damage", 13), ctx.num("range", 22), 6);
            }
            case "b2_steam_vents" -> vents((int) ctx.num("count", 4), ctx.num("damage", 11), ctx.num("radius", 2.6), 20);
            case "b2_pendulum" -> pendulum(ctx.num("radius", 7), ctx.num("damage", 18));
            case "b2_frozen_seconds" -> {
                List<Player> fs = fighters(40);
                int n = (int) ctx.num("count", 3);
                for (int k = 0; k < Math.min(n, fs.size()); k++) {
                    Location c = Fx.ground(fs.get(k).getLocation().add(0, 1, 0));
                    later(k * 4, () -> Moves.frozenSeconds(this, boss, c, ctx.num("radius", 3.2), 30, (int) ctx.num("freeze", 40), ctx.num("damage", 16)));
                }
                if (fs.isEmpty()) return false;
            }
            case "b2_rewind_bolt" -> {
                if (t == null) return false;
                int bolts = (int) ctx.num("bolts", 1);
                for (int b = 0; b < bolts; b++) later(b * 12, () -> bolt(target(), ctx.num("damage", 14), ctx.num("range", 26)));
            }
            case "b2_overclock_burst" -> burst(ctx.num("radius", 8), ctx.num("damage", 16));
            default -> {
                return false;
            }
        }
        return true;
    }

    private void vents(int count, double damage, double radius, int delay) {
        List<Location> spots = new ArrayList<>();
        for (Player p : fighters(36)) if (spots.size() < count) spots.add(Fx.ground(p.getLocation().add(0, 1, 0)));
        while (spots.size() < count) {
            double a = Fx.rnd().nextDouble() * Math.PI * 2, r = 4 + Fx.rnd().nextDouble() * 7;
            spots.add(Fx.ground(boss.getLocation().add(Math.cos(a) * r, 2, Math.sin(a) * r)));
        }
        Fx.sound(boss.getLocation(), Sound.BLOCK_PISTON_EXTEND, 2f, 0.5f);
        for (int k = 0; k < spots.size(); k++) {
            Location s = spots.get(k);
            later(k * 2, () -> Moves.steamVent(this, boss, s, delay, damage, radius));
        }
    }

    /** The pendulum arm sweeps a 200 degree arc in front: only behind the colossus is safe. */
    private void pendulum(double radius, double damage) {
        Location c = boss.getLocation();
        Vector fwd = c.getDirection().setY(0);
        if (fwd.lengthSquared() < 1e-4) fwd = new Vector(0, 0, 1);
        Vector f = fwd.normalize();
        double half = Math.toRadians(100);
        int warn = 10;
        every(0, 1, i -> {
            if (i < warn) {
                if (i % 2 == 0) {
                    boolean hot = i >= warn - 4;
                    for (int k = 0; k <= 20; k++) {
                        double a = -half + 2 * half * k / 20;
                        Vector d = f.clone().rotateAroundY(a);
                        Fx.dust(c.clone().add(d.multiply(radius)).add(0, 0.2, 0), hot ? Fx.WHITE : BRASS, 1.6f, 1, 0);
                    }
                    for (int s : new int[]{-1, 1}) Fx.line(c.clone().add(0, 0.2, 0),
                            c.clone().add(f.clone().rotateAroundY(half * s).multiply(radius)).add(0, 0.2, 0), hot ? Fx.WHITE : BRASS, 1.4f, 0.8);
                }
                return true;
            }
            int s = i - warn;
            double a = half - 2 * half * Math.min(1.0, s / 6.0);
            Vector d = f.clone().rotateAroundY(a);
            for (double r = 1.5; r <= radius; r += 1.2) Fx.p(c.clone().add(d.clone().multiply(r)).add(0, 1.2, 0), Particle.SWEEP_ATTACK, 1, 0, 0);
            if (s == 0) {
                Fx.sound(c, Sound.ENTITY_IRON_GOLEM_ATTACK, 2.5f, 0.5f);
                Fx.sound(c, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 2.5f, 0.5f);
            }
            if (s == 3) {
                Vector right = new Vector(-f.getZ(), 0, f.getX()).multiply(-1);
                for (LivingEntity v : Arena.victims(boss, c, radius)) {
                    Vector to = Fx.flat(c, v.getLocation());
                    if (Math.acos(Math.max(-1, Math.min(1, to.dot(f)))) > half) continue;
                    hit(v, damage);
                    v.setVelocity(right.clone().multiply(1.3).add(to.multiply(0.5)).setY(0.5));
                }
            }
            return s < 6;
        }, null);
    }

    /** A brass bolt flies out, stops, ticks, and flies back along exactly the same path. */
    private void bolt(LivingEntity t, double damage, double range) {
        if (t == null || !t.isValid()) return;
        Rig r = rig();
        Location from = r != null ? r.bone("dial") : boss.getLocation().add(0, boss.getHeight() * 0.6, 0);
        Vector dir = Fx.center(t).toVector().subtract(from.toVector()).normalize();
        from.add(dir.clone().multiply(1.2));
        List<Location> path = new ArrayList<>();
        Set<UUID> out = new HashSet<>(), back = new HashSet<>();
        Fx.sound(from, Sound.BLOCK_BEACON_POWER_SELECT, 1.6f, 1.8f);
        Location p = from.clone();
        double speed = 1.3;
        int[] phaseOf = {0};
        int[] pauseLeft = {14};
        every(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(boss.getUniqueId(), () -> p, i -> {
            if (phaseOf[0] == 0) {
                Location next = p.clone().add(dir.clone().multiply(speed));
                path.add(p.clone());
                boolean stop = !next.getBlock().isPassable() || path.size() * speed >= range;
                List<LivingEntity> hits = Arena.along(boss, p, next, 0.8);
                for (LivingEntity v : hits) if (out.add(v.getUniqueId())) {
                    hit(v, damage);
                    Damage.knock(v, p, 0.5, 0.2);
                    stop = true;
                }
                if (!stop) p.add(dir.clone().multiply(speed));
                Fx.dust(p, BRASS, 2.0f, 2, 0.05);
                Fx.p(p, Particle.END_ROD, 1, 0.02, 0);
                if (stop) {
                    phaseOf[0] = 1;
                    Fx.sound(p, Sound.BLOCK_NOTE_BLOCK_HAT, 1.5f, 0.5f);
                }
                return true;
            }
            if (phaseOf[0] == 1) {
                pauseLeft[0]--;
                Fx.ring(p, 0.6 + pauseLeft[0] * 0.05, Color.fromRGB(0x7FD8FF), 1.2f);
                if (pauseLeft[0] % 4 == 0) {
                    Fx.sound(p, Sound.BLOCK_NOTE_BLOCK_HAT, 1.4f, 1.6f);
                    for (int k = 0; k < path.size(); k += 2) Fx.dust(path.get(k), Color.fromRGB(0x7FD8FF), 1.0f, 1, 0);
                }
                if (pauseLeft[0] <= 0) phaseOf[0] = 2;
                return true;
            }
            if (path.isEmpty()) return false;
            Location prev = p.clone();
            Location next = path.remove(path.size() - 1);
            p.setX(next.getX());
            p.setY(next.getY());
            p.setZ(next.getZ());
            Fx.dust(p, Color.fromRGB(0x7FD8FF), 2.0f, 2, 0.05);
            Fx.p(p, Particle.REVERSE_PORTAL, 2, 0.05, 0.01);
            Arena.once(back, Arena.along(boss, prev, p, 0.8), v -> {
                hit(v, damage);
                Damage.knock(v, prev, 0.5, 0.2);
            });
            return !path.isEmpty();
        }), null);
    }

    private void burst(double radius, double damage) {
        Location c = boss.getLocation();
        int warn = 16;
        Fx.sound(c, Sound.BLOCK_BEACON_POWER_SELECT, 2.5f, 0.5f);
        every(0, 1, i -> {
            if (i < warn) {
                if (i % 2 == 0) Fx.warn(c.clone().add(0, 0.2, 0), radius, Color.fromRGB(0xFF4A1C), warn - i, warn);
                if (i % 3 == 0) Fx.p(c.clone().add(0, 3, 0), Particle.LAVA, 3, 1.2, 0.1);
                return true;
            }
            Fx.p(c.clone().add(0, 1, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
            Fx.ring(c.clone().add(0, 0.5, 0), radius, Particle.FLAME, 40);
            Fx.ring(c.clone().add(0, 0.8, 0), radius * 0.6, Particle.LARGE_SMOKE, 24);
            Fx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.5f);
            Fx.sound(c, Sound.BLOCK_FIRE_EXTINGUISH, 3f, 0.6f);
            for (LivingEntity v : Arena.victims(boss, c, radius)) {
                double d = v.getLocation().distance(c);
                hit(v, damage * (d < radius * 0.5 ? 1 : 0.6));
                Damage.knock(v, c, 1.4, 0.5);
                v.setFireTicks(Math.max(v.getFireTicks(), 60));
            }
            vents(4, damage * 0.6, 2.4, 16);
            return false;
        }, null);
    }
}
