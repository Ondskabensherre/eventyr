package dk.ondskabensherre.eventyr.backpack;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BundleContents;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Backpack and upgrade items. A backpack is a stack-size-1 item whose contents live in its own PDC
 * (serialized ItemStacks), so it survives death, corpses, chests and crafting like any other item.
 */
final class Backpacks {
    private Backpacks() {}

    /** Tier id; present on every backpack. */
    static final NamespacedKey TIER = Keys.key("backpack");
    /** Unique id, assigned the first time the backpack is opened. */
    static final NamespacedKey ID = Keys.key("backpack_id");
    static final NamespacedKey ITEMS = Keys.key("backpack_items");
    /** Comma list of installed upgrade ids; a leading '!' marks a paused upgrade. */
    static final NamespacedKey UPGRADES = Keys.key("backpack_upgrades");
    /** Void filter: serialized single-item ghost copies. */
    static final NamespacedKey FILTER = Keys.key("backpack_filter");
    /** Upgrade id on an upgrade item. */
    static final NamespacedKey UPGRADE_ITEM = Keys.key("backpack_upgrade");
    /** Marks GUI buttons and fillers so they can never merge with or pass for a real item. */
    static final NamespacedKey UI = Keys.key("backpack_ui");
    /** Player PDC: the serialized backpack in the virtual back slot. */
    static final NamespacedKey BACK = Keys.key("backpack_back");
    /** Player PDC: tier id of the worn backpack (so the display needs no deserializing). */
    static final NamespacedKey BACK_TIER = Keys.key("backpack_back_tier");
    /** Player PDC: 0 hides the backpack on the player's back. */
    static final NamespacedKey SHOW = Keys.key("backpack_show");
    /** Player PDC: the worn backpack's upgrade list (same format as {@link #UPGRADES}), so timers need not deserialize it. */
    static final NamespacedKey BACK_UPGRADES = Keys.key("backpack_back_upgrades");
    /** Marks the stack that sits in the back slot (shown in its lore). */
    static final NamespacedKey WORN = Keys.key("backpack_worn");
    private static final NamespacedKey JOURNAL = Keys.key("journal");

    static final Material BASE = Material.PAPER;
    static final int FILTER_SLOTS = 8;

    private static final TextColor GREY = TextColor.color(0xA8A8A8);
    private static final TextColor DARK = TextColor.color(0x707070);
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor GREEN = TextColor.color(0x7BD88F);
    private static final TextColor KEY = TextColor.color(0x8FB8DE);

    // ------------------------------------------------------------------ recognise

    static String tierOf(ItemStack s) {
        if (s == null || s.isEmpty() || !s.hasItemMeta()) return null;
        return s.getPersistentDataContainer().get(TIER, PersistentDataType.STRING);
    }

    static boolean isBackpack(ItemStack s) {
        return tierOf(s) != null;
    }

    static String upgradeOf(ItemStack s) {
        if (s == null || s.isEmpty() || !s.hasItemMeta()) return null;
        return s.getPersistentDataContainer().get(UPGRADE_ITEM, PersistentDataType.STRING);
    }

    static boolean isUi(ItemStack s) {
        return s != null && !s.isEmpty() && s.hasItemMeta() && s.getPersistentDataContainer().has(UI);
    }

    static UUID idOf(ItemStack s) {
        if (!isBackpack(s)) return null;
        String raw = s.getPersistentDataContainer().get(ID, PersistentDataType.STRING);
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The backpack's id, assigning a fresh one to the stack (in place) if it has none yet. */
    static UUID ensureId(ItemStack s) {
        UUID id = idOf(s);
        if (id != null) return id;
        UUID fresh = UUID.randomUUID();
        s.editPersistentDataContainer(pdc -> pdc.set(ID, PersistentDataType.STRING, fresh.toString()));
        return fresh;
    }

    static boolean isPack(ItemStack s, UUID id) {
        return id != null && id.equals(idOf(s));
    }

    /**
     * Items that may never go into a backpack: backpacks (no nesting), shulker boxes, mythics (they must never be
     * hidden), the Wayfarer's Journal, GUI buttons, and bundles or container items holding any of those.
     */
    static boolean forbidden(ItemStack s) {
        return forbidden(s, 0);
    }

    private static boolean forbidden(ItemStack s, int depth) {
        if (s == null || s.isEmpty()) return false;
        if (depth > 6) return true;
        if (Tag.SHULKER_BOXES.isTagged(s.getType())) return true;
        if (s.hasItemMeta()) {
            var pdc = s.getPersistentDataContainer();
            if (pdc.has(TIER) || pdc.has(UI) || pdc.has(JOURNAL) || pdc.has(Keys.MYTHIC_SERIAL)) return true;
            ItemDef d = ItemModule.defOf(s);
            if (dk.ondskabensherre.eventyr.mythic.WatcherRewards.unique(ItemModule.idOf(s))) return true;
            if (d != null && d.isMythic()) return true;
        }
        BundleContents bundle = s.getData(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null) for (ItemStack in : bundle.contents()) if (forbidden(in, depth + 1)) return true;
        ItemContainerContents box = s.getData(DataComponentTypes.CONTAINER);
        if (box != null) for (ItemStack in : box.contents()) if (forbidden(in, depth + 1)) return true;
        return false;
    }

    // ------------------------------------------------------------------ contents

    /** The stored contents, at least {@code capacity} long (longer only if the tier shrank); empty slots are null. */
    static ItemStack[] read(ItemStack pack, int capacity) {
        byte[] raw = pack.getPersistentDataContainer().get(ITEMS, PersistentDataType.BYTE_ARRAY);
        ItemStack[] stored = raw == null || raw.length == 0 ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(raw);
        ItemStack[] out = Arrays.copyOf(stored, Math.max(capacity, stored.length));
        for (int i = 0; i < out.length; i++) if (out[i] != null && out[i].isEmpty()) out[i] = null;
        return out;
    }

    /** Writes contents (and the refreshed lore) into the stack in place. */
    static void write(ItemStack pack, ItemStack[] contents, BackpackConfig cfg) {
        ItemStack[] safe = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) safe[i] = contents[i] == null || contents[i].isEmpty() ? ItemStack.empty() : contents[i];
        byte[] raw = ItemStack.serializeItemsAsBytes(safe);
        pack.editPersistentDataContainer(pdc -> pdc.set(ITEMS, PersistentDataType.BYTE_ARRAY, raw));
        render(pack, cfg, used(contents));
    }

    static int used(ItemStack[] contents) {
        int n = 0;
        for (ItemStack s : contents) if (s != null && !s.isEmpty()) n++;
        return n;
    }

    /**
     * Adds {@code stack} into the contents: first onto similar stacks, then into empty slots.
     * @return how many items did not fit
     */
    static int insert(ItemStack[] contents, ItemStack stack, int capacity) {
        int left = stack.getAmount();
        int max = stack.getMaxStackSize();
        for (int i = 0; i < capacity && left > 0; i++) {
            ItemStack s = contents[i];
            if (s == null || !s.isSimilar(stack) || s.getAmount() >= max) continue;
            int move = Math.min(left, max - s.getAmount());
            s.setAmount(s.getAmount() + move);
            left -= move;
        }
        for (int i = 0; i < capacity && left > 0; i++) {
            if (contents[i] != null) continue;
            int move = Math.min(left, max);
            contents[i] = stack.asQuantity(move);
            left -= move;
        }
        return left;
    }

    /** A merged and ordered copy of the contents (vanilla items by type, then Eventyr items by id, fullest stacks first). */
    static ItemStack[] sorted(ItemStack[] contents) {
        List<ItemStack> merged = new ArrayList<>();
        for (ItemStack s : contents) {
            if (s == null || s.isEmpty()) continue;
            int left = s.getAmount();
            for (ItemStack m : merged) {
                if (left <= 0) break;
                if (!m.isSimilar(s) || m.getAmount() >= m.getMaxStackSize()) continue;
                int move = Math.min(left, m.getMaxStackSize() - m.getAmount());
                m.setAmount(m.getAmount() + move);
                left -= move;
            }
            while (left > 0) {
                int move = Math.min(left, s.getMaxStackSize());
                merged.add(s.asQuantity(move));
                left -= move;
            }
        }
        merged.sort(Comparator.comparing(Backpacks::sortKey).thenComparing(s -> -s.getAmount()));
        ItemStack[] out = new ItemStack[contents.length];
        for (int i = 0; i < out.length && i < merged.size(); i++) out[i] = merged.get(i);
        return out;
    }

    private static String sortKey(ItemStack s) {
        String id = ItemModule.idOf(s);
        return id == null ? "0" + s.getType().getKey().getKey() : "1" + id;
    }

    static boolean containsSimilar(ItemStack[] contents, ItemStack stack) {
        for (ItemStack s : contents) if (s != null && s.isSimilar(stack)) return true;
        return false;
    }

    // ------------------------------------------------------------------ back slot

    /** The worn backpack (a copy; write changes back with {@link #setBack}), or null. */
    static ItemStack back(Player p) {
        byte[] raw = p.getPersistentDataContainer().get(BACK, PersistentDataType.BYTE_ARRAY);
        if (raw == null || raw.length == 0) return null;
        try {
            ItemStack s = ItemStack.deserializeBytes(raw);
            return isBackpack(s) ? s : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Stores {@code pack} in the back slot (null empties it). Serializes first, so a failure changes nothing. */
    static void setBack(Player p, ItemStack pack) {
        var pdc = p.getPersistentDataContainer();
        if (pack == null) {
            pdc.remove(BACK);
            pdc.remove(BACK_TIER);
            pdc.remove(BACK_UPGRADES);
            return;
        }
        byte[] raw = pack.serializeAsBytes();
        String tier = tierOf(pack);
        pdc.set(BACK, PersistentDataType.BYTE_ARRAY, raw);
        pdc.set(BACK_TIER, PersistentDataType.STRING, tier == null ? "" : tier);
        String ups = pack.getPersistentDataContainer().get(UPGRADES, PersistentDataType.STRING);
        if (ups == null || ups.isEmpty()) pdc.remove(BACK_UPGRADES);
        else pdc.set(BACK_UPGRADES, PersistentDataType.STRING, ups);
    }

    /** True if the worn backpack has this upgrade installed and active. */
    static boolean backActive(Player p, String upgrade) {
        String raw = p.getPersistentDataContainer().get(BACK_UPGRADES, PersistentDataType.STRING);
        if (raw == null) return false;
        for (String part : raw.split(",")) if (part.equals(upgrade)) return true;
        return false;
    }

    static boolean showOnBack(Player p) {
        Byte v = p.getPersistentDataContainer().get(SHOW, PersistentDataType.BYTE);
        return v == null || v != 0;
    }

    static void setShowOnBack(Player p, boolean show) {
        if (show) p.getPersistentDataContainer().remove(SHOW);
        else p.getPersistentDataContainer().set(SHOW, PersistentDataType.BYTE, (byte) 0);
    }

    /** Sets or clears the "worn" mark on a stack and refreshes its lore. */
    static void markWorn(ItemStack pack, boolean worn, BackpackConfig cfg) {
        pack.editPersistentDataContainer(pdc -> {
            if (worn) pdc.set(WORN, PersistentDataType.BYTE, (byte) 1);
            else pdc.remove(WORN);
        });
        render(pack, cfg, used(read(pack, 0)));
    }

    // ------------------------------------------------------------------ upgrades + filter

    /** Installed upgrades in install order: id → enabled. */
    static Map<String, Boolean> upgrades(ItemStack pack) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        String raw = pack.getPersistentDataContainer().get(UPGRADES, PersistentDataType.STRING);
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(",")) {
            if (part.isEmpty()) continue;
            boolean on = !part.startsWith("!");
            out.put(on ? part : part.substring(1), on);
        }
        return out;
    }

    static void setUpgrades(ItemStack pack, Map<String, Boolean> ups) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Boolean> e : ups.entrySet()) {
            if (!sb.isEmpty()) sb.append(',');
            if (!e.getValue()) sb.append('!');
            sb.append(e.getKey());
        }
        pack.editPersistentDataContainer(pdc -> {
            if (sb.isEmpty()) pdc.remove(UPGRADES);
            else pdc.set(UPGRADES, PersistentDataType.STRING, sb.toString());
        });
    }

    static boolean active(ItemStack pack, String upgrade) {
        return Boolean.TRUE.equals(upgrades(pack).get(upgrade));
    }

    static ItemStack[] filter(ItemStack pack) {
        byte[] raw = pack.getPersistentDataContainer().get(FILTER, PersistentDataType.BYTE_ARRAY);
        ItemStack[] stored = raw == null || raw.length == 0 ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(raw);
        ItemStack[] out = Arrays.copyOf(stored, FILTER_SLOTS);
        for (int i = 0; i < out.length; i++) if (out[i] != null && out[i].isEmpty()) out[i] = null;
        return out;
    }

    static void setFilter(ItemStack pack, ItemStack[] ghosts) {
        ItemStack[] safe = new ItemStack[FILTER_SLOTS];
        boolean any = false;
        for (int i = 0; i < FILTER_SLOTS; i++) {
            ItemStack g = i < ghosts.length ? ghosts[i] : null;
            safe[i] = g == null || g.isEmpty() ? ItemStack.empty() : g.asOne();
            any |= !safe[i].isEmpty();
        }
        boolean keep = any;
        byte[] raw = ItemStack.serializeItemsAsBytes(safe);
        pack.editPersistentDataContainer(pdc -> {
            if (keep) pdc.set(FILTER, PersistentDataType.BYTE_ARRAY, raw);
            else pdc.remove(FILTER);
        });
    }

    /**
     * Void filter match: Eventyr items by id, vanilla items by type. A vanilla stack that carries any component of its
     * own (a renamed, enchanted or damaged item) never matches, and nothing {@link #forbidden} is ever destroyed.
     */
    static boolean filterMatches(ItemStack ghost, ItemStack s) {
        if (ghost == null || s == null || s.isEmpty() || forbidden(s)) return false;
        String gid = ItemModule.idOf(ghost);
        String sid = ItemModule.idOf(s);
        if (gid != null || sid != null) return gid != null && gid.equals(sid);
        return ghost.getType() == s.getType() && !s.hasItemMeta();
    }

    // ------------------------------------------------------------------ building

    static ItemStack create(BackpackConfig.Tier t, BackpackConfig cfg) {
        ItemStack s = ItemStack.of(BASE);
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.editPersistentDataContainer(pdc -> pdc.set(TIER, PersistentDataType.STRING, t.id));
        render(s, cfg, 0);
        return s;
    }

    /** A copy of {@code pack} turned into tier {@code to}; contents, id and upgrades are kept. */
    static ItemStack convert(ItemStack pack, BackpackConfig.Tier to, BackpackConfig cfg) {
        ItemStack s = pack.asOne();
        s.editPersistentDataContainer(pdc -> pdc.set(TIER, PersistentDataType.STRING, to.id));
        render(s, cfg, used(read(s, 0)));
        return s;
    }

    static ItemStack createUpgrade(BackpackConfig.UpgradeDef u) {
        ItemStack s = ItemStack.of(BASE);
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 16);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(u.name, rarity(u.rarity)));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "backpack_upgrade_" + u.id));
        List<Component> lore = new ArrayList<>();
        lore.add(plain("Backpack upgrade", DARK));
        if (u.description != null) for (String l : ItemModule.wrap(u.description, 38)) lore.add(plain(l, GREY).decorate(TextDecoration.ITALIC));
        lore.add(Component.empty());
        lore.add(plain("Craft it together with a backpack", KEY));
        lore.add(plain("to install it.", KEY));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> pdc.set(UPGRADE_ITEM, PersistentDataType.STRING, u.id));
        return s;
    }

    /** Name, model and lore from the tier and the stored upgrades. */
    static void render(ItemStack s, BackpackConfig cfg, int used) {
        String tierId = tierOf(s);
        BackpackConfig.Tier t = cfg.tier(tierId);
        if (t == null) t = BackpackConfig.unknownTier(tierId, used);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(t.name, rarity(t.rarity)));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "backpack_" + t.id));
        if ("legendary".equals(t.rarity) || "mythic".equals(t.rarity)) s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        else s.unsetData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE);
        s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().addHiddenComponents(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE).build());

        List<Component> lore = new ArrayList<>();
        lore.add(plain("Backpack · " + ItemModule.cap(t.id) + (t.slots > 54 ? " · " + pages(t.slots) + " pages" : ""), DARK));
        TextColor fill = used >= t.slots ? NamedTextColor.RED : used * 4 >= t.slots * 3 ? NamedTextColor.YELLOW : GREY;
        lore.add(plain(used + " / " + t.slots + " slots used", fill));
        if (t.description != null) for (String l : ItemModule.wrap(t.description, 38)) lore.add(plain(l, GREY).decorate(TextDecoration.ITALIC));
        Map<String, Boolean> ups = upgrades(s);
        if (t.upgrade_slots > 0 || !ups.isEmpty()) {
            lore.add(Component.empty());
            lore.add(plain("Upgrades " + ups.size() + " / " + t.upgrade_slots, GOLD));
            for (Map.Entry<String, Boolean> e : ups.entrySet()) {
                BackpackConfig.UpgradeDef u = cfg.upgrade(e.getKey());
                String name = u == null ? ItemModule.cap(e.getKey()) : u.name.replace(" Upgrade", "");
                lore.add(e.getValue() ? plain(" • " + name, GREEN) : plain(" • " + name + " (paused)", DARK));
            }
        }
        boolean worn = s.getPersistentDataContainer().has(WORN);
        lore.add(Component.empty());
        if (worn) {
            lore.add(plain("Worn on your back", GREEN));
            lore.add(plain("[Sneak + F, empty hand] Open", KEY));
        } else {
            lore.add(plain("[Right-click] Open, also in your inventory", KEY));
            lore.add(plain("[Sneak + Right-click] Wear on your back", KEY));
            lore.add(plain("[Shift + Right-click in inventory] Settings", KEY));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
    }

    static int pages(int slots) {
        return slots <= 54 ? 1 : (slots + BackpackMenu.PAGE - 1) / BackpackMenu.PAGE;
    }

    /** A GUI button or filler; tagged so it can never be mistaken for a real item. */
    static ItemStack ui(Material m, Component name, List<Component> lore) {
        ItemStack s = ItemStack.of(m);
        s.setData(DataComponentTypes.ITEM_NAME, name);
        if (lore != null && !lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 99);
        s.editPersistentDataContainer(pdc -> pdc.set(UI, PersistentDataType.BYTE, (byte) 1));
        return s;
    }

    static ItemStack filler(Material m) {
        ItemStack s = ui(m, Component.empty(), null);
        s.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        return s;
    }

    static TextColor rarity(String r) {
        return ItemModule.RARITY_COLORS.getOrDefault(r == null ? "common" : r, NamedTextColor.WHITE);
    }

    static Component plain(String text, TextColor color) {
        return ItemModule.plain(text, color);
    }
}
