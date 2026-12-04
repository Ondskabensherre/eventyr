package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Projectile and ranged library abilities: bolt, fireball, piercing_beam, arrow_volley, homing_missiles,
 * throw_weapon, lightning_chain, meteor, earth_spikes, ice_shards. Also filters hits of the real arrows the
 * abilities shoot, so they never hurt teammates and deal the ability's damage.
 */
final class ProjectileAbilities implements Listener {

    /** On arrows shot by abilities: the damage they deal. */
    static final NamespacedKey ARROW = Keys.key("lib_arrow");

    static void register(AbilityModule m) {
        m.register("bolt", ProjectileAbilities::bolt);
        m.register("fireball", ProjectileAbilities::fireball);
        m.register("piercing_beam", ProjectileAbilities::piercingBeam);
        m.register("arrow_volley", ProjectileAbilities::arrowVolley);
        m.register("homing_missiles", ProjectileAbilities::homingMissiles);
        m.register("throw_weapon", ProjectileAbilities::throwWeapon);
        m.register("lightning_chain", ProjectileAbilities::lightningChain);
        m.register("meteor", ProjectileAbilities::meteor);
        m.register("earth_spikes", ProjectileAbilities::earthSpikes);
        m.register("ice_shards", ProjectileAbilities::iceShards);
    }

    private static Location muzzle(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        return c.getEyeLocation().add(Fx.dir(ctx).multiply(0.7)).subtract(0, 0.2, 0);
    }

    // ------------------------------------------------------------------ bolt

    private static boolean bolt(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double dmg = ctx.num("damage", 6);
        String el = Fx.elementOf(ctx);
        Fx.Element e = Fx.element(el);
        Location start = muzzle(ctx);
        Fx.sound(start, e.cast(), 0.8f, 1.5f);
        Fx.dust(start, e.color(), 1.5f, 5, 0.12);
        new Missile(c, start, Fx.dir(ctx)).speed(ctx.num("speed", 1.6)).range(ctx.num("range", 32)).radius(0.45)
                .trail(l -> Fx.trail(l, el))
                .impact((at, hit, block) -> {
                    Fx.dust(at, e.color(), 2.0f, 10, 0.3);
                    Fx.p(at, Particle.CRIT, 6, 0.2, 0.3);
                    Fx.sound(at, e.hit(), 0.9f, 1.3f);
                    if (hit != null) {
                        // "armor": true makes armor count (owner 2026-11-04: the Turret Core ignored armor in PvP)
                        if (ctx.ability().bool("armor", false)) Damage.deal(c, hit, dmg, org.bukkit.damage.DamageType.ARROW);
                        else Damage.deal(c, hit, dmg);
                        Fx.elementHit(c, hit, el);
                    }
                }).launch();
        return true;
    }

    // ------------------------------------------------------------------ fireball

    private static boolean fireball(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double dmg = ctx.num("damage", 8);
        double radius = Math.max(1.5, ctx.num("power", 1.5) * 2);
        boolean fire = ctx.ability().bool("fire", true);
        Location start = muzzle(ctx);
        Fx.sound(start, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.8f);
        Fx.p(start, Particle.FLAME, 10, 0.15, 0.05);
        ItemDisplay ball = Fx.itemDisplay(start, new ItemStack(Material.FIRE_CHARGE), 0.9f);
        ball.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
        new Missile(c, start, Fx.dir(ctx)).speed(ctx.num("speed", 1.2)).range(ctx.num("range", 40)).radius(0.6).visual(ball)
                .trail(l -> {
                    Fx.p(l, Particle.FLAME, 2, 0.12, 0.01);
                    if (Fx.rnd().nextInt(3) == 0) Fx.p(l, Particle.LARGE_SMOKE, 1, 0.1, 0.01);
                })
                .impact((at, hit, block) -> explode(c, at, hit, dmg, radius, fire)).launch();
        return true;
    }

    /** Fire explosion without block damage: falloff damage, knockback and burning. */
    static void explode(LivingEntity c, Location at, LivingEntity direct, double dmg, double radius, boolean fire) {
        Fx.p(at, Particle.EXPLOSION, Math.max(1, (int) (radius / 1.5)), radius * 0.3, 0);
        Fx.p(at, Particle.FLAME, 30, radius * 0.35, 0.08);
        Fx.p(at, Particle.LARGE_SMOKE, 12, radius * 0.3, 0.03);
        Fx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.1f, 1.1f);
        if (fire) MobAbilities.burnWebs(at, radius + 0.5);
        for (LivingEntity v : Fx.near(c, at, radius + 0.5)) {
            double f = v.equals(direct) ? 1 : Math.max(0.4, 1 - v.getLocation().distance(at) / (radius + 1));
            Damage.deal(c, v, dmg * f);
            Damage.knock(v, at, 0.6 * f + 0.2, 0.35);
            if (fire) v.setFireTicks(Math.max(v.getFireTicks(), 80));
        }
    }

    // ------------------------------------------------------------------ piercing beam

    private static boolean piercingBeam(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double dmg = ctx.num("damage", 10);
        double range = ctx.num("range", 30);
        double width = ctx.num("width", 1);
        String el = Fx.elementOf(ctx);
        Color col = el.equals("none") ? Color.fromRGB(0xFFF2B0) : Fx.element(el).color();
        Location eye = c.getEyeLocation().subtract(0, 0.15, 0);
        Vector d = Fx.dir(ctx);
        double len = Fx.clear(eye, d, range);
        Location end = eye.clone().add(d.clone().multiply(len));
        Fx.sound(eye, Sound.BLOCK_BEACON_DEACTIVATE, 1f, 2f);
        Fx.sound(eye, Sound.ENTITY_GUARDIAN_ATTACK, 0.8f, 1.6f);
        Location from = eye.clone().add(d.clone().multiply(0.8));
        Fx.loop(0, 1, t -> {
            double step = t == 0 ? 0.3 : 0.7 + t * 0.3;
            float size = t == 0 ? 1.4f : 0.9f - t * 0.2f;
            Fx.line(from, end, step, l -> Fx.dust(l, col, size, 1, 0.02));
            if (t == 0) {
                Fx.line(from, end, 1.6, l -> Fx.p(l, Particle.END_ROD, 1, 0.03, 0.01));
                Fx.p(end, Particle.END_ROD, 6, 0.2, 0.08);
                Fx.dust(end, col, 2f, 8, 0.25);
            }
            return t < 3;
        }, null);
        for (LivingEntity v : Fx.line(c, eye, d, len, width / 2 + 0.25)) {
            damageHit.accept(v, dmg);
            Fx.elementHit(c, v, el);
            Fx.dust(Fx.center(v), col, 1.8f, 6, 0.3);
            Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f, 1.4f);
        }
        return true;
    }

    // ------------------------------------------------------------------ arrow volley

    private static boolean arrowVolley(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int arrows = Math.max(1, (int) ctx.num("arrows", 5));
        double spread = ctx.num("spread", 10);
        double dmg = ctx.num("damage", 5);
        Vector d = ctx.projectile() != null && ctx.projectile().getVelocity().lengthSquared() > 0.01
                ? ctx.projectile().getVelocity().normalize() : Fx.dir(ctx);
        double speed = ctx.projectile() != null ? Math.max(1.2, ctx.projectile().getVelocity().length()) : 2.6;
        Vector right = d.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        Vector up = right.normalize().clone().crossProduct(d).normalize();
        boolean skipCenter = ctx.projectile() != null;
        Fx.sound(c.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1f, 0.8f);
        Fx.p(c.getEyeLocation().add(d), Particle.CRIT, 8, 0.2, 0.15);
        for (int i = 0; i < arrows; i++) {
            double frac = arrows == 1 ? 0 : (i / (double) (arrows - 1)) * 2 - 1;
            if (skipCenter && Math.abs(frac) < 1e-6) continue;
            Vector v = d.clone().rotateAroundAxis(up, Math.toRadians(frac * spread));
            shootArrow(c, c.getEyeLocation().add(v.clone().multiply(0.6)), v.multiply(speed), dmg);
        }
        return true;
    }

    /** Spawns an ability arrow (no pickup, removed after a while, hits only foes, deals {@code dmg}). */
    static Arrow shootArrow(LivingEntity shooter, Location at, Vector velocity, double dmg) {
        World w = at.getWorld();
        Arrow a = Fx.temp(w.spawn(at, Arrow.class, ar -> {
            ar.setShooter(shooter);
            ar.setVelocity(velocity);
            ar.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            ar.setCritical(true);
            ar.getPersistentDataContainer().set(ARROW, PersistentDataType.DOUBLE, dmg);
        }));
        Fx.later(160, () -> Fx.kill(a));
        return a;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArrowHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Projectile p)) return;
        Double dmg = p.getPersistentDataContainer().get(ARROW, PersistentDataType.DOUBLE);
        if (dmg == null) return;
        if (!(p.getShooter() instanceof LivingEntity shooter) || !Fx.foe(shooter, e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        e.setDamage(dmg);
    }

    @EventHandler
    public void onArrowLand(ProjectileHitEvent e) {
        Projectile p = e.getEntity();
        if (!p.getPersistentDataContainer().has(ARROW, PersistentDataType.DOUBLE)) return;
        if (e.getHitEntity() != null && p.getShooter() instanceof LivingEntity s && !Fx.foe(s, e.getHitEntity())) {
            e.setCancelled(true); // pass through allies
            return;
        }
        if (e.getHitBlock() != null) Fx.later(30, () -> Fx.kill(p));
    }

    // ------------------------------------------------------------------ homing missiles

    private static boolean homingMissiles(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        int count = Math.max(1, (int) ctx.num("count", 3));
        double dmg = ctx.num("damage", 5);
        double range = ctx.num("range", 24);
        String el = Fx.elementOf(ctx);
        boolean mythic = ctx.def() != null && ctx.def().isMythic();
        Color col = mythic ? Color.fromRGB("stillwatch_hourglass".equals(ctx.def().id) ? 0x9FD8FF : 0x8C6BFF)
                : el.equals("none") ? Color.fromRGB(0xC77DFF) : Fx.element(el).color();
        List<LivingEntity> targets = new ArrayList<>();
        LivingEntity focus = Fx.focus(ctx, range);
        if (focus != null) targets.add(focus);
        for (LivingEntity e : Fx.near(c, c.getLocation(), range)) if (!targets.contains(e) && c.hasLineOfSight(e)) targets.add(e);
        Vector d = Fx.dir(ctx);
        Vector right = d.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        Vector side = right.normalize();
        Fx.sound(c.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.9f, 1.6f);
        Fx.loop(0, 3, i -> {
            if (!c.isValid()) return false;
            double frac = count == 1 ? 0 : (i / (double) (count - 1)) * 2 - 1;
            Vector v = d.clone().add(side.clone().multiply(frac * 0.9)).add(new Vector(0, 0.55, 0)).normalize();
            Location start = c.getEyeLocation().add(side.clone().multiply(frac * 0.6)).add(0, 0.2, 0);
            Fx.sound(start, Sound.ENTITY_SHULKER_SHOOT, 0.6f, 1.6f + (float) Fx.rnd().nextDouble() * 0.3f);
            Missile m = new Missile(c, start, v).speed(0.95).range(range * 1.8).radius(0.5)
                    .trail(l -> {
                        Fx.dust(l, col, 1.0f, 1, 0.02);
                        if (Fx.rnd().nextInt(3) == 0) Fx.p(l, Particle.END_ROD, 1, 0.02, 0.0);
                    })
                    .impact((at, hit, block) -> {
                        Fx.dust(at, col, 1.6f, 6, 0.2);
                        Fx.p(at, Particle.FIREWORK, 4, 0.1, 0.08);
                        Fx.sound(at, Sound.ENTITY_SHULKER_BULLET_HIT, 0.7f, 1.4f);
                        if (hit != null) {
                            damageHit.accept(hit, dmg);
                            Fx.elementHit(c, hit, el);
                        }
                    });
            if (!targets.isEmpty()) m.homing(targets.get(i % targets.size()), 0.2);
            m.launch();
            return i + 1 < count;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ throw weapon

    private static boolean throwWeapon(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double dmg = ctx.num("damage", 8);
        double range = ctx.num("range", 20);
        boolean returns = ctx.ability().bool("returns", true);
        ItemStack shown = ctx.item() != null ? ctx.item().clone()
                : c.getEquipment() != null && !c.getEquipment().getItemInMainHand().getType().isAir()
                ? c.getEquipment().getItemInMainHand().clone() : new ItemStack(Material.IRON_AXE);
        shown.setAmount(1);
        Location pos = c.getEyeLocation().subtract(0, 0.3, 0);
        Vector dir = Fx.dir(ctx);
        ItemDisplay disp = Fx.itemDisplay(pos, shown, 1.3f);
        float yaw = (float) Math.atan2(-dir.getX(), dir.getZ());
        Fx.sound(pos, Sound.ITEM_TRIDENT_THROW, 1f, 0.9f);
        Set<UUID> hit = new HashSet<>();
        double[] travelled = {0};
        boolean[] back = {false};
        World w = pos.getWorld();
        Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!c.isValid() || !c.getWorld().equals(w) || !pos.isChunkLoaded()) return false;
            double speed = 1.3;
            Vector step;
            if (!back[0]) {
                step = dir.clone().multiply(speed);
                RayTraceResult br = w.rayTraceBlocks(pos, dir, speed, org.bukkit.FluidCollisionMode.NEVER, true);
                if (br != null) {
                    step = br.getHitPosition().subtract(pos.toVector()).multiply(0.9);
                    Fx.p(pos, Particle.CRIT, 8, 0.2, 0.2);
                    Fx.sound(pos, Sound.ITEM_TRIDENT_HIT_GROUND, 0.9f, 1.2f);
                    travelled[0] = range;
                }
                travelled[0] += speed;
                if (travelled[0] >= range) {
                    if (!returns) {
                        Fx.p(pos, Particle.POOF, 6, 0.2, 0.02);
                        return false;
                    }
                    back[0] = true;
                    hit.clear();
                }
            } else {
                Vector to = c.getEyeLocation().subtract(0, 0.4, 0).toVector().subtract(pos.toVector());
                if (to.length() < 1.4) {
                    Fx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.9f, 1.2f);
                    return false;
                }
                step = to.normalize().multiply(Math.min(speed * 1.2, to.length()));
            }
            Location next = pos.clone().add(step);
            for (LivingEntity v : Fx.line(c, pos, step.lengthSquared() < 1e-4 ? dir : step, step.length(), 0.8)) {
                if (!hit.add(v.getUniqueId())) continue;
                Damage.deal(c, v, dmg);
                Damage.knock(v, pos, 0.5, 0.2);
                Fx.p(Fx.center(v), Particle.SWEEP_ATTACK, 1, 0, 0);
                Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 1.3f);
            }
            pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
            disp.teleport(pos);
            Fx.morph(disp, new Vector3f(), new Quaternionf().rotateY(-yaw).rotateX(t * 0.9f), new Vector3f(1.3f), 1);
            Fx.p(pos, Particle.CRIT, 1, 0.05, 0);
            if (t % 5 == 0) Fx.sound(pos, Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.5f, 1.6f);
            return t < 120;
        }), () -> Fx.kill(disp));
        return true;
    }

    // ------------------------------------------------------------------ lightning chain

    private static boolean lightningChain(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        int targets = Math.max(1, (int) ctx.num("targets", 4));
        double dmg = ctx.num("damage", 7);
        double range = ctx.num("range", 8);
        LivingEntity first = Fx.focus(ctx, range * 2.5);
        if (first == null) {
            List<LivingEntity> n = Fx.near(c, c.getLocation(), range);
            if (n.isEmpty()) return false;
            first = n.get(0);
        }
        Color col = Color.fromRGB(0xBFE3FF);
        Fx.sound(c.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.4f, 1.8f);
        Set<UUID> done = new HashSet<>();
        LivingEntity[] cur = {first};
        Location[] from = {c.getEyeLocation().add(Fx.dir(ctx).multiply(0.6)).subtract(0, 0.3, 0)};
        Fx.loop(0, 2, i -> {
            LivingEntity t = cur[0];
            if (t == null || !t.isValid() || !c.isValid()) return false;
            done.add(t.getUniqueId());
            Location to = Fx.center(t);
            Fx.arc(from[0], to, col);
            Fx.p(to, Particle.ELECTRIC_SPARK, 10, 0.3, 0.2);
            Fx.sound(to, Sound.ENTITY_BREEZE_SHOOT, 0.7f, 2f);
            damageHit.accept(t, dmg);
            Fx.elementHit(c, t, "storm");
            from[0] = to;
            if (i + 1 >= targets) return false;
            LivingEntity next = null;
            for (LivingEntity e : Fx.near(c, to, range)) if (!done.contains(e.getUniqueId())) { next = e; break; }
            cur[0] = next;
            return next != null;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ meteor

    private static boolean meteor(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int count = Math.max(1, Math.min(12, (int) ctx.num("count", 1)));
        double dmg = ctx.num("damage", 14);
        double radius = ctx.num("radius", 4);
        Location center = Fx.ground(Fx.aim(ctx, 40));
        Vector back = Fx.flat(ctx).multiply(-1);
        Fx.sound(c.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 0.8f, 0.5f);
        for (int i = 0; i < count; i++) {
            Location at = center.clone();
            if (i > 0) {
                double a = Fx.rnd().nextDouble() * Math.PI * 2, r = Math.sqrt(Fx.rnd().nextDouble()) * radius * 1.6;
                at = Fx.ground(at.add(Math.cos(a) * r, 0, Math.sin(a) * r));
            }
            Location target = at;
            Fx.later(i * 6L, () -> dropMeteor(c, target, back, dmg, radius));
        }
        return true;
    }

    private static void dropMeteor(LivingEntity c, Location at, Vector back, double dmg, double radius) {
        int fall = 22;
        Location start = at.clone().add(back.clone().multiply(10)).add(0, 24, 0);
        BlockDisplay rock = Fx.blockDisplay(start, Material.MAGMA_BLOCK.createBlockData(), 1.6f);
        Vector step = at.toVector().subtract(start.toVector()).multiply(1.0 / fall);
        Location pos = start.clone();
        Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!at.isChunkLoaded()) return false;
            if (t % 4 == 0) Fx.ring(at.clone().add(0, 0.15, 0), radius * (1 - t / (double) fall * 0.6), Math.max(12, (int) (radius * 6)),
                    l -> Fx.dust(l, Color.fromRGB(0xFF4A1A), 1.2f, 1, 0));
            if (t >= fall) {
                explode(c, at.clone().add(0, 0.5, 0), null, dmg, radius, true);
                Fx.block(at.clone().add(0, 0.3, 0), Fx.groundData(at), 30, radius * 0.4);
                Fx.p(at, Particle.LAVA, 8, radius * 0.3, 0);
                Fx.sound(at, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1f, 0.7f);
                return false;
            }
            pos.add(step);
            rock.teleport(pos);
            Quaternionf q = new Quaternionf().rotateXYZ(t * 0.3f, t * 0.2f, 0);
            Fx.morph(rock, Fx.pivot(q, new Vector3f(1.6f)), q, new Vector3f(1.6f), 1);
            Fx.p(pos, Particle.FLAME, 4, 0.4, 0.02);
            Fx.p(pos, Particle.LARGE_SMOKE, 2, 0.3, 0.01);
            if (t == fall / 2) Fx.sound(at, Sound.ENTITY_GHAST_SHOOT, 1f, 0.5f);
            return true;
        }), () -> Fx.kill(rock));
    }

    // ------------------------------------------------------------------ earth spikes

    private static boolean earthSpikes(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int count = Math.max(1, Math.min(16, (int) ctx.num("count", 6)));
        double dmg = ctx.num("damage", 8);
        double range = ctx.num("range", 10);
        Vector dir = Fx.flat(ctx);
        Location origin = c.getLocation();
        double spacing = range / count;
        Set<UUID> hit = new HashSet<>();
        Fx.sound(origin, Sound.BLOCK_ROOTED_DIRT_BREAK, 1f, 0.6f);
        Fx.loop(2, 2, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(), age -> Fx.ground(origin.clone().add(dir.clone().multiply(spacing * (age + 1)))), i -> {
            Location at = Fx.ground(origin.clone().add(dir.clone().multiply(spacing * (i + 1))));
            if (Math.abs(at.getY() - origin.getY()) > 5) return false;
            spike(c, at, dmg, hit);
            return i + 1 < count;
        }), null);
        return true;
    }

    private static void spike(LivingEntity c, Location at, double dmg, Set<UUID> hit) {
        float h = 1.4f + (float) Fx.rnd().nextDouble() * 0.6f;
        BlockDisplay d = Fx.blockDisplay(at, Material.DRIPSTONE_BLOCK.createBlockData(), 1f);
        Quaternionf rot = new Quaternionf().rotateY((float) (Fx.rnd().nextDouble() * Math.PI)).rotateX((float) (Fx.rnd().nextGaussian() * 0.15));
        Vector3f size = new Vector3f(0.45f, h, 0.45f);
        Vector3f p = Fx.pivot(rot, size);
        Vector3f down = new Vector3f(p.x, -h - 0.2f, p.z), up = new Vector3f(p.x, -0.1f, p.z);
        d.setTransformation(new org.bukkit.util.Transformation(down, rot, size, new Quaternionf()));
        Fx.later(1, () -> Fx.morph(d, up, rot, size, 3));
        Fx.block(at.clone().add(0, 0.2, 0), Fx.groundData(at), 12, 0.4);
        Fx.sound(at, Sound.BLOCK_POINTED_DRIPSTONE_LAND, 1f, 0.7f);
        for (LivingEntity v : Fx.near(c, at.clone().add(0, 0.5, 0), 1.4)) {
            if (!hit.add(v.getUniqueId())) continue;
            Damage.deal(c, v, dmg);
            v.setVelocity(v.getVelocity().add(new Vector(0, 0.6, 0)));
            Fx.p(Fx.center(v), Particle.DAMAGE_INDICATOR, 3, 0.2, 0.1);
        }
        Fx.later(22, () -> Fx.morph(d, down, rot, size, 6));
        Fx.later(29, () -> Fx.kill(d));
    }

    // ------------------------------------------------------------------ ice shards

    private static boolean iceShards(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        int count = Math.max(1, Math.min(16, (int) ctx.num("count", 5)));
        double dmg = ctx.num("damage", 5);
        double spread = ctx.num("spread", 15);
        Vector d = Fx.dir(ctx);
        Vector right = d.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        Vector up = right.normalize().clone().crossProduct(d).normalize();
        Color col = Color.fromRGB(0xBDEBFF);
        Location start = muzzle(ctx);
        Fx.sound(start, Sound.BLOCK_GLASS_BREAK, 0.8f, 1.8f);
        Fx.sound(start, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.7f, 1.4f);
        for (int i = 0; i < count; i++) {
            double frac = count == 1 ? 0 : (i / (double) (count - 1)) * 2 - 1;
            Vector v = d.clone().rotateAroundAxis(up, Math.toRadians(frac * spread)).add(new Vector(0, Fx.rnd().nextGaussian() * 0.03, 0));
            new Missile(c, start, v).speed(1.7).range(ctx.num("range", 20)).radius(0.35)
                    .trail(l -> {
                        Fx.dust(l, col, 0.9f, 1, 0.02);
                        if (Fx.rnd().nextInt(4) == 0) Fx.p(l, Particle.SNOWFLAKE, 1, 0.02, 0);
                    })
                    .impact((at, hit, block) -> {
                        at.getWorld().spawnParticle(Particle.BLOCK, at, 6, 0.15, 0.15, 0.15, 0, Material.ICE.createBlockData());
                        Fx.sound(at, Sound.BLOCK_GLASS_HIT, 0.6f, 1.6f);
                        if (hit != null) {
                            damageHit.accept(hit, dmg);
                            hit.setFreezeTicks(Math.max(hit.getFreezeTicks(), 100));
                            Fx.effect(hit, PotionEffectType.SLOWNESS, 40, 1);
                        }
                    }).launch();
        }
        return true;
    }
}
