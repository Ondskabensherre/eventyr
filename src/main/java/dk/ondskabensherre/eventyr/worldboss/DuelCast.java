package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Body-led duelist attacks. Aim locks during anticipation; every follow-up gets a new visible windup. */
final class DuelCast extends Attacks.Cast {
    private final String kind;
    private Vector aim;
    private Location start, end;
    private final List<BlockDisplay> props = new ArrayList<>();
    private final Set<UUID> hits = new HashSet<>();
    private final List<Location> trail = new ArrayList<>();
    private final int duration;
    private boolean high;
    private final List<Volley> volleys = new ArrayList<>();
    private static final class Volley {
        final Location from, to;
        final BlockDisplay display;
        int age;
        Volley(Location from, Location to, BlockDisplay display) { this.from = from; this.to = to; this.display = display; }
    }

    DuelCast(WorldBossFight f, WorldBossDef.AttackDef d) {
        super(f, d);
        kind = d.id;
        duration = (int) num("duration", kind.equals("last_light") ? 120 : 50);
        start = f.boss().getLocation(); aim();
        f.root(tele + duration + 12);
        high = f.rnd.nextBoolean();
        f.hint(kind, switch (kind) {
            case "spear_combo", "war_combo", "war_onslaught" -> "Read the raised weapon: three thrusts, with a short recovery after each. Sidestep!";
            case "shield_bash" -> "The shield draws back before the bash. Circle behind him!";
            case "sun_throw" -> "The sun spear flies out and returns. Sidestep both passes!";
            case "solar_dash", "war_charge" -> "His shoulders square before a dash. Dodge sideways and avoid the trail!";
            case "flame_sweep", "war_cleave" -> "Low blade: jump. High blade: sneak underneath the sweep!";
            case "sun_counter" -> "His armor glows in a counter stance. STOP attacking until the glow fades!";
            case "last_light" -> "He rises and throws three volleys, then crashes down. Keep moving!";
            case "chain_rope" -> "The chain tightens, drops low, and sweeps the arena. Jump over it!";
            default -> "He crouches before a leap-slam. Move away from where he will land!";
        });
    }

    private void aim() {
        LivingEntity target = f.nearestTarget();
        aim = flat(target == null ? f.boss().getLocation().getDirection() : target.getLocation().toVector().subtract(f.boss().getLocation().toVector()));
        face();
    }

    private void face() {
        Location at = f.boss().getLocation(); at.setDirection(aim); at.setPitch(0);
        f.boss().setRotation(at.getYaw(), 0); f.boss().setBodyYaw(at.getYaw());
        if (f.boss() instanceof Mob m) m.getPathfinder().stopPathfinding();
    }

    @Override void telegraph(double p) {
        if (p < 0.6) aim(); else face();
        if (kind.equals("flame_sweep") || kind.equals("war_cleave")) {
            if (t == 1) f.body().sweepStance(high, tele);
            f.body().windup(high ? 0.75f : 0.2f);
            if (t == 1) f.actionBar(high ? "HIGH SWEEP - crouch under the blade!" : "LOW SWEEP - jump over the blade!",
                    net.kyori.adventure.text.format.TextColor.color(0xFFD166));
        }
        if (kind.equals("chain_rope")) {
            if (t % 5 == 0) WFx.sound(start, Sound.BLOCK_CHAIN_PLACE, 2f, 0.5f + (float) p);
            return;
        }
        if (t % 3 != 0) return;
        Location hand = f.boss().getLocation().add(aim.clone().multiply(1.2)).add(0, high ? 2.2 : 1.1, 0);
        w.spawnParticle(Particle.DUST, hand, 4, 0.25, 0.2, 0.25, 0, edge(p), true);
        if (kind.equals("sun_counter")) w.spawnParticle(Particle.END_ROD, f.boss().getLocation().add(0, 2, 0), 6, 0.65, 1.1, 0.65, 0.03);
    }

    @Override boolean resolve() {
        start = f.boss().getLocation();
        switch (kind) {
            case "chain_rope" -> {
                if (f.twins() != null) f.twins().sweep(duration);
                else if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(f.boss())) addProp(start, Material.IRON_BLOCK);
            }
            case "sun_counter" -> f.counter(duration);
            case "shield_bash" -> { strike(3.8, 0.2, 22, false, false); return true; }
            case "spear_combo", "war_combo", "war_onslaught" -> strike(6, 0.88, num("damage", 15), false, false);
            case "sun_throw" -> {
                f.body().weaponAway(true);
                end = start.clone().add(aim.clone().multiply(24)).add(0, 1.2, 0);
                addProp(start, Material.SHROOMLIGHT);
                thrown = start.clone().add(0, 1.2, 0);
            }
            case "solar_dash", "war_charge" -> dash();
            case "solar_slam", "last_light" -> {
                LivingEntity target = f.nearestTarget();
                end = target == null ? start.clone() : target.getLocation();
                if (!f.ground.inside(end)) end = start.clone();
                end.setY(f.floorAt(end));
                Location landing = end.clone();
                int flight = kind.equals("last_light") ? 90 : 28;
                long begin = f.now();
                f.move(tick -> {
                    double q = Math.min(1, (tick - begin) / (double) flight);
                    if (q >= 1) return null;
                    Location pos = start.clone().add(landing.toVector().subtract(start.toVector()).multiply(q));
                    pos.add(0, Math.sin(q * Math.PI) * (kind.equals("last_light") ? 9 : 5), 0);
                    return pos;
                });
            }
            default -> { }
        }
        WFx.sound(start, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 2f, 0.6f);
        return false;
    }

    private void addProp(Location at, Material material) {
        BlockDisplay d = WProps.block(f, at, material, 0.2f);
        if (d != null) props.add(d);
    }

    private void dash() {
        long begin = f.now();
        Location from = start.clone(); Vector dir = aim.clone();
        f.move(tick -> {
            int age = (int) (tick - begin);
            if (age > 12) return null;
            Location pos = from.clone().add(dir.clone().multiply(age * 0.9));
            Location center = f.ground.center();
            if (f.ground.stand(pos.getBlockX() - center.getBlockX(), pos.getBlockZ() - center.getBlockZ()) == null
                    || !pos.getBlock().isPassable() || !pos.clone().add(0, 2, 0).getBlock().isPassable()) return null;
            pos.setY(f.floorAt(pos)); pos.setDirection(dir);
            if (age % 2 == 0) trail.add(pos.clone());
            for (LivingEntity target : f.targets()) if (target.getLocation().distanceSquared(pos) < 6 && hits.add(target.getUniqueId())) {
                f.hit(target, num("damage", 20)); Damage.knock(target, pos, 0.8, 0.3);
            }
            return pos;
        });
    }

    private Location thrown;

    @Override boolean frozen() {
        return kind.equals("sun_throw") && thrown != null && dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(thrown, f.boss().getUniqueId());
    }

    @Override boolean after(int age) {
        switch (kind) {
            case "chain_rope" -> {
                // A stored boss is one shadow. Its spectral chain keeps the original sweep without a second boss proxy.
                if (f.twins() == null && !props.isEmpty()) {
                    double angle = age * (0.028 + f.phaseIndex() * 0.004);
                    Vector radius = new Vector(Math.cos(angle) * 11, 0, Math.sin(angle) * 11);
                    Location center = start.clone().add(0, 0.35, 0);
                    Location a = center.clone().add(radius), b = center.clone().subtract(radius);
                    WProps.beam(props.getFirst(), a, b, 0.18f);
                    Vector span = b.toVector().subtract(a.toVector());
                    if (age % 8 == 0) for (LivingEntity target : f.targets()) {
                        Vector delta = target.getLocation().toVector().subtract(a.toVector());
                        double q = Math.max(0, Math.min(1, delta.dot(span) / span.lengthSquared()));
                        Location at = a.clone().add(span.clone().multiply(q));
                        if (flatDist(at, target.getLocation()) < 0.75 && f.grounded(target)) {
                            f.hit(target, 16); Damage.knock(target, at, 0.5, 0.3);
                        }
                    }
                }
            }
            case "sun_counter" -> {
                if (age % 3 == 0) w.spawnParticle(Particle.END_ROD, f.boss().getLocation().add(0, 2, 0), 8, 0.7, 1.2, 0.7, 0.02);
            }
            case "spear_combo", "war_combo", "war_onslaught" -> {
                int step = kind.equals("war_onslaught") ? 10 : 14;
                int swings = kind.equals("war_onslaught") ? 5 : 3;
                if (age % step == 4) { aim(); f.body().windup(1); }
                if (age % step == 0 && age / step < swings) {
                    face(); f.body().windup(0); strike(6.5, 0.85, num("damage", 15), false, false);
                }
                if (age > swings * step) { cancel(); return true; }
                return false;
            }
            case "flame_sweep", "war_cleave" -> {
                if (age == 1) f.body().windup(high ? 0.65f : 0.15f);
                if (age <= 24) {
                    double a = Math.atan2(aim.getZ(), aim.getX()) - 1.6 + age / 24.0 * 3.2;
                    Location hand = f.boss().getLocation().add(0, high ? 1.55 : 0.45, 0);
                    Location tip = hand.clone().add(Math.cos(a) * 7, 0, Math.sin(a) * 7);
                    if (props.isEmpty() && age == 1) addProp(hand, Material.SHROOMLIGHT);
                    if (!props.isEmpty()) WProps.beam(props.getFirst(), hand, tip, 0.2f);
                    for (LivingEntity target : f.targets()) {
                        Vector v = target.getLocation().toVector().subtract(hand.toVector()).setY(0);
                        Vector dir = new Vector(Math.cos(a), 0, Math.sin(a)); double along = v.dot(dir);
                        if (along < 0 || along > 7 || v.subtract(dir.multiply(along)).length() > 0.9) continue;
                        if (high && target instanceof Player p && p.isSneaking() || !high && !f.grounded(target)) continue;
                        if (Math.abs(target.getLocation().getY() - f.floorAt(hand)) > 2.5 || !hits.add(target.getUniqueId())) continue;
                        f.hit(target, num("damage", 24)); target.setFireTicks(60);
                    }
                }
            }
            case "sun_throw" -> {
                double q = Math.min(1, age / 18.0);
                Location pos = age <= 18 ? start.clone().add(0, 1.2, 0).add(aim.clone().multiply(24 * q))
                        : end.clone().add(f.boss().getLocation().add(0, 1.2, 0).toVector().subtract(end.toVector()).multiply(Math.min(1, (age - 18) / 18.0)));
                thrown = pos;
                if (age == 19) hits.clear();
                if (!props.isEmpty()) WProps.beam(props.getFirst(), pos, pos.clone().add(aim.clone().multiply(3)), 0.2f);
                w.spawnParticle(Particle.END_ROD, pos, 3, 0.1, 0.1, 0.1, 0.02);
                for (LivingEntity target : f.targets()) if (target.getLocation().add(0, 1, 0).distanceSquared(pos) < 5 && hits.add(target.getUniqueId())) f.hit(target, num("damage", 22));
                if (age >= 36) { cancel(); return true; }
            }
            case "solar_dash", "war_charge" -> {
                if (age % 4 == 0) for (Location at : trail) {
                    w.spawnParticle(Particle.SMALL_FLAME, at, 3, 0.3, 0.15, 0.3, 0.02);
                    if (age % 16 == 0) for (LivingEntity target : f.targets()) if (target.getLocation().distanceSquared(at) < 1.6) {
                        f.hit(target, 5); target.setFireTicks(40);
                    }
                }
            }
            case "solar_slam", "last_light" -> {
                int landing = kind.equals("last_light") ? 90 : 28;
                if (kind.equals("last_light") && age > 10 && age < 75 && age % 20 == 0) volley();
                volleyTick();
                if (age == landing) {
                    f.move(null); f.boss().teleport(end);
                    WFx.ring(w, end.clone().add(0, 0.2, 0), 7, hot, 40);
                    w.spawnParticle(Particle.FLASH, end, 1, 0, 0, 0, 0, f.color, true);
                    WFx.sound(end, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.7f);
                    for (LivingEntity target : f.targets()) if (flatDist(target.getLocation(), end) < 7 && f.grounded(target)) {
                        f.hit(target, num("damage", 26)); Damage.knock(target, end, 1.2, 0.6);
                    }
                }
            }
            default -> { }
        }
        if (age >= duration) { cancel(); return true; }
        return false;
    }

    private void volley() {
        Location from = f.boss().getLocation().add(0, 2, 0);
        // A locked target gets a 12-tick travel tell, then the spear arrives at the marked point.
        for (LivingEntity target : f.targets()) {
            Location at = target.getLocation();
            BlockDisplay d = WProps.block(f, from, Material.SHROOMLIGHT, 0.25f);
            if (d != null) props.add(d);
            volleys.add(new Volley(from.clone(), at, d));
            WFx.line(w, from, at, Particle.END_ROD, null, 1.6);
        }
    }

    private void volleyTick() {
        for (var it = volleys.iterator(); it.hasNext();) {
            Volley shot = it.next();
            shot.age++;
            Location at = shot.from.clone().add(shot.to.toVector().subtract(shot.from.toVector()).multiply(Math.min(1, shot.age / 12.0)));
            Vector direction = shot.to.toVector().subtract(shot.from.toVector());
            if (direction.lengthSquared() > 0.01 && shot.display != null) WProps.beam(shot.display, at, at.clone().add(direction.normalize().multiply(2)), 0.18f);
            if (shot.age % 2 == 0) w.spawnParticle(Particle.END_ROD, at, 2, 0.1, 0.1, 0.1, 0.02);
            if (shot.age < 12) continue;
            for (LivingEntity victim : f.targets()) if (victim.getLocation().distanceSquared(shot.to) < 4) f.hit(victim, num("damage", 20) * 0.7);
            w.spawnParticle(Particle.FLAME, shot.to, 6, 0.3, 0.2, 0.3, 0.03);
            if (shot.display != null) { f.untrack(shot.display); props.remove(shot.display); }
            it.remove();
        }
    }

    @Override void cancel() {
        for (BlockDisplay d : props) f.untrack(d); props.clear();
        f.move(null); f.counter(0); f.body().windup(0);
        f.body().weaponAway(false);
    }

    private void strike(double range, double dot, double damage, boolean jump, boolean duck) {
        Location from = f.boss().getLocation();
        for (LivingEntity target : f.targets()) {
            Vector to = target.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (to.lengthSquared() > range * range || Math.abs(target.getLocation().getY() - from.getY()) > 3) continue;
            if (to.lengthSquared() > 0.01 && to.normalize().dot(aim) < dot) continue;
            if (jump && !f.grounded(target) || duck && target instanceof Player p && p.isSneaking()) continue;
            f.hit(target, damage); Damage.knock(target, from, kind.equals("shield_bash") ? 1.6 : 0.35, 0.25);
        }
        WFx.sound(from, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 2f, 0.8f);
        w.spawnParticle(Particle.SWEEP_ATTACK, from.clone().add(aim.clone().multiply(2)).add(0, 1.2, 0), 2, 0.25, 0.1, 0.25, 0);
    }
}
