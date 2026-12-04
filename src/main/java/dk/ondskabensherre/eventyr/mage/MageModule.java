package dk.ondskabensherre.eventyr.mage;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Wandering Mage: a rare roaming merchant (rig "wandering_mage") who appears near a player, stays about ten
 * minutes selling a rolled stock for emeralds (content/mage.json) and then vanishes in a puff. At most one on the
 * server. Hitting him ends the shop for everyone: he fights back with telegraphed spells (arcane bolt, rune circle,
 * repulse) and storms off after a short while if he survives. Killing him gives nothing - not even his staff.
 */
public final class MageModule implements Module, Listener {

    static final String RIG = "wandering_mage";
    static final String TAG = "eventyr_mage";
    private static final Particle.DustOptions VIOLET = new Particle.DustOptions(Color.fromRGB(0xA050FF), 1.4f);
    private static final Particle.DustOptions TEAL = new Particle.DustOptions(Color.fromRGB(0x5FF0D8), 1.2f);

    /** The live mage. */
    static final class Mage {
        org.bukkit.entity.Mob base;
        Rig rig;
        Location home;
        List<MageShop.Item> stock = new ArrayList<>();
        long born, leaveAt, angryUntil, nextSpell, nextRoam;
        boolean angry, leaving, warned;
        final Set<UUID> aggressors = new LinkedHashSet<>();
        final Set<Inventory> views = new java.util.HashSet<>();
        String near;
    }

    private MageConfig config;
    private Mage mage;
    private BukkitTask task;
    private final List<BukkitTask> effects = new ArrayList<>();
    private final Map<UUID, Long> playerReady = new HashMap<>();
    private long ticks, nextGlobal;
    /** Drops / xp of the last mage death after every handler ran (for /mage test). */
    int lastDeathDrops = -1, lastDeathXp = -1;

    public static MageModule get() {
        return Eventyr.get().module(MageModule.class);
    }

    @Override
    public void enable() {
        load();
        nextGlobal = config == null ? 0 : config.settings.first_check_delay_seconds * 20L;
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mage.MageModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        CommandHub.register(command(), "Wandering Mage admin: spawn, spawnat, clear, test");
        // a mage base left over from a crash or code reload: never keep an orphan
        for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntitiesByClass(Llama.class)) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        clearEffects();
        if (mage != null) {
            closeShops(mage);
            if (mage.rig != null) mage.rig.remove();
            if (mage.base != null && mage.base.isValid()) mage.base.remove();
            mage = null;
        }
    }

    @Override
    public void reload() {
        load();
    }

    private void load() {
        try {
            config = MageConfig.load();
        } catch (Exception e) {
            Eventyr.get().getLogger().warning("Mage: " + e.getMessage() + " (the Wandering Mage stays away)");
            config = null;
        }
    }

    MageConfig config() {
        return config;
    }

    Mage current() {
        return mage;
    }

    long now() {
        return ticks;
    }

    long nextGlobalForTest() {
        return nextGlobal;
    }

    void restoreGlobalForTest(long v) {
        nextGlobal = v;
    }

    // ------------------------------------------------------------------ the clock

    private void tick() {
        ticks++;
        if (mage != null) {
            try {
                update(mage);
            } catch (Throwable t) {
                Eventyr.get().getLogger().warning("Mage update failed: " + t);
                end(mage, null, false);
            }
        } else if (config != null && ticks >= nextGlobal && ticks % (Math.max(10, config.settings.check_seconds) * 20L) == 0) {
            roll();
        }
    }

    private void roll() {
        if (ThreadLocalRandom.current().nextDouble() >= config.settings.chance_per_check) return;
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        java.util.Collections.shuffle(players);
        for (Player p : players) {
            if (!eligible(p)) continue;
            Location at = site(p.getLocation());
            if (at == null) continue;
            if (spawn(at, p) != null) return;
        }
    }

    private boolean eligible(Player p) {
        return (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && !p.isDead()
                && p.getWorld().getEnvironment() == World.Environment.NORMAL && playerReady.getOrDefault(p.getUniqueId(), 0L) <= ticks
                && !ColosseumModule.inRun(p) && p.getVehicle() == null;
    }

    // ------------------------------------------------------------------ sites (the gang rules)

    /** A standing spot {@code min..max_distance} from {@code near} that passes {@link #siteOk}, or null. */
    Location site(Location near) {
        MageConfig.Settings s = config.settings;
        World w = near.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 14; attempt++) {
            double ang = r.nextDouble(Math.PI * 2), dist = s.min_distance + r.nextDouble() * Math.max(0, s.max_distance - s.min_distance);
            int x = (int) Math.floor(near.getX() + Math.cos(ang) * dist), z = (int) Math.floor(near.getZ() + Math.sin(ang) * dist);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Location at = dk.ondskabensherre.eventyr.util.SpawnSpots.near(w, x, z, near.getBlockY(), 12);   // surface or cave, near the player
            if (at == null || !siteOk(at)) continue;
            return at;
        }
        return null;
    }

    /** Away from the world spawn and the Colosseum, inside the border (with a margin), dry, standing room. */
    boolean siteOk(Location at) {
        MageConfig.Settings s = config.settings;
        World w = at.getWorld();
        w.getChunkAt(at).load(true);                  // admin spawnat may point at an unloaded chunk
        if (w.getEnvironment() != World.Environment.NORMAL) return false;
        if (w.getSpawnLocation().distanceSquared(at) < s.spawn_radius * s.spawn_radius) return false;
        if (!w.getWorldBorder().isInside(at)) return false;
        double half = w.getWorldBorder().getSize() / 2 - s.border_margin;
        Location c = w.getWorldBorder().getCenter();
        if (Math.abs(at.getX() - c.getX()) > half || Math.abs(at.getZ() - c.getZ()) > half) return false;
        int m = (int) Math.max(0, s.colosseum_margin);
        for (int dx = -m; dx <= m; dx += Math.max(1, m)) for (int dz = -m; dz <= m; dz += Math.max(1, m)) {
            if (ColosseumModule.protects(at.clone().add(dx, 0, dz))) return false;
        }
        Block feet = at.getBlock();
        return !feet.isLiquid() && feet.isPassable() && feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, 2, 0).isPassable();
    }

    private static Location ground(World w, int x, int z) {
        Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (!top.getType().isSolid() || top.isLiquid()) return null;
        Block feet = top.getRelative(0, 1, 0);
        if (!feet.isPassable() || feet.isLiquid() || !feet.getRelative(0, 1, 0).isPassable()) return null;
        return feet.getLocation().add(0.5, 0, 0.5);
    }

    // ------------------------------------------------------------------ arrival

    /** Spawns the mage at {@code at} (null if one is already here or he could not be built). */
    Mage spawn(Location at, Player near) {
        if (mage != null || config == null) return null;
        RigModule rigs = RigModule.get();
        if (rigs == null || !rigs.has(RIG)) {
            Eventyr.get().getLogger().warning("Mage: rig " + RIG + " is not loaded");
            return null;
        }
        MageConfig.Settings s = config.settings;
        World w = at.getWorld();
        if (near != null) at.setYaw((float) Math.toDegrees(Math.atan2(at.getX() - near.getX(), near.getZ() - at.getZ())) + 180);
        Llama base = w.spawn(at, Llama.class, CreatureSpawnEvent.SpawnReason.CUSTOM, e -> {
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.setAdult();
            e.setAgeLock(true);
            e.setBreed(false);
            e.setTamed(false);
            e.setSilent(true);
            e.setCanPickupItems(false);
            e.addScoreboardTag(TAG);
            e.getPersistentDataContainer().set(Keys.key("mage"), PersistentDataType.BYTE, (byte) 1);
            MobModule.base(e, Attribute.MAX_HEALTH, s.health);
            e.setHealth(s.health);
            MobModule.base(e, Attribute.MOVEMENT_SPEED, s.speed);
            MobModule.base(e, Attribute.KNOCKBACK_RESISTANCE, 0.6);
            MobModule.base(e, Attribute.SAFE_FALL_DISTANCE, 6);
            e.customName(Component.text("Wandering Mage", MageShop.VIOLET));
            e.setCustomNameVisible(false);
        });
        if (!base.isValid()) return null;
        Bukkit.getMobGoals().removeAllGoals(base);
        base.getPathfinder().setCanFloat(true);
        Mage m = new Mage();
        m.base = base;
        m.home = at.clone();
        m.born = ticks;
        m.leaveAt = ticks + s.stay_seconds * 20L;
        m.nextRoam = ticks + 100;
        m.near = near == null ? null : near.getName();
        m.stock = MageShop.roll(config, at);
        m.rig = rigs.spawn(RIG, base);
        if (m.rig == null) {
            base.remove();
            return null;
        }
        m.rig.playOnce("appear");
        mage = m;
        nextGlobal = ticks + config.settings.cooldown_minutes * 1200L;
        if (near != null) playerReady.put(near.getUniqueId(), ticks + config.settings.player_cooldown_minutes * 1200L);
        announce(m, near);
        Eventyr.get().getLogger().info("Wandering Mage appears at " + fmt(at) + (near != null ? " near " + near.getName() : "")
                + " with " + m.stock.size() + " wares" + (hasTier(m, "legendary") ? " (incl. a LEGENDARY)" : hasTier(m, "epic") ? " (incl. an epic)" : ""));
        return m;
    }

    private static boolean hasTier(Mage m, String tier) {
        for (MageShop.Item i : m.stock) if (i.tier.equals(tier)) return true;
        return false;
    }

    private void announce(Mage m, Player near) {
        World w = m.home.getWorld();
        Location at = m.home.clone().add(0, 1.2, 0);
        w.spawnParticle(Particle.DUST, at, 50, 0.6, 1.0, 0.6, 0, VIOLET);
        w.spawnParticle(Particle.END_ROD, at, 30, 0.4, 1.0, 0.4, 0.06);
        w.spawnParticle(Particle.WITCH, at, 30, 0.5, 0.8, 0.5, 0.1);
        w.playSound(m.home, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.NEUTRAL, 1.6f, 0.8f);
        w.playSound(m.home, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.NEUTRAL, 1.6f, 1.2f);
        String line = config.lines.arrive.isEmpty() ? null : config.lines.arrive.get(ThreadLocalRandom.current().nextInt(config.lines.arrive.size()));
        boolean lucky = hasTier(m, "legendary");
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean close = p.getWorld() == w && p.getLocation().distanceSquared(m.home) < config.settings.announce_radius * config.settings.announce_radius;
            p.sendMessage(Component.text("✦ ", MageShop.VIOLET).append(Component.text("A Wandering Mage has appeared"
                    + (m.near != null ? " near " + m.near : "") + "! He stays about " + config.settings.stay_seconds / 60 + " minutes.", MageShop.VIOLET)));
            if (!close) continue;
            p.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, SoundCategory.NEUTRAL, 0.8f, 1.6f);
            p.playSound(p.getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, SoundCategory.NEUTRAL, 0.7f, 1.5f);
            p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1.2, 0), 18, 0.8, 0.8, 0.8, 0.03);
            p.showTitle(Title.title(Component.text("✦ Wandering Mage ✦", MageShop.VIOLET),
                    Component.text(lucky ? "Something legendary glints in his satchel..." : "Rare wares, for emeralds", MageShop.EMERALD),
                    Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(2500), java.time.Duration.ofMillis(700))));
            if (line != null) p.sendMessage(Component.text("[Wandering Mage] ", MageShop.VIOLET).append(Component.text(line, NamedTextColor.WHITE)));
        }
    }

    // ------------------------------------------------------------------ a mage's life

    private void update(Mage m) {
        if (m.base == null || !m.base.isValid() || m.base.isDead()) {
            if (!m.leaving) end(m, null, false);
            return;
        }
        if (m.leaving) return;
        if (m.angry) {
            fight(m);
            if (ticks >= m.angryUntil) leave(m, config.lines.angry_leave);
            return;
        }
        long left = m.leaveAt - ticks;
        if (!m.warned && left <= config.settings.warn_seconds * 20L) {
            m.warned = true;
            say(m, config.lines.leave_warn, NamedTextColor.YELLOW);
        }
        if (left <= 0) {
            leave(m, config.lines.leave);
            return;
        }
        if (ticks % 20 == 0) refreshShops(m);
        // roam a little around his arrival spot, look at the nearest customer
        Player look = null;
        double best = 10 * 10;
        for (Player p : m.base.getWorld().getPlayers()) {
            double d = p.getLocation().distanceSquared(m.base.getLocation());
            if (d < best && p.getGameMode() != GameMode.SPECTATOR) {
                best = d;
                look = p;
            }
        }
        if (m.rig != null) m.rig.look(look);
        if (look != null && best < 5 * 5) {
            m.base.getPathfinder().stopPathfinding();
            Vector dir = look.getLocation().toVector().subtract(m.base.getLocation().toVector());
            if (dir.lengthSquared() > 1e-4) m.base.setRotation((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())), 0);
        } else if (ticks >= m.nextRoam) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double rr = config.settings.roam_radius;
            Location to = m.home.clone().add(r.nextDouble(-rr, rr), 0, r.nextDouble(-rr, rr));
            Location g = ground(to.getWorld(), to.getBlockX(), to.getBlockZ());
            if (g != null && Math.abs(g.getY() - m.home.getY()) < 4) m.base.getPathfinder().moveTo(g, 0.8);
            m.nextRoam = ticks + 120 + r.nextInt(140);
        }
        if (ticks % 12 == 0 && m.rig != null) {
            Location orb = m.rig.bone("orb");
            orb.getWorld().spawnParticle(Particle.DUST, orb, 2, 0.12, 0.12, 0.12, 0, TEAL);
            if (ticks % 36 == 0) orb.getWorld().spawnParticle(Particle.END_ROD, orb, 1, 0.1, 0.1, 0.1, 0.01);
        }
    }

    /** He leaves: the vanish clip, a puff, gone. Shops close at once. */
    void leave(Mage m, String line) {
        if (m.leaving) return;
        m.leaving = true;
        closeShops(m);
        m.base.getPathfinder().stopPathfinding();
        if (line != null) say(m, line, m.angry ? NamedTextColor.RED : MageShop.VIOLET);
        Location at = m.base.getLocation().add(0, 1.2, 0);
        at.getWorld().playSound(at, Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR, SoundCategory.NEUTRAL, 1.2f, 1.1f);
        Runnable puff = () -> {
            if (mage != m) return;
            Location l = m.base.isValid() ? m.base.getLocation().add(0, 1.2, 0) : at;
            l.getWorld().spawnParticle(Particle.LARGE_SMOKE, l, 20, 0.4, 0.7, 0.4, 0.03);
            l.getWorld().spawnParticle(Particle.DUST, l, 40, 0.5, 0.9, 0.5, 0, VIOLET);
            l.getWorld().spawnParticle(Particle.END_ROD, l, 16, 0.3, 0.6, 0.3, 0.12);
            l.getWorld().playSound(l, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.NEUTRAL, 1.4f, 1.3f);
            end(m, null, true);
        };
        if (m.rig == null || !m.rig.playOnce("vanish", puff)) puff.run();
        else later(40, puff); // safety: the clip was interrupted
    }

    /** Removes the mage and all his state (no message unless given). */
    void end(Mage m, String line, boolean remove) {
        if (mage != m) return;
        mage = null;
        clearEffects();
        closeShops(m);
        if (line != null) say(m, line, MageShop.VIOLET);
        if (m.rig != null && remove && !m.base.isDead()) m.rig.remove();
        if (remove && m.base.isValid() && !m.base.isDead()) m.base.remove();
        m.stock.clear();
    }

    private void say(Mage m, String line, net.kyori.adventure.text.format.TextColor c) {
        Location at = m.base != null && m.base.isValid() ? m.base.getLocation() : m.home;
        double r = config == null ? 96 : config.settings.announce_radius;
        for (Player p : at.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(at) < r * r) p.sendMessage(Component.text("✦ " + line, c));
        }
    }

    // ------------------------------------------------------------------ the shop

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (mage == null || e.getRightClicked() != mage.base) return;
        e.setCancelled(true);
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        openShop(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractAt(PlayerInteractAtEntityEvent e) {
        if (mage != null && e.getRightClicked() == mage.base) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMount(EntityMountEvent e) {
        if (mage != null && e.getMount() == mage.base) e.setCancelled(true);
    }

    void openShop(Player p) {
        Mage m = mage;
        if (m == null || m.angry || m.leaving) return;
        if (p.getLocation().distanceSquared(m.base.getLocation()) > config.settings.max_viewers_distance * config.settings.max_viewers_distance) return;
        Inventory inv = MageShop.open(m, this);
        MageShop.render(inv, m, MageShop.purse(p.getInventory()), Math.max(0, (m.leaveAt - ticks) / 20));
        m.views.add(inv);
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, SoundCategory.NEUTRAL, 0.8f, 1.2f);
        if (m.rig != null && !m.rig.busy()) m.rig.playOnce("wares", () -> {
            Location s = m.rig.bone("satchel");
            s.getWorld().spawnParticle(Particle.END_ROD, s, 10, 0.3, 0.3, 0.3, 0.05);
            s.getWorld().playSound(s, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.NEUTRAL, 1f, 1.4f);
        });
    }

    private void refreshShops(Mage m) {
        for (Inventory inv : new ArrayList<>(m.views)) {
            if (inv.getViewers().isEmpty()) {
                m.views.remove(inv);
                continue;
            }
            Player viewer = inv.getViewers().get(0) instanceof Player pl ? pl : null;
            if (viewer != null && viewer.getLocation().distanceSquared(m.base.getLocation()) > 12 * 12) {
                viewer.closeInventory();
                continue;
            }
            MageShop.render(inv, m, viewer == null ? 0 : MageShop.purse(viewer.getInventory()), Math.max(0, (m.leaveAt - ticks) / 20));
        }
    }

    private void closeShops(Mage m) {
        for (Inventory inv : new ArrayList<>(m.views)) for (var v : new ArrayList<>(inv.getViewers())) v.closeInventory();
        m.views.clear();
    }

    /** Every click in a shop view is cancelled; only a plain left/right click on a ware buys one. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof MageShop.Holder h)) {
            // an icon that somehow escaped a shop view is destroyed on touch
            if (MageShop.isIcon(e.getCurrentItem())) {
                e.setCancelled(true);
                e.setCurrentItem(null);
            }
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        boolean inTop = e.getClickedInventory() == e.getView().getTopInventory();
        int idx = MageShop.decide(e.getClick(), inTop, e.getSlot(), h.mage.stock.size());
        if (idx >= 0) buy(p, h.mage, idx);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof MageShop.Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (mage != null && e.getInventory().getHolder(false) instanceof MageShop.Holder) mage.views.remove(e.getInventory());
    }

    /** One sale. Result: "ok", "gone", "sold_out", "poor" or "failed". */
    String buy(Player p, Mage m, int idx) {
        String r = sell(m, idx, p.getInventory(), p.getLocation(), stack -> {
            for (ItemStack left : p.getInventory().addItem(stack).values()) p.getWorld().dropItem(p.getLocation(), left);
        });
        switch (r) {
            case "ok" -> {
                MageShop.Item it = m.stock.get(idx);
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, SoundCategory.NEUTRAL, 0.6f, 1.6f);
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.NEUTRAL, 1f, 1.2f);
                AdvancementModule.event(p, "mage_trade");
                if (it.tier.equals("legendary")) {
                    p.sendMessage(Component.text("[Wandering Mage] ", MageShop.VIOLET).append(Component.text(config.lines.legendary, MageShop.LEGEND)));
                    for (Player o : Bukkit.getOnlinePlayers())
                        o.sendMessage(Component.text("★ " + p.getName() + " bought a legendary material from the Wandering Mage!", MageShop.LEGEND));
                }
                Eventyr.get().getLogger().info("Mage: " + p.getName() + " bought " + it.entry.key() + " for " + it.price + " emeralds");
            }
            case "sold_out" -> {
                p.sendMessage(Component.text(config.lines.sold_out, NamedTextColor.GRAY));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.NEUTRAL, 0.6f, 1.4f);
            }
            case "poor" -> {
                p.sendMessage(Component.text(config.lines.poor, NamedTextColor.RED));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.NEUTRAL, 0.6f, 1.4f);
            }
            default -> p.closeInventory();
        }
        refreshShops(m);
        return r;
    }

    /**
     * The sale itself, all on the main thread: checks the mage is still trading and the line still in stock, takes the
     * price from {@code wallet} (change via {@code give}), decrements the stock and hands over freshly built goods.
     */
    String sell(Mage m, int idx, Inventory wallet, Location at, java.util.function.Consumer<ItemStack> give) {
        if (m != mage || m.angry || m.leaving || idx < 0 || idx >= m.stock.size()) return "gone";
        MageShop.Item it = m.stock.get(idx);
        if (it.left <= 0) return "sold_out";
        ItemStack goods = MageShop.goods(it, m.home, false);
        if (goods == null) return "failed";
        if (MageShop.pay(wallet, it.price, give) < 0) return "poor";
        it.left--;
        give.accept(goods);
        return "ok";
    }

    // ------------------------------------------------------------------ anger and spells

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (mage == null || e.getEntity() != mage.base) return;
        Entity src = e.getDamageSource().getCausingEntity();
        if (e.getCause() == EntityDamageEvent.DamageCause.KILL || e.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (!(src instanceof Player p) || p.getGameMode() == GameMode.SPECTATOR || mage.leaving) {
            e.setCancelled(true); // the world and other mobs leave him be; only players can pick this fight
            return;
        }
        mage.aggressors.add(p.getUniqueId());
        if (!mage.angry) anger(mage);
    }

    /** The shop closes for everyone and he fights back until {@code angry_seconds} have passed. */
    void anger(Mage m) {
        if (m.angry || m.leaving) return;
        m.angry = true;
        m.angryUntil = ticks + config.settings.angry_seconds * 20L;
        m.nextSpell = ticks + 12;
        closeShops(m);
        say(m, config.lines.angry, NamedTextColor.RED);
        Location at = m.base.getLocation().add(0, 1.4, 0);
        at.getWorld().playSound(at, Sound.ENTITY_EVOKER_PREPARE_ATTACK, SoundCategory.HOSTILE, 1.4f, 0.9f);
        at.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, at.clone().add(0, 1, 0), 6, 0.4, 0.3, 0.4, 0);
        if (m.rig != null) m.rig.outline(0xB050FF);
    }

    private void fight(Mage m) {
        Player target = target(m);
        if (target == null) return;
        if (m.rig != null) m.rig.look(target);
        m.base.getPathfinder().stopPathfinding();
        Vector dir = target.getLocation().toVector().subtract(m.base.getLocation().toVector());
        if (dir.lengthSquared() > 1e-4) m.base.setRotation((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())), 0);
        if (ticks < m.nextSpell || (m.rig != null && m.rig.busy())) return;
        int[] iv = config.settings.spell_interval_ticks;
        int lo = iv == null || iv.length == 0 ? 30 : iv[0], hi = iv == null || iv.length < 2 ? lo : Math.max(lo, iv[1]);
        m.nextSpell = ticks + ThreadLocalRandom.current().nextInt(lo, hi + 1);
        MageConfig.Spells sp = config.spells;
        double close = target.getLocation().distanceSquared(m.base.getLocation());
        int wb = sp.bolt.weight, wr = sp.rune.weight, wp = close < sp.repulse.radius * sp.repulse.radius ? sp.repulse.weight * 2 : 0;
        int roll = ThreadLocalRandom.current().nextInt(Math.max(1, wb + wr + wp));
        if (roll < wb) bolt(m, target, sp.bolt);
        else if (roll < wb + wr) rune(m, target, sp.rune);
        else repulse(m, sp.repulse);
    }

    private Player target(Mage m) {
        Player best = null;
        double bd = 20 * 20;
        for (Player p : m.base.getWorld().getPlayers()) {
            if (!Targets.canHit(m.base, p)) continue;
            double d = p.getLocation().distanceSquared(m.base.getLocation());
            if (m.aggressors.contains(p.getUniqueId())) d *= 0.25; // grudges first
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    /** Arcane bolt: the orb charges (particles + rising chime), then a seeking bolt flies at the target. */
    private void bolt(Mage m, Player target, MageConfig.Spell s) {
        World w = m.base.getWorld();
        w.playSound(m.base.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.HOSTILE, 1f, 1.8f);
        repeat(s.telegraph_ticks, 2, i -> {
            Location orb = m.rig != null ? m.rig.bone("orb") : m.base.getEyeLocation();
            w.spawnParticle(Particle.DUST, orb, 6, 0.25, 0.25, 0.25, 0, VIOLET);
            w.spawnParticle(Particle.ENCHANT, orb, 6, 0.3, 0.3, 0.3, 0.5);
        });
        Runnable fire = () -> {
            if (mage != m || !m.base.isValid()) return;
            Location from = m.rig != null ? m.rig.bone("orb") : m.base.getEyeLocation();
            w.playSound(from, Sound.ENTITY_EVOKER_CAST_SPELL, SoundCategory.HOSTILE, 1.2f, 1.6f);
            Location pos = from.clone();
            double[] travelled = {0};
            effects.add(new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.mage.MageModule") {
                @Override
                public void runTimed() {
                    BukkitRunnable t = this;
                    if (mage != m || !target.isValid() || travelled[0] > s.range) {
                        t.cancel();
                        return;
                    }
                    Vector to = target.getEyeLocation().subtract(0, 0.4, 0).toVector().subtract(pos.toVector());
                    double len = to.length();
                    Vector step = len < 1e-3 ? new Vector() : to.multiply(Math.min(len, s.speed) / len);
                    pos.add(step);
                    travelled[0] += s.speed;
                    w.spawnParticle(Particle.DUST, pos, 4, 0.08, 0.08, 0.08, 0, VIOLET);
                    w.spawnParticle(Particle.END_ROD, pos, 1, 0, 0, 0, 0);
                    if (!pos.getBlock().isPassable()) {
                        w.spawnParticle(Particle.WITCH, pos, 12, 0.2, 0.2, 0.2, 0.05);
                        t.cancel();
                        return;
                    }
                    for (LivingEntity v : Targets.near(m.base, pos, s.radius)) {
                        if (!(v instanceof Player)) continue;
                        Damage.deal(m.base, v, s.damage);
                        w.spawnParticle(Particle.WITCH, pos, 20, 0.3, 0.3, 0.3, 0.1);
                        w.playSound(pos, Sound.ENTITY_ILLUSIONER_CAST_SPELL, SoundCategory.HOSTILE, 1f, 1.4f);
                        t.cancel();
                        return;
                    }
                }
            }.runTaskTimer(Eventyr.get(), 0L, 1L));
        };
        if (m.rig == null || !m.rig.playOnce("attack", s.telegraph_ticks, fire)) later(s.telegraph_ticks, fire);
    }

    /** Rune circle: a violet ring is drawn under the target's feet; when it closes, it erupts. */
    private void rune(Mage m, Player target, MageConfig.Spell s) {
        World w = m.base.getWorld();
        Location c = target.getLocation().clone();
        Block below = c.getBlock().getRelative(0, -1, 0);
        if (below.isPassable()) c.setY(Math.floor(c.getY()));
        w.playSound(c, Sound.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.HOSTILE, 1.4f, 0.7f);
        repeat(s.telegraph_ticks, 2, i -> {
            double r = s.radius;
            int n = 18;
            double spin = i * 0.25;
            for (int k = 0; k < n; k++) {
                double a = spin + Math.PI * 2 * k / n;
                w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY() + 0.15, c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, VIOLET);
            }
            double fill = r * (i * 2.0 / Math.max(1, s.telegraph_ticks));
            for (int k = 0; k < 8; k++) {
                double a = -spin + Math.PI * 2 * k / 8;
                w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * fill, c.getY() + 0.15, c.getZ() + Math.sin(a) * fill, 1, 0, 0, 0, 0, TEAL);
            }
        });
        Runnable burst = () -> {
            if (mage != m) return;
            w.spawnParticle(Particle.END_ROD, c.clone().add(0, 0.5, 0), 30, s.radius * 0.4, 0.6, s.radius * 0.4, 0.15);
            w.spawnParticle(Particle.WITCH, c.clone().add(0, 0.6, 0), 40, s.radius * 0.4, 0.4, s.radius * 0.4, 0.2);
            w.playSound(c, Sound.ENTITY_EVOKER_FANGS_ATTACK, SoundCategory.HOSTILE, 1.4f, 0.8f);
            w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 0.5f, 1.6f);
            for (LivingEntity v : Targets.near(m.base, c, s.radius)) {
                if (!(v instanceof Player)) continue;
                Damage.deal(m.base, v, s.damage);
                v.setVelocity(v.getVelocity().setY(s.knock_up));
            }
        };
        if (m.rig == null || !m.rig.playOnce("nova", s.telegraph_ticks, burst)) later(s.telegraph_ticks, burst);
    }

    /** Repulse: a ring gathers around him, then blasts everyone close away. */
    private void repulse(Mage m, MageConfig.Spell s) {
        World w = m.base.getWorld();
        w.playSound(m.base.getLocation(), Sound.ENTITY_EVOKER_PREPARE_WOLOLO, SoundCategory.HOSTILE, 1.2f, 1.4f);
        repeat(s.telegraph_ticks, 2, i -> {
            Location c = m.base.getLocation();
            double r = s.radius * (1 - i * 2.0 / Math.max(1, s.telegraph_ticks)) + 0.6;
            for (int k = 0; k < 16; k++) {
                double a = Math.PI * 2 * k / 16 + i * 0.3;
                w.spawnParticle(Particle.DUST, c.getX() + Math.cos(a) * r, c.getY() + 0.3, c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, VIOLET);
            }
        });
        Runnable blast = () -> {
            if (mage != m || !m.base.isValid()) return;
            Location c = m.base.getLocation();
            w.spawnParticle(Particle.SONIC_BOOM, c.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
            w.spawnParticle(Particle.DUST, c.clone().add(0, 0.5, 0), 60, s.radius * 0.5, 0.3, s.radius * 0.5, 0, VIOLET);
            w.playSound(c, Sound.ENTITY_ILLUSIONER_CAST_SPELL, SoundCategory.HOSTILE, 1.4f, 0.7f);
            for (LivingEntity v : Targets.near(m.base, c, s.radius)) {
                if (!(v instanceof Player)) continue;
                Damage.deal(m.base, v, s.damage);
                Damage.knock(v, c, s.knock, 0.45);
            }
        };
        if (m.rig == null || !m.rig.playOnce("nova", s.telegraph_ticks, blast)) later(s.telegraph_ticks, blast);
    }

    private void repeat(int total, int every, java.util.function.IntConsumer body) {
        int[] i = {0};
        effects.add(new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.mage.MageModule") {
            @Override
            public void runTimed() {
                if (mage == null || i[0] * every >= total) {
                    cancel();
                    return;
                }
                body.accept(i[0]++);
            }
        }.runTaskTimer(Eventyr.get(), 0L, every));
    }

    private void later(int delay, Runnable r) {
        effects.add(dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mage.MageModule").runTaskLater(Eventyr.get(), r, Math.max(1, delay)));
    }

    private void clearEffects() {
        for (BukkitTask t : effects) t.cancel();
        effects.clear();
    }

    // ------------------------------------------------------------------ death: nothing for anyone

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(EntityDeathEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        Mage m = mage;
        if (config != null && m != null && m.base == e.getEntity()) {
            MageConfig.OnKill k = config.on_kill;
            ThreadLocalRandom r = ThreadLocalRandom.current();
            int em = k.emeralds_max > 0 ? r.nextInt(Math.max(0, k.emeralds_min), Math.max(k.emeralds_min, k.emeralds_max) + 1) : 0;
            if (em >= 9) e.getDrops().add(new ItemStack(Material.EMERALD_BLOCK, em / 9));
            if (em % 9 > 0) e.getDrops().add(new ItemStack(Material.EMERALD, em % 9));
            if (k.stock_item_chance > 0 && r.nextDouble() < k.stock_item_chance) {
                List<MageShop.Item> left = new ArrayList<>();
                for (MageShop.Item it : m.stock) if (it.left > 0) left.add(it);
                if (!left.isEmpty()) {
                    ItemStack g = MageShop.goods(left.get(r.nextInt(left.size())), m.home, false);
                    if (g != null) e.getDrops().add(g);
                }
            }
            ItemModule im = ItemModule.get();
            if (im != null && k.trophies != null) for (String t : k.trophies) {
                ItemStack s = im.resolve(t, 1);
                if (s != null && !MageShop.isMythic(t)) e.getDrops().add(s);
            }
            e.setDroppedExp(Math.max(0, k.xp));
            Player killer = e.getEntity().getKiller();
            Location at = e.getEntity().getLocation().add(0, 1, 0);
            at.getWorld().spawnParticle(Particle.DUST, at, 50, 0.5, 0.8, 0.5, 0, VIOLET);
            at.getWorld().spawnParticle(Particle.ASH, at, 40, 0.6, 0.8, 0.6, 0.02);
            at.getWorld().playSound(at, Sound.ENTITY_ILLUSIONER_DEATH, SoundCategory.HOSTILE, 1.2f, 0.8f);
            if (killer != null) AdvancementModule.event(killer, "mage_kill");
            for (UUID id : m.aggressors) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p != killer) AdvancementModule.event(p, "mage_kill");
            }
            say(m, k.message, NamedTextColor.GRAY);
            Eventyr.get().getLogger().info("Wandering Mage killed" + (killer != null ? " by " + killer.getName() : "") + "; his wares are gone");
            end(m, null, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeathResult(EntityDeathEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        int n = 0;
        for (ItemStack s : e.getDrops()) if (s != null && !s.isEmpty()) n += s.getAmount();
        lastDeathDrops = n;
        lastDeathXp = e.getDroppedExp();
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        Mage m = mage;
        if (m != null && e.getEntity() == m.base && !m.base.isDead() && !m.leaving) {
            // unloaded or removed by something else: he simply moved on
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mage.MageModule").runTask(Eventyr.get(), () -> {
                if (mage == m && !m.base.isValid()) end(m, null, true);
            });
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Mage m = mage;
        if (m != null && !m.angry && !m.leaving && e.getPlayer().getWorld() == m.home.getWorld())
            e.getPlayer().sendMessage(Component.text("✦ A Wandering Mage is visiting" + (m.near != null ? " near " + m.near : "") + ".", MageShop.VIOLET));
    }

    // ------------------------------------------------------------------ commands

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<io.papermc.paper.command.brigadier.CommandSourceStack> command() {
        return Commands.literal("mage").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> {
                    CommandSender s = ctx.getSource().getSender();
                    Mage m = mage;
                    s.sendMessage(Component.text(m == null ? "No Wandering Mage. Next roll possible in " + Math.max(0, (nextGlobal - ticks) / 20) + "s."
                            : "Mage at " + fmt(m.base.getLocation()) + ", leaves in " + (m.leaveAt - ticks) / 20 + "s, " + m.stock.size() + " wares"
                            + (m.angry ? " (ANGRY)" : ""), NamedTextColor.GOLD));
                    if (m != null) for (MageShop.Item it : m.stock)
                        s.sendMessage(Component.text("  " + it.tier + " " + it.entry.key() + " x" + it.left + " @ " + it.price, NamedTextColor.GRAY));
                    return 1;
                })
                .then(Commands.literal("spawn").executes(ctx -> {
                    CommandSender s = ctx.getSource().getSender();
                    if (!(s instanceof Player p)) {
                        s.sendMessage(Component.text("Players only; use /mage spawnat <x> <y> <z>.", NamedTextColor.RED));
                        return 0;
                    }
                    if (config == null) {
                        s.sendMessage(Component.text("content/mage.json is not loaded.", NamedTextColor.RED));
                        return 0;
                    }
                    Location at = site(p.getLocation());
                    if (at == null) {
                        // admin spawn: any standing spot in front of the player, site rules waived
                        Vector f = p.getLocation().getDirection().setY(0);
                        if (f.lengthSquared() < 1e-4) f = new Vector(0, 0, 1);
                        f.normalize().multiply(6);
                        at = ground(p.getWorld(), p.getLocation().getBlockX() + (int) f.getX(), p.getLocation().getBlockZ() + (int) f.getZ());
                        if (at == null) at = p.getLocation();
                    }
                    return reply(s, spawn(at, p));
                }))
                .then(Commands.literal("spawnat").then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("y", DoubleArgumentType.doubleArg()).then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                            CommandSender s = ctx.getSource().getSender();
                            World w = s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().getFirst();
                            Location at = new Location(w, DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "y"), DoubleArgumentType.getDouble(ctx, "z"));
                            return reply(s, spawn(at, s instanceof Player p ? p : null));
                        })))))
                .then(Commands.literal("clear").executes(ctx -> {
                    Mage m = mage;
                    if (m != null) end(m, null, true);
                    ctx.getSource().getSender().sendMessage(Component.text(m == null ? "No mage to clear." : "Mage cleared.", NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("test").executes(ctx -> {
                    new MageTest(this, ctx.getSource().getSender()).start();
                    return 1;
                }));
    }

    private int reply(CommandSender s, Mage m) {
        s.sendMessage(Component.text(m == null ? "Could not spawn (one already here, or no rig/config)." : "Spawned the Wandering Mage at "
                + fmt(m.home) + " with " + m.stock.size() + " wares.", m == null ? NamedTextColor.RED : NamedTextColor.GREEN));
        return m == null ? 0 : 1;
    }

    static String fmt(Location l) {
        return l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
    }
}
