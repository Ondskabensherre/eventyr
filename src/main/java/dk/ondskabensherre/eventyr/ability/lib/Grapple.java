package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * grapple and magnet_hook. A 3D hook (ItemDisplay {@code eventyr:grapple_hook}) flies along the aim; a rope of
 * ItemDisplays ({@code eventyr:rope_segment}, a thin cuboid along +Y) is re-laid every tick between the hand and
 * the hook, sagging when slack. On a block the grapple anchors and the player swings like a pendulum: the rope
 * removes outward velocity, movement keys add tangential momentum, sneak reels in, jump / using it again lets go
 * with momentum. On an entity (and always for magnet_hook and mobs) the victim is yanked to the caster.
 */
final class Grapple implements Listener {

    private static final int MAX_SEGMENTS = 24;
    private static final double SEGMENT = 1.5;
    private static final Map<UUID, Hook> ACTIVE = new HashMap<>();
    private static final Map<UUID, Long> RELEASED = new HashMap<>();

    static void register(AbilityModule m) {
        m.register("grapple", ctx -> fire(ctx, false));
        m.register("magnet_hook", ctx -> fire(ctx, true));
    }

    private static boolean fire(AbilityContext ctx, boolean yank) {
        LivingEntity c = ctx.caster();
        Hook cur = ACTIVE.get(c.getUniqueId());
        if (cur != null) {
            cur.release(true);
            return false;
        }
        Long rel = RELEASED.get(c.getUniqueId());
        if (rel != null && rel >= Bukkit.getCurrentTick() - 1) return false; // the click that released it
        double range = Math.max(24, ctx.num("range", yank ? 24 : 30));   // short ropes felt broken
        Hook h = new Hook(c, Fx.dir(ctx), range, ctx.num("damage", yank ? 4 : 0), yank);
        ACTIVE.put(c.getUniqueId(), h);
        h.start();
        return true;
    }

    static void shutdown() {
        for (Hook h : new ArrayList<>(ACTIVE.values())) h.release(false);
        ACTIVE.clear();
        RELEASED.clear();
    }

    private static void releaseOf(LivingEntity e, boolean momentum) {
        Hook h = ACTIVE.get(e.getUniqueId());
        if (h != null) h.release(momentum);
    }

    /** Where the rope leaves the caster: the right hand for players, the chest for mobs. */
    private static Location hand(LivingEntity e) {
        Location eye = e.getEyeLocation();
        if (!(e instanceof Player)) return eye.subtract(0, e.getEyeHeight() * 0.35, 0);
        double yaw = Math.toRadians(eye.getYaw());
        Vector fwd = eye.getDirection();
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        return eye.add(right.multiply(0.36)).add(fwd.multiply(0.35)).subtract(0, 0.5, 0);
    }

    private enum Phase { FLY, SWING, YANK, RETRACT }

    private static final class Hook {
        final LivingEntity owner;
        final World world;
        final double range, damage;
        final boolean yank;
        final Vector dir;
        final Location pos;
        final List<ItemDisplay> rope = new ArrayList<>();
        ItemDisplay hook;
        Phase phase = Phase.FLY;
        double travelled, length;
        Block anchorBlock;
        LivingEntity hooked;
        int phaseTicks;
        boolean done, jumpDown;

        Hook(LivingEntity owner, Vector dir, double range, double damage, boolean yank) {
            this.owner = owner;
            this.world = owner.getWorld();
            this.dir = dir.clone().normalize();
            this.range = range;
            this.damage = damage;
            this.yank = yank;
            this.pos = hand(owner);
        }

        void start() {
            hook = Fx.itemDisplay(pos, Fx.model(Material.TRIPWIRE_HOOK, "grapple_hook"), 0.9f);
            orient(dir);
            Fx.sound(pos, Sound.ITEM_CROSSBOW_SHOOT, 0.9f, 1.3f);
            Fx.sound(pos, Sound.ENTITY_FISHING_BOBBER_THROW, 0.8f, 0.7f);
            Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(owner.getUniqueId(), () -> pos, this::step), this::cleanup);
        }

        void release(boolean momentum) {
            if (done) return;
            done = true;
            ACTIVE.remove(owner.getUniqueId(), this);
            RELEASED.put(owner.getUniqueId(), (long) Bukkit.getCurrentTick());
            if (phase == Phase.SWING && owner.isValid()) {
                if (momentum) {
                    Vector v = owner.getVelocity();
                    owner.setVelocity(v.multiply(1.15).add(new Vector(0, 0.28, 0)));
                    Fx.sound(owner.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.7f, 1.5f);
                }
                Passives.safeFall(owner, 100);
            }
            if (hook != null && hook.isValid()) Fx.p(hook.getLocation(), Particle.CRIT, 6, 0.1, 0.1);
        }

        private void cleanup() {
            done = true;
            ACTIVE.remove(owner.getUniqueId(), this);
            Fx.kill(hook);
            for (ItemDisplay d : rope) Fx.kill(d);
            rope.clear();
        }

        private boolean step(int t) {
            if (done || !owner.isValid() || owner.isDead() || !owner.getWorld().equals(world) || !pos.isChunkLoaded()) return false;
            phaseTicks++;
            boolean go = switch (phase) {
                case FLY -> fly();
                case SWING -> swing();
                case YANK -> pull();
                case RETRACT -> retract();
            };
            if (!go) return false;
            if (hook != null && hook.isValid()) hook.teleport(flat(pos));
            drawRope();
            return t < 1200;
        }

        private boolean fly() {
            double speed = 2.0;
            RayTraceResult br = world.rayTraceBlocks(pos, dir, speed, FluidCollisionMode.NEVER, true);
            double len = br != null ? br.getHitPosition().distance(pos.toVector()) : speed;
            RayTraceResult er = len > 0.01 ? world.rayTraceEntities(pos, dir, len, 0.45,
                    e -> e instanceof LivingEntity && Fx.foe(owner, e)) : null;
            if (er != null && er.getHitEntity() instanceof LivingEntity victim) {
                hooked = victim;
                setPos(er.getHitPosition().toLocation(world));
                if (damage > 0) Damage.deal(owner, victim, damage);
                Fx.p(Fx.center(victim), Particle.CRIT, 10, 0.3, 0.2);
                Fx.sound(victim.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.6f);
                Fx.sound(victim.getLocation(), Sound.ITEM_TRIDENT_HIT, 0.8f, 1.2f);
                switchTo(Phase.YANK);
                return true;
            }
            setPos(pos.clone().add(dir.clone().multiply(len)));
            if (br != null) {
                if (yank || !(owner instanceof Player)) {
                    Fx.sound(pos, Sound.ITEM_TRIDENT_HIT_GROUND, 0.7f, 1.4f);
                    switchTo(Phase.RETRACT);
                    return true;
                }
                anchorBlock = br.getHitBlock();
                setPos(br.getHitPosition().toLocation(world).subtract(dir.clone().multiply(0.15)));
                length = Math.max(2, body().distance(pos));
                Fx.block(pos, anchorBlock != null && anchorBlock.getType().isSolid() ? anchorBlock.getBlockData()
                        : Material.STONE.createBlockData(), 10, 0.15);
                Fx.sound(pos, Sound.ITEM_TRIDENT_HIT_GROUND, 1f, 0.8f);
                Fx.sound(pos, Sound.ITEM_LEAD_TIED, 1f, 0.8f);
                jumpDown = owner instanceof Player p && p.getCurrentInput().isJump();
                if (owner instanceof Player p) {           // the hook bites: a strong first tug toward the anchor
                    Vector tug = pos.toVector().subtract(body().toVector());
                    if (tug.lengthSquared() > 1e-4) p.setVelocity(p.getVelocity().add(tug.normalize().multiply(1.1)).add(new Vector(0, 0.35, 0)));
                    Fx.sound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 1.4f);
                }
                switchTo(Phase.SWING);
                return true;
            }
            Fx.p(pos, Particle.CRIT, 1, 0.02, 0);
            travelled += len;
            if (travelled >= range) {
                Fx.sound(pos, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.7f, 1.2f);
                if (owner instanceof Player p) p.sendActionBar(net.kyori.adventure.text.Component.text(
                        "Out of reach (" + (int) range + " blocks)", net.kyori.adventure.text.format.NamedTextColor.GRAY));
                switchTo(Phase.RETRACT);
            }
            return true;
        }

        private boolean swing() {
            if (!(owner instanceof Player p)) return false;
            if (anchorBlock == null || anchorBlock.isPassable()) {
                release(true);
                return false;
            }
            Input in = p.getCurrentInput();
            if (in.isJump() && !jumpDown && phaseTicks > 4) {
                release(true);
                return false;
            }
            jumpDown = in.isJump();
            // hookshot (owner: the old pendulum barely moved you): zip toward the anchor, then hang just below it;
            // movement keys swing, jump lets go with your momentum
            Location b = body();
            Vector r = b.toVector().subtract(pos.toVector());
            double d = r.length();
            if (d > range * 1.6 || phaseTicks > 600) {
                release(false);
                return false;
            }
            Vector v = p.getVelocity();
            if (d > 2.6) {
                double speed = Math.min(in.isSneak() ? 1.0 : 1.5, 0.6 + phaseTicks * 0.09);
                Vector want = r.clone().multiply(-1 / d).multiply(speed);
                v = v.multiply(0.25).add(want.multiply(0.75));
                if (phaseTicks % 3 == 0) Fx.sound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_MIDDLE, 0.5f, 1.5f);
            } else if (d > 1e-3) {
                Vector ru = r.clone().multiply(1 / d);
                double vr = v.dot(ru);
                if (vr > 0) v.subtract(ru.clone().multiply(vr));
                v.setY(Math.max(v.getY(), 0.0) * 0.5 + 0.02);       // hang: cancel gravity
                Vector wish = wish(p, in);
                if (wish.lengthSquared() > 0) {
                    Vector tangent = wish.subtract(ru.clone().multiply(wish.dot(ru)));
                    if (tangent.lengthSquared() > 1e-4) v.add(tangent.normalize().multiply(0.08));
                }
            }
            if (v.length() > 2.2) v.normalize().multiply(2.2);
            p.setVelocity(v);
            p.setFallDistance(0);
            return true;
        }

        /** Horizontal direction the movement keys point to. */
        private Vector wish(Player p, Input in) {
            double yaw = Math.toRadians(p.getLocation().getYaw());
            Vector fwd = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
            Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
            Vector w = new Vector();
            if (in.isForward()) w.add(fwd);
            if (in.isBackward()) w.subtract(fwd);
            if (in.isRight()) w.add(right);
            if (in.isLeft()) w.subtract(right);
            return w;
        }

        private boolean pull() {
            if (hooked == null || !hooked.isValid() || hooked.isDead() || !hooked.getWorld().equals(world)) {
                switchTo(Phase.RETRACT);
                return true;
            }
            Location target = Fx.center(hooked);
            setPos(target);
            Vector to = body().toVector().subtract(hooked.getLocation().toVector());
            double dist = to.length();
            if (dist < 2.2 || phaseTicks > 24) {
                hooked.setVelocity(hooked.getVelocity().multiply(0.3));
                Fx.p(target, Particle.SWEEP_ATTACK, 1, 0, 0);
                Fx.sound(target, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.9f, 1.1f);
                return false;
            }
            hooked.setVelocity(to.normalize().multiply(Math.min(1.5, 0.45 + dist * 0.08)).add(new Vector(0, 0.12, 0)));
            if (phaseTicks % 2 == 0) Fx.p(target, Particle.CRIT, 2, 0.2, 0.05);
            return true;
        }

        private boolean retract() {
            Location h = hand(owner);
            Vector to = h.toVector().subtract(pos.toVector());
            double dist = to.length();
            if (dist < 1.2 || phaseTicks > 40) return false;
            setPos(pos.clone().add(to.multiply(Math.min(2.6, dist) / dist)));
            return true;
        }

        private void switchTo(Phase p) {
            phase = p;
            phaseTicks = 0;
        }

        private Location body() {
            return owner.getLocation().add(0, owner.getHeight() * 0.55, 0);
        }

        private void setPos(Location l) {
            pos.setX(l.getX());
            pos.setY(l.getY());
            pos.setZ(l.getZ());
        }

        private void orient(Vector d) {
            if (hook == null) return;
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), new Vector3f((float) d.getX(), (float) d.getY(), (float) d.getZ()));
            Fx.morph(hook, new Vector3f(), q, new Vector3f(0.9f), 1);
        }

        /** Lays the rope from the hand to the hook: ~1 segment per 1.5 blocks, sagging when slack. */
        private void drawRope() {
            Location a = hand(owner);
            Vector span = pos.toVector().subtract(a.toVector());
            double dist = span.length();
            if (dist < 0.05) return;
            if (phase == Phase.FLY || phase == Phase.RETRACT) orient(phase == Phase.FLY ? dir : span.clone().multiply(-1));
            int n = Math.max(1, Math.min(MAX_SEGMENTS, (int) Math.ceil(dist / SEGMENT)));
            while (rope.size() < n) rope.add(Fx.itemDisplay(a, Fx.model(Material.LEAD, "rope_segment"), 1f));
            while (rope.size() > n) Fx.kill(rope.remove(rope.size() - 1));
            double sag = phase == Phase.SWING ? Math.max(0, length - dist) * 0.5 : phase == Phase.FLY ? 0 : 0.15;
            Vector prev = a.toVector();
            for (int i = 0; i < n; i++) {
                double s = (i + 1) / (double) n;
                Vector next = a.toVector().add(span.clone().multiply(s)).subtract(new Vector(0, sag * 4 * s * (1 - s), 0));
                Vector seg = next.clone().subtract(prev);
                double segLen = seg.length();
                ItemDisplay d = rope.get(i);
                if (!d.isValid()) continue;
                Vector mid = prev.clone().add(next).multiply(0.5);
                d.teleport(flat(mid.toLocation(world)));
                Quaternionf q = segLen < 1e-4 ? new Quaternionf()
                        : new Quaternionf().rotationTo(new Vector3f(0, 1, 0), new Vector3f((float) (seg.getX() / segLen), (float) (seg.getY() / segLen), (float) (seg.getZ() / segLen)));
                Fx.morph(d, new Vector3f(), q, new Vector3f(1f, (float) segLen, 1f), 1);
                prev = next;
            }
        }

        private static Location flat(Location l) {
            Location c = l.clone();
            c.setYaw(0);
            c.setPitch(0);
            return c;
        }
    }

    // ------------------------------------------------------------------ release / cleanup

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Hook h = ACTIVE.get(e.getPlayer().getUniqueId());
        if (h != null && h.phase == Phase.SWING) {
            h.release(true);
            ItemStack hand = e.getPlayer().getInventory().getItemInMainHand();
            if (!hand.getType().isAir()) e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Hook h = ACTIVE.get(e.getPlayer().getUniqueId());
        if (h != null && h.phase == Phase.SWING) h.release(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        releaseOf(e.getPlayer(), false);
        RELEASED.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        releaseOf(e.getEntity(), false);
        RELEASED.remove(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        releaseOf(e.getPlayer(), false);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getFrom().getWorld() != e.getTo().getWorld() || e.getFrom().distanceSquared(e.getTo()) > 64) releaseOf(e.getPlayer(), false);
    }
}
