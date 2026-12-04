package dk.ondskabensherre.eventyr.train;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Travel;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.CopperBulb;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The sky rail. Every Ironvale Halt is a station (right-click its platform bell) and players build their own stops
 * with a crafted Sky Rail Beacon. A ticket costs one emerald (an emerald block works, change is given); then the
 * rider types the destination "X Z" in chat and a steam-and-crystal sky train ({@link Ride}) takes them there and
 * drops them out of its floor with slow falling. Travel is refused for 10 s after a fight, during a Colosseum run
 * and near a living boss, like waystones. Stations are kept in plugins/Eventyr/stations.yml.
 */
public final class TrainModule implements Module, Listener {

    static final String ITEM = "sky_rail_beacon";
    static final String HALT_ID = "ironvale_halt";
    static final String LABEL_TAG = "eventyr_train_label";
    static final NamespacedKey FALL_KEY = Keys.key("train_safe_fall");
    /** Glyphs of the eventyr:train font (tools/pack_trains.py): a full-screen white flash and a speed-line vignette. */
    static final String FLASH = "", RUSH = "";
    private static final Key FONT = Key.key("eventyr", "train");
    private static final TextColor SKY = TextColor.color(0x7FE9FF);
    private static final int PRICE = 1;
    private static final long PROMPT_MS = 30_000;
    private static final double MIN_TRIP = 48;
    private static final long COMBAT_MS = 10_000;
    private static final double BOSS_RANGE = 64;
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final String[] NAMES = {"Copperhill", "Ashgrove", "Brackenford", "Cinderbrook", "Duskmere", "Elderwick",
            "Fallowdene", "Gorsehollow", "Hearthvale", "Ironmoor", "Juniper Cross", "Kestrelby", "Larchmouth", "Millbrook",
            "Nettlecombe", "Oxley Fen", "Pebbleford", "Quarrystone", "Rookhaven", "Saltmarsh", "Thornbury", "Underhill",
            "Valewood", "Wrenfield"};

    /** A bought ticket waiting for a destination. */
    private record Pending(String station, boolean paid, long expires) {}

    private final Map<String, Station> stations = new LinkedHashMap<>();
    private final Set<String> scanned = new HashSet<>();
    private final List<Ride> rides = new ArrayList<>();
    private final Map<UUID, Ride> riders = new HashMap<>();
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    /** Players whose destination is being checked (chunks loading); value = paid. */
    private final Map<UUID, Boolean> checking = new HashMap<>();
    private final Set<UUID> falling = new HashSet<>();
    private final Map<UUID, Long> lastFight = new HashMap<>();
    private final Map<String, Integer> busy = new HashMap<>();
    private final Map<String, Integer> tickets = new HashMap<>();
    private final Set<String> foreignTickets = new HashSet<>();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private File file;
    private int counter;

    public static TrainModule get() {
        return Eventyr.get().module(TrainModule.class);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        file = new File(Eventyr.get().getDataFolder(), "stations.yml");
        load();
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntitiesByClass(Display.class)) if (e.getScoreboardTags().contains(TrainModel.TAG) || strayLabel(e)) e.remove();
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getPersistentDataContainer().has(FALL_KEY)) falling.add(p.getUniqueId());
        }
        Eventyr plugin = Eventyr.get();
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTaskTimer(plugin, this::tickRides, 1L, 1L));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTaskTimer(plugin, this::fallTick, 2L, 2L));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTaskTimer(plugin, this::promptTick, 20L, 20L));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTaskTimer(plugin, this::scanHalts, 60L, 100L));
        registerCommands();
    }

    @Override
    public void disable() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        for (Ride r : new ArrayList<>(rides)) {
            r.abort("The sky rail stopped for a moment. You are back at the station.", true);
            r.finish();
        }
        rides.clear();
        riders.clear();
        for (Map.Entry<UUID, Pending> e : pending.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && e.getValue().paid()) refund(p);
        }
        pending.clear();
        for (Map.Entry<UUID, Boolean> e : checking.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && e.getValue()) refund(p);
        }
        checking.clear();
        for (String k : new ArrayList<>(tickets.keySet())) {
            String[] a = k.split(":");
            World w = Bukkit.getWorld(a[0]);
            if (w != null && !foreignTickets.contains(k)) w.removePluginChunkTicket(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Eventyr.get());
        }
        tickets.clear();
        foreignTickets.clear();
        save();
    }

    // ------------------------------------------------------------------ storage

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        stations.clear();
        ConfigurationSection sec = y.getConfigurationSection("stations");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(id);
                if (s == null) continue;
                stations.put(id, new Station(id, s.getString("name", id), s.getString("kind", Station.BEACON), s.getString("world", "world"),
                        s.getInt("bx"), s.getInt("by"), s.getInt("bz"), s.getDouble("rx"), s.getDouble("ry"), s.getDouble("rz"),
                        s.getDouble("sx"), s.getDouble("sy"), s.getDouble("sz"), s.getDouble("fx"), s.getDouble("fz"),
                        s.getDouble("vx"), s.getDouble("vz"), s.getString("owner", "")));
            }
        }
        scanned.clear();
        scanned.addAll(y.getStringList("scanned"));
        counter = y.getInt("counter", stations.size());
    }

    private void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Station s : stations.values()) {
            String k = "stations." + s.id() + ".";
            y.set(k + "name", s.name());
            y.set(k + "kind", s.kind());
            y.set(k + "world", s.world());
            y.set(k + "bx", s.bx());
            y.set(k + "by", s.by());
            y.set(k + "bz", s.bz());
            y.set(k + "rx", s.rx());
            y.set(k + "ry", s.ry());
            y.set(k + "rz", s.rz());
            y.set(k + "sx", s.sx());
            y.set(k + "sy", s.sy());
            y.set(k + "sz", s.sz());
            y.set(k + "fx", s.fx());
            y.set(k + "fz", s.fz());
            y.set(k + "vx", s.vx());
            y.set(k + "vz", s.vz());
            y.set(k + "owner", s.owner());
        }
        y.set("scanned", new ArrayList<>(scanned));
        y.set("counter", counter);
        try {
            y.save(file);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save stations.yml", e);
        }
    }

    private Station at(Block b) {
        for (Station s : stations.values()) if (s.is(b)) return s;
        return null;
    }

    // ------------------------------------------------------------------ halts become stations

    private static int px(int rot, int u, int v) {
        return switch (rot & 3) {
            case 1 -> -v;
            case 2 -> -u;
            case 3 -> v;
            default -> u;
        };
    }

    private static int pz(int rot, int u, int v) {
        return switch (rot & 3) {
            case 1 -> u;
            case 2 -> -v;
            case 3 -> -u;
            default -> v;
        };
    }

    /**
     * Every Ironvale Halt with loaded chunks is checked once: its rotation is read from where the platform bell
     * hangs (local -9, 4, -2 in structure/RailHalt), and the bell becomes the ticket bell of a new station.
     */
    private void scanHalts() {
        StructureModule sm = StructureModule.get();
        if (sm == null) return;
        boolean changed = false;
        for (Location c : sm.locations(HALT_ID)) {
            World w = c.getWorld();
            if (w == null || w.getEnvironment() != World.Environment.NORMAL) continue;
            int cx = c.getBlockX(), y = c.getBlockY() - 1, cz = c.getBlockZ();
            String key = w.getName() + ":" + cx + ":" + cz;
            if (scanned.contains(key)) continue;
            boolean loaded = true;
            for (int rot = 0; rot < 4 && loaded; rot++) {
                loaded = w.isChunkLoaded((cx + px(rot, -9, -2)) >> 4, (cz + pz(rot, -9, -2)) >> 4)
                        && w.isChunkLoaded((cx + px(rot, 0, 2)) >> 4, (cz + pz(rot, 0, 2)) >> 4);
            }
            if (!loaded) continue;
            scanned.add(key);
            changed = true;
            for (int rot = 0; rot < 4; rot++) {
                Block bell = w.getBlockAt(cx + px(rot, -9, -2), y + 4, cz + pz(rot, -9, -2));
                if (bell.getType() != Material.BELL) continue;
                registerHalt(w, cx, y, cz, rot, bell);
                break;
            }
        }
        if (changed) save();
    }

    private void registerHalt(World w, int cx, int y, int cz, int rot, Block bell) {
        if (at(bell) != null) return;
        String id = "h" + (++counter);
        Vector f = new Vector(px(rot, 1, 0), 0, pz(rot, 1, 0));
        Vector v = new Vector(px(rot, 0, 1), 0, pz(rot, 0, 1));
        Station s = new Station(id, uniqueName(cx, cz, " Halt"), Station.HALT, w.getName(), bell.getX(), bell.getY(), bell.getZ(),
                cx + px(rot, 0, -3) + 0.5, y + 2, cz + pz(rot, 0, -3) + 0.5,
                cx + px(rot, 0, 2) + 0.5, y + 9, cz + pz(rot, 0, 2) + 0.5,
                f.getX(), f.getZ(), v.getX(), v.getZ(), "");
        stations.put(id, s);
        label(s, new Location(w, cx + px(rot, -7, -2) + 0.5, y + 4.3, cz + pz(rot, -7, -2) + 0.5));
        Eventyr.get().getLogger().info("EVENTYR-TRAIN station " + s.name() + " at " + bell.getX() + " " + bell.getY() + " " + bell.getZ());
    }

    private String uniqueName(int x, int z, String suffix) {
        int h = Math.floorMod(x * 31 + z * 17, NAMES.length);
        for (int i = 0; i < NAMES.length; i++) {
            String n = NAMES[(h + i) % NAMES.length] + suffix;
            boolean taken = false;
            for (Station s : stations.values()) if (s.name().equals(n)) { taken = true; break; }
            if (!taken) return n;
        }
        return NAMES[h] + suffix + " " + (counter + 1);
    }

    private void label(Station s, Location at) {
        String tag = "eventyr_train_" + s.id();
        for (Entity e : at.getWorld().getNearbyEntities(at, 1, 1, 1, x -> x.getScoreboardTags().contains(tag))) e.remove();
        at.getWorld().spawn(at, TextDisplay.class, t -> {
            t.text(Component.text("✦ Sky Rail · " + s.name() + " ✦", SKY).appendNewline()
                    .append(Component.text(s.kind().equals(Station.HALT) ? "Ring the bell for a train" : "Right-click for a train", NamedTextColor.GRAY)));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setPersistent(true);
            t.setViewRange(0.5f);
            t.addScoreboardTag(LABEL_TAG);
            t.addScoreboardTag(tag);
            t.setBackgroundColor(org.bukkit.Color.fromARGB(90, 0, 0, 0));
        });
    }

    /** A persistent station label whose stop is gone (removed while its chunk was not loaded). */
    private boolean strayLabel(Entity e) {
        return e.getScoreboardTags().contains(LABEL_TAG) && e.getScoreboardTags().stream()
                .noneMatch(t -> t.startsWith("eventyr_train_") && stations.containsKey(t.substring(14)));
    }

    @EventHandler
    public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) if (en instanceof TextDisplay && strayLabel(en)) en.remove();
    }

    private void unlabel(Station s) {
        Location b = s.block();
        if (b == null) return;
        String tag = "eventyr_train_" + s.id();
        for (Entity e : b.getWorld().getNearbyEntities(b, 6, 6, 6, x -> x.getScoreboardTags().contains(tag))) e.remove();
    }

    // ------------------------------------------------------------------ the Sky Rail Beacon

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!ITEM.equals(ItemModule.idOf(hand)) || Input.skip(p)) return;
        e.setCancelled(true);
        Input.claim(p);
        Block target = e.getClickedBlock().getRelative(e.getBlockFace());
        if (p.getWorld().getEnvironment() != World.Environment.NORMAL) {
            p.sendActionBar(Component.text("The sky rail only runs in the overworld.", NamedTextColor.RED));
            return;
        }
        if (!target.getType().isAir() || !target.getRelative(BlockFace.UP).getType().isAir() || !target.getRelative(BlockFace.DOWN).getType().isSolid()) {
            p.sendActionBar(Component.text("Needs solid ground and two free blocks of space.", NamedTextColor.RED));
            return;
        }
        for (Station s : stations.values()) {
            if (s.world().equals(target.getWorld().getName()) && Math.abs(s.bx() - target.getX()) < 32 && Math.abs(s.bz() - target.getZ()) < 32) {
                p.sendActionBar(Component.text("Too close to " + s.name() + ". Stops need 32 blocks between them.", NamedTextColor.RED));
                return;
            }
        }
        if (!Travel.canBuild(p, target, e.getClickedBlock())) {
            p.sendActionBar(Component.text("You cannot build here.", NamedTextColor.RED));
            return;
        }
        String name = hand.hasItemMeta() && hand.getItemMeta().hasDisplayName() && hand.getItemMeta().displayName() != null
                ? PlainTextComponentSerializer.plainText().serialize(hand.getItemMeta().displayName()) : "";
        if (name.isBlank() || name.equals("Sky Rail Beacon")) name = p.getName() + "'s Stop";
        Station s = beacon(target, p, name);
        hand.setAmount(hand.getAmount() - 1);
        target.getWorld().playSound(target.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.5f);
        target.getWorld().spawnParticle(Particle.END_ROD, target.getLocation().add(0.5, 1, 0.5), 40, 0.3, 1.5, 0.3, 0.05);
        p.sendMessage(Component.text("Sky rail stop \"" + s.name() + "\" built. Trains leave the way you faced. "
                + "Name the beacon in an anvil first to name the stop.", SKY));
    }

    private Station beacon(Block b, Player p, String name) {
        b.setType(Material.WAXED_OXIDIZED_COPPER_BULB, false);
        if (b.getBlockData() instanceof CopperBulb bulb) {
            bulb.setLit(true);
            b.setBlockData(bulb, false);
        }
        BlockFace face = p.getFacing();
        Vector f = new Vector(face.getModX(), 0, face.getModZ());
        if (f.lengthSquared() < 0.5) f = new Vector(0, 0, 1);
        Vector v = new Vector(-f.getZ(), 0, f.getX());
        String id = "b" + (++counter);
        // set riders down beside the beacon (away from the line), or on top of it if that spot is blocked
        Block side = b.getRelative(-(int) v.getX(), 0, -(int) v.getZ());
        boolean free = side.isPassable() && side.getRelative(BlockFace.UP).isPassable() && side.getRelative(BlockFace.DOWN).getType().isSolid();
        Block back = free ? side : b.getRelative(BlockFace.UP);
        Station s = new Station(id, name, Station.BEACON, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(),
                back.getX() + 0.5, back.getY(), back.getZ() + 0.5,
                b.getX() + 0.5 + v.getX() * 3, b.getY() + 4, b.getZ() + 0.5 + v.getZ() * 3,
                f.getX(), f.getZ(), v.getX(), v.getZ(), p.getUniqueId().toString());
        stations.put(id, s);
        label(s, b.getLocation().add(0.5, 1.6, 0.5));
        save();
        return s;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Station s = at(e.getBlock());
        if (s == null) return;
        Player p = e.getPlayer();
        boolean mine = s.owner().equals(p.getUniqueId().toString());
        if (!Station.BEACON.equals(s.kind()) || (!mine && !p.hasPermission("eventyr.admin"))) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("This stop belongs to the sky rail.", NamedTextColor.GRAY));
            return;
        }
        e.setDropItems(false);
    }

    /** Only a break nobody cancelled removes the stop and gives the beacon back (no free beacon from a refused break). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBroken(BlockBreakEvent e) {
        Station s = at(e.getBlock());
        if (s == null || !Station.BEACON.equals(s.kind())) return;
        removeStation(s);
        ItemStack drop = ItemModule.get().create(ITEM, 1);
        if (drop != null) e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), drop);
    }

    private void removeStation(Station s) {
        stations.remove(s.id());
        unlabel(s);
        save();
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    // ------------------------------------------------------------------ buying a ticket

    /** World station (LOWEST, see util/Input): a station bell or beacon. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onStation(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Material m = e.getClickedBlock().getType();
        if (m != Material.BELL && m != Material.WAXED_OXIDIZED_COPPER_BULB) return;
        Station s = at(e.getClickedBlock());
        if (s == null) return;
        Player p = e.getPlayer();
        if (Input.skip(p) || Input.sneakUse(p)) return;
        e.setCancelled(true);
        Input.claim(p);
        if (m == Material.BELL) p.getWorld().playSound(e.getClickedBlock().getLocation(), Sound.BLOCK_BELL_USE, 1f, 1.1f);
        ticket(p, s);
    }

    private void ticket(Player p, Station s) {
        UUID u = p.getUniqueId();
        if (riders.containsKey(u) || checking.containsKey(u)) {
            p.sendActionBar(Component.text("Your train is already on its way.", NamedTextColor.GOLD));
            return;
        }
        Pending old = pending.get(u);
        if (old != null && old.station().equals(s.id())) {
            prompt(p, s, old.paid());
            return;
        }
        String why = blocked(p);
        if (why == null) why = busy(s);
        if (why != null) {
            p.sendActionBar(Component.text(why, NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
            return;
        }
        if (old != null) {
            pending.remove(u);
            if (old.paid()) refund(p);
        }
        boolean paid = p.getGameMode() != GameMode.CREATIVE;
        if (paid && !pay(p, PRICE)) {
            p.sendMessage(Component.text("A sky rail ticket costs 1 emerald (an emerald block works too, you get the change).", NamedTextColor.RED));
            return;
        }
        pending.put(u, new Pending(s.id(), paid, System.currentTimeMillis() + PROMPT_MS));
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1.2f);
        prompt(p, s, paid);
    }

    private void prompt(Player p, Station s, boolean paid) {
        p.sendMessage(Component.text("✦ Sky Rail · " + s.name() + " ✦", SKY));
        p.sendMessage(Component.text(paid ? "Ticket bought (1 emerald). " : "Ticket ready. ", NamedTextColor.GREEN)
                .append(Component.text("Type where you want to go in chat as two numbers: ", NamedTextColor.WHITE))
                .append(Component.text("X Z", NamedTextColor.YELLOW)));
        p.sendMessage(Component.text("  For example 1200 -340. Type ", NamedTextColor.GRAY)
                .append(Component.text("cancel", NamedTextColor.YELLOW))
                .append(Component.text(" to get your emerald back. You have 30 seconds.", NamedTextColor.GRAY)));
        List<Station> others = new ArrayList<>();
        for (Station o : stations.values()) if (!o.id().equals(s.id()) && o.world().equals(s.world())) others.add(o);
        others.sort((a, b) -> Double.compare(dist2(a, s), dist2(b, s)));
        if (!others.isEmpty()) {
            Component line = Component.text("  Other stops: ", NamedTextColor.GRAY);
            int n = 0;
            for (Station o : others) {
                if (n++ >= 8) break;
                int dx = (int) Math.floor(o.rx()), dz = (int) Math.floor(o.rz());
                line = line.append(Component.text("[" + o.name() + "]", SKY)
                        .hoverEvent(HoverEvent.showText(Component.text(dx + " " + dz + "  (" + (int) Math.sqrt(dist2(o, s)) + " blocks)\nClick to fill it in, then press Enter")))
                        .clickEvent(ClickEvent.suggestCommand(dx + " " + dz))).append(Component.text(" "));
            }
            p.sendMessage(line);
        }
    }

    private static double dist2(Station a, Station b) {
        double dx = a.rx() - b.rx(), dz = a.rz() - b.rz();
        return dx * dx + dz * dz;
    }

    /** Catches the destination: the next chat message of a player holding a ticket is never broadcast. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!pending.containsKey(p.getUniqueId())) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTask(Eventyr.get(), () -> input(p, text));
    }

    private void input(Player p, String text) {
        Pending pd = pending.get(p.getUniqueId());
        if (!p.isOnline()) return;
        if (pd == null) {
            // The ticket ran out between the chat line and this tick: say so instead of eating the message silently.
            if (!checking.containsKey(p.getUniqueId()) && !riders.containsKey(p.getUniqueId())) {
                p.sendMessage(Component.text("Your ticket ran out just before that. Ring the bell again to buy a new one.", NamedTextColor.GRAY));
            }
            return;
        }
        String low = text.toLowerCase(java.util.Locale.ROOT);
        if (low.equals("cancel") || low.equals("stop") || low.equals("no") || low.equals("exit")) {
            pending.remove(p.getUniqueId());
            if (pd.paid()) refund(p);
            p.sendMessage(Component.text("Ticket cancelled." + (pd.paid() ? " Your emerald is back." : ""), NamedTextColor.GRAY));
            return;
        }
        Station s = stations.get(pd.station());
        if (s == null) {
            pending.remove(p.getUniqueId());
            if (pd.paid()) refund(p);
            p.sendMessage(Component.text("That station is gone. Your emerald is back.", NamedTextColor.RED));
            return;
        }
        int[] xz = parse(text);
        if (xz == null) {
            p.sendMessage(Component.text("Type two numbers, X then Z (for example 1200 -340), or cancel.", NamedTextColor.RED));
            return;
        }
        String bad = invalid(s, xz[0], xz[1]);
        if (bad != null) {
            p.sendMessage(Component.text(bad + " Type another X Z, or cancel.", NamedTextColor.RED));
            return;
        }
        pending.remove(p.getUniqueId());
        plan(p, s, xz[0], xz[1], pd.paid());
    }

    /** "X Z", "X, Z", "x: 10 z: -4" or "X Y Z" (Y is ignored). */
    static int[] parse(String text) {
        Matcher m = NUMBER.matcher(text);
        List<Double> n = new ArrayList<>();
        while (m.find() && n.size() < 4) n.add(Double.parseDouble(m.group()));
        if (n.size() == 2) return new int[]{(int) Math.floor(n.get(0)), (int) Math.floor(n.get(1))};
        if (n.size() == 3) return new int[]{(int) Math.floor(n.get(0)), (int) Math.floor(n.get(2))};
        return null;
    }

    /** Why a trip from {@code s} to x, z cannot be made, or null. */
    private String invalid(Station s, int x, int z) {
        World w = s.bukkitWorld();
        if (w == null) return "That station's world is not loaded.";
        if (w.getEnvironment() != World.Environment.NORMAL) return "The sky rail only runs in the overworld.";
        double radius = Eventyr.get().getConfig().getDouble("border.overworld_radius", 5000) - 16;
        if (Math.abs(x) > radius || Math.abs(z) > radius || !w.getWorldBorder().isInside(new Location(w, x + 0.5, 64, z + 0.5))) {
            return "That is outside the world border.";
        }
        double dx = x + 0.5 - s.rx(), dz = z + 0.5 - s.rz();
        if (dx * dx + dz * dz < MIN_TRIP * MIN_TRIP) return "That is only " + (int) Math.sqrt(dx * dx + dz * dz) + " blocks away. Walk!";
        return null;
    }

    /**
     * Loads the chunks around the destination (async, never the land between), finds a safe landing spot and
     * starts the ride. The chunks keep a ticket until the ride ends.
     */
    private void plan(Player p, Station s, int x, int z, boolean paid) {
        World w = s.bukkitWorld();
        UUID u = p.getUniqueId();
        checking.put(u, paid);
        p.sendActionBar(Component.text("Checking the line to " + x + ", " + z + "...", NamedTextColor.GRAY));
        List<long[]> chunks = new ArrayList<>();
        for (int cx = (x - Landing.RADIUS) >> 4; cx <= (x + Landing.RADIUS) >> 4; cx++) {
            for (int cz = (z - Landing.RADIUS) >> 4; cz <= (z + Landing.RADIUS) >> 4; cz++) chunks.add(new long[]{cx, cz});
        }
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (long[] c : chunks) loads.add(w.getChunkAtAsync((int) c[0], (int) c[1]));
        CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).whenComplete((ok, err) -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTask(Eventyr.get(), () -> {
            if (checking.remove(u) == null) return;           // quit (refunded there) or disabled
            if (!p.isOnline()) return;
            if (err != null) {
                if (paid) refund(p);
                p.sendMessage(Component.text("The line to " + x + ", " + z + " could not be checked. Your emerald is back.", NamedTextColor.RED));
                return;
            }
            Location land = Landing.find(w, x, z);
            String why = land == null ? "There is nowhere safe to land within 8 blocks of " + x + ", " + z + "." : blocked(p);
            if (why == null) why = busy(s);
            if (why == null && riders.containsKey(u)) why = "Your train is already on its way.";
            if (why != null) {
                if (paid) refund(p);
                p.sendMessage(Component.text(why + (paid ? " Your emerald is back." : ""), NamedTextColor.RED));
                return;
            }
            Ride r = new Ride(this, p, s, land, paid);
            for (long[] c : chunks) {
                ticket(w, (int) c[0], (int) c[1]);
                r.addTicket(chunkKey((int) c[0], (int) c[1]));
            }
            rides.add(r);
            riders.put(u, r);
            busy.put(s.id(), Bukkit.getCurrentTick() + 70);
            p.sendMessage(Component.text("The sky train to " + land.getBlockX() + ", " + land.getBlockZ() + " is coming. Stay on the platform!", SKY));
            r.start();
        }));
    }

    private String busy(Station s) {
        Integer until = busy.get(s.id());
        int left = until == null ? 0 : until - Bukkit.getCurrentTick();
        return left > 0 ? "A train is boarding here. The next one in " + (left / 20 + 1) + " s." : null;
    }

    private void promptTick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Pending> e : new ArrayList<>(pending.entrySet())) {
            if (e.getValue().expires() > now) continue;
            pending.remove(e.getKey());
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) continue;
            if (e.getValue().paid()) refund(p);
            p.sendMessage(Component.text("No destination given. Ticket cancelled" + (e.getValue().paid() ? ", your emerald is back." : "."), NamedTextColor.GRAY));
        }
    }

    /** Takes {@code price} emeralds, using emerald blocks (9 each) when loose emeralds run out; change is given back. */
    private static boolean pay(Player p, int price) {
        var inv = p.getInventory();
        int loose = 0, blocks = 0;
        for (ItemStack s : inv.getContents()) {
            if (s == null) continue;
            if (s.getType() == Material.EMERALD && !s.hasItemMeta()) loose += s.getAmount();
            if (s.getType() == Material.EMERALD_BLOCK && !s.hasItemMeta()) blocks += s.getAmount();
        }
        if (loose + blocks * 9 < price) return false;
        int fromLoose = Math.min(loose, price), rest = price - fromLoose;
        int useBlocks = (rest + 8) / 9, change = useBlocks * 9 - rest;
        if (fromLoose > 0) inv.removeItem(new ItemStack(Material.EMERALD, fromLoose));
        if (useBlocks > 0) inv.removeItem(new ItemStack(Material.EMERALD_BLOCK, useBlocks));
        if (change > 0) inv.addItem(new ItemStack(Material.EMERALD, change)).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
        return true;
    }

    void refund(Player p) {
        p.getInventory().addItem(new ItemStack(Material.EMERALD, PRICE)).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
    }

    // ------------------------------------------------------------------ rides

    private void tickRides() {
        if (rides.isEmpty()) return;
        for (Ride r : new ArrayList<>(rides)) {
            boolean keep;
            try {
                keep = r.tick();
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Sky train failed", t);
                try {
                    r.abort("The sky train broke down. You are back at the station.", true);
                } catch (Throwable ignored) {
                    // already broken: just clean up below
                }
                keep = false;
            }
            if (!keep) {
                r.finish();
                rides.remove(r);
                if (riders.get(r.rider.getUniqueId()) == r) riders.remove(r.rider.getUniqueId());
            }
        }
    }

    /** The rider has been dropped at the destination; they may book again while the train leaves. */
    void arrived(Ride r) {
        var ledger = dk.ondskabensherre.eventyr.util.ReturnTickets.get();
        if (r.returnTicket != null) {
            if (!ledger.consume(r.rider, r.returnTicket)) r.rider.sendMessage(Component.text("Return ticket could not be saved; keep it and tell an admin.", NamedTextColor.RED));
        } else if (!ledger.issue(r.rider, "train", r.station.back(), r.station.name(), "")) {
            r.rider.sendMessage(Component.text("Your return ticket could not be saved. Tell an admin.", NamedTextColor.RED));
        }
        if (riders.get(r.rider.getUniqueId()) == r) riders.remove(r.rider.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onReturnTicket(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (dk.ondskabensherre.eventyr.util.ReturnTickets.id(item) == null) return;
        var ledger = dk.ondskabensherre.eventyr.util.ReturnTickets.get();
        var ticket = ledger.find(item);
        if (ticket != null && !"train".equals(ticket.mode())) return;
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (Input.skip(p)) return;
        Input.claim(p);
        String why = ticket == null ? "This return ticket has already been used." : travelBlock(p, false);
        if (why == null && p.getWorld().getEnvironment() != World.Environment.NORMAL) why = "Train return tickets only work in the overworld.";
        if (why == null && !p.getWorld().getName().equals(ticket.world())) why = "This ticket belongs to another overworld.";
        if (why == null && (riders.containsKey(p.getUniqueId()) || checking.containsKey(p.getUniqueId()) || pending.containsKey(p.getUniqueId()))) why = "Your train is already booked.";
        Location target = ticket == null ? null : ticket.location();
        if (why == null && target == null) why = "The origin world is unavailable. Keep your ticket.";
        if (why != null) { p.sendMessage(Component.text(why, NamedTextColor.RED)); return; }
        if (!ledger.reserve(ticket)) { p.sendMessage(Component.text("That return ticket is already calling a train.", NamedTextColor.RED)); return; }
        Location here = p.getLocation();
        checking.put(p.getUniqueId(), false);
        World destinationWorld = target.getWorld();
        destinationWorld.getChunkAtAsync(target).whenComplete((chunk, error) -> {
            if (!Eventyr.get().isEnabled()) { ledger.release(ticket); return; }
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModule").runTask(Eventyr.get(), () -> {
                if (checking.remove(p.getUniqueId()) == null || !p.isOnline()) { ledger.release(ticket); return; }
                String refusal = travelBlock(p, false);
                if (error != null) refusal = "The return line could not be loaded. Keep your ticket.";
                if (!p.getWorld().equals(here.getWorld()) || p.getLocation().distanceSquared(here) > 36) refusal = "You left the pickup point. Keep your ticket.";
                Location safe = target.clone();
                if (refusal == null && (!safe.getBlock().getType().isAir() || !safe.clone().add(0, 1, 0).getBlock().getType().isAir()
                        || !safe.clone().add(0, -1, 0).getBlock().getType().isSolid())) refusal = "The origin platform is no longer safe. Keep your ticket.";
                if (refusal != null) { ledger.release(ticket); p.sendMessage(Component.text(refusal, NamedTextColor.RED)); return; }
                startReturn(p, ticket, here, safe);
            });
        });
    }

    private void startReturn(Player p, dk.ondskabensherre.eventyr.util.ReturnTickets.Ticket ticket, Location here, Location target) {
        Vector f = here.getDirection().setY(0);
        if (f.lengthSquared() < .01) f = new Vector(0, 0, 1); else f.normalize();
        Station pickup = new Station("return-" + ticket.id(), "Return pickup", Station.TEMP, p.getWorld().getName(),
                here.getBlockX(), here.getBlockY(), here.getBlockZ(), here.getX(), here.getY(), here.getZ(),
                here.getX(), here.getY() + 5, here.getZ(), f.getX(), f.getZ(), -f.getZ(), f.getX(), "");
        Ride ride = new Ride(this, p, pickup, target, false);
        ride.returnTicket = ticket;
        riders.put(p.getUniqueId(), ride); rides.add(ride);
        p.sendMessage(Component.text("Your return train to " + ticket.name() + " is arriving. Stay here!", SKY));
        try { ride.start(); } catch (RuntimeException ex) { ride.requestAbort("The return train could not arrive. Keep your ticket.", false); }
    }

    /** Shows one of the eventyr:train font glyphs as a title to {@code p} (times in ticks). */
    void overlay(Player p, String glyph, int rgb, int in, int stay, int out) {
        Component c = Component.text(glyph).font(FONT).color(TextColor.color(rgb)).shadowColor(ShadowColor.none());
        p.showTitle(Title.title(c, Component.empty(), Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(out * 50L))));
    }

    static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    /** Keeps a chunk loaded for a ride (counted, so two rides can share one). */
    void ticket(World w, int cx, int cz) {
        String k = w.getName() + ":" + cx + ":" + cz;
        int n = tickets.getOrDefault(k, 0);
        if (n == 0) {
            if (w.getChunkAt(cx, cz).getPluginChunkTickets().contains(Eventyr.get())) foreignTickets.add(k);
            else w.addPluginChunkTicket(cx, cz, Eventyr.get());
        }
        tickets.put(k, n + 1);
    }

    void unticket(World w, int cx, int cz) {
        if (w == null) return;
        String k = w.getName() + ":" + cx + ":" + cz;
        Integer n = tickets.get(k);
        if (n == null) return;
        if (n > 1) {
            tickets.put(k, n - 1);
            return;
        }
        tickets.remove(k);
        if (!foreignTickets.remove(k)) w.removePluginChunkTicket(cx, cz, Eventyr.get());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Ride r = riders.get(p.getUniqueId());
        if (r == null || r.ejecting() || !r.aboard() || !e.isCancellable()) return;
        e.setCancelled(true);
        r.requestAbort("You stepped off the train. Back to the station.", false);
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent e) {
        if (rides.isEmpty()) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        for (Ride r : rides) {
            if (r.inChunk(e.getWorld(), cx, cz)) r.requestAbort("The line was cut. Your emerald is back.", true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();
        lastFight.remove(u);
        Pending pd = pending.remove(u);
        if (pd != null && pd.paid()) refund(p);
        Boolean paid = checking.remove(u);
        if (paid != null && paid) refund(p);
        Ride r = riders.remove(u);
        if (r != null) r.abort(null, false);
        falling.remove(u);
    }

    // ------------------------------------------------------------------ no fall damage after the drop

    /** Slow falling and no fall damage until {@code p} lands; kept in their data so it survives a relog (also util.Travel). */
    public void safeFall(Player p) {
        p.getPersistentDataContainer().set(FALL_KEY, PersistentDataType.BYTE, (byte) 1);
        falling.add(p.getUniqueId());
        p.setFallDistance(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 600, 0, true, false, true));
    }

    private void clearFall(Player p) {
        p.getPersistentDataContainer().remove(FALL_KEY);
        falling.remove(p.getUniqueId());
        PotionEffect pe = p.getPotionEffect(PotionEffectType.SLOW_FALLING);
        if (pe != null && pe.isAmbient()) p.removePotionEffect(PotionEffectType.SLOW_FALLING);
    }

    private void fallTick() {
        if (falling.isEmpty()) return;
        for (UUID u : new ArrayList<>(falling)) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) {
                falling.remove(u);
                continue;
            }
            if (p.isInsideVehicle()) continue;
            if (p.isOnGround() || p.isInWater() || p.isInLava() || p.isClimbing() || p.isFlying() || p.isGliding() || p.isDead()) {
                p.setFallDistance(0);
                clearFall(p);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
        if (!p.getPersistentDataContainer().has(FALL_KEY)) return;
        e.setCancelled(true);
        clearFall(p);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        clearFall(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.getPersistentDataContainer().has(FALL_KEY)) return;
        falling.add(p.getUniqueId());
        p.setFallDistance(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 600, 0, true, false, true));
    }

    // ------------------------------------------------------------------ no escape from a fight (as waystones)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFight(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity sh) d = sh;
        if (e.getEntity() instanceof Player v && hostile(d)) lastFight.put(v.getUniqueId(), System.currentTimeMillis());
        if (d instanceof Player a && hostile(e.getEntity())) lastFight.put(a.getUniqueId(), System.currentTimeMillis());
    }

    private static boolean hostile(Entity x) {
        return x instanceof Player || x instanceof org.bukkit.entity.Enemy || x.getPersistentDataContainer().has(Keys.MOB_ID);
    }

    /** Why {@code p} cannot board right now, or null. */
    private String blocked(Player p) {
        return travelBlock(p, false);
    }

    /** Shared by the Nether Mole; boarding rechecks combat after the approach. */
    public String travelBlock(Player p, boolean seated) {
        Long t = lastFight.get(p.getUniqueId());
        if (t != null && System.currentTimeMillis() - t < COMBAT_MS) {
            return "You are in a fight. Wait " + ((COMBAT_MS - (System.currentTimeMillis() - t)) / 1000 + 1) + " s.";
        }
        if (dk.ondskabensherre.eventyr.colosseum.ColosseumModule.inRun(p)) return "Not during a Colosseum run.";
        for (Entity x : p.getNearbyEntities(BOSS_RANGE, BOSS_RANGE, BOSS_RANGE)) {
            var pdc = x.getPersistentDataContainer();
            if (x instanceof org.bukkit.entity.LivingEntity le && !le.isDead()
                    && (pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) || pdc.has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY))) {
                return "A boss is too close. Win or run first.";
            }
        }
        if (!seated && p.isInsideVehicle()) return "Get off your mount first.";
        return null;
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        CommandHub.register(Commands.literal("train")
                .executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(Component.text("Sky rail: find a station (the bell at a railway halt, or a "
                            + "Sky Rail Beacon) and right-click it. A ticket costs 1 emerald.", SKY));
                    return 1;
                })
                .then(Commands.literal("test").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("x", IntegerArgumentType.integer(-30_000_000, 30_000_000))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30_000_000, 30_000_000))
                                        .executes(this::cmdTest))))
                .then(Commands.literal("stations").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.literal("list").executes(this::cmdList))
                        .then(Commands.literal("remove").then(Commands.argument("id", StringArgumentType.word())
                                .suggests((c, b) -> {
                                    for (String id : stations.keySet()) if (id.startsWith(b.getRemainingLowerCase())) b.suggest(id);
                                    return b.buildFuture();
                                })
                                .executes(this::cmdRemove)))), "Sky rail trains (admin: test <x> <z>, stations list|remove)");
    }

    /** /train test x z: ride from here (or the stop you stand at) without a ticket. */
    private int cmdTest(CommandContext<CommandSourceStack> ctx) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        int x = IntegerArgumentType.getInteger(ctx, "x"), z = IntegerArgumentType.getInteger(ctx, "z");
        if (riders.containsKey(p.getUniqueId()) || checking.containsKey(p.getUniqueId())) {
            p.sendMessage(Component.text("You are already riding.", NamedTextColor.RED));
            return 0;
        }
        Station st = null;
        for (Station s : stations.values()) {
            Location b = s.back();
            if (b != null && b.getWorld().equals(p.getWorld()) && b.distanceSquared(p.getLocation()) < 24 * 24) { st = s; break; }
        }
        if (st == null) {
            BlockFace face = p.getFacing();
            Vector f = new Vector(face.getModX(), 0, face.getModZ());
            if (f.lengthSquared() < 0.5) f = new Vector(0, 0, 1);
            Vector v = new Vector(-f.getZ(), 0, f.getX());
            Location l = p.getLocation();
            st = new Station("test", "Test stop", Station.TEMP, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(),
                    l.getX(), l.getY(), l.getZ(), l.getX() + v.getX() * 3, l.getY() + 3, l.getZ() + v.getZ() * 3,
                    f.getX(), f.getZ(), v.getX(), v.getZ(), "");
        }
        String bad = invalid(st, x, z);
        if (bad != null) {
            p.sendMessage(Component.text(bad, NamedTextColor.RED));
            return 0;
        }
        plan(p, st, x, z, false);
        return 1;
    }

    private int cmdList(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        s.sendMessage(Component.text("Sky rail stations (" + stations.size() + "), rides running: " + rides.size(), SKY));
        for (Station st : stations.values()) {
            String coords = st.bx() + " " + st.by() + " " + st.bz();
            s.sendMessage(Component.text(" " + st.id() + " ", NamedTextColor.YELLOW)
                    .append(Component.text(st.name() + " (" + st.kind() + ") " + st.world() + " " + coords, NamedTextColor.GRAY))
                    .clickEvent(ClickEvent.suggestCommand("/tp @s " + coords)));
        }
        return 1;
    }

    private int cmdRemove(CommandContext<CommandSourceStack> ctx) {
        Station st = stations.get(StringArgumentType.getString(ctx, "id"));
        if (st == null) {
            ctx.getSource().getSender().sendMessage(Component.text("No such station.", NamedTextColor.RED));
            return 0;
        }
        removeStation(st);
        ctx.getSource().getSender().sendMessage(Component.text("Removed " + st.name() + ". (A halt is not scanned again.)", NamedTextColor.GREEN));
        return 1;
    }

    /** For other modules / tests. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        for (Station s : stations.values()) out.add(s.name());
        return out;
    }
}
