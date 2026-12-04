package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

final class Entries {
   private final Lookup look;
   private static final Set<String> SKIP = Set.of(
      "id",
      "name",
      "title",
      "epithet",
      "subtitle",
      "description",
      "summary",
      "lore",
      "text",
      "recipe",
      "recipes",
      "sound",
      "music",
      "asset",
      "model",
      "texture",
      "color",
      "tint",
      "badge",
      "glint",
      "condition",
      "dialogue",
      "_doc",
      "_comment",
      "icon"
   );

   Entries(Lookup look) {
      this.look = look;
   }

   Component item(ItemDef d) {
      Tip t = new Tip();
      t.line(Tip.rarityName(d.name, d.rarity, false).decorate(TextDecoration.BOLD));
      t.line(Lookup.pretty(d.rarity) + " " + Lookup.pretty(d.type) + " · " + ItemModule.stage(d.tier), Tip.GREY);
      if (d.element != null && !"none".equals(d.element)) {
         t.line("Element: " + Lookup.pretty(d.element), Tip.ELEMENTS.getOrDefault(d.element, Tip.GREY));
      }

      String stats = stats(d);
      if (!stats.isEmpty()) {
         t.wrapped(stats, Tip.WHITE, "");
      }

      if (d.abilities != null && !d.abilities.isEmpty()) {
         t.blank();

         for (AbilityRef a : d.abilities) {
            this.ability(t, a);
         }
      }

      if (d.set != null) {
         SetDef s = this.look.content.sets.get(d.set);
         if (s != null) {
            t.blank();
            t.line("Set: " + s.name, Tip.AQUA);
            t.wrapped(s.bonus_text, Tip.GREY, "  ");
         }
      }

      List<String> src = this.source(d);
      if (!src.isEmpty()) {
         t.blank();

         for (String s : src) {
            t.line(s, Tip.GREY);
         }
      }

      if (d.lore != null) {
         t.blank();
         t.lore(d.lore);
      }

      if (d.credit != null) {
         t.blank();
         t.line("\ud83d\udca1 Idea by " + d.credit + " — thanks!", Tip.CREDIT);
      }

      return t.build();
   }

   private static String stats(ItemDef d) {
      List<String> parts = new ArrayList<>();
      double dmg = d.stat("damage", 0.0);
      double spd = d.stat("attack_speed", 0.0);
      double proj = d.stat("projectile_damage", 0.0);
      if (dmg > 0.0) {
         parts.add("Damage " + Lookup.fmt(dmg));
      }

      if (spd > 0.0) {
         parts.add("Speed " + Lookup.fmt(spd) + "/s");
      }

      if (proj > 0.0) {
         parts.add("Projectile " + Lookup.fmt(proj));
      }

      if (d.stat("armor", 0.0) > 0.0) {
         parts.add("Armor " + Lookup.fmt(d.stat("armor", 0.0)));
      }

      if (d.stat("toughness", 0.0) > 0.0) {
         parts.add("Toughness " + Lookup.fmt(d.stat("toughness", 0.0)));
      }

      if (d.stat("knockback_resistance", 0.0) > 0.0) {
         parts.add("Knockback res. " + Lookup.percent(d.stat("knockback_resistance", 0.0)));
      }

      if (d.stat("max_health", 0.0) != 0.0) {
         parts.add("+" + Lookup.fmt(d.stat("max_health", 0.0)) + " max health");
      }

      if (d.stat("move_speed", 0.0) != 0.0) {
         parts.add("+" + Lookup.percent(d.stat("move_speed", 0.0)) + " speed");
      }

      if (d.isTool()) {
         int mt = (int)d.stat("mining_tier", 0.0);
         parts.add("Mines " + miningName(mt) + "-tier blocks");
         if (d.stat("mining_speed", 0.0) > 0.0) {
            parts.add("Mining speed " + Lookup.fmt(d.stat("mining_speed", 0.0)));
         }
      }

      if (d.stat("durability", 0.0) > 0.0) {
         parts.add("Durability " + Lookup.fmt(d.stat("durability", 0.0)));
      } else if (d.isWeapon() || d.isTool() || d.isArmor()) {
         parts.add("Unbreakable");
      }

      return String.join(" · ", parts);
   }

   static String miningName(int miningTier) {
      return ItemModule.tierName(switch (miningTier) {
         case 0 -> 0;
         case 1 -> 1;
         case 2 -> 2;
         case 3 -> 3;
         default -> 5;
      });
   }

   void ability(Tip t, AbilityRef a) {
      String control = "passive".equals(a.trigger) ? "Passive: " : ItemModule.control(a.trigger);
      String cd = a.cooldown > 0 ? " · " + Lookup.fmt(a.cooldown / 20.0) + "s" : "";
      if (a.isSignature()) {
         SignatureDef s = this.look.content.signatures.get(a.signatureId());
         String name = s == null ? Lookup.pretty(a.signatureId()) : s.name;
         int cool = s != null && s.cooldown > 0 ? s.cooldown : a.cooldown;
         t.line(Component.text("★ " + control + name, Tip.GOLD).append(Component.text(cool > 0 ? " · " + Lookup.fmt(cool / 20.0) + "s" : "", Tip.DARK)));
         if (s != null) {
            t.wrapped(s.description, Tip.GREY, "   ");
         }
      } else {
         t.line(Component.text("• " + control + Lookup.pretty(a.id) + params(a), Tip.WHITE).append(Component.text(cd, Tip.DARK)));
      }
   }

   private static String params(AbilityRef a) {
      if (a.params != null && !a.params.isEmpty()) {
         List<String> parts = new ArrayList<>();

         for (Entry<String, JsonElement> e : a.params.entrySet()) {
            if (parts.size() == 3) {
               break;
            }

            JsonElement v = e.getValue();
            if (v.isJsonPrimitive()) {
               String val = v.getAsJsonPrimitive().isNumber() ? Lookup.fmt(v.getAsDouble()) : v.getAsString().toLowerCase(Locale.ROOT);
               if (!"true".equals(val) && !"false".equals(val)) {
                  parts.add(e.getKey().replace('_', ' ') + " " + val);
               }
            }
         }

         return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
      } else {
         return "";
      }
   }

   List<String> source(ItemDef d) {
      List<String> out = new ArrayList<>();
      JsonElement v = d.sourceValue();
      String var4 = d.sourceKind();
      switch (var4) {
         case "eshop":
            if (d.id.contains("fighter_jet") || "vehicle".equals(d.type)) { out.add("Sold at the Emerald Shop (/eshop), Vehicles category."); break; }
            out.add("Peak Treasury: /eshop. Thousands of emeralds; strict daily/lifetime player limits. Pay with loose emeralds and emerald blocks. Withdraw from your satchel first.");
            break;
         case "colosseum":
            out.add("Colosseum depth milestone or Laurel Shrine after clearing its required wave. Your personal share arrives in a reward shulker on claim.");
            break;
         case "colosseum_jackpot":
            out.add("Colosseum jackpot only: 0.1% per cleared wave, rising slowly to 0.2%. Shared roll; one qualified fighter receives it. Claim to keep it.");
            break;
         case "fishing":
            out.add("Fishing-only artifact: land a giant or whale. See its lore for the exact eligible catch and chance. Wear via /artifacts.");
            break;
         case "hydra":
            out.add(
               d.id.equals("awakening_stone")
                  ? "One per positive Hydra contributor on every victory, including reconnect delivery. Its power sleeps for now."
                  : (
                     d.id.equals("titan_seal_shard")
                        ? "A seal shard for every positive contributor on every Hydra victory."
                        : "8% from a Void Hydra Boss Crate, after the main End dragon and Hydra fight."
                  )
            );
            break;
         case "craft":
            if (v != null && v.isJsonObject()) {
               out.addAll(this.craft(v.getAsJsonObject()));
            }
            break;
         case "boss":
            String boss = v == null ? "?" : v.getAsString();
            JsonObject b = this.look.bosses.get(boss);
            out.add(
               "Dropped by the boss "
                  + this.look.mobName(boss)
                  + (b != null && b.has("arena") ? " (" + this.look.structureName(Lookup.str(b, "arena", "")) + ")" : "")
            );
            break;
         case "loot":
            List<String> places = new ArrayList<>();
            if (v != null && v.isJsonArray()) {
               for (JsonElement e : v.getAsJsonArray()) {
                  places.addAll(this.look.lootPlaces(e.getAsString()));
               }
            }

            out.add("Found in chests:");

            for (String l : ItemModule.wrap(String.join(", ", places.stream().distinct().toList()), 42)) {
               out.add("  " + l);
            }
            break;
         case "drop":
            List<String> mobs = new ArrayList<>();
            if (v != null && v.isJsonArray()) {
               for (JsonElement e : v.getAsJsonArray()) {
                  String mob = e.getAsString();
                  double chance = this.dropChance(mob, d.id);
                  mobs.add(this.look.mobName(mob) + (chance > 0.0 ? " (" + Lookup.percent(chance) + ")" : ""));
               }
            }

            out.add("Dropped by:");

            for (String l : ItemModule.wrap(String.join(", ", mobs), 42)) {
               out.add("  " + l);
            }
            break;
         case "quest":
            String q = v == null ? "?" : v.getAsString();
            out.add("Reward of the quest " + this.look.questName(q));
            JsonObject quest = this.look.quests.get(q);
            if (quest != null && quest.has("giver")) {
               out.add("  " + Lookup.str(quest, "giver", ""));
            }
            break;
         case "secret":
            if (v != null && v.isJsonObject()) {
               out.add("Secret:");

               for (String l : ItemModule.wrap(Lookup.str(v.getAsJsonObject(), "how", "?"), 42)) {
                  out.add("  " + l);
               }
            }
      }

      return out;
   }

   private double dropChance(String mob, String item) {
      JsonObject m = this.look.mobs.get(mob);
      if (m == null) {
         m = this.look.bosses.get(mob);
      }

      for (JsonObject drop : Lookup.objects(m, "drops")) {
         if (("eventyr:" + item).equals(Lookup.str(drop, "item", ""))) {
            return Lookup.num(drop, "chance", 0.0);
         }
      }

      return 0.0;
   }

   List<String> craft(JsonObject craft) {
      List<String> out = new ArrayList<>();
      out.add("Crafting grid:");
      Map<String, String> legend = new LinkedHashMap<>();
      JsonObject key = craft.has("key") && craft.get("key").isJsonObject() ? craft.getAsJsonObject("key") : new JsonObject();

      for (String row : Lookup.strings(craft, "pattern")) {
         StringBuilder sb = new StringBuilder("  ");

         for (char ch : row.toCharArray()) {
            sb.append(ch == ' ' ? "[ ]" : "[" + ch + "]");
            if (ch != ' ' && key.has(String.valueOf(ch))) {
               legend.putIfAbsent(String.valueOf(ch), this.look.refName(key.get(String.valueOf(ch)).getAsString()));
            }
         }

         out.add(sb.toString());
      }

      for (Entry<String, String> e : legend.entrySet()) {
         out.add("  " + e.getKey() + " = " + e.getValue());
      }

      return out;
   }

   Component material(MaterialDef m) {
      Tip t = new Tip();
      t.line(Tip.rarityName(m.name, m.rarity, false).decorate(TextDecoration.BOLD));
      t.line(Lookup.pretty(m.rarity) + " material · " + ItemModule.stage(m.tier), Tip.GREY);
      if (m.description != null) {
         t.blank();
         t.lore(m.description);
      }

      if (m.source != null) {
         t.blank();
         t.wrapped(m.source, Tip.GREY, "");
      }

      return t.build();
   }

   Component set(SetDef s) {
      Tip t = new Tip();
      t.line(Component.text(s.name, Tip.AQUA).decorate(TextDecoration.BOLD));
      t.line("Armor set · " + ItemModule.stage(s.tier), Tip.GREY);
      t.blank();
      t.line("Full set bonus:", Tip.GOLD);
      t.wrapped(s.bonus_text, Tip.WHITE, "  ");
      t.blank();
      double armor = 0.0;
      double tough = 0.0;

      for (String p : s.pieces) {
         ItemDef d = this.look.content.items.get(p);
         if (d != null) {
            armor += d.stat("armor", 0.0);
            tough += d.stat("toughness", 0.0);
            t.line(Component.text("• ", Tip.DARK).append(Tip.rarityName(d.name, d.rarity, false)));
         }
      }

      t.line("Total armor " + Lookup.fmt(armor) + (tough > 0.0 ? " · toughness " + Lookup.fmt(tough) : ""), Tip.GREY);
      return t.build();
   }

   Component mob(JsonObject m) {
      Tip t = new Tip();
      t.line(Component.text(Lookup.str(m, "name", "?"), Tip.RED).decorate(TextDecoration.BOLD));
      t.line(ItemModule.stage((int)Lookup.num(m, "tier", 0.0)) + " · " + Lookup.pretty(Lookup.str(m, "base", "").toLowerCase(Locale.ROOT)), Tip.GREY);
      t.line(
         "❤ "
            + Lookup.fmt(Lookup.num(m, "health", 20.0))
            + "  ⚔ "
            + Lookup.fmt(Lookup.num(m, "damage", 0.0))
            + "  Armor "
            + Lookup.fmt(Lookup.num(m, "armor", 0.0)),
         Tip.WHITE
      );
      String desc = Lookup.str(m, "description", null);
      if (desc != null) {
         t.blank();
         t.lore(desc);
      }

      JsonObject region = m.has("region") && m.get("region").isJsonObject() ? m.getAsJsonObject("region") : null;
      if (region != null) {
         t.blank();
         List<String> biomes = Lookup.strings(region, "biomes");
         String where = biomes.contains("*")
            ? "anywhere in " + dimension(Lookup.str(region, "dimension", "overworld"))
            : String.join(", ", biomes.stream().limit(6L).map(b -> Lookup.pretty(b.substring(b.indexOf(58) + 1))).toList())
               + (biomes.size() > 6 ? " +" + (biomes.size() - 6) + " more" : "");
         if (!biomes.isEmpty()) {
            t.wrapped("Lives in: " + where, Tip.GREY, "");
         }

         if (region.has("min_y") || region.has("max_y")) {
            t.line("Height: y " + (int)Lookup.num(region, "min_y", -64.0) + " to " + (int)Lookup.num(region, "max_y", 320.0), Tip.DARK);
         }

         List<String> st = Lookup.strings(region, "structures");
         if (!st.isEmpty()) {
            t.wrapped("Haunts: " + String.join(", ", st.stream().map(this.look::structureName).toList()), Tip.GREY, "");
         }
      }

      this.abilities(t, Lookup.objects(m, "abilities"));
      this.drops(t, Lookup.objects(m, "drops"));
      return t.build();
   }

   private void abilities(Tip t, List<JsonObject> list) {
      if (!list.isEmpty()) {
         t.line("Attacks: " + String.join(", ", list.stream().map(a -> Lookup.pretty(Lookup.str(a, "id", "?"))).distinct().toList()), Tip.AQUA);
      }
   }

   private void drops(Tip t, List<JsonObject> list) {
      if (!list.isEmpty()) {
         t.blank();
         t.line("Drops:", Tip.GOLD);

         for (JsonObject d : list) {
            double chance = Lookup.num(d, "chance", 1.0);
            int min = (int)Lookup.num(d, "min", 1.0);
            int max = (int)Lookup.num(d, "max", min);
            t.line(
               "  "
                  + this.look.refName(Lookup.str(d, "item", "?"))
                  + (max > 1 ? " ×" + (min == max ? min : min + "-" + max) : "")
                  + " · "
                  + Lookup.percent(chance),
               Tip.WHITE
            );
         }
      }
   }

   Component boss(JsonObject b, boolean defeated) {
      Tip t = new Tip();
      t.line(Component.text(Lookup.str(b, "name", "?"), Tip.RED).decorate(TextDecoration.BOLD));
      t.line(Lookup.str(b, "title", ""), Tip.GREY);
      t.line(
         ItemModule.stage((int)Lookup.num(b, "tier", 0.0))
            + " · ❤ "
            + Lookup.fmt(Lookup.num(b, "health", 0.0))
            + " · ⚔ "
            + Lookup.fmt(Lookup.num(b, "damage", 0.0))
            + " · Armor "
            + Lookup.fmt(Lookup.num(b, "armor", 0.0)),
         Tip.WHITE
      );
      if (defeated) {
         t.line("✔ You have defeated this boss", Tip.GREEN);
      }

      String desc = Lookup.str(b, "description", null);
      if (desc != null) {
         t.blank();
         t.lore(desc);
      }

      String quote = this.quote(Lookup.str(b, "id", ""), "intro");
      if (quote != null) {
         t.blank();
         t.wrapped("\"" + quote + "\"", Tip.RED, "");
      }

      t.blank();
      String arena = Lookup.str(b, "arena", null);
      if (arena != null) {
         t.line("Arena: " + this.look.structureName(arena), Tip.AQUA);
      }

      String summon = Lookup.str(b, "summon_item", null);
      if (summon != null) {
         t.line("Summon: use " + this.look.refName(summon) + " on the altar", Tip.AQUA);
         ItemDef s = this.look.content.items.get(summon.substring(summon.indexOf(58) + 1));
         if (s != null) {
            for (String l : this.source(s)) {
               t.line("  " + l, Tip.GREY);
            }
         }
      }

      List<JsonObject> phases = Lookup.objects(b, "phases");
      if (!phases.isEmpty()) {
         t.blank();

         for (JsonObject ph : phases) {
            double below = Lookup.num(ph, "hp_below", 1.0);
            t.line((below >= 1.0 ? "Start" : "Below " + Lookup.percent(below)) + ": " + Lookup.str(ph, "name", "?"), Tip.GOLD);
            t.wrapped(String.join(", ", Lookup.objects(ph, "abilities").stream().map(a -> Lookup.pretty(Lookup.str(a, "id", "?"))).toList()), Tip.GREY, "  ");
         }
      }

      List<String> minions = Lookup.strings(b, "minions");
      if (!minions.isEmpty()) {
         t.line("Minions: " + String.join(", ", minions.stream().map(this.look::mobName).toList()), Tip.GREY);
      }

      this.drops(t, Lookup.objects(b, "drops"));
      return t.build();
   }

   Component structure(JsonObject s, String foundAt) {
      Tip t = new Tip();
      t.line(Component.text(Lookup.str(s, "name", "?"), Tip.GOLD).decorate(TextDecoration.BOLD));
      t.line(Lookup.pretty(Lookup.str(s, "generator", "")) + " · " + dimension(Lookup.str(s, "dimension", "overworld")), Tip.GREY);
      if (foundAt != null) {
         t.line("✔ Found at " + foundAt, Tip.GREEN);
      }

      String desc = Lookup.str(s, "description", null);
      if (desc != null) {
         t.blank();
         t.lore(desc);
      }

      t.blank();
      List<String> biomes = Lookup.strings(s, "biomes");
      if (!biomes.isEmpty()) {
         t.wrapped(
            "Where: "
               + (
                  biomes.contains("*")
                     ? "anywhere"
                     : String.join(", ", biomes.stream().limit(6L).map(b -> Lookup.pretty(b.substring(b.indexOf(58) + 1))).toList())
                        + (biomes.size() > 6 ? " +" + (biomes.size() - 6) + " more" : "")
               ),
            Tip.GREY,
            ""
         );
      }

      List<String> mobs = Lookup.strings(s, "mobs");
      if (!mobs.isEmpty()) {
         t.wrapped("Guarded by: " + String.join(", ", mobs.stream().map(this.look::mobName).toList()), Tip.GREY, "");
      }

      String boss = Lookup.str(s, "boss", null);
      if (boss != null) {
         t.line("Boss: " + this.look.mobName(boss), Tip.RED);
      }

      String quest = Lookup.str(s, "quest_lectern", null);
      if (quest != null) {
         t.line("Quest lectern: " + this.look.questName(quest), Tip.AQUA);
      }

      return t.build();
   }

   Component quest(JsonObject q, boolean done) {
      Tip t = new Tip();
      t.line(Component.text(Lookup.str(q, "name", "?"), Tip.AQUA).decorate(TextDecoration.BOLD));
      if (done) {
         t.line("✔ Completed", Tip.GREEN);
      }

      t.blank();
      t.lore(Lookup.str(q, "description", ""));
      t.blank();
      t.wrapped("Where: " + Lookup.str(q, "giver", "?"), Tip.GREY, "");
      int n = 1;

      for (JsonObject step : Lookup.objects(q, "steps")) {
         t.wrapped(n++ + ". " + Lookup.str(step, "text", "?"), Tip.WHITE, "");
      }

      t.blank();
      String reward = Lookup.str(q, "reward", null);
      if (reward != null) {
         ItemDef d = this.look.content.items.get(reward.substring(reward.indexOf(58) + 1));
         t.line(
            Component.text("Reward: ", Tip.GOLD)
               .append(d == null ? Component.text(this.look.refName(reward), Tip.WHITE) : Tip.rarityName(d.name, d.rarity, false))
         );
      }

      if (q.has("xp")) {
         t.line("+" + (int)Lookup.num(q, "xp", 0.0) + " xp", Tip.GREEN);
      }

      return t.build();
   }

   Component fish(JsonObject f, boolean caught, List<String> variants) {
      Tip t = new Tip();
      String rarity = Lookup.str(f, "rarity", "common");
      if (!caught) {
         t.line(Component.text("???", Tip.GREY).decorate(TextDecoration.BOLD));
         t.line(Lookup.pretty(rarity) + " catch · not caught yet", this.look.fishColor(rarity, false));
         t.blank();
         t.wrapped(fishWhere(f), Tip.GREY, "");
         return t.build();
      } else {
         t.line(Component.text(Lookup.str(f, "name", "?"), this.look.fishColor(rarity, false)).decorate(TextDecoration.BOLD));
         t.line(
            Lookup.pretty(rarity) + " · " + Lookup.pretty(Lookup.str(f, "kind", "fish")) + " · " + Lookup.pretty(Lookup.str(f, "behaviour", "steady")),
            Tip.GREY
         );
         List<String> w = Lookup.strings(f, "weight");
         if (w.size() == 2) {
            t.line("Weight " + w.get(0) + "–" + w.get(1) + " kg · difficulty " + (int)Lookup.num(f, "difficulty", 1.0), Tip.WHITE);
         }

         t.blank().lore(Lookup.str(f, "description", ""));
         t.blank().wrapped(fishWhere(f), Tip.GREY, "");
         List<JsonObject> yields = Lookup.objects(f, "yields");
         if (!yields.isEmpty()) {
            t.blank().line("Yields:", Tip.GOLD);

            for (JsonObject y : yields) {
               t.line("  " + this.look.refName(Lookup.str(y, "item", "?")) + " · " + Lookup.percent(Lookup.num(y, "chance", 1.0)), Tip.WHITE);
            }
         }

         if (variants != null && !variants.isEmpty()) {
            t.blank().wrapped("Variants caught: " + String.join(", ", variants), Tip.AQUA, "");
         }

         return t.build();
      }
   }

   static String fishWhere(JsonObject f) {
      List<String> parts = new ArrayList<>();
      List<String> where = Lookup.strings(f, "where");
      if (!where.isEmpty() && !where.contains("any")) {
         parts.add(String.join(", ", where.stream().map(Lookup::pretty).toList()));
      } else {
         parts.add("Anywhere");
      }

      String medium = Lookup.str(f, "medium", "water");
      if (!"water".equals(medium)) {
         parts.add("in " + medium);
      }

      String time = Lookup.str(f, "time", "any");
      if (!"any".equals(time)) {
         parts.add("at " + time);
      }

      String weather = Lookup.str(f, "weather", "any");
      if (!"any".equals(weather)) {
         parts.add(weather.equals("clear") ? "in clear weather" : "in " + weather);
      }

      String depth = Lookup.str(f, "depth", "any");
      if (!"any".equals(depth)) {
         parts.add(depth + " water");
      }

      return String.join(" · ", parts);
   }

   Component generic(JsonObject o, TextColor color) {
      Tip t = new Tip();
      t.line(Component.text(Lookup.str(o, "name", Lookup.pretty(Lookup.str(o, "id", "?"))), color).decorate(TextDecoration.BOLD));

      for (String k : List.of("title", "epithet", "subtitle")) {
         if (o.has(k) && o.get(k).isJsonPrimitive()) {
            t.line(Lookup.str(o, k, ""), Tip.GREY);
         }
      }

      for (String kx : List.of("description", "summary", "lore", "text")) {
         if (o.has(kx) && o.get(kx).isJsonPrimitive()) {
            t.blank().lore(Lookup.str(o, kx, ""));
            break;
         }
      }

      List<String> facts = facts(o);
      if (!facts.isEmpty()) {
         t.blank();

         for (String f : facts) {
            t.wrapped(f, Tip.WHITE, "");
         }
      }

      return t.build();
   }

   static List<String> facts(JsonObject o) {
      List<String> out = new ArrayList<>();

      for (Entry<String, JsonElement> e : o.entrySet()) {
         if (!SKIP.contains(e.getKey()) && out.size() < 12) {
            String v = value(e.getValue());
            if (v != null && !v.isEmpty()) {
               out.add(Lookup.pretty(e.getKey()) + ": " + v);
            }
         }
      }

      return out;
   }

   private static String value(JsonElement v) {
      if (v == null || v.isJsonNull()) {
         return null;
      } else if (v.isJsonPrimitive()) {
         if (v.getAsJsonPrimitive().isNumber()) {
            return Lookup.fmt(v.getAsDouble());
         } else if (v.getAsJsonPrimitive().isBoolean()) {
            return v.getAsBoolean() ? "yes" : null;
         } else {
            String s = v.getAsString();
            return s.length() > 80 ? null : (s.contains(":") && !s.contains(" ") ? Lookup.pretty(s.substring(s.indexOf(58) + 1)) : s);
         }
      } else if (v.isJsonArray()) {
         List<String> parts = new ArrayList<>();

         for (JsonElement x : v.getAsJsonArray()) {
            String s = x.isJsonPrimitive()
               ? value(x)
               : (x.isJsonObject() && x.getAsJsonObject().has("name") ? Lookup.str(x.getAsJsonObject(), "name", null) : null);
            if (s != null) {
               parts.add(s);
            }

            if (parts.size() == 6) {
               break;
            }
         }

         return parts.isEmpty() ? null : String.join(", ", parts);
      } else if (!v.isJsonObject()) {
         return null;
      } else {
         List<String> parts = new ArrayList<>();

         for (Entry<String, JsonElement> x : v.getAsJsonObject().entrySet()) {
            if (x.getValue().isJsonPrimitive()) {
               String sx = value(x.getValue());
               if (sx != null) {
                  parts.add(Lookup.pretty(x.getKey()).toLowerCase(Locale.ROOT) + " " + sx);
               }

               if (parts.size() == 6) {
                  break;
               }
            }
         }

         return parts.isEmpty() ? null : String.join(", ", parts);
      }
   }

   Component enchant(Extras.Ench e) {
      Tip t = new Tip().line(Component.text(e.name(), Tip.AQUA).decorate(TextDecoration.BOLD));
      t.line("Enchantment · max level " + roman(e.max()), Tip.GREY);
      if (e.text() != null) {
         t.blank().wrapped(e.text(), Tip.WHITE, "");
      }

      return t.build();
   }

   static String roman(int n) {
      return switch (n) {
         case 1 -> "I";
         case 2 -> "II";
         case 3 -> "III";
         case 4 -> "IV";
         case 5 -> "V";
         default -> String.valueOf(n);
      };
   }

   String quote(String bossId, String key) {
      JsonObject d = this.look.extras.dialogue;
      if (d != null && d.has("bosses") && d.get("bosses").isJsonObject()) {
         JsonObject b = d.getAsJsonObject("bosses").getAsJsonObject(bossId);
         return b == null ? null : Lookup.str(b, key, null);
      } else {
         return null;
      }
   }

   static String dimension(String d) {
      return switch (d) {
         case "nether" -> "the Nether";
         case "end" -> "the End";
         default -> "the Overworld";
      };
   }
}
