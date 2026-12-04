package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Movement abilities: dash, blink, leap, charge. (double_jump, glide and flight are passive states in
 * {@link Passives}; grapple is in {@link Grapple}.) Mobs aim at their target.
 */
final class MovementAbilities {
    private MovementAbilities() {}

    static void register(AbilityModule m) {
        m.register("dash", MovementAbilities::dash);
        m.register("blink", MovementAbilities::blink);
        m.register("leap", MovementAbilities::leap);
        m.register("charge", MovementAbilities::charge);
    }

    /**
     * Drives {@code c} along {@code dir} for {@code ticks} ticks at {@code speed} blocks/tick, stopping at walls.
     * {@code each} runs every tick; {@code wall} runs once if a wall stops the rush.
     */
    private static void rush(LivingEntity c, Vector dir, double speed, int ticks, Consumer<Integer> each, Runnable wall) {
        Vector d = dir.clone().normalize();
        Passives.safeFall(c, ticks + 60);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Location feet = c.getLocation().add(0, 0.4, 0);
            RayTraceResult r = c.getWorld().rayTraceBlocks(feet, d, speed + c.getWidth() / 2 + 0.2, FluidCollisionMode.NEVER, true);
            RayTraceResult r2 = c.getWorld().rayTraceBlocks(feet.clone().add(0, Math.max(0.6, c.getHeight() - 0.6), 0), d,
                    speed + c.getWidth() / 2 + 0.2, FluidCollisionMode.NEVER, true);
            boolean blocked = (r != null && r2 != null) || (r2 != null && r == null);
            if (r != null && r2 == null && t > 0) c.setVelocity(c.getVelocity().setY(0.42)); // step up
            if (blocked) {
                c.setVelocity(new Vector(0, c.getVelocity().getY(), 0));
                if (wall != null) wall.run();
                return false;
            }
            Vector v = d.clone().multiply(speed);
            v.setY(Math.max(c.getVelocity().getY(), d.getY() * speed));
            if (c.isOnGround() && v.getY() < 0) v.setY(0);
            c.setVelocity(v);
            each.accept(t);
            return t + 1 < ticks;
        }, () -> {
            if (c.isValid()) c.setVelocity(c.getVelocity().multiply(0.25));
        });
    }

    // ------------------------------------------------------------------ dash

    private static boolean dash(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double distance = ctx.num("distance", 8);
        double dmg = ctx.num("damage", 6);
        Vector d = c instanceof Player ? Fx.dir(ctx) : Fx.flat(ctx);
        d.setY(Math.max(-0.2, Math.min(0.35, d.getY())));
        int ticks = 5;
        String el = Fx.elementOf(ctx);
        Color col = el.equals("none") ? Color.fromRGB(0xE8F4FF) : Fx.element(el).color();
        Set<UUID> hit = new HashSet<>();
        Location start = c.getLocation();
        // anticipation: air rushes into the launch spot with a rising inhale, then bursts out behind the caster
        gather(Fx.center(c), 1.8, 12, Particle.CLOUD, 0.16);
        Fx.sound(start, Sound.ENTITY_BREEZE_INHALE, 0.7f, 1.7f);
        Fx.sound(start, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.9f, 1.4f);
        Fx.sound(start, Sound.ENTITY_BREEZE_WIND_BURST, 0.7f, 1.3f);
        flash(Fx.center(c), col, 130);
        Fx.p(start.clone().add(0, 0.3, 0), Particle.GUST, 1, 0, 0);
        Fx.ring(start.clone().add(0, 0.1, 0), 0.9, 14, l -> Fx.p(l, Particle.CLOUD, 1, 0.02, 0.04));
        Location[] prev = {Fx.center(c)};
        boolean[] landed = {false};
        List<Location> streak = new ArrayList<>();
        Runnable arrive = () -> {
            if (landed[0] || !c.isValid()) return;
            landed[0] = true;
            Location at = Fx.center(c);
            flash(at, col, 110);
            Fx.p(at, Particle.CLOUD, 8, 0.3, 0.06);
            Fx.ring(c.getLocation().add(0, 0.1, 0), 1.3, 16, l -> Fx.dust(l, col, 1.2f, 1, 0.02));
            Fx.sound(at, Sound.ENTITY_BREEZE_LAND, 0.8f, 1.2f);
            Fx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 0.8f);
            // aftermath: the afterimage streak fades out behind the caster
            Fx.loop(1, 2, k -> {
                float size = 1.2f - k * 0.25f;
                for (int i = k % 2; i < streak.size(); i += 3) Fx.dust(streak.get(i), col, size, 1, 0.03);
                return k < 3;
            }, null);
        };
        rush(c, d, distance / ticks, ticks, t -> {
            Location at = Fx.center(c);
            Fx.line(prev[0], at, 0.45, l -> {
                Fx.dust(l, col, 1.5f, 1, 0.08);
                if (streak.size() < 40) streak.add(l);
            });
            Fx.p(at, Particle.CLOUD, 1, 0.15, 0.01);
            if (t % 2 == 0) Fx.p(at, Particle.END_ROD, 2, 0.2, 0.02);
            prev[0] = at;
            if (dmg > 0) {
                for (LivingEntity v : Fx.near(c, at, 1.8)) {
                    if (!hit.add(v.getUniqueId())) continue;
                    Damage.deal(c, v, dmg);
                    Damage.knock(v, c.getLocation(), 0.4, 0.25);
                    Location vc = Fx.center(v);
                    flash(vc, col, 90);
                    Fx.p(vc, Particle.SWEEP_ATTACK, 1, 0, 0);
                    Fx.p(vc, Particle.CRIT, 10, 0.3, 0.3);
                    Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 1.2f);
                    Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 0.9f);
                }
            }
            if (t + 1 >= ticks) arrive.run();
        }, arrive);
        return true;
    }

    // ------------------------------------------------------------------ blink

    /** Ticks a player's active blink gathers before it snaps (on_hurt escapes and mobs blink at once). */
    private static final int BLINK_WINDUP = 3;
    private static final Color VOID = Color.fromRGB(0x9B5CFF);

    private static boolean blink(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double distance = ctx.num("distance", 12);
        Vector d;
        if ("on_hurt".equals(ctx.trigger()) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) {
            d = c.getLocation().toVector().subtract(ctx.target().getLocation().toVector()).setY(0);
            if (d.lengthSquared() < 1e-4) d = c.getLocation().getDirection().setY(0).multiply(-1);
            d.normalize();
        } else if (!(c instanceof Player) && ctx.target() != null) {
            d = Fx.flat(ctx);
            distance = Math.min(distance, Math.max(0, c.getLocation().distance(ctx.target().getLocation()) - 2.5));
        } else {
            d = c.getEyeLocation().getDirection();
        }
        Location dest = safeSpot(c, d, distance);
        if (dest == null) return false;
        if (!(c instanceof Player) || "on_hurt".equals(ctx.trigger())) {
            teleportFx(c, dest);
            return true;
        }
        Vector dir = d;
        double dist = distance;
        Location mark = dest.clone().add(0, c.getHeight() / 2, 0);
        Fx.sound(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f, 1.8f);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || !c.getWorld().equals(dest.getWorld())) return false;
            if (t < BLINK_WINDUP) {
                // light folds into the caster while the arrival point flickers open
                gather(Fx.center(c), 1.5 - t * 0.3, 8, Particle.END_ROD, 0.14);
                Fx.p(Fx.center(c), Particle.REVERSE_PORTAL, 6, 0.3, 0.02);
                Fx.dust(mark, VOID, 1.0f + t * 0.5f, 3, 0.25);
                Fx.sound(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.2f + t * 0.3f);
                return true;
            }
            Location spot = standable(dest, c.getHeight()) ? dest : safeSpot(c, dir, dist);
            if (spot != null) {
                spot.setYaw(c.getLocation().getYaw());
                spot.setPitch(c.getLocation().getPitch());
                teleportFx(c, spot);
            }
            return false;
        }, null);
        return true;
    }

    /** The furthest standable spot along {@code d} from the caster, up to {@code distance}, or null if under 1.5. */
    static Location safeSpot(LivingEntity c, Vector d, double distance) {
        Location eye = c.getEyeLocation();
        Vector dir = d.clone().normalize();
        double len = Fx.clear(eye, dir, distance) - 0.7;
        for (double l = len; l >= 1.5; l -= 0.5) {
            Location feet = eye.clone().add(dir.clone().multiply(l)).subtract(0, c.getEyeHeight(), 0);
            for (int dy = 0; dy <= 1; dy++) {
                Location f = feet.clone().add(0, dy, 0);
                if (standable(f, c.getHeight())) {
                    f.setYaw(c.getLocation().getYaw());
                    f.setPitch(c.getLocation().getPitch());
                    return f;
                }
            }
        }
        return null;
    }

    private static boolean standable(Location feet, double height) {
        Block b = feet.getBlock();
        for (int i = 0; i < Math.max(2, (int) Math.ceil(height)); i++) {
            Block x = b.getRelative(0, i, 0);
            if (!x.isPassable() || x.getType() == Material.LAVA) return false;
        }
        return true;
    }

    /**
     * Teleports with a flash at both ends, an afterimage beam, a fading silhouette where the caster stood and an
     * opening ring at the arrival.
     */
    static void teleportFx(LivingEntity c, Location dest) {
        Location from = Fx.center(c);
        Location ghost = c.getLocation();
        double h = c.getHeight();
        Vector vel = c.getVelocity();
        flash(from, VOID, 150);
        Fx.p(from, Particle.REVERSE_PORTAL, 24, 0.3, 0.05);
        Fx.sound(from, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.3f);
        Fx.sound(from, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.8f, 1.2f);
        Location to = dest.clone().add(0, h / 2, 0);
        Fx.line(from, to, 0.5, l -> Fx.dust(l, VOID, 1.3f, 1, 0.05));
        Fx.line(from, to, 1.5, l -> Fx.p(l, Particle.END_ROD, 1, 0.04, 0.01));
        c.teleport(dest);
        c.setVelocity(vel.multiply(0.6));
        Passives.safeFall(c, 40);
        flash(to, VOID, 200);
        Fx.p(to, Particle.PORTAL, 30, 0.4, 0.6);
        Fx.p(to, Particle.END_ROD, 8, 0.3, 0.08);
        Fx.sound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.6f);
        Fx.sound(dest, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.7f, 1.5f);
        Location feet = dest.clone().add(0, 0.1, 0);
        Fx.loop(1, 1, t -> {
            float s = 1.4f - t * 0.2f;
            for (double y = 0.2; y < h; y += 0.35) Fx.dust(ghost.clone().add(0, y, 0), VOID, s, 1, 0.12);
            Fx.ring(feet, 0.5 + t * 0.35, 10, l -> Fx.dust(l, VOID, 1.0f, 1, 0));
            return t < 5;
        }, null);
    }

    /** A colored screen-space flash (FLASH takes a color since 1.21.9). */
    private static void flash(Location l, Color col, int alpha) {
        l.getWorld().spawnParticle(Particle.FLASH, l, 1, 0, 0, 0, 0,
                Color.fromARGB(alpha, col.getRed(), col.getGreen(), col.getBlue()), true);
    }

    /** {@code n} particles rushing inward to {@code c} from a shell of radius {@code r}: the anticipation of a move. */
    private static void gather(Location c, double r, int n, Particle p, double speed) {
        for (int i = 0; i < n; i++) {
            Vector o = new Vector(Fx.rnd().nextGaussian(), Fx.rnd().nextGaussian() * 0.6, Fx.rnd().nextGaussian());
            if (o.lengthSquared() < 1e-4) continue;
            o.normalize().multiply(r);
            Fx.p(c.clone().add(o), p, 0, -o.getX(), -o.getY(), -o.getZ(), speed);
        }
    }

    // ------------------------------------------------------------------ leap

    private static boolean leap(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double power = ctx.num("power", 1.2);
        double dmg = ctx.num("damage", c instanceof Player ? 0 : 6);
        Vector v;
        if (!(c instanceof Player) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) {
            Vector to = ctx.target().getLocation().toVector().subtract(c.getLocation().toVector());
            double dist = Math.hypot(to.getX(), to.getZ());
            to.setY(0);
            if (to.lengthSquared() < 1e-4) to = Fx.flat(ctx);
            v = to.normalize().multiply(Math.min(1.8, 0.25 + dist * 0.09) * power).setY(0.55 * power);
        } else {
            v = Fx.flat(ctx).multiply(1.1 * power).setY(0.75 * power);
        }
        Location start = c.getLocation();
        Fx.block(start.clone().add(0, 0.1, 0), Fx.groundData(start), 14, 0.5);
        Fx.sound(start, c instanceof Player ? Sound.ENTITY_GOAT_LONG_JUMP : Sound.ENTITY_RAVAGER_STEP, 1f, 1.1f);
        c.setVelocity(v);
        Passives.safeFall(c, 120);
        Fx.loop(3, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            if (t % 2 == 0) Fx.p(c.getLocation(), Particle.CLOUD, 1, 0.1, 0);
            if (!c.isOnGround()) return t < 80;
            Location l = c.getLocation();
            Fx.block(l.clone().add(0, 0.1, 0), Fx.groundData(l), 24, 1.0);
            Fx.ring(l.clone().add(0, 0.15, 0), 1.6, 18, x -> Fx.p(x, Particle.POOF, 1, 0.02, 0.02));
            Fx.sound(l, Sound.ENTITY_GENERIC_SMALL_FALL, 1f, 0.6f);
            if (dmg > 0) {
                for (LivingEntity e : Fx.near(c, l, 2.8)) {
                    Damage.deal(c, e, dmg);
                    Damage.knock(e, l, 0.5, 0.3);
                }
                Fx.sound(l, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
            }
            return false;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ charge

    private static boolean charge(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double distance = ctx.num("distance", 12);
        double dmg = ctx.num("damage", 10);
        double kb = ctx.num("knockback", 1.5);
        Vector d = Fx.flat(ctx);
        Set<UUID> hit = new HashSet<>();
        boolean mob = !(c instanceof Player);
        Fx.sound(c.getLocation(), mob ? Sound.ENTITY_RAVAGER_ROAR : Sound.ENTITY_PLAYER_ATTACK_STRONG, mob ? 0.9f : 1f, mob ? 1.3f : 0.7f);
        Fx.p(c.getEyeLocation(), Particle.ANGRY_VILLAGER, 3, 0.3, 0);
        if (c instanceof Mob m) m.getPathfinder().stopPathfinding();
        double speed = 0.95;
        int ticks = (int) Math.ceil(distance / speed);
        Fx.later(mob ? 6 : 1, () -> rush(c, d, speed, ticks, t -> {
            Location at = c.getLocation();
            Fx.block(at.clone().add(0, 0.1, 0), Fx.groundData(at), 3, 0.3);
            Fx.p(Fx.center(c).add(d), Particle.CRIT, 3, 0.3, 0.05);
            if (t % 4 == 0) Fx.sound(at, Sound.ENTITY_HORSE_GALLOP, 0.8f, 0.8f);
            for (LivingEntity v : Fx.near(c, Fx.center(c).add(d.clone().multiply(0.6)), 1.6 + c.getWidth() / 2)) {
                if (!hit.add(v.getUniqueId())) continue;
                Damage.deal(c, v, dmg);
                Damage.knock(v, c.getLocation(), kb, 0.45);
                Fx.p(Fx.center(v), Particle.EXPLOSION, 1, 0, 0);
                Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.7f);
            }
        }, () -> {
            Location at = c.getLocation().add(d);
            Block wall = at.clone().add(d).add(0, 1, 0).getBlock();
            Fx.block(at.clone().add(0, 1, 0), wall.getType().isSolid() ? wall.getBlockData() : Material.STONE.createBlockData(), 16, 0.4);
            Fx.sound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 0.8f, 0.7f);
        }));
        return true;
    }
}
