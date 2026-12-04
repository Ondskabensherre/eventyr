package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Movement signatures: warp_afterimage, scar_step, updraft, sunlance_descent, riptide_surge and root_slingshot.
 */
final class TwoMobility implements Listener {

    private static final Color WARP = Color.fromRGB(0x2FD6B8);
    private static final Color SCAR = Color.fromRGB(0xA23BFF);
    private static final Color WIND = Color.fromRGB(0xE6F4FF);
    private static final Color STAR = Color.fromRGB(0xFF8A1A);
    private static final Color TIDE = Color.fromRGB(0x2F8FFF);
    private static final Color VINE = Color.fromRGB(0x4F9A2A);

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoMobility(), Eventyr.get());
        TwoFx.onShutdown(SCARS::clear);
        m.registerSignature("warp_afterimage", TwoMobility::warpAfterimage);
        m.registerSignature("scar_step", TwoMobility::scarStep);
        m.registerSignature("updraft", TwoMobility::updraft);
        m.registerSignature("sunlance_descent", TwoMobility::sunlance);
        m.registerSignature("riptide_surge", TwoMobility::riptide);
        m.registerSignature("root_slingshot", TwoMobility::rootSlingshot);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Scar s = SCARS.remove(e.getPlayer().getUniqueId());
        if (s != null) TwoFx.kill(s.display);
    }

    // ================================================================== warp_afterimage

    private static boolean warpAfterimage(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location origin = c.getLocation();
        Location dest = TwoFx.blinkTarget(c, TwoFx.dir(ctx), ctx.num("distance", 10));
        if (dest.distanceSquared(origin) < 1.5) return false;
        int fuse = (int) Math.max(1, ctx.num("fuse", 30));
        double radius = ctx.num("radius", 3);
        double damage = ctx.num("damage", 6);
        TwoFx.trail(TwoFx.center(c), dest.clone().add(0, 1, 0), WARP, 5);
        TwoFx.p(origin.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 30, 0.3, 0.08);
        c.teleport(dest);
        c.setFallDistance(0);
        TwoFx.p(dest.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 20, 0.3, 0.06);
        TwoFx.sound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.4f);
        // the afterimage: the caster's head over a translucent body, plus an invisible decoy that mobs chase
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (c instanceof Player p) head.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
        Location headAt = origin.clone().add(0, c.getEyeHeight() - 0.05, 0);
        ItemDisplay headD = TwoFx.itemDisplay(headAt, head, 0.6f);
        headD.setRotation(origin.getYaw() + 180, 0);
        Location bodyAt = origin.clone().add(0, c.getHeight() * 0.42, 0);
        BlockDisplay body = TwoFx.blockDisplay(bodyAt, Material.CYAN_STAINED_GLASS.createBlockData(), new Vector3f(0.5f, Math.max(0.4f, (float) c.getHeight() * 0.72f), 0.28f));
        body.setRotation(origin.getYaw(), 0);
        body.setGlowing(true);
        body.setGlowColorOverride(WARP);
        ArmorStand decoy = TwoFx.temp(origin.getWorld().spawn(origin, ArmorStand.class, a -> {
            a.setPersistent(false);
            a.setInvisible(true);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setSilent(true);
            a.setBasePlate(false);
            a.setCanPickupItems(false);
        }));
        Set<Mob> fooled = new HashSet<>();
        TwoFx.loop(0, 2, t -> {
            if (t * 2 >= fuse || !decoy.isValid()) return false;
            if (t % 3 == 0) {
                for (Mob mob : origin.getWorld().getNearbyEntitiesByType(Mob.class, origin, 32)) {
                    if (c.equals(mob.getTarget()) || fooled.contains(mob)) {
                        mob.setTarget(decoy);
                        fooled.add(mob);
                    }
                }
            }
            TwoFx.p(bodyAt, Particle.WARPED_SPORE, 3, 0.3, 0.5, 0.3, 0);
            TwoFx.dust(bodyAt.clone().add(0, (t % 6) * 0.25 - 0.6, 0), WARP, 1f, 2, 0.25);
            if (t % 4 == 0) TwoFx.p(bodyAt, Particle.REVERSE_PORTAL, 4, 0.2, 0.02);
            return true;
        }, () -> {
            TwoFx.kill(headD);
            TwoFx.kill(body);
            TwoFx.kill(decoy);
            for (Mob mob : fooled) if (mob.isValid()) mob.setTarget(null);
            Location at = bodyAt.clone();
            TwoFx.p(at, Particle.REVERSE_PORTAL, 60, 0.3, 0.25);
            TwoFx.p(at, Particle.EXPLOSION, 1, 0, 0);
            TwoFx.flash(at, WARP);
            TwoFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.6f);
            TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.4f);
            if (!c.isValid()) return;
            for (LivingEntity v : TwoFx.near(c, at, radius)) {
                Damage.deal(c, v, damage);
                Damage.knock(v, at, 0.6, 0.3);
            }
        });
        return true;
    }

    // ================================================================== scar_step

    private static final class Scar {
        final Location at;
        final BlockDisplay display;
        final long until;
        boolean done;

        Scar(Location at, BlockDisplay display, long until) { this.at = at; this.display = display; this.until = until; }
    }

    private static final Map<UUID, Scar> SCARS = new HashMap<>();

    private static boolean scarStep(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        String key = TwoFx.key(ctx);
        int cd = ctx.ability().cooldown;
        Scar s = SCARS.get(c.getUniqueId());
        if (s != null && !s.done && TwoFx.now() <= s.until) {
            if (!s.at.getWorld().equals(c.getWorld())) {
                TwoFx.bar(ctx.player(), "Your scar is in another world", 0xA23BFF);
                return false;
            }
            s.done = true;
            SCARS.remove(c.getUniqueId());
            Location depart = c.getLocation();
            Location dest = s.at.clone();
            dest.setYaw(depart.getYaw());
            dest.setPitch(depart.getPitch());
            TwoFx.trail(TwoFx.center(c), dest.clone().add(0, 1, 0), SCAR, 5);
            c.teleport(dest);
            c.setFallDistance(0);
            TwoFx.kill(s.display);
            TwoFx.p(dest.clone().add(0, 1, 0), Particle.PORTAL, 40, 0.3, 0.6);
            TwoFx.sound(dest, Sound.BLOCK_GLASS_BREAK, 0.9f, 0.6f);
            TwoFx.sound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.8f);
            fireRing(c, depart, ctx.num("fire_radius", 3), ctx.num("damage", 4), (int) (ctx.num("ignite_seconds", 3) * 20));
            return true;
        }
        int window = (int) Math.max(20, ctx.num("window", 200));
        Location at = c.getLocation();
        Location mid = at.clone().add(0, 1, 0);
        BlockDisplay d = TwoFx.blockDisplay(mid, Material.PURPLE_STAINED_GLASS.createBlockData(), new Vector3f(0.05f, 0.1f, 0.05f));
        d.setRotation(at.getYaw(), 0);
        d.setGlowing(true);
        d.setGlowColorOverride(SCAR);
        TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(1f, 2f, 0.1f), 5);
        Scar scar = new Scar(at.clone(), d, TwoFx.now() + window);
        Scar old = SCARS.put(c.getUniqueId(), scar);
        if (old != null) TwoFx.kill(old.display);
        TwoFx.p(mid, Particle.PORTAL, 40, 0.3, 0.8, 0.3, 0.6);
        TwoFx.sound(at, Sound.BLOCK_PORTAL_TRIGGER, 0.3f, 1.8f);
        TwoFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1f, 0.6f);
        TwoFx.bar(ctx.player(), "Portal scar torn · use again to return", 0xC77DFF);
        TwoFx.later(1, () -> TwoFx.setCooldown(c, key, 20));
        TwoFx.loop(4, 4, t -> {
            if (scar.done || !d.isValid() || TwoFx.now() > scar.until || !c.isValid() || c.isDead()) return false;
            TwoFx.p(mid, Particle.PORTAL, 6, 0.2, 0.6, 0.2, 0.3);
            if (t % 5 == 0) TwoFx.dust(mid, SCAR, 1.2f, 3, 0.4);
            return true;
        }, () -> {
            if (scar.done) return;
            SCARS.remove(c.getUniqueId(), scar);
            TwoFx.kill(d);
            TwoFx.p(mid, Particle.REVERSE_PORTAL, 20, 0.2, 0.05);
            if (c.isValid()) TwoFx.setCooldown(c, key, cd);
        });
        return true;
    }

    private static void fireRing(LivingEntity c, Location at, double radius, double damage, int igniteTicks) {
        TwoFx.sound(at, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.8f);
        TwoFx.sound(at, Sound.BLOCK_FIRE_AMBIENT, 1.5f, 1f);
        Set<LivingEntity> hit = new HashSet<>();
        TwoFx.loop(0, 2, t -> {
            if (t > 5 || !at.isChunkLoaded()) return false;
            double r = radius * (0.4 + 0.12 * t);
            TwoFx.ring(at.clone().add(0, 0.2, 0), r, (int) (r * 10), l -> TwoFx.p(l, Particle.FLAME, 1, 0.02, 0.01));
            if (t % 2 == 0) TwoFx.ringDust(at.clone().add(0, 0.6, 0), r * 0.85, SCAR, 1.2f);
            if (c.isValid()) {
                for (LivingEntity v : TwoFx.near(c, at, r + 0.3)) {
                    if (!hit.add(v)) continue;
                    Damage.deal(c, v, damage);
                    v.setFireTicks(Math.max(v.getFireTicks(), igniteTicks));
                }
            }
            return true;
        }, null);
    }

    // ================================================================== updraft

    private static boolean updraft(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double launch = ctx.num("launch", 1.4);
        int window = (int) ctx.num("window", 60);
        double perBlock = ctx.num("per_block", 2);
        double max = ctx.num("max_damage", 20);
        Location base = c.getLocation();
        c.setVelocity(c.getVelocity().setY(launch));
        for (LivingEntity v : TwoFx.near(c, base, ctx.num("push_radius", 4))) {
            Vector out = v.getLocation().toVector().subtract(base.toVector()).setY(0);
            if (out.lengthSquared() < 1e-3) out = new Vector(1, 0, 0);
            TwoFx.push(v, out.normalize().multiply(1.0).setY(0.3));
        }
        TwoFx.p(base.clone().add(0, 0.3, 0), Particle.GUST_EMITTER_SMALL, 1, 0, 0);
        TwoFx.p(base.clone().add(0, 0.3, 0), Particle.GUST, 4, 0.8, 0.1, 0.8, 0);
        TwoFx.sound(base, Sound.ENTITY_BREEZE_WIND_BURST, 1.4f, 0.9f);
        TwoFx.noFall(c, window + 2);
        double[] apex = {c.getLocation().getY()};
        TwoFx.loop(2, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            if (t >= window) {
                TwoFx.NO_FALL.remove(c.getUniqueId());
                return false;
            }
            Location l = c.getLocation();
            apex[0] = Math.max(apex[0], l.getY());
            if (t % 2 == 0 && !c.isOnGround()) {
                TwoFx.p(l, Particle.SMALL_GUST, 1, 0.2, 0);
                TwoFx.dust(l.clone().add(0, -0.3, 0), WIND, 1.1f, 2, 0.3);
            }
            if (t > 3 && c.isOnGround()) {
                double fallen = Math.max(0, apex[0] - l.getY());
                slam(c, l, Math.min(max, perBlock * fallen), fallen);
                return false;
            }
            return true;
        }, null);
        return true;
    }

    private static void slam(LivingEntity c, Location at, double damage, double fallen) {
        BlockData ground = TwoFx.groundData(at);
        TwoFx.ring(at.clone().add(0, 0.1, 0), 2, 16, l -> TwoFx.block(l, ground, 3, 0.2));
        TwoFx.ring(at.clone().add(0, 0.1, 0), 3, 22, l -> TwoFx.block(l, ground, 2, 0.2));
        TwoFx.p(at.clone().add(0, 0.3, 0), Particle.GUST, 3, 1, 0.1, 1, 0);
        if (fallen > 6) TwoFx.p(at, Particle.EXPLOSION, 1, 0, 0);
        TwoFx.sound(at, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.4f, 1f);
        TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.4f, 1.6f);
        if (damage <= 0) return;
        for (LivingEntity v : TwoFx.near(c, at, 3)) {
            Damage.deal(c, v, damage);
            v.setVelocity(v.getVelocity().setY(0.5));
        }
        if (c instanceof Player p) TwoFx.bar(p, "Slam · " + (int) fallen + " blocks · " + (int) damage + " damage", 0xE6F4FF);
    }

    // ================================================================== sunlance_descent

    private static boolean sunlance(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double launch = ctx.num("launch", 1.6);
        double radius = ctx.num("radius", 5);
        double damage = ctx.num("damage", 18);
        int ignite = (int) (ctx.num("ignite_seconds", 5) * 20);
        Location base = c.getLocation();
        c.setVelocity(TwoFx.flat(c).multiply(0.25).setY(launch));
        TwoFx.noFall(c, 140);
        TwoFx.p(base.clone().add(0, 0.2, 0), Particle.FLAME, 40, 0.5, 0.15);
        TwoFx.p(base, Particle.EXPLOSION, 1, 0, 0);
        TwoFx.sound(base, Sound.ITEM_FIRECHARGE_USE, 1.4f, 0.7f);
        TwoFx.sound(base, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.7f);
        boolean[] diving = {false};
        BlockDisplay[] star = {null};
        TwoFx.loop(1, 1, t -> {
            if (!c.isValid() || c.isDead() || t > 110) return false;
            Location l = c.getLocation();
            if (!diving[0]) {
                TwoFx.p(l, Particle.FLAME, 3, 0.2, 0.02);
                if (c.getVelocity().getY() <= 0.05 || t >= 20) {
                    diving[0] = true;
                    star[0] = TwoFx.blockDisplay(l, Material.SHROOMLIGHT.createBlockData(), 0.9f);
                    star[0].setGlowing(true);
                    star[0].setGlowColorOverride(STAR);
                    TwoFx.spin(star[0], new Vector3f(1, 1, 0), 0.5f, new Vector3f(0.9f), new Quaternionf(), true, i -> diving[0]);
                    TwoFx.sound(l, Sound.ENTITY_BLAZE_SHOOT, 1.4f, 0.6f);
                    TwoFx.flash(l, STAR);
                }
                return true;
            }
            Vector h = TwoFx.flat(c).multiply(0.45);
            c.setVelocity(new Vector(h.getX(), -1.5, h.getZ()));
            if (star[0] != null && star[0].isValid()) star[0].teleport(l.clone().add(0, 0.4, 0));
            TwoFx.p(l.clone().add(0, 1, 0), Particle.FLAME, 8, 0.25, 0.05);
            TwoFx.p(l.clone().add(0, 1.5, 0), Particle.LAVA, 1, 0.2, 0);
            TwoFx.dust(l.clone().add(0, 2, 0), STAR, 2f, 3, 0.25);
            TwoFx.trail(l.clone().add(0, 6, 0), l.clone().add(0, 1, 0), Color.fromRGB(0xFFE14A), 5);
            boolean ground = c.isOnGround() || TwoFx.clear(l.clone().add(0, 0.2, 0), new Vector(0, -1, 0), 1.6) < 1.5;
            if (ground) {
                impact(c, l, radius, damage, ignite, damageHit);
                return false;
            }
            return true;
        }, () -> {
            diving[0] = false;
            if (star[0] != null) TwoFx.kill(star[0]);
        });
        return true;
    }

    private static void impact(LivingEntity c, Location at, double radius, double damage, int ignite,
                               java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        Location g = TwoFx.ground(at);
        BlockData ground = TwoFx.groundData(g);
        TwoFx.flash(g.clone().add(0, 1, 0), STAR);
        TwoFx.p(g, Particle.EXPLOSION_EMITTER, 1, 0, 0);
        TwoFx.p(g.clone().add(0, 0.5, 0), Particle.FLAME, 60, 0.6, 0.3);
        TwoFx.p(g.clone().add(0, 0.5, 0), Particle.LAVA, 14, 1, 0);
        TwoFx.sound(g, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.8f);
        TwoFx.sound(g, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.2f, 0.6f);
        TwoFx.loop(0, 1, t -> {
            if (t > 5) return false;
            double r = radius * (t + 1) / 6.0;
            TwoFx.ring(g.clone().add(0, 0.2, 0), r, (int) Math.min(60, r * 9), l -> TwoFx.p(l, Particle.FLAME, 1, 0.02, 0.02));
            TwoFx.ring(g.clone().add(0, 0.1, 0), r, (int) Math.min(30, r * 4), l -> TwoFx.block(l, ground, 1, 0.2));
            return true;
        }, null);
        for (LivingEntity v : TwoFx.near(c, g, radius)) {
            damageHit.accept(v, damage);
            v.setFireTicks(Math.max(v.getFireTicks(), ignite));
            v.setVelocity(v.getVelocity().setY(0.6));
        }
    }

    // ================================================================== riptide_surge

    private static boolean riptide(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int duration = (int) Math.max(1, ctx.num("duration", 60));
        double speed = ctx.num("speed", 0.8);
        double damage = ctx.num("damage", 8);
        double push = ctx.num("push", 1.2);
        Set<LivingEntity> hit = new HashSet<>();
        c.setRiptiding(true);
        Location base = c.getLocation();
        TwoFx.sound(base, Sound.ITEM_TRIDENT_RIPTIDE_3, 1.4f, 1f);
        TwoFx.sound(base, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.2f, 0.8f);
        TwoFx.p(base.clone().add(0, 0.5, 0), Particle.SPLASH, 60, 0.8, 0.3);
        TwoFx.loop(1, 1, t -> {
            if (!c.isValid() || c.isDead() || t >= duration) return false;
            Vector d = TwoFx.dir(ctx);
            Location centre = TwoFx.center(c);
            if (TwoFx.clear(centre, d, speed + 0.6) < speed + 0.4) {
                TwoFx.p(centre, Particle.SPLASH, 50, 0.6, 0.3);
                TwoFx.sound(centre, Sound.ENTITY_GENERIC_SPLASH, 1.2f, 0.7f);
                return false;
            }
            c.setVelocity(d.clone().multiply(speed));
            c.setFallDistance(0);
            if (!c.isRiptiding()) c.setRiptiding(true);
            TwoFx.p(centre, Particle.SPLASH, 6, 0.4, 0.1);
            TwoFx.p(centre, Particle.BUBBLE_POP, 3, 0.4, 0.05);
            Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
            side.normalize();
            Vector up = side.clone().crossProduct(d).normalize();
            double a = t * 0.8;
            for (int k = 0; k < 2; k++) {
                double ang = a + Math.PI * k;
                Location pt = centre.clone().subtract(d.clone().multiply(0.6))
                        .add(side.clone().multiply(Math.cos(ang) * 1.1)).add(up.clone().multiply(Math.sin(ang) * 1.1));
                TwoFx.dust(pt, k == 0 ? TIDE : Color.fromRGB(0xBFE6FF), 1.3f, 1, 0);
                TwoFx.p(pt, Particle.FISHING, 1, 0.02, 0);
            }
            if (t % 10 == 0) TwoFx.sound(centre, Sound.ENTITY_GENERIC_SWIM, 0.8f, 0.8f);
            for (LivingEntity v : TwoFx.near(c, centre, 1.8)) {
                if (!hit.add(v)) continue;
                Damage.deal(c, v, damage);
                Vector to = v.getLocation().toVector().subtract(c.getLocation().toVector());
                double sign = to.dot(side) >= 0 ? 1 : -1;
                TwoFx.push(v, side.clone().multiply(push * sign).setY(0.35));
                TwoFx.p(TwoFx.center(v), Particle.SPLASH, 20, 0.3, 0.2);
                TwoFx.sound(v.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 1f, 1.2f);
            }
            return true;
        }, () -> {
            if (c.isValid()) {
                c.setRiptiding(false);
                TwoFx.noFall(c, 40);
                TwoFx.p(TwoFx.center(c), Particle.SPLASH, 30, 0.5, 0.2);
            }
        });
        return true;
    }

    // ================================================================== root_slingshot

    private static boolean rootSlingshot(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 18);
        Location eye = c.getEyeLocation();
        Vector d = TwoFx.dir(ctx);
        World w = c.getWorld();
        RayTraceResult r = w.rayTrace(eye, d, range, FluidCollisionMode.NEVER, true, 0.4, e -> e instanceof LivingEntity && TwoFx.foe(c, e));
        if (r == null) return false;
        if (r.getHitEntity() instanceof LivingEntity t) {
            vineLine(eye, TwoFx.center(t));
            TwoFx.sound(t.getLocation(), Sound.BLOCK_MANGROVE_ROOTS_PLACE, 1.4f, 0.8f);
            TwoFx.sound(t.getLocation(), Sound.ITEM_CROSSBOW_HIT, 0.8f, 0.7f);
            if (TwoFx.isBoss(t)) {
                Damage.deal(c, t, 4);
                return true;
            }
            int ticks = (int) ctx.num("root_ticks", 40);
            TwoHold.root(t, ticks);
            rootDisplays(t, ticks);
            return true;
        }
        Player p = ctx.player();
        if (p == null) return false;
        Location anchor = r.getHitPosition().toLocation(w);
        double pull = ctx.num("pull_speed", 1.1);
        double fling = ctx.num("fling", 1.6);
        boolean[] wasSneaking = {p.isSneaking()};
        TwoFx.sound(anchor, Sound.BLOCK_MANGROVE_ROOTS_PLACE, 1.4f, 1f);
        TwoFx.sound(eye, Sound.ENTITY_FISHING_BOBBER_THROW, 1f, 0.7f);
        TwoFx.block(anchor, Material.MOSS_BLOCK.createBlockData(), 10, 0.2);
        TwoFx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !p.getWorld().equals(w) || t > 60) return false;
            Location from = p.getEyeLocation().add(0, -0.3, 0);
            Vector to = anchor.toVector().subtract(from.toVector());
            double dist = to.length();
            boolean sneakPress = p.isSneaking() && !wasSneaking[0];
            wasSneaking[0] = p.isSneaking();
            if (dist <= 2 || sneakPress) {
                p.setVelocity(p.getEyeLocation().getDirection().normalize().multiply(fling));
                TwoFx.noFall(p, 200);
                TwoFx.sound(from, Sound.ENTITY_BREEZE_JUMP, 1f, 1.2f);
                TwoFx.sound(from, Sound.BLOCK_VINE_BREAK, 1f, 0.8f);
                TwoFx.p(from, Particle.CLOUD, 8, 0.2, 0.05);
                return false;
            }
            if (TwoFx.clear(from, to.clone().normalize(), dist) < dist - 0.8) {
                TwoFx.sound(from, Sound.BLOCK_VINE_BREAK, 1.2f, 0.6f);
                TwoFx.p(from.clone().add(to.clone().normalize()), Particle.ITEM_SLIME, 4, 0.2, 0.02);
                return false;
            }
            p.setVelocity(to.normalize().multiply(pull));
            p.setFallDistance(0);
            if (t % 2 == 0) vineLine(from, anchor);
            return true;
        }, null);
        return true;
    }

    private static void vineLine(Location a, Location b) {
        double len = a.distance(b);
        double step = Math.max(0.5, len / 40);
        TwoFx.line(a, b, step, l -> TwoFx.dust(l, VINE, 0.9f, 1, 0.02));
    }

    private static void rootDisplays(LivingEntity t, int ticks) {
        Location feet = t.getLocation();
        float w = (float) t.getWidth() + 0.9f;
        List<Display> parts = new ArrayList<>();
        BlockDisplay moss = TwoFx.blockDisplay(feet.clone().add(0, 0.04, 0), Material.MOSS_CARPET.createBlockData(), new Vector3f(w, 0.06f, w));
        parts.add(moss);
        for (int i = 0; i < 3; i++) {
            double a = Math.PI * 2 * i / 3;
            Location at = feet.clone().add(Math.cos(a) * w * 0.35, 0.5, Math.sin(a) * w * 0.35);
            BlockDisplay root = TwoFx.blockDisplay(at, Material.MANGROVE_ROOTS.createBlockData(), new Vector3f(0.01f));
            Quaternionf q = new Quaternionf().rotateY((float) -a).rotateZ((float) Math.toRadians(20));
            TwoFx.morphCentered(root, q, new Vector3f(0.35f, Math.min(1.6f, (float) t.getHeight() * 0.7f), 0.35f), 4);
            parts.add(root);
        }
        TwoFx.block(feet.clone().add(0, 0.3, 0), Material.MOSS_BLOCK.createBlockData(), 16, 0.4);
        TwoFx.loop(5, 5, i -> {
            if (i * 5 >= ticks || !t.isValid() || t.isDead()) return false;
            TwoFx.dust(feet.clone().add(0, 0.3, 0), VINE, 1f, 3, w * 0.3);
            return true;
        }, () -> {
            for (Display d : parts) {
                if (!d.isValid()) continue;
                TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(0.01f), 6);
                TwoFx.later(6, () -> TwoFx.kill(d));
            }
            TwoFx.sound(feet, Sound.BLOCK_MANGROVE_ROOTS_BREAK, 1f, 1f);
        });
    }
}
