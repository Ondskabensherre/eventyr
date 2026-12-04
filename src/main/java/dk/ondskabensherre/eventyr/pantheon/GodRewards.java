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

public final class GodRewards {
   private static final Map<String, PantheonGod> WEAPONS = weaponIndex();

   private static Map<String, PantheonGod> weaponIndex() {
      Map<String, PantheonGod> out = new LinkedHashMap<>();
      for (PantheonGod god : PantheonGod.values())
         if (god != PantheonGod.THOR && god != PantheonGod.ZEUS) out.putIfAbsent(god.weapon, god);
      return Map.copyOf(out);
   }
   private GodRewards() {
   }

   public static PantheonGod god(String weapon) {
      return weapon == null ? null : WEAPONS.get(weapon);
   }

   public static boolean privateId(String id) {
      return god(id) != null || "hall_laurel".equals(id) || STEVE_TROPHY.equals(id);
   }

   /** Final-boss trophy: one per Steve clear per eligible fighter. Cosmetic only, like the laurel. */
   public static final String STEVE_TROPHY = "last_player_grass";

   public static ItemDef definition(String id) {
      if (STEVE_TROPHY.equals(id)) {
         ItemDef d = new ItemDef();
         d.id = id;
         d.name = "Grass Block of the Last Player";
         d.type = "material";
         d.tier = 9;
         d.rarity = "boss";
         d.stats = Map.of();
         d.lore = "Torn from the Hall floor the day Steve was only Steve again. No combat bonus.";
         return d;
      } else if ("hall_laurel".equals(id)) {
         ItemDef d = new ItemDef();
         d.id = id;
         d.name = "Laurel of the Remembered";
         d.type = "material";
         d.tier = 9;
         d.rarity = "boss";
         d.stats = Map.of();
         d.lore = "A cosmetic keepsake from the Hall. No combat bonus.";
         return d;
      } else {
         PantheonGod g = god(id);
         if (g == null) {
            return null;
         } else {
            ItemDef d = new ItemDef();
            d.id = id;
            d.tier = 9;
            d.rarity = "boss";
            d.type = g == PantheonGod.HEL ? "scythe" : g.type;

            d.name = switch (g) {
               case HEL -> "Frostbound Sickle";
               case POSEIDON -> "The Drowned Trident";
               case ANUBIS -> "Crook of Judgement";
               case RA -> "Scepter of the Dying Sun";
               default -> "An Ordinary Pickaxe";
            };

            d.element = switch (g) {
               case HEL -> "frost";
               case POSEIDON -> "water";
               case ANUBIS -> "light";
               case RA -> "fire";
               default -> "none";
            };
            d.stats = g == PantheonGod.STEVE
               ? Map.of("damage", 24.0, "attack_speed", 1.1, "mining_tier", 4.0, "mining_speed", 16.0)
               : Map.of("damage", g == PantheonGod.POSEIDON ? 30.0 : 28.0, "attack_speed", 1.1, "durability", 4800.0);

            d.lore = switch (g) {
               case HEL -> "F: Requiem. A warned sickle sweep; after striking, recover 4 HP. 24s rest.";
               case POSEIDON -> "F: King Tide. A fixed eight-block trident lane, 22 armor-aware damage. 22s rest.";
               case ANUBIS -> "F: Feather's Verdict. A fixed four-block judgement, 24 armor-aware damage. 24s rest.";
               case RA -> "F: First Dawn. A fixed five-block solar circle, 20 armor-aware damage. 26s rest.";
               default -> "F: Honest Work. A short fixed strike, 20 armor-aware damage. 20s rest.";
            };
            return d;
         }
      }
   }

   static Map<String, Integer> roll(PantheonGod god, Random random) {
      Map<String, Integer> out = new LinkedHashMap<>();
      if (god == PantheonGod.STEVE) {
         // The final god: triple Godmetal, a real shot at his pickaxe, the trophy and a laurel every time.
         out.put("godmetal", 24 + random.nextInt(13));
         if (random.nextDouble() < 0.25) {
            out.put(god.weapon, 1);
         }

         out.put(STEVE_TROPHY, 1);
         out.put("hall_laurel", 1);
         return out;
      }

      out.put("godmetal", 8 + random.nextInt(5));
      if (random.nextDouble() < 0.08) {
         out.put(god.weapon, 1);
      }

      if (random.nextDouble() < 0.12) {
         out.put("hall_laurel", 1);
      }

      return out;
   }

   static void award(PantheonGod god, Map<UUID, Double> contributions) {
      if (PantheonModule.enabled()) {
         contributions.forEach((id, amount) -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !(amount <= 0.0)) {
               roll(god, new Random()).forEach((item, count) -> ReturnTickets.give(p, ItemModule.get().create(item, count)));
            }
         });
      }
   }
}
