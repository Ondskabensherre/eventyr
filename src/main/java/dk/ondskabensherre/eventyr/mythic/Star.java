package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Heart of the Collapsing Star: a gravity mage. Every cast gathers the dark before it lands: homing motes, an imploding
 * Singularity Spark, a heavy Starbolt, a Black Hole that chews enemies up, an Event Horizon echo, and Collapsing Star,
 * a black hole that tears debris copies off the ground, swallows the field and goes supernova.
 */
final class Star implements Moveset {

    private static final int VIOLET = 0xB070FF;
    private static final int CORE = 0x120818;
    private static final int WHITE = 0xFFF0C0;
    private static final Set<UUID> BENT = new HashSet<>();

    static void clear() {
        BENT.clear();
    }

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    private static double pw() {
        return Power.of("collapsing_star");
    }

    @Override public boolean melee() { return false; }
    @Override public int color() { return VIOLET; }
    @Override public String glyph() { return "✺"; }

    // ------------------------------------------------------------------ combo

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        if (step < 3) {
            Vector sideDir = MFx.right(p.getEyeLocation()).multiply(step == 1 ? 0.55 : -0.55);
            LivingEntity seek = direct != null ? direct : Targets.looking(p, 34);
            Cine.windup(c, () -> p.getEyeLocation().add(sideDir).add(0, 0.25, 0).add(p.getEyeLocation().getDirection().multiply(0.5)),
                    4, VIOLET, Particle.REVERSE_PORTAL, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 1.9f, 1.2, null, false, () -> mote(p, c, sideDir, seek));
            return;
        }
        Cine.windup(c, () -> p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.8)), 8, CORE, Particle.REVERSE_PORTAL,
                Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 1.8f, 2.0, Material.PURPLE_STAINED_GLASS, false, () -> {
                    Location eye = p.getEyeLocation();
                    Vector dir = eye.getDirection().normalize();
                    Display orb = Mythic77Fx.orb("star", c, eye.clone().add(dir.clone().multiply(0.8)), Material.BLACK_CONCRETE, 0.45f, VIOLET);
                    Bolt b = new Bolt(p, eye.clone().add(dir.clone().multiply(0.8)), dir.clone().multiply(1.0));
                    b.range = 28;
                    b.radius = 0.6;
                    int[] n = {0};
                    b.each = bolt -> {
                        if (orb != null && orb.isValid()) {
                            orb.teleport(MFx.flat0(bolt.pos));
                            Cine.size(orb, 0.45f, n[0] * 0.5f, n[0] * 0.3f, 1);
                        }
                        n[0]++;
                    };
                    b.trail = l -> {
                        MFx.dust(l, CORE, 1.8f, 1, 0.02);
                        MFx.fx(Particle.REVERSE_PORTAL, l, 1, 0.1, 0.02);
                    };
                    b.onEnd = (l, any) -> {
                        MFx.remove(orb);
                        implode(p, c, l);
                    };
                    b.fire();
                    MFx.sound(eye, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.9f, 0.6f);
                    MFx.sound(eye, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.5f, 1.8f);
                });
    }

    /** Mote: a curving void spark that homes in on the target. */
    private static void mote(Player p, Cine.Cast c, Vector sideDir, LivingEntity seek) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location from = eye.clone().add(sideDir).add(0, 0.25, 0).add(dir.clone().multiply(0.5));
        Bolt b = new Bolt(p, from, dir.clone().multiply(1.5).add(sideDir.clone().multiply(-0.12)));
        b.range = 34;
        b.turn = 0.1;
        b.seek = seek;
        b.trail = l -> {
            MFx.dust(l, VIOLET, 1.1f, 1, 0.02);
            MFx.fx(Particle.PORTAL, l, 1, 0.05, 0.1);
        };
        b.onHit = (e, l) -> {
            c.hit(e, pw() * 15);
            Cine.knock(e, p.getLocation(), 0.35, 0.15);
            Mythic77Fx.impact("star", c, l, 1.4, VIOLET, Particle.REVERSE_PORTAL, Material.AMETHYST_BLOCK, 3,
                    Sound.ENTITY_ENDER_EYE_DEATH, 1.5f, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.1f, Sound.ENTITY_SHULKER_BULLET_HIT, 0.8f);
            Cine.linger(l, 0.8, 12, VIOLET, Particle.PORTAL, Sound.BLOCK_AMETHYST_BLOCK_STEP, 0.6f);
        };
        b.onEnd = (l, any) -> {
            if (!any) {
                MFx.dust(l, 0x5A4A70, 0.8f, 5, 0.15);
                MFx.sound(l, Sound.BLOCK_AMETHYST_BLOCK_STEP, 0.5f, 0.6f);
            }
        };
        b.fire();
        MFx.sound(eye, Sound.ENTITY_SHULKER_SHOOT, 0.8f, 1.6f);
        MFx.sound(eye, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.4f, 1.8f);
    }

    /** Singularity Spark: a second of hard pull toward the point, then an implosion. */
    private static void implode(Player p, Cine.Cast c, Location at) {
        MFx.sound(at, Sound.BLOCK_PORTAL_TRIGGER, 0.6f, 1.8f);
        Display core = Mythic77Fx.orb("star", c, at, Material.BLACK_CONCRETE, 0.2f, VIOLET);
        Cine.size(core, 1.4f, 2f, 1f, 18);
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (!p.isOnline()) return false;
                if (age < 18) {
                    for (LivingEntity e : Targets.near(p, at, 6)) Cine.pull(e, at, 0.22);
                    double r = 6 * (1 - age / 18.0) + 0.3;
                    for (int i = 0; i < 10; i++) {
                        Location s = MFx.onSphere(at, r, false);
                        Vector in = at.toVector().subtract(s.toVector()).normalize();
                        MFx.particle(at.getWorld(), Particle.REVERSE_PORTAL, s, 0, in.getX(), in.getY(), in.getZ(), 0.4);
                    }
                    if (age % 3 == 0) MFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.5f, 0.8f + age / 18f);
                    return true;
                }
                List<LivingEntity> v = Targets.near(p, at, 5.5);
                c.blast(v, at, pw() * 30, 1.1, 0.5);
                Mythic77Fx.impact("star", c, at, 5, VIOLET, Particle.REVERSE_PORTAL, Material.OBSIDIAN, 8,
                        Sound.ENTITY_GENERIC_EXPLODE, 1.6f, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.1f, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.7f);
                MFx.dust(at, CORE, 2.6f, 14, 0.6);
                Cine.linger(at, 3, 30, VIOLET, Particle.PORTAL, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f);
                return false;
            }

            @Override
            public void end() {
                MFx.remove(core);
            }
        });
    }

    // ------------------------------------------------------------------ Starbolt and Black Hole

    @Override
    public AbilityRef override(Player p, PState s, AbilityRef ref) {
        ItemDef def = dk.ondskabensherre.eventyr.Eventyr.get().content().items.get("collapsing_star");
        if (def == null) return null;
        return switch (ref.id) {
            case "bolt" -> Cine.takeOver(p, def, ref, "Starbolt", () -> starbolt(p, ref.num("damage", 18)));
            case "black_hole" -> Cine.takeOver(p, def, ref, "Black Hole", () -> blackHole(p, ref.num("radius", 11), (int) ref.num("duration", 100), ref.num("damage", 6)));
            default -> null;
        };
    }

    /** Starbolt: a charged void lance that detonates in a collapsing burst. */
    private static void starbolt(Player p, double damage) {
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.windup(c, () -> MFx.hand(p).add(p.getEyeLocation().getDirection().multiply(0.7)).add(0, 0.3, 0), 7, VIOLET, Particle.REVERSE_PORTAL,
                Sound.BLOCK_BEACON_POWER_SELECT, 0.9f, 2f, 1.8, Material.PURPLE_STAINED_GLASS, false, () -> {
                    Location eye = p.getEyeLocation();
                    Vector dir = eye.getDirection().normalize();
                    Display orb = Mythic77Fx.orb("star", c, eye.clone().add(dir.clone().multiply(0.9)), Material.CRYING_OBSIDIAN, 0.55f, VIOLET);
                    Bolt b = new Bolt(p, eye.clone().add(dir.clone().multiply(0.9)), dir.clone().multiply(2.2));
                    b.range = 48;
                    b.radius = 0.7;
                    int[] n = {0};
                    b.each = bolt -> {
                        if (orb != null && orb.isValid()) {
                            orb.teleport(MFx.flat0(bolt.pos));
                            Cine.size(orb, 0.55f, n[0] * 0.7f, n[0] * 0.4f, 1);
                        }
                        n[0]++;
                    };
                    b.trail = l -> {
                        MFx.dust(l, VIOLET, 1.6f, 1, 0.05);
                        MFx.fx(Particle.END_ROD, l, 1, 0.03, 0.01);
                    };
                    b.onEnd = (l, any) -> {
                        MFx.remove(orb);
                        List<LivingEntity> v = Targets.near(p, l, 4.5);
                        c.blast(v, l, damage * 2, 1.3, 0.45);
                        Mythic77Fx.impact("star", c, l, 4.5, VIOLET, Particle.REVERSE_PORTAL, Material.CRYING_OBSIDIAN, 8,
                                Sound.ENTITY_GENERIC_EXPLODE, 1.4f, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.6f, Sound.BLOCK_END_PORTAL_SPAWN, 1.8f);
                        Cine.linger(l, 2.5, 26, VIOLET, Particle.PORTAL, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.4f);
                    };
                    b.fire();
                    MFx.sound(eye, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.5f, 1.9f);
                    MFx.sound(eye, Sound.ENTITY_SHULKER_SHOOT, 1f, 0.6f);
                    MFx.sound(eye, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.8f, 1.2f);
                    p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.25)));
                });
    }

    /**
     * Black Hole: a ring marks the aimed point, the dark gathers for half a second, then the hole opens. It drags
     * everything within {@code radius} in with a damped pull (things settle in the core instead of slingshotting
     * through it), tears copies of the ground loose into its disk, and chews everything inside the event horizon
     * every quarter second ({@code tickDamage}, half again in the very middle). When it dies it collapses in one
     * last implosion. Every hit goes through {@link Cine.Cast#hit} (Targets.canHit + Damage.deal), so it is real
     * damage credited to the caster.
     */
    private static void blackHole(Player p, double radius, int duration, double tickDamage) {
        Cine.Cast c = new Cine.Cast(p, false);
        Location aim = Targets.aim(p, 40);
        Location ground = Cine.groundUnder(aim.clone().add(0, 0.5, 0));
        Location at = (ground.distanceSquared(aim) < 9 ? ground : aim).clone().add(0, 1.4, 0);
        double r = Math.max(radius, 8);
        double horizon = Math.max(3.5, r * 0.42);
        int life = Math.max(60, duration);
        double pw = pw();
        CastBudget bites = new CastBudget();
        Cine.telegraph(Cine.groundUnder(at), r, 10, VIOLET, Particle.REVERSE_PORTAL);
        Cine.windup(c, at, 10, CORE, Particle.REVERSE_PORTAL, Sound.BLOCK_PORTAL_TRIGGER, 0.6f, 1.6f, 4, Material.PURPLE_STAINED_GLASS, false, () -> {
            Display core = Mythic77Fx.orb("star", c, at, Material.BLACK_CONCRETE, 0.2f, VIOLET);
            Display core2 = Mythic77Fx.orb("star", c, at, Material.BLACK_CONCRETE, 0.2f, VIOLET);
            List<Display> debris = new ArrayList<>(Cine.debris(c, Cine.groundUnder(at), Math.min(r, 10), 8));
            double[] ang = new double[debris.size()], rad = new double[debris.size()], hy = new double[debris.size()];
            for (int i = 0; i < debris.size(); i++) {
                Location l = debris.get(i).getLocation();
                ang[i] = Math.atan2(l.getZ() - at.getZ(), l.getX() - at.getX());
                rad[i] = Math.hypot(l.getX() - at.getX(), l.getZ() - at.getZ());
                hy[i] = l.getY() - at.getY();
            }
            Cine.size(core, 1.2f, 0, 0, 6);
            Cine.size(core2, 1.2f, 0.78f, 0.6f, 6);
            // the opening frame: a flash, a hard thump and a ring of light snapping inward
            MFx.flash(at, VIOLET);
            MFx.particle(at.getWorld(), Particle.REVERSE_PORTAL, at, 60, 0.2, 0.2, 0.2, 1.2, null, false);
            Cine.shake(at, 20, 2);
            MFx.sound(at, Sound.BLOCK_END_PORTAL_SPAWN, 1.2f, 0.5f);
            MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_CHARGE, 1f, 0.6f);
            MFx.sound(at, Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.5f);
            MFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 0.5f);
            MFx.start(new MFx.Effect() {
                double dealt;
                int caught;

                @Override
                public boolean tick(int age) {
                    if (!p.isOnline() || age >= life) {
                        if (age >= life) collapse();
                        return false;
                    }
                    if (age % 2 == 0) {
                        Cine.size(core, 1.2f + (float) Math.sin(age * 0.3) * 0.1f, age * 0.2f, age * 0.13f, 2);
                        Cine.size(core2, 1.2f, -age * 0.17f + 0.78f, 0.6f, 2);
                        MythicVisuals.orbit(at, 2.6, 0.35, age * 0.06, VIOLET, 24);
                        for (int i = 0; i < debris.size(); i++) {
                            Display d = debris.get(i);
                            if (!d.isValid()) continue;
                            ang[i] += 0.22;
                            rad[i] = Math.max(1.2, rad[i] * 0.93);
                            hy[i] *= 0.9;
                            d.teleport(MFx.flat0(at).add(Math.cos(ang[i]) * rad[i], hy[i] + Math.sin(ang[i] * 2) * 0.2, Math.sin(ang[i]) * rad[i]));
                            Cine.size(d, (float) Math.max(0.15, 0.7 * Math.min(1, rad[i] / 4)), (float) ang[i], age * 0.3f, 2);
                        }
                    }
                    for (LivingEntity e : Targets.near(p, at, r)) {
                        Vector to = at.toVector().subtract(MFx.center(e).toVector());
                        double dist = to.length();
                        if (Moves.isBoss(e)) {
                            if (dist > 1) Cine.pull(e, at, 0.14);
                            continue;
                        }
                        // damped: the old speed bleeds off, so the pull drags things into the core and holds them there
                        Vector v = e.getVelocity().multiply(dist < 1.2 ? 0.25 : 0.55);
                        if (dist > 0.6) v.add(to.multiply((0.2 + 0.32 * (1 - Math.min(1, dist / r))) / dist));
                        if (v.length() > 1.3) v.normalize().multiply(1.3);
                        e.setVelocity(v);
                        e.setFallDistance(0);
                    }
                    for (int i = 0; i < 10; i++) {
                        Location s = MFx.onSphere(at, r * (0.4 + Math.random() * 0.6), false);
                        Vector in = at.toVector().subtract(s.toVector()).normalize();
                        MFx.particle(at.getWorld(), Particle.REVERSE_PORTAL, s, 0, in.getX(), in.getY(), in.getZ(), 0.8);
                    }
                    if (age % 3 == 0) MFx.ring(at, horizon, 18, l -> MFx.dust(l, age % 6 == 0 ? VIOLET : WHITE, 1.2f, 1, 0));
                    if (age % 5 == 0) {
                        int n = 0;
                        for (LivingEntity e : Targets.near(p, at, horizon)) {
                            double dist = MFx.center(e).distance(at);
                            double before = e.getHealth();
                            // Reserve the final implosion's payoff; extra dwell time cannot multiply ordinary burst.
                            c.hit(e, bites.take(e.getUniqueId(), 122 * pw, tickDamage * (dist < horizon * 0.5 ? 1.5 : 1.0)));
                            dealt += Math.max(0, before - e.getHealth());
                            if (n++ < 6) {
                                MFx.fx(Particle.CRIT, MFx.center(e), 6, 0.3, 0.2);
                                MFx.fx(Particle.DAMAGE_INDICATOR, MFx.center(e), 2, 0.2, 0.1);
                            }
                        }
                        caught = Math.max(caught, n);
                        MFx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 1.2f, 0.6f + (float) age / life * 0.6f);
                        if (n > 0) MFx.sound(at, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.6f, 0.5f);
                    }
                    if (age % 10 == 0 && caught > 0) {
                        p.sendActionBar(Component.text("✺ Black Hole · " + Math.round(dealt) + " damage", TextColor.color(VIOLET)));
                        MythicModule.pauseHud(p, 14);
                    }
                    return true;
                }

                private void collapse() {
                    // the hole folds in on itself: one more hard pull, then the implosion
                    List<LivingEntity> v = Targets.near(p, at, Math.max(6, r * 0.6));
                    for (LivingEntity e : v) Cine.pull(e, at, 0.6);
                    c.blast(v, at, pw * 40 + tickDamage * 3, 1.6, 0.7);
                    Mythic77Fx.impact("star", c, at, 6, VIOLET, Particle.REVERSE_PORTAL, Material.OBSIDIAN, 6,
                            Sound.ENTITY_GENERIC_EXPLODE, 1.2f, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8f, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.3f);
                    MFx.dust(at, CORE, 2.6f, 16, 0.8);
                    Cine.linger(at, 4, 30, VIOLET, Particle.PORTAL, Sound.BLOCK_BEACON_DEACTIVATE, 0.8f);
                }

                @Override
                public void end() {
                    Cine.fadeOut(core, 4);
                    Cine.fadeOut(core2, 4);
                    for (Display d : debris) Cine.fadeOut(d, 3);
                }
            });
        });
    }

    /** Event Horizon (signature) echoes with a gathered gravity pulse that blows enemies off the caster. */
    @Override
    public void used(Player p, PState s, AbilityContext ctx) {
        if (!"sig:event_horizon".equals(ctx.ability().id)) return;
        Cine.Cast c = Cine.skillCast(ctx);
        Cine.windup(c, () -> p.getLocation().add(0, 1, 0), 8, VIOLET, Particle.REVERSE_PORTAL, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f, 1.6f,
                3.5, Material.PURPLE_STAINED_GLASS, false, () -> {
                    Location at = p.getLocation().add(0, 1, 0);
                    c.blast(Targets.near(p, at, 7), at, pw() * 20, 1.8, 0.6);
                    Mythic77Fx.impact("star", c, at, 6, VIOLET, Particle.REVERSE_PORTAL, Material.AMETHYST_BLOCK, 6,
                            Sound.ENTITY_WARDEN_SONIC_BOOM, 1.2f, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, Sound.ENTITY_GENERIC_EXPLODE, 1.5f);
                    Cine.linger(at, 3, 24, VIOLET, Particle.PORTAL, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f);
                });
    }

    // ------------------------------------------------------------------ Gravity Well

    @Override
    public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.GRAVITY, s.meter >= MythicModule.rules().ultimate_meter.max);
        Location at = p.getLocation();
        if (!s.ulting(now)) {
            for (LivingEntity e : Targets.near(p, at, 5)) {
                if (Moves.isBoss(e)) continue;
                Vector to = at.toVector().subtract(e.getLocation().toVector());
                if (to.lengthSquared() > 2.25) e.setVelocity(e.getVelocity().add(to.normalize().multiply(0.05).setY(0)));
            }
        }
        if (now % 2 == 0) {
            World w = p.getWorld();
            for (Entity e : w.getNearbyEntities(at.clone().add(0, 1, 0), 3, 3, 3, x -> x instanceof Projectile)) {
                Projectile pr = (Projectile) e;
                if (pr.getShooter() instanceof Player sp && (sp.equals(p) || Targets.teammates(p, sp))) continue;
                if (!BENT.add(pr.getUniqueId())) continue;
                Vector v = pr.getVelocity();
                if (v.lengthSquared() < 0.04) continue;
                Vector side = v.clone().crossProduct(new Vector(0, 1, 0));
                if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
                Vector away = pr.getLocation().toVector().subtract(at.toVector());
                if (side.dot(away) < 0) side.multiply(-1);
                pr.setVelocity(v.add(side.normalize().multiply(v.length() * 0.8)));
                MFx.fx(Particle.PORTAL, pr.getLocation(), 6, 0.1, 0.2);
            }
            if (now % 200 == 0) BENT.removeIf(u -> Bukkit.getEntity(u) == null);
        }
        if (now % 10 == 0) {
            for (int i = 0; i < 3; i++) {
                Location l = MFx.onSphere(at.clone().add(0, 1, 0), 5, false);
                Vector in = at.clone().add(0, 1, 0).toVector().subtract(l.toVector()).normalize();
                MFx.particle(at.getWorld(), Particle.REVERSE_PORTAL, l, 0, in.getX(), in.getY(), in.getZ(), 0.3);
            }
        }
        if (now % 2 == 0 && MythicModule.awakened("collapsing_star")) {
            double a = now * 0.18;
            Location orb = at.clone().add(Math.cos(a) * 0.9, 1.2 + Math.sin(a * 0.5) * 0.2, Math.sin(a) * 0.9);
            MFx.dust(orb, WHITE, 0.9f, 1, 0);
            if (now % 6 == 0) MFx.fx(Particle.END_ROD, orb, 1, 0, 0);
        }
    }

    @Override public String hud(Player p, PState s, long now) {
        return "Gravity Well - F: Event Horizon - Sneak+F: Collapse";
    }

    // ------------------------------------------------------------------ Collapsing Star (ultimate)

    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        long now = Bukkit.getCurrentTick();
        s.ultUntil = now + 80;
        Cine.Cast c = new Cine.Cast(p, true);
        Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(5)).add(0, 4, 0);
        Cine.ultFlash(p, VIOLET, "✺");
        Cine.windup(c, at, 12, CORE, Particle.REVERSE_PORTAL, Sound.BLOCK_BEACON_ACTIVATE, 0.5f, 1.5f, 6, Material.PURPLE_STAINED_GLASS, true,
                () -> MFx.start(new Collapse(p, s, c, at)));
        MFx.sound(at, Sound.BLOCK_END_PORTAL_SPAWN, 1.5f, 0.5f);
        return true;
    }

    /** The black hole: 3 seconds of swallowing debris copies and enemies, then a supernova. */
    private static final class Collapse implements MFx.Effect {
        private static final int LIFE = 60;
        private static final double R = 20;
        private final Player p;
        private final PState s;
        private final Cine.Cast c;
        private final Location at;
        private final Display core, core2, lens, outerLens, lowerJet;
        private final List<Display> debris;
        private final double[] ang, rad, hy;

        Collapse(Player p, PState s, Cine.Cast c, Location at) {
            this.p = p;
            this.s = s;
            this.c = c;
            this.at = at;
            core = Mythic80Fx.prop(c,at,"star_core");
            core2 = Mythic80Fx.prop(c,at.clone().add(0,7,0),"star_jet");
            lowerJet = Mythic80Fx.prop(c,at.clone().add(0,-6,0),"star_jet");
            lens = Mythic80Fx.prop(c,at,"star_lens");
            outerLens = Mythic80Fx.prop(c,at,"star_lens");
            Cine.size(core,1.4f,0,0,8);
            debris = new ArrayList<>(Cine.debris(c, at.clone().subtract(0, 4, 0), 14, 12));
            ang = new double[debris.size()];
            rad = new double[debris.size()];
            hy = new double[debris.size()];
            for (int i = 0; i < debris.size(); i++) {
                Location l = debris.get(i).getLocation();
                double dx = l.getX() - at.getX(), dz = l.getZ() - at.getZ();
                ang[i] = Math.atan2(dz, dx);
                rad[i] = Math.sqrt(dx * dx + dz * dz);
                hy[i] = l.getY() - at.getY();
            }
            Cine.shake(at, 32, 3);
            MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_CHARGE, 2f, 0.5f);
            MFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 2f, 0.5f);
            MFx.sound(at, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.2f, 0.5f);
        }

        @Override
        public boolean tick(int age) {
            if (!p.isOnline() || p.isDead()) return false;
            if (age == LIFE) {
                nova();
                return false;
            }
            double f = age / (double) LIFE;
            if (age % 2 == 0) {
                Cine.size(core,4.8f+(float)f*1.4f,age*.10f,age*.04f,2);
                float diameter=16-(float)f*3;
                Mythic80Fx.shape(lens,diameter,.08f,diameter,new org.joml.Quaternionf().rotateX(-.50f).rotateY(age*.06f),2);
                Mythic80Fx.shape(outerLens,diameter*1.14f,.08f,diameter*1.14f,
                        new org.joml.Quaternionf().rotateZ(-.55f).rotateY(-age*.035f),2);
                Mythic80Fx.shape(core2,3.2f,11f,3.2f,new org.joml.Quaternionf(),2);
                Mythic80Fx.shape(lowerJet,2.7f,9f,2.7f,new org.joml.Quaternionf(),2);
                MythicVisuals.orbit(at,8-f*1.5,.4,age*.08,VIOLET,28);
                for (int i = 0; i < debris.size(); i++) {
                    Display d = debris.get(i);
                    if (!d.isValid()) continue;
                    ang[i] += 0.18 + f * 0.35;
                    double spiralRadius=rad[i]*Math.pow(1-f*.96,.65);
                    d.teleport(MFx.flat0(at).add(Math.cos(ang[i])*spiralRadius,hy[i]*(1-f)+Math.sin(ang[i])*.7,Math.sin(ang[i])*spiralRadius));
                    float sc = (float)Math.max(.08,(.9+i%3*.2)*(1-f*.85));
                    Cine.size(d, sc, (float) ang[i], age * 0.3f, 2);
                }
                for (Player o : at.getWorld().getPlayers()) {
                    if (!o.equals(p) && dk.ondskabensherre.eventyr.util.Targets.canHit(p, o) && o.getLocation().distanceSquared(at) <= 30 * 30) {
                        o.setVelocity(o.getVelocity().add(new Vector(Math.random() - 0.5, 0, Math.random() - 0.5).multiply(0.07)));
                    }
                }
            }
            for (LivingEntity e : Targets.near(p, at, R)) Cine.pull(e, at, 0.12 + f * 0.14);
            for (int i = 0; i < 14; i++) {
                Location l = MFx.onSphere(at, R * (1 - f * 0.6), false);
                Vector in = at.toVector().subtract(l.toVector()).normalize();
                MFx.particle(at.getWorld(), i % 2 == 0 ? Particle.END_ROD : Particle.REVERSE_PORTAL, l, 0, in.getX(), in.getY(), in.getZ(), 0.9);
            }
            if (age % 10 == 0) {
                for (LivingEntity e : Targets.near(p, at, 5)) c.hit(e, pw() * 8);
                MFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 0.5f + (float) f);
                MFx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.5f + (float) f * 0.6f);
            }
            p.setVelocity(new Vector(0, 0.02, 0));
            p.setFallDistance(0);
            return true;
        }

        private void nova() {
            Mythic77Fx.beat(c, "Collapsing Star - SUPERNOVA", VIOLET);
            List<LivingEntity> v = Targets.near(p, at, 18);
            c.blast(v, at, pw() * 300, 3.0, 1.1);
            World w = at.getWorld();
            MFx.fx(Particle.EXPLOSION, at, 1, 0.3, 0);
            MFx.fx(Particle.END_ROD, at, 12, 0.4, 0.2);
            Mythic77Fx.impact("star", c, at, 9, 0xFFFFFF, Particle.REVERSE_PORTAL, Material.OBSIDIAN, 8,
                    Sound.ENTITY_GENERIC_EXPLODE, 0.5f, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.7f, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.1f);
            MFx.sound(at, Sound.ITEM_TOTEM_USE, 1.2f, 0.6f);
            MFx.ring(at.clone().add(0, -3, 0), 9, 40, l -> MFx.dust(l, VIOLET, 2.4f, 1, 0.1));
            Cine.shake(at, 40, 4);
            Cine.ultFlash(p, 0xFFFFFF, "█");
            Cine.linger(at, 6, 50, VIOLET, Particle.PORTAL, Sound.BLOCK_BEACON_DEACTIVATE, 0.5f);
            p.setVelocity(new Vector(0, 1.6, 0));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 120, 0, false, false, true));
            s.noFallUntil = Bukkit.getCurrentTick() + 300;
            if (MythicModule.awakened("collapsing_star")) field(p, Cine.groundUnder(at));
        }

        @Override
        public void end() {
            Cine.fadeOut(core, 3);
            Cine.fadeOut(core2, 3);
            Cine.fadeOut(lens, 4);
            Cine.fadeOut(outerLens,4);
            Cine.fadeOut(lowerJet,4);
            for (Display d : debris) Cine.fadeOut(d, 3);
        }
    }

    /** Neutron Heart: the supernova leaves a slowing field for 30 seconds. */
    private static void field(Player p, Location c) {
        MFx.start(age -> {
            if (age >= 600 || !p.isOnline()) return false;
            if (age % 10 == 0) MFx.ring(c.clone().add(0, 0.15, 0), 8, 28, l -> MFx.dust(l, VIOLET, 1.0f, 1, 0));
            if (age % 20 == 0) {
                for (LivingEntity e : Targets.near(p, c, 8)) e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, true, true));
                MFx.fx(Particle.REVERSE_PORTAL, c.clone().add(0, 0.5, 0), 10, 4, 0.02);
            }
            return true;
        });
    }
}
