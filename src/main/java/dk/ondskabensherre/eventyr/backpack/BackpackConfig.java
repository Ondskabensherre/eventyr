package dk.ondskabensherre.eventyr.backpack;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** content/backpacks.json: backpack tiers, upgrades and their recipes. Field names match the JSON. */
final class BackpackConfig {

    static final String FILE = "backpacks.json";
    /** Hard cap so a typo in the json cannot build a giant item. */
    static final int MAX_SLOTS = 540;

    int version;
    List<Tier> tiers = List.of();
    List<UpgradeDef> upgrades = List.of();

    private transient Map<String, Tier> tierById;
    private transient Map<String, UpgradeDef> upgradeById;

    static final class Tier {
        String id;
        String name;
        int slots = 9;
        String rarity = "common";
        int upgrade_slots = 1;
        String description;
        List<RecipeDef> recipes = List.of();
        /** Position in the tier list (0 = first), set on load. */
        transient int rank;
    }

    static final class UpgradeDef {
        String id;
        String name;
        String rarity = "uncommon";
        String description;
        Map<String, Double> params = Map.of();
        List<RecipeDef> recipes = List.of();

        double num(String key, double fallback) {
            Double v = params == null ? null : params.get(key);
            return v == null ? fallback : v;
        }
    }

    /** A shaped recipe; every key maps to one ref or a list of refs. */
    static final class RecipeDef {
        List<String> pattern = List.of();
        Map<String, JsonElement> key = Map.of();
    }

    Tier tier(String id) {
        return id == null ? null : tierById.get(id);
    }

    UpgradeDef upgrade(String id) {
        return id == null ? null : upgradeById.get(id);
    }

    /** Fallback for a backpack whose tier was removed from the json: it still opens with its stored size. */
    static Tier unknownTier(String id, int storedSlots) {
        Tier t = new Tier();
        t.id = id == null ? "unknown" : id;
        t.name = "Backpack";
        t.slots = Math.max(9, Math.min(MAX_SLOTS, ((storedSlots + 8) / 9) * 9));
        t.upgrade_slots = 0;
        t.rank = -1;
        return t;
    }

    /** A config with no tiers, used when the json is broken on first load. */
    static BackpackConfig empty() {
        BackpackConfig cfg = new BackpackConfig();
        cfg.index();
        return cfg;
    }

    /** Copies the shipped file to the data folder if missing, then parses it. */
    static BackpackConfig load() throws IOException {
        Eventyr plugin = Eventyr.get();
        Path file = plugin.contentDir().resolve(FILE);
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            try (InputStream in = plugin.getResource("content/" + FILE)) {
                if (in == null) throw new IOException("content/" + FILE + " missing from the jar");
                Files.copy(in, file);
            }
        }
        BackpackConfig cfg;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            cfg = new Gson().fromJson(r, BackpackConfig.class);
        } catch (RuntimeException e) {
            throw new IOException(FILE + ": " + e.getMessage(), e);
        }
        if (cfg == null) throw new IOException(FILE + " is empty");
        cfg.index();
        return cfg;
    }

    private void index() {
        tierById = new LinkedHashMap<>();
        upgradeById = new LinkedHashMap<>();
        List<Tier> ts = new ArrayList<>();
        for (Tier t : tiers == null ? List.<Tier>of() : tiers) {
            if (t == null || t.id == null || tierById.containsKey(t.id)) continue;
            t.slots = Math.max(1, Math.min(MAX_SLOTS, t.slots));
            t.upgrade_slots = Math.max(0, Math.min(SettingsMenu.LAST_UPGRADE - SettingsMenu.FIRST_UPGRADE + 1, t.upgrade_slots));
            if (t.name == null) t.name = t.id;
            if (t.recipes == null) t.recipes = List.of();
            t.rank = ts.size();
            ts.add(t);
            tierById.put(t.id, t);
        }
        tiers = ts;
        List<UpgradeDef> us = new ArrayList<>();
        for (UpgradeDef u : upgrades == null ? List.<UpgradeDef>of() : upgrades) {
            if (u == null || u.id == null || upgradeById.containsKey(u.id)) continue;
            if (u.name == null) u.name = u.id;
            if (u.recipes == null) u.recipes = List.of();
            us.add(u);
            upgradeById.put(u.id, u);
        }
        upgrades = us;
    }
}
