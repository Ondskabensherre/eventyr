package dk.ondskabensherre.eventyr.immortal;

import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Axiom's everyday moves (v2 "Starfall"): Starcut (left-click, every third heavy hit calls a Falling Star),
 * Prism Lance (right-click), Fold (Sneak + right-click) and Starfall Lattice (F). Every number comes from the
 * axiom_ascension signature params (see {@link ImmortalModule#num}); the visuals live in {@link Sky}.
 */
final class AxiomMoves {
    private AxiomMoves() {}

    private static double num(String k, double fb) {
        return ImmortalModule.num(k, fb);
    }

    // ------------------------------------------------------------------ prism slash

    private static int slashColour;

    /**
     * Starcut: a seven-colour arc in front of the holder, drawn over 3 ticks. A connected heavy hit adds a real
     * emissive crescent (Sky "slash" model, tinted the next prism colour) that sweeps 60 degrees through the arc and
     * flares out.
     */
    static void slash(Player p, boolean connect) {
        Location eye = p.getEyeLocation().subtract(0, 0.3, 0);
        Vector f = eye.getDirection().normalize();
        Vector r = Fx.right(eye);
        Vector u = r.clone().crossProduct(f).normalize();
        double tilt = Math.toRadians(Math.random() < 0.5 ? 25 : -25);
        Vector side = r.clone().multiply(Math.cos(tilt)).add(u.clone().multiply(Math.sin(tilt)));
        int points = connect ? 21 : 14;
        double radius = 2.4;
        World w = p.getWorld();
        Fx.start(age -> {
            if (!w.equals(p.getWorld())) return false;
            for (int i = age * 7; i < Math.min(points, (age + 1) * 7); i++) {
                double a = Math.toRadians(-70 + 140.0 * i / (points - 1));
                Location l = eye.clone().add(f.clone().multiply(Math.cos(a) * radius)).add(side.clone().multiply(Math.sin(a) * radius));
                Fx.dust(l, Fx.prism(i * 7 / points), connect ? 1.4f : 0.8f, 1, 0.02);
                if (connect && i % 3 == 0) Fx.fx(Particle.END_ROD, l, 1, 0.02, 0.01);
            }
            return (age + 1) * 7 < points;
        });
        Fx.sound(p.getLocation(), connect ? Sound.ENTITY_PLAYER_ATTACK_SWEEP : Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.8f, 1.5f);
        if (!connect) return;
        Fx.sound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_HIT, 1f, 1.4f);
        if (!Fx.room(1)) return;
        int col = Fx.prism(slashColour++);
        Vector normal = side.clone().crossProduct(f).normalize();
        ItemDisplay d = Sky.prop(eye, "slash", col, false, 3f);
        float size = (float) (radius * 2 / 0.8);   // the crescent sits at 0.8 of the model's half-size
        Vector3f none = new Vector3f();
        Fx.start(age -> {
            if (!d.isValid()) return false;
            double sweep = age == 1 ? -32 : age == 3 ? 28 : Double.NaN;
            if (!Double.isNaN(sweep)) {
                Vector fw = f.clone().rotateAroundAxis(normal, Math.toRadians(sweep));
                float s = age == 1 ? size * 0.85f : size;
                Fx.shape(d, none, Sky.basis(fw, normal), new Vector3f(s, 1, s), 2);
            }
            if (age == 6) {
                Fx.shape(d, none, Sky.basis(f.clone().rotateAroundAxis(normal, Math.toRadians(40)), normal),
                        new Vector3f(size * 1.12f, 1, size * 1.12f), 3);
            }
            if (age >= 9) {
                Fx.remove(d);
                return false;
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ Falling Star (every third heavy hit)

    /** A star drops out of the sky onto {@code victim} (following it) and bursts in seven colours. */
    static void fallingStar(Player p, LivingEntity victim) {
        double dmg = num("melee_star_damage", 90), radius = num("melee_star_radius", 2.5);
        Vector slant = Fx.flat(p.getLocation().getDirection()).multiply(-1).rotateAroundY(Math.toRadians(35));
        Location aim = Fx.center(victim);
        Location from = Sky.skyPoint(aim, slant, 22);
        Fx.Cast cast = new Fx.Cast(p, false);
        Fx.sound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 2f);
        Sky.star(from, () -> victim.isValid() && victim.getWorld().equals(from.getWorld()) ? Fx.center(victim) : null,
                8, 1.7f, -1, at -> {
                    Sky.starLanding(at, 0.9f, true);
                    Sky.scorch(Fx.ground(at.clone().add(0, 0.5, 0), 4), 3.2f, 40);
                    for (LivingEntity t : Targets.near(p, at, radius + 1)) {
                        if (Fx.center(t).distance(at) > radius + t.getWidth() / 2) continue;
                        cast.hit(t, dmg);
                        Fx.push(t, new Vector(0, 0.35, 0));
                    }
                    Fx.quake(at, 6, 1);
                });
    }

    // ------------------------------------------------------------------ beams

    /** A glowing bar from {@code a} to {@code b} that snaps in, holds {@code life} ticks and thins away. */
    static BlockDisplay beam(Location a, Location b, float thick, Material m, int glow, int life) {
        BlockDisplay d = Fx.block(a, m, 0.01f, 0.01f, 0.01f, glow);
        d.setViewRange(6f);
        Fx.stretch(d, a, b, thick * 0.3f, 0);
        Fx.later(1, () -> Fx.stretch(d, a, b, thick, 2));
        Fx.later(life, () -> Fx.stretch(d, a, b, 0.01f, 4));
        Fx.later(life + 5, () -> Fx.remove(d));
        return d;
    }

    // ------------------------------------------------------------------ Prism Lance

    /** White light leaves the staff, splits at a point ahead into seven colours and each colour finds its own foe. */
    static void lance(Player p) {
        double range = num("lance_range", 32), dmg = num("lance_damage", 40), chainDmg = num("lance_chain_damage", 20);
        double chainRange = num("lance_chain_range", 8);
        int count = (int) num("lance_beams", 7);
        Fx.Cast cast = new Fx.Cast(p, false);
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location from = Fx.hand(p).add(dir.clone().multiply(0.6)).add(0, 0.4, 0);
        Location split = Fx.reach(from, dir, 4);
        List<LivingEntity> foes = new ArrayList<>();
        for (LivingEntity e : Targets.near(p, eye, range)) {
            Vector to = Fx.center(e).toVector().subtract(eye.toVector());
            if (to.lengthSquared() > 1e-4 && to.normalize().dot(dir) > 0.15 && p.hasLineOfSight(e)) foes.add(e);
            if (foes.size() >= count) break;
        }
        // the white trunk: a white-hot core inside a glow that already frays into colour, a starburst where it splits
        Sky.flashBeam(from, split, "beam_core", -1, 0.16f, 5);
        Sky.flashBeam(from, split, "beam_prism", -1, 0.55f, 5);
        Sky.flare(split, -1, 1.9f, 6);
        Sky.flare(from, -1, 0.7f, 3);
        Fx.fx(Particle.END_ROD, split, 10, 0.1, 0.12);
        Fx.sound(from, Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 2f);
        Fx.sound(from, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1f, 1.6f);
        Set<LivingEntity> struck = new HashSet<>(foes);
        for (int i = 0; i < count; i++) {
            int col = Fx.prism(i);
            LivingEntity t = i < foes.size() ? foes.get(i) : null;
            int delay = 1 + i / 2;
            int idx = i;
            Fx.later(delay, () -> {
                if (!p.isOnline()) return;
                Location end;
                if (t != null && t.isValid()) {
                    end = Fx.center(t);
                } else {
                    Vector fan = dir.clone().rotateAroundY(Math.toRadians((idx - (count - 1) / 2.0) * 9));
                    end = Fx.reach(split, fan, range * 0.6);
                }
                Sky.flashBeam(split, end, "beam_glow", col, 0.42f, 4);
                Fx.line(split, end, 2.0, l -> Fx.dust(l, col, 0.9f, 1, 0));
                Fx.sound(end, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 0.9f + idx * 0.15f);
                if (t == null || !t.isValid()) return;
                cast.hit(t, dmg);
                Sky.flare(end, col, 1.5f, 4);
                Fx.dust(end, col, 2f, 8, 0.4);
                Fx.fx(Particle.END_ROD, end, 5, 0.2, 0.1);
                Fx.later(3, () -> {
                    if (!p.isOnline() || !t.isValid()) return;
                    LivingEntity next = null;
                    for (LivingEntity o : Targets.near(p, Fx.center(t), chainRange)) {
                        if (!struck.contains(o)) { next = o; break; }
                    }
                    if (next == null) return;
                    struck.add(next);
                    Location a = Fx.center(t), b = Fx.center(next);
                    if (Fx.room(1)) Sky.flashBeam(a, b, "beam_glow", col, 0.24f, 3);
                    Fx.line(a, b, 1.2, l -> Fx.dust(l, col, 0.7f, 1, 0));
                    cast.hit(next, chainDmg);
                    Sky.flare(b, col, 0.9f, 3);
                    Fx.fx(Particle.ELECTRIC_SPARK, b, 8, 0.3, 0.1);
                    Fx.sound(b, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, 1.8f);
                });
            });
        }
        p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.15)));
    }

    // ------------------------------------------------------------------ Fold

    /**
     * A safe place to stand near {@code l}: two free blocks over solid ground. From open air it only searches down;
     * it climbs only out of ground (climbing from air could land inside a sealed room above).
     */
    static Location safe(Location l) {
        Block b = l.getBlock();
        int sign = b.isPassable() ? -1 : 1;
        for (int dy = 0; dy <= 6; dy++) {
            Block f = b.getRelative(0, dy * sign, 0);
            if (f.isPassable() && f.getRelative(0, 1, 0).isPassable() && !f.isLiquid() && !f.getRelative(0, -1, 0).isPassable()) {
                Location out = f.getLocation().add(0.5, 0, 0.5);
                out.setYaw(l.getYaw());
                out.setPitch(l.getPitch());
                return out;
            }
        }
        return null;
    }

    /** Space folds: hypercube gates open at both ends, the holder steps through, the fold cuts everything between. */
    static boolean fold(Player p, Prism prism) {
        double dist = num("fold_distance", 30), dmg = num("fold_damage", 120), radius = num("fold_radius", 2.5);
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        dir.setY(Math.max(-0.45, Math.min(0.45, dir.getY()))).normalize();
        Location free = Fx.reach(eye, dir, dist);
        Location dest = null;
        double len = free.distance(eye);
        for (double back = 0; back < len - 2 && dest == null; back += 1) {
            Location probe = eye.clone().add(dir.clone().multiply(len - back)).subtract(0, 1.2, 0);
            probe.setYaw(eye.getYaw());
            probe.setPitch(eye.getPitch());
            dest = safe(probe);
        }
        if (dest == null || dest.distance(p.getLocation()) < 3) {
            p.sendActionBar(net.kyori.adventure.text.Component.text("No room to fold space here", net.kyori.adventure.text.format.NamedTextColor.RED));
            Fx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            return false;
        }
        Location start = p.getLocation();
        Location end = dest;
        Location gateA = eye.clone().add(dir.clone().multiply(1.6)), gateB = end.clone().add(0, 1.2, 0);
        Wire a = new Wire(gateA, 12, 0.08f, 0), b = new Wire(gateB, 12, 0.08f, 3);
        if (prism != null) prism.burst(16);
        Fx.sound(start, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.2f, 0.8f);
        Fx.sound(start, Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.8f);
        Fx.sound(end, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.2f, 1.1f);
        Fx.Cast cast = new Fx.Cast(p, false);
        Fx.start(new Fx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age > 18) return false;
                float grow = Math.min(1f, (age + 1) / 4f);
                float half = age < 12 ? 1.2f * grow : 1.2f * Math.max(0.01f, (18 - age) / 6f);
                Quaternionf qa = new Quaternionf().rotateY(age * 0.35f).rotateX(age * 0.22f);
                Quaternionf qb = new Quaternionf().rotateY(-age * 0.35f).rotateZ(age * 0.22f);
                if (age % 2 == 0) {
                    a.cube(qa, half, new Vector3f(), 2);
                    b.cube(qb, half, new Vector3f(), 2);
                    a.cycle(age / 2);
                    b.cycle(age / 2 + 3);
                }
                if (age < 6) {
                    Fx.fx(Particle.REVERSE_PORTAL, gateA, 10, 0.6, 0.05);
                    Fx.fx(Particle.REVERSE_PORTAL, gateB, 10, 0.6, 0.05);
                }
                if (age == 6 && p.isOnline()) {
                    p.setFallDistance(0);
                    p.teleport(end);
                    Fx.sound(end, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
                    Fx.sound(end, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 1.2f);
                    Fx.flash(gateB, 0xFFFFFF);
                    Location s = start.clone().add(0, 1, 0), e = end.clone().add(0, 1, 0);
                    Vector seg = e.toVector().subtract(s.toVector());
                    double sl = seg.length();
                    // the cut through space: a streak of white light with a seven-colour fringe, a starburst at the
                    // exit and a ring of folded air running out over the ground
                    Sky.flashBeam(s, e, "beam_prism", -1, (float) radius * 0.8f, 6);
                    Sky.flashBeam(s, e, "beam_core", -1, 0.22f, 4);
                    Sky.flare(gateB, -1, 3.6f, 7);
                    Sky.flare(s, -1, 1.6f, 4);
                    Sky.ring(Fx.ground(end.clone().add(0, 0.5, 0), 3), 1f, (float) (radius * 4), 8);
                    for (int k = 0; k < 7; k++) {
                        int col = Fx.prism(k);
                        Vector off = new Vector(Math.cos(k * 0.9) * 0.6, Math.sin(k * 0.9) * 0.6, 0);
                        Fx.line(s.clone().add(off), e.clone().add(off), 2.5, l -> Fx.dust(l, col, 1.1f, 1, 0));
                    }
                    Location mid = s.clone().add(seg.clone().multiply(0.5));
                    for (LivingEntity t : Targets.near(p, mid, sl / 2 + radius)) {
                        Vector to = Fx.center(t).toVector().subtract(s.toVector());
                        double along = Math.max(0, Math.min(sl, to.dot(seg.clone().normalize())));
                        double off = to.clone().subtract(seg.clone().normalize().multiply(along)).length();
                        if (off > radius + t.getWidth() / 2) continue;
                        cast.hit(t, dmg);
                        Fx.dust(Fx.center(t), 0xFFFFFF, 2f, 8, 0.3);
                        Fx.fx(Particle.END_ROD, Fx.center(t), 6, 0.2, 0.1);
                    }
                    Fx.quake(end, 10, 1);
                }
                return true;
            }

            @Override
            public void end() {
                a.remove();
                b.remove();
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ Gravity Lattice

    /**
     * Starfall Lattice: a glowing grid and a turning sigil burn into the ground; a thin targeting line drops from the
     * sky; everything on the grid rises and hangs glitching while stars rain in; then the orbital beam slams down at
     * full width (lattice_beam_damage inside lattice_beam_radius, bosses too), and everything is thrown to the ground
     * for lattice_damage.
     */
    static void lattice(Player p) {
        double size = num("lattice_size", 16), lift = num("lattice_lift", 6), dmg = num("lattice_damage", 150);
        int hold = (int) num("lattice_hold", 40);
        Location c = Fx.ground(Targets.aim(p, num("lattice_range", 32)), 8);
        World w = c.getWorld();
        double half = size / 2;
        int lines = 5;
        List<BlockDisplay> bars = new ArrayList<>();
        for (int k = 0; k < lines * 2; k++) {
            boolean alongX = k < lines;
            double o = -half + size * (k % lines) / (lines - 1);
            Location a = c.clone().add(alongX ? -half : o, 0.06, alongX ? o : -half);
            Location b = c.clone().add(alongX ? half : o, 0.06, alongX ? o : half);
            BlockDisplay d = Fx.block(a, Fx.CONCRETE[k % 7], 0.01f, 0.01f, 0.01f, Fx.prism(k));
            d.setViewRange(6f);
            Fx.later(k % lines, () -> Fx.stretch(d, a, b, 0.14f, 4));
            Fx.stretch(d, a, a.clone().add(0.01, 0, 0.01), 0.01f, 0);
            bars.add(d);
        }
        List<LivingEntity> caught = new ArrayList<>();
        for (LivingEntity t : Targets.near(p, c, half * 1.5)) {
            Location l = t.getLocation();
            if (Math.abs(l.getX() - c.getX()) <= half && Math.abs(l.getZ() - c.getZ()) <= half && Math.abs(l.getY() - c.getY()) <= 5) caught.add(t);
        }
        Fx.sound(c, Sound.BLOCK_BEACON_ACTIVATE, 1.4f, 1.5f);
        Fx.sound(c, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.8f);
        Fx.Cast cast = new Fx.Cast(p, false);
        List<Location> holdAt = new ArrayList<>();
        boolean[] released = new boolean[caught.size()];
        int rise = 10;
        int slam = 8 + rise + hold + 1;
        // Starfall: a sigil locks on, a pencil-thin line drops from orbit and swells while stars rain into the grid;
        // on the slam the orbital beam comes down at full width
        float sigil = (float) (size * 1.1);
        ItemDisplay reticle = Sky.prop(c.clone().add(0, 0.1, 0), "reticle", -1, false, 6f);
        double beamR = num("lattice_beam_radius", 3.5), beamDmg = num("lattice_beam_damage", 80);
        Vector slant = Fx.flat(p.getLocation().getDirection()).multiply(-1).rotateAroundY(Math.toRadians(30));
        new Sky.Orbital(c, 90, (float) beamR * 1.6f, slam, 10, 8, Fx.prism(4), Fx.prism(6), () -> {
            Sky.ring(c, 2f, (float) (size * 1.5), 9);
            Fx.later(3, () -> Sky.ring(c, 1f, (float) size, 7));
            Sky.scorch(c, (float) (beamR * 2.6), 70);
            for (LivingEntity t : Targets.near(p, c, beamR + 6)) {
                Location l = t.getLocation();
                if (Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) > beamR + t.getWidth() / 2 || Math.abs(l.getY() - c.getY()) > lift + 6) continue;
                cast.hit(t, beamDmg);
                Fx.fx(Particle.END_ROD, Fx.center(t), 6, 0.3, 0.15);
            }
        }).start();
        Fx.start(new Fx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age % 3 == 0) {
                    for (BlockDisplay d : bars) if (d.isValid()) d.setGlowColorOverride(org.bukkit.Color.fromRGB(Fx.prism(bars.indexOf(d) + age / 3)));
                }
                if (reticle.isValid()) {
                    if (age == 1) Sky.decal(reticle, sigil, 0, 6);
                    else if (age < slam && age % 4 == 3) Sky.decal(reticle, sigil * (age > slam - 12 ? 0.9f : 1f), age * 0.075f, 4);
                    else if (age == slam) Sky.decal(reticle, sigil * 1.3f, age * 0.075f + 0.5f, 2);
                    else if (age == slam + 3) Sky.decal(reticle, 0.01f, age * 0.075f + 1.2f, 8);
                }
                // the sky loads: stars streak into the grid while the foes hang
                if (age >= 12 && age < slam - 6 && age % 6 == 0) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    Location to = Fx.ground(c.clone().add((r.nextDouble() - 0.5) * size, 6, (r.nextDouble() - 0.5) * size), 14);
                    Sky.star(Sky.skyPoint(to, slant, 34), () -> to, 9, 1.1f, -1, at -> Sky.starLanding(at, 0.55f, false));
                }
                if (age < 8) return true;
                int t = age - 8;
                if (t == 0) {
                    for (LivingEntity e : caught) holdAt.add(e.getLocation());
                    Fx.sound(c, Sound.ENTITY_SHULKER_SHOOT, 1.2f, 0.6f);
                }
                if (t <= rise + hold) {
                    for (int i = 0; i < caught.size(); i++) {
                        LivingEntity e = caught.get(i);
                        if (released[i]) continue;
                        // died and respawned, changed world, went creative, PvP turned off: let go for good
                        if (!e.isValid() || e.isDead() || !e.getWorld().equals(w) || e.getLocation().distanceSquared(holdAt.get(i)) > 64
                                || !Targets.canHit(p, e)) {
                            released[i] = true;
                            continue;
                        }
                        if (Fx.isBoss(e)) {
                            e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 5, 6, false, false, false));
                        } else {
                            double up = lift * Math.min(1, t / (double) rise);
                            Location to = holdAt.get(i).clone().add(0, up, 0);
                            if (t > rise) to.add((Math.random() - 0.5) * 0.06, 0, (Math.random() - 0.5) * 0.06);
                            to.setYaw(e.getLocation().getYaw());
                            to.setPitch(e.getLocation().getPitch());
                            e.teleport(to);
                            e.setVelocity(new Vector());
                            e.setFallDistance(0);
                        }
                        if (t % 2 == 0) {
                            Location m = Fx.center(e);
                            for (int k = 0; k < 4; k++) {
                                Location g = m.clone().add((Math.random() - 0.5) * e.getWidth() * 1.6, (Math.random() - 0.5) * e.getHeight(), (Math.random() - 0.5) * e.getWidth() * 1.6);
                                Fx.dust(g, Fx.prism((int) (Math.random() * 7)), 1.0f, 1, 0);
                            }
                            if (t % 6 == 0) Fx.fx(Particle.ELECTRIC_SPARK, m, 3, 0.4, 0.05);
                        }
                    }
                    if (t % 10 == 0) Fx.sound(c, Sound.BLOCK_BEACON_AMBIENT, 1f, 2f);
                    return true;
                }
                if (t == rise + hold + 1) {
                    Fx.sound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, 1.6f);
                    for (int i = 0; i < caught.size(); i++) {
                        LivingEntity e = caught.get(i);
                        if (!released[i] && e.isValid() && !Fx.isBoss(e)) e.setVelocity(new Vector(0, -3.2, 0));
                    }
                    return true;
                }
                if (t == rise + hold + 4) {
                    for (int i = 0; i < caught.size(); i++) {
                        LivingEntity e = caught.get(i);
                        if (released[i] || !e.isValid() || e.isDead()) continue;
                        cast.hit(e, dmg);
                        Location g = Fx.ground(e.getLocation(), 8);
                        w.spawnParticle(Particle.BLOCK, g, 20, 0.6, 0.1, 0.6, 0.2, g.clone().subtract(0, 0.5, 0).getBlock().getBlockData());
                        Fx.dust(g.clone().add(0, 0.3, 0), 0xFFFFFF, 2.2f, 8, 0.6);
                    }
                    Fx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.8f);
                    Fx.sound(c, Sound.BLOCK_ANVIL_LAND, 0.8f, 0.6f);
                    Fx.quake(c, size * 1.5, 2);
                    return false;
                }
                return true;
            }

            @Override
            public void end() {
                for (BlockDisplay d : bars) Fx.fadeOut(d, 6);
                Fx.later(10, () -> Fx.remove(reticle));
            }
        });
    }
}
