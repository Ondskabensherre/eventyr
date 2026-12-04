package dk.ondskabensherre.eventyr.ascend;

import net.kyori.adventure.text.Component;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Owner 2026-11-06: an ascended weapon works ONLY for the player who wrote its pact ("Yes, owner only").
 * Anyone else may carry, store or return it, but cannot hold it in a hand: it is moved out of the hands at once,
 * and every swing, use or shot with it is cancelled as a backstop. The owner (pact writer) is never affected.
 */
final class AscendBind implements Listener {
    private final Map<UUID, Long> warned = new HashMap<>();

    /** The owner uuid of a bound item, or null when it is not bound. */
    static UUID owner(ItemStack s) {
        if (s == null || s.isEmpty()) return null;
        String id = s.getPersistentDataContainer().get(AscendLook.OWNER, PersistentDataType.STRING);
        if (id == null) return null;
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static boolean foreign(Player p, ItemStack s) {
        UUID o = owner(s);
        return o != null && !o.equals(p.getUniqueId());
    }

    private void warn(Player p, ItemStack s) {
        long now = System.currentTimeMillis();
        Long last = warned.get(p.getUniqueId());
        if (last != null && now - last < 3000) return;
        warned.put(p.getUniqueId(), now);
        String who = s.getPersistentDataContainer().getOrDefault(AscendLook.OWNER_NAME, PersistentDataType.STRING, "its maker");
        p.sendActionBar(Component.text("This Ascended weapon answers only to " + who + ".", AscendLook.PALE));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.7f, 1.6f);
    }

    /** Moves foreign bound items out of both hands (into a free slot, or dropped at the feet if full). */
    void enforce(Player p) {
        PlayerInventory inv = p.getInventory();
        int held = inv.getHeldItemSlot();
        ItemStack main = inv.getItemInMainHand();
        if (foreign(p, main)) {
            inv.setItem(held, null);
            stash(p, main, held);
            warn(p, main);
        }
        ItemStack off = inv.getItemInOffHand();
        if (foreign(p, off)) {
            inv.setItemInOffHand(null);
            stash(p, off, -1);
            warn(p, off);
        }
    }

    private static void stash(Player p, ItemStack s, int avoidSlot) {
        PlayerInventory inv = p.getInventory();
        for (int i = 9; i < 36; i++) {
            ItemStack at = inv.getItem(i);
            if (at == null || at.isEmpty()) { inv.setItem(i, s); return; }
        }
        for (int i = 0; i < 9; i++) {
            if (i == avoidSlot || i == inv.getHeldItemSlot()) continue;
            ItemStack at = inv.getItem(i);
            if (at == null || at.isEmpty()) { inv.setItem(i, s); return; }
        }
        p.getWorld().dropItem(p.getLocation(), s).setOwner(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && foreign(p, p.getInventory().getItemInMainHand())) {
            e.setCancelled(true);
            warn(p, p.getInventory().getItemInMainHand());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        ItemStack s = e.getItem();
        if (s == null || !foreign(e.getPlayer(), s)) return;
        if (e.getAction() == Action.PHYSICAL) return;
        e.setCancelled(true);
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        warn(e.getPlayer(), s);
        enforce(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        ItemStack s = p.getInventory().getItem(e.getHand());
        if (foreign(p, s)) {
            e.setCancelled(true);
            warn(p, s);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onShoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player p && foreign(p, e.getBow())) {
            e.setCancelled(true);
            warn(p, e.getBow());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (foreign(e.getPlayer(), e.getMainHandItem()) || foreign(e.getPlayer(), e.getOffHandItem())) {
            e.setCancelled(true);
            warn(e.getPlayer(), foreign(e.getPlayer(), e.getMainHandItem()) ? e.getMainHandItem() : e.getOffHandItem());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        ItemStack next = p.getInventory().getItem(e.getNewSlot());
        if (foreign(p, next)) {
            // run next tick, after the slot change has applied
            org.bukkit.Bukkit.getScheduler()
                .runTask(dk.ondskabensherre.eventyr.Eventyr.get(), () -> { if (p.isOnline()) enforce(p); });
        }
    }

    void forget(UUID id) {
        warned.remove(id);
    }
}
