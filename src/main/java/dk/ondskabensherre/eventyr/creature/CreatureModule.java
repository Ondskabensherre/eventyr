package dk.ondskabensherre.eventyr.creature;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Squid;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Rare wild creatures: six in the ocean (Giant Squid, Orca pods, Great White, Deepsong Whale, Lanternjaw, Driftbell
 * swarms) and seven on land (Barkhide Stag, Sand Wyrm, Rimeback Yeti, Cragtalon Roc, Jadecoil Serpent, Bogjaw
 * Crocodile and the rare mini-boss Gravelmaw Behemoth).
 *
 * Their stats, drops and library abilities live in content/mobs.json (replace_chance 0); this module spawns them
 * itself near players every 10 s with per-creature chances and HARD caps (per id and in total, never two of a kind
 * near the same player), builds them through {@link MobModule#spawn} (so they get their rig, abilities and drops) and
 * runs a {@link Brain} per creature for the custom behaviour. It also owns three shared mechanics: holds (a creature
 * grabbing a player: squid, roc, serpent, crocodile; the player breaks free by hitting it), bleeding (sharks; bleeding
 * players are smelled from further away) and boss bars for the big ones. Creatures are never saved with chunks and
 * are removed on disable, so nothing can pile up. Admin: /eventyr creature spawn|list|clear.
 */
public final class CreatureModule implements Module, Listener {

    /** Where a creature spawns. */
    enum Habitat { WATER, DEEP_WATER, ABYSS, LAND, SAND, PEAK, SWAMP }

    /** One spawn rule: chance per 10 s check per eligible player, cap of live groups, group size. */
    record Rule(String id, Set<String> biomes, Habitat habitat, double chance, int cap, int groupMin, int groupMax) {}

    private static final List<Rule> RULES = List.of(
            new Rule("giant_squid", set("deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean"), Habitat.DEEP_WATER, 0.004, 1, 1, 1),
            new Rule("orca", set("ocean", "cold_ocean", "deep_cold_ocean", "frozen_ocean", "deep_frozen_ocean", "deep_ocean"), Habitat.WATER, 0.018, 2, 2, 3),
            new Rule("great_white", set("ocean", "warm_ocean", "lukewarm_ocean", "deep_lukewarm_ocean", "deep_ocean"), Habitat.WATER, 0.016, 2, 1, 1),
            new Rule("deepsong_whale", set("deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean", "ocean"), Habitat.DEEP_WATER, 0.012, 2, 1, 1),
            new Rule("lanternjaw", set("deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean"), Habitat.ABYSS, 0.05, 2, 1, 1),
            new Rule("driftbell", set("ocean", "warm_ocean", "lukewarm_ocean", "deep_lukewarm_ocean", "deep_ocean"), Habitat.WATER, 0.02, 2, 4, 6),
            new Rule("barkhide_stag", set("forest", "birch_forest", "old_growth_birch_forest", "flower_forest", "dark_forest", "taiga",
                    "old_growth_pine_taiga", "old_growth_spruce_taiga"), Habitat.LAND, 0.02, 3, 1, 1),
            new Rule("sand_wyrm", set("desert"), Habitat.SAND, 0.015, 2, 1, 1),
            new Rule("rimeback_yeti", set("snowy_plains", "ice_spikes", "snowy_slopes", "grove", "snowy_taiga", "frozen_river"), Habitat.LAND, 0.015, 2, 1, 1),
            new Rule("cragtalon_roc", set("jagged_peaks", "frozen_peaks", "stony_peaks", "snowy_peaks", "windswept_hills",
                    "windswept_gravelly_hills"), Habitat.PEAK, 0.015, 2, 1, 1),
            new Rule("jadecoil_serpent", set("jungle", "sparse_jungle", "bamboo_jungle"), Habitat.LAND, 0.02, 2, 1, 1),
            new Rule("bogjaw_crocodile", set("swamp", "mangrove_swamp"), Habitat.SWAMP, 0.025, 3, 1, 1),
            new Rule("gravelmaw_behemoth", set("badlands", "eroded_badlands", "wooded_badlands"), Habitat.LAND, 0.004, 1, 1, 1));

    /** Never more creatures than this alive at once (all kinds, every group member counts). */
    private static final int TOTAL_CAP = 30;
    /** Minimum time between two Behemoth spawns (ticks): 40 minutes. */
    private static final long BEHEMOTH_GAP = 20L * 60 * 40;
    private static final int DESPAWN_AFTER = 20 * 60;

    private static Set<String> set(String... biomes) {
        Set<String> s = new HashSet<>();
        for (String b : biomes) s.add("minecraft:" + b);
        return Set.copyOf(s);
    }

    /** A live creature. */
    static final class Live {
        final Mob entity;
        final String id;
        final UUID group;
        final Brain brain;
        int lonely;
        BossBar bar;
        final Set<UUID> viewers = new HashSet<>();
        long lastFight;

        Live(Mob entity, String id, UUID group, Brain brain) {
            this.entity = entity;
            this.id = id;
            this.group = group;
            this.brain = brain;
        }
    }

    /** A creature holding a player in place (grab, carry, coil, death roll). */
    static final class Hold {
        final Player player;
        final Mob by;
        final Supplier<Location> anchor;
        final double damage, breakAt;
        final int period;
        final Runnable onEnd;
        int left;
        double broken;
        int age;

        Hold(Player player, Mob by, Supplier<Location> anchor, int ticks, double damage, int period, double breakAt, Runnable onEnd) {
            this.player = player;
            this.by = by;
            this.anchor = anchor;
            this.left = ticks;
            this.damage = damage;
            this.period = Math.max(1, period);
            this.breakAt = breakAt;
            this.onEnd = onEnd;
        }
    }

    private final Map<UUID, Live> live = new LinkedHashMap<>();
    private final Map<UUID, Hold> holds = new HashMap<>();
    private final Map<UUID, int[]> bleeding = new HashMap<>();
    private BukkitTask tick, spawner;
    private long ticks;
    private long lastBehemoth = -BEHEMOTH_GAP;

    public static CreatureModule get() {
        return Eventyr.get().module(CreatureModule.class);
    }

    @Override
    public void enable() {
        tick = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.creature.CreatureModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        spawner = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.creature.CreatureModule").runTaskTimer(Eventyr.get(), this::spawnRound, 200L, 200L);
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) CreatureSignatures.register(abilities);
        CommandHub.register(Commands.literal("eventyr").then(command()), "Eventyr admin commands");
    }

    @Override
    public void disable() {
        if (tick != null) tick.cancel();
        if (spawner != null) spawner.cancel();
        for (Hold h : new ArrayList<>(holds.values())) release(h, false);
        holds.clear();
        for (Live c : new ArrayList<>(live.values())) {
            forget(c);
            if (c.entity.isValid()) c.entity.remove();
        }
        live.clear();
        bleeding.clear();
        CreatureSignatures.shutdown();
        OceanBrains.reset();
        CFx.shutdown();
    }

    // ------------------------------------------------------------------ spawning

    private void spawnRound() {
        if (MobModule.get() == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getEnvironment() != World.Environment.NORMAL) continue;
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
            if (live.size() >= TOTAL_CAP) return;
            String biome = p.getLocation().getBlock().getBiome().getKey().toString();
            List<Rule> fits = new ArrayList<>();
            for (Rule r : RULES) if (r.biomes().contains(biome)) fits.add(r);
            java.util.Collections.shuffle(fits);
            for (Rule r : fits) {
                if (CFx.rnd().nextDouble() >= chance(r, p)) continue;
                if (groups(r.id()) >= r.cap() || near(r.id(), p.getLocation(), 96)) continue;
                if (r.id().equals("gravelmaw_behemoth") && ticks - lastBehemoth < BEHEMOTH_GAP) continue;
                Location at = spot(r, p);
                if (at == null) continue;
                spawnGroup(r, at);
                break;
            }
        }
    }

    private double chance(Rule r, Player p) {
        double c = r.chance();
        switch (r.id()) {
            case "giant_squid" -> c *= Brain.inBoat(p) ? 3.5 : 1.0;
            case "great_white" -> c *= (bleeding(p) || CFx.healthFraction(p) < 0.5) ? 3.0 : 1.0;
            case "driftbell" -> c *= p.getWorld().isDayTime() ? 1.0 : 2.0;
            case "lanternjaw" -> c *= (p.isInWater() && p.getLocation().getY() < 45) ? 1.0 : 0.0;
            case "cragtalon_roc" -> c *= p.getLocation().getY() >= 100 ? 1.0 : 0.25;
            default -> { }
        }
        return c;
    }

    /** A spawn point 24-44 blocks from the player that suits the habitat, or null. */
    private Location spot(Rule r, Player p) {
        World w = p.getWorld();
        for (int attempt = 0; attempt < 6; attempt++) {
            double a = CFx.rnd().nextDouble(Math.PI * 2), d = 24 + CFx.rnd().nextDouble(20);
            int x = (int) Math.floor(p.getLocation().getX() + Math.cos(a) * d);
            int z = (int) Math.floor(p.getLocation().getZ() + Math.sin(a) * d);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            int top = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
            String biome = w.getBiome(x, top, z).getKey().toString();
            if (!r.biomes().contains(biome) && r.habitat() != Habitat.PEAK) continue;
            int floor = w.getHighestBlockYAt(x, z, HeightMap.OCEAN_FLOOR);
            int ground = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block surface = w.getBlockAt(x, top, z), soil = w.getBlockAt(x, ground, z);
            boolean water = surface.getType() == Material.WATER;
            int depth = top - floor;
            Location at = null;
            switch (r.habitat()) {
                case WATER -> { if (water && depth >= 5) at = new Location(w, x + 0.5, top - 3, z + 0.5); }
                case DEEP_WATER -> { if (water && depth >= 12) at = new Location(w, x + 0.5, Math.max(floor + 3, top - 9), z + 0.5); }
                case ABYSS -> { if (water && depth >= 12 && floor < 40) at = new Location(w, x + 0.5, floor + 3, z + 0.5); }
                case LAND -> { if (soil.getType().isSolid()) at = new Location(w, x + 0.5, ground + 1, z + 0.5); }
                case SAND -> {
                    Material m = soil.getType();
                    if (m == Material.SAND || m == Material.RED_SAND || m == Material.SANDSTONE) at = new Location(w, x + 0.5, ground + 1, z + 0.5);
                }
                case PEAK -> { if (ground >= 95 && soil.getType().isSolid()) at = new Location(w, x + 0.5, ground + 10, z + 0.5); }
                case SWAMP -> {
                    if (soil.getType().isSolid() || (soil.isLiquid() && top - floor <= 4)) at = new Location(w, x + 0.5, ground + 1, z + 0.5);
                }
            }
            if (at != null && (r.habitat() == Habitat.PEAK || at.getBlock().isPassable() || at.getBlock().isLiquid())) return at;
        }
        return null;
    }

    /** Spawns a group of {@code r.id()} at {@code at}; returns the members. */
    List<Mob> spawnGroup(Rule r, Location at) {
        List<Mob> out = new ArrayList<>();
        int n = r.groupMin() + (r.groupMax() > r.groupMin() ? CFx.rnd().nextInt(r.groupMax() - r.groupMin() + 1) : 0);
        UUID group = UUID.randomUUID();
        for (int i = 0; i < n && live.size() < TOTAL_CAP; i++) {   // a swarm never pushes the total over the cap
            Location l = i == 0 ? at : at.clone().add(CFx.rnd().nextDouble(-2.5, 2.5), CFx.rnd().nextDouble(-1, 1), CFx.rnd().nextDouble(-2.5, 2.5));
            if (i > 0 && !l.getBlock().isPassable() && !l.getBlock().isLiquid()) l = at.clone();
            Mob m = spawn(r.id(), l, group);
            if (m != null) out.add(m);
        }
        if (!out.isEmpty() && r.id().equals("gravelmaw_behemoth")) {
            lastBehemoth = ticks;
            for (Player p : at.getWorld().getNearbyPlayers(at, 96)) {
                p.sendActionBar(Component.text("The ground trembles... something huge is near.", TextColor.color(0xD9733A)));
                p.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.7f, 0.5f);
            }
        }
        return out;
    }

    /** Spawns one creature (also used by the admin command). */
    Mob spawn(String id, Location at, UUID group) {
        MobModule mobs = MobModule.get();
        if (mobs == null) return null;
        LivingEntity le = mobs.spawn(id, at);
        if (!(le instanceof Mob m)) {
            if (le != null) le.remove();
            return null;
        }
        prepare(m, id);
        Brain b = brain(id, m);
        if (b == null) return m;
        live.put(m.getUniqueId(), new Live(m, id, group, b));
        return m;
    }

    /** Vanilla AI trimming so the bases behave like the creature, not like a dolphin or squid. */
    private static void prepare(Mob m, String id) {
        m.setPersistent(false);
        m.setRemoveWhenFarAway(true);
        if (m instanceof Ageable a) a.setAdult();
        var goals = Bukkit.getMobGoals();
        if (m instanceof Dolphin d) {
            goals.removeGoal(d, VanillaGoal.DOLPHIN_SWIM_WITH_PLAYER);
            goals.removeGoal(d, VanillaGoal.DOLPHIN_SWIM_TO_TREASURE);
            goals.removeGoal(d, VanillaGoal.DOLPHIN_PLAY_WITH_ITEMS);
            goals.removeGoal(d, VanillaGoal.DOLPHIN_MOVE_TO_ITEM);
            org.bukkit.entity.Creature c = d;
            goals.removeGoal(c, VanillaGoal.FOLLOW_PLAYER_RIDDEN_ENTITY);
            goals.removeGoal(c, VanillaGoal.AVOID_ENTITY);
            goals.removeGoal(c, VanillaGoal.BREATH_AIR);
            if (!id.equals("orca") && !id.equals("great_white")) goals.removeGoal(d, VanillaGoal.DOLPHIN_JUMP);
            if (id.equals("deepsong_whale")) {
                goals.removeGoal(c, VanillaGoal.MELEE_ATTACK);
                goals.removeGoal(c, VanillaGoal.HURT_BY);
            }
            m.setSilent(true);   // no dolphin squeaks; brains play their own voices
        }
        if (m instanceof Squid s) goals.removeGoal(s, VanillaGoal.SQUID_FLEE);
        if (m instanceof Phantom ph) {
            ph.setShouldBurnInDay(false);
            ph.setAnchorLocation(m.getLocation().clone().add(0, 4, 0));
        }
    }

    private Brain brain(String id, Mob m) {
        return switch (id) {
            case "giant_squid" -> new OceanBrains.Squid(this, m);
            case "orca" -> new OceanBrains.Orca(this, m);
            case "great_white" -> new OceanBrains.Shark(this, m);
            case "deepsong_whale" -> new OceanBrains.Whale(this, m);
            case "lanternjaw" -> new OceanBrains.Lanternjaw(this, m);
            case "driftbell" -> new OceanBrains.Driftbell(this, m);
            case "barkhide_stag" -> new LandBrains.Stag(this, m);
            case "sand_wyrm" -> new LandBrains.Wyrm(this, m);
            case "rimeback_yeti" -> new LandBrains.Yeti(this, m);
            case "cragtalon_roc" -> new LandBrains.Roc(this, m);
            case "jadecoil_serpent" -> new LandBrains.Serpent(this, m);
            case "bogjaw_crocodile" -> new LandBrains.Croc(this, m);
            case "gravelmaw_behemoth" -> new LandBrains.Behemoth(this, m);
            default -> null;
        };
    }

    private int groups(String id) {
        Set<UUID> g = new HashSet<>();
        for (Live c : live.values()) if (c.id.equals(id)) g.add(c.group);
        return g.size();
    }

    private boolean near(String id, Location at, double radius) {
        double r2 = radius * radius;
        for (Live c : live.values()) {
            if (c.id.equals(id) && c.entity.getWorld() == at.getWorld() && c.entity.getLocation().distanceSquared(at) < r2) return true;
        }
        return false;
    }

    /** Live members of a group (orca pods, driftbell swarms). */
    List<Mob> group(UUID group) {
        List<Mob> out = new ArrayList<>();
        for (Live c : live.values()) if (c.group.equals(group) && c.entity.isValid()) out.add(c.entity);
        return out;
    }

    UUID groupOf(Mob m) {
        Live c = live.get(m.getUniqueId());
        return c == null ? m.getUniqueId() : c.group;
    }

    Brain brainOf(Entity e) {
        Live c = e == null ? null : live.get(e.getUniqueId());
        return c == null ? null : c.brain;
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        ticks++;
        for (Live c : new ArrayList<>(live.values())) {
            Mob m = c.entity;
            if (!m.isValid() || m.isDead()) {
                forget(c);
                continue;
            }
            try {
                c.brain.age++;
                c.brain.tick();
            } catch (Throwable t) {
                Eventyr.get().getLogger().warning("Creature " + c.id + " tick failed: " + t);
            }
            if (m instanceof Dolphin && ticks % 100 == 0) m.setRemainingAir(m.getMaximumAir());
            if (ticks % 40 == 0) lonely(c);
            if (ticks % 10 == 0) bar(c);
        }
        if (!holds.isEmpty()) tickHolds();
        if (ticks % 20 == 0 && !bleeding.isEmpty()) tickBleeding();
    }

    /** Removes creatures nobody has been near for a minute. */
    private void lonely(Live c) {
        boolean someone = false;
        for (Player p : c.entity.getWorld().getNearbyPlayers(c.entity.getLocation(), 128)) {
            if (p.getGameMode() != GameMode.SPECTATOR) {
                someone = true;
                break;
            }
        }
        c.lonely = someone ? 0 : c.lonely + 40;
        if (c.lonely >= DESPAWN_AFTER) {
            forget(c);
            c.entity.remove();
        }
    }

    private void bar(Live c) {
        String name = c.brain.bar();
        if (name == null) {
            hideBar(c);
            return;
        }
        if (c.bar == null) {
            c.bar = BossBar.bossBar(Component.text(name, NamedTextColor.GOLD), 1f,
                    c.id.equals("gravelmaw_behemoth") ? BossBar.Color.RED : BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_10);
        }
        c.bar.progress((float) Math.max(0, Math.min(1, CFx.healthFraction(c.entity))));
        Set<UUID> now = new HashSet<>();
        for (Player p : c.entity.getWorld().getNearbyPlayers(c.entity.getLocation(), 48)) {
            now.add(p.getUniqueId());
            if (c.viewers.add(p.getUniqueId())) p.showBossBar(c.bar);
        }
        for (UUID u : new ArrayList<>(c.viewers)) {
            if (now.contains(u)) continue;
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(c.bar);
            c.viewers.remove(u);
        }
    }

    private void hideBar(Live c) {
        if (c.bar == null) return;
        for (UUID u : c.viewers) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(c.bar);
        }
        c.viewers.clear();
        c.bar = null;
    }

    private void forget(Live c) {
        live.remove(c.entity.getUniqueId());
        hideBar(c);
        for (Hold h : new ArrayList<>(holds.values())) if (h.by == c.entity) release(h, false);
        try {
            c.brain.cleanup();
        } catch (Throwable t) {
            Eventyr.get().getLogger().warning("Creature " + c.id + " cleanup failed: " + t);
        }
    }

    // ------------------------------------------------------------------ holds

    /** True if a creature currently holds {@code p}. */
    boolean held(Player p) {
        return holds.containsKey(p.getUniqueId());
    }

    /**
     * {@code by} grabs {@code p}: for {@code ticks} the player is pulled to {@code anchor} every tick, takes
     * {@code damage} every {@code period} ticks and breaks free after dealing {@code breakAt} damage to the holder.
     */
    void grab(Player p, Mob by, Supplier<Location> anchor, int ticks, double damage, int period, double breakAt, Runnable onEnd) {
        if (held(p) || !p.isValid()) return;
        if (p.getVehicle() != null) p.leaveVehicle();
        holds.put(p.getUniqueId(), new Hold(p, by, anchor, ticks, damage, period, breakAt, onEnd));
        p.sendActionBar(Component.text("You are caught! Hit it to break free!", TextColor.color(0xFF6A5A)));
    }

    private void tickHolds() {
        for (Hold h : new ArrayList<>(holds.values())) {
            Player p = h.player;
            if (!p.isOnline() || p.isDead() || !h.by.isValid() || h.by.isDead() || h.left-- <= 0 || p.getWorld() != h.by.getWorld()
                    || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
                release(h, false);
                continue;
            }
            h.age++;
            Location to = h.anchor.get();
            if (to == null || to.getWorld() != p.getWorld()) {
                release(h, false);
                continue;
            }
            Vector v = to.toVector().subtract(p.getLocation().toVector());
            double d = v.length();
            if (d > 6) {
                Location tp = to.clone();
                tp.setYaw(p.getLocation().getYaw());
                tp.setPitch(p.getLocation().getPitch());
                p.teleport(tp);
            } else p.setVelocity(d < 0.25 ? new Vector(0, 0.02, 0) : v.multiply(Math.min(0.6, 0.35 + d * 0.08)));
            p.setFallDistance(0);
            if (h.damage > 0 && h.age % h.period == 0) Damage.deal(h.by, p, h.damage);
        }
    }

    private void release(Hold h, boolean broke) {
        holds.remove(h.player.getUniqueId(), h);
        if (broke && h.player.isValid()) {
            h.player.sendActionBar(Component.text("You broke free!", TextColor.color(0x8CFF8C)));
            Damage.knock(h.player, h.by.getLocation(), 0.9, 0.35);
            CFx.sound(h.player.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.4f);
        }
        if (h.onEnd != null) {
            try { h.onEnd.run(); } catch (Throwable t) { Eventyr.get().getLogger().warning("hold end failed: " + t); }
        }
    }

    // ------------------------------------------------------------------ bleeding

    /** Makes {@code t} bleed for {@code seconds}: 1 damage a second, red drips, and sharks smell it from far away. */
    void bleed(LivingEntity t, LivingEntity source, int seconds) {
        int[] s = bleeding.get(t.getUniqueId());
        if (s != null) s[0] = Math.max(s[0], seconds);
        else bleeding.put(t.getUniqueId(), new int[]{seconds, 1});
        if (t instanceof Player p) p.sendActionBar(Component.text("You are bleeding!", TextColor.color(0xC8202A)));
        CFx.dust(CFx.center(t), Color.fromRGB(0x8A0A12), 1.4f, 8, 0.3);
    }

    /** Adds one bleed stack (each stack deals 1 damage a second) up to {@code maxStacks} and refreshes the time. */
    void bleedStack(LivingEntity t, LivingEntity source, int seconds, int maxStacks) {
        int[] s = bleeding.get(t.getUniqueId());
        if (s == null) bleed(t, source, seconds);
        else {
            s[0] = Math.max(s[0], seconds);
            s[1] = Math.min(maxStacks, s[1] + 1);
            CFx.dust(CFx.center(t), Color.fromRGB(0x8A0A12), 1.4f, 4 + 4 * s[1], 0.3);
        }
    }

    boolean bleeding(LivingEntity t) {
        return bleeding.containsKey(t.getUniqueId());
    }

    private void tickBleeding() {
        for (Map.Entry<UUID, int[]> e : new ArrayList<>(bleeding.entrySet())) {
            Entity en = Bukkit.getEntity(e.getKey());
            if (!(en instanceof LivingEntity le) || le.isDead() || e.getValue()[0]-- <= 0) {
                bleeding.remove(e.getKey());
                continue;
            }
            le.setNoDamageTicks(0);
            le.damage(e.getValue()[1]);
            Location at = CFx.center(le);
            CFx.dust(at, Color.fromRGB(0x8A0A12), 1.2f, 4 + e.getValue()[1], 0.25);
            if (le.isInWater()) CFx.dust(at.clone().add(0, -0.4, 0), Color.fromRGB(0xB0141E), 2.2f, 4, 0.6);
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && CreatureSignatures.diving(e.getEntity().getUniqueId())) {
            e.setCancelled(true);   // under the sand (Sand Dive)
            return;
        }
        CreatureSignatures.onFall(e);
        Live c = live.get(e.getEntity().getUniqueId());
        if (c == null) return;
        c.lastFight = ticks;
        if (c.id.equals("deepsong_whale")) e.setDamage(Math.min(e.getDamage(), 14));
        if (c.id.equals("gravelmaw_behemoth") && e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Projectile) {
            e.setDamage(e.getDamage() * 0.6);
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION || e.getCause() == EntityDamageEvent.DamageCause.DROWNING
                || e.getCause() == EntityDamageEvent.DamageCause.DRYOUT) {
            if (!c.id.equals("driftbell")) e.setCancelled(true);
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && c.id.equals("sand_wyrm")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        LivingEntity attacker = attacker(e.getDamager());
        Live victim = live.get(e.getEntity().getUniqueId());
        if (victim != null && attacker != null) {
            if (attacker instanceof Player p) {
                Hold h = holds.get(p.getUniqueId());
                if (h != null && h.by == victim.entity) {
                    h.broken += e.getFinalDamage();
                    if (h.broken >= h.breakAt) release(h, true);
                }
            }
            victim.brain.onHurt(e, attacker);
        }
        Live striker = live.get(e.getDamager().getUniqueId());
        if (striker != null && e.getEntity() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            striker.brain.onDealt(e, p);
        }
    }

    private static LivingEntity attacker(Entity damager) {
        if (damager instanceof Projectile pr && pr.getShooter() instanceof LivingEntity le) return le;
        return damager instanceof LivingEntity le ? le : null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        Live c = live.get(e.getEntity().getUniqueId());
        if (c == null) return;
        if (c.id.equals("gravelmaw_behemoth") || c.id.equals("giant_squid")) {
            Component t = Component.text("The " + (c.id.equals("giant_squid") ? "Giant Squid" : "Gravelmaw Behemoth") + " has fallen!", NamedTextColor.GOLD);
            for (Player p : e.getEntity().getWorld().getNearbyPlayers(e.getEntity().getLocation(), 64)) {
                p.sendMessage(t);
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            }
        }
        forget(c);
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        Live c = live.get(e.getEntity().getUniqueId());
        if (c != null) forget(c);
    }

    /** No feeding fish to an orca or riding a crocodile: right-clicks on creatures do nothing special. */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (live.containsKey(e.getRightClicked().getUniqueId())) e.setCancelled(true);
    }

    /** A held player cannot climb back into a boat. */
    @EventHandler(ignoreCancelled = true)
    public void onEnter(VehicleEnterEvent e) {
        if (e.getEntered() instanceof Player p && held(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent e) {
        CreatureSignatures.onProjectileHit(e);
    }

    /** Bleeding ends with death (else it can carry over to the respawn between two checks). */
    @EventHandler
    public void onPlayerDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        bleeding.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        CreatureSignatures.quit(e.getPlayer());
        Hold h = holds.get(e.getPlayer().getUniqueId());
        if (h != null) release(h, false);
        bleeding.remove(e.getPlayer().getUniqueId());
        for (Live c : live.values()) if (c.bar != null && c.viewers.remove(e.getPlayer().getUniqueId())) e.getPlayer().hideBossBar(c.bar);
    }

    // ------------------------------------------------------------------ admin

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("creature")
                .requires(s -> s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("list").executes(ctx -> {
                    Map<String, Integer> n = new LinkedHashMap<>();
                    for (Live c : live.values()) n.merge(c.id, 1, Integer::sum);
                    ctx.getSource().getSender().sendMessage(Component.text("Creatures alive: " + live.size() + "/" + TOTAL_CAP + " " + n
                            + "  holds: " + holds.size() + "  bleeding: " + bleeding.size() + "  effect displays: " + CFx.tempCount(), NamedTextColor.GOLD));
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    int n = live.size();
                    for (Live c : new ArrayList<>(live.values())) {
                        forget(c);
                        c.entity.remove();
                    }
                    ctx.getSource().getSender().sendMessage(Component.text("Removed " + n + " creatures.", NamedTextColor.GRAY));
                    return 1;
                }))
                .then(Commands.literal("spawn").then(Commands.argument("id", StringArgumentType.word()).suggests((ctx, b) -> {
                    for (Rule r : RULES) b.suggest(r.id());
                    return b.buildFuture();
                }).executes(ctx -> {
                    if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                    String id = StringArgumentType.getString(ctx, "id").toLowerCase(Locale.ROOT);
                    Rule rule = null;
                    for (Rule r : RULES) if (r.id().equals(id)) rule = r;
                    if (rule == null) {
                        p.sendMessage(Component.text("Unknown creature " + id, NamedTextColor.RED));
                        return 0;
                    }
                    Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(6));
                    List<Mob> made = spawnGroup(rule, at);
                    p.sendMessage(Component.text("Spawned " + made.size() + " " + id + ".", made.isEmpty() ? NamedTextColor.RED : NamedTextColor.GREEN));
                    return 1;
                })));
    }

    /** Live creatures (diagnostics). */
    Collection<Live> creatures() {
        return live.values();
    }

    long now() {
        return ticks;
    }
}
