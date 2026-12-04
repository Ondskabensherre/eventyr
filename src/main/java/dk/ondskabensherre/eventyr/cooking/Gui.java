package dk.ondskabensherre.eventyr.cooking;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Small item factories shared by the pot and recipe book screens. */
final class Gui {
    private Gui() {}

    static final TextColor GREY = TextColor.color(0xA8A8A8);
    static final TextColor DARK = TextColor.color(0x707070);
    static final TextColor GOLD = TextColor.color(0xFFC94A);
    static final TextColor GREEN = TextColor.color(0x7CE08A);
    static final TextColor RED = TextColor.color(0xFF7A7A);

    static Component text(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    /** A pane with no tooltip at all. */
    static ItemStack filler(Material pane) {
        ItemStack s = ItemStack.of(pane);
        s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        return s;
    }

    static ItemStack button(Material m, Component name, List<Component> lore) {
        ItemStack s = ItemStack.of(m);
        s.setData(DataComponentTypes.ITEM_NAME, name.decoration(TextDecoration.ITALIC, false));
        if (lore != null && !lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    static List<Component> lines(TextColor color, String... lines) {
        List<Component> out = new ArrayList<>();
        for (String l : lines) out.add(text(l, color));
        return out;
    }

    /** Hands items to the player, dropping what does not fit at their feet. */
    static void give(Player p, ItemStack... items) {
        for (ItemStack s : items) {
            if (s == null || s.isEmpty()) continue;
            for (ItemStack left : p.getInventory().addItem(s).values()) {
                p.getWorld().dropItem(p.getLocation(), left).setPickupDelay(0);
            }
        }
    }
}
