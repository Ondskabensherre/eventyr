package dk.ondskabensherre.eventyr.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.enchant.EventyrEnchanting;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.WatcherRewards;
import dk.ondskabensherre.eventyr.pantheon.PantheonModule;
import dk.ondskabensherre.eventyr.pantheon.ThorRewards;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.AttackRange;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.Enchantable;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.Tool;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers.Builder;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import io.papermc.paper.persistence.PersistentDataContainerView;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.tags.BlockTypeTagKeys;
import io.papermc.paper.registry.tag.TagKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.util.TriState;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.block.BlockType;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

public final class ItemModule implements Module, Listener {
   public static final Map<String, TextColor> RARITY_COLORS = Map.of(
      "common",
      TextColor.color(15263976),
      "uncommon",
      TextColor.color(5625963),
      "rare",
      TextColor.color(5613311),
      "epic",
      TextColor.color(12610559),
      "legendary",
      TextColor.color(16755234),
      "boss",
      TextColor.color(16734774),
      "secret",
      TextColor.color(0),
      "mythic",
      TextColor.color(16731501),
      "immortal",
      TextColor.color(15261951),
      "ascended",
      TextColor.color(0xFFF1B8)
   );
   private static final String[] MINES_LIKE = new String[]{"wooden", "stone", "iron", "diamond", "netherite"};
   private static final String[] TIER_NAMES = new String[]{"Primitive", "Copper", "Iron", "Amethyst", "Deepslate", "Infernal", "Abyssal", "Ender", "Celestial"};
   public static final Set<String> SCOPED = Set.of("heliarch_uplink");
   private static final TextColor GOLD = TextColor.color(16763210);
   private static final TextColor GREY = TextColor.color(11053224);
   private static final TextColor DARK = TextColor.color(7368816);
   private Eventyr plugin;
   public static volatile Consumer<ItemStack> DECORATE;
   private static final Map<String, ItemDef> PRIVATE_DEFINITIONS = new java.util.concurrent.ConcurrentHashMap<>();

   /** Private definitions are code constants. Public definitions always come from the current content snapshot. */
   private static ItemDef privateDefinition(String id) {
      if (id == null || !WatcherRewards.hidden(id) && !ThorRewards.privateId(id)) return null;
      return PRIVATE_DEFINITIONS.computeIfAbsent(id, key -> {
         ItemDef d = WatcherRewards.privateDefinition(key);
         return d != null ? d : ThorRewards.definition(key);
      });
   }

   @Override
   public void enable() {
      this.plugin = Eventyr.get();
   }

   public static ItemModule get() {
      return Eventyr.get().module(ItemModule.class);
   }

   public static String idOf(ItemStack stack) {
      return stack != null && !stack.isEmpty() && stack.hasItemMeta() ? stack.getPersistentDataContainer().get(Keys.ITEM_ID, PersistentDataType.STRING) : null;
   }

   public static boolean isCustom(ItemStack stack) {
      return idOf(stack) != null;
   }

   public static ItemDef defOf(ItemStack stack) {
      String id = idOf(stack);
      if (id == null) return null;
      ItemDef privateDef = privateDefinition(id);
      return privateDef != null ? privateDef : Eventyr.get().content().items.get(id);
   }

   public static String tierName(int tier) {
      return tier >= 0 && tier < TIER_NAMES.length ? TIER_NAMES[tier] : "Tier " + tier;
   }

   public static String stage(int tier) {
      return tier <= 2 ? "Early game" : (tier <= 4 ? "Mid game" : (tier <= 6 ? "Late game" : "End game"));
   }

   public ItemStack create(String id, int amount) {
      if (ThorRewards.privateId(id) && !PantheonModule.enabled()) {
         return null;
      } else if (WatcherRewards.unique(id)) {
         return null;
      } else {
         ItemStack stack = this.template(id, amount);
         return stack != null && this.plugin.content().mythics.containsKey(id) && !MythicModule.issue(stack) ? null : stack;
      }
   }

   public ItemStack template(String id, int amount) {
      Content c = this.plugin.content();
      ItemDef item = c.items.get(id);
      if (item == null) {
         item = privateDefinition(id);
      }

      if (item != null) {
         ItemStack s = this.build(item, c);
         s.setAmount(Math.max(1, Math.min(amount, s.getMaxStackSize())));
         if (s.getType() == Material.TRIDENT) {
            s.addUnsafeEnchantment(Enchantment.LOYALTY, 3);
         }

         Consumer<ItemStack> hook = DECORATE;
         if (hook != null) {
            try {
               hook.accept(s);
            } catch (RuntimeException var8) {
               this.plugin.getLogger().warning("Item decorate hook threw: " + var8);
            }
         }

         return s;
      } else {
         MaterialDef mat = c.materials.get(id);
         if (mat != null) {
            ItemStack sx = this.buildMaterial(mat, c);
            sx.setAmount(Math.max(1, Math.min(amount, 64)));
            return sx;
         } else {
            return null;
         }
      }
   }

   public static ItemStack preview(ItemStack source) {
      if (source == null) {
         return null;
      } else {
         ItemStack icon = new ItemStack(Material.PAPER);
         Key model = source.getData(DataComponentTypes.ITEM_MODEL);
         Component name = source.getData(DataComponentTypes.ITEM_NAME);
         ItemLore lore = source.getData(DataComponentTypes.LORE);
         if (model != null) {
            icon.setData(DataComponentTypes.ITEM_MODEL, model);
         }

         if (name != null) {
            icon.setData(DataComponentTypes.ITEM_NAME, name);
         }

         if (lore != null) {
            icon.setData(DataComponentTypes.LORE, lore);
         }

         return icon;
      }
   }

   public ItemStack resolve(String ref, int amount) {
      if (ref == null) {
         return null;
      } else if (ref.startsWith("eventyr:")) {
         return this.create(ref.substring(8), amount);
       } else if (ref.startsWith("fishing:")) {
          var fishing = dk.ondskabensherre.eventyr.fishing.FishingModule.get();
          return fishing == null ? null : dk.ondskabensherre.eventyr.fishing.FishItems.resolve(fishing.data(), ref, amount);
      } else {
         Material m = Material.matchMaterial(ref);
         return m != null && m.isItem() ? new ItemStack(m, Math.max(1, amount)) : null;
      }
   }

   public ItemStack refresh(ItemStack old) {
      String id = idOf(old);
      if (id == null) {
         return old;
      } else if (this.plugin.content().materials.containsKey(id)) {
         ItemStack t = this.template(id, old.getAmount());
         if (t != null && !t.isSimilar(old)) {
            t.setAmount(old.getAmount());
            return t;
         } else {
            return old;
         }
      } else {
         String ver = old.getPersistentDataContainer().get(Keys.VERSION, PersistentDataType.STRING);
         if (this.plugin.content().version.equals(ver)) {
            return old;
         } else {
            ItemStack fresh = this.template(id, old.getAmount());
            if (fresh == null) {
               return old;
            } else {
               Integer damage = old.getData(DataComponentTypes.DAMAGE);
               if (damage != null && fresh.hasData(DataComponentTypes.MAX_DAMAGE)) {
                  fresh.setData(DataComponentTypes.DAMAGE, damage);
               }

               PersistentDataContainerView oldPdc = old.getPersistentDataContainer();
               fresh.editPersistentDataContainer(pdc -> {
                  for (NamespacedKey k : oldPdc.getKeys()) {
                     if (!k.equals(Keys.VERSION) && !k.equals(Keys.ITEM_ID)) {
                        byte[] raw;
                        try {
                           raw = oldPdc.get(k, PersistentDataType.BYTE_ARRAY);
                        } catch (IllegalArgumentException var6x) {
                           raw = null;
                        }

                        if (raw != null) {
                           pdc.set(k, PersistentDataType.BYTE_ARRAY, raw);
                        } else {
                           copyKnown(oldPdc, pdc, k);
                        }
                     }
                  }
               });
               if (old.getEnchantments() != null) {
                  fresh.addUnsafeEnchantments(old.getEnchantments());
               }

               EventyrEnchanting.decorate(fresh);
               Component customName = old.getData(DataComponentTypes.CUSTOM_NAME);
               if (customName != null) {
                  fresh.setData(DataComponentTypes.CUSTOM_NAME, customName);
               }

               ArmorStats.apply(fresh);
               dk.ondskabensherre.eventyr.ascend.AscendLook.bindLore(fresh);
               Consumer<ItemStack> hook = DECORATE;
               if (hook != null) {
                  try {
                     hook.accept(fresh);
                  } catch (RuntimeException var10) {
                     this.plugin.getLogger().warning("Item decorate hook threw: " + var10);
                  }
               }

               return fresh;
            }
         }
      }
   }

   private static void copyKnown(PersistentDataContainerView from, PersistentDataContainer to, NamespacedKey k) {
      for (PersistentDataType<?, ?> t : List.of(
         PersistentDataType.STRING, PersistentDataType.INTEGER, PersistentDataType.LONG, PersistentDataType.DOUBLE, PersistentDataType.BYTE
      )) {
         try {
            Object v = from.get(k, t);
            if (v != null) {
               set(to, k, t, v);
               return;
            }
         } catch (IllegalArgumentException var6) {
         }
      }
   }

   private static <P, C> void set(PersistentDataContainer to, NamespacedKey k, PersistentDataType<P, C> t, Object v) {
      to.set(k, t, (C)v);
   }

   public static Material baseMaterial(ItemDef d) {
      if ("godmetal".equals(d.id)) {
         return Material.NETHERITE_INGOT;
      } else if ("armor_forge".equals(d.id)) {
         return Material.BLAST_FURNACE;
      } else if (d.stat("trident", 0.0) > 0.0) {
         return Material.TRIDENT;
      } else {
         String var1 = d.type;

         return switch (var1) {
            case "sword", "dagger", "greatsword", "scythe", "whip", "gauntlet" -> Material.IRON_SWORD;
            case "axe", "woodaxe" -> Material.IRON_AXE;
            case "hammer", "mace" -> Material.MACE;
            case "spear" -> Material.IRON_SPEAR;
            case "bow" -> Material.BOW;
            case "crossbow" -> Material.CROSSBOW;
            case "pickaxe", "drill" -> Material.IRON_PICKAXE;
            case "shovel" -> Material.IRON_SHOVEL;
            case "hoe" -> Material.IRON_HOE;
            case "helmet" -> Material.IRON_HELMET;
            case "chestplate" -> Material.IRON_CHESTPLATE;
            case "leggings" -> Material.IRON_LEGGINGS;
            case "boots" -> Material.IRON_BOOTS;
            case "consumable" -> Material.PAPER;
            default -> Material.CARROT_ON_A_STICK;
         };
      }
   }

   private ItemStack build(ItemDef d, Content c) {
      ItemStack s = ItemStack.of(baseMaterial(d));
      TextColor color = RARITY_COLORS.getOrDefault(d.rarity, NamedTextColor.WHITE);
      Component name = d.isAscended() ? dk.ondskabensherre.eventyr.ascend.AscendLook.name(d.name) : Component.text(d.name, color);
      if ("secret".equals(d.rarity)) {
         name = name.shadowColor(ShadowColor.shadowColor(-3618616));
      }

      s.setData(DataComponentTypes.ITEM_NAME, name);
      s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", d.id));
      s.setData(DataComponentTypes.MAX_STACK_SIZE, d.type.equals("material") ? 64 : (d.type.equals("consumable") ? 16 : 1));
      if (d.id.equals("awakening_stone")) {
         s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
         s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
         s.setData(DataComponentTypes.UNBREAKABLE);
      }

      // Owner 2026-11-06: "mythics should glow when enchanted" - no forced glint-off; vanilla shows the glint when the
      // mythic carries enchantments.

      double dur = d.stat("durability", 0.0);
      if (d.isArmor() || d.isTool() || d.isWeapon()) {
         dur *= 2.0;
      }
      if (d.isArmor()) {
         dur *= 2.0; // owner 2026-11-06: armor durability twice as long again
      }

      boolean endgame = d.tier >= 7 && (d.isArmor() || d.isTool() || d.isWeapon());
      boolean secret = "secret".equals(d.rarity) || d.source != null && d.source.has("secret");
      if (!d.isMythic() && !secret && !endgame && !(dur <= 0.0)) {
         s.setData(DataComponentTypes.MAX_DAMAGE, (int)dur);
         s.setData(DataComponentTypes.DAMAGE, 0);
      } else if (s.hasData(DataComponentTypes.MAX_DAMAGE) || d.isWeapon() || d.isTool() || d.isArmor()) {
         s.unsetData(DataComponentTypes.MAX_DAMAGE);
         s.unsetData(DataComponentTypes.DAMAGE);
         s.setData(DataComponentTypes.UNBREAKABLE);
      }

      Builder attrs = ItemAttributeModifiers.itemAttributes();
      if (d.isMelee() || d.isTool()) {
         double dmg = d.isMelee() ? d.stat("damage", 4.0) : Math.max(1, d.tier + 1);
         double spd = d.isMelee() ? d.stat("attack_speed", 1.6) : 1.2;
         attrs.addModifier(Attribute.ATTACK_DAMAGE, mod("damage", dmg - 1.0, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
         attrs.addModifier(Attribute.ATTACK_SPEED, mod("speed", spd - 4.0, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
      }

      if (d.isArmor() || d.type.equals("accessory")) {
         EquipmentSlotGroup group = d.isArmor() ? slotGroup(d.type) : EquipmentSlotGroup.OFFHAND;
         addStat(attrs, d, "armor", Attribute.ARMOR, group, Operation.ADD_NUMBER);
         addStat(attrs, d, "toughness", Attribute.ARMOR_TOUGHNESS, group, Operation.ADD_NUMBER);
         addStat(attrs, d, "knockback_resistance", Attribute.KNOCKBACK_RESISTANCE, group, Operation.ADD_NUMBER);
         addStat(attrs, d, "max_health", Attribute.MAX_HEALTH, group, Operation.ADD_NUMBER);
         addStat(attrs, d, "move_speed", Attribute.MOVEMENT_SPEED, group, Operation.ADD_SCALAR);
      }

      s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, attrs.build());
      if (d.isArmor()) {
         String asset = d.set != null ? d.set : "tier_" + d.tier;
         s.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(slot(d.type)).assetId(Key.key("eventyr", asset)).build());
      }

      if (d.isTool()) {
         s.setData(DataComponentTypes.TOOL, tool(d));
      } else if (s.hasData(DataComponentTypes.TOOL) && d.isMelee()) {
         s.unsetData(DataComponentTypes.TOOL);
      }

      if (d.isWeapon() || d.isTool() || d.isArmor() || d.isMythic()) {
         s.setData(DataComponentTypes.ENCHANTABLE, Enchantable.enchantable(8 + d.tier * 2));
      }

      if (SCOPED.contains(d.id)) {
         s.setData(
            DataComponentTypes.CONSUMABLE,
            Consumable.consumable()
               .consumeSeconds(3600.0F)
               .animation(ItemUseAnimation.SPYGLASS)
               .sound(Key.key("minecraft", "intentionally_empty"))
               .hasConsumeParticles(false)
               .build()
         );
      }

      if (d.type.equals("drill")) {
         // Task 66: a drill is "in use" for as long as right-click is held (no animation, no sound); the gadget
         // HeldBore reads that to bore. Never finishes, so nothing is consumed.
         s.setData(
            DataComponentTypes.CONSUMABLE,
            Consumable.consumable()
               .consumeSeconds(3600.0F)
               .animation(ItemUseAnimation.NONE)
               .sound(Key.key("minecraft", "intentionally_empty"))
               .hasConsumeParticles(false)
               .build()
         );
      }

      if (d.type.equals("whip")) {
         s.setData(DataComponentTypes.ATTACK_RANGE, AttackRange.attackRange().minReach(0.0F).maxReach(7.0F).build());
      }

      if (d.type.equals("spear")) {
         s.setData(DataComponentTypes.ATTACK_RANGE, AttackRange.attackRange().minReach(0.0F).maxReach(4.5F).build());
      }

      s.setData(DataComponentTypes.LORE, ItemLore.lore(this.lore(d, c)));
      s.setData(
         DataComponentTypes.TOOLTIP_DISPLAY,
         TooltipDisplay.tooltipDisplay().addHiddenComponents(DataComponentTypes.UNBREAKABLE, DataComponentTypes.EQUIPPABLE).build()
      );
      s.editPersistentDataContainer(pdc -> {
         pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, d.id);
         pdc.set(Keys.VERSION, PersistentDataType.STRING, c.version);
      });
      ArmorStats.apply(s);
      return s;
   }

   private ItemStack buildMaterial(MaterialDef m, Content c) {
      Material base = m.base == null ? Material.PAPER : Material.matchMaterial(m.base);
      if (base == null || !base.isItem()) {
         base = Material.PAPER;
      }

      ItemStack s = ItemStack.of(base);
      s.setData(DataComponentTypes.ITEM_NAME, Component.text(m.name, RARITY_COLORS.getOrDefault(m.rarity, NamedTextColor.WHITE)));
      s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", m.id));
      s.setData(DataComponentTypes.MAX_STACK_SIZE, 64);
      if (s.hasData(DataComponentTypes.FOOD)) {
         s.unsetData(DataComponentTypes.FOOD);
      }

      if (s.hasData(DataComponentTypes.CONSUMABLE)) {
         s.unsetData(DataComponentTypes.CONSUMABLE);
      }

      List<Component> lore = new ArrayList<>();
      lore.add(plain("Material · " + cap(m.rarity), DARK));
      if (m.description != null) {
         wrap(m.description, 38).forEach(l -> lore.add(plain(l, GREY).decorate(TextDecoration.ITALIC)));
      }

      s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
      s.editPersistentDataContainer(pdc -> {
         pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, m.id);
         pdc.set(Keys.VERSION, PersistentDataType.STRING, c.version);
      });
      return s;
   }

   private static void summonUse(ItemDef d, Content c, List<Component> out) {
      try {
         JsonElement raw = c.raw("bosses");
         JsonArray arr = raw == null
            ? null
            : (raw.isJsonArray() ? raw.getAsJsonArray() : (raw.getAsJsonObject().has("bosses") ? raw.getAsJsonObject().getAsJsonArray("bosses") : null));
         if (arr == null) {
            return;
         }

         for (JsonElement e : arr) {
            JsonObject b = e.getAsJsonObject();
            if (b.has("summon_item") && ("eventyr:" + d.id).equals(b.get("summon_item").getAsString())) {
               String boss = b.has("name") ? b.get("name").getAsString() : b.get("id").getAsString();
               String place = b.has("arena") ? cap(b.get("arena").getAsString().replace('_', ' ')) : "its arena";
               JsonElement sd = c.raw("structures");
               if (sd != null && b.has("arena")) {
                  for (JsonElement se : sd.isJsonArray() ? sd.getAsJsonArray() : sd.getAsJsonObject().getAsJsonArray("structures")) {
                     JsonObject so = se.getAsJsonObject();
                     if (so.get("id").getAsString().equals(b.get("arena").getAsString()) && so.has("name")) {
                        place = so.get("name").getAsString();
                     }
                  }
               }

               out.add(Component.empty());
               wrap("Right-click the altar in " + place + " to summon " + boss + ".", 38).forEach(l -> out.add(plain(l, TextColor.color(8377599))));
               return;
            }
         }
      } catch (RuntimeException var15) {
      }
   }

   private List<Component> lore(ItemDef d, Content c) {
      List<Component> out = new ArrayList<>();
      String head = cap(d.type) + " · " + cap(d.rarity) + (d.element != null && !d.element.equals("none") ? " · " + cap(d.element) : "");
      out.add(plain(head, DARK));
      if (d.isMythic()) {
         out.add(plain("Only one exists in the world", RARITY_COLORS.get("mythic")).decorate(TextDecoration.BOLD));
      }
      if (d.isAscended()) {
         out.add(plain("Written by one player, forged at the Ascend Forge", RARITY_COLORS.get("ascended")).decorate(TextDecoration.BOLD));
      }

      if (d.isRanged() && d.stats.containsKey("projectile_damage")) {
         out.add(plain("Projectile damage " + fmt(d.stat("projectile_damage", 0.0)), GREY));
      }

      if (d.isTool()) {
         out.add(
            plain("Mines like a " + MINES_LIKE[Math.min(4, (int)d.stat("mining_tier", 0.0) + 1)] + " pickaxe · speed " + fmt(d.stat("mining_speed", 1.0)), GREY)
         );
      }

      if (d.lore != null) {
         out.add(Component.empty());
         wrap(d.lore, 38).forEach(l -> out.add(plain(l, GREY).decorate(TextDecoration.ITALIC)));
      }

      summonUse(d, c, out);
      if (!d.abilities.isEmpty()) {
         out.add(Component.empty());
      }

      for (AbilityRef a : d.abilities) {
         out.add(this.abilityLine(a, c));
      }

      extraLore(d, c, out);
      if (d.set != null) {
         SetDef set = c.sets.get(d.set);
         if (set != null) {
            out.add(Component.empty());
            out.add(plain("Set: " + set.name, GOLD));
            wrap(set.bonus_text, 40).forEach(l -> out.add(plain(l, GREY)));
         }
      }

      if (d.credit != null) {
         out.add(Component.empty());
         out.add(plain("\ud83d\udca1 Idea by " + d.credit, TextColor.color(7127974)));
      }

      return out;
   }

   private Component abilityLine(AbilityRef a, Content c) {
      String control = control(a.trigger);
      if (a.isSignature()) {
         SignatureDef s = c.signatures.get(a.signatureId());
         String name = s == null ? a.signatureId() : s.name;
         return plain("★ ", GOLD).append(plain(control + name, GOLD)).append(plain(cooldown(a.cooldown), DARK));
      } else {
         return plain("• " + control + cap(a.id.replace('_', ' ')), GREY).append(plain(cooldown(a.cooldown), DARK));
      }
   }

   private static void extraLore(ItemDef d, Content c, List<Component> out) {
      if ("artifact".equals(d.type) || "accessory".equals(d.type)) {
         ArtifactModule am = ArtifactModule.get();
         String slot = am == null ? "charm" : am.slotFor(d);
         out.add(Component.empty());
         out.add(plain("Artifact slot: " + cap(slot) + " · right-click to wear", GOLD));
         out.add(plain("Everything you wear stacks · /artifacts", DARK));
      }

      if (d.id.equals("heliarch_uplink")) {
         out.add(plain("Each player may fire it 3 times, ever.", GREY));
         out.add(plain("Charges 10 minutes per shot under open sky.", GREY));
      }

      for (AbilityRef a : d.abilities) {
         if ("sig:lunar_script".equals(a.id)) {
            SignatureDef s = c.signatures.get("lunar_script");
            if (s != null && s.params != null) {
               out.add(plain("Spells by moon phase:", DARK));

               for (String phase : List.of(
                  "full", "waning_gibbous", "last_quarter", "waning_crescent", "new_moon", "waxing_crescent", "first_quarter", "waxing_gibbous"
               )) {
                  if (s.params.has(phase)) {
                     out.add(plain("  " + cap(phase.replace('_', ' ')) + ": " + s.params.get(phase).getAsString(), GREY));
                  }
               }
            }
         }
      }
   }

   public static String control(String trigger) {
      String var1 = trigger == null ? "" : trigger;

      return switch (var1) {
         case "right_click" -> "[Right-click] ";
         case "sneak_right_click" -> "[Sneak + Right-click] ";
         case "swap_hand" -> "[F] ";
         case "on_shoot" -> "[Shoot] ";
         case "on_hit" -> "On hit: ";
         case "on_kill" -> "On kill: ";
         case "on_hurt" -> "When hurt: ";
         case "on_sneak" -> "[Sneak] ";
         case "on_break" -> "On break: ";
         default -> "";
      };
   }

   private static String cooldown(int ticks) {
      if (ticks <= 0) {
         return "";
      } else {
         double s = ticks / 20.0;
         return " · " + (s == Math.floor(s) ? String.valueOf((int)s) : String.format(Locale.ROOT, "%.1f", s)) + "s";
      }
   }

   // $VF: One or more variable merging failures!
   // $VF: Could not properly define all variable types!
   // Please report this to the Vineflower issue tracker, at https://github.com/Vineflower/vineflower/issues with a copy of the class file (if you have the rights to distribute it!)
   private static Tool tool(ItemDef d) {
      int tier = (int)d.stat("mining_tier", 0.0) + 1;
      float speed = (float)d.stat("mining_speed", 4.0);

      TagKey<BlockType> incorrect = switch (tier) {
         case 0 -> BlockTypeTagKeys.INCORRECT_FOR_WOODEN_TOOL;
         case 1 -> BlockTypeTagKeys.INCORRECT_FOR_STONE_TOOL;
         case 2 -> BlockTypeTagKeys.INCORRECT_FOR_IRON_TOOL;
         case 3 -> BlockTypeTagKeys.INCORRECT_FOR_DIAMOND_TOOL;
         default -> BlockTypeTagKeys.INCORRECT_FOR_NETHERITE_TOOL;
      };
      Registry<BlockType> blocks = RegistryAccess.registryAccess().getRegistry(RegistryKey.BLOCK);
      io.papermc.paper.datacomponent.item.Tool.Builder b = Tool.tool().defaultMiningSpeed(1.0F).damagePerBlock(1);
      b.addRule(Tool.rule(blocks.getTag(incorrect), null, TriState.FALSE));
      List<TagKey<BlockType>> mine = switch (d.type) {
         case "pickaxe" -> List.of(BlockTypeTagKeys.MINEABLE_PICKAXE);
         case "drill" -> List.of(BlockTypeTagKeys.MINEABLE_PICKAXE, BlockTypeTagKeys.MINEABLE_SHOVEL);
         case "shovel" -> List.of(BlockTypeTagKeys.MINEABLE_SHOVEL);
         case "hoe" -> List.of(BlockTypeTagKeys.MINEABLE_HOE);
         default -> List.of(BlockTypeTagKeys.MINEABLE_AXE);
      };
      for (TagKey<BlockType> t : mine) {
         b.addRule(Tool.rule(blocks.getTag(t), speed, TriState.TRUE));
      }

      return b.build();
   }

   private static void addStat(Builder b, ItemDef d, String stat, Attribute attr, EquipmentSlotGroup group, Operation op) {
      double v = d.stat(stat, 0.0);
      if (v != 0.0) {
         b.addModifier(attr, new AttributeModifier(Keys.key(stat + "_" + group.toString().toLowerCase(Locale.ROOT)), v, op, group), group);
      }
   }

   private static AttributeModifier mod(String name, double amount, EquipmentSlotGroup group) {
      return new AttributeModifier(Keys.key(name), amount, Operation.ADD_NUMBER, group);
   }

   private static EquipmentSlot slot(String type) {
      return switch (type) {
         case "helmet" -> EquipmentSlot.HEAD;
         case "chestplate" -> EquipmentSlot.CHEST;
         case "leggings" -> EquipmentSlot.LEGS;
         default -> EquipmentSlot.FEET;
      };
   }

   private static EquipmentSlotGroup slotGroup(String type) {
      return switch (type) {
         case "helmet" -> EquipmentSlotGroup.HEAD;
         case "chestplate" -> EquipmentSlotGroup.CHEST;
         case "leggings" -> EquipmentSlotGroup.LEGS;
         default -> EquipmentSlotGroup.FEET;
      };
   }

   public static Component plain(String text, TextColor color) {
      return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
   }

   public static String cap(String s) {
      return s != null && !s.isEmpty() ? Character.toUpperCase(s.charAt(0)) + s.substring(1) : "";
   }

   private static String fmt(double v) {
      return v == Math.floor(v) ? String.valueOf((long)v) : String.format(Locale.ROOT, "%.1f", v);
   }

   public static List<String> wrap(String text, int width) {
      List<String> lines = new ArrayList<>();
      StringBuilder line = new StringBuilder();

      for (String word : text.split(" ")) {
         if (line.length() > 0 && line.length() + word.length() + 1 > width) {
            lines.add(line.toString());
            line.setLength(0);
         }

         if (line.length() > 0) {
            line.append(' ');
         }

         line.append(word);
      }

      if (line.length() > 0) {
         lines.add(line.toString());
      }

      return lines;
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent e) {
      this.refreshInventory(e.getPlayer());
      this.refreshAll(e.getPlayer().getEnderChest());
      restoreHealth(e.getPlayer());
   }

   /**
    * Owner 2026-11-06: "make over joining keep the exact amount of health not cutting down to 10 hearts". Vanilla loads
    * health before armor/artifact max-health bonuses are applied and clamps it to 20. The exact health is saved on quit
    * and put back once the bonuses are active (checked over the first 3 seconds).
    */
   private static final NamespacedKey QUIT_HEALTH = Keys.key("quit_health");

   @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
   public void onQuitHealth(org.bukkit.event.player.PlayerQuitEvent e) {
      Player p = e.getPlayer();
      if (!p.isDead() && p.getHealth() > 0) p.getPersistentDataContainer().set(QUIT_HEALTH, PersistentDataType.DOUBLE, p.getHealth());
   }

   private void restoreHealth(Player p) {
      Double saved = p.getPersistentDataContainer().get(QUIT_HEALTH, PersistentDataType.DOUBLE);
      if (saved == null || !Double.isFinite(saved) || saved <= 0) return;
      for (long delay : new long[]{2L, 10L, 20L, 40L, 60L}) {
         org.bukkit.Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            if (!p.isOnline() || p.isDead()) return;
            double max = p.getAttribute(Attribute.MAX_HEALTH) == null ? 20 : p.getAttribute(Attribute.MAX_HEALTH).getValue();
            double want = Math.min(saved, max);
            if (p.getHealth() < want) p.setHealth(want);
         }, delay);
      }
      org.bukkit.Bukkit.getScheduler().runTaskLater(this.plugin, () -> p.getPersistentDataContainer().remove(QUIT_HEALTH), 61L);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPickup(EntityPickupItemEvent e) {
      if (e.getEntity() instanceof Player p && isCustom(e.getItem().getItemStack())) {
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.item.ItemModule").runTask(this.plugin, () -> {
            if (p.isOnline()) {
               this.refreshInventory(p);
            }
         });
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onOpen(InventoryOpenEvent e) {
      Inventory inv = e.getInventory();
      InventoryHolder holder = inv.getHolder(false);
      if (inv.getType() == InventoryType.ENDER_CHEST || holder instanceof Container || holder instanceof DoubleChest) {
         this.refreshAll(inv);
      }
   }

   @EventHandler
   public void onClose(InventoryCloseEvent e) {
      if (e.getPlayer() instanceof Player p) {
         this.refreshInventory(p);
      }
   }

   /**
    * Owner 2026-11-06: "repair all that has lost". One pass per item: any item with lost durability (custom or
    * vanilla) is repaired once, and existing fishing armor gets the same x1.3 armor and x2 durability as new pieces.
    * The marker makes it a one-time gift, so later wear is normal.
    */
   private static final NamespacedKey REPAIRED = Keys.key("repaired_20261106");

   static boolean repairOnce(ItemStack s) {
      if (s == null || s.isEmpty() || s.getAmount() != 1 || s.getPersistentDataContainer().has(REPAIRED)) return false;
      boolean fishArmor = false;
      var mods = s.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
      if (mods != null) {
         Builder b = ItemAttributeModifiers.itemAttributes();
         for (var e : mods.modifiers()) {
            var m = e.modifier();
            String k = m.getKey().getKey();
            if (Keys.NS.equals(m.getKey().getNamespace()) && (k.startsWith("fishing_armor_") || k.startsWith("fishing_toughness_"))) {
               fishArmor = true;
               m = new org.bukkit.attribute.AttributeModifier(m.getKey(), m.getAmount() * ArmorStats.BOOST, m.getOperation(), m.getSlotGroup());
            }
            b.addModifier(e.attribute(), m, e.getGroup(), e.display());
         }
         if (fishArmor) s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, b.build());
      }
      Integer max = s.getData(DataComponentTypes.MAX_DAMAGE);
      if (fishArmor && max != null && max == 420) s.setData(DataComponentTypes.MAX_DAMAGE, 840);
      Integer dmg = s.getData(DataComponentTypes.DAMAGE);
      if (!fishArmor && (dmg == null || dmg <= 0)) return false;
      if (dmg != null && dmg > 0) s.setData(DataComponentTypes.DAMAGE, 0);
      s.editPersistentDataContainer(p -> p.set(REPAIRED, PersistentDataType.BYTE, (byte) 1));
      return true;
   }

   private void refreshAll(Inventory inv) {
      ItemStack[] contents = inv.getContents();
      boolean changed = false;

      for (int i = 0; i < contents.length; i++) {
         ItemStack s = contents[i];
         if (isCustom(s)) {
            ItemStack r = this.refresh(s);
            if (r != s) {
               contents[i] = r;
               changed = true;
            }
         }
         if (repairOnce(contents[i])) changed = true;
         if (dk.ondskabensherre.eventyr.fishing.FishItems.ensureSize(contents[i])) changed = true;
      }

      if (changed) {
         inv.setContents(contents);
      }
   }

   public void refreshInventory(Player p) {
      ItemStack[] contents = p.getInventory().getContents();
      boolean changed = false;

      for (int i = 0; i < contents.length; i++) {
         ItemStack s = contents[i];
         if (isCustom(s)) {
            ItemStack r = this.refresh(s);
            if (r != s) {
               contents[i] = r;
               changed = true;
            }
         }
         if (repairOnce(contents[i])) changed = true;
         if (dk.ondskabensherre.eventyr.fishing.FishItems.ensureSize(contents[i])) changed = true;
      }

      if (changed) {
         p.getInventory().setContents(contents);
      }
   }

   @Override
   public void reload() {
      for (Player p : this.plugin.getServer().getOnlinePlayers()) {
         this.refreshInventory(p);
      }
   }
}
