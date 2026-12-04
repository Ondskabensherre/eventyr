package dk.ondskabensherre.eventyr.admin;

import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * /ev: quick admin tools for the owner. who, inspect, heal, giveset, refund (logged to refunds.log, e.g. for players
 * who lost emeralds to an old Gambler bug), lag, announce and goto (nearest placed structure). Admin permission only;
 * none of it changes gameplay rules for anyone.
 */
public final class AdminTools implements Module {

    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor MUTED = TextColor.color(0xA8A8A8);

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("ev")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> help(ctx.getSource().getSender()))
                .then(Commands.literal("who").executes(ctx -> who(ctx.getSource().getSender())))
                .then(Commands.literal("inspect").then(player().executes(ctx -> inspect(ctx.getSource().getSender(), arg(ctx, "player")))))
                .then(Commands.literal("heal").then(player().executes(ctx -> heal(ctx.getSource().getSender(), arg(ctx, "player")))))
                .then(Commands.literal("giveset").then(player().then(Commands.argument("set", StringArgumentType.word())
                        .suggests((c, b) -> { Eventyr.get().content().sets.keySet().forEach(b::suggest); return b.buildFuture(); })
                        .executes(ctx -> giveSet(ctx.getSource().getSender(), arg(ctx, "player"), arg(ctx, "set"))))))
                .then(Commands.literal("refund").then(player().then(Commands.argument("emeralds", IntegerArgumentType.integer(1, 2304))
                        .executes(ctx -> refund(ctx.getSource().getSender(), arg(ctx, "player"), IntegerArgumentType.getInteger(ctx, "emeralds"))))))
                .then(Commands.literal("lag").executes(ctx -> lag(ctx.getSource().getSender())))
                .then(Commands.literal("announce").then(Commands.argument("text", StringArgumentType.greedyString())
                        .executes(ctx -> announce(arg(ctx, "text")))))
                .then(Commands.literal("goto").then(Commands.argument("structure", StringArgumentType.word())
                        .suggests((c, b) -> { structureIds().forEach(b::suggest); return b.buildFuture(); })
                        .executes(ctx -> goTo(ctx.getSource().getSender(), arg(ctx, "structure"))))),
                "Quick admin tools: who, inspect, heal, giveset, refund, lag, announce, goto");
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> player() {
        SuggestionProvider<CommandSourceStack> names = (c, b) -> {
            for (Player p : Bukkit.getOnlinePlayers()) b.suggest(p.getName());
            return b.buildFuture();
        };
        return Commands.argument("player", StringArgumentType.word()).suggests(names);
    }

    private static String arg(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, String name) {
        return StringArgumentType.getString(ctx, name);
    }

    private static Player online(CommandSender s, String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) s.sendMessage(Component.text(name + " is not online.", NamedTextColor.RED));
        return p;
    }

    private static int help(CommandSender s) {
        s.sendMessage(Component.text("/ev tools (admin)", GOLD));
        for (String line : new String[]{
                "who - everyone online: world, health, ping",
                "inspect <player> - held item, artifacts, health, where",
                "heal <player> - full health and food, no fire, bad effects removed",
                "giveset <player> <set> - every piece of an armor set",
                "refund <player> <emeralds> - give emeralds back, written to refunds.log",
                "lag - TPS, tick time, chunks, entities, Eventyr displays",
                "announce <text> - big title + chat line for everyone",
                "goto <structure> - teleport to the nearest placed one"}) {
            s.sendMessage(Component.text("  /ev " + line, MUTED));
        }
        return 1;
    }

    private static int who(CommandSender s) {
        if (Bukkit.getOnlinePlayers().isEmpty()) { s.sendMessage(Component.text("Nobody is online.", MUTED)); return 1; }
        for (Player p : Bukkit.getOnlinePlayers()) {
            s.sendMessage(Component.text(p.getName(), NamedTextColor.WHITE).append(Component.text(
                    "  " + p.getWorld().getName() + "  " + hearts(p) + "  " + p.getPing() + " ms  " + p.getGameMode().name().toLowerCase(Locale.ROOT), MUTED)));
        }
        return 1;
    }

    private static String hearts(Player p) {
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        return String.format(Locale.ROOT, "%.1f/%.0f hp", p.getHealth(), max == null ? 20 : max.getValue());
    }

    private static int inspect(CommandSender s, String name) {
        Player p = online(s, name);
        if (p == null) return 0;
        Location l = p.getLocation();
        String held = ItemModule.idOf(p.getInventory().getItemInMainHand());
        s.sendMessage(Component.text(p.getName(), GOLD));
        s.sendMessage(Component.text("  " + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ()
                + " · " + hearts(p) + " · food " + p.getFoodLevel() + " · level " + p.getLevel(), MUTED));
        s.sendMessage(Component.text("  Holding: " + (held != null ? held : p.getInventory().getItemInMainHand().getType().name().toLowerCase(Locale.ROOT)), MUTED));
        StringBuilder a = new StringBuilder();
        for (ItemStack it : ArtifactModule.worn(p)) {
            if (a.length() > 0) a.append(", ");
            a.append(ItemModule.idOf(it)).append(" L").append(ArtifactModule.level(it));
        }
        s.sendMessage(Component.text("  Artifacts: " + (a.length() == 0 ? "none" : a), MUTED));
        return 1;
    }

    private static int heal(CommandSender s, String name) {
        Player p = online(s, name);
        if (p == null) return 0;
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFoodLevel(20);
        p.setSaturation(10);
        p.setFireTicks(0);
        for (PotionEffect e : p.getActivePotionEffects()) {
            if (e.getType().getEffectCategory() == org.bukkit.potion.PotionEffectType.Category.HARMFUL) p.removePotionEffect(e.getType());
        }
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.6f);
        s.sendMessage(Component.text(p.getName() + " is healed.", NamedTextColor.GREEN));
        return 1;
    }

    private static int giveSet(CommandSender s, String name, String setId) {
        Player p = online(s, name);
        if (p == null) return 0;
        SetDef set = Eventyr.get().content().sets.get(setId);
        if (set == null) { s.sendMessage(Component.text("No set called " + setId + ".", NamedTextColor.RED)); return 0; }
        for (String piece : set.pieces) {
            ItemStack it = ItemModule.get().create(piece, 1);
            if (it != null) p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
        }
        s.sendMessage(Component.text("Gave " + p.getName() + " the " + set.name + " set.", NamedTextColor.GREEN));
        return 1;
    }

    private static int refund(CommandSender s, String name, int emeralds) {
        Player p = online(s, name);
        if (p == null) return 0;
        int left = emeralds;
        while (left > 0) {
            int n = Math.min(64, left);
            p.getInventory().addItem(new ItemStack(Material.EMERALD, n)).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
            left -= n;
        }
        p.sendMessage(Component.text("You got " + emeralds + " emeralds back from the admins. Sorry for the trouble!", NamedTextColor.GREEN));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.4f);
        String line = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "  " + s.getName()
                + " refunded " + emeralds + " emeralds to " + p.getName() + System.lineSeparator();
        try {
            Files.writeString(Eventyr.get().getDataPath().resolve("refunds.log"), line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("Could not write refunds.log: " + e.getMessage());
        }
        s.sendMessage(Component.text("Refunded " + emeralds + " emeralds to " + p.getName() + " (logged in refunds.log).", NamedTextColor.GREEN));
        return 1;
    }

    private static int lag(CommandSender s) {
        double[] tps = Bukkit.getTPS();
        s.sendMessage(Component.text(String.format(Locale.ROOT, "TPS %.1f / %.1f / %.1f (1, 5, 15 min) · tick %.1f ms",
                tps[0], tps[1], tps[2], Bukkit.getAverageTickTime()), GOLD));
        int displays = 0;
        for (World w : Bukkit.getWorlds()) {
            int ent = 0, disp = 0;
            for (Entity e : w.getEntities()) { ent++; if (e instanceof Display) disp++; }
            displays += disp;
            s.sendMessage(Component.text("  " + w.getName() + ": " + w.getLoadedChunks().length + " chunks, " + ent + " entities ("
                    + disp + " displays), " + w.getPlayers().size() + " players", MUTED));
        }
        Runtime r = Runtime.getRuntime();
        s.sendMessage(Component.text("  Memory: " + (r.totalMemory() - r.freeMemory()) / 1048576 + " / " + r.maxMemory() / 1048576
                + " MB · displays total " + displays, MUTED));
        return 1;
    }

    private static int announce(String text) {
        Component t = Component.text(text, GOLD);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.empty(), t));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.9f, 1.2f);
        }
        Bukkit.broadcast(Component.text("📣 ", GOLD).append(t));
        return 1;
    }

    private static java.util.List<String> structureIds() {
        java.util.List<String> out = new java.util.ArrayList<>();
        JsonElement root = Eventyr.get().content().raw("structures");
        if (root == null) return out;
        var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("structures");
        if (arr != null) for (JsonElement e : arr) out.add(e.getAsJsonObject().get("id").getAsString());
        return out;
    }

    private static int goTo(CommandSender s, String id) {
        if (!(s instanceof Player p)) { s.sendMessage(Component.text("Only a player can teleport.", NamedTextColor.RED)); return 0; }
        StructureModule sm = StructureModule.get();
        Location at = null;
        if (sm != null) {
            for (World w : Bukkit.getWorlds()) {   // nearest in the player's own world first, else any world
                Location from = w == p.getWorld() ? p.getLocation() : new Location(w, 0, 64, 0);
                Location here = sm.nearest(id, from);
                if (here != null && (at == null || w == p.getWorld())) at = here;
                if (here != null && w == p.getWorld()) break;
            }
        }
        if (at == null) { s.sendMessage(Component.text("No placed " + id + " found.", NamedTextColor.RED)); return 0; }
        Location to = at.clone();
        // load the far chunk off the main thread first, then pick the height and teleport
        to.getWorld().getChunkAtAsync(to).thenAccept(c -> {
            if (to.getWorld().getEnvironment() != World.Environment.NETHER) to.setY(to.getWorld().getHighestBlockYAt(to) + 1.0);   // nether: keep the structure's own height, not the roof
            dk.ondskabensherre.eventyr.util.Travel.prepare(p, to);
            p.teleportAsync(to);
            s.sendMessage(Component.text("Teleported to " + id + " at " + to.getBlockX() + ", " + to.getBlockZ() + ".", NamedTextColor.GREEN));
        });
        return 1;
    }
}
