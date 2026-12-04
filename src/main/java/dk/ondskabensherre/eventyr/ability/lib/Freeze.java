package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Holds entities in place for a while (stun, timestop, burrow): mobs lose their AI (and optionally gravity),
 * players lose movement and jumping through transient attribute modifiers. Mobs carry a PDC marker with their
 * original state, so a mob saved while held (chunk unload, crash) is restored when it loads again.
 */
public final class Freeze implements Listener {

    private static final NamespacedKey MARK = Keys.key("lib_frozen");
    private static final NamespacedKey MOD = Keys.key("lib_hold");
    private static final int AI = 1, GRAVITY = 2;

    private static final Map<UUID, Long> UNTIL = new HashMap<>();
    private static final Map<UUID, LivingEntity> HELD = new HashMap<>();
    /** Held entities that also cannot act at all (timestop): no attacks, shots, item use or block changes. */
    private static final Set<UUID> LOCKED = new HashSet<>();
    private static final Map<UUID, Map<UUID, Long>> STOPS = new HashMap<>();
    private static final Map<UUID, Long> NORMAL = new HashMap<>();
    private static final Map<UUID, org.bukkit.Location> PINS = new HashMap<>();
    private static final Map<UUID, Boolean> GRAVITIES = new HashMap<>();
    private static final Map<UUID, org.bukkit.util.Vector> MOMENTUM = new HashMap<>();
    private static BukkitTask ticker;

    /** Holds {@code e} for {@code ticks} (extends an existing hold). {@code float_} also switches gravity off. */
    static void hold(LivingEntity e, int ticks, boolean float_) {
        if(dk.ondskabensherre.eventyr.mythic.WatcherModule.isProxy(e))return;
        NORMAL.merge(e.getUniqueId(), (long) Bukkit.getCurrentTick() + Math.max(1, ticks), Math::max);
        hold0(e, ticks, float_);
    }

    static void holdStop(LivingEntity e, UUID source, int ticks) {
        if(dk.ondskabensherre.eventyr.mythic.WatcherModule.isProxy(e))return;
        MOMENTUM.putIfAbsent(e.getUniqueId(), e.getVelocity());
        STOPS.computeIfAbsent(e.getUniqueId(), id -> new HashMap<>()).put(source, (long) Bukkit.getCurrentTick() + ticks);
        hold0(e, ticks, true);
        PINS.putIfAbsent(e.getUniqueId(), e.getLocation());
        LOCKED.add(e.getUniqueId());
    }

    static void releaseStop(LivingEntity e, UUID source) {
        UUID id = e.getUniqueId();
        Map<UUID, Long> stops = STOPS.get(id);
        if (stops == null) return;
        stops.remove(source);
        stops.values().removeIf(end -> end <= Bukkit.getCurrentTick());
        if (stops.isEmpty()) { STOPS.remove(id); LOCKED.remove(id); PINS.remove(id); }
        long end = NORMAL.getOrDefault(id, 0L);
        for (long until : stops.values()) end = Math.max(end, until);
        if (end <= Bukkit.getCurrentTick()) release(e);
        else UNTIL.put(id, end);
    }

    private static void hold0(LivingEntity e, int ticks, boolean float_) {
        long end = Bukkit.getCurrentTick() + Math.max(1, ticks);
        UUID id = e.getUniqueId();
        if (HELD.containsKey(id)) {
            UNTIL.merge(id, end, Math::max);
            if (float_) e.setGravity(false);
            return;
        }
        if (e instanceof Player p) {
            GRAVITIES.put(id, p.hasGravity());
            if (float_) p.setGravity(false);
            mod(p, Attribute.MOVEMENT_SPEED, true);
            mod(p, Attribute.JUMP_STRENGTH, true);
            if (p.isFlying()) p.setFlying(false);
        } else {
            int state = (e.hasAI() ? AI : 0) | (e.hasGravity() ? GRAVITY : 0);
            e.getPersistentDataContainer().set(MARK, PersistentDataType.INTEGER, state);
            e.setAI(false);
            if (float_) e.setGravity(false);
            if (e instanceof Mob m) m.setTarget(null);
        }
        e.setVelocity(new org.bukkit.util.Vector());
        HELD.put(id, e);
        UNTIL.put(id, end);
        if (ticker == null) ticker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.Freeze").runTaskTimer(Eventyr.get(), Freeze::tick, 1L, 1L);
    }

    static boolean held(Entity e) {
        return HELD.containsKey(e.getUniqueId());
    }

    /** Locks (or unlocks) a held entity out of every action; see {@link #LOCKED}. */
    static void lock(Entity e, boolean on) {
        if (on) LOCKED.add(e.getUniqueId());
        else LOCKED.remove(e.getUniqueId());
    }

    public static boolean locked(Entity e) {
        if (e == null || !LOCKED.contains(e.getUniqueId())) return false;
        Map<UUID, Long> stops = STOPS.get(e.getUniqueId());
        return stops != null && stops.values().stream().anyMatch(end -> end > Bukkit.getCurrentTick());
    }

    static void release(LivingEntity e) {
        HELD.remove(e.getUniqueId());
        UNTIL.remove(e.getUniqueId());
        NORMAL.remove(e.getUniqueId()); STOPS.remove(e.getUniqueId());
        LOCKED.remove(e.getUniqueId()); PINS.remove(e.getUniqueId());
        restore(e);
    }

    private static void restore(LivingEntity e) {
        org.bukkit.util.Vector velocity = MOMENTUM.remove(e.getUniqueId());
        if (velocity != null && e.isValid() && !e.isDead()) e.setVelocity(velocity);
        if (e instanceof Player p) {
            Boolean gravity = GRAVITIES.remove(p.getUniqueId());
            if (gravity != null) p.setGravity(gravity);
            mod(p, Attribute.MOVEMENT_SPEED, false);
            mod(p, Attribute.JUMP_STRENGTH, false);
            return;
        }
        Integer state = e.getPersistentDataContainer().get(MARK, PersistentDataType.INTEGER);
        if (state == null) return;
        e.getPersistentDataContainer().remove(MARK);
        e.setAI((state & AI) != 0);
        e.setGravity((state & GRAVITY) != 0);
    }

    private static void mod(Player p, Attribute a, boolean add) {
        AttributeInstance inst = p.getAttribute(a);
        if (inst == null) return;
        inst.removeModifier(MOD);
        if (add) inst.addTransientModifier(new AttributeModifier(MOD, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private static void tick() {
        long now = Bukkit.getCurrentTick();
        for (UUID id : new ArrayList<>(HELD.keySet())) {
            LivingEntity e = HELD.get(id);
            if (e != null && locked(e)) {
                e.setVelocity(new org.bukkit.util.Vector());
                org.bukkit.Location pin = PINS.get(id);
                if (pin != null && pin.getWorld().equals(e.getWorld()) && e.getLocation().distanceSquared(pin) > 0.0025) {
                    org.bukkit.Location to = pin.clone(); to.setYaw(e.getYaw()); to.setPitch(e.getPitch()); e.teleport(to);
                }
            }
            if (e == null || !e.isValid() || UNTIL.getOrDefault(id, 0L) <= now) {
                HELD.remove(id);
                UNTIL.remove(id);
                NORMAL.remove(id); STOPS.remove(id); LOCKED.remove(id); PINS.remove(id);
                // players always get their legs back, dead or not (a death while held left them stuck after respawn)
                if (e instanceof Player) { restore(e); LOCKED.remove(id); }
                else if (e != null && e.isValid()) restore(e); // unloaded mobs keep the marker and restore on load
                else MOMENTUM.remove(id);
            }
        }
        if (HELD.isEmpty() && ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    static void shutdown() {
        for (LivingEntity e : new ArrayList<>(HELD.values())) restore(e);
        HELD.clear();
        UNTIL.clear();
        LOCKED.clear();
        NORMAL.clear(); STOPS.clear(); PINS.clear(); GRAVITIES.clear();
        MOMENTUM.clear();
        if (ticker != null) ticker.cancel();
        ticker = null;
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof LivingEntity le && !HELD.containsKey(le.getUniqueId())
                    && le.getPersistentDataContainer().has(MARK, PersistentDataType.INTEGER)) restore(le);
        }
    }

    /** Death, respawn and join clear every Eventyr full stop on the player (any holder: freeze, timestop, roots). */
    @EventHandler
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        unstick(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        unstick(e.getPlayer());
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.Freeze").runTask(Eventyr.get(), () -> unstick(e.getPlayer()));
    }

    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        unstick(e.getPlayer());
    }

    static void unstick(Player p) {
        release(p);
        HELD.remove(p.getUniqueId());
        UNTIL.remove(p.getUniqueId());
        LOCKED.remove(p.getUniqueId());
        for (Attribute a : new Attribute[]{Attribute.MOVEMENT_SPEED, Attribute.JUMP_STRENGTH}) {
            AttributeInstance inst = p.getAttribute(a);
            if (inst == null) continue;
            for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
                if (m.getKey().getNamespace().equals("eventyr") && m.getAmount() <= -0.99) inst.removeModifier(m);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        LOCKED.remove(e.getPlayer().getUniqueId());
        if (HELD.containsKey(e.getPlayer().getUniqueId())) release(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
        org.bukkit.Location pin = PINS.get(e.getPlayer().getUniqueId());
        if (!locked(e.getPlayer()) || pin == null || e.getTo() == null || !pin.getWorld().equals(e.getTo().getWorld())) return;
        org.bukkit.Location to = pin.clone(); to.setYaw(e.getTo().getYaw()); to.setPitch(e.getTo().getPitch()); e.setTo(to);
    }

    // ------------------------------------------------------------------ locked: no actions at all

    private static void deny(Cancellable e, Player p) {
        e.setCancelled(true);
        dk.ondskabensherre.eventyr.util.Input.claim(p); // later handlers (abilities, mythic moves) see the click as used
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedHit(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (locked(d) || (d instanceof Projectile pr && pr.getShooter() instanceof Entity sh && locked(sh))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedUse(PlayerInteractEvent e) {
        if (!locked(e.getPlayer())) return;
        e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        deny(e, e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedEntityUse(PlayerInteractEntityEvent e) {
        if (locked(e.getPlayer())) deny(e, e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedSwing(PlayerAnimationEvent e) {
        if (locked(e.getPlayer())) deny(e, e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedSwap(PlayerSwapHandItemsEvent e) {
        if (locked(e.getPlayer())) deny(e, e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedSneak(PlayerToggleSneakEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedDrop(PlayerDropItemEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedConsume(PlayerItemConsumeEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedShoot(EntityShootBowEvent e) {
        if (locked(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Entity sh && locked(sh)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedBreak(BlockBreakEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedPlace(BlockPlaceEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }
}
