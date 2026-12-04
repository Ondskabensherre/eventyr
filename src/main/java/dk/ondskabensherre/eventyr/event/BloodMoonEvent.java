package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A real night: reversible hostile buffs, no time changes, and dawn rewards only for outdoor survivors. */
final class BloodMoonEvent extends EventRun {
    private final Map<UUID, Integer> outside = new HashMap<>();
    private final Set<UUID> failed = new HashSet<>();
    private final List<LivingEntity> buffed = new ArrayList<>();
    private long lastTime;

    BloodMoonEvent(WorldEventsModule owner, World world) { super(owner, world, "blood_moon"); }
    @Override boolean start() {
        if (!EventRules.bloodFits(world.getTime(), 0, owner.bloodMinimum())) return false;
        lastTime = world.getFullTime();
        for (Player p : owner.players(world)) {
            outside.put(p.getUniqueId(), 0); AdvancementModule.discover(p, "blood_moon");
        }
        Player anchor = owner.players(world).getFirst();
        Location moon = anchor.getLocation().add(0, 32, 0);
        if (moon.getY() < world.getMaxHeight()) block(moon, Material.RED_STAINED_GLASS, 8, 8, 0.4f, 0xC0242B);
        return true;
    }

    @Override void second() {
        // Admin time jumps and sleep skips cannot manufacture a dawn reward.
        long elapsed = world.getFullTime() - lastTime; lastTime = world.getFullTime();
        if (elapsed < 0 || elapsed > 100) { finish("The Blood Moon was interrupted by a time change."); return; }
        if (!EventRules.night(world.getTime())) {
            int paid = 0;
            for (UUID player : roster) if (EventRules.survived(outside.getOrDefault(player, 0), seconds - 1, owner.bloodMinimum(), failed.contains(player))) {
                owner.reward(token, player, id); paid++;
            }
            finish("Dawn breaks! " + paid + " outdoor survivors earned a Blood Moon Event Crate."); return;
        }
        if (seconds > 660) { finish("The Blood Moon faded before dawn; no survival rewards."); return; }
        for (UUID player : roster) {
            Player p = org.bukkit.Bukkit.getPlayer(player);
            if (p == null || !participant(p)) { failed.add(player); continue; }
            if (WorldEventsModule.outside(p)) outside.merge(player, 1, Integer::sum);
            if (WorldEventsModule.outside(p)) WorldEventFx.ring(p.getLocation().add(0, 2.5, 0), 2.5, 12, 0x8E1015);
        }
        buffed.removeIf(m -> !m.isValid());
        if (seconds % 30 == 0) announce("Blood Moon: stay outdoors until dawn. Death or leaving forfeits your crate.");
    }

    void strengthen(Monster mob) {
        if (!mob.getWorld().equals(world) || buffed.size() >= 96 || mob.getPersistentDataContainer().has(Keys.key("worldboss"))
                || mob.getPersistentDataContainer().has(Keys.key("boss"))
                || mob.getAttribute(Attribute.MAX_HEALTH) == null || mob.getAttribute(Attribute.MAX_HEALTH).getValue() > 150) return;
        buffed.add(mob);
        mod(mob, Attribute.MAX_HEALTH, 0.4); mod(mob, Attribute.ATTACK_DAMAGE, 0.35); mod(mob, Attribute.MOVEMENT_SPEED, 0.15);
        mob.setHealth(Math.min(mob.getAttribute(Attribute.MAX_HEALTH).getValue(), mob.getHealth() * 1.4));
    }
    private void mod(LivingEntity mob, Attribute attribute, double amount) {
        var value = mob.getAttribute(attribute);
        if (value != null) value.addTransientModifier(new AttributeModifier(Keys.key("event_blood_buff"), amount,
                AttributeModifier.Operation.ADD_SCALAR, EquipmentSlotGroup.ANY));
    }
    @Override void lost(Player p) { failed.add(p.getUniqueId()); }
    @Override void close() {
        for (LivingEntity mob : buffed) if (mob.isValid()) {
            for (Attribute a : List.of(Attribute.MAX_HEALTH, Attribute.ATTACK_DAMAGE, Attribute.MOVEMENT_SPEED)) {
                var value = mob.getAttribute(a); if (value != null) value.removeModifier(Keys.key("event_blood_buff"));
            }
            var health = mob.getAttribute(Attribute.MAX_HEALTH);
            if (health != null && mob.getHealth() > health.getValue()) mob.setHealth(health.getValue());
        }
        buffed.clear(); super.close();
    }
}
