package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Owner 2026-11-06: "is the shadow thing fully configurable ingame through commands" - "yes". Every Shadowblade / shadow
 * army number lives here, changeable in game with the owner-only /shadows set &lt;key&gt; &lt;value&gt; (no upper limits) and saved
 * to plugins/Eventyr/shadows.yml so it survives restarts. /shadows reset &lt;key|all&gt; restores the defaults.
 */
public final class ShadowConfig {
    public record Key(String id, double def, double min, String help) {}

    public static final Map<String, Key> KEYS = new LinkedHashMap<>();
    static {
        add("strength", 0.75, 0, "HP and damage share of the captured creature outside the Domain");
        add("damage_buff", 1.85, 0, "built-in damage multiplier on every soldier hit (before /shadows damage)");
        add("health_mult", 1.0, 0.01, "extra multiplier on soldier max HP");
        add("speed_mult", 1.0, 0, "multiplier on soldier movement speed");
        add("storage_limit", 200, 1, "max stored shadow slots per player");
        add("field_limit", 200, 1, "max summoned shadow slots at once");
        add("max_scale", 16.0, 0.1, "upper limit for /shadows scale (x real size; Minecraft draws at most 16x)");
        add("max_size", 4.0, 0.1, "upper limit for the player /shadows size setting");
        add("travel_seconds", 10, 0.5, "shadow travel (freecam) duration in seconds");
        add("travel_cooldown_seconds", 30, 0, "shadow travel cooldown in seconds");
        add("travel_fly_speed", 0.16, 0.01, "fly speed during shadow travel (vanilla max 1.0)");
        add("arise_range", 12, 1, "blocks from a remnant you can ARISE it");
        add("aggro_range", 20, 1, "blocks soldiers look for targets around themselves");
        add("follow_distance", 3, 0.5, "soldiers walk back when farther than this from you");
        add("follow_speed", 1.1, 0.1, "pathfinding speed when returning to you");
        add("attack_delay_ticks", 40, 0, "minimum ticks between a soldier's special attacks (plus 0-40 random)");
        add("ability_chance_mult", 1.0, 0, "multiplier on each special attack's trigger chance");
    }

    private static void add(String id, double def, double min, String help) {
        KEYS.put(id, new Key(id, def, min, help));
    }

    private static final Map<String, Double> VALUES = new LinkedHashMap<>();
    private static boolean loaded;

    private static File file() {
        return new File(Eventyr.get().getDataFolder(), "shadows.yml");
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            File f = file();
            if (!f.exists()) return;
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            for (String k : KEYS.keySet()) if (y.isDouble(k) || y.isInt(k)) VALUES.put(k, y.getDouble(k));
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().warning("shadows.yml could not be read, using defaults: " + e);
        }
    }

    private static synchronized boolean save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.options().setHeader(java.util.List.of("Shadowblade settings. Change in game with /shadows set <key> <value> (owner only)."));
            for (var e : VALUES.entrySet()) y.set(e.getKey(), e.getValue());
            File f = file();
            File tmp = new File(f.getParentFile(), "shadows.yml.tmp");
            y.save(tmp);
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (Exception e) {
            Eventyr.get().getLogger().warning("shadows.yml could not be saved: " + e);
            return false;
        }
    }

    public static double get(String id) {
        load();
        Double v = VALUES.get(id);
        if (v != null && Double.isFinite(v)) return v;
        Key k = KEYS.get(id);
        return k == null ? 0 : k.def();
    }

    public static int getInt(String id) {
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Math.round(get(id))));
    }

    public static int ticks(String secondsId) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, Math.round(get(secondsId) * 20)));
    }

    /** Sets a value; returns an error message or null. No upper limit, only a sane minimum. */
    static String set(String id, String raw) {
        Key k = KEYS.get(id.toLowerCase(Locale.ROOT));
        if (k == null) return "Unknown setting. /shadows set lists them all.";
        double v;
        try {
            v = Double.parseDouble(raw.replace("x", "").replace("%", ""));
            if (raw.endsWith("%")) v /= 100;
        } catch (NumberFormatException e) {
            return "Not a number: " + raw;
        }
        if (!Double.isFinite(v)) return "Not a finite number.";
        if (v < k.min()) return k.id() + " must be at least " + fmt(k.min()) + ".";
        load();
        VALUES.put(k.id(), v);
        return save() ? null : "Changed for now, but shadows.yml could not be saved (see the server log).";
    }

    static void reset(String id) {
        load();
        if (id.equalsIgnoreCase("all")) VALUES.clear(); else VALUES.remove(id.toLowerCase(Locale.ROOT));
        save();
    }

    static String fmt(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e9 ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.3f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private ShadowConfig() {}
}
