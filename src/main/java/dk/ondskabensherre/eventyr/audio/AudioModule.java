package dk.ondskabensherre.eventyr.audio;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Soundtrack, creature sounds and boss voices. The resource pack defines the events (sounds.json, built by
 * tools/audio/build_manifest.py): {@code eventyr:music.<track>}, {@code eventyr:mob.<id>.ambient|hurt|death},
 * {@code eventyr:boss.<id>.roar|hurt|death|windup} and {@code eventyr:voice.<boss>.<line>}.
 * <p>
 * Music: each player gets calm region music (day / night / caves / nether / end) with long silences between tracks;
 * boss fights and the Colosseum override it with looping fight tracks. Tracks are replayed by a timer using the
 * lengths in audio_lengths.json. Creature hooks play designed hurt / death sounds for every entity carrying
 * {@link Keys#MOB_ID} and a quiet ambient sound for custom mobs near players; their vanilla voice is silenced.
 * Boss lines come from content/dialogue.json (and the "dialogue" blocks of content/worldbosses.json).
 */
public final class AudioModule implements Module, Listener {

    private static final String WORLD_BOSS_PREFIX = "worldboss_";
    private static final String FALLBACK_FIGHT = "boss_generic";
    private static final int POLL = 20;
    private static final int TRACK_RADIUS = 32;
    private static final int STEP_PERIOD = 2;
    private static final double STEP_LENGTH = 1.6;

    private static AudioModule instance;

    private final Map<UUID, PlayerAudio> players = new HashMap<>();
    private final Map<String, Fight> fights = new HashMap<>();
    private final Map<UUID, Long> lastHurt = new HashMap<>();
    private final Map<UUID, Long> nextAmbient = new HashMap<>();
    private final Map<UUID, BukkitTask> subtitles = new HashMap<>();
    private final List<String> vanillaMusic = new ArrayList<>();

    private final Map<String, Double> musicLength = new HashMap<>();
    private final Map<String, Double> voiceLength = new HashMap<>();
    private final Set<String> events = new HashSet<>();
    private final Set<String> mobIds = new HashSet<>();
    private final Set<String> bossIds = new HashSet<>();
    private final Map<String, String> names = new HashMap<>();
    private final Map<String, TextColor> colors = new HashMap<>();
    private final Map<String, Map<String, String>> lines = new HashMap<>();
    private final Map<String, String> bossTrack = new HashMap<>();
    private int firstDelayMin = 12, firstDelayMax = 40, silenceMin = 100, silenceMax = 260, caveY = 0, bossRadius = 72;
    private boolean silenceVanilla = true;

    private final Map<UUID, LivingEntity> tracked = new HashMap<>();
    private final Map<UUID, double[]> stride = new HashMap<>();
    private final Set<String> heavyMobs = new HashSet<>();
    private final Set<String> metalMobs = new HashSet<>();

    private BukkitTask pollTask, stepTask;
    private long pollCount;

    // ------------------------------------------------------------------------------------------------ public API

    /** Plays a looping music track for one player ("stop" releases it and returns to the region music). */
    public static void music(Player p, String trackId) {
        AudioModule a = instance;
        if (a == null || p == null || trackId == null) return;
        PlayerAudio st = a.state(p);
        if (trackId.equals("stop")) {
            st.direct = null;
            a.release(p, st);
        } else if (a.musicLength.containsKey(trackId)) {
            st.direct = trackId;
            a.start(p, st, trackId, true);
        }
    }

    /**
     * Voices one line of a boss (or world boss) for everyone within {@code radius} and shows
     * "&lt;Boss name&gt;: &lt;line&gt;" as a subtitle in the action bar.
     */
    public static void dialogue(String bossId, String lineKey, Location at, double radius) {
        AudioModule a = instance;
        if (a == null || bossId == null || lineKey == null || at == null || at.getWorld() == null) return;
        a.say(bossId, lineKey, at, radius);
    }

    /** Plays a sound of a custom creature: kind is ambient / hurt / death for mobs and roar / hurt / death / windup for bosses. */
    public static void creature(LivingEntity e, String kind) {
        AudioModule a = instance;
        if (a == null || e == null || kind == null) return;
        a.playCreature(e, kind, 1.0f);
    }

    /** Starts or stops the fight music for everyone near {@code arena} (players who walk in later get it too). */
    public static void bossMusic(Location arena, String bossId, boolean on) {
        AudioModule a = instance;
        if (a == null || arena == null || arena.getWorld() == null || bossId == null) return;
        String key = bossId + "@" + arena.getWorld().getUID();
        if (!on) {
            Fight f = a.fights.remove(key);
            if (f != null) a.endFight(f);
            return;
        }
        String track = a.fightTrack(bossId);
        if (track == null) return;
        a.fights.put(key, new Fight(key, arena.clone(), track));
        a.poll();
    }

    // ------------------------------------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        instance = this;
        for (Sound s : Registry.SOUNDS) {
            String k = s.key().value();
            if (k.startsWith("music.")) vanillaMusic.add(s.key().asString());
        }
        loadTables();
        Eventyr plugin = Eventyr.get();
        pollTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.audio.AudioModule").runTaskTimer(plugin, this::poll, POLL, POLL);
        stepTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.audio.AudioModule").runTaskTimer(plugin, this::footsteps, STEP_PERIOD, STEP_PERIOD);
        for (Player p : Bukkit.getOnlinePlayers()) state(p);
    }

    @Override
    public void disable() {
        if (pollTask != null) pollTask.cancel();
        pollTask = null;
        if (stepTask != null) stepTask.cancel();
        stepTask = null;
        for (BukkitTask t : subtitles.values()) t.cancel();
        subtitles.clear();
        for (Map.Entry<UUID, PlayerAudio> e : players.entrySet()) {
            PlayerAudio st = e.getValue();
            if (st.end != null) st.end.cancel();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && st.current != null) p.stopSound("eventyr:music." + st.current, SoundCategory.MUSIC);
        }
        players.clear();
        fights.clear();
        lastHurt.clear();
        nextAmbient.clear();
        tracked.clear();
        stride.clear();
        vanillaMusic.clear();
        if (instance == this) instance = null;
    }

    @Override
    public void reload() {
        loadTables();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        PlayerAudio st = players.remove(e.getPlayer().getUniqueId());
        if (st != null && st.end != null) st.end.cancel();
        BukkitTask t = subtitles.remove(e.getPlayer().getUniqueId());
        if (t != null) t.cancel();
    }

    // ------------------------------------------------------------------------------------------------ data

    private void loadTables() {
        musicLength.clear();
        voiceLength.clear();
        events.clear();
        mobIds.clear();
        bossIds.clear();
        names.clear();
        colors.clear();
        lines.clear();
        bossTrack.clear();
        heavyMobs.clear();
        metalMobs.clear();
        JsonObject table = json("audio_lengths", true);
        if (table != null) {
            readDoubles(table.getAsJsonObject("music"), musicLength);
            readDoubles(table.getAsJsonObject("voice"), voiceLength);
            if (table.has("events")) for (JsonElement e : table.getAsJsonArray("events")) events.add(e.getAsString());
        } else {
            Eventyr.get().getLogger().warning("Audio: audio_lengths.json is missing; music and creature sounds are off");
        }
        for (JsonObject m : array(Eventyr.get().content().raw("mobs"))) {
            String id = m.get("id").getAsString();
            mobIds.add(id);
            double scale = m.has("scale") ? m.get("scale").getAsDouble() : 1.0;
            double health = m.has("health") ? m.get("health").getAsDouble() : 20.0;
            if (scale >= 1.4 || health >= 120) heavyMobs.add(id);
        }
        for (JsonObject b : array(Eventyr.get().content().raw("bosses"))) {
            String id = b.get("id").getAsString();
            bossIds.add(id);
            names.put(id, b.get("name").getAsString());
            colors.put(id, barColor(b.has("boss_bar_color") ? b.get("boss_bar_color").getAsString() : "RED"));
            // per-boss theme from bosses.json ("music": "eventyr:music.boss_<id>"); dialogue.json still wins, and a
            // track without a sound file (audio_lengths.json) falls back to the generic fight music
            if (b.has("music") && b.get("music").getAsString().startsWith("eventyr:music.")) {
                bossTrack.putIfAbsent(id, b.get("music").getAsString().substring("eventyr:music.".length()));
            }
        }
        JsonObject wb = json("worldbosses", false);
        if (wb != null && wb.has("bosses")) {
            for (JsonObject b : array(wb.get("bosses"))) {
                String id = b.get("id").getAsString();
                bossIds.add(id);
                names.put(id, b.get("name").getAsString());
                TextColor c = b.has("color") ? TextColor.fromHexString(b.get("color").getAsString()) : null;
                colors.put(id, c != null ? c : barColor(b.has("boss_bar_color") ? b.get("boss_bar_color").getAsString() : "GOLD"));
                if (b.has("dialogue") && b.get("dialogue").isJsonObject()) lines.put(id, strings(b.getAsJsonObject("dialogue")));
            }
        }
        JsonObject dialogue = json("dialogue", false);
        if (dialogue != null) {
            if (dialogue.has("bosses")) {
                for (Map.Entry<String, JsonElement> e : dialogue.getAsJsonObject("bosses").entrySet()) {
                    if (e.getValue().isJsonObject()) lines.put(e.getKey(), strings(e.getValue().getAsJsonObject()));
                }
            }
            if (dialogue.has("steps") && dialogue.getAsJsonObject("steps").has("metal")) {
                for (JsonElement e : dialogue.getAsJsonObject("steps").getAsJsonArray("metal")) metalMobs.add(e.getAsString());
            }
            if (dialogue.has("music")) bossTrack.putAll(strings(dialogue.getAsJsonObject("music")));
            if (dialogue.has("music_settings")) {
                JsonObject s = dialogue.getAsJsonObject("music_settings");
                int[] first = pair(s, "first_delay", firstDelayMin, firstDelayMax);
                int[] gap = pair(s, "silence", silenceMin, silenceMax);
                firstDelayMin = first[0];
                firstDelayMax = first[1];
                silenceMin = gap[0];
                silenceMax = gap[1];
                if (s.has("cave_y")) caveY = s.get("cave_y").getAsInt();
                if (s.has("boss_radius")) bossRadius = s.get("boss_radius").getAsInt();
                if (s.has("silence_vanilla_mobs")) silenceVanilla = s.get("silence_vanilla_mobs").getAsBoolean();
            }
        }
    }

    /** Reads a content file from the data folder (editable live) or, failing that, from the jar. */
    private JsonObject json(String name, boolean rootResource) {
        Eventyr plugin = Eventyr.get();
        try {
            Path file = rootResource ? null : plugin.contentDir().resolve(name + ".json");
            if (file != null && Files.exists(file)) {
                return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            try (InputStream in = plugin.getResource(rootResource ? name + ".json" : "content/" + name + ".json")) {
                if (in == null) return null;
                return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Audio: could not read " + name + ".json", e);
            return null;
        }
    }

    private static List<JsonObject> array(JsonElement e) {
        List<JsonObject> out = new ArrayList<>();
        if (e != null && e.isJsonArray()) for (JsonElement x : (JsonArray) e) if (x.isJsonObject()) out.add(x.getAsJsonObject());
        return out;
    }

    private static void readDoubles(JsonObject o, Map<String, Double> into) {
        if (o != null) for (Map.Entry<String, JsonElement> e : o.entrySet()) into.put(e.getKey(), e.getValue().getAsDouble());
    }

    private static Map<String, String> strings(JsonObject o) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isString()) out.put(e.getKey(), e.getValue().getAsString());
        }
        return out;
    }

    private static int[] pair(JsonObject o, String key, int a, int b) {
        if (!o.has(key) || !o.get(key).isJsonArray() || o.getAsJsonArray(key).size() < 2) return new int[]{a, b};
        JsonArray arr = o.getAsJsonArray(key);
        int lo = arr.get(0).getAsInt(), hi = arr.get(1).getAsInt();
        return new int[]{Math.min(lo, hi), Math.max(lo, hi)};
    }

    private static TextColor barColor(String name) {
        return switch (name.toUpperCase()) {
            case "PURPLE" -> NamedTextColor.LIGHT_PURPLE;
            case "PINK" -> NamedTextColor.RED;
            case "BLUE" -> NamedTextColor.AQUA;
            case "GREEN" -> NamedTextColor.GREEN;
            case "YELLOW" -> NamedTextColor.YELLOW;
            case "WHITE" -> NamedTextColor.WHITE;
            default -> NamedTextColor.GOLD;
        };
    }

    // ------------------------------------------------------------------------------------------------ music

    /** Per-player music state: the fight/Colosseum override and the region music timing. */
    private static final class PlayerAudio {
        String direct;          // Colosseum or other explicit override
        String fightKey;        // fight whose music this player hears
        String current;         // track playing now (ours)
        String last;            // last region track, to avoid immediate repeats
        World.Environment dim;
        long nextRegion;        // server tick when the next region track may start
        BukkitTask end;
    }

    private record Fight(String key, Location arena, String track) {}

    private PlayerAudio state(Player p) {
        return players.computeIfAbsent(p.getUniqueId(), id -> {
            PlayerAudio st = new PlayerAudio();
            st.dim = p.getWorld().getEnvironment();
            st.nextRegion = Bukkit.getCurrentTick() + 20L * rand(firstDelayMin, firstDelayMax);
            return st;
        });
    }

    private static int rand(int lo, int hi) {
        return hi <= lo ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
    }

    private String fightTrack(String bossId) {
        String id = bossId.startsWith(WORLD_BOSS_PREFIX) ? bossId.substring(WORLD_BOSS_PREFIX.length()) : bossId;
        if(java.util.Set.of("ender_dragon","keelwarden","cantor_of_absence").contains(id)&&musicLength.containsKey("boss_"+id))return "boss_"+id;
        String t = bossTrack.get(id);
        if (t != null && musicLength.containsKey(t)) return t;
        return musicLength.containsKey(FALLBACK_FIGHT) ? FALLBACK_FIGHT : null;
    }

    /** Starts a track; {@code fresh} first silences vanilla music and whatever of ours is still playing. */
    private void start(Player p, PlayerAudio st, String track, boolean fresh) {
        Double len = musicLength.get(track);
        if (len == null) return;
        if (st.end != null) st.end.cancel();
        if (fresh) p.stopSound(SoundCategory.MUSIC);
        p.playSound(p, "eventyr:music." + track, SoundCategory.MUSIC, 1f, 1f);
        st.current = track;
        long ticks = Math.max(20, (long) Math.floor(len * 20));
        UUID id = p.getUniqueId();
        st.end = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.audio.AudioModule").runTaskLater(Eventyr.get(), () -> trackEnded(id), ticks);
    }

    private void trackEnded(UUID id) {
        Player p = Bukkit.getPlayer(id);
        PlayerAudio st = players.get(id);
        if (p == null || st == null) return;
        String want = overrideOf(st);
        if (want != null) {
            start(p, st, want, false); // fight tracks are seamless loops: play again at once
            return;
        }
        st.current = null;
        st.end = null;
        st.nextRegion = Bukkit.getCurrentTick() + 20L * rand(silenceMin, silenceMax);
    }

    private String overrideOf(PlayerAudio st) {
        if (st.direct != null) return st.direct;
        if (st.fightKey != null) {
            Fight f = fights.get(st.fightKey);
            if (f != null) return f.track();
        }
        return null;
    }

    /** Stops our music for a player and schedules the region music again after a short pause. */
    private void release(Player p, PlayerAudio st) {
        if (st.end != null) st.end.cancel();
        st.end = null;
        if (st.current != null) p.stopSound("eventyr:music." + st.current, SoundCategory.MUSIC);
        st.current = null;
        st.nextRegion = Bukkit.getCurrentTick() + 20L * rand(firstDelayMin, firstDelayMax);
    }

    private void endFight(Fight f) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerAudio st = players.get(p.getUniqueId());
            if (st != null && f.key().equals(st.fightKey)) {
                st.fightKey = null;
                if (st.direct == null) release(p, st);
            }
        }
    }

    private void poll() {
        pollCount++;
        long now = Bukkit.getCurrentTick();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerAudio st = state(p);
            updateFight(p, st);
            if (overrideOf(st) == null) regionMusic(p, st, now);
            else if (st.current == null) start(p, st, overrideOf(st), true);
        }
        if (silenceVanilla && pollCount % 10 == 0 && !vanillaMusic.isEmpty()) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                PlayerAudio st = players.get(p.getUniqueId());
                if (st == null || st.current == null) continue; // only while one of our tracks is playing
                for (String k : vanillaMusic) p.stopSound(k, SoundCategory.MUSIC);
            }
        }
        scanNearby();
        if (pollCount % 2 == 0) ambient(now);
        if (pollCount % 30 == 0) prune();
    }

    private void updateFight(Player p, PlayerAudio st) {
        String found = null;
        Location at = p.getLocation();
        double r2 = (double) bossRadius * bossRadius;
        for (Fight f : fights.values()) {
            if (f.arena().getWorld() == at.getWorld() && f.arena().distanceSquared(at) <= r2) {
                found = f.key();
                break;
            }
        }
        if (Objects.equals(found, st.fightKey)) return;
        st.fightKey = found;
        if (st.direct != null) return;
        if (found != null) start(p, st, fights.get(found).track(), true);
        else release(p, st);
    }

    private void regionMusic(Player p, PlayerAudio st, long now) {
        World.Environment dim = p.getWorld().getEnvironment();
        if (dim != st.dim) { // new dimension: the old track does not belong there
            st.dim = dim;
            release(p, st);
            return;
        }
        if (st.current != null || now < st.nextRegion) return;
        String track = pick(regionTracks(p), st.last);
        if (track == null) {
            st.nextRegion = now + 20L * rand(silenceMin, silenceMax);
            return;
        }
        st.last = track;
        start(p, st, track, true);
    }

    private List<String> regionTracks(Player p) {
        Location l = p.getLocation();
        List<String> want = switch (p.getWorld().getEnvironment()) {
            case NETHER -> List.of("nether");
            case THE_END -> {
                String region="region_"+dk.ondskabensherre.eventyr.end.EndRegions.IDS[dk.ondskabensherre.eventyr.end.EndRegions.region(l.getBlockX(),l.getBlockZ())];
                yield dk.ondskabensherre.eventyr.end.EndRegions.outer(l.getBlockX(),l.getBlockZ())&&musicLength.containsKey(region)?List.of(region):List.of("end","boss_final");
            }
            default -> {
                boolean underground = l.getY() < caveY || (l.getY() < 48 && l.getBlock().getLightFromSky() == 0);
                if (underground) yield List.of("caves");
                yield List.of("explore_day", "explore_day_2");   // night tracks had a loud buzz (owner, 2026-11-02): calm day music all day
            }
        };
        List<String> have = new ArrayList<>();
        for (String t : want) if (musicLength.containsKey(t)) have.add(t);
        return have;
    }

    private static String pick(List<String> options, String avoid) {
        if (options.isEmpty()) return null;
        List<String> pool = new ArrayList<>(options);
        if (pool.size() > 1) pool.remove(avoid);
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    // ------------------------------------------------------------------------------------------------ creatures

    private static String mobKey(Entity e) {
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        return id != null && id.startsWith(WORLD_BOSS_PREFIX) ? id.substring(WORLD_BOSS_PREFIX.length()) : id;
    }

    private void playCreature(LivingEntity e, String kind, float volume) {
        String id = mobKey(e);
        if (id == null) return;
        String event;
        float vol = volume;
        if (bossIds.contains(id)) {
            String k = kind.equals("ambient") ? "roar" : kind.equals("attack") ? "windup" : kind;
            event = "boss." + id + "." + k;
            vol *= k.equals("hurt") ? 1.0f : 1.4f;
        } else if (mobIds.contains(id)) {
            String k = kind.equals("roar") || kind.equals("windup") || kind.equals("attack") ? "ambient" : kind;
            event = "mob." + id + "." + k;
            vol *= k.equals("ambient") ? 0.9f : 1.15f;
        } else {
            goblin(e, id, kind, vol);
            return;
        }
        if (!events.contains(event)) return;
        float pitch = 0.94f + ThreadLocalRandom.current().nextFloat() * 0.12f;
        e.getWorld().playSound(e.getLocation(), "eventyr:" + event, SoundCategory.HOSTILE, vol, pitch);
    }

    private boolean hasVoice(String id) {
        return isGoblin(id) || events.contains("boss." + id + ".hurt") || events.contains("mob." + id + ".hurt");
    }

    /** Goblins are zombies underneath; without their own recordings they cackle in a high piglin voice instead of groaning. */
    private static boolean isGoblin(String id) {
        return id.startsWith("gutter_") || id.contains("goblin");
    }

    private static void goblin(LivingEntity e, String id, String kind, float vol) {
        if (!isGoblin(id)) return;
        org.bukkit.Sound s = switch (kind) {
            case "hurt" -> org.bukkit.Sound.ENTITY_PIGLIN_HURT;
            case "death" -> org.bukkit.Sound.ENTITY_PIGLIN_DEATH;
            case "roar", "windup", "attack" -> org.bukkit.Sound.ENTITY_PIGLIN_ANGRY;
            default -> org.bukkit.Sound.ENTITY_PIGLIN_AMBIENT;
        };
        float pitch = 1.45f + ThreadLocalRandom.current().nextFloat() * 0.25f;
        e.getWorld().playSound(e.getLocation(), s, SoundCategory.HOSTILE, vol * 0.8f, pitch);
    }

    @EventHandler
    public void onAdd(EntityAddToWorldEvent e) {
        if (!silenceVanilla || !(e.getEntity() instanceof LivingEntity le)) return;
        String id = mobKey(le);
        if (id != null && hasVoice(id)) le.setSilent(true); // our ambient / hurt / death replace the vanilla voice
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity le) || le instanceof Player || e.getFinalDamage() <= 0.01) return;
        String id = mobKey(le);
        if (id == null) return;
        if (le.getHealth() - e.getFinalDamage() <= 0) return; // the death sound plays instead
        long now = Bukkit.getCurrentTick();
        Long last = lastHurt.get(le.getUniqueId());
        if (last != null && now - last < (bossIds.contains(id) ? 14 : 7)) return;
        lastHurt.put(le.getUniqueId(), now);
        playCreature(le, "hurt", 1.0f);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (le instanceof Player || mobKey(le) == null) return;
        lastHurt.remove(le.getUniqueId());
        nextAmbient.remove(le.getUniqueId());
        playCreature(le, "death", 1.0f);
    }

    /** Custom mobs within reach of a player, refreshed once a second; ambient sounds and footsteps work from this list. */
    private void scanNearby() {
        tracked.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (Entity en : p.getNearbyEntities(TRACK_RADIUS, TRACK_RADIUS / 2.0, TRACK_RADIUS)) {
                if (en instanceof LivingEntity le && !le.isDead() && !(le instanceof Player)) {
                    String id = mobKey(le);
                    if (id != null && (mobIds.contains(id) || bossIds.contains(id))) tracked.put(le.getUniqueId(), le);
                }
            }
        }
        stride.keySet().retainAll(tracked.keySet());
    }

    /** A quiet idle sound from every custom mob near a player, each on its own 4-8 s timer. */
    private void ambient(long now) {
        int budget = 6;
        for (LivingEntity le : tracked.values()) {
            if (!mobIds.contains(mobKey(le))) continue;
            Long due = nextAmbient.get(le.getUniqueId());
            if (due == null) {
                nextAmbient.put(le.getUniqueId(), now + rand(40, 160));
            } else if (now >= due && budget > 0 && nearPlayer(le, 22)) {
                budget--;
                nextAmbient.put(le.getUniqueId(), now + rand(80, 160));
                playCreature(le, "ambient", 1.0f);
            }
        }
    }

    private static boolean nearPlayer(Entity e, double r) {
        for (Player p : e.getWorld().getPlayers()) if (p.getLocation().distanceSquared(e.getLocation()) <= r * r) return true;
        return false;
    }

    // ------------------------------------------------------------------------------------------------ footsteps

    /**
     * Custom mobs are silenced (their vanilla voice would clash with ours), which also removes their footsteps, so they
     * are played here: the step sound of the block underfoot every {@value #STEP_LENGTH} blocks walked. Bosses and
     * heavy mobs stomp (lower, louder, with a dull thud); robots and sentinels clank.
     */
    private void footsteps() {
        if (tracked.isEmpty()) return;
        int budget = 8;
        for (LivingEntity le : tracked.values()) {
            if (budget <= 0) break;
            if (!le.isValid() || !le.isSilent()) continue;
            Location l = le.getLocation();
            double[] st = stride.get(le.getUniqueId());
            if (st == null) {
                stride.put(le.getUniqueId(), new double[]{l.getX(), l.getZ(), 0});
                continue;
            }
            double moved = Math.hypot(l.getX() - st[0], l.getZ() - st[1]);
            st[0] = l.getX();
            st[1] = l.getZ();
            if (moved > 3) { // teleport or knockback burst
                st[2] = 0;
                continue;
            }
            if (!le.isOnGround() || le.isInWater() || le.isInsideVehicle()) continue;
            String id = mobKey(le);
            boolean boss = bossIds.contains(id);
            boolean heavy = boss || heavyMobs.contains(id);
            st[2] += moved;
            double length = STEP_LENGTH * (heavy ? (boss ? 1.9 : 1.4) : 1.0) * Math.max(0.6, Math.min(2.0, scaleOf(le) * 0.6 + 0.4));
            if (st[2] < length) continue;
            st[2] = 0;
            budget--;
            step(l, heavy, boss, metalMobs.contains(id));
        }
    }

    private static double scaleOf(LivingEntity le) {
        AttributeInstance a = le.getAttribute(Attribute.SCALE);
        return a == null ? 1.0 : a.getValue();
    }

    private void step(Location l, boolean heavy, boolean boss, boolean metal) {
        World w = l.getWorld();
        float jitter = 0.94f + ThreadLocalRandom.current().nextFloat() * 0.12f;
        if (metal) {
            w.playSound(l, Sound.BLOCK_METAL_STEP, SoundCategory.HOSTILE, heavy ? 0.9f : 0.45f, (heavy ? 0.6f : 1.15f) * jitter);
            if (heavy) w.playSound(l, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.HOSTILE, boss ? 0.55f : 0.35f, 0.5f * jitter);
            return;
        }
        Block under = l.clone().subtract(0, 0.2, 0).getBlock();
        if (under.isEmpty() || under.isLiquid()) return;
        BlockData data = under.getBlockData();
        Sound stepSound = data.getSoundGroup().getStepSound();
        if (!heavy) {
            w.playSound(l, stepSound, SoundCategory.HOSTILE, 0.35f, jitter);
            return;
        }
        w.playSound(l, stepSound, SoundCategory.HOSTILE, boss ? 1.2f : 0.8f, (boss ? 0.55f : 0.7f) * jitter);
        w.playSound(l, data.getSoundGroup().getBreakSound(), SoundCategory.HOSTILE, boss ? 0.45f : 0.25f, 0.5f * jitter);
    }

    private void prune() {
        nextAmbient.keySet().removeIf(id -> {
            Entity en = Bukkit.getEntity(id);
            return en == null || en.isDead();
        });
        lastHurt.keySet().removeIf(id -> Bukkit.getEntity(id) == null);
    }

    // ------------------------------------------------------------------------------------------------ dialogue

    private void say(String bossId, String key, Location at, double radius) {
        String id = bossId.startsWith(WORLD_BOSS_PREFIX) ? bossId.substring(WORLD_BOSS_PREFIX.length()) : bossId;
        String text = lines.getOrDefault(id, Map.of()).get(key);
        String event = "voice." + id + "." + key;
        boolean voiced = events.contains(event) || voiceLength.containsKey(id + "." + key);
        if (text == null && !voiced) return;
        double seconds = voiceLength.getOrDefault(id + "." + key, 3.0);
        Component sub = text == null ? null : Component.text(names.getOrDefault(id, id) + ": ", colors.getOrDefault(id, NamedTextColor.GOLD), TextDecoration.BOLD)
                .append(Component.text(text, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
        double r = radius <= 0 ? 48 : radius;
        for (Player p : at.getWorld().getNearbyPlayers(at, r)) {
            if (voiced) {
                if (p.getLocation().distanceSquared(at) > 40 * 40) {
                    p.playSound(p, "eventyr:" + event, SoundCategory.VOICE, 0.7f, 1f); // far away: heard, not located
                } else {
                    p.playSound(at, "eventyr:" + event, SoundCategory.VOICE, 1.2f, 1f);
                }
            }
            if (sub != null) subtitle(p, sub, seconds);
        }
    }

    /** Action-bar text lasts about 2.5 s on the client, so it is refreshed while the line is still being spoken. */
    private void subtitle(Player p, Component text, double seconds) {
        BukkitTask old = subtitles.remove(p.getUniqueId());
        if (old != null) old.cancel();
        ActionBar.message(p, text, 45);
        int repeats = (int) Math.floor((seconds + 0.5) / 2.0);
        if (repeats <= 0) return;
        UUID id = p.getUniqueId();
        int[] left = {repeats};
        BukkitTask[] self = new BukkitTask[1];
        self[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.audio.AudioModule").runTaskTimer(Eventyr.get(), () -> {
            Player q = Bukkit.getPlayer(id);
            if (q == null || left[0]-- <= 0) {
                self[0].cancel();
                subtitles.remove(id, self[0]);
                return;
            }
            ActionBar.message(q, text, 45);
        }, 40, 40);
        subtitles.put(id, self[0]);
    }
}
