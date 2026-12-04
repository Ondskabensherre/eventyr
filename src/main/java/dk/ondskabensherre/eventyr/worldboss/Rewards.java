package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.loot.LootModule;
import dk.ondskabensherre.eventyr.loot.LootPolicy;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.util.InfiniteBeef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

final class Rewards {
   private Rewards() {
   }

   record Pending(String boss, List<String> items) {}

   /** Each persisted !boss suffix terminates one encounter's bundle; different boss tiers must never merge. */
   static List<Pending> pending(List<String> refs) {
      List<Pending> out = new ArrayList<>();
      List<String> items = new ArrayList<>();
      for (String ref : refs) {
         if (ref.startsWith("!boss:")) {
            out.add(new Pending(ref.substring(6), List.copyOf(items)));
            items.clear();
         } else if (!ref.startsWith("!")) items.add(ref);
      }
      if (!items.isEmpty()) out.add(new Pending(null, List.copyOf(items)));
      return out;
   }

   static List<Rewards.Spoils> roll(WorldBossFight fight, String table) {
      return roll(fight, table, ThreadLocalRandom.current());
   }

   static List<Rewards.Spoils> roll(WorldBossFight fight, String table, Random rnd) {
      WorldBossDef def = fight.def;
      WorldBossDef.Rewards r = def.rewards;
      double total = 0.0;

      for (double d : fight.damage.values()) {
         total += d;
      }

      List<Entry<UUID, Double>> ranked = new ArrayList<>(fight.damage.entrySet());
      ranked.sort(Entry.<UUID, Double>comparingByValue().reversed());
      List<Rewards.Spoils> out = new ArrayList<>();
      boolean anyExclusive = false;

      for (int i = 0; i < ranked.size(); i++) {
         UUID u = ranked.get(i).getKey();
         double share = total <= 0.0 ? 0.0 : ranked.get(i).getValue() / total;
         List<String> items = new ArrayList<>();
         if (ranked.get(i).getValue() > 0.0) {
            if (r.rare_signature != null && !r.rare_signature.isEmpty() && rnd.nextDouble() < r.rare_signature_chance) {
               for (String signature : r.rare_signature) {
                  items.add(signature + ":1");
               }
            }

            if (r.mobility_signature != null && rnd.nextDouble() < r.mobility_signature_chance) {
               items.add(r.mobility_signature + ":1");
            }
         }

         if (ranked.get(i).getValue() > 0.0) {
            items.add("eventyr:" + CrateModule.bossCrateId(def.id) + ":1");
         }

         if (ranked.get(i).getValue() > 0.0) {
            MythicModule.crateDrop(u, fight.names.getOrDefault(u, ""));
         }

         if (share < fight.scaling.reward_share) {
            if (!items.isEmpty()) {
               out.add(new Rewards.Spoils(u, fight.names.getOrDefault(u, "?"), i + 1, share, items));
            }
         } else {
            for (WorldBossDef.Stack s : r.materials) {
               items.add(stack(s, rnd, fight.empowered));
            }

            int rolls = 1 + (i == 0 ? 2 : (i < 3 ? 1 : 0)) + (fight.empowered ? 1 : 0);

            for (int k = 0; k < rolls; k++) {
               if (rnd.nextDouble() < r.exclusive_chance * (fight.empowered ? 1.3 : 1.0)) {
                  String ex = exclusive(r, table, rnd, def.tier);
                  if (ex != null) {
                     items.add(ex + ":1");
                     anyExclusive = true;
                     continue;
                  }
               }

               if (!r.bonus.isEmpty()) {
                  items.add(stack(r.bonus.get(rnd.nextInt(r.bonus.size())), rnd, false));
               }
            }

            if (rnd.nextDouble() < r.legendary_chance + (i == 0 ? 0.02 : 0.0) + (fight.empowered ? 0.03 : 0.0)) {
               String leg = legendary(r, rnd, def.tier);
               if (leg != null) {
                  items.add(leg + ":1");
               }
            }

            out.add(new Rewards.Spoils(u, fight.names.getOrDefault(u, "?"), i + 1, share, items));
         }
      }

      if (!anyExclusive && !out.isEmpty()) {
         String ex = exclusive(r, table, rnd, def.tier);
         if (ex != null) {
            out.getFirst().items().add(ex + ":1");
         }
      }

      UUID winner = DamageLottery.pick(fight.damage, rnd.nextDouble());
      if (r.signature != null && winner != null) {
         Rewards.Spoils s = out.stream().filter(x -> x.player().equals(winner)).findFirst().orElse(null);
         if (s == null) {
            int rank = 1;

            for (Entry<UUID, Double> entry : ranked) {
               if (entry.getKey().equals(winner)) {
                  break;
               }

               rank++;
            }

            s = new Rewards.Spoils(winner, fight.names.getOrDefault(winner, "?"), rank, fight.damage.get(winner) / total, new ArrayList<>());
            out.add(s);
         }

         s.items().add(r.signature + ":1");
      }

      if (r.armor != null && !r.armor.isEmpty()) {
         for (Rewards.Spoils s : out) {
            if (s.share() >= fight.scaling.reward_share && rnd.nextDouble() < 0.35) {
               s.items().add(r.armor.get(rnd.nextInt(r.armor.size())) + ":1");
            }
         }
      }

      return out;
   }

   private static String stack(WorldBossDef.Stack s, Random rnd, boolean bonus) {
      int n = s.min + (s.max > s.min ? rnd.nextInt(s.max - s.min + 1) : 0);
      if (bonus) {
         n = (int)Math.ceil(n * 1.25);
      }

      return s.item + ":" + Math.max(1, n);
   }

   private static String exclusive(WorldBossDef.Rewards r, String table, Random rnd, int minimumTier) {
      if (r.exclusives.isEmpty() || !(rnd.nextDouble() < 0.65) && LootModule.get() != null) {
         LootModule loot = LootModule.get();
         if (loot != null && loot.has(table)) {
            for (ItemStack s : loot.roll(table, rnd)) {
               String id = ItemModule.idOf(s);
               ItemDef item = id == null ? null : Eventyr.get().content().items.get(id);
               if (item != null && (item.isArmor() || item.tier >= minimumTier)) {
                  return "eventyr:" + id;
               }
            }
         }

         return r.exclusives.isEmpty() ? null : r.exclusives.get(rnd.nextInt(r.exclusives.size()));
      } else {
         return r.exclusives.get(rnd.nextInt(r.exclusives.size()));
      }
   }

   private static String legendary(WorldBossDef.Rewards r, Random rnd, int minimumTier) {
      Set<String> own = new HashSet<>(r.exclusives);
      List<String> pool = new ArrayList<>();

      for (ItemDef d : Eventyr.get().content().items.values()) {
         if (d.tier >= minimumTier && !LootPolicy.lateTool(d) && !LootPolicy.dedicated(d) && "legendary".equals(d.rarity) && !d.isMythic() && !"worldboss".equals(d.sourceKind())) {
            String kind = d.sourceKind();
            if (("boss".equals(kind) || "loot".equals(kind)) && !own.contains("eventyr:" + d.id)) {
               pool.add("eventyr:" + d.id);
            }
         }
      }

      return pool.isEmpty() ? null : pool.get(rnd.nextInt(pool.size()));
   }

   static List<ItemStack> give(Player p, List<String> refs) {
      return give(p, refs, 0);
   }

   static List<ItemStack> give(Player p, List<String> refs, int armorTier) {
      List<ItemStack> given = new ArrayList<>();
      ItemModule items = ItemModule.get();
      if (items == null) {
         return given;
      } else {
         boolean dropped = false;

         for (String ref : refs) {
            int cut = ref.lastIndexOf(58);
            String id = ref.substring(0, cut);

            int n;
            try {
               n = Integer.parseInt(ref.substring(cut + 1));
            } catch (NumberFormatException var16) {
               n = 1;
            }

            if (LootPolicy.allows(id)) {
               ItemStack s = items.resolve(id, n);
               if (s != null) {
                  dk.ondskabensherre.eventyr.loot.BossLoot.armor(s, armorTier);
                  int left = n;

                  while (left > 0) {
                     ItemStack c = s.clone();
                     c.setAmount(Math.min(left, Math.max(1, s.getMaxStackSize())));
                     left -= c.getAmount();
                     given.add(c.clone());

                     for (ItemStack over : p.getInventory().addItem(new ItemStack[]{c}).values()) {
                        Item drop = p.getWorld().dropItem(p.getLocation(), over);
                        drop.setOwner(p.getUniqueId());
                        drop.setPickupDelay(0);
                        dropped = true;
                     }
                  }
               }
            }
         }

         if (dropped) {
            p.sendMessage(Component.text("Your inventory was full - some spoils dropped at your feet.", NamedTextColor.YELLOW));
         }

         return given;
      }
   }

   static void deliver(WorldBossFight fight, List<Rewards.Spoils> spoils, WbStore store, Location fountain) {
      WorldBossDef def = fight.def;
      if (!fight.practice && !fight.test) dk.ondskabensherre.eventyr.bounty.BossBounties.victory(def.id, fight.damage);
      if (!fight.practice && !fight.test) dk.ondskabensherre.eventyr.weekly.WeeklyModule.encounter("worldboss",
         fight.damage.entrySet().stream().filter(e -> e.getValue() != null && Double.isFinite(e.getValue()) && e.getValue() > 0)
            .map(Map.Entry::getKey).toList(), fight.weeklyReceipt, def.id);
      Map<UUID, Rewards.Spoils> by = new LinkedHashMap<>();

      for (Rewards.Spoils s : spoils) {
         by.put(s.player(), s);
      }

      for (Rewards.Spoils s : spoils) {
         Player p = Bukkit.getPlayer(s.player());
         if (def.rewards.signature != null && s.items().contains(def.rewards.signature + ":1")) {
            String id = def.rewards.signature.replace("eventyr:", "");
            ItemDef signature = Eventyr.get().content().items.get(id);
            String label = signature == null ? id : signature.name;
            Component headline = Component.text(s.name() + " claimed " + label + " from " + def.displayName() + "!", TextColor.color(16765562));
            Bukkit.broadcast(headline);
            if (p != null) {
               p.showTitle(Title.title(Component.text(label, TextColor.color(16765562)), Component.text("The boss's signature is yours")));
            }
         }

         if (p == null) {
            List<String> owed = new ArrayList<>(s.items());
            owed.add("!boss:" + def.id);
            if (def.rewards.signature != null && s.items().contains(def.rewards.signature + ":1")) {
               owed.add("!signature:" + def.rewards.signature.substring(8));
            }

            store.addPending(s.player(), owed);
         } else {
            List<ItemStack> got = give(p, s.items(), def.loot_armor_tier);
            InfiniteBeef.roll(p, def.displayName());
            MythicModule.deliverBossCrates(p);
            p.giveExp((int)Math.round(def.rewards.xp * (s.rank() == 1 ? 1.25 : 1.0)));
            AdvancementModule.event(p, "worldboss_kill");
            AdvancementModule.addUnique(p, "unique_worldbosses", def.id);
            AdvancementModule.addStat(p, "worldboss_kills", 1);
            Double dealt = fight.damage.get(s.player());
            dk.ondskabensherre.eventyr.trophy.Records.worldBoss(p, def.displayName(), dealt == null ? 0 : dealt);
            Component head = Component.text("Your spoils from " + def.displayName(), TextColor.color(16765562))
               .decorate(TextDecoration.BOLD)
               .append(
                  Component.text(String.format(Locale.ROOT, "  (#%d, %.0f%% of the damage)", s.rank(), s.share() * 100.0), NamedTextColor.GRAY)
                     .decoration(TextDecoration.BOLD, false)
               );
            p.sendMessage(head);

            for (ItemStack it : got) {
               ItemDef d = ItemModule.defOf(it);
               boolean special = d != null && ("boss".equals(d.rarity) || "legendary".equals(d.rarity) || "epic".equals(d.rarity));
               Component name = it.effectiveName();
               p.sendMessage(
                  Component.text(special ? "  ✦ " : "  • ", (TextColor)(special ? TextColor.color(16756800) : NamedTextColor.GRAY))
                     .append(name)
                     .append(Component.text(it.getAmount() > 1 ? " x" + it.getAmount() : "", NamedTextColor.GRAY))
               );
               if (special) {
                  p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0F, 1.2F);
                  p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0.0, 1.0, 0.0), 40, 0.5, 1.0, 0.5, 0.3);
               }
            }
         }
      }

      double total = fight.damage.values().stream().mapToDouble(Double::doubleValue).sum();
      List<Entry<UUID, Double>> ranked = new ArrayList<>(fight.damage.entrySet());
      ranked.sort(Entry.<UUID, Double>comparingByValue().reversed());
      Component msg = Component.text("⚔ ", TextColor.color(16765562))
         .append(fight.name(true))
         .append(Component.text(" has fallen! Top damage:", TextColor.color(16765562)));
      Bukkit.broadcast(msg);
      String[] medals = new String[]{"#1", "#2", "#3", "#4", "#5"};

      for (int i = 0; i < Math.min(5, ranked.size()); i++) {
         UUID u = ranked.get(i).getKey();
         double dmg = ranked.get(i).getValue();
         Rewards.Spoils s = by.get(u);
         String extra = s == null ? "  (too little to share the spoils)" : "";

         for (String ref : s == null ? List.<String>of() : s.items()) {
            ItemDef d = Eventyr.get().content().items.get(ref.substring(ref.indexOf(58) + 1, ref.lastIndexOf(58)));
            if (d != null && ("boss".equals(d.rarity) || "legendary".equals(d.rarity) || "epic".equals(d.rarity))) {
               extra = extra + "  ✦ " + d.name;
            }
         }

         Bukkit.broadcast(
            Component.text(
                  String.format(
                     Locale.ROOT, "  %s %s - %,.0f (%.0f%%)", medals[i], fight.names.getOrDefault(u, "?"), dmg, total <= 0.0 ? 0.0 : dmg / total * 100.0
                  ),
                  (TextColor)(i == 0 ? TextColor.color(16769126) : NamedTextColor.GRAY)
               )
               .append(Component.text(extra, TextColor.color(16756800)))
         );
      }

      if (fountain != null) {
         fountain.getWorld().spawnParticle(Particle.FIREWORK, fountain.clone().add(0.0, 2.0, 0.0), 80, 2.0, 3.0, 2.0, 0.15, null, true);
      }
   }

   record Spoils(UUID player, String name, int rank, double share, List<String> items) {
   }
}
