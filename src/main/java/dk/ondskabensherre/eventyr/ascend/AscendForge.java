package dk.ondskabensherre.eventyr.ascend;

import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.Perf;
import dk.ondskabensherre.eventyr.admin.OwnerControl;
import dk.ondskabensherre.eventyr.awaken.Awakening;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.pantheon.PantheonGod;
import dk.ondskabensherre.eventyr.pantheon.PantheonProgress;
import dk.ondskabensherre.eventyr.structure.LandmarkAccess;
import dk.ondskabensherre.eventyr.structure.PlacementJournal;
import dk.ondskabensherre.eventyr.util.ReturnTickets;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.WritableBookMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * The Ascend Forge (owner 2026-11-06: "Get a book you write idea of weapon and we build exactly that ... that ascend
 * forge should be insane cool with altar with book"; "then we get 12 hours to make every ascended weapon they choose").
 *
 * After the endgame (Steve beaten, or awakened) a player writes their dream weapon in a Book and Quill and offers it
 * at the altar. The pact is stored durably and mirrored to Diablo's notes; the developers build the weapon by hand
 * as an "ascended" rarity item, the owner approves it, and /ascend deliver hands it back at the altar in a second
 * ceremony. The server never invents code: in game there is only the submission, the queue and the delivery.
 */
public final class AscendForge implements Module, Listener {
    private static final TextColor GOLD = AscendLook.GOLD, PALE = AscendLook.PALE, DIM = AscendLook.DIM;
    static final org.bukkit.NamespacedKey RECEIPT = Keys.key("ascend_receipt");
    private static final int BLOCKS_PER_TICK = 256;

    private AscendStore store;
    private ForgePlan plan;
    private PlacementJournal journal;
    private Shrine shrine;
    private Set<Long> guarded = Set.of();
    private int[] box;                         // minX, minY, minZ, maxX, maxY, maxZ of the footprint
    private BukkitTask task;
    private Ceremony ceremony;
    private final Map<UUID, Long> confirm = new HashMap<>();
    private final Map<UUID, Long> clicked = new HashMap<>();
    private int age;
    private boolean autoGaveUp;

    public static AscendForge get() {
        return Eventyr.get().module(AscendForge.class);
    }

    // ================================================================================================ lifecycle

    @Override
    public void enable() {
        Eventyr plugin = Eventyr.get();
        store = new AscendStore(plugin.getDataPath().resolve("ascend").resolve("pacts.json"));
        plan = new ForgePlan();
        journal = new PlacementJournal(plugin.getDataFolder().toPath().resolve("placement_journal/ascend"),
            e -> plugin.getLogger().log(Level.SEVERE, "Ascend Forge placement journal", e));
        refreshSite();
        registerCommands();
        task = Perf.scheduler("dk.ondskabensherre.eventyr.ascend.AscendForge").runTaskTimer(plugin, this::tick, 1, 1);
        // Owner 2026-11-06: ascended weapons work only for the pact writer.
        bind = new AscendBind();
        plugin.getServer().getPluginManager().registerEvents(bind, plugin);
        bindTask = Perf.scheduler("dk.ondskabensherre.eventyr.ascend.AscendBind").runTaskTimer(plugin, () -> {
            for (org.bukkit.entity.Player p : plugin.getServer().getOnlinePlayers()) bind.enforce(p);
        }, 20, 10);
    }

    private AscendBind bind;
    private org.bukkit.scheduler.BukkitTask bindTask;

    @Override
    public void disable() {
        if (ceremony != null) ceremony.finish(true);
        ceremony = null;
        if (shrine != null) shrine.despawn();
        sweep();
        if (task != null) task.cancel();
        if (bindTask != null) bindTask.cancel();
        if (bind != null) org.bukkit.event.HandlerList.unregisterAll(bind);
        confirm.clear();
        clicked.clear();
    }

    private boolean on() {
        return Eventyr.get().getConfig().getBoolean("ascend_forge.enabled", true);
    }

    private int cfgInt(String key, int def) {
        return Eventyr.get().getConfig().getInt("ascend_forge." + key, def);
    }

    long promiseMs() {
        return Math.max(1, cfgInt("promise_hours", 12)) * 3600_000L;
    }

    /** Rebuilds the shrine and protection from the stored site. */
    private void refreshSite() {
        if (shrine != null) shrine.despawn();
        shrine = null;
        guarded = Set.of();
        box = null;
        AscendStore.Site s = store.forge();
        if (s == null) return;
        World w = Bukkit.getWorld(s.world);
        if (w == null) return;
        int r = (int) Math.ceil(plan.radius);
        box = new int[] {s.x - r, s.y + plan.minY, s.z - r, s.x + r, s.y + plan.height + 2, s.z + r};
        if ("active".equals(s.state)) {
            guarded = plan.solid(s.x, s.y, s.z);
            // A deployed v1 site's original arches/columns must stay protected until the owner rebuilds it.
            if (s.planVersion < plan.version) {
                Set<Long> old = new java.util.HashSet<>(guarded);
                Path file = Eventyr.get().getDataPath().resolve("placement_journal/ascend").resolve(s.job + ".plan.json");
                try {
                    PlacementJournal.Job job = new com.google.gson.Gson().fromJson(Files.readString(file), PlacementJournal.Job.class);
                    for (PlacementJournal.Cell c : job.cells) if (!c.after().startsWith("minecraft:air")) old.add(ForgePlan.key(c.x(), c.y(), c.z()));
                } catch (Exception e) {
                    // An unreadable old journal must not expose the existing temple to destruction.
                    for (int x = -13; x <= 13; x++) for (int z = -13; z <= 13; z++) for (int y = -6; y <= 24; y++)
                        old.add(ForgePlan.key(s.x + x, s.y + y, s.z + z));
                    Eventyr.get().getLogger().warning("Ascend Forge: protecting legacy site bounds; original journal could not be read: " + e);
                }
                guarded = old;
            }
            shrine = new Shrine(w, s.x, s.y, s.z, plan);
        }
    }

    /** Removes stray forge display entities near the site (after a code reload the old ones are still in the world). */
    private void sweep() {
        AscendStore.Site s = store == null ? null : store.forge();
        if (s == null) return;
        World w = Bukkit.getWorld(s.world);
        if (w == null || !w.isChunkLoaded(s.x >> 4, s.z >> 4)) return;
        for (Entity e : w.getNearbyEntities(new Location(w, s.x + 0.5, s.y + 12, s.z + 0.5), plan.radius + 2, plan.height + 4, plan.radius + 2)) {
            if (e.getPersistentDataContainer().has(Shrine.FX)) e.remove();
        }
    }

    private void tick() {
        age++;
        journal.tick(BLOCKS_PER_TICK, access);
        if (shrine != null) {
            boolean loaded = shrine.chunkLoaded();
            if (!shrine.spawned()) {
                if (loaded && age % 20 == 0 && shrine.watched(48) && on()) {
                    sweep();
                    shrine.spawn();
                }
            } else if (!loaded || !on() || age % 20 == 0 && !shrine.watched(64) && ceremony == null) {
                if (ceremony != null) ceremony.finish(true);
                ceremony = null;
                shrine.despawn();
            } else {
                shrine.tick(shrine.watched(32));
            }
        }
        if (ceremony != null && ceremony.tick()) ceremony = null;
        if (age % 600 == 0) autoPlace();
        if (age % 200 == 0) confirm.values().removeIf(v -> v < System.currentTimeMillis());
    }

    // ================================================================================================ placement

    private final LandmarkAccess access = new LandmarkAccess() {
        @Override
        public void finish(PlacementJournal.Job j, PlacementJournal.ChunkPos c) {
            if (centre(j, c)) jobDone(j, false);
        }

        @Override
        public void rolledBack(PlacementJournal.Job j, PlacementJournal.ChunkPos c) {
            if (centre(j, c)) jobDone(j, true);
        }
    };

    private static boolean centre(PlacementJournal.Job j, PlacementJournal.ChunkPos c) {
        return c.x() == Integer.parseInt(j.meta.get("cx")) && c.z() == Integer.parseInt(j.meta.get("cz"));
    }

    private void jobDone(PlacementJournal.Job j, boolean rolledBack) {
        AscendStore.Site s = store.forge();
        if (s == null || !j.id.equals(s.job)) return;
        boolean placing = "place".equals(j.meta.get("kind"));
        String msg;
        if (placing && !rolledBack) {
            store.commit(() -> s.state = "active");
            msg = "The Ascend Forge stands at " + s.world + " " + s.x + " " + s.y + " " + s.z + ".";
        } else if (placing) {
            store.commit(() -> store.setForge(null));
            msg = "The Ascend Forge placement was interrupted by a block change and rolled back.";
        } else if (!rolledBack) {
            store.commit(() -> store.setForge(null));
            msg = "The Ascend Forge was removed and the original ground restored.";
        } else {
            store.commit(() -> s.state = "active");
            msg = "Removing the Ascend Forge was interrupted; it is standing again.";
        }
        Eventyr.get().getLogger().info("Ascend Forge: " + msg);
        Player owner = Bukkit.getPlayer(OwnerControl.OWNER);
        if (owner != null) owner.sendMessage(Component.text(msg, GOLD));
        refreshSite();
    }

    /** Submits the plan at a floor centre. Returns null on success, else the reason. */
    String place(World w, int cx, int cy, int cz, boolean force, boolean auto) {
        if (!store.writable()) return "the forge ledger is read-only (see the server log)";
        if (store.forge() != null) return "a forge already exists (" + store.forge().state + ") - /ascendforge remove first";
        ForgePlan.Built b = plan.resolve(w, cx, cy, cz, force, auto);
        if (!b.problems().isEmpty()) {
            StringBuilder why = new StringBuilder("blocked by ");
            b.problems().entrySet().stream().limit(6).forEach(e -> why.append(e.getKey()).append(" x").append(e.getValue()).append(", "));
            return why.substring(0, why.length() - 2) + (force ? "" : " (use force to overwrite non-natural blocks; containers and bedrock are never touched)");
        }
        PlacementJournal.Job job = new PlacementJournal.Job(w.getUID(), Map.of("kind", "place", "cx", "" + (cx >> 4), "cz", "" + (cz >> 4)), b.cells(), b.chunks());
        if (!journal.submit(job)) return "the placement journal could not be written";
        AscendStore.Site s = new AscendStore.Site();
        s.planVersion = plan.version;
        s.world = w.getName();
        s.x = cx;
        s.y = cy;
        s.z = cz;
        s.placedAt = System.currentTimeMillis();
        s.job = job.id;
        s.state = "placing";
        s.auto = auto;
        if (!store.commit(() -> {
            store.setForge(s);
            store.markAutoUsed();
        })) return "the forge ledger could not be written";
        refreshSite();
        return null;
    }

    /**
     * Owner 2026-11-06: the forge stands "just in the pantheon". Picks the first spot near the Hall of All Gods whose
     * full footprint (forge plus margin) touches no Pantheon stroke, loads those void chunks and places it there as a
     * floating sky temple. Players reach it with /pantheon road forge.
     */
    private void placeInPantheon() {
        World w = Bukkit.getWorld(dk.ondskabensherre.eventyr.pantheon.PantheonModule.WORLD);
        if (w == null) return;
        var strokes = dk.ondskabensherre.eventyr.pantheon.PantheonPlan.build();
        int y = 97, half = (int) Math.ceil(plan.radius) + 3;
        int[][] dirs = {{-1, 0}, {1, 0}, {0, 1}, {-1, 1}, {1, 1}, {-1, -1}, {1, -1}, {0, -1}};
        for (int d = 60; d <= 240; d += 12) {
            for (int[] dir : dirs) {
                double len = Math.hypot(dir[0], dir[1]);
                int cx = (int) Math.round(dir[0] / len * d), cz = 12 + (int) Math.round(dir[1] / len * d);
                boolean free = true;
                for (var st : strokes) {
                    if (st.xx() >= cx - half && st.x() <= cx + half && st.zz() >= cz - half && st.z() <= cz + half
                            && st.yy() >= y + plan.minY - 2 && st.y() <= y + plan.height + 2) { free = false; break; }
                }
                if (!free) continue;
                for (int x = (cx - half) >> 4; x <= (cx + half) >> 4; x++)
                    for (int z = (cz - half) >> 4; z <= (cz + half) >> 4; z++) w.getChunkAt(x, z);
                String why = place(w, cx, y, cz, false, true);
                if (why == null) {
                    Eventyr.get().getLogger().info("Ascend Forge placed in the Pantheon at " + cx + "," + y + "," + cz);
                } else {
                    Eventyr.get().getLogger().warning("Ascend Forge: Pantheon spot " + cx + "," + cz + " refused: " + why);
                    autoGaveUp = true;
                }
                return;
            }
        }
        Eventyr.get().getLogger().warning("Ascend Forge: no free spot found in the Pantheon");
        autoGaveUp = true;
    }

    /** Where /pantheon road forge lands: on the arrival terrace, facing the grand stair. */
    public org.bukkit.Location arrival() {
        AscendStore.Site s = store == null ? null : store.forge();
        if (s == null || !"active".equals(s.state)) return null;
        World w = Bukkit.getWorld(s.world);
        if (w == null) return null;
        // Never send visitors into the void at a v1 site that has not yet been removed/replaced.
        if (s.planVersion < 2) return new Location(w, s.x + 0.5, s.y + 1.0, s.z + 8.5, 180f, 0f);
        return new Location(w, s.x + plan.arrival.getX() + 0.5, s.y + plan.arrival.getY(), s.z + plan.arrival.getZ() + 0.5, 180f, 0f);
    }

    /** Restores every block the forge replaced, skipping any a player has changed since. */
    String remove() {
        AscendStore.Site s = store.forge();
        if (s == null) return "there is no forge";
        if (!"active".equals(s.state)) return "the forge is busy (" + s.state + ")";
        World w = Bukkit.getWorld(s.world);
        if (w == null) return "world " + s.world + " is not loaded";
        Path file = Eventyr.get().getDataFolder().toPath().resolve("placement_journal/ascend").resolve(s.job + ".plan.json");
        PlacementJournal.Job original;
        try {
            original = new com.google.gson.Gson().fromJson(Files.readString(file), PlacementJournal.Job.class);
        } catch (Exception e) {
            return "the original placement plan is unreadable: " + e.getMessage();
        }
        for (PlacementJournal.ChunkPos c : original.chunks) if (!w.isChunkLoaded(c.x(), c.z())) return "stand at the forge so all of it is loaded";
        if (ceremony != null) ceremony.finish(true);
        ceremony = null;
        if (shrine != null) shrine.despawn();
        sweep();
        List<PlacementJournal.Cell> back = new ArrayList<>();
        for (PlacementJournal.Cell c : original.cells) {
            String now = w.getBlockAt(c.x(), c.y(), c.z()).getBlockData().getAsString();
            if (now.equals(c.after()) && !c.after().equals(c.before())) back.add(new PlacementJournal.Cell(c.x(), c.y(), c.z(), c.after(), c.before()));
        }
        PlacementJournal.Job job = new PlacementJournal.Job(w.getUID(), Map.of("kind", "remove", "cx", "" + (s.x >> 4), "cz", "" + (s.z >> 4)), back, original.chunks);
        if (!journal.submit(job)) return "the placement journal could not be written";
        store.commit(() -> {
            s.job = job.id;
            s.state = "removing";
        });
        refreshSite();
        return null;
    }

    /**
     * Places the forge once per server, on its own: at ascend_forge.location if set ("world,x,y,z", the floor centre),
     * otherwise on open natural ground 40-150 blocks from the main world's spawn (flat within 3 blocks, no trees,
     * water or player blocks). Never loads chunks: it waits until a player has the area loaded.
     */
    private void autoPlace() {
        if (!on() || autoGaveUp || store.forge() != null || store.autoUsed() || !store.writable()) return;
        String fixed = Eventyr.get().getConfig().getString("ascend_forge.location", "");
        if (fixed != null && !fixed.isBlank()) {
            String[] p = fixed.split(",");
            World w = p.length == 4 ? Bukkit.getWorld(p[0].trim()) : null;
            if (w == null) {
                Eventyr.get().getLogger().warning("Ascend Forge: ascend_forge.location must be \"world,x,y,z\" with a loaded world: " + fixed);
                autoGaveUp = true;
                return;
            }
            int x = Integer.parseInt(p[1].trim()), y = Integer.parseInt(p[2].trim()), z = Integer.parseInt(p[3].trim());
            if (!w.isChunkLoaded(x >> 4, z >> 4)) return;
            String why = place(w, x, y, z, false, false);
            if (why != null && !why.contains("unloaded")) {
                Eventyr.get().getLogger().warning("Ascend Forge: cannot place at the configured location: " + why);
                autoGaveUp = true;
            }
            return;
        }
        if (Eventyr.get().getConfig().getBoolean("ascend_forge.in_pantheon", true)) {
            placeInPantheon();
            return;
        }
        if (!Eventyr.get().getConfig().getBoolean("ascend_forge.auto_place", true)) return;
        World w = Bukkit.getWorlds().get(0);
        Location spawn = w.getSpawnLocation();
        if (w.getPlayers().stream().noneMatch(pl -> pl.getLocation().distanceSquared(spawn) < 200 * 200)) return;
        int fullChecks = 0;
        for (int d = 40; d <= 152; d += 16) {
            for (int k = 0; k < 12; k++) {
                double a = Math.toRadians(k * 30 + d);
                int cx = spawn.getBlockX() + (int) Math.round(Math.cos(a) * d), cz = spawn.getBlockZ() + (int) Math.round(Math.sin(a) * d);
                Integer y = flatGround(w, cx, cz);
                if (y == null) continue;
                if (++fullChecks > 3) return;
                if (place(w, cx, y, cz, false, true) == null) {
                    Eventyr.get().getLogger().info("Ascend Forge: placing automatically at " + w.getName() + " " + cx + " " + y + " " + cz);
                    return;
                }
            }
        }
    }

    /** Floor y for an open, flat, dry, natural site, or null. Cheap: 17 height samples, no chunk loads. */
    private Integer flatGround(World w, int cx, int cz) {
        int r = (int) Math.ceil(plan.radius);
        for (int dx = -r; dx <= r; dx += 16) for (int dz = -r; dz <= r; dz += 16) if (!w.isChunkLoaded((cx + dx) >> 4, (cz + dz) >> 4)) return null;
        for (int[] c : new int[][] {{-r, -r}, {r, -r}, {-r, r}, {r, r}}) if (!w.isChunkLoaded((cx + c[0]) >> 4, (cz + c[1]) >> 4)) return null;
        List<Integer> hs = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            double rad = i == 0 ? 0 : i <= 8 ? plan.radius * .5 : plan.radius;
            double a = Math.toRadians(i * 45);
            int x = cx + (int) Math.round(Math.cos(a) * rad), z = cz + (int) Math.round(Math.sin(a) * rad);
            Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
            if (top.isLiquid() || !ForgePlan.natural(top.getType(), true)) return null;
            hs.add(w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES));
        }
        int min = hs.stream().min(Integer::compare).orElse(0), max = hs.stream().max(Integer::compare).orElse(0);
        if (max - min > 3) return null;
        hs.sort(Integer::compare);
        return hs.get(hs.size() / 2);
    }

    // ================================================================================================ protection

    public boolean protectsBlast(Location at,double margin) {
        AscendStore.Site s=store==null?null:store.forge();
        return s!=null&&box!=null&&at.getWorld().getName().equals(s.world)
            &&at.getX()+margin>=box[0]-2&&at.getX()-margin<=box[3]+2
            &&at.getZ()+margin>=box[2]-2&&at.getZ()-margin<=box[5]+2;
    }
    private boolean inBox(Block b) {
        AscendStore.Site s = store.forge();
        return box != null && s != null && b.getWorld().getName().equals(s.world)
            && b.getX() >= box[0] && b.getY() >= box[1] && b.getZ() >= box[2] && b.getX() <= box[3] && b.getY() <= box[4] && b.getZ() <= box[5];
    }

    private boolean guarded(Block b) {
        if (!inBox(b)) return false;
        AscendStore.Site s = store.forge();
        return !"active".equals(s.state) || guarded.contains(ForgePlan.key(b.getX(), b.getY(), b.getZ()));
    }

    private static boolean builder(Player p) {
        return OwnerControl.owner(p) && p.getGameMode() == GameMode.CREATIVE;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        if (guarded(e.getBlock()) && !builder(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        AscendStore.Site s = store.forge();
        if (s != null && !"active".equals(s.state) && inBox(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (box != null) e.blockList().removeIf(this::guarded);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (box != null) e.blockList().removeIf(this::guarded);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (box != null && e.getBlocks().stream().anyMatch(this::guarded)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonBack(BlockPistonRetractEvent e) {
        if (box != null && e.getBlocks().stream().anyMatch(this::guarded)) e.setCancelled(true);
    }

    // ================================================================================================ the altar

    /** The endgame gate, reused as-is: Feral Steve defeated (Pantheon ladder) or awakened (awakening tier >= 1). */
    static boolean worthy(Player p) {
        return PantheonProgress.cleared(p).contains(PantheonGod.STEVE.id()) || Awakening.tier(p) >= 1;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClickEntity(PlayerInteractEntityEvent e) {
        if (shrine == null || !shrine.owns(e.getRightClicked())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        altar(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        // The gold heart block under the altar model is part of the altar too.
        if (a == Action.RIGHT_CLICK_BLOCK && shrine != null && e.getClickedBlock() != null) {
            Block b = e.getClickedBlock();
            if (b.getWorld() == shrine.world && Math.abs(b.getX() - shrine.x) <= 1 && Math.abs(b.getZ() - shrine.z) <= 1 && b.getY() == shrine.y + 3) {
                e.setCancelled(true);
                altar(e.getPlayer());
                return;
            }
        }
        ItemStack hand = e.getItem();
        if (hand != null && hand.getPersistentDataContainer().has(RECEIPT)) {
            e.setCancelled(true);
            showPacts(e.getPlayer(), false);
        }
    }

    private void altar(Player p) {
        long now = System.currentTimeMillis();
        Long last = clicked.get(p.getUniqueId());
        if (last != null && now - last < 400) return;
        clicked.put(p.getUniqueId(), now);
        if (!on()) {
            p.sendActionBar(Component.text("The Ascend Forge is resting.", DIM));
            return;
        }
        if (ceremony != null) {
            p.sendActionBar(Component.text("The forge is answering someone. Wait a moment.", PALE));
            return;
        }
        AscendStore.Pact ready = store.of(p.getUniqueId()).stream().filter(x -> AscendStore.READY.equals(x.status)).findFirst().orElse(null);
        if (ready != null) {
            startDelivery(p, ready);
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType() == Material.WRITABLE_BOOK || hand.getType() == Material.WRITTEN_BOOK) {
            offer(p, hand);
            return;
        }
        if (store.activeCount(p.getUniqueId()) > 0) {
            showPacts(p, true);
            return;
        }
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.BLOCKS, 0.8f, 1.2f);
        if (!worthy(p)) p.sendMessage(Component.text("The forge stays cold. Only those who have beaten Steve may write a pact here.", DIM));
        guide(p);
    }

    private void offer(Player p, ItemStack hand) {
        if (!store.writable()) {
            p.sendMessage(Component.text("The forge is sealed for repairs. Try again later.", NamedTextColor.RED));
            return;
        }
        if (!worthy(p)) {
            p.sendMessage(Component.text("The forge stays cold. Only those who have beaten Steve (or awakened) may write a pact.", DIM));
            p.playSound(p.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.5f, 0.8f);
            return;
        }
        int max = Math.max(1, cfgInt("max_active_pacts", 1));
        List<AscendStore.Pact> mine = store.of(p.getUniqueId()).stream().filter(AscendStore.Pact::active).toList();
        if (mine.size() >= max) {
            p.sendMessage(Component.text("You already have a pact in the forge (" + mine.get(0).id + ", " + mine.get(0).status + "). One at a time.", PALE));
            showPacts(p, false);
            return;
        }
        Book book = read(hand);
        String text = String.join("\n\n", book.pages);
        String plain = text.strip();
        int words = plain.isEmpty() ? 0 : plain.split("\\s+").length;
        int min = cfgInt("min_chars", 60), maxChars = cfgInt("max_chars", 12000);
        if (plain.length() < min || words < 10) {
            p.sendMessage(Component.text("Too little to forge from. Describe the weapon, how it looks and 2-4 abilities (at least " + min + " letters).", NamedTextColor.RED));
            p.sendMessage(rules());
            return;
        }
        if (plain.length() > maxChars) {
            p.sendMessage(Component.text("That is more than the forge can read (" + plain.length() + "/" + maxChars + " letters). Keep it to the weapon.", NamedTextColor.RED));
            return;
        }
        long now = System.currentTimeMillis();
        Long until = confirm.get(p.getUniqueId());
        int sig = hand.hashCode();
        if (until == null || until < now || confirmSig.getOrDefault(p.getUniqueId(), 0) != sig) {
            confirm.put(p.getUniqueId(), now + 10_000);
            confirmSig.put(p.getUniqueId(), sig);
            String name = book.title != null && !book.title.isBlank() ? "\"" + book.title + "\"" : "this book";
            p.sendMessage(Component.text("Offer " + name + " to the Ascend Forge? ", PALE)
                .append(Component.text(words + " words, " + book.pages.size() + " page" + (book.pages.size() == 1 ? "" : "s") + ".", DIM)));
            p.sendMessage(Component.text("Right-click the altar again within 10 seconds to seal the pact. The book is consumed; the developers build exactly what it says within " + cfgInt("promise_hours", 12) + " hours.", DIM));
            p.sendMessage(rules());
            p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.BLOCKS, 0.6f, 1.5f);
            return;
        }
        confirm.remove(p.getUniqueId());
        confirmSig.remove(p.getUniqueId());
        // Durable first: the pact (with the exact book) is on disk before the book leaves the player's hand.
        ItemStack offered = hand.clone();
        offered.setAmount(1);
        AscendStore.Pact pact = new AscendStore.Pact();
        pact.id = store.newId();
        pact.uuid = p.getUniqueId().toString();
        pact.name = p.getName();
        pact.submittedAt = now;
        pact.dueAt = now + promiseMs();
        pact.title = book.title;
        pact.pages = new ArrayList<>(book.pages);
        pact.book = Base64.getEncoder().encodeToString(offered.serializeAsBytes());
        pact.status = AscendStore.PENDING;
        pact.history.add(new AscendStore.Note(now, AscendStore.PENDING, "offered at the altar"));
        if (!store.commit(() -> store.pacts().add(pact))) {
            p.sendMessage(Component.text("The forge could not record your pact. Your book is untouched; tell the owner.", NamedTextColor.RED));
            return;
        }
        ItemStack inHand = p.getInventory().getItemInMainHand();
        if (inHand.isSimilar(hand)) inHand.setAmount(inHand.getAmount() - 1);
        else p.getInventory().removeItem(offered);
        PactNotes.write(pact);
        Eventyr.get().getLogger().info("Ascend Forge: new pact " + pact.id + " from " + p.getName() + " (" + words + " words), due " + PactNotes.when(pact.dueAt));
        Player owner = Bukkit.getPlayer(OwnerControl.OWNER);
        if (owner != null && owner != p) {
            owner.sendMessage(Component.text("New Ascension Pact " + pact.id + " from " + p.getName() + ". ", GOLD)
                .append(Component.text("[show]", PALE).clickEvent(ClickEvent.runCommand("/ascend show " + pact.id))));
        }
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other != p) other.sendMessage(Component.text("✦ " + p.getName() + " has offered a pact at the Ascend Forge.", PALE));
        }
        Component title = AscendLook.name("PACT SEALED");
        Component sub = Component.text("Pact " + pact.id + " · forged within " + cfgInt("promise_hours", 12) + " hours", PALE);
        ceremony = new Ceremony.Submit(shrine, p, offered, Ceremony.phrases(plain), () -> giveReceipt(pact), title, sub);
        p.sendMessage(Component.text("Your pact " + pact.id + " is sealed. The developers forge your weapon by hand within "
            + cfgInt("promise_hours", 12) + " hours (by " + PactNotes.when(pact.dueAt) + "). Right-click the altar or use /ascend pact to see how it is going.", GOLD));
    }

    private final Map<UUID, Integer> confirmSig = new HashMap<>();

    record Book(String title, List<String> pages) {}

    static Book read(ItemStack hand) {
        List<String> pages = new ArrayList<>();
        String title = null;
        if (hand.getItemMeta() instanceof BookMeta bm) {
            title = bm.hasTitle() ? bm.getTitle() : null;
            for (Component c : bm.pages()) pages.add(PlainTextComponentSerializer.plainText().serialize(c));
        } else if (hand.getItemMeta() instanceof WritableBookMeta wm) {
            pages.addAll(wm.getPages());
        }
        pages.replaceAll(String::strip);
        pages.removeIf(String::isEmpty);
        return new Book(title, pages);
    }

    private ItemStack receipt(AscendStore.Pact pact) {
        ItemStack s = new ItemStack(Material.PAPER);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", "ascension_pact"));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        s.setData(DataComponentTypes.ITEM_NAME, AscendLook.name("Ascension Pact"));
        String what = pact.title != null && !pact.title.isBlank() ? pact.title : first(pact.text(), 34);
        List<Component> lore = List.of(
            line("Pact " + pact.id + " · " + pact.name, PALE),
            line("\"" + what + "\"", DIM).decorate(TextDecoration.ITALIC),
            Component.empty(),
            line("Forged by hand within " + Math.round(promiseMs() / 3600_000.0) + " hours.", GOLD),
            line("Due " + PactNotes.when(pact.dueAt) + ".", GOLD),
            Component.empty(),
            line("Right-click to see how the forging goes.", DIM),
            line("Collect your weapon at the Ascend Forge.", DIM));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> pdc.set(RECEIPT, PersistentDataType.STRING, pact.id));
        return s;
    }

    private static Component line(String text, TextColor c) {
        return Component.text(text, c).decoration(TextDecoration.ITALIC, false);
    }

    private static String first(String text, int n) {
        String t = text.replaceAll("\\s+", " ").strip();
        return t.length() <= n ? t : t.substring(0, n - 1).strip() + "…";
    }

    private void giveReceipt(AscendStore.Pact pact) {
        Player p = Bukkit.getPlayer(pact.owner());
        if (p != null && p.isOnline()) ReturnTickets.give(p, receipt(pact));
        else store.commit(() -> pact.receiptOwed = true);
    }

    // ================================================================================================ delivery

    private void startDelivery(Player p, AscendStore.Pact pact) {
        ItemStack weapon = forged(pact);
        if (weapon == null) {
            p.sendMessage(Component.text("Your weapon is ready, but the forge cannot find it in this version of the server. The owner has been told.", NamedTextColor.RED));
            Eventyr.get().getLogger().warning("Ascend Forge: pact " + pact.id + " is ready but item " + pact.itemId + " cannot be created");
            return;
        }
        Component title = AscendLook.name("ASCENDED");
        Component sub = weapon.getData(DataComponentTypes.ITEM_NAME) != null ? weapon.getData(DataComponentTypes.ITEM_NAME) : Component.text(pact.itemId, PALE);
        ceremony = new Ceremony.Deliver(shrine, p, weapon, () -> completeDelivery(p, pact, weapon), title, sub);
    }

    private ItemStack forged(AscendStore.Pact pact) {
        if (pact.itemId == null) return null;
        ItemStack weapon = ItemModule.get().create(pact.itemId, 1);
        if (weapon == null) return null;
        weapon.editPersistentDataContainer(pdc -> {
            pdc.set(AscendLook.OWNER, PersistentDataType.STRING, pact.uuid);
            pdc.set(AscendLook.OWNER_NAME, PersistentDataType.STRING, pact.name);
            pdc.set(AscendLook.PACT, PersistentDataType.STRING, pact.id);
        });
        AscendLook.bindLore(weapon);
        return weapon;
    }

    /** The single commit point: the ledger says delivered before the item exists in the player's inventory. */
    private boolean completeDelivery(Player p, AscendStore.Pact pact, ItemStack weapon) {
        if (!AscendStore.READY.equals(pact.status)) return false;
        long now = System.currentTimeMillis();
        if (!store.commit(() -> {
            pact.status = AscendStore.DELIVERED;
            pact.deliveredAt = now;
            pact.history.add(new AscendStore.Note(now, AscendStore.DELIVERED, "collected at the altar"));
        })) {
            p.sendMessage(Component.text("The forge could not record the delivery. Nothing was lost; try again in a moment.", NamedTextColor.RED));
            return false;
        }
        ReturnTickets.give(p, weapon);
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s != null && pact.id.equals(s.getPersistentDataContainer().get(RECEIPT, PersistentDataType.STRING))) p.getInventory().setItem(i, null);
        }
        PactNotes.write(pact);
        Component name = weapon.getData(DataComponentTypes.ITEM_NAME);
        for (Player other : Bukkit.getOnlinePlayers()) {
            other.sendMessage(Component.text("✦ " + p.getName() + " received an Ascended weapon: ", PALE).append(name == null ? Component.text(pact.itemId) : name));
        }
        Eventyr.get().getLogger().info("Ascend Forge: delivered " + pact.itemId + " for pact " + pact.id + " to " + p.getName());
        return true;
    }

    // ================================================================================================ join / quit

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(Eventyr.get(), () -> {
            if (!p.isOnline()) return;
            for (AscendStore.Pact pact : store.of(p.getUniqueId())) {
                if (!pact.inbox.isEmpty()) {
                    List<String> lines = List.copyOf(pact.inbox);
                    if (store.commit(() -> pact.inbox.clear())) for (String l : lines) p.sendMessage(Component.text(l, PALE));
                }
                if (pact.receiptOwed && store.commit(() -> pact.receiptOwed = false)) ReturnTickets.give(p, receipt(pact));
                if (AscendStore.REJECTED.equals(pact.status) && !pact.bookReturned) returnBook(p, pact);
                if (AscendStore.READY.equals(pact.status)) {
                    p.sendMessage(Component.text("✦ Your Ascended weapon is ready. Right-click the Ascend Forge to receive it." + where(), GOLD));
                }
            }
        }, 60);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (ceremony != null && ceremony.player.equals(e.getPlayer())) {
            ceremony.finish(true);
            ceremony = null;
        }
        confirm.remove(e.getPlayer().getUniqueId());
        clicked.remove(e.getPlayer().getUniqueId());
    }

    private void tell(AscendStore.Pact pact, String text) {
        Player p = Bukkit.getPlayer(pact.owner());
        if (p != null && p.isOnline()) p.sendMessage(Component.text(text, PALE));
        else store.commit(() -> pact.inbox.add(text));
    }

    private void returnBook(Player p, AscendStore.Pact pact) {
        if (!store.commit(() -> pact.bookReturned = true)) return;
        ItemStack book;
        try {
            book = ItemStack.deserializeBytes(Base64.getDecoder().decode(pact.book));
        } catch (Exception ex) {
            book = new ItemStack(Material.WRITABLE_BOOK);
            if (book.getItemMeta() instanceof WritableBookMeta wm) {
                wm.setPages(pact.pages.isEmpty() ? List.of("") : pact.pages);
                book.setItemMeta(wm);
            }
        }
        ReturnTickets.give(p, book);
        p.sendMessage(Component.text("Your book for pact " + pact.id + " has been returned to you.", PALE));
    }

    // ================================================================================================ player info

    private String where() {
        AscendStore.Site s = store.forge();
        return s == null || !"active".equals(s.state) ? "" : " (" + s.world + " " + s.x + " " + (s.y + 1) + " " + s.z + ")";
    }

    static String span(long ms) {
        long m = Math.max(0, ms) / 60_000;
        long h = m / 60;
        return h > 0 ? h + "h " + (m % 60) + "m" : (m % 60) + "m";
    }

    private Component countdown(AscendStore.Pact p) {
        long now = System.currentTimeMillis();
        String state = switch (p.status) {
            case AscendStore.PENDING -> "Received. Waiting for the developers.";
            case AscendStore.APPROVED -> "Approved by the owner. The forge is heating.";
            case AscendStore.BUILDING -> "Being forged right now.";
            case AscendStore.READY -> "Ready! Right-click the Ascend Forge to receive it.";
            case AscendStore.DELIVERED -> "Delivered " + PactNotes.when(p.deliveredAt) + ".";
            default -> "Rejected.";
        };
        Component out = Component.text(p.id + " ", GOLD).append(Component.text(state, PALE));
        if (p.active() && !AscendStore.READY.equals(p.status)) {
            out = out.append(Component.newline());
            if (now <= p.dueAt) {
                out = out.append(Component.text("  Promised within " + Math.round(promiseMs() / 3600_000.0) + " hours: " + span(p.dueAt - now) + " left (due " + PactNotes.when(p.dueAt) + ").", DIM));
            } else {
                out = out.append(Component.text("  Running late by " + span(now - p.dueAt) + ". The developers have been told; it is still coming.", NamedTextColor.RED));
            }
        }
        String last = p.history.isEmpty() ? null : p.history.get(p.history.size() - 1).note;
        if (last != null && !last.isBlank() && !"offered at the altar".equals(last)) out = out.append(Component.newline()).append(Component.text("  Note: " + last, DIM));
        return out;
    }

    void showPacts(Player p, boolean atAltar) {
        List<AscendStore.Pact> mine = store.of(p.getUniqueId());
        if (mine.isEmpty()) {
            p.sendMessage(Component.text("You have no pact. Write your dream weapon in a Book and Quill and offer it at the Ascend Forge." + where(), PALE));
            return;
        }
        p.sendMessage(Component.text("— Your Ascension Pacts —", GOLD));
        mine.stream().sorted((a, b) -> Long.compare(b.submittedAt, a.submittedAt)).limit(5).forEach(x -> p.sendMessage(countdown(x)));
        if (atAltar) p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.BLOCKS, 0.8f, 1.4f);
    }

    static Component rules() {
        return Component.text("Write: the weapon type, how it looks, and 2-4 abilities. No admin powers, no instakill-everything, no griefing. The owner may tune the balance.", AscendLook.DIM);
    }

    void guide(Player p) {
        List<Component> pages = List.of(
            Component.text("THE ASCEND FORGE\n\n", TextColor.color(0x8A5A00)).decorate(TextDecoration.BOLD)
                .append(Component.text("Write the weapon you dream of in a Book and Quill and offer it here.\n\nThe developers forge exactly that, by hand, within "
                    + cfgInt("promise_hours", 12) + " hours. It comes back as an Ascended weapon, bound to you.", NamedTextColor.BLACK).decoration(TextDecoration.BOLD, false)),
            Component.text("WHAT TO WRITE\n\n", TextColor.color(0x8A5A00)).decorate(TextDecoration.BOLD)
                .append(Component.text("- The weapon type: sword, bow, scythe, staff...\n- How it looks: shape, colours, glow\n- 2 to 4 abilities: what each does and when\n- Its name, if you have one", NamedTextColor.BLACK).decoration(TextDecoration.BOLD, false)),
            Component.text("THE RULES\n\n", TextColor.color(0x8A5A00)).decorate(TextDecoration.BOLD)
                .append(Component.text("- No admin powers\n- No instakill-everything\n- No griefing or world damage\n- The owner may tune the balance\n- One pact at a time\n\nOnly those who have beaten Steve may write.", NamedTextColor.BLACK).decoration(TextDecoration.BOLD, false)),
            Component.text("HOW\n\n", TextColor.color(0x8A5A00)).decorate(TextDecoration.BOLD)
                .append(Component.text("Hold the book and right-click the altar, then right-click again to seal the pact. You get an Ascension Pact receipt.\n\n/ascend pact or a right-click on the altar shows the countdown.", NamedTextColor.BLACK).decoration(TextDecoration.BOLD, false)));
        p.openBook(net.kyori.adventure.inventory.Book.book(Component.text("The Ascend Forge"), Component.text("The Forge"), pages));
    }

    // ================================================================================================ commands

    static boolean admin(CommandSender s) {
        return OwnerControl.owner(s) || s instanceof ConsoleCommandSender || s instanceof RemoteConsoleCommandSender;
    }

    private void registerCommands() {
        CommandHub.register(Commands.literal("ascend")
            .executes(c -> ascend(c.getSource().getSender(), ""))
            .then(Commands.argument("args", StringArgumentType.greedyString())
                .suggests((c, b) -> {
                    String in = b.getRemaining();
                    int start = in.lastIndexOf(' ') + 1;
                    var next = b.createOffset(b.getStart() + start);
                    String partial = in.substring(start).toLowerCase(Locale.ROOT);
                    for (String v : completions(c.getSource().getSender(), in.substring(0, start).trim())) {
                        if (v.toLowerCase(Locale.ROOT).startsWith(partial)) next.suggest(v);
                    }
                    return next.buildFuture();
                })
                .executes(c -> ascend(c.getSource().getSender(), StringArgumentType.getString(c, "args")))), "The Ascend Forge: your pact, and the owner's queue");
        CommandHub.register(Commands.literal("ascendforge")
            .requires(s -> admin(s.getSender()))
            .executes(c -> forge(c.getSource().getSender(), "info"))
            .then(Commands.argument("args", StringArgumentType.greedyString())
                .suggests((c, b) -> {
                    for (String v : List.of("place", "place force", "remove", "info")) if (v.startsWith(b.getRemaining().toLowerCase(Locale.ROOT))) b.suggest(v);
                    return b.buildFuture();
                })
                .executes(c -> forge(c.getSource().getSender(), StringArgumentType.getString(c, "args")))), "Place or remove the Ascend Forge (owner)");
    }

    private List<String> completions(CommandSender s, String before) {
        String[] w = before.isBlank() ? new String[0] : before.toLowerCase(Locale.ROOT).split("\\s+");
        boolean admin = admin(s);
        if (w.length == 0) return admin ? List.of("pact", "where", "guide", "list", "show", "read", "status", "deliver", "reject") : List.of("pact", "where", "guide");
        if (!admin) return List.of();
        List<String> ids = store.byDue().stream().map(p -> p.id).limit(40).toList();
        return switch (w[0]) {
            case "list" -> w.length == 1 ? List.of("all") : List.of();
            case "show", "read", "reject" -> w.length == 1 ? ids : List.of();
            case "status" -> w.length == 1 ? ids : w.length == 2 ? List.of("pending", "approved", "building") : List.of();
            case "deliver" -> w.length == 1 ? ids : w.length == 2
                ? Eventyr.get().content().items.values().stream().filter(ItemDef::isAscended).map(d -> d.id).sorted().toList() : List.of("force");
            default -> List.of();
        };
    }

    private int ascend(CommandSender s, String args) {
        String[] a = args.isBlank() ? new String[0] : args.trim().split("\\s+");
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        if (sub.isEmpty() || sub.equals("pact") || sub.equals("where") || sub.equals("guide")) {
            if (!(s instanceof Player p)) {
                s.sendMessage(Component.text("/ascend list | show <id> | read <id> | status <id> <pending|approved|building> [note] | deliver <id> <item_id> [force] | reject <id> <reason>", PALE));
                return 1;
            }
            if (sub.equals("where")) {
                String w = where();
                p.sendMessage(Component.text(w.isEmpty() ? "The Ascend Forge has not been raised yet." : "The Ascend Forge stands at" + w + ".", PALE));
            } else if (sub.equals("guide")) {
                guide(p);
            } else {
                showPacts(p, false);
                if (sub.isEmpty() && admin(s)) p.sendMessage(Component.text("Owner: /ascend list | show | read | status | deliver | reject, /ascendforge place|remove|info", DIM));
            }
            return 1;
        }
        if (!admin(s)) {
            s.sendMessage(Component.text("Only the owner can do that. Try /ascend pact.", NamedTextColor.RED));
            return 0;
        }
        switch (sub) {
            case "list" -> list(s, a.length > 1 && a[1].equalsIgnoreCase("all"));
            case "show" -> show(s, a.length > 1 ? store.find(a[1]) : null);
            case "read" -> {
                AscendStore.Pact p = a.length > 1 ? store.find(a[1]) : null;
                if (p == null) s.sendMessage(Component.text("No such pact.", NamedTextColor.RED));
                else if (s instanceof Player pl) {
                    List<Component> pages = new ArrayList<>();
                    pages.add(Component.text(p.id + "\n" + p.name + "\n" + p.status + "\n\ndue " + PactNotes.when(p.dueAt)));
                    for (String page : p.pages) pages.add(Component.text(page));
                    pl.openBook(net.kyori.adventure.inventory.Book.book(Component.text(p.id), Component.text(p.name), pages));
                } else s.sendMessage(Component.text(p.text()));
            }
            case "status" -> status(s, a);
            case "deliver" -> deliver(s, a);
            case "reject" -> reject(s, a);
            default -> s.sendMessage(Component.text("Unknown. /ascend list | show | read | status | deliver | reject", NamedTextColor.RED));
        }
        return 1;
    }

    private void list(CommandSender s, boolean all) {
        long now = System.currentTimeMillis();
        List<AscendStore.Pact> rows = store.byDue();
        long active = rows.stream().filter(AscendStore.Pact::active).count();
        s.sendMessage(Component.text("— Ascend Forge queue: " + active + " active, sorted by due time —", GOLD));
        int finished = 0;
        for (AscendStore.Pact p : rows) {
            if (!p.active()) {
                if (!all || ++finished > 15) continue;
            }
            boolean late = p.overdue(now);
            String due = p.active()
                ? (AscendStore.READY.equals(p.status) ? "ready for pickup" : late ? "OVERDUE " + span(now - p.dueAt) : "due in " + span(p.dueAt - now))
                : p.status + " " + PactNotes.when(p.deliveredAt > 0 ? p.deliveredAt : p.submittedAt);
            TextColor c = late ? NamedTextColor.RED : p.active() ? PALE : DIM;
            s.sendMessage(Component.text(p.id, GOLD).clickEvent(ClickEvent.runCommand("/ascend show " + p.id)).hoverEvent(HoverEvent.showText(Component.text("Show " + p.id)))
                .append(Component.text("  " + p.name + "  " + p.status + "  " + due + "  (" + PactNotes.when(p.dueAt) + ")", c)));
        }
        if (!all && rows.size() > active) s.sendMessage(Component.text((rows.size() - active) + " finished pacts hidden; /ascend list all", DIM));
    }

    private void show(CommandSender s, AscendStore.Pact p) {
        if (p == null) {
            s.sendMessage(Component.text("No such pact. /ascend list", NamedTextColor.RED));
            return;
        }
        long now = System.currentTimeMillis();
        s.sendMessage(Component.text("— " + p.id + " · " + p.name + " · " + p.status + " —", GOLD));
        s.sendMessage(Component.text("Submitted " + PactNotes.when(p.submittedAt) + ", due " + PactNotes.when(p.dueAt)
            + (p.overdue(now) ? " (OVERDUE " + span(now - p.dueAt) + ")" : ""), p.overdue(now) ? NamedTextColor.RED : PALE));
        if (p.title != null) s.sendMessage(Component.text("Title: " + p.title, PALE));
        if (p.itemId != null) s.sendMessage(Component.text("Item: " + p.itemId, PALE));
        String text = p.text();
        s.sendMessage(Component.text(text.length() > 700 ? text.substring(0, 700) + " …" : text, NamedTextColor.WHITE));
        s.sendMessage(Component.text("[read the whole book]", GOLD).clickEvent(ClickEvent.runCommand("/ascend read " + p.id))
            .append(Component.text("  history: " + p.history.size() + " entries; notes file " + p.id + ".md", DIM)));
    }

    private void status(CommandSender s, String[] a) {
        if (a.length < 3) {
            s.sendMessage(Component.text("/ascend status <id> <pending|approved|building> [note]", NamedTextColor.RED));
            return;
        }
        AscendStore.Pact p = store.find(a[1]);
        String st = a[2].toLowerCase(Locale.ROOT);
        if (p == null) {
            s.sendMessage(Component.text("No such pact.", NamedTextColor.RED));
            return;
        }
        if (!Set.of(AscendStore.PENDING, AscendStore.APPROVED, AscendStore.BUILDING).contains(st)) {
            s.sendMessage(Component.text("Status must be pending, approved or building. Use /ascend deliver or /ascend reject for the rest.", NamedTextColor.RED));
            return;
        }
        if (!p.active() || AscendStore.READY.equals(p.status)) {
            s.sendMessage(Component.text(p.id + " is " + p.status + "; its status can no longer change that way.", NamedTextColor.RED));
            return;
        }
        String note = a.length > 3 ? String.join(" ", java.util.Arrays.copyOfRange(a, 3, a.length)) : "";
        if (!store.commit(() -> {
            p.status = st;
            p.history.add(new AscendStore.Note(System.currentTimeMillis(), st, note));
        })) {
            s.sendMessage(Component.text("Could not save.", NamedTextColor.RED));
            return;
        }
        PactNotes.write(p);
        String text = switch (st) {
            case AscendStore.APPROVED -> "✦ Your pact " + p.id + " was approved by the owner. The forge is heating.";
            case AscendStore.BUILDING -> "✦ Your weapon for pact " + p.id + " is being forged right now.";
            default -> "✦ Your pact " + p.id + " is back in the queue.";
        };
        tell(p, note.isBlank() ? text : text + " Note: " + note);
        s.sendMessage(Component.text(p.id + " -> " + st + ".", GOLD));
    }

    private void deliver(CommandSender s, String[] a) {
        if (a.length < 3) {
            s.sendMessage(Component.text("/ascend deliver <id> <item_id> [force]", NamedTextColor.RED));
            return;
        }
        AscendStore.Pact p = store.find(a[1]);
        String item = a[2].toLowerCase(Locale.ROOT).replace("eventyr:", "");
        boolean force = a.length > 3 && a[3].equalsIgnoreCase("force");
        if (p == null || !p.active()) {
            s.sendMessage(Component.text(p == null ? "No such pact." : p.id + " is " + p.status + ".", NamedTextColor.RED));
            return;
        }
        ItemDef def = Eventyr.get().content().items.get(item);
        if (def == null || ItemModule.get().template(item, 1) == null) {
            s.sendMessage(Component.text("Unknown item " + item + ". Deploy it first (content/items.json + pack).", NamedTextColor.RED));
            return;
        }
        if (!def.isAscended() && !force) {
            s.sendMessage(Component.text(item + " has rarity " + def.rarity + ", not ascended. Add force to deliver it anyway.", NamedTextColor.RED));
            return;
        }
        long now = System.currentTimeMillis();
        if (!store.commit(() -> {
            p.itemId = item;
            p.status = AscendStore.READY;
            p.history.add(new AscendStore.Note(now, AscendStore.READY, "forged as " + item));
        })) {
            s.sendMessage(Component.text("Could not save.", NamedTextColor.RED));
            return;
        }
        PactNotes.write(p);
        s.sendMessage(Component.text(p.id + " is ready: " + item + ". " + p.name + " collects it at the altar.", GOLD));
        Player pl = Bukkit.getPlayer(p.owner());
        if (pl != null && shrine != null && shrine.spawned() && ceremony == null && shrine.near(pl.getLocation(), 24)) {
            pl.sendMessage(Component.text("✦ The Ascend Forge answers your pact...", GOLD));
            startDelivery(pl, p);
        } else {
            tell(p, "✦ Your Ascended weapon (pact " + p.id + ") is ready. Right-click the Ascend Forge to receive it." + where());
        }
    }

    private void reject(CommandSender s, String[] a) {
        if (a.length < 3) {
            s.sendMessage(Component.text("/ascend reject <id> <reason>", NamedTextColor.RED));
            return;
        }
        AscendStore.Pact p = store.find(a[1]);
        if (p == null || !p.active()) {
            s.sendMessage(Component.text(p == null ? "No such pact." : p.id + " is " + p.status + ".", NamedTextColor.RED));
            return;
        }
        String reason = String.join(" ", java.util.Arrays.copyOfRange(a, 2, a.length));
        if (!store.commit(() -> {
            p.status = AscendStore.REJECTED;
            p.history.add(new AscendStore.Note(System.currentTimeMillis(), AscendStore.REJECTED, reason));
        })) {
            s.sendMessage(Component.text("Could not save.", NamedTextColor.RED));
            return;
        }
        PactNotes.write(p);
        Player pl = Bukkit.getPlayer(p.owner());
        if (pl != null && pl.isOnline()) {
            pl.sendMessage(Component.text("Your pact " + p.id + " was not accepted: " + reason, NamedTextColor.RED));
            pl.sendMessage(Component.text("You may write a new one and offer it again.", PALE));
            returnBook(pl, p);
        } else {
            tell(p, "Your pact " + p.id + " was not accepted: " + reason + " Your book has been returned; you may write a new one.");
        }
        s.sendMessage(Component.text(p.id + " rejected; the book goes back to " + p.name + ".", GOLD));
    }

    private int forge(CommandSender s, String args) {
        String[] a = args.trim().toLowerCase(Locale.ROOT).split("\\s+");
        switch (a[0]) {
            case "place" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage(Component.text("Stand where the altar should go and run it in game.", NamedTextColor.RED));
                    return 0;
                }
                Location l = p.getLocation();
                String why = place(p.getWorld(), l.getBlockX(), l.getBlockY() - 1, l.getBlockZ(), a.length > 1 && a[1].equals("force"), false);
                s.sendMessage(why == null
                    ? Component.text("Raising the Ascend Forge here (floor at y " + (l.getBlockY() - 1) + "). Step back; it takes a few seconds.", GOLD)
                    : Component.text("Cannot place: " + why, NamedTextColor.RED));
                return why == null ? 1 : 0;
            }
            case "remove" -> {
                String why = remove();
                s.sendMessage(why == null ? Component.text("Removing the Ascend Forge and restoring the ground.", GOLD) : Component.text("Cannot remove: " + why, NamedTextColor.RED));
                return why == null ? 1 : 0;
            }
            default -> {
                AscendStore.Site site = store.forge();
                s.sendMessage(Component.text(site == null
                    ? "No Ascend Forge yet" + (store.autoUsed() ? " (auto placement already used)." : ". It places itself near spawn once, or use /ascendforge place.")
                    : "Ascend Forge: " + site.state + " at " + site.world + " " + site.x + " " + site.y + " " + site.z + (site.auto ? " (auto)" : "") + ", since " + PactNotes.when(site.placedAt), GOLD));
                long active = store.pacts().stream().filter(AscendStore.Pact::active).count();
                s.sendMessage(Component.text(active + " active pacts, " + store.pacts().size() + " total. Ledger " + (store.writable() ? "OK" : "READ-ONLY"), PALE));
                return 1;
            }
        }
    }
}
