package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.MythicDef;
import dk.ondskabensherre.eventyr.content.MythicRules;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

final class Details {
   private static final int[] CELL_COLORS = new int[]{11546672, 3107760, 3050046, 10119696, 8007608, 2067082, 9062944, 5592405, 12603530};
   private final Lookup look;
   private final Entries entries;
   private final Progress progress;
   private final JournalData data;
   private Pages p;

   Details(Lookup look, Progress progress, JournalData data) {
      this.look = look;
      this.entries = new Entries(look);
      this.progress = progress;
      this.data = data;
   }

   List<Component> build(String target) {
      int colon = target.indexOf(58);
      if (colon < 0) {
         return null;
      } else {
         String kind = target.substring(0, colon);
         String id = target.substring(colon + 1);
         Map<String, String> var10000 = this.look.chapterOf;

         String chapter = var10000.getOrDefault(target, switch (kind) {
            case "fish", "rod", "bait", "gear" -> "fish";
            case "meal" -> "meals";
            default -> "weapons";
         });
         Ui.Chapter ch = Ui.chapter(chapter);
         this.p = new Pages(0).header(Ui.header(ch));

         boolean ok = switch (kind) {
            case "item" -> this.item(this.look.content.items.get(id));
            case "material" -> this.material(this.look.content.materials.get(id));
            case "set" -> this.set(this.look.content.sets.get(id));
            case "mob" -> this.mob(this.look.mobs.get(id));
            case "boss" -> this.boss(this.look.bosses.get(id));
            case "structure" -> this.structure(this.look.structures.get(id));
            case "quest" -> this.quest(this.look.quests.get(id));
            case "mythic" -> this.mythic(this.look.content.mythics.get(id));
            case "secret" -> this.discovery(this.look.discoveries.get(id));
            case "fish" -> this.fish(this.look.fish.get(id));
            case "rod", "bait", "gear" -> this.fishingThing(
               kind, (kind.equals("rod") ? this.look.rods : (kind.equals("bait") ? this.look.baits : this.look.gear)).get(id)
            );
            case "meal" -> this.meal(this.look.meals.get(id));
            case "wboss" -> this.worldBoss(this.look.worldBosses.get(id));
            case "ench" -> this.enchant(this.look.enchants.get(id));
            case "pack", "upgrade" -> this.pack(kind, (kind.equals("pack") ? this.look.packs : this.look.upgrades).get(id));
            default -> false;
         };
         return ok ? this.p.finish() : null;
      }
   }

   private void title(Component c) {
      this.p.line(c.decorate(TextDecoration.BOLD));
   }

   private void para(String text, TextColor color) {
      if (text != null && !text.isBlank()) {
         for (String l : TextWidth.wrap(text, 114)) {
            this.p.line(Ui.rich(l, color));
         }
      }
   }

   private void kindAndTier(String kind, int tier) {
      String t = ItemModule.stage(tier);
      if (TextWidth.of(kind + " · " + t) <= 114) {
         this.para(kind + " · " + t, Tip.MUTED);
      } else {
         this.para(kind, Tip.MUTED);
         this.para(t, Tip.MUTED);
      }
   }

   private void lore(String text) {
      if (text != null && !text.isBlank()) {
         for (String l : TextWidth.wrap(text, 114)) {
            this.p.line(Component.text(l, Tip.MUTED).decorate(TextDecoration.ITALIC));
         }
      }
   }

   private void section(String title) {
      this.p.keep(3);
      if (!this.p.atTop()) {
         this.p.blank();
      }

      this.p.line(Ui.section(title));
   }

   private void refs(Iterable<Lookup.Ref> refs) {
      for (Lookup.Ref r : refs) {
         String note = r.note() != null && !r.note().isEmpty() ? " " + r.note() : "";
         int room = 114 - TextWidth.of("• ");
         if (TextWidth.of(r.name() + note) > room) {
            note = "";
         }

         String name = TextWidth.fit(r.name(), room - TextWidth.of(note));
         String hover = r.name() + (r.note() != null && !r.note().isEmpty() ? " · " + r.note() : "");
         this.p
            .line(
               Component.text("• ", Tip.MUTED)
                  .append(Ui.link(name, r.target() == null ? Tip.INK : Tip.LINK, r.target(), hover))
                  .append(Component.text(note, Tip.MUTED))
            );
      }
   }

   private void ref(String label, String name, String target, TextColor color) {
      String n = TextWidth.fit(name, 114 - TextWidth.of(label + " "));
      this.p.line(Component.text(label + " ", Tip.MUTED).append(Ui.link(n, color, target, null)));
   }

   private void grid(JsonObject recipe) {
      if (recipe != null) {
         List<String> rows = Lookup.strings(recipe, recipe.has("pattern") ? "pattern" : "shape");
         JsonObject key = recipe.has("key") && recipe.get("key").isJsonObject() ? recipe.getAsJsonObject("key") : new JsonObject();
         Map<String, List<String>> legend = new LinkedHashMap<>();
         if (!rows.isEmpty()) {
            this.p.keep(rows.size() + 2);

            for (String row : rows) {
               for (char ch : row.toCharArray()) {
                  if (ch != ' ' && !legend.containsKey(String.valueOf(ch))) {
                     JsonElement v = key.get(String.valueOf(ch));
                     List<String> refs = new ArrayList<>();
                     if (v != null && v.isJsonPrimitive()) {
                        refs.add(v.getAsString());
                     } else if (v != null && v.isJsonArray()) {
                        for (JsonElement x : v.getAsJsonArray()) {
                           refs.add(x.getAsString());
                        }
                     }

                     legend.put(String.valueOf(ch), refs);
                  }
               }
            }

            List<String> keys = new ArrayList<>(legend.keySet());

            for (String row : rows) {
               Component line = Component.text("  ");

               for (int i = 0; i < 3; i++) {
                  char chx = i < row.length() ? row.charAt(i) : 32;
                  if (chx == ' ') {
                     line = line.append((Component)Component.text("[ ]", Ui.DIVIDER));
                  } else {
                     List<String> refs = legend.getOrDefault(String.valueOf(chx), List.of());
                     String ref = refs.isEmpty() ? null : refs.get(0);
                     TextColor color = TextColor.color(CELL_COLORS[keys.indexOf(String.valueOf(chx)) % CELL_COLORS.length]);
                     Component cell = Component.text("■", color).hoverEvent(HoverEvent.showText((Component)Component.text(this.look.refName(ref), Tip.WHITE)));
                     String t = this.look.targetOfRef(ref);
                     if (t != null) {
                        cell = cell.clickEvent(ClickEvent.runCommand("/wiki " + t));
                     }

                     line = line.append((Component)Component.text("[", Ui.DIVIDER)).append(cell).append((Component)Component.text("]", Ui.DIVIDER));
                  }
               }

               this.p.line(line);
            }

            for (String k : keys) {
               this.legendLine(TextColor.color(CELL_COLORS[keys.indexOf(k) % CELL_COLORS.length]), legend.get(k));
            }
         }

         List<String> shapeless = Lookup.strings(recipe, "shapeless");
         if (!shapeless.isEmpty()) {
            this.para("Mix in any order:", Tip.MUTED);
            Map<String, Integer> counts = new LinkedHashMap<>();

            for (String s : shapeless) {
               counts.merge(s, 1, Integer::sum);
            }

            int ix = 0;

            for (Entry<String, Integer> e : counts.entrySet()) {
               this.legendLine(TextColor.color(CELL_COLORS[ix++ % CELL_COLORS.length]), List.of(e.getKey()));
               if (e.getValue() > 1) {
                  this.para("    ×" + e.getValue(), Tip.MUTED);
               }
            }
         }

         if (recipe.has("count") && Lookup.num(recipe, "count", 1.0) > 1.0) {
            this.para("Makes " + (int)Lookup.num(recipe, "count", 1.0), Tip.MUTED);
         }
      }
   }

   private void legendLine(TextColor color, List<String> refs) {
      if (!refs.isEmpty()) {
         String ref = refs.get(0);
         String more = refs.size() > 1 ? " or " + (refs.size() - 1) + " more" : "";
         String name = TextWidth.fit(this.look.refName(ref), 100 - TextWidth.of(more));
         Component line = Component.text("■ ", color)
            .append(
               Ui.link(
                  name,
                  Tip.INK,
                  this.look.targetOfRef(ref),
                  refs.size() > 1 ? "Any of: " + String.join(", ", refs.stream().map(this.look::refName).toList()) : null
               )
            );
         if (!more.isEmpty()) {
            line = line.append(
               Component.text(more, Tip.MUTED)
                  .hoverEvent(HoverEvent.showText((Component)Component.text(String.join("\n", refs.stream().map(this.look::refName).toList()), Tip.WHITE)))
            );
         }

         this.p.line(line);
      }
   }

   private void usedAndFound(String ref, boolean found) {
      Set<Lookup.Ref> f = this.look.foundIn.get(Lookup.norm(ref));
      if (found && f != null && !f.isEmpty()) {
         this.section("Found in");
         this.refs(f);
      }

      Set<Lookup.Ref> u = this.look.usedIn.get(Lookup.norm(ref));
      if (u != null && !u.isEmpty()) {
         this.section("Used in");
         this.refs(u);
      }
   }

   private boolean item(ItemDef d) {
      if (d == null) {
         return false;
      } else {
         boolean secret = "secret".equals(d.rarity) || "immortal".equals(d.rarity);
         if (secret && !this.progress.secrets.contains(d.id)) {
            this.title(Component.text("???", Tip.UNKNOWN));
            this.para("A secret " + d.type, Tip.MUTED);
            this.p.blank();
            JsonElement src = d.sourceValue();
            this.lore(src != null && src.isJsonObject() ? Lookup.str(src.getAsJsonObject(), "hint", "") : "");
            this.p.blank();
            this.para("Find it and this page fills in.", Tip.MUTED);
            return true;
         } else {
            this.title(Tip.rarityName(TextWidth.fit(d.name, 114, true), d.rarity, true));
            this.kindAndTier(Lookup.pretty(d.rarity) + " " + Lookup.pretty(d.type), d.tier);
            if (d.element != null && !"none".equals(d.element)) {
               this.p
                  .line(
                     Component.text("Element: " + Lookup.pretty(d.element), TextColor.color(Ui.darken(Tip.ELEMENTS.getOrDefault(d.element, Tip.GREY).value())))
                  );
            }

            this.stats(d);
            if (d.abilities != null && !d.abilities.isEmpty()) {
               this.section("Abilities");

               for (AbilityRef a : d.abilities) {
                  this.ability(a);
               }
            }

            if (d.set != null) {
               SetDef s = this.look.content.sets.get(d.set);
               if (s != null) {
                  this.p.blank();
                  this.ref("Part of", s.name, "set:" + s.id, Ui.SET);
               }
            }

            this.section("How to get it");
            this.source(d);
            this.usedAndFound("eventyr:" + d.id, false);
            if (d.lore != null) {
               this.p.blank();
               this.lore(d.lore);
            }

            if (d.credit != null) {
               this.p.blank();
               this.para("\ud83d\udca1 Idea by " + d.credit + " — thanks!", TextColor.color(2062938));
            }

            return true;
         }
      }
   }

   private void stats(ItemDef d) {
      List<String> parts = new ArrayList<>();
      double dmg = d.stat("damage", 0.0);
      double spd = d.stat("attack_speed", 0.0);
      double proj = d.stat("projectile_damage", 0.0);
      if (dmg > 0.0) {
         parts.add("⚔ " + Lookup.fmt(dmg) + " damage");
      }

      if (spd > 0.0) {
         parts.add(Lookup.fmt(spd) + " hits/s");
      }

      if (proj > 0.0) {
         parts.add("➶ " + Lookup.fmt(proj) + " ranged");
      }

      if (d.stat("armor", 0.0) > 0.0) {
         parts.add("◈ " + Lookup.fmt(d.stat("armor", 0.0)) + " armor");
      }

      if (d.stat("toughness", 0.0) > 0.0) {
         parts.add(Lookup.fmt(d.stat("toughness", 0.0)) + " toughness");
      }

      if (d.stat("max_health", 0.0) != 0.0) {
         parts.add("❤ +" + Lookup.fmt(d.stat("max_health", 0.0)));
      }

      if (d.stat("move_speed", 0.0) != 0.0) {
         parts.add("+" + Lookup.percent(d.stat("move_speed", 0.0)) + " speed");
      }

      if (d.isTool()) {
         parts.add("mines " + Entries.miningName((int)d.stat("mining_tier", 0.0)) + "-tier");
      }

      if (d.stat("durability", 0.0) > 0.0) {
         parts.add(Lookup.fmt(d.stat("durability", 0.0)) + " uses");
      } else if (d.isWeapon() || d.isTool() || d.isArmor()) {
         parts.add("unbreakable");
      }

      if (!parts.isEmpty()) {
         this.para(String.join(" · ", parts), Tip.INK);
      }
   }

   private void ability(AbilityRef a) {
      Tip t = new Tip();
      this.entries.ability(t, a);
      String control = shortControl(a.trigger);
      TextColor color = Tip.INK;
      String prefix = "• ";
      String name;
      if (a.isSignature()) {
         SignatureDef s = this.look.content.signatures.get(a.signatureId());
         name = s == null ? Lookup.pretty(a.signatureId()) : s.name;
         color = TextColor.color(10119680);
         prefix = "★ ";
      } else {
         name = Lookup.pretty(a.id);
      }

      String text = TextWidth.fit(name, 114 - TextWidth.of(prefix + control + " "));
      this.p
         .line(
            Component.text(prefix, color)
               .append(Component.text(control + " ", Tip.MUTED))
               .append(Component.text(text, color))
               .hoverEvent(HoverEvent.showText(t.build()))
         );
   }

   static String shortControl(String trigger) {
      String var1 = trigger == null ? "" : trigger;

      return switch (var1) {
         case "right_click" -> "[RC]";
         case "sneak_right_click" -> "[⇧RC]";
         case "swap_hand" -> "[F]";
         case "on_shoot" -> "[Shoot]";
         case "on_hit" -> "Hit:";
         case "on_kill" -> "Kill:";
         case "on_hurt" -> "Hurt:";
         case "on_sneak" -> "[⇧]";
         case "on_break" -> "Mine:";
         case "passive" -> "Always:";
         default -> "";
      };
   }

   private void source(ItemDef d) {
      JsonElement v = d.sourceValue();
      String var3 = d.sourceKind();
      switch (var3) {
         case "eshop":
         case "colosseum":
         case "colosseum_jackpot":
         case "fishing":
            for(String line:this.entries.source(d)) this.para(line,Tip.INK);
            break;
         case "hydra":
            if (d.id.equals("awakening_stone")) {
               this.para(
                  "Every positive Hydra contributor receives one after each victory, including delivery after reconnecting. A sleeping rune hints at awakening a mythic in the forge of the gods. It has no use or recipe yet.",
                  Tip.INK
               );
            } else if (d.id.equals("titan_seal_shard")) {
               this.para(
                  "Every positive contributor receives one after every Hydra victory, including reconnect delivery. Stand at the End fountain (center of the main End island) and right-click its bedrock: the shard is spent once and you are attuned to the Pantheon for good. /pantheon info shows the god ladder.",
                  Tip.INK
               );
            } else {
               this.para(
                  "8% from a Void Hydra Boss Crate. Defeat the dragon in the main End, then sever and burn all three Hydra heads before attacking its heart.",
                  Tip.INK
               );
               this.ref("Crate", "Void Hydra Boss Crate", "item:boss_crate_hydra", Ui.BOSS);
            }
            break;
         case "craft":
            if (v != null && v.isJsonObject()) {
               this.p.line(Component.text("Crafting table:", Tip.MUTED));
               this.grid(v.getAsJsonObject());
            }
            break;
         case "boss":
            String boss = v.getAsString();
            this.ref("Dropped by", this.look.mobName(boss), "boss:" + boss, Ui.BOSS);
            String arena = Lookup.str(this.look.bosses.get(boss), "arena", null);
            if (arena != null) {
               this.ref("in", this.look.structureName(arena), "structure:" + arena, Ui.PLACE);
            }
            break;
         case "loot":
            this.para("Chests in:", Tip.MUTED);
            Set<Lookup.Ref> places = new LinkedHashSet<>();
            if (v != null && v.isJsonArray()) {
               for (JsonElement e : v.getAsJsonArray()) {
                  String table = e.getAsString();

                  for (String s : this.look.lootSites.getOrDefault(table, List.of())) {
                     places.add(new Lookup.Ref("structure:" + s, this.look.structureName(s), null));
                  }

                  if (this.look.lootSites.getOrDefault(table, List.of()).isEmpty()) {
                     for (String n : this.look.lootPlaces(table)) {
                        places.add(new Lookup.Ref(null, Lookup.pretty(n), null));
                     }
                  }
               }
            }

            this.refs(places);
            break;
         case "drop":
            this.para("Dropped by:", Tip.MUTED);
            Set<Lookup.Ref> mobs = new LinkedHashSet<>();
            if (v != null && v.isJsonArray()) {
               for (JsonElement e : v.getAsJsonArray()) {
                  String mob = e.getAsString();

                  for (Lookup.Ref r : this.look.foundIn.getOrDefault("eventyr:" + d.id, Set.of())) {
                     if (r.target() != null && r.target().endsWith(":" + mob)) {
                        mobs.add(r);
                     }
                  }

                  if (mobs.stream().noneMatch(rx -> rx.target() != null && rx.target().endsWith(":" + mob))) {
                     mobs.add(new Lookup.Ref(this.look.mobTarget(mob), this.look.mobName(mob), null));
                  }
               }
            }

            this.refs(mobs);
            break;
         case "quest":
            String q = v.getAsString();
            this.ref("Reward of", this.look.questName(q), "quest:" + q, Tip.LINK);

            for (String s : this.look.questSites.getOrDefault(q, List.of())) {
               this.ref("Lectern in", this.look.structureName(s), "structure:" + s, Ui.PLACE);
            }
            break;
         case "secret":
            if (v != null && v.isJsonObject()) {
               this.para(Lookup.str(v.getAsJsonObject(), "how", ""), Tip.INK);
            }
            break;
         default:
            this.para("Unknown.", Tip.MUTED);
      }
   }

   private boolean material(MaterialDef m) {
      if (m == null) {
         return false;
      } else {
         this.title(Tip.rarityName(TextWidth.fit(m.name, 114, true), m.rarity, true));
         this.kindAndTier(Lookup.pretty(m.rarity) + " material", m.tier);
         this.p.blank();
         this.lore(m.description);
         if (m.source != null) {
            this.section("Where");
            this.para(m.source, Tip.INK);
         }

         this.usedAndFound("eventyr:" + m.id, true);
         return true;
      }
   }

   private boolean set(SetDef s) {
      if (s == null) {
         return false;
      } else {
         this.title(Component.text(TextWidth.fit(s.name, 114, true), Ui.SET));
         this.para("Armor set · " + ItemModule.stage(s.tier), Tip.MUTED);
         this.section("Full set bonus");
         this.para(s.bonus_text, Tip.INK);
         this.section("Pieces");
         double armor = 0.0;

         for (String id : s.pieces) {
            ItemDef d = this.look.content.items.get(id);
            if (d != null) {
               armor += d.stat("armor", 0.0);
               String note = " " + Lookup.fmt(d.stat("armor", 0.0)) + "◈";
               String name = TextWidth.fit(d.name, 114 - TextWidth.of("• ") - TextWidth.of(note));
               this.p
                  .line(
                     Component.text("• ", Tip.MUTED)
                        .append(Ui.entry(Tip.rarityName(name, d.rarity, true), this.entries.item(d), "item:" + d.id))
                        .append(Component.text(note, Tip.MUTED))
                  );
            }
         }

         this.para("Total armor " + Lookup.fmt(armor), Tip.MUTED);
         return true;
      }
   }

   private boolean mob(JsonObject m) {
      if (m == null) {
         return false;
      } else {
         this.title(Component.text(TextWidth.fit(Lookup.str(m, "name", "?"), 114, true), Ui.MOB));
         this.para(ItemModule.stage((int)Lookup.num(m, "tier", 0.0)) + " · " + Lookup.pretty(Lookup.str(m, "base", "").toLowerCase(Locale.ROOT)), Tip.MUTED);
         this.para(
            "❤ "
               + Lookup.fmt(Lookup.num(m, "health", 20.0))
               + "  ⚔ "
               + Lookup.fmt(Lookup.num(m, "damage", 0.0))
               + "  ◈ "
               + Lookup.fmt(Lookup.num(m, "armor", 0.0)),
            Tip.INK
         );
         this.p.blank();
         this.lore(Lookup.str(m, "description", null));
         JsonObject region = m.has("region") && m.get("region").isJsonObject() ? m.getAsJsonObject("region") : null;
         if (region != null) {
            this.section("Where");
            List<String> biomes = Lookup.strings(region, "biomes");
            if (biomes.contains("*")) {
               this.para("Anywhere in " + Entries.dimension(Lookup.str(region, "dimension", "overworld")), Tip.INK);
            } else if (!biomes.isEmpty()) {
               this.para(String.join(", ", biomes.stream().map(b -> Lookup.pretty(b.substring(b.indexOf(58) + 1))).toList()), Tip.INK);
            }

            if (region.has("min_y")) {
               this.para("y " + (int)Lookup.num(region, "min_y", -64.0) + " to " + (int)Lookup.num(region, "max_y", 320.0), Tip.MUTED);
            }

            for (String s : Lookup.strings(region, "structures")) {
               this.ref("Haunts", this.look.structureName(s), "structure:" + s, Ui.PLACE);
            }
         }

         List<JsonObject> abilities = Lookup.objects(m, "abilities");
         if (!abilities.isEmpty()) {
            this.section("Attacks");
            this.para(String.join(", ", abilities.stream().map(a -> Lookup.pretty(Lookup.str(a, "id", "?"))).distinct().toList()), Tip.INK);
         }

         this.drops(Lookup.objects(m, "drops"));
         return true;
      }
   }

   private void drops(List<JsonObject> drops) {
      if (!drops.isEmpty()) {
         this.section("Drops");
         List<Lookup.Ref> refs = new ArrayList<>();

         for (JsonObject d : drops) {
            String item = Lookup.str(d, "item", "?");
            int min = (int)Lookup.num(d, "min", 1.0);
            int max = (int)Lookup.num(d, "max", min);
            refs.add(
               new Lookup.Ref(
                  this.look.targetOfRef(item),
                  this.look.refName(item),
                  (max > 1 ? "×" + (min == max ? min : min + "-" + max) + " " : "") + Lookup.percent(Lookup.num(d, "chance", 1.0))
               )
            );
         }

         this.refs(refs);
      }
   }

   private boolean boss(JsonObject b) {
      if (b == null) {
         return false;
      } else {
         String id = Lookup.str(b, "id", "?");
         this.title(Component.text(TextWidth.fit(Lookup.str(b, "name", id), 114, true), Ui.BOSS));
         this.para(Lookup.str(b, "title", ""), Tip.MUTED);
         this.para(ItemModule.stage((int)Lookup.num(b, "tier", 0.0)) + " · ❤ " + Lookup.fmt(Lookup.num(b, "health", 0.0)), Tip.INK);
         this.para("⚔ " + Lookup.fmt(Lookup.num(b, "damage", 0.0)) + " damage · ◈ " + Lookup.fmt(Lookup.num(b, "armor", 0.0)) + " armor", Tip.INK);
         if (this.progress.bosses.contains(id)) {
            this.p.line(Component.text("✔ Defeated", Tip.DONE));
         }

         String quote = this.entries.quote(id, "intro");
         if (quote != null) {
            this.p.blank();
            this.lore("\"" + quote + "\"");
         }

         this.p.blank();
         this.para(Lookup.str(b, "description", null), Tip.INK);
         this.section("The fight");
         String arena = Lookup.str(b, "arena", null);
         if (arena != null) {
            this.ref("Arena:", this.look.structureName(arena), "structure:" + arena, Ui.PLACE);
         }

         String summon = Lookup.str(b, "summon_item", null);
         if (summon != null) {
            this.ref("Summon:", this.look.refName(summon), this.look.targetOfRef(summon), Tip.LINK);
         }

         for (JsonObject ph : Lookup.objects(b, "phases")) {
            double below = Lookup.num(ph, "hp_below", 1.0);
            this.p.keep(2);
            String head = below >= 1.0 ? "◆ " : "◆ <" + Lookup.percent(below) + " ";
            this.p.line(Component.text(head + TextWidth.fit(Lookup.str(ph, "name", "?"), 114 - TextWidth.of(head)), Tip.HEAD));
            this.para(String.join(", ", Lookup.objects(ph, "abilities").stream().map(a -> Lookup.pretty(Lookup.str(a, "id", "?"))).toList()), Tip.MUTED);
         }

         List<String> minions = Lookup.strings(b, "minions");
         if (!minions.isEmpty()) {
            this.section("Minions");
            this.refs(minions.stream().map(m -> new Lookup.Ref(this.look.mobTarget(m), this.look.mobName(m), null)).toList());
         }

         this.drops(Lookup.objects(b, "drops"));
         return true;
      }
   }

   private boolean structure(JsonObject s) {
      if (s == null) {
         return false;
      } else {
         String id = Lookup.str(s, "id", "?");
         String name = Lookup.str(s, "name", id);
         this.title(Component.text(TextWidth.fit(name, 114, true), Ui.PLACE));
         this.para(Lookup.pretty(Lookup.str(s, "generator", "")) + " · " + Entries.dimension(Lookup.str(s, "dimension", "overworld")), Tip.MUTED);
         JournalData.Spot at = this.data == null ? null : this.data.structures.get(id);
         if (at != null) {
            this.p
               .line(
                  Component.text("✔ Found at " + at.x + ", " + at.z + " ", Tip.DONE)
                     .append(
                        Component.text("[Waypoint]", Tip.LINK)
                           .clickEvent(ClickEvent.runCommand("/wp add " + JournalBook.quote(name) + " " + at.x + " " + at.z))
                           .hoverEvent(HoverEvent.showText((Component)Component.text("Add a waypoint here", Tip.WHITE)))
                     )
               );
         } else if (this.progress.structures.contains(id)) {
            this.p.line(Component.text("✔ Visited", Tip.DONE));
         }

         this.p.blank();
         this.lore(Lookup.str(s, "description", null));
         this.section("Where");
         List<String> biomes = Lookup.strings(s, "biomes");
         this.para(
            biomes.contains("*") ? "Anywhere" : String.join(", ", biomes.stream().map(b -> Lookup.pretty(b.substring(b.indexOf(58) + 1))).toList()), Tip.INK
         );
         List<String> mobs = Lookup.strings(s, "mobs");
         String boss = Lookup.str(s, "boss", null);
         String quest = Lookup.str(s, "quest_lectern", null);
         if (!mobs.isEmpty() || boss != null) {
            this.section("Inside");
            if (boss != null) {
               this.ref("Boss:", this.look.mobName(boss), "boss:" + boss, Ui.BOSS);
            }

            this.refs(mobs.stream().map(m -> new Lookup.Ref(this.look.mobTarget(m), this.look.mobName(m), null)).toList());
         }

         if (quest != null) {
            this.p.blank();
            this.ref("Quest:", this.look.questName(quest), "quest:" + quest, Tip.LINK);
         }

         String table = Lookup.str(s, "loot_table", null);
         JsonObject t = table == null ? null : this.look.lootTables.get(table);
         if (t != null) {
            this.section("Chests hold");
            List<JsonObject> loot = Lookup.objects(t, "entries");
            double total = loot.stream().mapToDouble(ex -> Lookup.num(ex, "weight", 1.0)).sum();
            loot.sort((a, b) -> Double.compare(Lookup.num(b, "weight", 1.0), Lookup.num(a, "weight", 1.0)));
            List<Lookup.Ref> refs = new ArrayList<>();

            for (JsonObject e : loot) {
               String item = Lookup.str(e, "item", "?");
               if (this.look.targetOfRef(item) != null || refs.size() < 8) {
                  refs.add(
                     new Lookup.Ref(this.look.targetOfRef(item), this.look.refName(item), Lookup.percent(Lookup.num(e, "weight", 1.0) / Math.max(1.0, total)))
                  );
               }
            }

            this.refs(refs);
         }

         return true;
      }
   }

   private boolean quest(JsonObject q) {
      if (q == null) {
         return false;
      } else {
         String id = Lookup.str(q, "id", "?");
         this.title(Component.text(TextWidth.fit(Lookup.str(q, "name", id), 114, true), Tip.LINK));
         if (this.progress.quests.contains(id)) {
            this.p.line(Component.text("✔ Completed", Tip.DONE));
         }

         this.p.blank();
         this.lore(Lookup.str(q, "description", null));
         this.section("Where to start");
         this.para(Lookup.str(q, "giver", "?"), Tip.INK);

         for (String s : this.look.questSites.getOrDefault(id, List.of())) {
            this.ref("Lectern:", this.look.structureName(s), "structure:" + s, Ui.PLACE);
         }

         this.section("Steps");
         int n = 1;

         for (JsonObject step : Lookup.objects(q, "steps")) {
            String target = Lookup.str(step, "target", "");
            String lines = Lookup.str(step, "type", "");

            String link = switch (lines) {
               case "kill", "kill_boss" -> this.look.mobTarget(target);
               case "visit" -> this.look.structures.containsKey(target) ? "structure:" + target : null;
               default -> this.look.targetOfRef(target);
            };

            for (String l : TextWidth.wrap(n++ + ". " + Lookup.str(step, "text", "?"), 114)) {
               Component c = Component.text(l, link == null ? Tip.INK : Tip.LINK);
               if (link != null) {
                  c = c.clickEvent(ClickEvent.runCommand("/wiki " + link))
                     .hoverEvent(
                        HoverEvent.showText(
                           (Component)Component.text("Open " + this.look.refName(target.contains(":") ? target : "eventyr:" + target), Tip.WHITE)
                        )
                     );
               }

               this.p.line(c);
            }
         }

         String reward = Lookup.str(q, "reward", null);
         if (reward != null) {
            this.section("Reward");
            ItemDef d = this.look.content.items.get(reward.substring(reward.indexOf(58) + 1));
            if (d != null) {
               this.p.line(Ui.entry(Tip.rarityName(TextWidth.fit(d.name, 114), d.rarity, true), this.entries.item(d), this.look.targetOf(d)));
            } else {
               this.para(this.look.refName(reward), Tip.INK);
            }

            if (q.has("xp")) {
               this.para("+" + (int)Lookup.num(q, "xp", 0.0) + " experience", Tip.MUTED);
            }
         }

         return true;
      }
   }

   private boolean mythic(MythicDef m) {
      if (m == null) {
         return false;
      } else {
         ItemDef d = this.look.content.items.get(m.item);
         if (d == null) {
            return false;
         } else {
            MythicRules rules = this.look.content.mythicRules;
            this.title(Tip.rarityName(TextWidth.fit(d.name, 114, true), d.rarity, true));
            if (m.epithet != null) {
               this.p.line(Component.text(TextWidth.fit(m.epithet, 114), Tip.MUTED).decorate(TextDecoration.ITALIC));
            }

            Map<String, String> holders = Hooks.mythicHolders();
            String holder = holders == null ? null : holders.get(m.item);
            this.p
               .line(
                  holder == null
                     ? Component.text("Holder unknown", Tip.MUTED)
                     : (holder.isEmpty() ? Component.text("Unclaimed — still out there", Tip.DONE) : Component.text("Held by " + holder, Ui.BOSS))
               );
            this.para(Lookup.pretty(d.type) + " · Mythic", Tip.MUTED);
            this.stats(d);
            this.p.blank();
            this.para(m.playstyle, Tip.INK);
            this.section("Moves");
            this.move("Passive", m.passive);
            if (m.combo != null) {
               int i = 1;

               for (MythicDef.Move mv : m.combo) {
                  this.move("Combo " + i++ + " · " + rules.controls.getOrDefault("attack", "Left-click"), mv);
               }
            }

            this.move(rules.controls.getOrDefault("skill_1", "Right-click"), m.skill_1);
            this.move(rules.controls.getOrDefault("skill_2", "Sneak + Right-click"), m.skill_2);
            this.move(rules.controls.getOrDefault("skill_3", "F"), m.skill_3);
            if (m.extra_skill != null) {
               this.move("Sneak + Left-click", m.extra_skill);
            }

            this.move("Ultimate · " + rules.controls.getOrDefault("ultimate", "Sneak + F"), m.ultimate);
            this.move("Awakening", m.awakening);
            this.section("How to get it");
            this.source(d);
            if (d.lore != null) {
               this.p.blank();
               this.lore(d.lore);
            }

            return true;
         }
      }
   }

   private void move(String label, MythicDef.Move mv) {
      if (mv != null && mv.name != null) {
         this.p.keep(3);
         this.p
            .line(
               Component.text(TextWidth.fit(mv.name, 114, true), TextColor.color(10119680))
                  .decorate(TextDecoration.BOLD)
                  .hoverEvent(HoverEvent.showText((Component)Component.text(label, Tip.WHITE)))
            );
         this.p.line(Component.text(TextWidth.fit(label, 114), Tip.MUTED));
         this.para(mv.text, Tip.INK);
      }
   }

   private boolean discovery(JsonObject d) {
      if (d == null) {
         return false;
      } else {
         String id = Lookup.str(d, "id", "?");
         if (!this.progress.discoveries.contains(id)) {
            this.title(Component.text("???", Tip.UNKNOWN));
            this.para("An undiscovered secret", Tip.MUTED);
            this.p.blank();
            this.lore(Lookup.str(d, "hint", ""));
            return true;
         } else {
            this.title(Component.text(TextWidth.fit(Lookup.str(d, "name", id), 114, true), Tip.HEAD));
            this.p.line(Component.text("✦ Discovered", Tip.DONE));
            this.section("How");
            this.para(Lookup.str(d, "how", ""), Tip.INK);
            this.section("What happens");
            this.lore(Lookup.str(d, "moment", ""));
            return true;
         }
      }
   }

   private boolean fish(JsonObject f) {
      if (f == null) {
         return false;
      } else {
         String id = Lookup.str(f, "id", "?");
         String rarity = Lookup.str(f, "rarity", "common");
         TextColor color = this.look.fishColor(rarity, true);
         if (!this.progress.fish.contains(id)) {
            this.title(Component.text("???", Tip.UNKNOWN));
            this.para(Lookup.pretty(rarity) + " catch, not caught yet", color);
            this.section("Where it bites");
            this.para(Entries.fishWhere(f), Tip.INK);
            return true;
         } else {
            this.title(Component.text(TextWidth.fit(Lookup.str(f, "name", id), 114, true), color));
            this.para(Lookup.pretty(rarity) + " · " + Lookup.pretty(Lookup.str(f, "kind", "fish")), Tip.MUTED);
            List<String> w = Lookup.strings(f, "weight");
            if (w.size() == 2) {
               this.para(
                  w.get(0)
                     + "–"
                     + w.get(1)
                     + " kg · "
                     + Lookup.pretty(Lookup.str(f, "behaviour", "steady"))
                     + " · difficulty "
                     + (int)Lookup.num(f, "difficulty", 1.0),
                  Tip.INK
               );
            }

            this.p.blank();
            this.lore(Lookup.str(f, "description", null));
            this.section("Where it bites");
            this.para(Entries.fishWhere(f), Tip.INK);
            List<JsonObject> yields = Lookup.objects(f, "yields");
            if (!yields.isEmpty()) {
               this.section("Yields");
               this.refs(
                  yields.stream()
                     .map(
                        y -> new Lookup.Ref(
                           this.look.targetOfRef(Lookup.str(y, "item", null)),
                           this.look.refName(Lookup.str(y, "item", "?")),
                           Lookup.percent(Lookup.num(y, "chance", 1.0))
                        )
                     )
                     .toList()
               );
            }

            List<String> caught = new ArrayList<>();

            for (JsonObject v : this.look.fishVariants.values()) {
               if (this.progress.variants.contains(id + ":" + Lookup.str(v, "id", ""))) {
                  caught.add(Lookup.str(v, "name", "?"));
               }
            }

            this.section("Variants caught " + caught.size() + "/" + this.look.fishVariants.size());
            this.para(caught.isEmpty() ? "None yet. Shiny, giant and stranger ones exist." : String.join(", ", caught), Tip.INK);
            this.usedAndFound("fishing:fish_" + id, false);
            return true;
         }
      }
   }

   private boolean fishingThing(String kind, JsonObject o) {
      if (o == null) {
         return false;
      } else {
         this.title(Component.text(TextWidth.fit(Lookup.str(o, "name", "?"), 114, true), Ui.WATER));

         this.para(switch (kind) {
            case "rod" -> "Fishing rod · T" + (int)Lookup.num(o, "tier", 0.0);
            case "bait" -> "Bait";
            default -> "Fishing gear · " + Lookup.pretty(Lookup.str(o, "type", ""));
         }, Tip.MUTED);
         this.p.blank();
         this.lore(Lookup.str(o, "description", null));
         String perk = Lookup.str(o, "perk_text", null);
         if (perk != null) {
            this.p.blank();
            this.para("★ " + perk, TextColor.color(10119680));
         }

         List<String> facts = Entries.facts(o);
         facts.removeIf(fx -> fx.startsWith("Perk") || fx.startsWith("Type") || fx.startsWith("Tier") || fx.startsWith("Treasure Only"));
         if (!facts.isEmpty()) {
            this.section("Stats");

            for (String f : facts) {
               this.para(f, Tip.INK);
            }
         }

         JsonObject r = o.has("recipe") && o.get("recipe").isJsonObject() ? o.getAsJsonObject("recipe") : null;
         if (r != null) {
            this.section("Recipe");
            this.grid(r);
         } else if (Lookup.str(o, "treasure_only", "false").equals("true")) {
            this.section("How to get it");
            this.para("Only found as fishing treasure.", Tip.INK);
         }

         return true;
      }
   }

   private boolean meal(JsonObject m) {
      if (m == null) {
         return false;
      } else {
         String id = Lookup.str(m, "id", "?");
         if (!this.progress.meals.contains(id)) {
            this.title(Component.text("???", Tip.UNKNOWN));
            this.para("A meal you have not cooked yet", Tip.MUTED);
            String station = Lookup.str(m, "station", null);
            if (station != null) {
               this.p.blank();
               this.para("Cooked at: " + Lookup.pretty(station.substring(station.indexOf(58) + 1)), Tip.INK);
            }

            return true;
         } else {
            this.genericPage(m, TextColor.color(11558912));
            return true;
         }
      }
   }

   private boolean worldBoss(JsonObject b) {
      if (b == null) {
         return false;
      } else {
         this.genericPage(b, Ui.BOSS);
           if (b.has("journal") && b.get("journal").isJsonArray()) {
              for (var line : b.getAsJsonArray("journal")) {
                 this.p.blank(); this.para(line.getAsString(), Ui.BOSS);
              }
           }
         String quote = Lookup.str(b, "intro", null);
         if (quote == null && b.has("dialogue") && b.get("dialogue").isJsonObject()) {
            quote = Lookup.str(b.getAsJsonObject("dialogue"), "intro", null);
         }

         if (quote != null) {
            this.p.blank();
            this.lore("\"" + quote + "\"");
         }

         return true;
      }
   }

   private void genericPage(JsonObject o, TextColor color) {
      this.title(Component.text(TextWidth.fit(Lookup.str(o, "name", Lookup.pretty(Lookup.str(o, "id", "?"))), 114, true), color));

      for (String k : List.of("title", "epithet", "subtitle")) {
         if (o.has(k) && o.get(k).isJsonPrimitive()) {
            this.para(Lookup.str(o, k, ""), Tip.MUTED);
         }
      }

      for (String kx : List.of("description", "summary", "lore", "text")) {
         if (o.has(kx) && o.get(kx).isJsonPrimitive()) {
            this.p.blank();
            this.lore(Lookup.str(o, kx, ""));
            break;
         }
      }

      List<String> facts = Entries.facts(o);
      if (!facts.isEmpty()) {
         this.section("Details");

         for (String f : facts) {
            this.para(f, Tip.INK);
         }
      }

      if (o.has("recipe") && o.get("recipe").isJsonObject()) {
         this.section("Recipe");
         this.grid(o.getAsJsonObject("recipe"));
      }

      Set<String> refs = new LinkedHashSet<>();
      collect(o, refs);
      List<Lookup.Ref> links = new ArrayList<>();

      for (String r : refs) {
         String t = this.look.targetOfRef(r);
         if (t != null) {
            links.add(new Lookup.Ref(t, this.look.refName(r), null));
         }
      }

      if (!links.isEmpty()) {
         this.section("Related");
         this.refs(links);
      }
   }

   private static void collect(JsonElement e, Set<String> into) {
      if (e != null) {
         if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            String s = e.getAsString();
            if (s.startsWith("eventyr:") || s.startsWith("fishing:")) {
               into.add(s);
            }
         } else if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) {
               collect(x, into);
            }
         } else if (e.isJsonObject()) {
            for (Entry<String, JsonElement> x : e.getAsJsonObject().entrySet()) {
               collect(x.getValue(), into);
            }
         }
      }
   }

   private boolean enchant(Extras.Ench e) {
      if (e == null) {
         return false;
      } else {
         this.title(Component.text(TextWidth.fit(e.name(), 114, true), Ui.ARCANE));
         this.para("Enchantment · up to " + Entries.roman(e.max()), Tip.MUTED);
         this.p.blank();
         this.para(e.text() == null ? "An Eventyr enchantment." : e.text(), Tip.INK);
         this.p.blank();
         this.para("Found on the enchanting table, in loot and from librarians like vanilla enchantments.", Tip.MUTED);
         return true;
      }
   }

   private boolean pack(String kind, JsonObject o) {
      if (o == null) {
         return false;
      } else {
         this.title(Component.text(TextWidth.fit(Lookup.str(o, "name", "?"), 114, true), Ui.chapter("backpacks").color()));
         if (kind.equals("pack")) {
            this.para((int)Lookup.num(o, "slots", 9.0) + " slots · " + (int)Lookup.num(o, "upgrade_slots", 0.0) + " upgrade slots", Tip.MUTED);
         } else {
            this.para("Backpack upgrade", Tip.MUTED);
         }

         this.p.blank();
         this.lore(Lookup.str(o, "description", null));
         int n = 1;
         List<JsonObject> recipes = Lookup.objects(o, "recipes");

         for (JsonObject r : recipes) {
            this.section(recipes.size() > 1 ? "Recipe " + n++ : "Recipe");
            this.grid(r);
         }

         return true;
      }
   }
}
