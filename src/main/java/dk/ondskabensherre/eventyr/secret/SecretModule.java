package dk.ondskabensherre.eventyr.secret;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.fishing.FishCaughtEvent;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.world.MoonPhase;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Ravager;
import org.bukkit.entity.WindCharge;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * the Exile's 14 secret weapons. Each item in items.json with source {"secret":{id, how, hint, chance}} unlocks once ever
 * per player when its hidden condition happens ("chance" is the roll per qualifying event). Unlocking gives the item
 * (dropped at the feet if the inventory is full), a big reveal and a server-wide announcement.
 */
public final class SecretModule implements Module, Listener {

    private static final NamespacedKey FOUND = Keys.key("secrets_found");
    private static final NamespacedKey WIND_CHARGES = Keys.key("secret_wind_charges");
    private static final NamespacedKey KILL_STREAK = Keys.key("secret_kill_streak");
    private static final TextColor TEAL = TextColor.color(0x3FD8C8);
    private static final TextColor GOLD = TextColor.color(0xFFC94A);

    /** One secret: the item it gives and the roll per qualifying event. */
    record Secret(String id, String itemId, String name, double chance, String credit) {}

    private final Map<String, Secret> secrets = new LinkedHashMap<>();
    private final Map<UUID, Float> falling = new HashMap<>();
    private final Map<UUID, Integer> frozenSeconds = new HashMap<>();
    private final Map<UUID, Integer> sunTicks = new HashMap<>();
    private final Map<UUID, Long> netherPortal = new HashMap<>();
    private final Map<UUID, Long> lastLightning = new HashMap<>();
    private final Set<EnderPearl> endPearls = new HashSet<>();
    private BukkitTask fastTask;
    private BukkitTask slowTask;

    public static SecretModule get() {
        return Eventyr.get().module(SecretModule.class);
    }

    @Override
    public void enable() {
        build();
        fastTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.secret.SecretModule").runTaskTimer(Eventyr.get(), this::fast, 2L, 2L);
        slowTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.secret.SecretModule").runTaskTimer(Eventyr.get(), this::slow, 20L, 20L);
    }

    @Override
    public void disable() {
        if (fastTask != null) fastTask.cancel();
        if (slowTask != null) slowTask.cancel();
        endPearls.clear();
    }

    @Override
    public void reload() {
        build();
    }

    private void build() {
        secrets.clear();
        for (ItemDef d : Eventyr.get().content().items.values()) {
            if (!"secret".equals(d.sourceKind())) continue;
            JsonElement v = d.sourceValue();
            if (v == null || !v.isJsonObject()) continue;
            JsonObject o = v.getAsJsonObject();
            if (!o.has("id")) continue;
            double chance = o.has("chance") ? o.get("chance").getAsDouble() : 1.0;
            secrets.put(o.get("id").getAsString(), new Secret(o.get("id").getAsString(), d.id, d.name, chance,
                    d.credit == null ? "the Exile" : d.credit));
        }
    }

    /** Secret ids in content order. */
    public Set<String> ids() {
        return secrets.keySet();
    }

    // ------------------------------------------------------------------ unlocking

    /** Whether the player already found this secret. */
    public static boolean found(Player p, String secretId) {
        return foundSet(p).contains(secretId);
    }

    private static Set<String> foundSet(Player p) {
        String raw = p.getPersistentDataContainer().getOrDefault(FOUND, PersistentDataType.STRING, "");
        return raw.isEmpty() ? new HashSet<>() : new HashSet<>(Arrays.asList(raw.split("\\|")));
    }

    /** A qualifying event: rolls the secret's chance and unlocks it on success. */
    private void qualify(Player p, String secretId) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        Secret s = secrets.get(secretId);
        if (s == null || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || found(p, secretId)) return;
        if (ThreadLocalRandom.current().nextDouble() >= s.chance()) return;
        unlock(p, secretId);
    }

    /** Gives the secret weapon with the full reveal. False if unknown or already found. Used by /eventyr secret too. */
    public boolean unlock(Player p, String secretId) {
        Secret s = secrets.get(secretId);
        ItemModule items = ItemModule.get();
        if (s == null || items == null) return false;
        Set<String> found = foundSet(p);
        if (!found.add(secretId)) return false;
        ItemStack item = items.create(s.itemId(), 1);
        if (item == null) return false;
        p.getPersistentDataContainer().set(FOUND, PersistentDataType.STRING, String.join("|", found));
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            p.getWorld().dropItem(p.getLocation(), left, i -> {
                i.setOwner(p.getUniqueId());
                i.setGlowing(true);
            });
        }
        reveal(p, s);
        return true;
    }

    private static void reveal(Player p, Secret s) {
        p.showTitle(Title.title(Component.text("SECRET FOUND", GOLD).decorate(TextDecoration.BOLD), Component.text(s.name(), TEAL),
                Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(3500), Duration.ofMillis(1200))));
        World w = p.getWorld();
        Location at = p.getLocation().add(0, 1, 0);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.9f);
        w.playSound(at, Sound.BLOCK_END_PORTAL_SPAWN, 0.6f, 1.4f);
        w.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 0.6f);
        w.spawnParticle(Particle.TOTEM_OF_UNDYING, at, 80, 0.5, 0.9, 0.5, 0.45);
        w.spawnParticle(Particle.END_ROD, at, 40, 0.3, 1.2, 0.3, 0.12);
        w.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, org.bukkit.Color.WHITE);
        Bukkit.broadcast(Component.text(p.getName(), NamedTextColor.WHITE)
                .append(Component.text(" found a secret weapon: ", NamedTextColor.GRAY))
                .append(Component.text(s.name(), TEAL))
                .append(Component.text(" (idea by " + s.credit() + ")", NamedTextColor.DARK_GRAY)));
    }

    // ------------------------------------------------------------------ kills

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (dead instanceof Player || dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(dead)) return;
        Player killer = dead.getKiller();
        if (killer == null) return;
        Entity damager = dead.getLastDamageCause() instanceof EntityDamageByEntityEvent by ? by.getDamager() : null;
        Projectile shot = damager instanceof Projectile pr && killer.equals(pr.getShooter()) ? pr : null;

        if (dead instanceof Blaze && shot instanceof AbstractArrow && killer.getFireTicks() > 0) qualify(killer, "burning_archer");
        if (dead instanceof Ravager && killer.equals(damager) && killer.getInventory().getItemInMainHand().isEmpty()) {
            qualify(killer, "bare_hands");
        }
        if (dead instanceof Phantom ph && shot != null && !ph.isOnGround()
                && killer.getWorld().equals(ph.getWorld()) && killer.getLocation().distance(ph.getLocation()) >= 40) {
            qualify(killer, "phantom_snipe");
        }
        if (dead instanceof WitherSkeleton && fullMoonMidnight()) qualify(killer, "full_moon_reaper");
        if (dead instanceof org.bukkit.entity.ElderGuardian && killer.getVehicle() instanceof org.bukkit.entity.Boat) {
            qualify(killer, "sea_captain");             // Worldbreaker Bisento: a captain fights from his ship
        }
        if (dead instanceof Mob) {
            PersistentDataContainer pdc = killer.getPersistentDataContainer();
            int streak = pdc.getOrDefault(KILL_STREAK, PersistentDataType.INTEGER, 0) + 1;
            pdc.set(KILL_STREAK, PersistentDataType.INTEGER, streak);
            if (streak >= 100) qualify(killer, "hundred_kills");
        }
    }

    /** Midnight (18000 ± 1000) on a full moon, by the overworld's clock (the Nether has none of its own). */
    private static boolean fullMoonMidnight() {
        World over = Bukkit.getWorlds().getFirst();
        long t = over.getTime();
        return t >= 17000 && t <= 19000 && over.getMoonPhase() == MoonPhase.FULL_MOON;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent e) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e.getPlayer())) return;
        Player p = e.getEntity();
        p.getPersistentDataContainer().remove(KILL_STREAK);
        falling.remove(p.getUniqueId());
        frozenSeconds.remove(p.getUniqueId());
    }

    // ------------------------------------------------------------------ hits and damage

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof AbstractArrow arrow) || !(arrow.getShooter() instanceof Player p)) return;
        if (!(e.getEntity() instanceof Mob victim) || !victim.getWorld().equals(p.getWorld())) return;
        if (p.getLocation().distance(victim.getLocation()) < 60) return;
        if (victim.getLocation().getBlock().getTemperature() < 0.15) qualify(p, "long_shot_snow");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getCause() != EntityDamageEvent.DamageCause.LIGHTNING) return;
        long now = Bukkit.getCurrentTick();
        Long last = lastLightning.put(p.getUniqueId(), now);
        if (last != null && now - last < 40) return; // one strike, several damage ticks
        if (crossbow(p.getInventory().getItemInMainHand()) || crossbow(p.getInventory().getItemInOffHand())) {
            qualify(p, "struck_by_lightning");
        }
    }

    private static boolean crossbow(ItemStack s) {
        if (s == null || s.isEmpty()) return false;
        ItemDef d = ItemModule.defOf(s);
        return d != null ? "crossbow".equals(d.type) : s.getType() == Material.CROSSBOW;
    }

    // ------------------------------------------------------------------ throws, portals, fishing

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        if (e.getEntity() instanceof EnderPearl pearl && p.getWorld().getEnvironment() == World.Environment.THE_END) {
            endPearls.add(pearl);
        } else if (e.getEntity() instanceof WindCharge && !p.isOnGround() && !p.isInWater() && !p.isFlying()) {
            PersistentDataContainer pdc = p.getPersistentDataContainer();
            int n = pdc.getOrDefault(WIND_CHARGES, PersistentDataType.INTEGER, 0) + 1;
            pdc.set(WIND_CHARGES, PersistentDataType.INTEGER, n);
            if (n >= 25) qualify(p, "wind_rider");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortal(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        long now = Bukkit.getCurrentTick();
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            netherPortal.put(p.getUniqueId(), now);
        } else if (e.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL) {
            Long nether = netherPortal.remove(p.getUniqueId());
            if (nether != null && now - nether <= 1200) qualify(p, "portal_hopper");
        }
    }

    /** The fishing minigame lands every catch (the vanilla CAUGHT_FISH event is always cancelled by FishingModule). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onFish(FishCaughtEvent e) {
        Location at = e.hook();
        String biome = at.getBlock().getBiome().getKey().getKey();
        if (biome.startsWith("deep_") && biome.endsWith("ocean") && at.getWorld().isThundering()) qualify(e.getPlayer(), "storm_fisher");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        falling.remove(u);
        frozenSeconds.remove(u);
        sunTicks.remove(u);
        netherPortal.remove(u);
        lastLightning.remove(u);
    }

    // ------------------------------------------------------------------ polled conditions

    /** Every 2 ticks: long falls (also into water) and pearls dropping out of the End. */
    private void fast() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            if (p.isDead() || p.isFlying() || p.isGliding() || p.getGameMode() == GameMode.SPECTATOR) {
                falling.remove(u);
                continue;
            }
            float fall = p.getFallDistance();
            Float max = falling.get(u);
            if (fall > 20) falling.put(u, Math.max(fall, max == null ? 0 : max));
            boolean landed = p.isOnGround() || p.isInWater() || p.isClimbing();
            if (landed && max != null) {
                falling.remove(u);
                if (Math.max(max, fall) >= 100) {
                    dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.secret.SecretModule").runTaskLater(Eventyr.get(), () -> {
                        if (p.isOnline() && !p.isDead()) qualify(p, "great_fall");
                    }, 2L);
                }
            }
        }
        for (Iterator<EnderPearl> it = endPearls.iterator(); it.hasNext(); ) {
            EnderPearl pearl = it.next();
            if (!pearl.isValid()) { it.remove(); continue; }
            if (pearl.getY() < pearl.getWorld().getMinHeight() && pearl.getShooter() instanceof Player p && p.isOnline()) {
                it.remove();
                qualify(p, "void_pearl");
            }
        }
    }

    /** Every second: powder-snow endurance and staring at the noon sun from the top of the world. */
    private void slow() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            if (p.isDead()) continue;
            if (p.isFrozen() && inPowderSnow(p)) {
                int s = frozenSeconds.merge(u, 1, Integer::sum);
                if (s >= 60) {
                    frozenSeconds.remove(u);
                    qualify(p, "deep_freeze");
                }
            } else {
                frozenSeconds.remove(u);
            }
            if (staringAtSun(p)) {
                int t = sunTicks.merge(u, 20, Integer::sum);
                if (t % 60 == 0) p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 0.5f, 1f + t / 200f);
                if (t >= 200) {
                    sunTicks.remove(u);
                    qualify(p, "look_at_the_sun");
                }
            } else {
                sunTicks.remove(u);
            }
        }
    }

    private static boolean inPowderSnow(Player p) {
        Block feet = p.getLocation().getBlock();
        return feet.getType() == Material.POWDER_SNOW || feet.getRelative(0, 1, 0).getType() == Material.POWDER_SNOW;
    }

    /** Above y 300 in the overworld around noon, looking within 10 degrees of the sun. */
    private static boolean staringAtSun(Player p) {
        World w = p.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL || p.getLocation().getY() < 300) return false;
        long t = w.getTime();
        if (t < 5000 || t > 7000) return false;
        double phi = (6000 - t) / 24000.0 * Math.PI * 2;
        Vector sun = new Vector(Math.sin(phi), Math.cos(phi), 0);
        return p.getEyeLocation().getDirection().angle(sun) < Math.toRadians(10);
    }
}
