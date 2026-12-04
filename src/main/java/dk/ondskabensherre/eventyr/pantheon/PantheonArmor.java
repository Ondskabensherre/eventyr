package dk.ondskabensherre.eventyr.pantheon;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.ItemLore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;

public final class PantheonArmor implements Listener {
   public static final NamespacedKey GOD = Keys.key("pantheon_armor_god");
   final Map<UUID, PantheonArmor.Shield> shields = new HashMap<>();

   public static boolean known(String god) {
      return god != null && PantheonGod.find(god) != null;
   }

   public static String theme(String god) {
      return switch (god) {
         case "thor" -> "stormforged";
         case "zeus" -> "skyking";
         case "hel" -> "gravebloom";
         case "poseidon" -> "tidebound";
         case "anubis" -> "featherweighed";
         case "ra" -> "dawnkeeper";
         default -> "survivor";
      };
   }

   public static String ability(String god) {
      return switch (god) {
         case "thor" -> "Oathguard";
         case "zeus" -> "Laurel Guard";
         case "hel" -> "Last Mercy";
         case "poseidon" -> "Breakwater";
         case "anubis" -> "Feather Ward";
         case "ra" -> "First Dawn";
         default -> "Last Stand";
      };
   }

   public static String description(String god) {
      return switch (god) {
         case "thor" -> "8 HP shield below 60% HP / 30s";
         case "zeus" -> "6 HP shield after a hit / 24s";
         case "hel" -> "6 HP shield below 50% HP / 28s";
         case "poseidon" -> "9 HP shield after a projectile / 24s";
         case "anubis" -> "5 HP shield and cleanse poison / 24s";
         case "ra" -> "5 HP shield and extinguish / 24s";
         default -> "10 HP shield below 35% HP / 45s";
      };
   }

   public static void attune(ItemStack item, String god) {
      if (known(god) && ArmorStats.tier(item) == 9 && PantheonModule.enabled()) {
         item.editPersistentDataContainer(p -> p.set(GOD, PersistentDataType.STRING, god));
         decorate(item);
      } else {
         throw new IllegalArgumentException("T9 god armor only");
      }
   }

   public static void decorate(ItemStack item) {
      ItemDef d = ItemModule.defOf(item);
      if (d != null && d.isArmor() && ArmorStats.tier(item) == 9) {
         String god = item.getPersistentDataContainer().get(GOD, PersistentDataType.STRING);
         if (known(god)) {
            String set = theme(god);
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", set + "_" + d.type));
            String typeName = d.type;

            EquipmentSlot slot = switch (typeName) {
               case "helmet" -> EquipmentSlot.HEAD;
               case "chestplate" -> EquipmentSlot.CHEST;
               case "leggings" -> EquipmentSlot.LEGS;
               default -> EquipmentSlot.FEET;
            };
            item.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(slot).assetId(Key.key("eventyr", set)).build());
            List<Component> lore = new ArrayList<>();
            ItemLore old = item.getData(DataComponentTypes.LORE);
            if (old != null) {
               for (Component line : old.lines()) {
                  if (!PlainTextComponentSerializer.plainText().serialize(line).startsWith("God armor: ")) {
                     lore.add(line);
                  }
               }
            }

            lore.add(Component.text("God armor: " + PantheonGod.find(god).display + " · " + ability(god) + ", " + description(god), NamedTextColor.GOLD));
            item.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
         }
      }
   }

   public static String fullSet(Player p) {
      String god = null;
      int count = 0;
      ItemStack[] var3 = p.getInventory().getArmorContents();
      int var4 = var3.length;
      int var5 = 0;

      while (var5 < var4) {
         ItemStack s = var3[var5];
         if (ItemModule.defOf(s) != null && ItemModule.defOf(s).isArmor() && ArmorStats.tier(s) == 9) {
            String next = s.getPersistentDataContainer().get(GOD, PersistentDataType.STRING);
            if (known(next) && (god == null || god.equals(next))) {
               god = next;
               count++;
               var5++;
               continue;
            }

            return null;
         }

         return null;
      }

      return count == 4 ? god : null;
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void absorb(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p) {
         PantheonArmor.Shield shield = this.shields.get(p.getUniqueId());
         if (shield != null) {
            if (PantheonModule.enabled() && PantheonModule.enabled() && shield.until() >= System.currentTimeMillis() && shield.god().equals(fullSet(p))) {
               double use = Math.min(shield.hp(), Math.max(0.0, e.getFinalDamage()));
               if (!(use <= 0.0)) {
                  if (e.isApplicable(DamageModifier.MAGIC)) {
                     e.setDamage(DamageModifier.MAGIC, e.getDamage(DamageModifier.MAGIC) - use);
                  } else {
                     e.setDamage(Math.max(0.0, e.getDamage() - use));
                  }

                  if (use >= shield.hp()) {
                     this.shields.remove(p.getUniqueId());
                  } else {
                     this.shields.put(p.getUniqueId(), new PantheonArmor.Shield(shield.hp() - use, shield.until(), shield.god()));
                  }
               }
            } else {
               this.shields.remove(p.getUniqueId());
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void arm(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p
         && PantheonModule.enabled()
         && PantheonModule.enabled()
         && !(e.getFinalDamage() <= 0.0)
         && !(p.getHealth() <= e.getFinalDamage())) {
         String god = fullSet(p);
         if (god != null) {
            NamespacedKey key = Keys.key("pantheon_guard_ready");
            long now = System.currentTimeMillis();
            if (p.getPersistentDataContainer().getOrDefault(key, PersistentDataType.LONG, 0L) <= now) {
               double threshold = switch (god) {
                  case "thor" -> 0.6;
                  case "hel" -> 0.5;
                  case "steve" -> 0.35;
                  default -> 1.01;
               };
               if (!(p.getHealth() - e.getFinalDamage() >= p.getAttribute(Attribute.MAX_HEALTH).getValue() * threshold)) {
                  if (!god.equals("poseidon") || e.getCause() == DamageCause.PROJECTILE) {
                     double hp = switch (god) {
                        case "thor" -> 8.0;
                        case "hel", "zeus" -> 6.0;
                        case "poseidon" -> 9.0;
                        case "steve" -> 10.0;
                        default -> 5.0;
                     };

                     long cooldown = switch (god) {
                        case "thor" -> 30000L;
                        case "hel" -> 28000L;
                        case "steve" -> 45000L;
                        default -> 24000L;
                     };
                     p.getPersistentDataContainer().set(key, PersistentDataType.LONG, now + cooldown);
                     this.shields.put(p.getUniqueId(), new PantheonArmor.Shield(hp, now + 8000L, god));
                     if (god.equals("anubis")) {
                        p.removePotionEffect(PotionEffectType.POISON);
                     }

                     if (god.equals("ra")) {
                        p.setFireTicks(0);
                     }

                     p.sendActionBar(Component.text(ability(god) + ": next " + (int)hp + " HP absorbed · 8 seconds", NamedTextColor.AQUA));
                     p.spawnParticle(Particle.END_ROD, p.getLocation().add(0.0, 1.0, 0.0), 12, 0.5, 0.7, 0.5, 0.02);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      this.shields.remove(e.getPlayer().getUniqueId());
   }

   @EventHandler
   public void death(PlayerDeathEvent e) {
      this.shields.remove(e.getEntity().getUniqueId());
   }

   @EventHandler
   public void changed(PlayerArmorChangeEvent e) {
      this.shields.remove(e.getPlayer().getUniqueId());
   }

   public void close() {
      this.shields.clear();
   }

   record Shield(double hp, long until, String god) {
   }
}
