package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.mob.Glow;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

final class ShadowSoldier {
   private final LivingEntity root;
   private final Map<EquipmentSlot, ItemStack> armor = new EnumMap<>(EquipmentSlot.class);
   private final int phase;
   private ShadowStyle.Tint tint;

   ShadowSoldier(Cine.Cast cast, LivingEntity root, boolean elite) {
      this.root = root;
      this.phase = Math.floorMod(root.getUniqueId().hashCode(), 20);
      playerSize(root);
      this.tint = ShadowStyle.tint(root);
      root.setInvisible(false);
      Glow.apply(root, String.format("#%06X", ShadowStyle.tint(root) == ShadowStyle.Tint.VOID_VIOLET ? 11141290 : ShadowStyle.tint(root).rgb));
      if (humanoid(root)) {
         for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack worn = root.getEquipment() == null ? null : root.getEquipment().getItem(slot);
            if (slot != EquipmentSlot.HEAD || worn == null || worn.getType().isAir() || worn.getType().name().endsWith("_HELMET")) {
               this.armor.put(slot, new ItemStack(Material.AIR));
            }
         }

         this.showArmor();
      }
   }

   static void playerSize(LivingEntity entity) {
      AttributeInstance scale = entity.getAttribute(Attribute.SCALE);
      if (scale != null) {
         double original = ShadowStyle.originalScale(entity);

         for (AttributeModifier modifier : List.copyOf(scale.getModifiers())) {
            scale.removeModifier(modifier);
         }

         double wanted = Math.max(0.0625, Math.min(16.0, original * ShadowStyle.size(entity))) /* 16 = vanilla SCALE cap; owner sets the real max with /shadows set max_scale */;
         if (Math.abs(scale.getBaseValue() - wanted) > 1.0E-6) {
            scale.setBaseValue(wanted);
         }
      }
   }

   static boolean humanoid(LivingEntity entity) {
      return switch (entity.getType()) {
         case ZOMBIE, HUSK, DROWNED, ZOMBIE_VILLAGER, ZOMBIFIED_PIGLIN, SKELETON, STRAY, BOGGED, WITHER_SKELETON, PIGLIN, PIGLIN_BRUTE -> true;
         default -> false;
      };
   }

   private void shade(EquipmentSlot slot, Material leather) {
      ItemStack original = this.root.getEquipment() == null ? null : this.root.getEquipment().getItem(slot);
      if (slot != EquipmentSlot.HEAD || original == null || original.getType().isAir() || original.getType().name().endsWith("_HELMET")) {
         ItemStack copy = new ItemStack(leather);
         copy.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(Color.fromRGB(ShadowStyle.armorColor(this.root))));
         this.armor.put(slot, copy);
      }
   }

   void tick(long now, long born) {
      if (this.root.isValid()) {
         playerSize(this.root);
         if (this.tint != ShadowStyle.tint(this.root)) {
            this.tint = ShadowStyle.tint(this.root);
            Glow.apply(this.root, String.format("#%06X", this.tint == ShadowStyle.Tint.VOID_VIOLET ? 11141290 : this.tint.rgb));

            for (ItemStack item : this.armor.values()) {
               item.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(Color.fromRGB(ShadowStyle.armorColor(this.root))));
            }

            this.showArmor();
         }

         if ((now + this.phase) % 8L == 0L) {
            Location feet = this.root.getLocation().add(0.0, 0.08, 0.0);
            MFx.fx(Particle.SMOKE, feet, 1, 0.16, 0.005);
            MFx.dust(feet, this.tint == ShadowStyle.Tint.VOID_VIOLET ? 1444645 : this.tint.rgb, 0.65F, 1, 0.16);
            if ((now + this.phase) % 16L == 0L) {
               MFx.fx(Particle.SOUL, feet, 1, 0.1, 0.005);
            }
         }

         if ((now + this.phase) % 4L == 0L && !this.root.isInvisible()) {
            double height = Math.max(0.3, Math.min(2.4, this.root.getHeight()));
            double radius = Math.max(0.18, Math.min(0.65, this.root.getWidth() * 0.55));

            for (int i = 0; i < 3; i++) {
               double angle = now * 0.11 + i * 2.094;
               Location body = this.root.getLocation().add(Math.cos(angle) * radius, height * (0.2 + i * 0.3), Math.sin(angle) * radius);
               MFx.dust(body, this.tint == ShadowStyle.Tint.VOID_VIOLET ? 656914 : this.tint.rgb, 0.95F, 1, 0.035);
               if (i == 1) {
                  MFx.fx(Particle.SMOKE, body, 1, 0.06, 0.002);
               }
            }
         }

         if ((now + this.phase) % 20L == 0L) {
            this.showArmor();
         }
      }
   }

   private void showArmor() {
      if (!this.armor.isEmpty()) {
         for (Player viewer : this.root.getWorld().getPlayers()) {
            if (viewer.getLocation().distanceSquared(this.root.getLocation()) <= 4096.0) {
               viewer.sendEquipmentChange(this.root, this.armor);
            }
         }
      }
   }

   void close() {
      Glow.clear(this.root);
   }

   static void arise(Cine.Cast cast, Location at) {
      Location base = at.clone();
      MFx.start(cast.p, age -> {
         if (age < 32 && base.isChunkLoaded()) {
            if (age % 2 == 0) {
               for (int i = 0; i < 2; i++) {
                  double angle = age * 0.28 + Math.PI * i;
                  double radius = 0.9 * (1.0 - age / 32.0);
                  Location curl = base.clone().add(Math.cos(angle) * radius, age * 0.035, Math.sin(angle) * radius);
                  MFx.dust(curl, 1444645, 0.9F, 1, 0.0);
                  MFx.dust(curl.clone().add(0.0, 0.04, 0.0), 11358975, 0.45F, 1, 0.0);
               }
            }

            if (age == 18) {
               MythicVisuals.contact(cast, base, 1.2, MythicVisuals.Theme.MONARCH, false);
            }

            return true;
         } else {
            return false;
         }
      });
   }
}
