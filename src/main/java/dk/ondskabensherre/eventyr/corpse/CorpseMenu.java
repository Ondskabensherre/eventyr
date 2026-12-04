package dk.ondskabensherre.eventyr.corpse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The 54-slot loot window of one corpse, shared by everyone looking at it. It is only a picture: every click is
 * cancelled and the corpse module moves the real item, then re-renders.
 * Rows 1–3: main inventory, row 4: hotbar, row 5: helmet, chest, legs, boots, off-hand and overflow,
 * row 6: xp, overflow, "Take all" and close. Overflow keys beyond the visible slots move up
 * as the visible ones are taken.
 */
final class CorpseMenu implements InventoryHolder {

    static final int XP = 45;
    static final int TAKE_ALL = 49;
    static final int CLOSE = 53;
    private static final int[] OVERFLOW_SLOTS = {41, 42, 43, 44, 46, 47, 48, 50, 51, 52};

    final UUID corpseId;
    private final Inventory inventory;
    /** Corpse slot shown in each menu slot, -1 for buttons and filler. */
    private final int[] shown = new int[54];

    CorpseMenu(Corpse c) {
        this.corpseId = c.id;
        this.inventory = Bukkit.createInventory(this, 54, Component.text("Corpse of " + c.ownerName));
        render(c);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /** The corpse slot behind a menu slot, or -1. */
    int corpseSlot(int menuSlot) {
        return menuSlot >= 0 && menuSlot < shown.length ? shown[menuSlot] : -1;
    }

    /** Fixed menu position of a player inventory slot (0–40), or -1. */
    static int fixedMenuSlot(int corpseSlot) {
        if (corpseSlot >= 9 && corpseSlot <= 35) return corpseSlot - 9;
        if (corpseSlot >= 0 && corpseSlot <= 8) return corpseSlot + 27;
        if (corpseSlot >= 36 && corpseSlot <= 39) return 36 + (39 - corpseSlot);
        if (corpseSlot == 40) return 40;
        return -1;
    }

    void render(Corpse c) {
        inventory.clear();
        Arrays.fill(shown, -1);
        ItemStack filler = button(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int s : OVERFLOW_SLOTS) inventory.setItem(s, filler);
        List<Integer> overflow = new ArrayList<>();
        for (Map.Entry<Integer, ItemStack> e : c.items.entrySet()) {
            int slot = fixedMenuSlot(e.getKey());
            if (slot < 0) { overflow.add(e.getKey()); continue; }
            inventory.setItem(slot, preview(e.getValue()));
            shown[slot] = e.getKey();
        }
        for (int i = 0; i < overflow.size() && i < OVERFLOW_SLOTS.length; i++) {
            inventory.setItem(OVERFLOW_SLOTS[i], preview(c.items.get(overflow.get(i))));
            shown[OVERFLOW_SLOTS[i]] = overflow.get(i);
        }
        int hidden = Math.max(0, overflow.size() - OVERFLOW_SLOTS.length);
        inventory.setItem(XP, c.xp > 0
                ? button(Material.EXPERIENCE_BOTTLE, Component.text(c.xp + " experience", NamedTextColor.GREEN),
                        List.of(Component.text("Click to absorb it.", NamedTextColor.GRAY)))
                : filler);
        List<Component> lore = new ArrayList<>(List.of(
                Component.text("Puts every item back in the slot it came from,", NamedTextColor.GRAY),
                Component.text("or anywhere free if that slot is taken.", NamedTextColor.GRAY)));
        if (hidden > 0) lore.add(Component.text("+" + hidden + " more below the shown items", NamedTextColor.YELLOW));
        inventory.setItem(TAKE_ALL, button(Material.CHEST, Component.text("Take all", TextColor.color(0xFFC94A)), lore));
        inventory.setItem(CLOSE, button(Material.BARRIER, Component.text("Close", NamedTextColor.RED), List.of()));
    }

    private static ItemStack preview(ItemStack stack) {
        var def = dk.ondskabensherre.eventyr.item.ItemModule.defOf(stack);
        if (def == null || !def.isMythic()) return stack;
        return dk.ondskabensherre.eventyr.item.ItemModule.preview(stack);
    }

    private static ItemStack button(Material m, Component name, List<Component> lore) {
        ItemStack s = new ItemStack(m);
        s.editMeta(meta -> {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            meta.lore(lore.stream().map(l -> l.decoration(TextDecoration.ITALIC, false)).toList());
        });
        return s;
    }
}
