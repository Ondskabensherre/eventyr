package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Close-combat signatures: phase_flurry, pinning_thrust, piston_drive, pressure_vent, shadowstep_strike,
 * wayseeker_parry and thousand_cuts.
 */
final class TwoMelee implements Listener {

    private static final Color VOIDP = Color.fromRGB(0x7A3BD1);
    private static final Color STEEL = Color.fromRGB(0xC9D1DB);
    private static final Color MAGMA = Color.fromRGB(0xFF6A1A);
    private static final EquipmentSlot[] GEAR = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoMelee(), Eventyr.get());
        TwoFx.onShutdown(() -> { PRESSURE.clear(); PARRY.clear(); });
        m.registerSignature("phase_flurry", TwoMelee::phaseFlurry);
        m.registerSignature("pinning_thrust", TwoMelee::pinningThrust);
        m.registerSignature("piston_drive", TwoMelee::pistonDrive);
        m.registerSignature("pressure_vent", TwoMelee::pressureVent);
        m.registerSignature("shadowstep_strike", TwoMelee::shadowstep);
        m.registerSignature("wayseeker_parry", TwoMelee::parry);
        m.registerSignature("thousand_cuts", TwoMelee::thousandCuts);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        PRESSURE.remove(e.getPlayer().getUniqueId());
        PARRY.remove(e.getPlayer().getUniqueId());
    }

    private static void moveTo(LivingEntity e, Location to) {
        if (e instanceof Player) {
            e.setVelocity(to.toVector().subtract(e.getLocation().toVector()).multiply(0.75));
        } else {
            Location l = to.clone();
            l.setYaw(e.getLocation().getYaw());
            l.setPitch(e.getLocation().getPitch());
            if (TwoFx.passable(l)) e.teleport(l);
        }
        e.setFallDistance(0);
    }

    // ================================================================== phase_flurry

    private static boolean phaseFlurry(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        List<LivingEntity> all = TwoFx.near(c, c.getLocation(), ctx.num("radius", 10));
        int n = (int) Math.min(all.size(), Math.max(1, ctx.num("targets", 4)));
        if (n == 0) return false;
        List<LivingEntity> targets = new ArrayList<>(all.subList(0, n));
        int interval = (int) Math.max(1, ctx.num("interval", 5));
        double damage = ctx.num("damage", 8);
        Location start = c.getLocation().clone();
        UUID id = c.getUniqueId();
        TwoFx.INVULN.add(id);
        TwoFx.sound(start, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.5f);
        TwoFx.loop(0, interval, i -> {
            if (!c.isValid() || c.isDead()) return false;
            if (i >= targets.size()) return false;
            LivingEntity t = targets.get(i);
            if (!t.isValid() || t.isDead() || !t.getWorld().equals(c.getWorld())) return true;
            Location from = c.getLocation();
            Vector tf = t.getLocation().getDirection().setY(0);
            if (tf.lengthSquared() < 1e-4) tf = new Vector(1, 0, 0);
            tf.normalize();
            Location dest = null;
            for (double ang : new double[]{180, 135, -135, 90, -90, 0}) {
                Vector off = TwoFx.yaw(tf, ang).multiply(t.getWidth() / 2 + 0.9);
                Location cand = t.getLocation().add(off);
                if (TwoFx.passable(cand)) { dest = cand; break; }
            }
            if (dest == null) dest = t.getLocation();
            dest.setDirection(TwoFx.center(t).toVector().subtract(dest.clone().add(0, c.getEyeHeight(), 0).toVector()));
            for (int k = 0; k < 6; k++) TwoFx.dust(from.clone().add(0, k * 0.35, 0), VOIDP, 1.3f, 1, 0.08);
            TwoFx.p(from.clone().add(0, 1, 0), Particle.PORTAL, 12, 0.3, 0.4);
            TwoFx.trail(TwoFx.center(c), TwoFx.center(t), VOIDP, 4);
            c.teleport(dest);
            c.setFallDistance(0);
            Damage.deal(c, t, damage);
            Location at = TwoFx.center(t);
            TwoFx.p(at, Particle.SWEEP_ATTACK, 2, 0.3, 0);
            TwoFx.p(at, Particle.CRIT, 10, 0.3, 0.3);
            TwoFx.p(at, Particle.REVERSE_PORTAL, 10, 0.3, 0.05);
            TwoFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.6f + i * 0.1f);
            TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 1.3f);
            return true;
        }, () -> {
            TwoFx.later(interval, () -> {
                TwoFx.INVULN.remove(id);
                if (!c.isValid() || c.isDead()) return;
                if (start.getWorld().equals(c.getWorld())) {
                    TwoFx.trail(TwoFx.center(c), start.clone().add(0, 1, 0), VOIDP, 5);
                    c.teleport(start);
                    TwoFx.noFall(c, 40);
                }
                TwoFx.p(start.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 25, 0.3, 0.08);
                TwoFx.sound(start, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.8f);
            });
        });
        return true;
    }

    // ================================================================== pinning_thrust

    private static boolean pinningThrust(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector d = TwoFx.flat(ctx);
        double lunge = ctx.num("lunge", 6);
        double carry = ctx.num("carry", 4);
        int pinTicks = (int) ctx.num("pin_ticks", 40);
        double damage = ctx.num("damage", 8);
        double wall = ctx.num("wall_damage", 16);
        String model = ctx.def() != null ? ctx.def().id : "sentinels_glaive";
        double speed = lunge / 6.0;
        LivingEntity[] victim = {null};
        double[] carried = {0};
        boolean[] pinned = {false};
        TwoFx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 1f, 1.3f);
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || t >= 6 + 4) return false;
            if (t >= 6 && victim[0] == null) return false;
            Location from = TwoFx.center(c);
            if (TwoFx.clear(from, d, speed + 0.5) < speed + 0.4) return false;
            c.setVelocity(d.clone().multiply(speed).setY(Math.min(0.1, c.getVelocity().getY())));
            TwoFx.p(from.clone().add(d.clone().multiply(1.2)), Particle.CRIT, 3, 0.1, 0.05);
            TwoFx.dust(from.clone().subtract(d), STEEL, 1f, 2, 0.15);
            if (victim[0] == null) {
                List<LivingEntity> hit = TwoFx.line(c, from, d, 1.8, 0.9);
                if (hit.isEmpty()) return true;
                victim[0] = hit.getFirst();
                TwoFx.sound(victim[0].getLocation(), Sound.ITEM_TRIDENT_HIT, 1.2f, 0.9f);
            }
            LivingEntity v = victim[0];
            if (!v.isValid() || v.isDead()) return false;
            Location tip = TwoFx.center(c).add(d.clone().multiply(1.1 + v.getWidth() / 2)).subtract(0, v.getHeight() / 2, 0);
            Location probe = tip.clone().add(d.clone().multiply(v.getWidth() / 2 + 0.45)).add(0, Math.min(0.9, v.getHeight() / 2), 0);
            Block ahead = probe.getBlock();
            if (ahead.isSolid() || probe.clone().add(0, 0.6, 0).getBlock().isSolid()) {
                pin(c, v, d, ahead, model, pinTicks, wall);
                pinned[0] = true;
                c.setVelocity(new Vector(0, c.getVelocity().getY(), 0));
                return false;
            }
            if (TwoFx.isBoss(v)) return false;
            moveTo(v, tip);
            carried[0] += speed;
            return carried[0] < carry;
        }, () -> {
            LivingEntity v = victim[0];
            if (v == null || pinned[0] || !v.isValid()) return;
            Damage.deal(c, v, damage);
            TwoFx.push(v, d.clone().multiply(1.2).setY(0.35));
            TwoFx.p(TwoFx.center(v), Particle.SWEEP_ATTACK, 1, 0, 0);
            TwoFx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
        });
        return true;
    }

    private static void pin(LivingEntity c, LivingEntity v, Vector d, Block wall, String model, int ticks, double damage) {
        Damage.deal(c, v, damage);
        if (!TwoFx.isBoss(v)) TwoHold.hold(v, ticks);
        Location at = TwoFx.center(v);
        BlockData wd = wall.getType().isSolid() ? wall.getBlockData() : Material.STONE.createBlockData();
        TwoFx.block(at.clone().add(d.clone().multiply(v.getWidth() / 2 + 0.3)), wd, 30, 0.35);
        TwoFx.p(at, Particle.CRIT, 20, 0.3, 0.3);
        TwoFx.sound(at, Sound.ITEM_TRIDENT_HIT, 1.4f, 0.7f);
        TwoFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.9f, 1.3f);
        if (TwoFx.isBoss(v)) return;
        Location l = at.clone().subtract(d.clone().multiply(0.4));
        l.setDirection(d);
        ItemDisplay glaive = TwoFx.weaponDisplay(l, model, 1.5f);
        glaive.teleport(l);
        TwoFx.loop(5, 5, t -> {
            if (t * 5 >= ticks || !v.isValid() || v.isDead() || !glaive.isValid()) return false;
            TwoFx.dust(TwoFx.center(v), Color.fromRGB(0x8A0A12), 1f, 2, 0.2);
            return true;
        }, () -> {
            TwoFx.kill(glaive);
            if (v.isValid()) TwoFx.sound(v.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.8f, 1.4f);
        });
        if (v instanceof Player vp) TwoFx.bar(vp, "Pinned to the wall!", 0xC9D1DB);
    }

    // ================================================================== piston_drive

    private static boolean pistonDrive(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int windup = (int) Math.max(1, ctx.num("windup", 10));
        double length = ctx.num("length", 4);
        double push = ctx.num("push", 6);
        double damage = ctx.num("damage", 8);
        double wall = ctx.num("wall_damage", 12);
        TwoFx.effect(c, PotionEffectType.SLOWNESS, windup + 2, 2);
        TwoFx.sound(c.getLocation(), Sound.BLOCK_PISTON_CONTRACT, 1.2f, 0.6f);
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || t >= windup) return false;
            Location hammer = c.getEyeLocation().add(TwoFx.flat(c).multiply(0.7)).add(0, -0.5, 0);
            TwoFx.p(hammer, Particle.CLOUD, 2, 0.15, 0.04);
            if (t % 3 == 0) TwoFx.p(hammer, Particle.WHITE_SMOKE, 3, 0.2, 0.03);
            if (t % 4 == 0) TwoFx.sound(hammer, Sound.BLOCK_FIRE_EXTINGUISH, 0.35f, 1.4f + t * 0.04f);
            return true;
        }, () -> {
            if (!c.isValid() || c.isDead()) return;
            slam(c, TwoFx.flat(ctx), length, push, damage, wall);
        });
        return true;
    }

    private static void slam(LivingEntity c, Vector d, double length, double push, double damage, double wall) {
        Location origin = c.getLocation().add(0, c.getHeight() * 0.55, 0).add(d.clone().multiply(0.6));
        origin.setDirection(d);
        BlockData head = Material.PISTON_HEAD.createBlockData();
        if (head instanceof Directional dir) dir.setFacing(BlockFace.SOUTH);
        BlockDisplay piston = TwoFx.blockDisplay(origin, head, 1.0f);
        BlockDisplay shaft = TwoFx.blockDisplay(origin, Material.SMOOTH_STONE.createBlockData(), new Vector3f(0.25f, 0.25f, 0.01f));
        for (BlockDisplay b : List.of(piston, shaft)) {
            b.setRotation(origin.getYaw(), 0);
            b.setInterpolationDuration(3);
        }
        float len = (float) length;
        TwoFx.morph(piston, new Vector3f(-0.5f, -0.5f, -0.5f + len), new Quaternionf(), new Vector3f(1f), 3);
        TwoFx.morph(shaft, new Vector3f(-0.125f, -0.125f, 0), new Quaternionf(), new Vector3f(0.25f, 0.25f, len), 3);
        TwoFx.sound(origin, Sound.BLOCK_PISTON_EXTEND, 1.6f, 0.6f);
        TwoFx.sound(origin, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.2f, 0.7f);
        TwoFx.p(origin, Particle.CLOUD, 10, 0.3, 0.1);
        Location eye = origin.clone();
        TwoFx.later(2, () -> {
            for (LivingEntity v : TwoFx.line(c, eye, d, length + 0.6, 1.2)) {
                Damage.deal(c, v, damage);
                TwoFx.push(v, d.clone().multiply(push / 4).setY(0.25));
                TwoFx.p(TwoFx.center(v), Particle.CRIT, 12, 0.3, 0.3);
                track(c, v, d, wall);
            }
        });
        TwoFx.later(7, () -> {
            TwoFx.morph(piston, new Vector3f(-0.5f, -0.5f, -0.5f), new Quaternionf(), new Vector3f(1f), 4);
            TwoFx.morph(shaft, new Vector3f(-0.125f, -0.125f, 0), new Quaternionf(), new Vector3f(0.25f, 0.25f, 0.01f), 4);
            TwoFx.sound(origin, Sound.BLOCK_PISTON_CONTRACT, 1f, 0.8f);
        });
        TwoFx.later(12, () -> { TwoFx.kill(piston); TwoFx.kill(shaft); });
    }

    /** Watches a launched victim; slamming into a wall deals the extra damage once. */
    private static void track(LivingEntity c, LivingEntity v, Vector d, double wall) {
        TwoFx.loop(1, 1, t -> {
            if (!v.isValid() || v.isDead() || t > 14) return false;
            Location probe = v.getLocation().add(d.clone().multiply(v.getWidth() / 2 + 0.35)).add(0, Math.min(1, v.getHeight() / 2), 0);
            if (!probe.getBlock().isSolid()) return true;
            Vector vel = v.getVelocity().setY(0);
            if (t > 0 && vel.lengthSquared() < 0.0025 && t > 6) return false;
            Damage.deal(c, v, wall);
            TwoFx.block(probe, probe.getBlock().getBlockData(), 30, 0.4);
            TwoFx.sound(probe, Sound.BLOCK_ANVIL_LAND, 1f, 0.8f);
            TwoFx.sound(probe, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.6f);
            TwoFx.p(probe, Particle.EXPLOSION, 1, 0, 0);
            return false;
        }, null);
    }

    // ================================================================== pressure_vent

    private static final Map<UUID, Integer> PRESSURE = new HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getFinalDamage() <= 0 || !TwoFx.wields(p, "pressure_vent")) return;
        int max = (int) TwoFx.param("pressure_vent", "max_charge", 5);
        int n = Math.min(max, PRESSURE.getOrDefault(p.getUniqueId(), 0) + 1);
        PRESSURE.put(p.getUniqueId(), n);
        pressureBar(p, n, max);
        TwoFx.p(p.getLocation().add(0, 1, 0), Particle.LAVA, 1 + n / 2, 0.3, 0);
        p.playSound(p.getLocation(), Sound.BLOCK_LAVA_POP, 0.8f, 0.6f + n * 0.15f);
    }

    private static void pressureBar(Player p, int n, int max) {
        TwoFx.bar(p, "PRESSURE " + TwoFx.meter(n / (double) max, max, '▰', '▱') + (n >= max ? "  MAX" : ""), n >= max ? 0xFF3A1A : 0xFF8A2A);
    }

    private static boolean pressureVent(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int charges = c instanceof Player ? PRESSURE.getOrDefault(c.getUniqueId(), 0) : (int) ctx.num("max_charge", 5) / 2;
        if (charges <= 0) {
            if (ctx.player() != null) pressureBar(ctx.player(), 0, (int) ctx.num("max_charge", 5));
            return false;
        }
        PRESSURE.remove(c.getUniqueId());
        double dmg = ctx.num("per_charge", 4) * charges;
        int arm = (int) Math.max(1, ctx.num("arm_length", 4));
        Vector f = TwoFx.flat(c);
        Vector[] dirs = {f, f.clone().multiply(-1), TwoFx.yaw(f, 90), TwoFx.yaw(f, -90)};
        Location base = c.getLocation();
        Set<LivingEntity> hit = new HashSet<>();
        TwoFx.sound(base, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.6f);
        TwoFx.sound(base, Sound.BLOCK_FIRE_EXTINGUISH, 1.2f, 0.5f);
        TwoFx.p(base.clone().add(0, 0.5, 0), Particle.LAVA, 10, 0.4, 0);
        List<BlockDisplay> pillars = new ArrayList<>();
        for (Vector dv : dirs) {
            Location tip = TwoFx.ground(base.clone().add(dv.clone().multiply(arm)));
            BlockDisplay pillar = TwoFx.blockDisplay(tip.clone().add(0, 0.05, 0), Material.MAGMA_BLOCK.createBlockData(), new Vector3f(0.8f, 0.01f, 0.8f));
            pillars.add(pillar);
        }
        TwoFx.loop(1, 2, k -> {
            if (k >= arm) return false;
            int step = k + 1;
            for (Vector dv : dirs) {
                Location p = TwoFx.ground(base.clone().add(dv.clone().multiply(step)));
                for (double y = 0; y <= 3; y += 0.5) {
                    TwoFx.p(p.clone().add(0, y, 0), Particle.FLAME, 2, 0.12, 0.02);
                    if (y % 1 == 0) TwoFx.dust(p.clone().add(0, y, 0), MAGMA, 1.4f, 1, 0.1);
                }
                TwoFx.p(p.clone().add(0, 0.5, 0), Particle.LAVA, 2, 0.2, 0);
                TwoFx.block(p.clone().add(0, 0.2, 0), Material.MAGMA_BLOCK.createBlockData(), 4, 0.3);
                for (LivingEntity v : TwoFx.near(c, p.clone().add(0, 1, 0), 1.6)) {
                    if (!hit.add(v)) continue;
                    Damage.deal(c, v, dmg);
                    v.setFireTicks(Math.max(v.getFireTicks(), 80));
                    v.setVelocity(v.getVelocity().setY(0.55));
                }
                TwoFx.sound(p, Sound.BLOCK_LAVA_POP, 1f, 0.7f + step * 0.1f);
            }
            if (step == arm) {
                for (BlockDisplay pl : pillars) {
                    TwoFx.morph(pl, new Vector3f(-0.4f, 0, -0.4f), new Quaternionf(), new Vector3f(0.8f, 3f, 0.8f), 4);
                }
                TwoFx.sound(base, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.6f);
            }
            return true;
        }, () -> TwoFx.later(16, () -> {
            for (BlockDisplay pl : pillars) TwoFx.morph(pl, new Vector3f(-0.4f, 0, -0.4f), new Quaternionf(), new Vector3f(0.8f, 0.01f, 0.8f), 8);
            TwoFx.later(9, () -> pillars.forEach(TwoFx::kill));
        }));
        if (ctx.player() != null) TwoFx.bar(ctx.player(), "VENTED ×" + charges, 0xFF6A1A);
        return true;
    }

    // ================================================================== shadowstep_strike

    private static boolean shadowstep(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = ctx.target();
        if (t == null || ctx.projectile() != null || !(ctx.event() instanceof EntityDamageByEntityEvent e)) return false;
        boolean invisible = c.hasPotionEffect(PotionEffectType.INVISIBILITY) || c.isInvisible();
        Vector facing = t.getLocation().getDirection().setY(0);
        Vector toWielder = c.getLocation().toVector().subtract(t.getLocation().toVector()).setY(0);
        boolean behind = false;
        if (facing.lengthSquared() > 1e-4 && toWielder.lengthSquared() > 1e-4) {
            double angle = Math.toDegrees(facing.normalize().angle(toWielder.normalize()));
            behind = angle > ctx.num("angle", 120);
        }
        if (!invisible && !behind) return false;
        e.setDamage(e.getDamage() * ctx.num("multiplier", 2.5));
        int silence = (int) (t instanceof Player ? ctx.num("player_silence_ticks", 40) : ctx.num("silence_ticks", 60));
        TwoHold.silence(t, silence);
        c.removePotionEffect(PotionEffectType.INVISIBILITY);
        Location at = TwoFx.center(t);
        TwoFx.p(at, Particle.SQUID_INK, 10, 0.3, 0.05);
        TwoFx.dust(at, Color.fromRGB(0x1A1424), 1.6f, 10, 0.35);
        TwoFx.p(at, Particle.CRIT, 8, 0.3, 0.2);
        TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 0.6f);
        TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.4f, 0.7f);
        TextDisplay mote = TwoFx.textDisplay(t.getLocation().add(0, t.getHeight() + 0.4, 0), Component.text("✖ silenced", TextColor.color(0x9A8AB0)), 0.7f);
        TwoFx.morph(mote, new Vector3f(0, 0.3f, 0), new Quaternionf(), new Vector3f(0.7f), 20);
        TwoFx.later(22, () -> TwoFx.kill(mote));
        return true;
    }

    // ================================================================== wayseeker_parry

    private static final class Parry {
        long until;
        long critUntil;
        boolean parried;
    }

    private static final Map<UUID, Parry> PARRY = new HashMap<>();

    private static boolean parry(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int window = (int) Math.max(1, ctx.num("window", 10));
        Parry p = PARRY.computeIfAbsent(c.getUniqueId(), u -> new Parry());
        p.until = TwoFx.now() + window;
        p.parried = false;
        String key = TwoFx.key(ctx);
        int cd = ctx.ability().cooldown;
        TwoFx.sound(c.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.8f);
        TwoFx.sound(c.getLocation(), Sound.ITEM_ARMOR_EQUIP_CHAIN, 0.8f, 1.6f);
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || p.parried || TwoFx.now() > p.until) return false;
            Location at = c.getLocation().add(0, 1.0, 0);
            double a = t * 0.9;
            for (int k = 0; k < 10; k++) {
                double ang = a + Math.PI * 2 * k / 10;
                TwoFx.p(at.clone().add(Math.cos(ang), 0, Math.sin(ang)), Particle.CRIT, 1, 0, 0);
            }
            return true;
        }, () -> {
            if (!p.parried && c.isValid()) TwoFx.later(1, () -> TwoFx.setCooldown(c, key, Math.max(1, cd / 2 - window)));
        });
        return true;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onParry(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getEntity() instanceof LivingEntity v)) return;
        Parry p = PARRY.get(v.getUniqueId());
        if (p == null || p.parried || TwoFx.now() > p.until) return;
        LivingEntity src = TwoFx.source(e.getDamager());
        if (src == null || src.equals(v)) return;
        e.setCancelled(true);
        p.parried = true;
        p.critUntil = TwoFx.now() + (long) TwoFx.param("wayseeker_parry", "crit_window", 40);
        if (e.getDamager() instanceof Projectile pr) {
            pr.remove();
        } else {
            TwoFx.effect(src, PotionEffectType.SLOWNESS, (int) TwoFx.param("wayseeker_parry", "stagger_ticks", 30), 2);
            Damage.knock(src, v.getLocation(), 0.4, 0.15);
        }
        Location at = v.getEyeLocation().add(v.getEyeLocation().getDirection().multiply(0.6)).add(0, -0.3, 0);
        TwoFx.flash(at, Color.WHITE);
        TwoFx.p(at, Particle.CRIT, 20, 0.2, 0.3);
        TwoFx.p(at, Particle.ELECTRIC_SPARK, 8, 0.15, 0.15);
        TwoFx.sound(at, Sound.ITEM_SHIELD_BLOCK, 1.2f, 1.2f);
        TwoFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.35f, 2f);
        if (v instanceof Player pl) TwoFx.bar(pl, "PARRY! Your next strike is a critical", 0xFFFFFF);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRiposte(EntityDamageByEntityEvent e) {
        Player pl = TwoFx.melee(e);
        if (pl == null) return;
        Parry p = PARRY.get(pl.getUniqueId());
        if (p == null || p.critUntil < TwoFx.now()) return;
        p.critUntil = 0;
        e.setDamage(e.getDamage() * TwoFx.param("wayseeker_parry", "crit_multiplier", 2.0));
        Location at = TwoFx.center(e.getEntity());
        TwoFx.p(at, Particle.ENCHANTED_HIT, 20, 0.3, 0.3);
        TwoFx.p(at, Particle.CRIT, 16, 0.3, 0.3);
        TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.2f, 1.1f);
    }

    // ================================================================== thousand_cuts

    private static boolean thousandCuts(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var baseHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        boolean whisperwind = ctx.player() != null && ctx.def() != null && "whisperwind".equals(ctx.def().id);
        if (whisperwind) return dk.ondskabensherre.eventyr.mythic.Whisperwind.windWave(ctx);
        java.util.function.ObjDoubleConsumer<LivingEntity> damageHit = whisperwind
                ? (target, amount) -> baseHit.accept(target, dk.ondskabensherre.eventyr.mythic.Whisperwind.damage(ctx.player(), amount))
                : baseHit;
        int duration = (int) Math.max(1, ctx.num("duration", 30));
        int interval = (int) Math.max(1, ctx.num("interval", 3));
        double radius = ctx.num("radius", 6);
        double damage = ctx.num("damage", 3);
        boolean hadInvis = c.hasPotionEffect(PotionEffectType.INVISIBILITY);
        c.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, duration + 4, 0, false, false, false));
        UUID id = c.getUniqueId();
        TwoFx.INVULN.add(id);
        hideGear(c, true);
        Location start = c.getLocation().add(0, 1, 0);
        TwoFx.p(start, Particle.CLOUD, whisperwind ? 5 : 20, 0.4, 0.05);
        TwoFx.p(start, Particle.SWEEP_ATTACK, 3, 0.6, 0);
        TwoFx.sound(start, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 1.6f);
        LivingEntity[] first = {null};
        TwoFx.loop(0, interval, t -> {
            if (!c.isValid() || c.isDead() || t * interval >= duration) return false;
            TwoFx.p(c.getLocation().add(0, 1, 0), Particle.SMALL_GUST, 1, 0.3, 0);
            for (LivingEntity v : TwoFx.near(c, c.getLocation(), radius)) {
                if (first[0] == null) first[0] = v;
                damageHit.accept(v, damage);
                Location at = TwoFx.center(v);
                Vector dir = new Vector(TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian() * 0.5, TwoFx.rnd().nextGaussian());
                if (dir.lengthSquared() < 1e-4) dir = new Vector(1, 0, 0);
                dir.normalize().multiply(1.3);
                if (whisperwind) TwoFx.line(at.clone().subtract(dir).add(0, -0.04, 0), at.clone().add(dir).add(0, -0.04, 0),
                        0.35, l -> TwoFx.dust(l, Color.fromRGB(0x24323F), 0.85f, 1, 0));
                TwoFx.line(at.clone().subtract(dir), at.clone().add(dir), 0.35, l -> TwoFx.dust(l, Color.fromRGB(0xE8F4FF), 0.45f, 1, 0));
                TwoFx.p(at, Particle.SWEEP_ATTACK, 1, 0.2, 0);
                TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.55f, 1.2f + TwoFx.rnd().nextFloat() * 0.8f);
            }
            return true;
        }, () -> {
            TwoFx.INVULN.remove(id);
            if (!hadInvis) c.removePotionEffect(PotionEffectType.INVISIBILITY);
            hideGear(c, false);
            if (!c.isValid() || c.isDead()) return;
            LivingEntity f = first[0];
            if (f != null && f.isValid() && !f.isDead() && f.getWorld().equals(c.getWorld())) {
                Vector facing = f.getLocation().getDirection().setY(0);
                if (facing.lengthSquared() < 1e-4) facing = new Vector(1, 0, 0);
                Location dest = f.getLocation().subtract(facing.normalize().multiply(1.5 + f.getWidth() / 2));
                if (TwoFx.passable(dest)) {
                    dest.setDirection(TwoFx.center(f).toVector().subtract(dest.clone().add(0, c.getEyeHeight(), 0).toVector()));
                    c.teleport(dest);
                    TwoFx.noFall(c, 40);
                }
            }
            Location at = c.getLocation().add(0, 1, 0);
            TwoFx.p(at, Particle.CLOUD, whisperwind ? 4 : 16, 0.3, 0.06);
            if (whisperwind) dk.ondskabensherre.eventyr.mythic.Cine.glint(at, 0xE8F4FF); else TwoFx.flash(at, Color.WHITE);
            TwoFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.8f);
            TwoFx.sound(at, Sound.ITEM_TRIDENT_RETURN, 0.8f, 1.6f);
        });
        return true;
    }

    /** Sends empty (or real) equipment of {@code c} to every other player in its world. */
    private static void hideGear(LivingEntity c, boolean hide) {
        if (!(c instanceof Player p)) return;
        Map<EquipmentSlot, ItemStack> gear = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot s : GEAR) gear.put(s, hide ? new ItemStack(Material.AIR) : p.getInventory().getItem(s));
        for (Player o : p.getWorld().getPlayers()) if (!o.equals(p)) o.sendEquipmentChange(p, gear);
    }
}
