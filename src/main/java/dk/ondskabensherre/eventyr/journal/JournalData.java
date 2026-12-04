package dk.ondskabensherre.eventyr.journal;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Everything the journal keeps per player (stored as JSON in plugins/Eventyr/journal/&lt;uuid&gt;.json):
 * waypoints, the tracked waypoint, where structures were discovered and which secret weapons were seen.
 * Main thread only; field names are the JSON keys.
 */
final class JournalData {

    static final int MAX_WAYPOINTS = 40;

    List<Waypoint> waypoints = new ArrayList<>();
    String tracked;
    /** structure id → where the player was when it was discovered. */
    Map<String, Spot> structures = new LinkedHashMap<>();
    /** Secret weapon ids the player has owned. */
    Set<String> secrets = new LinkedHashSet<>();
    /** Death spot (only used when there is no corpse module to ask). */
    Spot death;
    /** Corpse ids whose waypoint the player removed with /wp remove: not shown again (cleared once looted). */
    Set<String> hiddenCorpses = new LinkedHashSet<>();
    boolean firstWaypointDone;
    transient boolean dirty;

    Waypoint find(String name) {
        for (Waypoint w : waypoints) if (w.name.equalsIgnoreCase(name)) return w;
        return null;
    }

    /** A name not used yet: "Marker", "Marker 2", … */
    String freeName(String base) {
        if (find(base) == null) return base;
        for (int i = 2; ; i++) if (find(base + " " + i) == null) return base + " " + i;
    }

    Waypoint auto(String kind) {
        for (Waypoint w : waypoints) if (kind.equals(w.auto)) return w;
        return null;
    }

    /** A saved waypoint. {@code auto} is "death" or "arena:&lt;structure&gt;" for automatic ones; {@code from} who shared it. */
    static final class Waypoint {
        String name;
        String world;
        double x, y, z;
        String color = "#E8C547";
        String auto;
        String from;

        Waypoint() {}

        Waypoint(String name, Location at, String color) {
            this.name = name;
            this.world = at.getWorld().getName();
            this.x = at.getX();
            this.y = at.getY();
            this.z = at.getZ();
            this.color = color;
        }

        Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z);
        }

        int rgb() {
            try {
                return Integer.parseInt(color.substring(1), 16);
            } catch (RuntimeException e) {
                return 0xE8C547;
            }
        }

        Waypoint copy() {
            Waypoint w = new Waypoint();
            w.name = name; w.world = world; w.x = x; w.y = y; w.z = z; w.color = color;
            return w;
        }
    }

    /** A remembered position. */
    static final class Spot {
        String world;
        int x, y, z;

        Spot() {}

        Spot(Location l) {
            world = l.getWorld().getName();
            x = l.getBlockX();
            y = l.getBlockY();
            z = l.getBlockZ();
        }

        Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y, z + 0.5);
        }

        String text() {
            return x + ", " + y + ", " + z;
        }
    }

    // ------------------------------------------------------------------ colours

    static final Map<String, String> COLORS = new LinkedHashMap<>();

    static {
        COLORS.put("gold", "#E8C547");
        COLORS.put("red", "#E04040");
        COLORS.put("orange", "#F08A2C");
        COLORS.put("yellow", "#F2E14C");
        COLORS.put("green", "#4CC94C");
        COLORS.put("aqua", "#4CD6E0");
        COLORS.put("blue", "#4C7CF0");
        COLORS.put("purple", "#A65CF0");
        COLORS.put("pink", "#F07CC8");
        COLORS.put("white", "#F4F4F4");
        COLORS.put("grey", "#9A9A9A");
    }

    /** "red", "#ff0000" or "ff0000" → "#FF0000"; null if unknown. */
    static String parseColor(String s) {
        if (s == null) return null;
        String k = s.toLowerCase(Locale.ROOT);
        if (COLORS.containsKey(k)) return COLORS.get(k);
        if (k.equals("gray")) return COLORS.get("grey");
        String hex = k.startsWith("#") ? k.substring(1) : k;
        if (hex.matches("[0-9a-f]{6}")) return "#" + hex.toUpperCase(Locale.ROOT);
        return null;
    }

    /** Default colour for the n-th waypoint. */
    static String cycleColor(int n) {
        List<String> values = new ArrayList<>(COLORS.values());
        return values.get(Math.floorMod(n, values.size() - 2));
    }
}
