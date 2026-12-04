package dk.ondskabensherre.eventyr.gang;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Location;
import org.bukkit.SoundCategory;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * content/gangs.json: roaming gang encounters and the pets they leave behind. Field names match the JSON. The file is
 * copied from the jar to the data folder when missing and re-read on {@code /eventyr reload content}; a broken file
 * keeps the previous version live.
 */
final class GangConfig {

    static final String FILE = "gangs.json";

    Settings settings = new Settings();
    List<GangDef> gangs = List.of();
    List<PetDef> pets = List.of();

    private transient Map<String, GangDef> gangById = Map.of();
    private transient Map<String, PetDef> petById = Map.of();

    /** Global rules for roaming gangs. */
    static final class Settings {
        /** Seconds between spawn rolls. */
        int check_seconds = 60;
        /** A gang appears this far (blocks) from the player it was rolled for. */
        double min_distance = 26, max_distance = 40;
        /** No roaming gang within this many blocks of the world spawn. */
        double spawn_radius = 300;
        /** Keep this many blocks inside the world border. */
        double border_margin = 64;
        /** Every member must fall within this many seconds of the first kill, or the gang escapes. */
        int wipe_seconds = 180;
        /** A gang nobody has hurt leaves after this many seconds. */
        int idle_seconds = 420;
        /** A gang with no player within {@link #leash} blocks for this many seconds leaves. */
        int abandon_seconds = 30;
        double leash = 64;
        /** A player who just had a gang roll near them is skipped for this many seconds. */
        int player_cooldown_seconds = 1200;
        /** At most this many gangs alive at once on the whole server. */
        int max_active = 2;
        /** Players this close to a member see the gang's boss bar. */
        double bar_radius = 48;
        /** Skip a spawn site with this many Eventyr mobs (summons, bosses' adds...) within 32 blocks already. */
        int crowd_cap = 12;
    }

    /** One gang type. */
    static final class GangDef {
        String id;
        String name;
        String color = "#C8C8C8";
        String dimension = "overworld";
        List<String> biomes = List.of();
        /** Chance per spawn roll per eligible player (0..1). */
        double chance = 0.02;
        /** After this gang type appeared, it may not roll again anywhere for this many seconds. */
        int cooldown_seconds = 900;
        List<Member> members = List.of();
        /** Pet id (see pets) everyone who took part receives when the whole gang falls. */
        String pet;
        String arrive_text;
        String wipe_text;
        String escape_text;
        String description;
        List<SoundDef> arrive_sounds = List.of();
        List<SoundDef> chatter_sounds = List.of();
        List<SoundDef> wipe_sounds = List.of();

        private transient Set<String> biomeSet;

        int size() {
            int n = 0;
            for (Member m : members) n += Math.max(0, m.count);
            return n;
        }

        boolean allowsBiome(String key) {
            if (biomeSet == null) biomeSet = new HashSet<>(biomes == null ? List.of() : biomes);
            return biomeSet.isEmpty() || biomeSet.contains("*") || biomeSet.contains(key);
        }

        TextColor textColor() {
            return color(color);
        }
    }

    /** {"mob": id from mobs.json, "count": n, "role": "shown in the journal"}. */
    static final class Member {
        String mob;
        int count = 1;
        String role;
    }

    /** One pet kind. */
    static final class PetDef {
        /** Task88 companions survive damage and carry at most one cosmetic/utility perk. */
        boolean companion;
        String reward_event;
        double reward_chance;
        String source_text;
        String id;
        String name;
        String rig;
        String gang;
        String color = "#FFFFFF";
        /** Health in half-hearts. */
        double health = 7;
        /** Hitbox scale of the (invisible) base entity. */
        double hitbox = 0.6;
        /** Movement speed attribute of the base. */
        double speed = 0.3;
        String perk;
        String perk_text;
        JsonObject params = new JsonObject();
        String description;
        List<SoundDef> happy_sounds = List.of();
        List<SoundDef> hurt_sounds = List.of();
        List<SoundDef> death_sounds = List.of();
        List<SoundDef> ambient_sounds = List.of();

        double num(String key, double fallback) {
            return params != null && params.has(key) && params.get(key).isJsonPrimitive() ? params.get(key).getAsDouble() : fallback;
        }

        TextColor textColor() {
            return color(color);
        }
    }

    /** ["minecraft.sound.key", volume, pitch] in JSON. */
    static final class SoundDef {
        String key;
        float volume = 1f;
        float pitch = 1f;

        void play(Location at, SoundCategory cat) {
            if (key == null || at.getWorld() == null) return;
            float p = pitch * (0.94f + ThreadLocalRandom.current().nextFloat() * 0.12f);
            at.getWorld().playSound(at, key, cat, volume, p);
        }
    }

    static void play(List<SoundDef> sounds, Location at, SoundCategory cat) {
        if (sounds == null || sounds.isEmpty()) return;
        sounds.get(ThreadLocalRandom.current().nextInt(sounds.size())).play(at, cat);
    }

    GangDef gang(String id) {
        return id == null ? null : gangById.get(id);
    }

    PetDef pet(String id) {
        return id == null ? null : petById.get(id);
    }

    Map<String, GangDef> gangMap() {
        return gangById;
    }

    Map<String, PetDef> petMap() {
        return petById;
    }

    static TextColor color(String hex) {
        try {
            return TextColor.color(Integer.parseInt(hex.startsWith("#") ? hex.substring(1) : hex, 16));
        } catch (RuntimeException e) {
            return TextColor.color(0xC8C8C8);
        }
    }

    /** Copies the shipped file to the data folder if missing, then parses it. */
    static GangConfig load() throws IOException {
        Eventyr plugin = Eventyr.get();
        Path file = plugin.contentDir().resolve(FILE);
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            try (InputStream in = plugin.getResource("content/" + FILE)) {
                if (in == null) throw new IOException("content/" + FILE + " missing from the jar");
                Files.copy(in, file);
            }
        }
        GangConfig cfg;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            cfg = new com.google.gson.GsonBuilder().registerTypeAdapter(SoundDef.class, (com.google.gson.JsonDeserializer<SoundDef>) (json, t, c) -> {
                SoundDef s = new SoundDef();
                if (json.isJsonArray()) {
                    var a = json.getAsJsonArray();
                    s.key = a.get(0).getAsString();
                    if (a.size() > 1) s.volume = a.get(1).getAsFloat();
                    if (a.size() > 2) s.pitch = a.get(2).getAsFloat();
                } else if (json.isJsonPrimitive()) {
                    s.key = json.getAsString();
                }
                return s;
            }).create().fromJson(r, GangConfig.class);
        } catch (RuntimeException e) {
            throw new IOException(FILE + ": " + e.getMessage(), e);
        }
        if (cfg == null) throw new IOException(FILE + " is empty");
        cfg.index();
        return cfg;
    }

    private void index() {
        if (settings == null) settings = new Settings();
        Map<String, GangDef> g = new LinkedHashMap<>();
        for (GangDef d : gangs == null ? List.<GangDef>of() : gangs) {
            if (d == null || d.id == null || g.containsKey(d.id)) continue;
            if (d.name == null) d.name = d.id;
            if (d.members == null) d.members = List.of();
            g.put(d.id, d);
        }
        Map<String, PetDef> p = new LinkedHashMap<>();
        for (PetDef d : pets == null ? List.<PetDef>of() : pets) {
            if (d == null || d.id == null || p.containsKey(d.id)) continue;
            if (d.name == null) d.name = d.id;
            d.health = Math.max(1, Math.min(40, d.health));
            d.hitbox = Math.max(0.2, Math.min(1.5, d.hitbox));
            p.put(d.id, d);
        }
        gangById = g;
        petById = p;
    }
}
