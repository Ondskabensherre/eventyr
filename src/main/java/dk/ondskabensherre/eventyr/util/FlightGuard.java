package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Owner 2026-11-05 "how come he flies without the stick, it's a glitch": temporary flight grants (set flight, wings,
 * multi-jump) live in memory, but Minecraft saves allowFlight in the player file. After a restart or relog nothing
 * revoked it and survival players kept creative-style flight forever. On join, leftover survival flight is removed;
 * legitimate sources grant it again on their next tick while they are really active.
 */
public final class FlightGuard implements Module, Listener {
    @EventHandler(priority = EventPriority.LOWEST)
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if ((p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && p.getAllowFlight()) {
            p.setFlying(false);
            p.setAllowFlight(false);
            Eventyr.get().getLogger().info("[FlightGuard] removed leftover survival flight from " + p.getName());
        }
    }
}
