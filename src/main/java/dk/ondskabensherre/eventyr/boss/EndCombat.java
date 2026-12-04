package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** One fight-owned End sequence. No tasks, props, terrain changes or pulls; cancel drops all remaining pulses. */
public final class EndCombat {
    private final LivingEntity source, dummy;
    private final Player shadowOwner;
    private final Location origin;
    private final Vector forward, right;
    private final EndPattern plan;
    private final double damage;
    private final Particle.DustOptions dust;
    private final Set<String> hit = new HashSet<>();
    private int age = -1;
    private java.util.function.Supplier<java.util.List<LivingEntity>> targets;
    private java.util.function.BiConsumer<LivingEntity, Double> strike;
    private final double scale;

    EndCombat(BossFight fight, MobAbility ability, LivingEntity target) {
        this(fight.boss, fight.dummy, fight.def.id, ability, target, null);
    }

    EndCombat(LivingEntity source, LivingEntity dummy, String bossId, MobAbility ability, LivingEntity target, Player owner) {
        this(source, dummy, bossId, ability, target.getLocation(), owner);
        if (target instanceof Player p) p.sendActionBar(net.kyori.adventure.text.Component.text(EndPattern.hint(ability.id)));
    }

    /** Same immutable warning/collision plan for world fighters and earned weapon signatures. */
    public EndCombat(LivingEntity source, String bossId, MobAbility ability, Location aim,
                     java.util.function.Supplier<java.util.List<LivingEntity>> targets,
                     java.util.function.BiConsumer<LivingEntity, Double> strike) {
        this(source, null, bossId, ability, aim, null);
        this.targets = targets;
        this.strike = strike;
    }

    private EndCombat(LivingEntity source, LivingEntity dummy, String bossId, MobAbility ability, Location aim, Player owner) {
        this.source = source;
        this.dummy = dummy;
        shadowOwner = owner;
        origin = source.getLocation().clone();
        forward = aim.toVector().subtract(origin.toVector()).setY(0);
        if (forward.lengthSquared() < .001) forward.setZ(1);
        forward.normalize();
        right = new Vector(forward.getZ(), 0, -forward.getX());
        scale = Math.max(.25, Math.min(1, ability.num("scale", 1)));
        Vector offset = aim.toVector().subtract(origin.toVector()).multiply(1 / scale);
        plan = EndPattern.of(ability.id, offset.dot(right), offset.dot(forward));
        damage = Math.max(0, Math.min(40, ability.num("damage", 22)));
        int rgb = switch (bossId) {
            case "bellhart" -> 0xC3D58C;
            case "cinderferryman" -> 0xFFC26B;
            case "palimpsest" -> 0x7BE3CF;
            case "thalassar", "tideglass_lance" -> 0x79DCCB;
            case "aeralith", "cloudpiercer" -> 0xADA2FF;
            case "vaelith", "orivane" -> 0xB68AFF;
            case "vorun", "caelith", "nereth" -> 0x75CFFF;
            case "alderkain", "brannoc" -> 0x92BF68;
            case "ferravoss", "mordrath" -> 0xF6AD60;
            default -> 0xEC9FDC;
        };
        dust = new Particle.DustOptions(Color.fromRGB(rgb), 1.2f);
        dk.ondskabensherre.eventyr.mob.MobModule.face(source, aim);
    }

    public void warning() { draw(-1); }
    public void release() { age = 0; }
    int duration() { return plan.duration; }

    public boolean valid() {
        return source.isValid() && !source.isDead() && source.getWorld() == origin.getWorld()
                && !MythicControl.disabled(source) && (shadowOwner == null || shadowOwner.isOnline()
                && !shadowOwner.isDead() && shadowOwner.getWorld() == origin.getWorld());
    }

    public boolean tick() {
        if (age < 0) return true;
        LivingEntity boss = source;
        if (!valid()) return false;
        if (age % 3 == 0) draw(age);
        for (int i = 0; i < plan.pulses.size(); i++) {
            EndPattern.Pulse pulse = plan.pulses.get(i);
            if (!pulse.live(age)) continue;
            if (age == pulse.at()) {
                origin.getWorld().playSound(point(pulse.x(), pulse.z()), Sound.BLOCK_AMETHYST_BLOCK_RESONATE,
                        SoundCategory.HOSTILE, 1.2f, .7f + i * .12f);
                origin.getWorld().spawnParticle(Particle.END_ROD, point(pulse.x(), pulse.z()).add(0, 1, 0), 5, .3, .4, .3, .03);
            }
            for (LivingEntity target : targets == null ? Targets.near(shadowOwner == null ? boss : shadowOwner, origin, 24) : targets.get()) {
                if (targets == null && shadowOwner == null && !(target instanceof Player) && target != dummy) continue;
                Vector off = target.getLocation().toVector().subtract(origin.toVector()).multiply(1 / scale);
                if (!pulse.contains(off.dot(right), off.getY(), off.dot(forward), age, target.getWidth())) continue;
                // Several overlapping circles or rails in one beat count as a single strike.
                String key = pulse.at() + ":" + target.getUniqueId();
                if (hit.contains(key) || !boss.hasLineOfSight(target)) continue;
                hit.add(key);
                if (strike == null) Damage.deal(boss, target, damage);
                else strike.accept(target, damage);
            }
        }
        return age++ < plan.duration;
    }

    private Location point(double x, double z) {
        return origin.clone().add(right.clone().multiply(x * scale)).add(forward.clone().multiply(z * scale)).add(0, .12, 0);
    }

    private void dot(double x, double z) {
        origin.getWorld().spawnParticle(Particle.DUST, point(x, z), 1, 0, 0, 0, 0, dust);
    }

    private void draw(int now) {
        // At most 144 dust points per update. Delayed echoes appear only after the previous beat has fired.
        int drawn = 0;
        for (EndPattern.Pulse p : plan.pulses) {
            if (drawn >= 6 || now < 0 && p.at() > 0 || now >= 0 && (now > p.at() + (p.shape() == EndPattern.Shape.WAVE ? 18 : 4)
                    || p.at() > now + 34)) continue;
            drawn++;
            if (p.shape() == EndPattern.Shape.LANE) {
                for (int k = 0; k < 12; k++) for (int s : new int[]{-1, 1}) {
                    double z = p.outer() * k / 11, x = p.width() * s;
                    dot(p.x() + x * Math.cos(p.angle()) + z * Math.sin(p.angle()),
                            p.z() - x * Math.sin(p.angle()) + z * Math.cos(p.angle()));
                }
            } else if (p.shape() == EndPattern.Shape.CONE) {
                for (int k = 0; k < 16; k++) {
                    double a = -p.width() + p.width() * 2 * k / 15;
                    dot(Math.sin(a + p.angle()) * p.outer(), Math.cos(a + p.angle()) * p.outer());
                }
                for (int s : new int[]{-1, 1}) for (int k = 1; k <= 4; k++)
                    dot(Math.sin(s * p.width() + p.angle()) * p.outer() * k / 4, Math.cos(s * p.width() + p.angle()) * p.outer() * k / 4);
            } else {
                double radius = p.shape() == EndPattern.Shape.WAVE && now >= p.at() ? p.waveRadius(now) : p.outer();
                int rings = p.shape() == EndPattern.Shape.ANNULUS ? 2 : 1;
                for (int j = 0; j < rings; j++) for (int k = 0; k < 24 / rings; k++) {
                    double a = Math.PI * 2 * k / (24 / rings), r = j == 1 ? p.inner() : radius;
                    dot(p.x() + Math.cos(a) * r, p.z() + Math.sin(a) * r);
                }
            }
        }
    }
}
