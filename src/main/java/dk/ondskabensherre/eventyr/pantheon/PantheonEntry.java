package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Keys;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World.Environment;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class PantheonEntry {
   static final NamespacedKey SEEN = Keys.key("pantheon_entry_seen");
   final PantheonModule module;
   final Player player;
   final Location altar;
   final ThorFight.Sky sky;
   PantheonCamera camera;
   int age;
   boolean crossed;
   boolean closed;
   final List<BlockDisplay> shards = new ArrayList<>();

   static boolean atAltar(Player p) {
      return p.getWorld().getEnvironment() == Environment.THE_END && Math.hypot(p.getLocation().getX(), p.getLocation().getZ()) <= 20.0;
   }

   PantheonEntry(PantheonModule m, Player p) {
      this.module = m;
      this.player = p;
      this.altar = p.getLocation().clone();
      this.sky = new ThorFight.Sky(p.getPlayerTimeOffset(), p.isPlayerTimeRelative(), p.getPlayerWeather());
      if (!p.getPersistentDataContainer().has(PantheonModule.RETURN)) {
         p.getPersistentDataContainer().set(PantheonModule.RETURN, PersistentDataType.STRING, PantheonModule.encode(this.altar));
         p.saveData();
      }

      try {
         this.camera = new PantheonCamera(p, this.altar, false);
         p.setPlayerTime(18000L, false);
         p.sendMessage(Component.text("The shard answers the seal beneath the End. The sky opens."));
         p.playSound(this.altar, "eventyr:music.pantheon_entry", SoundCategory.MUSIC, 0.7F, 1.0F);

         for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2.0;
            Location at = this.altar.clone().add(Math.cos(a) * 4.0, 2.0, Math.sin(a) * 4.0);
            if (at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
               BlockDisplay shard = at.getWorld()
                  .spawn(
                     at,
                     BlockDisplay.class,
                     d -> {
                        d.setBlock(Material.AMETHYST_BLOCK.createBlockData());
                        d.setPersistent(false);
                        d.setGravity(false);
                        d.addScoreboardTag("eventyr_pantheon_prop");
                        d.setViewRange(1.0F);
                        d.setTeleportDuration(2);
                        d.setInterpolationDuration(2);
                        d.setTransformation(
                           new Transformation(new Vector3f(-0.25F), new Quaternionf().rotateZ(0.65F), new Vector3f(0.5F, 1.2F, 0.5F), new Quaternionf())
                        );
                     }
                  );
               this.shards.add(shard);
            }
         }
      } catch (RuntimeException var8) {
         this.close();
         throw var8;
      }
   }

   void cross() {
      if (!this.crossed) {
         this.camera.close();
         this.camera = null;
         this.shards.forEach(Entity::remove);
         this.shards.clear();
         if (!this.module.enter(this.player, false)) {
            throw new IllegalStateException("Hall teleport cancelled; return receipt preserved");
         } else {
            this.crossed = true;
            this.camera = new PantheonCamera(this.player, new Location(this.module.world, 0.5, 98.0, 0.5), false);
         }
      }
   }

   void tick() {
      if (!this.closed) {
         if (this.player.isOnline() && !this.player.isDead() && this.player.getWorld() == (this.crossed ? this.module.world : this.altar.getWorld())) {
            this.age++;
            if (!this.crossed) {
               for (int i = 0; i < this.shards.size(); i++) {
                  double a = i * Math.PI / 2.0 + this.age * 0.035;
                  double r = 4.0 - this.age * 0.025;
                  this.shards.get(i).teleport(this.altar.clone().add(Math.cos(a) * r, 2.0 + this.age * 0.045, Math.sin(a) * r));
               }
            }

            if (this.age == 60) {
               this.cross();
            }

            Location focus = this.crossed ? new Location(this.module.world, 0.5, 98.0, 0.5) : this.altar;
            double progress = this.crossed ? (this.age - 60) / 100.0 : this.age / 60.0;
            this.camera.tick(focus, progress, false, this.crossed ? 8.0 * (1.0 - progress) : 12.0 * progress);
            if (this.age % 4 == 0) {
               for (int i = 0; i < 24; i++) {
                  double a = i * Math.PI / 12.0;
                  double r = this.crossed ? 18.0 : 3.0 + progress * 9.0;
                  PantheonAtmosphere.dust(
                     this.player,
                     focus.clone().add(Math.cos(a) * r, this.crossed ? 0.3 : 12.0 + Math.sin(a) * 2.0, Math.sin(a) * r),
                     i % 3 == 0 ? 15525119 : 10447070,
                     1.5F
                  );
               }

               this.player.spawnParticle(Particle.REVERSE_PORTAL, focus.clone().add(0.0, 6.0, 0.0), 12, 4.0, 5.0, 4.0, 0.03);
            }

            if (this.age == 24 || this.age == 52 || this.age == 64) {
               this.player.playSound(this.player.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.7F, 0.6F);
            }

            if (this.age >= 160) {
               this.player.getPersistentDataContainer().set(SEEN, PersistentDataType.BYTE, (byte)1);
               this.player.saveData();
               this.close();
               this.player
                  .sendMessage(
                     Component.text(
                        "The Hall of All Gods. /pantheon info shows your ladder (weakest god first), /pantheon road <god> walks a god-road, /pantheon challenge wakes a god, /pantheon leave takes you home."
                     )
                  );
            }
         } else {
            // Player quit, died or was moved: only this entry ends. Other players' fights are untouched.
            this.close();
         }
      }
   }

   void skip() {
      if (!this.player.getPersistentDataContainer().has(SEEN)) {
         this.player.sendMessage(Component.text("Watch the entry once before skipping a later journey."));
      } else {
         this.cross();
         this.age = 159;
      }
   }

   void close() {
      if (!this.closed) {
         this.closed = true;
         this.shards.forEach(Entity::remove);
         this.shards.clear();
         if (this.camera != null) {
            this.camera.close();
         }

         if (!this.crossed && this.player.isOnline() && !this.player.isDead() && this.player.getLocation().equals(this.altar)) {
            this.player.getPersistentDataContainer().remove(PantheonModule.RETURN);
            this.player.saveData();
         }

         this.player.setPlayerTime(this.sky.time(), this.sky.relative());
         if (this.sky.weather() == null) {
            this.player.resetPlayerWeather();
         } else {
            this.player.setPlayerWeather(this.sky.weather());
         }

         this.player.stopSound("eventyr:music.pantheon_entry", SoundCategory.MUSIC);
      }
   }
}
