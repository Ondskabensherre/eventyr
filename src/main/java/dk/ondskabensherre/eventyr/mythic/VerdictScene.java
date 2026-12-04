package dk.ondskabensherre.eventyr.mythic;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.entity.ItemDisplay.ItemDisplayTransform;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class VerdictScene {
   private static final int RED = 16767609;
   private static final int BLUE = 16775647;
   private final Cine.Cast cast;
   private final TextDisplay[] titles = new TextDisplay[2];
   private final ItemDisplay[] plaques = new ItemDisplay[2];
   private final Location[] at = new Location[2];
   private final BlockDisplay spotlight;
   private final ItemDisplay hammer;
   private final ItemDisplay seal;
   private boolean closed;
   private boolean executing;
   private boolean fallen;
   private int selected = -1;
   private UUID choosing;
   private int choiceStarted;

   VerdictScene(Cine.Cast cast) {
      this.cast = cast;
      if (!cast.room(7)) {
         throw new IllegalStateException("Court sentencing reservation");
      } else {
         Location eye = cast.p.getEyeLocation();

         for (int i = 0; i < 2; i++) {
            this.at[i] = eye.clone();
            this.plaques[i] = GavelFx.reserved(cast, eye, "court_plaque", 0.01F);
            this.plaques[i].setBillboard(Billboard.CENTER);
            this.titles[i] = MFx.own(cast.p, Gavel.label(eye, "", 16775647));
            this.titles[i].setLineWidth(400);
            this.titles[i].setDefaultBackground(false);
            this.titles[i].setBackgroundColor(Color.fromARGB(245, 12, 16, 25));
            this.titles[i].setBrightness(new Brightness(15, 15));
            this.titles[i].setSeeThrough(true);
         }

         this.spotlight = MFx.block(cast.p, eye, Material.WHITE_STAINED_GLASS, 0.01F, 0.01F, 0.01F, null);
         this.hammer = GavelFx.reserved(cast, eye, "court_gavel", 0.01F);
         this.seal = GavelFx.reserved(cast, eye, "court_seal", 0.01F);
         this.hide();
      }
   }

   static int looking(Location eye, Location death, Location prison) {
      double best = 0.94;
      int result = -1;

      for (int i = 0; i < 2; i++) {
         Location target = i == 0 ? death : prison;
         if (eye.getWorld().equals(target.getWorld())) {
            Vector v = target.toVector().subtract(eye.toVector());
            if (!(v.lengthSquared() < 0.01)) {
               double dot = eye.getDirection().dot(v.normalize());
               if (dot > best) {
                  best = dot;
                  result = i;
               }
            }
         }
      }

      return result;
   }

   void tick(Player accused, int seconds, int age) {
      this.choice(accused, Math.min(60, seconds * 20), age);
   }

   void choice(LivingEntity accused, int ticksLeft, int age) {
      if (!this.closed) {
         if (!accused.getUniqueId().equals(this.choosing)) {
            this.choosing = accused.getUniqueId();
            this.choiceStarted = age;
            MFx.sound(accused.getLocation(), Sound.BLOCK_ANVIL_LAND, 1.3F, 0.5F);
            shock(accused.getLocation(), 5.0);
         }

         Location dock = accused.getLocation();
         Vector right = MFx.right(this.cast.p.getLocation());

         for (int i = 0; i < 2; i++) {
            this.at[i] = dock.clone().add(right.clone().multiply(i == 0 ? -4.2 : 4.2)).add(0.0, 4.6, 0.0);
         }

         int hover = looking(this.cast.p.getEyeLocation(), this.at[0], this.at[1]);
         int filled = Math.clamp((long)((ticksLeft + 4) / 5), 0, 12);
         String bar = "█".repeat(filled) + "░".repeat(12 - filled);

         for (int i = 0; i < 2; i++) {
            this.titles[i]
               .text(
                  Component.text(
                     (i == 0 ? "DEATH\nLEFT CLICK" : "PRISON\nRIGHT CLICK") + "\n" + bar + "  " + (ticksLeft + 19) / 20 + "s",
                     TextColor.color(i == 0 ? 16767609 : 16775647)
                  )
               );
            this.titles[i].teleport(this.at[i]);
            MFx.shape(this.titles[i], new Vector3f(), new Quaternionf(), new Vector3f(1.65F), 2);
            float slam = Math.min(1.0F, (age - this.choiceStarted + 1) / 5.0F);
            GavelFx.pose(this.plaques[i], this.at[i].clone().add(0.0, (1.0F - slam) * 3.0F, 0.0), hover == i ? 3.5F : 3.1F, 0.0F, 0.0F, 2);
         }

         this.spot(dock);
         if (age % 10 == 0) {
            Times times = Times.times(Duration.ZERO, Duration.ofMillis(650L), Duration.ofMillis(100L));
            this.cast
               .p
               .showTitle(
                  Title.title(
                     Component.text("FINAL VERDICT", TextColor.color(16767609)),
                     Component.text("LEFT = DEATH / RIGHT = PRISON | " + bar + " " + (ticksLeft + 19) / 20 + "s", TextColor.color(16775647)),
                     times
                  )
               );
            if (!accused.equals(this.cast.p) && accused instanceof Player accusedPlayer) {
               accusedPlayer.showTitle(
                  Title.title(
                     Component.text("YOU ARE ACCUSED", TextColor.color(16767609)),
                     Component.text("DEATH / PRISON  |  " + bar + " " + (ticksLeft + 19) / 20 + "s", TextColor.color(16775647)),
                     times
                  )
               );
            }

            MFx.sound(dock, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.55F, 0.65F);
         }

         if (hover != this.selected && hover >= 0) {
            MFx.sound(this.at[hover], Sound.BLOCK_CHAIN_PLACE, 0.35F, 1.2F);
         }

         this.selected = hover;
      }
   }

   void spot(Location dock) {
      this.spotlight.teleport(MFx.flat0(dock).add(0.0, 4.0, 0.0));
      MFx.shape(this.spotlight, new Vector3f(-0.8F, -4.0F, -0.8F), new Quaternionf(), new Vector3f(1.6F, 12.0F, 1.6F), 2);
   }

   void choose(LivingEntity accused, boolean prison, int age) {
      if (!this.closed) {
         this.titles[prison ? 1 : 0].text(Component.text(prison ? "PRISON" : "DEATH", TextColor.color(16767609)));
         MFx.sound(accused.getLocation(), Sound.BLOCK_ANVIL_HIT, 0.8F, 0.5F);
      }
   }

   static void announce(Location at, String text, int color) {
      Title title = Title.title(
         Component.text(text, TextColor.color(color)),
         Component.text("FINAL VERDICT", TextColor.color(16775647)),
         Times.times(Duration.ofMillis(50L), Duration.ofMillis(1400L), Duration.ofMillis(300L))
      );

      for (Player viewer : at.getWorld().getPlayers()) {
         if (viewer.getLocation().distanceSquared(at) <= 1024.0) {
            viewer.showTitle(title);
         }
      }
   }

   void fall(Location dock, int age) {
      if (!this.closed) {
         this.hide();
         this.spot(dock);
         float t = Math.clamp((age - 40) / 20.0F, 0.0F, 1.0F);
         float height = 18.0F * (1.0F - t * t * t);
         GavelFx.pose(this.hammer, dock.clone().add(0.0, 2.2 + height, 0.0), 5.0F, 0.0F, (1.0F - t) * -0.55F, 1);
         if (age >= 59 && !this.fallen) {
            this.fallen = true;
            shock(dock, 7.0);
            MFx.sound(dock, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5F, 0.5F);
         }

         if (this.fallen) {
            GavelFx.pose(this.seal, dock.clone().add(0.0, 0.07, 0.0), 5.5F, 0.0F, 0.0F, 1);
         }
      }
   }

   private static void shock(Location at, double radius) {
      MFx.ring(at.clone().add(0.0, 0.15, 0.0), radius, 32, l -> MFx.dust(l, 16767609, 1.5F, 1, 0.0));
   }

   void hide() {
      for (int i = 0; i < 2; i++) {
         this.titles[i].text(Component.empty());
         MFx.shape(this.plaques[i], new Vector3f(), new Quaternionf(), new Vector3f(0.001F), 1);
      }

      MFx.shape(this.spotlight, new Vector3f(), new Quaternionf(), new Vector3f(0.001F), 1);
   }

   void execute(LivingEntity victim) {
      if (!this.executing) {
         this.executing = true;
         if (!this.fallen) {
            this.fall(victim.getLocation(), 59);
         }

         MFx.start(this.cast.p, new MFx.Effect() {
            {
               Objects.requireNonNull(VerdictScene.this);
            }

            @Override
            public boolean tick(int age) {
               return age < 14;
            }

            @Override
            public void end() {
               MFx.remove(VerdictScene.this.hammer);
               MFx.remove(VerdictScene.this.seal);
            }
         });
      }
   }

   void close() {
      if (!this.closed) {
         this.closed = true;

         for (int i = 0; i < 2; i++) {
            MFx.remove(this.titles[i]);
            MFx.remove(this.plaques[i]);
         }

         MFx.remove(this.spotlight);
         if (!this.executing && this.fallen) {
            this.executing = true;
            MFx.start(this.cast.p, new MFx.Effect() {
               {
                  Objects.requireNonNull(VerdictScene.this);
               }

               @Override
               public boolean tick(int age) {
                  return age < 14;
               }

               @Override
               public void end() {
                  MFx.remove(VerdictScene.this.hammer);
                  MFx.remove(VerdictScene.this.seal);
               }
            });
         }

         if (!this.executing) {
            MFx.remove(this.hammer);
            MFx.remove(this.seal);
         }
      }
   }

   static void prison(final Player target, boolean displays) {
      MythicLocks.lock(target, 500);
      ItemStack art = new ItemStack(Material.PAPER);
      art.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr:verdict_cage"));
      final ItemDisplay cage = displays ? MFx.own(target, MFx.item(MFx.flat0(target.getLocation()).add(0.0, 7.0, 0.0), art, 1.0F)) : null;
      final TextDisplay label = displays ? MFx.own(target, Gavel.label(target.getLocation().add(0.0, 2.8, 0.0), "PRISON 25s", 16775647)) : null;
      if (cage != null) {
         cage.setItemDisplayTransform(ItemDisplayTransform.FIXED);
      }

      MFx.start(
         target,
         new MFx.Effect() {
            @Override
            public boolean tick(int age) {
               if (age < 500 && MythicLocks.locked(target) && target.getLocation().isChunkLoaded()) {
                  Location at = MFx.flat0(target.getLocation());
                  if (cage != null) {
                     cage.teleport(at.clone().add(0.0, 1.1 + Math.max(0.0, 7.0 - age * 0.7), 0.0));
                  }

                  if (label != null && age % 4 == 0) {
                     label.teleport(at.clone().add(0.0, 2.8, 0.0));
                     label.text(Component.text("▥ PRISON " + (MythicLocks.remainingMillis(target) + 999L) / 1000L + "s", TextColor.color(16775647)));
                  }

                  if (age == 10) {
                     MFx.sound(at, Sound.BLOCK_ANVIL_LAND, 1.5F, 0.5F);
                     MFx.sound(at, Sound.BLOCK_CHAIN_PLACE, 1.3F, 0.6F);
                     MFx.flash(at, 16775647);
                  }

                  if (age % 10 == 0) {
                     MFx.ring(at.clone().add(0.0, 0.15, 0.0), 0.85, 12, l -> MFx.dust(l, 16775647, 0.7F, 1, 0.0));
                  }

                  return true;
               } else {
                  return false;
               }
            }

            @Override
            public void end() {
               MFx.remove(cage);
               MFx.remove(label);
               if (target.isOnline() && !target.isDead() && target.getLocation().isChunkLoaded()) {
                  target.getWorld()
                     .spawnParticle(Particle.BLOCK, target.getLocation().add(0.0, 1.0, 0.0), 32, 0.7, 0.7, 0.7, 0.15, Material.IRON_BARS.createBlockData());
                  MFx.sound(target.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1.0F, 0.7F);
               }
            }
         }
      );
   }
}
