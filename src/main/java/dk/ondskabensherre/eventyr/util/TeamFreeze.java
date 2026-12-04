package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * /teamfreeze: a per-player switch that makes teammates count as targets for that player: hits, homing shots,
 * freezes and the time stop (owner 2026-11-03: "freezing teammates toggle", "left click should damage and right
 * click also chase the teammates if enabled"). Off by default; saved on the player, survives relogs and restarts.
 * A server cannot see keyboard keys, so it is a command (players can put it on a hotbar macro of their own).
 */
public final class TeamFreeze implements Module, org.bukkit.event.Listener {

    private static final NamespacedKey KEY = Keys.key("team_freeze");

    public static boolean on(Player p) {
        return p.getPersistentDataContainer().getOrDefault(KEY, PersistentDataType.BYTE, (byte) 0) == 1;
    }

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("teamfreeze")
                .executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) set(p, !on(p));
                    return 1;
                })
                .then(Commands.literal("on").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) set(p, true);
                    return 1;
                }))
                .then(Commands.literal("off").executes(c -> {
                    if (c.getSource().getSender() instanceof Player p) set(p, false);
                    return 1;
                })), "Toggle whether your attacks and abilities also hit teammates");
    }

    private static void set(Player p, boolean v) {
        p.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) (v ? 1 : 0));
        p.sendActionBar(Component.text(v ? "Team targeting ON: your hits, shots and freezes also hit teammates."
                : "Team targeting OFF: you only hit enemies.", v ? NamedTextColor.GOLD : NamedTextColor.GREEN));
    }

    /** Lets a toggled player's own hits through to teammates when the team rules cancelled them. */
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void onTeamHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!e.isCancelled() || !(e.getEntity() instanceof Player victim)) return;
        Player attacker = e.getDamager() instanceof Player ap ? ap
                : e.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player sp ? sp : null;
        if (attacker == null || attacker.equals(victim) || !on(attacker) || !Targets.teammates(attacker, victim)) return;
        if (!victim.getWorld().getPVP() || victim.isInvulnerable() || dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(attacker)) return;
        if (victim.getGameMode() == org.bukkit.GameMode.CREATIVE || victim.getGameMode() == org.bukkit.GameMode.SPECTATOR) return;
        e.setCancelled(false);
    }
}
