package dk.ondskabensherre.eventyr.mob;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.Locale;

/**
 * Colored glowing outlines for mobs and bosses. Vanilla colors an outline by the entity's scoreboard team, so each
 * color is one team "eventyr_glow_&lt;color&gt;" on the main scoreboard holding entity UUIDs (removed again when the
 * entity unloads or dies, so the scoreboard does not collect stale entries).
 */
public final class Glow {
    private Glow() {}

    private static final String PREFIX = "eventyr_glow_";

    /** Makes {@code e} glow in the named color nearest to {@code hex} ("#RRGGBB"); null/invalid hex = white. */
    public static void apply(Entity e, String hex) {
        NamedTextColor color = nearest(hex);
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String name = PREFIX + color.toString().toLowerCase(Locale.ROOT);
        Team team = board.getTeam(name);
        if (team == null) {
            team = board.registerNewTeam(name);
            team.color(color);
        }
        team.addEntry(e.getUniqueId().toString());
        e.setGlowing(true);
    }

    /** Removes the entity from its glow team (the glowing flag itself is left alone). */
    public static void clear(Entity e) {
        String entry = e.getUniqueId().toString();
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(entry);
        if (team != null && team.getName().startsWith(PREFIX)) team.removeEntry(entry);
    }

    static NamedTextColor nearest(String hex) {
        if (hex == null) return NamedTextColor.WHITE;
        TextColor c = TextColor.fromHexString(hex.startsWith("#") ? hex : "#" + hex);
        return c == null ? NamedTextColor.WHITE : NamedTextColor.nearestTo(c);
    }
}
