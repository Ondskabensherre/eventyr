package dk.ondskabensherre.eventyr.recipebook;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.secret.SecretModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every item the browser puts on screen. They are look-alikes: the real Eventyr id and version tags are stripped and
 * replaced by a "browser item" tag, so even a copy that somehow left the menu is inert, and the tag lets the module
 * sweep any such copy out of an inventory.
 */
final class Icons {
    private Icons() {}

    static final int GOLD = 0xFFC94A;
    static final int GREY = 0xA8A8A8;
    static final int DARK = 0x707070;
    static final int GREEN = 0x7BD88F;
    static final int RED = 0xFF5555;
    static final int KEY = 0x8FB8DE;
    static final int WHITE = 0xE8E8E8;
    static final int WRAP = 38;

    /** Marks a stack as a look-alike that must never be a real item. */
    static final NamespacedKey UI = Keys.key("rb_ui");

    private static final Map<Material, ItemStack> FILLERS = new HashMap<>();

    // ------------------------------------------------------------------ text

    static Component line(String text, int rgb) {
        return ItemModule.plain(text, TextColor.color(rgb));
    }

    static List<Component> wrap(String text, int rgb, boolean italic) {
        List<Component> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        for (String l : ItemModule.wrap(text, WRAP)) {
            Component c = line(l, rgb);
            out.add(italic ? c.decorate(TextDecoration.ITALIC) : c);
        }
        return out;
    }

    // ------------------------------------------------------------------ building blocks

    /** A made-up item (fish, rod, backpack, meal, ...) on a base material with an optional eventyr item model. */
    static ItemStack custom(Material base, String name, int rgb, String model, List<Component> lore) {
        ItemStack s = new ItemStack(base);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(name, TextColor.color(rgb)));
        if (model != null) s.setData(DataComponentTypes.ITEM_MODEL, Key.key(model));
        if (!lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    /** A button or label. */
    static ItemStack ui(Material m, String name, int rgb, List<Component> lore) {
        ItemStack s = new ItemStack(m);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(name, TextColor.color(rgb)));
        if (!lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay()
                .addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS, DataComponentTypes.POTION_CONTENTS,
                        DataComponentTypes.ENCHANTMENTS, DataComponentTypes.STORED_ENCHANTMENTS).build());
        return mark(s);
    }

    static ItemStack glowing(ItemStack s) {
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    /** An empty-looking pane; shared and never modified. */
    static ItemStack filler(Material pane) {
        return FILLERS.computeIfAbsent(pane, m -> {
            ItemStack s = new ItemStack(m);
            s.setData(DataComponentTypes.ITEM_NAME, Component.empty());
            s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
            return mark(s);
        });
    }

    static Material pane(String rarity) {
        return switch (rarity == null ? "" : rarity) {
            case "uncommon" -> Material.LIME_STAINED_GLASS_PANE;
            case "rare" -> Material.LIGHT_BLUE_STAINED_GLASS_PANE;
            case "epic" -> Material.PURPLE_STAINED_GLASS_PANE;
            case "legendary" -> Material.ORANGE_STAINED_GLASS_PANE;
            case "mythic", "mythical" -> Material.PINK_STAINED_GLASS_PANE;
            case "exotic" -> Material.CYAN_STAINED_GLASS_PANE;
            case "secret", "immortal" -> Material.BLACK_STAINED_GLASS_PANE;
            case "trash" -> Material.GRAY_STAINED_GLASS_PANE;
            default -> Material.LIGHT_GRAY_STAINED_GLASS_PANE;
        };
    }

    static ItemStack mark(ItemStack s) {
        s.editPersistentDataContainer(pdc -> pdc.set(UI, PersistentDataType.BYTE, (byte) 1));
        return s;
    }

    static boolean isUi(ItemStack s) {
        return s != null && !s.isEmpty() && s.hasItemMeta() && s.getPersistentDataContainer().has(UI);
    }

    /** Removes any browser look-alike from a player's inventory and cursor. */
    static void scrub(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (isUi(inv.getItem(i))) inv.setItem(i, null);
        if (isUi(p.getItemOnCursor())) p.setItemOnCursor(null);
    }

    // ------------------------------------------------------------------ entries

    /** The cached, sanitized copy of an entry's item (a fresh clone every call). */
    static ItemStack icon(Entry e) {
        if (e.icon == null) {
            ItemStack base = null;
            try {
                base = e.factory == null ? null : e.factory.get();
            } catch (RuntimeException ex) {
                base = null;
            }
            if (base == null) base = ui(Material.BARRIER, e.name, RED, List.of(line("Not available right now", GREY)));
            base.editPersistentDataContainer(pdc -> {
                pdc.remove(Keys.ITEM_ID);
                pdc.remove(Keys.VERSION);
                pdc.set(UI, PersistentDataType.BYTE, (byte) 1);
            });
            e.icon = base;
        }
        return e.icon.clone();
    }

    private static List<Component> loreOf(ItemStack s) {
        ItemLore l = s.getData(DataComponentTypes.LORE);
        return l == null ? new ArrayList<>() : new ArrayList<>(l.lines());
    }

    /** Only the real holder name: "" while unclaimed, null when the mythic module is not running. */
    private static String holder(Entry e) {
        try {
            return MythicModule.holders().get(e.id());
        } catch (RuntimeException | LinkageError ex) {
            return null;
        }
    }

    static boolean locked(Player p, Entry e) {
        if (e.secretId == null) return false;
        try {
            return !SecretModule.found(p, e.secretId);
        } catch (RuntimeException | LinkageError ex) {
            return true;
        }
    }

    static ItemStack lockedIcon(Entry e) {
        List<Component> lore = new ArrayList<>();
        lore.add(line("Secret weapon", DARK));
        lore.addAll(wrap(e.secretHint, GREY, true));
        lore.add(Component.empty());
        lore.add(line("Find it once and it is yours to browse.", KEY));
        return ui(Material.GRAY_DYE, "???", GREY, lore);
    }

    private static void mythicLines(Entry e, List<Component> lore) {
        if (e.rarityRank != Items.rank("mythic")) return;
        String holder = holder(e);
        lore.add(Component.empty());
        lore.add(line("Only one in the world", 0xFF4D6D).decorate(TextDecoration.BOLD));
        if (holder != null) lore.add(line(holder.isEmpty() ? "Unclaimed: it can still be won" : "Held by " + holder, holder.isEmpty() ? GREEN : GOLD));
    }

    /** An entry in a list: its item plus how to open it. */
    static ItemStack listIcon(Entry e, Player viewer, boolean admin) {
        if (locked(viewer, e)) {
            ItemStack s = lockedIcon(e);
            List<Component> lore = loreOf(s);
            lore.add(line("Left-click: details", KEY));
            s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
            return s;
        }
        ItemStack s = icon(e);
        List<Component> lore = loreOf(s);
        mythicLines(e, lore);
        lore.add(Component.empty());
        lore.add(line("Left-click: recipe and sources", KEY));
        lore.add(line("Right-click: where it is used", KEY));
        if (admin && e.kind != Entry.Kind.TAG) lore.add(line("Shift-click: give yourself one (admin)", DARK));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    /** The big item in the middle of the top row of a recipe view. */
    static ItemStack info(Entry e, Player viewer) {
        ItemStack s = icon(e);
        List<Component> lore = loreOf(s);
        if (e.kind == Entry.Kind.TAG) {
            s.setData(DataComponentTypes.ITEM_NAME, Component.text(e.name, TextColor.color(GOLD)));
            lore.add(line("Any of these " + e.members.size() + " items works.", GREY));
        }
        mythicLines(e, lore);
        if (e.secretId != null) {
            lore.add(Component.empty());
            lore.add(line("Secret weapon", 0xC06BFF));
        }
        lore.add(Component.empty());
        lore.add(line(summary(e), DARK));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    private static String summary(Entry e) {
        List<String> parts = new ArrayList<>();
        if (!e.recipes.isEmpty()) parts.add(e.recipes.size() + (e.recipes.size() == 1 ? " recipe" : " recipes"));
        if (!e.found.isEmpty()) parts.add(e.found.size() + (e.found.size() == 1 ? " source" : " sources"));
        int used = e.usedIn.size() + e.uses.size();
        if (used > 0) parts.add("used " + used + (used == 1 ? " time" : " times"));
        return parts.isEmpty() ? "No known recipe or source" : String.join(" · ", parts);
    }

    // ------------------------------------------------------------------ recipe cells

    /** How many different items a cell can show (a tag counts all its members). */
    static int variants(Catalog cat, List<String> alts) {
        int total = 0;
        for (String a : alts) {
            Entry e = cat.find(a);
            total += e != null && e.kind == Entry.Kind.TAG ? e.members.size() : 1;
        }
        return Math.max(1, total);
    }

    /** The concrete reference a cell shows at this animation phase. */
    static String pick(Catalog cat, List<String> alts, int phase) {
        int i = Math.floorMod(phase, variants(cat, alts));
        for (String a : alts) {
            Entry e = cat.find(a);
            int n = e != null && e.kind == Entry.Kind.TAG ? e.members.size() : 1;
            if (i < n) return e != null && e.kind == Entry.Kind.TAG ? e.members.get(i).getKey().toString() : a;
            i -= n;
        }
        return alts.getFirst();
    }

    /** One ingredient cell: the item, what else is accepted, and whether the viewer has it. */
    static ItemStack cell(Catalog cat, Player p, List<String> alts, String shown, int amount) {
        Entry e = cat.find(shown);
        if (e == null) return ui(Material.BARRIER, "Unknown: " + shown, RED, List.of(line("This ingredient is not known.", GREY)));
        ItemStack s = icon(e);
        List<Component> lore = loreOf(s);
        int variants = variants(cat, alts);
        lore.add(Component.empty());
        if (variants > 1) {
            lore.add(line("Any of these works:", GOLD));
            List<String> names = new ArrayList<>();
            for (String a : alts) {
                Entry ae = cat.find(a);
                if (ae == null) continue;
                if (ae.kind == Entry.Kind.TAG) {
                    for (int i = 0; i < Math.min(ae.members.size(), 6 - names.size()); i++) names.add(Json.title(ae.members.get(i).name()));
                } else {
                    names.add(ae.name);
                }
                if (names.size() >= 6) break;
            }
            for (String n : names) lore.add(line(" - " + n, GREY));
            if (variants > names.size()) lore.add(line(" ... and " + (variants - names.size()) + " more", DARK));
        }
        int have = Filler.count(cat, p, alts);
        lore.add(have >= amount ? line("You have " + have, GREEN) : line(have == 0 ? "You do not have this" : "You have only " + have, RED));
        lore.add(line("Click: how to get it", KEY));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.setAmount(Math.max(1, Math.min(amount, s.getMaxStackSize())));
        return s;
    }

    /** A "Found in" icon. */
    static ItemStack source(Catalog cat, Source src) {
        List<Component> lore = new ArrayList<>();
        for (int i = 0; i < src.lines().size(); i++) lore.add(line(src.lines().get(i), i == 0 ? WHITE : GREY));
        if (src.link() != null) {
            Entry target = cat.find(src.link());
            if (target != null) {
                lore.add(Component.empty());
                lore.add(line("Click: open " + target.name, KEY));
            }
        }
        return ui(src.icon(), src.title(), src.rgb(), lore);
    }
}
