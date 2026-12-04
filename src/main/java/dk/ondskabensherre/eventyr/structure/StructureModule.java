package dk.ondskabensherre.eventyr.structure;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.loot.LootModule;
import dk.ondskabensherre.eventyr.quest.QuestModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Lectern;
import org.bukkit.block.TileState;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Procedural content structures (content/structures.json). A {@link StructurePopulator} draws them on new chunks;
 * once their chunks are loaded this module fills the chests, dresses quest lecterns, picks mimics and registers boss
 * altars. Every 2 s it checks online players against nearby structures only: entering one counts for advancements and
 * quests, and coming within 24 blocks of a spawn point spawns its guard (respawning a while after it dies).
 */
public final class StructureModule implements Module, Listener {

    static final NamespacedKey QUEST_KEY = Keys.key("quest_lectern");
    private static final NamespacedKey GUARD_KEY = Keys.key("structure_guard");
    private static final NamespacedKey SEEN_KEY = Keys.key("structures_seen");
    private static final NamespacedKey FOUND_KEY = Keys.key("structures_found");
    private static final long RESPAWN_MS = 8 * 60_000L;
    private static final double MIMIC_CHANCE = 0.05;
    private static final double GUARD_RANGE = 24;
    private static final int MAX_FOUND = 200;
    private static final TextColor GOLD = TextColor.color(0xFFC94A);

    private volatile Map<String, StructureDef> defs = Map.of();
    private volatile Map<String, List<StructureDef>> byDimension = Map.of();
    private volatile Map<String, Boolean> bossDefaults = Map.of();
    private volatile double[] borders = {5000, 625, 5000};
    private PlacementStore store;
    private boolean storeBroken;
    private StructurePopulator populator;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final Map<UUID, Mimic> mimics = new HashMap<>();
    private final Set<String> pendingFinalize = new HashSet<>();

    public static StructureModule get() {
        return Eventyr.get().module(StructureModule.class);
    }

    /** Horizontal footprint, including underground/sky structures and a caller's blast margin. */
    public boolean protectsBlast(Location at,double margin) {
        if(storeBroken||store==null)return true;
        for(Placement p:store.all())if(p.world.equals(at.getWorld().getName())
                &&p.overlaps((int)Math.floor(at.getX()-margin),(int)Math.floor(at.getZ()-margin),
                (int)Math.ceil(at.getX()+margin),(int)Math.ceil(at.getZ()+margin),2))return true;
        return false;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        Eventyr plugin = Eventyr.get();
        index();
        store = new PlacementStore(plugin.getDataPath().resolve("structures.yml"));
        try {
            store.load();
        } catch (IllegalStateException e) {
            storeBroken = true;
            plugin.getLogger().log(Level.SEVERE, e.getMessage() + " (not overwriting it; fix or delete the file)");
        }
        populator = new StructurePopulator(this);
        for (World w : Bukkit.getWorlds()) attach(w);
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTaskTimer(plugin, this::playerTick, 40L, 40L));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTaskTimer(plugin, this::mimicTick, 1L, 1L));
        tasks.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTaskTimer(plugin, () -> save(false), 1200L, 1200L));
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTask(plugin, this::catchUp);
        registerCommands();
    }

    @Override
    public void disable() {
        Seeds.stop();
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        for (World w : Bukkit.getWorlds()) detach(w);
        for (Mimic m : mimics.values()) m.restore();
        mimics.clear();
        for (Placement p : store.all()) {
            for (UUID u : p.alive.values()) {
                Entity e = Bukkit.getEntity(u);
                if (e != null) e.remove();
            }
            p.alive.clear();
        }
        save(true);
    }

    @Override
    public void reload() {
        index();
    }

    private void index() {
        Map<String, StructureDef> m = new LinkedHashMap<>();
        Map<String, List<StructureDef>> dim = new HashMap<>();
        for (StructureDef d : Eventyr.get().content().parse("structures", StructureDef.class)) {
            if (d.id == null) continue;
            m.put(d.id, d);
            dim.computeIfAbsent(d.dimension == null ? "overworld" : d.dimension, k -> new ArrayList<>()).add(d);
        }
        defs = m;
        byDimension = dim;
        Map<String, Boolean> defaults = new HashMap<>();
        for (var boss : Eventyr.get().content().parse("bosses", dk.ondskabensherre.eventyr.boss.BossDef.class)) defaults.put(boss.id, boss.enabled);
        bossDefaults = Map.copyOf(defaults);
        var cfg = Eventyr.get().getConfig();
        borders = new double[]{cfg.getDouble("border.overworld_radius", 5000), cfg.getDouble("border.nether_radius", 625),
                cfg.getDouble("border.end_radius", 5000)};
    }

    /** Placements not finished before a restart or code reload, and altars the boss module has not seen yet. */
    private void catchUp() {
        for (Placement p : store.all()) {
            World w = p.bukkitWorld();
            if (w == null) continue;
            if (!p.finalized && w.isChunkLoaded(p.x >> 4, p.z >> 4)) scheduleFinalize(p);
            else if (p.finalized) registerAltar(p);
        }
    }

    private void save(boolean sync) {
        if (store == null || storeBroken) return;
        String yaml = store.snapshot(sync);
        if (yaml == null) return;
        Runnable write = () -> {
            try {
                store.write(yaml);
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not save structures.yml", e);
            }
        };
        if (sync) write.run();
        else dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTaskAsynchronously(Eventyr.get(), write);
    }

    // ------------------------------------------------------------------ generation

    static String dimension(World.Environment env) {
        return switch (env) {
            case NORMAL -> "overworld";
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "custom";
        };
    }

    List<StructureDef> defsFor(String dimension) {
        return byDimension.getOrDefault(dimension, List.of()).stream().filter(d -> !"fresh76".equals(d.placement)).filter(this::released).toList();
    }

    private boolean released(StructureDef def) {
        if (def.boss == null) return true;
        Boolean contentDefault = bossDefaults.get(def.boss);
        return contentDefault != null && dk.ondskabensherre.eventyr.boss.BossReserve.enabled(def.boss, contentDefault, false);
    }

    double border(String dimension) {
        double[] b = borders;
        return switch (dimension) {
            case "nether" -> b[1];
            case "end" -> b[2];
            default -> b[0];
        };
    }

    PlacementStore store() {
        return store;
    }

    /** Builds one structure centered on (cx, cz); {@code forcedY} skips site finding (admin placement). */
    Placement build(Canvas c, StructureDef def, String world, int cx, int cz, Random r, String dim, Integer forcedY) {
        if ("fresh76".equals(def.placement)) return null;
        if (!released(def)) return null;
        Sites.Site site = forcedY == null ? Sites.find(c, def, cx, cz, r, dim)
                : new Sites.Site(forcedY, "ocean_floor".equals(def.y_mode));
        if (site == null || site.y() < c.minY() + 4 || site.y() > c.maxY() - 12) return null;
        Builder b = new Builder(c, r, def, site.wet(), Sites.SEA_LEVEL);
        b.baseY = site.y();
        Generators.of(def).build(b, cx, site.y(), cz, c.reach());
        b.connect();
        b.weather("underground".equals(def.y_mode));
        if (b.maxX < b.minX) return null;
        Placement p = new Placement(def.id, world, cx, site.y(), cz, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        p.chests.addAll(b.chests);
        p.spawns.addAll(b.spawns);
        p.lecterns.addAll(b.lecterns);
        p.altar = b.altar;
        return p;
    }

    private void attach(World w) {
        detach(w);
        if (w.getGenerator() == null) w.getPopulators().add(populator);
    }

    /** Also removes populators left by an older copy of this class (code reload). */
    private void detach(World w) {
        w.getPopulators().removeIf(p -> p.getClass().getName().equals(StructurePopulator.class.getName()));
    }

    @EventHandler
    public void onWorldInit(WorldInitEvent e) {
        attach(e.getWorld());
    }

    // ------------------------------------------------------------------ finishing placements on the main thread

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        for (Placement p : store.inChunk(e.getWorld().getName(), e.getChunk().getX(), e.getChunk().getZ())) {
            if (!p.finalized) scheduleFinalize(p);
        }
    }

    private void scheduleFinalize(Placement p) {
        if (!pendingFinalize.add(p.key())) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.StructureModule").runTaskLater(Eventyr.get(), () -> {
            pendingFinalize.remove(p.key());
            tryFinalize(p);
        }, 2L);
    }

    private void tryFinalize(Placement p) {
        World w = p.bukkitWorld();
        if (w == null || p.finalized) return;
        List<int[]> points = new ArrayList<>(p.chests);
        points.addAll(p.lecterns);
        if (p.altar != null) points.add(p.altar);
        for (int[] v : points) if (!w.isChunkLoaded(v[0] >> 4, v[2] >> 4)) return;
        StructureDef def = defs.get(p.id);
        LootModule loot = LootModule.get();
        if (def == null || (def.loot_table != null && loot == null)) return;
        Random r = new Random(p.key().hashCode() * 31L + w.getSeed());
        boolean mimicsAllowed = "crypt".equals(def.generator) || "vault".equals(def.generator) || Seeds.MIMICS.contains(def.id);
        for (int[] v : p.chests) {
            if (!(w.getBlockAt(v[0], v[1], v[2]).getState(false) instanceof Chest chest) || def.loot_table == null) continue;
            if (mimicsAllowed && r.nextDouble() < MIMIC_CHANCE) {
                chest.getPersistentDataContainer().set(Mimic.CHEST_KEY, PersistentDataType.STRING, def.loot_table);
                chest.update();
            } else if (loot.has(def.loot_table)) {
                loot.fill(chest.getBlockInventory(), def.loot_table, r);
                if (loot.hasMythics(def.loot_table)) {
                    chest.getPersistentDataContainer().set(LootModule.MYTHIC_POOL, PersistentDataType.STRING, def.loot_table);
                    chest.update();
                }
            }
        }
        QuestModule quests = QuestModule.get();
        for (int[] v : p.lecterns) {
            if (def.quest_lectern == null || !(w.getBlockAt(v[0], v[1], v[2]).getState(false) instanceof Lectern lectern)) continue;
            lectern.getPersistentDataContainer().set(QUEST_KEY, PersistentDataType.STRING, def.quest_lectern);
            lectern.update();
            ItemStack book = quests == null ? null : quests.lecternBook(def.quest_lectern);
            if (book != null && w.getBlockAt(v[0], v[1], v[2]).getState(false) instanceof Lectern live) live.getInventory().setItem(0, book);
        }
        p.finalized = true;
        registerAltar(p);
        store.markDirty();
    }

    private void registerAltar(Placement p) {
        if (p.altar == null || p.altarRegistered) return;
        StructureDef def = defs.get(p.id);
        World w = p.bukkitWorld();
        if (def == null || def.boss == null || w == null) return;
        Location at = new Location(w, p.altar[0], p.altar[1], p.altar[2]);
        if (Bridges.registerAltar(at, def.boss)) {
            p.altarRegistered = true;
            store.markDirty();
        }
    }

    // ------------------------------------------------------------------ players near structures

    private void playerTick() {
        long now = System.currentTimeMillis();
        for (Player pl : Bukkit.getOnlinePlayers()) {
            if (pl.getGameMode() == GameMode.SPECTATOR) continue;
            Location l = pl.getLocation();
            for (Placement p : store.near(l.getWorld().getName(), l.getBlockX(), l.getBlockZ(), 2)) {
                if (p.contains(l.getX(), l.getY(), l.getZ(), 1.5)) {
                    if (p.inside.add(pl.getUniqueId())) enter(pl, p);
                } else {
                    p.inside.remove(pl.getUniqueId());
                }
                if (!p.spawns.isEmpty() && pl.getGameMode() != GameMode.CREATIVE) guards(p, l, now);
                if (!p.lecterns.isEmpty()) beckon(pl, p, l);
            }
        }
    }

    private void enter(Player pl, Placement p) {
        StructureDef def = defs.get(p.id);
        AdvancementModule.addUnique(pl, "unique_structures", p.id);
        AdvancementModule.criterion(pl, "structure:" + p.id);
        if (def != null && def.boss != null) AdvancementModule.event(pl, "arena_found");
        QuestModule q = QuestModule.get();
        if (q != null) q.onVisit(pl, p.id);
        PersistentDataContainer pdc = pl.getPersistentDataContainer();
        LinkedHashSet<String> found = split(pdc.get(FOUND_KEY, PersistentDataType.STRING), ";");
        if (found.add(p.key())) {
            if (Set.of("bellhart_abbey", "furnace_drydock", "unwritten_reliquary", "drowned_colossus", "skyward_spire").contains(p.id))
                dk.ondskabensherre.eventyr.weekly.WeeklyModule.event("landmark", 1, p.key(), List.of(pl), "landmark:" + pl.getUniqueId() + ":" + p.key());
            while (found.size() > MAX_FOUND) found.remove(found.iterator().next());
            pdc.set(FOUND_KEY, PersistentDataType.STRING, String.join(";", found));
        }
        String name = def == null ? p.id : def.name;
        LinkedHashSet<String> seen = split(pdc.get(SEEN_KEY, PersistentDataType.STRING), ",");
        if (seen.add(p.id)) {
            pdc.set(SEEN_KEY, PersistentDataType.STRING, String.join(",", seen));
            String desc = def == null || def.description == null ? "" : def.description;
            if (desc.length() > 70) {
                int cut = desc.lastIndexOf(' ', 67);
                desc = desc.substring(0, cut > 20 ? cut : 67) + "...";
            }
            pl.showTitle(Title.title(Component.text(name, GOLD), Component.text(desc, NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(3200), Duration.ofMillis(900))));
            pl.playSound(pl.getLocation(), def != null && def.boss != null ? Sound.ENTITY_WARDEN_HEARTBEAT : Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, 0.7f);
            String summon = def != null && def.boss != null ? summonItemName(def.boss) : null;
            if (summon != null) {
                pl.sendMessage(Component.text("An altar stands here. It waits for ", NamedTextColor.GRAY)
                        .append(Component.text(summon, GOLD)).append(Component.text(".", NamedTextColor.GRAY)));
            }
        } else {
            pl.sendActionBar(Component.text(name, GOLD));
        }
    }

    /** Quest lecterns glimmer for players who have not taken (or are due to deliver to) their quest. */
    private void beckon(Player pl, Placement p, Location l) {
        StructureDef def = defs.get(p.id);
        QuestModule q = QuestModule.get();
        if (def == null || def.quest_lectern == null || q == null) return;
        boolean deliver = q.awaitsDelivery(pl, def.quest_lectern);
        if (!deliver && (QuestModule.isActive(pl, def.quest_lectern) || QuestModule.isDone(pl, def.quest_lectern))) return;
        for (int[] v : p.lecterns) {
            double dx = v[0] + 0.5 - l.getX(), dy = v[1] - l.getY(), dz = v[2] + 0.5 - l.getZ();
            if (dx * dx + dy * dy + dz * dz > 18 * 18) continue;
            Location at = new Location(l.getWorld(), v[0] + 0.5, v[1] + 1.2, v[2] + 0.5);
            if (deliver) pl.spawnParticle(Particle.HAPPY_VILLAGER, at, 6, 0.3, 0.2, 0.3, 0);
            else pl.spawnParticle(Particle.ENCHANT, at.clone().add(0, 0.4, 0), 14, 0.25, 0.3, 0.25, 0.9);
        }
    }

    /** Name of the item that summons a boss (from bosses.json), or null. */
    private static String summonItemName(String bossId) {
        JsonElement raw = Eventyr.get().content().raw("bosses");
        if (raw == null || !raw.isJsonArray()) return null;
        for (JsonElement e : raw.getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            if (!o.has("id") || !bossId.equals(o.get("id").getAsString()) || !o.has("summon_item") || o.get("summon_item").isJsonNull()) continue;
            String ref = o.get("summon_item").getAsString();
            ItemDef d = ref.startsWith("eventyr:") ? Eventyr.get().content().items.get(ref.substring(8)) : null;
            return d == null ? ref : d.name;
        }
        return null;
    }

    private static LinkedHashSet<String> split(String raw, String sep) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) out.addAll(Arrays.asList(raw.split(sep)));
        return out;
    }

    private void guards(Placement p, Location near, long now) {
        StructureDef def = defs.get(p.id);
        World w = near.getWorld();
        if (def == null || def.mobs == null || def.mobs.isEmpty()) return;
        for (int i = 0; i < p.spawns.size(); i++) {
            int[] s = p.spawns.get(i);
            double dx = s[0] + 0.5 - near.getX(), dy = s[1] - near.getY(), dz = s[2] + 0.5 - near.getZ();
            if (dx * dx + dy * dy + dz * dz > GUARD_RANGE * GUARD_RANGE) continue;
            UUID u = p.alive.get(i);
            if (u != null) {
                Entity e = Bukkit.getEntity(u);
                if (e != null && e.isValid()) continue;
                p.alive.remove(i);
            }
            Long died = p.diedAt.get(i);
            if (died != null && now - died < RESPAWN_MS) continue;
            Location at = new Location(w, s[0] + 0.5, s[1], s[2] + 0.5);
            if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) {
                p.diedAt.put(i, now);
                continue;
            }
            String mob = def.guardian != null && i == p.spawns.size() - 1 ? def.guardian
                    : def.mobs.get(ThreadLocalRandom.current().nextInt(def.mobs.size()));
            LivingEntity le = Bridges.spawnMob(mob, at);
            if (le == null) {
                p.diedAt.put(i, now);
                continue;
            }
            le.getPersistentDataContainer().set(GUARD_KEY, PersistentDataType.STRING, p.key() + "#" + i);
            p.alive.put(i, le.getUniqueId());
        }
    }

    /** Guards and mimics saved in chunks: adopt a guard whose slot is free, drop duplicates and stray mimic bodies. */
    @EventHandler
    public void onEntityAdd(EntityAddToWorldEvent e) {
        Entity ent = e.getEntity();
        if (Mimic.isBody(ent) && !mimics.containsKey(ent.getUniqueId())) {
            ent.getScheduler().run(Eventyr.get(), dk.ondskabensherre.eventyr.Perf.entity("dk.ondskabensherre.eventyr.structure.StructureModule", t -> ent.remove()), null);
            return;
        }
        String tag = ent.getPersistentDataContainer().get(GUARD_KEY, PersistentDataType.STRING);
        if (tag == null) return;
        int hash = tag.lastIndexOf('#');
        Placement p = hash < 0 ? null : store.byKey(tag.substring(0, hash));
        if (p == null) return;
        int idx;
        try {
            idx = Integer.parseInt(tag.substring(hash + 1));
        } catch (NumberFormatException ex) {
            return;
        }
        UUID cur = p.alive.get(idx);
        if (cur == null) {
            p.alive.put(idx, ent.getUniqueId());
        } else if (!cur.equals(ent.getUniqueId())) {
            Entity other = Bukkit.getEntity(cur);
            if (other != null && other.isValid()) ent.getScheduler().run(Eventyr.get(), dk.ondskabensherre.eventyr.Perf.entity("dk.ondskabensherre.eventyr.structure.StructureModule", t -> ent.remove()), null);
            else p.alive.put(idx, ent.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Mimic m = mimics.remove(dead.getUniqueId());
        if (m != null) {
            mimicDeath(e, m);
            return;
        }
        String tag = dead.getPersistentDataContainer().get(GUARD_KEY, PersistentDataType.STRING);
        if (tag == null) return;
        int hash = tag.lastIndexOf('#');
        Placement p = hash < 0 ? null : store.byKey(tag.substring(0, hash));
        if (p == null) return;
        try {
            int idx = Integer.parseInt(tag.substring(hash + 1));
            p.alive.remove(idx);
            p.diedAt.put(idx, System.currentTimeMillis());
        } catch (NumberFormatException ignored) {
            // malformed tag: nothing to track
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        for (Placement p : store.all()) p.inside.remove(u);
    }

    // ------------------------------------------------------------------ mimics

    private void mimicTick() {
        if (mimics.isEmpty()) return;
        for (Iterator<Mimic> it = mimics.values().iterator(); it.hasNext(); ) {
            Mimic m = it.next();
            if (m.tick()) continue;
            it.remove();
            if (!m.body.isDead()) m.restore();
            else m.remove();
        }
    }

    private void reveal(Block block, String lootTable, Player p) {
        Mimic m = Mimic.reveal(block, lootTable);
        block.setType(Material.AIR, false);
        mimics.put(m.body.getUniqueId(), m);
        m.body.setTarget(p);
        Damage.deal(m.body, p, 4);
        Damage.knock(p, block.getLocation().add(0.5, 0, 0.5), 0.7, 0.35);
        p.showTitle(Title.title(Component.empty(), Component.text("The chest bites!", NamedTextColor.RED),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(400))));
        AdvancementModule.discover(p, "mimic");
    }

    private void mimicDeath(EntityDeathEvent e, Mimic m) {
        e.getDrops().clear();
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) { e.setDroppedExp(0); m.remove(); return; }
        LootModule loot = LootModule.get();
        if (loot != null && loot.has(m.lootTable)) {
            Random r = ThreadLocalRandom.current();
            e.getDrops().addAll(loot.roll(m.lootTable, r));
            e.getDrops().addAll(loot.roll(m.lootTable, r));
        }
        e.setDroppedExp(25);
        Location l = m.body.getLocation();
        l.getWorld().playSound(l, Sound.BLOCK_CHEST_LOCKED, 1f, 0.5f);
        l.getWorld().spawnParticle(Particle.BLOCK, l.clone().add(0, 0.5, 0), 30, 0.4, 0.4, 0.4,
                Material.CHEST.createBlockData());
        m.remove();
        Player killer = m.body.getKiller();
        if (killer != null) AdvancementModule.discover(killer, "mimic");
    }

    @EventHandler(ignoreCancelled = true)
    public void onMimicHit(EntityDamageByEntityEvent e) {
        Mimic biter = mimics.get(e.getDamager().getUniqueId());
        if (biter != null) biter.snap();
        Mimic hurt = mimics.get(e.getEntity().getUniqueId());
        if (hurt != null && ThreadLocalRandom.current().nextInt(3) == 0) hurt.snap();
    }

    // ------------------------------------------------------------------ chests, lecterns

    /** World stations (LOWEST): mimic chests and quest lecterns, unless a sneaking player uses the held item. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        Player p = e.getPlayer();
        if (Input.skip(p) || Input.sneakUse(p)) return;
        if (b.getType() == Material.CHEST) {
            String table = tag(b, Mimic.CHEST_KEY);
            if (table == null) return;
            e.setCancelled(true);
            Input.claim(p);
            reveal(b, table, p);
        } else if (b.getType() == Material.LECTERN) {
            String quest = tag(b, QUEST_KEY);
            QuestModule q = QuestModule.get();
            if (quest == null || q == null) return;
            if (q.onLectern(p, quest)) {
                e.setCancelled(true);
                Input.claim(p);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTakeBook(PlayerTakeLecternBookEvent e) {
        if (tag(e.getLectern().getBlock(), QUEST_KEY) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (b.getType() == Material.CHEST) {
            String table = tag(b, Mimic.CHEST_KEY);
            if (table == null) return;
            e.setCancelled(true);
            reveal(b, table, e.getPlayer());
        } else if (b.getType() == Material.LECTERN && tag(b, QUEST_KEY) != null && e.getPlayer().getGameMode() != GameMode.CREATIVE) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Component.text("The lectern will not budge.", NamedTextColor.GRAY));
        }
    }

    private static String tag(Block b, NamespacedKey key) {
        BlockState s = b.getState(false);
        return s instanceof TileState t ? t.getPersistentDataContainer().get(key, PersistentDataType.STRING) : null;
    }

    // ------------------------------------------------------------------ public API

    /** Nearest placed copy of a structure in the same world, or null. */
    public Location nearest(String structureId, Location from) {
        Placement best = null;
        double bd = Double.MAX_VALUE;
        for (Placement p : store.all()) {
            if (!p.id.equals(structureId) || !p.world.equals(from.getWorld().getName())) continue;
            double d = p.dist2(from.getX(), from.getZ());
            if (d < bd) { bd = d; best = p; }
        }
        return best == null ? null : best.center();
    }

    /**
     * The mythic-bearing loot table of the structure hoard chest at this block, or null. Lets chests filled before
     * the per-opener mythic roll existed take part too (owner 2026-11-03: "it should count what was old").
     */
    public String hoardTableAt(org.bukkit.block.Block b) {
        if (store == null || b == null) return null;
        LootModule loot = LootModule.get();
        if (loot == null) return null;
        for (Placement p : store.inChunk(b.getWorld().getName(), b.getX() >> 4, b.getZ() >> 4)) {
            StructureDef def = defs.get(p.id);
            if (def == null || def.loot_table == null || !loot.hasMythics(def.loot_table)) continue;
            for (int[] v : p.chests) if (v[0] == b.getX() && v[1] == b.getY() && v[2] == b.getZ()) return def.loot_table;
        }
        return null;
    }

    /** id and center of every placed structure (all worlds), for waystones and similar. */
    public List<Map.Entry<String, Location>> allPlaced() {
        List<Map.Entry<String, Location>> out = new ArrayList<>();
        for (Placement p : store.all()) {
            Location c = p.center();
            if (c != null) out.add(Map.entry(p.id, c));
        }
        return out;
    }

    /** Every placed copy of a structure (all worlds). */
    public List<Location> locations(String structureId) {
        List<Location> out = new ArrayList<>();
        for (Placement p : store.all()) {
            Location c = p.id.equals(structureId) ? p.center() : null;
            if (c != null) out.add(c);
        }
        return out;
    }

    /** Structures this player has stepped into (most recent last), as their center locations. */
    public List<Location> discovered(Player player) {
        List<Location> out = new ArrayList<>();
        for (String key : split(player.getPersistentDataContainer().get(FOUND_KEY, PersistentDataType.STRING), ";")) {
            Placement p = store.byKey(key);
            Location c = p == null ? null : p.center();
            if (c != null) out.add(c);
        }
        return out;
    }

    /** Id of the structure containing this location, or null. */
    public String structureAt(Location loc) {
        for (Placement p : store.near(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockZ(), 0)) {
            if (p.contains(loc.getX(), loc.getY(), loc.getZ(), 0)) return p.id;
        }
        return null;
    }

    /** Display name of a structure id (falls back to the id). */
    public String name(String structureId) {
        StructureDef d = defs.get(structureId);
        return d == null || d.name == null ? structureId : d.name;
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        SuggestionProvider<CommandSourceStack> ids = (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            for (String id : defs.keySet()) if (id.startsWith(typed)) builder.suggest(id);
            return builder.buildFuture();
        };
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("structure")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("list").executes(this::cmdList))
                .then(Commands.literal("place").then(Commands.argument("id", StringArgumentType.word())
                        .suggests(ids).executes(this::cmdPlace)))
                .then(Commands.literal("locate").then(Commands.argument("id", StringArgumentType.word())
                        .suggests(ids).executes(this::cmdLocate)))
                .then(Commands.literal("ensure").executes(this::cmdEnsure))
                .then(Commands.literal("seed").executes(c -> seed(c, 0))
                        .then(Commands.argument("count", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 20))
                                .executes(c -> seed(c, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "count")))));
        CommandHub.register(root, "Eventyr structures (admin): place, list, locate, ensure, seed");
    }

    /** /structure seed [count]: put the newer structures into the already generated overworld (Seeds). */
    private int seed(CommandContext<CommandSourceStack> ctx, int count) {
        if (storeBroken) {   // placements would not be saved, so a later seed would build everything again
            ctx.getSource().getSender().sendMessage(net.kyori.adventure.text.Component.text(
                    "structures.yml is broken; fix it before seeding.", net.kyori.adventure.text.format.NamedTextColor.RED));
            return 0;
        }
        // each placement is built in one tick (tens of ms); best run while nobody is online
        Seeds.start(this, ctx.getSource().getSender(), count, p -> {
            tryFinalize(p);
            if (!p.finalized) scheduleFinalize(p);
        });
        return 1;
    }

    private int cmdList(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        Map<String, Integer> counts = new HashMap<>();
        for (Placement p : store.all()) counts.merge(p.id, 1, Integer::sum);
        s.sendMessage(Component.text("Eventyr structures (" + defs.size() + "):", GOLD));
        for (StructureDef d : defs.values()) {
            s.sendMessage(Component.text(" " + d.id, NamedTextColor.YELLOW)
                    .append(Component.text(" " + d.generator + "/" + d.palette + ", " + d.dimension + ", 1 in " + d.rarity
                            + (d.boss != null ? ", boss " + d.boss : "") + " - placed " + counts.getOrDefault(d.id, 0), NamedTextColor.GRAY)));
        }
        return 1;
    }

    /**
     * /structure ensure: every boss arena exists at least once. A missing one is built on a ring around (0, 0) just
     * past its min_distance_from_spawn (spaced by angle, inside the world border) in its own dimension, so every boss
     * can be reached on day one without exploring or pre-generating the world.
     */
    private int cmdEnsure(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        Map<String, Integer> counts = new HashMap<>();
        for (Placement p : store.all()) counts.merge(p.id, 1, Integer::sum);
        int built = 0, had = 0, failed = 0, k = 0;
        for (StructureDef d : defs.values()) {
            if (d.boss == null || !released(d)) continue;
            k++;
            if (counts.getOrDefault(d.id, 0) > 0) { had++; continue; }
            World w = worldFor(d.dimension);
            if (w == null) { failed++; s.sendMessage(Component.text("No " + d.dimension + " world for " + d.id, NamedTextColor.RED)); continue; }
            double border = Math.max(400, w.getWorldBorder().getSize() / 2 - 160);
            double r = Math.min(border, (d.min_distance_from_spawn == null ? 300 : d.min_distance_from_spawn) + 150 + (k % 3) * 60);
            Placement p = null;
            for (int attempt = 0; attempt < 8 && p == null; attempt++) {
                double a = Math.toRadians(k * 137.5 + attempt * 45);
                int x = (int) Math.round(Math.cos(a) * r), z = (int) Math.round(Math.sin(a) * r);
                w.getChunkAt(x >> 4, z >> 4).load(true);
                Integer y = switch (w.getEnvironment()) {
                    case NETHER -> 70;
                    case THE_END -> w.getHighestBlockYAt(x, z) > 0 ? w.getHighestBlockYAt(x, z) : 64;
                    default -> w.getHighestBlockYAt(x, z);
                };
                if ("ocean_floor".equals(d.y_mode)) y = null;
                p = build(Canvas.of(w), d, w.getName(), x, z, new Random(), dimension(w.getEnvironment()), y);
            }
            if (p == null) { failed++; s.sendMessage(Component.text("Could not build " + d.id, NamedTextColor.RED)); continue; }
            store.add(p, null);
            tryFinalize(p);
            if (!p.finalized) scheduleFinalize(p);
            built++;
            s.sendMessage(Component.text("Built " + d.name + " (" + d.boss + ") at " + w.getName() + " " + p.x + " " + p.y + " " + p.z, NamedTextColor.GREEN));
        }
        String line = "Boss arenas: " + had + " already there, " + built + " built, " + failed + " failed (" + k + " total)";
        Eventyr.get().getLogger().info("EVENTYR-ENSURE " + line);
        s.sendMessage(Component.text(line, failed == 0 ? NamedTextColor.GREEN : NamedTextColor.RED));
        return 1;
    }

    private static World worldFor(String dimension) {
        World.Environment env = switch (dimension == null ? "overworld" : dimension) {
            case "nether" -> World.Environment.NETHER;
            case "end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        for (World w : org.bukkit.Bukkit.getWorlds()) if (w.getEnvironment() == env) return w;
        return null;
    }

    private int cmdPlace(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        StructureDef def = defs.get(StringArgumentType.getString(ctx, "id"));
        if (def == null) {
            s.sendMessage(Component.text("Unknown structure.", NamedTextColor.RED));
            return 0;
        }
        Location l = ctx.getSource().getLocation();
        World w = l.getWorld();
        Placement p = build(Canvas.of(w), def, w.getName(), l.getBlockX(), l.getBlockZ(),
                new Random(), dimension(w.getEnvironment()), l.getBlockY() - 1);
        if (p == null) {
            s.sendMessage(Component.text("Could not build " + def.id + " here.", NamedTextColor.RED));
            return 0;
        }
        store.add(p, null);
        tryFinalize(p);
        if (!p.finalized) scheduleFinalize(p);
        s.sendMessage(Component.text("Placed " + def.name + " at " + p.x + " " + p.y + " " + p.z + ".", NamedTextColor.GREEN));
        return 1;
    }

    private int cmdLocate(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        String id = StringArgumentType.getString(ctx, "id");
        if (!defs.containsKey(id)) {
            s.sendMessage(Component.text("Unknown structure.", NamedTextColor.RED));
            return 0;
        }
        Location from = ctx.getSource().getLocation();
        Location at = nearest(id, from);
        if (at == null) {
            s.sendMessage(Component.text("No " + name(id) + " has generated in this world yet.", NamedTextColor.GRAY));
            return 0;
        }
        int dist = (int) Math.sqrt(Math.pow(at.getX() - from.getX(), 2) + Math.pow(at.getZ() - from.getZ(), 2));
        String coords = at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
        s.sendMessage(Component.text(name(id) + ": " + coords + " (" + dist + " blocks)", NamedTextColor.YELLOW)
                .clickEvent(ClickEvent.suggestCommand("/tp @s " + coords)));
        return 1;
    }
}
