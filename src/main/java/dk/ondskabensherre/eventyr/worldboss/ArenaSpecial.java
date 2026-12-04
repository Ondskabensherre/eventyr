package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Later-phase set-piece strikes: cracking roots, a turning storm cross, a travelling fault and the eclipse beam. */
final class ArenaSpecial extends Attacks.Cast {
    private final Location origin;
    private final double angle, radius;
    private final List<BlockDisplay> beams = new ArrayList<>();
    private final Map<UUID, Integer> hit = new HashMap<>();
    private final String kind;
    private final int duration;

    ArenaSpecial(WorldBossFight f, WorldBossDef.AttackDef d) {
        super(f, d);
        kind = d.id;
        origin = bossFloor();
        LivingEntity target = f.randomTarget();
        Vector aim = target == null ? new Vector(1, 0, 0) : flat(target.getLocation().toVector().subtract(origin.toVector()));
        angle = Math.atan2(aim.getZ(), aim.getX());
        radius = Math.min(f.ground.radius() * 1.7, num("range", 28));
        duration = (int) num("duration", 72);
        f.root(tele + duration + 2);
        f.hint(kind, switch (kind) {
            case "sky_rend" -> "Three root fissures rupture in sequence. Move out of the green cracks!";
            case "storm_cross" -> "The storm cross turns slowly. Stay between its arms!";
            case "molten_fault" -> "A molten fault races forward. Sidestep the glowing seam!";
            default -> "The black sun sweeps an eclipse beam around the arena. Jump over it!";
        });
    }

    @Override void telegraph(double p) {
        if (t % 3 != 0) return;
        int n = kind.equals("sky_rend") ? 3 : kind.equals("storm_cross") ? 4 : 1;
        for (int i = 0; i < n; i++) {
            double a = angle + (kind.equals("sky_rend") ? (i - 1) * 0.55 : i * Math.PI / 2);
            Location end = endpoint(a, radius, 0.12);
            WFx.line(w, origin, end, Particle.DUST, edge(p), 1.6);
        }
    }

    private Location endpoint(double a, double r, double y) { return origin.clone().add(Math.cos(a) * r, y, Math.sin(a) * r); }

    @Override boolean resolve() {
        Material material = switch (kind) {
            case "sky_rend" -> Material.VERDANT_FROGLIGHT;
            case "storm_cross" -> Material.SEA_LANTERN;
            case "molten_fault" -> Material.MAGMA_BLOCK;
            default -> Material.CRYING_OBSIDIAN;
        };
        for (int i = 0; i < (kind.equals("storm_cross") ? 4 : 1); i++) {
            BlockDisplay d = WProps.block(f, origin, material, 0.2f);
            if (d != null) beams.add(d);
        }
        WFx.sound(origin, Sound.ENTITY_WARDEN_SONIC_BOOM, 2.5f, 0.6f);
        return false;
    }

    @Override boolean after(int age) {
        if (age >= duration) { cancel(); return true; }
        if (kind.equals("molten_fault")) {
            double d = radius * age / duration;
            Location at = endpoint(angle, d, 0.1); at.setY(f.floorAt(at) + 0.1);
            if (!beams.isEmpty()) WProps.beam(beams.getFirst(), at, at.clone().add(0, 3.8, 0), 0.7f);
            if (age % 3 == 0) w.spawnParticle(Particle.FLAME, at.clone().add(0, 1, 0), 12, 0.6, 1, 0.6, 0.05);
            for (LivingEntity target : f.targets()) if (flatDist(target.getLocation(), at) < 2.5 && Math.abs(target.getLocation().getY() - at.getY()) < 4)
                strike(target, age, at, false);
        } else {
            int n = kind.equals("storm_cross") ? 4 : 1;
            for (int i = 0; i < n; i++) {
                double a = angle + (kind.equals("sky_rend") ? (Math.min(2, age / 20) - 1) * 0.55 : age * 0.028 + i * Math.PI / 2);
                Location from = origin.clone().add(0, kind.equals("storm_cross") ? 1.1 : 0.3, 0);
                Location to = endpoint(a, radius, from.getY() - origin.getY());
                if (i < beams.size()) WProps.beam(beams.get(i), from, to, kind.equals("sky_rend") ? 0.5f : 0.24f);
                if (age % 3 == 0) WFx.line(w, from, to, Particle.DUST, hot, 2);
                Vector dir = flat(to.toVector().subtract(from.toVector()));
                for (LivingEntity target : f.targets()) {
                    Vector v = target.getLocation().toVector().subtract(origin.toVector()).setY(0);
                    double along = v.dot(dir);
                    if (along < 0 || along > radius || v.subtract(dir.clone().multiply(along)).length() > 0.8) continue;
                    boolean jumpable = !kind.equals("storm_cross");
                    if (jumpable && !f.grounded(target) || Math.abs(target.getLocation().getY() - from.getY()) > 3) continue;
                    strike(target, age, origin, jumpable);
                }
            }
        }
        return false;
    }

    private void strike(LivingEntity target, int age, Location at, boolean knock) {
        if (age - hit.getOrDefault(target.getUniqueId(), -100) < 20) return;
        hit.put(target.getUniqueId(), age);
        f.hit(target, num("damage", 22));
        if (knock) Damage.knock(target, at, 0.5, 0.25);
        if (kind.equals("molten_fault")) target.setFireTicks(Math.max(60, target.getFireTicks()));
    }

    @Override void cancel() { for (BlockDisplay d : beams) f.untrack(d); beams.clear(); }
}
