package dk.ondskabensherre.eventyr.title;

import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Player titles. Earned from bounties, boss kills, server firsts, fishing, Colosseum waves and collection stats
 * (conditions in {@link Conditions}, checked on events and every 30 s), picked in /titles and worn as a small coloured
 * prefix in chat, in the tab list and above the head (a TextDisplay riding the player; no scoreboard teams). Owned titles
 * and the worn one live in the player's PDC; server firsts and grants for offline players in plugins/Eventyr/titles.yml.
 * A new title is announced once, to everyone.
 *
 * <p>Public API for other modules (all null-safe when this module is not running):
 * <pre>
 *   TitleModule.register("kraken_tamer", "Kraken Tamer", "#4FA3C7", "Beat the Kraken.");  // in your enable()
 *   TitleModule.grant(player, "kraken_tamer");      // true if it was new (announced)
 *   TitleModule.grant(uuid, "kraken_tamer");        // offline players get it on their next join
 *   TitleModule.has(player, "kraken_tamer");  TitleModule.check(player);  TitleModule.prefix(player);
 * </pre>
 */
public final class TitleModule implements Module, Listener {

    static final NamespacedKey OWNED = Keys.key("titles");
    /** Id of the worn title. */
    static final NamespacedKey WORN = Keys.key("title_id");
    /** Display name of the worn title as plain text (read by the stats exporter); absent when none is worn. */
    public static final NamespacedKey TITLE_TEXT = Keys.key("title");
    /** Byte 1 = the player switched the head display off (chat and tab list still show the title). */
    static final NamespacedKey NO_HEAD = Keys.key("title_no_head");
    private static final double FIRST_RADIUS = 64;

    /** Titles other modules registered (kept across a content reload, rebuilt by them on a code reload). */
    private static final Map<String, TitleDef> EXTERNAL = new ConcurrentHashMap<>();

    private volatile Map<String, TitleDef> defs = Map.of();
    /** Chat prefix per online player; read on the async chat thread. */
    final Map<UUID, Component> prefixes = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> firsts = new LinkedHashMap<>();
    private final Map<String, Set<String>> pending = new LinkedHashMap<>();
    private boolean importedStats;
    private File file;
    private BukkitTask task;
    private Overhead overhead;

    public static TitleModule get() {
        return Eventyr.get().module(TitleModule.class);
    }

    @Override
    public void enable() {
        file = new File(Eventyr.get().getDataFolder(), "titles.yml");
        load();
        rebuild();
        importStatsFirsts();
        overhead = new Overhead(this);
        overhead.start();
        for (Player p : Bukkit.getOnlinePlayers()) joined(p);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.title.TitleModule").runTaskTimer(Eventyr.get(), () -> {
            for (Player p : Bukkit.getOnlinePlayers()) evaluate(p);
        }, 20L * 30, 20L * 30);
        registerCommands();
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        if (overhead != null) overhead.stop();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playerListName(null);
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof TitleMenu) p.closeInventory();
        }
        prefixes.clear();
        save();
    }

    @Override
    public void reload() {
        rebuild();
    }

    private void rebuild() {
        Conditions.reload();
        defs = Titles.build(EXTERNAL);
    }

    Map<String, TitleDef> defs() {
        return defs;
    }

    // ------------------------------------------------------------------ static API

    /** Adds a title from another module (call it in your enable()). {@code color} is "#RRGGBB". */
    public static void register(String id, String name, String color, String how) {
        TextColor c = color == null ? null : TextColor.fromHexString(color);
        EXTERNAL.put(id, new TitleDef(id, name, c == null ? TextColor.color(0xFFFFFF) : c, how == null ? "" : how, "manual", "other", false));
        TitleModule m = get();
        if (m != null) m.rebuild();
    }

    /** Gives {@code p} the title (announced to everyone once). False if unknown, already owned or the module is off. */
    public static boolean grant(Player p, String id) {
        TitleModule m = get();
        return m != null && p != null && m.give(p, id, true);
    }

    /** Like {@link #grant(Player, String)}, but an offline player receives it on the next join. */
    public static void grant(UUID player, String id) {
        TitleModule m = get();
        if (m == null || player == null) return;
        Player p = Bukkit.getPlayer(player);
        if (p != null) m.give(p, id, true);
        else {
            m.pending.computeIfAbsent(player.toString(), k -> new LinkedHashSet<>()).add(id);
            m.save();
        }
    }

    /** Takes a title away again (the trophy hall's weekly crowns); it comes off if worn. False if not owned. */
    public static boolean revoke(Player p, String id) {
        TitleModule m = get();
        if (m == null || p == null) return false;
        Set<String> own = owned(p);
        if (!own.remove(id)) return false;
        p.getPersistentDataContainer().set(OWNED, PersistentDataType.STRING, String.join(",", own));
        if (id.equals(worn(p))) m.wear(p, null);
        return true;
    }

    public static boolean has(Player p, String id) {
        return owned(p).contains(id);
    }

    /** Re-checks every automatic title for {@code p} now (call after changing a stat a title watches). */
    public static void check(Player p) {
        TitleModule m = get();
        if (m != null && p != null) m.evaluate(p);
    }

    /** The worn title as a coloured "[Name] " prefix, or empty. */
    public static Component prefix(Player p) {
        TitleModule m = get();
        Component c = m == null || p == null ? null : m.prefixes.get(p.getUniqueId());
        return c == null ? Component.empty() : c;
    }

    /** Opens the /titles menu. */
    public static void open(Player p) {
        TitleModule m = get();
        if (m != null) new TitleMenu(m, p, 0).open();
    }

    // ------------------------------------------------------------------ owning and wearing

    static Set<String> owned(Player p) {
        String raw = p.getPersistentDataContainer().getOrDefault(OWNED, PersistentDataType.STRING, "");
        Set<String> out = new LinkedHashSet<>();
        for (String s : raw.split(",")) if (!s.isBlank()) out.add(s);
        return out;
    }

    static String worn(Player p) {
        return p.getPersistentDataContainer().get(WORN, PersistentDataType.STRING);
    }

    private boolean give(Player p, String id, boolean announce) {
        TitleDef d = defs.get(id);
        if (d == null) return false;
        Set<String> own = owned(p);
        if (!own.add(id)) return false;
        p.getPersistentDataContainer().set(OWNED, PersistentDataType.STRING, String.join(",", own));
        if (announce) announce(p, d);
        if (worn(p) == null) wear(p, id);      // the first title goes on by itself
        return true;
    }

    private void announce(Player p, TitleDef d) {
        Bukkit.broadcast(Component.text("✦ ", NamedTextColor.GOLD)
                .append(Component.text(p.getName(), NamedTextColor.WHITE))
                .append(Component.text(" earned the title ", NamedTextColor.GRAY))
                .append(Component.text(d.name(), d.color()))
                .append(Component.text("!", NamedTextColor.GRAY)));
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text(d.name(), d.color()),
                Component.text("New title! Wear it with /titles", NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
    }

    /** Puts on {@code id} (null = no title) and refreshes chat, tab list and the head display. */
    void wear(Player p, String id) {
        if (id == null || !owned(p).contains(id) || !defs.containsKey(id)) p.getPersistentDataContainer().remove(WORN);
        else p.getPersistentDataContainer().set(WORN, PersistentDataType.STRING, id);
        refresh(p);
    }

    /** Shown title of {@code p}, or null. */
    TitleDef shown(Player p) {
        String id = worn(p);
        return id == null ? null : defs.get(id);
    }

    /** The worn title's display name as plain text, or null (for the stats exporter and other modules). */
    public static String title(Player p) {
        return p == null ? null : p.getPersistentDataContainer().get(TITLE_TEXT, PersistentDataType.STRING);
    }

    void refresh(Player p) {
        TitleDef d = shown(p);
        if (d == null) p.getPersistentDataContainer().remove(TITLE_TEXT);
        else p.getPersistentDataContainer().set(TITLE_TEXT, PersistentDataType.STRING, d.name());
        if (d == null) {
            prefixes.remove(p.getUniqueId());
            p.playerListName(null);
        } else {
            Component pre = Component.text("[" + d.name() + "] ", d.color());
            prefixes.put(p.getUniqueId(), pre);
            p.playerListName(pre.append(Component.text(p.getName(), NamedTextColor.WHITE)));
        }
        if (overhead != null) overhead.refresh(p);
    }

    /** Grants every automatic title {@code p} now qualifies for; several at once (old progress) are summed up. */
    void evaluate(Player p) {
        List<TitleDef> fresh = new ArrayList<>();
        Set<String> own = owned(p);
        for (TitleDef d : defs.values()) {
            if (own.contains(d.id()) || d.when() == null || d.when().startsWith("first:") || "manual".equals(d.when())) continue;
            if (Conditions.test(p, d.when())) fresh.add(d);
        }
        if (fresh.isEmpty()) return;
        if (fresh.size() <= 2) {
            for (TitleDef d : fresh) give(p, d.id(), true);
            return;
        }
        for (TitleDef d : fresh) give(p, d.id(), false);
        p.sendMessage(Component.text("✦ You earned " + fresh.size() + " titles for what you already did: ", NamedTextColor.GOLD)
                .append(Component.join(net.kyori.adventure.text.JoinConfiguration.commas(true),
                        fresh.stream().map(d -> (Component) Component.text(d.name(), d.color())).toList()))
                .append(Component.text(". Pick one with /titles.", NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
    }

    // ------------------------------------------------------------------ events

    private void joined(Player p) {
        Set<String> waiting = pending.remove(p.getUniqueId().toString());
        if (waiting != null) {
            for (String id : waiting) give(p, id, true);
            save();
        }
        refresh(p);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.title.TitleModule").runTaskLater(Eventyr.get(), () -> { if (p.isOnline()) evaluate(p); }, 60L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        joined(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        prefixes.remove(e.getPlayer().getUniqueId());
        if (overhead != null) overhead.drop(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof TitleMenu m) m.click(e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof TitleMenu) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Component pre = prefixes.get(e.getPlayer().getUniqueId());
        if (pre == null) return;
        ChatRenderer inner = e.renderer();
        e.renderer((source, name, message, viewer) -> pre.append(inner.render(source, name, message, viewer)));
    }

    /** "First of the ...": the whole team that beats a boss first on this server (everyone within 64 blocks). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBossDeath(EntityDeathEvent e) {
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) return;
        var pdc = e.getEntity().getPersistentDataContainer();
        String boss = pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) ? pdc.get(Keys.MOB_ID, PersistentDataType.STRING)
                : pdc.get(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY, PersistentDataType.STRING);
        if (boss == null || firsts.containsKey(boss) || !defs.containsKey("first_" + boss)) return;
        Set<String> team = new LinkedHashSet<>();
        for (Entity x : e.getEntity().getNearbyEntities(FIRST_RADIUS, FIRST_RADIUS, FIRST_RADIUS)) {
            if (x instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) team.add(p.getUniqueId().toString());
        }
        Player killer = e.getEntity().getKiller();
        if (killer != null && killer.getGameMode() != GameMode.CREATIVE) team.add(killer.getUniqueId().toString());
        if (team.isEmpty()) return;
        firsts.put(boss, team);
        save();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.title.TitleModule").runTask(Eventyr.get(), () -> {
            for (String id : team) grant(UUID.fromString(id), "first_" + boss);
        });
    }

    /** The leaderboard's "Hall of Firsts" (stats.json) predates titles: its holders get their title too, once. */
    private void importStatsFirsts() {
        if (importedStats) return;
        importedStats = true;
        JsonElement stats = Titles.read(Eventyr.get().getDataPath().resolve("stats.json"));
        if (stats != null && stats.isJsonObject() && stats.getAsJsonObject().has("firsts")) {
            for (var en : stats.getAsJsonObject().getAsJsonObject("firsts").entrySet()) {
                String boss = en.getKey();
                if (firsts.containsKey(boss) || !en.getValue().isJsonObject() || !en.getValue().getAsJsonObject().has("uuid")) continue;
                String uuid = en.getValue().getAsJsonObject().get("uuid").getAsString();
                firsts.put(boss, new LinkedHashSet<>(Set.of(uuid)));
                try {
                    grant(UUID.fromString(uuid), "first_" + boss);
                } catch (IllegalArgumentException ignored) {
                    // a hand-edited stats.json
                }
            }
        }
        save();
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        var admin = (java.util.function.Predicate<io.papermc.paper.command.brigadier.CommandSourceStack>) s -> s.getSender().hasPermission("eventyr.admin");
        CommandHub.register(Commands.literal("titles")
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) open(p);
                    return 1;
                })
                .then(Commands.literal("off").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) {
                        wear(p, null);
                        p.sendMessage(Component.text("You wear no title now.", NamedTextColor.GRAY));
                    }
                    return 1;
                }))
                .then(Commands.literal("wear").then(Commands.argument("title", StringArgumentType.word())
                        .suggests((c, b) -> {
                            if (c.getSource().getSender() instanceof Player p) owned(p).forEach(b::suggest);
                            return b.buildFuture();
                        })
                        .executes(ctx -> {
                            if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                            String id = StringArgumentType.getString(ctx, "title");
                            if (!owned(p).contains(id)) {
                                p.sendMessage(Component.text("You have not earned that title yet.", NamedTextColor.RED));
                                return 0;
                            }
                            wear(p, id);
                            return 1;
                        })))
                .then(Commands.literal("grant").requires(admin)
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("title", StringArgumentType.word())
                                        .suggests((c, b) -> { defs.keySet().forEach(b::suggest); return b.buildFuture(); })
                                        .executes(ctx -> {
                                            Player t = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
                                            String id = StringArgumentType.getString(ctx, "title");
                                            boolean ok = t != null && give(t, id, true);
                                            ctx.getSource().getSender().sendMessage(Component.text(ok ? "Granted." : "Not granted (offline, unknown title or already owned).",
                                                    ok ? NamedTextColor.GREEN : NamedTextColor.RED));
                                            return 1;
                                        }))))
                .then(Commands.literal("revoke").requires(admin)
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("title", StringArgumentType.word())
                                        .executes(ctx -> {
                                            Player t = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
                                            String id = StringArgumentType.getString(ctx, "title");
                                            if (t == null) return 0;
                                            Set<String> own = owned(t);
                                            boolean had = own.remove(id);
                                            t.getPersistentDataContainer().set(OWNED, PersistentDataType.STRING, String.join(",", own));
                                            if (id.equals(worn(t))) wear(t, null);
                                            ctx.getSource().getSender().sendMessage(Component.text(had ? "Removed. (An automatic title comes back if they still qualify.)"
                                                    : "They did not have it.", NamedTextColor.YELLOW));
                                            return 1;
                                        })))), "Pick the title shown before your name");
    }

    // ------------------------------------------------------------------ storage

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        firsts.clear();
        pending.clear();
        ConfigurationSection f = y.getConfigurationSection("firsts");
        if (f != null) for (String k : f.getKeys(false)) firsts.put(k, new LinkedHashSet<>(f.getStringList(k)));
        ConfigurationSection pe = y.getConfigurationSection("pending");
        if (pe != null) for (String k : pe.getKeys(false)) pending.put(k, new LinkedHashSet<>(pe.getStringList(k)));
        importedStats = y.getBoolean("imported_stats", false);
    }

    private void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        firsts.forEach((k, v) -> y.set("firsts." + k, new ArrayList<>(v)));
        pending.forEach((k, v) -> y.set("pending." + k, new ArrayList<>(v)));
        y.set("imported_stats", importedStats);
        try {
            y.save(file);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save titles.yml", e);
        }
    }

    /** For the menu: who holds each server first ("" when nobody yet). */
    Set<String> firstHolders(String boss) {
        return firsts.getOrDefault(boss, new HashSet<>());
    }

    static Component plain(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }
}
