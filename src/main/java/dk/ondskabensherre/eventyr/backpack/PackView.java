package dk.ondskabensherre.eventyr.backpack;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/**
 * An open backpack GUI (storage or settings). While a view is open its backpack is locked: it cannot be moved,
 * dropped or opened a second time, and every change is written back to that exact item (found by its id).
 */
abstract sealed class PackView implements InventoryHolder permits BackpackMenu, SettingsMenu {
    /** {@link #slot} value for the virtual back slot. */
    static final int BACK = -1;

    final UUID player;
    final UUID packId;
    /** Player-inventory slot (0-40) holding the backpack, or {@link #BACK}. */
    int slot;
    boolean ended;
    Inventory inv;

    PackView(UUID player, UUID packId, int slot) {
        this.player = player;
        this.packId = packId;
        this.slot = slot;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }
}
