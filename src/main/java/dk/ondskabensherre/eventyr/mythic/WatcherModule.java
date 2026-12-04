package dk.ondskabensherre.eventyr.mythic;

import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.admin.OwnerControl;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.end.HydraModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.entity.EntityMoveEvent;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.boss.DragonBattle;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityKnockbackEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class WatcherModule implements Module, Listener {
   static WatcherModule instance;
   static final NamespacedKey NEXT = Keys.key("watcher_next");
   static final NamespacedKey LAST = Keys.key("watcher_last_challenge");
   static final long DAY_MS = 86400000L;
   final Map<UUID, WatcherModule.Session> sessions = new LinkedHashMap<>();
   final Map<UUID, Long> combat = new HashMap<>();
   private final Map<UUID, WatcherModule.Whisper> whispers = new HashMap<>();
   final WatcherRewards rewards = new WatcherRewards();
   private final WatcherWeapon weapon = new WatcherWeapon();
   private BukkitTask task;
   private long tick;

   static void log(String text) {
      Eventyr.get().getLogger().info("[Watcher] " + text);
   }

   public static boolean isProxy(Entity e) {
      if (instance != null) {
         for (WatcherModule.Session s : instance.sessions.values()) {
            if (s.fight != null && s.fight.owns(e)) {
               return true;
            }
         }
      }

      return false;
   }

   static double virtualHealth(LivingEntity e) {
      return isProxy(e) ? 50000.0 : 0.0;
   }

   public static boolean hidesHud(Player p) {
      WatcherModule.Session s = instance == null ? null : instance.sessions.get(p.getUniqueId());
      return s != null && s.fight != null && s.fight.hidesHud();
   }

   @Override
   public void enable() {
      instance = this;
      this.rewards.enable();
      this.weapon.enable();
      Bukkit.getPluginManager().registerEvents(this.rewards, Eventyr.get());
      Bukkit.getPluginManager().registerEvents(this.weapon, Eventyr.get());
      TitleModule.register("faced_the_watcher", "The Unblinking", "#ADB5BF", "Face the Watcher and win.");

      for (World w : Bukkit.getWorlds()) {
         for (Chunk c : w.getLoadedChunks()) {
            this.purge(c);
         }
      }

      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.WatcherModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
      MythicCrate.registerOptOut();
      CommandHub.register(
         Commands.literal("watcher")
            .requires(src -> allowed(src.getSender()))
            .then(
               Commands.argument("player", StringArgumentType.word())
                  .then(
                     Commands.literal("challenge")
                        .executes(cx -> this.target(((CommandSourceStack)cx.getSource()).getSender(), StringArgumentType.getString(cx, "player"), false))
                  )
                  .then(
                     Commands.literal("clear")
                        .executes(cx -> this.target(((CommandSourceStack)cx.getSource()).getSender(), StringArgumentType.getString(cx, "player"), true))
                  )
                  .then(
                     Commands.literal("force")
                        .executes(
                           cx -> {
                              String n = StringArgumentType.getString(cx, "player");
                              Player t = Bukkit.getPlayerExact(n);
                              if (t == null) {
                                 ((CommandSourceStack)cx.getSource()).getSender().sendMessage(Component.text("Choose an online player."));
                                 return 0;
                              } else {
                                 boolean ok = this.challenge(t, true, true);
                                 ((CommandSourceStack)cx.getSource())
                                    .getSender()
                                    .sendMessage(
                                       Component.text(ok ? "Forced challenge sent to " + n + "." : "Refused: the duel arena or request queue is busy.")
                                    );
                                 return ok ? 1 : 0;
                              }
                           }
                        )
                  )
            ),
         "Send or clear a private Watcher duel challenge"
      );
      log("duel director enabled; legacy stalking and forced-order queue retired");
   }

   private static boolean allowed(CommandSender sender) {
      return sender instanceof Player p ? OwnerControl.member(p, "access.watcher", List.of("gabbycph2018")) : true;
   }

   private int target(CommandSender sender, String name, boolean clear) {
      Player p = Bukkit.getPlayerExact(name);
      if (p == null) {
         sender.sendMessage(Component.text("Choose an online player."));
         return 0;
      } else {
         if (clear) {
            WatcherModule.Session s = this.sessions.get(p.getUniqueId());
            if (s != null) {
               s.close();
            }

            this.whispers.remove(p.getUniqueId());
            log("cleared " + p.getName());
         }

         boolean sent = clear || this.challenge(p, true);
         sender.sendMessage(
            Component.text(
               clear
                  ? "The Watcher forgets " + name + "."
                  : (sent ? "Challenge sent to " + name + "." : "Challenge refused: player or arena busy/unavailable. See [Watcher] log.")
            )
         );
         return sent ? 1 : 0;
      }
   }

   @Override
   public void disable() {
      if (this.task != null) {
         this.task.cancel();
      }

      this.reload();
      this.combat.clear();
      this.weapon.disable();
      this.rewards.disable();
      instance = null;
   }

   @Override
   public void reload() {
      for (WatcherModule.Session s : List.copyOf(this.sessions.values())) {
         s.close();
      }

      this.whispers.clear();
   }

   boolean safeToStart(Player p) {
      WorldBossModule bosses = WorldBossModule.get();
      if (p.isOnline()
         && !p.isDead()
         && p.getGameMode() == GameMode.SURVIVAL
         && !p.isInsideVehicle()
         && !p.isFlying()
         && !p.isGliding()
         && !MythicControl.disabled(p)
         && !ColosseumModule.inRun(p)
         && (bosses == null || !bosses.watcherBlocked())) {
         if (Bukkit.getCurrentTick() - this.combat.getOrDefault(p.getUniqueId(), -4611686018427387904L) < 200L) {
            return false;
         } else {
            DragonBattle battle = p.getWorld().getEnderDragonBattle();
            return battle != null
                  && battle.getEnderDragon() != null
                  && !battle.getEnderDragon().isDead()
                  && battle.getEnderDragon().getLocation().distanceSquared(p.getLocation()) <= 16384.0
               ? false
               : p.getWorld()
                  .getNearbyEntities(
                     p.getLocation(),
                     96.0,
                     48.0,
                     96.0,
                     e -> e instanceof LivingEntity
                        && (e.getPersistentDataContainer().has(BossModule.BOSS) || HydraModule.isPart(e) || e.getScoreboardTags().contains("eventyr_worldboss"))
                  )
                  .isEmpty();
         }
      } else {
         return false;
      }
   }

   boolean eligible(Player p, boolean natural) {
      if (!this.safeToStart(p) || DuelArena.owns(p.getLocation()) || MythicModule.duelSpectator(p)) {
         return false;
      } else if (!natural) {
         return true;
      } else if (Eventyr.get().getConfig().getBoolean("scary.watcher.enabled", true)
         && p.getWorld().getEnvironment() == Environment.NORMAL
         && WatcherRules.night(p.getWorld().getTime())) {
         long now = System.currentTimeMillis();
         long last = p.getPersistentDataContainer().getOrDefault(LAST, PersistentDataType.LONG, 0L);
         return now >= last + 86400000L && now >= p.getPersistentDataContainer().getOrDefault(NEXT, PersistentDataType.LONG, 0L)
            ? p.getWorld()
               .getPlayers()
               .stream()
               .noneMatch(
                  other -> !other.equals(p)
                     && !other.isDead()
                     && other.getGameMode() != GameMode.SPECTATOR
                     && other.getLocation().distanceSquared(p.getLocation()) < 1024.0
               )
            : false;
      } else {
         return false;
      }
   }

   boolean challenge(Player p, boolean admin) {
      return this.challenge(p, admin, false);
   }

   boolean challenge(Player p, boolean admin, boolean force) {
      List<String> targetNames = Eventyr.get().getConfig().getStringList("scary.watcher.targets");
      if (!targetNames.isEmpty() && !OwnerControl.member(p, "scary.watcher.targets", List.of())) {
         return false;
      } else {
         Duel duel = MythicModule.watcherDuels();
         if (duel == null || this.sessions.containsKey(p.getUniqueId()) || !force && !this.eligible(p, !admin)) {
            if (admin) {
               log("challenge refused for " + p.getName() + ": eligibility or active session");
            }

            return false;
         } else {
            List<? extends Player> others = Bukkit.getOnlinePlayers().stream().filter(o -> !o.equals(p)).toList();
            Player borrowed = others.isEmpty() ? null : others.get(ThreadLocalRandom.current().nextInt(others.size()));
            String[] names = new String[]{"OakWanderer", "MossyBoots", "RiverRook", "BirchKnight", "CopperFinch", "SilentMaple"};
            WatcherModule.Session s = new WatcherModule.Session(
               p,
               duel,
               borrowed == null ? names[ThreadLocalRandom.current().nextInt(names.length)] : borrowed.getName(),
               borrowed == null ? null : ResolvableProfile.resolvableProfile(borrowed.getPlayerProfile())
            );
            s.forced = force;
            if (!duel.offerWatcher(p, s)) {
               if (admin) {
                  log("challenge refused for " + p.getName() + ": duel arena/request busy");
               }

               return false;
            } else {
               this.sessions.put(p.getUniqueId(), s);
               this.whispers.remove(p.getUniqueId());
               p.getPersistentDataContainer().set(LAST, PersistentDataType.LONG, System.currentTimeMillis());
               p.saveData();
               log("challenge sent to " + p.getName() + " as " + s.name + (admin ? " (admin night/daily/chance override)" : ""));
               return true;
            }
         }
      }
   }

   private void tick() {
      this.tick++;

      for (WatcherModule.Session s : List.copyOf(this.sessions.values())) {
         try {
            s.tick();
         } catch (RuntimeException var4) {
            log("session failure for " + s.p.getName() + ": " + var4);
            s.close();
         }
      }

      if (this.tick % 20L == 0L) {
         this.rewards.scan();
         this.whispers
            .entrySet()
            .removeIf(
               entry -> {
                  Player px = Bukkit.getPlayer(entry.getKey());
                  WatcherModule.Whisper w = entry.getValue();
                  if (px == null
                     || !px.getWorld().getUID().equals(w.world)
                     || px.getWorld().getFullTime() / 24000L != w.night
                     || !WatcherRules.night(px.getWorld().getTime())) {
                     return true;
                  } else if (this.tick < w.due) {
                     return false;
                  } else {
                     Duel duel = MythicModule.watcherDuels();
                     if (this.safeToStart(px) && duel != null && duel.watcherAvailable(px)) {
                        px.playSound(px.getLocation().clone().add(0.0, 0.0, -2.0), Sound.ENTITY_ENDERMAN_STARE, 0.18F, 0.5F);
                        px.sendMessage(Component.text(px.getName() + "...", NamedTextColor.DARK_GRAY));
                        log("whispered name to " + px.getName());
                        return true;
                     } else {
                        return false;
                     }
                  }
               }
            );
      }

      if (this.tick % 4L == 0L) {
         this.weapon.tick();
      }

      if (this.tick % Math.max(200L, Eventyr.get().getConfig().getInt("scary.watcher.check_seconds", 60) * 20L) == 0L) {
         for (Player p : Bukkit.getOnlinePlayers()) {
            if (this.eligible(p, true)
               && ThreadLocalRandom.current().nextDouble() < Math.max(0.0, Math.min(1.0, Eventyr.get().getConfig().getDouble("scary.watcher.chance", 0.35)))) {
               this.challenge(p, false);
            }
         }
      }
   }

   static boolean loaded(Location at) {
      return at != null && at.getWorld() != null && at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4);
   }

   static double horizontal(Location a, Location b) {
      return Math.pow(a.getX() - b.getX(), 2.0) + Math.pow(a.getZ() - b.getZ(), 2.0);
   }

   Location floor(Location near, int vertical) {
      if (!loaded(near)) {
         return null;
      } else {
         for (int offset = 0; offset <= vertical; offset++) {
            for (int sign : new int[]{-1, 1}) {
               Location at = new Location(
                  near.getWorld(), near.getBlockX() + 0.5, near.getBlockY() + offset * sign, near.getBlockZ() + 0.5, near.getYaw(), 0.0F
               );
               if (DuelArena.contains(at, false) && at.clone().add(0.0, -1.0, 0.0).getBlock().getType().isSolid()) {
                  boolean clear = true;

                  for (int h = 0; h < 4; h++) {
                     if (!at.clone().add(0.0, h, 0.0).getBlock().isPassable() || at.clone().add(0.0, h, 0.0).getBlock().isLiquid()) {
                        clear = false;
                     }
                  }

                  if (clear) {
                     return at;
                  }
               }
            }
         }

         return null;
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void combat(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p) {
         this.combat.put(p.getUniqueId(), (long)Bukkit.getCurrentTick());
      }

      if (e.getDamageSource().getCausingEntity() instanceof Player p) {
         this.combat.put(p.getUniqueId(), (long)Bukkit.getCurrentTick());
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      this.depart(e.getPlayer());
      this.whispers.remove(e.getPlayer().getUniqueId());
      this.combat.remove(e.getPlayer().getUniqueId());
      this.weapon.depart(e.getPlayer());
   }

   @EventHandler
   public void death(PlayerDeathEvent e) {
      this.depart(e.getPlayer());
      this.weapon.depart(e.getPlayer());
   }

   @EventHandler
   public void world(PlayerChangedWorldEvent e) {
      WatcherModule.Session s = this.sessions.get(e.getPlayer().getUniqueId());
      if (s != null && !s.started && !DuelArena.owns(e.getPlayer().getLocation())) {
         s.close();
      }

      this.weapon.depart(e.getPlayer());
   }

   private void depart(Player p) {
      WatcherModule.Session s = this.sessions.get(p.getUniqueId());
      if (s != null) {
         s.close();
      }
   }

   private void purge(Chunk c) {
      for (Entity e : c.getEntities()) {
         if (e.getScoreboardTags().contains("eventyr_watcher")) {
            e.remove();
         }
      }
   }

   @EventHandler
   public void loadEntities(EntitiesLoadEvent e) {
      for (Entity entity : e.getEntities()) {
         if (entity.getScoreboardTags().contains("eventyr_watcher")) {
            entity.remove();
         }
      }
   }

   @EventHandler
   public void unload(ChunkUnloadEvent e) {
      for (WatcherModule.Session s : List.copyOf(this.sessions.values())) {
         if (s.started
            && !DuelArena.owns(s.at)
            && s.at.getWorld().equals(e.getWorld())
            && Math.abs((s.at.getBlockX() >> 4) - e.getChunk().getX()) <= 3
            && Math.abs((s.at.getBlockZ() >> 4) - e.getChunk().getZ()) <= 3) {
            s.close();
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void damage(EntityDamageEvent e) {
      for (WatcherModule.Session s : List.copyOf(this.sessions.values())) {
         if (s.fight != null && s.fight.damage(e)) {
            return;
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void isolation(EntityDamageEvent e) {
      for (WatcherModule.Session s : List.copyOf(this.sessions.values())) {
         if (s.fight != null && s.fight.isolated(e)) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void spawn(CreatureSpawnEvent e) {
      if (DuelArena.owns(e.getLocation()) && !e.getEntity().getScoreboardTags().contains("eventyr_watcher")) {
         for (WatcherModule.Session s : this.sessions.values()) {
            if (s.started) {
               e.setCancelled(true);
               return;
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void interact(PlayerInteractEntityEvent e) {
      if (e.getRightClicked().getScoreboardTags().contains("eventyr_watcher")) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void proxyTeleport(EntityTeleportEvent e) {
      if (isProxy(e.getEntity()) && !DuelArena.contains(e.getTo(), false)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void proxyMove(EntityMoveEvent e) {
      if (isProxy(e.getEntity()) && !DuelArena.contains(e.getTo(), false)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void knock(EntityKnockbackEvent e) {
      if (isProxy(e.getEntity())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void combust(EntityCombustEvent e) {
      if (e.getEntity().getScoreboardTags().contains("eventyr_watcher")) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void removed(EntityDeathEvent e) {
      if (e.getEntity().getScoreboardTags().contains("eventyr_watcher")) {
         e.getDrops().clear();
         e.setDroppedExp(0);
      }
   }

   final class Session {
      final Player p;
      final Duel duel;
      final String name;
      final ResolvableProfile profile;
      WatcherBody body;
      WatcherFight fight;
      Location at;
      Mannequin disguise;
      boolean closed;
      boolean started;
      boolean forced;
      int age;

      Session(Player p, Duel duel, String name, ResolvableProfile profile) {
         Objects.requireNonNull(WatcherModule.this);
         super();
         this.p = p;
         this.duel = duel;
         this.name = name;
         this.profile = profile;
      }

      void start(Location location) {
         this.started = true;
         this.at = location.clone();
         this.disguise = this.at.getWorld().spawn(this.at, Mannequin.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.addScoreboardTag("eventyr_watcher");
            e.setImmovable(true);
            e.setGravity(false);
            e.setInvulnerable(true);
            e.setSilent(true);
            if (this.profile != null) {
               e.setProfile(this.profile);
            }

            e.customName(Component.text(this.name));
            e.setCustomNameVisible(true);
            e.setDescription(Component.empty());
         });
         this.p.showEntity(Eventyr.get(), this.disguise);
         WatcherModule.log("countdown for " + this.p.getName() + "; private disguise " + this.name);
      }

      void tick() {
         if (!this.closed && this.started) {
            this.age++;
            if (this.age >= 120) {
               if (this.age < 140) {
                  if (this.body == null) {
                     this.body = new WatcherBody(this.p, this.at);
                     this.body.show(this.p, false);
                     WatcherModule.log("disguise peeling for " + this.p.getName());
                  }

                  int visible = (this.age - 120) / 2;

                  for (int i = 0; i < this.body.parts.size(); i++) {
                     if (i <= visible) {
                        this.p.showEntity(Eventyr.get(), this.body.parts.get(i));
                     }
                  }

                  this.p.spawnParticle(Particle.LARGE_SMOKE, this.at.clone().add(0.0, 1.4, 0.0), 5, 0.3, 0.8, 0.3, 0.01);
                  if (this.age % 4 == 0 && this.disguise != null) {
                     if (this.age % 8 == 0) {
                        this.p.showEntity(Eventyr.get(), this.disguise);
                     } else {
                        this.p.hideEntity(Eventyr.get(), this.disguise);
                     }
                  }
               } else {
                  if (this.fight == null) {
                     if (this.disguise != null) {
                        this.disguise.remove();
                     }

                     this.disguise = null;
                     this.body.show(this.p, true);
                     this.fight = new WatcherFight(this);
                     WatcherModule.log("revealed; fight started for " + this.p.getName() + ", HP 50000, no deadline");
                  }

                  if (this.duel.watcherFighting(this)) {
                     this.fight.tick();
                  }
               }
            }
         }
      }

      void rejected(String why) {
         if (!this.closed) {
            WatcherModule.log(why + " challenge for " + this.p.getName());
            this.ended();
            if (WatcherRules.night(this.p.getWorld().getTime())) {
               WatcherModule.this.whispers
                  .put(
                     this.p.getUniqueId(),
                     new WatcherModule.Whisper(
                        this.p.getWorld().getUID(),
                        this.p.getWorld().getFullTime() / 24000L,
                        WatcherModule.this.tick + 600L + ThreadLocalRandom.current().nextInt(1200)
                     )
                  );
            }
         }
      }

      void ended() {
         if (!this.closed) {
            this.closed = true;
            WatcherModule.this.sessions.remove(this.p.getUniqueId(), this);
            if (this.disguise != null) {
               this.disguise.remove();
            }

            this.disguise = null;
            if (this.body != null) {
               this.body.close();
            }

            this.body = null;
            if (this.fight != null) {
               this.fight.close();
            }

            WatcherModule.log("cleaned encounter for " + this.p.getName());
         }
      }

      void close() {
         if (!this.closed) {
            this.duel.clearWatcher(this);
            this.ended();
         }
      }
   }

   private record Whisper(UUID world, long night, long due) {
   }
}
