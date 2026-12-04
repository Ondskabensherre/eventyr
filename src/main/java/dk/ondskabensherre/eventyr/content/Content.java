package dk.ondskabensherre.eventyr.content;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable snapshot of everything in content/*.json. A reload builds a new snapshot and swaps it in,
 * so code holding the old one keeps working until it asks again.
 *
 * Typed views exist for what the core needs; every file is also kept raw ({@link #raw(String)}) so feature
 * modules can parse their own shapes (mobs, bosses, structures, loot tables, quests, ...).
 */
public final class Content {

    public static final List<String> FILES = List.of("materials", "items", "sets", "mobs", "bosses", "structures",
            "loot_tables", "quests", "signatures", "replacements", "mythics", "discoveries", "systems", "advancements");

    private static final Gson GSON = new Gson();

    public final Map<String, ItemDef> items;
    public final Map<String, MaterialDef> materials;
    public final Map<String, SetDef> sets;
    public final Map<String, SignatureDef> signatures;
    public final Map<String, MythicDef> mythics;
    public final List<AdvancementDef> advancements;
    public final MythicRules mythicRules;
    /** Short hash of all content, stamped on items so stale copies are rebuilt after a reload. */
    public final String version;
    private final Map<String, JsonElement> raw;

    private Content(Map<String, JsonElement> raw, String version) {
        this.raw = raw;
        this.version = version;
        this.items = index(list(raw.get("items"), ItemDef.class), d -> d.id);
        this.materials = index(list(raw.get("materials"), MaterialDef.class), d -> d.id);
        this.sets = index(list(raw.get("sets"), SetDef.class), d -> d.id);
        this.signatures = index(list(raw.get("signatures"), SignatureDef.class), d -> d.id);
        JsonObject myth = raw.get("mythics").getAsJsonObject();
        this.mythics = index(list(myth.get("mythics"), MythicDef.class), d -> d.item);
        this.mythicRules = GSON.fromJson(myth, MythicRules.class);
        this.advancements = List.copyOf(list(raw.get("advancements"), AdvancementDef.class));
        for (SetDef s : sets.values()) for (String p : s.pieces) { ItemDef i = items.get(p); if (i != null) i.set = s.id; }
    }

    /** Loads every content file from {@code dir}. Throws with a readable message if a file is missing or broken. */
    public static Content load(Path dir) throws IOException {
        Map<String, JsonElement> raw = new LinkedHashMap<>();
        MessageDigest digest = sha1();
        for (String name : FILES) {
            Path file = dir.resolve(name + ".json");
            if (!Files.exists(file)) throw new IOException("content/" + name + ".json is missing");
            byte[] bytes = Files.readAllBytes(file);
            digest.update(bytes);
            try {
                raw.put(name, JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)));
            } catch (Exception e) {
                throw new IOException("content/" + name + ".json is not valid JSON: " + e.getMessage(), e);
            }
        }
        // Bump when item-building code changes so existing items refresh (2026-11-04: armor x2 durability, secrets unbreakable).
        // 2026-11-05 (task 66): drills get the never-ending use that drives the held bore.
        // 2026-11-06: all armor x1.3 (armor, toughness, HP, Ward) and armor durability x2 again.
        digest.update("item-rules-2026-11-06-mythic-glint".getBytes(StandardCharsets.UTF_8));  // 2026-11-06: mythics glow when enchanted
        String version = HexFormat.of().formatHex(digest.digest()).substring(0, 10);
        try {
            return new Content(raw, version);
        } catch (RuntimeException e) {
            throw new IOException("content does not match the expected shape: " + e, e);
        }
    }

    /** Raw JSON of one content file, e.g. {@code raw("bosses")}. */
    public JsonElement raw(String file) {
        return raw.get(file);
    }

    /** Parses one content file (a JSON array) into a list of {@code type}. */
    public <T> List<T> parse(String file, Class<T> type) {
        return list(raw.get(file), type);
    }

    public static <T> T parse(JsonElement json, Class<T> type) {
        return GSON.fromJson(json, type);
    }

    private static <T> List<T> list(JsonElement json, Class<T> type) {
        if (json == null) return List.of();
        List<T> out = GSON.fromJson(json, TypeToken.getParameterized(ArrayList.class, type).getType());
        return out == null ? List.of() : out;
    }

    private static <T> Map<String, T> index(List<T> list, java.util.function.Function<T, String> key) {
        Map<String, T> map = new LinkedHashMap<>();
        for (T t : list) map.put(key.apply(t), t);
        return Collections.unmodifiableMap(map);
    }

    private static MessageDigest sha1() {
        try { return MessageDigest.getInstance("SHA-1"); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @SuppressWarnings("unused")
    private static JsonArray read(Reader reader) {
        return JsonParser.parseReader(reader).getAsJsonArray();
    }
}
