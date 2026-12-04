package dk.ondskabensherre.eventyr.title;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Title conditions, written as short strings so content can add titles too. Alternatives are joined with " or ".
 * <pre>
 *   stat:fish_caught:500             AdvancementModule counter (PDC stat_&lt;name&gt;) at least N
 *   unique:unique_bosses:3           size of an AdvancementModule set (PDC set_&lt;name&gt;); N may be "all" for
 *                                    unique_bosses / unique_worldbosses
 *   has:unique_fish:a|b              the set contains any of the keys
 *   count:kills_great_white|...:5    sum of plain PDC ints (eventyr:&lt;key&gt;); the bounty module keeps kills_&lt;mob&gt;
 *                                    and ores_&lt;ore&gt;
 *   list:waystones_known:15          number of comma-separated entries in a PDC string
 *   fishrarity:legendary|mythical    caught at least one fish of those rarities (unique_fish + fishing.json)
 *   colosseum:30                     best Colosseum wave
 *   rep:10 / bounties:1 / weekly:4   bounty reputation, bounties turned in, weekly big bounties turned in
 *   vanilla:MOB_KILLS:1000           a vanilla statistic
 *   first:&lt;boss&gt; / manual          never true here: granted by events or other modules
 * </pre>
 */
final class Conditions {

    private Conditions() {}

    /** Species id -> rarity from content/fishing.json; rebuilt by {@link #reload()}. */
    private static Map<String, String> fishRarity = Map.of();
    private static int bossCount, worldBossCount;

    static void reload() {
        Map<String, String> m = new HashMap<>();
        JsonElement f = Titles.read(Eventyr.get().contentDir().resolve("fishing.json"));
        if (f != null && f.isJsonObject() && f.getAsJsonObject().has("species")) {
            for (JsonElement s : f.getAsJsonObject().getAsJsonArray("species")) {
                JsonObject o = s.getAsJsonObject();
                if (o.has("id") && o.has("rarity")) m.put(o.get("id").getAsString(), o.get("rarity").getAsString());
            }
        }
        fishRarity = m;
        JsonElement b = Eventyr.get().content().raw("bosses");
        bossCount = releasedCount(b, false);
        JsonElement w = Titles.read(Eventyr.get().contentDir().resolve("worldbosses.json"));
        int n = 0;
        if (w != null && w.isJsonArray()) n = releasedCount(w, true);
        else if (w != null && w.isJsonObject()) {
            for (var en : w.getAsJsonObject().entrySet()) if (en.getValue().isJsonArray()) { n = releasedCount(en.getValue(), true); break; }
        }
        worldBossCount = n;
    }

    /** Holding unreleased bosses in reserve must not make existing completion titles unobtainable. */
    private static int releasedCount(JsonElement rows, boolean world) {
        if (rows == null || !rows.isJsonArray()) return 0;
        int count = 0;
        for (JsonElement row : rows.getAsJsonArray()) {
            var boss = row.getAsJsonObject();
            if (boss.has("id") && dk.ondskabensherre.eventyr.boss.BossReserve.enabled(boss.get("id").getAsString(),
                    !boss.has("enabled") || boss.get("enabled").getAsBoolean(), world)) count++;
        }
        return count;
    }

    static boolean test(Player p, String when) {
        if (when == null) return false;
        for (String alt : when.split("\\s+or\\s+")) {
            try {
                if (one(p, alt.trim())) return true;
            } catch (RuntimeException ignored) {
                // a typo in a content condition only makes that title unreachable
            }
        }
        return false;
    }

    private static boolean one(Player p, String c) {
        String[] a = c.split(":");
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        return switch (a[0]) {
            case "stat" -> num(pdc, "stat_" + a[1]) >= Integer.parseInt(a[2]);
            case "unique" -> set(pdc, a[1]).size() >= need(a[1], a[2]);
            case "has" -> {
                Set<String> s = set(pdc, a[1]);
                for (String k : a[2].split("\\|")) if (s.contains(k)) yield true;
                yield false;
            }
            case "count" -> {
                int sum = 0;
                for (String k : a[1].split("\\|")) sum += num(pdc, k);
                yield sum >= Integer.parseInt(a[2]);
            }
            case "list" -> {
                String raw = pdc.get(Keys.key(a[1]), PersistentDataType.STRING);
                int n = 0;
                if (raw != null) for (String x : raw.split("[,;]")) if (!x.isBlank()) n++;
                yield n >= Integer.parseInt(a[2]);
            }
            case "fishrarity" -> {
                Set<String> want = Set.of(a[1].split("\\|"));
                for (String sp : set(pdc, "unique_fish")) if (want.contains(fishRarity.get(sp))) yield true;
                yield false;
            }
            case "colosseum" -> colosseum(p) >= Integer.parseInt(a[1]);
            case "rep" -> num(pdc, "bounty_rep") >= Integer.parseInt(a[1]);
            case "bounties" -> num(pdc, "bounty_done") >= Integer.parseInt(a[1]);
            case "weekly" -> num(pdc, "bounty_weekly_done") >= Integer.parseInt(a[1]);
            case "vanilla" -> p.getStatistic(Statistic.valueOf(a[1])) >= Integer.parseInt(a[2]);
            default -> false;
        };
    }

    private static int need(String set, String n) {
        if (!"all".equals(n)) return Integer.parseInt(n);
        int all = "unique_worldbosses".equals(set) ? worldBossCount : bossCount;
        return all <= 0 ? Integer.MAX_VALUE : all;
    }

    private static int colosseum(Player p) {
        try {
            return dk.ondskabensherre.eventyr.colosseum.ColosseumModule.bestWave(p.getUniqueId());
        } catch (Throwable t) {               // module missing or not built
            return 0;
        }
    }

    static int num(PersistentDataContainer pdc, String key) {
        return pdc.getOrDefault(Keys.key(key), PersistentDataType.INTEGER, 0);
    }

    static Set<String> set(PersistentDataContainer pdc, String name) {
        String raw = pdc.getOrDefault(Keys.key("set_" + name), PersistentDataType.STRING, "");
        Set<String> out = new HashSet<>();
        for (String x : raw.split(",")) if (!x.isBlank()) out.add(x);
        return out;
    }
}
