package dk.ondskabensherre.eventyr.recipebook;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Forgiving JSON access: every getter has a fallback, so a missing or oddly shaped field never throws. */
final class Json {
    private Json() {}

    static JsonObject obj(JsonElement e) {
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    static JsonObject obj(JsonObject o, String key) {
        return o == null ? null : obj(o.get(key));
    }

    static JsonArray arr(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    static String str(JsonObject o, String key, String fallback) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    static double num(JsonObject o, String key, double fallback) {
        JsonElement e = o == null ? null : o.get(key);
        try {
            return e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static int integer(JsonObject o, String key, int fallback) {
        return (int) Math.round(num(o, key, fallback));
    }

    /** Reads content/&lt;name&gt;.json from the data folder, falling back to the copy in the jar; null if neither parses. */
    static JsonElement content(String name) {
        Path file = Eventyr.get().contentDir().resolve(name + ".json");
        try {
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    return JsonParser.parseReader(r);
                }
            }
            try (InputStream in = Eventyr.get().getResource("content/" + name + ".json")) {
                if (in == null) return null;
                return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().warning("Recipe browser: could not read " + name + ".json: " + e.getMessage());
            return null;
        }
    }

    /** "minecraft:iron_ingot" or "iron_ingot" to "Iron Ingot". */
    static String title(String id) {
        if (id == null || id.isEmpty()) return "";
        String path = id.startsWith("#") ? id.substring(1) : id;
        int colon = path.indexOf(':');
        if (colon >= 0) path = path.substring(colon + 1);
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        StringBuilder out = new StringBuilder();
        for (String word : path.split("[_\s]+")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }

    /** 0.5 to "50%", 0.015 to "1.5%", 0.0004 to "0.04%". */
    static String pct(double chance) {
        double p = chance * 100;
        if (p >= 10 || p == Math.floor(p)) return Math.round(p) + "%";
        if (p >= 1) return String.format(Locale.ROOT, "%.1f%%", p);
        return String.format(Locale.ROOT, "%.2f%%", p);
    }

    /** "1" or "1-3". */
    static String range(int min, int max) {
        return max > min ? min + "-" + max : String.valueOf(min);
    }
}
