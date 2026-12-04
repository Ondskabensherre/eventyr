package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

import java.util.*;

/**
 * Server-owner settings. Everything here is configured in config.yml and is empty by default, so a fresh server gives
 * nobody special powers or luck:
 * <ul>
 *   <li>{@code access.owner}: the UUID of the server owner. Owner-only tools (nuke, Pantheon review, Ascend Forge
 *       creative tools, shadow army scaling) accept this player, the server console and RCON.</li>
 *   <li>{@code fishing.favored}, {@code mythics.chest_favored}, {@code owner_perks.*}: optional per-player tuning,
 *       off unless the server owner lists players.</li>
 *   <li>{@code access.*} lists: admins, repair, watcher and game mode limits.</li>
 * </ul>
 */
public final class OwnerControl implements Module, Listener {
    private enum Kind { MULTIPLIER, PERCENT, BONUS_PERCENT, LIST, BOOLEAN }
    private record Perk(String path, Kind kind, Object fallback) {}
    private static final Map<String, Perk> PERKS = new LinkedHashMap<>();
    static {
        add("fish", "owner_perks.fish", Kind.MULTIPLIER, 1d);
        add("fishbase", "fishing.favored_multiplier", Kind.MULTIPLIER, 1d);
        add("fishfloor", "fishing.favored_minimum", Kind.MULTIPLIER, 1d);
        add("mythicroll", "mythics.chest_chance_favored", Kind.PERCENT, .10d);
        add("timedeathchance", "owner_perks.timedeathchance", Kind.PERCENT, .75d);
        add("timedamage", "owner_perks.timedamage", Kind.MULTIPLIER, 1d);
        add("timecombo", "owner_perks.timecombo", Kind.BONUS_PERCENT, .25d);
        add("timerelease", "owner_perks.timerelease", Kind.MULTIPLIER, 1d);
        add("timehealth", "owner_perks.timehealth", Kind.MULTIPLIER, 1d);
    }
    private static void add(String key, String path, Kind kind, Object fallback) { PERKS.put(key, new Perk(path, kind, fallback)); }

    /** The configured owner (access.owner), or null when none is set. */
    public static UUID ownerId() {
        String raw = Eventyr.get().getConfig().getString("access.owner", "");
        if (raw == null || raw.isBlank()) return null;
        try { return UUID.fromString(raw.trim()); } catch (IllegalArgumentException ex) { return null; }
    }

    /** The owner if they are online, else null. */
    public static Player ownerPlayer() {
        UUID id = ownerId();
        return id == null ? null : Bukkit.getPlayer(id);
    }

    /** The console, RCON, or the configured owner. */
    public static boolean owner(CommandSender sender) {
        if (sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender) return true;
        UUID id = ownerId();
        return id != null && sender instanceof Player p && id.equals(p.getUniqueId());
    }

    public static boolean member(Player p, String path, List<String> fallback) {
        var cfg = Eventyr.get().getConfig();
        List<String> names = cfg.isList(path) ? cfg.getStringList(path) : fallback;
        return names.stream().anyMatch(n -> n.equalsIgnoreCase(p.getName()) || n.equalsIgnoreCase(p.getUniqueId().toString()));
    }

    public static double number(String key) {
        Perk perk = PERKS.get(key);
        double value = Eventyr.get().getConfig().getDouble(perk.path, ((Number) perk.fallback).doubleValue());
        if (!Double.isFinite(value)) value = ((Number) perk.fallback).doubleValue();
        return Math.max(0, Math.min(perk.kind == Kind.PERCENT ? 1 : 1000, value));
    }

    /** owner_perks.* values for players listed under owner_perks.timeplayers; everyone else gets the ordinary value. */
    public static double time(Player p, String key, double ordinary) {
        return member(p, "owner_perks.timeplayers", List.of()) ? number(key) : ordinary;
    }

    @Override public void enable() { }
    @Override public void disable() { }
}
