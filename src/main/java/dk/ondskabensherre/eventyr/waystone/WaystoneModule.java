package dk.ondskabensherre.eventyr.waystone;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Bell;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Waystones: lodestones with a floating name that you unlock by right-clicking them, then teleport between for a little
 * XP. They appear by themselves next to village bells and at Eventyr structures (also in a world generated before
 * waystones existed: they are added when the area loads), and players craft their own ("waystone" item). Travel is
 * blocked for 10 s after a fight, during a Colosseum run and near a living boss, so a waystone is never an escape hatch.
 */
public final class WaystoneModule implements Module, Listener {

    static final NamespacedKey KNOWN = Keys.key("waystones_known");
    static final String ITEM = "waystone";

    /** One waystone. {@code natural} ones (villages, structures) cannot be broken. */
    record Stone(String id, String name, String world, int x, int y, int z, boolean natural, String owner) {
        Location loc() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y, z + 0.5);
        }
    }

    private final Map<String, Stone> stones = new LinkedHashMap<>();
    /** Waystone id -> lower-case names it is shared with ("@group" = the owner's whole share group). */
    private final Map<String, Set<String>> shares = new HashMap<>();
    /** Chunk keys (world:x:z) already checked for a village bell, and structure ids already given a waystone. */
    private final Set<String> scanned = new HashSet<>();
    private File file;
    private BukkitTask task;
    private int counter;
    private List<Map.Entry<String, Location>> structureScan = List.of();
    private int structureCursor;
    private int nextStructureScan = 100;

    @Override
    public void enable() {
        file = new File(Eventyr.get().getDataFolder(), "waystones.yml");
        load();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.waystone.WaystoneModule").runTaskTimer(Eventyr.get(), this::tick, 100L, 1L);
        for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) scanChunk(c);
        CommandHub.register(Commands.literal("waystones")
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) {
                        p.sendMessage(Component.text("You know " + known(p).size() + " waystones. Right-click any waystone to travel."
                                + (!shareGroup(p.getName()).isEmpty() ? " Your team shares " + teamStones(p).size() + "/" + teamMax() + "." : ""), NamedTextColor.AQUA));
                    }
                    return 1;
                })
                .then(Commands.literal("share").then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> share(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), true))))
                .then(Commands.literal("unshare").then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> share(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"), false)))),
                "How many waystones you have unlocked; /waystones share|unshare <player>");
    }

    /**
     * Owner 2026-11-04: share CERTAIN waystones. Stand at a waystone you placed and run /waystones share <player>
     * (or "group" for your whole waystone group); unshare takes it back. Stored per waystone in waystones.yml.
     */
    private int share(org.bukkit.command.CommandSender s, String other, boolean add) {
        if (!(s instanceof Player p)) return 0;
        Stone st = null; double best = 36;
        for (Stone x : stones.values()) {
            if (!x.world().equals(p.getWorld().getName())) continue;
            double d = p.getLocation().distanceSquared(new Location(p.getWorld(), x.x() + .5, x.y(), x.z() + .5));
            if (d < best) { best = d; st = x; }
        }
        if (st == null) { p.sendMessage(Component.text("Stand next to a waystone first.", NamedTextColor.RED)); return 0; }
        // natural waystones (villages, structures) can be shared by anyone who has unlocked them
        if (st.natural() ? !known(p).contains(st.id()) && !p.hasPermission("eventyr.admin")
                : !st.owner().equals(p.getUniqueId().toString()) && !p.hasPermission("eventyr.admin")) {
            p.sendMessage(Component.text(st.natural() ? "Unlock this waystone first." : "You can only share waystones you placed.", NamedTextColor.RED)); return 0;
        }
        String who = other.equalsIgnoreCase("group") || other.equalsIgnoreCase("all") ? "@group" : other.toLowerCase(java.util.Locale.ROOT);
        Set<String> set = shares.computeIfAbsent(st.id(), k -> new HashSet<>());
        if (add) set.add(who); else set.remove(who);
        if (set.isEmpty()) shares.remove(st.id());
        save();
        String label = who.equals("@group") ? "your whole group" : other;
        p.sendMessage(Component.text((add ? "Waystone '" + st.name() + "' is now shared with " : "Waystone '" + st.name() + "' is no longer shared with ") + label + ".", NamedTextColor.AQUA));
        Player o = who.equals("@group") ? null : Bukkit.getPlayerExact(other);
        if (o != null && add) o.sendMessage(Component.text(p.getName() + " shared the waystone '" + st.name() + "' with you.", NamedTextColor.AQUA));
        return 1;
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        save();
    }

    // ------------------------------------------------------------------ storage

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        stones.clear();
        var sec = y.getConfigurationSection("stones");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                var s = sec.getConfigurationSection(id);
                stones.put(id, new Stone(id, s.getString("name"), s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        s.getBoolean("natural"), s.getString("owner", "")));
            }
        }
        scanned.addAll(y.getStringList("scanned"));
        shares.clear();
        var sh = y.getConfigurationSection("shares");
        if (sh != null) for (String id : sh.getKeys(false)) shares.put(id, new HashSet<>(sh.getStringList(id)));
        counter = y.getInt("counter", stones.size());
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Stone s : stones.values()) {
            String k = "stones." + s.id();
            y.set(k + ".name", s.name());
            y.set(k + ".world", s.world());
            y.set(k + ".x", s.x());
            y.set(k + ".y", s.y());
            y.set(k + ".z", s.z());
            y.set(k + ".natural", s.natural());
            y.set(k + ".owner", s.owner());
        }
        y.set("scanned", new ArrayList<>(scanned));
        for (var e : shares.entrySet()) y.set("shares." + e.getKey(), new ArrayList<>(e.getValue()));
        y.set("counter", counter);
        try {
            y.save(file);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save waystones.yml", e);
        }
    }

    Set<String> known(Player p) {
        String raw = p.getPersistentDataContainer().get(KNOWN, PersistentDataType.STRING);
        Set<String> out = new HashSet<>();
        if (raw != null && !raw.isEmpty()) for (String s : raw.split(",")) out.add(s);
        return out;
    }

    private void setKnown(Player p, Set<String> k) {
        p.getPersistentDataContainer().set(KNOWN, PersistentDataType.STRING, String.join(",", k));
    }

    /** Most player-placed waystones one team shares with all its members (owner 2026-11-03: max 9). */
    private static int teamMax() {
        return Math.max(0, Eventyr.get().getConfig().getInt("waystones.team_max", 9));
    }

    /** Lower-case names of everyone {@code name} shares waystones with (config groups, else scoreboard team); empty if none. */
    private static Set<String> shareGroup(String name) {
        String me = name.toLowerCase(java.util.Locale.ROOT);
        List<?> groups = Eventyr.get().getConfig().getList("waystones.share_groups");
        if (groups != null && !groups.isEmpty()) {
            for (Object g : groups) {
                if (!(g instanceof List<?> l)) continue;
                Set<String> names = new HashSet<>();
                for (Object n : l) names.add(String.valueOf(n).toLowerCase(java.util.Locale.ROOT));
                if (names.contains(me)) return names;
            }
            return Set.of();
        }
        org.bukkit.scoreboard.Team t = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(name);
        Set<String> names = new HashSet<>();
        if (t != null) for (String e : t.getEntries()) names.add(e.toLowerCase(java.util.Locale.ROOT));
        return names;
    }

    private static String ownerName(String ownerUuid) {
        if (ownerUuid == null || ownerUuid.isEmpty()) return null;
        try {
            return Bukkit.getOfflinePlayer(UUID.fromString(ownerUuid)).getName();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The player-placed waystones {@code p}'s group shares: those placed by anyone in the same group, the first
     * {@link #teamMax()} in placement order, so the set never changes under anyone's feet. Natural waystones
     * (villages, structures) are never counted; they unlock for everyone the normal way.
     */
    List<Stone> teamStones(Player p) {
        List<Stone> out = new ArrayList<>();
        String me = p.getName().toLowerCase(java.util.Locale.ROOT);
        Set<String> group = shareGroup(p.getName());
        for (Stone s : stones.values()) {
            Set<String> to = shares.get(s.id());
            if (to == null || s.owner().equals(p.getUniqueId().toString())) continue;
            String owner = ownerName(s.owner());
            boolean viaGroup = to.contains("@group") && (s.natural() || owner != null && group.contains(owner.toLowerCase(java.util.Locale.ROOT)));
            if (to.contains(me) || viaGroup) out.add(s);
        }
        return out;
    }

    private Stone at(Block b) {
        for (Stone s : stones.values()) {
            if (s.x() == b.getX() && s.y() == b.getY() && s.z() == b.getZ() && s.world().equals(b.getWorld().getName())) return s;
        }
        return null;
    }

    /** Only personally unlocked or explicitly shared Nether stones; arrive six blocks beside the masonry. */
    public Map<String, Location> netherDestinations(Player p) {
        Set<String> allowed = known(p);
        for (Stone s : teamStones(p)) allowed.add(s.id());
        Map<String, Location> out = new LinkedHashMap<>();
        for (Stone s : stones.values()) {
            Location at = s.loc();
            if (allowed.contains(s.id()) && at != null && at.getWorld().equals(p.getWorld())
                    && at.getWorld().getEnvironment() == World.Environment.NETHER)
                out.put(s.name() + " (" + s.x() + ", " + s.z() + ")", at.add(6, 0, 0));
        }
        return out;
    }

    // ------------------------------------------------------------------ placing

    /** Builds a waystone at {@code base} (the block it stands on is below): lodestone, name and a little plinth. */
    Stone create(Location base, String name, boolean natural, String owner) {
        Block b = base.getBlock();
        b.setType(Material.LODESTONE, false);
        Block below = b.getRelative(BlockFace.DOWN);
        if (natural && (below.getType().isAir() || below.isLiquid())) below.setType(Material.CHISELED_STONE_BRICKS, false);
        String id = "w" + (++counter);
        Stone s = new Stone(id, name, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), natural, owner == null ? "" : owner);
        stones.put(id, s);
        label(s);
        save();
        return s;
    }

    private void label(Stone s) {
        Location l = s.loc();
        if (l == null) return;
        for (var e : l.getWorld().getNearbyEntities(l.clone().add(0, 1.6, 0), 0.6, 0.6, 0.6, x -> x instanceof TextDisplay
                && x.getScoreboardTags().contains("eventyr_waystone"))) e.remove();
        l.getWorld().spawn(l.clone().add(0, 1.55, 0), TextDisplay.class, t -> {
            t.text(Component.text("✦ " + s.name() + " ✦", TextColor.color(0x7FE3FF)));
            t.setBillboard(Display.Billboard.CENTER);
            t.setSeeThrough(false);
            t.setShadowed(true);
            t.setPersistent(true);
            t.setViewRange(0.5f);
            t.addScoreboardTag("eventyr_waystone");
            t.setBackgroundColor(org.bukkit.Color.fromARGB(90, 0, 0, 0));
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Block clicked = e.getClickedBlock();
        if (clicked == null) return;
        if (clicked.getType() == Material.LODESTONE && at(clicked) != null) {
            e.setCancelled(true);
            use(p, at(clicked));
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!ITEM.equals(ItemModule.idOf(hand))) return;
        e.setCancelled(true);
        Block target = clicked.getRelative(e.getBlockFace());
        if (!target.getType().isAir() || !target.getRelative(BlockFace.UP).getType().isAir()) {
            p.sendActionBar(Component.text("Needs two free blocks of space.", NamedTextColor.RED));
            return;
        }
        String name = hand.hasItemMeta() && hand.getItemMeta().hasDisplayName() && hand.getItemMeta().displayName() != null
                ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(hand.getItemMeta().displayName())
                : p.getName() + "'s waystone";
        if (name.equals("Waystone")) name = p.getName() + "'s waystone";
        Stone s = create(target.getLocation(), name, false, p.getUniqueId().toString());
        hand.setAmount(hand.getAmount() - 1);
        Set<String> k = known(p);
        k.add(s.id());
        setKnown(p, k);
        p.playSound(target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1f, 1.2f);
        p.sendMessage(Component.text("Waystone \"" + s.name() + "\" placed. Rename one by naming the item in an anvil before you place it.", NamedTextColor.AQUA));
        if (!shareGroup(p.getName()).isEmpty()) {
            boolean shares = teamStones(p).stream().anyMatch(t -> t.id().equals(s.id()));
            p.sendMessage(shares
                    ? Component.text("Your team can use it too (" + teamStones(p).size() + "/" + teamMax() + " team waystones).", NamedTextColor.LIGHT_PURPLE)
                    : Component.text("Your team already shares " + teamMax() + " waystones, so this one is only yours.", NamedTextColor.GRAY));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (e.getBlock().getType() != Material.LODESTONE) return;
        Stone s = at(e.getBlock());
        if (s == null) return;
        Player p = e.getPlayer();
        boolean mine = s.owner().equals(p.getUniqueId().toString());
        if (s.natural() || (!mine && !p.hasPermission("eventyr.admin"))) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("This waystone is bound to the land.", NamedTextColor.GRAY));
            return;
        }
        e.setDropItems(false);
        stones.remove(s.id());
        Location l = s.loc();
        if (l != null) {
            for (var x : l.getWorld().getNearbyEntities(l.clone().add(0, 1.6, 0), 0.8, 0.8, 0.8, x -> x.getScoreboardTags().contains("eventyr_waystone"))) x.remove();
            ItemStack drop = ItemModule.get().create(ITEM, 1);
            if (drop != null) l.getWorld().dropItemNaturally(l, drop);
        }
        save();
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> b.getType() == Material.LODESTONE && at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> b.getType() == Material.LODESTONE && at(b) != null);
    }

    // ------------------------------------------------------------------ villages and structures

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        scanChunk(e.getChunk());
    }

    private void scanChunk(Chunk c) {
        String key = c.getWorld().getName() + ":" + c.getX() + ":" + c.getZ();
        if (scanned.contains(key)) return;
        BlockState bell = null;
        for (BlockState s : c.getTileEntities()) if (s instanceof Bell) { bell = s; break; }
        if (bell == null) return;           // only chunks with a bell are remembered, so the set stays small
        scanned.add(key);
        Location b = bell.getLocation();
        for (Stone s : stones.values()) {   // one per village
            if (s.world().equals(b.getWorld().getName()) && Math.abs(s.x() - b.getBlockX()) < 48 && Math.abs(s.z() - b.getBlockZ()) < 48) return;
        }
        Location spot = freeSpot(b, 3);
        if (spot != null) {
            final Location fs = spot;
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.waystone.WaystoneModule").runTask(Eventyr.get(), () -> create(fs, villageName(fs), true, ""));
        }
    }

    private void tick() {
        if (structureCursor >= structureScan.size()) {
            if (nextStructureScan++ < 100) return;
            nextStructureScan = 0;
            var sm = dk.ondskabensherre.eventyr.structure.StructureModule.get();
            if (sm == null) return;
            structureScan = sm.allPlaced();
            structureCursor = 0;
        }
        long deadline = System.nanoTime() + 1_000_000L;
        int processed = 0;
        while (structureCursor < structureScan.size() && processed++ < 32 && System.nanoTime() < deadline) {
            Map.Entry<String, Location> e = structureScan.get(structureCursor++);
            Location c = e.getValue();
            String key = "s:" + e.getKey() + ":" + c.getWorld().getName() + ":" + c.getBlockX() + ":" + c.getBlockZ();
            if (scanned.contains(key) || !c.isChunkLoaded()) continue;
            scanned.add(key);
            Location spot = freeSpot(c, 6);
            if (spot != null) create(spot, prettyName(e.getKey()), true, "");
        }
    }

    /** A standable spot a few blocks from {@code near}: solid ground, two blocks of air. */
    private static Location freeSpot(Location near, int dist) {
        World w = near.getWorld();
        for (int r = dist; r <= dist + 6; r++) {
            for (int[] d : new int[][]{{r, 0}, {-r, 0}, {0, r}, {0, -r}, {r, r}, {-r, -r}, {r, -r}, {-r, r}}) {
                int x = near.getBlockX() + d[0], z = near.getBlockZ() + d[1];
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;   // never sync-load a neighbour chunk from a chunk event
                for (int y = near.getBlockY() + 4; y >= near.getBlockY() - 6; y--) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType().isAir() && b.getRelative(BlockFace.UP).getType().isAir()
                            && b.getRelative(BlockFace.DOWN).getType().isSolid() && !b.getRelative(BlockFace.DOWN).isLiquid()) {
                        return b.getLocation();
                    }
                }
            }
        }
        return null;
    }

    private static final String[] VILLAGE = {"Oakhollow", "Brindlemere", "Stonebrook", "Willowgate", "Ashford", "Mossvale", "Kettlewick",
            "Dunmore", "Fernhaven", "Larkspur", "Thistledown", "Copperfield", "Redwater", "Highmoor", "Elmstead", "Goldmere"};

    private String villageName(Location l) {
        int h = Math.abs((l.getBlockX() * 31 + l.getBlockZ() * 17) % VILLAGE.length);
        String n = VILLAGE[h];
        for (Stone s : stones.values()) if (s.name().equals(n)) return n + " " + (counter + 1);
        return n;
    }

    private static String prettyName(String id) {
        StringBuilder b = new StringBuilder();
        for (String w : id.split("_")) if (!w.isEmpty()) b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return b.toString().trim();
    }

    // ------------------------------------------------------------------ travelling

    static final class Menu implements InventoryHolder {
        final List<String> ids = new ArrayList<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private void use(Player p, Stone here) {
        Set<String> k = known(p);
        if (k.add(here.id())) {
            setKnown(p, k);
            Location l = here.loc();
            p.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.05);
            p.playSound(l, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.4f);
            p.showTitle(net.kyori.adventure.title.Title.title(Component.text("Waystone unlocked", TextColor.color(0x7FE3FF)),
                    Component.text(here.name(), NamedTextColor.WHITE)));
        }
        Menu m = new Menu();
        List<Stone> list = new ArrayList<>();
        Set<String> shared = new HashSet<>();
        for (Stone ts : teamStones(p)) shared.add(ts.id());
        Set<String> all = new java.util.LinkedHashSet<>(k);
        all.addAll(shared);                 // teammates' waystones need no visit: they are on the menu already
        for (String id : all) { Stone s = stones.get(id); if (s != null && !s.id().equals(here.id())) list.add(s); }
        list.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        int size = Math.max(9, Math.min(54, ((list.size() + 8) / 9) * 9));
        m.inv = Bukkit.createInventory(m, size, Component.text("Waystones · " + here.name()));
        for (Stone s : list) {
            if (m.ids.size() >= size) break;
            m.ids.add(s.id());
            int cost = cost(p, s);
            ItemStack icon = new ItemStack(s.natural() ? Material.LODESTONE : Material.ENDER_PEARL);
            icon.editMeta(meta -> {
                meta.displayName(Component.text(s.name(), TextColor.color(0x7FE3FF)).decoration(TextDecoration.ITALIC, false));
                meta.lore(List.of(
                        Component.text(s.world() + " · " + s.x() + ", " + s.z(), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                        Component.text(cost == 0 ? "Free" : "Cost: " + cost + " XP level" + (cost == 1 ? "" : "s"), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false),
                        shared.contains(s.id()) && !k.contains(s.id())
                                ? Component.text("Shared by your team", NamedTextColor.LIGHT_PURPLE).decoration(TextDecoration.ITALIC, false)
                                : Component.text("Click to travel", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                        Component.text("Click to travel", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)));
            });
            m.inv.addItem(icon);
        }
        if (list.isEmpty()) p.sendMessage(Component.text("Unlock more waystones (villages and structures have them) to travel between them.", NamedTextColor.GRAY));
        else p.openInventory(m.inv);
    }

    private static int cost(Player p, Stone s) {
        if (Eventyr.get().getConfig().getBoolean("waystones.free", true)) return 0;   // owner 2026-11-03: free to use
        Location l = s.loc();
        if (l == null) return 1;
        if (l.getWorld() != p.getWorld()) return 5;
        return (int) Math.max(1, Math.min(5, 1 + l.distance(p.getLocation()) / 1500));
    }

    // ------------------------------------------------------------------ no escape from a fight

    /** Time after the last hit (given or taken) before a waystone works again (owner 2026-11-03: gentler, 4 s). */
    private static long combatMs() {
        return Math.max(0, Eventyr.get().getConfig().getLong("waystones.combat_seconds", 4)) * 1000L;
    }

    /** A living boss or world boss this close blocks travel, so nobody walks out of an arena fight (was 64). */
    private static double bossRange() {
        return Math.max(0, Eventyr.get().getConfig().getDouble("waystones.boss_range", 32));
    }
    private final Map<UUID, Long> lastFight = new java.util.HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFight(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        org.bukkit.entity.Entity d = e.getDamager();
        if (d instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof org.bukkit.entity.Entity sh) d = sh;
        if (e.getEntity() instanceof Player v && hostile(d)) tag(v);
        if (d instanceof Player a && hostile(e.getEntity())) tag(a);
    }

    /** Players, vanilla monsters and every Eventyr creature (some are wolf/bear/golem based, not Enemy). */
    private static boolean hostile(org.bukkit.entity.Entity x) {
        return x instanceof Player || x instanceof org.bukkit.entity.Enemy || x.getPersistentDataContainer().has(Keys.MOB_ID);
    }

    private void tag(Player p) {
        lastFight.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        lastFight.remove(e.getPlayer().getUniqueId());
    }

    /** Why {@code p} cannot travel right now, or null if they can. */
    private String blocked(Player p) {
        Long t = lastFight.get(p.getUniqueId());
        long combat = combatMs();
        if (t != null && System.currentTimeMillis() - t < combat) {
            return "You are in a fight. Wait " + ((combat - (System.currentTimeMillis() - t)) / 1000 + 1) + " s.";
        }
        if (dk.ondskabensherre.eventyr.colosseum.ColosseumModule.inRun(p)) return "Not during a Colosseum run.";
        double r = bossRange();
        for (org.bukkit.entity.Entity x : p.getNearbyEntities(r, r, r)) {
            var pdc = x.getPersistentDataContainer();
            if (x instanceof org.bukkit.entity.LivingEntity le && !le.isDead()
                    && (pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) || pdc.has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY))) {
                return "A boss is too close. Win or run first.";
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getRawSlot() < 0 || e.getRawSlot() >= m.ids.size()) return;
        Stone s = stones.get(m.ids.get(e.getRawSlot()));
        if (s == null || s.loc() == null) return;
        String why = blocked(p);
        if (why != null) {
            p.sendActionBar(Component.text(why, NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
            return;
        }
        int cost = cost(p, s);
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE && p.getLevel() < cost) {
            p.sendActionBar(Component.text("You need " + cost + " XP levels.", NamedTextColor.RED));
            return;
        }
        p.closeInventory();
        Location to = s.loc().clone().add(1.5, 0, 0.5);
        to.setYaw(p.getLocation().getYaw());
        Location from = p.getLocation();
        if (!dk.ondskabensherre.eventyr.util.Travel.teleport(p, to)) {
            p.sendActionBar(Component.text("The waystone failed. Try again.", NamedTextColor.RED));
            return;
        }
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) p.setLevel(p.getLevel() - cost);   // only for a trip that happened
        from.getWorld().spawnParticle(Particle.PORTAL, from.add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.3);
        p.setFallDistance(0);
        p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, to.clone().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.1);
        p.playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.1f);
    }

    /** For other modules / tests. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        for (Stone s : stones.values()) out.add(s.name());
        return out;
    }

    static UUID uuid(String s) {
        try { return UUID.fromString(s); } catch (RuntimeException e) { return null; }
    }
}
