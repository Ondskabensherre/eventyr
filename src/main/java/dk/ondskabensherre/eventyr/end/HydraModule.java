package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.pantheon.PantheonModule;
import dk.ondskabensherre.eventyr.testing.PracticeEncounter;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.command.brigadier.Commands;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.DragonBattle;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Endermite;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.EnderDragon.Phase;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class HydraModule implements Module, Listener {
   public static final NamespacedKey PART = Keys.key("hydra_part");
   public static final NamespacedKey HELD = Keys.key("hydra_dragon");
   final Map<UUID, HydraFight> fights = new LinkedHashMap<>();
   HydraJournal journal;
   private BukkitTask task;
   private final Set<UUID> released = new HashSet<>();
   private int ticks;
   private final Map<UUID, Long> whispers = new HashMap<>();
   private boolean writable = true;

   public static HydraModule get() {
      return Eventyr.get().module(HydraModule.class);
   }

   public boolean protectsBlast(Location at,double margin) {
      for(HydraFight f:fights.values())if(at.getWorld().equals(f.home.getWorld())
          &&Math.hypot(at.getX()-f.home.getX(),at.getZ()-f.home.getZ())<=112+margin)return true;
      return journal!=null&&journal.protectsBlast(at,margin);
   }
   public static boolean isPart(Entity e) {
      return e != null && e.getPersistentDataContainer().has(PART);
   }

   public static double health(LivingEntity e) {
      HydraModule m = get();
      if (m == null) {
         return 0.0;
      } else {
         for (HydraFight f : m.fights.values()) {
            int h = f.part(e);
            if (h != -2) {
               return f.hp.maximum(h);
            }
         }

         return 0.0;
      }
   }

   @Override
   public void enable() {
      Bukkit.getPluginManager().registerEvents(new EndArrival(), Eventyr.get());
      Bukkit.getPluginManager().registerEvents(new dk.ondskabensherre.eventyr.pantheon.HydraWard(), Eventyr.get());
      Bukkit.getPluginManager().registerEvents(new EndCityLoot(), Eventyr.get());
      this.journal = new HydraJournal(Eventyr.get().getDataPath().resolve("hydra-handoff.json"));

      try {
         this.journal.load();
      } catch (RuntimeException | IOException var5) {
         this.writable = false;
         error("Cannot read Hydra journal; new handoffs disabled", var5);
      }

      for (World w : Bukkit.getWorlds()) {
         for (Entity e : w.getEntities()) {
            if (isPart(e)) {
               e.remove();
            }
         }
      }

      this.recover();
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.end.HydraModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
      CommandHub.register(
         Commands.literal("eventyr")
            .then(Commands.literal("hydra").requires(s -> s.getSender().hasPermission("eventyr.admin")).then(Commands.literal("test").executes(ctx -> {
               if (ctx.getSource().getExecutor() instanceof Player p) {
                  Location var6 = p.getLocation();
                  if (!this.fights.containsKey(p.getWorld().getUID()) && HydraFight.floor(var6)) {
                     try {
                        this.start(var6, null, true);
                        p.sendMessage(Component.text("Hydra practice: no loot. /eventyr hydra skip ends it."));
                        return 1;
                     } catch (RuntimeException var5x) {
                        error("Hydra practice spawn failed", var5x);
                        return 0;
                     }
                  } else {
                     p.sendMessage(Component.text("Stand on a clear solid floor; only one Hydra per world."));
                     return 0;
                  }
               } else {
                  return 0;
               }
            })).then(Commands.literal("skip").executes(ctx -> {
               for (HydraFight f : List.copyOf(this.fights.values())) {
                  this.stop(f, false);
               }

               this.recover();
               ctx.getSource().getSender().sendMessage(Component.text("Hydra cancelled; held dragons restored."));
               return 1;
            }))),
         "Hydra practice and safe cancellation"
      );
   }

   @Override
   public void disable() {
      this.whispers.clear();
      if (this.task != null) {
         this.task.cancel();
      }

      for (HydraFight f : List.copyOf(this.fights.values())) {
         this.stop(f, false);
      }

      this.recover();
   }

   private void tick() {
      this.ticks++;

      for (HydraFight f : List.copyOf(this.fights.values())) {
         try {
            f.tick();
         } catch (RuntimeException var4) {
            error("Hydra tick failed; restoring dragon", var4);
            this.stop(f, false);
         }
      }

      if (this.ticks % 100 == 0) {
         this.recover();
      }
   }

   HydraFight start(Location at, EnderDragon dragon, boolean practice) {
      if (!this.writable) throw new IllegalStateException("Hydra journals are unavailable");
      try { this.journal.restoreTerrain(at.getWorld().getUID()); }
      catch (IOException ex) { throw new IllegalStateException("Hydra terrain recovery is pending", ex); }
      if (this.journal.pending(at.getWorld().getUID())) throw new IllegalStateException("Load the old Hydra shore to recover its terrain first");
      HydraFight f = new HydraFight(this, at, dragon, practice);

      try {
         f.spawn();
         this.fights.put(at.getWorld().getUID(), f);
         return f;
      } catch (RuntimeException var6) {
         f.clear();
         throw var6;
      }
   }

   public PracticeEncounter startPractice(Location at) {
      if (PracticeRules.owns(at) && !this.fights.containsKey(at.getWorld().getUID())) {
         HydraFight f = this.start(at, null, true);
         return new PracticeEncounter(() -> this.fights.containsValue(f), () -> this.stop(f, false));
      } else {
         return null;
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void dragonDamage(EntityDamageEvent event) {
      if (event.getEntity() instanceof EnderDragon dragon) {
         if (!this.released.contains(dragon.getUniqueId())) {
            if (dragon.getPersistentDataContainer().has(HELD)) {
               event.setCancelled(true);
            } else if (!(event.getFinalDamage() < dragon.getHealth()) && this.realDragon(dragon) && this.writable && EndOverhaul.ready(dragon.getWorld())) {
               HydraFight old = this.fights.get(dragon.getWorld().getUID());
               if (old != null) {
                  this.stop(old, false);
               }

               Location at = this.islandEdge(dragon.getWorld());
               if (at == null) {
                  error("No safe Hydra shore found; allowing vanilla dragon completion", null);
               } else {
                  Location saved = dragon.getLocation();

                  try {
                     this.journal
                        .put(new HydraJournal.Entry(dragon.getWorld().getUID(), dragon.getUniqueId(), saved.getBlockX() >> 4, saved.getBlockZ() >> 4, false));
                  } catch (IOException var8) {
                     error("Cannot save dragon handoff; allowing vanilla completion", var8);
                     return;
                  }

                  event.setCancelled(true);
                  dragon.getPersistentDataContainer().set(HELD, PersistentDataType.BYTE, (byte)1);
                  dragon.setHealth(Math.max(1.0, dragon.getHealth()));
                  dragon.setInvulnerable(true);
                  dragon.setAI(false);
                  dragon.setInvisible(false);
                  dragon.setSilent(true);
                  dragon.setPhase(Phase.HOVER);

                  try {
                     this.start(at, dragon, false);
                  } catch (RuntimeException var7) {
                     error("Hydra spawn failed; resetting living dragon", var7);
                     this.recover();
                  }
               }
            }
         }
      }
   }

   boolean realDragon(EnderDragon dragon) {
      World world = dragon.getWorld();
      String main = Eventyr.get().getConfig().getString("hydra.end_world", Bukkit.getWorlds().getFirst().getName() + "_the_end");
      DragonBattle battle = world.getEnderDragonBattle();
      return world.getEnvironment() == Environment.THE_END
         && world.getName().equals(main)
         && dragon.getPhase() != Phase.DYING
         && !ShadowArmy.isShadow(dragon)
         && battle != null
         && battle.getEnderDragon() != null
         && battle.getEnderDragon().getUniqueId().equals(dragon.getUniqueId());
   }

   private Location islandEdge(World w) {
      for (int r = 68; r >= 28; r -= 4) {
         for (int k = 0; k < 24; k++) {
            double a = k * Math.PI / 12.0;
            int x = (int)(Math.cos(a) * r);
            int z = (int)(Math.sin(a) * r);
            if (w.isChunkLoaded(x >> 4, z >> 4)) {
               int y = w.getHighestBlockYAt(x, z);
               if (y >= 45 && y <= 90 && w.getBlockAt(x, y, z).getType() == Material.END_STONE) {
                  Location at = new Location(w, x + 0.5, y + 1, z + 0.5);
                  if (HydraFight.floor(at)) {
                     at.setYaw((float)Math.toDegrees(Math.atan2(x, -z)));
                     return at;
                  }
               }
            }
         }
      }

      return null;
   }

   void stop(HydraFight f, boolean victory) {
      if (this.fights.remove(f.home.getWorld().getUID(), f)) {
         f.clear();
         // /endjourney hydra starts a standalone fight with no attached dragon.
         if (victory && !f.practice && f.shadowOwner == null) {
            List<Player> party = new java.util.ArrayList<>();
            f.damage.forEach((id, dealt) -> {
               Player p = Bukkit.getPlayer(id);
               if (p != null && dealt != null && dealt > 0) party.add(p);
            });
            dk.ondskabensherre.eventyr.trophy.Records.hydra((f.deathAt >= 0 ? f.deathAt : f.age) / 20.0, party);
         }
         if (f.dragon != null) {
            if (victory && f.killer != null) {
               f.dragon.setKiller(f.killer);
            }

            if (victory) {
               // Dragon-linked mythic rewards were already queued by pay(), before the death cinematic.

               try {
                  HydraJournal.Entry e = this.journal.entries.get(f.home.getWorld().getUID());
                  if (e != null) {
                     this.journal.put(new HydraJournal.Entry(e.world(), e.dragon(), e.chunkX(), e.chunkZ(), true));
                  }
               } catch (IOException var4) {
                  error("Could not save victory; dragon will reset safely after restart", var4);
               }
            }

            this.restore(f.dragon, victory);
         }
      }
   }

   void restore(EnderDragon dragon, boolean victory) {
      if (dragon.getWorld().getEnderDragonBattle() != null) {
         dragon.getWorld().getEnderDragonBattle().getBossBar().setVisible(true);
      }

      dragon.setInvulnerable(false);
      dragon.setAI(true);
      dragon.setInvisible(false);
      dragon.setSilent(false);
      dragon.getPersistentDataContainer().remove(HELD);
      if (victory) {
         this.released.add(dragon.getUniqueId());
         dragon.setHealth(1.0);
         dragon.setPhase(Phase.DYING);
      } else {
         dragon.getPersistentDataContainer().remove(Keys.key("end63_dragon_spent"));
         dragon.getPersistentDataContainer().remove(Keys.key("end63_dragon_max"));
         dragon.setHealth(Math.max(1.0, dragon.getAttribute(Attribute.MAX_HEALTH).getValue()));
         dragon.setPhase(Phase.CIRCLING);
      }

      try {
         this.journal.remove(dragon.getWorld().getUID());
      } catch (IOException var4) {
         error("Dragon restored; journal cleanup will retry", var4);
      }
   }

   void recover() {
      for (World world : Bukkit.getWorlds()) {
         if (!this.fights.containsKey(world.getUID())) {
            try { this.journal.restoreTerrain(world.getUID()); }
            catch (IOException ex) { error("Hydra terrain recovery will retry", ex); }
         }
      }
      for (HydraJournal.Entry e : List.copyOf(this.journal.entries.values())) {
         if (!this.fights.containsKey(e.world())) {
            World w = Bukkit.getWorld(e.world());
            if (w != null) {
               if (!w.isChunkLoaded(e.chunkX(), e.chunkZ()) && !w.getPlayers().isEmpty()) {
                  w.getChunkAt(e.chunkX(), e.chunkZ());
               }

               if (Bukkit.getEntity(e.dragon()) instanceof EnderDragon dragon && dragon.isValid() && !dragon.isDead()) {
                  this.restore(dragon, e.victory());
               } else if (w.isChunkLoaded(e.chunkX(), e.chunkZ())
                  && w.getEnderDragonBattle() != null
                  && w.getEnderDragonBattle().getEnderDragon() == null
                  && !w.getPlayers().isEmpty()) {
                  w.getEnderDragonBattle().generateEndPortal(true);

                  try {
                     this.journal.remove(e.world());
                  } catch (IOException var7) {
                     error("Recovery portal formed; journal cleanup failed", var7);
                  }
               }
            }
         }
      }

      for (World w : Bukkit.getWorlds()) {
         if (!this.fights.containsKey(w.getUID())) {
            for (EnderDragon d : w.getEntitiesByClass(EnderDragon.class)) {
               if (d.getPersistentDataContainer().has(HELD)) {
                  this.restore(d, false);
               }
            }
         }
      }
   }

   @EventHandler
   public void chunk(ChunkLoadEvent event) {
      if (this.journal != null && !this.fights.containsKey(event.getWorld().getUID())) {
         try { this.journal.restoreTerrain(event.getWorld().getUID()); }
         catch (IOException ex) { error("Chunk terrain restoration remains pending", ex); }
      }
      for (Entity e : event.getChunk().getEntities()) {
         if (isPart(e) && this.fights.values().stream().noneMatch(f -> f.owns(e))) {
            e.remove();
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void damage(EntityDamageEvent event) {
      if (event.getEntity() instanceof Player p && this.fights.values().stream().anyMatch(f -> f.ambush != null && f.home.getWorld().equals(p.getWorld()))) {
         event.setCancelled(true);
      } else {
         if (event.getEntity() instanceof Player p && isPart(event.getDamageSource().getCausingEntity())) {
            double maximum = p.getAttribute(Attribute.MAX_HEALTH).getValue() * 0.65;
            if (event.getFinalDamage() > maximum) {
               event.setDamage(event.getDamage() * maximum / event.getFinalDamage());
            }
         }

         if (event instanceof EntityDamageByEntityEvent by && isPart(by.getDamager()) && !(by.getDamager() instanceof Endermite) && !Damage.isAbilityDamage()) {
            event.setCancelled(true);
         } else if (isPart(event.getEntity())) {
            if (!(event.getEntity() instanceof Endermite)) {
               event.setCancelled(true);

               for (HydraFight f : this.fights.values()) {
                  if (f.owns(event.getEntity())) {
                     f.damage(event);
                     break;
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void projectile(ProjectileLaunchEvent event) {
      if (event.getEntity().getShooter() instanceof Player p) {
         if (!this.fights.values().stream().noneMatch(f -> f.fighters().contains(p))) {
            String item = ItemModule.idOf(p.getInventory().getItemInMainHand());
            if (item != null) {
               event.getEntity().getPersistentDataContainer().set(Keys.key("hydra_weapon"), PersistentDataType.STRING, item);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void interact(PlayerInteractEntityEvent event) {
      if (event.getHand() == EquipmentSlot.HAND && isPart(event.getRightClicked())) {
         for (HydraFight f : this.fights.values()) {
            if (f.owns(event.getRightClicked())) {
               int h = f.part(event.getRightClicked());
               if (h >= 0 && f.ignite(event.getPlayer(), h)) {
                  event.setCancelled(true);
               }

               return;
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void fireTool(PlayerInteractEvent event) {
      if (event.getHand() == EquipmentSlot.HAND && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)) {
         for (HydraFight f : this.fights.values()) {
            if (f.home.getWorld().equals(event.getPlayer().getWorld())) {
               for (int h = 0; h < 3; h++) {
                  if (f.lookingAtStump(event.getPlayer(), h) && f.ignite(event.getPlayer(), h)) {
                     event.setCancelled(true);
                     return;
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void seal(PlayerInteractEvent event) {
      if (event.getHand() == EquipmentSlot.HAND
         && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)
         && "titan_seal_shard".equals(ItemModule.idOf(event.getItem()))) {
         event.setCancelled(true);
         Player p = event.getPlayer();
         long now = System.currentTimeMillis();
         PantheonModule pantheon = Eventyr.get().module(PantheonModule.class);
         if (pantheon == null || !pantheon.ritual(p, event.getClickedBlock())) {
            if (now >= this.whispers.getOrDefault(p.getUniqueId(), 0L)) {
               this.whispers.put(p.getUniqueId(), now + 8000L);
               p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_AMBIENT, 0.22F, 0.5F);
               p.playSound(p.getLocation().add(14.0, 8.0, 14.0), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.7F, 0.55F);
               p.sendMessage(
                  Component.text(
                     PantheonModule.enabled()
                        ? "The shard pulls toward the End fountain. Stand at the center of the main End island and right-click its bedrock (or /pantheon enter)."
                        : "The mountain beyond the sky stirs. Not yet.",
                     NamedTextColor.LIGHT_PURPLE
                  )
               );
            }
         }
      }
   }

   @EventHandler
   public void forget(PlayerQuitEvent event) {
      this.whispers.remove(event.getPlayer().getUniqueId());
   }

   @EventHandler
   public void death(EntityDeathEvent event) {
      if (isPart(event.getEntity())) {
         event.getDrops().clear();
         event.setDroppedExp(0);
      }

      if (event.getEntity() instanceof EnderDragon) {
         this.released.remove(event.getEntity().getUniqueId());
      }
   }

   @EventHandler
   public void split(SlimeSplitEvent event) {
      if (isPart(event.getEntity())) {
         event.setCancelled(true);
      }
   }


   private boolean protectedTerrain(org.bukkit.block.Block b) { return this.journal != null && this.journal.protects(b); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainBreak(org.bukkit.event.block.BlockBreakEvent e) { if (protectedTerrain(e.getBlock())) e.setCancelled(true); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainPlace(org.bukkit.event.block.BlockPlaceEvent e) { if (protectedTerrain(e.getBlock())) e.setCancelled(true); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainFlow(org.bukkit.event.block.BlockFromToEvent e) {
      if (protectedTerrain(e.getBlock()) || protectedTerrain(e.getToBlock())) e.setCancelled(true);
   }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainPhysics(org.bukkit.event.block.BlockPhysicsEvent e) { if (protectedTerrain(e.getBlock())) e.setCancelled(true); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainEntity(org.bukkit.event.entity.EntityChangeBlockEvent e) { if (protectedTerrain(e.getBlock())) e.setCancelled(true); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainExplosion(org.bukkit.event.entity.EntityExplodeEvent e) { e.blockList().removeIf(this::protectedTerrain); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainBlockExplosion(org.bukkit.event.block.BlockExplodeEvent e) { e.blockList().removeIf(this::protectedTerrain); }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainPiston(org.bukkit.event.block.BlockPistonExtendEvent e) {
      if (e.getBlocks().stream().anyMatch(b -> protectedTerrain(b) || protectedTerrain(b.getRelative(e.getDirection())))) e.setCancelled(true);
   }
   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void terrainRetract(org.bukkit.event.block.BlockPistonRetractEvent e) {
      if (e.getBlocks().stream().anyMatch(b -> protectedTerrain(b) || protectedTerrain(b.getRelative(e.getDirection())))) e.setCancelled(true);
   }

   static void error(String text, Throwable ex) {
      Eventyr.get().getLogger().log(Level.SEVERE, "[Hydra] " + text, ex);
   }
}
