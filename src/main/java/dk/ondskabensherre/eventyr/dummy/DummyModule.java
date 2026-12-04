package dk.ondskabensherre.eventyr.dummy;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Training dummies (owner 2026-11-03: "a fake dummy, when it takes damage it shows how much it dealt", "perm dummy like
 * block person"): /dummy places a standing player-shaped mannequin where you look. It stays until removed; every hit pops a floating number and tells the attacker the hit and the damage of the last
 * 5 seconds. A dummy never dies, never moves and drops nothing. Sneak + right-click your own dummy, or /dummy remove,
 * to take it away. At most {@link #MAX_PER_PLAYER} per player.
 */
public final class DummyModule implements Module, Listener {

    private static final NamespacedKey DUMMY = Keys.key("training_dummy");
    private static final int MAX_PER_PLAYER = 2;
    private static final double HEALTH = 1024;
    private static final long WINDOW_MS = 5000;

    /** Recent hits per dummy: time (ms) and damage, for the 5-second total. */
    private final Map<UUID, Deque<double[]>> hits = new HashMap<>();
    private final java.util.Set<TextDisplay> numbers = new java.util.HashSet<>();
    private org.bukkit.scheduler.BukkitTask cleanup;
    /** Includes unloaded dummies: moving to another chunk must not bypass the per-player limit. */
    private final Map<UUID, List<UUID>> registry = new HashMap<>();

    private java.nio.file.Path registryFile() { return Eventyr.get().getDataPath().resolve("training-dummies.yml"); }

    private void saveRegistry() {
        var data = new org.bukkit.configuration.file.YamlConfiguration();
        registry.forEach((owner, ids) -> data.set(owner.toString(), ids.stream().map(UUID::toString).toList()));
        try {
            var file = registryFile(); java.nio.file.Files.createDirectories(file.getParent());
            var tmp = file.resolveSibling("training-dummies.yml.tmp");
            java.nio.file.Files.writeString(tmp, data.saveToString());
            java.nio.file.Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.io.IOException ex) { throw new IllegalStateException("Cannot save training dummy ownership", ex); }
    }

    private void accept(Mannequin dummy) {
        if (!isDummy(dummy)) return;
        UUID owner;
        try { owner = UUID.fromString(dummy.getPersistentDataContainer().get(DUMMY, PersistentDataType.STRING)); }
        catch (RuntimeException ex) { dummy.remove(); return; }
        List<UUID> ids = registry.get(owner);
        if (ids != null) { if (!ids.contains(dummy.getUniqueId())) dummy.remove(); return; }
        registry.put(owner, new ArrayList<>(List.of(dummy.getUniqueId()))); saveRegistry();
    }

    @Override
    public void enable() {
        if (java.nio.file.Files.exists(registryFile())) {
            var data = new org.bukkit.configuration.file.YamlConfiguration();
            try {
                data.load(registryFile().toFile());
                for (String key : data.getKeys(false)) registry.put(UUID.fromString(key),
                        new ArrayList<>(data.getStringList(key).stream().map(UUID::fromString).toList()));
            } catch (Exception ex) { throw new IllegalStateException("Cannot read training dummy ownership", ex); }
        } else {
            // First upgrade: keep both existing loaded dummies rather than treating the second as a retired ID.
            for (World world : Bukkit.getWorlds()) for (Mannequin dummy : world.getEntitiesByClass(Mannequin.class)) {
                if (!isDummy(dummy)) continue;
                try {
                    UUID owner = UUID.fromString(dummy.getPersistentDataContainer().get(DUMMY, PersistentDataType.STRING));
                    List<UUID> ids = registry.computeIfAbsent(owner, id -> new ArrayList<>());
                    if (ids.size() < MAX_PER_PLAYER) ids.add(dummy.getUniqueId());
                } catch (IllegalArgumentException ignored) { }
            }
            saveRegistry();
        }
        for (World world : Bukkit.getWorlds()) for (Mannequin dummy : world.getEntitiesByClass(Mannequin.class)) accept(dummy);
        cleanup = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.dummy.DummyModule").runTaskTimer(Eventyr.get(), () -> {
            long now = System.currentTimeMillis();
            hits.entrySet().removeIf(entry -> {
                Deque<double[]> q = entry.getValue();
                while (!q.isEmpty() && now - q.peekFirst()[0] > WINDOW_MS) q.removeFirst();
                if (!q.isEmpty()) return false;
                if (Bukkit.getEntity(entry.getKey()) instanceof Mannequin m) m.setDescription(Component.text("Hit me", NamedTextColor.GRAY));
                return true;
            });
            numbers.removeIf(d -> !d.isValid());
        }, 20, 20);
        CommandHub.register(Commands.literal("dummy")
                .executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) place(p);
                    return 1;
                })
                .then(Commands.literal("remove").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) {
                        int n = removeAll(p.getUniqueId());
                        p.sendMessage(Component.text(n == 0 ? "You have no training dummy." : "Removed " + n + " training dumm" + (n == 1 ? "y." : "ies."), NamedTextColor.GRAY));
                    }
                    return 1;
                })), "Place a training dummy that shows your damage");
    }

    @Override
    public void disable() {
        if (cleanup != null) cleanup.cancel();
        numbers.forEach(Entity::remove); numbers.clear();
        hits.clear();
    }

    // ------------------------------------------------------------------ placing

    private void place(Player p) {
        Block target = p.getTargetBlockExact(6);
        Location at = target != null ? target.getLocation().add(0.5, 1, 0.5) : p.getLocation();
        if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) {
            p.sendActionBar(Component.text("Needs two free blocks of space.", NamedTextColor.RED));
            return;
        }
        at.setYaw(p.getLocation().getYaw() + 180);
        at.setPitch(0);
        Mannequin placed = at.getWorld().spawn(at, Mannequin.class, m -> {
            if (Mannequin.validPoses().contains(Pose.STANDING)) m.setPose(Pose.STANDING, true);
            m.setRotation(at.getYaw(), 0);
            m.setImmovable(true);
            m.setSilent(true);
            m.setPersistent(true);
            m.setRemoveWhenFarAway(false);
            AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) hp.setBaseValue(HEALTH);
            m.setHealth(HEALTH);
            AttributeInstance kb = m.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kb != null) kb.setBaseValue(1);
            AttributeInstance armor = m.getAttribute(Attribute.ARMOR);
            if (armor != null) armor.setBaseValue(0);
            m.customName(Component.text("Training Dummy", TextColor.color(0xE8C547)));
            m.setCustomNameVisible(true);
            m.setDescription(Component.text("Hit me", NamedTextColor.GRAY));
            m.getPersistentDataContainer().set(DUMMY, PersistentDataType.STRING, p.getUniqueId().toString());
        });
        List<UUID> previous = new ArrayList<>(registry.getOrDefault(p.getUniqueId(), List.of()));
        List<UUID> next = new ArrayList<>(previous), retired = new ArrayList<>();
        next.add(placed.getUniqueId());
        while (next.size() > MAX_PER_PLAYER) retired.add(next.removeFirst());
        registry.put(p.getUniqueId(), next);
        try { saveRegistry(); }
        catch (RuntimeException ex) { registry.put(p.getUniqueId(), previous); placed.remove(); throw ex; }
        for (UUID id : retired) { hits.remove(id); Entity old = Bukkit.getEntity(id); if (old != null) old.remove(); }
        p.sendMessage(Component.text("Training dummy placed. Hit it to see your damage. Sneak + right-click it (or /dummy remove) to take it away.", NamedTextColor.GREEN));
    }

    /** True for a training dummy; {@code Targets.canHit} lets abilities hit these mannequins (other mannequins are skipped). */
    public static boolean isDummy(Entity e) {
        return e.getPersistentDataContainer().has(DUMMY);
    }

    private static List<Mannequin> owned(UUID owner) {
        List<Mannequin> out = new ArrayList<>();
        String id = owner.toString();
        for (World w : Bukkit.getWorlds()) {
            for (Mannequin z : w.getEntitiesByClass(Mannequin.class)) {
                if (id.equals(z.getPersistentDataContainer().get(DUMMY, PersistentDataType.STRING))) out.add(z);
            }
        }
        return out;
    }

    private int removeAll(UUID owner) {
        List<Mannequin> mine = owned(owner);
        int count = Math.max(mine.size(), registry.getOrDefault(owner, List.of()).size());
        registry.put(owner, new ArrayList<>()); saveRegistry();
        for (Mannequin z : mine) {
            hits.remove(z.getUniqueId());
            z.remove();
        }
        return count;
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        Entity d = e.getRightClicked();
        if (!isDummy(d)) return;
        e.setCancelled(true); // a dummy is never an equipment/storage interaction
        if (!e.getPlayer().isSneaking()) return;
        String owner = d.getPersistentDataContainer().get(DUMMY, PersistentDataType.STRING);
        Player p = e.getPlayer();
        if (!p.getUniqueId().toString().equals(owner) && !p.hasPermission("eventyr.admin")) return;
        e.setCancelled(true);
        try {
            UUID id = UUID.fromString(owner);
            List<UUID> ids = registry.get(id);
            if (ids != null) ids.remove(d.getUniqueId());
            saveRegistry();
        } catch (IllegalArgumentException ignored) { }
        hits.remove(d.getUniqueId());
        d.remove();
        p.sendActionBar(Component.text("Training dummy removed.", NamedTextColor.GRAY));
    }

    // ------------------------------------------------------------------ damage

    /** Keeps the dummy alive: health is topped up before the hit lands, and a hit that would still kill is cancelled. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamageGuard(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity le) || !isDummy(le)) return;
        le.setHealth(HEALTH);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (e.getFinalDamage() >= HEALTH - 1) {
            show(le, e.getFinalDamage(), attacker(e));
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity le) || !isDummy(le)) return;
        show(le, e.getFinalDamage(), attacker(e));
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.dummy.DummyModule").runTask(Eventyr.get(), () -> {
            if (le.isValid()) {
                le.setHealth(HEALTH);
                le.setFireTicks(0);
            }
        });
    }

    private static Player attacker(EntityDamageEvent e) {
        if (!(e instanceof EntityDamageByEntityEvent by)) return null;
        Entity d = by.getDamager();
        if (d instanceof Player p) return p;
        if (d instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    private void show(LivingEntity dummy, double dmg, Player attacker) {
        if (dmg <= 0) return;
        long now = System.currentTimeMillis();
        Deque<double[]> q = hits.computeIfAbsent(dummy.getUniqueId(), k -> new ArrayDeque<>());
        q.addLast(new double[]{now, dmg});
        while (!q.isEmpty() && now - q.peekFirst()[0] > WINDOW_MS) q.pollFirst();
        double total = 0;
        for (double[] h : q) total += h[1];

        if (dummy instanceof Mannequin m) {
            m.setDescription(Component.text("Last 5 s: " + fmt(total) + "  (" + fmt(total / 5.0) + "/s)", NamedTextColor.GRAY));
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location at = dummy.getLocation().add(r.nextDouble(-0.5, 0.5), 2.1 + r.nextDouble(0, 0.4), r.nextDouble(-0.5, 0.5));
        TextColor color = dmg >= 80 ? TextColor.color(0xFF4A3D) : dmg >= 30 ? TextColor.color(0xFF9A2E)
                : dmg >= 10 ? TextColor.color(0xFFE15A) : NamedTextColor.WHITE;
        TextDisplay t = at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.text(Component.text(fmt(dmg), color));
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setPersistent(false);
            d.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
            d.setTeleportDuration(20);
        });
        numbers.add(t);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.dummy.DummyModule").runTaskLater(Eventyr.get(), () -> {
            if (t.isValid()) t.teleport(t.getLocation().add(0, 0.9, 0));
        }, 2L);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.dummy.DummyModule").runTaskLater(Eventyr.get(), t::remove, 26L);

        if (attacker != null) {
            attacker.sendActionBar(Component.text("Hit " + fmt(dmg), color)
                    .append(Component.text("   ·   last 5 s: " + fmt(total) + " (" + fmt(total / 5.0) + "/s)", NamedTextColor.GRAY)));
        }
    }

    private static String fmt(double d) {
        return d >= 100 ? String.valueOf(Math.round(d)) : String.format(Locale.ROOT, "%.1f", d);
    }

    // ------------------------------------------------------------------ keep it a dummy

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        if (isDummy(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler public void onLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (Entity entity : e.getEntities()) if (entity instanceof Mannequin dummy) accept(dummy);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (isDummy(e.getEntity())) e.setCancelled(true);
    }
}
