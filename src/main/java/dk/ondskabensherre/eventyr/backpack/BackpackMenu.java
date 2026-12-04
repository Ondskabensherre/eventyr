package dk.ondskabensherre.eventyr.backpack;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * The storage GUI of one open backpack. Up to 54 slots show as a single chest; bigger backpacks are paged with
 * 45 storage slots per page and a navigation row. {@link #all} is the full contents; the inventory shows one page.
 */
final class BackpackMenu extends PackView {

    static final int PAGE = 45;
    static final int PREV = 45;
    static final int SETTINGS = 47;
    static final int INFO = 49;
    static final int NEXT = 53;

    final int capacity;
    final ItemStack[] all;
    final int pages;
    int page;
    /** Set by every click/drag; the module writes the contents back to the item on the next tick. */
    boolean dirty;

    BackpackMenu(UUID player, UUID packId, int slot, Component title, ItemStack[] all, int capacity) {
        super(player, packId, slot);
        this.capacity = capacity;
        this.all = all;
        this.pages = Backpacks.pages(capacity);
        int size = pages == 1 ? Math.max(9, ((capacity + 8) / 9) * 9) : 54;
        this.inv = Bukkit.createInventory(this, size, title);
        show();
    }

    int storageSize() {
        return pages == 1 ? inv.getSize() : PAGE;
    }

    private int offset() {
        return pages == 1 ? 0 : page * PAGE;
    }

    boolean isStorage(int raw) {
        return raw >= 0 && raw < storageSize() && offset() + raw < capacity;
    }

    /** A top-inventory slot that is a button or filler, never storage. */
    boolean isUi(int raw) {
        return raw >= 0 && raw < inv.getSize() && !isStorage(raw);
    }

    /** Fills the inventory with the current page. */
    void show() {
        int off = offset();
        for (int i = 0; i < inv.getSize(); i++) {
            if (isStorage(i)) inv.setItem(i, all[off + i]);
            else if (i < storageSize()) inv.setItem(i, Backpacks.filler(Material.BLACK_STAINED_GLASS_PANE));
            else inv.setItem(i, navButton(i));
        }
    }

    /** Copies the visible page back into {@link #all}. */
    void pull() {
        if (ended) return;
        int off = offset();
        for (int i = 0; i < storageSize(); i++) {
            if (!isStorage(i)) continue;
            ItemStack s = inv.getItem(i);
            all[off + i] = s == null || s.isEmpty() ? null : s.clone();
        }
    }

    /** Refreshes the "slots used" button of a paged backpack. */
    void refreshInfo() {
        if (pages > 1 && !ended) inv.setItem(INFO, navButton(INFO));
    }

    void turn(int delta) {
        if (pages <= 1) return;
        pull();
        page = Math.floorMod(page + delta, pages);
        show();
    }

    private ItemStack navButton(int raw) {
        return switch (raw) {
            case PREV -> Backpacks.ui(Material.ARROW, Component.text("◀ Previous page", NamedTextColor.YELLOW), null);
            case NEXT -> Backpacks.ui(Material.ARROW, Component.text("Next page ▶", NamedTextColor.YELLOW), null);
            case SETTINGS -> Backpacks.ui(Material.COMPARATOR, Component.text("Settings & upgrades", NamedTextColor.GOLD), null);
            case INFO -> {
                ItemStack s = Backpacks.ui(Material.BOOK, Component.text("Page " + (page + 1) + " / " + pages, NamedTextColor.WHITE),
                        List.of(Backpacks.plain(Backpacks.used(all) + " / " + capacity + " slots used", NamedTextColor.GRAY)));
                s.setAmount(page + 1);
                yield s;
            }
            default -> Backpacks.filler(Material.GRAY_STAINED_GLASS_PANE);
        };
    }
}
