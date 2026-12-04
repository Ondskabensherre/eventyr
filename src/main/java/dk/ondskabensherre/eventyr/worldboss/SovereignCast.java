package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Travel;
import org.bukkit.*;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import java.util.*;

/** Immutable warning geometry for the three sovereign encounters. Damage samples exactly what was drawn. */
class SovereignCast extends Attacks.Cast {
    private record Shape(Location center, Vector direction, double length, double width, double inner, double outer) {
        boolean contains(Location p) {
            double x = p.getX() - center.getX(), z = p.getZ() - center.getZ();
            if (length <= 0) { double d = Math.hypot(x, z); return d >= inner && d <= outer; }
            double along = x * direction.getX() + z * direction.getZ();
            return along >= 0 && along <= length && Math.abs(x * direction.getZ() - z * direction.getX()) <= width;
        }
    }
    private final List<Shape> shapes = new ArrayList<>();
    private final Location from, target;
    private final boolean wave, honey, grab, dive, conduct;
    private final Set<UUID> struck = new HashSet<>();

    SovereignCast(WorldBossFight f, WorldBossDef.AttackDef def) {
        this(f, def, f.sovereign() == null ? f.boss().getLocation() : f.sovereign().attackOrigin(), f.nearestTarget() == null ? f.ground.center() : f.nearestTarget().getLocation());
    }
    SovereignCast(WorldBossFight f, WorldBossDef.AttackDef def, Location origin, Location aim) {
        super(f, def); from = snap(origin); target = snap(aim);
        honey = def.id.equals("hive_honey"); grab = def.id.equals("storm_talon");
        dive = def.id.equals("hive_dive") || def.id.equals("storm_dive") || def.id.equals("galewing_rescue");
        wave = def.id.endsWith("wave"); conduct = def.id.equals("hive_conduct");
        Vector dir = flat(target.toVector().subtract(from.toVector()));
        switch (def.id) {
            case "hive_baton", "storm_strafe" -> {
                lane(from, dir, 22, 1.35);
                lane(from.clone().add(-dir.getZ()*5, 0, dir.getX()*5), dir, 22, 1.35);
                lane(from.clone().add(dir.getZ()*5, 0, -dir.getX()*5), dir, 22, 1.35);
            }
            case "hive_pincer" -> {
                lane(target.clone().add(-8, 0, -8), new Vector(1, 0, 1).normalize(), 22, 1.7);
                lane(target.clone().add(8, 0, -8), new Vector(-1, 0, 1).normalize(), 22, 1.7);
            }
            case "hive_honey", "ossuary_rain" -> {
                for (LivingEntity t : f.targets().stream().limit(honey ? 2 : 4).toList()) circle(snap(t.getLocation()), 0, honey ? 2.5 : 3);
            }
            case "hive_conduct" -> circle(from, 4, 7);
            case "hive_molt" -> circle(from, 2.5, 9);
            case "hive_storm" -> circle(f.ground.center(), 5, Math.min(22, f.ground.radius()-1));
            case "bone_sweep", "shrike_duel" -> { lane(from, dir, 10, 3); }
            case "bone_sixfold" -> {
                for (int side = -1; side <= 1; side++) lane(from, dir.clone().rotateAroundY(side*.48), 18, 1.8);
            }
            case "bone_forge" -> { circle(target, 0, 4); circle(from, 4, 8); }
            case "bone_collapse" -> { circle(from, 6, 12); circle(from, 15, 19); }
            case "dragon_breath" -> lane(from, dir, 26, 2.4);
            case "dragon_tail" -> circle(from.clone().subtract(dir.clone().multiply(5)), 0, 7);
            case "storm_split" -> {
                lane(f.ground.center().add(-20, 0, 0), new Vector(1, 0, 0), 40, 2);
                lane(f.ground.center().add(0, 0, -20), new Vector(0, 0, 1), 40, 2);
            }
            case "storm_chase" -> {
                circle(target, 0, 4); lane(from, dir, 20, 1.5);
            }
            default -> circle(dive || grab ? target : from, 0, dive ? 4.5 : 5);
        }
        f.root(tele + 18);
        f.hint(def.id, hint(def.id));
    }
    private void lane(Location p, Vector d, double length, double width) { shapes.add(new Shape(p.clone(), d.clone(), length, width, 0, 0)); }
    private void circle(Location p, double inner, double outer) { shapes.add(new Shape(p.clone(), new Vector(), 0, 0, inner, outer)); }
    private static String hint(String id) {
        return switch(id) {
            case "hive_honey" -> "Amber circles trap you. Move out; allies can hit the honey three times to free you!";
            case "hive_conduct" -> "Vespera is conducting a formation. Flank the drone shields and leave the gold ring!";
            case "hive_storm" -> "SWARM STORM - reach the calm five-block eye!";
            case "bone_sixfold" -> "Six arms forge three bone lanes. Stand between the white warnings!";
            case "bone_collapse" -> "The cathedral is falling! Use the gaps between the two bone rings!";
            case "dragon_breath" -> "Malakar unfolds into a dragon. Sidestep the long bone breath!";
            case "storm_talon" -> "Talons lock the blue circle - leave it before the lift!";
            case "storm_split" -> "The two partners cross the arena. Dodge the blue cross!";
            default -> "Leave the marked ground before the strike. Heavy attacks always give at least 1.7 seconds.";
        };
    }
    @Override void telegraph(double progress) {
        if (t % 4 != 0) return;
        var dust = edge(progress);
        for (Shape s : shapes) {
            if (s.length <= 0) {
                WFx.ring(w, s.center, s.outer, dust, 26);
                if (s.inner > 0) WFx.ring(w, s.center, s.inner, dust, 16);
            } else {
                Vector side = new Vector(-s.direction.getZ(), 0, s.direction.getX()).multiply(s.width);
                for (int sign : new int[]{-1, 1}) for (int i = 0; i <= 14; i++) {
                    Location p = s.center.clone().add(s.direction.clone().multiply(i * s.length / 14)).add(side.clone().multiply(sign));
                    w.spawnParticle(Particle.DUST, p, 1, dust);
                }
            }
        }
    }
    @Override boolean resolve() {
        if (f.sovereign() == null) return true;
        if (wave) { f.sovereign().wave(4); return true; }
        if (conduct) f.sovereign().conduct();
        if (def.id.equals("bone_forge")) f.sovereign().forgeBones(target);
        WFx.sound(target, f.def.id.equals("malakar") ? Sound.ENTITY_SKELETON_DEATH : Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.4f, .7f);
        for (LivingEntity victim : f.targets()) {
            Location at = victim.getLocation();
            if (Math.abs(at.getY() - from.getY()) > (dive || grab ? 10 : 5)) continue;
            if (shapes.stream().noneMatch(s -> s.contains(at)) || !f.boss().hasLineOfSight(victim)) continue;
            if (honey && victim instanceof Player player) f.sovereign().cocoon(player);
            f.hit(victim, num("damage", 26) * (f.sovereign().berserk() ? 1.15 : 1));
            struck.add(victim.getUniqueId());
            if (grab) {
                victim.setVelocity(new Vector(0, 1.1, 0));
                if (victim instanceof Player player) Travel.guardFall(player);
            } else Damage.knock(victim, dive ? target : from, .65, .25);
        }
        if (dive) {
            Location start = f.boss().getLocation(); long began = f.now();
            f.move(now -> {
                double u = Math.clamp((now - began) / 16d, 0, 1);
                Location pos = start.clone().add(target.toVector().subtract(start.toVector()).multiply(u));
                pos.add(0, Math.sin(u*Math.PI)*3, 0); return u >= 1 ? null : pos;
            });
        }
        for (Shape s : shapes) w.spawnParticle(Particle.CLOUD, s.center.clone().add(0, .5, 0), 12, 1, .5, 1, .03);
        return false;
    }
    @Override boolean after(int age) {
        if (grab && age == 24) for (LivingEntity victim : f.targets()) if (struck.contains(victim.getUniqueId())) victim.setVelocity(new Vector(0, -.4, 0));
        return age >= (grab ? 36 : 22);
    }
}
