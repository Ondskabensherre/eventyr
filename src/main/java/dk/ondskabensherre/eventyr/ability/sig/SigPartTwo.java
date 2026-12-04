package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.server.PluginDisableEvent;

/**
 * Signature abilities, part two (magnetic_salvo … wingshadow, plus Laurits' secret weapons). The handlers live in
 * the Two* classes grouped by theme; this class wires them into the ability module and owns the shared listeners:
 * invulnerability during sequences, fall-damage protection after movement signatures and cleanup on disable.
 */
public final class SigPartTwo implements Listener {

    public static void register(AbilityModule m) {
        var pm = Bukkit.getPluginManager();
        Eventyr pl = Eventyr.get();
        pm.registerEvents(new SigPartTwo(), pl);
        pm.registerEvents(new TwoHold(), pl);
        pm.registerEvents(new TwoLoan(), pl);
        pm.registerEvents(new TwoBlocks(), pl);
        TwoLaurits.register(m);
        TwoLauritsMelee.register(m);
        TwoPocket.register(m);
        TwoRanged.register(m);
        TwoMelee.register(m);
        TwoMobility.register(m);
        TwoWhip.register(m);
        TwoMagic.register(m);
        TwoTotem.register(m);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        var id = e.getEntity().getUniqueId();
        if (TwoFx.INVULN.contains(id) && e.getCause() != EntityDamageEvent.DamageCause.VOID
                && e.getCause() != EntityDamageEvent.DamageCause.KILL) {
            e.setCancelled(true);
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            Long until = TwoFx.NO_FALL.get(id);
            if (until != null) {
                if (until >= TwoFx.now()) e.setCancelled(true);
                TwoFx.NO_FALL.remove(id);
            }
        }
    }

    @EventHandler
    public void onDisable(PluginDisableEvent e) {
        if (e.getPlugin() != Eventyr.get()) return;
        TwoFx.shutdown();
        TwoGlow.shutdown();
        TwoHold.shutdown();
        TwoLoan.shutdown();
        TwoBlocks.restoreAll();
    }
}
