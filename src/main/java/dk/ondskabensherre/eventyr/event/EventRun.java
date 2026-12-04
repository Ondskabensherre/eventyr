package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Vindicator;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One bounded event owns every entity it creates; no scenery changes actual blocks. */
abstract class EventRun {
    final WorldEventsModule owner;
    final World world;
    final String id;
    final UUID token = UUID.randomUUID();
    final List<Entity> entities = new ArrayList<>();
    final Set<UUID> roster = new HashSet<>();
    final Map<UUID, Integer> contribution = new HashMap<>();
    int seconds;
    boolean done;
    int displays;

    EventRun(WorldEventsModule owner, World world, String id) {
        this.owner = owner; this.world = world; this.id = id;
        for (Player p : owner.players(world)) roster.add(p.getUniqueId());
    }

    abstract boolean start();
    abstract void second();
    void tick() {}
    void use(Player p, Entity target) {}
    void dig(Player p, org.bukkit.block.Block block) {}
    void killed(Player p, LivingEntity mob) {}
    void lost(Player p) { contribution.remove(p.getUniqueId()); }
    void close() { entities.forEach(WorldEventFx::remove); entities.clear(); }

    boolean participant(Player p) { return WorldEventsModule.playing(p) && p.getWorld().equals(world); }
    void credit(Player p) { if (participant(p)) contribution.merge(p.getUniqueId(), 1, Integer::sum); }
    void reward(Player p) { if (participant(p)) owner.reward(token, p.getUniqueId(), id); }

    <T extends Entity> T track(T entity) {
        entity.setPersistent(false);
        entity.getPersistentDataContainer().set(WorldEventsModule.ENTITY, PersistentDataType.STRING, token.toString());
        entities.add(entity);
        return entity;
    }

    BlockDisplay block(Location at, Material material, float x, float y, float z, int rgb) {
        if (!at.isChunkLoaded()) throw new IllegalStateException("Event scenery must stay in loaded chunks");
        if (displays >= 24) throw new IllegalStateException("Event display budget exceeded");
        BlockDisplay d = track(WorldEventFx.block(at, material, x, y, z, rgb)); displays++; return d;
    }

    Interaction hitbox(Location at, float width, float height) {
        if (!at.isChunkLoaded()) throw new IllegalStateException("Event hitbox must stay in loaded chunks");
        return track(world.spawn(at, Interaction.class, e -> {
            e.setInteractionWidth(width); e.setInteractionHeight(height); e.setResponsive(true);
        }));
    }

    TextDisplay label(Location at, String text, int rgb) {
        if (!at.isChunkLoaded()) throw new IllegalStateException("Event label must stay in loaded chunks");
        if (displays >= 24) throw new IllegalStateException("Event display budget exceeded");
        TextDisplay d = track(world.spawn(at, TextDisplay.class, e -> {
            e.text(Component.text(text, net.kyori.adventure.text.format.TextColor.color(rgb)));
            e.setBillboard(Display.Billboard.CENTER); e.setViewRange(1.5f); e.setShadowed(true);
        }));
        displays++; return d;
    }

    boolean near(Player p, Location at, double distance) {
        return participant(p) && p.getLocation().distanceSquared(at) <= distance * distance;
    }

    void announce(String text) { owner.announce(text); }
    void finish(String text) { if (!done) { done = true; announce(text); } }
    Mob hostile(Location at, String name, boolean raider) {
        Mob mob = raider ? world.spawn(at, Vindicator.class, e -> {
            e.setCanJoinRaid(false); e.setPatrolLeader(false);
        }) : world.spawn(at, Husk.class, e -> { e.setCanBreakDoors(false); e.setAdult(); });
        track(mob);
        if (!mob.isValid()) return null;
        mob.customName(Component.text(name)); mob.setCustomNameVisible(true); mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false); mob.setSilent(false);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(24 + EventRules.players(roster.size()) * 2);
        mob.setHealth(mob.getAttribute(Attribute.MAX_HEALTH).getValue());
        mob.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(4);
        mob.getEquipment().clear();
        if (raider) {
            mob.getEquipment().setItemInMainHand(new org.bukkit.inventory.ItemStack(Material.IRON_AXE));
            mob.getEquipment().setItemInMainHandDropChance(0);
        }
        return mob;
    }

    void aim(org.bukkit.entity.Mob mob, Location center) {
        Player closest = null;
        double best = 24 * 24;
        for (Player p : owner.players(world)) {
            double d = p.getLocation().distanceSquared(center);
            if (d < best) { closest = p; best = d; }
        }
        mob.setTarget(closest);
    }
}
