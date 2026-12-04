package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.boss.BossModule;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Particle.DustOptions;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.boss.DragonBattle;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.scheduler.BukkitTask;

public final class EndAmbience implements Module, Listener {
   public static final int PERIOD = 10;
   public static final int BUDGET = 56;
   private BukkitTask task;
   private int age;

   @Override
   public void enable() {
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.end.EndAmbience").runTaskTimer(Eventyr.get(), this::tick, 10L, 10L);
   }

   @Override
   public void disable() {
      if (this.task != null) {
         this.task.cancel();
      }
   }

   void tick() {
      this.age += 10;

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (p.getWorld().getEnvironment() == Environment.THE_END) {
            this.paint(p);
         }
      }
   }

   void paint(Player p) {
      this.paint(p, false);
   }

   void arrival(Player p) {
      this.paint(p, true);
   }

   private void paint(Player p, boolean arrival) {
      if (arrival || !this.quiet(p)) {
         int left = 56;
         int region=EndRegions.region(p.getLocation().getBlockX(),p.getLocation().getBlockZ());
         int accent=EndRegions.outer(p.getLocation().getBlockX(),p.getLocation().getBlockZ())?EndRegions.COLORS[region]:9597149;
         Location at = p.getLocation();
         ThreadLocalRandom random = ThreadLocalRandom.current();

         for (int k = 0; k < 10 && left > 0; left--) {
            Location mote = at.clone().add(random.nextDouble(-18.0, 18.0), random.nextDouble(1.0, 12.0), random.nextDouble(-18.0, 18.0));
            p.spawnParticle(Particle.END_ROD, mote, 1, 0.0, 0.05, 0.0, 0.005);
            k++;
         }

         for (int k = 0; k < 14 && left > 0; left--) {
            double x = (k - 7) * 3;
            double a = this.age * 0.012 + k * 0.22;
            Location ribbon = at.clone().add(x, 30.0 + Math.sin(a) * 4.0, 20.0 + Math.cos(a * 0.7) * 5.0);
            p.spawnParticle(Particle.DUST, ribbon, 1, 0.0, 0.0, 0.0, 0.0, new DustOptions(Color.fromRGB(k % 2 == 0 ? accent : 6605243), 1.5F));
            k++;
         }

         if (this.age % 160 < 40) {
            for (int k = 0; k < 8 && left > 0; left--) {
               double t = this.age % 160 * 0.5 + k * 0.7;
               p.spawnParticle(Particle.END_ROD, at.clone().add(24.0 - t, 37.0 - t * 0.26, 22.0), 1, 0.0, 0.0, 0.0, 0.0);
               k++;
            }
         }

         for (int k = 0; k < 8 && left > 0; k++) {
            int x = at.getBlockX() + random.nextInt(-18, 19);
            int y = at.getBlockY() + random.nextInt(-3, 9);
            int z = at.getBlockZ() + random.nextInt(-18, 19);
            if (p.getWorld().isChunkLoaded(x >> 4, z >> 4)) {
               Material m = p.getWorld().getBlockAt(x, y, z).getType();
               if (m == Material.CHORUS_FLOWER || m == Material.CHORUS_PLANT) {
                  p.spawnParticle(
                     Particle.DUST,
                     new Location(p.getWorld(), x + 0.5, y + 0.9, z + 0.5),
                     1,
                     0.2,
                     0.1,
                     0.2,
                     0.0,
                     new DustOptions(Color.fromRGB(13018367), 1.0F)
                  );
                  left--;
               }
            }
         }

         int x = at.getBlockX() + 8;
         int z = at.getBlockZ() + 6;
         if (p.getWorld().isChunkLoaded(x >> 4, z >> 4)) {
            int y = p.getWorld().getHighestBlockYAt(x, z);
            if (Math.abs(y - at.getY()) < 12.0 && p.getWorld().getBlockAt(x, y, z).getType() == Material.END_STONE) {
               for (int kx = 0; kx < 10 && left > 0; left--) {
                  double t = kx / 9.0;
                  p.spawnParticle(
                     Particle.DUST,
                     new Location(p.getWorld(), x + 0.5 + Math.sin(t * Math.PI) * 0.4, y + 1 + t * 2.0, z + 0.5),
                     1,
                     0.0,
                     0.0,
                     0.0,
                     0.0,
                     new DustOptions(Color.fromRGB(11111143), 1.0F)
                  );
                  kx++;
               }
            }
         }
      }
   }

   boolean quiet(Player p) {
      DragonBattle battle = p.getWorld().getEnderDragonBattle();
      if (battle != null
         && battle.getEnderDragon() != null
         && !battle.getEnderDragon().isDead()
         && battle.getEnderDragon().getLocation().distanceSquared(p.getLocation()) <= 16384.0) {
         return true;
      } else {
         HydraModule hydra = HydraModule.get();
         if (hydra != null) {
            for (HydraFight f : hydra.fights.values()) {
               if (f.home.getWorld().equals(p.getWorld()) && f.home.distanceSquared(p.getLocation()) <= 16384.0) {
                  return true;
               }
            }
         }

         return !p.getWorld()
            .getNearbyEntities(
               p.getLocation(),
               96.0,
               96.0,
               96.0,
               e -> e instanceof LivingEntity && (e.getPersistentDataContainer().has(BossModule.BOSS) || e.getScoreboardTags().contains("eventyr_worldboss"))
            )
            .isEmpty();
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void fresh(ChunkLoadEvent event) {
      if (event.isNewChunk() && event.getWorld().getEnvironment() == Environment.THE_END) {
         Chunk chunk = event.getChunk();
         if (Math.floorMod(chunk.getX() * 7349 + chunk.getZ() * 9151, 7) == 0) {
            int x = (chunk.getX() << 4) + 8;
            int z = (chunk.getZ() << 4) + 8;
            int y = event.getWorld().getHighestBlockYAt(x, z);
            Block floor = event.getWorld().getBlockAt(x, y, z);
            if (floor.getType() == Material.END_STONE && y >= 40 && y <= 100 && chunk.getTileEntities().length <= 0) {
               for (int dx = -3; dx <= 3; dx++) {
                  for (int dz = -3; dz <= 3; dz++) {
                     for (int dy = 1; dy <= 4; dy++) {
                        Material m = floor.getRelative(dx, dy, dz).getType();
                        if (!m.isAir() && m != Material.CHORUS_PLANT && m != Material.CHORUS_FLOWER) {
                           return;
                        }
                     }
                  }
               }

               for (int dx : new int[]{-1, 1}) {
                  Block base = floor.getRelative(dx, 0, 0);
                  Block target = base.getRelative(0, 1, 0);
                  if (base.getType() == Material.END_STONE && target.getType().isAir()) {
                     target.setType(Material.AMETHYST_CLUSTER, false);
                  }
               }
            }
         }
      }
   }
}
