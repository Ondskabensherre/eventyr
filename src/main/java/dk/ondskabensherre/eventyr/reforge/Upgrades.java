package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.attribute.AttributeModifierDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Per-item upgrades kept in the item's PDC: the reforge prefix (eventyr:reforge = "keen") and the socketed gems
 * (eventyr:gems = "garnet:2,-,opal:0"). {@link #decorate} turns them into the name prefix, lore lines and attribute
 * modifiers; it first strips everything it added before, so calling it any number of times gives the same item and a
 * stat is never applied twice. Unknown prefix or gem ids (removed later) are ignored.
 */
final class Upgrades {
    private Upgrades() {}

    static final NamespacedKey PREFIX = Keys.key("reforge");
    static final NamespacedKey GEMS = Keys.key("gems");
    static final NamespacedKey COUNT = Keys.key("reforge_count");
    /** Lore lines we add carry this insertion tag, so they can be found and replaced. */
    static final String MARK = "eventyr:reforge";
    /** Attribute modifier keys we add start with this. */
    private static final String MOD = "rf_";
    static final TextColor PREFIX_COLOR = TextColor.color(0xFFD34D);
    private static final TextColor DIM = TextColor.color(0x707070);
    private static final TextColor EMPTY = TextColor.color(0x8A8A8A);

    // ------------------------------------------------------------------ rules

    static int sockets(ItemDef d) {
        if (Category.of(d) == null) return 0;
        return switch (d.rarity == null ? "" : d.rarity) {
            case "uncommon", "rare" -> 1;
            case "epic", "legendary", "boss" -> 2;
            case "mythic" -> 3;
            default -> 0;                                   // common, secret
        };
    }

    static boolean reforgeable(ItemDef d) {
        return Category.of(d) != null && !"secret".equals(d.rarity);
    }

    // ------------------------------------------------------------------ PDC

    static String prefixId(ItemStack s) {
        return s == null || s.isEmpty() ? null : s.getPersistentDataContainer().get(PREFIX, PersistentDataType.STRING);
    }

    /** The item's prefix, or null (none, unknown id, or not valid for this item). */
    static Prefix prefix(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        if (d == null || !reforgeable(d)) return null;
        return Prefix.get(Category.of(d), prefixId(s));
    }

    static void setPrefix(ItemStack s, Prefix p) {
        s.editPersistentDataContainer(pdc -> {
            pdc.set(PREFIX, PersistentDataType.STRING, p.id());
            Integer n = pdc.get(COUNT, PersistentDataType.INTEGER);
            pdc.set(COUNT, PersistentDataType.INTEGER, n == null ? 1 : n + 1);
        });
    }

    /**
     * The sockets of an item: as many as its rarity gives (more only if gems sit in sockets the item no longer has,
     * e.g. after a rarity change: they stay and still count). Null entries are empty sockets.
     */
    static Gem.Socketed[] gems(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        int n = sockets(d);
        List<Gem.Socketed> stored = new ArrayList<>();
        String raw = s == null || s.isEmpty() ? null : s.getPersistentDataContainer().get(GEMS, PersistentDataType.STRING);
        if (raw != null && !raw.isBlank()) for (String part : raw.split(",")) stored.add(Gem.Socketed.parse(part.trim()));
        int last = -1;
        for (int i = 0; i < stored.size(); i++) if (stored.get(i) != null) last = i;
        Gem.Socketed[] out = new Gem.Socketed[Math.max(n, last + 1)];
        for (int i = 0; i < out.length && i < stored.size(); i++) out[i] = stored.get(i);
        return out;
    }

    static void setGems(ItemStack s, Gem.Socketed[] g) {
        StringBuilder b = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < g.length; i++) {
            if (i > 0) b.append(',');
            b.append(g[i] == null ? "-" : g[i].store());
            any |= g[i] != null;
        }
        boolean keep = any;
        s.editPersistentDataContainer(pdc -> {
            if (keep) pdc.set(GEMS, PersistentDataType.STRING, b.toString());
            else pdc.remove(GEMS);
        });
    }

    /** True if a gem of this kind already sits in the item (one of each kind per item). */
    static boolean hasKind(Gem.Socketed[] g, Gem kind) {
        for (Gem.Socketed x : g) if (x != null && x.gem() == kind) return true;
        return false;
    }

    /** Summed bonuses of the prefix and the gems (each gem kind counts once). Empty for non-gear. */
    static Map<Stat, Double> stats(ItemStack s) {
        Map<Stat, Double> out = new EnumMap<>(Stat.class);
        ItemDef d = ItemModule.defOf(s);
        Category c = Category.of(d);
        if (c == null || "secret".equals(d.rarity)) return out;
        Prefix p = prefix(s);
        if (p != null) p.stats().forEach((k, v) -> out.merge(k, v, Double::sum));
        Set<Gem> seen = EnumSet.noneOf(Gem.class);
        for (Gem.Socketed g : gems(s)) {
            if (g == null || !seen.add(g.gem())) continue;
            Stat st = g.gem().statFor(c);
            if (st != null) out.merge(st, g.gem().value(c, g.grade()), Double::sum);
        }
        return out;
    }

    /** One stat of an item (0 when it has none). */
    static double stat(ItemStack s, Stat st) {
        if (s == null || s.isEmpty() || !ItemModule.isCustom(s)) return 0;
        var pdc = s.getPersistentDataContainer();
        if (!pdc.has(PREFIX) && !pdc.has(GEMS)) return 0;
        return stats(s).getOrDefault(st, 0.0);
    }

    // ------------------------------------------------------------------ decorate

    /**
     * Re-applies name prefix, lore lines and attribute modifiers from the PDC. Idempotent. Registered as
     * ItemModule.DECORATE so a rebuilt (refreshed) item keeps its upgrades.
     */
    static void decorate(ItemStack s) {
        if (s == null || s.isEmpty()) return;
        ItemDef d = ItemModule.defOf(s);
        Category c = Category.of(d);
        if (c == null) return;
        Prefix p = prefix(s);
        Gem.Socketed[] gems = gems(s);
        Map<Stat, Double> st = stats(s);

        // name: "Keen Silkreaver" (the item name is rebuilt from content on refresh, so it is set from the def here)
        if (p != null || s.getPersistentDataContainer().has(PREFIX)) {
            TextColor color = ItemModule.RARITY_COLORS.getOrDefault(d.rarity, NamedTextColor.WHITE);
            if (!"secret".equals(d.rarity)) {
                s.setData(DataComponentTypes.ITEM_NAME, Component.text(p == null ? d.name : p.name() + " " + d.name, color));
            }
        }

        // attribute modifiers: keep every modifier that is not ours, then add ours once
        ItemAttributeModifiers cur = s.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        ItemAttributeModifiers.Builder b = ItemAttributeModifiers.itemAttributes();
        if (cur != null) {
            for (ItemAttributeModifiers.Entry e : cur.modifiers()) {
                NamespacedKey k = e.modifier().getKey();
                if (k.getNamespace().equals(Keys.NS) && k.getKey().startsWith(MOD)) continue;
                b.addModifier(e.attribute(), e.modifier(), e.getGroup(), e.display());
            }
        }
        EquipmentSlotGroup group = c == Category.ARMOR ? slotGroup(d.type) : EquipmentSlotGroup.MAINHAND;
        for (Map.Entry<Stat, Double> e : st.entrySet()) {
            double v = e.getValue();
            // Mythic combat is scripted: its offensive upgrades share one bounded cast multiplier.
            if (d.isMythic() && (e.getKey() == Stat.DAMAGE || e.getKey() == Stat.ATTACK_SPEED)) continue;
            switch (e.getKey()) {
                case DAMAGE -> { if (c == Category.MELEE) add(b, Attribute.ATTACK_DAMAGE, "damage", d.stat("damage", 4) * v, ADD, group); }
                case ATTACK_SPEED -> { if (c == Category.MELEE) add(b, Attribute.ATTACK_SPEED, "speed", d.stat("attack_speed", 1.6) * v, ADD, group); }
                case LUCK -> add(b, Attribute.LUCK, "luck", v, ADD, group);
                case MINING_SPEED -> add(b, Attribute.BLOCK_BREAK_SPEED, "mining", v, SCALAR, group);
                case ARMOR -> add(b, Attribute.ARMOR, "armor", d.stat("armor", 0) * v, ADD, group);
                case TOUGHNESS -> add(b, Attribute.ARMOR_TOUGHNESS, "toughness", v, ADD, group);
                case MAX_HEALTH -> add(b, Attribute.MAX_HEALTH, "health", v, ADD, group);
                case MOVE_SPEED -> add(b, Attribute.MOVEMENT_SPEED, "move", v, SCALAR, group);
                case KNOCKBACK_RES -> add(b, Attribute.KNOCKBACK_RESISTANCE, "knockback", v, ADD, group);
                default -> { }                            // crit, life steal, ability... are applied by Combat
            }
        }
        s.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, b.build());

        // lore: drop our old lines, then put the new block right under the type line
        ItemLore lore = s.getData(DataComponentTypes.LORE);
        List<Component> lines = new ArrayList<>();
        if (lore != null) for (Component l : lore.lines()) if (!MARK.equals(l.style().insertion())) lines.add(l);
        List<Component> mine = loreBlock(c, p, gems);
        if (!mine.isEmpty()) {
            int at = Math.min(1, lines.size());
            if (at < lines.size()) mine.add(line(Component.empty()));
            lines.addAll(at, mine);
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
    }

    private static final AttributeModifier.Operation ADD = AttributeModifier.Operation.ADD_NUMBER;
    private static final AttributeModifier.Operation SCALAR = AttributeModifier.Operation.ADD_SCALAR;

    private static void add(ItemAttributeModifiers.Builder b, Attribute a, String name, double v,
                            AttributeModifier.Operation op, EquipmentSlotGroup g) {
        double r = Math.round(v * 1000) / 1000.0;
        if (Math.abs(r) < 1e-6) return;
        NamespacedKey key = Keys.key(MOD + name + "_" + g.toString().toLowerCase(Locale.ROOT));
        b.addModifier(a, new AttributeModifier(key, r, op, g), g, AttributeModifierDisplay.hidden());
    }

    private static List<Component> loreBlock(Category c, Prefix p, Gem.Socketed[] gems) {
        List<Component> out = new ArrayList<>();
        if (p != null) {
            out.add(line(Component.text("⚒ " + p.name() + ": " + p.summary(), PREFIX_COLOR)));
        }
        if (gems.length > 0) {
            Component icons = Component.text("Sockets ", DIM);
            for (int i = 0; i < gems.length; i++) {
                if (i > 0) icons = icons.append(Component.text(" "));
                icons = icons.append(gems[i] == null ? Component.text("◇", EMPTY) : Component.text("◆", gems[i].gem().color));
            }
            out.add(line(icons));
            Set<Gem> seen = EnumSet.noneOf(Gem.class);
            for (Gem.Socketed g : gems) {
                if (g == null) {
                    out.add(line(Component.text(" ◇ Empty socket", EMPTY)));
                    continue;
                }
                Stat st = g.gem().statFor(c);
                String what = st == null || !seen.add(g.gem()) ? "no effect here" : st.text(g.gem().value(c, g.grade()));
                out.add(line(Component.text(" ◆ ", g.gem().color).append(Component.text(g.gem().fullName(g.grade()) + ": " + what, g.gem().color))));
            }
        }
        return out;
    }

    private static Component line(Component c) {
        return c.decoration(TextDecoration.ITALIC, false).insertion(MARK);
    }

    private static EquipmentSlotGroup slotGroup(String type) {
        return switch (type) {
            case "helmet" -> EquipmentSlotGroup.HEAD;
            case "chestplate" -> EquipmentSlotGroup.CHEST;
            case "leggings" -> EquipmentSlotGroup.LEGS;
            default -> EquipmentSlotGroup.FEET;
        };
    }
}
