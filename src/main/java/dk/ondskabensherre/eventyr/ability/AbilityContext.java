package dk.ondskabensherre.eventyr.ability;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.inventory.ItemStack;

/**
 * Everything an ability handler needs when it fires.
 *
 * @param caster     who uses the ability (a player, or a mob/boss for mob abilities)
 * @param ability    the ability with its params (for signatures: the params from signatures.json)
 * @param trigger    what fired it (right_click, on_hit, passive, ...)
 * @param item       the item it came from (null for set bonuses and mobs)
 * @param def        the item definition (null for set bonuses and mobs)
 * @param target     the other entity involved (hit/killed/attacker), may be null
 * @param event      the Bukkit event that fired it, may be null (passive ticks); handlers may cancel or modify it
 * @param projectile the projectile involved for on_shoot / projectile on_hit, may be null
 */
public record AbilityContext(LivingEntity caster, AbilityRef ability, String trigger, ItemStack item, ItemDef def,
                             LivingEntity target, Event event, Projectile projectile) {

    public Player player() {
        return caster instanceof Player p ? p : null;
    }

    public double num(String key, double fallback) {
        return ability.num(key, fallback);
    }

    public String str(String key, String fallback) {
        return ability.str(key, fallback);
    }

    public Eventyr plugin() {
        return Eventyr.get();
    }
}
