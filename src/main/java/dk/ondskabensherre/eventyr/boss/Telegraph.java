package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.MobAbility;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Set;

/**
 * The warning before a boss attack lands: a shape on the ground (ring around the boss, ring under the target, a lane
 * along the attack line, a tether to the target, or an aura) that fills up over telegraph_ticks, with a wind-up
 * sound and a rising tick. Line attacks lock their direction for the last 40 % so a sidestep dodges them.
 */
final class Telegraph {

    enum Kind { SELF, TARGET, LINE, TRACK, BUFF }

    private static final Set<String> SELF = Set.of("shockwave", "ground_slam", "whirlwind", "frost_nova", "fire_ring", "blood_nova",
            "quake", "vortex", "timestop", "repel", "polarity_swap", "magnet");
    private static final Set<String> TARGET = Set.of("meteor", "holy_smite", "call_lightning", "arrow_rain", "black_hole",
            "poison_cloud", "web_trap");
    private static final Set<String> LINE = Set.of("piercing_beam", "slash_wave", "sonic_blast", "tsunami", "earth_spikes",
            "charge", "dash", "ice_shards", "fireball", "arrow_volley");
    private static final Set<String> BUFF = Set.of("summon_minions", "summon", "shield", "invisibility", "heal", "heal_pulse",
            "blink", "teleport_behind", "leap", "enrage", "berserk", "effect");

    static Kind kind(String id) {
        if ("ascended_convergence".equals(id)) return Kind.SELF;
        if (EndPattern.handles(id)) return Kind.BUFF;
        if (SELF.contains(id)) return Kind.SELF;
        if (TARGET.contains(id)) return Kind.TARGET;
        if (LINE.contains(id) || id.startsWith("nether_")) return Kind.LINE;
        if (BUFF.contains(id)) return Kind.BUFF;
        return Kind.TRACK;
    }

    /** Radius of a self-centered attack (used for the ring and to decide whether the target is in reach). */
    static double selfRadius(MobAbility a) {
        double def = switch (a.id) {
            case "whirlwind" -> 3.5;
            case "ground_slam" -> 5;
            case "quake" -> 12;
            case "vortex", "timestop", "polarity_swap" -> 10;
            case "magnet" -> 8;
            default -> 6;
        };
        return a.num("radius", def);
    }

    final MobAbility ability;
    final Kind kind;
    final LivingEntity target;
    final List<Location> points;
    private final int total;
    private final Color color;
    private final double radius, range, width;
    private int left;
    private Location mark;
    private Vector dir;
    private boolean locked;
    private dk.ondskabensherre.eventyr.mythic.CombatFx.Cue cue;

    Telegraph(LivingEntity boss, MobAbility a, LivingEntity target, int ticks, Color color, List<Location> points) {
        this(boss, a, target, ticks, color, points, 0);
    }

    Telegraph(LivingEntity boss, MobAbility a, LivingEntity target, int ticks, Color color, List<Location> points, int available) {
        this.ability = a;
        this.kind = kind(a.id);
        this.target = target;
        this.points = points;
        this.total = Math.max(1, ticks);
        this.left = this.total;
        this.color = color;
        this.radius = switch (kind) {
            case SELF -> selfRadius(a);
            case TARGET -> switch (a.id) {
                case "meteor" -> a.num("radius", 4) * 2.0;
                case "call_lightning" -> 4;
                case "web_trap" -> a.num("radius", 2) + 1;
                case "black_hole" -> a.num("radius", 9) * 0.6;
                default -> a.num("radius", 4);
            };
            default -> 1.5;
        };
        this.range = a.num("range", a.num("distance", 20));
        this.width = a.id.equals("tsunami") ? a.num("width", 9) / 2 : a.num("width", 1.2);
        aim(boss);
        sound(boss, true);
        if (dk.ondskabensherre.eventyr.mythic.CombatFx.POLISHED.contains(a.id))
            cue = new dk.ondskabensherre.eventyr.mythic.CombatFx.Cue(boss.getLocation(), color.asRGB(), available, a.id);
    }

    boolean done() {
        return left <= 0;
    }

    void tick(LivingEntity boss) {
        left--;
        if (kind == Kind.LINE && !locked && left <= total * 0.4) locked = true;
        if (kind == Kind.TARGET && left <= 8) locked = true;
        if (!locked) aim(boss);
        if (left % 10 == 0 && left > 0) sound(boss, false);
        if (left % 2 == 0) {
            draw(boss);
            if (cue != null) cue.draw(kind == Kind.TARGET ? mark : boss.getLocation(), dir, Math.min(range, 16),
                    kind == Kind.LINE ? width : Math.min(radius, 6), 1.0 - left / (double) total, kind == Kind.LINE);
        }
    }

    void close(LivingEntity boss, boolean impact) {
        if (cue == null) return;
        if (impact) cue.impact(kind == Kind.TARGET ? mark : boss.getLocation());
        else cue.close();
    }

    int displays() { return cue == null ? 0 : cue.displays(); }

    /** The locked aim point of a line attack (the boss turns toward it before firing). */
    Location lockedPoint(LivingEntity boss) {
        return boss.getEyeLocation().add(dir.clone().multiply(Math.max(4, range)));
    }

    /** True if {@code t} still stands in the locked lane of a line attack. */
    boolean inLane(LivingEntity boss, LivingEntity t) {
        if (t == null || !t.isValid() || t.getWorld() != boss.getWorld()) return false;
        Vector to = t.getLocation().toVector().subtract(boss.getLocation().toVector());
        Vector flat = dir.clone().setY(0);
        if (flat.lengthSquared() < 1e-6) return true;
        flat.normalize();
        to.setY(0);
        double along = to.dot(flat);
        if (along < -1 || along > range + 2) return false;
        return to.subtract(flat.multiply(along)).length() <= width + t.getWidth();
    }

    private void aim(LivingEntity boss) {
        if (target == null || !target.isValid() || target.getWorld() != boss.getWorld()) {
            if (dir == null) dir = boss.getLocation().getDirection();
            if (mark == null) mark = boss.getLocation();
            return;
        }
        mark = target.getLocation();
        Vector d = target.getLocation().add(0, target.getHeight() / 2, 0).toVector().subtract(boss.getEyeLocation().toVector());
        dir = d.lengthSquared() < 1e-4 ? boss.getLocation().getDirection() : d.normalize();
    }

    private void draw(LivingEntity boss) {
        if (EndPattern.handles(ability.id)) return; // EndCombat draws the exact fixed collision shapes.
        World w = boss.getWorld();
        double progress = 1.0 - (double) left / total;
        boolean hot = left <= 6;
        Particle.DustOptions dust = new Particle.DustOptions(hot ? Color.WHITE : color, hot ? 2.0f : 1.6f);
        Particle.DustOptions fill = new Particle.DustOptions(color, 1.2f);
        switch (kind) {
            case SELF -> {
                Location c = boss.getLocation().add(0, 0.2, 0);
                ring(w, c, radius, dust);
                ring(w, c, Math.max(0.6, radius * progress), fill);
            }
            case TARGET -> {
                Location c = mark.clone().add(0, 0.2, 0);
                ring(w, c, radius, dust);
                ring(w, c, Math.max(0.5, radius * progress), fill);
                for (int i = 0; i < 4; i++) w.spawnParticle(Particle.END_ROD, c.clone().add(0, 0.6 + i * 0.9, 0), 1, 0, 0, 0, 0);
            }
            case LINE -> {
                Vector flat = dir.clone().setY(0);
                if (flat.lengthSquared() < 1e-6) flat = boss.getLocation().getDirection().setY(0);
                flat.normalize();
                Vector side = new Vector(-flat.getZ(), 0, flat.getX()).multiply(width);
                Location start = boss.getLocation().add(0, 0.2, 0);
                double len = Math.min(range, 40);
                for (double s = 1; s <= len; s += 1.0) {
                    Location p = start.clone().add(flat.clone().multiply(s));
                    w.spawnParticle(Particle.DUST, p.clone().add(side), 1, 0, 0, 0, 0, dust);
                    w.spawnParticle(Particle.DUST, p.clone().subtract(side), 1, 0, 0, 0, 0, dust);
                    if (s <= len * progress) w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, fill);
                }
            }
            case TRACK -> {
                if (target != null && target.isValid() && target.getWorld() == w) {
                    Location from = boss.getEyeLocation();
                    Vector d = target.getLocation().add(0, target.getHeight() / 2, 0).toVector().subtract(from.toVector());
                    double len = Math.min(d.length(), 40);
                    d.normalize();
                    for (double s = 1; s < len; s += 1.4) w.spawnParticle(Particle.DUST, from.clone().add(d.clone().multiply(s)), 1, 0, 0, 0, 0, fill);
                }
                aura(w, boss, progress, dust);
            }
            case BUFF -> {
                aura(w, boss, progress, dust);
                if (points != null) for (Location p : points) {
                    ring(w, p.clone().add(0, 0.15, 0), 0.9, dust);
                    w.spawnParticle(Particle.REVERSE_PORTAL, p.clone().add(0, 0.5, 0), 4, 0.3, 0.4, 0.3, 0.02);
                }
            }
        }
    }

    private static void aura(World w, LivingEntity boss, double progress, Particle.DustOptions dust) {
        Location c = boss.getLocation();
        double r = Math.max(1, boss.getWidth() * 0.7);
        double h = boss.getHeight();
        for (int i = 0; i < 8; i++) {
            double a = progress * Math.PI * 4 + i * Math.PI / 4;
            w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(a) * r, h * ((i + progress * 8) % 8) / 8, Math.sin(a) * r), 1, 0, 0, 0, 0, dust);
        }
    }

    static void ring(World w, Location c, double r, Particle.DustOptions dust) {
        int n = (int) Math.max(12, Math.min(60, 2 * Math.PI * r / 0.7));
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, dust);
        }
    }

    private void sound(LivingEntity boss, boolean start) {
        Location at = boss.getLocation();
        World w = boss.getWorld();
        if (!start) {
            float pitch = (float) (0.8 + 1.2 * (1.0 - (double) left / total));
            w.playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.HOSTILE, 1.4f, pitch);
            return;
        }
        Sound s = switch (kind) {
            case SELF -> Sound.BLOCK_BEACON_POWER_SELECT;
            case TARGET -> Sound.BLOCK_RESPAWN_ANCHOR_CHARGE;
            case LINE -> ability.id.equals("sonic_blast") ? Sound.ENTITY_WARDEN_SONIC_CHARGE : Sound.ENTITY_EVOKER_PREPARE_ATTACK;
            case TRACK -> Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR;
            case BUFF -> Sound.ENTITY_EVOKER_PREPARE_SUMMON;
        };
        w.playSound(at, s, SoundCategory.HOSTILE, 2.0f, kind == Kind.SELF ? 0.6f : 0.9f);
        if (kind == Kind.TARGET && mark != null) w.playSound(mark, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.HOSTILE, 1.0f, 1.6f);
    }
}
