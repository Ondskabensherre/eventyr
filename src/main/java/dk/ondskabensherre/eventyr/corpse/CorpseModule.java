package dk.ondskabensherre.eventyr.corpse;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Death keeps nothing but the Wayfarer's Journal: everything else (with its slots and all xp) goes into a corpse,
 * a lying {@link Mannequin} with the player's skin at a safe spot near the death. Owner and teammates loot it through a
 * shared 54-slot window ("Take all" restores the original slots); a player who killed the owner may take only the
 * mythic (asked from MythicModule). Corpses persist in plugins/Eventyr/corpses/&lt;id&gt;.dat; an empty corpse crumbles.
 * A corpse left alone for corpses.ghost_after_minutes grows a {@link Ghost} that defends it.
 *
 * <p>Item safety: the file is the truth, the entities are only a picture of it. The loot window never holds real items
 * (every click on it is cancelled and the module moves the stack itself). A new corpse is written to disk before the
 * dead player's data is saved; after looting, the looter is saved before the corpse, so a crash can at worst repeat
 * a transfer but never lose one.
 */
public final class CorpseModule implements Module, Listener {

    /** Entity PDC: corpse id on the body and its hitbox. */
    static final NamespacedKey CORPSE = Keys.key("corpse");
    /** Entity PDC: corpse id on its ghost. */
    static final NamespacedKey GHOST = Keys.key("corpse_ghost");
    /** Entity PDC on the body: number of items inside (for the look-at HUD). */
    public static final NamespacedKey CORPSE_ITEMS = Keys.key("corpse_items");
    /** Entity PDC on the body: when the owner died, epoch millis (for the look-at HUD). */
    public static final NamespacedKey CORPSE_CREATED = Keys.key("corpse_created");
    private static final NamespacedKey JOURNAL = Keys.key("journal");
    private static final NamespacedKey POCKET_RETURN = Keys.key("pocket_return");
    private static final NamespacedKey COLOSSEUM_DEATH = Keys.key("colosseum_death");
    private static final TextColor BONE = TextColor.color(0xD9D2C3);
    private static final TextColor MUTED = TextColor.color(0x8A8A8A);

    private final Map<UUID, Corpse> corpses = new ConcurrentHashMap<>();
    /** Ids of corpse files that could not be read: their bodies are left alone and the files are kept. */
    private final Set<UUID> unreadable = ConcurrentHashMap.newKeySet();
    private final Map<UUID, CorpseMenu> menus = new HashMap<>();
    private final Map<UUID, Ghost> ghosts = new HashMap<>();
    private final Map<UUID, Location> lastGround = new HashMap<>();
    private final Set<UUID> dirtyCorpses = new LinkedHashSet<>();
    private final Set<UUID> dirtyLooters = new LinkedHashSet<>();
    private final Set<UUID> deleteLater = new LinkedHashSet<>();
    private ExecutorService io;
    private Path dir;
    private BukkitTask maintenance;
    private BukkitTask groundTracker;
    private BukkitTask flushTask;

    enum Access { NONE, MYTHIC_ONLY, FULL }

    public static CorpseModule get() {
        return Eventyr.get().module(CorpseModule.class);
    }

    /** Where the owner's most recent corpse lies, or null. Safe to call from any thread. */
    public static Location corpseLocation(UUID owner) {
        Eventyr plugin = Eventyr.get();
        CorpseModule m = plugin == null ? null : plugin.module(CorpseModule.class);
        if (m == null) return null;
        Corpse best = null;
        for (Corpse c : m.corpses.values()) {
            if (c.owner.equals(owner) && (best == null || c.created > best.created)) best = c;
        }
        return best == null ? null : best.location();
    }

    /** Number of corpses lying in the world (for /eventyr status). */
    public static int count() {
        CorpseModule m = Eventyr.get().module(CorpseModule.class);
        return m == null ? 0 : m.corpses.size();
    }

    @Override
    public void enable() {
        Eventyr plugin = Eventyr.get();
        dir = plugin.getDataPath().resolve("corpses");
        io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Eventyr-corpses");
            t.setDaemon(true);
            return t;
        });
        load();
        maintenance = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTaskTimer(plugin, this::maintain, 40L, 100L);
        groundTracker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTaskTimer(plugin, this::trackGround, 60L, 40L);
        beacons = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTaskTimer(plugin, this::beacons, 20L, 10L);
    }

    @Override
    public void disable() {
        if (maintenance != null) maintenance.cancel();
        if (groundTracker != null) groundTracker.cancel();
        if (beacons != null) beacons.cancel();
        if (flushTask != null) flushTask.cancel();
        for (Ghost g : new ArrayList<>(ghosts.values())) g.remove();
        ghosts.clear();
        for (CorpseMenu menu : new ArrayList<>(menus.values())) {
            for (HumanEntity h : new ArrayList<>(menu.getInventory().getViewers())) h.closeInventory();
        }
        menus.clear();
        flush();
        io.shutdown();
        try {
            if (!io.awaitTermination(10, TimeUnit.SECONDS)) Eventyr.get().getLogger().warning("Corpse saves did not finish in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ death

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (pdc.has(COLOSSEUM_DEATH)) {
            // a Colosseum run: the player keeps everything and no corpse is made
            pdc.remove(COLOSSEUM_DEATH);
            e.setKeepInventory(true);
            e.setKeepLevel(true);
            e.getDrops().clear();
            e.setShouldDropExperience(false);
            e.setDroppedExp(0);
            return;
        }
        if (e.getKeepInventory()) return; // keepInventory gamerule or another plugin decided

        Map<Integer, ItemStack> items = new TreeMap<>();
        List<ItemStack> loose = new ArrayList<>();
        List<ItemStack> seen = new ArrayList<>();
        // 1. the cursor and the inputs of an open workstation: vanilla would drop them on the ground after this event
        ItemStack cursor = p.getItemOnCursor();
        if (!cursor.isEmpty()) {
            loose.add(cursor.clone());
            p.setItemOnCursor(null);
        }
        InventoryView view = p.getOpenInventory();
        takeWorkstationInputs(view, loose);
        // 2. close any other window first, so e.g. a backpack writes its contents back into its item before we take it
        if (view.getType() != InventoryType.CRAFTING) {
            p.closeInventory(InventoryCloseEvent.Reason.DEATH);
            ItemStack late = p.getItemOnCursor();
            if (!late.isEmpty()) {
                loose.add(late.clone());
                p.setItemOnCursor(null);
            }
        }
        // 3. the inventory itself, slot by slot; items other plugins asked to keep stay where they are
        List<ItemStack> keep = new ArrayList<>();
        for (ItemStack k : e.getItemsToKeep()) if (k != null && !k.isEmpty()) keep.add(k.clone());
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i <= 40; i++) {
            ItemStack s = inv.getItem(i);
            if (s == null || s.isEmpty()) continue;
            ItemStack copy = s.clone();
            seen.add(copy);
            if (isJournal(copy) || consume(keep, copy)) continue;
            inv.setItem(i, null);
            if (!copy.containsEnchantment(Enchantment.VANISHING_CURSE)) items.put(i, copy);
        }
        // 4. drops that other plugins added and that are not copies of inventory items (a head, a token, ...)
        for (ItemStack d : e.getDrops()) {
            if (d == null || d.isEmpty() || similarToAny(d, seen) || similarToAny(d, loose)) continue;
            loose.add(d.clone());
        }
        e.getDrops().clear();
        int overflow = Corpse.OVERFLOW;
        for (ItemStack s : loose) {
            if (isJournal(s) && inv.addItem(s).isEmpty()) continue;
            if (s.containsEnchantment(Enchantment.VANISHING_CURSE)) continue;
            items.put(overflow++, s);
        }

        int xp = Math.max(0, p.calculateTotalExperiencePoints());
        e.setKeepInventory(true);
        e.setKeepLevel(false);
        e.setShouldDropExperience(false);
        e.setDroppedExp(0);
        e.setNewExp(0);
        e.setNewLevel(0);
        e.setNewTotalExp(0);
        p.setLevel(0);
        p.setExp(0);
        p.setTotalExperience(0);
        if (items.isEmpty() && xp <= 0) {
            savePlayer(p);
            return;
        }

        Player killer = p.getKiller();
        Location at = safeSpot(p, p.getLocation());
        Corpse c = new Corpse(UUID.randomUUID(), p.getUniqueId(), p.getName(),
                killer != null && !killer.equals(p) ? killer.getUniqueId() : null, System.currentTimeMillis(), at, items, xp);
        corpses.put(c.id, c);
        try {
            spawnBody(c, ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
        } catch (RuntimeException ex) {
            // the items are safe in the file; the maintenance task grows the body later
            Eventyr.get().getLogger().log(Level.WARNING, "Could not spawn the body of corpse " + c.id, ex);
        }
        writeNow(c);
        savePlayer(p);
        p.sendMessage(Component.text("Your corpse lies at " + at.getBlockX() + ", " + at.getBlockY() + ", " + at.getBlockZ()
                + " (" + worldName(at.getWorld()) + "). Your journal remembers the spot.", BONE));
    }

    /** Takes the input slots of an open crafting grid / workstation (results are not real items). */
    private static void takeWorkstationInputs(InventoryView view, List<ItemStack> into) {
        Inventory top = view.getTopInventory();
        if (top instanceof CraftingInventory grid
                && (view.getType() == InventoryType.CRAFTING || view.getType() == InventoryType.WORKBENCH)) {
            ItemStack[] matrix = grid.getMatrix();
            boolean any = false;
            for (ItemStack s : matrix) {
                if (s != null && !s.isEmpty()) { into.add(s.clone()); any = true; }
            }
            if (any) grid.setMatrix(new ItemStack[matrix.length]);
            return;
        }
        int[] inputs = switch (view.getType()) {
            case ANVIL, GRINDSTONE, CARTOGRAPHY, MERCHANT, ENCHANTING -> new int[]{0, 1};
            case SMITHING, SMITHING_NEW, LOOM -> new int[]{0, 1, 2};
            case STONECUTTER, BEACON -> new int[]{0};
            default -> new int[0];
        };
        for (int slot : inputs) {
            if (slot >= top.getSize()) continue;
            ItemStack s = top.getItem(slot);
            if (s == null || s.isEmpty()) continue;
            into.add(s.clone());
            top.setItem(slot, null);
        }
    }

    /** Removes one stack equal to {@code s} (same item and amount) from {@code list}; true if there was one. */
    private static boolean consume(List<ItemStack> list, ItemStack s) {
        for (int i = 0; i < list.size(); i++) {
            ItemStack k = list.get(i);
            if (k.getAmount() == s.getAmount() && k.isSimilar(s)) {
                list.remove(i);
                return true;
            }
        }
        return false;
    }

    private static boolean similarToAny(ItemStack s, List<ItemStack> list) {
        for (ItemStack k : list) if (k.isSimilar(s)) return true;
        return false;
    }

    private static void savePlayer(Player p) {
        try {
            p.saveData();
        } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save player data of " + p.getName(), ex);
        }
    }

    private static boolean isJournal(ItemStack s) {
        return s != null && !s.isEmpty() && s.getPersistentDataContainer().has(JOURNAL);
    }

    private static String worldName(World w) {
        return switch (w.getEnvironment()) {
            case NETHER -> "the Nether";
            case THE_END -> "the End";
            default -> w.getName().equals(Bukkit.getWorlds().getFirst().getName()) ? "the Overworld" : w.getName();
        };
    }

    // ------------------------------------------------------------------ safe spot

    /** The pocket-dimension return point if set, else the death spot moved out of the void or lava onto solid ground. */
    private Location safeSpot(Player p, Location death) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        String pocket = pdc.get(POCKET_RETURN, PersistentDataType.STRING);
        if (pocket != null) {
            pdc.remove(POCKET_RETURN);
            Location back = parse(pocket, death.getYaw());
            if (back != null) {
                Location ground = down(back.getWorld(), back.getBlockX(), back.getBlockY(), back.getBlockZ(), 32, true);
                return ground != null ? withYaw(ground, death.getYaw()) : back;
            }
        }
        World w = death.getWorld();
        int min = w.getMinHeight();
        int x = death.getBlockX(), z = death.getBlockZ();
        int y = Math.max(min + 1, Math.min(w.getMaxHeight() - 2, death.getBlockY()));
        boolean bad = death.getY() < min || isLava(w.getBlockAt(x, y, z)) || isLava(w.getBlockAt(x, y - 1, z));
        boolean wet = liquid(w.getBlockAt(x, y, z)) || liquid(w.getBlockAt(x, y - 1, z)) && !w.getBlockAt(x, y, z).getType().isSolid();
        if (!bad && !wet) {
            Location ground = down(w, x, y, z, 64, false);
            if (ground != null) return withYaw(ground, death.getYaw());
        }
        // in water or lava: the nearest dry shore around the surface (a sea floor corpse was as good as gone)
        int surface = y;
        if (wet || bad) {
            while (surface < w.getMaxHeight() - 2 && liquid(w.getBlockAt(x, surface + 1, z))) surface++;
        }
        for (int r = 1; r <= 24; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int cx = x + dx, cz = z + dz;
                    if (!w.isChunkLoaded(cx >> 4, cz >> 4)) continue;
                    // shores: only a few blocks around the surface, never a sea floor or a cave under it
                    Location spot = (wet || bad) && death.getY() >= min ? down(w, cx, surface + 6, cz, 12, false) : column(w, cx, surface, cz);
                    if (spot != null) return withYaw(spot, death.getYaw());
                }
            }
        }
        // open water: the body floats on the surface where you went down
        if (liquid(w.getBlockAt(x, surface, z)) && !isLava(w.getBlockAt(x, surface, z)) && !w.getBlockAt(x, surface + 1, z).getType().isSolid()) {
            return withYaw(new Location(w, x + 0.5, surface + 0.75, z + 0.5), death.getYaw());
        }
        Location last = lastGround.get(p.getUniqueId());
        if (last != null && last.getWorld().equals(w)) return last.clone();
        return w.getSpawnLocation();
    }

    /** First standable spot in a column: around {@code y} first, then the surface (needed for void deaths). */
    private static Location column(World w, int x, int y, int z) {
        Location near = down(w, x, Math.min(w.getMaxHeight() - 2, y + 8), z, 32, false);
        if (near != null) return near;
        if (w.getEnvironment() == World.Environment.NETHER) return null;
        int top = w.getHighestBlockYAt(x, z);
        return top > w.getMinHeight() && standable(w, x, top + 1, z, false) ? new Location(w, x + 0.5, top + 1, z + 0.5) : null;
    }

    private static Location down(World w, int x, int y, int z, int depth, boolean water) {
        for (int yy = y; yy > Math.max(w.getMinHeight(), y - depth); yy--) {
            if (standable(w, x, yy, z, water)) return new Location(w, x + 0.5, yy, z + 0.5);
        }
        return null;
    }

    private static boolean standable(World w, int x, int y, int z, boolean water) {
        if (y - 1 < w.getMinHeight() || y + 1 >= w.getMaxHeight()) return false;
        Block floor = w.getBlockAt(x, y - 1, z), feet = w.getBlockAt(x, y, z), head = w.getBlockAt(x, y + 1, z);
        if (!floor.getType().isSolid() || floor.getType() == Material.MAGMA_BLOCK || isLava(feet) || isLava(head)) return false;
        boolean feetOk = feet.isPassable() && (!feet.isLiquid() || water && feet.getType() == Material.WATER);
        return feetOk && head.isPassable();
    }

    private static boolean isLava(Block b) {
        return b.getType() == Material.LAVA;
    }

    /** Water or lava, incl. kelp, seagrass and bubble columns (they stand in water). */
    private static boolean liquid(Block b) {
        Material m = b.getType();
        return b.isLiquid() || m == Material.KELP || m == Material.KELP_PLANT || m == Material.SEAGRASS
                || m == Material.TALL_SEAGRASS || m == Material.BUBBLE_COLUMN
                || b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wl && wl.isWaterlogged();
    }

    private static Location withYaw(Location l, float yaw) {
        l.setYaw(yaw);
        return l;
    }

    private static Location parse(String raw, float yaw) {
        String[] parts = raw.split(",");
        if (parts.length < 4) return null;
        World w = Bukkit.getWorld(parts[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), Double.parseDouble(parts[3]), yaw, 0);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void trackGround() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || !p.isOnGround() || p.isInLava()) continue;
            Location l = p.getLocation();
            if (standable(l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), false)) lastGround.put(p.getUniqueId(), l);
        }
    }

    // ------------------------------------------------------------------ bodies

    private void spawnBody(Corpse c, ResolvableProfile profile) {
        Location at = c.location();
        if (at == null) return;
        Pose lying = Mannequin.validPoses().contains(Pose.SLEEPING) ? Pose.SLEEPING : Pose.SWIMMING;
        Mannequin body = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setProfile(profile);
            if (Mannequin.validPoses().contains(lying)) m.setPose(lying, true);
            m.setRotation(c.yaw, 0);
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setGravity(false);
            m.setSilent(true);
            m.setPersistent(true);
            m.setRemoveWhenFarAway(false);
            m.setCollidable(false);
            m.customName(Component.text("Corpse of " + c.ownerName, BONE));
            m.setCustomNameVisible(true);
            m.setDescription(description(c));
            PersistentDataContainer pdc = m.getPersistentDataContainer();
            pdc.set(CORPSE, PersistentDataType.STRING, c.id.toString());
            pdc.set(CORPSE_ITEMS, PersistentDataType.INTEGER, c.itemCount());
            pdc.set(CORPSE_CREATED, PersistentDataType.LONG, c.created);
        });
        Interaction hitbox = at.getWorld().spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(1.6f);
            i.setInteractionHeight(0.6f);
            i.setResponsive(true);
            i.setPersistent(true);
            i.getPersistentDataContainer().set(CORPSE, PersistentDataType.STRING, c.id.toString());
        });
        c.body = body.getUniqueId();
        c.hitbox = hitbox.getUniqueId();
    }

    private static ResolvableProfile profileOf(Corpse c) {
        return ResolvableProfile.resolvableProfile().uuid(c.owner).name(c.ownerName).build();
    }

    private static Component description(Corpse c) {
        int n = c.itemCount();
        return Component.text(n + (n == 1 ? " item" : " items") + (c.xp > 0 ? " · " + c.xp + " xp" : ""), MUTED);
    }

    private void refreshBody(Corpse c) {
        if (c.body != null && Bukkit.getEntity(c.body) instanceof Mannequin m) {
            m.setDescription(description(c));
            m.getPersistentDataContainer().set(CORPSE_ITEMS, PersistentDataType.INTEGER, c.itemCount());
        }
    }

    private org.bukkit.scheduler.BukkitTask beacons;

    /**
     * Unlooted corpses are easy to find (owner, 2026-11-02): the body glows through walls and a beam of light rises
     * from it into the sky, seen from far away (forced particles), until the corpse is emptied.
     */
    private void beacons() {
        for (Corpse c : corpses.values()) {
            Location at = c.location();
            if (at == null || !at.isChunkLoaded()) continue;
            if (c.body != null && Bukkit.getEntity(c.body) instanceof Mannequin m && !m.isGlowing()) m.setGlowing(true);
            boolean near = false;
            for (Player p : at.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(at) < 256 * 256) { near = true; break; }
            }
            if (!near) continue;
            World w = at.getWorld();
            double top = Math.min(w.getMaxHeight(), at.getY() + 60);
            for (double y = at.getY() + 1.2; y < top; y += 1.6) {
                w.spawnParticle(Particle.END_ROD, at.getX(), y, at.getZ(), 1, 0.04, 0.3, 0.04, 0, null, true);
            }
            w.spawnParticle(Particle.DUST, at.getX(), at.getY() + 0.6, at.getZ(), 4, 0.4, 0.2, 0.4, 0,
                    new Particle.DustOptions(org.bukkit.Color.fromRGB(0xFF5A4A), 1.6f), true);
        }
    }

    /** Every corpse of {@code owner}, oldest first: corpse id -> where it lies. */
    public static java.util.Map<String, Location> corpseSpots(UUID owner) {
        java.util.Map<String, Location> out = new java.util.LinkedHashMap<>();
        Eventyr plugin = Eventyr.get();
        CorpseModule m = plugin == null ? null : plugin.module(CorpseModule.class);
        if (m == null) return out;
        m.corpses.values().stream().filter(c -> c.owner.equals(owner))
                .sorted(java.util.Comparator.comparingLong(c -> c.created))
                .forEach(c -> { Location l = c.location(); if (l != null) out.put(c.id.toString(), l); });
        return out;
    }

    /** Respawns missing bodies and grows ghosts for corpses in loaded chunks. */
    private void maintain() {
        long ghostAfter = Eventyr.get().getConfig().getLong("corpses.ghost_after_minutes", 20) * 60_000L;
        long now = System.currentTimeMillis();
        ghosts.values().removeIf(g -> {
            if (g.alive()) return false;
            g.remove();
            return true;
        });
        for (Corpse c : corpses.values()) {
            if (!entitiesLoaded(c)) continue;
            ensureBody(c);
            if (!c.ghostLaid && ghostAfter >= 0 && now - c.created >= ghostAfter && !ghosts.containsKey(c.id)) {
                Location home = c.location();
                if (home != null) ghosts.put(c.id, new Ghost(this, c, home, profileOf(c)));
            }
        }
    }

    private static boolean entitiesLoaded(Corpse c) {
        World w = Bukkit.getWorld(c.world);
        if (w == null) return false;
        int cx = (int) Math.floor(c.x) >> 4, cz = (int) Math.floor(c.z) >> 4;
        if (!w.isChunkLoaded(cx, cz)) return false;
        Chunk chunk = w.getChunkAt(cx, cz);
        return chunk.isEntitiesLoaded();
    }

    private void ensureBody(Corpse c) {
        Entity body = c.body == null ? null : Bukkit.getEntity(c.body);
        Entity hit = c.hitbox == null ? null : Bukkit.getEntity(c.hitbox);
        if (body != null && body.isValid() && hit != null && hit.isValid()) return;
        if (body != null) body.remove();
        if (hit != null) hit.remove();
        spawnBody(c, profileOf(c));
        markDirty(c);
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity ent : e.getEntities()) {
            PersistentDataContainer pdc = ent.getPersistentDataContainer();
            if (pdc.has(GHOST)) { ent.remove(); continue; }
            String id = pdc.get(CORPSE, PersistentDataType.STRING);
            if (id == null) continue;
            UUID cid = uuid(id);
            if (cid != null && unreadable.contains(cid)) continue;
            Corpse c = cid == null ? null : corpses.get(cid);
            // a body is only a picture of the corpse file: stale or duplicate pictures go
            if (c == null || !(ent.getUniqueId().equals(c.body) || ent.getUniqueId().equals(c.hitbox))) ent.remove();
        }
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent e) {
        for (Entity ent : e.getEntities()) {
            String id = ent.getPersistentDataContainer().get(GHOST, PersistentDataType.STRING);
            if (id == null) continue;
            UUID cid = uuid(id);
            Ghost g = cid == null ? null : ghosts.remove(cid);
            if (g != null) g.remove();
            else ent.remove();
        }
    }

    private static UUID uuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ looting

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEntityEvent e) {
        String id = e.getRightClicked().getPersistentDataContainer().get(CORPSE, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Input.claim(e.getPlayer()); // the use-item click that may follow is not an ability
        if (e.getHand() != EquipmentSlot.HAND) return;
        UUID cid = uuid(id);
        if (cid != null && unreadable.contains(cid)) {
            e.getPlayer().sendActionBar(Component.text("This corpse could not be read; ask an admin.", NamedTextColor.RED));
            return;
        }
        Corpse c = cid == null ? null : corpses.get(cid);
        if (c == null) {
            e.getRightClicked().remove();
            return;
        }
        open(e.getPlayer(), c);
    }

    private void open(Player p, Corpse c) {
        if (p.isDead()) return;
        if (access(p, c) == Access.NONE) {
            p.sendActionBar(Component.text("This is not your corpse.", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.BLOCK_CHEST_LOCKED, 0.6f, 1.2f);
            return;
        }
        CorpseMenu menu = menus.computeIfAbsent(c.id, k -> new CorpseMenu(c));
        p.openInventory(menu.getInventory());
        p.playSound(p.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 0.8f, 0.7f);
    }

    Access access(Player p, Corpse c) {
        if (p.getUniqueId().equals(c.owner)) return Access.FULL;
        if (teammates(p, c)) return Access.FULL;
        // anyone may loot anyone's corpse (owner, 2026-11-02); mythics still follow MythicModule.canLoot
        return Access.FULL;
    }

    /** Owner or same scoreboard team as the owner (works while the owner is offline). */
    boolean friendly(Player p, Corpse c) {
        return p.getUniqueId().equals(c.owner) || teammates(p, c);
    }

    private static boolean teammates(Player p, Corpse c) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Team mine = board.getEntryTeam(p.getName());
        return mine != null && mine.equals(board.getEntryTeam(c.ownerName));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof CorpseMenu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        int size = e.getView().getTopInventory().getSize();
        if (raw < 0 || raw >= size) {
            // the player's own inventory works normally; nothing can ever be put into a corpse
            InventoryAction a = e.getAction();
            if (a != InventoryAction.MOVE_TO_OTHER_INVENTORY && a != InventoryAction.COLLECT_TO_CURSOR) e.setCancelled(false);
            return;
        }
        // the second half of a double click would take the next stack that moved into this slot
        if (e.getClick() == ClickType.DOUBLE_CLICK) return;
        Corpse c = corpses.get(menu.corpseId);
        Access access = c == null || p.isDead() ? Access.NONE : access(p, c);
        if (access == Access.NONE) {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTask(Eventyr.get(), () -> p.closeInventory());
            return;
        }
        boolean changed;
        if (raw == CorpseMenu.CLOSE) {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTask(Eventyr.get(), () -> p.closeInventory());
            return;
        } else if (raw == CorpseMenu.TAKE_ALL) {
            changed = takeAll(p, c, access);
        } else if (raw == CorpseMenu.XP) {
            changed = takeXp(p, c, access);
        } else {
            int slot = menu.corpseSlot(raw);
            changed = slot >= 0 && c.items.containsKey(slot) && take(p, c, access, slot, true);
        }
        if (changed) afterChange(c, p);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof CorpseMenu)) return;
        int size = e.getView().getTopInventory().getSize();
        for (int slot : e.getRawSlots()) if (slot < size) { e.setCancelled(true); return; }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof CorpseMenu menu)) return;
        if (e.getInventory().getViewers().size() <= 1) menus.remove(menu.corpseId, menu);
    }

    private boolean take(Player p, Corpse c, Access access, int slot, boolean feedback) {
        ItemStack s = c.items.get(slot);
        if (s == null) return false;
        if (!mayTake(p, c, access, s)) {
            if (feedback) {
                p.sendActionBar(Component.text(access == Access.MYTHIC_ONLY
                        ? "You may only take the mythic you fought for." : "That mythic is not yours to take.", NamedTextColor.RED));
            }
            return false;
        }
        int before = s.getAmount();
        int moved = transfer(p.getInventory(), c, slot, p.getUniqueId().equals(c.owner));
        if (moved == 0 && feedback) p.sendActionBar(Component.text("Your inventory is full.", NamedTextColor.RED));
        else if (moved < before && feedback) p.sendActionBar(Component.text("Only " + moved + " fit.", NamedTextColor.YELLOW));
        return moved > 0;
    }

    /**
     * Moves one corpse stack into {@code inv}: into its original slot if {@code originalSlot} and that slot is free,
     * else wherever it fits. What does not fit stays in the corpse.
     * @return how many items moved
     */
    static int transfer(Inventory inv, Corpse c, int slot, boolean originalSlot) {
        ItemStack s = c.items.get(slot);
        if (s == null || s.isEmpty()) {
            c.items.remove(slot);
            return 0;
        }
        int amount = s.getAmount();
        if (originalSlot && slot <= 40 && slot < inv.getSize()) {
            ItemStack there = inv.getItem(slot);
            if (there == null || there.isEmpty()) {
                inv.setItem(slot, s.clone());
                c.items.remove(slot);
                return amount;
            }
        }
        Map<Integer, ItemStack> left = inv.addItem(s.clone());
        int remaining = 0;
        for (ItemStack l : left.values()) remaining += l.getAmount();
        if (remaining <= 0) {
            c.items.remove(slot);
            return amount;
        }
        int moved = Math.max(0, amount - remaining);
        if (moved > 0) s.setAmount(remaining);
        return moved;
    }

    private boolean mayTake(Player p, Corpse c, Access access, ItemStack s) {
        if (dk.ondskabensherre.eventyr.mythic.WatcherRewards.unique(ItemModule.idOf(s)))
            return access == Access.FULL && dk.ondskabensherre.eventyr.mythic.WatcherRewards.valid(p,s);
        ItemDef def = ItemModule.defOf(s);
        boolean mythic = def != null && def.isMythic();
        if (!mythic) return access == Access.FULL;
        if (p.getUniqueId().equals(c.owner)) return true;
        return canLootMythic(p, s, c.owner);
    }

    /** MythicModule.canLoot(Player, ItemStack, UUID) if the mythic module is built; otherwise only the owner may. */
    private static boolean canLootMythic(Player looter, ItemStack mythic, UUID owner) {
        try {
            Method m = Class.forName("dk.ondskabensherre.eventyr.mythic.MythicModule")
                    .getMethod("canLoot", Player.class, ItemStack.class, UUID.class);
            return Boolean.TRUE.equals(m.invoke(null, looter, mythic.clone(), owner));
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "MythicModule.canLoot failed", e);
            return false;
        }
    }

    private boolean takeAll(Player p, Corpse c, Access access) {
        boolean any = false;
        boolean owner = p.getUniqueId().equals(c.owner);
        // original slots first so armor goes back on and the hotbar is where it was
        if (owner) {
            for (int slot : new ArrayList<>(c.items.keySet())) {
                if (slot > 40) continue;
                ItemStack there = p.getInventory().getItem(slot);
                if ((there == null || there.isEmpty()) && take(p, c, access, slot, false)) any = true;
            }
        }
        for (int slot : new ArrayList<>(c.items.keySet())) any |= take(p, c, access, slot, false);
        if (access == Access.FULL) any |= takeXp(p, c, access);
        if (!c.items.isEmpty() && access == Access.FULL) {
            p.sendActionBar(Component.text("Some items did not fit; they stay in the corpse.", NamedTextColor.YELLOW));
        }
        return any;
    }

    private boolean takeXp(Player p, Corpse c, Access access) {
        if (access != Access.FULL || c.xp <= 0) return false;
        int xp = c.xp;
        c.xp = 0;
        p.giveExp(xp, false);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 0.8f);
        return true;
    }

    private void afterChange(Corpse c, Player looter) {
        if (looter.getUniqueId().equals(c.owner)) AdvancementModule.event(looter, "loot_own_corpse");
        dirtyLooters.add(looter.getUniqueId());
        Location at = c.location();
        if (at != null) at.getWorld().playSound(at, Sound.ITEM_BUNDLE_REMOVE_ONE, 0.7f, 0.9f);
        if (c.isEmpty()) {
            crumble(c);
            scheduleFlush();
            return;
        }
        CorpseMenu menu = menus.get(c.id);
        if (menu != null) menu.render(c);
        refreshBody(c);
        markDirty(c);
    }

    /** The corpse is empty: it falls apart into dust and its file is deleted (after the looter is saved). */
    private void crumble(Corpse c) {
        corpses.remove(c.id);
        dirtyCorpses.remove(c.id);
        CorpseMenu menu = menus.remove(c.id);
        if (menu != null) {
            for (HumanEntity h : new ArrayList<>(menu.getInventory().getViewers())) {
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTask(Eventyr.get(), () -> h.closeInventory());
            }
        }
        Ghost g = ghosts.remove(c.id);
        if (g != null) g.remove();
        for (UUID u : new UUID[]{c.body, c.hitbox}) {
            Entity ent = u == null ? null : Bukkit.getEntity(u);
            if (ent != null) ent.remove();
        }
        Location at = c.location();
        if (at != null) {
            World w = at.getWorld();
            Location mid = at.clone().add(0, 0.25, 0);
            w.spawnParticle(Particle.BLOCK, mid, 40, 0.6, 0.15, 0.6, 0, Material.BONE_BLOCK.createBlockData());
            w.spawnParticle(Particle.SOUL, mid, 8, 0.5, 0.2, 0.5, 0.02);
            w.spawnParticle(Particle.ASH, mid, 30, 0.7, 0.3, 0.7, 0);
            w.playSound(mid, Sound.BLOCK_BONE_BLOCK_BREAK, 1f, 0.6f);
            w.playSound(mid, Sound.PARTICLE_SOUL_ESCAPE, 1f, 0.8f);
        }
        deleteLater.add(c.id);
    }

    // ------------------------------------------------------------------ ghosts

    Corpse corpse(UUID id) {
        return corpses.get(id);
    }

    /** Called by a ghost the first time it attacks someone for its corpse. */
    void ghostDefended(Corpse c) {
        if (c.ghostState == 2) return;
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) {
            AdvancementModule.discover(owner, "echo_corpse");
            owner.sendMessage(Component.text("Your echo is defending your corpse.", TextColor.color(0x9FE8E0)));
            c.ghostState = 2;
        } else {
            c.ghostState = 1;
        }
        markDirty(c);
    }

    @EventHandler
    public void onGhostDeath(EntityDeathEvent e) {
        String id = e.getEntity().getPersistentDataContainer().get(GHOST, PersistentDataType.STRING);
        if (id == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        UUID cid = uuid(id);
        if (cid == null) return;
        Ghost g = ghosts.remove(cid);
        if (g != null) g.stop();
        Corpse c = corpses.get(cid);
        if (c != null) {
            c.ghostLaid = true;
            markDirty(c);
        }
        Location at = e.getEntity().getLocation().add(0, 1, 0);
        at.getWorld().spawnParticle(Particle.SOUL, at, 20, 0.3, 0.6, 0.3, 0.05);
        at.getWorld().playSound(at, Sound.ENTITY_VEX_DEATH, 1f, 0.6f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBodyDamage(EntityDamageEvent e) {
        // bodies are invulnerable already; this also stops /damage, explosions and the void from touching them
        if (e.getEntity().getPersistentDataContainer().has(CORPSE)) e.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        for (Corpse c : corpses.values()) {
            if (c.owner.equals(p.getUniqueId()) && c.ghostState == 1) {
                AdvancementModule.discover(p, "echo_corpse");
                c.ghostState = 2;
                markDirty(c);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastGround.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ storage

    private void load() {
        try {
            Files.createDirectories(dir);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.dat")) {
                for (Path f : files) {
                    try {
                        Corpse c = Corpse.fromBytes(Files.readAllBytes(f));
                        corpses.put(c.id, c);
                    } catch (IOException | RuntimeException ex) {
                        String name = f.getFileName().toString();
                        UUID id = uuid(name.substring(0, name.length() - 4));
                        if (id != null) unreadable.add(id);
                        Eventyr.get().getLogger().log(Level.SEVERE, "Corpse file " + name + " could not be read; it is kept untouched", ex);
                    }
                }
            }
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Could not read the corpses folder", e);
        }
        if (!corpses.isEmpty()) Eventyr.get().getLogger().info("Loaded " + corpses.size() + " corpses");
    }

    private void markDirty(Corpse c) {
        dirtyCorpses.add(c.id);
        scheduleFlush();
    }

    private void scheduleFlush() {
        if (flushTask != null) return;
        flushTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.corpse.CorpseModule").runTask(Eventyr.get(), () -> {
            flushTask = null;
            flush();
        });
    }

    /** Saves looters first, then changed corpses, then deletes crumbled ones: a crash can never lose items. */
    private void flush() {
        for (UUID u : dirtyLooters) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) savePlayer(p);
        }
        dirtyLooters.clear();
        for (UUID id : dirtyCorpses) {
            Corpse c = corpses.get(id);
            if (c != null) save(c);
        }
        dirtyCorpses.clear();
        for (UUID id : deleteLater) {
            Path file = dir.resolve(id + ".dat");
            io.execute(() -> {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ex) {
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not delete " + file, ex);
                }
            });
        }
        deleteLater.clear();
    }

    /** Serializes on the main thread (item bytes need it) and writes on the corpse I/O thread. */
    private void save(Corpse c) {
        byte[] data = serialize(c);
        if (data == null) return;
        io.execute(() -> write(c.id, data));
    }

    /** Writes a new corpse right away (its items have just left the player). Falls back to the I/O thread. */
    private void writeNow(Corpse c) {
        byte[] data = serialize(c);
        if (data == null) return;
        if (!write(c.id, data)) io.execute(() -> write(c.id, data));
    }

    private static byte[] serialize(Corpse c) {
        try {
            return c.toBytes();
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Could not serialize corpse " + c.id, e);
            return null;
        }
    }

    private boolean write(UUID id, byte[] data) {
        Path file = dir.resolve(id + ".dat");
        Path tmp = dir.resolve(id + ".tmp");
        try {
            Files.createDirectories(dir);
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Could not save corpse " + id, ex);
            return false;
        }
    }

    // ------------------------------------------------------------------ self-test

    /**
     * Self-check for /eventyr selftest: a fake corpse made from a test inventory (dummy owner) survives the binary
     * format and a file round trip, restores into an inventory with every item accounted for (also when the
     * inventory is partly or completely full) and maps every slot into the loot window. Touches no real corpse.
     * @return problems found; empty when everything matched
     */
    public static List<String> selfTest() {
        List<String> problems = new ArrayList<>();
        UUID owner = new UUID(0x5E1F7E57L, 0xC0A95EL);
        Map<Integer, ItemStack> items = new TreeMap<>();
        items.put(0, new ItemStack(Material.DIAMOND, 64));
        items.put(4, new ItemStack(Material.COOKED_BEEF, 13));
        items.put(9, new ItemStack(Material.OAK_LOG, 37));
        items.put(22, new ItemStack(Material.ENDER_PEARL, 16));
        items.put(35, new ItemStack(Material.TORCH, 1));
        items.put(36, new ItemStack(Material.ELYTRA));
        items.put(39, new ItemStack(Material.CARVED_PUMPKIN));
        items.put(40, new ItemStack(Material.SHIELD));
        ItemStack enchanted = new ItemStack(Material.FISHING_ROD);
        enchanted.addUnsafeEnchantment(Enchantment.LURE, 3);
        items.put(7, enchanted);
        ItemModule im = ItemModule.get();
        if (im != null) {
            int slot = 10;
            for (String id : Eventyr.get().content().items.keySet()) {
                ItemStack custom = im.create(id, 1);
                if (custom != null) items.put(slot++, custom);
                if (slot > 12) break;
            }
        }
        for (int i = 0; i < 12; i++) items.put(Corpse.OVERFLOW + i, new ItemStack(Material.COBBLESTONE, 1 + i));
        World w = Bukkit.getWorlds().getFirst();
        Corpse original = new Corpse(UUID.randomUUID(), owner, "SelfTest", null, System.currentTimeMillis(),
                w.getSpawnLocation(), items, 1234);
        List<Count> expected = tally(original.items.values());

        Corpse copy;
        try {
            byte[] bytes = original.toBytes();
            copy = Corpse.fromBytes(bytes);
            Path dir = Eventyr.get().getDataPath().resolve("corpses");
            Files.createDirectories(dir);
            Path file = dir.resolve("selftest-" + original.id + ".bin");
            try {
                Files.write(file, bytes);
                Corpse fromFile = Corpse.fromBytes(Files.readAllBytes(file));
                String d = diff(expected, tally(fromFile.items.values()));
                if (d != null) problems.add("file round trip changed the items: " + d);
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (IOException | RuntimeException e) {
            problems.add("serialization threw " + e);
            return problems;
        }
        if (!copy.id.equals(original.id) || !copy.owner.equals(owner) || copy.xp != 1234 || !copy.ownerName.equals("SelfTest")) {
            problems.add("header fields changed in the round trip");
        }
        if (!copy.items.keySet().equals(original.items.keySet())) problems.add("slots changed in the round trip");
        for (Map.Entry<Integer, ItemStack> e : original.items.entrySet()) {
            ItemStack back = copy.items.get(e.getKey());
            // isSimilar compares the type and the whole data-component patch, so any real change to an item shows here
            if (back == null || back.getAmount() != e.getValue().getAmount() || !back.isSimilar(e.getValue())) {
                problems.add("slot " + e.getKey() + " (" + describe(e.getValue()) + ") changed in the round trip");
            }
        }

        // menu: every item visible exactly once (overflow beyond the visible slots waits its turn)
        CorpseMenu menu = new CorpseMenu(copy);
        Set<Integer> visible = new HashSet<>();
        for (int s = 0; s < 54; s++) {
            int cs = menu.corpseSlot(s);
            if (cs >= 0 && !visible.add(cs)) problems.add("corpse slot " + cs + " shown twice");
        }
        for (int s : copy.items.keySet()) {
            if (s <= 40 && !visible.contains(s)) problems.add("inventory slot " + s + " not shown in the menu");
        }

        // restore into a free inventory with one taken slot: everything arrives, nothing is created
        Inventory inv = Bukkit.createInventory(null, 54);
        ItemStack blocker = new ItemStack(Material.STONE, 1);
        inv.setItem(0, blocker.clone());
        for (int slot : new ArrayList<>(copy.items.keySet())) transfer(inv, copy, slot, true);
        List<ItemStack> after = new ArrayList<>(java.util.Arrays.asList(inv.getContents()));
        after.addAll(copy.items.values());
        List<Count> expectedWithBlocker = tally(original.items.values());
        add(expectedWithBlocker, blocker);
        String restored = diff(expectedWithBlocker, tally(after));
        if (restored != null) problems.add("restore lost or duplicated items: " + restored);
        if (!copy.items.isEmpty()) problems.add("restore left " + copy.items.size() + " stacks behind in a roomy inventory");
        ItemStack boots = inv.getItem(36);
        if (boots == null || boots.getType() != Material.ELYTRA) problems.add("original slot 36 not restored");
        ItemStack first = inv.getItem(0);
        if (first == null || first.getType() != Material.STONE) problems.add("a taken original slot was overwritten");

        // a completely full inventory takes nothing and the corpse keeps everything
        Corpse full;
        try {
            full = Corpse.fromBytes(original.toBytes());
        } catch (IOException e) {
            problems.add("serialization threw " + e);
            return problems;
        }
        Inventory stuffed = Bukkit.createInventory(null, 54);
        for (int i = 0; i < 54; i++) stuffed.setItem(i, new ItemStack(Material.BEDROCK, 64));
        int moved = 0;
        for (int slot : new ArrayList<>(full.items.keySet())) moved += transfer(stuffed, full, slot, true);
        if (moved != 0) problems.add("full inventory: " + moved + " items were moved into a full inventory");
        String kept = diff(expected, tally(full.items.values()));
        if (kept != null) problems.add("full inventory: corpse contents changed: " + kept);
        if (!full.items.keySet().equals(original.items.keySet())) problems.add("full inventory: corpse slots changed");
        for (ItemStack s : stuffed.getContents()) {
            if (s == null || s.getType() != Material.BEDROCK || s.getAmount() != 64) {
                problems.add("full inventory: the inventory itself changed");
                break;
            }
        }

        // a nearly full inventory takes part of a stack and the rest stays
        for (int i = 0; i < 53; i++) stuffed.setItem(i, new ItemStack(Material.BEDROCK, 64));
        stuffed.setItem(53, new ItemStack(Material.DIAMOND, 50));
        int part = transfer(stuffed, full, 0, true);
        ItemStack rest = full.items.get(0);
        if (part != 14 || rest == null || rest.getAmount() != 50 || stuffed.getItem(53).getAmount() != 64) {
            problems.add("partial take: moved " + part + ", left " + (rest == null ? 0 : rest.getAmount()));
        }
        return problems;
    }

    /** Total amount of one kind of item; kinds are told apart with {@link ItemStack#isSimilar}. */
    private record Count(ItemStack kind, int[] amount) {}

    /**
     * Sums stacks per kind of item. Kinds are compared with isSimilar, not serialized bytes: the byte form is not
     * canonical (data components are written in hash-map order), so equal items can encode differently.
     */
    private static List<Count> tally(Iterable<ItemStack> stacks) {
        List<Count> out = new ArrayList<>();
        for (ItemStack s : stacks) add(out, s);
        return out;
    }

    private static void add(List<Count> tally, ItemStack s) {
        if (s == null || s.isEmpty()) return;
        for (Count c : tally) {
            if (c.kind().isSimilar(s)) {
                c.amount()[0] += s.getAmount();
                return;
            }
        }
        ItemStack kind = s.clone();
        kind.setAmount(1);
        tally.add(new Count(kind, new int[]{s.getAmount()}));
    }

    /** Null when both tallies hold the same kinds in the same amounts, else what differs. */
    private static String diff(List<Count> expected, List<Count> actual) {
        List<String> out = new ArrayList<>();
        List<Count> unmatched = new ArrayList<>(actual);
        for (Count e : expected) {
            Count match = null;
            for (Count a : unmatched) {
                if (a.kind().isSimilar(e.kind())) { match = a; break; }
            }
            if (match == null) {
                out.add("missing " + e.amount()[0] + "x " + describe(e.kind()));
                continue;
            }
            unmatched.remove(match);
            if (match.amount()[0] != e.amount()[0]) out.add(describe(e.kind()) + " " + e.amount()[0] + " -> " + match.amount()[0]);
        }
        for (Count a : unmatched) out.add("extra " + a.amount()[0] + "x " + describe(a.kind()));
        return out.isEmpty() ? null : String.join(", ", out);
    }

    private static String describe(ItemStack s) {
        String id = ItemModule.idOf(s);
        return s.getType().getKey().getKey() + (id == null ? "" : "/eventyr:" + id);
    }
}
