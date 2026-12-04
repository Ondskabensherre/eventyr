package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public final class HydraPower {
   private static final Map<String, Double> ROTATIONS = Map.ofEntries(
      Map.entry("shadowblade_of_the_monarch", 70.64),
      Map.entry("stillwatch_hourglass", 63.99),
      Map.entry("heliarch_uplink", 72.83),
      Map.entry("skyfire_scepter", 272.48),
      Map.entry("whisperwind", 447.65),
      Map.entry("gjallar_horn_of_ending", 72.59),
      Map.entry("gavel_of_the_last_judge", 90.0),
      Map.entry("the_fools_deck", 100.0),
      Map.entry("meteorite_hammer", 25.0),
      Map.entry("turret_core_wand", 18.67)
   );

   private HydraPower() {
   }

   public static HydraPower.Estimate measure(Player p, List<LivingEntity> allies) {
      Map<String, ItemStack> hotbar = new LinkedHashMap<>();

      for (int slot = 0; slot < 9; slot++) {
         add(hotbar, p.getInventory().getItem(slot));
      }

      add(hotbar, p.getInventory().getItemInMainHand());
      double primary = 10.0;
      double swaps = 0.0;
      String best = "";
      Map<String, Double> rotations = new LinkedHashMap<>();

      for (Entry<String, ItemStack> entry : hotbar.entrySet()) {
         ItemDef d = ItemModule.defOf(entry.getValue());
         // Owner 2026-11-06: "without thinking the apocalypse in". The Apocalypse never counts toward a boss's size; its
         // stack-scaled estimate made every gear-aware boss balloon for whoever carried it.
         if (d != null && d.id.equals("apocalypse")) continue;
         if (d != null && d.isWeapon()) {
            double rotation = ROTATIONS.getOrDefault(d.id, d.stat("damage", d.stat("projectile_damage", 5.0)) * d.stat("attack_speed", 1.3) * 1.7);
            rotation = dk.ondskabensherre.eventyr.mythic.Mythic77Balance.rotation(d.id, rotation);
            if (d.id.equals("apocalypse")) {
               int stacks = p.getPersistentDataContainer().getOrDefault(Keys.key("apocalypse_stacks"), PersistentDataType.INTEGER, 0);
               int n = Math.clamp((long)stacks, 0, 100);
               double speed = d.stat("attack_speed", 0.9) + n * 0.01;
               rotation = 0.5 * ((d.stat("damage", 14.0) + n * 0.1) * speed + (n >= 10 ? 440.0 * speed * 1.25 * 8.0 / 30.0 : 0.0));
            }

            if (rotation > primary) {
               primary = rotation;
               best = d.id;
            }

            rotations.put(d.id, rotation);
         }
      }

      for (Entry<String, ItemStack> entryx : hotbar.entrySet()) {
         ItemDef d = ItemModule.defOf(entryx.getValue());
         if (d != null && d.isWeapon() && !d.id.equals(best)) {
            swaps += d.isMythic() ? 15.0 : ("secret".equals(d.rarity) ? 15.0 : ("legendary".equals(d.rarity) ? 5.0 : ("boss".equals(d.rarity) ? 4.0 : 2.0)));
         }
      }

      swaps = Math.min(60.0, swaps);
      ItemStack[] armor = p.getInventory().getArmorContents();
      double tiers = 0.0;
      double ward = 0.0;
      if (armor != null) {
         for (ItemStack s : armor) {
            ItemDef d = ItemModule.defOf(s);
            if (d != null && d.isArmor()) {
               tiers += ArmorStats.tier(s);
               ward += ArmorStats.wardOf(s);
            }
         }
      }

      double tier = tiers / 4.0;
      ward = Math.min(0.42, ward);
      double multiplier = 1.0;
      double procs = 0.0;
      List<ItemStack> worn = ArtifactModule.worn(p);

      for (ItemStack sx : worn) {
         int level = sx.getPersistentDataContainer().getOrDefault(Keys.key("artifact_level"), PersistentDataType.INTEGER, 1);
         procs += 2.0 * (1.0 + 0.3 * (Math.clamp((long)level, 1, 5) - 1));
      }

      multiplier += Math.max(0.0, ArtifactModule.value(p, "proj_damage"))
         + Math.max(0.0, ArtifactModule.value(p, "damage_mult"))
         + Math.max(0.0, ArtifactModule.value(p, "cooldown_reduction")) * 0.5;
      ItemDef hand = ItemModule.defOf(p.getInventory().getItemInMainHand());
      if (hand != null && hand.isWeapon()) {
         AttributeInstance attack = p.getAttribute(Attribute.ATTACK_DAMAGE);
         if (attack != null) {
            multiplier += Math.max(0.0, attack.getValue() - hand.stat("damage", 1.0)) / Math.max(10.0, hand.stat("damage", 10.0));
         }
      }

      double army = 0.0;
      double shadow = 0.0;
      int soldiers = 0;

      for (LivingEntity ally : allies) {
         if (p.equals(owner(ally))) {
            soldiers++;
            AttributeInstance attack = ally.getAttribute(Attribute.ATTACK_DAMAGE);
            double raw = attack == null ? 4.0 : Math.max(4.0, attack.getValue() * 0.75);
            if (ShadowArmy.isShadow(ally)) {
               shadow += raw;
            } else {
               army += raw;
            }
         }
      }

      double stored = MythicModule.hydraArmyPower(p);
      army += Math.max(Math.min(shadow, 13.2), stored);
      soldiers = Math.max(soldiers, MythicModule.hydraArmySize(p));
      double duty = Math.clamp(0.65 + 0.01 * tier + 0.08 * ward, 0.65, 0.8);
      double dps = ((primary + swaps) * multiplier + procs + army) * duty;
      List<Double> headDps = new ArrayList<>();

      for (int h = 0; h < 3; h++) {
         double compatible = rotations.isEmpty() ? 10.0 : 0.0;

         for (Entry<String, Double> entryxx : rotations.entrySet()) {
            ItemDef d = ItemModule.defOf(hotbar.get(entryxx.getKey()));
            compatible = Math.max(compatible, entryxx.getValue() * resistance(h, d.element));
         }

         double factor = primary <= 0.0 ? 1.0 : compatible / primary;
         double output = ((compatible + swaps * factor) * multiplier + procs + army) * duty;
         headDps.add(Math.max(2.5, output * Math.max(10.0, dps) / dps));
      }

      return new HydraPower.Estimate(
         primary, swaps, multiplier, procs, army, soldiers, tier, ward, worn.size(), duty, Math.max(10.0, dps), List.copyOf(headDps)
      );
   }

   public static double resistance(int head, String element) {
      return (head != 0 || !"fire".equals(element))
            && (head != 1 || !Set.of("ice", "frost").contains(Objects.toString(element, "")))
            && (head != 2 || !Set.of("void", "shadow").contains(Objects.toString(element, "")))
         ? 1.0
         : 0.25;
   }

   private static void add(Map<String, ItemStack> out, ItemStack stack) {
      String id = ItemModule.idOf(stack);
      if (id != null) {
         out.putIfAbsent(id, stack);
      }
   }

   public static Player owner(Entity e) {
      if (e == null) {
         return null;
      } else if (e instanceof Player player) {
         // 2026-11-06: a player is its own owner. This branch was missing (lost in the decompile restore), so every
         // direct player hit on the End dragon and the Hydra counted for nobody.
         return player;
      } else if (e instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
         return owner(shooter);
      } else {
         Player shadow = ShadowArmy.owner(e);
         if (shadow != null) {
            return shadow;
         } else if (e instanceof Tameable pet && pet.getOwnerUniqueId() != null) {
            return Bukkit.getPlayer(pet.getOwnerUniqueId());
         } else {
            String owner = e.getPersistentDataContainer().get(Keys.key("owner"), PersistentDataType.STRING);

            try {
               return owner == null ? null : Bukkit.getPlayer(UUID.fromString(owner));
            } catch (IllegalArgumentException var4) {
               return null;
            }
         }
      }
   }

   public static LivingEntity root(LivingEntity e) {
      String root = e.getPersistentDataContainer().get(Keys.key("monarch_shadow_root"), PersistentDataType.STRING);
      if (root != null) {
         try {
            if (Bukkit.getEntity(UUID.fromString(root)) instanceof LivingEntity living && living.isValid()) {
               return living;
            }
         } catch (IllegalArgumentException var4) {
         }
      }

      return e;
   }

   public record Estimate(
      double primary,
      double swaps,
      double multiplier,
      double procs,
      double army,
      int soldiers,
      double armorTier,
      double ward,
      int artifacts,
      double duty,
      double dps,
      List<Double> headDps
   ) {
   }
}
