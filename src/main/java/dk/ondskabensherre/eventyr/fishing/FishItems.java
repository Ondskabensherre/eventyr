package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Builds every fishing item (fish, rods, bait, gear, cooked food) and reads them back. All of them carry the PDC id
 * {@code eventyr:id = "fishing:<id>"} (fish: {@code fishing:fish_<species>}, rods {@code fishing:rod_<id>},
 * bait {@code fishing:bait_<id>}, gear {@code fishing:<id>}), so they never clash with items.json.
 */
public final class FishItems {
    private FishItems() {}

    public static final String PREFIX = "fishing:";
    public static final NamespacedKey SPECIES = Keys.key("fish_species");
    public static final NamespacedKey WEIGHT = Keys.key("fish_weight");
    public static final NamespacedKey VARIANTS = Keys.key("fish_variants");
    /** The most valuable mutation alone (read by the cooking module). */
    public static final NamespacedKey VARIANT = Keys.key("fish_variant");
    public static final NamespacedKey CATCHER = Keys.key("fish_catcher");
    public static final NamespacedKey CATCHER_UUID = Keys.key("fish_catcher_uuid");
    public static final NamespacedKey DATE = Keys.key("fish_date");
    public static final NamespacedKey CATCH_ID = Keys.key("fish_catch_id");
    public static final NamespacedKey RECORD = Keys.key("fish_record");
    public static final NamespacedKey BAG = Keys.key("tackle_bag");
    public static final NamespacedKey BAG_ID = Keys.key("tackle_bag_id");
    public static final NamespacedKey BLANK = Keys.key("fishing_blank");

    static final TextColor GREY = TextColor.color(0xA8A8A8);
    static final TextColor DARK = TextColor.color(0x707070);
    static final TextColor GOLD = TextColor.color(0xFFC94A);
    static final TextColor AQUA = TextColor.color(0x6CC3E6);

    // ------------------------------------------------------------------ reading

    /** The fishing id without the prefix ("fish_mudscale_carp", "rod_deepline", "tackle_bag"), or null. */
    public static String id(ItemStack s) {
        String id = ItemModule.idOf(s);
        return id != null && id.startsWith(PREFIX) ? id.substring(PREFIX.length()) : null;
    }

    public static boolean isFish(ItemStack s) {
        String id = id(s);
        return id != null && id.startsWith("fish_") && s.getPersistentDataContainer().has(SPECIES, PersistentDataType.STRING);
    }

    public static String species(ItemStack s) {
        return s.getPersistentDataContainer().get(SPECIES, PersistentDataType.STRING);
    }

    public static double weight(ItemStack s) {
        return s.getPersistentDataContainer().getOrDefault(WEIGHT, PersistentDataType.DOUBLE, 0.0);
    }

    public static List<String> variants(ItemStack s) {
        String raw = s.getPersistentDataContainer().getOrDefault(VARIANTS, PersistentDataType.STRING, "");
        return raw.isEmpty() ? List.of() : List.of(raw.split(","));
    }

    public static String catchId(ItemStack s) {
        return s.getPersistentDataContainer().get(CATCH_ID, PersistentDataType.STRING);
    }

    public static boolean isRecord(ItemStack s) {
        return s.getPersistentDataContainer().has(RECORD, PersistentDataType.BYTE);
    }

    public static boolean isBlank(ItemStack s) {
        return s != null && !s.isEmpty() && s.hasItemMeta() && s.getPersistentDataContainer().has(BLANK, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------------ fish

    /** Size word for the fraction of the species' weight range (above 1 = beyond the normal maximum). */
    public static String sizeWord(double t) {
        if (t < 0.12) return "Tiny";
        if (t < 0.3) return "Small";
        if (t < 0.7) return "";
        if (t < 0.9) return "Big";
        if (t <= 1.0) return "Huge";
        return "Colossal";
    }

    /** Model size class (custom_model_data string 2): the pack scales the fish in hand and on the ground. */
    public static String sizeKey(double t) {
        String w = sizeWord(t).toLowerCase(Locale.ROOT);
        return w.isEmpty() ? "normal" : w;
    }

    /**
     * Fish caught before 2026-11-06 have no size class; give them one from their stored weight. Returns true when
     * the stack changed.
     */
    public static boolean ensureSize(ItemStack s) {
        if (s == null || s.isEmpty()) return false;
        var pdc = s.getPersistentDataContainer();
        String spId = pdc.get(SPECIES, PersistentDataType.STRING);
        Double kg = pdc.get(WEIGHT, PersistentDataType.DOUBLE);
        String id = pdc.get(Keys.ITEM_ID, PersistentDataType.STRING);
        if (spId == null || kg == null || id == null || !id.startsWith(PREFIX + "fish_")) return false;
        CustomModelData cmd = s.getData(DataComponentTypes.CUSTOM_MODEL_DATA);
        if (cmd == null || cmd.strings().size() >= 3) return false;
        FishingModule m = FishingModule.get();
        FishingData.Species sp = m == null ? null : m.data().species(spId);
        if (sp == null) return false;
        CustomModelData.Builder b = CustomModelData.customModelData();
        for (String str : cmd.strings()) b.addString(str);
        while (cmd.strings().size() < 2 && b.build().strings().size() < 2) b.addString("none");
        b.addString(sizeKey(sizeFraction(sp, kg)));
        for (var c : cmd.colors()) b.addColor(c);
        for (float f : cmd.floats()) b.addFloat(f);
        for (boolean f : cmd.flags()) b.addFlag(f);
        s.setData(DataComponentTypes.CUSTOM_MODEL_DATA, b.build());
        return true;
    }

    public static double sizeFraction(FishingData.Species sp, double kg) {
        double span = Math.max(0.001, sp.weight[1] - sp.weight[0]);
        return (kg - sp.weight[0]) / span;
    }

    public static String kg(double kg) {
        if (kg >= 100) return String.format(Locale.ROOT, "%.0f", kg);
        if (kg >= 10) return String.format(Locale.ROOT, "%.1f", kg);
        return String.format(Locale.ROOT, "%.2f", kg).replaceAll("0$", "");
    }

    public static TextColor color(String hex) {
        TextColor c = TextColor.fromHexString(hex);
        return c == null ? NamedTextColor.WHITE : c;
    }

    /** "Shiny Big Mudscale Carp" with each mutation in its own colour and the name in the rarity colour. */
    public static Component fishName(FishingData d, FishingData.Species sp, double kg, List<FishingData.Variant> vs) {
        Component name = Component.empty();
        for (FishingData.Variant v : vs) name = name.append(Component.text(v.name + " ", color(v.color)));
        String size = sizeWord(sizeFraction(sp, kg));
        if (!size.isEmpty()) name = name.append(Component.text(size + " ", TextColor.color(0xE8E8E8)));
        return name.append(Component.text(sp.name, color(d.rarity(sp.rarity).color))).decoration(TextDecoration.ITALIC, false);
    }

    private static Material fishBase(FishingData d, FishingData.Species sp) {
        if ("food".equals(sp.kind)) return d.rank(sp.rarity) >= d.rank("rare") ? Material.PUFFERFISH : Material.TROPICAL_FISH;
        return Material.COD;
    }

    /**
     * Builds one caught fish. {@code count} is how many of this species the catcher has caught (shown in lore);
     * {@code catcher} may be null for admin copies.
     */
    public static ItemStack fish(FishingData d, FishingData.Species sp, double kg, List<FishingData.Variant> vs,
                                 Player catcher, int count, boolean record) {
        ItemStack s = ItemStack.of(fishBase(d, sp));
        FishingData.Rarity rar = d.rarity(sp.rarity);
        s.setData(DataComponentTypes.ITEM_NAME, fishName(d, sp, kg, vs));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "fish_" + sp.id));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        // visuals: index 0 = albino texture switch, index 1 = mutation badge, colour 0 = tint
        String visual = "none", badge = "none";
        Color tint = Color.WHITE;
        double best = 0;
        boolean glint = false;
        for (FishingData.Variant v : vs) {
            if ("albino".equals(v.tint)) visual = "albino";
            else if (v.tint != null && tint.equals(Color.WHITE)) tint = Color.fromRGB(Integer.parseInt(v.tint.substring(1), 16));
            if (v.badge != null && v.price > best) { best = v.price; badge = v.badge; }
            glint |= v.glint;
        }
        s.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData()
                .addString(visual).addString(badge).addString(sizeKey(sizeFraction(sp, kg))).addColor(tint).build());
        if (glint) s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        if ("food".equals(sp.kind) && sp.food != null) {
            s.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(sp.food.nutrition).saturation(sp.food.saturation).build());
            s.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable().consumeSeconds(1.6f).animation(ItemUseAnimation.EAT).build());
        } else {
            s.unsetData(DataComponentTypes.FOOD);
            s.unsetData(DataComponentTypes.CONSUMABLE);
        }
        long now = System.currentTimeMillis();
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain(rar.name + " Â· " + kindLabel(sp.kind), color(rar.color)));
        lore.add(fishName(d, sp, kg, vs).append(ItemModule.plain(" Â· " + kg(kg) + " kg", TextColor.color(0xF4F4F4))));
        if (record) lore.add(ItemModule.plain("â˜… Server record at catch", GOLD));
        if (catcher != null) {
            lore.add(ItemModule.plain("Caught by " + catcher.getName() + " Â· " + LocalDate.now(ZoneId.systemDefault()), DARK));
            if (count > 0) lore.add(ItemModule.plain("Bestiary: " + sp.name + " #" + count, DARK));
        }
        if (sp.description != null && !sp.description.isEmpty()) {
            lore.add(Component.empty());
            ItemModule.wrap(sp.description, 38).forEach(l -> lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        }
        lore.add(Component.empty());
        if ("food".equals(sp.kind)) lore.add(ItemModule.plain("Edible Â· cook it for a hearty meal", AQUA));
        if (!sp.yields.isEmpty()) lore.add(ItemModule.plain("[Sneak + Right-click] Fillet for materials", AQUA));
        lore.add(ItemModule.plain("Sell it to a Fishmonger", AQUA));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        String varList = String.join(",", vs.stream().map(v -> v.id).toList());
        String primary = vs.stream().max((a, b) -> Double.compare(a.price, b.price)).map(v -> v.id).orElse(null);
        s.editPersistentDataContainer(pdc -> {
            pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, PREFIX + "fish_" + sp.id);
            pdc.set(SPECIES, PersistentDataType.STRING, sp.id);
            pdc.set(WEIGHT, PersistentDataType.DOUBLE, kg);
            if (!varList.isEmpty()) pdc.set(VARIANTS, PersistentDataType.STRING, varList);
            if (primary != null) pdc.set(VARIANT, PersistentDataType.STRING, primary);
            if (catcher != null) {
                pdc.set(CATCHER, PersistentDataType.STRING, catcher.getName());
                pdc.set(CATCHER_UUID, PersistentDataType.STRING, catcher.getUniqueId().toString());
            }
            pdc.set(DATE, PersistentDataType.LONG, now);
            pdc.set(CATCH_ID, PersistentDataType.STRING, UUID.randomUUID().toString());
            if (record) pdc.set(RECORD, PersistentDataType.BYTE, (byte) 1);
        });
        return s;
    }

    /**
     * An exotic catch that is a melee weapon: a huge fish swung like a club (tier-7 damage, durability, enchantable as
     * a sword). Carries the same catch PDC as a fish (species, weight, catcher, date, catch id) but the item id
     * {@code fishing:weapon_<species>}, so fishmongers never buy it.
     */
    public static ItemStack weapon(FishingData d, FishingData.Species sp, double kg, Player catcher, int count) {
        FishingData.Weapon w = sp.weapon;
        ItemStack s = ItemStack.of(Material.IRON_SWORD);
        FishingData.Rarity rar = d.rarity(sp.rarity);
        TextColor rc = color(rar.color);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(sp.name, rc).decoration(TextDecoration.ITALIC, false));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "fishing/weapon_" + sp.id));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.MAX_DAMAGE, w.durability);
        longReach(s, w);
        s.setData(DataComponentTypes.DAMAGE, 0);
        s.setData(DataComponentTypes.ENCHANTABLE, io.papermc.paper.datacomponent.item.Enchantable.enchantable(22));
        s.setData(DataComponentTypes.USE_COOLDOWN, io.papermc.paper.datacomponent.item.UseCooldown
                .useCooldown((float) w.slap_cooldown).cooldownGroup(FishWeapons.COOLDOWN).build());
        ItemAttributeModifiers.Builder b = ItemAttributeModifiers.itemAttributes();
        b.addModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(Keys.key("damage"), w.damage - 1,
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
        b.addModifier(Attribute.ATTACK_SPEED, new AttributeModifier(Keys.key("speed"), w.attack_speed - 4,
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
        s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, b.build());
        s.unsetData(DataComponentTypes.TOOL);
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain(rar.name + " Â· Fish weapon", rc));
        lore.add(ItemModule.plain(sp.name + " Â· " + kg(kg) + " kg", TextColor.color(0xF4F4F4)));
        if (catcher != null) {
            lore.add(ItemModule.plain("Caught by " + catcher.getName() + " Â· " + LocalDate.now(ZoneId.systemDefault()), DARK));
            if (count > 0) lore.add(ItemModule.plain("Bestiary: " + sp.name + " #" + count, DARK));
        }
        lore.add(Component.empty());
        lore.add(ItemModule.plain("Wet Slap", GOLD).append(ItemModule.plain(" Â· fully charged hits launch the target", GREY)));
        lore.add(ItemModule.plain("  and leave it soaked (slowed, cannot sprint)", GREY));
        lore.add(ItemModule.plain("[Right-click] Tidal Slap", GOLD).append(ItemModule.plain(" Â· a " + (int) w.slap_range
                + "-block wave", GREY)));
        lore.add(ItemModule.plain("  " + (int) w.slap_damage + " damage, knockback Â· " + (int) w.slap_cooldown + "s cooldown", GREY));
        if (sp.description != null && !sp.description.isEmpty()) {
            lore.add(Component.empty());
            ItemModule.wrap(sp.description, 38).forEach(l -> lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        long now = System.currentTimeMillis();
        s.editPersistentDataContainer(pdc -> {
            pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, PREFIX + "weapon_" + sp.id);
            pdc.set(SPECIES, PersistentDataType.STRING, sp.id);
            pdc.set(WEIGHT, PersistentDataType.DOUBLE, kg);
            if (catcher != null) {
                pdc.set(CATCHER, PersistentDataType.STRING, catcher.getName());
                pdc.set(CATCHER_UUID, PersistentDataType.STRING, catcher.getUniqueId().toString());
            }
            pdc.set(DATE, PersistentDataType.LONG, now);
            pdc.set(CATCH_ID, PersistentDataType.STRING, UUID.randomUUID().toString());
        });
        return s;
    }

    private static String kindLabel(String kind) {
        return switch (kind == null ? "" : kind) {
            case "food" -> "Food fish";
            case "material" -> "Material fish";
            case "treasure" -> "Trophy fish";
            case "trash" -> "Junk";
            default -> "Fish";
        };
    }

    // ------------------------------------------------------------------ rods, bait, gear

    /** Owner 2026-11-06: the Old Slapper hits from far away ("knockback 20 and long range"). */
    public static void longReach(ItemStack s, FishingData.Weapon w) {
        if (w == null || w.knockback < 10 || s.hasData(DataComponentTypes.ATTACK_RANGE)) return;
        s.setData(DataComponentTypes.ATTACK_RANGE, io.papermc.paper.datacomponent.item.AttackRange.attackRange()
                .minReach(0.0F).maxReach(9.0F).build());
    }

    public static ItemStack rod(FishingData d, FishingData.Rod r) {
        ItemStack s = ItemStack.of(Material.FISHING_ROD);
        TextColor c = ItemModule.RARITY_COLORS.getOrDefault(r.legendaryQuality() ? "legendary" : r.tier >= 6 ? "epic" : r.tier >= 3 ? "rare" : r.tier >= 1 ? "uncommon" : "common", NamedTextColor.WHITE);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(r.name, c));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "rod_" + r.id));
        s.setData(DataComponentTypes.MAX_DAMAGE, 64 + r.tier * 96 + (r.legendaryQuality() ? 600 : 0));
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain("Fishing Rod Â· " + ItemModule.stage(r.tier) + (r.treasure_only ? " Â· Treasure" : ""), DARK));
        lore.add(stat("Lure", sign(r.lure)));
        lore.add(stat("Luck", sign(r.luck)));
        lore.add(stat("Control", Math.round(r.control * 100) + "% catch zone"));
        lore.add(stat("Resilience", Math.round(r.resilience * 100) + "% slower escape"));
        lore.add(stat("Max weight", kg(r.max_weight) + " kg"));
        if (r.perk_text != null) {
            lore.add(Component.empty());
            ItemModule.wrap(r.perk_text, 40).forEach(l -> lore.add(ItemModule.plain(l, GOLD)));
        }
        lore.add(Component.empty());
        ItemModule.wrap(r.description, 38).forEach(l -> lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        tag(s, "rod_" + r.id);
        return s;
    }

    /** Stats line for the basic vanilla rod is not needed: vanilla rods stay untouched. */
    private static Component stat(String name, String value) {
        return ItemModule.plain(name + ": ", GREY).append(ItemModule.plain(value, TextColor.color(0xF4F4F4)));
    }

    private static String sign(double v) {
        return (v >= 0 ? "+" : "") + (v == Math.floor(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v));
    }

    public static ItemStack bait(FishingData d, FishingData.Bait b, int amount) {
        ItemStack s = ItemStack.of(Material.WHEAT_SEEDS);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(b.name, ItemModule.RARITY_COLORS.getOrDefault(b.rarity, NamedTextColor.WHITE)));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "bait_" + b.id));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 64);
        List<Component> lore = new ArrayList<>();
        lore.add(ItemModule.plain("Bait Â· hold it in your off-hand (or keep it in a Tackle Bag)", DARK));
        if (b.lure != 0) lore.add(stat("Lure", sign(b.lure)));
        if (b.luck != 0) lore.add(stat("Luck", sign(b.luck)));
        if (b.variant_mult != 1) lore.add(stat("Mutations", "x" + b.variant_mult));
        if (!b.targets.isEmpty()) lore.add(stat("Attracts", String.join(", ", b.targets) + " fish x" + b.target_mult));
        lore.add(Component.empty());
        ItemModule.wrap(b.description, 38).forEach(l -> lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        lore.add(ItemModule.plain("One is used per catch.", DARK));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        tag(s, "bait_" + b.id);
        s.setAmount(Math.max(1, Math.min(64, amount)));
        return s;
    }

    public static ItemStack gear(FishingData d, FishingData.Gear g, int amount) {
        Material base = switch (g.type) {
            case "helmet" -> Material.IRON_HELMET;
            case "chestplate" -> Material.IRON_CHESTPLATE;
            case "leggings" -> Material.IRON_LEGGINGS;
            case "boots" -> Material.IRON_BOOTS;
            case "food" -> Material.COOKED_COD;
            case "internal" -> Material.STRUCTURE_VOID;
            default -> Material.PRISMARINE_CRYSTALS;
        };
        ItemStack s = ItemStack.of(base);
        TextColor c = ItemModule.RARITY_COLORS.getOrDefault(g.rarity, NamedTextColor.WHITE);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(g.name, c));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "fishing/" + g.id));
        boolean stack = g.type.equals("material") || g.type.equals("food") || g.type.equals("bait_box");
        s.setData(DataComponentTypes.MAX_STACK_SIZE, stack ? 64 : 1);
        List<Component> lore = new ArrayList<>();
        switch (g.type) {
            case "helmet", "chestplate", "leggings", "boots" -> armor(d, g, s, lore);
            case "food" -> {
                s.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition((int) g.stat("nutrition", 6))
                        .saturation((float) g.stat("saturation", 6)).build());
                Consumable.Builder cb = Consumable.consumable().consumeSeconds(1.6f).animation(ItemUseAnimation.EAT);
                double regen = g.stat("regen_seconds", 0);
                if (regen > 0) cb.addEffect(ConsumeEffect.applyStatusEffects(
                        List.of(new PotionEffect(PotionEffectType.REGENERATION, (int) (regen * 20), 0)), 1f));
                s.setData(DataComponentTypes.CONSUMABLE, cb.build());
                lore.add(ItemModule.plain("Food Â· " + (int) g.stat("nutrition", 6) + " hunger", DARK));
            }
            case "charm" -> {
                lore.add(ItemModule.plain("Fishing charm Â· works anywhere in your inventory or Tackle Bag", DARK));
                charmLines(g, lore);
            }
            case "tool" -> {
                lore.add(ItemModule.plain("Fishing tool", DARK));
                charmLines(g, lore);
            }
            case "bag" -> lore.add(ItemModule.plain("[Right-click] Open", DARK));
            case "bait_box" -> lore.add(ItemModule.plain("[Right-click] Open the box", DARK));
            case "mount" -> lore.add(ItemModule.plain("Mount Â· Tidecaller", DARK));
            case "internal" -> s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
            default -> lore.add(ItemModule.plain("Fishing material", DARK));
        }
        if (g.description != null && !g.description.isEmpty()) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            ItemModule.wrap(g.description, 38).forEach(l -> lore.add(ItemModule.plain(l, GREY).decorate(TextDecoration.ITALIC)));
        }
        if (!lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        tag(s, g.id);
        if (g.type.equals("internal")) s.editPersistentDataContainer(p -> p.set(BLANK, PersistentDataType.BYTE, (byte) 1));
        if (g.type.equals("bag")) s.editPersistentDataContainer(p -> p.set(BAG_ID, PersistentDataType.STRING, UUID.randomUUID().toString()));
        s.setAmount(Math.max(1, Math.min(stack ? 64 : 1, amount)));
        return s;
    }

    private static void charmLines(FishingData.Gear g, List<Component> lore) {
        for (var e : g.stats.entrySet()) {
            double v = e.getValue();
            String line = switch (e.getKey()) {
                case "luck" -> "Luck " + sign(v);
                case "lure" -> "Lure " + sign(v);
                case "control" -> "Catch zone +" + Math.round(v * 100) + "%";
                case "resilience" -> "Resilience +" + Math.round(v * 100) + "%";
                case "variant_mult" -> "Mutations x" + v;
                case "weight_mult" -> "Fish weigh +" + Math.round((v - 1) * 100) + "%";
                case "deep_mult" -> "Deep-water fish x" + v;
                case "night_lure" -> "Night: Lure " + sign(v);
                case "night_luck" -> "Night: Luck " + sign(v);
                default -> null;
            };
            if (line != null) lore.add(ItemModule.plain(line, TextColor.color(0x9FE9D8)));
        }
    }

    private static void armor(FishingData d, FishingData.Gear g, ItemStack s, List<Component> lore) {
        EquipmentSlot slot = switch (g.type) {
            case "helmet" -> EquipmentSlot.HEAD;
            case "chestplate" -> EquipmentSlot.CHEST;
            case "leggings" -> EquipmentSlot.LEGS;
            default -> EquipmentSlot.FEET;
        };
        EquipmentSlotGroup group = slot.getGroup();
        FishingData.SetDef set = null;
        for (FishingData.SetDef sd : d.sets) if (sd.pieces.contains(g.id)) set = sd;
        String asset = set != null ? set.asset : "fishing_" + g.id;
        s.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(slot).assetId(Key.key(Keys.NS, asset)).build());
        ItemAttributeModifiers.Builder b = ItemAttributeModifiers.itemAttributes();
        String sl = g.type;
        add(b, Attribute.ARMOR, dk.ondskabensherre.eventyr.forge.ArmorStats.BOOST * g.stat("armor", 0), "armor_" + sl, group, AttributeModifier.Operation.ADD_NUMBER);
        add(b, Attribute.ARMOR_TOUGHNESS, dk.ondskabensherre.eventyr.forge.ArmorStats.BOOST * g.stat("toughness", 0), "toughness_" + sl, group, AttributeModifier.Operation.ADD_NUMBER);
        add(b, Attribute.LUCK, g.stat("luck", 0), "luck_" + sl, group, AttributeModifier.Operation.ADD_NUMBER);
        add(b, Attribute.OXYGEN_BONUS, g.stat("oxygen_bonus", 0), "oxygen_" + sl, group, AttributeModifier.Operation.ADD_NUMBER);
        add(b, Attribute.WATER_MOVEMENT_EFFICIENCY, g.stat("water_movement", 0), "swim_" + sl, group, AttributeModifier.Operation.ADD_NUMBER);
        s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, b.build());
        s.setData(DataComponentTypes.MAX_DAMAGE, 840); // owner 2026-11-06: armor durability twice as long
        s.setData(DataComponentTypes.DAMAGE, 0);
        s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().addHiddenComponents(DataComponentTypes.EQUIPPABLE).build());
        lore.add(ItemModule.plain(ItemModule.cap(g.type) + " Â· Deep-sea fishing armor", DARK));
        if (set != null) {
            lore.add(Component.empty());
            lore.add(ItemModule.plain("Set: " + set.name, GOLD));
            ItemModule.wrap(set.bonus_text, 40).forEach(l -> lore.add(ItemModule.plain(l, GREY)));
        }
    }

    private static void add(ItemAttributeModifiers.Builder b, Attribute a, double v, String key, EquipmentSlotGroup g,
                            AttributeModifier.Operation op) {
        if (v == 0) return;
        b.addModifier(a, new AttributeModifier(Keys.key("fishing_" + key), v, op, g), g);
    }

    private static void tag(ItemStack s, String id) {
        s.editPersistentDataContainer(pdc -> pdc.set(Keys.ITEM_ID, PersistentDataType.STRING, PREFIX + id));
    }

    // ------------------------------------------------------------------ references

    /**
     * Resolves "fishing:x", "eventyr:x" and "minecraft:x" references from fishing.json. {@code fishing:fish_<id>}
     * gives an uncaught (admin/treasure) fish with a random weight.
     */
    public static ItemStack resolve(FishingData d, String ref, int amount) {
        if (ref == null) return null;
        if (ref.startsWith(PREFIX)) {
            String id = ref.substring(PREFIX.length());
            if (id.startsWith("rod_")) {
                FishingData.Rod r = d.rod(id.substring(4));
                return r == null ? null : rod(d, r);
            }
            if (id.startsWith("bait_")) {
                FishingData.Bait b = d.bait(id.substring(5));
                return b == null ? null : bait(d, b, amount);
            }
            if (id.startsWith("weapon_")) {
                FishingData.Species sp = d.species(id.substring(7));
                if (sp == null || !sp.isWeapon()) return null;
                return weapon(d, sp, sp.weight[0] + (sp.weight[1] - sp.weight[0]) * ThreadLocalRandom.current().nextDouble(), null, 0);
            }
            if (id.startsWith("fish_") && d.species(id.substring(5)) != null) {
                FishingData.Species sp = d.species(id.substring(5));
                double kg = sp.weight[0] + (sp.weight[1] - sp.weight[0]) * Math.pow(ThreadLocalRandom.current().nextDouble(), 1.7);
                return fish(d, sp, kg, List.of(), null, 0, false);
            }
            FishingData.Gear g = d.gear(id);
            return g == null ? null : gear(d, g, amount);
        }
        ItemModule im = ItemModule.get();
        if (im != null) return im.resolve(ref, amount);
        Material m = Material.matchMaterial(ref);
        return m == null || !m.isItem() ? null : new ItemStack(m, Math.max(1, amount));
    }

    /** The vanilla material a reference is built on (for recipe choices). */
    public static Material baseOf(FishingData d, String ref) {
        if (ref.startsWith("eventyr:")) {
            MaterialDef m = Eventyr.get().content().materials.get(ref.substring(8));
            if (m != null && m.base != null) {
                Material b = Material.matchMaterial(m.base);
                if (b != null) return b;
            }
            var item = Eventyr.get().content().items.get(ref.substring(8));
            return item != null ? ItemModule.baseMaterial(item) : Material.PAPER;
        }
        if (ref.startsWith(PREFIX)) {
            ItemStack s = resolve(d, ref, 1);
            return s == null ? Material.BARRIER : s.getType();
        }
        Material m = Material.matchMaterial(ref);
        return m == null ? Material.BARRIER : m;
    }

    /** True if {@code s} is exactly what {@code ref} names (Eventyr/fishing ids checked through the PDC). */
    public static boolean matches(String ref, ItemStack s) {
        if (s == null || s.isEmpty()) return false;
        String id = ItemModule.idOf(s);
        if (ref.startsWith("eventyr:")) return ref.substring(8).equals(id);
        if (ref.startsWith(PREFIX)) {
            if (id == null) return false;
            return ref.equals(id);
        }
        if (id != null || isEventyrTagged(s.getPersistentDataContainer())) return false;
        Material m = Material.matchMaterial(ref);
        return m != null && s.getType() == m;
    }

    private static boolean isEventyrTagged(io.papermc.paper.persistence.PersistentDataContainerView pdc) {
        for (NamespacedKey k : pdc.getKeys()) if (Keys.NS.equals(k.getNamespace())) return true;
        return false;
    }
}
