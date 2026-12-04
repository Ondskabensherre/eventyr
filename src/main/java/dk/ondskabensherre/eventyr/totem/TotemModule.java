package dk.ondskabensherre.eventyr.totem;

import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Reports a vanilla Totem of Undying saving a player (advancements "Not Today" and the totem collection). */
public final class TotemModule implements Module, Listener {

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        EquipmentSlot hand = e.getHand();
        if (hand == null) return;
        ItemStack totem = p.getInventory().getItem(hand);
        if (totem.getType() != Material.TOTEM_OF_UNDYING || ItemModule.isCustom(totem)) return;
        AdvancementModule.event(p, "totem_saved");
        AdvancementModule.addUnique(p, "unique_totems", "totem_of_undying");
    }
}
