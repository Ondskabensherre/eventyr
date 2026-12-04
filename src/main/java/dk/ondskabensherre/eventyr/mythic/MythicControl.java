package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.lib.Freeze;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.end.HydraModule;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.util.Vector;

public final class MythicControl implements Listener {
   private static final Map<UUID, MythicControl.Pin> PINS = new HashMap<>();

   static void freeze(LivingEntity e, int ticks) {
      if (!WatcherModule.isProxy(e)) {
         MythicControl.Pin old = PINS.get(e.getUniqueId());
         boolean ai = old == null ? e.hasAI() : old.ai;
         PINS.put(
            e.getUniqueId(),
            new MythicControl.Pin(
               e, old == null ? e.getLocation() : old.at, Math.max(old == null ? 0L : old.until, (long)(Bukkit.getCurrentTick() + ticks)), ai
            )
         );
         if (e instanceof Mob) {
            e.setAI(false);
         }
      }
   }

   static boolean stage(LivingEntity e, Location at) {
      MythicControl.Pin pin = PINS.get(e.getUniqueId());
      if (pin != null
         && e.getWorld().equals(at.getWorld())
         && at.isChunkLoaded()
         && at.getBlock().isPassable()
         && at.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()
         && at.clone().subtract(0.0, 0.1, 0.0).getBlock().isSolid()) {
         PINS.put(e.getUniqueId(), new MythicControl.Pin(e, at.clone(), pin.until, pin.ai));
         if (e.teleport(at) && e.getWorld().equals(at.getWorld()) && e.getLocation().distanceSquared(at) < 0.25) {
            return true;
         } else {
            PINS.put(e.getUniqueId(), new MythicControl.Pin(e, e.getLocation(), pin.until, pin.ai));
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean frozen(LivingEntity e) {
      MythicControl.Pin pin = PINS.get(e.getUniqueId());
      return pin != null && pin.until > Bukkit.getCurrentTick();
   }

   static boolean lift(LivingEntity e, double height) {
      MythicControl.Pin pin = PINS.get(e.getUniqueId());
      if (pin != null && !(height <= 0.0) && !(height > 1.5) && !Moves.isBoss(e)) {
         Location from = e.getLocation();
         Location to = from.clone().add(0.0, height, 0.0);
         if (to.isChunkLoaded() && to.getWorld().getWorldBorder().isInside(to)) {
            for (double y = 0.0; y <= height + e.getHeight(); y += 0.3) {
               for (double x : new double[]{-0.35, 0.35}) {
                  for (double z : new double[]{-0.35, 0.35}) {
                     if (!from.clone().add(x, y, z).getBlock().isPassable()) {
                        return false;
                     }
                  }
               }
            }

            PINS.put(e.getUniqueId(), new MythicControl.Pin(e, to.clone(), pin.until, pin.ai));
            if (e.teleport(to) && e.getWorld().equals(to.getWorld()) && e.getLocation().distanceSquared(to) < 0.25) {
               e.setFallDistance(0.0F);
               return true;
            } else {
               PINS.put(e.getUniqueId(), new MythicControl.Pin(e, e.getLocation(), pin.until, pin.ai));
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean disabled(LivingEntity e) {
      return frozen(e) || Freeze.locked(e) || MythicLocks.locked(e) || MythicModule.travelling(e) || MythicModule.duelSpectator(e);
   }

   static double maxHealth(LivingEntity e) {
      double hydra = HydraModule.health(e);
      if (hydra > 0.0) {
         return hydra;
      } else {
         double watcher = WatcherModule.virtualHealth(e);
         if (watcher > 0.0) {
            return watcher;
         } else {
            WorldBossModule worldBoss = WorldBossModule.get();
            double virtual = worldBoss == null ? 0.0 : worldBoss.mythicHealth(e);
            if (virtual > 0.0) {
               return virtual;
            } else {
               BossModule boss = BossModule.get();
               virtual = boss == null ? 0.0 : boss.mythicHealth(e);
               return virtual > 0.0 ? virtual : Cine.maxHp(e);
            }
         }
      }
   }

   static void bossSlice(Player p, LivingEntity e, double fraction) {
      WorldBossModule worldBoss = WorldBossModule.get();
      if (worldBoss == null || !worldBoss.mythicSlice(p, e, fraction)) {
         MythicLocks.exactHit(p, e, maxHealth(e) * fraction);
      }
   }

   static void tick() {
      for (MythicControl.Pin pin : List.copyOf(PINS.values())) {
         LivingEntity e = pin.entity;
         if (pin.until > Bukkit.getCurrentTick()
            && e.isValid()
            && !e.isDead()
            && pin.at.getWorld().equals(e.getWorld())
            && !(e instanceof Player p && !p.isOnline())) {
            e.setVelocity(new Vector());
            if (!(e instanceof Player) && e.getLocation().distanceSquared(pin.at) > 0.01) {
               e.teleport(pin.at);
            }
         } else {
            release(e);
         }
      }
   }

   static void release(LivingEntity e) {
      MythicControl.Pin pin = PINS.remove(e.getUniqueId());
      if (pin != null && e instanceof Mob && e.isValid()) {
         e.setAI(pin.ai);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void move(PlayerMoveEvent e) {
      MythicControl.Pin pin = PINS.get(e.getPlayer().getUniqueId());
      if (pin != null && pin.until > Bukkit.getCurrentTick() && e.getTo() != null && !e.getPlayer().isDead()) {
         Location to = pin.at.clone();
         to.setYaw(e.getTo().getYaw());
         to.setPitch(e.getTo().getPitch());
         e.setTo(to);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void teleport(PlayerTeleportEvent e) {
      this.move(e);
   }

   @EventHandler
   public void unload(EntitiesUnloadEvent e) {
      for (Entity entity : e.getEntities()) {
         if (entity instanceof LivingEntity le) {
            release(le);
         }
      }
   }

   static void clear() {
      for (MythicControl.Pin p : List.copyOf(PINS.values())) {
         release(p.entity);
      }
   }

   private record Pin(LivingEntity entity, Location at, long until, boolean ai) {
   }
}
