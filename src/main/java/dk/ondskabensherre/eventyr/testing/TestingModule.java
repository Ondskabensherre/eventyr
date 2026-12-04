package dk.ondskabensherre.eventyr.testing;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.end.HydraModule;
import dk.ondskabensherre.eventyr.forge.ArmorDefense;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.util.Travel;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerStatisticIncrementEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

public final class TestingModule implements Module, Listener {
   private static final NamespacedKey HOME = Keys.key("testing_home");
   private static final NamespacedKey TEAM = Keys.key("testing_team");
   private final PracticeWorld arena = new PracticeWorld();
   private final TestingModule.Pit[] pits = new TestingModule.Pit[]{new TestingModule.Pit(), new TestingModule.Pit()};
   private final Map<UUID, Map<UUID, DamageWindow>> hits = new HashMap<>();
   private final Map<UUID, Long> feedback = new HashMap<>();
   private final Set<TextDisplay> numbers = new HashSet<>();
   private BukkitTask task;
   private long lastEntry;

   @Override
   public void enable() {
      CommandHub.register(
         Commands.literal("testing")
            .executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px) {
                  this.enter(px);
               }

               return 1;
            })
            .then(Commands.literal("leave").executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px) {
                  this.leave(px);
               }

               return 1;
            }))
            .then(Commands.literal("lobby").executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px && PracticeRules.inside(px)) {
                  Travel.teleport(px, this.arena.lobby());
               }

               return 1;
            }))
            .then(Commands.literal("dummies").executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px && PracticeRules.inside(px)) {
                  Travel.teleport(px, new Location(px.getWorld(), -127.5, 97.0, -7.5));
               }

               return 1;
            }))
            .then(Commands.literal("ffa").executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px && PracticeRules.inside(px)) {
                  Travel.teleport(px, new Location(px.getWorld(), 0.5, 97.0, 128.5));
               }

               return 1;
            }))
            .then(Commands.literal("bosses").executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px && PracticeRules.inside(px)) {
                  this.menu(px, 0);
               }

               return 1;
            }))
            .then(Commands.literal("pit").then(Commands.argument("number", IntegerArgumentType.integer(1, 2)).executes(c -> {
               if (c.getSource().getExecutor() instanceof Player px && PracticeRules.inside(px)) {
                  this.join(px, IntegerArgumentType.getInteger(c, "number") - 1);
               }

               return 1;
            })))
            .then(Commands.literal("stop").requires(c -> c.getSender().hasPermission("eventyr.admin")).executes(c -> {
               for (TestingModule.Pit pit : this.pits) {
                  this.stop(pit);
               }

               c.getSource().getSender().sendMessage("Practice fights stopped.");
               return 1;
            }))
            .then(
               Commands.literal("status")
                  .requires(c -> c.getSender().hasPermission("eventyr.admin"))
                  .executes(
                     c -> {
                        c.getSource()
                           .getSender()
                           .sendMessage(
                              "Practice world: "
                                 + (this.arena.world == null ? "unloaded" : this.arena.world.getPlayers().size() + " players")
                                 + "; occupied pits: "
                                 + Arrays.stream(this.pits).filter(this::active).count()
                           );
                        return 1;
                     }
                  )
            ),
         "Practice dummies, defeated bosses and free-for-all combat"
      );

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (PracticeRules.inside(p) || p.getPersistentDataContainer().has(HOME)) {
            this.leave(p);
         }
      }

      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.testing.TestingModule").runTaskTimer(Eventyr.get(), this::tick, 20L, 20L);
   }

   @Override
   public void disable() {
      if (this.task != null) {
         this.task.cancel();
      }

      for (TestingModule.Pit pit : this.pits) {
         this.stop(pit);
      }

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (PracticeRules.inside(p) || p.getPersistentDataContainer().has(HOME)) {
            this.leave(p);
         }
      }

      this.numbers.forEach(Entity::remove);
      this.numbers.clear();
      this.hits.clear();
      this.feedback.clear();
      this.arena.unload();
   }

   private static void tell(Player p, String text) {
      p.sendMessage(Component.text(text, NamedTextColor.GOLD));
   }

   private boolean active(TestingModule.Pit pit) {
      return pit.fight != null && pit.fight.active();
   }

   private void stop(TestingModule.Pit pit) {
      if (pit.fight != null) {
         pit.fight.stop();
      }

      pit.fight = null;
      pit.choice = null;
      pit.empty = 0;
   }

   private void enter(Player p) {
      if (!p.isDead()) {
         if (PracticeRules.inside(p)) {
            tell(p, "/testing bosses · /testing dummies · /testing ffa · /testing leave");
         } else {
            if (p.getPersistentDataContainer().has(HOME)) {
               p.getPersistentDataContainer().remove(HOME);
               p.saveData();
            }

            if (!MythicModule.duelSpectator(p) && !p.getWorld().getName().equals("eventyr_duels")) {
               this.arena.prepare();
               p.closeInventory();
               this.lastEntry = System.currentTimeMillis();
               Location from = p.getLocation();
               p.getPersistentDataContainer()
                  .set(
                     HOME,
                     PersistentDataType.STRING,
                     from.getWorld().getName() + ";" + from.getX() + ";" + from.getY() + ";" + from.getZ() + ";" + from.getYaw() + ";" + from.getPitch()
                  );
               p.saveData();
               if (!Travel.teleport(p, this.arena.lobby())) {
                  p.getPersistentDataContainer().remove(HOME);
                  p.saveData();
               } else {
                  MythicModule.clearArmy(p);
                  MythicModule.practiceCharge(p, false);
                  tell(p, "Welcome! /testing bosses, dummies, ffa, lobby or leave. Death keeps items & XP. Practice grants no loot or progress.");
               }
            } else {
               tell(p, "Leave the duel first.");
            }
         }
      }
   }

   private Location home(Player p) {
      String raw = p.getPersistentDataContainer().get(HOME, PersistentDataType.STRING);
      if (raw != null) {
         try {
            String[] v = raw.split(";");
            World w = Bukkit.getWorld(v[0]);
            if (w != null && !PracticeRules.owns(w)) {
               return new Location(
                  w, Double.parseDouble(v[1]), Double.parseDouble(v[2]), Double.parseDouble(v[3]), Float.parseFloat(v[4]), Float.parseFloat(v[5])
               );
            }
         } catch (RuntimeException var5) {
         }
      }

      return Bukkit.getWorlds().stream().filter(wx -> !PracticeRules.owns(wx)).findFirst().orElseThrow().getSpawnLocation();
   }

   private void clear(Player p) {
      MythicModule.practiceCharge(p, false);
      MythicModule.clearArmy(p);
      this.reteam(p);
      this.hits.remove(p.getUniqueId());
      this.feedback.remove(p.getUniqueId());
      p.getPersistentDataContainer().remove(HOME);
      p.saveData();
   }

   private void leave(Player p) {
      this.arena.forget(p);
      if (PracticeRules.inside(p) || p.getPersistentDataContainer().has(HOME)) {
         if (!p.isDead()) {
            p.closeInventory();
            MythicModule.practiceCharge(p, false);
            if (Travel.teleport(p, this.home(p))) {
               this.clear(p);
            }
         }
      }
   }

   private boolean unlocked(Player p, TestingModule.Choice c) {
      if (c.kind.equals("hydra")) {
         return PracticeRules.beaten(p.getPersistentDataContainer().getOrDefault(Keys.key("set_unique_bosses"), PersistentDataType.STRING, ""), "hydra")
            || CrateModule.defeatedHydra(p.getUniqueId());
      } else {
         boolean world = c.kind.equals("world");
         return (
               world
                  ? Eventyr.get().module(WorldBossModule.class) != null && Eventyr.get().module(WorldBossModule.class).enabled(c.id)
                  : BossModule.get() != null && BossModule.get().enabled(c.id)
            )
            ? PracticeRules.beaten(
               p.getPersistentDataContainer().getOrDefault(Keys.key(world ? "set_unique_worldbosses" : "set_unique_bosses"), PersistentDataType.STRING, ""),
               c.id
            )
            : false;
      }
   }

   private List<TestingModule.Choice> choices(Player p) {
      List<TestingModule.Choice> all = new ArrayList<>();
      if (BossModule.get() != null) {
         for (String id : BossModule.get().ids()) {
            all.add(new TestingModule.Choice("structure", id, "Structure: " + id.replace('_', ' ')));
         }
      }

      WorldBossModule wb = Eventyr.get().module(WorldBossModule.class);
      if (wb != null) {
         for (String id : wb.ids()) {
            all.add(new TestingModule.Choice("world", id, "World boss: " + id.replace('_', ' ')));
         }
      }

      all.add(new TestingModule.Choice("hydra", "hydra", "Void Hydra"));
      return all.stream().filter(c -> this.unlocked(p, c)).toList();
   }

   private void menu(Player p, int page) {
      List<TestingModule.Choice> choices = this.choices(p);
      int pages = Math.max(1, (choices.size() + 44) / 45);
      page = Math.clamp((long)page, 0, pages - 1);
      TestingModule.Menu m = new TestingModule.Menu(p, choices, page);
      m.inventory = Bukkit.createInventory(m, 54, Component.text("Defeated bosses · " + (page + 1) + "/" + pages));

      for (int i = 0; i < 45 && page * 45 + i < choices.size(); i++) {
         m.inventory.setItem(i, button(Material.NETHER_STAR, choices.get(page * 45 + i).label));
      }

      if (page > 0) {
         m.inventory.setItem(45, button(Material.ARROW, "Previous"));
      }

      m.inventory
         .setItem(49, button(Material.PAPER, choices.isEmpty() ? "Defeat a real boss to unlock practice" : "Pick a boss · free pit chosen automatically"));
      if (page + 1 < pages) {
         m.inventory.setItem(53, button(Material.ARROW, "Next"));
      }

      p.openInventory(m.inventory);
   }

   private static ItemStack button(Material material, String name) {
      ItemStack item = new ItemStack(material);
      ItemMeta meta = item.getItemMeta();
      meta.displayName(Component.text(name, NamedTextColor.GOLD));
      item.setItemMeta(meta);
      return item;
   }

   private void choose(Player p, TestingModule.Choice c) {
      if (PracticeRules.inside(p) && this.unlocked(p, c)) {
         for (int i = 0; i < this.pits.length; i++) {
            if (!this.active(this.pits[i])) {
               TestingModule.Pit pit = this.pits[i];
               this.stop(pit);
               p.closeInventory();
               if (!Travel.teleport(p, this.arena.gate(i))) {
                  return;
               }

               try {
                  String ex = c.kind;

                  pit.fight = switch (ex) {
                     case "structure" -> BossModule.get().startPractice(c.id, this.arena.pit(i));
                     case "world" -> Eventyr.get().module(WorldBossModule.class).startPractice(c.id, this.arena.pit(i));
                     default -> HydraModule.get() == null ? null : HydraModule.get().startPractice(this.arena.pit(i));
                  };
                  if (pit.fight == null) {
                     tell(p, "Cannot start this fight now (only one Hydra at a time).");
                     return;
                  }

                  pit.choice = c;
                  tell(p, c.label + " in pit " + (i + 1) + ". Friends who defeated it can join with /testing pit " + (i + 1));
               } catch (RuntimeException var7) {
                  this.stop(pit);
                  Eventyr.get().getLogger().log(Level.WARNING, "Practice spawn failed", (Throwable)var7);
                  tell(p, "Practice spawn failed; no items were spent.");
               }

               return;
            }
         }

         tell(p, "Both pits are busy. Try again when a fight ends.");
      }
   }

   private void join(Player p, int index) {
      TestingModule.Pit pit = this.pits[index];
      if (!this.active(pit)) {
         tell(p, "That pit is empty. /testing bosses");
      } else if (!this.unlocked(p, pit.choice)) {
         tell(p, "Defeat this boss in the real world first.");
      } else {
         Travel.teleport(p, this.arena.gate(index));
      }
   }

   private void tick() {
      World w = this.arena.world;
      if (w == null) {
         World old = Bukkit.getWorld("eventyr_testing");
         if (old != null && old.getPlayers().isEmpty()) {
            Bukkit.unloadWorld(old, false);
         }
      } else {
         this.arena.ambient();

         for (Player p : w.getPlayers()) {
            if (PracticeRules.ring(p.getLocation())) {
               this.unteam(p);
            } else {
               this.reteam(p);
            }

            int index = PracticeRules.pit(p.getLocation());
            if (index >= 0 && this.active(this.pits[index]) && !this.unlocked(p, this.pits[index].choice)) {
               Travel.teleport(p, this.arena.lobby());
            }

            if (p.getY() < 88.0 && !p.isDead()) {
               Travel.teleport(p, this.arena.lobby());
            }
         }

         for (int i = 0; i < this.pits.length; i++) {
            TestingModule.Pit pit = this.pits[i];
            if (!this.active(pit)) {
               if (pit.fight != null) {
                  this.stop(pit);
               }
            } else {
               final int pitIndex = i;
               boolean occupied = w.getPlayers().stream().anyMatch(p -> !p.isDead() && PracticeRules.pit(p.getLocation()) == pitIndex);
               pit.empty = occupied ? 0 : pit.empty + 1;
               if (pit.empty >= 15) {
                  this.stop(pit);
               }
            }
         }

         this.numbers.removeIf(n -> !n.isValid());
         if (w.getPlayers().isEmpty() && System.currentTimeMillis() - this.lastEntry > 20000L) {
            for (TestingModule.Pit pit : this.pits) {
               this.stop(pit);
            }

            this.numbers.forEach(Entity::remove);
            this.numbers.clear();
            this.hits.clear();
            this.feedback.clear();
            this.arena.unload();
         }
      }
   }

   private void unteam(Player p) {
      Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
      Team team = board.getEntryTeam(p.getName());
      if (team != null && !team.getName().equals("eventyr_testing")) {
         if (!p.getPersistentDataContainer().has(TEAM)) {
            p.getPersistentDataContainer().set(TEAM, PersistentDataType.STRING, team.getName());
            p.saveData();
         }

         Team ffa = board.getTeam("eventyr_testing");
         if (ffa == null) {
            ffa = board.registerNewTeam("eventyr_testing");
         }

         ffa.setAllowFriendlyFire(true);
         ffa.addEntry(p.getName());
      }
   }

   private void reteam(Player p) {
      PersistentDataContainer data = p.getPersistentDataContainer();
      String name = data.get(TEAM, PersistentDataType.STRING);
      if (name != null) {
         Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
         Team current = board.getEntryTeam(p.getName());
         if (current != null && current.getName().equals("eventyr_testing")) {
            current.removeEntry(p.getName());
         }

         Team old = board.getTeam(name);
         if (old != null) {
            old.addEntry(p.getName());
         }

         data.remove(TEAM);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void click(InventoryClickEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof TestingModule.Menu m) {
         e.setCancelled(true);
         if (e.getWhoClicked() instanceof Player p && m.owner.equals(p.getUniqueId()) && PracticeRules.inside(p)) {
            int slot = e.getRawSlot();
            if (slot == 45 && m.page > 0) {
               this.menu(p, m.page - 1);
            } else if (slot == 53 && (m.page + 1) * 45 < m.choices.size()) {
               this.menu(p, m.page + 1);
            } else {
               int choice = m.page * 45 + slot;
               if (slot >= 0 && slot < 45 && choice < m.choices.size()) {
                  this.choose(p, m.choices.get(choice));
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void drag(InventoryDragEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof TestingModule.Menu) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void death(PlayerDeathEvent e) {
      if (PracticeRules.inside(e.getEntity())) {
         e.setKeepInventory(true);
         e.setKeepLevel(true);
         e.getDrops().clear();
         e.setDroppedExp(0);
         e.setShouldDropExperience(false);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void respawn(PlayerRespawnEvent e) {
      if (PracticeRules.inside(e.getPlayer()) || e.getPlayer().getPersistentDataContainer().has(HOME)) {
         if (this.arena.world != null && PracticeRules.inside(e.getPlayer())) {
            e.setRespawnLocation(this.arena.lobby());
         } else {
            e.setRespawnLocation(this.home(e.getPlayer()));
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.testing.TestingModule").runTask(Eventyr.get(), () -> {
               if (!PracticeRules.inside(e.getPlayer())) {
                  this.clear(e.getPlayer());
               }
            });
         }
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent e) {
      Player p = e.getPlayer();
      if (PracticeRules.inside(p) || p.getPersistentDataContainer().has(HOME) || p.getPersistentDataContainer().has(TEAM)) {
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.testing.TestingModule").runTask(Eventyr.get(), () -> {
            this.reteam(p);
            this.leave(p);
         });
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      this.arena.forget(e.getPlayer());
      this.leave(e.getPlayer());
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void entryGuard(PlayerMoveEvent e) {
      int index = PracticeRules.pit(e.getTo());
      if (index >= 0 && this.active(this.pits[index]) && !this.unlocked(e.getPlayer(), this.pits[index].choice)) {
         e.setTo(this.arena.lobby());
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void move(PlayerMoveEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         if (PracticeRules.ring(e.getTo())) {
            this.unteam(e.getPlayer());
         } else {
            this.reteam(e.getPlayer());
         }

         if (chargePlate(e.getTo()) && !chargePlate(e.getFrom())) {
            MythicModule.practiceCharge(e.getPlayer(), true);
         }
      }
   }

   static boolean chargePlate(Location at) {
      return at != null
         && PracticeRules.owns(at)
         && at.getBlockX() == 0
         && at.getBlockY() == 97
         && at.getBlockZ() == -5
         && at.getBlock().getType() == Material.HEAVY_WEIGHTED_PRESSURE_PLATE;
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void teleport(PlayerTeleportEvent e) {
      if (PracticeRules.owns(e.getFrom()) && !PracticeRules.owns(e.getTo())) {
         this.arena.forget(e.getPlayer());
         MythicModule.practiceCharge(e.getPlayer(), false);
         this.reteam(e.getPlayer());
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.testing.TestingModule").runTask(Eventyr.get(), () -> {
            if (!PracticeRules.inside(e.getPlayer())) {
               this.clear(e.getPlayer());
            }
         });
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void interact(PlayerInteractEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         Block b = e.getClickedBlock();
         if (e.getAction() == Action.PHYSICAL && b != null && chargePlate(b.getLocation())) {
            MythicModule.practiceCharge(e.getPlayer(), true);
         } else {
            if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
               if (b != null && b.getType() == Material.LECTERN) {
                  this.menu(e.getPlayer(), 0);
               }

               e.setUseInteractedBlock(Result.DENY);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void commands(PlayerCommandPreprocessEvent e) {
      if (PracticeRules.inside(e.getPlayer()) && !e.getPlayer().hasPermission("eventyr.admin")) {
         String root = e.getMessage().split(" ")[0].toLowerCase(Locale.ROOT);
         if (!root.equals("/testing") && !root.equals("/eventyr:testing")) {
            e.setCancelled(true);
            tell(e.getPlayer(), "Use /testing leave before other commands.");
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void boundaryDamage(EntityDamageEvent e) {
      if (PracticeRules.inside(e.getEntity())) {
         Player source = credit(e.getDamageSource().getCausingEntity());
         if (source != null && !PracticeRules.inside(source)) {
            e.setCancelled(true);
         } else {
            if (source != null) {
               int index = PracticeRules.pit(e.getEntity().getLocation());
               if (index >= 0 && this.active(this.pits[index]) && !this.unlocked(source, this.pits[index].choice)) {
                  e.setCancelled(true);
                  return;
               }
            }

            if (source != null && e.getEntity() instanceof Player victim && !PracticeRules.ffa(source, victim)) {
               e.setCancelled(true);
            } else {
               Entity cause = e.getDamageSource().getCausingEntity();
               if (cause != null) {
                  int a = PracticeRules.combatPit(cause);
                  int b = PracticeRules.combatPit(e.getEntity());
                  if (a != b && (a >= 0 || b >= 0)) {
                     e.setCancelled(true);
                     return;
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void damage(EntityDamageEvent e) {
      if (PracticeRules.inside(e.getEntity())) {
         Player source = credit(e.getDamageSource().getCausingEntity());
         if (e.getEntity().getPersistentDataContainer().has(PracticeWorld.DUMMY) && e.getEntity() instanceof LivingEntity dummy) {
            int tier = dummy.getPersistentDataContainer().getOrDefault(PracticeWorld.DUMMY, PersistentDataType.INTEGER, 0);
            if (ArmorDefense.magical(e)) {
               e.setDamage(e.getDamage() * (1.0 - 4.0 * ArmorStats.ward(tier)));
            }

            if (source != null) {
               this.show(source, dummy, e.getFinalDamage());
            }

            dummy.setHealth(1024.0);
            dummy.setFireTicks(0);
            e.setCancelled(true);
         }
      }
   }

   private static Player credit(Entity e) {
      if (e instanceof Player p) {
         return p;
      } else if (e instanceof Projectile pr && pr.getShooter() instanceof Entity source) {
         return credit(source);
      } else if (e instanceof Tameable tame && tame.getOwnerUniqueId() != null) {
         return Bukkit.getPlayer(tame.getOwnerUniqueId());
      } else {
         Player owner = e == null ? null : ShadowArmy.owner(e);
         if (owner != null) {
            return owner;
         } else {
            if (e != null) {
               try {
                  String raw = e.getPersistentDataContainer().get(Keys.key("owner"), PersistentDataType.STRING);
                  if (raw != null) {
                     return Bukkit.getPlayer(UUID.fromString(raw));
                  }
               } catch (IllegalArgumentException var4) {
               }
            }

            return null;
         }
      }
   }

   private void show(Player p, LivingEntity dummy, double amount) {
      if (!(amount <= 0.0) && Double.isFinite(amount)) {
         long now = System.currentTimeMillis();
         DamageWindow window = this.hits.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).computeIfAbsent(dummy.getUniqueId(), k -> new DamageWindow());
         window.add(now, amount);
         if (this.arena.world != null) {
            this.arena.board(p, dummy.getPersistentDataContainer().getOrDefault(PracticeWorld.DUMMY, PersistentDataType.INTEGER, 0), window);
         }

         p.sendActionBar(Component.text(String.format(Locale.ROOT, "Hit %.1f · DPS (10s) %.1f", amount, window.dps(now)), NamedTextColor.AQUA));
         if (this.feedback.getOrDefault(p.getUniqueId(), 0L) <= now && this.numbers.size() < 80) {
            this.feedback.put(p.getUniqueId(), now + 100L);
            TextDisplay d = dummy.getWorld().spawn(dummy.getLocation().add(0.0, 2.6, 0.0), TextDisplay.class, n -> {
               n.text(Component.text(String.format(Locale.ROOT, "%.1f", amount), NamedTextColor.GOLD));
               n.setBillboard(Billboard.CENTER);
               n.setPersistent(false);
            });
            this.numbers.add(d);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.testing.TestingModule").runTaskLater(Eventyr.get(), () -> {
               d.remove();
               this.numbers.remove(d);
            }, 20L);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void mobDeath(EntityDeathEvent e) {
      if (PracticeRules.inside(e.getEntity()) && !(e.getEntity() instanceof Player)) {
         e.getDrops().clear();
         e.setDroppedExp(0);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void spawn(CreatureSpawnEvent e) {
      if (PracticeRules.inside(e.getEntity())) {
         int pit = PracticeRules.pit(e.getLocation());
         if (pit >= 0) {
            e.getEntity().getPersistentDataContainer().set(Keys.key("practice_pit"), PersistentDataType.INTEGER, pit);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void dummyInteract(PlayerInteractEntityEvent e) {
      if (e.getRightClicked().getPersistentDataContainer().has(PracticeWorld.DUMMY)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void item(ItemSpawnEvent e) {
      if (PracticeRules.owns(e.getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void orb(EntitySpawnEvent e) {
      if (PracticeRules.inside(e.getEntity()) && e.getEntity() instanceof ExperienceOrb) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void pickup(EntityPickupItemEvent e) {
      if (PracticeRules.inside(e.getEntity()) || PracticeRules.inside(e.getItem())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void drop(PlayerDropItemEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void xp(PlayerExpChangeEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setAmount(0);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void mend(PlayerItemMendEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void craft(CraftItemEvent e) {
      if (PracticeRules.inside(e.getWhoClicked())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void open(InventoryOpenEvent e) {
      if (PracticeRules.inside(e.getPlayer()) && !(e.getInventory().getHolder(false) instanceof TestingModule.Menu)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void statistic(PlayerStatisticIncrementEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void advancement(PlayerAdvancementCriterionGrantEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void breakBlock(BlockBreakEvent e) {
      if (PracticeRules.owns(e.getBlock().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void place(BlockPlaceEvent e) {
      if (PracticeRules.owns(e.getBlock().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void bucket(PlayerBucketEmptyEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void fill(PlayerBucketFillEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void explode(EntityExplodeEvent e) {
      if (PracticeRules.owns(e.getLocation())) {
         e.blockList().clear();
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void explode(BlockExplodeEvent e) {
      if (PracticeRules.owns(e.getBlock().getWorld())) {
         e.blockList().clear();
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void change(EntityChangeBlockEvent e) {
      if (PracticeRules.owns(e.getBlock().getWorld())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void portal(PlayerPortalEvent e) {
      if (PracticeRules.inside(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   private record Choice(String kind, String id, String label) {
   }

   private static final class Menu implements InventoryHolder {
      final UUID owner;
      final List<TestingModule.Choice> choices;
      final int page;
      Inventory inventory;

      Menu(Player p, List<TestingModule.Choice> choices, int page) {
         this.owner = p.getUniqueId();
         this.choices = choices;
         this.page = page;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private static final class Pit {
      TestingModule.Choice choice;
      PracticeEncounter fight;
      int empty;
   }
}
