package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One action per click. A vanilla client sends a right-click for the main hand and then again for the off-hand, an
 * entity click is often followed by a use-item click, and a successful use or a drop (Q) swings the arm (a left-click
 * to the server). The first handler that acts on a click {@link #claim}s it; every input handler checks {@link #skip}
 * first, so the other hand, a later priority or the swing that followed never fires a second action.
 * <p>
 * Order of the right-click handlers (PlayerInteractEvent priority):
 * <ul>
 *   <li>LOWEST - world stations: boss altar, cooking pot / feasts, Colosseum fixtures, quest lectern, mimic chest,
 *       recipe browser (sneak on a crafting table). Entity stations (corpse, fishmonger, feast, Colosseum
 *       hitboxes) claim from PlayerInteractEntityEvent.</li>
 *   <li>LOW - held items with their own rule: mythic movesets, journal, quest scroll, backpack, fishing gear.</li>
 *   <li>HIGH - generic item abilities (AbilityModule).</li>
 *   <li>HIGHEST - follow-ups that only adjust the vanilla use (heliarch scope, frozen mark draw).</li>
 * </ul>
 * A clicked interactable block (door, chest, lever, a station) wins over every held-item action unless the player
 * sneaks ({@link #blockFirst}); a sneaking player whose held item acts on its own wins over a station
 * ({@link #sneakUse}). Spectators never act.
 */
public final class Input {
    private Input() {}

    private static final Map<UUID, Integer> CLAIMED = new HashMap<>();

    /** Marks the player's current click as handled. */
    public static void claim(Player p) {
        CLAIMED.put(p.getUniqueId(), Bukkit.getCurrentTick());
    }

    /**
     * True if this click was already handled (this tick or the one before: both hands' packets can straddle a tick)
     * or the player cannot act at all (spectator).
     */
    public static boolean skip(Player p) {
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) return true;
        if (p.getGameMode() == GameMode.SPECTATOR) return true;
        Integer at = CLAIMED.get(p.getUniqueId());
        return at != null && Bukkit.getCurrentTick() - at <= 1;
    }

    /** A non-sneaking right-click on an interactable block: the block is used, held-item actions stay quiet. */
    public static boolean blockFirst(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        return e.getAction() == Action.RIGHT_CLICK_BLOCK && b != null && !e.getPlayer().isSneaking() && b.getType().isInteractable();
    }

    /**
     * A sneaking player holding something with its own use (a block to place, an item ability, a mythic): like
     * vanilla sneak-use, that item wins over the station that was clicked.
     */
    public static boolean sneakUse(Player p) {
        if (!p.isSneaking()) return false;
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.isEmpty()) return false;
        if (hand.getType().isBlock()) return true;
        ItemDef def = ItemModule.defOf(hand);
        return def != null && (def.isMythic() || AbilityModule.has(def, "sneak_right_click") || AbilityModule.has(def, "right_click"));
    }
}
