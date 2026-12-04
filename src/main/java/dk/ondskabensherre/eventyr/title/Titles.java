package dk.ondskabensherre.eventyr.title;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.format.TextColor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The title list: the built-in titles below, one "First of the ..." title per boss and world boss (from content), the
 * optional "titles" array of content/bounties.json (adds or replaces by id) and titles other modules registered through
 * {@link TitleModule#register}. Rebuilt on enable and on every content reload.
 */
final class Titles {

    private Titles() {}

    private static TitleDef t(String id, String name, int rgb, String how, String when, String group) {
        return new TitleDef(id, name, TextColor.color(rgb), how, when, group, false);
    }

    /** Built-in titles. Conditions: see {@link Conditions}. */
    private static List<TitleDef> builtIn() {
        List<TitleDef> l = new ArrayList<>();
        // bounty board
        l.add(t("hired_hand", "Hired Hand", 0xC8C8C8, "Turn in your first bounty.", "bounties:1", "bounty"));
        l.add(t("bounty_hunter", "Bounty Hunter", 0x7FD17F, "Reach 10 bounty reputation.", "rep:10", "bounty"));
        l.add(t("tracker", "Tracker", 0x5FC8E0, "Reach 40 bounty reputation.", "rep:40", "bounty"));
        l.add(t("bounty_master", "Bounty Master", 0xC08CFF, "Reach 100 bounty reputation.", "rep:100", "bounty"));
        l.add(t("legend_of_the_board", "Legend of the Board", 0xFFC94A, "Reach 200 bounty reputation.", "rep:200", "bounty"));
        l.add(t("big_game_hunter", "Big Game Hunter", 0xFF9A3C, "Finish 4 weekly big bounties.", "weekly:4", "bounty"));
        // bosses
        l.add(t("bossbreaker", "Bossbreaker", 0xE05A5A, "Beat 3 different bosses.", "unique:unique_bosses:3", "boss"));
        l.add(t("slayer_of_legends", "Slayer of Legends", 0xFF4D6D, "Beat every boss at least once.", "unique:unique_bosses:all", "boss"));
        l.add(t("skyfall_victor", "Skyfall Victor", 0x8FD3FF, "Win a world boss fight.", "stat:worldboss_kills:1", "boss"));
        l.add(t("titan_hunter", "Titan Hunter", 0x6FA8FF, "Beat every world boss.", "unique:unique_worldbosses:all", "boss"));
        // hunting
        l.add(t("shark_hunter", "Shark Hunter", 0x4FA3C7, "Defeat 5 Great Whites, or reel in a shark.",
                "count:kills_great_white:5 or has:unique_fish:ironjaw_shark|tidebreaker_shark", "hunt"));
        l.add(t("goblin_bane", "Goblin Bane", 0x8FAE3A, "Defeat 50 Gutterfang goblins.",
                "count:kills_gutter_shanker|kills_gutter_lobber|kills_gutter_bruiser:50", "hunt"));
        l.add(t("frostbreaker", "Frostbreaker", 0xA9D8F0, "Defeat 30 creatures of the snow.",
                "count:kills_rimeback_yeti|kills_frostforged_ogre|kills_frostbitten_revenant|kills_rimebite_imp|kills_rime_hexer:30", "hunt"));
        l.add(t("inkbreaker", "Inkbreaker", 0x5A6FB0, "Defeat 3 Giant Squids.", "count:kills_giant_squid:3", "hunt"));
        l.add(t("sand_strider", "Sand Strider", 0xE0C080, "Defeat 25 creatures of the desert and badlands.",
                "count:kills_sandscour_mummy|kills_dune_stalker|kills_mesa_bonecaller|kills_sand_wyrm:25", "hunt"));
        l.add(t("beastbreaker", "Beastbreaker", 0xD07050, "Defeat 1000 monsters.", "vanilla:MOB_KILLS:1000", "hunt"));
        // fishing
        l.add(t("angler", "Angler", 0x7FC8E8, "Catch 100 fish.", "stat:fish_caught:100", "fishing"));
        l.add(t("deepwater_angler", "Deepwater Angler", 0x3F8FD0, "Catch 500 fish.", "stat:fish_caught:500", "fishing"));
        l.add(t("fish_scholar", "Fish Scholar", 0x9FE0D0, "Catch 30 different kinds of fish.", "unique:unique_fish:30", "fishing"));
        l.add(t("legend_catcher", "Legend Catcher", 0xFFB347, "Catch a legendary fish (or rarer).", "fishrarity:legendary|mythical|exotic", "fishing"));
        l.add(t("mythic_angler", "Mythic Angler", 0xE070FF, "Catch a mythical fish.", "fishrarity:mythical", "fishing"));
        // colosseum (same names as the Colosseum board)
        l.add(t("gladiator", "Gladiator", 0xC9A15A, "Reach wave 10 in the Colosseum.", "colosseum:10", "colosseum"));
        l.add(t("veteran", "Veteran", 0xD9D9D9, "Reach wave 20 in the Colosseum.", "colosseum:20", "colosseum"));
        l.add(t("colosseum_champion", "Colosseum Champion", 0xFFC94A, "Reach wave 30 in the Colosseum.", "colosseum:30", "colosseum"));
        l.add(t("grand_champion", "Grand Champion", 0xFF4D6D, "Reach wave 50 in the Colosseum.", "colosseum:50", "colosseum"));
        // exploring
        l.add(t("trailblazer", "Trailblazer", 0x9FD07F, "Find 10 different kinds of places.", "unique:unique_structures:10", "explore"));
        l.add(t("cartographer", "Cartographer", 0x6FBF8F, "Find 25 different kinds of places.", "unique:unique_structures:25", "explore"));
        l.add(t("wayfarer", "Wayfarer", 0x7FE3FF, "Unlock 15 waystones.", "list:waystones_known:15", "explore"));
        // crafts
        l.add(t("home_cook", "Home Cook", 0xF0B070, "Cook 25 meals.", "stat:meals_cooked:25", "craft"));
        l.add(t("hearth_master", "Hearth Master", 0xFF8A3C, "Cook 30 different recipes.", "unique:unique_recipes:30", "craft"));
        l.add(t("deep_delver", "Deep Delver", 0x7FE0FF, "Mine 50 diamond ores.", "count:ores_diamond:50", "craft"));
        l.add(t("ruby_seeker", "Ruby Seeker", 0xD0213A, "Mine 20 Blood Ruby ores.", "count:ores_blood_ruby:20", "craft"));
        l.add(t("stargazer", "Stargazer", 0xF3E9B0, "Mine 5 Star Ores.", "count:ores_star:5", "craft"));
        // other
        l.add(t("beast_friend", "Beast Friend", 0xA0D070, "Bond with 3 different pets.", "unique:unique_pets:3", "other"));
        l.add(t("death_dodger", "Death Dodger", 0xFFE070, "Be saved by 3 different totems.", "unique:unique_totems:3", "other"));
        l.add(t("well_dressed", "Well Dressed", 0xB0A0FF, "Wear 5 different full armor sets.", "unique:unique_set_bonuses:5", "other"));
        return l;
    }

    /** id -> display name of every boss and world boss, for the "First of the ..." titles. */
    static Map<String, String> bossNames() {
        Map<String, String> out = new LinkedHashMap<>();
        Eventyr plugin = Eventyr.get();
        collect(plugin.content().raw("bosses"), out);
        collect(read(plugin.contentDir().resolve("worldbosses.json")), out);
        return out;
    }

    private static void collect(JsonElement e, Map<String, String> out) {
        JsonArray arr = null;
        if (e != null && e.isJsonArray()) arr = e.getAsJsonArray();
        else if (e != null && e.isJsonObject()) {
            for (var en : e.getAsJsonObject().entrySet()) if (en.getValue().isJsonArray()) { arr = en.getValue().getAsJsonArray(); break; }
        }
        if (arr == null) return;
        for (JsonElement x : arr) {
            if (!x.isJsonObject()) continue;
            JsonObject o = x.getAsJsonObject();
            if (!o.has("id")) continue;
            String id = o.get("id").getAsString();
            out.put(id, o.has("name") ? o.get("name").getAsString() : id);
        }
    }

    static JsonElement read(Path f) {
        try {
            return Files.exists(f) ? JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Everything, in menu order. {@code extra} = titles registered by other modules. */
    static Map<String, TitleDef> build(Map<String, TitleDef> extra) {
        Map<String, TitleDef> all = new LinkedHashMap<>();
        for (TitleDef d : builtIn()) all.put(d.id(), d);
        bossNames().forEach((id, name) -> all.put("first_" + id, new TitleDef("first_" + id, "First of the " + name,
                TextColor.color(0xFFB347), "Be in the team that beats " + name + " first on this server.", "first:" + id, "first", false)));
        JsonElement cfg = read(Eventyr.get().contentDir().resolve("bounties.json"));
        if (cfg != null && cfg.isJsonObject() && cfg.getAsJsonObject().has("titles")) {
            for (JsonElement x : cfg.getAsJsonObject().getAsJsonArray("titles")) {
                try {
                    JsonObject o = x.getAsJsonObject();
                    String id = o.get("id").getAsString();
                    TextColor c = TextColor.fromHexString(o.has("color") ? o.get("color").getAsString() : "#FFFFFF");
                    all.put(id, new TitleDef(id, o.get("name").getAsString(), c == null ? TextColor.color(0xFFFFFF) : c,
                            o.has("how") ? o.get("how").getAsString() : "",
                            o.has("when") ? o.get("when").getAsString() : "manual",
                            o.has("group") ? o.get("group").getAsString() : "other",
                            o.has("secret") && o.get("secret").getAsBoolean()));
                } catch (RuntimeException ignored) {
                    // one broken entry must not hide the rest
                }
            }
        }
        all.putAll(extra);
        List<TitleDef> sorted = new ArrayList<>(all.values());
        sorted.sort((a, b) -> Integer.compare(a.groupIndex(), b.groupIndex()));
        Map<String, TitleDef> out = new LinkedHashMap<>();
        for (TitleDef d : sorted) out.put(d.id(), d);
        return out;
    }
}
