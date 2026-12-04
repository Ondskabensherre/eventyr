package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ReturnTickets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class ThorRewards {
   public static final String HAMMER = "fallen_mjolnir";
   public static final String METAL = "godmetal";

   private ThorRewards() {
   }

   public static boolean privateId(String id) {
      return "fallen_mjolnir".equals(id) || "godmetal".equals(id) || "fallen_skybolt".equals(id) || GodRewards.privateId(id);
   }

   public static ItemDef definition(String id) {
      if (GodRewards.privateId(id)) {
         return GodRewards.definition(id);
      } else if ("fallen_skybolt".equals(id)) {
         return ZeusRewards.definition(id);
      } else if (!privateId(id)) {
         return null;
      } else {
         ItemDef d = new ItemDef();
         d.id = id;
         d.tier = 9;
         d.rarity = "fallen_mjolnir".equals(id) ? "boss" : "legendary";
         d.element = "storm";
         d.name = "fallen_mjolnir".equals(id) ? "Fallen Mjolnir" : "Godmetal";
         d.type = "fallen_mjolnir".equals(id) ? "hammer" : "material";
         d.stats = "fallen_mjolnir".equals(id) ? Map.of("damage", 32.0, "attack_speed", 1.1, "durability", 4800.0) : Map.of();
         d.lore = "fallen_mjolnir".equals(id)
            ? "A god's last oath. F: lock a hammer mark; thunder returns after 1.6 seconds. 18s rest."
            : "T9 Armor Forge material. Four ingots and eight Star Fragments raise one T8 piece.";
         return d;
      }
   }

   static Map<String, Integer> roll(Random random) {
      Map<String, Integer> out = new LinkedHashMap<>();
      out.put("godmetal", 8 + random.nextInt(5));
      if (random.nextDouble() < 0.08) {
         out.put("fallen_mjolnir", 1);
      }

      return out;
   }

   static void award(Map<UUID, Double> contributions) {
      if (PantheonModule.enabled()) {
         contributions.forEach((id, amount) -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !(amount <= 0.0)) {
               roll(new Random()).forEach((item, count) -> ReturnTickets.give(p, ItemModule.get().create(item, count)));
            }
         });
      }
   }
}
