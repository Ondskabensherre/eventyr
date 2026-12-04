package dk.ondskabensherre.eventyr.artifact;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Narrow, capped physical/fishing niches. No mythic powers, invulnerability or time manipulation. */
final class PeakSpecials implements Listener {
    private final Map<UUID, Long> healed = new HashMap<>();
    private final Map<UUID, Long> moved = new HashMap<>();
    private static double v(Player p, String key) { return MythicControl.disabled(p) ? 0 : ArtifactModule.value(p, key); }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void shot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p) || !(e.getProjectile() instanceof AbstractArrow arrow)) return;
        double bonus = Math.min(.85, v(p, "peak_longshot"));
        if (bonus <= 0) return;
        var at = arrow.getLocation();
        var data = arrow.getPersistentDataContainer();
        data.set(Keys.key("peak_shot"), PersistentDataType.BYTE_ARRAY, java.nio.ByteBuffer.allocate(32)
                .putDouble(at.getX()).putDouble(at.getY()).putDouble(at.getZ()).putDouble(bonus).array());
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void hit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity target) || Damage.isAbilityDamage()) return;
        if (e.getDamager() instanceof Player p && Targets.canHit(p, target)
                && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            var max = target.getAttribute(Attribute.MAX_HEALTH);
            if (max != null && target.getHealth() < max.getValue() * .25) {
                double bonus = Math.min(target instanceof Player ? .10 : .50, v(p, "peak_execute"));
                e.setDamage(e.getDamage() * (1 + bonus));
            }
        } else if (e.getDamager() instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player p
                && !MythicControl.disabled(p) && Targets.canHit(p, target)) {
            byte[] shot = arrow.getPersistentDataContainer().get(Keys.key("peak_shot"), PersistentDataType.BYTE_ARRAY);
            var at = target.getLocation();
            if (shot != null && shot.length == 32) {
                var data=java.nio.ByteBuffer.wrap(shot);
                double distance=Math.pow(at.getX()-data.getDouble(),2)+Math.pow(at.getY()-data.getDouble(),2)+Math.pow(at.getZ()-data.getDouble(),2);
                double bonus=data.getDouble();
                if(distance>=324) e.setDamage(e.getDamage() * (1 + Math.min(target instanceof Player ? .15 : .85, bonus)));
            }
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void guard(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !p.isSneaking() || !p.isOnGround()
                || p.getVelocity().lengthSquared() > .08*.08
                || System.currentTimeMillis()-moved.getOrDefault(p.getUniqueId(),0L)<600) return;
        // Never soften void, starvation, suicide or administrative damage.
        if (!(e instanceof EntityDamageByEntityEvent) && e.getCause()!=EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                && e.getCause()!=EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) return;
        Damage.reduce(e, Math.min(.25, v(p, "peak_brace")));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void quarry(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode()!=GameMode.SURVIVAL || !e.isDropItems() || !e.getBlock().getType().name().endsWith("_ORE")) return;
        var tool = p.getInventory().getItemInMainHand();
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH) || ThreadLocalRandom.current().nextDouble() >= Math.min(.65,v(p,"peak_quarry"))) return;
        var drops = e.getBlock().getDrops(tool, p);
        for (var drop : drops) {
            if (dk.ondskabensherre.eventyr.item.ItemModule.isCustom(drop)) continue;
            var extra = drop.clone(); extra.setAmount(1);
            p.getWorld().dropItemNaturally(e.getBlock().getLocation(), extra);
            break;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void kill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null || !(e.getEntity() instanceof Enemy) || p.isDead()
                || e.getEntity().getPersistentDataContainer().has(dk.ondskabensherre.eventyr.mob.MobModule.SUMMONED)
                || dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e.getEntity())) return;
        double amount = Math.min(8, v(p,"peak_kill_heal"));
        long now = System.currentTimeMillis();
        if (amount <= 0 || now < healed.getOrDefault(p.getUniqueId(),0L) || v(p,"no_regen") > 0) return;
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max == null) return;
        healed.put(p.getUniqueId(), now+3000);
        p.setHealth(Math.min(max.getValue(), p.getHealth()+amount));
    }

    @EventHandler(ignoreCancelled=true,priority=EventPriority.MONITOR)
    public void move(org.bukkit.event.player.PlayerMoveEvent e) {
        if (e.getFrom().getWorld()!=e.getTo().getWorld() || e.getFrom().distanceSquared(e.getTo())>.08*.08)
            moved.put(e.getPlayer().getUniqueId(),System.currentTimeMillis());
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        healed.remove(e.getPlayer().getUniqueId()); moved.remove(e.getPlayer().getUniqueId());
    }
}
