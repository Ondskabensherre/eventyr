package dk.ondskabensherre.eventyr.fishing;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * A portable 27-slot bag for fishing things (rods, bait, charms, fish, boxes). Contents live in the bag item's PDC,
 * so they survive restarts and code reloads. Bait and charms inside it count while fishing.
 */
final class TackleBag {
    private TackleBag() {}

    static final int SIZE = 27;

    static final class Holder implements InventoryHolder {
        final String bagId;
        Inventory inventory;

        Holder(String bagId) {
            this.bagId = bagId;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    static String bagId(ItemStack s) {
        return s == null || s.isEmpty() || !s.hasItemMeta() ? null
                : s.getPersistentDataContainer().get(FishItems.BAG_ID, PersistentDataType.STRING);
    }

    static ItemStack[] contents(ItemStack bag) {
        byte[] raw = bag.getPersistentDataContainer().get(FishItems.BAG, PersistentDataType.BYTE_ARRAY);
        ItemStack[] out = new ItemStack[SIZE];
        if (raw == null) return out;
        try {
            ItemStack[] in = ItemStack.deserializeItemsFromBytes(raw);
            System.arraycopy(in, 0, out, 0, Math.min(SIZE, in.length));
        } catch (RuntimeException ignored) {
            // unreadable data: show an empty bag rather than failing
        }
        return out;
    }

    static void save(ItemStack bag, ItemStack[] items) {
        ItemStack[] copy = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) copy[i] = i < items.length && items[i] != null ? items[i] : ItemStack.empty();
        byte[] raw = ItemStack.serializeItemsAsBytes(copy);
        bag.editPersistentDataContainer(p -> p.set(FishItems.BAG, PersistentDataType.BYTE_ARRAY, raw));
    }

    static void open(Player p, ItemStack bag) {
        String id = bagId(bag);
        if (id == null) return;
        Holder h = new Holder(id);
        Inventory inv = Bukkit.createInventory(h, SIZE, Component.text("Tackle Bag", TextColor.color(0x5A3A22)));
        h.inventory = inv;
        inv.setContents(contents(bag));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.6f, 1.2f);
    }

    /** Only fishing things go in; the open bag itself can't be moved. */
    static void click(InventoryClickEvent e, Holder h) {
        ItemStack current = e.getCurrentItem();
        if (h.bagId.equals(bagId(current))) { e.setCancelled(true); return; }
        if (e.getHotbarButton() >= 0) {
            ItemStack hot = e.getWhoClicked().getInventory().getItem(e.getHotbarButton());
            if (h.bagId.equals(bagId(hot)) || (e.getClickedInventory() == h.inventory && !allowed(hot))) { e.setCancelled(true); return; }
        }
        boolean intoBag = e.getClickedInventory() == h.inventory ? !allowed(e.getCursor()) && !e.getCursor().isEmpty()
                : e.isShiftClick() && !allowed(current);
        if (intoBag) e.setCancelled(true);
    }

    static void drag(InventoryDragEvent e, Holder h) {
        if (allowed(e.getOldCursor())) return;
        for (int raw : e.getRawSlots()) if (raw < SIZE) { e.setCancelled(true); return; }
    }

    static boolean allowed(ItemStack s) {
        if (s == null || s.isEmpty()) return true;
        if (s.getType() == Material.FISHING_ROD) return true;
        String id = FishItems.id(s);
        return id != null && !id.equals("tackle_bag") && !id.equals("blank");
    }

    /** Writes the open bag back into the matching bag item in the player's inventory. */
    static void close(Player p, Holder h) {
        var inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack s = inv.getItem(slot);
            if (h.bagId.equals(bagId(s))) {
                save(s, h.inventory.getContents());
                inv.setItem(slot, s);
                p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.6f, 1.0f);
                return;
            }
        }
        // the bag is gone (should not happen): give the contents back instead of losing them
        for (ItemStack s : h.inventory.getContents()) {
            if (s == null || s.isEmpty()) continue;
            p.getInventory().addItem(s).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        }
    }

    /** Uses one bait with this id from any tackle bag in the inventory; true if found. */
    static boolean consumeBait(Player p, String baitFullId) {
        var inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack bag = inv.getItem(slot);
            if (bagId(bag) == null) continue;
            ItemStack[] items = contents(bag);
            for (int i = 0; i < items.length; i++) {
                ItemStack it = items[i];
                if (it != null && baitFullId.equals(FishItems.id(it))) {
                    it.setAmount(it.getAmount() - 1);
                    if (it.getAmount() <= 0) items[i] = null;
                    save(bag, items);
                    inv.setItem(slot, bag);
                    return true;
                }
            }
        }
        return false;
    }
}
