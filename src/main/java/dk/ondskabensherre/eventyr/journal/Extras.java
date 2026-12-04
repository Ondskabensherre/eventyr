package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.content.Content;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * Content files that are owned by other modules and not part of {@link Content#FILES}: fishing, meals, Colosseum,
 * world bosses, backpacks, boss dialogue, plus the Eventyr enchantments. Every one is optional: a missing or broken
 * file just hides its chapter. Loaded in enable() and reload(), never per open.
 */
final class Extras {

    final JsonObject fishing;
    final JsonObject colosseum;
    final JsonObject backpacks;
    /** content/gangs.json (gang encounters and their pets), owned by the gang module. */
    final JsonObject gangs;
    /** content/mage.json (the Wandering Mage and his wares), owned by the mage module. */
    final JsonObject mage;
    final JsonObject dialogue;
    final List<JsonObject> meals;
    final List<JsonObject> worldBosses;
    final List<Ench> enchants;
    /** Changes whenever one of the files changes (part of the page cache key). */
    final String version;

    record Ench(String id, String name, int max, String text) {}

    private Extras(Content c, Path dir, Logger log) {
        StringBuilder v = new StringBuilder(c.version);
        fishing = object(read(c, dir, "fishing", log, v));
        colosseum = object(read(c, dir, "colosseum", log, v));
        backpacks = object(read(c, dir, "backpacks", log, v));
        gangs = object(read(c, dir, "gangs", log, v));
        mage = object(read(c, dir, "mage", log, v));
        dialogue = object(read(c, dir, "dialogue", log, v));
        meals = list(read(c, dir, "meals", log, v), "meals", "recipes", "entries");
        worldBosses = list(read(c, dir, "worldbosses", log, v), "bosses", "world_bosses", "worldbosses", "entries");
        enchants = enchants();
        v.append(enchants.size());
        version = Integer.toHexString(v.toString().hashCode());
    }

    static Extras load(Content c, Path contentDir, Logger log) {
        return new Extras(c, contentDir, log);
    }

    private static JsonElement read(Content c, Path dir, String name, Logger log, StringBuilder version) {
        JsonElement raw = c.raw(name);
        if (raw != null) return raw;
        Path f = dir.resolve(name + ".json");
        if (!Files.exists(f)) return null;
        try {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            version.append(name).append(text.length()).append(text.hashCode());
            return JsonParser.parseString(text);
        } catch (Exception e) {
            log.warning("Journal: content/" + name + ".json could not be read (" + e.getMessage() + "); its chapter is hidden");
            return null;
        }
    }

    private static JsonObject object(JsonElement e) {
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    /** The entries of a list file: the root array, or the first array of objects under one of {@code keys}. */
    private static List<JsonObject> list(JsonElement e, String... keys) {
        List<JsonObject> out = new ArrayList<>();
        JsonArray arr = null;
        if (e != null && e.isJsonArray()) arr = e.getAsJsonArray();
        else if (e != null && e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            for (String k : keys) if (o.has(k) && o.get(k).isJsonArray()) { arr = o.getAsJsonArray(k); break; }
            if (arr == null) for (var en : o.entrySet()) if (en.getValue().isJsonArray()) { arr = en.getValue().getAsJsonArray(); break; }
        }
        if (arr != null) for (JsonElement x : arr) if (x.isJsonObject() && x.getAsJsonObject().has("id")) out.add(x.getAsJsonObject());
        return out;
    }

    /** From the enchant module's table (by reflection) or, failing that, from the enchantment registry. */
    private static List<Ench> enchants() {
        List<Ench> out = new ArrayList<>();
        try {
            Class<?> cls = Class.forName("dk.ondskabensherre.eventyr.enchant.Ench");
            Field id = cls.getDeclaredField("id"), title = cls.getDeclaredField("title"),
                    max = cls.getDeclaredField("max"), summary = cls.getDeclaredField("summary");
            for (Field f : new Field[]{id, title, max, summary}) f.setAccessible(true);
            for (Object o : cls.getEnumConstants())
                out.add(new Ench((String) id.get(o), (String) title.get(o), max.getInt(o), (String) summary.get(o)));
            return out;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            out.clear();
        }
        try {
            for (Enchantment en : RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)) {
                NamespacedKey k = en.getKey();
                if (!"eventyr".equals(k.getNamespace())) continue;
                out.add(new Ench(k.getKey(), PlainTextComponentSerializer.plainText().serialize(en.description()), en.getMaxLevel(), null));
            }
        } catch (RuntimeException | LinkageError e) {
            out.clear();
        }
        return out;
    }
}
