package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;

/** Hydra preparation must answer the gods' MOB_ATTACK ability damage, not just vanilla lightning/fire. */
public final class HydraWard implements Listener {
    public static double reduction(boolean fullSet, boolean charm) { return (fullSet ? .12 : 0) + (charm ? .06 : 0); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void ward(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !PantheonModule.enabled()) return;
        PantheonModule m = Eventyr.get().module(PantheonModule.class);
        Entity source = e.getDamageSource().getCausingEntity();
        if (m == null || source == null || source instanceof Player) return;
        boolean god = m.fight != null && source == m.fight.base
                || m.zeus != null && source == m.zeus.base
                || m.god != null && m.god.owns(source);
        if (!god) return; // Ordinary mobs, pets, player weapons and PvP retain their existing rules.
        int pieces = 0;
        for (var item : p.getInventory().getArmorContents()) {
            String id = ItemModule.idOf(item);
            if (id != null && id.startsWith("hydrascale_") && ArmorStats.tier(item) == 8) pieces++;
        }
        double reduction = reduction(pieces == 4, "hydra_heart_charm".equals(ItemModule.idOf(p.getInventory().getItemInOffHand())));
        if (reduction > 0) e.setDamage(e.getDamage() * (1-reduction));
    }
}
