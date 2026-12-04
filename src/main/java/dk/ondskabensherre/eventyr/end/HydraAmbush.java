package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Particle.DustOptions;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class HydraAmbush {
   static final int DURATION = 280;
   private final HydraFight f;
   private final Location fall;
   private final Location below;
   private final List<HydraBeam> rays = new ArrayList<>();
   private final Set<UUID> listeners = new HashSet<>();
   private int tick;

   HydraAmbush(HydraFight fight) {
      this.f = fight;
      Vector outward = this.f.home.toVector().setY(0);
      if (outward.lengthSquared() < 1.0) {
         outward = new Vector(1, 0, 0);
      }

      outward.normalize();
      this.fall = this.f.home.clone().add(outward.clone().multiply(19)).add(0.0, 13.0, 0.0);
      this.below = this.f.home.clone().add(outward.multiply(12)).add(0.0, -22.0, 0.0);
      if (!this.fall.isChunkLoaded() || !this.below.isChunkLoaded()) {
         throw new IllegalStateException("Ambush shore is not loaded");
      }
   }

   boolean tick() {
      this.tick++;
      if (this.tick >= 36 && this.tick <= 119) this.f.spectacle.emergence(this.tick - 35, this.f.fighters());
      List<Player> audience = this.f.home.getWorld().getPlayers().stream().filter(px -> px.getLocation().distanceSquared(this.f.home) < 36864.0).toList();

      for (Player p : audience) {
         if (this.listeners.add(p.getUniqueId())) {
            AudioModule.music(p, "hydra_ambush");
            title(p, "Something answers the dragon's fall...", "Look to the shore. The void is waking.");
         }
      }

      if (this.tick < 208) {
         double approach = Math.clamp((this.tick - 20) / 65.0, 0.0, 1.0);
         Location at = this.fall.clone().add(0.0, 4.0 * (1.0 - approach), 0.0);
         if (this.tick > 105) {
            at.add(Math.sin(this.tick * 0.42) * 0.65, Math.sin(this.tick * 0.31) * 0.45, 0.0);
         }

         at.setYaw((float)(this.f.home.getYaw() + 180.0F + Math.sin(this.tick * 0.16) * 12.0));
         if (!this.f.dragon.teleport(at)) {
            throw new IllegalStateException("Dragon refused cinematic positioning");
         }

         if (this.tick == 1) {
            try {
               this.f
                  .module
                  .journal
                  .put(new HydraJournal.Entry(this.f.home.getWorld().getUID(), this.f.dragon.getUniqueId(), at.getBlockX() >> 4, at.getBlockZ() >> 4, false));
            } catch (IOException var13) {
               throw new IllegalStateException("Cannot persist dragon cinematic position", var13);
            }
         }
      }

      double rise = Math.clamp((this.tick - 35) / 55.0, 0.0, 1.0);
      Location body = this.below.clone().add(0.0, rise * 22.0, 0.0);
      if (this.tick > 210) {
         double shore = Math.clamp((this.tick - 210) / 55.0, 0.0, 1.0);
         body = this.below.clone().add(this.f.home.toVector().subtract(this.below.toVector()).multiply(shore));
      }

      body.setYaw(this.f.home.getYaw());
      this.f.body.teleport(body);
      this.f.body.setBodyYaw(body.getYaw());

      for (int h = 0; h < 3; h++) {
         this.f.heads[h].teleport(this.f.headAt(h, false));
         this.f.heads[h].setBodyYaw(body.getYaw());
      }

      if (this.tick == 36) {
         this.f.rig.playOnce("emerge");

         for (Rig neck : this.f.necks) {
            neck.playOnce("emerge");
         }
      }

      if (this.tick == 90 || this.tick == 124 || this.tick == 158) {
         int h = (this.tick - 90) / 34;
         this.f.necks[h].playOnce("roar");
         this.rays.add(new HydraBeam(h, this.f.headAt(h, false), this.fall.clone().add(0.0, 1.0, 0.0)));
         this.sound(audience, Sound.ENTITY_ENDER_DRAGON_HURT, 1.5F, 0.55F);
      }

      for (int h = 0; h < this.rays.size(); h++) {
         int elapsed = this.tick - (90 + h * 34);
         if (elapsed < 24) {
            this.rays.get(h).show(44 + elapsed, this.f.id);
            if (this.tick % 4 == 0) {
               this.rays.get(h).particles(audience, 44 + elapsed);
            }
         } else {
            this.rays.get(h).clear();
         }
      }

      if (this.tick == 18 || this.tick == 80 || this.tick == 178) {
         this.sound(audience, this.tick == 178 ? Sound.ENTITY_ENDER_DRAGON_DEATH : Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.6F, 0.5F);

         for (Player px : audience) {
            px.sendHurtAnimation(this.tick == 80 ? 70.0F : -70.0F);
            if (!px.hasPotionEffect(PotionEffectType.DARKNESS)) {
               px.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 30, 0, false, false, false));
            }
         }
      }

      if (this.tick == 208) {
         for (Player pxx : audience) {
            pxx.spawnParticle(Particle.EXPLOSION_EMITTER, this.fall, 1, 0.0, 0.0, 0.0, 0.0);
            pxx.spawnParticle(Particle.REVERSE_PORTAL, this.fall, 48, 7.0, 4.0, 7.0, 0.18);
            pxx.sendHurtAnimation(90.0F);
         }

         this.f.dragon.setInvisible(true);
         this.sound(audience, Sound.ENTITY_WITHER_SPAWN, 1.2F, 0.55F);
      }

      if (this.tick % 4 == 0) {
         for (Player pxx : audience) {
            Location boil = this.below.clone().add(0.0, 20.0, 0.0);

            for (int k = 0; k < 16; k++) {
               double a = k * Math.PI / 8.0 + this.tick * 0.045;
               double r = 5.0 + Math.sin(this.tick * 0.08) * 2.0;
               pxx.spawnParticle(
                  Particle.DUST,
                  boil.clone().add(Math.cos(a) * r, Math.sin(a * 3.0 + this.tick * 0.1), Math.sin(a) * r),
                  1,
                  0.0,
                  0.0,
                  0.0,
                  0.0,
                  new DustOptions(Color.fromRGB(k % 2 == 0 ? 8382975 : 11894271), 1.8F)
               );
            }
         }
      }

      if (this.tick == 260) {
         this.f.rig.playOnce("roar");

         for (Rig neck : this.f.necks) {
            neck.playOnce("roar");
         }

         this.sound(audience, Sound.ITEM_GOAT_HORN_SOUND_0, 2.0F, 0.5F);
         this.sound(audience, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.8F, 0.5F);

         for (Player pxx : audience) {
            title(pxx, "HYDRA", "Pyre. Rime. Null. Burn the severed heads.");
         }
      }

      return this.tick >= 280;
   }

   private static void title(Player p, String title, String subtitle) {
      p.showTitle(
         Title.title(
            Component.text(title, NamedTextColor.LIGHT_PURPLE),
            Component.text(subtitle, NamedTextColor.GRAY),
            Times.times(Duration.ofMillis(300L), Duration.ofSeconds(3L), Duration.ofMillis(700L))
         )
      );
   }

   private void sound(List<Player> players, Sound sound, float volume, float pitch) {
      for (Player p : players) {
         p.playSound(p.getLocation(), sound, volume, pitch);
      }
   }

   boolean owns(Entity entity) {
      return this.rays.stream().anyMatch(ray -> ray.owns(entity));
   }

   void clear() {
      this.rays.forEach(HydraBeam::clear);
      this.rays.clear();

      for (UUID id : this.listeners) {
         Player p = Bukkit.getPlayer(id);
         if (p != null) {
            AudioModule.music(p, "stop");
         }
      }

      this.listeners.clear();
   }
}
