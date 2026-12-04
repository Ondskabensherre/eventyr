package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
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
 * Bows, crossbows and thrown weapons: magnetic_salvo, signal_frost, wingshadow, ricochet_hymn, splinterburst,
 * reefbloom and rocket_fist.
 */
final class TwoRanged implements Listener {

    private static final NamespacedKey SIGNAL = Keys.key("signal_frost");
    private static final Color IRON = Color.fromRGB(0x8A8F96);
    private static final Color FROST = Color.fromRGB(0x9FE3FF);
    private static final Color SHADOW = Color.fromRGB(0x141018);
    private static final Color SAND = Color.fromRGB(0xE3C27A);
    private static final Color AMETHYST = Color.fromRGB(0xB57BFF);

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoRanged(), Eventyr.get());
        TwoFx.onShutdown(() -> { MAGNET.clear(); AWAY.clear(); });
        m.registerSignature("magnetic_salvo", TwoRanged::magneticSalvo);
        m.registerSignature("signal_frost", TwoRanged::signalFrost);
        m.registerSignature("wingshadow", TwoRanged::wingshadow);
        m.registerSignature("ricochet_hymn", TwoRanged::ricochet);
        m.registerSignature("splinterburst", TwoRanged::splinterburst);
        m.registerSignature("reefbloom", TwoRanged::reefbloom);
        m.registerSignature("rocket_fist", TwoRanged::rocketFist);
    }

    /** Flies a display back to {@code to} through blocks, then removes it and runs {@code arrive}. */
    static void flyBack(Display d, Location from, LivingEntity to, double speed, boolean orient, Color trail, Runnable arrive) {
        Location pos = from.clone();
        TwoFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(to.getUniqueId(), () -> pos, t -> {
            if (d == null || !d.isValid() || !to.isValid() || to.isDead() || !to.getWorld().equals(pos.getWorld()) || t > 120) return false;
            Location hand = TwoFx.center(to).add(0, 0.3, 0);
            Vector v = hand.toVector().subtract(pos.toVector());
            if (v.length() <= speed + 0.5) return false;
            v.normalize();
            Location next = pos.clone().add(v.clone().multiply(speed));
            if (trail != null) TwoFx.line(pos, next, 0.6, l -> TwoFx.dust(l, trail, 0.8f, 1, 0.02));
            pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
            Location l = pos.clone();
            if (orient) l.setDirection(v);
            else { l.setYaw(0); l.setPitch(0); }
            d.teleport(l);
            return true;
        }), () -> {
            TwoFx.kill(d);
            if (arrive != null) arrive.run();
        });
    }

    // ================================================================== magnetic_salvo

    private static final class Magnet {
        LivingEntity target;
        long last;
        int stacks;
    }

    private static final Map<UUID, Magnet> MAGNET = new HashMap<>();

    private static boolean magneticSalvo(AbilityContext ctx) {
        if (!(ctx.projectile() instanceof AbstractArrow arrow)) return true;
        LivingEntity c = ctx.caster();
        Magnet mg = MAGNET.get(c.getUniqueId());
        double seek = ctx.num("seek_radius", 3);
        double homing = ctx.num("homing", 0.15);
        TwoFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> arrow.getLocation(), t -> {
            if (!arrow.isValid() || arrow.isInBlock() || t > 80) return false;
            Location pos = arrow.getLocation();
            TwoFx.dust(pos, IRON, 0.8f, 1, 0.02);
            if (mg == null || mg.target == null || !mg.target.isValid() || mg.target.isDead() || !mg.target.getWorld().equals(pos.getWorld())) return true;
            Vector vel = arrow.getVelocity();
            double speed = vel.length();
            if (speed < 0.2) return true;
            Vector vd = vel.clone().multiply(1 / speed);
            Vector to = TwoFx.center(mg.target).toVector().subtract(pos.toVector());
            double along = to.dot(vd);
            if (along <= 0) return true;
            double off = to.clone().subtract(vd.clone().multiply(along)).length();
            if (off > seek + mg.target.getWidth() / 2) return true;
            Vector nd = vd.multiply(1 - homing).add(to.normalize().multiply(homing)).normalize();
            arrow.setVelocity(nd.multiply(speed));
            if (t % 2 == 0) TwoFx.p(pos, Particle.ELECTRIC_SPARK, 1, 0.02, 0);
            return true;
        }), null);
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArrowDamage(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof AbstractArrow a) || !(a.getShooter() instanceof LivingEntity shooter)) return;
        if (!(e.getEntity() instanceof LivingEntity v)) return;
        String weapon = a.getPersistentDataContainer().get(Keys.PROJECTILE_WEAPON, PersistentDataType.STRING);
        if (weapon == null || !weapon.equals(TwoFx.itemOf("magnetic_salvo"))) return;
        Magnet mg = MAGNET.computeIfAbsent(shooter.getUniqueId(), u -> new Magnet());
        long now = TwoFx.now();
        double per = TwoFx.param("magnetic_salvo", "stack_damage", 2);
        int cap = (int) Math.floor(TwoFx.param("magnetic_salvo", "max_bonus", 8) / Math.max(0.01, per));
        if (v.equals(mg.target) && now - mg.last <= TwoFx.param("magnetic_salvo", "stack_window", 60)) mg.stacks = Math.min(cap, mg.stacks + 1);
        else mg.stacks = 0;
        mg.target = v;
        mg.last = now;
        double bonus = mg.stacks * per;
        if (bonus > 0) e.setDamage(e.getDamage() + bonus);
        Location at = TwoFx.center(v);
        TwoFx.block(at, Material.IRON_BLOCK.createBlockData(), 6, 0.2);
        TwoFx.sound(at, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.7f, 1.9f);
        TwoFx.sound(at, Sound.BLOCK_CHAIN_HIT, 0.6f, 1.4f + mg.stacks * 0.1f);
        if (shooter instanceof Player p) TwoFx.bar(p, "Magnetised ×" + (mg.stacks + 1) + (bonus > 0 ? "  +" + (int) bonus + " dmg" : ""), 0xB8C0CC);
    }

    // ================================================================== signal_frost

    private static boolean signalFrost(AbilityContext ctx) {
        Projectile pr = ctx.projectile();
        if (pr == null) return false;
        pr.getPersistentDataContainer().set(SIGNAL, PersistentDataType.STRING, ctx.caster().getUniqueId().toString());
        TwoFx.loop(1, 1, t -> {
            if (!pr.isValid() || t > 80 || (pr instanceof AbstractArrow a && a.isInBlock())) return false;
            TwoFx.p(pr.getLocation(), Particle.SNOWFLAKE, 1, 0.02, 0);
            return true;
        }, null);
        return true;
    }

    @EventHandler
    public void onSignalHit(ProjectileHitEvent e) {
        String owner = e.getEntity().getPersistentDataContainer().get(SIGNAL, PersistentDataType.STRING);
        if (owner == null) return;
        e.getEntity().getPersistentDataContainer().remove(SIGNAL);
        LivingEntity shooter = e.getEntity().getShooter() instanceof LivingEntity le ? le : null;
        if (shooter == null || !shooter.getUniqueId().toString().equals(owner)) return;
        Location at;
        if (e.getHitEntity() != null) at = e.getHitEntity().getLocation();
        else if (e.getHitBlock() != null && e.getHitBlockFace() != null)
            at = e.getHitBlock().getRelative(e.getHitBlockFace()).getLocation().add(0.5, 0, 0.5);
        else at = e.getEntity().getLocation();
        beacon(shooter, TwoFx.ground(at));
    }

    private static void beacon(LivingEntity shooter, Location base) {
        int ticks = (int) TwoFx.param("signal_frost", "beacon_ticks", 100);
        double radius = TwoFx.param("signal_frost", "radius", 5);
        Location top = base.clone().add(0, 1.3, 0);
        ItemDisplay ice = TwoFx.itemDisplay(top, new org.bukkit.inventory.ItemStack(Material.BLUE_ICE), 0.55f);
        ice.setGlowing(true);
        ice.setGlowColorOverride(FROST);
        BlockDisplay beam = TwoFx.blockDisplay(base.clone().add(0, 1.5, 0), Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), new Vector3f(0.12f, 0.01f, 0.12f));
        TwoFx.morphCentered(beam, new Quaternionf(), new Vector3f(0.12f, 3f, 0.12f), 6);
        boolean[] alive = {true};
        TwoFx.spin(ice, new Vector3f(0, 1, 0), 0.12f, new Vector3f(0.55f), new Quaternionf().rotationXYZ(0.6f, 0, 0.6f), false, i -> alive[0]);
        TwoFx.sound(base, Sound.BLOCK_GLASS_PLACE, 1f, 1.5f);
        TwoFx.sound(base, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 1.2f);
        TwoFx.p(top, Particle.SNOWFLAKE, 30, 0.4, 0.08);
        Player owner = shooter instanceof Player p ? p : null;
        TwoFx.loop(1, 2, t -> {
            if (t * 2 >= ticks || !base.isChunkLoaded() || !shooter.isValid()) return false;
            TwoFx.p(top, Particle.SNOWFLAKE, 3, 0.25, 0.02);
            if (t % 5 == 0) {
                TwoFx.ringDust(base.clone().add(0, 0.15, 0), radius, FROST, 1.0f);
                if (t % 10 == 0) TwoFx.sound(base, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, 1.5f);
                List<Player> viewers = owner != null ? new ArrayList<>(TwoGlow.team(owner)) : List.of();
                for (LivingEntity v : TwoFx.near(shooter, base, radius)) {
                    TwoFx.effect(v, PotionEffectType.SLOWNESS, 20, 1);
                    if (!viewers.isEmpty()) TwoGlow.mark(viewers, v, 22, FROST);
                    TwoFx.p(TwoFx.center(v), Particle.SNOWFLAKE, 3, 0.3, 0.01);
                }
            }
            return true;
        }, () -> {
            alive[0] = false;
            TwoFx.kill(ice);
            TwoFx.kill(beam);
            TwoFx.block(top, Material.BLUE_ICE.createBlockData(), 16, 0.3);
            TwoFx.sound(base, Sound.BLOCK_GLASS_BREAK, 0.8f, 1.4f);
        });
    }

    // ================================================================== wingshadow

    private static boolean wingshadow(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (c.isOnGround() || !(ctx.projectile() instanceof AbstractArrow orig)) return false;
        int split = (int) Math.max(1, ctx.num("split", 3));
        double spread = ctx.num("spread", 8);
        Vector vel = orig.getVelocity();
        float force = ctx.event() instanceof EntityShootBowEvent sb ? sb.getForce() : 1f;
        boolean crit = orig.isCritical();
        int fire = orig.getFireTicks();
        orig.remove();
        for (int i = 0; i < split; i++) {
            double yaw = split == 1 ? 0 : -spread + 2 * spread * i / (split - 1);
            Vector v = vel.clone().rotateAroundY(Math.toRadians(yaw));
            Arrow a = c.launchProjectile(Arrow.class, v);
            a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            a.setCritical(crit);
            if (fire > 0) a.setFireTicks(fire);
            AbilityModule m = AbilityModule.get();
            if (m != null && ctx.def() != null) m.tagProjectile(a, ctx.def(), force);
            Double pd = a.getPersistentDataContainer().get(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE);
            if (pd != null) a.getPersistentDataContainer().set(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE, pd * 0.7);
            a.setDamage(a.getDamage() * 0.7);
            TwoFx.loop(1, 1, t -> {
                if (!a.isValid() || a.isInBlock() || t > 60) return false;
                TwoFx.dust(a.getLocation(), SHADOW, 1.1f, 2, 0.05);
                if (t % 3 == 0) TwoFx.p(a.getLocation(), Particle.SQUID_INK, 1, 0.02, 0);
                return true;
            }, null);
        }
        TwoFx.effect(c, PotionEffectType.SLOW_FALLING, (int) ctx.num("slow_fall_ticks", 40), 0);
        Location at = c.getLocation().add(0, 1, 0);
        TwoFx.dust(at, SHADOW, 1.8f, 14, 0.5);
        TwoFx.p(at, Particle.SQUID_INK, 6, 0.4, 0.02);
        TwoFx.sound(at, Sound.ENTITY_PHANTOM_FLAP, 1f, 0.7f);
        TwoFx.sound(at, Sound.ENTITY_ARROW_SHOOT, 0.8f, 0.6f);
        return true;
    }

    // ================================================================== ricochet_hymn

    private static boolean ricochet(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector d = TwoFx.dir(ctx);
        Location from = c.getEyeLocation().add(d.clone().multiply(0.8)).add(0, -0.2, 0);
        String model = ctx.def() != null ? ctx.def().id : "sandsworn_chakram";
        ItemDisplay disc = TwoFx.itemDisplay(from, TwoFx.itemModel(model), 0.9f);
        boolean[] alive = {true};
        TwoFx.spin(disc, new Vector3f(0, 1, 0), 0.7f, new Vector3f(0.9f), new Quaternionf().rotationX((float) Math.PI / 2), false, i -> alive[0]);
        TwoFx.sound(from, Sound.ITEM_TRIDENT_THROW, 1f, 1.5f);
        TwoFx.sound(from, Sound.BLOCK_NOTE_BLOCK_HARP, 0.8f, 1f);
        Chakram ch = new Chakram(c, disc, alive, ctx.num("damage", 7), (int) ctx.num("bounces", 3),
                ctx.num("bounce_radius", 8), ctx.num("falloff", 0.15));
        ch.fly(from, d, null, ctx.num("range", 20));
        return true;
    }

    private static final class Chakram {
        final LivingEntity c;
        final ItemDisplay disc;
        final boolean[] alive;
        final double damage, bounceRadius, falloff;
        final int bounces;
        final Set<LivingEntity> hit = new HashSet<>();
        int hits;
        boolean reflected;

        Chakram(LivingEntity c, ItemDisplay disc, boolean[] alive, double damage, int bounces, double bounceRadius, double falloff) {
            this.c = c; this.disc = disc; this.alive = alive; this.damage = damage; this.bounces = bounces;
            this.bounceRadius = bounceRadius; this.falloff = falloff;
        }

        void fly(Location from, Vector dir, LivingEntity seek, double range) {
            BlockData sand = Material.SAND.createBlockData();
            TwoMissile m = new TwoMissile(c, from, dir).speed(1.2).range(range).radius(0.4).visual(disc, false)
                    .ignore(hit)
                    .trail(l -> {
                        if (TwoFx.rnd().nextInt(2) == 0) l.getWorld().spawnParticle(Particle.FALLING_DUST, l, 1, 0.1, 0.05, 0.1, 0, sand);
                        if (TwoFx.rnd().nextInt(4) == 0) TwoFx.dust(l, SAND, 0.8f, 1, 0.05);
                    })
                    .impact((at, victim, face) -> {
                        if (victim != null) {
                            double dmg = damage * Math.max(0.1, 1 - falloff * hits);
                            Damage.deal(c, victim, dmg);
                            hit.add(victim);
                            float pitch = (float) Math.pow(2, hits / 12.0);
                            TwoFx.sound(at, Sound.BLOCK_NOTE_BLOCK_HARP, 1.2f, Math.min(2f, pitch));
                            TwoFx.sound(at, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5f + hits * 0.15f, Math.min(2f, pitch));
                            TwoFx.p(at, Particle.CRIT, 10, 0.2, 0.2);
                            TwoFx.dust(at, SAND, 1.4f, 6, 0.25);
                            hits++;
                            if (hits <= bounces) {
                                LivingEntity next = nextTarget(at);
                                if (next != null) {
                                    Vector to = TwoFx.center(next).toVector().subtract(at.toVector()).normalize();
                                    fly(at, to, next, bounceRadius + 4);
                                    return;
                                }
                            }
                        } else if (face != null && !reflected) {
                            reflected = true;
                            Vector n = new Vector(face.getModX(), face.getModY(), face.getModZ());
                            Vector out = TwoFx.reflect(dir, n);
                            TwoFx.sound(at, Sound.BLOCK_NOTE_BLOCK_HARP, 0.8f, 0.7f);
                            TwoFx.p(at, Particle.CRIT, 6, 0.15, 0.1);
                            fly(at.clone().add(n.multiply(0.2)), out, null, Math.max(4, range * 0.6));
                            return;
                        }
                        flyBack(disc, at, c, 1.5, false, SAND, () -> alive[0] = false);
                    });
            if (seek != null) m.homing(seek, 0.5);
            m.launch();
        }

        LivingEntity nextTarget(Location at) {
            for (LivingEntity e : TwoFx.near(c, at, bounceRadius)) {
                if (hit.contains(e)) continue;
                Location eye = TwoFx.center(e);
                Vector to = eye.toVector().subtract(at.toVector());
                double len = to.length();
                if (len < 0.1 || TwoFx.clear(at, to.normalize(), len) >= len - 0.3) return e;
            }
            return null;
        }
    }

    // ================================================================== splinterburst

    private static boolean splinterburst(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector d = TwoFx.dir(ctx);
        Location from = c.getEyeLocation().add(d.clone().multiply(0.8)).add(0, -0.2, 0);
        String model = ctx.def() != null ? ctx.def().id : "splintershard";
        ItemDisplay star = TwoFx.itemDisplay(from, TwoFx.itemModel(model), 0.8f);
        boolean[] alive = {true};
        TwoFx.spin(star, new Vector3f(0, 1, 0), 0.9f, new Vector3f(0.8f), new Quaternionf().rotationX((float) Math.PI / 2), false, i -> alive[0]);
        double damage = ctx.num("damage", 8);
        int shards = (int) Math.max(1, ctx.num("shards", 4));
        double shardDamage = ctx.num("shard_damage", 3);
        double shardRange = ctx.num("shard_range", 6);
        TwoFx.sound(from, Sound.ITEM_TRIDENT_THROW, 1f, 1.8f);
        new TwoMissile(c, from, d).speed(1.3).range(ctx.num("range", 20)).radius(0.4).visual(star, false)
                .trail(l -> { if (TwoFx.rnd().nextInt(2) == 0) TwoFx.dust(l, AMETHYST, 0.8f, 1, 0.03); })
                .impact((at, victim, face) -> {
                    if (victim != null) {
                        Damage.deal(c, victim, damage);
                        TwoFx.sound(at, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.3f, 1.2f);
                        TwoFx.p(at, Particle.CRIT, 12, 0.2, 0.25);
                        TwoFx.dust(at, AMETHYST, 1.5f, 8, 0.25);
                        Vector flat = d.clone().setY(0);
                        if (flat.lengthSquared() < 1e-4) flat = new Vector(1, 0, 0);
                        flat.normalize();
                        for (int i = 0; i < shards; i++) {
                            Vector sd = TwoFx.yaw(flat, 45 + 360.0 * i / shards);
                            Location sp = at.clone().add(sd.clone().multiply(0.4));
                            ItemDisplay shard = TwoFx.itemDisplay(sp, TwoFx.itemModel(model), 0.4f);
                            new TwoMissile(c, sp, sd).speed(1.0).range(shardRange).radius(0.35).visual(shard, false)
                                    .ignore(Set.of(victim))
                                    .trail(l -> TwoFx.dust(l, AMETHYST, 0.6f, 1, 0))
                                    .impact((l, h, f) -> {
                                        TwoFx.kill(shard);
                                        TwoFx.p(l, Particle.CRIT, 4, 0.1, 0.1);
                                        if (h != null) {
                                            Damage.deal(c, h, shardDamage);
                                            TwoFx.sound(l, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1f, 1.6f);
                                        }
                                    }).launch();
                        }
                    }
                    flyBack(star, at, c, 1.5, false, AMETHYST, () -> alive[0] = false);
                }).launch();
        return true;
    }

    // ================================================================== reefbloom

    private static final Material[] CORALS = {Material.TUBE_CORAL, Material.BRAIN_CORAL, Material.BUBBLE_CORAL,
            Material.FIRE_CORAL, Material.HORN_CORAL, Material.TUBE_CORAL_FAN, Material.FIRE_CORAL_FAN, Material.HORN_CORAL_FAN};
    private static final Material[] CORAL_BLOCKS = {Material.BRAIN_CORAL_BLOCK, Material.TUBE_CORAL_BLOCK, Material.BUBBLE_CORAL_BLOCK};

    private static boolean reefbloom(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector d = TwoFx.dir(ctx);
        Location from = c.getEyeLocation().add(d.clone().multiply(0.8));
        String model = ctx.def() != null ? ctx.def().id : "coralfang_glaive";
        ItemDisplay glaive = TwoFx.weaponDisplay(from, model, 1.2f);
        TwoFx.sound(from, Sound.ITEM_TRIDENT_THROW, 1.2f, 0.9f);
        new TwoMissile(c, from, d).speed(1.5).gravity(0.03).range(28).radius(0.5).visual(glaive, true)
                .trail(l -> {
                    if (TwoFx.rnd().nextInt(2) == 0) TwoFx.p(l, Particle.BUBBLE_POP, 1, 0.05, 0.01);
                    if (TwoFx.rnd().nextInt(3) == 0) TwoFx.dust(l, Color.fromRGB(0xFF6F91), 0.8f, 1, 0.05);
                })
                .impact((at, victim, face) -> {
                    reef(c, at, ctx.num("damage", 15), ctx.num("radius", 3), ctx.num("water_radius", 5),
                            ctx.num("spike_damage", 3), (int) ctx.num("duration", 60));
                    TwoFx.later(6, () -> flyBack(glaive, glaive.isValid() ? glaive.getLocation() : at, c, 1.6, true, null, null));
                }).launch();
        return true;
    }

    private static boolean wet(Location l) {
        for (Block b : new Block[]{l.getBlock(), l.getBlock().getRelative(0, -1, 0)}) {
            if (b.getType() == Material.WATER) return true;
            if (b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged()) return true;
        }
        return false;
    }

    private static void reef(LivingEntity c, Location impact, double damage, double radius, double waterRadius, double spike, int duration) {
        boolean water = wet(impact);
        double r = water ? waterRadius : radius;
        Location centre = water ? impact.clone() : TwoFx.ground(impact);
        List<Display> corals = new ArrayList<>();
        int count = (int) Math.min(16, 7 + r * 2);
        for (int i = 0; i < count; i++) {
            double a = Math.PI * 2 * i / count + TwoFx.rnd().nextDouble() * 0.4;
            double dist = r * (0.3 + 0.7 * Math.sqrt(TwoFx.rnd().nextDouble()));
            Location spot = centre.clone().add(Math.cos(a) * dist, 0.6, Math.sin(a) * dist);
            if (!water) spot = TwoFx.ground(spot);
            boolean block = i % 5 == 0;
            Material m = block ? CORAL_BLOCKS[TwoFx.rnd().nextInt(CORAL_BLOCKS.length)] : CORALS[TwoFx.rnd().nextInt(CORALS.length)];
            BlockData data = m.createBlockData();
            if (data instanceof Waterlogged wl) wl.setWaterlogged(false);
            float s = block ? 0.55f + TwoFx.rnd().nextFloat() * 0.3f : 1.2f + TwoFx.rnd().nextFloat() * 0.8f;
            Location place = spot.clone().add(0, s / 2, 0);
            BlockDisplay disp = TwoFx.blockDisplay(place, data, new Vector3f(0.01f));
            Quaternionf q = new Quaternionf().rotateY((float) (TwoFx.rnd().nextDouble() * Math.PI * 2))
                    .rotateX((float) Math.toRadians(TwoFx.rnd().nextInt(30) - 15));
            int delay = TwoFx.rnd().nextInt(5);
            TwoFx.later(delay, () -> TwoFx.morphCentered(disp, q, new Vector3f(s), 6));
            corals.add(disp);
        }
        TwoFx.p(centre.clone().add(0, 0.5, 0), water ? Particle.BUBBLE_COLUMN_UP : Particle.SPLASH, 40, r * 0.4, 0.2);
        TwoFx.p(centre.clone().add(0, 0.5, 0), Particle.BUBBLE_POP, 20, r * 0.4, 0.05);
        TwoFx.sound(centre, Sound.BLOCK_CORAL_BLOCK_PLACE, 1.4f, 0.7f);
        TwoFx.sound(centre, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 0.8f, 1.2f);
        TwoFx.sound(centre, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_INSIDE, 1f, 1f);
        BlockData coralDust = Material.BRAIN_CORAL_BLOCK.createBlockData();
        for (LivingEntity v : TwoFx.near(c, centre, r)) {
            Damage.deal(c, v, damage);
            TwoFx.effect(v, PotionEffectType.SLOWNESS, 30, 0);
            TwoFx.block(TwoFx.center(v), coralDust, 10, 0.3);
        }
        TwoFx.loop(20, 20, t -> {
            if ((t + 1) * 20 > duration || !c.isValid() || !centre.isChunkLoaded()) return false;
            for (LivingEntity v : TwoFx.near(c, centre, r)) {
                Damage.deal(c, v, spike);
                TwoFx.effect(v, PotionEffectType.SLOWNESS, 25, 0);
                TwoFx.block(v.getLocation().add(0, 0.3, 0), coralDust, 8, 0.25);
                TwoFx.p(v.getLocation().add(0, 0.5, 0), Particle.CRIT, 5, 0.2, 0.2);
            }
            TwoFx.sound(centre, Sound.BLOCK_CORAL_BLOCK_HIT, 1f, 0.8f);
            return true;
        }, () -> {
            for (Display d : corals) {
                if (!d.isValid()) continue;
                TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(0.01f), 10);
                TwoFx.later(10, () -> TwoFx.kill(d));
            }
            TwoFx.sound(centre, Sound.BLOCK_CORAL_BLOCK_BREAK, 1f, 0.9f);
        });
    }

    // ================================================================== rocket_fist

    private static final Set<UUID> AWAY = new HashSet<>();

    private static boolean rocketFist(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (!AWAY.add(c.getUniqueId())) return false;
        Vector d = TwoFx.dir(ctx);
        Location from = c.getEyeLocation().add(d.clone().multiply(0.9)).add(0, -0.3, 0);
        String model = ctx.def() != null ? ctx.def().id : "siege_arm";
        ItemDisplay fist = TwoFx.weaponDisplay(from, model, 1.3f);
        double radius = ctx.num("radius", 3);
        double damage = ctx.num("damage", 14);
        int back = (int) Math.max(5, ctx.num("return_ticks", 40));
        TwoFx.sound(from, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.4f, 0.6f);
        TwoFx.sound(from, Sound.BLOCK_PISTON_EXTEND, 1f, 0.7f);
        TwoFx.p(from, Particle.EXPLOSION, 1, 0, 0);
        new TwoMissile(c, from, d).speed(1.5).range(ctx.num("range", 24)).radius(0.6).visual(fist, true)
                .trail(l -> {
                    TwoFx.p(l, Particle.FLAME, 1, 0.05, 0.02);
                    if (TwoFx.rnd().nextInt(2) == 0) TwoFx.p(l, Particle.SMOKE, 1, 0.05, 0.02);
                    if (TwoFx.rnd().nextInt(6) == 0) TwoFx.p(l, Particle.FIREWORK, 1, 0.05, 0.02);
                })
                .impact((at, victim, face) -> {
                    TwoFx.p(at, Particle.EXPLOSION, 3, radius * 0.25, 0);
                    TwoFx.p(at, Particle.FLAME, 30, 0.3, 0.2);
                    TwoFx.flash(at, Color.fromRGB(0xFF9A3A));
                    TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 1.1f);
                    for (LivingEntity v : TwoFx.near(c, at, radius)) {
                        Damage.deal(c, v, damage);
                        Damage.knock(v, at, 0.9, 0.45);
                    }
                    rocketHome(c, fist, at, back);
                }).launch();
        return true;
    }

    private static void rocketHome(LivingEntity c, ItemDisplay fist, Location from, int ticks) {
        Location start = from.clone();
        TwoFx.loop(4, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> fist.getLocation(), t -> {
            if (!fist.isValid() || !c.isValid() || !c.getWorld().equals(start.getWorld()) || t >= ticks) return false;
            Location hand = c.getEyeLocation().add(0, -0.4, 0);
            double f = (t + 1) / (double) ticks;
            Vector pos = start.toVector().multiply(1 - f).add(hand.toVector().multiply(f));
            Location l = pos.toLocation(start.getWorld());
            Vector dir = hand.toVector().subtract(pos);
            if (dir.lengthSquared() > 1e-4) l.setDirection(dir.multiply(-1));
            fist.teleport(l);
            if (t % 2 == 0) TwoFx.p(l, Particle.SMOKE, 1, 0.05, 0.01);
            return true;
        }), () -> {
            TwoFx.kill(fist);
            AWAY.remove(c.getUniqueId());
            if (c.isValid()) {
                TwoFx.sound(c.getLocation(), Sound.BLOCK_PISTON_CONTRACT, 1f, 1.2f);
                TwoFx.sound(c.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1f, 0.8f);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFistless(EntityDamageByEntityEvent e) {
        Player p = TwoFx.melee(e);
        if (p != null && AWAY.contains(p.getUniqueId()) && TwoFx.wields(p, "rocket_fist")) Damage.reduce(e, 0.5);
    }
}
