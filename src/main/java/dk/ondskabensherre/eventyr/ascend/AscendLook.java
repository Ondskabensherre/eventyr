package dk.ondskabensherre.eventyr.ascend;

import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * The Ascended rarity's look (owner 2026-11-06: players design their own weapons at the Ascend Forge).
 * Radiant white-gold: names are a soft gradient, ranked above mythic and below immortal.
 */
public final class AscendLook {
    public static final TextColor PALE = TextColor.color(0xFFF1B8);
    public static final TextColor GOLD = TextColor.color(0xFFC94A);
    public static final TextColor WHITE = TextColor.color(0xFFFDF2);
    public static final TextColor DIM = TextColor.color(0xB89A5C);
    /** Owner uuid / name and pact id written on a delivered weapon. Kept by ItemModule.refresh (PDC is copied). */
    public static final NamespacedKey OWNER = Keys.key("ascend_owner");
    public static final NamespacedKey OWNER_NAME = Keys.key("ascend_owner_name");
    public static final NamespacedKey PACT = Keys.key("ascend_pact");

    private AscendLook() {}

    /** White -> pale gold -> deep gold -> pale gold -> white across the name: a radiant sweep. */
    public static Component name(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        TextComponent.Builder b = Component.text();
        int n = text.length();
        for (int i = 0; i < n; i++) {
            double t = n == 1 ? 0.5 : (double) i / (n - 1);
            double wave = 0.5 - 0.5 * Math.cos(t * Math.PI * 2);       // 0 at the ends, 1 in the middle
            TextColor c = wave < 0.5 ? mix(WHITE, PALE, wave * 2) : mix(PALE, GOLD, (wave - 0.5) * 2);
            b.append(Component.text(text.charAt(i), c));
        }
        return b.build().decoration(TextDecoration.ITALIC, false);
    }

    static TextColor mix(TextColor a, TextColor b, double t) {
        t = Math.max(0, Math.min(1, t));
        return TextColor.color(
            (int) Math.round(a.red() + (b.red() - a.red()) * t),
            (int) Math.round(a.green() + (b.green() - a.green()) * t),
            (int) Math.round(a.blue() + (b.blue() - a.blue()) * t));
    }

    /** Adds "Bound to <name> - Pact <id>" to a delivered ascended item (idempotent; called after every rebuild). */
    public static void bindLore(ItemStack item) {
        if (item == null || item.isEmpty()) return;
        var pdc = item.getPersistentDataContainer();
        String who = pdc.get(OWNER_NAME, PersistentDataType.STRING);
        String pact = pdc.get(PACT, PersistentDataType.STRING);
        if (who == null || pact == null) return;
        Component line = Component.text("Bound to " + who + " · Pact " + pact, PALE).decoration(TextDecoration.ITALIC, false);
        ItemLore old = item.getData(DataComponentTypes.LORE);
        List<Component> lines = new ArrayList<>(old == null ? List.of() : old.lines());
        if (lines.contains(line)) return;
        lines.add(Component.empty());
        lines.add(line);
        item.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
    }
}
