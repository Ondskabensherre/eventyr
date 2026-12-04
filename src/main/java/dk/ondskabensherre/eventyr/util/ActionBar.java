package dk.ondskabensherre.eventyr.util;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The action bar is shared by many modules. Status lines that are re-sent every few ticks (mythic meter, heliarch
 * charge, flight and dolphin energy, look-at HUD, Colosseum timers) go through {@link #hud}; one-off feedback
 * (cooldowns, "not charged", denials, spoken lines) goes through {@link #message} and stays readable for a moment
 * instead of being overwritten by the next status tick.
 */
public final class ActionBar {
    private ActionBar() {}

    /** Ticks a message holds the bar against status lines (the client shows a line for about three seconds). */
    public static final int HOLD = 40;

    private static final Map<UUID, Integer> HELD = new HashMap<>();

    /** One-off feedback: shown now, and status lines wait {@link #HOLD} ticks. */
    public static void message(Player p, Component text) {
        message(p, text, HOLD);
    }

    /** One-off feedback that holds the bar against status lines for {@code ticks}. */
    public static void message(Player p, Component text, int ticks) {
        p.sendActionBar(text);
        HELD.merge(p.getUniqueId(), Bukkit.getCurrentTick() + ticks, Math::max);
    }

    /** A periodic status line; dropped while a message is still being shown. */
    public static void hud(Player p, Component text) {
        if (held(p)) return;
        p.sendActionBar(text);
    }

    /** True while a message holds the player's action bar. */
    public static boolean held(Player p) {
        Integer until = HELD.get(p.getUniqueId());
        if (until == null) return false;
        if (Bukkit.getCurrentTick() < until) return true;
        HELD.remove(p.getUniqueId());
        return false;
    }
}
