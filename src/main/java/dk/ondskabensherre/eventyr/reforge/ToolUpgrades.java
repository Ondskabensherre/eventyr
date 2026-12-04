package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.fishing.FishItems;
import dk.ondskabensherre.eventyr.fishing.FishingModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/** Permanent, sequential tool improvements installed through the existing anvil custody flow. */
public final class ToolUpgrades {
    private ToolUpgrades() {}
    private static final String MARK = "eventyr:tool_upgrade";
    public static final List<String> FAMILIES = List.of("efficiency", "durability", "experience", "vein", "fell", "lure", "treasure");

    public record Upgrade(String family, int level) {}

    public static Upgrade parse(String id) {
        if (id == null || !id.startsWith("tool_")) return null;
        for (String family : FAMILIES) for (int level = 1; level <= 3; level++)
            if (id.equals("tool_" + family + "_" + level)) return new Upgrade(family, level);
        return null;
    }

    static NamespacedKey key(String family) { return Keys.key("tool_upgrade_" + family); }

    public static boolean rod(ItemStack s) {
        String id = FishItems.id(s);
        return id != null && id.startsWith("rod_") && FishingModule.get() != null && FishingModule.get().data() != null
                && FishingModule.get().data().rod(id.substring(4)) != null;
    }

    public static int tier(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        if (d != null && d.isTool()) return d.tier;
        if (rod(s)) return FishingModule.get().data().rod(FishItems.id(s).substring(4)).tier;
        return -1;
    }

    public static int minimumTier(int level) { return level >= 1 && level <= 3 ? 3 * level - 2 : 99; }

    public static boolean compatible(String family, String type) {
        return switch (family) {
            case "vein" -> "pickaxe".equals(type) || "drill".equals(type);
            case "fell" -> "woodaxe".equals(type);
            case "lure", "treasure" -> "rod".equals(type);
            case "efficiency", "durability", "experience" -> "rod".equals(type) || ItemDef.TOOLS.contains(type == null ? "" : type);
            default -> false;
        };
    }

    private static boolean compatible(ItemStack s, String family) {
        ItemDef d = ItemModule.defOf(s);
        return compatible(family, rod(s) ? "rod" : d == null ? "" : d.type);
    }

    /** Invalid or stale stored data never grants an incompatible/higher-tier effect. */
    public static int level(ItemStack s, String family) {
        if (s == null || s.isEmpty() || !FAMILIES.contains(family) || !compatible(s, family)) return 0;
        Integer raw;
        try { raw = s.getPersistentDataContainer().get(key(family), PersistentDataType.INTEGER); }
        catch (IllegalArgumentException bad) { return 0; }
        int n = raw == null ? 0 : Math.max(0, Math.min(3, raw));
        while (n > 0 && tier(s) < minimumTier(n)) n--;
        return n;
    }

    /** Null means success is allowed; rejection never consumes the upgrade. */
    static String rejection(ItemStack s, Upgrade u) {
        if (s == null || tier(s) < 0) return "Place an Eventyr tool or fishing rod first.";
        if (!compatible(s, u.family)) return "That upgrade does not fit this tool.";
        if (tier(s) < minimumTier(u.level)) return "Requires a T" + minimumTier(u.level) + "+ tool or rod.";
        if (level(s, u.family) != u.level - 1) return "Install each level in order; installed levels cannot be stacked.";
        return null;
    }

    static void install(ItemStack s, Upgrade u) {
        store(s, u);
        decorate(s);
    }

    static void store(ItemStack s, Upgrade u) {
        s.editPersistentDataContainer(p -> p.set(key(u.family), PersistentDataType.INTEGER, u.level));
    }

    /** Copies only compatible earned levels; never transfers felling to a drill or smuggles a high tier downward. */
    public static void copy(ItemStack from, ItemStack to) {
        copyLevels(from, to);
        decorate(to);
    }

    static void copyLevels(ItemStack from, ItemStack to) {
        for (String family : FAMILIES) {
            int n = level(from, family);
            while (n > 0 && tier(to) < minimumTier(n)) n--;
            if (n == 0 || !compatible(to, family)) continue;
            int value = n;
            to.editPersistentDataContainer(p -> p.set(key(family), PersistentDataType.INTEGER, value));
        }
    }

    /** Idempotent lore and mining-speed modifier, including after content refresh and crafting. */
    public static void decorate(ItemStack s) {
        if (s == null || s.isEmpty() || tier(s) < 0) return;
        List<Component> lines = new ArrayList<>();
        ItemLore lore = s.getData(DataComponentTypes.LORE);
        if (lore != null) for (Component line : lore.lines()) if (!MARK.equals(line.insertion())) lines.add(line);
        for (String family : FAMILIES) {
            int n = level(s, family);
            if (n > 0) lines.add(Component.text(ItemModule.cap(family) + " " + "I".repeat(n), NamedTextColor.AQUA).insertion(MARK));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
        NamespacedKey mod = Keys.key("tool_upgrade_speed");
        ItemAttributeModifiers cur = s.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        var b = ItemAttributeModifiers.itemAttributes();
        if (cur != null) for (var entry : cur.modifiers()) if (!entry.modifier().getKey().equals(mod))
            b.addModifier(entry.attribute(), entry.modifier(), entry.getGroup(), entry.display());
        int speed = level(s, "efficiency");
        if (speed > 0 && !rod(s)) b.addModifier(Attribute.BLOCK_BREAK_SPEED,
                new AttributeModifier(mod, .15 * speed, AttributeModifier.Operation.ADD_SCALAR, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
        s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, b.build());
    }
}
