package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.rig.Rig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Squid;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Kraken: a hidden squid under the kraken rig that hangs in the sea next to its shrine (it has no AI; this
 * director moves it). Tentacles (separate kraken_tentacle rigs, at most 4 at a time so the whole beast stays within
 * 24 displays) slam the water and grab boats; grasping arms can be cut (30 % of the damage reaches the Kraken). In
 * the last phase it sinks and drags everyone under: bubble columns around it refill your air.
 */
final class KrakenFight extends Fight {

    private static final int MAX_DISPLAYS = 12;   // tentacle rigs only; the kraken's own 12 are separate
    private static final Color INK = Color.fromRGB(0x5A2A9A);

    private Location lair;
    private double waterY;
    private boolean deep;
    private final List<Squid> arms = new ArrayList<>();
    private final Map<Squid, Long> armNext = new HashMap<>();
    private final List<Location> bubbles = new ArrayList<>();
    private Squid coil;
    private Player held;

    KrakenFight(Boss2Module mod, LivingEntity boss, double[] thresholds) {
        super(mod, "kraken", boss, thresholds, TextColor.color(0xA66BFF));
    }

    @Override
    String line(String key) {
        return switch (key) {
            case "intro" -> "(The sea goes still. Something vast opens one eye beneath you.)";
            case "phase_2" -> "(The water begins to turn. Around, and around, and down.)";
            case "phase_3" -> "(The Kraken sinks, and the black tide pulls you after it. Find the bubbles to breathe!)";
            case "death" -> "(The great eye dims. The tide lets go.)";
            default -> null;
        };
    }

    // ------------------------------------------------------------------ position

    @Override
    void onStart() {
        boss.setAI(false);
        boss.setGravity(false);
        double top = Fx.waterTop(home, 6);
        // without sea (an admin summon on land) it stands on the spot instead of sinking into the ground
        waterY = Double.isNaN(top) ? home.getY() + 2.5 : top;
        lair = home.clone();
        lair.setY(waterY);
        int bestDepth = -1;
        for (int k = 0; k < 8; k++) {
            double a = Math.PI * 2 * k / 8;
            for (double r = 6.5; r <= 9.5; r += 1.5) {
                Location c = home.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
                c.setY(waterY);
                int depth = depth(c);
                if (depth > bestDepth) {
                    bestDepth = depth;
                    lair = c;
                }
            }
        }
        Location at = lair.clone().add(0, -2.5, 0);
        at.setYaw(Fx.yaw(Fx.flat(lair, home)));
        boss.teleport(at);
        Fx.p(lair.clone().add(0, 0.4, 0), Particle.SPLASH, 120, 2.5, 0.3);
        Fx.sound(lair, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 3f, 0.4f);
    }

    /** Water blocks below the surface at {@code c} (up to 16). */
    private int depth(Location c) {
        World w = c.getWorld();
        int x = c.getBlockX(), z = c.getBlockZ(), n = 0;
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return -1;
        for (int y = (int) Math.floor(waterY) - 1; y > waterY - 17; y--) {
            if (w.getBlockAt(x, y, z).getType() != Material.WATER) break;
            n++;
        }
        return n;
    }

    private double bodyY() {
        if (!deep) return waterY - 2.5;
        return waterY - Math.max(2.5, Math.min(9, depth(lair) - 4));
    }

    @Override
    void onTick() {
        // drift slowly around the lair, always facing the prey
        double ang = age / 400.0 * Math.PI * 2;
        Location want = lair.clone().add(Math.cos(ang) * 1.5, 0, Math.sin(ang) * 1.5);
        want.setY(bodyY());
        Location cur = boss.getLocation();
        Vector step = want.toVector().subtract(cur.toVector());
        double max = deep ? 0.18 : 0.12;
        if (step.length() > max) step.normalize().multiply(max);
        Location next = cur.clone().add(step);
        LivingEntity t = target();
        next.setYaw(t != null ? Fx.yaw(Fx.flat(next, t.getLocation())) : cur.getYaw());
        next.setPitch(0);
        boss.teleport(next);
        if (age % 8 == 0) {
            Location ring = lair.clone().add(0, 0.1, 0);
            Fx.p(ring, Particle.BUBBLE_POP, 8, 2.2, 0.02);
            if (!deep) Fx.p(ring, Particle.SPLASH, 6, 2.5, 0.05);
        }
        tickArms();
        if (deep) tickDeep();
    }

    @Override
    void onPhase(int p) {
        if (p != 2) return;
        deep = true;
        play("submerge");
        for (int k = 0; k < 3; k++) {
            double a = Math.PI * 2 * k / 3 + 0.5;
            Location b = lair.clone().add(Math.cos(a) * 7, 0, Math.sin(a) * 7);
            if (depth(b) >= 3) bubbles.add(b);
        }
        if (bubbles.isEmpty()) bubbles.add(lair.clone().add(4, 0, 0));
        for (Player pl : fighters(30)) {
            if (pl.getVehicle() instanceof Boat b) Moves.wreck(this, b);
            Vector pull = Fx.flat(pl.getLocation(), lair).multiply(1.1);
            pl.setVelocity(pl.isInWater() ? pull.setY(-0.6) : pull.setY(0.3));
            Fx.effect(pl, PotionEffectType.WATER_BREATHING, 120, 0);
        }
        Fx.sound(lair, Sound.AMBIENT_UNDERWATER_ENTER, 3f, 0.5f);
        Fx.sound(lair, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 2f, 0.4f);
    }

    /** The black tide: a gentle pull downward in the water, and bubble columns that give air back. */
    private void tickDeep() {
        if (age % 3 == 0) {
            for (Location b : bubbles) {
                for (int y = 0; y < 9; y += 2) Fx.p(b.clone().add(0, -y, 0), Particle.BUBBLE_COLUMN_UP, 3, 0.25, 0.05);
                Fx.p(b.clone().add(0, 0.2, 0), Particle.BUBBLE_POP, 3, 0.4, 0.02);
            }
        }
        if (age % 5 != 0) return;
        for (Player p : fighters(28)) {
            for (Location b : bubbles) {
                Location pl = p.getLocation();
                if (Math.hypot(pl.getX() - b.getX(), pl.getZ() - b.getZ()) < 1.8 && pl.getY() < waterY + 1) {
                    p.setRemainingAir(p.getMaximumAir());
                    Fx.p(pl.clone().add(0, 1, 0), Particle.BUBBLE, 6, 0.3, 0.05);
                }
            }
            if (p.isInWater() && p.getLocation().getY() > bodyY() + 3) p.setVelocity(p.getVelocity().add(new Vector(0, -0.06, 0)));
        }
    }

    // ------------------------------------------------------------------ grasping arms and the coil

    private void tickArms() {
        arms.removeIf(a -> !a.isValid() || a.isDead());
        for (Squid a : arms) {
            long next = armNext.getOrDefault(a, 0L);
            if (age < next) continue;
            armNext.put(a, age + 60 + Fx.rnd().nextInt(30));
            Player prey = nearest(a.getLocation(), 9);
            if (prey == null) continue;
            Location p = prey.getLocation();
            Rig r = Moves.rigOf(a);
            if (r != null && r.has("windup_slam")) r.playSpan("windup_slam", 12);
            every(0, 1, i -> {
                if (!a.isValid()) return false;
                if (i % 2 == 0) Fx.warn(p.clone().add(0, 0.2, 0), 2.6, INK, 16 - i, 16);
                if (i == 12) {
                    Rig rr = Moves.rigOf(a);
                    if (rr != null) rr.playOnce("slam", 4, null);
                }
                if (i < 16) return true;
                Fx.p(p.clone().add(0, 0.5, 0), Particle.SPLASH, 60, 1.2, 0.15);
                Fx.sound(p, Sound.ENTITY_GENERIC_SPLASH, 1.6f, 0.6f);
                for (LivingEntity v : Arena.victims(boss, p, 2.8)) {
                    hit(v, armDamage);
                    dk.ondskabensherre.eventyr.util.Damage.knock(v, p, 0.6, 0.5);
                }
                return false;
            }, null);
        }
        if (coil != null && (!coil.isValid() || coil.isDead() || held == null || !held.isValid() || held.isDead())) release(true);
    }

    private double armDamage = 12;

    private Player nearest(Location c, double r) {
        Player best = null;
        double d = r * r;
        for (Player p : fighters(48)) {
            double dd = p.getLocation().distanceSquared(c);
            if (dd < d) {
                d = dd;
                best = p;
            }
        }
        return best;
    }

    @Override
    void onPartDamaged(LivingEntity part, EntityDamageEvent e) {
        if (!(part instanceof Squid s) || (!arms.contains(s) && s != coil)) return;
        if (e instanceof EntityDamageByEntityEvent by && boss.isValid()) {
            Entity src = by.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity sh ? sh : by.getDamager();
            if (src instanceof Player p && arms.contains(s)) boss.damage(e.getFinalDamage() * 0.3, p);
        }
    }

    @Override
    void onPartDeath(LivingEntity part) {
        if (part == coil) {
            release(true);
            return;
        }
        if (part instanceof Squid s && arms.remove(s)) {
            Fx.p(s.getLocation().add(0, 1, 0), Particle.SQUID_INK, 40, 0.8, 0.05);
            Fx.sound(s.getLocation(), Sound.ENTITY_SQUID_DEATH, 2f, 0.4f);
        }
    }

    private void release(boolean broke) {
        Squid c = coil;
        Player p = held;
        coil = null;
        held = null;
        if (p != null && p.isValid() && broke) {
            p.sendActionBar(Component.text("You break free!", TextColor.color(0xA66BFF)));
            p.setVelocity(new Vector(0, 0.5, 0));
        }
        if (c != null) Moves.retract(this, c);
    }

    @Override
    void onEnd() {
        held = null;
    }

    // ------------------------------------------------------------------ attacks

    @Override
    boolean cast(String abilityId, AbilityContext ctx) {
        LivingEntity t = ctx.target() != null ? ctx.target() : target();
        switch (abilityId) {
            case "b2_tentacle_slam" -> {
                if (t == null) return false;
                Moves.slam(this, boss, surface(t.getLocation()), 22, ctx.num("damage", 15), ctx.num("radius", 3), MAX_DISPLAYS);
            }
            case "b2_ink_cloud" -> {
                Location c = t != null && t.getLocation().distance(lair) < 18 ? t.getLocation() : lair.clone();
                every(0, 2, i -> {
                    Fx.ring(c.clone().add(0, 0.3, 0), 1 + i * 0.5, INK, 1.6f);
                    Fx.p(boss.getLocation().add(0, 3, 0), Particle.SQUID_INK, 6, 1.2, 0.05);
                    return i < 5;
                }, () -> Moves.ink(this, boss, c, ctx.num("radius", 6), (int) ctx.num("duration", 100)));
            }
            case "b2_boat_grab" -> boatGrab(t, ctx.num("damage", 10));
            case "b2_whirlpool" -> whirlpool(ctx.num("radius", 14), ctx.num("strength", 0.7), (int) ctx.num("duration", 100), ctx.num("damage", 6));
            case "b2_grasping_arms" -> {
                armDamage = ctx.num("damage", 12);
                spawnArms((int) ctx.num("count", 3), ctx.num("health", 70));
            }
            case "b2_crushing_coil" -> {
                if (!(t instanceof Player p) || coil != null) return false;
                crush(p, ctx.num("damage", 5), (int) ctx.num("hold", 60), ctx.num("break_damage", 40));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** The water surface (or the ground) at the column of {@code l}. */
    private Location surface(Location l) {
        double top = Fx.waterTop(l, 4);
        if (!Double.isNaN(top) && top > l.getY() - 1.5 && !deep) {
            Location s = l.clone();
            s.setY(top);
            return s;
        }
        return deep ? l.clone() : Fx.ground(l.clone().add(0, 1, 0));
    }

    private void boatGrab(LivingEntity t, double damage) {
        Player rider = t instanceof Player p && p.getVehicle() instanceof Boat ? p : null;
        if (rider == null) for (Player p : fighters(30)) if (p.getVehicle() instanceof Boat) { rider = p; break; }
        if (rider == null) {
            if (t != null) Moves.slam(this, boss, surface(t.getLocation()), 20, damage * 1.3, 3, MAX_DISPLAYS);
            return;
        }
        Player prey = rider;
        Boat boat = (Boat) prey.getVehicle();
        every(0, 1, i -> {
            if (!boat.isValid()) return false;
            Location b = boat.getLocation();
            Fx.p(b.clone().add(0, 0.2, 0), Particle.BUBBLE_POP, 10, 1.2, 0.05);
            if (i % 3 == 0) {
                Fx.p(b.clone().add(0, 0.2, 0), Particle.SPLASH, 10, 1.0, 0.1);
                Location rock = b.clone();
                rock.setYaw(b.getYaw() + (i % 6 == 0 ? 8 : -8));
                boat.teleport(rock);
                Fx.sound(b, Sound.ENTITY_BOAT_PADDLE_WATER, 1.4f, 0.6f);
            }
            if (i < 16) return true;
            Squid arm = displayCount() + 3 <= MAX_DISPLAYS ? Moves.tentacle(this, b.clone().add(0, -0.5, 0), Fx.flat(lair, b), 1, true) : null;
            if (arm != null) {
                Rig r = Moves.rigOf(arm);
                if (r != null && r.has("grab")) later(14, () -> r.playOnce("grab"));
            }
            boolean riding = boat.getPassengers().contains(prey);
            Moves.wreck(this, boat);
            if (riding && prey.isValid()) {
                hit(prey, damage);
                Fx.effect(prey, PotionEffectType.SLOWNESS, 40, 2);
                every(0, 1, k -> {
                    if (!prey.isValid() || prey.isDead()) return false;
                    prey.setVelocity(new Vector(0, -0.25, 0));
                    return k < 20;
                }, null);
            }
            if (arm != null) later(50, () -> Moves.retract(this, arm));
            return false;
        }, null);
        Fx.sound(boat.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 1.5f, 0.6f);
    }

    private void whirlpool(double radius, double strength, int duration, double damage) {
        Location c = lair.clone();
        int warn = 12;
        Fx.sound(c, Sound.BLOCK_WATER_AMBIENT, 3f, 0.5f);
        every(0, 1, i -> {
            if (i < warn) {
                if (i % 2 == 0) Fx.ring(c.clone().add(0, 0.15, 0), radius * (0.4 + 0.6 * i / warn), Color.fromRGB(0x58B8FF), 1.6f);
                return true;
            }
            int t = i - warn;
            if (t % 2 == 0) {
                double spin = t * 0.25;
                for (int ring = 0; ring < 3; ring++) {
                    double r = radius * (0.3 + ring * 0.33);
                    for (int k = 0; k < 10; k++) {
                        double a = spin * (1.4 - ring * 0.3) + k * Math.PI / 5;
                        Location p = c.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r);
                        p.getWorld().spawnParticle(deep ? Particle.BUBBLE : Particle.SPLASH, p, 1, 0, 0, 0, 0, null, true);
                    }
                }
                Fx.p(c.clone().add(0, -1, 0), Particle.BUBBLE_POP, 10, 1.2, 0.05);
            }
            if (t % 20 == 0) Fx.sound(c, Sound.ENTITY_DROWNED_SWIM, 2f, 0.4f);
            for (LivingEntity v : Arena.victims(boss, c, radius + (deep ? 4 : 0))) {
                Entity mover = v.getVehicle() instanceof Boat b ? b : v;
                Vector to = c.toVector().subtract(v.getLocation().toVector());
                if (!deep) to.setY(0);
                double d = to.length();
                if (d < 0.5) continue;
                Vector in = to.clone().normalize();
                Vector tangent = new Vector(-in.getZ(), 0, in.getX());
                Vector push = tangent.multiply(strength * 0.5).add(in.multiply(strength * 0.3 * Math.min(1, d / radius + 0.3)));
                if (v.isInWater() || mover != v || deep) mover.setVelocity(mover.getVelocity().multiply(0.6).add(push.multiply(0.5)));
                if (t % 20 == 0 && d < 4) {
                    hit(v, damage);
                    Fx.p(Fx.center(v), Particle.BUBBLE, 10, 0.3, 0.05);
                }
            }
            return t < duration;
        }, null);
    }

    private void spawnArms(int count, double health) {
        int party = Math.max(1, fighters(40).size());
        double hp = health * (1 + 0.4 * (party - 1));
        for (int k = 0; k < count; k++) {
            if (displayCount() + 3 > MAX_DISPLAYS) break;
            List<Player> fs = fighters(30);
            Location p;
            if (!fs.isEmpty()) {
                Player f = fs.get(k % fs.size());
                Vector dir = Fx.flat(lair, f.getLocation());
                double dist = Math.min(f.getLocation().distance(lair) - 2.5, 9);
                p = lair.clone().add(dir.rotateAroundY((k - 1) * 0.6).multiply(Math.max(4, dist)));
            } else {
                double a = Math.PI * 2 * k / count;
                p = lair.clone().add(Math.cos(a) * 7, 0, Math.sin(a) * 7);
            }
            p = surface(p);
            Squid arm = Moves.tentacle(this, p, Fx.flat(p, lair).multiply(-1), hp, false);
            arms.add(arm);
            armNext.put(arm, age + 30 + k * 10);
            Squid self = arm;
            later(600, () -> {
                if (self.isValid() && arms.remove(self)) Moves.retract(this, self);
            });
        }
        if (!arms.isEmpty()) later(30, () -> {
            Component c = Component.text("Cut the arms! Every cut hurts the Kraken.", TextColor.color(0xA66BFF));
            for (Player p : fighters(40)) p.sendActionBar(c);
        });
    }

    private void crush(Player p, double damage, int hold, double breakDamage) {
        if (displayCount() + 3 > MAX_DISPLAYS) {
            Moves.slam(this, boss, surface(p.getLocation()), 18, damage * 3, 3, MAX_DISPLAYS);
            return;
        }
        Location at = p.getLocation();
        coil = Moves.tentacle(this, at.clone().add(0, -1, 0), Fx.flat(at, lair), breakDamage, false);
        held = p;
        Squid self = coil;
        Rig r = Moves.rigOf(self);
        if (r != null && r.has("grab")) later(10, () -> r.playOnce("grab"));
        p.sendActionBar(Component.text("Coiled! Hit the tentacle to break free!", TextColor.color(0xFF6A6A)));
        Fx.sound(at, Sound.ENTITY_SLIME_SQUISH, 2f, 0.4f);
        every(0, 1, i -> {
            if (coil != self || held != p || !p.isValid() || p.isDead()) return false;
            Location pin = self.getLocation().add(0, 1.0, 0);
            pin.setYaw(p.getLocation().getYaw());
            pin.setPitch(p.getLocation().getPitch());
            if (p.getLocation().distanceSquared(pin) > 0.25) p.teleport(pin);
            if (i % 20 == 10) {
                hit(p, damage);
                Fx.p(p.getLocation().add(0, 1, 0), Particle.SQUID_INK, 10, 0.4, 0.02);
                Fx.sound(pin, Sound.ENTITY_SLIME_SQUISH, 1.4f, 0.5f);
            }
            if (deep) p.setRemainingAir(Math.max(p.getRemainingAir(), 60));
            return i < hold;
        }, () -> {
            if (coil == self) release(false);
        });
    }
}
