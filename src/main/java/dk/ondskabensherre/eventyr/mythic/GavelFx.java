package dk.ondskabensherre.eventyr.mythic;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.ItemDisplay.ItemDisplayTransform;
import org.bukkit.inventory.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class GavelFx {
   static final int GOLD = 16767609;
   static final int WHITE = 16775647;

   private GavelFx() {
   }

   static ItemDisplay model(Cine.Cast c, Location at, String name, float scale) {
      return !c.room(1) ? null : reserved(c, at, name, scale);
   }

   static ItemDisplay reserved(Cine.Cast c, Location at, String name, float scale) {
      ItemStack art = new ItemStack(Material.PAPER);
      art.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr:" + name));
      ItemDisplay d = MFx.own(c.p, MFx.item(MFx.flat0(at), art, scale));
      d.setItemDisplayTransform(ItemDisplayTransform.FIXED);
      d.setDisplayWidth(48.0F);
      d.setDisplayHeight(48.0F);
      d.setViewRange(3.0F);
      d.setShadowRadius(0.0F);
      d.setShadowStrength(0.0F);
      return d;
   }

   static void pose(Display d, Location at, float size, float yaw, float roll, int ticks) {
      if (d != null && d.isValid()) {
         d.teleport(MFx.flat0(at));
         MFx.shape(d, new Vector3f(), new Quaternionf().rotateY(yaw).rotateZ(roll), new Vector3f(size), ticks);
      }
   }

   static void stamp(Cine.Cast c, final Location at, final double radius, String word) {
      final ItemDisplay seal = model(c, at.clone().add(0.0, 0.08, 0.0), "court_seal", 0.05F);
      final TextDisplay text = c.room(1) ? MFx.own(c.p, Gavel.label(at.clone().add(0.0, 1.2, 0.0), word, 16767609)) : null;
      MFx.start(c.p, new MFx.Effect() {
         @Override
         public boolean tick(int age) {
            if (age < 20 && at.isChunkLoaded()) {
               float size = (float)(radius / 1.3 * Math.min(1.0, (age + 1) / 5.0));
               GavelFx.pose(seal, at.clone().add(0.0, 0.08, 0.0), size, 0.0F, 0.0F, 1);
               if (text != null) {
                  MFx.shape(text, new Vector3f(0.0F, age * 0.025F, 0.0F), new Quaternionf(), new Vector3f(age < 15 ? 1.1F : (20 - age) / 5.0F), 1);
               }

               return true;
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            MFx.remove(seal);
            MFx.remove(text);
         }
      });
      MFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.8F, 0.65F);
      MFx.sound(at, Sound.BLOCK_BELL_USE, 0.7F, 1.4F);
   }

   static void strike(Cine.Cast c, final Location at, final int step) {
      final float size = step == 3 ? 3.2F : 1.7F;
      final ItemDisplay hammer = model(c, at, "court_gavel", size);
      MFx.start(
         c.p,
         new MFx.Effect() {
            @Override
            public boolean tick(int age) {
               if (age < 9 && at.isChunkLoaded()) {
                  float t = Math.min(1.0F, age / 4.0F);
                  GavelFx.pose(
                     hammer, at.clone().add(0.0, 1.0 + (1.0F - t) * (step == 3 ? 3.0 : 1.5), 0.0), size, 0.0F, (step == 1 ? -1 : 1) * (1.0F - t) * 1.1F, 1
                  );
                  return true;
               } else {
                  return false;
               }
            }

            @Override
            public void end() {
               MFx.remove(hammer);
            }
         }
      );
      if (step < 3) {
         stamp(c, at, 1.4, step == 1 ? "GUILTY" : "CONDEMNED");
      }
   }

   static void objection(final Cine.Cast c) {
      final ItemDisplay balance = model(c, c.p.getEyeLocation(), "court_scales", 0.01F);
      MFx.start(c.p, new MFx.Effect() {
         @Override
         public boolean tick(int age) {
            if (age < 20 && c.p.getLocation().isChunkLoaded()) {
               Location at = c.p.getEyeLocation().add(c.p.getEyeLocation().getDirection().multiply(1.5));
               GavelFx.pose(balance, at, 1.8F * Math.min(1.0F, (age + 1) / 3.0F), (float)Math.toRadians(-c.p.getYaw()), (float)Math.sin(age * 0.45) * 0.06F, 1);
               return true;
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            MFx.remove(balance);
         }
      });
      stamp(c, c.p.getLocation(), 2.5, "OBJECTION!");
   }

   static void order(Cine.Cast c, final Location at, final double radius) {
      final List<ItemDisplay> jury = new ArrayList<>();

      for (int i = 0; i < 3; i++) {
         double a = i * Math.PI * 2.0 / 3.0;
         jury.add(model(c, at.clone().add(Math.sin(a) * radius, 0.0, Math.cos(a) * radius), "court_juror", 0.01F));
      }

      MFx.start(c.p, new MFx.Effect() {
         @Override
         public boolean tick(int age) {
            if (age < 22 && at.isChunkLoaded()) {
               float rise = Math.min(1.0F, (age + 1) / 5.0F);
               float fade = Math.min(1.0F, (22 - age) / 5.0F);

               for (int i = 0; i < jury.size(); i++) {
                  double a = i * Math.PI * 2.0 / 3.0;
                  GavelFx.pose(jury.get(i), at.clone().add(Math.sin(a) * radius, 0.8 + rise, Math.cos(a) * radius), 1.5F * fade, (float)a, 0.0F, 1);
               }

               return true;
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            jury.forEach(MFx::remove);
         }
      });
      stamp(c, at, radius, "ORDER IN THE COURT");
   }

   static final class Courtroom {
      final Location center;
      final List<ItemDisplay> all = new ArrayList<>();
      final List<ItemDisplay> arches = new ArrayList<>();
      final List<ItemDisplay> jury = new ArrayList<>();
      final List<ItemDisplay> chains = new ArrayList<>();
      final ItemDisplay judge;
      final ItemDisplay seal;
      final float yaw;

      Courtroom(Cine.Cast c, Location center) {
         this.center = center.clone();
         this.yaw = (float)Math.toRadians(-center.getYaw());

         for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            ItemDisplay d = GavelFx.model(c, center.clone().add(Math.sin(a) * 11.0, -5.0, Math.cos(a) * 11.0), "court_arch", 3.0F);
            this.arches.add(d);
            this.all.add(d);
         }

         this.judge = GavelFx.model(c, this.local(0.0, -3.0, 10.0), "court_judge", 4.5F);
         this.all.add(this.judge);

         for (int i = 0; i < 4; i++) {
            ItemDisplay d = GavelFx.model(c, this.local(i < 2 ? -8.0 : 8.0, -1.8, 2 + i % 2 * 3), "court_juror", 1.8F);
            this.jury.add(d);
            this.all.add(d);
         }

         this.seal = GavelFx.model(c, center.clone().add(0.0, 0.08, 0.0), "court_seal", 8.0F);
         this.all.add(this.seal);

         for (int i = 0; i < 2; i++) {
            ItemDisplay d = GavelFx.model(c, center, "court_chain", 0.01F);
            this.chains.add(d);
            this.all.add(d);
         }
      }

      Location local(double x, double y, double z) {
         return this.center.clone().add(x * Math.cos(this.yaw) + z * Math.sin(this.yaw), y, -x * Math.sin(this.yaw) + z * Math.cos(this.yaw));
      }

      void tick(int age, Location accused) {
         float rise = (float)(1.0 - Math.pow(1.0 - Math.min(1.0, age / 35.0), 3.0));

         for (int i = 0; i < this.arches.size(); i++) {
            double a = i * Math.PI / 4.0;
            GavelFx.pose(
               this.arches.get(i), this.center.clone().add(Math.sin(a) * 11.0, 4.3 - 10.0F * (1.0F - rise), Math.cos(a) * 11.0), 3.0F, (float)a, 0.0F, 2
            );
         }

         GavelFx.pose(this.judge, this.local(0.0, 9.0F - 12.0F * (1.0F - rise), 10.0), 4.5F, this.yaw, 0.0F, 2);

         for (int i = 0; i < this.jury.size(); i++) {
            Location at = this.local(i < 2 ? -8.0 : 8.0, 3.2 - 5.0F * (1.0F - rise), 2 + i % 2 * 3);
            double turn = age < 30 ? 0.0 : Math.min(1.0, (age - 30) / 10.0);
            float toward = (float)Math.atan2(at.getX() - accused.getX(), at.getZ() - accused.getZ());
            GavelFx.pose(this.jury.get(i), at, 1.8F, (float)(toward * turn), 0.0F, 2);
         }

         for (int i = 0; i < 2; i++) {
            GavelFx.pose(this.chains.get(i), accused.clone().add(i == 0 ? -1.0 : 1.0, 2.1, 0.0), 1.2F, 0.0F, i == 0 ? -0.16F : 0.16F, 2);
         }
      }

      void close() {
         this.all.forEach(MFx::remove);
      }
   }
}
