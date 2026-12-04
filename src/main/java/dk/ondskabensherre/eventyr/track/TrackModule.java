package dk.ondskabensherre.eventyr.track;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.recipebook.RecipeIndex;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Crafting goal tracker: {@code /track <item>} (or "★ Track this" in the recipe browser) picks a goal, which is kept in
 * the player's PDC. The goal's recipe is resolved into its crafting tree (see {@link GoalTree}) against what the
 * player carries and wears on the back, and shown in a personal sidebar that mirrors the main scoreboard's teams
 * (see {@link Sidebar}). Inventory changes refresh it at most every 10 ticks. Crafting the goal celebrates, clears it
 * and offers the next tier.
 */
public final class TrackModule implements Module, Listener {

    static final NamespacedKey GOAL = Keys.key("track_goal");
    private static final NamespacedKey BACK = Keys.key("backpack_back");
    private static final NamespacedKey BACK_ITEMS = Keys.key("backpack_items");
    private static final int MAX_LINES = 12;
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor GREEN = TextColor.color(0x7BD88F);
    private static final TextColor RED = TextColor.color(0xFF8A80);
    private static final TextColor YELLOW = TextColor.color(0xFFE08A);
    private static final TextColor GREY = TextColor.color(0xA8A8A8);
    private static final TextColor DARK = TextColor.color(0x707070);

    private final GoalTree tree = new GoalTree();
    private final Map<UUID, Sidebar> boards = new HashMap<>();
    /** Players whose scoreboard belongs to another plugin: the goal is only shown in chat for them. */
    private final Set<UUID> foreign = new HashSet<>();
    private final Set<UUID> dirty = new HashSet<>();
    /** How many of the goal each player carried when the goal was set (detects goals made at other stations). */
    private final Map<UUID, Integer> baseline = new HashMap<>();
    private final Map<UUID, BackCache> backs = new HashMap<>();
    private Eventyr plugin;
    private BukkitTask refresher;
    private BukkitTask syncer;

    private record BackCache(int hash, List<ItemStack> items) {}

    public static TrackModule get() {
        return Eventyr.get().module(TrackModule.class);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        plugin = Eventyr.get();
        refresher = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.track.TrackModule").runTaskTimer(plugin, this::flush, 10L, 10L);
        syncer = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.track.TrackModule").runTaskTimer(plugin, this::syncAll, 20L, 20L);
        CommandHub.register(tree(), "Track a crafting goal: what you still need, in your sidebar");
        for (Player p : Bukkit.getOnlinePlayers()) if (goal(p) != null) dirty.add(p.getUniqueId());
    }

    @Override
    public void disable() {
        if (refresher != null) refresher.cancel();
        if (syncer != null) syncer.cancel();
        for (Map.Entry<UUID, Sidebar> e : boards.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) e.getValue().detach(p);
        }
        boards.clear();
        foreign.clear();
        dirty.clear();
        backs.clear();
        tree.clear();
    }

    @Override
    public void reload() {
        tree.clear();
        for (Player p : Bukkit.getOnlinePlayers()) if (goal(p) != null) dirty.add(p.getUniqueId());
    }

    // ------------------------------------------------------------------ public API

    /** Sets a goal (an item reference); tells the player if it cannot be tracked. Used by the recipe browser. */
    public void track(Player p, String ref) {
        String goal = ref == null ? null : RecipeIndex.resolve(ref);
        if (goal == null || !tree.trackable(goal)) {
            p.sendMessage(Component.text("That cannot be tracked: it has no crafting recipe.", RED));
            return;
        }
        p.getPersistentDataContainer().set(GOAL, PersistentDataType.STRING, goal);
        baseline.put(p.getUniqueId(), countGoal(p, goal));
        foreign.remove(p.getUniqueId());
        RecipeIndex.Node n = tree.node(goal);
        p.sendMessage(Component.text("⚒ Tracking ", GOLD).append(Component.text(n.name(), TextColor.color(n.rgb())))
                .append(Component.text(". It stays in your sidebar until you craft it.", GREY)));
        p.sendMessage(Component.text("/track", GOLD).append(Component.text(" shows the full tree, ", GREY))
                .append(Component.text("/track clear", GOLD).clickEvent(ClickEvent.runCommand("/track clear")))
                .append(Component.text(" stops.", GREY)));
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 0.8f, 1.2f);
        refresh(p);
        if (!boards.containsKey(p.getUniqueId())) {
            p.sendMessage(Component.text("Another plugin owns your scoreboard right now, so the goal is only shown with /track.", DARK));
        }
    }

    /** The tracked goal, or null. */
    public String goal(Player p) {
        return p.getPersistentDataContainer().get(GOAL, PersistentDataType.STRING);
    }

    public void clear(Player p) {
        p.getPersistentDataContainer().remove(GOAL);
        baseline.remove(p.getUniqueId());
        foreign.remove(p.getUniqueId());
        Sidebar s = boards.remove(p.getUniqueId());
        if (s != null) s.detach(p);
    }

    // ------------------------------------------------------------------ refreshing

    private void flush() {
        if (dirty.isEmpty()) return;
        List<UUID> now = new ArrayList<>(dirty);
        dirty.clear();
        for (UUID id : now) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            try {
                refresh(p);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Tracker: could not refresh " + p.getName() + ": " + e);
            }
        }
    }

    private void syncAll() {
        for (Map.Entry<UUID, Sidebar> e : List.copyOf(boards.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) continue;
            if (!e.getValue().shownTo(p)) {
                // something else changed the player's scoreboard: never fight over it
                boards.remove(e.getKey());
                if (p.getScoreboard() != Sidebar.main()) foreign.add(e.getKey());
                else dirty.add(e.getKey());
                continue;
            }
            e.getValue().sync();
        }
    }

    private void mark(Player p) {
        if (goal(p) != null) dirty.add(p.getUniqueId());
    }

    private void refresh(Player p) {
        String goal = goal(p);
        if (goal == null) {
            Sidebar s = boards.remove(p.getUniqueId());
            if (s != null) s.detach(p);
            return;
        }
        if (!tree.trackable(goal)) {
            p.sendMessage(Component.text("Your tracked goal no longer has a recipe, so it was cleared.", RED));
            clear(p);
            return;
        }
        RecipeIndex.Node root = tree.node(goal);
        if (root.recipes().stream().noneMatch(RecipeIndex.Craft::crafting)) {
            int base = baseline.computeIfAbsent(p.getUniqueId(), k -> countGoal(p, goal));
            if (countGoal(p, goal) > base) {
                complete(p, goal);
                return;
            }
        }
        GoalTree.Result r = tree.build(goal, carried(p));
        Sidebar s = boards.get(p.getUniqueId());
        if (s == null) {
            if (foreign.contains(p.getUniqueId())) return;
            s = Sidebar.attach(p);
            if (s == null) {
                foreign.add(p.getUniqueId());
                return;
            }
            boards.put(p.getUniqueId(), s);
        }
        s.show(title(r), lines(r, MAX_LINES));
    }

    /** Everything the player carries (inventory, armour, off hand) plus the contents of the worn backpack. */
    private List<ItemStack> carried(Player p) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : p.getInventory().getContents()) if (s != null && !s.isEmpty()) out.add(s);
        out.addAll(back(p));
        return out;
    }

    /** The worn backpack's contents, read from the same PDC the backpack module writes; cached until it changes. */
    private List<ItemStack> back(Player p) {
        byte[] raw = p.getPersistentDataContainer().get(BACK, PersistentDataType.BYTE_ARRAY);
        if (raw == null || raw.length == 0) {
            backs.remove(p.getUniqueId());
            return List.of();
        }
        int hash = java.util.Arrays.hashCode(raw);
        BackCache c = backs.get(p.getUniqueId());
        if (c != null && c.hash == hash) return c.items;
        List<ItemStack> items = new ArrayList<>();
        try {
            ItemStack pack = ItemStack.deserializeBytes(raw);
            byte[] inner = pack.getPersistentDataContainer().get(BACK_ITEMS, PersistentDataType.BYTE_ARRAY);
            if (inner != null && inner.length > 0) {
                for (ItemStack s : ItemStack.deserializeItemsFromBytes(inner)) if (s != null && !s.isEmpty()) items.add(s);
            }
        } catch (RuntimeException e) {
            items.clear();
        }
        backs.put(p.getUniqueId(), new BackCache(hash, List.copyOf(items)));
        return items;
    }

    private int countGoal(Player p, String goal) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) if (s != null && RecipeIndex.matches(goal, s)) n += s.getAmount();
        return n;
    }

    // ------------------------------------------------------------------ drawing

    private static Component title(GoalTree.Result r) {
        return Component.text("⚒ ", GOLD).append(Component.text(clip(r.name(), 22), TextColor.color(r.rgb())).decorate(TextDecoration.BOLD));
    }

    /** The sidebar lines: the next craft, then what is missing (raw materials with a source hint), then what is done. */
    private List<Component> lines(GoalTree.Result r, int max) {
        List<Component> out = new ArrayList<>();
        if (r.next() != null) {
            String name = r.next().equals(r.goal()) ? r.name() : nameOf(r, r.next());
            out.add(Component.text("→ Craft: ", GOLD).append(Component.text(clip(name, 22), GOLD).decorate(TextDecoration.BOLD)));
        } else {
            out.add(Component.text("Gather what is marked •", GREY));
        }
        List<Component> raw = new ArrayList<>();
        List<Component> crafts = new ArrayList<>();
        List<Component> done = new ArrayList<>();
        for (GoalTree.Line l : r.lines()) {
            String count = " " + Math.min(l.have, l.need) + "/" + l.need;
            if (l.done()) {
                done.add(Component.text("✔ ", GREEN).append(Component.text(clip(l.name, 20) + count, DARK)));
            } else if (l.craft) {
                crafts.add(Component.text("◦ ", YELLOW).append(Component.text(clip(l.name, 20), YELLOW))
                        .append(Component.text(count, GREY)).append(Component.text(l.ready ? " craft" : "", GREEN)));
            } else {
                Component line = Component.text("• ", RED).append(Component.text(clip(l.name, 18), NamedTextColor.WHITE))
                        .append(Component.text(count, RED));
                if (!l.hint.isEmpty()) line = line.append(Component.text(" (" + clip(l.hint, 16) + ")", DARK));
                raw.add(line);
            }
        }
        List<Component> rest = new ArrayList<>(raw);
        rest.addAll(crafts);
        rest.addAll(done);
        int room = max - out.size();
        if (rest.size() > room) {
            int hidden = rest.size() - (room - 1);
            out.addAll(rest.subList(0, room - 1));
            out.add(Component.text("… " + hidden + " more: /track", DARK));
        } else {
            out.addAll(rest);
        }
        if (r.lines().isEmpty()) out.add(Component.text("Nothing to gather.", GREY));
        return out;
    }

    private static String nameOf(GoalTree.Result r, String ref) {
        for (GoalTree.Line l : r.lines()) if (l.ref.equals(ref)) return l.name;
        return ref;
    }

    private static String clip(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1).strip() + "…";
    }

    /** The whole tree in chat, for /track. */
    private void showChat(Player p) {
        String goal = goal(p);
        if (goal == null || !tree.trackable(goal)) {
            p.sendMessage(Component.text("You are not tracking anything. ", GREY)
                    .append(Component.text("/track <item>", GOLD)).append(Component.text(", or ★ Track this in the recipe browser.", GREY)));
            return;
        }
        GoalTree.Result r = tree.build(goal, carried(p));
        p.sendMessage(title(r).append(Component.text("  [recipe]", TextColor.color(0x55A6FF))
                .clickEvent(ClickEvent.runCommand("/recipes show " + goal))
                .hoverEvent(HoverEvent.showText(Component.text("Open it in the recipe browser")))));
        for (Component line : lines(r, 200)) p.sendMessage(Component.text("  ").append(line));
        p.sendMessage(Component.text("  [stop tracking]", DARK).clickEvent(ClickEvent.runCommand("/track clear")));
    }

    // ------------------------------------------------------------------ finishing

    private void complete(Player p, String goal) {
        RecipeIndex.Node n = tree.node(goal);
        String name = n == null ? goal : n.name();
        TextColor color = n == null ? GOLD : TextColor.color(n.rgb());
        clear(p);
        p.showTitle(Title.title(Component.text("Goal complete!", GOLD).decorate(TextDecoration.BOLD), Component.text(name, color),
                Title.Times.times(Duration.ofMillis(250), Duration.ofMillis(2500), Duration.ofMillis(750))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
        Location at = p.getLocation().add(0, 1.1, 0);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at, 70, 0.5, 0.7, 0.5, 0.35);
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at, 20, 0.6, 0.6, 0.6, 0);
        p.sendMessage(Component.text("⚒ Goal complete: ", GOLD).append(Component.text(name, color)));
        String next = RecipeIndex.nextTier(goal);
        if (next != null && tree.trackable(next)) {
            RecipeIndex.Node nn = tree.node(next);
            p.sendMessage(Component.text("  [Track next upgrade? ", GREEN).append(Component.text(nn.name(), TextColor.color(nn.rgb())))
                    .append(Component.text("]", GREEN))
                    .clickEvent(ClickEvent.runCommand("/track " + next))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to track " + nn.name()))));
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        crafted(e.getWhoClicked() instanceof Player p ? p : null, e.getCurrentItem());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSmith(SmithItemEvent e) {
        crafted(e.getWhoClicked() instanceof Player p ? p : null, e.getCurrentItem());
    }

    private void crafted(Player p, ItemStack result) {
        if (p == null || result == null || result.isEmpty()) return;
        String goal = goal(p);
        if (goal == null || !RecipeIndex.matches(goal, result)) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.track.TrackModule").runTask(plugin, () -> {
            if (p.isOnline() && goal.equals(goal(p))) complete(p, goal);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlot(PlayerInventorySlotChangeEvent e) {
        mark(e.getPlayer());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) mark(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (goal(p) == null) return;
        baseline.put(p.getUniqueId(), countGoal(p, goal(p)));
        // a tick later, so a plugin that sets scoreboards on join goes first
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.track.TrackModule").runTaskLater(plugin, () -> {
            if (p.isOnline()) dirty.add(p.getUniqueId());
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Sidebar s = boards.remove(id);
        if (s != null) s.detach(e.getPlayer());
        foreign.remove(id);
        dirty.remove(id);
        baseline.remove(id);
        backs.remove(id);
    }

    // ------------------------------------------------------------------ commands

    private LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("track")
                .executes(ctx -> player(ctx, this::showChat))
                .then(Commands.literal("clear").executes(ctx -> player(ctx, p -> {
                    if (goal(p) == null) {
                        p.sendMessage(Component.text("You are not tracking anything.", GREY));
                        return;
                    }
                    clear(p);
                    p.sendMessage(Component.text("Stopped tracking.", GREY));
                })))
                .then(Commands.literal("selftest").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            selftest(ctx.getSource().getSender());
                            return 1;
                        }))
                .then(Commands.argument("item", StringArgumentType.greedyString())
                        .suggests((ctx, b) -> {
                            String typed = b.getRemainingLowerCase();
                            for (String ref : RecipeIndex.craftable()) {
                                String id = ref.substring(ref.indexOf(':') + 1);
                                if (id.startsWith(typed) || ref.startsWith(typed)) b.suggest(ref.startsWith("eventyr:") ? id : ref);
                            }
                            return b.buildFuture();
                        })
                        .executes(ctx -> player(ctx, p -> track(p, StringArgumentType.getString(ctx, "item")))));
    }

    private static int player(CommandContext<CommandSourceStack> ctx, Consumer<Player> action) {
        if (!(ctx.getSource().getSender() instanceof Player p)) {
            ctx.getSource().getSender().sendMessage(Component.text("Only players can track goals.", NamedTextColor.RED));
            return 0;
        }
        action.accept(p);
        return 1;
    }

    // ------------------------------------------------------------------ selftest

    /**
     * Builds the tree of every craftable item twice (empty hands, and holding one of each direct ingredient), checks
     * that nothing throws, no branch loops, the depth cap holds and the sidebar fits; logs EVENTYR-TRACKTEST lines.
     */
    private void selftest(CommandSender sender) {
        tree.clear();
        List<String> all = RecipeIndex.craftable();
        int ok = 0, guarded = 0, maxDepth = 0, untracked = 0, threw = 0;
        GoalTree.Result deepest = null;
        for (String ref : all) {
            try {
                if (!tree.trackable(ref)) {
                    untracked++;
                    ok++;
                    continue;
                }
                String problem = null;
                for (List<ItemStack> inv : List.of(List.<ItemStack>of(), standIn(ref))) {
                    GoalTree.Result r = tree.build(ref, inv);
                    List<Component> lines = lines(r, MAX_LINES);
                    title(r);
                    guarded += r.guarded();
                    maxDepth = Math.max(maxDepth, r.maxDepth());
                    if (deepest == null || r.lines().size() > deepest.lines().size()) deepest = r;
                    if (r.cycle()) problem = "cycle in tree";
                    else if (r.maxDepth() > GoalTree.MAX_DEPTH) problem = "depth " + r.maxDepth();
                    else if (lines.size() > 15) problem = lines.size() + " sidebar lines";
                    else if (r.lines().isEmpty()) problem = "empty tree";
                    for (GoalTree.Line l : r.lines()) if (l.have > l.need || l.need <= 0) problem = "bad count for " + l.ref;
                    if (problem != null) break;
                }
                if (problem == null) ok++;
                else plugin.getLogger().warning("EVENTYR-TRACKTEST fail " + ref + ": " + problem);
            } catch (Throwable t) {
                threw++;
                plugin.getLogger().log(java.util.logging.Level.WARNING, "EVENTYR-TRACKTEST threw " + ref, t);
            }
        }
        String summary = "EVENTYR-TRACKTEST summary: " + ok + "/" + all.size() + " ok (threw " + threw + ", no recipe to follow "
                + untracked + ", loops guarded " + guarded + ", max depth " + maxDepth + ")";
        if (deepest != null) {
            StringBuilder sb = new StringBuilder("EVENTYR-TRACKTEST sample " + deepest.goal() + " -> next " + deepest.next() + ":");
            for (GoalTree.Line l : deepest.lines()) {
                sb.append(" [").append(l.depth).append(' ').append(l.name).append(' ').append(l.have).append('/').append(l.need)
                        .append(l.craft ? " craft" : " raw:" + l.hint).append(']');
            }
            plugin.getLogger().info(sb.toString());
        }
        plugin.getLogger().info(summary);
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender)) sender.sendMessage(Component.text(summary, ok == all.size() ? GREEN : RED));
    }

    /** One of each direct ingredient of the item's first recipe, where it can be made into a real stack. */
    private List<ItemStack> standIn(String ref) {
        List<ItemStack> out = new ArrayList<>();
        RecipeIndex.Node n = tree.node(ref);
        if (n == null || n.recipes().isEmpty()) return out;
        for (List<String> cell : n.recipes().getFirst().cells()) {
            String alt = cell.getFirst();
            ItemStack s = null;
            try {
                if (alt.startsWith("eventyr:") || alt.startsWith("minecraft:")) s = ItemModule.get().resolve(alt, 1);
            } catch (RuntimeException ignored) {
                // not every reference is a plain item (tags, backpacks, fish): those stay missing
            }
            if (s != null && !s.isEmpty()) out.add(s);
        }
        out.add(new ItemStack(Material.STICK, 8));
        return out;
    }
}
