package dk.ondskabensherre.eventyr.pantheon;

import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendCommandsEvent;
import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.GodSignatures;
import dk.ondskabensherre.eventyr.mythic.ThorHammer;
import dk.ondskabensherre.eventyr.mythic.ZeusSpear;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.util.TriState;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * The Pantheon world and its single god encounter.
 *
 * Access (2026-11-06 public opening): a player spends one Shard of the Sealed Gate (Hydra drop) at the central End
 * fountain and is attuned for good; attuned players re-enter with /pantheon enter at the fountain. Inside, gods are
 * fought weakest first (PantheonProgress ladder) with /pantheon challenge in a god's arena. One encounter runs at a
 * time across the world; a second group is told who is fighting and waits. Owner/admin review commands stay gated.
 */
public final class PantheonModule implements Module, Listener {
   public static final String WORLD = "eventyr_pantheon";
   public static final UUID OWNER = UUID.fromString("4c66514d-8090-40b1-af68-980c25040c62");
   static final NamespacedKey RETURN = Keys.key("pantheon_return");
   static final NamespacedKey RECENT_DEATH = Keys.key("pantheon_recent_death");
   public static final String PROP = "eventyr_pantheon_prop";
   static final String SHARD = "titan_seal_shard";
   /** Horizontal radius around a god's home in which /pantheon challenge picks that god. */
   static final double ARENA_RADIUS = 40.0;
   World world;
   ThorFight fight;
   ZeusFight zeus;
   GodFight god;
   final Map<UUID, PantheonEntry> entries = new HashMap<>();
   BukkitTask task;
   int age;
   int empty;
   final Map<UUID, PantheonGuard> guards = new LinkedHashMap<>();
   final Map<UUID, OlympusGuard> olympians = new LinkedHashMap<>();
   final PantheonAtmosphere atmosphere = new PantheonAtmosphere();
   final PantheonRealmPolish realmPolish = new PantheonRealmPolish();
   final ThorHammer hammer = new ThorHammer();
   final ZeusSpear spear = new ZeusSpear();
   final PantheonArmor godArmor = new PantheonArmor();
   final GodSignatures signatures = new GodSignatures();

   public static boolean owner(CommandSender sender) {
      return sender instanceof Player p && OWNER.equals(p.getUniqueId());
   }

   /** Review/test commands: the owner or anyone holding eventyr.admin. */
   public static boolean admin(CommandSender sender) {
      return owner(sender) || sender instanceof Player p && p.hasPermission("eventyr.admin");
   }

   /** May stand in the Pantheon world: admins always; players once attuned while the Pantheon is enabled. */
   public static boolean allowed(Player p) {
      return admin(p) || enabled() && PantheonProgress.attuned(p);
   }

   public static boolean owns(World w) {
      return w != null && WORLD.equals(w.getName());
   }

   /** Public switch. Default on since the 2026-11-06 opening; set pantheon.enabled: false to close it again. */
   public static boolean enabled() {
      return Eventyr.get().getConfig().getBoolean("pantheon.enabled", true);
   }

   public static int forgeLimit(Player p) {
      return enabled() ? 9 : 8;
   }

   /** Cutscenes may be skipped only when the asker and everyone watching have seen this one before. */
   static boolean allSeen(List<Player> viewers, Player asker, NamespacedKey key) {
      return asker.getPersistentDataContainer().has(key) && viewers.stream().allMatch(v -> v.getPersistentDataContainer().has(key));
   }

   @Override
   public void enable() {
      Bukkit.getPluginManager().registerEvents(this.hammer, Eventyr.get());
      Bukkit.getPluginManager().registerEvents(this.spear, Eventyr.get());
      Bukkit.getPluginManager().registerEvents(this.godArmor, Eventyr.get());
      Bukkit.getPluginManager().registerEvents(this.signatures, Eventyr.get());
      dk.ondskabensherre.eventyr.title.TitleModule.register("the_last_player", "The Last Player", "#FFFFFF", "Defeat feral Steve, the Pantheon's final god.");
      this.world = Bukkit.getWorld(WORLD);
      if (this.world != null) {
         this.prepare();

         for (Entity e : this.world.getEntities()) {
            if (e.getScoreboardTags().contains(PROP)) {
               e.remove();
            }
         }
      }

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (owns(p.getWorld()) || p.getPersistentDataContainer().has(PantheonCamera.RECEIPT)) {
            this.recover(p);
            this.leave(p);
         }
      }

      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.pantheon.PantheonModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
   }

   @Override
   public void disable() {
      this.hammer.close();
      this.spear.close();
      this.signatures.close();
      this.godArmor.close();
      this.atmosphere.close();
      this.realmPolish.close();
      if (this.task != null) {
         this.task.cancel();
      }

      this.closeEntries();
      this.stop();
      this.clearGuards();
      if (this.world != null) {
         for (Player p : List.copyOf(this.world.getPlayers())) {
            this.recover(p);
            this.leave(p);
         }
      }

      this.unload();
   }

   void recover(Player p) {
      try {
         PantheonCamera.recover(p);
      } catch (RuntimeException ex) {
         Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon camera receipt for " + p.getName() + " could not be read", (Throwable)ex);
      }
   }

   World prepare() {
      if (this.world == null) {
         this.world = Bukkit.getWorld(WORLD);
      }

      if (this.world == null) {
         this.world = new WorldCreator(WORLD)
            .environment(Environment.NORMAL)
            .generator(new PantheonGenerator())
            .keepSpawnLoaded(TriState.FALSE)
            .generateStructures(false)
            .createWorld();
      }

      if (this.world == null) {
         throw new IllegalStateException("Pantheon world could not be created");
      } else {
         this.world.setKeepSpawnInMemory(false);
         this.world.getWorldBorder().setCenter(0.0, 0.0);
         this.world.getWorldBorder().setSize(3000.0);
         this.world.setPVP(false);
         this.world.setTime(12000L);
         this.world.setStorm(false);
         this.world.setGameRule(GameRules.ADVANCE_TIME, false);
         this.world.setGameRule(GameRules.ADVANCE_WEATHER, false);
         this.world.setGameRule(GameRules.SPAWN_MOBS, false);
         this.world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, -1);
         this.world.setGameRule(GameRules.MOB_GRIEFING, false);
         this.world.setGameRule(GameRules.KEEP_INVENTORY, true);
         this.world.setGameRule(GameRules.SPAWN_PHANTOMS, false);
         this.world.setSpawnLocation(0, 98, 12);
         if (this.god == null || this.god.steve == null) {
            // A crash mid-Steve leaves a journal of every temporary Hall block; put them back before anyone arrives.
            SteveBlocks.recover(this.world);
         }

         return this.world;
      }
   }

   boolean enter(Player p, boolean thor) {
      if (allowed(p) && !p.isDead() && p.isOnline()) {
         if (!owns(p.getWorld())) {
            if (p.getPersistentDataContainer().has(RETURN) && !this.leave(p)) {
               return false;
            }

            Location from = p.getLocation();
            p.getPersistentDataContainer().set(RETURN, PersistentDataType.STRING, encode(from));
            p.saveData();
         }

         World w = this.prepare();
         Location to = new Location(w, 0.5, thor ? 99.0 : 98.0, thor ? -387.0 : 12.5, 180.0F, 0.0F);
         if (!thor && this.current() == PantheonGod.STEVE) {
            // The Hall is Steve's arena: never drop arrivals into a one-hit fight; land them at Hel's road instead.
            to = this.landing(PantheonGod.HEL);
            p.sendMessage(Component.text("Steve is awake in the Hall. You arrive on Hel's road; /pantheon road hall to join the fight.", NamedTextColor.RED));
         }
         p.setFallDistance(0.0F);
         boolean moved = dk.ondskabensherre.eventyr.util.Travel.teleport(p, to);
         if (!moved && !owns(p.getWorld())) {
            p.getPersistentDataContainer().remove(RETURN);
            p.saveData();
         }

         return moved;
      } else {
         return false;
      }
   }

   static String encode(Location l) {
      return l.getWorld().getName() + "," + l.getX() + "," + l.getY() + "," + l.getZ() + "," + l.getYaw() + "," + l.getPitch();
   }

   Location back(Player p) {
      String saved = p.getPersistentDataContainer().get(RETURN, PersistentDataType.STRING);
      if (saved != null) {
         try {
            String[] s = saved.split(",");
            World w = Bukkit.getWorld(s[0]);
            if (w != null && !owns(w)) {
               return new Location(
                  w, Double.parseDouble(s[1]), Double.parseDouble(s[2]), Double.parseDouble(s[3]), Float.parseFloat(s[4]), Float.parseFloat(s[5])
               );
            }
         } catch (RuntimeException var5) {
         }
      }

      return Bukkit.getWorlds().stream().filter(wx -> !owns(wx)).findFirst().map(World::getSpawnLocation).orElse(null);
   }

   boolean leave(Player p) {
      Location to = this.back(p);
      if (to != null && !p.isDead()) {
         p.setFallDistance(0.0F);
         if (!dk.ondskabensherre.eventyr.util.Travel.teleport(p, to)) {
            return false;
         } else {
            p.getPersistentDataContainer().remove(RETURN);
            p.saveData();
            return true;
         }
      } else {
         return false;
      }
   }

   /** True while a god encounter (real or practice) is running anywhere in the Pantheon. */
   boolean busy() {
      return this.fight != null || this.zeus != null || this.god != null;
   }

   /** The god of the running encounter, or null. */
   PantheonGod current() {
      if (this.fight != null) {
         return PantheonGod.THOR;
      } else if (this.zeus != null) {
         return PantheonGod.ZEUS;
      } else {
         return this.god != null ? this.god.god : null;
      }
   }

   /** Stops the god encounter only. Entry cutscenes of other players are unaffected. */
   void stop() {
      if (this.fight != null) {
         this.fight.close();
         this.fight = null;
      }

      if (this.zeus != null) {
         this.zeus.close();
         this.zeus = null;
      }

      if (this.god != null) {
         this.god.close();
         this.god = null;
      }
   }

   /** Ends an unfinished encounter (empty arena, time cap, lost body) and tells everyone in the Pantheon. No loot. */
   void reset(String message) {
      boolean real = this.fight != null && !this.fight.practice || this.zeus != null && !this.zeus.practice || this.god != null && !this.god.practice;
      this.stop();
      if (this.world != null) {
         for (Player p : this.world.getPlayers()) {
            p.sendMessage(Component.text(message + (real ? " Its arena is free: /pantheon challenge to try again." : ""), NamedTextColor.GRAY));
         }
      }
   }

   void closeEntries() {
      for (PantheonEntry e : List.copyOf(this.entries.values())) {
         try {
            e.close();
         } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon entry close failed", (Throwable)ex);
         }
      }

      this.entries.clear();
   }

   void closeEntry(Player p) {
      PantheonEntry e = this.entries.remove(p.getUniqueId());
      if (e != null) {
         e.close();
      }
   }

   /** Detach one player from the running encounter (camera, sky, music, bar). The fight itself continues. */
   void release(Player p) {
      try {
         if (this.fight != null) {
            this.fight.release(p);
         }

         if (this.zeus != null) {
            this.zeus.release(p);
         }

         if (this.god != null) {
            this.god.release(p);
         }
      } catch (RuntimeException ex) {
         Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon release failed for " + p.getName(), (Throwable)ex);
      }
   }

   void clearGuards() {
      for (PantheonGuard g : this.guards.values()) {
         g.close();
      }

      this.guards.clear();

      for (OlympusGuard g : this.olympians.values()) {
         g.close();
      }

      this.olympians.clear();
   }

   boolean unload() {
      if (this.world != null && this.world.getPlayers().isEmpty() && this.entries.isEmpty()) {
         this.stop();
         this.clearGuards();
         this.atmosphere.close();
         this.realmPolish.close();
         if (Bukkit.unloadWorld(this.world, true)) {
            this.world = null;
            this.empty = 0;
            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   void tick() {
      this.age++;
      for (PantheonEntry e : List.copyOf(this.entries.values())) {
         try {
            e.tick();
         } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon entry stopped", (Throwable)ex);
            e.close();
         }

         if (e.closed) {
            this.entries.remove(e.player.getUniqueId(), e);
         }
      }

      if (this.world != null) {
         if (this.world.getPlayers().isEmpty()) {
            if (!this.entries.isEmpty()) {
               this.empty = 0;
            } else if (++this.empty >= 100) {
               this.unload();
            }
         } else {
            this.empty = 0;

            for (Player p : List.copyOf(this.world.getPlayers())) {
               if (!allowed(p)) {
                  this.release(p);
                  this.leave(p);
               }
            }

            this.realmPolish.tick(this.world, this.age);
            this.atmosphere.tick(this.world, this.age);
            if (this.fight != null) {
               try {
                  this.fight.tick();
               } catch (RuntimeException var6) {
                  Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon encounter stopped", (Throwable)var6);
                  this.stop();
               }
            }

            if (this.zeus != null) {
               try {
                  this.zeus.tick();
               } catch (RuntimeException var5) {
                  Eventyr.get().getLogger().log(Level.SEVERE, "Olympus encounter stopped", (Throwable)var5);
                  this.stop();
               }
            }

            if (this.god != null) {
               try {
                  this.god.tick();
               } catch (RuntimeException var4) {
                  Eventyr.get().getLogger().log(Level.SEVERE, "God encounter stopped", (Throwable)var4);
                  this.stop();
               }
            }

            if (this.age % 10 == 0) {
               for (Player px : List.copyOf(this.world.getPlayers())) {
                  if (px.getGameMode() != GameMode.SPECTATOR && px.getLocation().getY() < 40.0) {
                     // Void rescue: never let anyone fall out of the Pantheon.
                     px.setFallDistance(0.0F);
                     px.teleport(new Location(this.world, 0.5, 98.0, 12.5));
                  }

                  Location at = px.getLocation();
                  px.spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0.0, 3.0, 0.0), 12, 10.0, 4.0, 10.0, 0.015);
                  if (at.getZ() < -255.0) {
                     px.spawnParticle(Particle.SNOWFLAKE, at.clone().add(0.0, 5.0, 0.0), 18, 13.0, 4.0, 13.0, 0.01);
                  }
               }
            }

            if (this.age % 40 == 0) {
               this.prompt();
            }

            this.guards.values().removeIf(g -> {
               if (g.base.isValid() && this.world.getPlayers().stream().anyMatch(pxx -> pxx.getLocation().distanceSquared(g.home) < 6400.0)) {
                  g.tick();
                  return false;
               } else {
                  g.close();
                  return true;
               }
            });
            this.olympians.values().removeIf(g -> {
               if (g.base.isValid() && this.world.getPlayers().stream().anyMatch(pxx -> pxx.getLocation().distanceSquared(g.home) < 6400.0)) {
                  g.tick();
                  return false;
               } else {
                  g.close();
                  return true;
               }
            });
            if (this.age % 100 == 0) {
               this.populate();
            }
         }
      }
   }

   /** Action-bar hint in an idle arena so players know how to wake its god. */
   void prompt() {
      if (this.busy() || !enabled()) {
         return;
      }

      for (Player p : this.world.getPlayers()) {
         if (p.getGameMode() == GameMode.SPECTATOR || this.entries.containsKey(p.getUniqueId())) {
            continue;
         }

         PantheonGod g = this.arena(p);
         if (g == PantheonGod.STEVE && !PantheonProgress.unlocked(p, g)) {
            // The Hall is also Steve's arena; until he is unlocked it is just the hub.
            PantheonGod next = PantheonProgress.next(p);
            p.sendActionBar(Component.text("Hall of All Gods - next god: " + next.display + " (/pantheon road " + next.id() + ")", NamedTextColor.LIGHT_PURPLE));
         } else if (g != null) {
            p.sendActionBar(
               PantheonProgress.unlocked(p, g)
                  ? Component.text(g.display + "'s arena - /pantheon challenge to wake the god", NamedTextColor.GOLD)
                  : Component.text(g.display + " sleeps. Defeat " + PantheonProgress.next(p).display + " first.", NamedTextColor.GRAY)
            );
         }
      }
   }

   /** The god whose arena the player stands in, or null. */
   PantheonGod arena(Player p) {
      if (this.world == null || p.getWorld() != this.world) {
         return null;
      }

      Location at = p.getLocation();
      PantheonGod best = null;
      double bestDistance = ARENA_RADIUS;
      for (PantheonGod g : PantheonGod.values()) {
         Location home = g.home(this.world);
         double d = Math.hypot(at.getX() - home.getX(), at.getZ() - home.getZ());
         if (d < bestDistance && Math.abs(at.getY() - home.getY()) < 18.0) {
            best = g;
            bestDistance = d;
         }
      }

      return best;
   }

   void populate() {
      if (!this.busy()) {
         if (RigModule.get() != null) {
            for (Player p : this.world.getPlayers()) {
               if (p.getLocation().getZ() < -275.0) {
                  for (int i = 0; i < 6; i++) {
                     int slot = i;
                     if (!this.guards.values().stream().anyMatch(g -> g.slot == slot)) {
                        int x = i % 2 == 0 ? -24 : 24;
                        int z = -305 - i / 2 * 29;
                        if (this.world.isChunkLoaded(x >> 4, z >> 4)) {
                           Location at = new Location(this.world, x + 0.5, 97.0, z + 0.5);
                           if (!(p.getLocation().distanceSquared(at) > 4096.0)) {
                              try {
                                 PantheonGuard g = new PantheonGuard(i, at, i >= 4);
                                 this.guards.put(g.base.getUniqueId(), g);
                              } catch (RuntimeException var10) {
                                 Eventyr.get().getLogger().warning("Pantheon guard unavailable: " + var10.getMessage());
                              }
                           }
                        }
                     }
                  }
               }
            }

            for (Player px : this.world.getPlayers()) {
               if (px.getLocation().getX() > 265.0 && this.zeus == null) {
                  for (int ix = 0; ix < 6; ix++) {
                     int slot = ix;
                     if (!this.olympians.values().stream().anyMatch(g -> g.slot == slot)) {
                        int[][] homes = new int[][]{{331, 117, -179}, {342, 117, -156}, {324, 115, -46}, {339, 115, -46}, {306, 112, -67}, {401, 122, -96}};
                        int[] h = homes[ix];
                        Location at = new Location(this.world, h[0] + 0.5, h[1], h[2] + 0.5);
                        if (this.world.isChunkLoaded(h[0] >> 4, h[2] >> 4) && !(px.getLocation().distanceSquared(at) > 4096.0)) {
                           try {
                              OlympusGuard g = new OlympusGuard(ix, at, ix >= 4);
                              this.olympians.put(g.base.getUniqueId(), g);
                           } catch (RuntimeException var9) {
                              Eventyr.get().getLogger().warning("Olympus guard unavailable: " + var9.getMessage());
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   static boolean label(String line) {
      String root = line.trim().split("\\s+", 2)[0];
      return root.equalsIgnoreCase("/pantheon") || root.equalsIgnoreCase("/eventyr:pantheon");
   }

   static final List<String> PLAYER_COMMANDS = List.of("info", "enter", "leave", "challenge", "road", "journal", "skip");
   static final List<String> ADMIN_COMMANDS = List.of("tp", "boss", "entry", "stop");

   /** Who may see /pantheon at all: admins always, players while the Pantheon is enabled. */
   static boolean visible(CommandSender sender) {
      return admin(sender) || enabled() && sender instanceof Player;
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void command(PlayerCommandPreprocessEvent e) {
      if (label(e.getMessage())) {
         e.setCancelled(true);
         Player p = e.getPlayer();
         if (!visible(p)) {
            p.sendMessage(Component.text("Unknown or incomplete command."));
         } else {
            String[] a = e.getMessage().trim().toLowerCase(Locale.ROOT).split("\\s+");

            try {
               if (a.length >= 2 && ADMIN_COMMANDS.contains(a[1]) && admin(p)) {
                  this.adminCommand(p, a);
               } else {
                  this.playerCommand(p, a);
               }
            } catch (RuntimeException var6) {
               p.sendMessage(Component.text("The Pantheon could not do that; your return point is kept. /pantheon leave"));
               Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon command failed", (Throwable)var6);
            }
         }
      }
   }

   void playerCommand(Player p, String[] a) {
      String sub = a.length >= 2 ? a[1] : "info";
      switch (sub) {
         case "journal" -> PantheonJournal.open(p, a.length == 3 ? a[2] : null);
         case "enter" -> this.enterCommand(p);
         case "leave" -> {
            if (!owns(p.getWorld())) {
               p.sendMessage(Component.text("You are not in the Pantheon."));
            } else {
               this.release(p);
               if (!this.leave(p)) {
                  p.sendMessage(Component.text("The way back is blocked for a moment. Try again."));
               }
            }
         }
         case "challenge" -> this.challenge(p);
         case "resetall" -> {
            // Owner 2026-11-06: "reset" - every online player fights the gods from Hel again.
            if (!dk.ondskabensherre.eventyr.admin.OwnerControl.owner(p)) { p.sendMessage(Component.text("Owner only.")); break; }
            int n = 0;
            for (Player o : Bukkit.getOnlinePlayers()) { o.getPersistentDataContainer().remove(PantheonProgress.CLEARED); n++; }
            p.sendMessage(Component.text("Pantheon progress reset for " + n + " online players. Start again at Hel.", NamedTextColor.GOLD));
         }
         case "road" -> this.road(p, a.length >= 3 ? a[2] : null);
         case "skip" -> {
            PantheonEntry entry = this.entries.get(p.getUniqueId());
            if (entry != null) {
               entry.skip();
            } else if (this.fight != null && owns(p.getWorld())) {
               this.fight.skip(p);
            } else if (this.zeus != null && owns(p.getWorld())) {
               this.zeus.skip(p);
            } else if (this.god != null && owns(p.getWorld())) {
               this.god.skip(p);
            } else {
               p.sendMessage(Component.text("Nothing to skip."));
            }
         }
         default -> this.info(p);
      }
   }

   void adminCommand(Player p, String[] a) {
      if (a.length == 2 && a[1].equals("tp")) {
         if (this.enter(p, false)) {
            p.sendMessage(Component.text("Hall of All Gods (admin). Gold gate Asgard, blue Olympus, amber Duat."));
         }
      } else if (a.length == 2 && a[1].equals("stop")) {
         this.stop();
         p.sendMessage(Component.text("Encounter stopped."));
      } else if (a.length == 3 && a[1].equals("entry") && a[2].equals("test")) {
         this.startEntry(p, false);
      } else if (a.length == 4 && a[1].equals("boss") && PantheonGod.find(a[2]) != null) {
         PantheonGod chosen = PantheonGod.find(a[2]);
         if (a[3].equals("stop")) {
            this.stop();
            p.sendMessage(Component.text("Encounter stopped."));
         } else if (a[3].equals("test")) {
            if (this.busy()) {
               p.sendMessage(Component.text("A god is already present (" + this.current().display + "). /pantheon stop first."));
            } else if (this.enter(p, chosen == PantheonGod.THOR)) {
               if (this.landAt(p, chosen)) {
                  this.startEncounter(p, chosen, true);
               }
            }
         }
      } else {
         p.sendMessage(Component.text("Admin: /pantheon tp | stop | entry test | boss <god> test|stop  (practice, no loot)"));
      }
   }

   void info(Player p) {
      List<Component> lines = new ArrayList<>();
      lines.add(Component.text("— The Pantheon —", NamedTextColor.LIGHT_PURPLE));
      if (!PantheonProgress.attuned(p)) {
         lines.add(Component.text("Not attuned. Defeat the Void Hydra for a Shard of the Sealed Gate, stand at the End fountain (center of the main End island) and right-click its bedrock with the shard, or hold it and use /pantheon enter.", NamedTextColor.GRAY));
      } else {
         Set<String> done = PantheonProgress.cleared(p);
         String ladder = java.util.Arrays.stream(PantheonGod.values())
            .map(g -> (done.contains(g.id()) ? "[x] " : "[ ] ") + g.display)
            .collect(Collectors.joining("  "));
         lines.add(Component.text("Attuned. Ladder: " + ladder, NamedTextColor.GOLD));
         PantheonGod next = PantheonProgress.next(p);
         lines.add(Component.text(next == null ? "Every god is cleared. Fight them again for godmetal and signatures." : "Next: " + next.display + "  (/pantheon road " + next.id() + ", then /pantheon challenge)", NamedTextColor.YELLOW));
      }

      PantheonGod now = this.current();
      if (now != null) {
         lines.add(Component.text("Awake now: " + now.display + " (fighting: " + this.fighterNames() + ")", NamedTextColor.RED));
      }

      lines.add(Component.text("/pantheon enter · leave · challenge · road <god|hall|forge> · journal · skip", NamedTextColor.DARK_AQUA));
      lines.forEach(p::sendMessage);
   }

   String fighterNames() {
      List<Player> list = this.fight != null ? this.fight.fighters() : (this.zeus != null ? this.zeus.fighters() : (this.god != null ? this.god.fighters() : List.of()));
      return list.isEmpty() ? "nobody in the arena" : list.stream().map(Player::getName).collect(Collectors.joining(", "));
   }

   void enterCommand(Player p) {
      if (owns(p.getWorld())) {
         p.sendMessage(Component.text("You are already in the Pantheon."));
      } else if (!PantheonEntry.atAltar(p) && !Eventyr.get().getConfig().getBoolean("pantheon.open_to_all", true)) {
         p.sendMessage(Component.text("Stand at the End fountain (within 20 blocks of the main End island's center) first."));
      } else {
         this.startEntry(p, true);
      }
   }

   /** Teleport to a god's arena landing (or the Hall) inside the Pantheon. Only unlocked gods. */
   void road(Player p, String target) {
      if (!owns(p.getWorld()) || this.world == null) {
         p.sendMessage(Component.text("The god-roads start in the Hall of All Gods. /pantheon enter at the End fountain."));
      } else if (p.getGameMode() == GameMode.SPECTATOR || this.entries.containsKey(p.getUniqueId())) {
         p.sendMessage(Component.text("Wait for the cinematic to end."));
      } else if (target == null) {
         p.sendMessage(Component.text("/pantheon road <" + String.join("|", PantheonGod.ids()) + "|hall|forge>"));
      } else if (target.equals("forge")) {
         org.bukkit.Location at = dk.ondskabensherre.eventyr.ascend.AscendForge.get() == null ? null : dk.ondskabensherre.eventyr.ascend.AscendForge.get().arrival();
         if (at == null) {
            p.sendMessage(Component.text("The Ascend Forge has not risen yet."));
         } else {
            this.release(p);
            p.setFallDistance(0.0F);
            p.teleport(at);
            p.sendMessage(Component.text("The Ascend Forge. Write your weapon in a book and offer it at the altar.", net.kyori.adventure.text.format.TextColor.color(0xFFF1B8)));
         }
      } else if (target.equals("hall")) {
         this.release(p);
         p.setFallDistance(0.0F);
         p.teleport(new Location(this.world, 0.5, 98.0, 12.5, 180.0F, 0.0F));
      } else {
         PantheonGod g = PantheonGod.find(target);
         if (g == null) {
            p.sendMessage(Component.text("No god by that name. /pantheon road <" + String.join("|", PantheonGod.ids()) + "|hall|forge>"));
         } else if (!PantheonProgress.unlocked(p, g) && !admin(p)) {
            p.sendMessage(Component.text(g.display + "'s road is sealed. Defeat " + PantheonProgress.next(p).display + " first."));
         } else {
            this.release(p);
            if (this.landAt(p, g)) {
               p.sendMessage(Component.text(g.display + "'s arena. /pantheon challenge wakes the god.", NamedTextColor.GOLD));
            }
         }
      }
   }

   /** Arena landing points: the same spots the reviewed test fights used. */
   Location landing(PantheonGod g) {
      return switch (g) {
         case THOR -> new Location(this.world, 0.5, 99.0, -387.0, 180.0F, 0.0F);
         case ZEUS -> new Location(this.world, 352.5, 133.0, -89.5, 180.0F, 0.0F);
         default -> {
            Location home = g.home(this.world);
            Location at = home.clone().add(12.0, 0.0, 18.0);
            at.setDirection(home.toVector().subtract(at.toVector()));
            yield at;
         }
      };
   }

   boolean landAt(Player p, PantheonGod g) {
      p.setFallDistance(0.0F);
      return p.teleport(this.landing(g));
   }

   void challenge(Player p) {
      if (!owns(p.getWorld())) {
         p.sendMessage(Component.text("Gods are challenged inside the Pantheon. /pantheon info"));
         return;
      }

      if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) {
         p.sendMessage(Component.text("Only a survival player can wake a god."));
         return;
      }

      PantheonGod g = this.arena(p);
      if (g == null) {
         p.sendMessage(Component.text("Stand in a god's arena first. /pantheon road <god>"));
      } else if (this.busy()) {
         PantheonGod now = this.current();
         p.sendMessage(Component.text(now.display + " is already awake (" + this.fighterNames() + "). Only one god wakes at a time; wait or join them.", NamedTextColor.RED));
      } else if (!PantheonProgress.unlocked(p, g)) {
         p.sendMessage(Component.text(g.display + " ignores you. Defeat " + PantheonProgress.next(p).display + " first.", NamedTextColor.GRAY));
      } else {
         this.startEncounter(p, g, false);
      }
   }

   /** Spawns the encounter for one god. practice=true is the admin review (no loot, no ladder). */
   void startEncounter(Player p, PantheonGod g, boolean practice) {
      boolean rigs = switch (g) {
         case ZEUS -> RigModule.exists("zeus") && RigModule.exists("storm_eagle");
         default -> RigModule.exists(g.id());
      };
      if (!rigs || RigModule.get() == null) {
         p.sendMessage(Component.text(g.display + "'s body is unavailable right now. Tell an admin."));
         return;
      }

      this.clearGuards();
      try {
         switch (g) {
            case THOR -> {
               this.fight = new ThorFight(this, g.home(this.world), practice);
               this.fight.spawn();
            }
            case ZEUS -> {
               this.zeus = new ZeusFight(this, g.home(this.world), practice);
               this.zeus.spawn();
            }
            default -> {
               this.god = new GodFight(this, g, practice);
               this.god.spawn();
            }
         }
      } catch (RuntimeException ex) {
         this.stop();
         throw ex;
      }

      if (!practice) {
         for (Player other : this.world.getPlayers()) {
            other.sendMessage(Component.text(p.getName() + " has woken " + g.display + ".", NamedTextColor.GOLD));
         }
      }
   }

   @EventHandler
   public <S extends CommandSourceStack> void tree(AsyncPlayerSendCommandsEvent<S> e) {
      if (visible(e.getPlayer()) && (e.isAsynchronous() || !e.hasFiredAsync())) {
         e.getCommandNode()
            .addChild(
               LiteralArgumentBuilder.literal("pantheon")
                  .executes(c -> 0)
                  .then(
                     (com.mojang.brigadier.builder.ArgumentBuilder) RequiredArgumentBuilder.argument("args", StringArgumentType.greedyString())
                        .suggests((c, b) -> b.buildFuture())
                        .executes(c -> 0)
                  )
                  .build()
            );
      }
   }

   @EventHandler
   public void complete(AsyncTabCompleteEvent e) {
      if (e.isCommand() && label(e.getBuffer())) {
         e.setHandled(true);
         if (!visible(e.getSender())) {
            e.setCompletions(List.of());
         } else {
            boolean admin = admin(e.getSender());
            String[] a = e.getBuffer().toLowerCase(Locale.ROOT).split("\\s+", -1);
            List<String> options;
            if (a.length == 2) {
               options = new ArrayList<>(PLAYER_COMMANDS);
               if (admin) {
                  options.addAll(ADMIN_COMMANDS);
               }
            } else if (a.length == 3 && (a[1].equals("journal") || a[1].equals("boss") && admin)) {
               options = PantheonGod.ids();
            } else if (a.length == 3 && a[1].equals("road")) {
               options = new ArrayList<>(PantheonGod.ids());
               options.add("hall");
               options.add("forge");
            } else if (a.length == 3 && a[1].equals("entry") && admin) {
               options = List.of("test");
            } else if (a.length == 4 && a[1].equals("boss") && admin && PantheonGod.ids().contains(a[2])) {
               options = List.of("test", "stop");
            } else {
               options = List.of();
            }

            e.setCompletions(options.stream().filter(s -> s.startsWith(a[a.length - 1])).toList());
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void travel(PlayerTeleportEvent e) {
      if (owns(e.getTo().getWorld()) && !owns(e.getFrom().getWorld()) && !allowed(e.getPlayer())) {
         e.setCancelled(true);
      }

      if (owns(e.getFrom().getWorld()) && e instanceof PlayerPortalEvent) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void changed(PlayerChangedWorldEvent e) {
      if (owns(e.getFrom()) && !owns(e.getPlayer().getWorld())) {
         this.release(e.getPlayer());
         e.getPlayer().getPersistentDataContainer().remove(RETURN);
         e.getPlayer().saveData();
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent e) {
      Player p = e.getPlayer();
      if (owns(p.getWorld()) || p.getPersistentDataContainer().has(RETURN) || p.getPersistentDataContainer().has(PantheonCamera.RECEIPT)) {
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.pantheon.PantheonModule").runTask(Eventyr.get(), () -> {
            if (p.isOnline()) {
               this.recover(p);
               this.leave(p);
            }
         });
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      Player p = e.getPlayer();
      this.closeEntry(p);
      if (owns(p.getWorld())) {
         // Only this player leaves; the encounter keeps running for the rest (it resets itself when the arena empties).
         this.release(p);
         this.leave(p);
      }
   }

   @EventHandler
   public void respawn(PlayerRespawnEvent e) {
      if (owns(e.getPlayer().getWorld())) {
         this.release(e.getPlayer());
         Location to = this.back(e.getPlayer());
         if (to != null) {
            e.setRespawnLocation(to);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void damage(EntityDamageEvent e) {
      if (owns(e.getEntity().getWorld())) {
         if (this.fight != null && e.getEntity() == this.fight.base) {
            this.fight.damage(e);
         } else if (this.zeus != null && e.getEntity() == this.zeus.base) {
            this.zeus.damage(e);
         } else if (this.god != null && this.god.owns(e.getEntity())) {
            this.god.damage(e);
         } else if (e instanceof EntityDamageByEntityEvent hit
            && hit.getDamager().getScoreboardTags().contains(PROP)
            && !Damage.isAbilityDamage()) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void died(EntityDeathEvent e) {
      if (e.getEntity().getScoreboardTags().contains(PROP)) {
         e.getDrops().clear();
         e.setDroppedExp(0);
      }
   }

   @EventHandler
   public void rememberedDeath(PlayerDeathEvent e) {
      // Hel's "Your Own Funeral" raises an echo of anyone who died in the last 30 minutes.
      e.getEntity().getPersistentDataContainer().set(RECENT_DEATH, PersistentDataType.LONG, System.currentTimeMillis());
      if (owns(e.getEntity().getWorld())) {
         e.getEntity().sendMessage(Component.text("You fall. You will wake where you entered; /pantheon enter at the End fountain brings you back.", NamedTextColor.GRAY));
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void sunPillar(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND
         && e.getAction() == Action.RIGHT_CLICK_BLOCK
         && this.god != null
         && this.god.interact(e.getPlayer(), e.getClickedBlock())) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void split(SlimeSplitEvent e) {
      if (e.getEntity().getScoreboardTags().contains(PROP)) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void spawn(CreatureSpawnEvent e) {
      if (owns(e.getLocation().getWorld()) && e.getSpawnReason() != SpawnReason.CUSTOM) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void loaded(EntitiesLoadEvent e) {
      if (owns(e.getWorld())) {
         for (Entity a : e.getEntities()) {
            if (a.getScoreboardTags().contains(PROP)) {
               a.remove();
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void unloaded(WorldUnloadEvent e) {
      if (owns(e.getWorld())) {
         this.stop();
         this.clearGuards();
         this.atmosphere.close();
         this.realmPolish.close();
         this.world = null;
      }
   }

   @EventHandler
   public void bucket(PlayerBucketEmptyEvent e) {
      if (owns(e.getPlayer().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void olympusGate(PlayerInteractEvent e) {
      Player p = e.getPlayer();
      if (owns(p.getWorld()) && allowed(p) && e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.RIGHT_CLICK_BLOCK) {
         Block block = e.getClickedBlock();
         if (block != null && !(Math.hypot(block.getX() - 72, block.getZ() + 23) > 13.0) && block.getY() >= 98 && block.getY() <= 126) {
            e.setCancelled(true);
            if (p.getGameMode() != GameMode.SPECTATOR) {
               boolean outbound = Math.hypot(p.getLocation().getX(), p.getLocation().getZ()) < 78.0;
               Location to = outbound ? new Location(this.world, 92.5, 97.0, -30.5, -108.0F, 0.0F) : new Location(this.world, 57.5, 98.0, -18.5, 72.0F, 0.0F);
               p.setFallDistance(0.0F);
               if (p.teleport(to)) {
                  p.playSound(to, Sound.BLOCK_BEACON_ACTIVATE, 1.0F, 1.3F);
                  p.sendMessage(Component.text("The sealed Olympus gate opens for the attuned."));
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void duatGate(PlayerInteractEvent e) {
      Player p = e.getPlayer();
      if (allowed(p) && owns(p.getWorld()) && e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
         Location at = e.getClickedBlock().getLocation();
         if (!(Math.hypot(at.getX() - 44.0, at.getZ() - 61.0) > 13.0) && !(at.getY() < 98.0) && !(at.getY() > 126.0)) {
            e.setCancelled(true);
            if (p.getGameMode() != GameMode.SPECTATOR) {
               p.setFallDistance(0.0F);
               p.teleport(PantheonGod.ANUBIS.home(this.world).add(0.0, 0.0, 25.0));
            }
         }
      }
   }

   /**
    * Starts the End-fountain entry cutscene. With spend=true a non-attuned player must hold a Shard of the Sealed
    * Gate in the main hand; one shard is consumed and the player is attuned for good. Admin tests never spend.
    */
   void startEntry(Player p, boolean spend) {
      if (this.entries.containsKey(p.getUniqueId())) {
         return;
      }

      if (!PantheonEntry.atAltar(p) && !Eventyr.get().getConfig().getBoolean("pantheon.open_to_all", true)) {
         p.sendMessage(Component.text("Stand at the End fountain (center of the main End island) first."));
         return;
      }

      if (!enabled() && !admin(p)) {
         p.sendMessage(Component.text("The gate is sealed for now."));
         return;
      }

      if (spend && !PantheonProgress.attuned(p) && !admin(p)) {
         ItemStack hand = p.getInventory().getItemInMainHand();
         if (!SHARD.equals(ItemModule.idOf(hand))) {
            p.sendMessage(Component.text("Hold a Shard of the Sealed Gate (Void Hydra drop) to open the gate the first time."));
            return;
         }

         hand.setAmount(hand.getAmount() - 1);
         p.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
         PantheonProgress.attune(p);
         p.sendMessage(Component.text("The shard dissolves into the seal. You are attuned: from now on /pantheon enter here opens the way.", NamedTextColor.LIGHT_PURPLE));
      } else if (!PantheonProgress.attuned(p) && admin(p)) {
         // Admin test entry needs the same access as players, without spending a shard.
         PantheonProgress.attune(p);
      }

      this.entries.put(p.getUniqueId(), new PantheonEntry(this, p));
   }

   /** Called by HydraModule when a shard is right-clicked. True when the ritual started. */
   public boolean ritual(Player p, Block block) {
      if (enabled() && !this.entries.containsKey(p.getUniqueId()) && block != null && block.getType() == Material.BEDROCK && PantheonEntry.atAltar(p)) {
         this.startEntry(p, true);
         return this.entries.containsKey(p.getUniqueId());
      } else {
         return false;
      }
   }

   @EventHandler
   public void portal(PortalCreateEvent e) {
      if (owns(e.getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void breakBlock(BlockBreakEvent e) {
      if (owns(e.getBlock().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void place(BlockPlaceEvent e) {
      if (owns(e.getBlock().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void explode(EntityExplodeEvent e) {
      if (owns(e.getLocation().getWorld())) {
         e.blockList().clear();
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void explode(BlockExplodeEvent e) {
      if (owns(e.getBlock().getWorld())) {
         e.blockList().clear();
         e.setCancelled(true);
      }
   }
}
