package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Magnetism: magnet (passive item/xp pull, or an active pull of mobs/players), repel (blast away, deflect
 * projectiles back) and polarity_swap (enemies are dragged into each other and slammed together).
 * magnet_hook lives in {@link Grapple}.
 */
final class MagnetAbilities {
    private MagnetAbilities() {}

    static final Color RED = Color.fromRGB(0xE0413A);
    static final Color BLUE = Color.fromRGB(0x3A7BE0);

    static void register(AbilityModule m) {
        m.register("magnet", MagnetAbilities::magnet);
        m.register("repel", MagnetAbilities::repel);
        m.register("polarity_swap", MagnetAbilities::polaritySwap);
    }

    private static boolean wants(String targets, String kind) {
        return targets.equals("all") || targets.contains(kind);
    }

    // ------------------------------------------------------------------ magnet

    private static boolean magnet(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 8);
        double strength = ctx.num("strength", 0.35);
        String targets = ctx.str("targets", "items").toLowerCase(java.util.Locale.ROOT);
        if ("passive".equals(ctx.trigger())) {
            if (!(c instanceof Player p)) return false;
            Passives.magnet(p, radius, strength, wants(targets, "item"), wants(targets, "xp"));
            return true;
        }
        int duration = (int) ctx.num("duration", 60);
        boolean mobs = wants(targets, "mob"), players = wants(targets, "player"), loose = wants(targets, "item") || wants(targets, "xp");
        if (!(c instanceof Player)) { players = true; mobs = false; }
        boolean pullMobs = mobs, pullPlayers = players;
        Fx.sound(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.6f);
        Fx.sound(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 0.7f);
        boolean[] announced = {false};
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Location center = c.getLocation().add(0, 0.8, 0);
            boolean any = false;
            if (pullMobs || pullPlayers) {
                for (LivingEntity e : Fx.near(c, center, radius)) {
                    if (e instanceof Player ? !pullPlayers : !pullMobs) continue;
                    Vector to = center.toVector().subtract(e.getLocation().toVector());
                    double dist = to.length();
                    if (dist < 2.2) continue;
                    e.setVelocity(e.getVelocity().multiply(0.5).add(to.multiply(strength / dist)).add(new Vector(0, 0.05, 0)));
                    if (t % 3 == 0) Fx.dust(Fx.center(e), (e.getEntityId() & 1) == 0 ? RED : BLUE, 1.2f, 2, 0.2);
                    any = true;
                }
            }
            if (loose) {
                for (Entity e : c.getWorld().getNearbyEntities(center, radius, radius, radius, x -> x instanceof Item || x instanceof ExperienceOrb)) {
                    Vector to = center.toVector().subtract(e.getLocation().toVector());
                    double dist = to.length();
                    if (dist < 1 || dist > radius) continue;
                    e.setVelocity(to.multiply(Math.min(1, strength * 1.5) / dist));
                    any = true;
                }
            }
            if (t % 4 == 0) {
                double r = radius * (1 - (t % 20) / 20.0);
                Fx.ring(c.getLocation().add(0, 0.2, 0), Math.max(0.6, r), Math.max(10, (int) (r * 5)),
                        l -> Fx.dust(l, (Fx.rnd().nextBoolean() ? RED : BLUE), 1.0f, 1, 0));
            }
            if (t % 20 == 0 && t > 0) Fx.sound(c.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 0.8f, 1.8f);
            if (any && !announced[0] && c instanceof Player p) {
                announced[0] = true;
                Passives.pulled(p);
            }
            return t < duration;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ repel

    private static boolean repel(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6);
        double strength = ctx.num("strength", 1.4);
        String targets = ctx.str("targets", "all").toLowerCase(java.util.Locale.ROOT);
        Location at = c.getLocation().add(0, 1, 0);
        if (wants(targets, "mob") || wants(targets, "player") || !(c instanceof Player)) {
            for (LivingEntity e : Fx.near(c, at, radius)) {
                if (c instanceof Player && !targets.equals("all")) {
                    if (e instanceof Player ? !wants(targets, "player") : !wants(targets, "mob")) continue;
                }
                double f = 1 - 0.5 * e.getLocation().distance(at) / radius;
                Damage.knock(e, c.getLocation(), strength * f, 0.35 + strength * 0.15);
                Fx.p(Fx.center(e), Particle.GUST, 1, 0, 0);
            }
        }
        if (wants(targets, "projectile")) {
            for (Entity e : c.getWorld().getNearbyEntities(at, radius, radius, radius, x -> x instanceof Projectile)) {
                Projectile p = (Projectile) e;
                if (p.getShooter() instanceof LivingEntity s && (s.equals(c) || !Fx.foe(c, s))) continue;
                Vector away = p.getLocation().toVector().subtract(at.toVector());
                if (away.lengthSquared() < 1e-4) away = c.getEyeLocation().getDirection();
                double speed = Math.max(1.2, p.getVelocity().length());
                Vector v = p.getShooter() instanceof LivingEntity s && s.getWorld().equals(c.getWorld())
                        ? Fx.center(s).toVector().subtract(p.getLocation().toVector()) : away;
                v.normalize().multiply(speed);
                p.setShooter(c);
                p.setVelocity(v);
                if (p instanceof Fireball fb) fb.setDirection(v.clone().normalize());
                Fx.p(p.getLocation(), Particle.ELECTRIC_SPARK, 6, 0.15, 0.1);
                Fx.sound(p.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.8f, 1.5f);
            }
        }
        Fx.sound(at, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1f, 0.9f);
        Fx.sound(at, Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 1.8f);
        Fx.p(at, Particle.GUST_EMITTER_SMALL, 1, 0, 0);
        Fx.loop(0, 1, t -> {
            double r = radius * (t + 1) / 4.0;
            Fx.ring(c.getLocation().add(0, 0.3 + t * 0.15, 0), r, Math.max(12, (int) (r * 6)),
                    l -> Fx.dust(l, t % 2 == 0 ? BLUE : Color.fromRGB(0xCFE6FF), 1.1f, 1, 0));
            return t < 3;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ polarity swap

    private static boolean polaritySwap(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 10);
        int duration = (int) ctx.num("duration", 100);
        double dmg = ctx.num("damage", 8);
        List<LivingEntity> victims = new ArrayList<>(Fx.near(c, c.getLocation(), radius));
        if (victims.isEmpty()) return false;
        if (victims.size() > 12) victims = new ArrayList<>(victims.subList(0, 12));
        List<LivingEntity> v = victims;
        Fx.sound(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1f, 1.5f);
        for (int i = 0; i < v.size(); i++) Fx.dust(Fx.center(v.get(i)).add(0, 0.6, 0), i % 2 == 0 ? RED : BLUE, 2f, 8, 0.25);
        Fx.loop(6, 1, t -> {
            v.removeIf(e -> !e.isValid() || e.isDead() || !e.getWorld().equals(c.getWorld()));
            if (v.isEmpty() || !c.isValid()) return false;
            Vector sum = new Vector();
            for (LivingEntity e : v) sum.add(e.getLocation().toVector());
            Location centroid = v.size() == 1 ? c.getLocation().add(Fx.flat(ctx).multiply(1.5))
                    : sum.multiply(1.0 / v.size()).toLocation(c.getWorld());
            double far = 0;
            for (int i = 0; i < v.size(); i++) {
                LivingEntity e = v.get(i);
                Vector to = centroid.toVector().subtract(e.getLocation().toVector());
                double dist = to.length();
                far = Math.max(far, dist);
                if (dist > 0.6) e.setVelocity(to.multiply(Math.min(0.9, 0.25 + dist * 0.06) / dist).setY(Math.max(0.02, e.getVelocity().getY() * 0.5)));
                if (t % 3 == 0) {
                    Color col = i % 2 == 0 ? RED : BLUE;
                    Fx.dust(Fx.center(e).add(0, 0.5, 0), col, 1.4f, 2, 0.15);
                    Fx.line(Fx.center(e), centroid.clone().add(0, 1, 0), 0.8, l -> Fx.dust(l, col, 0.7f, 1, 0));
                }
            }
            if (t % 10 == 0) Fx.sound(centroid, Sound.BLOCK_BEACON_AMBIENT, 0.9f, 2f);
            if (far > 1.8 && t < Math.min(duration, 60)) return true;
            Location boom = centroid.clone().add(0, 1, 0);
            Fx.p(boom, Particle.EXPLOSION, 2, 0.4, 0);
            Fx.dust(boom, RED, 2.2f, 10, 0.6);
            Fx.dust(boom, BLUE, 2.2f, 10, 0.6);
            Fx.sound(boom, Sound.BLOCK_ANVIL_LAND, 0.9f, 0.6f);
            Fx.sound(boom, Sound.ENTITY_IRON_GOLEM_ATTACK, 1f, 0.7f);
            for (LivingEntity e : v) {
                Damage.deal(c, e, dmg);
                Damage.knock(e, centroid, 0.6, 0.55);
                Fx.effect(e, org.bukkit.potion.PotionEffectType.SLOWNESS, 30, 2);
            }
            return false;
        }, null);
        return true;
    }
}
