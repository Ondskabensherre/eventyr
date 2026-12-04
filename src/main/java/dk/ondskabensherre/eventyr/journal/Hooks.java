package dk.ondskabensherre.eventyr.journal;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Team;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Optional links to modules other agents build (looked up by reflection, so a missing module only hides a feature)
 * and small scoreboard-team helpers shared by the journal and the HUD.
 */
public final class Hooks {

    private Hooks() {}

    private static Method corpseLocation;
    private static boolean corpseLooked;
    private static Method holders;
    private static boolean holdersLooked;

    private static Method corpseSpots;

    /** CorpseModule.corpseSpots(UUID): every corpse of the owner, oldest first (empty when none or no module). */
    @SuppressWarnings("unchecked")
    static java.util.Map<String, Location> corpseSpots(UUID owner) {
        if (corpseSpots == null) corpseSpots = find("dk.ondskabensherre.eventyr.corpse.CorpseModule", "corpseSpots", UUID.class);
        if (corpseSpots == null) return java.util.Map.of();
        try {
            return (java.util.Map<String, Location>) corpseSpots.invoke(null, owner);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return java.util.Map.of();
        }
    }

    /** CorpseModule.corpseLocation(UUID); null when there is no corpse or the module is missing. */
    static Location corpseLocation(UUID owner) {
        if (!corpseLooked) {
            corpseLooked = true;
            corpseLocation = find("dk.ondskabensherre.eventyr.corpse.CorpseModule", "corpseLocation", UUID.class);
        }
        if (corpseLocation == null) return null;
        try {
            return (Location) corpseLocation.invoke(null, owner);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    static boolean hasCorpses() {
        corpseLocation(new UUID(0, 0));
        return corpseLocation != null;
    }

    /** MythicModule.holders(): item id → holder name ("" = unclaimed); null if the module is missing. */
    @SuppressWarnings("unchecked")
    public static Map<String, String> mythicHolders() {
        if (!holdersLooked) {
            holdersLooked = true;
            holders = find("dk.ondskabensherre.eventyr.mythic.MythicModule", "holders");
        }
        if (holders == null) return null;
        try {
            return (Map<String, String>) holders.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Forgets cached lookups (after a live or code reload other modules may have appeared or changed). */
    static void reset() {
        corpseLooked = false;
        holdersLooked = false;
    }

    private static Method find(String cls, String name, Class<?>... args) {
        try {
            Method m = Class.forName(cls).getMethod(name, args);
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ teams

    public static Team team(Player p) {
        return Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(p.getName());
    }

    /** Online players in the same scoreboard team, without {@code p}. */
    static List<Player> teammates(Player p) {
        List<Player> out = new ArrayList<>();
        Team t = team(p);
        if (t == null) return out;
        for (String entry : t.getEntries()) {
            Player o = Bukkit.getPlayerExact(entry);
            if (o != null && o != p) out.add(o);
        }
        return out;
    }

    public static boolean sameTeam(Player a, Player b) {
        Team t = team(a);
        return t != null && t.hasEntry(b.getName());
    }
}
