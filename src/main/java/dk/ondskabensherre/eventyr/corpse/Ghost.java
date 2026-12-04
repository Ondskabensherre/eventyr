package dk.ondskabensherre.eventyr.corpse;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * The echo of a corpse's owner: a glowing standing mannequin with their skin that wanders around the body and
 * attacks any player within 6 blocks of it who is not the owner or a teammate. Moved by short teleports (no AI),
 * snapped to the ground. It is not saved with the chunk; the corpse module grows it again when the chunk loads.
 */
final class Ghost {

    private static final TextColor ECHO = TextColor.color(0x9FE8E0);
    private static final double GUARD_RADIUS = 6;
    private static final double LEASH = 10;
    private static final double DAMAGE = 6;

    private final CorpseModule module;
    private final java.util.UUID corpseId;
    private final Location home;
    private final Mannequin entity;
    private final BukkitTask task;
    private Location waypoint;
    private int attackCooldown;
    private int idle;
    private int age;

    Ghost(CorpseModule module, Corpse c, Location home, ResolvableProfile profile) {
        this.module = module;
        this.corpseId = c.id;
        this.home = home.clone();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location start = ground(home.clone().add(r.nextDouble(-1.5, 1.5), 0, r.nextDouble(-1.5, 1.5)));
        if (start == null) start = home.clone();
        ItemStack held = null;
        for (ItemStack s : c.items.values()) {
            ItemDef d = ItemModule.defOf(s);
            if (d != null && d.isMelee()) { held = lookalike(s); break; }
        }
        ItemStack weapon = held;
        this.entity = start.getWorld().spawn(start, Mannequin.class, m -> {
            m.setProfile(profile);
            m.setImmovable(true);
            m.setGravity(false);
            m.setPersistent(false);
            m.setGlowing(true);
            m.customName(Component.text("Echo of " + c.ownerName, ECHO));
            m.setCustomNameVisible(true);
            m.setDescription(Component.text("guards the corpse", TextColor.color(0x5E8C88)));
            AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) hp.setBaseValue(40);
            m.setHealth(40);
            if (weapon != null) m.getEquipment().setItemInMainHand(weapon);
            m.getPersistentDataContainer().set(CorpseModule.GHOST, PersistentDataType.STRING, c.id.toString());
        });
        World w = start.getWorld();
        w.spawnParticle(Particle.SOUL, start.clone().add(0, 1, 0), 25, 0.3, 0.8, 0.3, 0.03);
        w.playSound(start, Sound.PARTICLE_SOUL_ESCAPE, 1.2f, 0.6f);
        this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.Ghost").runTaskTimer(Eventyr.get(), this::tick, 2L, 2L);
    }

    /** A plain item that only looks like {@code s}: the echo never carries a real copy of a corpse item. */
    private static ItemStack lookalike(ItemStack s) {
        ItemStack show = new ItemStack(s.getType());
        Key model = s.getData(DataComponentTypes.ITEM_MODEL);
        if (model != null) show.setData(DataComponentTypes.ITEM_MODEL, model);
        return show;
    }

    boolean alive() {
        return entity.isValid() && !entity.isDead();
    }

    void stop() {
        task.cancel();
    }

    void remove() {
        stop();
        if (entity.isValid()) entity.remove();
    }

    private void tick() {
        if (!entity.isValid() || entity.isDead()) {
            stop();
            return;
        }
        Corpse c = module.corpse(corpseId);
        if (c == null) {
            remove();
            return;
        }
        age += 2;
        if (attackCooldown > 0) attackCooldown -= 2;
        Location at = entity.getLocation();
        if (age % 10 == 0) at.getWorld().spawnParticle(Particle.SOUL, at.clone().add(0, 0.9, 0), 1, 0.25, 0.5, 0.25, 0.01);

        Player target = target(c, at);
        if (target != null) {
            double dist = at.distance(target.getLocation());
            if (dist < 2.2) {
                face(target.getLocation());
                if (attackCooldown <= 0) attack(c, target);
            } else {
                step(target.getLocation(), 0.5);
            }
            return;
        }
        if (at.distanceSquared(home) > LEASH * LEASH) {
            step(home, 0.4);
            return;
        }
        if (waypoint == null || idle > 0) {
            if (idle > 0) idle -= 2;
            else waypoint = home.clone().add(ThreadLocalRandom.current().nextDouble(-4, 4), 0, ThreadLocalRandom.current().nextDouble(-4, 4));
            return;
        }
        if (at.distanceSquared(waypoint) < 0.3 || !step(waypoint, 0.18)) {
            waypoint = null;
            idle = 20 + ThreadLocalRandom.current().nextInt(40);
        }
    }

    private Player target(Corpse c, Location at) {
        Player best = null;
        double bestD = Double.MAX_VALUE;
        for (Player p : home.getWorld().getNearbyPlayers(home, GUARD_RADIUS + 2)) {
            if (p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.getLocation().distanceSquared(home) > GUARD_RADIUS * GUARD_RADIUS || module.friendly(p, c)) continue;
            double d = p.getLocation().distanceSquared(at);
            if (d < bestD) { bestD = d; best = p; }
        }
        return best;
    }

    private void attack(Corpse c, Player target) {
        attackCooldown = 16;
        entity.swingMainHand();
        Damage.deal(entity, target, DAMAGE);
        Damage.knock(target, entity.getLocation(), 0.5, 0.25);
        World w = target.getWorld();
        w.playSound(target.getLocation(), Sound.ENTITY_VEX_CHARGE, 1f, 0.7f);
        w.spawnParticle(Particle.SCULK_SOUL, target.getLocation().add(0, 1, 0), 6, 0.3, 0.4, 0.3, 0.02);
        if (c.ghostState == 0) module.ghostDefended(c);
    }

    /** Moves up to {@code speed} blocks toward {@code to}; false if the way is blocked. */
    private boolean step(Location to, double speed) {
        Location at = entity.getLocation();
        Vector dir = to.toVector().subtract(at.toVector()).setY(0);
        if (dir.lengthSquared() < 1e-4) return true;
        double len = Math.min(speed, dir.length());
        Location next = at.clone().add(dir.normalize().multiply(len));
        Location g = ground(next);
        if (g == null || Math.abs(g.getY() - at.getY()) > 1.1) return false;
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        g.setYaw(yaw);
        g.setPitch(0);
        entity.teleport(g);
        entity.setBodyYaw(yaw);
        return true;
    }

    private void face(Location target) {
        Location at = entity.getLocation();
        Vector dir = target.toVector().subtract(at.toVector());
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        entity.setRotation(yaw, 0);
        entity.setBodyYaw(yaw);
    }

    /** Standing spot at this x/z within a block or two of its height, or null. */
    private static Location ground(Location l) {
        World w = l.getWorld();
        int x = l.getBlockX(), z = l.getBlockZ();
        for (int y = l.getBlockY() + 1; y >= l.getBlockY() - 2; y--) {
            Block floor = w.getBlockAt(x, y - 1, z);
            if (floor.getType().isSolid() && w.getBlockAt(x, y, z).isPassable() && w.getBlockAt(x, y + 1, z).isPassable()
                    && !w.getBlockAt(x, y, z).isLiquid()) {
                return new Location(w, l.getX(), y, l.getZ(), l.getYaw(), l.getPitch());
            }
        }
        return null;
    }
}
