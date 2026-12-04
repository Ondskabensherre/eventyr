package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/**
 * The one rule both signature halves use to decide which totem saves a player: vanilla totem first, then the off-hand
 * Eventyr totem (if it can save from this kind of damage), then the main hand. The Totem of the Outer Dark only saves
 * from the void and from falls.
 */
final class TotemRules {
    private TotemRules() {}

    static boolean voidish(EntityDamageEvent e, Player p) {
        var cause = e.getCause();
        return cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.FALL
                || p.getLocation().getY() < p.getWorld().getMinHeight();
    }

    /** Would this item, held in the off-hand, save its holder from {@code e}? */
    static boolean offhandSaves(ItemStack s, EntityDamageEvent e, Player p) {
        String id = ItemModule.idOf(s);
        ItemDef def = ItemModule.defOf(s);
        if (id == null || !id.endsWith("_totem") || !AbilityModule.has(def, "on_hurt")) return false;
        if (id.equals(TwoFx.itemOf("outer_dark_return"))) return voidish(e, p);
        return true;
    }
}
