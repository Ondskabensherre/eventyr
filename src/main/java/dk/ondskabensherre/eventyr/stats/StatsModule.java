package dk.ondskabensherre.eventyr.stats;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Leaderboard numbers for the wiki. Every minute while someone is online it snapshots each online player's numbers
 * (bosses beaten, fish, meals, places found, quests, mob kills, play time, artifacts, Colosseum best wave), keeps the
 * last snapshot of everyone who was ever online in plugins/Eventyr/stats.json (so offline players stay on the board),
 * and, when config stats.url and stats.key are set, posts the whole board to the wiki's stats function in the
 * background. Also records who beat each boss first ("Hall of Firsts"), which bosses each player has beaten, an optional
 * title (PDC eventyr:title or a title module found by reflection), and the structures players have DISCOVERED (centre
 * rounded to 10 blocks, who found it) for the wiki's map. Only names, skins, numbers and entered structures leave the
 * server: no player positions, no deaths, no teams, no undiscovered structures. /stats shows your own numbers;
 * admins: /stats push.
 */
public final class StatsModule implements Module, Listener {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final long PUSH_TICKS = 20L * 60;

    private final Map<String, JsonObject> players = new LinkedHashMap<>();
    private final Map<String, JsonObject> firsts = new LinkedHashMap<>();
    private HttpClient http;
    private StatsWriter writer;
    private BukkitTask task;
    private volatile boolean pushing;
    private volatile long lastPushOk;
    private volatile String lastError = "";

    @Override
    public void enable() {
        load();
        writer = new StatsWriter(file(), Eventyr.get().getLogger(), GSON);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.stats.StatsModule").runTaskTimer(Eventyr.get(), this::tick, 20L * 30, PUSH_TICKS);
        CommandHub.register(Commands.literal("stats")
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) show(p);
                    return 1;
                })
                .then(Commands.literal("push").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            tick();
                            ctx.getSource().getSender().sendMessage(Component.text(status(), NamedTextColor.GOLD));
                            return 1;
                        }))
                .then(Commands.literal("firsts").executes(ctx -> { firsts(ctx.getSource().getSender()); return 1; })
                        .then(Commands.literal("reset").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                                .then(Commands.argument("boss", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((c, b) -> { firsts.keySet().forEach(b::suggest); return b.buildFuture(); })
                                        .executes(ctx -> {
                                            String id = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "boss");
                                            boolean had = firsts.remove(id) != null;
                                            writer.flush(snapshotForDisk());
                                            ctx.getSource().getSender().sendMessage(Component.text(had ? "First kill of " + id + " cleared."
                                                    : "Nobody holds the first kill of " + id + ".", NamedTextColor.YELLOW));
                                            return 1;
                                        })))), "Your leaderboard numbers (also on the wiki)");
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) snapshot(p);
        writer.close(snapshotForDisk());
        if (http != null) http.shutdownNow();   // a code reload makes a new client
    }

    /** Copies of every player's last snapshot (online or not), for the trophy hall's first fill. */
    public static java.util.List<JsonObject> snapshots() {
        StatsModule m = Eventyr.get().module(StatsModule.class);
        return m == null ? java.util.List.of() : m.players.values().stream().map(JsonObject::deepCopy).toList();
    }

    /** Copies of the Hall of Firsts (boss id -> {boss, player, uuid, skin, at}). */
    public static Map<String, JsonObject> firstsView() {
        StatsModule m = Eventyr.get().module(StatsModule.class);
        Map<String, JsonObject> out = new LinkedHashMap<>();
        if (m != null) m.firsts.forEach((k, v) -> out.put(k, v.deepCopy()));
        return out;
    }

    // ------------------------------------------------------------------ numbers

    /** Stat key -> wiki label. The wiki builds one board per key, highest first. */
    public static final Map<String, String> BOARDS = new LinkedHashMap<>();
    static {
        BOARDS.put("bosses", "Bosses beaten");
        BOARDS.put("worldbosses", "World boss wins");
        BOARDS.put("colosseum", "Colosseum best wave");
        BOARDS.put("mob_kills", "Monsters defeated");
        BOARDS.put("places", "Places discovered");
        BOARDS.put("quests", "Quests finished");
        BOARDS.put("fish", "Fish caught");
        BOARDS.put("fish_kinds", "Kinds of fish");
        BOARDS.put("meals", "Meals cooked");
        BOARDS.put("artifact_power", "Artifact power");
        BOARDS.put("hours", "Hours played");
    }

    private void snapshot(Player p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.getName());
        o.addProperty("uuid", p.getUniqueId().toString());
        o.addProperty("skin", skin(p));
        o.addProperty("seen", System.currentTimeMillis());
        o.addProperty("online", p.isOnline());
        JsonObject s = new JsonObject();
        s.addProperty("bosses", unique(p, "unique_bosses"));
        s.addProperty("worldbosses", stat(p, "worldboss_kills"));
        s.addProperty("colosseum", colosseumBest(p));
        s.addProperty("mob_kills", p.getStatistic(Statistic.MOB_KILLS));
        s.addProperty("places", unique(p, "unique_structures") + unique(p, "unique_discoveries"));
        s.addProperty("quests", unique(p, "unique_quests"));
        s.addProperty("fish", stat(p, "fish_caught"));
        s.addProperty("fish_kinds", unique(p, "unique_fish"));
        s.addProperty("meals", stat(p, "meals_cooked"));
        s.addProperty("artifact_power", artifactPower(p));
        s.addProperty("hours", Math.round(p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 72_000.0 * 10) / 10.0);
        o.add("stats", s);
        JsonArray beaten = new JsonArray();                 // boss ids; the wiki turns them into names and links
        for (String id : set(p, "unique_bosses")) beaten.add(id);
        o.add("beaten", beaten);
        String title = title(p);
        if (!title.isEmpty()) o.addProperty("title", title);
        players.put(p.getUniqueId().toString(), o);
        collectPlaces(p);
    }

    private static java.util.List<String> set(Player p, String name) {
        String raw = p.getPersistentDataContainer().getOrDefault(Keys.key("set_" + name), PersistentDataType.STRING, "");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String x : raw.split(",")) if (!x.isBlank()) out.add(x.trim());
        return out;
    }

    // ------------------------------------------------------------------ titles (optional)

    private static final org.bukkit.NamespacedKey TITLE_KEY = Keys.key("title");
    /** A title lookup found by reflection, so this module works with or without a title module. */
    private java.util.function.Function<Player, Object> titleFn;
    private boolean titleSearched;

    /**
     * The player's chosen title, or "". Reads the PDC string eventyr:title first; otherwise looks once for a
     * title module (dk.ondskabensherre.eventyr.title.TitleModule or similar) with a title(Player)/titleOf(Player)/current(Player)
     * method returning a String or a Component. Anything going wrong just means "no title".
     */
    private String title(Player p) {
        try {
            String t = p.getPersistentDataContainer().get(TITLE_KEY, PersistentDataType.STRING);
            if (t == null || t.isBlank()) {
                if (!titleSearched) { titleSearched = true; titleFn = findTitleFn(); }
                Object v = titleFn == null ? null : titleFn.apply(p);
                t = v instanceof Component c ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c)
                        : v == null ? null : v.toString();
            }
            if (t == null) return "";
            t = t.replaceAll("(?i)[§&][0-9a-fk-orx]", "").replaceAll("[\\p{Cntrl}]", "").trim();
            return t.length() > 40 ? t.substring(0, 40) : t;
        } catch (Throwable e) {
            return "";
        }
    }

    private static java.util.function.Function<Player, Object> findTitleFn() {
        for (String cn : new String[]{"dk.ondskabensherre.eventyr.title.TitleModule", "dk.ondskabensherre.eventyr.titles.TitleModule",
                "dk.ondskabensherre.eventyr.title.Titles", "dk.ondskabensherre.eventyr.titles.Titles"}) {
            Class<?> c;
            try { c = Class.forName(cn, true, StatsModule.class.getClassLoader()); } catch (Throwable e) { continue; }
            for (String mn : new String[]{"title", "titleOf", "current", "activeTitle", "get"}) {
                java.lang.reflect.Method m;
                try { m = c.getMethod(mn, Player.class); } catch (Throwable e) { continue; }
                if (m.getReturnType() != String.class && !Component.class.isAssignableFrom(m.getReturnType())) continue;
                final java.lang.reflect.Method fm = m;
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    return pl -> { try { return fm.invoke(null, pl); } catch (Throwable e) { return null; } };
                }
                if (Module.class.isAssignableFrom(c)) {
                    @SuppressWarnings("unchecked") Class<? extends Module> mc = (Class<? extends Module>) c;
                    return pl -> {
                        try {
                            Object inst = Eventyr.get().module(mc);
                            return inst == null ? null : fm.invoke(inst, pl);
                        } catch (Throwable e) { return null; }
                    };
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ discovered places (for the wiki map)

    /** "world:x:z" of a placement center -> {id, name, dim, x, z, by, at, first}. Only places a player has entered. */
    private final Map<String, JsonObject> places = new LinkedHashMap<>();
    /** Players whose older discoveries (made before this list existed) were already recorded, without a "first" claim. */
    private final java.util.Set<String> placesSeeded = new java.util.HashSet<>();
    private static final org.bukkit.NamespacedKey FOUND_KEY = Keys.key("structures_found");
    /** Placement keys that no longer exist (structure removed), so they are not looked up every minute. */
    private final java.util.Set<String> gonePlaces = new java.util.HashSet<>();

    /**
     * Records every structure this player has stepped into (StructureModule keeps their placement keys in the PDC
     * string eventyr:structures_found). Only structure centres leave the server, rounded to 10 blocks; never where a
     * player stands, and never a structure nobody has entered.
     */
    private void collectPlaces(Player p) {
        String raw = p.getPersistentDataContainer().get(FOUND_KEY, PersistentDataType.STRING);
        String uid = p.getUniqueId().toString();
        boolean seeded = placesSeeded.contains(uid);
        if (raw == null || raw.isBlank()) { placesSeeded.add(uid); return; }
        java.util.List<String> fresh = new java.util.ArrayList<>();
        for (String k : raw.split(";")) {
            String[] parts = k.split(":");                // world:x:y:z
            if (parts.length != 4) continue;
            String key = parts[0] + ":" + parts[1] + ":" + parts[3];
            if (!places.containsKey(key) && !gonePlaces.contains(key)) fresh.add(key);
        }
        if (fresh.isEmpty()) { placesSeeded.add(uid); return; }
        try {
            dk.ondskabensherre.eventyr.structure.StructureModule sm = dk.ondskabensherre.eventyr.structure.StructureModule.get();
            if (sm == null) return;
            Map<String, Map.Entry<String, org.bukkit.Location>> byKey = new java.util.HashMap<>();
            for (Map.Entry<String, org.bukkit.Location> e : sm.allPlaced()) {
                org.bukkit.Location l = e.getValue();
                byKey.put(l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockZ(), e);
            }
            for (String key : fresh) {
                Map.Entry<String, org.bukkit.Location> e = byKey.get(key);
                if (e == null) { gonePlaces.add(key); continue; }
                org.bukkit.Location l = e.getValue();
                String dim = switch (l.getWorld().getEnvironment()) {
                    case NETHER -> "nether";
                    case THE_END -> "end";
                    default -> "overworld";
                };
                JsonObject o = new JsonObject();
                o.addProperty("id", e.getKey());
                o.addProperty("name", sm.name(e.getKey()));
                o.addProperty("dim", dim);
                o.addProperty("x", Math.round(l.getBlockX() / 10.0) * 10);
                o.addProperty("z", Math.round(l.getBlockZ() / 10.0) * 10);
                o.addProperty("by", p.getName());
                o.addProperty("at", System.currentTimeMillis());
                o.addProperty("first", seeded);
                places.put(key, o);
            }
            placesSeeded.add(uid);
        } catch (Throwable t) {                       // structure module missing or mid-reload: try again next minute
            Eventyr.get().getLogger().log(Level.FINE, "stats: could not read structure placements", t);
        }
    }

    private static int stat(Player p, String name) {
        return p.getPersistentDataContainer().getOrDefault(Keys.key("stat_" + name), PersistentDataType.INTEGER, 0);
    }

    private static int unique(Player p, String name) {
        String raw = p.getPersistentDataContainer().getOrDefault(Keys.key("set_" + name), PersistentDataType.STRING, "");
        if (raw.isEmpty()) return 0;
        int n = 0;
        for (String x : raw.split(",")) if (!x.isBlank()) n++;
        return n;
    }

    /** Sum of the levels of everything worn in the nine artifact slots (a level 5 ring counts 5). */
    private static int artifactPower(Player p) {
        int sum = 0;
        for (ItemStack s : ArtifactModule.worn(p)) sum += ArtifactModule.level(s);
        return sum;
    }

    private static int colosseumBest(Player p) {
        try {
            return dk.ondskabensherre.eventyr.colosseum.ColosseumModule.bestWave(p.getUniqueId());
        } catch (Throwable t) {               // module missing or not built: the board just shows 0
            return 0;
        }
    }

    /** The player's skin texture URL (textures.minecraft.net); the wiki crops the face out of it. */
    private static String skin(Player p) {
        try {
            PlayerTextures t = p.getPlayerProfile().getTextures();
            return t.getSkin() == null ? "" : t.getSkin().toString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ hall of firsts

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBossDeath(EntityDeathEvent e) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e.getEntity())) return;
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        var pdc = e.getEntity().getPersistentDataContainer();
        String boss = pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) ? pdc.get(Keys.MOB_ID, PersistentDataType.STRING)
                : pdc.get(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY, PersistentDataType.STRING);
        if (boss == null || firsts.containsKey(boss) || killer.getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        String name = e.getEntity().customName() != null
                ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.getEntity().customName())
                : boss;
        JsonObject f = new JsonObject();
        f.addProperty("boss", name);
        f.addProperty("player", killer.getName());
        f.addProperty("uuid", killer.getUniqueId().toString());
        f.addProperty("skin", skin(killer));
        f.addProperty("at", System.currentTimeMillis());
        firsts.put(boss, f);
        writer.flush(snapshotForDisk());
    }

    // ------------------------------------------------------------------ pushing

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        snapshot(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        snapshot(e.getPlayer());
        players.get(e.getPlayer().getUniqueId().toString()).addProperty("online", false);
        save();
        push();                                // the board shows them offline right away
    }

    private void tick() {
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        for (Player p : Bukkit.getOnlinePlayers()) snapshot(p);
        save();
        push();
    }

    private JsonObject board() {
        JsonObject b = new JsonObject();
        b.addProperty("updated", System.currentTimeMillis());
        JsonObject labels = new JsonObject();
        BOARDS.forEach(labels::addProperty);
        b.add("boards", labels);
        JsonArray ps = new JsonArray();
        for (JsonObject o : players.values()) {
            JsonObject c = o.deepCopy();
            c.addProperty("online", Bukkit.getPlayer(UUID.fromString(o.get("uuid").getAsString())) != null);
            ps.add(c);
        }
        b.add("players", ps);
        JsonArray fs = new JsonArray();
        firsts.values().forEach(fs::add);
        b.add("firsts", fs);
        JsonArray pl = new JsonArray();
        places.values().forEach(pl::add);
        b.add("places", pl);
        if (!Bukkit.getWorlds().isEmpty()) {          // the overworld spawn, so the wiki map can mark it
            org.bukkit.Location sp = Bukkit.getWorlds().get(0).getSpawnLocation();
            JsonObject spawn = new JsonObject();
            spawn.addProperty("x", sp.getBlockX());
            spawn.addProperty("z", sp.getBlockZ());
            b.add("spawn", spawn);
        }
        return b;
    }

    /** Posts the board to config stats.url with the stats.key header, off the main thread. No url/key: does nothing. */
    private void push() {
        String url = Eventyr.get().getConfig().getString("stats.url", "");
        String key = Eventyr.get().getConfig().getString("stats.key", "");
        if (url.isBlank() || key.isBlank() || pushing) return;
        String body = GSON.toJson(board());
        HttpRequest req;
        try {
            req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json").header("X-Eventyr-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        } catch (IllegalArgumentException ex) {     // a typo in stats.url must not stop uploads for good
            lastError = "Bad stats.url: " + ex.getMessage();
            return;
        }
        pushing = true;
        // Most servers have no wiki endpoint. Construct its HTTP client only when it is actually used.
        if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).whenComplete((r, err) -> {
            pushing = false;
            if (err != null) lastError = err.getClass().getSimpleName() + ": " + err.getMessage();
            else if (r.statusCode() / 100 != 2) lastError = "HTTP " + r.statusCode();
            else { lastPushOk = System.currentTimeMillis(); lastError = ""; }
        });
    }

    private String status() {
        String url = Eventyr.get().getConfig().getString("stats.url", "");
        if (url.isBlank()) return "Stats: saved locally in stats.json (" + players.size() + " players). Set stats.url and stats.key in config.yml to send them to the wiki.";
        return "Stats: " + players.size() + " players. Last upload " + (lastPushOk == 0 ? "never" : (System.currentTimeMillis() - lastPushOk) / 1000 + " s ago")
                + (lastError.isEmpty() ? "." : ". Last error: " + lastError);
    }

    private void firsts(org.bukkit.command.CommandSender s) {
        if (firsts.isEmpty()) { s.sendMessage(Component.text("No boss has been beaten yet. Be the first!", NamedTextColor.GRAY)); return; }
        s.sendMessage(Component.text("Hall of Firsts:", NamedTextColor.GOLD));
        firsts.values().forEach(f -> s.sendMessage(Component.text("  " + f.get("boss").getAsString() + ": ", NamedTextColor.GRAY)
                .append(Component.text(f.get("player").getAsString(), NamedTextColor.WHITE))));
    }

    private void show(Player p) {
        p.sendMessage(Component.text(String.format(java.util.Locale.ROOT, "Ward: %.2f%% magic & ability protection", 100 * dk.ondskabensherre.eventyr.forge.ArmorStats.ward(p)), NamedTextColor.AQUA));
        snapshot(p);
        JsonObject s = players.get(p.getUniqueId().toString()).getAsJsonObject("stats");
        p.sendMessage(Component.text("Your numbers (the wiki shows everyone's):", NamedTextColor.GOLD));
        BOARDS.forEach((k, label) -> p.sendMessage(Component.text("  " + label + ": ", NamedTextColor.GRAY)
                .append(Component.text(s.get(k).getAsString(), NamedTextColor.WHITE))));
        String url = Eventyr.get().getConfig().getString("stats.url", "");
        int api = url.indexOf("/api/stats");
        if (api > 0) {                               // the wiki lives next to its stats function
            String page = url.substring(0, api) + "/#player/" + p.getName();
            p.sendMessage(Component.text("Your profile on the wiki (click)", NamedTextColor.GOLD)
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(page)));
        }
    }

    // ------------------------------------------------------------------ storage

    private Path file() {
        return Eventyr.get().getDataPath().resolve("stats.json");
    }

    private void load() {
        players.clear();
        firsts.clear();
        places.clear();
        placesSeeded.clear();
        gonePlaces.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            if (root.has("players")) root.getAsJsonObject("players").entrySet().forEach(e -> players.put(e.getKey(), e.getValue().getAsJsonObject()));
            if (root.has("firsts")) root.getAsJsonObject("firsts").entrySet().forEach(e -> firsts.put(e.getKey(), e.getValue().getAsJsonObject()));
            if (root.has("places")) root.getAsJsonObject("places").entrySet().forEach(e -> places.put(e.getKey(), e.getValue().getAsJsonObject()));
            if (root.has("places_seeded")) root.getAsJsonArray("places_seeded").forEach(e -> placesSeeded.add(e.getAsString()));
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "stats.json could not be read; starting a fresh board", e);
        }
    }

    private void save() {
        writer.submit(snapshotForDisk());
    }

    private JsonObject snapshotForDisk() {
        JsonObject root = new JsonObject();
        JsonObject ps = new JsonObject();
        players.forEach(ps::add);
        JsonObject fs = new JsonObject();
        firsts.forEach(fs::add);
        root.add("players", ps);
        root.add("firsts", fs);
        JsonObject pl = new JsonObject();
        places.forEach(pl::add);
        root.add("places", pl);
        JsonArray seeded = new JsonArray();
        placesSeeded.forEach(seeded::add);
        root.add("places_seeded", seeded);
        // Main-thread mutable maps never cross to the writer; JSON formatting and disk IO do.
        return root.deepCopy();
    }
}
