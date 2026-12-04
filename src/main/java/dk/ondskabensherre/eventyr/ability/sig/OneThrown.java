package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Thrown and shot signatures: chakram flights (burning_orbit, comet_arc), the endglass teleport (endglass_echo),
 * orbiting guards (lodestone_orbit, intercept_protocol), venom darts (fan_of_vipers) and the frost sniper
 * (frozen_mark).
 */
final class OneThrown implements Listener {

    private static final NamespacedKey FROST_SHOT = Keys.key("one_frost_shot");
    private static final Color VENOM = Color.fromRGB(0x3FBF3F);

    private record Venom(UUID caster, int stacks, long until) {}

    /** Endglass chakrams in flight: thrower → display (found right after the library throw). */
    private static final Map<UUID, ItemDisplay> ENDGLASS = new HashMap<>();
    private static final Map<UUID, Long> ENDGLASS_AT = new HashMap<>();
    private static final Map<UUID, Venom> VENOM_STACKS = new HashMap<>();
    /** Frost sniper: ticks the bow has been drawn, and reload end. */
    private static final Map<UUID, Integer> DRAWN = new HashMap<>();
    private static final Map<UUID, Long> RELOAD = new HashMap<>();
    private static final Set<UUID> DRAW_POLL = new HashSet<>();

    private OneThrown() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneThrown(), OneFx.pl());
        m.registerSignature("burning_orbit", OneThrown::burningOrbit);
        m.registerSignature("comet_arc", OneThrown::cometArc);
        m.registerSignature("endglass_echo", OneThrown::endglassEcho);
        m.registerSignature("lodestone_orbit", OneThrown::lodestoneOrbit);
        m.registerSignature("intercept_protocol", OneThrown::interceptProtocol);
        m.registerSignature("fan_of_vipers", OneThrown::fanOfVipers);
        m.registerSignature("frozen_mark", OneThrown::frozenMark);
        m.onUse(OneThrown::watchThrow);
        OneFx.onDisable(() -> {
            ENDGLASS.clear(); ENDGLASS_AT.clear(); VENOM_STACKS.clear(); DRAWN.clear(); RELOAD.clear(); DRAW_POLL.clear();
        });
    }

    private static Location hand(LivingEntity c) {
        return c.getEyeLocation().subtract(0, 0.35, 0).add(c.getEyeLocation().getDirection().multiply(0.6));
    }

    private static ItemDisplay chakram(AbilityContext ctx, Location at, Material fallback) {
        ItemDisplay d = OneFx.item(at, OneFx.shown(ctx.item(), fallback), 1.1f);
        d.setTeleportDuration(1);
        return d;
    }

    private static void spin(ItemDisplay d, int t) {
        OneFx.animate(d, new Vector3f(), new Quaternionf().rotateX((float) Math.PI / 2).rotateZ(t * 0.8f), new Vector3f(1.1f), 1);
    }

    /** Blocks the item's normal throw while its signature keeps the chakram busy. */
    private static void blockThrow(AbilityContext ctx, int ticks) {
        if (ctx.def() == null) return;
        AbilityModule.get().setCooldown(ctx.caster(), ctx.def().id + ":throw_weapon", ticks);
    }

    // ------------------------------------------------------------------ burning_orbit

    private static boolean burningOrbit(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double distance = ctx.num("distance", 10);
        double orbitR = ctx.num("orbit_radius", 3);
        int orbitTicks = (int) ctx.num("orbit_ticks", 60);
        double dmg = ctx.num("damage", 5);
        int ignite = (int) (ctx.num("ignite_seconds", 3) * 20);
        Location pos = hand(c);
        Vector dir = c instanceof Player ? c.getEyeLocation().getDirection() : OneFx.aimPoint(c, ctx.target(), distance).toVector().subtract(pos.toVector()).normalize();
        double travel = Math.max(1, OneFx.clear(pos, dir, distance) - 0.5);
        ItemDisplay d = chakram(ctx, pos, Material.MAGMA_CREAM);
        Map<UUID, Long> lastHit = new HashMap<>();
        Location centre = pos.clone().add(dir.clone().multiply(travel));
        int outTicks = (int) Math.ceil(travel / 1.2);
        OneFx.snd(pos, Sound.ITEM_TRIDENT_THROW, 1f, 1.2f);
        OneFx.snd(pos, Sound.ITEM_FIRECHARGE_USE, 0.6f, 1.4f);
        double[] state = {0};
        Location cur = pos.clone();
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> cur, t -> {
            if (!c.isValid() || !cur.getWorld().equals(c.getWorld()) || !cur.isChunkLoaded()) return false;
            Location next;
            if (t < outTicks) {
                next = pos.clone().add(dir.clone().multiply(travel * (t + 1) / outTicks));
            } else if (t < outTicks + orbitTicks) {
                int k = t - outTicks;
                double ramp = Math.min(1, k / 6.0);
                double a = k * (Math.PI * 2 / 20);
                next = centre.clone().add(Math.cos(a) * orbitR * ramp, 0, Math.sin(a) * orbitR * ramp);
                OneFx.fx(next, Particle.FLAME, 3, 0.08, 0.01);
                if (k % 4 == 0) OneFx.ring(centre, orbitR, 16, Particle.SMALL_FLAME, null);
                if (k % 10 == 0) OneFx.snd(next, Sound.ENTITY_BLAZE_BURN, 0.6f, 1.5f);
            } else {
                Location home = hand(c);
                Vector to = home.toVector().subtract(cur.toVector());
                if (to.length() < 1.2 || state[0]++ > 60) {
                    OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.9f, 1.3f);
                    return false;
                }
                next = cur.clone().add(to.normalize().multiply(Math.min(1.5, to.length())));
            }
            cur.setX(next.getX()); cur.setY(next.getY()); cur.setZ(next.getZ());
            d.teleport(cur);
            spin(d, t);
            OneFx.fx(cur, Particle.FLAME, 1, 0.05, 0.01);
            long now = OneFx.now();
            for (LivingEntity e : OneFx.near(c, cur, 1.3)) {
                Long last = lastHit.get(e.getUniqueId());
                if (last != null && now - last < 10) continue;
                lastHit.put(e.getUniqueId(), now);
                Damage.deal(c, e, dmg);
                e.setFireTicks(Math.max(e.getFireTicks(), ignite));
                OneFx.fx(OneFx.center(e), Particle.LAVA, 3, 0.2, 0);
                OneFx.snd(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.4f);
            }
            return t < outTicks + orbitTicks + 80;
        }), () -> OneFx.kill(d));
        return true;
    }

    // ------------------------------------------------------------------ comet_arc

    private static boolean cometArc(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 30);
        int comets = (int) ctx.num("comets", 5);
        double spacing = ctx.num("spacing", 4);
        double dmg = ctx.num("damage", 8);
        double radius = ctx.num("radius", 2);
        Location start = hand(c);
        Location target = OneFx.ground(OneFx.aimPoint(c, ctx.target(), range), 16);
        double dist = start.distance(target);
        double height = Math.max(5, dist / 2.5);
        int flight = (int) Math.max(12, Math.min(26, dist / 1.2));
        int apex = flight / 2;
        ItemDisplay d = chakram(ctx, start, Material.NETHER_STAR);
        OneFx.snd(start, Sound.ITEM_TRIDENT_THROW, 1f, 0.8f);
        OneFx.snd(start, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 0.7f);
        Location cur = start.clone();
        boolean[] burst = {false};
        Location[] apexAt = {null};
        int[] back = {0};
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> cur, t -> {
            if (!c.isValid() || !cur.isChunkLoaded() || back[0] > 80) return false;
            if (!burst[0]) {
                double s = Math.min(1, (t + 1) / (double) flight);
                Vector lin = target.toVector().subtract(start.toVector()).multiply(s);
                Location next = start.clone().add(lin).add(0, height * 4 * s * (1 - s), 0);
                cur.setX(next.getX()); cur.setY(next.getY()); cur.setZ(next.getZ());
                OneFx.fx(cur, Particle.END_ROD, 2, 0.05, 0.01);
                OneFx.fx(cur, Particle.FIREWORK, 1, 0.05, 0.01);
                if (t + 1 >= apex) {
                    burst[0] = true;
                    apexAt[0] = cur.clone();
                    OneFx.fx(cur, Particle.FLASH, 1, 0, 0, Color.fromRGB(0xFFE9A8));
                    OneFx.fx(cur, Particle.FIREWORK, 40, 0.3, 0.25);
                    OneFx.snd(cur, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.5f, 0.9f);
                    launchComets(c, apexAt[0], target, comets, spacing, dmg, radius);
                }
            } else {
                Location home = hand(c);
                Vector to = home.toVector().subtract(cur.toVector());
                back[0]++;
                if (to.length() < 1.3) {
                    OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.9f, 1.2f);
                    return false;
                }
                cur.add(to.normalize().multiply(Math.min(1.8, to.length())));
                OneFx.fx(cur, Particle.END_ROD, 1, 0.05, 0.0);
            }
            d.teleport(cur);
            spin(d, t);
            return true;
        }), () -> OneFx.kill(d));
        return true;
    }

    private static void launchComets(LivingEntity c, Location from, Location target, int comets, double spacing, double dmg, double radius) {
        Vector[] offs = {new Vector(0, 0, 0), new Vector(spacing, 0, 0), new Vector(-spacing, 0, 0), new Vector(0, 0, spacing), new Vector(0, 0, -spacing)};
        for (int i = 0; i < Math.min(comets, 9); i++) {
            Vector off = i < offs.length ? offs[i] : new Vector(spacing, 0, spacing).rotateAroundY(Math.PI / 2 * i);
            Location land = OneFx.ground(target.clone().add(off).add(0, 4, 0), 12);
            int delay = i * 2;
            OneFx.later(delay + 1, () -> fallComet(c, from, land, dmg, radius));
            OneFx.dustRing(land.clone().add(0, 0.1, 0), radius, 16, Color.fromRGB(0xFFC64A), 1f);
        }
    }

    private static void fallComet(LivingEntity c, Location from, Location land, double dmg, double radius) {
        BlockDisplay rock = OneFx.block(from, Material.MAGMA_BLOCK, 0.55f);
        rock.setTeleportDuration(1);
        int ticks = 12;
        Location cur = from.clone();
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> cur, t -> {
            double s = Math.min(1, (t + 1) / (double) ticks);
            Location next = from.clone().add(land.toVector().subtract(from.toVector()).multiply(s));
            cur.setX(next.getX()); cur.setY(next.getY()); cur.setZ(next.getZ());
            rock.teleport(cur);
            OneFx.fx(cur, Particle.FLAME, 2, 0.1, 0.01);
            OneFx.fx(cur, Particle.END_ROD, 1, 0.05, 0.0);
            if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(cur, c.getUniqueId())) return true;
            if (t + 1 >= ticks) {
                OneFx.fx(land.clone().add(0, 0.3, 0), Particle.EXPLOSION, 1, 0, 0);
                OneFx.fx(land.clone().add(0, 0.3, 0), Particle.FIREWORK, 30, 0.3, 0.25);
                OneFx.fx(land.clone().add(0, 0.2, 0), Particle.LAVA, 6, 0.4, 0);
                OneFx.snd(land, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.3f, 0.8f);
                for (LivingEntity e : OneFx.near(c, land, radius + 0.5)) {
                    Damage.deal(c, e, dmg);
                    Damage.knock(e, land, 0.4, 0.3);
                }
                return false;
            }
            return true;
        }), () -> OneFx.kill(rock));
    }

    // ------------------------------------------------------------------ endglass_echo

    private static void watchThrow(AbilityContext ctx) {
        if (!(ctx.caster() instanceof Player p) || ctx.def() == null || !"throw_weapon".equals(ctx.ability().id)) return;
        if (!ctx.def().id.equals(OneFx.itemOf("endglass_echo"))) return;
        String id = ctx.def().id;
        OneFx.later(1, () -> {
            for (ItemDisplay d : p.getWorld().getNearbyEntitiesByType(ItemDisplay.class, p.getEyeLocation(), 3.5)) {
                if (id.equals(ItemModule.idOf(d.getItemStack())) && !OneFx.tracked(d)) {
                    ENDGLASS.put(p.getUniqueId(), d);
                    ENDGLASS_AT.put(p.getUniqueId(), OneFx.now());
                    return;
                }
            }
        });
    }

    private static boolean endglassEcho(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        ItemDisplay d = ENDGLASS.get(p.getUniqueId());
        Long at = ENDGLASS_AT.get(p.getUniqueId());
        long window = (long) Math.max(ctx.num("window", 40), 40);
        if (d == null || !d.isValid() || at == null || OneFx.now() - at > window + 80 || !d.getWorld().equals(p.getWorld())) {
            ENDGLASS.remove(p.getUniqueId());
            return false;
        }
        Location there = d.getLocation();
        Location spot = OneFx.safe(there);
        if (spot == null) spot = OneFx.safe(there.clone().add(0, -1, 0));
        if (spot == null) return false;
        spot.setYaw(p.getLocation().getYaw());
        spot.setPitch(p.getLocation().getPitch());
        Location from = p.getLocation();
        OneFx.fx(from.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 60, 0.3, 0.4);
        OneFx.fx(from.clone().add(0, 1, 0), Particle.DRAGON_BREATH, 20, 0.3, 0.02, 1f);
        OneFx.line(from.clone().add(0, 1, 0), spot.clone().add(0, 1, 0), 0.6, Particle.PORTAL, null);
        OneFx.snd(from, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.7f);
        p.teleport(spot);
        OneFx.stopFall(p);
        ENDGLASS.remove(p.getUniqueId());
        OneFx.fx(spot.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 60, 0.4, 0.5);
        OneFx.fx(spot.clone().add(0, 1, 0), Particle.END_ROD, 20, 0.4, 0.1);
        OneFx.snd(spot, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.2f, 1.4f);
        OneFx.snd(spot, Sound.ITEM_TRIDENT_RETURN, 1f, 1.2f);
        double dmg = ctx.def() == null ? 16 : ctx.def().stat("projectile_damage", 16);
        for (LivingEntity e : OneFx.near(p, spot, 2)) {
            Damage.deal(p, e, dmg);
            OneFx.fx(OneFx.center(e), Particle.SWEEP_ATTACK, 1, 0, 0);
        }
        return true;
    }

    // ------------------------------------------------------------------ lodestone_orbit

    private static boolean lodestoneOrbit(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double r = ctx.num("radius", 2.5);
        int duration = (int) ctx.num("duration", 100);
        double dmg = ctx.num("damage", 4);
        int interval = (int) ctx.num("hit_interval", 10);
        blockThrow(ctx, duration);
        ItemDisplay d = chakram(ctx, c.getLocation().add(r, 1.2, 0), Material.IRON_INGOT);
        Map<UUID, Long> lastHit = new HashMap<>();
        Color red = Color.fromRGB(0xD03030);
        Color blue = Color.fromRGB(0x3060D0);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.6f);
        OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 0.8f, 1.4f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> d.getLocation(), t -> {
            if (!c.isValid() || c.isDead() || t >= duration) return false;
            double a = t * (Math.PI * 2 / 20);
            Location centre = c.getLocation().add(0, 1.1, 0);
            Location at = centre.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
            d.teleport(at);
            spin(d, t);
            OneFx.dust(at, t % 2 == 0 ? red : blue, 0.9f, 1, 0.02);
            long now = OneFx.now();
            for (LivingEntity e : OneFx.near(c, at, 1.1)) {
                Long last = lastHit.get(e.getUniqueId());
                if (last != null && now - last < interval) continue;
                lastHit.put(e.getUniqueId(), now);
                Damage.deal(c, e, dmg);
                Damage.knock(e, centre, 0.5, 0.2);
                OneFx.fx(OneFx.center(e), Particle.ELECTRIC_SPARK, 10, 0.2, 0.1);
                OneFx.snd(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.6f);
            }
            for (Projectile pr : c.getWorld().getNearbyEntitiesByType(Projectile.class, centre, r + 1.5)) {
                double dd = pr.getLocation().distance(centre);
                if (dd < r - 1 || dd > r + 1 || !OneFx.hostileProjectile(c, pr)) continue;
                OneFx.fx(pr.getLocation(), Particle.ELECTRIC_SPARK, 12, 0.15, 0.2);
                OneFx.snd(pr.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.4f, 2f);
                pr.remove();
            }
            if (t % 20 == 0) OneFx.snd(centre, Sound.ENTITY_MINECART_INSIDE, 0.2f, 2f);
            return true;
        }), () -> {
            OneFx.kill(d);
            if (c.isValid()) OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.8f, 1.2f);
        });
        return true;
    }

    // ------------------------------------------------------------------ intercept_protocol

    private static boolean interceptProtocol(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int duration = (int) ctx.num("duration", 160);
        double ir = ctx.num("intercept_radius", 8);
        double ar = ctx.num("attack_radius", 10);
        double dmg = ctx.num("damage", 4);
        int interval = (int) Math.max(1, ctx.num("interval", 20));
        blockThrow(ctx, duration);
        ItemDisplay d = chakram(ctx, c.getLocation().add(0, 3, 0), Material.IRON_TRAPDOOR);
        Color laser = Color.fromRGB(0xFF3B3B);
        long[] lastIntercept = {0};
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.8f);
        OneFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || t >= duration) return false;
            Location at = c.getLocation().add(0, 3 + Math.sin(t * 0.15) * 0.15, 0);
            d.teleport(at);
            OneFx.animate(d, new Vector3f(), new Quaternionf().rotateX((float) Math.PI / 2).rotateZ(t * 0.35f), new Vector3f(1.1f), 1);
            if (t % 10 == 0) OneFx.ring(at.clone().add(0, -0.1, 0), 0.7, 10, Particle.ELECTRIC_SPARK, null);
            long now = OneFx.now();
            if (now - lastIntercept[0] >= 5) {
                Projectile best = null;
                double bd = Double.MAX_VALUE;
                for (Projectile pr : c.getWorld().getNearbyEntitiesByType(Projectile.class, at, ir)) {
                    if (!OneFx.hostileProjectile(c, pr) || pr.isOnGround()) continue;
                    double dd = pr.getLocation().distanceSquared(at);
                    if (dd < bd) { bd = dd; best = pr; }
                }
                if (best != null) {
                    lastIntercept[0] = now;
                    OneFx.line(at, best.getLocation(), 0.3, Particle.DUST, new Particle.DustOptions(laser, 0.7f));
                    OneFx.fx(best.getLocation(), Particle.ELECTRIC_SPARK, 15, 0.15, 0.25);
                    OneFx.fx(best.getLocation(), Particle.SMOKE, 4, 0.1, 0.02);
                    OneFx.snd(best.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.5f, 2f);
                    best.remove();
                }
            }
            if (t % interval == 0) {
                LivingEntity target = null;
                for (LivingEntity e : OneFx.near(c, c.getLocation(), ar)) {
                    if (c.hasLineOfSight(e)) { target = e; break; }
                }
                if (target != null) {
                    OneFx.line(at, OneFx.center(target), 0.25, Particle.DUST, new Particle.DustOptions(laser, 1f));
                    OneFx.fx(OneFx.center(target), Particle.ELECTRIC_SPARK, 8, 0.2, 0.1);
                    OneFx.snd(at, Sound.ENTITY_GUARDIAN_ATTACK, 0.5f, 2f);
                    Damage.deal(c, target, dmg);
                }
            }
            return true;
        }, () -> {
            OneFx.kill(d);
            if (c.isValid()) OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.8f, 1.6f);
        });
        return true;
    }

    // ------------------------------------------------------------------ fan_of_vipers

    private static boolean fanOfVipers(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int darts = (int) Math.max(1, ctx.num("darts", 3));
        double dmg = ctx.num("damage", 4);
        double spread = ctx.num("spread", 12);
        Location start = hand(c);
        Vector dir = c instanceof Player ? c.getEyeLocation().getDirection()
                : OneFx.aimPoint(c, ctx.target(), 24).toVector().subtract(start.toVector()).normalize();
        OneFx.snd(start, Sound.ENTITY_ARROW_SHOOT, 1f, 1.6f);
        OneFx.snd(start, Sound.ENTITY_SPIDER_AMBIENT, 0.5f, 1.8f);
        for (int i = 0; i < darts; i++) {
            double off = darts == 1 ? 0 : -spread / 2 + spread * i / (darts - 1);
            Vector d = dir.clone().rotateAroundY(Math.toRadians(off));
            ItemDisplay vis = OneFx.item(start, OneFx.shown(ctx.item(), Material.EMERALD), 0.45f);
            vis.setTeleportDuration(1);
            new OneMissile(c, start, d).speed(2.0).gravity(0.025).range(36).width(0.35).visual(vis)
                    .trail(l -> OneFx.dust(l, VENOM, 0.6f, 1, 0.02))
                    .impact((at, hit) -> {
                        if (hit == null) {
                            OneFx.fx(at, Particle.ITEM_SLIME, 4, 0.1, 0.05);
                            return;
                        }
                        Damage.deal(c, hit, dmg);
                        OneFx.snd(at, Sound.ENTITY_ARROW_HIT, 0.8f, 1.6f);
                        venom(c, hit);
                    }).launch();
        }
        return true;
    }

    private static void venom(LivingEntity c, LivingEntity t) {
        int max = (int) OneFx.param("fan_of_vipers", "max_stacks", 5);
        long life = (long) OneFx.param("fan_of_vipers", "stack_ticks", 160);
        long now = OneFx.now();
        Venom v = VENOM_STACKS.get(t.getUniqueId());
        int stacks = v == null || now > v.until() || !v.caster().equals(c.getUniqueId()) ? 1 : v.stacks() + 1;
        if (stacks >= max) {
            VENOM_STACKS.remove(t.getUniqueId());
            Damage.deal(c, t, OneFx.param("fan_of_vipers", "burst", 8));
            t.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 60, 1, false, true, true));
            Location at = OneFx.center(t);
            OneFx.dust(at, VENOM, 1.8f, 40, 0.5);
            OneFx.fx(at, Particle.ITEM_SLIME, 20, 0.4, 0.1);
            OneFx.snd(at, Sound.ENTITY_SPIDER_HURT, 1.2f, 0.7f);
            OneFx.snd(at, Sound.BLOCK_SLIME_BLOCK_BREAK, 1f, 0.6f);
            return;
        }
        boolean fresh = v == null || now > v.until();
        Venom nv = new Venom(c.getUniqueId(), stacks, now + life);
        VENOM_STACKS.put(t.getUniqueId(), nv);
        if (VENOM_STACKS.size() > 256) VENOM_STACKS.entrySet().removeIf(en -> en.getValue().until() < now);
        if (fresh) {
            OneFx.loop(0, 8, tk -> {
                Venom cur = VENOM_STACKS.get(t.getUniqueId());
                if (cur == null || !t.isValid() || t.isDead() || OneFx.now() > cur.until()) return false;
                for (int i = 0; i < cur.stacks(); i++) {
                    double a = tk * 0.3 + i * Math.PI * 2 / cur.stacks();
                    OneFx.dust(t.getLocation().add(Math.cos(a) * 0.5, t.getHeight() + 0.25, Math.sin(a) * 0.5), VENOM, 0.8f, 1, 0);
                }
                return true;
            }, null);
        }
    }

    // ------------------------------------------------------------------ frozen_mark

    private static boolean frozenMark(AbilityContext ctx) {
        if (!(ctx.projectile() instanceof AbstractArrow arrow)) return false;
        Player p = ctx.player();
        int charge = (int) ctx.num("charge_ticks", 40);
        boolean full = p != null && DRAWN.getOrDefault(p.getUniqueId(), 0) >= charge
                && (!(ctx.event() instanceof EntityShootBowEvent ev) || ev.getForce() >= 0.99f);
        arrow.getPersistentDataContainer().set(FROST_SHOT, PersistentDataType.BYTE, (byte) (full ? 2 : 1));
        if (p != null) DRAWN.remove(p.getUniqueId());
        if (!full) return true;
        double mult = ctx.num("damage_mult", 2.5);
        arrow.setPierceLevel((int) ctx.num("pierce", 4));
        arrow.setDamage(arrow.getDamage() * mult);
        Double pd = arrow.getPersistentDataContainer().get(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE);
        if (pd != null) arrow.getPersistentDataContainer().set(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE, pd * mult);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.CREATIVE_ONLY);
        Location at = arrow.getLocation();
        OneFx.snd(at, Sound.BLOCK_GLASS_BREAK, 0.8f, 1.6f);
        OneFx.snd(at, Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 0.6f);
        OneFx.fx(at, Particle.SNOWFLAKE, 20, 0.2, 0.08);
        OneFx.loop(1, 1, t -> {
            if (!arrow.isValid() || arrow.isInBlock() || t > 100) return false;
            OneFx.fx(arrow.getLocation(), Particle.SNOWFLAKE, 2, 0.03, 0.0);
            OneFx.dust(arrow.getLocation(), Color.WHITE, 1.1f, 1, 0.02);
            return true;
        }, null);
        int reload = (int) ctx.num("reload_ticks", 80);
        if (p != null) {
            RELOAD.put(p.getUniqueId(), OneFx.now() + reload);
            if (ctx.item() != null) p.setCooldown(ctx.item(), reload);
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDraw(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack item = e.getHand() == EquipmentSlot.OFF_HAND ? p.getInventory().getItemInOffHand() : p.getInventory().getItemInMainHand();
        String id = ItemModule.idOf(item);
        if (id == null || !id.equals(OneFx.itemOf("frozen_mark"))) return;
        Long reload = RELOAD.get(p.getUniqueId());
        if (reload != null && reload > OneFx.now()) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            ActionBar.message(p, Component.text(String.format(java.util.Locale.ROOT, "Reloading · %.1fs", (reload - OneFx.now()) / 20.0), NamedTextColor.AQUA), 20);
            return;
        }
        if (!DRAW_POLL.add(p.getUniqueId())) return;
        int charge = (int) OneFx.param("frozen_mark", "charge_ticks", 40);
        boolean[] dinged = {false};
        OneFx.loop(1, 1, t -> {
            boolean drawing = p.isOnline() && p.isHandRaised() && id.equals(ItemModule.idOf(p.getActiveItem()));
            if (!drawing) {
                DRAW_POLL.remove(p.getUniqueId());
                p.removePotionEffect(PotionEffectType.SLOWNESS);
                OneFx.later(2, () -> DRAWN.remove(p.getUniqueId()));
                return false;
            }
            int held = p.getHandRaisedTime();
            DRAWN.put(p.getUniqueId(), held);
            if (t % 10 == 0) p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 14, 3, false, false, false));
            boolean ready = held >= charge;
            if (ready && !dinged[0]) {
                dinged[0] = true;
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.8f);
                p.playSound(p.getLocation(), Sound.BLOCK_POWDER_SNOW_STEP, 1f, 0.6f);
            }
            // small action-bar meter only: no scope/title overlay on bows (it covered the screen)
            String bar = ready ? "❄ Charged" : "❄ " + (held * 100 / Math.max(1, charge)) + "%";
            ActionBar.message(p, Component.text(bar, ready ? NamedTextColor.AQUA : NamedTextColor.GRAY), 6);
            return true;
        }, null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArrowHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof AbstractArrow arrow) || !(e.getEntity() instanceof LivingEntity victim)) return;
        Byte shot = arrow.getPersistentDataContainer().get(FROST_SHOT, PersistentDataType.BYTE);
        if (shot == null || !(arrow.getShooter() instanceof LivingEntity shooter) || !OneFx.foe(shooter, victim)) return;
        double top = victim.getLocation().getY() + victim.getHeight();
        if (arrow.getLocation().getY() < top - 0.5) return;
        int ticks = (int) OneFx.param("frozen_mark", "freeze_ticks", 30);
        freeze(victim, ticks);
        if (shooter instanceof Player p) p.sendActionBar(Component.text("HEADSHOT · frozen", NamedTextColor.AQUA));
    }

    private static void freeze(LivingEntity v, int ticks) {
        OneFx.root(v, ticks);
        BlockDisplay ice = OneFx.block(v.getEyeLocation().subtract(0, 0.45, 0), Material.ICE, 0.85f);
        Location fixed = v.getLocation();
        OneFx.snd(fixed, Sound.BLOCK_GLASS_PLACE, 1.2f, 0.6f);
        OneFx.snd(fixed, Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 1f);
        OneFx.fx(v.getEyeLocation(), Particle.SNOWFLAKE, 25, 0.3, 0.05);
        OneFx.loop(0, 1, t -> {
            if (!v.isValid() || v.isDead() || t >= ticks) return false;
            v.setVelocity(new Vector());
            if (v instanceof Player) v.setFreezeTicks(Math.max(v.getFreezeTicks(), 160));
            else if (v.getLocation().distanceSquared(fixed) > 0.04) {
                Location l = fixed.clone();
                l.setYaw(v.getLocation().getYaw());
                l.setPitch(v.getLocation().getPitch());
                v.teleport(l);
            }
            ice.teleport(v.getEyeLocation().subtract(0, 0.45, 0));
            if (t % 6 == 0) OneFx.fx(v.getEyeLocation(), Particle.SNOWFLAKE, 2, 0.3, 0.0);
            return true;
        }, () -> {
            OneFx.kill(ice);
            if (v.isValid()) {
                OneFx.fx(v.getEyeLocation(), Particle.BLOCK, 20, 0.3, 0.1, Material.ICE.createBlockData());
                OneFx.snd(v.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 1.2f);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        ENDGLASS.remove(u);
        ENDGLASS_AT.remove(u);
        DRAWN.remove(u);
        RELOAD.remove(u);
        DRAW_POLL.remove(u);
    }
}
