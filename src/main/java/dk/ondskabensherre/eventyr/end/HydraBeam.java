package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Particle.DustOptions;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.entity.ItemDisplay.ItemDisplayTransform;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class HydraBeam {
   static final int WARNING = 44;
   static final int DURATION = 24;
   static final int DISPLAYS = 3;
   static final int PARTICLES = 48;
   final int head;
   final Location mouth;
   final Location end;
   final HydraShape lane;
   final List<ItemDisplay> displays = new ArrayList<>();
   final List<String> models = new ArrayList<>();
   private static final String[] ELEMENTS = new String[]{"fire", "frost", "void"};
   private static final String[] PARTS = new String[]{"core", "sheath", "ribbon"};

   HydraBeam(int head, Location mouth, Vector direction, double floor) {
      this.head = head;
      this.mouth = mouth.clone();
      Vector d = direction.clone().setY(0).normalize();
      this.lane = new HydraShape(HydraShape.Kind.LANE, mouth.getX(), floor, mouth.getZ(), d.getX(), d.getZ(), 24.0);
      this.end = mouth.clone().add(d.multiply(24));
      this.end.setY(floor + 0.25);
   }

   HydraBeam(int head, Location mouth, Location target) {
      this.head = head;
      this.mouth = mouth.clone();
      this.end = target.clone();
      Vector d = target.toVector().subtract(mouth.toVector()).setY(0);
      if (d.lengthSquared() < 0.01) {
         d = new Vector(0, 0, 1);
      }

      d.normalize();
      this.lane = new HydraShape(HydraShape.Kind.LANE, mouth.getX(), mouth.getY(), mouth.getZ(), d.getX(), d.getZ(), 24.0);
   }

   boolean owns(Entity e) {
      return this.displays.contains(e);
   }

   void show(int elapsed, UUID owner) {
      this.show(elapsed, owner, null);
   }

   void show(int elapsed, UUID owner, LivingEntity shadow) {
      boolean firing = elapsed >= 44;
      if (this.displays.isEmpty()) {
         for (String part : PARTS) {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            meta.setItemModel(Keys.key("hydra_beam_" + ELEMENTS[this.head] + "_" + part));
            item.setItemMeta(meta);
            ItemDisplay display = this.mouth.getWorld().spawn(this.mouth, ItemDisplay.class, d -> {
               if (shadow != null) {
                  ShadowArmy.link(d, shadow);
               }

               d.setPersistent(false);
               d.setGravity(false);
               d.setInvulnerable(true);
               d.getPersistentDataContainer().set(HydraModule.PART, PersistentDataType.STRING, owner.toString());
               d.setItemStack(item);
               d.setItemDisplayTransform(ItemDisplayTransform.NONE);
               d.setBrightness(new Brightness(15, 15));
               d.setViewRange(1.8F);
               d.setShadowRadius(0.0F);
               d.setTeleportDuration(2);
               d.setDisplayWidth(32); d.setDisplayHeight(32);
               d.setInterpolationDuration(2);
            });
            this.displays.add(display);
            this.models.add(part);
         }
      }

      Vector ray = this.end.toVector().subtract(this.mouth.toVector());
      float length = (float)ray.length();
      Quaternionf aim = new Quaternionf()
         .rotationTo(new Vector3f(0.0F, 0.0F, 1.0F), new Vector3f((float)ray.getX(), (float)ray.getY(), (float)ray.getZ()).normalize());
      Location center = firing ? this.mouth.clone().add(ray.multiply(0.5)) : this.mouth;
      float pulse = (float)(1.0 + 0.035 * Math.sin(elapsed * 0.8));

      for (int i = 0; i < this.displays.size(); i++) {
         if (i == 1 && !firing) {
            if (!this.models.get(i).equals("lane")) {
               ItemStack item = new ItemStack(Material.PAPER);
               item.editMeta(meta -> meta.setItemModel(Keys.key("hydra93_lane_" + ELEMENTS[this.head])));
               this.displays.get(i).setItemStack(item); this.models.set(i, "lane");
            }
            this.displays.get(i).teleport(new Location(this.mouth.getWorld(),
                  this.lane.x() + this.lane.dx()*12, this.lane.y()+.08, this.lane.z()+this.lane.dz()*12));
            this.displays.get(i).setInterpolationDelay(0);
            this.displays.get(i).setTransformation(new Transformation(new Vector3f(),
                  new Quaternionf().rotateY((float)Math.atan2(this.lane.dx(),this.lane.dz())),
                  new Vector3f(3.6f,1,24),new Quaternionf()));
         } else if (i == 1 && elapsed >= 48) {
            if (!this.models.get(i).equals("impact")) {
               ItemStack item = new ItemStack(Material.PAPER);
               ItemMeta meta = item.getItemMeta();
               meta.setItemModel(Keys.key("hydra_beam_" + ELEMENTS[this.head] + "_impact"));
               item.setItemMeta(meta);
               this.displays.get(i).setItemStack(item);
               this.models.set(i, "impact");
            }

            float beat = Math.clamp((elapsed - 44 - 4) / 20.0F, 0.0F, 1.0F);
            float radius = this.head == 2 ? 3.4F * (1.0F - beat) + 0.5F : (this.head == 1 ? 3.8F : 2.2F);
            this.displays.get(i).teleport(this.end.clone().add(0.0, this.head == 0 ? 1.65 : 0.65, 0.0));
            this.displays.get(i).setInterpolationDelay(0);
            this.displays
               .get(i)
               .setTransformation(
                  new Transformation(
                     new Vector3f(),
                     new Quaternionf().rotateY(elapsed * 0.08F),
                     new Vector3f(radius * pulse, this.head == 0 ? 3.8F : 1.8F, radius * pulse),
                     new Quaternionf()
                  )
               );
         } else {
            if (i == 1 && this.models.get(i).equals("lane")) {
               ItemStack item = new ItemStack(Material.PAPER);
               item.editMeta(meta -> meta.setItemModel(Keys.key("hydra_beam_" + ELEMENTS[this.head] + "_sheath")));
               this.displays.get(i).setItemStack(item); this.models.set(i,"sheath");
            }
            float width = (firing ? new float[]{0.94F, 1.52F, 1.58F}[i] : new float[]{1.1F, 2.35F, 2.55F}[i] * (0.35F + 0.65F * elapsed / 44.0F)) * pulse;
            this.displays.get(i).teleport(center);
            this.displays.get(i).setInterpolationDelay(0);
            this.displays
               .get(i)
               .setTransformation(
                  new Transformation(
                     new Vector3f(),
                     new Quaternionf(aim).rotateZ(elapsed * (i == 2 ? 0.17F : 0.035F)),
                     new Vector3f(width, width, firing ? length : width),
                     new Quaternionf()
                  )
               );
         }
      }
   }

   void particles(List<Player> players, int elapsed) {
      boolean fire = elapsed >= 44;
      DustOptions dust = new DustOptions(Color.fromRGB(HydraFight.COLORS[this.head]), 1.1F);
      Vector ray = this.end.toVector().subtract(this.mouth.toVector());
      Vector axis = ray.clone().normalize();
      Vector right = new Vector(axis.getZ(), 0.0, -axis.getX()).normalize();
      Vector up = axis.clone().crossProduct(right).normalize();

      for (Player p : players) {
         if (!fire) {
            for (int k = 0; k < 12; k++) {
               double a = k * Math.PI / 6.0 + elapsed * 0.13;
               double r = 1.7 * (1.0 - elapsed / 44.0) + 0.45;
               Location at = this.mouth.clone().add(right.clone().multiply(Math.cos(a) * r)).add(up.clone().multiply(Math.sin(a) * r));
               p.spawnParticle(Particle.DUST, at, 1, 0.0, 0.0, 0.0, 0.0, dust);
            }
         } else {
            for (int k = 0; k < 12; k++) {
               double t = k / 11.0;
               double a = t * Math.PI * 12.0 + elapsed * 0.25;
               Location at = this.mouth.clone().add(ray.clone().multiply(t));
               p.spawnParticle(this.head == 0 ? Particle.FLAME : (this.head == 1 ? Particle.SNOWFLAKE : Particle.END_ROD), at, 1, 0.13, 0.13, 0.13, 0.02);
               p.spawnParticle(
                  Particle.DUST,
                  at.clone().add(right.clone().multiply(Math.cos(a) * 0.7)).add(up.clone().multiply(Math.sin(a) * 0.7)),
                  1,
                  0.0,
                  0.0,
                  0.0,
                  0.0,
                  dust
               );
            }

            double beat = Math.clamp((elapsed - 44) / 24.0, 0.0, 1.0);

            for (int k = 0; k < 8; k++) {
               double a = k * Math.PI / 4.0;
               double r = this.head == 2 ? 2.5 * (1.0 - beat) + 0.25 : 1.0 + beat * 1.8;
               p.spawnParticle(Particle.DUST, this.end.clone().add(Math.cos(a) * r, 0.1, Math.sin(a) * r), 1, 0.0, 0.0, 0.0, 0.0, dust);
            }

            for (int k = 0; k < 12; k++) {
               double a = k / 3 * Math.PI / 2.0 + beat * 0.4;
               double t = (k % 3 + 1) / 3.0;

               Location impact = switch (this.head) {
                  case 0 -> this.end.clone().add(Math.cos(a) * t * 0.7, t * 3.8, Math.sin(a) * t * 0.7);
                  case 1 -> this.end.clone().add(Math.cos(a) * t * 1.8, (1.0 - t) * 2.7 + 0.2, Math.sin(a) * t * 1.8);
                  default -> this.end.clone().add(Math.cos(a) * (1.2 + beat * 2.0), 0.3 + Math.sin(t * Math.PI) * 0.4, Math.sin(a) * (1.2 + beat * 2.0));
               };
               p.spawnParticle(
                  this.head == 0 ? Particle.FLAME : (this.head == 1 ? Particle.SNOWFLAKE : Particle.REVERSE_PORTAL), impact, 1, 0.0, 0.0, 0.0, 0.015
               );
            }

            p.spawnParticle(
               this.head == 0 ? Particle.SMALL_FLAME : (this.head == 1 ? Particle.FIREWORK : Particle.END_ROD),
               this.end.clone().add(0.0, 1.0, 0.0),
               4,
               0.6,
               0.9,
               0.6,
               0.045
            );
         }
      }
   }

   void clear() {
      this.displays.forEach(Entity::remove);
      this.displays.clear();
      this.models.clear();
   }
}
