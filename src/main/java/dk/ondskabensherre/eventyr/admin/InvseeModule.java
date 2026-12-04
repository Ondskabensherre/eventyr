package dk.ondskabensherre.eventyr.admin;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * /invsee &lt;player&gt; [viewer] [ender]: opens an online player's live inventory (or ender chest) on your screen or on
 * the viewer's screen (owner 2026-11-03). It is the real inventory, so taking or putting items moves them for real.
 * Admins only. An offline player's saved inventory opens from their player file ({@link OfflineInv}).
 */
public final class InvseeModule implements Module, org.bukkit.event.Listener {
    private static final java.util.Map<java.util.UUID, java.util.UUID> LIVE = new java.util.HashMap<>();

    public static boolean pendingEdit(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder(false) instanceof OfflineInv w && w.pending();
    }

    @Override
    public void enable() {
        SuggestionProvider<CommandSourceStack> online = (c, b) -> {
            for (Player p : Bukkit.getOnlinePlayers()) b.suggest(p.getName());
            return b.buildFuture();
        };
        CommandHub.register(Commands.literal("invsee")
                .requires(s -> (s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin")) && !limited(s.getSender()))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(online)
                        .executes(c -> open(c, null, false))
                        .then(Commands.literal("ender").executes(c -> open(c, null, true)))
                        .then(Commands.argument("viewer", StringArgumentType.word()).suggests(online)
                                .executes(c -> open(c, StringArgumentType.getString(c, "viewer"), false))
                                .then(Commands.literal("ender").executes(c -> open(c, StringArgumentType.getString(c, "viewer"), true))))),
                "Open a player's inventory (admins)");
        // /stash <x> <y> <z> <id>: put one Eventyr item into the container at that block (owner 2026-11-03: put the
        // Hourglass in a sanctum chest). The item factory reserves its unique serial before it enters the chest.
        CommandHub.register(Commands.literal("stash")
                .requires(s -> (s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin")) && !limited(s.getSender()))
                .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                        .then(Commands.argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                .then(Commands.argument("z", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("id", StringArgumentType.word()).executes(InvseeModule::stash))))),
                "Put an Eventyr item into a chest (admins)");
    }

    private static int stash(CommandContext<CommandSourceStack> c) {
        CommandSender s = c.getSource().getSender();
        int x = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "x");
        int y = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "y");
        int z = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "z");
        String id = StringArgumentType.getString(c, "id");
        org.bukkit.World w = s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
        if (y < w.getMinHeight() || y >= w.getMaxHeight()) {
            s.sendMessage(Component.text("That height is outside the world.", NamedTextColor.RED)); return 0;
        }
        if (!w.isChunkLoaded(x >> 4, z >> 4)) w.getChunkAt(x >> 4, z >> 4);
        if (!(w.getBlockAt(x, y, z).getState(false) instanceof org.bukkit.block.Container box)) {
            s.sendMessage(Component.text("No chest or container at " + x + " " + y + " " + z + ".", NamedTextColor.RED));
            return 0;
        }
        var items = dk.ondskabensherre.eventyr.item.ItemModule.get();
        if (dk.ondskabensherre.eventyr.Eventyr.get().content().mythics.containsKey(id)
                && !(box instanceof org.bukkit.block.Chest || box instanceof org.bukkit.block.Barrel)) {
            s.sendMessage(Component.text("Stash a mythic in a chest or barrel so it cannot be consumed or hidden in a portable container.", NamedTextColor.RED)); return 0;
        }
        if (box.getInventory().firstEmpty() < 0) {
            s.sendMessage(Component.text("That container needs an empty slot.", NamedTextColor.RED)); return 0;
        }
        org.bukkit.inventory.ItemStack it = items == null ? null : items.create(id, 1);
        if (it == null) {
            s.sendMessage(Component.text("Unknown or unavailable item id (a mythic may already exist): " + id, NamedTextColor.RED));
            return 0;
        }
        if (!box.getInventory().addItem(it).isEmpty()) {
            s.sendMessage(Component.text("That container is full.", NamedTextColor.RED));
            return 0;
        }
        s.sendMessage(Component.text("Put " + id + " into the container at " + x + " " + y + " " + z + ".", NamedTextColor.GREEN));
        return 1;
    }

    /** Players on access.limited_gamemode (op without admin powers) never get this command. */
    private static boolean limited(CommandSender s) {
        if (!(s instanceof Player p)) return false;
        for (String n : dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getStringList("access.limited_gamemode")) {
            if (n.equalsIgnoreCase(p.getName())) return true;
        }
        return false;
    }

    private static int open(CommandContext<CommandSourceStack> c, String viewerName, boolean ender) {
        CommandSender s = c.getSource().getSender();
        String name = StringArgumentType.getString(c, "player");
        Player target = Bukkit.getPlayerExact(name);
        Player viewer = viewerName != null ? Bukkit.getPlayerExact(viewerName) : s instanceof Player p ? p : null;
        if (viewer == null) {
            s.sendMessage(Component.text(viewerName != null ? viewerName + " is not online." : "Name who should see it: /invsee <player> <viewer>", NamedTextColor.RED));
            return 0;
        }
        if (target == null) {
            org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
            if (off == null || off.getName() == null) {
                s.sendMessage(Component.text("No player called " + name + " has played here.", NamedTextColor.RED));
                return 0;
            }
            String why = OfflineInv.open(viewer, off.getUniqueId(), off.getName(), ender);
            if (why != null) {
                s.sendMessage(Component.text(why, NamedTextColor.RED));
                return 0;
            }
            s.sendMessage(Component.text("Opened " + off.getName() + "'s saved " + (ender ? "ender chest" : "inventory")
                    + (viewer.equals(s) ? "" : " on " + viewer.getName() + "'s screen")
                    + " (offline). Each edit is saved; they can join again after you close it.", NamedTextColor.GREEN));
            return 1;
        }
        if (viewer.equals(target)) {
            s.sendMessage(Component.text("That is their own inventory; they can just press E.", NamedTextColor.GRAY));
            return 0;
        }
        viewer.openInventory(ender ? target.getEnderChest() : target.getInventory());
        LIVE.put(viewer.getUniqueId(), target.getUniqueId());
        s.sendMessage(Component.text("Opened " + target.getName() + "'s " + (ender ? "ender chest" : "inventory")
                + (viewer.equals(s) ? "." : " on " + viewer.getName() + "'s screen."), NamedTextColor.GREEN));
        return 1;
    }

    // ------------------------------------------------------------------ offline windows

    @org.bukkit.event.EventHandler(ignoreCancelled = true)
    public void onClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof OfflineInv w)) return;
        if (w.pending() || e.getClickedInventory() == e.getView().getTopInventory() && w.isFiller(e.getRawSlot())
                || e.getRawSlot() < 0 || e.getAction() == org.bukkit.event.inventory.InventoryAction.DROP_ALL_SLOT
                || e.getAction() == org.bukkit.event.inventory.InventoryAction.DROP_ONE_SLOT
                || e.getClick() == org.bukkit.event.inventory.ClickType.CREATIVE) e.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(ignoreCancelled = true)
    public void onDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof OfflineInv w)) return;
        if (w.pending()) { e.setCancelled(true); return; }
        for (int raw : e.getRawSlots()) if (w.isFiller(raw)) { e.setCancelled(true); return; }
    }

    @org.bukkit.event.EventHandler
    public void onClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        LIVE.remove(e.getPlayer().getUniqueId());
        if (e.getInventory().getHolder(false) instanceof OfflineInv w && e.getPlayer() instanceof Player p) w.close(p);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void edited(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof OfflineInv w && e.getWhoClicked() instanceof Player p) w.edited(p);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void dragged(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof OfflineInv w && e.getWhoClicked() instanceof Player p) w.edited(p);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void login(org.bukkit.event.player.PlayerLoginEvent e) {
        if (OfflineInv.isOpen(e.getPlayer().getUniqueId())) e.disallow(org.bukkit.event.player.PlayerLoginEvent.Result.KICK_OTHER,
                Component.text("An admin is editing your saved inventory. Please retry when they close it."));
    }

    private static void closeViews(Player target) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            var top = viewer.getOpenInventory().getTopInventory();
            if (target.getUniqueId().equals(LIVE.get(viewer.getUniqueId()))
                    || top.equals(target.getInventory()) || top.equals(target.getEnderChest())) viewer.closeInventory();
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void quit(org.bukkit.event.player.PlayerQuitEvent e) { closeViews(e.getPlayer()); e.getPlayer().closeInventory(); }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void death(org.bukkit.event.entity.PlayerDeathEvent e) { closeViews(e.getPlayer()); e.getPlayer().closeInventory(); }

    @Override public void disable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            var top = p.getOpenInventory().getTopInventory();
            if (LIVE.containsKey(p.getUniqueId()) || top.getHolder(false) instanceof OfflineInv
                    || top.getHolder(false) instanceof Player && !top.equals(p.getInventory())) p.closeInventory();
        }
        LIVE.clear();
    }
}
