package dk.ondskabensherre.eventyr.mole;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.train.TrainModule;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.ReturnTickets;
import dk.ondskabensherre.eventyr.util.Travel;
import dk.ondskabensherre.eventyr.waystone.WaystoneModule;
import io.papermc.paper.command.brigadier.Commands;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class MoleModule implements Module, Listener {
   private static boolean drilling;
   public static final String ITEM = "magma_mole";
   private static final NamespacedKey RECOVERY = Keys.key("mole_recovery");
   private final Map<String, MoleModule.Stop> stops = new LinkedHashMap<>();
   private final Map<String, MoleModel> idle = new HashMap<>();
   private final Map<UUID, MoleRide> rides = new LinkedHashMap<>();
   private final Map<String, List<BorePath.Cell>> routes = new LinkedHashMap<>();
   private final Map<String, Integer> tickets = new HashMap<>();
   private final Set<String> foreign = new HashSet<>();
   private Path file;
   private BukkitTask task;
   private boolean enabled;
   private int ticks;
   private int rotation;
   long terrainRevision;
   private int surveyReads;
   private long surveyTick = -1L;

   public static boolean drilling() {
      return drilling;
   }

   static void permission(BlockBreakEvent event) {
      drilling = true;

      try {
         Bukkit.getPluginManager().callEvent(event);
      } finally {
         drilling = false;
      }
   }

   boolean surveyRead() {
      long tick = Bukkit.getCurrentTick();
      if (tick != this.surveyTick) {
         this.surveyTick = tick;
         this.surveyReads = 0;
      }

      return ++this.surveyReads <= 2048;
   }

   boolean nearStation(World world, BorePath.Cell c) {
      return this.nearStation(world, c, null);
   }

   boolean nearStation(World world, BorePath.Cell c, MoleModule.Stop ignore) {
      for (MoleModule.Stop s : this.stops.values()) {
         if (s.world().equals(world.getName()) && (ignore == null || !s.id().equals(ignore.id()))) {
            int x = Math.max(0, Math.abs(c.x() - s.x()) - 4);
            int z = Math.max(0, Math.abs(c.z() - s.z()) - 4);
            int y = Math.max(0, Math.abs(c.y() - s.y()) - 4);
            if (x * x + y * y + z * z <= 100) {
               return true;
            }
         }
      }

      return false;
   }

   public static MoleModule get() {
      return Eventyr.get().module(MoleModule.class);
   }

   boolean running() {
      return this.enabled && Eventyr.get().isEnabled();
   }

   @Override
   public void enable() {
      this.file = Eventyr.get().getDataPath().resolve("magma-mole.yml");
      this.load();
      this.enabled = true;

      for (World w : Bukkit.getWorlds()) {
         if (w.getEnvironment() == Environment.NETHER) {
            for (Entity e : w.getEntities()) {
               if (e.getScoreboardTags().contains("eventyr_magma_mole")) {
                  e.remove();
               }
            }
         }
      }

      for (Player p : Bukkit.getOnlinePlayers()) {
         this.recover(p);
      }

      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mole.MoleModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
      this.register();
   }

   @Override
   public void disable() {
      this.enabled = false;
      if (this.task != null) {
         this.task.cancel();
      }

      for (MoleRide r : this.rides.values()) {
         r.close("The Magma Mole stopped for maintenance.");
      }

      this.rides.clear();
      this.idle.values().forEach(MoleModel::remove);
      this.idle.clear();
   }

   private void load() {
      YamlConfiguration yaml = YamlConfiguration.loadConfiguration(this.file.toFile());
      ConfigurationSection sec = yaml.getConfigurationSection("stations");
      if (sec != null) {
         for (String id : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(id);
            this.stops.put(id, new MoleModule.Stop(id, s.getString("name"), s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z")));
         }
      }

      sec = yaml.getConfigurationSection("routes");
      if (sec != null) {
         for (String id : sec.getKeys(false)) {
            List<BorePath.Cell> path = new ArrayList<>();

            try {
               for (String row : sec.getStringList(id)) {
                  String[] xyz = row.split(",");
                  path.add(new BorePath.Cell(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])));
               }

               this.routes.put(id, path);
            } catch (RuntimeException var9) {
               Eventyr.get().getLogger().warning("Invalid Mole route " + id);
            }
         }
      }
   }

   private boolean save() {
      YamlConfiguration yaml = new YamlConfiguration();

      for (MoleModule.Stop s : this.stops.values()) {
         String k = "stations." + s.id() + ".";
         yaml.set(k + "name", s.name());
         yaml.set(k + "world", s.world());
         yaml.set(k + "x", s.x());
         yaml.set(k + "y", s.y());
         yaml.set(k + "z", s.z());
      }

      for (Entry<String, List<BorePath.Cell>> e : this.routes.entrySet()) {
         yaml.set("routes." + e.getKey(), e.getValue().stream().map(c -> c.x() + "," + c.y() + "," + c.z()).toList());
      }

      try {
         Path tmp = this.file.resolveSibling("magma-mole.yml.tmp");
         Files.writeString(tmp, yaml.saveToString());
         Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         return true;
      } catch (Exception var5) {
         Eventyr.get().getLogger().log(Level.SEVERE, "Cannot persist Magma Mole stations/routes", (Throwable)var5);
         return false;
      }
   }

   String saveRoute(List<BorePath.Cell> path) {
      String id = UUID.randomUUID().toString();
      this.routes.put(id, List.copyOf(path));
      if (!this.save()) {
         this.routes.remove(id);
         return "";
      } else {
         return id;
      }
   }

   private void tick() {
      this.ticks++;
      int[] blocks = new int[]{128};
      long deadline = System.nanoTime() + 6000000L;
      List<MoleRide> active = new ArrayList<>(this.rides.values());
      if (!active.isEmpty()) {
         Collections.rotate(active, this.rotation++ % active.size());
      }

      for (MoleRide r : active) {
         if (System.nanoTime() >= deadline) {
            break;
         }

         try {
            if (!r.tick(blocks, deadline)) {
               this.rides.remove(r.player.getUniqueId());
            }
         } catch (RuntimeException var9) {
            Eventyr.get().getLogger().log(Level.WARNING, "Magma Mole stopped safely", (Throwable)var9);
            r.close("The Mole stopped safely. Keep your ticket.");
            this.rides.remove(r.player.getUniqueId());
         }
      }

      if (this.ticks % 2 == 0) {
         for (Entry<String, MoleModel> entry : this.idle.entrySet()) {
            if (System.nanoTime() >= deadline) {
               break;
            }

            MoleModule.Stop stop = this.stops.get(entry.getKey());
            Location at = stop == null ? null : stop.location();
            if (at != null) {
               entry.getValue().pose(at, 0.0);
            }
         }
      }

      if (this.ticks % 40 == 0) {
         for (Entry<String, MoleModel> e : new ArrayList<>(this.idle.entrySet())) {
            MoleModule.Stop s = this.stops.get(e.getKey());
            Location at = s == null ? null : s.location();
            if (at == null || !e.getValue().valid() || !this.nearPlayer(at) || this.activeOrigin(s)) {
               e.getValue().remove();
               this.idle.remove(e.getKey());
            }
         }

         for (MoleModule.Stop s : this.stops.values()) {
            Location at = s.location();
            if (this.idle.size() >= 8) {
               break;
            }

            if (at != null
               && at.getWorld().isChunkLoaded(s.x() >> 4, s.z() >> 4)
               && this.nearPlayer(at)
               && !this.idle.containsKey(s.id())
               && !this.activeOrigin(s)) {
               this.idle.put(s.id(), new MoleModel(at));
            }
         }
      }
   }

   private boolean activeOrigin(MoleModule.Stop s) {
      return this.rides.values().stream().anyMatch(r -> r.origin.id().equals(s.id()));
   }

   private boolean nearPlayer(Location at) {
      return at.getWorld().getPlayers().stream().anyMatch(p -> p.getLocation().distanceSquared(at) < 2304.0);
   }

   String blocked(Player p, boolean seated) {
      if (p.getWorld().getEnvironment() != Environment.NETHER) {
         return "The Magma Mole only travels in the Nether.";
      } else if (!p.isDead() && p.isOnline()) {
         TrainModule train = TrainModule.get();
         return train == null ? "Travel controls are unavailable." : train.travelBlock(p, seated);
      } else {
         return "You cannot board now.";
      }
   }

   private MoleModule.Stop nearby(Player p) {
      return this.stops
         .values()
         .stream()
         .filter(s -> s.world().equals(p.getWorld().getName()) && s.location().distanceSquared(p.getLocation()) <= 36.0)
         .findFirst()
         .orElse(null);
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void place(PlayerInteractEvent e) {
      if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getHand() == EquipmentSlot.HAND && "magma_mole".equals(ItemModule.idOf(e.getItem()))) {
         e.setCancelled(true);
         Player p = e.getPlayer();
         if (!Input.skip(p)) {
            Input.claim(p);
            String why = this.blocked(p, false);
            if (why != null) {
               say(p, why);
            } else if (this.stops.size() >= 64) {
               say(p, "There are already 64 Mole stations. Ask an admin to remove an unused one.");
            } else {
               Location at = e.getClickedBlock().getRelative(e.getBlockFace()).getLocation();
               if (at.getBlockY() >= 6 && at.getBlockY() <= 118) {
                  for (int x = -2; x <= 2; x++) {
                     for (int z = -2; z <= 2; z++) {
                        for (int y = 0; y < 4; y++) {
                           Block b = at.clone().add(x, y, z).getBlock();
                           if (!b.getType().isAir() || !Travel.canBuild(p, b, e.getClickedBlock())) {
                              say(p, "A Mole station needs a clear, unprotected 5 x 5 area, four blocks high.");
                              return;
                           }
                        }
                     }
                  }

                  for (int x = -1; x <= 1; x++) {
                     for (int z = -1; z <= 1; z++) {
                        if (!at.clone().add(x, -1.0, z).getBlock().getType().isSolid()) {
                           say(p, "Build a solid 3 x 3 station floor first.");
                           return;
                        }
                     }
                  }

                  if (this.stops.values().stream().anyMatch(sx -> sx.world().equals(p.getWorld().getName()) && sx.location().distanceSquared(at) < 100.0)) {
                     say(p, "Another Mole station is too close.");
                  } else {
                     String id = UUID.randomUUID().toString();
                     MoleModule.Stop s = new MoleModule.Stop(
                        id, "Mole Station " + (this.stops.size() + 1), p.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ()
                     );
                     this.stops.put(id, s);
                     if (!this.save()) {
                        this.stops.remove(id);
                        say(p, "Could not save the station. Your Mole item is safe.");
                     } else {
                        this.terrainRevision++;
                        e.getItem().subtract(1);
                        this.idle.put(id, new MoleModel(s.location()));
                        this.prompt(p, s);
                     }
                  }
               } else {
                  say(p, "Place the Mole below the Nether roof and above bedrock.");
               }
            }
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void board(PlayerInteractEntityEvent e) {
      if (e.getHand() == EquipmentSlot.HAND) {
         for (Entry<String, MoleModel> entry : this.idle.entrySet()) {
            if (entry.getValue().owns(e.getRightClicked())) {
               e.setCancelled(true);
               if (Input.skip(e.getPlayer())) {
                  return;
               }

               Input.claim(e.getPlayer());
               this.prompt(e.getPlayer(), this.stops.get(entry.getKey()));
               return;
            }
         }
      }
   }

   private void prompt(Player p, MoleModule.Stop s) {
      say(p, s.name() + ": choose /mole go X Y Z, or click a known Nether waystone below.");
      WaystoneModule waystones = Eventyr.get().module(WaystoneModule.class);
      if (waystones != null) {
         for (Entry<String, Location> e : waystones.netherDestinations(p).entrySet()) {
            p.sendMessage(Component.text("[" + e.getKey() + "]", NamedTextColor.GOLD).clickEvent(ClickEvent.runCommand("/mole waystone " + e.getKey())));
         }
      }
   }

   private void register() {
      CommandHub.register(
         Commands.literal("mole")
            .executes(c -> {
               if (c.getSource().getSender() instanceof Player p) {
                  MoleModule.Stop s = this.nearby(p);
                  if (s == null) {
                     say(p, "Place a crafted Magma Mole in the Nether, then right-click its hatch.");
                  } else {
                     this.prompt(p, s);
                  }
               }

               return 1;
            })
            .then(
               Commands.literal("go")
                  .then(
                     Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                        .then(
                           Commands.argument("y", IntegerArgumentType.integer(6, 118))
                              .then(
                                 Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                    .executes(
                                       c -> {
                                          if (c.getSource().getSender() instanceof Player p) {
                                             this.book(
                                                p,
                                                new BorePath.Cell(
                                                   IntegerArgumentType.getInteger(c, "x"),
                                                   IntegerArgumentType.getInteger(c, "y"),
                                                   IntegerArgumentType.getInteger(c, "z")
                                                ),
                                                null
                                             );
                                          }

                                          return 1;
                                       }
                                    )
                              )
                        )
                  )
            )
            .then(Commands.literal("waystone").then(Commands.argument("id", StringArgumentType.greedyString()).suggests((c, b) -> {
               if (c.getSource().getSender() instanceof Player p) {
                  Eventyr.get().module(WaystoneModule.class).netherDestinations(p).keySet().forEach(b::suggest);
               }

               return b.buildFuture();
            }).executes(c -> {
               if (c.getSource().getSender() instanceof Player p) {
                  Location loc = Eventyr.get().module(WaystoneModule.class).netherDestinations(p).get(StringArgumentType.getString(c, "id"));
                  if (loc == null) {
                     say(p, "That Nether waystone is not unlocked or shared with you.");
                  } else {
                     this.book(p, MoleRide.cell(loc), null);
                  }
               }

               return 1;
            })))
            .then(Commands.literal("cancel").executes(c -> {
               if (c.getSource().getSender() instanceof Player p) {
                  MoleRide r = this.rides.remove(p.getUniqueId());
                  if (r != null) {
                     r.close("Mole ride cancelled. Keep your return ticket.");
                  }
               }

               return 1;
            }))
            .then(Commands.literal("remove").requires(c -> c.getSender().hasPermission("eventyr.admin")).executes(c -> {
               if (c.getSource().getSender() instanceof Player p) {
                  MoleModule.Stop s = this.nearby(p);
                  if (s != null && !this.activeOrigin(s)) {
                     this.stops.remove(s.id());
                     if (this.save()) {
                        MoleModel m = this.idle.remove(s.id());
                        if (m != null) {
                           m.remove();
                        }

                        say(p, "Mole station removed.");
                     } else {
                        this.stops.put(s.id(), s);
                     }
                  }
               }

               return 1;
            })),
         "Magma Mole: go X Y Z, waystone <known name>, cancel"
      );
   }

   private void book(Player p, BorePath.Cell goal, ReturnTickets.Ticket ticket) {
      String why = this.blocked(p, false);
      MoleModule.Stop origin = ticket == null
         ? this.nearby(p)
         : new MoleModule.Stop(
            "return-" + ticket.id(), ticket.name(), ticket.world(), p.getLocation().getBlockX(), p.getLocation().getBlockY(), p.getLocation().getBlockZ()
         );
      if (why == null && origin == null) {
         why = "Stand within six blocks of a Mole station first.";
      }

      if (why == null && this.rides.containsKey(p.getUniqueId())) {
         why = "Your Mole is already booked.";
      }

      if (why == null && this.rides.size() >= 4) {
         why = "All four Moles are busy. Try shortly.";
      }

      if (why == null && (goal.y() < 6 || goal.y() > 118 || !p.getWorld().getWorldBorder().isInside(new Location(p.getWorld(), goal.x(), goal.y(), goal.z())))) {
         why = "That destination is outside safe Nether travel bounds.";
      }

      int distance = MoleRide.cell(p.getLocation()).distance(goal);
      if (why == null && ticket == null && distance < 4) {
         why = "Choose a destination at least four tunnel blocks away.";
      }

      if (why != null) {
         say(p, why);
      } else if (ticket != null && !ReturnTickets.get().reserve(ticket)) {
         say(p, "That ticket is already calling a Mole.");
      } else {
         Set<BorePath.Cell> prefer = new HashSet<>(ticket == null ? List.of() : this.routes.getOrDefault(ticket.route(), List.of()));
         MoleRide ride = new MoleRide(this, p, origin, goal, ticket, prefer);
         this.rides.put(p.getUniqueId(), ride);
         MoleModel parked = this.idle.remove(origin.id());
         if (parked != null) {
            parked.remove();
         }

         say(p, "The Magma Mole is plotting your tunnel. Stay here; /mole cancel cancels the trip.");
      }
   }

   @EventHandler(
      priority = EventPriority.LOW
   )
   public void returnTicket(PlayerInteractEvent e) {
      if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
         ReturnTickets.Ticket ticket = ReturnTickets.get().find(e.getItem());
         if (ticket != null && "mole".equals(ticket.mode())) {
            e.setCancelled(true);
            Player p = e.getPlayer();
            if (!Input.skip(p)) {
               Input.claim(p);
               if (!p.getWorld().getName().equals(ticket.world())) {
                  say(p, "This Mole ticket belongs to another Nether world.");
               } else {
                  Location destination = ticket.location();
                  if (destination == null) {
                     say(p, "The origin Nether world is unavailable. Keep your ticket.");
                  } else {
                     this.book(p, MoleRide.cell(destination), ticket);
                  }
               }
            }
         }
      }
   }

   static void say(Player p, String message) {
      p.sendMessage(Component.text(message, NamedTextColor.GOLD));
   }

   void ticket(World w, int x, int z) {
      String k = w.getName() + ":" + x + ":" + z;
      int n = this.tickets.getOrDefault(k, 0);
      if (n == 0) {
         if (w.getChunkAt(x, z).getPluginChunkTickets().contains(Eventyr.get())) {
            this.foreign.add(k);
         } else {
            w.addPluginChunkTicket(x, z, Eventyr.get());
         }
      }

      this.tickets.put(k, n + 1);
   }

   void unticket(World w, int x, int z) {
      String k = w.getName() + ":" + x + ":" + z;
      Integer n = this.tickets.get(k);
      if (n != null) {
         if (n > 1) {
            this.tickets.put(k, n - 1);
         } else {
            this.tickets.remove(k);
            if (!this.foreign.remove(k)) {
               w.removePluginChunkTicket(x, z, Eventyr.get());
            }
         }
      }
   }

   void saveRecovery(Player p, Location at) {
      p.getPersistentDataContainer().set(RECOVERY, PersistentDataType.STRING, at.getWorld().getName() + "," + at.getX() + "," + at.getY() + "," + at.getZ());
   }

   void clearRecovery(Player p) {
      p.getPersistentDataContainer().remove(RECOVERY);
   }

   private void recover(Player p) {
      String raw = p.getPersistentDataContainer().get(RECOVERY, PersistentDataType.STRING);
      if (raw != null && !p.isDead()) {
         try {
            String[] a = raw.split(",");
            World w = Bukkit.getWorld(a[0]);
            if (w == null) {
               return;
            }

            Location at = new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]));
            w.getChunkAtAsync(at).thenAccept(c -> {
               if (this.running()) {
                  dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mole.MoleModule").runTask(Eventyr.get(), () -> {
                     if (p.isOnline() && !p.isDead() && Travel.teleport(p, at)) {
                        this.clearRecovery(p);
                     }
                  });
               }
            });
         } catch (RuntimeException var6) {
            Eventyr.get().getLogger().warning("Invalid Mole recovery for " + p.getUniqueId());
         }
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent e) {
      this.recover(e.getPlayer());
   }

   @EventHandler
   public void respawn(PlayerRespawnEvent e) {
      dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mole.MoleModule").runTask(Eventyr.get(), () -> this.recover(e.getPlayer()));
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      MoleRide r = this.rides.remove(e.getPlayer().getUniqueId());
      if (r != null) {
         r.close(null);
      }
   }

   @EventHandler
   public void death(PlayerDeathEvent e) {
      MoleRide r = this.rides.remove(e.getPlayer().getUniqueId());
      if (r != null) {
         r.close(null);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void dismount(EntityDismountEvent e) {
      if (e.getEntity() instanceof Player p) {
         MoleRide r = this.rides.get(p.getUniqueId());
         if (r != null && r.aboard() && !r.ejecting && e.isCancellable() && !p.isSneaking()) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void vehicleDamage(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p) {
         MoleRide r = this.rides.get(p.getUniqueId());
         if (r != null
            && r.aboard()
            && (
               e.getCause() == DamageCause.SUFFOCATION
                  || e.getCause() == DamageCause.LAVA
                  || e.getCause() == DamageCause.FIRE
                  || e.getCause() == DamageCause.FIRE_TICK
            )) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void placed(BlockPlaceEvent e) {
      if (e.getBlock().getWorld().getEnvironment() == Environment.NETHER) {
         if (!e.getBlock().getType().isAir() && e.getBlockReplacedState().getType() != e.getBlock().getType()) {
            this.markBuilt(e.getBlock());
            if (e instanceof BlockMultiPlaceEvent multi) {
               for (BlockState state : multi.getReplacedBlockStates()) {
                  this.markBuilt(state.getBlock());
               }
            }
         }
      }
   }

   private void markBuilt(Block b) {
      if (b.getWorld().getEnvironment() == Environment.NETHER) {
         this.terrainRevision++;
         PersistentDataContainer pdc = b.getChunk().getPersistentDataContainer();
         String mark = ";" + MoleTerrain.mark(b) + ";";
         String raw = pdc.getOrDefault(MoleTerrain.BUILT, PersistentDataType.STRING, "");
         if (!raw.contains(mark)) {
            pdc.set(MoleTerrain.BUILT, PersistentDataType.STRING, raw + mark);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void broken(BlockBreakEvent e) {
      if (!drilling && e.getBlock().getWorld().getEnvironment() == Environment.NETHER) {
         this.terrainRevision++;
         Block b = e.getBlock();
         PersistentDataContainer pdc = b.getChunk().getPersistentDataContainer();
         String raw = pdc.getOrDefault(MoleTerrain.BUILT, PersistentDataType.STRING, "");
         pdc.set(MoleTerrain.BUILT, PersistentDataType.STRING, raw.replace(";" + MoleTerrain.mark(b) + ";", ""));
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void changed(BlockExplodeEvent e) {
      this.terrainRevision++;
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void changed(EntityExplodeEvent e) {
      this.terrainRevision++;
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void filled(PlayerBucketFillEvent e) {
      this.terrainRevision++;
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void piston(BlockPistonExtendEvent e) {
      for (Block b : e.getBlocks()) {
         this.markBuilt(b);
         this.markBuilt(b.getRelative(e.getDirection()));
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void pistonBack(BlockPistonRetractEvent e) {
      for (Block b : e.getBlocks()) {
         this.markBuilt(b);
         this.markBuilt(b.getRelative(e.getDirection()));
         this.markBuilt(b.getRelative(e.getDirection().getOppositeFace()));
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void bucket(PlayerBucketEmptyEvent e) {
      if (e.getPlayer().getWorld().getEnvironment() == Environment.NETHER) {
         this.markBuilt(e.getBlockClicked().getRelative(e.getBlockFace()));
      }
   }

   @EventHandler
   public void entities(EntitiesLoadEvent e) {
      for (Entity x : e.getEntities()) {
         if (x.getScoreboardTags().contains("eventyr_magma_mole")) {
            x.remove();
         }
      }
   }

   record Stop(String id, String name, String world, int x, int y, int z) {
      Location location() {
         World w = Bukkit.getWorld(this.world);
         return w == null ? null : new Location(w, this.x + 0.5, this.y, this.z + 0.5);
      }
   }
}
