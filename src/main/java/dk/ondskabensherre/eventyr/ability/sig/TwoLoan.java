package dk.ondskabensherre.eventyr.ability.sig;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Weapons that physically leave the hand (Gungnir): the stack is taken out of its slot while it flies and put
 * back into the same slot when it returns. Loans are returned early on quit, death (so the corpse/drops get it) and
 * plugin disable, so an item can never be lost.
 */
final class TwoLoan implements Listener {

    private record Loan(UUID owner, int slot, ItemStack item) {}

    private static final Map<Integer, Loan> LOANS = new HashMap<>();
    private static int next;

    /** Takes the stack out of {@code slot}; returns a loan id, or -1 if the slot is empty. */
    static int lend(Player p, int slot) {
        ItemStack s = p.getInventory().getItem(slot);
        if (s == null || s.getType().isAir()) return -1;
        p.getInventory().setItem(slot, null);
        int id = ++next;
        LOANS.put(id, new Loan(p.getUniqueId(), slot, s));
        return id;
    }

    static boolean active(int id) {
        return LOANS.containsKey(id);
    }

    /** Puts the item back (same slot if free). Safe to call twice. */
    static void giveBack(int id) {
        Loan l = LOANS.remove(id);
        if (l == null) return;
        Player p = Bukkit.getPlayer(l.owner());
        if (p != null) TwoFx.give(p, l.slot(), l.item());
    }

    static void shutdown() {
        for (Integer id : LOANS.keySet().toArray(new Integer[0])) giveBack(id);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        returnAll(e.getPlayer(), null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        returnAll(e.getPlayer(), e);
    }

    private static void returnAll(Player p, PlayerDeathEvent death) {
        Iterator<Map.Entry<Integer, Loan>> it = LOANS.entrySet().iterator();
        while (it.hasNext()) {
            Loan l = it.next().getValue();
            if (!l.owner().equals(p.getUniqueId())) continue;
            it.remove();
            if (death == null || death.getKeepInventory()) {
                TwoFx.give(p, l.slot(), l.item());
                continue;
            }
            // without keepInventory vanilla drops from the list it already built and the corpse module reads the
            // inventory (skipping drops that copy it): the item goes into both, but never also onto the ground
            var inv = p.getInventory();
            ItemStack cur = l.slot() >= 0 ? inv.getItem(l.slot()) : null;
            if (l.slot() >= 0 && (cur == null || cur.isEmpty())) inv.setItem(l.slot(), l.item());
            else inv.addItem(l.item());
            death.getDrops().add(l.item());
        }
    }
}
