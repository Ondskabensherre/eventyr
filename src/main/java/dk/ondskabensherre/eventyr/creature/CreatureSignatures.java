package dk.ondskabensherre.eventyr.creature;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Signature abilities of the creature weapons (params in content/signatures.json): abyssal_grasp (Tidegrasp),
 * whalesong_surge (Hymn of the Deep), sunder_rift (Gravelmaw Sunderer), blood_scent, orca_breach, abyssal_lure,
 * sand_dive, avalanche_slam, talon_strike, serpent_bind, toothsaw_rend, inkburst_thrust, bellchime_storm,
 * tusk_cleave, venom_lunge and bogsnare_arrow. Every display they spawn is temporary ({@link CFx}).
 */
final class CreatureSignatures {
    private CreatureSignatures() {}

    private static final Color TEAL = Color.fromRGB(0x1E6E78);
    private static final Color JADE = Color.fromRGB(0x3FA35A);
    private static final Color MUD = Color.fromRGB(0x5A4630);
    private static final Color BLOOD = Color.fromRGB(0x8A0A12);

    /** Projectiles carrying an on-shoot signature: id -> (signature, caster, params). */
    private record Tagged(String sig, LivingEntity caster, AbilityContext ctx, long until) {}

    private static final Map<UUID, Tagged> SHOTS = new HashMap<>();
    private static final Map<UUID, Long> NO_FALL = new HashMap<>();
    private static final Set<UUID> DIVING = new HashSet<>();

    static void register(AbilityModule m) {
        m.registerSignature("abyssal_grasp", CreatureSignatures::abyssalGrasp);
        m.registerSignature("whalesong_surge", CreatureSignatures::whalesong);
        m.registerSignature("sunder_rift", CreatureSignatures::sunderRift);
        m.registerSignature("blood_scent", CreatureSignatures::bloodScent);
        m.registerSignature("orca_breach", CreatureSignatures::orcaBreach);
        m.registerSignature("abyssal_lure", CreatureSignatures::abyssalLure);
        m.registerSignature("sand_dive", CreatureSignatures::sandDive);
        m.registerSignature("avalanche_slam", CreatureSignatures::avalancheSlam);
        m.registerSignature("talon_strike", ctx -> tag(ctx, "talon_strike"));
        m.registerSignature("serpent_bind", CreatureSignatures::serpentBind);
        m.registerSignature("toothsaw_rend", CreatureSignatures::toothsawRend);
        m.registerSignature("inkburst_thrust", CreatureSignatures::inkburst);
        m.registerSignature("bellchime_storm", CreatureSignatures::bellchime);
        m.registerSignature("tusk_cleave", CreatureSignatures::tuskCleave);
        m.registerSignature("venom_lunge", CreatureSignatures::venomLunge);
        m.registerSignature("bogsnare_arrow", ctx -> tag(ctx, "bogsnare_arrow"));
    }

    static void shutdown() {
        SHOTS.clear();
        NO_FALL.clear();
        for (UUID u : DIVING) {
            Entity e = org.bukkit.Bukkit.getEntity(u);
            if (e instanceof LivingEntity le) surfaceDiver(le);
        }
        DIVING.clear();
    }

    // ------------------------------------------------------------------ shared helpers

    private static Vector flat(LivingEntity c) {
        Vector v = c.getLocation().getDirection().setY(0);
        return v.lengthSquared() < 1e-4 ? new Vector(0, 0, 1) : v.normalize();
    }

    private static Location aim(LivingEntity c, double range) {
        LivingEntity f = Targets.looking(c, range);
        return f != null ? f.getLocation() : CFx.ground(Targets.aim(c, range));
    }

    private static ItemStack model(String id) {
        ItemModule items = ItemModule.get();
        ItemStack s = items == null ? null : items.create(id, 1);
        return s != null ? s : new ItemStack(Material.PRISMARINE_SHARD);
    }

    private static void noFall(LivingEntity c, int ticks) {
        NO_FALL.put(c.getUniqueId(), (long) org.bukkit.Bukkit.getCurrentTick() + ticks);
    }

    /** Cancels the fall damage of a leap a signature started. */
    static void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        Long until = NO_FALL.get(e.getEntity().getUniqueId());
        if (until == null) return;
        if (org.bukkit.Bukkit.getCurrentTick() <= until) e.setCancelled(true);
        else NO_FALL.remove(e.getEntity().getUniqueId());
    }

    static void quit(Player p) {
        NO_FALL.remove(p.getUniqueId());
        if (DIVING.remove(p.getUniqueId())) surfaceDiver(p);
    }

    private static boolean tag(AbilityContext ctx, String sig) {
        Projectile pr = ctx.projectile();
        if (pr == null) return false;
        SHOTS.values().removeIf(t -> t.until < org.bukkit.Bukkit.getCurrentTick());
        SHOTS.put(pr.getUniqueId(), new Tagged(sig, ctx.caster(), ctx, org.bukkit.Bukkit.getCurrentTick() + 100L));
        CFx.p(pr.getLocation(), sig.equals("talon_strike") ? Particle.CLOUD : Particle.ITEM_SLIME, 6, 0.1, 0.01);
        return true;
    }

    static void onProjectileHit(ProjectileHitEvent e) {
        Tagged t = SHOTS.remove(e.getEntity().getUniqueId());
        if (t == null || !t.caster.isValid()) return;
        Location at = e.getHitEntity() != null ? e.getHitEntity().getLocation()
                : e.getHitBlock() != null ? e.getHitBlock().getLocation().add(0.5, 1, 0.5) : e.getEntity().getLocation();
        if (t.sig.equals("talon_strike")) talons(t.ctx, at);
        else if (e.getHitEntity() instanceof LivingEntity le && Targets.canHit(t.caster, le)) snare(t.ctx, le);
    }

    // ------------------------------------------------------------------ Tidegrasp: abyssal_grasp

    private static boolean abyssalGrasp(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6), damage = ctx.num("damage", 16);
        int hold = (int) ctx.num("hold", 16);
        Location center = aim(c, ctx.num("range", 18));
        CFx.sound(center, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 1.4f, 0.8f);
        BlockData[] mats = {Material.DARK_PRISMARINE.createBlockData(), Material.PRISMARINE.createBlockData(), Material.PRISMARINE_BRICKS.createBlockData()};
        List<BlockDisplay[]> arms = new ArrayList<>();
        Set<LivingEntity> caught = new HashSet<>();
        int rise = 12, total = rise + 10 + hold;
        CFx.loop(0, 1, i -> {
            if (!c.isValid()) return false;
            if (i < rise) {
                if (i % 3 == 0) {
                    CFx.ring(center, radius, Particle.SQUID_INK, 28);
                    CFx.ring(center, radius * 0.6, Particle.BUBBLE_POP, 16);
                }
                return true;
            }
            if (i == rise) {
                CFx.sound(center, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.4f, 0.5f);
                for (int a = 0; a < 6; a++) {
                    BlockDisplay[] arm = new BlockDisplay[3];
                    for (int s = 0; s < 3; s++) arm[s] = CFx.block(center, mats[s], 0.55f - s * 0.1f, 1.2f, 0.55f - s * 0.1f, false);
                    arms.add(arm);
                }
            }
            double grow = Math.min(1, (i - rise) / 6.0), curl = Math.max(0, Math.min(1, (i - rise - 4) / 8.0));
            for (int a = 0; a < arms.size(); a++) {
                double ang = Math.PI * 2 * a / arms.size() + (i - rise) * 0.04;
                double bx = Math.cos(ang) * radius, bz = Math.sin(ang) * radius;
                for (int s = 0; s < 3; s++) {
                    double up = (s * 1.15) * grow, in = curl * (s + 1) * (s + 1) / 9.0 * radius * 0.85;
                    double k = 1 - in / radius;
                    Location l = center.clone().add(bx * k, up - (1 - grow) * 1.2, bz * k);
                    arms.get(a)[s].teleport(l);
                }
            }
            if (i >= rise + 6 && i < rise + 6 + hold) {
                for (LivingEntity t : Targets.near(c, center, radius + 1)) {
                    caught.add(t);
                    Vector v = center.toVector().add(new Vector(0, 1.2, 0)).subtract(t.getLocation().toVector());
                    t.setVelocity(v.multiply(0.25).add(new Vector(0, 0.05, 0)));
                }
                if (i % 4 == 0) CFx.p(center.clone().add(0, 1, 0), Particle.SQUID_INK, 16, 1.2, 0.05);
            }
            if (i == total - 4) {
                CFx.p(center.clone().add(0, 0.5, 0), Particle.EXPLOSION, 3, 1.0, 0);
                CFx.p(center, Particle.SPLASH, 60, radius * 0.4, 0.3);
                CFx.sound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.6f);
                CFx.sound(center, Sound.ENTITY_GENERIC_SPLASH, 1.6f, 0.5f);
                for (LivingEntity t : caught) {
                    if (!t.isValid() || t.getLocation().distance(center) > radius + 2) continue;
                    Damage.deal(c, t, damage);
                    t.setVelocity(new Vector(0, 0.9, 0));
                    CFx.effect(t, PotionEffectType.BLINDNESS, 40, 0);
                }
            }
            return i < total;
        }, () -> arms.forEach(arm -> { for (BlockDisplay d : arm) CFx.kill(d); }));
        return true;
    }

    // ------------------------------------------------------------------ Hymn of the Deep: whalesong_surge

    private static boolean whalesong(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector dir = c.getLocation().getDirection().normalize();
        double distance = ctx.num("distance", 24), width = ctx.num("width", 3), damage = ctx.num("damage", 18);
        Location start = c.getLocation().add(dir.clone().multiply(-2)).add(0, 1.2, 0);
        start.setDirection(dir);
        ArmorStand stand = CFx.temp(c.getWorld().spawn(start, ArmorStand.class, a -> {
            a.setPersistent(false);
            a.setInvisible(true);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setMarker(true);
            a.setSilent(true);
        }));
        RigModule rigs = RigModule.get();
        Rig ghost = rigs == null ? null : rigs.spawn("deepsong_whale", stand, 0.35f);
        if (ghost != null) {
            ghost.outline(0x6FE3FF);
            if (ghost.has("swim")) ghost.play("swim");
        }
        heal(ctx, c);
        c.getWorld().playSound(c.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_6, 3f, 0.6f);
        Set<UUID> hit = new HashSet<>();
        int steps = (int) Math.ceil(distance / 1.1);
        CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> stand.getLocation(), i -> {
            if (!stand.isValid()) return false;
            Location l = start.clone().add(dir.clone().multiply(1.1 * i)).add(0, Math.sin(i * 0.25) * 0.3, 0);
            l.setDirection(dir);
            stand.teleport(l);
            l.getWorld().spawnParticle(Particle.SPLASH, l, 14, 1.2, 0.6, 1.2, 0.1);
            l.getWorld().spawnParticle(Particle.NAUTILUS, l, 6, 1.0, 0.6, 1.0, 0.3);
            if (ghost == null) CFx.dust(l, Color.fromRGB(0x6FE3FF), 2.2f, 20, 1.0);
            if (i % 8 == 0) l.getWorld().playSound(l, Sound.ITEM_GOAT_HORN_SOUND_5, 2.5f, 0.55f + i * 0.004f);
            for (LivingEntity t : Targets.near(c, l, width + 1)) {
                if (!hit.add(t.getUniqueId())) continue;
                Damage.deal(c, t, damage);
                t.setVelocity(dir.clone().multiply(1.1).setY(0.8));
                CFx.p(CFx.center(t), Particle.BUBBLE_POP, 20, 0.5, 0.1);
            }
            return i < steps;
        }), () -> {
            if (stand.isValid()) {
                CFx.p(stand.getLocation(), Particle.SPLASH, 60, 1.6, 0.2);
                CFx.p(stand.getLocation(), Particle.BUBBLE_POP, 30, 1.2, 0.1);
            }
            CFx.kill(stand);
        });
        return true;
    }

    /** Heals the caster and teammates around it ("heal" points within "heal_radius"). */
    private static void heal(AbilityContext ctx, LivingEntity c) {
        double amount = ctx.num("heal", 6), r = ctx.num("heal_radius", 10);
        CFx.heal(c, amount);
        if (!(c instanceof Player cp)) return;
        for (Player p : c.getWorld().getNearbyPlayers(c.getLocation(), r)) {
            if (p != cp && Targets.teammates(cp, p)) {
                CFx.heal(p, amount);
                CFx.p(CFx.center(p), Particle.HEART, 3, 0.4, 0);
            }
        }
    }

    // ------------------------------------------------------------------ Gravelmaw Sunderer: sunder_rift

    private static boolean sunderRift(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector dir = flat(c);
        double length = ctx.num("length", 16), damage = ctx.num("damage", 14), second = ctx.num("second_damage", 10);
        int n = (int) Math.max(3, Math.min(12, length / 1.5));
        Location origin = c.getLocation();
        List<BlockDisplay> spikes = new ArrayList<>();
        List<Location> spots = new ArrayList<>();
        Set<UUID> first = new HashSet<>(), again = new HashSet<>();
        CFx.sound(origin, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.6f, 0.5f);
        CFx.blockDust(origin, CFx.groundData(origin), 30, 1.0);
        CFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(), age -> CFx.ground(origin.clone().add(dir.clone().multiply(1.5 + 1.5 * Math.min(n - 1, age)))),  i -> {
            if (!c.isValid()) return false;
            if (i < n) {
                Location s = CFx.ground(origin.clone().add(dir.clone().multiply(1.5 + 1.5 * i)));
                spots.add(s);
                BlockData data = (i % 2 == 0 ? Material.RED_TERRACOTTA : Material.GRANITE).createBlockData();
                BlockDisplay d = CFx.block(s.clone().add(0, -0.4, 0), data, 0.9f, 0.05f, 0.9f, false);
                spikes.add(d);
                float tilt = (float) CFx.rnd().nextDouble(-0.25, 0.25);
                CFx.later(1, () -> CFx.morph(d, new Transformation(new Vector3f(-0.45f, 0, -0.45f), new AxisAngle4f(tilt, 1, 0, 1),
                        new Vector3f(0.9f, 1.7f, 0.9f), new AxisAngle4f()), 3));
                CFx.blockDust(s, data, 14, 0.5);
                if (i % 2 == 0) CFx.sound(s, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 0.8f, 0.5f);
                for (LivingEntity t : Targets.near(c, s, 1.6)) {
                    if (!first.add(t.getUniqueId())) continue;
                    Damage.deal(c, t, damage);
                    t.setVelocity(t.getVelocity().add(new Vector(0, 0.75, 0)));
                }
            }
            if (i == n + 20) {
                for (Location s : spots) {
                    CFx.p(s.clone().add(0, 0.6, 0), Particle.EXPLOSION, 1, 0.2, 0);
                    CFx.blockDust(s, CFx.groundData(s), 10, 0.6);
                    for (LivingEntity t : Targets.near(c, s, 1.8)) {
                        if (!again.add(t.getUniqueId())) continue;
                        Damage.deal(c, t, second);
                        t.setVelocity(t.getVelocity().add(new Vector(0, 0.5, 0)));
                    }
                }
                CFx.sound(spots.get(spots.size() / 2), Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.6f);
                for (BlockDisplay d : spikes) CFx.morph(d, new Transformation(new Vector3f(-0.45f, -1.2f, -0.45f), new AxisAngle4f(),
                        new Vector3f(0.9f, 0.05f, 0.9f), new AxisAngle4f()), 6);
            }
            return i < n + 27;
        }), () -> spikes.forEach(CFx::kill));
        return true;
    }

    // ------------------------------------------------------------------ Bloodwake Cleaver: blood_scent

    private static boolean bloodScent(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        CreatureModule mod = CreatureModule.get();
        LivingEntity best = null;
        double bs = Double.MAX_VALUE;
        for (LivingEntity t : Targets.near(c, c.getLocation(), ctx.num("range", 12))) {
            double s = CFx.healthFraction(t) * (mod != null && mod.bleeding(t) ? 0.4 : 1);
            if (s < bs) {
                bs = s;
                best = t;
            }
        }
        if (best == null) return false;
        LivingEntity t = best;
        int bleeders = 0;
        if (mod != null) for (LivingEntity o : Targets.near(c, t.getLocation(), 8)) if (mod.bleeding(o) && ++bleeders >= 3) break;
        int count = bleeders;
        CFx.sound(c.getLocation(), Sound.ENTITY_DOLPHIN_ATTACK, 1.2f, 0.5f);
        CFx.loop(0, 1, i -> {
            if (!c.isValid() || !t.isValid()) return false;
            Vector v = t.getLocation().toVector().subtract(c.getLocation().toVector());
            CFx.dust(CFx.center(c), BLOOD, 1.4f, 4, 0.3);
            if (v.length() > 2.0 && i < 8) {
                c.setVelocity(v.normalize().multiply(1.1).setY(0.15));
                return true;
            }
            Damage.deal(c, t, ctx.num("damage", 10) + ctx.num("bonus", 3) * count);
            if (mod != null) mod.bleed(t, c, (int) ctx.num("bleed_seconds", 5));
            CFx.heal(c, ctx.num("heal", 2) * Math.max(1, count));
            CFx.dust(CFx.center(t), BLOOD, 2.0f, 16, 0.5);
            CFx.sound(t.getLocation(), Sound.ENTITY_PHANTOM_BITE, 1.4f, 0.6f);
            return false;
        }, null);
        noFall(c, 40);
        return true;
    }

    // ------------------------------------------------------------------ Breachfin Glaive: orca_breach

    private static boolean orcaBreach(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        boolean water = c.isInWater();
        Vector dir = flat(c);
        c.setVelocity(dir.clone().multiply(water ? 0.6 : 0.8).setY(water ? 1.6 : 0.9));
        noFall(c, 80);
        CFx.p(c.getLocation(), Particle.SPLASH, 40, 0.8, 0.3);
        CFx.sound(c.getLocation(), Sound.ENTITY_DOLPHIN_JUMP, 1.6f, 0.6f);
        double radius = ctx.num("radius", 5), damage = water ? ctx.num("damage", 14) : ctx.num("land_damage", 9);
        CFx.loop(6, 1, i -> {
            if (!c.isValid()) return false;
            if (i % 2 == 0) CFx.p(c.getLocation(), water ? Particle.SPLASH : Particle.CLOUD, 4, 0.3, 0.05);
            boolean landed = c.isOnGround() || (c.isInWater() && c.getVelocity().getY() <= 0.05);
            if (!landed && i < 60) return true;
            Location at = c.getLocation();
            CFx.p(at, Particle.SPLASH, 80, radius * 0.4, 0.4);
            CFx.ring(at, radius, Particle.BUBBLE_POP, 32);
            CFx.sound(at, Sound.ENTITY_GENERIC_SPLASH, 2f, 0.5f);
            CFx.sound(at, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.4f, 0.7f);
            for (LivingEntity t : Targets.near(c, at, radius)) {
                Damage.deal(c, t, damage);
                Damage.knock(t, at, 1.2, 0.5);
            }
            return false;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ Lure of the Deep: abyssal_lure

    private static boolean abyssalLure(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location from = c.getEyeLocation();
        Location to = aim(c, ctx.num("range", 20)).add(0, 1.5, 0);
        double radius = ctx.num("radius", 7), damage = ctx.num("damage", 16);
        int pull = (int) ctx.num("pull", 50);
        ItemDisplay lure = CFx.item(from, model("lantern_lure"), 0.9f, true);
        lure.setGlowing(true);
        lure.setGlowColorOverride(Color.fromRGB(0x9FF4FF));
        int fly = (int) Math.max(1, Math.ceil(from.distance(to)));
        CFx.sound(from, Sound.BLOCK_CONDUIT_AMBIENT_SHORT, 1.5f, 0.8f);
        List<BlockDisplay> jaws = new ArrayList<>();
        CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> lure.getLocation(), i -> {
            if (!lure.isValid()) return false;
            if (i <= fly) {
                lure.teleport(from.clone().add(to.clone().subtract(from).toVector().multiply((double) i / fly)));
                return true;
            }
            int t = i - fly;
            Location l = to.clone().add(0, Math.sin(t * 0.2) * 0.2, 0);
            lure.teleport(l);
            if (t < pull) {
                if (t % 10 == 0) CFx.sound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 0.5f);
                int shown = 0;
                for (LivingEntity e : Targets.near(c, l, radius)) {
                    Vector v = l.toVector().subtract(e.getLocation().toVector());
                    if (v.lengthSquared() > 1) e.setVelocity(e.getVelocity().multiply(0.5).add(v.normalize().multiply(0.15)));
                    CFx.effect(e, PotionEffectType.GLOWING, 10, 0);
                    if (t % 4 == 0 && shown++ < 5) CFx.dustLine(l, CFx.center(e), Color.fromRGB(0x9FF4FF), 0.7f, 16);
                }
                l.getWorld().spawnParticle(Particle.GLOW, l, 2, 0.2, 0.2, 0.2, 0);
                return true;
            }
            if (t == pull) {
                BlockData jaw = Material.DARK_PRISMARINE.createBlockData();
                jaws.add(CFx.block(l.clone().add(0, 1.4, 0), jaw, 2.4f, 0.5f, 2.4f, false));
                jaws.add(CFx.block(l.clone().add(0, -1.8, 0), jaw, 2.4f, 0.5f, 2.4f, false));
            }
            if (t == pull + 1 && jaws.size() == 2) {
                jaws.get(0).teleport(l.clone().add(0, 0.2, 0));
                jaws.get(1).teleport(l.clone().add(0, -0.6, 0));
            }
            if (t == pull + 3) {
                CFx.sound(l, Sound.ENTITY_PHANTOM_BITE, 2f, 0.4f);
                CFx.sound(l, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1.2f, 0.9f);
                CFx.p(l, Particle.BUBBLE_POP, 40, 1.2, 0.1);
                for (LivingEntity e : Targets.near(c, l, 3)) {
                    Damage.deal(c, e, damage);
                    CFx.effect(e, PotionEffectType.DARKNESS, 40, 0);
                }
            }
            return t < pull + 10;
        }), () -> {
            CFx.kill(lure);
            jaws.forEach(CFx::kill);
        });
        return true;
    }

    // ------------------------------------------------------------------ Dunewyrm Fang: sand_dive

    private static boolean sandDive(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (!c.isOnGround() || DIVING.contains(c.getUniqueId())) return false;
        LivingEntity target = null;
        double bd = Double.MAX_VALUE;
        for (LivingEntity t : Targets.near(c, c.getLocation(), ctx.num("range", 12))) {
            double d = t.getLocation().distanceSquared(c.getLocation());
            if (d < bd) {
                bd = d;
                target = t;
            }
        }
        LivingEntity aim = target;
        Location goal = aim != null ? aim.getLocation() : c.getLocation().add(flat(c).multiply(ctx.num("range", 12)));
        DIVING.add(c.getUniqueId());
        CFx.effect(c, PotionEffectType.INVISIBILITY, 30, 0);
        // players are protected through CreatureModule.onDamaged (diving()); the invulnerable flag is saved in
        // playerdata and would stick after a crash mid-dive
        if (!(c instanceof org.bukkit.entity.Player)) c.setInvulnerable(true);
        CFx.blockDust(c.getLocation(), CFx.groundData(c.getLocation()), 30, 0.6);
        CFx.sound(c.getLocation(), Sound.BLOCK_SAND_BREAK, 1.4f, 0.6f);
        CFx.loop(1, 1, i -> {
            if (!c.isValid() || !DIVING.contains(c.getUniqueId())) return false;
            Location to = aim != null && aim.isValid() ? aim.getLocation() : goal;
            Vector v = to.toVector().subtract(c.getLocation().toVector()).setY(0);
            Location here = c.getLocation();
            here.getWorld().spawnParticle(Particle.BLOCK, here.clone().add(0, 0.1, 0), 8, 0.4, 0.05, 0.4, 0, CFx.groundData(here));
            if (i % 5 == 0) CFx.sound(here, Sound.BLOCK_SAND_HIT, 1f, 0.6f);
            if (v.length() > 1.4 && i < 20) {
                c.setVelocity(v.normalize().multiply(0.75).setY(Math.min(0, c.getVelocity().getY())));
                return true;
            }
            return false;
        }, () -> {
            if (!DIVING.remove(c.getUniqueId())) return;
            surfaceDiver(c);
            if (!c.isValid()) return;
            Location at = c.getLocation();
            c.setVelocity(new Vector(0, 0.55, 0));
            noFall(c, 40);
            CFx.blockDust(at, CFx.groundData(at), 50, 1.2);
            CFx.sound(at, Sound.BLOCK_SAND_BREAK, 2f, 0.5f);
            for (LivingEntity t : Targets.near(c, at, 2.5)) {
                Damage.deal(c, t, ctx.num("damage", 10));
                t.setVelocity(t.getVelocity().add(new Vector(0, ctx.num("knockup", 1.0), 0)));
            }
        });
        return true;
    }

    /** True while {@code id} is under the sand (Sand Dive): takes no damage. */
    static boolean diving(UUID id) {
        return DIVING.contains(id);
    }

    private static void surfaceDiver(LivingEntity c) {
        if (!(c instanceof org.bukkit.entity.Player)) c.setInvulnerable(false);
        c.removePotionEffect(PotionEffectType.INVISIBILITY);
    }

    // ------------------------------------------------------------------ Avalanche Fists: avalanche_slam

    private static boolean avalancheSlam(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        c.setVelocity(flat(c).multiply(0.2).setY(0.6));
        noFall(c, 60);
        double distance = ctx.num("distance", 9), damage = ctx.num("damage", 9);
        int freeze = (int) ctx.num("freeze", 60);
        CFx.sound(c.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 1.2f, 0.8f);
        List<BlockDisplay> rocks = new ArrayList<>();
        java.util.Map<BlockDisplay, Integer> rockAges = new java.util.HashMap<>();
        Location[] origin = new Location[1];
        int[] t0 = {-1};
        Set<String> hit = new HashSet<>();
        int roll = (int) Math.ceil(distance / 0.5);
        CFx.loop(4, 1, i -> {
            if (!c.isValid()) return false;
            if (origin[0] == null) {
                if (!c.isOnGround() && i < 20) return true;
                origin[0] = c.getLocation();
                CFx.blockDust(origin[0], Material.PACKED_ICE.createBlockData(), 50, 1.4);
                CFx.p(origin[0], Particle.SNOWFLAKE, 40, 1.5, 0.1);
                CFx.sound(origin[0], Sound.BLOCK_GLASS_BREAK, 2f, 0.5f);
                CFx.sound(origin[0], Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
                for (int k = 0; k < 8; k++) rocks.add(CFx.block(origin[0], Material.PACKED_ICE.createBlockData(), 0.9f, 0.9f, 0.9f, false));
                t0[0] = i;
                return true;
            }
            int step = i - t0[0];
            for (int k = 0; k < rocks.size(); k++) {
                BlockDisplay r = rocks.get(k);
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(r.getLocation(), c.getUniqueId())) continue;
                int rockStep = Math.min(roll, rockAges.getOrDefault(r, 0) + 1);
                rockAges.put(r, rockStep);
                double a = Math.PI * 2 * k / rocks.size();
                Location l = CFx.ground(origin[0].clone().add(Math.cos(a) * 0.5 * Math.min(roll, rockStep), 0, Math.sin(a) * 0.5 * Math.min(roll, rockStep)));
                r.teleport(l);
                CFx.morph(r, new Transformation(new Vector3f(-0.45f, 0, -0.45f), new AxisAngle4f(rockStep * 0.5f, (float) Math.sin(a), 0, (float) -Math.cos(a)),
                        new Vector3f(0.9f, 0.9f, 0.9f), new AxisAngle4f()), 1);
                if (rockStep % 3 == 0) l.getWorld().spawnParticle(Particle.SNOWFLAKE, l.clone().add(0, 0.5, 0), 2, 0.2, 0.2, 0.2, 0.01);
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(l, c.getUniqueId())) continue;
                for (LivingEntity t : Targets.near(c, l.clone().add(0, 0.5, 0), 1.4)) {
                    if (!hit.add(t.getUniqueId().toString())) continue;   // one rock hit per target per cast (8 at once one-shot players)
                    Damage.deal(c, t, damage);
                    CFx.effect(t, PotionEffectType.SLOWNESS, freeze, 1);
                    CFx.p(CFx.center(t), Particle.SNOWFLAKE, 12, 0.4, 0.05);
                }
            }
            return rocks.stream().anyMatch(r -> rockAges.getOrDefault(r, 0) < roll || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(r.getLocation(), c.getUniqueId()));
        }, () -> rocks.forEach(r -> {
            if (r.isValid()) CFx.blockDust(r.getLocation(), Material.PACKED_ICE.createBlockData(), 8, 0.4);
            CFx.kill(r);
        }));
        return true;
    }

    // ------------------------------------------------------------------ Skytalon Longbow: talon_strike

    private static void talons(AbilityContext ctx, Location at) {
        LivingEntity c = ctx.caster();
        double damage = ctx.num("damage", 7), radius = ctx.num("radius", 2.5);
        for (int k = 0; k < 3; k++) {
            Location spot = CFx.ground(at.clone().add(k == 0 ? 0 : CFx.rnd().nextDouble(-1.5, 1.5), 0, k == 0 ? 0 : CFx.rnd().nextDouble(-1.5, 1.5)));
            CFx.later(k * 6L, () -> {
                if (!c.isValid()) return;
                CFx.ring(spot, radius, Particle.CLOUD, 18);
                ItemDisplay talon = CFx.item(spot.clone().add(0, 12, 0), model("stormtalon"), 1.6f, true);
                CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> talon.getLocation(), i -> {
                    if (!talon.isValid()) return false;
                    talon.teleport(spot.clone().add(0, 12 - 3 * Math.min(4, i + 1), 0));
                    return i < 3 || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(talon.getLocation(), c.getUniqueId());
                }), () -> {
                    CFx.kill(talon);
                    CFx.p(spot, Particle.CLOUD, 16, radius * 0.4, 0.05);
                    CFx.p(spot.clone().add(0, 0.3, 0), Particle.ELECTRIC_SPARK, 20, 0.6, 0.2);
                    CFx.sound(spot, Sound.ENTITY_PHANTOM_BITE, 1.4f, 0.7f);
                    CFx.sound(spot, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.4f, 1.8f);
                    for (LivingEntity t : Targets.near(c, spot, radius)) {
                        Damage.deal(c, t, damage);
                        t.setVelocity(t.getVelocity().add(new Vector(0, 0.4, 0)));
                    }
                });
            });
        }
    }

    // ------------------------------------------------------------------ Jadecoil Whip: serpent_bind

    private static boolean serpentBind(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = Targets.looking(c, ctx.num("range", 14));
        if (t == null) return false;
        int bind = (int) ctx.num("bind", 40);
        double damage = ctx.num("damage", 4);
        CFx.dustLine(c.getEyeLocation(), CFx.center(t), JADE, 1.2f, 30);
        CFx.sound(c.getLocation(), Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 0.6f);
        CFx.effect(t, PotionEffectType.SLOWNESS, bind, 3);
        CFx.effect(t, PotionEffectType.POISON, bind, 0);
        CFx.loop(0, 2, i -> {
            if (!t.isValid() || !c.isValid()) return false;
            Location base = t.getLocation();
            for (int k = 0; k < 3; k++) {
                double a = i * 0.5 + k * 2.1, y = ((i * 0.12 + k * 0.6) % 1.8);
                CFx.dust(base.clone().add(Math.cos(a) * 0.6, y, Math.sin(a) * 0.6), JADE, 1.1f, 1, 0);
            }
            if (i == 5 || i == 15) Damage.deal(c, t, damage);
            return i * 2 < bind;
        }, () -> {
            if (!t.isValid() || !c.isValid() || t.getWorld() != c.getWorld()) return;
            Vector v = c.getLocation().toVector().subtract(t.getLocation().toVector());
            if (v.lengthSquared() < 4) return;
            t.setVelocity(v.multiply(0.18).setY(0.45));
            CFx.sound(t.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.4f, 0.6f);
        });
        return true;
    }

    // ------------------------------------------------------------------ Toothsaw Cutlass: toothsaw_rend

    private static boolean toothsawRend(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 4), damage = ctx.num("damage", 5);
        CreatureModule mod = CreatureModule.get();
        for (int k = 0; k < 3; k++) {
            final int n = k;
            CFx.later(k * 4L, () -> {
                if (!c.isValid()) return;
                Location eye = c.getEyeLocation();
                Vector dir = flat(c);
                for (int s = -2; s <= 2; s++) {
                    Vector side = dir.clone().rotateAroundY(Math.toRadians(s * 22));
                    Location l = eye.clone().add(side.multiply(range * 0.7)).add(0, -0.3, 0);
                    l.getWorld().spawnParticle(Particle.SWEEP_ATTACK, l, 1, 0, 0, 0, 0);
                    CFx.dust(l, n == 2 ? BLOOD : Color.fromRGB(0xE8E2D4), 1.0f, 2, 0.1);
                }
                CFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.9f + n * 0.2f);
                for (LivingEntity t : Targets.cone(c, range, 100)) {
                    Damage.deal(c, t, damage);
                    if (mod != null) mod.bleedStack(t, c, 4, 3);
                }
            });
        }
        return true;
    }

    // ------------------------------------------------------------------ Squidbeak Pike: inkburst_thrust

    private static boolean inkburst(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector dir = c.getLocation().getDirection().normalize();
        Location start = c.getLocation().add(0, 0.8, 0);
        double damage = ctx.num("damage", 12);
        int ticks = (int) Math.max(2, Math.round(ctx.num("distance", 7) / 1.6));
        Set<UUID> hit = new HashSet<>(), blind = new HashSet<>();
        CFx.effect(c, PotionEffectType.INVISIBILITY, (int) ctx.num("invis", 40), 0);
        CFx.sound(start, Sound.ENTITY_SQUID_SQUIRT, 1.6f, 0.6f);
        noFall(c, 40);
        CFx.loop(0, 1, i -> {
            if (!c.isValid()) return false;
            if (i < ticks) {
                c.setVelocity(dir.clone().multiply(1.6).setY(Math.max(-0.2, dir.getY() * 1.6)));
                for (LivingEntity t : Targets.near(c, c.getLocation(), 1.6)) {
                    if (!hit.add(t.getUniqueId())) continue;
                    Damage.deal(c, t, damage);
                    CFx.p(CFx.center(t), Particle.CRIT, 12, 0.3, 0.2);
                }
            }
            if (i % 5 == 0) {
                CFx.p(start, Particle.SQUID_INK, 25, 1.4, 0.03);
                for (LivingEntity t : Targets.near(c, start, 2.6)) {
                    if (blind.add(t.getUniqueId())) CFx.effect(t, PotionEffectType.BLINDNESS, 60, 0);
                }
            }
            return i < 60;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ Stormbell Wand: bellchime_storm

    private static boolean bellchime(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = CFx.ground(Targets.aim(c, ctx.num("range", 20))).add(0, 1.6, 0);
        double radius = ctx.num("radius", 6), damage = ctx.num("damage", 6);
        ItemDisplay bell = CFx.item(at, model("charged_bell"), 1.3f, true);
        CFx.sound(at, Sound.BLOCK_BELL_RESONATE, 1.2f, 1.4f);
        CFx.loop(1, 1, i -> {
            if (!bell.isValid() || !c.isValid()) return false;
            bell.teleport(at.clone().add(0, Math.sin(i * 0.2) * 0.15, 0));
            if (i >= 10 && (i - 10) % 15 == 0) {
                CFx.sound(at, Sound.BLOCK_BELL_USE, 2f, 1.3f + (i - 10) / 15 * 0.1f);
                CFx.p(at, Particle.ELECTRIC_SPARK, 30, radius * 0.25, 0.3);
                CFx.ring(at.clone().add(0, -1.4, 0), radius, Particle.ELECTRIC_SPARK, 24);
                int zapped = 0;
                for (LivingEntity t : Targets.near(c, at, radius)) {
                    if (zapped++ >= 3) break;
                    CFx.line(at, CFx.center(t), Particle.ELECTRIC_SPARK, 20);
                    Damage.deal(c, t, damage);
                }
            }
            return i < 10 + 15 * 3 + 2;
        }, () -> CFx.kill(bell));
        return true;
    }

    // ------------------------------------------------------------------ Tuskhewn Greataxe: tusk_cleave

    private static boolean tuskCleave(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 5);
        Location eye = c.getEyeLocation();
        Vector dir = flat(c);
        for (int s = -3; s <= 3; s++) {
            Vector side = dir.clone().rotateAroundY(Math.toRadians(s * 22));
            Location l = eye.clone().add(side.multiply(range * 0.75)).add(0, -0.4, 0);
            l.getWorld().spawnParticle(Particle.SWEEP_ATTACK, l, 1, 0, 0, 0, 0);
            l.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 5, 0.3, 0.2, 0.3, 0.02);
        }
        CFx.sound(c.getLocation(), Sound.BLOCK_GLASS_BREAK, 1.4f, 0.5f);
        CFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 0.6f);
        for (LivingEntity t : Targets.cone(c, range, 140)) {
            Damage.deal(c, t, ctx.num("damage", 11));
            CFx.effect(t, PotionEffectType.SLOWNESS, (int) ctx.num("freeze", 50), 2);
            Damage.knock(t, c.getLocation(), 0.8, 0.25);
            CFx.blockDust(CFx.center(t), Material.ICE.createBlockData(), 10, 0.4);
        }
        return true;
    }

    // ------------------------------------------------------------------ Jadefang Kris: venom_lunge

    private static boolean venomLunge(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = Targets.looking(c, ctx.num("range", 10));
        if (t == null) return false;
        Vector facing = t.getLocation().getDirection().setY(0);
        if (facing.lengthSquared() < 1e-4) facing = new Vector(0, 0, 1);
        facing.normalize();
        Location behind = t.getLocation().add(facing.clone().multiply(-1.2));
        if (!behind.getBlock().isPassable() || !behind.clone().add(0, 1, 0).getBlock().isPassable()) {
            Location front = t.getLocation().add(facing.clone().multiply(1.2));
            if (!front.getBlock().isPassable() || !front.clone().add(0, 1, 0).getBlock().isPassable()) return false;   // never into a wall
            behind = front;
        }
        CFx.dust(CFx.center(c), JADE, 1.4f, 14, 0.4);
        behind.setDirection(t.getLocation().toVector().subtract(behind.toVector()));
        c.teleport(behind);
        Damage.deal(c, t, ctx.num("damage", 7));
        CFx.effect(t, PotionEffectType.POISON, (int) ctx.num("poison", 80), 1);
        CFx.dust(CFx.center(t), JADE, 1.6f, 18, 0.4);
        CFx.sound(t.getLocation(), Sound.ENTITY_SPIDER_HURT, 1.2f, 1.4f);
        return true;
    }

    // ------------------------------------------------------------------ Swamp Ivory Longbow: bogsnare_arrow

    private static void snare(AbilityContext ctx, LivingEntity t) {
        LivingEntity c = ctx.caster();
        int ticks = (int) ctx.num("snare", 50);
        Damage.deal(c, t, ctx.num("damage", 3));
        CFx.effect(t, PotionEffectType.SLOWNESS, ticks, 4);
        Location feet = t.getLocation();
        BlockDisplay mud = CFx.block(feet.clone().add(0, -0.1, 0), Material.MUD.createBlockData(), 1.4f, 0.35f, 1.4f, false);
        CFx.sound(feet, Sound.BLOCK_MUD_BREAK, 1.6f, 0.6f);
        CFx.loop(0, 1, i -> {
            if (!t.isValid() || t.isDead()) return false;
            Vector v = t.getVelocity();
            t.setVelocity(new Vector(v.getX() * 0.2, Math.min(0, v.getY()), v.getZ() * 0.2));
            if (i % 5 == 0) CFx.dustRing(t.getLocation(), 0.8, MUD, 1.3f, 10);
            return i < ticks;
        }, () -> CFx.kill(mud));
    }
}
