package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.util.Travel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

/**
 * Shadow Travel, reworked 2026-11-06 (owner: "drop anywhere ... like going in freecam then out ... tap F again").
 * F enters a free-flying shadow form: real survival flight (no teleport spam), hidden from other players, intangible
 * (no damage taken or dealt, mobs ignore you, no block/item interaction), shown to others as a drifting smoke
 * silhouette. Tapping F again drops you out exactly where you are, mid-air included; that descent takes no fall
 * damage. A journal restores flight state after a crash; pre-rework spectator journal entries still recover.
 */
final class ShadowTravel implements Listener {
   static int duration() { return Math.max(10, ShadowConfig.ticks("travel_seconds")); }
   static int cooldown() { return ShadowConfig.ticks("travel_cooldown_seconds"); }
   static float flySpeed() { return (float) Math.max(0.01, Math.min(1.0, ShadowConfig.get("travel_fly_speed"))); }
   private static final int PURPLE = 11358975;
   private static final int ABYSS = 1445666;
   private final Map<UUID, ShadowTravel.Trip> trips = new HashMap<>();
   /** Players dropped out of shadow form in the air: fall damage is cancelled until they touch ground (max 60 s). */
   private final Map<UUID, Long> descents = new HashMap<>();
   private final Path file = Eventyr.get().getDataPath().resolve("shadow-travel.yml");
   private boolean restoring;
   private UUID changing;

   /** Only used by the legacy (spectator) recovery path, which the duel game-mode guard must let through. */
   boolean changingMode(Player p, GameMode mode) {
      ShadowTravel.Trip trip = this.trips.get(p.getUniqueId());
      return trip != null && p.getUniqueId().equals(this.changing) && this.restoring && mode == trip.mode;
   }

   void load() {
      if (Files.exists(this.file)) {
         YamlConfiguration y = YamlConfiguration.loadConfiguration(this.file.toFile());

         for (String key : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(key);
            if (s != null) {
               try {
                  Location safe = s.getLocation("safe");
                  if (safe != null && safe.getWorld() != null) {
                     ShadowTravel.Trip trip = new ShadowTravel.Trip(GameMode.valueOf(s.getString("mode", "SURVIVAL")), safe, 0L);
                     trip.legacy = s.getInt("v", 1) < 2;
                     trip.allowFlight = s.getBoolean("allow", false);
                     trip.flying = s.getBoolean("flying", false);
                     trip.flySpeed = (float)s.getDouble("speed", 0.1);
                     trip.invisible = s.getBoolean("invisible", false);
                     this.trips.put(UUID.fromString(key), trip);
                  }
               } catch (IllegalArgumentException var6) {
                  Eventyr.get().getLogger().warning("Invalid Shadow Travel journal entry: " + key);
               }
            }
         }
      }

      for (Player p : Bukkit.getOnlinePlayers()) {
         this.recover(p);
      }
   }

   private boolean save() {
      YamlConfiguration y = new YamlConfiguration();
      this.trips.forEach((id, trip) -> {
         y.set(id + ".v", trip.legacy ? 1 : 2);
         y.set(id + ".mode", trip.mode.name());
         y.set(id + ".safe", trip.safe);
         y.set(id + ".allow", trip.allowFlight);
         y.set(id + ".flying", trip.flying);
         y.set(id + ".speed", (double)trip.flySpeed);
         y.set(id + ".invisible", trip.invisible);
      });

      try {
         Files.createDirectories(this.file.getParent());
         Path tmp = this.file.resolveSibling("shadow-travel.yml.tmp");
         Files.writeString(tmp, y.saveToString());
         Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         return true;
      } catch (IOException var3) {
         Eventyr.get().getLogger().severe("Could not journal Shadow Travel: " + var3);
         return false;
      }
   }

   boolean active(Player p) {
      return this.trips.containsKey(p.getUniqueId());
   }

   /** F: enter shadow form, or (while in it) drop out right here. */
   void use(Player p) {
      if (this.active(p)) {
         this.finish(p);
      } else if (p.getGameMode() == GameMode.SPECTATOR) {
         p.sendMessage(Component.text("Shadow Travel cannot be used in spectator mode.", NamedTextColor.RED));
      } else if (p.isInsideVehicle()) {
         p.sendMessage(Component.text("Dismount before Shadow Travel.", NamedTextColor.RED));
      } else if (Moves.ready(p, "shadow_travel", "Shadow Travel")) {
         if (DuelArena.owns(p.getLocation()) && MythicModule.armyMatch(p) == null) {
            p.sendMessage(Component.text("Only active duel fighters may use Shadow Travel here.", NamedTextColor.RED));
         } else {
            ShadowTravel.Trip trip = new ShadowTravel.Trip(p.getGameMode(), p.getLocation(), Bukkit.getCurrentTick() + duration());
            trip.allowFlight = p.getAllowFlight();
            trip.flying = p.isFlying();
            trip.flySpeed = p.getFlySpeed();
            trip.invisible = p.isInvisible();
            trip.collidable = p.isCollidable();
            trip.started = Bukkit.getCurrentTick();
            this.trips.put(p.getUniqueId(), trip);
            if (!this.save()) {
               this.trips.remove(p.getUniqueId());
               p.sendMessage(Component.text("Shadow Travel could not save its recovery journal. Try again.", NamedTextColor.RED));
            } else {
               p.closeInventory();
               this.descents.remove(p.getUniqueId());
               p.setAllowFlight(true);
               p.setFlying(true);
               p.setFlySpeed(flySpeed());
               p.setFallDistance(0.0F);
               p.setGliding(false);
               p.setInvisible(true);
               p.setCollidable(false);
               p.setVelocity(new Vector(0.0, 0.25, 0.0));

               for (Player other : Bukkit.getOnlinePlayers()) {
                  if (other != p) {
                     other.hidePlayer(Eventyr.get(), p);
                  }
               }

               Moves.cooldown(p, "shadow_travel", cooldown());
               Cine.Cast travel = new Cine.Cast(p, false);
               MythicVisuals.cue(travel, p.getLocation().add(0.0, 1.0, 0.0), 2.0, 6, MythicVisuals.Theme.MONARCH);
               MythicVisuals.contact(travel, p.getLocation(), 2.8, MythicVisuals.Theme.MONARCH, true);
               MFx.sound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.2F, 0.5F);
               MFx.fx(Particle.LARGE_SMOKE, p.getLocation().add(0.0, 1.0, 0.0), 24, 0.4, 0.03);
               p.sendMessage(Component.text("Shadow form · " + duration() / 20 + "s. Fly anywhere; tap F again to drop out right here.", NamedTextColor.LIGHT_PURPLE));
            }
         }
      }
   }

   void tick() {
      long now = Bukkit.getCurrentTick();

      for (Entry<UUID, ShadowTravel.Trip> entry : List.copyOf(this.trips.entrySet())) {
         Player p = Bukkit.getPlayer(entry.getKey());
         ShadowTravel.Trip trip = entry.getValue();
         if (p != null && p.isOnline()) {
            if (trip.legacy || trip.until <= now || p.isDead()) {
               this.finish(p);
               continue;
            }

            // Keep the flight steady: only touch the abilities when something else changed them (no packet spam).
            if (!p.getAllowFlight()) {
               p.setAllowFlight(true);
            }

            if (!p.isFlying()) {
               p.setFlying(true);
            }

            if (p.getFlySpeed() != flySpeed()) {
               p.setFlySpeed(flySpeed());
            }

            p.setFallDistance(0.0F);
            if (free(p.getLocation())) {
               trip.safe = p.getLocation();
            }

            if (now % 10L == 0L) {
               p.sendActionBar(Component.text("Shadow form " + (trip.until - now + 19L) / 20L + "s · tap F to drop out here", NamedTextColor.LIGHT_PURPLE));
            }

            if (now % 2L == 0L) {
               silhouette(p, now);
            }
         }
      }

      if (!this.descents.isEmpty()) {
         this.descents.entrySet().removeIf(e -> {
            Player p = Bukkit.getPlayer(e.getKey());
            return p == null || !p.isOnline() || p.isDead() || e.getValue() <= now || (now - (e.getValue() - 1200L) > 2L && (p.isOnGround() || p.isInWater() || p.isFlying() || p.isGliding()));
         });
      }
   }

   /** What everyone else sees: a dark smoke body with violet eyes drifting where the hidden player flies. */
   private static void silhouette(Player p, long now) {
      Location at = p.getLocation();
      Vector side = MFx.right(at).multiply(0.22);
      for (double y = 0.15; y <= 1.55; y += 0.35) {
         MFx.dust(at.clone().add(0.0, y, 0.0), ABYSS, 1.6F, 1, 0.08);
      }

      MFx.dust(at.clone().add(side).add(0.0, 0.9, 0.0), ABYSS, 1.2F, 1, 0.06);
      MFx.dust(at.clone().subtract(side).add(0.0, 0.9, 0.0), ABYSS, 1.2F, 1, 0.06);
      Location eyes = p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.25));
      MFx.dust(eyes.clone().add(side.clone().multiply(0.45)), PURPLE, 0.6F, 1, 0.0);
      MFx.dust(eyes.clone().subtract(side.clone().multiply(0.45)), PURPLE, 0.6F, 1, 0.0);
      if (now % 4L == 0L) {
         MFx.fx(Particle.SMOKE, at.clone().add(0.0, 0.6, 0.0), 3, 0.25, 0.01);
      }
   }

   void recover(Player p) {
      if (this.active(p)) {
         this.finish(p);
      }

      for (Player traveller : Bukkit.getOnlinePlayers()) {
         if (traveller != p && this.active(traveller)) {
            p.hidePlayer(Eventyr.get(), traveller);
         }
      }
   }

   /** Ends shadow form where the player is. Safe to call for anyone (no-op without a trip). */
   void finish(Player p) {
      ShadowTravel.Trip trip = this.trips.get(p.getUniqueId());
      if (trip != null) {
         if (trip.legacy) {
            this.finishLegacy(p, trip);
         } else {
            this.trips.remove(p.getUniqueId());
            this.save();

            for (Player other : Bukkit.getOnlinePlayers()) {
               if (other != p) {
                  other.showPlayer(Eventyr.get(), p);
               }
            }

            p.setInvisible(trip.invisible);
            p.setCollidable(trip.collidable);
            p.setFlySpeed(trip.flySpeed);
            p.setFallDistance(0.0F);
            if (p.isDead()) {
               return;
            }

            // Never leave the player inside a block: push to the nearest free space (no floor needed).
            if (!free(p.getLocation())) {
               Location out = nearestFree(p.getLocation());
               if (out == null && trip.safe != null && trip.safe.getWorld() == p.getWorld()) {
                  out = trip.safe.clone();
               }

               if (out != null) {
                  Travel.teleport(p, out);
               }
            }

            boolean keepFlight = p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
            p.setAllowFlight(keepFlight || trip.allowFlight);
            p.setFlying(p.getAllowFlight() && keepFlight && trip.flying);
            if (!p.isOnGround()) {
               this.descents.put(p.getUniqueId(), Bukkit.getCurrentTick() + 1200L);
            }

            Location at = p.getLocation();
            MFx.fx(Particle.REVERSE_PORTAL, at.clone().add(0.0, 1.0, 0.0), 20, 0.4, 0.04);
            MFx.fx(Particle.LARGE_SMOKE, at.clone().add(0.0, 1.0, 0.0), 14, 0.35, 0.02);
            MFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 0.7F);
            if (p.isOnline()) {
               MythicVisuals.contact(new Cine.Cast(p, false), at, 2.5, MythicVisuals.Theme.MONARCH, true);
            }
         }
      }
   }

   /** Pre-rework journal entries: the player was put in spectator mode; return them to ground and their game mode. */
   private void finishLegacy(Player p, ShadowTravel.Trip trip) {
      if (p.getGameMode() != GameMode.SPECTATOR) {
         this.trips.remove(p.getUniqueId());
         this.save();
         return;
      }

      Location safe = findGround(trip.safe);
      if (safe == null) {
         safe = findGround(p.getWorld().getSpawnLocation());
      }

      if (safe != null) {
         this.restoring = true;
         this.changing = p.getUniqueId();

         try {
            p.setSpectatorTarget(null);
            if (p.isDead() || Travel.teleport(p, safe)) {
               p.setGameMode(trip.mode);
               if (p.getGameMode() == trip.mode) {
                  p.setFallDistance(0.0F);
                  this.trips.remove(p.getUniqueId());
                  this.save();
               }
            }
         } finally {
            this.restoring = false;
            this.changing = null;
         }
      }
   }

   private static boolean free(Location at) {
      if (at.getWorld() == null) {
         return false;
      } else {
         Block feet = at.getBlock();
         Block head = at.clone().add(0.0, 1.0, 0.0).getBlock();
         return feet.isPassable() && head.isPassable() && !feet.isLiquid() && feet.getType() != Material.LAVA;
      }
   }

   private static boolean allowedSpot(Location at) {
      return at.getWorld() != null
         && at.getY() > at.getWorld().getMinHeight() + 1
         && at.getY() + 2.0 < at.getWorld().getMaxHeight()
         && (!DuelArena.owns(at) || DuelArena.contains(at, false))
         && free(at);
   }

   private static Location nearestFree(Location at) {
      Location center = at.getBlock().getLocation().add(0.5, 0.0, 0.5);

      for (int radius = 0; radius <= 3; radius++) {
         for (int y = 0; y <= radius; y = y <= 0 ? -y + 1 : -y) {
            for (int x = -radius; x <= radius; x++) {
               for (int z = -radius; z <= radius; z++) {
                  if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) == radius) {
                     Location candidate = center.clone().add(x, y, z);
                     candidate.setYaw(at.getYaw());
                     candidate.setPitch(at.getPitch());
                     if (allowedSpot(candidate)) {
                        return candidate;
                     }
                  }
               }
            }
         }
      }

      return null;
   }

   private static Location findGround(Location at) {
      if (at == null || at.getWorld() == null) {
         return null;
      } else {
         Location center = at.getBlock().getLocation().add(0.5, 0.0, 0.5);

         for (int radius = 0; radius <= 4; radius++) {
            for (int y = 2; y >= -6; y--) {
               for (int x = -radius; x <= radius; x++) {
                  for (int z = -radius; z <= radius; z++) {
                     Location candidate = center.clone().add(x, y, z);
                     if (allowedSpot(candidate) && candidate.clone().subtract(0.0, 1.0, 0.0).getBlock().getType().isSolid()) {
                        return candidate;
                     }
                  }
               }
            }
         }

         return null;
      }
   }

   private Player traveller(Entity e) {
      if (e instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
         e = shooter;
      }

      return e instanceof Player p && this.active(p) ? p : null;
   }

   // ------------------------------------------------------------------ intangible shadow form

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void hurt(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p) {
         if (this.active(p) && e.getCause() != EntityDamageEvent.DamageCause.VOID && e.getCause() != EntityDamageEvent.DamageCause.KILL) {
            e.setCancelled(true);
         } else if (e.getCause() == EntityDamageEvent.DamageCause.FALL && this.descents.remove(p.getUniqueId()) != null) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void strike(EntityDamageByEntityEvent e) {
      if (this.traveller(e.getDamager()) != null || this.traveller(e.getDamageSource().getCausingEntity()) != null) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void target(EntityTargetLivingEntityEvent e) {
      if (e.getTarget() instanceof Player p && this.active(p)) {
         e.setCancelled(true);
      }
   }

   /** F while in shadow form always drops out, before any other swap handler can claim or cancel the key. */
   @EventHandler(priority = EventPriority.LOWEST)
   public void swap(PlayerSwapHandItemsEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
         this.finish(e.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void flightToggle(PlayerToggleFlightEvent e) {
      if (!e.isFlying() && this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void boundary(PlayerMoveEvent e) {
      if (this.active(e.getPlayer()) && DuelArena.owns(e.getFrom()) && !DuelArena.contains(e.getTo(), false)) {
         e.setTo(e.getFrom());
         e.getPlayer().setVelocity(new Vector());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void world(PlayerChangedWorldEvent e) {
      this.finish(e.getPlayer());
      this.descents.remove(e.getPlayer().getUniqueId());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void mode(PlayerGameModeChangeEvent e) {
      if (!this.restoring && this.active(e.getPlayer())) {
         this.finish(e.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void inventory(InventoryOpenEvent e) {
      if (e.getPlayer() instanceof Player p && this.active(p)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void interact(PlayerInteractEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void entity(PlayerInteractEntityEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void held(PlayerItemHeldEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void drop(PlayerDropItemEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void pickup(EntityPickupItemEvent e) {
      if (e.getEntity() instanceof Player p && this.active(p)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void breakBlock(BlockBreakEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void placeBlock(BlockPlaceEvent e) {
      if (this.active(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   /** Quit/death are routed here by MythicModule (finish + descent cleanup). */
   void forget(Player p) {
      this.descents.remove(p.getUniqueId());
   }

   void clear() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         if (this.active(p)) {
            this.finish(p);
         }
      }

      this.descents.clear();
      this.save();
   }

   private static final class Trip {
      final GameMode mode;
      Location safe;
      final long until;
      long started;
      boolean legacy;
      boolean allowFlight;
      boolean flying;
      float flySpeed = 0.1F;
      boolean invisible;
      boolean collidable = true;

      Trip(GameMode mode, Location safe, long until) {
         this.mode = mode;
         this.safe = safe;
         this.until = until;
      }
   }
}
