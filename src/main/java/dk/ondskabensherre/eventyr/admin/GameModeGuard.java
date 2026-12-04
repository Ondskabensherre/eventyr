package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Players listed under access.limited_gamemode (BusyDuckling932) are op only for the F3+F4 game mode switcher. They may
 * switch themselves between survival, adventure and spectator (never creative, unless access.limited_creative), /give
 * themselves plain Minecraft items (see {@link #giveRefusal}) and use every normal player command. Other vanilla op commands (tp, kill, summon, ...) are
 * blocked by {@link #DENIED} and Eventyr admin commands by a permission override on join. Only the owner is a full op.
 */
public final class GameModeGuard implements Module, Listener {

    private static final Set<String> CREATIVE_ARGS = Set.of("creative", "c", "1");

    /** /gmlimit add|remove|list [player]: change access.limited_gamemode live (saved to config.yml, no restart). */
    @Override
    public void enable() {
        dk.ondskabensherre.eventyr.CommandHub.register(io.papermc.paper.command.brigadier.Commands.literal("gmlimit")
                .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                .then(io.papermc.paper.command.brigadier.Commands.literal("list").executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(net.kyori.adventure.text.Component.text("Limited (no creative): "
                            + Eventyr.get().getConfig().getStringList("access.limited_gamemode")));
                    return 1;
                }))
                .then(io.papermc.paper.command.brigadier.Commands.literal("add").then(io.papermc.paper.command.brigadier.Commands
                        .argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> edit(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), true))))
                .then(io.papermc.paper.command.brigadier.Commands.literal("remove").then(io.papermc.paper.command.brigadier.Commands
                        .argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> edit(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), false)))),
                "Allow or block creative for a limited player (admin)");
        // owner 2026-11-04: "gamemode changer but not give command, creative is fine, no commands over the average person"
        dk.ondskabensherre.eventyr.CommandHub.register(io.papermc.paper.command.brigadier.Commands.literal("gmonly")
                .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                .then(io.papermc.paper.command.brigadier.Commands.literal("list").executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(net.kyori.adventure.text.Component.text("Game mode only: "
                            + Eventyr.get().getConfig().getStringList("access.gamemode_only")));
                    return 1;
                }))
                .then(io.papermc.paper.command.brigadier.Commands.literal("add").then(io.papermc.paper.command.brigadier.Commands
                        .argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> gmOnly(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), true))))
                .then(io.papermc.paper.command.brigadier.Commands.literal("remove").then(io.papermc.paper.command.brigadier.Commands
                        .argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> gmOnly(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), false)))),
                "Give a player only the game mode switcher (admin)");
        startWatch();
    }

    private static int edit(org.bukkit.command.CommandSender s, String name, boolean add) {
        List<String> names = new java.util.ArrayList<>(Eventyr.get().getConfig().getStringList("access.limited_gamemode"));
        names.removeIf(n -> n.equalsIgnoreCase(name));
        if (add) names.add(name);
        Eventyr.get().getConfig().set("access.limited_gamemode", names);
        Eventyr.get().saveConfig();
        s.sendMessage(net.kyori.adventure.text.Component.text(add ? name + " is limited: no creative, no tp, /give only plain Minecraft items to themselves."
                        : name + " is no longer limited: they may use creative (e.g. /gamemode creative " + name + ").",
                net.kyori.adventure.text.format.NamedTextColor.GREEN));
        return 1;
    }

    private static int gmOnly(org.bukkit.command.CommandSender s, String name, boolean add) {
        List<String> names = new java.util.ArrayList<>(Eventyr.get().getConfig().getStringList("access.gamemode_only"));
        names.removeIf(n -> n.equalsIgnoreCase(name));
        if (add) names.add(name);
        Eventyr.get().getConfig().set("access.gamemode_only", names);
        Eventyr.get().saveConfig();
        org.bukkit.OfflinePlayer op = org.bukkit.Bukkit.getOfflinePlayer(name);
        op.setOp(add);   // op is what gives the F3+F4 switcher; every other op command is blocked below
        Player online = op.getPlayer();
        if (online != null) { applyGmOnly(online); online.updateCommands(); }
        s.sendMessage(net.kyori.adventure.text.Component.text(add ? name + " may now change game mode (creative too), and nothing else above a normal player."
                : name + " no longer has the game mode switcher (de-opped).", net.kyori.adventure.text.format.NamedTextColor.GREEN));
        return 1;
    }

    private static boolean gmOnly(Player p) {
        for (String n : Eventyr.get().getConfig().getStringList("access.gamemode_only")) if ((n.equalsIgnoreCase(p.getName()) || n.equalsIgnoreCase(p.getUniqueId().toString()))) return true;
        return false;
    }

    private static final java.util.Map<java.util.UUID, org.bukkit.permissions.PermissionAttachment> attachments = new java.util.HashMap<>();
    private static org.bukkit.permissions.PermissionAttachment attachment(Player p) {
        return attachments.computeIfAbsent(p.getUniqueId(), id -> p.addAttachment(Eventyr.get()));
    }
    private static void applyGmOnly(Player p) {
        var a = attachment(p);
        a.setPermission("minecraft.command.gamemode", true);
        a.setPermission("minecraft.command.give", false);
        a.setPermission("eventyr.admin", false);
    }
    public static void refreshAll() {
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) refresh(p);
    }
    private static void refresh(Player p) {
        var old = attachments.remove(p.getUniqueId());
        if (old != null) p.removeAttachment(old);
        if (Eventyr.get().getConfig().getStringList("access.admins").stream().anyMatch(n -> (n.equalsIgnoreCase(p.getName()) || n.equalsIgnoreCase(p.getUniqueId().toString()))))
            attachment(p).setPermission("eventyr.admin", true);
        if (gmOnly(p)) applyGmOnly(p);
        if (Eventyr.get().getConfig().getStringList("access.limited_gamemode").stream().anyMatch(n -> (n.equalsIgnoreCase(p.getName()) || n.equalsIgnoreCase(p.getUniqueId().toString())))) {
            var a = attachment(p);
            a.setPermission("minecraft.command.gamemode", true);
            a.setPermission("minecraft.command.give", true);
            a.setPermission("eventyr.admin", false);
        }
        p.updateCommands();
    }
    @EventHandler public void leave(org.bukkit.event.player.PlayerQuitEvent e) {
        var old = attachments.remove(e.getPlayer().getUniqueId());
        if (old != null) e.getPlayer().removeAttachment(old);
    }

    /** Vanilla commands every normal player has; a game-mode-only player gets these plus /gamemode, nothing more. */
    private static final Set<String> NORMAL = Set.of("gamemode", "help", "list", "me", "msg", "tell", "w", "teammsg", "tm",
            "trigger", "random");

    /** access.limited_creative: false keeps creative blocked (owner 2026-11-03: "don't change anything for him rn"). */
    private static boolean creativeAllowed() {
        return Eventyr.get().getConfig().getBoolean("access.limited_creative", false);
    }

    private boolean limited(Player p) {
        List<String> names = Eventyr.get().getConfig().getStringList("access.limited_gamemode");
        for (String n : names) if ((n.equalsIgnoreCase(p.getName()) || n.equalsIgnoreCase(p.getUniqueId().toString()))) return true;
        return false;
    }

    /** Players under access.admins always get every Eventyr admin command, even before ops.json is set up. */
    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        refresh(e.getPlayer());
    }

    /** Safety net (owner 2026-11-03: "if he goes creative, instant out 1 sec after"): checked every second. */
    private org.bukkit.scheduler.BukkitTask watch;

    @Override
    public void disable() {
        if (watch != null) watch.cancel();
        watch = null;
        for (var a : attachments.values()) a.remove();
        attachments.clear();
    }

    private void startWatch() {
        if (watch != null) return;
        watch = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.admin.GameModeGuard").runTaskTimer(Eventyr.get(), () -> {
            for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
                if (!creativeAllowed() && p.getGameMode() == GameMode.CREATIVE && limited(p)) {
                    p.setGameMode(GameMode.SURVIVAL);
                    p.sendActionBar(net.kyori.adventure.text.Component.text("Creative is not allowed for you.",
                            net.kyori.adventure.text.format.NamedTextColor.RED));
                }
            }
        }, 20L, 20L);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChange(PlayerGameModeChangeEvent e) {
        if (!creativeAllowed() && e.getNewGameMode() == GameMode.CREATIVE && limited(e.getPlayer())) e.setCancelled(true);
    }

    /**
     * Vanilla commands a limited player may NOT run: the server-admin ones above op level 2 (owner 2026-11-03: "just
     * make him level 2, just not eventyr commands"). Everything else at level 2 works; Eventyr admin commands are
     * switched off on join, creative is always blocked.
     */
    private static final Set<String> DENIED = Set.of("op", "deop", "ban", "ban-ip", "banlist", "pardon", "pardon-ip", "kick",
            "whitelist", "stop", "save-all", "save-on", "save-off", "reload", "debug", "perf", "jfr", "publish",
            "setidletimeout", "transfer", "tick", "datapack", "function", "forceload");

    private static boolean vanilla(String label) {
        var map = org.bukkit.Bukkit.getCommandMap();
        var c = map.getCommand(label);
        return c != null && c == map.getKnownCommands().get("minecraft:" + label);
    }

    /** Admin-only blocks and items a limited player may never give themselves. */
    private static final Set<String> NO_GIVE = Set.of("command_block", "chain_command_block", "repeating_command_block",
            "command_block_minecart", "structure_block", "structure_void", "jigsaw", "barrier", "light", "debug_stick",
            "knowledge_book", "spawner", "trial_spawner", "vault", "bedrock", "end_portal_frame", "reinforced_deepslate",
            "test_block", "test_instance_block", "petrified_oak_slab", "player_head", "dragon_egg");

    /**
     * Limited players may /give themselves plain vanilla items: no other target, no item data ("[...]" or "{...}",
     * which is how Eventyr items are made), nothing on {@link #NO_GIVE}, no spawn eggs, at most 64. Null = allowed.
     */
    private static String giveRefusal(Player p, String[] parts) {
        if (parts.length < 3) return "Use: /give " + p.getName() + " <item> [amount]";
        String target = parts[1];
        if (!target.equals("@s") && !target.equalsIgnoreCase(p.getName())) return "You can only give items to yourself.";
        String item = parts[2];
        if (item.contains("[") || item.contains("{")) return "Only plain Minecraft items, without extra data.";
        if (item.contains(":") && !item.startsWith("minecraft:")) return "Only plain Minecraft items.";
        String id = item.startsWith("minecraft:") ? item.substring(10) : item;
        if (!id.matches("[a-z0-9_]+") || org.bukkit.Material.matchMaterial(id) == null) return "Unknown item: " + id;
        if (NO_GIVE.contains(id) || id.endsWith("_spawn_egg")) return "That item is admin only.";
        if (parts.length > 3) {
            try {
                int n = Integer.parseInt(parts[3]);
                if (n < 1 || n > 64) return "Give 1 to 64 at a time.";
            } catch (NumberFormatException ex) {
                return "The amount must be a number from 1 to 64.";
            }
        }
        if (parts.length > 4) return "Use: /give " + p.getName() + " <item> [amount]";
        return null;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (gmOnly(e.getPlayer())) {
            String[] g = e.getMessage().substring(1).toLowerCase(Locale.ROOT).split("\s+");
            String c = g[0].contains(":") ? g[0].substring(g[0].indexOf(':') + 1) : g[0];
            if (vanilla(c) && !NORMAL.contains(c)) {
                e.setCancelled(true);
                e.getPlayer().sendMessage(net.kyori.adventure.text.Component.text("Unknown or incomplete command.",
                        net.kyori.adventure.text.format.NamedTextColor.RED));
            }
            return;
        }
        if (!limited(e.getPlayer())) return;
        String[] parts = e.getMessage().substring(1).toLowerCase(Locale.ROOT).split("\\s+");
        String cmd = parts[0].contains(":") ? parts[0].substring(parts[0].indexOf(':') + 1) : parts[0];
        if (cmd.equals("give")) {
            String why = giveRefusal(e.getPlayer(), parts);
            if (why != null) {
                e.setCancelled(true);
                e.getPlayer().sendMessage(net.kyori.adventure.text.Component.text(why, net.kyori.adventure.text.format.NamedTextColor.RED));
            }
            return;
        }
        boolean creative = !creativeAllowed() && cmd.equals("gamemode") && parts.length > 1 && CREATIVE_ARGS.contains(parts[1]);
        if (creative || (vanilla(cmd) && DENIED.contains(cmd))) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(net.kyori.adventure.text.Component.text("Unknown or incomplete command.",
                    net.kyori.adventure.text.format.NamedTextColor.RED));
        }
    }
}
