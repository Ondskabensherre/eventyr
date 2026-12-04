package dk.ondskabensherre.eventyr.gang;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Gangs: rare roaming groups of 3-6 rigged mobs (content/gangs.json, members are mobs.json mobs). A gang appears near
 * a player in a fitting biome (never near the world spawn or the Colosseum, inside the world border, at most one gang
 * of a kind per world and {@code max_active} on the server), cackles, and shows a boss bar to everyone nearby. Kill
 * every member within {@code wipe_seconds} of the first kill and everyone who took part (hit a member, or was hit by
 * one) gets that gang's pet charm, at most one each. Members never despawn on their own; if one is lost (unloaded,
 * removed) the gang scatters without a reward, and a gang nobody fights leaves after a while.
 *
 * <p>Members are ordinary Eventyr mobs (abilities, rigs, drops, bestiary). The gang only adds the shared state, the
 * arrival/chatter/wipe feedback and the "gang_spear" ability (a telegraphed lobbed spear).
 */
public final class GangModule implements Module, Listener {

    /** On members: the run id of their gang. */
    static final NamespacedKey GANG = Keys.key("gang");
    static final String MEMBER_TAG = "eventyr_gang";
    private static final String SPEAR_TAG = "eventyr_gang_spear";

    private GangConfig config;
    private final Map<String, Run> runs = new LinkedHashMap<>();
    private final Map<UUID, Run> byMember = new HashMap<>();
    private final Map<String, Long> typeReady = new HashMap<>();
    private final Map<UUID, Long> playerReady = new HashMap<>();
    private final List<ItemDisplay> spears = new ArrayList<>();
    private YamlConfiguration pending;
    private File pendingFile;
    private BukkitTask task;
    private long ticks;
    /** Testing hook: reward deliveries since enable ("uuid:pet"). */
    final List<String> rewardLog = new ArrayList<>();
    /** Testing hook: gang_spear throws since enable. */
    int spearsThrown;

    /** One live gang. */
    final class Run {
        final String id;
        final GangConfig.GangDef def;
        final World world;
        final Location center;
        final Set<UUID> members = new LinkedHashSet<>();
        final Set<UUID> participants = new LinkedHashSet<>();
        final BossBar bar;
        final Set<UUID> viewers = new java.util.HashSet<>();
        final long born;
        final int total;
        /** Module tick of the first kill; only meaningful once {@link #killed}. */
        long firstKill, lastHurt, nobodyNear, nextChatter;
        boolean killed;
        boolean over;
        String outcome = "alive";

        Run(GangConfig.GangDef def, Location center, int total) {
            this.id = Long.toString(ThreadLocalRandom.current().nextLong(1L << 40), 36);
            this.def = def;
            this.world = center.getWorld();
            this.center = center.clone();
            this.total = total;
            this.born = ticks;
            this.lastHurt = ticks;
            this.nextChatter = ticks + 100;
            this.bar = BossBar.bossBar(Component.text(def.name, def.textColor()), 1f, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_6);
        }

        List<LivingEntity> alive() {
            List<LivingEntity> out = new ArrayList<>();
            for (UUID u : members) {
                Entity e = Bukkit.getEntity(u);
                if (e instanceof LivingEntity le && le.isValid() && !le.isDead()) out.add(le);
            }
            return out;
        }

        int left() {
            return members.size();
        }
    }

    public static GangModule get() {
        return Eventyr.get().module(GangModule.class);
    }

    GangConfig config() {
        return config;
    }

    @Override
    public void enable() {
        try {
            config = GangConfig.load();
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Gangs are disabled: " + e.getMessage());
            config = null;
        }
        pendingFile = new File(Eventyr.get().getDataFolder(), "gang-rewards.yml");
        pending = YamlConfiguration.loadConfiguration(pendingFile);
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getScoreboardTags().contains(MEMBER_TAG) || e.getScoreboardTags().contains(SPEAR_TAG)) e.remove();
            }
        }
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) abilities.register("gang_spear", this::spear);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTaskTimer(Eventyr.get(), this::tick, 20L, 20L);
        CommandHub.register(command(), "Gang encounters (admin)");
        if (config != null) Eventyr.get().getLogger().info("Gangs: " + config.gangMap().keySet() + ", pets: " + config.petMap().keySet());
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        for (Run r : new ArrayList<>(runs.values())) end(r, "unloaded", false);
        runs.clear();
        byMember.clear();
        for (ItemDisplay d : spears) if (d.isValid()) d.remove();
        spears.clear();
    }

    @Override
    public void reload() {
        try {
            config = GangConfig.load();
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("gangs.json reload failed, keeping the old gangs: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ roaming spawns

    private void tick() {
        ticks += 20;
        for (Run r : new ArrayList<>(runs.values())) {
            try {
                update(r);
            } catch (Throwable t) {
                Eventyr.get().getLogger().warning("Gang " + r.def.id + " update failed: " + t);
                end(r, "error", false);
            }
        }
        if (config != null && ticks % (Math.max(10, config.settings.check_seconds) * 20L) == 0) roll();
    }

    private void roll() {
        GangConfig.Settings s = config.settings;
        if (runs.size() >= s.max_active) return;
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        Collections.shuffle(players);
        List<GangConfig.GangDef> gangs = new ArrayList<>(config.gangMap().values());
        Collections.shuffle(gangs);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Player p : players) {
            if (!eligible(p)) continue;
            for (GangConfig.GangDef g : gangs) {
                if (typeReady.getOrDefault(g.id, 0L) > ticks || active(g.id, p.getWorld()) || r.nextDouble() >= g.chance) continue;
                if (!g.dimension.equals(MobModule.dimension(p.getWorld()))) continue;
                Location at = site(g, p.getLocation());
                if (at == null) continue;
                Run run = spawn(g, at);
                if (run != null) {
                    playerReady.put(p.getUniqueId(), ticks + s.player_cooldown_seconds * 20L);
                    Eventyr.get().getLogger().info("Gang " + g.id + " roams in near " + p.getName() + " at " + fmt(at));
                    return;
                }
            }
        }
    }

    private boolean eligible(Player p) {
        return (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && !p.isDead()
                && playerReady.getOrDefault(p.getUniqueId(), 0L) <= ticks && !ColosseumModule.inRun(p) && p.getVehicle() == null;
    }

    private boolean active(String gangId, World w) {
        for (Run r : runs.values()) if (r.def.id.equals(gangId) && r.world == w) return true;
        return false;
    }

    /**
     * A spawn site for gang {@code g} {@code min..max_distance} blocks from {@code near}, or null: standing room on solid
     * ground, a gang biome, dry, away from the world spawn and the Colosseum, inside the border, not crowded.
     */
    Location site(GangConfig.GangDef g, Location near) {
        GangConfig.Settings s = config.settings;
        World w = near.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 14; attempt++) {
            double ang = r.nextDouble(Math.PI * 2), dist = s.min_distance + r.nextDouble() * Math.max(0, s.max_distance - s.min_distance);
            int x = (int) Math.floor(near.getX() + Math.cos(ang) * dist), z = (int) Math.floor(near.getZ() + Math.sin(ang) * dist);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Location at = ground(w, x, z, near.getBlockY());
            if (at == null || Math.abs(at.getY() - near.getY()) > 12 || !siteOk(g, at)) continue; // not on the surface above a caver
            return at;
        }
        return null;
    }

    boolean siteOk(GangConfig.GangDef g, Location at) {
        GangConfig.Settings s = config.settings;
        World w = at.getWorld();
        if (!g.allowsBiome(at.getBlock().getBiome().getKey().toString())) return false;
        Location spawn = w.getSpawnLocation();
        if (w.getEnvironment() == World.Environment.NORMAL && spawn.distanceSquared(at) < s.spawn_radius * s.spawn_radius) return false;
        if (!w.getWorldBorder().isInside(at)) return false;
        double half = w.getWorldBorder().getSize() / 2 - s.border_margin;
        Location c = w.getWorldBorder().getCenter();
        if (Math.abs(at.getX() - c.getX()) > half || Math.abs(at.getZ() - c.getZ()) > half) return false;
        for (int dx = -24; dx <= 24; dx += 24) for (int dz = -24; dz <= 24; dz += 24) {
            if (ColosseumModule.protects(at.clone().add(dx, 0, dz))) return false;
        }
        int crowd = 0;
        for (LivingEntity e : w.getNearbyLivingEntities(at, 32)) if (MobModule.idOf(e) != null) crowd++;
        return crowd < s.crowd_cap;
    }

    /** Standing spot at column x/z: the surface in the overworld, a floor near {@code nearY} elsewhere. */
    private static Location ground(World w, int x, int z, int nearY) {
        if (w.getEnvironment() == World.Environment.NORMAL) {
            return dk.ondskabensherre.eventyr.util.SpawnSpots.near(w, x, z, nearY, 12);   // surface or a cave near the player
        }
        for (int dy = 0; dy <= 12; dy++) {
            for (int sign : new int[]{-1, 1}) {
                int y = nearY + dy * sign;
                if (y <= w.getMinHeight() + 1 || y >= w.getMaxHeight() - 2 || (w.getEnvironment() == World.Environment.NETHER && y >= 126)) continue;
                Block feet = w.getBlockAt(x, y, z);
                Block floor = feet.getRelative(0, -1, 0);
                if (floor.getType().isSolid() && feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()
                        && feet.getRelative(0, 2, 0).isPassable() && floor.getType() != Material.LAVA) return feet.getLocation().add(0.5, 0, 0.5);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ a gang's life

    /** Spawns gang {@code g} around {@code at}. Null if the members could not be spawned. */
    Run spawn(GangConfig.GangDef g, Location at) {
        MobModule mobs = MobModule.get();
        if (mobs == null || g.size() <= 0) return null;
        Run run = new Run(g, at, g.size());
        List<String> ids = new ArrayList<>();
        for (GangConfig.Member m : g.members) for (int i = 0; i < m.count; i++) ids.add(m.mob);
        World w = at.getWorld();
        for (int i = 0; i < ids.size(); i++) {
            double ang = Math.PI * 2 * i / ids.size(), rad = ids.size() == 1 ? 0 : 2.2;
            int x = (int) Math.floor(at.getX() + Math.cos(ang) * rad), z = (int) Math.floor(at.getZ() + Math.sin(ang) * rad);
            Location spot = ground(w, x, z, at.getBlockY());
            if (spot == null || Math.abs(spot.getY() - at.getY()) > 4) spot = at.clone();
            spot.setYaw((float) Math.toDegrees(Math.atan2(at.getX() - spot.getX(), spot.getZ() - at.getZ())) + 180);
            LivingEntity e = mobs.spawn(ids.get(i), spot);
            if (e == null) continue;
            e.addScoreboardTag(MEMBER_TAG);
            e.getPersistentDataContainer().set(GANG, PersistentDataType.STRING, run.id);
            e.setPersistent(false);
            if (e instanceof Mob m) m.setRemoveWhenFarAway(false);
            run.members.add(e.getUniqueId());
            byMember.put(e.getUniqueId(), run);
            w.spawnParticle(Particle.LARGE_SMOKE, spot.clone().add(0, 0.6, 0), 8, 0.3, 0.4, 0.3, 0.02);
        }
        if (run.members.isEmpty()) return null;
        runs.put(run.id, run);
        typeReady.put(g.id, ticks + g.cooldown_seconds * 20L);
        GangConfig.play(g.arrive_sounds, at, SoundCategory.HOSTILE);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTaskLater(Eventyr.get(), () -> taunt(run), 4L);
        for (Player p : w.getNearbyPlayers(at, 64)) {
            p.sendMessage(Component.text("⚑ ", g.textColor()).append(Component.text(g.arrive_text != null ? g.arrive_text : g.name + " appeared!", g.textColor())));
            p.sendMessage(Component.text("   Defeat all " + run.total + " within " + config.settings.wipe_seconds / 60 + " minutes of the first kill "
                    + "to earn a pet.", NamedTextColor.GRAY));
        }
        return run;
    }

    private void taunt(Run r) {
        for (LivingEntity e : r.alive()) {
            Rig rig = RigModule.get() == null ? null : RigModule.get().of(e);
            if (rig != null && rig.has("taunt") && !rig.busy()) rig.playOnce("taunt");
        }
    }

    private void update(Run r) {
        if (r.over) return;
        GangConfig.Settings s = config != null ? config.settings : new GangConfig.Settings();
        List<LivingEntity> alive = r.alive();
        // members that vanished without dying (unloaded, removed) are handled by onRemove; this is a safety net
        if (alive.size() < r.members.size()) {
            end(r, "lost", false);
            return;
        }
        if (r.killed && ticks - r.firstKill > s.wipe_seconds * 20L) {
            end(r, "escaped", true);
            return;
        }
        if (!r.killed && ticks - r.lastHurt > s.idle_seconds * 20L) {
            end(r, "left", true);
            return;
        }
        // viewers + abandonment
        Set<UUID> near = new java.util.HashSet<>();
        boolean anyone = false;
        for (Player p : r.world.getPlayers()) {
            double best = Double.MAX_VALUE;
            for (LivingEntity e : alive) best = Math.min(best, e.getLocation().distanceSquared(p.getLocation()));
            if (best < s.bar_radius * s.bar_radius) near.add(p.getUniqueId());
            if (best < s.leash * s.leash && p.getGameMode() != GameMode.SPECTATOR) anyone = true;
        }
        if (anyone) r.nobodyNear = 0;
        else if ((r.nobodyNear += 20) > s.abandon_seconds * 20L) {
            end(r, "left", true);
            return;
        }
        for (UUID u : new ArrayList<>(r.viewers)) {
            if (near.contains(u)) continue;
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(r.bar);
            r.viewers.remove(u);
        }
        for (UUID u : near) {
            if (r.viewers.add(u)) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) p.showBossBar(r.bar);
            }
        }
        bar(r, s);
        if (ticks >= r.nextChatter && !alive.isEmpty()) {
            r.nextChatter = ticks + 160 + ThreadLocalRandom.current().nextInt(160);
            LivingEntity e = alive.get(ThreadLocalRandom.current().nextInt(alive.size()));
            GangConfig.play(r.def.chatter_sounds, e.getLocation(), SoundCategory.HOSTILE);
        }
    }

    private void bar(Run r, GangConfig.Settings s) {
        String text = r.def.name + "  " + r.left() + "/" + r.total;
        if (r.killed) {
            long left = Math.max(0, s.wipe_seconds * 20L - (ticks - r.firstKill)) / 20;
            text += String.format("  ·  %d:%02d", left / 60, left % 60);
            r.bar.color(left < 30 ? BossBar.Color.RED : BossBar.Color.YELLOW);
        }
        r.bar.name(Component.text(text, r.def.textColor()));
        r.bar.progress(Math.max(0f, Math.min(1f, r.left() / (float) r.total)));
    }

    /**
     * Ends a run. {@code effects}: the survivors leave in a puff with the escape line (no reward).
     * A wipe is handled by {@link #wiped(Run)}.
     */
    void end(Run r, String outcome, boolean effects) {
        if (r.over) return;
        r.over = true;
        r.outcome = outcome;
        runs.remove(r.id);
        for (UUID u : r.viewers) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(r.bar);
        }
        r.viewers.clear();
        for (UUID u : new ArrayList<>(r.members)) {
            byMember.remove(u);
            Entity e = Bukkit.getEntity(u);
            if (e == null) continue;
            if (effects && e.isValid()) e.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, e.getLocation().add(0, 0.6, 0), 6, 0.3, 0.4, 0.3, 0.02);
            e.remove();
        }
        if (effects) {
            GangConfig.play(r.def.chatter_sounds, r.center, SoundCategory.HOSTILE);
            for (UUID u : r.participants) {
                Player p = Bukkit.getPlayer(u);
                if (p != null && r.def.escape_text != null) p.sendMessage(Component.text(r.def.escape_text, NamedTextColor.GRAY));
            }
        }
        Eventyr.get().getLogger().info("Gang " + r.def.id + " (" + r.id + ") ended: " + outcome + ", " + r.left() + "/" + r.total
                + " left, " + r.participants.size() + " participant(s)");
    }

    private void wiped(Run r, Location last) {
        r.over = true;
        r.outcome = "wiped";
        runs.remove(r.id);
        for (UUID u : r.viewers) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(r.bar);
        }
        r.viewers.clear();
        GangConfig.play(r.def.wipe_sounds, last, SoundCategory.HOSTILE);
        last.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, last.clone().add(0, 1, 0), 40, 0.6, 0.8, 0.6, 0.3);
        last.getWorld().playSound(last, "ui.toast.challenge_complete", SoundCategory.PLAYERS, 0.8f, 1.2f);
        int given = 0;
        for (UUID u : r.participants) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                if (r.def.wipe_text != null) p.sendMessage(Component.text("✦ " + r.def.wipe_text, r.def.textColor()));
                AdvancementModule.event(p, "gang_wipe");
                AdvancementModule.addUnique(p, "unique_gangs", r.def.id);
            }
            if (reward(u, r.def.pet)) given++;
        }
        Eventyr.get().getLogger().info("Gang " + r.def.id + " (" + r.id + ") wiped by " + r.participants.size() + " participant(s), "
                + given + " pet charm(s) handed out");
    }

    /** Gives the pet charm now, or on the player's next login. True if handed out or queued. */
    private boolean reward(UUID player, String petId) {
        if (petId == null) return false;
        rewardLog.add(player + ":" + petId);
        Player p = Bukkit.getPlayer(player);
        PetModule pets = PetModule.get();
        if (p != null && pets != null) return pets.grant(p, petId);
        List<String> list = new ArrayList<>(pending.getStringList(player.toString()));
        if (list.contains(petId)) return false;
        list.add(petId);
        pending.set(player.toString(), list);
        savePending();
        return true;
    }

    /** Rewards earned while offline (a participant who logged out before the last kill). */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        List<String> list = pending.getStringList(p.getUniqueId().toString());
        if (list.isEmpty()) return;
        pending.set(p.getUniqueId().toString(), null);
        savePending();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTaskLater(Eventyr.get(), () -> {
            PetModule pets = PetModule.get();
            if (pets == null || !p.isOnline()) return;
            for (String pet : list) pets.grant(p, pet);
        }, 60L);
    }

    List<String> pendingFor(UUID u) {
        return pending.getStringList(u.toString());
    }

    void clearPending(UUID u) {
        pending.set(u.toString(), null);
        savePending();
    }

    private void savePending() {
        try {
            pending.save(pendingFile);
        } catch (IOException ex) {
            Eventyr.get().getLogger().warning("Could not save gang-rewards.yml: " + ex.getMessage());
        }
    }

    Map<String, Run> runs() {
        return runs;
    }

    long ticks() {
        return ticks;
    }

    // ------------------------------------------------------------------ events

    /** Hitting a member (or being hit by one) makes you a participant. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Run victimRun = byMember.get(e.getEntity().getUniqueId());
        if (victimRun != null) {
            Player p = player(e.getDamageSource().getCausingEntity() != null ? e.getDamageSource().getCausingEntity() : e.getDamager());
            if (p != null) victimRun.participants.add(p.getUniqueId());
            victimRun.lastHurt = ticks;
            return;
        }
        Entity src = e.getDamageSource().getCausingEntity() != null ? e.getDamageSource().getCausingEntity() : e.getDamager();
        if (src instanceof Projectile pr && pr.getShooter() instanceof Entity sh) src = sh;
        Run attackerRun = src == null ? null : byMember.get(src.getUniqueId());
        if (attackerRun != null && e.getEntity() instanceof Player p) {
            attackerRun.participants.add(p.getUniqueId());
            attackerRun.lastHurt = ticks;
        }
    }

    private static Player player(Entity src) {
        if (src instanceof Projectile pr && pr.getShooter() instanceof Entity sh) src = sh;
        if (src instanceof Player p) return p;
        if (src == null) return null;
        String owner = src.getPersistentDataContainer().get(MobModule.OWNER, PersistentDataType.STRING);
        if (owner == null) owner = src.getPersistentDataContainer().get(PetModule.BASE, PersistentDataType.STRING);
        try {
            if (owner != null) return Bukkit.getPlayer(UUID.fromString(owner));
        } catch (IllegalArgumentException ignored) { }
        if (src instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null) return Bukkit.getPlayer(t.getOwnerUniqueId());
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        Run r = byMember.remove(e.getEntity().getUniqueId());
        if (r == null || r.over) return;
        r.members.remove(e.getEntity().getUniqueId());
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) {
            if (r.members.isEmpty()) end(r, "shadow_wipe", false);
            return;
        }
        Player killer = e.getEntity().getKiller();
        if (killer != null) r.participants.add(killer.getUniqueId());
        r.lastHurt = ticks;
        if (!r.killed) {
            r.killed = true;
            r.firstKill = ticks;
            for (UUID u : r.viewers) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) p.sendActionBar(Component.text("First one down! " + (config != null ? config.settings.wipe_seconds / 60 : 3)
                        + " minutes to finish the rest.", r.def.textColor()));
            }
        }
        if (r.members.isEmpty()) wiped(r, e.getEntity().getLocation());
        else if (config != null) bar(r, config.settings);
    }

    /** A member that leaves the world without dying (chunk unload, despawn, /kill -> removal): the gang scatters. */
    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        // a death has already taken the member out of byMember (EntityDeathEvent comes first), so this is a real loss
        Run r = byMember.get(e.getEntity().getUniqueId());
        if (r == null || r.over) return;
        UUID id = e.getEntity().getUniqueId();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTask(Eventyr.get(), () -> {
            if (!r.over && byMember.containsKey(id)) end(r, "lost", true);
        });
    }

    /** Stray members from a crash or an old session are not saved (non-persistent); this catches anything left over. */
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if ((en.getScoreboardTags().contains(MEMBER_TAG) && !byMember.containsKey(en.getUniqueId())) || en.getScoreboardTags().contains(SPEAR_TAG)) en.remove();
        }
    }

    /** Skeleton-based members (lobbers, hexers) fight with their abilities, never with vanilla arrows. */
    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (byMember.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ gang_spear: a telegraphed lobbed spear

    private static final Color WARN = Color.fromRGB(0xE03A2A);

    /**
     * Lobs a spear at where the target will be: a red ring marks the landing spot for the whole flight
     * ({@code flight} ticks), then everything in {@code radius} takes {@code damage}. Params: damage 6, radius 1.4,
     * flight 18.
     */
    private boolean spear(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity target = ctx.target() != null ? ctx.target() : c instanceof Mob m ? m.getTarget() : null;
        if (target == null || !target.isValid() || target.getWorld() != c.getWorld()) return false;
        double damage = ctx.num("damage", 6), radius = ctx.num("radius", 1.4);
        int flight = (int) Math.max(8, Math.min(40, ctx.num("flight", 18)));
        Vector lead = target.getVelocity().clone().setY(0).multiply(flight * 0.5);
        if (lead.length() > 4) lead.normalize().multiply(4);
        Location land = target.getLocation().add(lead);
        Location floor = ground(land.getWorld(), land.getBlockX(), land.getBlockZ(), land.getBlockY());
        if (floor != null && Math.abs(floor.getY() - land.getY()) < 4) land = floor;
        if (land.distanceSquared(c.getLocation()) > 28 * 28) return false;
        Location from = c.getEyeLocation().add(c.getLocation().getDirection().multiply(0.4)).add(0, 0.3, 0);
        ItemStack model = new ItemStack(Material.PAPER);
        model.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("eventyr", "rig_gang_spear_spear"));
        World w = c.getWorld();
        ItemDisplay d = w.spawn(from, ItemDisplay.class, x -> {
            x.setItemStack(model);
            x.setPersistent(false);
            x.addScoreboardTag(SPEAR_TAG);
            x.setTeleportDuration(1);
            x.setInterpolationDuration(1);
            x.setViewRange(1.2f);
            x.setBrightness(null);
        });
        spears.add(d);
        spearsThrown++;
        Location dest = land.clone();
        Vector start = from.toVector(), end = dest.toVector().add(new Vector(0, 0.35, 0));
        double apex = Math.max(2.5, start.distance(end) * 0.35);
        w.playSound(from, "entity.witch.throw", SoundCategory.HOSTILE, 1f, 0.7f);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTaskTimer(Eventyr.get(), task -> {
            if (!d.isValid()) {
                task.cancel();
                return;
            }
            int age = d.getTicksLived();
            if (age % 3 == 0) ring(dest, radius);
            double u = Math.min(1, age / (double) flight);
            Vector pos = start.clone().multiply(1 - u).add(end.clone().multiply(u)).add(new Vector(0, 4 * apex * u * (1 - u), 0));
            double u2 = Math.min(1, (age + 1) / (double) flight);
            Vector next = start.clone().multiply(1 - u2).add(end.clone().multiply(u2)).add(new Vector(0, 4 * apex * u2 * (1 - u2), 0));
            Vector dir = next.clone().subtract(pos);
            if (dir.lengthSquared() < 1e-6) dir = end.clone().subtract(start).setY(-0.6);
            aim(d, dir);
            d.teleport(pos.toLocation(w));
            if (age >= flight) {
                task.cancel();
                impact(c, dest, radius, damage);
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangModule").runTaskLater(Eventyr.get(), () -> {
                    if (d.isValid()) d.remove();
                    spears.remove(d);
                }, 30L);
            }
        }, 1L, 1L);
        return true;
    }

    private static void aim(ItemDisplay d, Vector dir) {
        Vector3f v = new Vector3f((float) dir.getX(), (float) dir.getY(), (float) dir.getZ()).normalize();
        Quaternionf left = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), v);
        Quaternionf flip = new Quaternionf().rotationY((float) Math.PI);
        d.setTransformation(new Transformation(new Vector3f(), left, new Vector3f(1, 1, 1), flip));
    }

    private static void ring(Location at, double radius) {
        World w = at.getWorld();
        int n = Math.max(10, (int) (radius * 10));
        for (int i = 0; i < n; i++) {
            double a = Math.PI * 2 * i / n;
            w.spawnParticle(Particle.DUST, at.getX() + Math.cos(a) * radius, at.getY() + 0.12, at.getZ() + Math.sin(a) * radius, 1, 0, 0, 0, 0,
                    new Particle.DustOptions(WARN, 1.1f));
        }
        w.spawnParticle(Particle.DUST, at.clone().add(0, 0.12, 0), 2, 0.15, 0, 0.15, 0, new Particle.DustOptions(WARN, 1.4f));
    }

    private static void impact(LivingEntity caster, Location at, double radius, double damage) {
        World w = at.getWorld();
        Block below = at.clone().add(0, -0.5, 0).getBlock();
        w.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.2, 0), 14, 0.35, 0.1, 0.35, 0, below.getType().isAir() ? Material.DIRT.createBlockData() : below.getBlockData());
        w.spawnParticle(Particle.CRIT, at.clone().add(0, 0.4, 0), 8, 0.3, 0.2, 0.3, 0.1);
        w.playSound(at, "item.trident.hit_ground", SoundCategory.HOSTILE, 1f, 0.8f);
        if (!caster.isValid()) return;
        for (LivingEntity e : Targets.near(caster, at.clone().add(0, 0.5, 0), radius + 0.4)) {
            if (MobModule.idOf(e) != null && !MobModule.huntable(e)) continue; // never spear its own gang
            Damage.deal(caster, e, damage);
        }
    }

    // ------------------------------------------------------------------ commands

    private LiteralArgumentBuilder<CommandSourceStack> command() {
        SuggestionProvider<CommandSourceStack> ids = (ctx, b) -> {
            if (config != null) config.gangMap().keySet().forEach(b::suggest);
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> players = (ctx, b) -> {
            Bukkit.getOnlinePlayers().forEach(pl -> b.suggest(pl.getName()));
            return b.buildFuture();
        };
        return Commands.literal("gang").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("list").executes(ctx -> {
                    CommandSender s = ctx.getSource().getSender();
                    s.sendMessage(Component.text(runs.size() + " gang(s) active; types: " + (config == null ? "-" : config.gangMap().keySet()), NamedTextColor.GOLD));
                    for (Run r : runs.values()) {
                        s.sendMessage(Component.text(" " + r.def.id + " " + r.id + " at " + fmt(r.center) + " " + r.left() + "/" + r.total
                                + (r.killed ? " timer " + (ticks - r.firstKill) / 20 + "s" : "") + " participants " + r.participants.size(), NamedTextColor.GRAY));
                    }
                    return 1;
                }))
                .then(Commands.literal("spawn").then(Commands.argument("gang", StringArgumentType.word()).suggests(ids)
                        .executes(ctx -> spawnCmd(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "gang"), null))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(players)
                                .executes(ctx -> spawnCmd(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "gang"),
                                        StringArgumentType.getString(ctx, "player"))))))
                .then(Commands.literal("spawnat").then(Commands.argument("gang", StringArgumentType.word()).suggests(ids)
                        .then(Commands.argument("world", StringArgumentType.word())
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg()).then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                            CommandSender s = ctx.getSource().getSender();
                                            GangConfig.GangDef g = config == null ? null : config.gang(StringArgumentType.getString(ctx, "gang"));
                                            World w = Bukkit.getWorld(StringArgumentType.getString(ctx, "world"));
                                            if (g == null || w == null) {
                                                s.sendMessage(Component.text("Unknown gang or world.", NamedTextColor.RED));
                                                return 0;
                                            }
                                            Location at = new Location(w, DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "y"),
                                                    DoubleArgumentType.getDouble(ctx, "z"));
                                            Run r = spawn(g, at);
                                            s.sendMessage(Component.text(r == null ? "Could not spawn." : "Spawned " + g.id + " (" + r.id + ")",
                                                    r == null ? NamedTextColor.RED : NamedTextColor.GREEN));
                                            return r == null ? 0 : 1;
                                        })))))))
                .then(Commands.literal("clear").executes(ctx -> {
                    int n = runs.size();
                    for (Run r : new ArrayList<>(runs.values())) end(r, "cleared", true);
                    ctx.getSource().getSender().sendMessage(Component.text("Cleared " + n + " gang(s).", NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("test").executes(ctx -> {
                    new GangTest(this, ctx.getSource().getSender()).start();
                    return 1;
                }));
    }

    private int spawnCmd(CommandSender s, String id, String playerName) {
        GangConfig.GangDef g = config == null ? null : config.gang(id);
        Player p = playerName != null ? Bukkit.getPlayerExact(playerName) : s instanceof Player sp ? sp : null;
        if (g == null || p == null) {
            s.sendMessage(Component.text("Unknown gang or player.", NamedTextColor.RED));
            return 0;
        }
        Location at = site(g, p.getLocation());
        if (at == null) {
            // admin spawn: any dry standing spot in front of the player, biome and distance rules waived
            Vector f = p.getLocation().getDirection().setY(0);
            if (f.lengthSquared() < 1e-4) f = new Vector(0, 0, 1);
            f.normalize().multiply(10);
            at = ground(p.getWorld(), p.getLocation().getBlockX() + (int) f.getX(), p.getLocation().getBlockZ() + (int) f.getZ(), p.getLocation().getBlockY());
            if (at == null) at = p.getLocation();
        }
        Run r = spawn(g, at);
        s.sendMessage(Component.text(r == null ? "Could not spawn." : "Spawned " + g.id + " (" + r.id + ") at " + fmt(at),
                r == null ? NamedTextColor.RED : NamedTextColor.GREEN));
        return r == null ? 0 : 1;
    }

    static String fmt(Location l) {
        return l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
    }

    /** True if {@code e} is a live gang member (for other modules / tests). */
    public boolean isMember(Entity e) {
        return e != null && byMember.containsKey(e.getUniqueId());
    }
}
