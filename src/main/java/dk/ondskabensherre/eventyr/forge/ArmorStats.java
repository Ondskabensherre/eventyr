package dk.ondskabensherre.eventyr.forge;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Family and upgrades stay on the original item; only the four defensive base stats follow its forged tier. */
public final class ArmorStats {
    private ArmorStats() {}
    private static final double[][] ARMOR = {
            {1.3,3.8,2.5,1.3}, {1.3,5,3.8,1.3}, {2.5,7.5,5,2.5}, {2.5,8.8,6.3,2.5},
            {3.8,10,7.5,3.8}, {3.8,10,7.5,3.8}, {5,11.3,8.8,5}, {6,12.5,10,6}, {7,14,11,7}, {8,16,13,8}};
    private static final double[] TOUGHNESS = {0,0,0,2.5,4,5.5,8,10,12,14};
    private static final double[] HEALTH = {0,0,0,0,0,1,2,3,4,5};
    private static final double[] WARD = {0,.005,.01,.02,.03,.0375,.05,.0675,.0875,.105};
    public static final List<String> SLOTS = List.of("helmet", "chestplate", "leggings", "boots");

    public static int tier(ItemStack item) {
        ItemDef d = ItemModule.defOf(item);
        if (d == null) return 0;
        return Math.max(d.tier, Math.min(9, item.getPersistentDataContainer()
                .getOrDefault(Keys.key("forged_tier"), PersistentDataType.INTEGER, d.tier)));
    }

    /** Owner 2026-11-06: "Make armor 30% better", "All armor". One multiplier for armor, toughness, HP and Ward. */
    public static final double BOOST = 1.3;
    public static double armor(int tier, String slot) { return BOOST*ARMOR[Math.clamp(tier,0,9)][Math.max(0,SLOTS.indexOf(slot))]; }
    public static double toughness(int tier) { return BOOST*TOUGHNESS[Math.clamp(tier,0,9)]; }
    public static double health(int tier) { return BOOST*HEALTH[Math.clamp(tier,0,9)]; }
    public static double ward(int tier) { return BOOST*WARD[Math.clamp(tier,0,9)]; }
    public static double[] values(ItemStack item) {
        ItemDef d=ItemModule.defOf(item);int t=tier(item);
        if("horizon_anchor".equals(d.set)&&t==8){double a=d.stat("armor",-1);return new double[]{a<0?armor(t,d.type):BOOST*a,BOOST*13,BOOST*4.5};}
        if(t>=6||item.getPersistentDataContainer().has(Keys.key("forged_tier")))return new double[]{armor(t,d.type),toughness(t),health(t)};
        return new double[]{BOOST*d.stat("armor",0),BOOST*d.stat("toughness",0),BOOST*d.stat("max_health",0)};
    }
    public static double ward(Player p) {
        double sum = 0;
        for (ItemStack s : p.getInventory().getArmorContents()) {
            ItemDef d = ItemModule.defOf(s);
            if (d != null && d.isArmor()) sum += wardOf(s);
        }
        return Math.min(.42*BOOST, sum);
    }
    /** Existing armor retains the 40% shared budget; a full T9 set can answer 42%. */
    public static double wardBudget(Player p){return Math.max(.4,ward(p));}
    public static double wardOf(ItemStack item){ItemDef d=ItemModule.defOf(item);return d!=null&&"horizon_anchor".equals(d.set)&&tier(item)==8?.095*BOOST:ward(tier(item));}

    /** Cost for ONE piece, keyed by the tier it will reach. No recipes or existing repair rules are changed. */
    public static Map<String,Integer> cost(int target) {
        return switch (target) {
            case 1 -> Map.of("copper_ingot",4);
            case 2 -> Map.of("iron_ingot",6);
            case 3 -> Map.of("amethyst_shard",8);
            case 4 -> Map.of("deepsteel_ingot",4,"amethyst_shard",8);
            case 5 -> Map.of("hellforged_ingot",4,"magma_core",1);
            case 6 -> Map.of("hellforged_ingot",4,"void_essence",8,"voidfang",1);
            case 7 -> Map.of("celestial_ingot",6,"astral_dust",12,"void_heart",1);
            case 8 -> Map.of("celestial_ingot",16,"astral_dust",32,"star_fragment",8,"void_heart",4);
            case 9 -> Map.of("godmetal",4,"star_fragment",8);
            default -> Map.of();
        };
    }

    public static void forge(ItemStack item, int target) {
        ItemDef d = ItemModule.defOf(item);
        if (d == null || !d.isArmor() || target != tier(item)+1 || target>9 || target==9&&!dk.ondskabensherre.eventyr.pantheon.PantheonModule.enabled()) throw new IllegalArgumentException("One armor tier at a time");
        item.editPersistentDataContainer(p -> p.set(Keys.key("forged_tier"),PersistentDataType.INTEGER,target));
        apply(item);
        if(target==9)dk.ondskabensherre.eventyr.pantheon.PantheonArmor.attune(item,"thor");
    }

    /** Idempotent, preserves every non-base modifier, all PDC, enchants, names, damage and sockets. */
    public static void apply(ItemStack item) {
        ItemDef d = ItemModule.defOf(item);
        if (d == null || !d.isArmor()) return;
        int t = tier(item);
        EquipmentSlotGroup group = switch(d.type) {
            case "helmet" -> EquipmentSlotGroup.HEAD;
            case "chestplate" -> EquipmentSlotGroup.CHEST;
            case "leggings" -> EquipmentSlotGroup.LEGS;
            default -> EquipmentSlotGroup.FEET;
        };
        String suffix = "_"+group.toString().toLowerCase(Locale.ROOT);
        var attrs = ItemAttributeModifiers.itemAttributes();
        var existing = item.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (existing != null) for (var e : existing.modifiers()) {
            if (List.of(Keys.key("armor"+suffix),Keys.key("toughness"+suffix),Keys.key("max_health"+suffix)).contains(e.modifier().getKey())) continue;
            attrs.addModifier(e.attribute(),e.modifier(),e.getGroup(),e.display());
        }
        double[] values = values(item);
        Attribute[] attributes = {Attribute.ARMOR,Attribute.ARMOR_TOUGHNESS,Attribute.MAX_HEALTH};
        String[] names = {"armor","toughness","max_health"};
        for (int i=0;i<3;i++) if(values[i]>0) attrs.addModifier(attributes[i],new AttributeModifier(Keys.key(names[i]+suffix),values[i],AttributeModifier.Operation.ADD_NUMBER,group),group);
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS,attrs.build());
        if(t>=7) {
            item.unsetData(DataComponentTypes.MAX_DAMAGE);
            item.unsetData(DataComponentTypes.DAMAGE);
            item.setData(DataComponentTypes.UNBREAKABLE);
        }
        var lore = item.getData(DataComponentTypes.LORE);
        List<Component> lines = new ArrayList<>();
        if (lore != null) for (Component c : lore.lines()) {
            String plain = PlainTextComponentSerializer.plainText().serialize(c);
            if (!plain.startsWith("Forge: ") && !plain.startsWith("Ward: ") && !plain.startsWith("Armor Forge: ")) lines.add(c);
        }
        lines.add(Component.text(String.format(Locale.ROOT,"Forge: %.1f armor / %.1f toughness / +%.0f HP",values[0],values[1],values[2]),NamedTextColor.GRAY));
        lines.add(Component.text(String.format(Locale.ROOT,"Ward: %.2f%% magic & ability protection",100*wardOf(item)),NamedTextColor.AQUA));
        if(t<8||t==8&&dk.ondskabensherre.eventyr.pantheon.PantheonModule.enabled())lines.add(Component.text("Armor Forge: upgrade this same piece.",NamedTextColor.DARK_AQUA));
        item.setData(DataComponentTypes.LORE,ItemLore.lore(lines));
        dk.ondskabensherre.eventyr.pantheon.PantheonArmor.decorate(item);
    }
}
