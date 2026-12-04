package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Things a gadget puts down in the world: the Clockwork Sentry (a turret that shoots the nearest enemy it can see)
 * and Snapjaw traps (thrown spring traps that bite and hold the first enemy to step on them). Each lives on its own
 * timer, belongs to one player and is removed when that player leaves, its chunk unloads or the plugin disables.
 */
final class Deployables {
    private Deployables() {}

    // ------------------------------------------------------------------ clockwork sentry

    private static final class Sentry {
        BlockDisplay foot;
        ItemDisplay head;
        boolean done;
    }

    private static final Map<UUID, Sentry> SENTRIES = new HashMap<>();

    static boolean sentry(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        Location spot = groundSpot(p, 6);
        if (spot == null) {
            GFx.bar(p, "The sentry needs solid ground within 6 blocks", 0xFF8A5A);
            return false;
        }
        Sentry old = SENTRIES.remove(p.getUniqueId());
        if (old != null) old.done = true;
        int duration = (int) Math.max(60, Math.min(1200, ctx.num("duration", 400)));
        double range = Math.max(4, Math.min(24, ctx.num("range", 14)));
        double damage = ctx.num("damage", 5);
        int interval = (int) Math.max(4, ctx.num("interval", 10));
        Sentry s = new Sentry();
        SENTRIES.put(p.getUniqueId(), s);
        World w = spot.getWorld();
        s.foot = GFx.temp(w.spawn(spot.clone(), BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(Material.POLISHED_DEEPSLATE_SLAB.createBlockData());
            d.setBrightness(new org.bukkit.entity.Display.Brightness(13, 13));
            d.setTransformation(new Transformation(new Vector3f(-0.35f, 0, -0.35f), new Quaternionf(), new Vector3f(0.7f, 0.01f, 0.7f), new Quaternionf()));
        }));
        GFx.later(2, () -> GFx.morph(s.foot, new Vector3f(-0.35f, 0, -0.35f), new Quaternionf(), new Vector3f(0.7f, 0.7f, 0.7f), 6));
        Location headAt = spot.clone().add(0, 0.62, 0);
        headAt.setYaw(p.getLocation().getYaw());
        s.head = GFx.itemDisplay(headAt, GFx.model("rig_sentry_head"), 0.01f);
        s.head.setTeleportDuration(3);
        GFx.later(4, () -> GFx.morph(s.head, new Vector3f(), new Quaternionf(), new Vector3f(0.95f), 8));
        GFx.sound(spot, Sound.BLOCK_PISTON_EXTEND, 0.9f, 1.2f);
        GFx.sound(spot, Sound.ITEM_ARMOR_EQUIP_CHAIN, 1f, 0.8f);
        GFx.sound(spot, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.8f, 0.7f);
        w.spawnParticle(Particle.SMOKE, spot.clone().add(0, 0.3, 0), 10, 0.3, 0.1, 0.3, 0.02);
        UUID id = p.getUniqueId();
        int[] cool = {14};
        LivingEntity[] aim = {null};
        int[] glint = {-1};
        float[] sweep = {headAt.getYaw()};
        GFx.loop(1, 1, t -> {
            Player o = Bukkit.getPlayer(id);
            if (s.done || o == null || !s.head.isValid() || t > duration
                    || !w.isChunkLoaded(spot.getBlockX() >> 4, spot.getBlockZ() >> 4)) return false;
            Location h = s.head.getLocation();
            Location muzzle = h.clone().add(h.getDirection().multiply(0.5));
            if (glint[0] >= 0) {                                 // telegraph: a 3-tick glint, then the shot
                if (aim[0] == null || !aim[0].isValid() || aim[0].isDead()) { glint[0] = -1; return true; }
                face(s.head, h, aim[0]);
                GFx.dust(muzzle, Color.fromRGB(0xFFE27A), 0.9f, 1, 0.02);
                if (glint[0]++ < 3) return true;
                glint[0] = -1;
                shoot(o, s, muzzle, aim[0], damage);
                return true;
            }
            if (--cool[0] > 0) {
                if (aim[0] == null) {
                    sweep[0] += 3f;
                    Location l = h.clone();
                    l.setYaw(sweep[0]);
                    l.setPitch(5);
                    s.head.teleport(l);
                }
                return true;
            }
            cool[0] = interval;
            aim[0] = acquire(o, h, range);
            if (aim[0] != null) {
                glint[0] = 0;
                GFx.sound(h, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.8f);
            }
            if (t % 40 == 0) GFx.sound(h, Sound.BLOCK_COPPER_BULB_TURN_ON, 0.25f, 0.6f);
            return true;
        }, () -> {
            SENTRIES.remove(id, s);
            fold(s);
        });
        return true;
    }

    /** The air block on top of solid ground the player looks at within {@code range}, as a block-centre location. */
    private static Location groundSpot(Player p, double range) {
        RayTraceResult r = p.rayTraceBlocks(range, FluidCollisionMode.NEVER);
        if (r == null || r.getHitBlock() == null || r.getHitBlockFace() == null) return null;
        Block b = r.getHitBlock().getRelative(r.getHitBlockFace() == BlockFace.DOWN ? BlockFace.DOWN : r.getHitBlockFace());
        for (int i = 0; i < 4 && b.getRelative(BlockFace.DOWN).isPassable(); i++) b = b.getRelative(BlockFace.DOWN);
        if (!b.isPassable() || b.isLiquid() || b.getRelative(BlockFace.DOWN).isPassable()) return null;
        return b.getLocation().add(0.5, 0, 0.5);
    }

    private static LivingEntity acquire(Player owner, Location from, double range) {
        LivingEntity best = null;
        double bd = Double.MAX_VALUE;
        for (LivingEntity e : GFx.foes(owner, from, range)) {
            if (!GFx.hostile(owner, e)) continue;
            Location c = e.getLocation().add(0, e.getHeight() * 0.6, 0);
            Vector d = c.toVector().subtract(from.toVector());
            double len = d.length();
            if (len < 1e-3 || len >= bd) continue;
            if (from.getWorld().rayTraceBlocks(from, d.normalize(), len, FluidCollisionMode.NEVER, true) != null) continue;
            best = e;
            bd = len;
        }
        return best;
    }

    private static void face(ItemDisplay head, Location h, LivingEntity target) {
        Vector d = target.getLocation().add(0, target.getHeight() * 0.6, 0).toVector().subtract(h.toVector());
        if (d.lengthSquared() < 1e-4) return;
        Location l = h.clone();
        l.setDirection(d);
        head.teleport(l);
    }

    private static void shoot(Player owner, Sentry s, Location muzzle, LivingEntity target, double damage) {
        if (!target.isValid() || !GFx.foe(owner, target)) return;   // re-check: the lock-on was a few ticks ago
        Location c = target.getLocation().add(0, target.getHeight() * 0.6, 0);
        GFx.sound(muzzle, Sound.BLOCK_DISPENSER_LAUNCH, 0.8f, 1.7f);
        GFx.sound(muzzle, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 2f);
        muzzle.getWorld().spawnParticle(Particle.SMOKE, muzzle, 3, 0.05, 0.05, 0.05, 0.02);
        Vector d = c.toVector().subtract(muzzle.toVector());
        double len = d.length();
        d.normalize();
        int n = Math.min(26, (int) (len / 0.6));
        for (int i = 1; i <= n; i++) {
            Location at = muzzle.clone().add(d.clone().multiply(i * 0.6));
            at.getWorld().spawnParticle(i % 3 == 0 ? Particle.ELECTRIC_SPARK : Particle.CRIT, at, 1, 0, 0, 0, 0);
        }
        Damage.deal(owner, target, damage);
        c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, 8, 0.2, 0.2, 0.2, 0.2);
        GFx.sound(c, Sound.ENTITY_ARROW_HIT, 0.8f, 1.4f);
        // recoil: the barrel kicks back and settles
        GFx.morph(s.head, new Vector3f(0, 0, -0.09f), new Quaternionf(), new Vector3f(0.95f), 1);
        GFx.later(2, () -> GFx.morph(s.head, new Vector3f(), new Quaternionf(), new Vector3f(0.95f), 3));
    }

    private static void fold(Sentry s) {
        s.done = true;
        if (s.head == null || !s.head.isValid()) {
            GFx.kill(s.head);
            GFx.kill(s.foot);
            return;
        }
        Location h = s.head.getLocation();
        GFx.sound(h, Sound.BLOCK_PISTON_CONTRACT, 0.8f, 0.9f);
        GFx.sound(h, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.7f, 0.7f);
        GFx.morph(s.head, new Vector3f(0, -0.3f, 0), new Quaternionf(), new Vector3f(0.01f), 8);
        GFx.morph(s.foot, new Vector3f(-0.35f, 0, -0.35f), new Quaternionf(), new Vector3f(0.7f, 0.01f, 0.7f), 8);
        GFx.later(9, () -> {
            if (s.head.isValid()) s.head.getWorld().spawnParticle(Particle.SMOKE, s.head.getLocation(), 8, 0.2, 0.1, 0.2, 0.02);
            GFx.kill(s.head);
            GFx.kill(s.foot);
        });
    }

    // ------------------------------------------------------------------ snapjaw traps

    private static final class Trap {
        ItemDisplay d;
        boolean done;
    }

    private static final Map<UUID, Deque<Trap>> TRAPS = new HashMap<>();

    static boolean snapjaw(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        int max = (int) Math.max(1, Math.min(5, ctx.num("max_traps", 3)));
        double damage = ctx.num("damage", 9);
        int root = (int) Math.max(10, ctx.num("root", 50));
        double radius = Math.max(0.8, Math.min(3, ctx.num("radius", 1.6)));
        int life = (int) Math.max(200, ctx.num("life", 1200));
        Deque<Trap> mine = TRAPS.computeIfAbsent(p.getUniqueId(), u -> new ArrayDeque<>());
        mine.removeIf(t -> t.done);
        while (mine.size() >= max) mine.pollFirst().done = true;
        Trap trap = new Trap();
        mine.addLast(trap);
        Location pos = GFx.hand(p, 0.6);
        Vector vel = p.getEyeLocation().getDirection().multiply(0.75).add(new Vector(0, 0.25, 0));
        Location look = pos.clone();
        look.setYaw(p.getLocation().getYaw());
        look.setPitch(0);
        trap.d = GFx.itemDisplay(look, GFx.model("rig_snapjaw_open"), 0.7f);
        trap.d.setTeleportDuration(2);
        GFx.sound(pos, Sound.ENTITY_SNOWBALL_THROW, 0.9f, 0.6f);
        GFx.sound(pos, Sound.BLOCK_CHAIN_PLACE, 0.6f, 1.6f);
        UUID id = p.getUniqueId();
        int[] state = {0};       // 0 flying, 1 landed (arming), 2 armed
        long[] landed = {0};
        GFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(id, () -> state[0] == 0 ? pos : null, t -> {
            Player o = Bukkit.getPlayer(id);
            if (trap.done || o == null || !trap.d.isValid() || t > life) return false;
            World w = pos.getWorld();
            if (!w.isChunkLoaded(pos.getBlockX() >> 4, pos.getBlockZ() >> 4)) return false;
            if (state[0] == 0) {
                RayTraceResult r = w.rayTraceBlocks(pos, vel, Math.max(0.05, vel.length()), FluidCollisionMode.NEVER, true);
                if (r != null) {
                    Location hit = r.getHitPosition().toLocation(w);
                    Block below = hit.clone().add(0, -0.05, 0).getBlock();
                    if (r.getHitBlockFace() != BlockFace.UP) {
                        Block b = hit.clone().add(r.getHitBlockFace().getDirection().multiply(0.3)).getBlock();
                        for (int i = 0; i < 6 && b.getRelative(BlockFace.DOWN).isPassable(); i++) b = b.getRelative(BlockFace.DOWN);
                        hit = b.getLocation().add(0.5, 0, 0.5);
                        below = b.getRelative(BlockFace.DOWN);
                    }
                    if (below.isPassable()) return false;
                    pos.set(hit.getX(), hit.getY() + 0.02, hit.getZ());
                    look.set(pos.getX(), pos.getY(), pos.getZ());
                    trap.d.teleport(look);
                    state[0] = 1;
                    landed[0] = GFx.now();
                    GFx.sound(pos, Sound.BLOCK_CHAIN_FALL, 0.9f, 0.9f);
                    w.spawnParticle(Particle.BLOCK, pos, 8, 0.2, 0.05, 0.2, 0, below.getBlockData());
                    return true;
                }
                pos.add(vel);
                vel.setY(vel.getY() - 0.06);
                look.set(pos.getX(), pos.getY(), pos.getZ());
                trap.d.teleport(look);
                return t < 60;
            }
            long age = GFx.now() - landed[0];
            if (state[0] == 1) {
                if (age % 4 == 0) GFx.dust(pos.clone().add(0, 0.2, 0), Color.fromRGB(0xFF3030), 0.7f, 1, 0);
                if (age >= 20) {
                    state[0] = 2;
                    GFx.sound(pos, Sound.BLOCK_TRIPWIRE_CLICK_ON, 1f, 1.2f);
                    GFx.sound(pos, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.5f, 1.6f);
                }
                return true;
            }
            if (age % 30 == 0) GFx.dust(pos.clone().add(0, 0.15, 0), Color.fromRGB(0xB02020), 0.6f, 1, 0);
            if (t % 2 != 0) return true;
            for (LivingEntity e : GFx.foes(o, pos.clone().add(0, 0.5, 0), radius)) {
                if (Math.abs(e.getLocation().getY() - pos.getY()) > 1.2) continue;
                spring(o, trap, e, damage, root);
                return false;
            }
            return true;
        }), () -> {
            trap.done = true;
            if (trap.d != null && !trap.d.getPersistentDataContainer().has(SPRUNG)) poof(trap.d);   // a sprung trap cleans up itself
            Deque<Trap> q = TRAPS.get(id);
            if (q != null) {
                q.remove(trap);
                if (q.isEmpty()) TRAPS.remove(id);
            }
        });
        return true;
    }

    /** Marks a trap display whose jaws have closed on someone (its hold loop removes it). */
    private static final org.bukkit.NamespacedKey SPRUNG = dk.ondskabensherre.eventyr.Keys.key("gadget_trap_sprung");

    private static void poof(ItemDisplay d) {
        if (d.isValid()) {
            d.getWorld().spawnParticle(Particle.SMOKE, d.getLocation(), 5, 0.15, 0.05, 0.15, 0.01);
            GFx.sound(d.getLocation(), Sound.BLOCK_TRIPWIRE_CLICK_OFF, 0.6f, 0.8f);
        }
        GFx.kill(d);
    }

    /** The jaws close on {@code e}: damage, then the trap rides its feet and holds it in place for {@code root} ticks. */
    private static void spring(Player owner, Trap trap, LivingEntity e, double damage, int root) {
        trap.done = true;
        ItemDisplay d = trap.d;
        d.getPersistentDataContainer().set(SPRUNG, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        d.setItemStack(GFx.model("rig_snapjaw_shut"));
        Location at = e.getLocation();
        GFx.sound(at, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1f, 0.8f);
        GFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.5f, 1.7f);
        GFx.sound(at, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 1f, 1.4f);
        at.getWorld().spawnParticle(Particle.CRIT, at.clone().add(0, 0.4, 0), 14, 0.3, 0.2, 0.3, 0.3);
        at.getWorld().spawnParticle(Particle.BLOCK, at.clone().add(0, 0.2, 0), 10, 0.2, 0.1, 0.2, 0, Material.IRON_BLOCK.createBlockData());
        Damage.deal(owner, e, damage);
        GFx.effect(e, PotionEffectType.SLOWNESS, root, 6);
        GFx.loop(1, 1, t -> {
            if (!e.isValid() || e.isDead() || t >= root || !d.isValid()) return false;
            Vector v = e.getVelocity();
            e.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
            Location l = e.getLocation();
            l.setPitch(0);
            l.setYaw(d.getLocation().getYaw());
            d.teleport(l.add(0, 0.02, 0));
            if (t % 10 == 0) GFx.dust(l.clone().add(0, 0.3, 0), Color.fromRGB(0x8A0F14), 0.8f, 2, 0.2);
            return true;
        }, () -> {
            if (d.isValid()) {
                d.setItemStack(GFx.model("rig_snapjaw_open"));
                GFx.sound(d.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.6f, 1.5f);
            }
            GFx.later(6, () -> poof(d));
        });
    }

    // ------------------------------------------------------------------ lifecycle

    static void forget(UUID id) {
        Sentry s = SENTRIES.remove(id);
        if (s != null) s.done = true;
        Deque<Trap> q = TRAPS.remove(id);
        if (q != null) for (Trap t : q) t.done = true;
    }

    static void shutdown() {
        SENTRIES.clear();
        TRAPS.clear();
    }
}
