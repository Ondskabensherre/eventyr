package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.minigame.MinigameModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import java.util.*;
import java.util.logging.Level;

/** Receipt queue like crates, with progress saved WITH player inventory before acknowledging delivery.
 * Full inventories keep their remaining items in the queue; never drop transactional items into the world. */
final class Delivery {
    private static final NamespacedKey SEQUENCE = Keys.key("colosseum_delivery_sequence");
    private static final NamespacedKey STEP = Keys.key("colosseum_delivery_step");
    private final Store store;
    private final Set<UUID> blocked = new HashSet<>();
    Delivery(Store store) { this.store = store; }
    boolean blocked(Player p) { return blocked.contains(p.getUniqueId()); }

    static String encode(List<ItemStack> items) {
        List<ItemStack> split = new ArrayList<>();
        for (ItemStack item : items) {
            for (int left = item.getAmount(); left > 0;) {
                ItemStack s = item.clone();
                int amount = Math.min(left, s.getMaxStackSize());
                s.setAmount(amount); split.add(s); left -= amount;
            }
        }
        return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(split.toArray(ItemStack[]::new)));
    }

    void deliver(Player p) {
        if (!store.available() || !p.isOnline() || p.isDead() || MinigameModule.inventoryProtected(p)
                || p.getPersistentDataContainer().has(Run.IN_RUN)) return;
        var queue = store.pending.entrySet().stream().filter(e -> e.getValue().owner().equals(p.getUniqueId()))
                .sorted(Comparator.comparingLong(e -> e.getValue().sequence())).toList();
        int budget = 8;
        for (var entry : queue) {
            Store.Receipt r = entry.getValue();
            try {
                ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(r.items()));
                var pdc = p.getPersistentDataContainer();
                long applied = pdc.getOrDefault(SEQUENCE, PersistentDataType.LONG, 0L);
                int step = applied == r.sequence() ? pdc.getOrDefault(STEP, PersistentDataType.INTEGER, 0) : 0;
                boolean changed = false;
                if (applied <= r.sequence()) {
                    // One bounded batch in a single saved player record: inventory and its progress
                    // marker share the same crash boundary. Never acknowledge an unverified batch.
                    while (step <= items.length && budget > 0) {
                        int slot = step < items.length ? p.getInventory().firstEmpty() : -1;
                        if (step < items.length && slot < 0) {
                            p.sendActionBar(Component.text("Free inventory space: your Colosseum rewards are waiting."));
                            break;
                        }
                        budget--;
                        blocked.add(p.getUniqueId());
                        if (step < items.length) p.getInventory().setItem(slot, items[step].clone());
                        else {
                            if (r.title() != null && !TitleModule.has(p, r.title()) && !TitleModule.grant(p, r.title()))
                                throw new IllegalStateException("title unavailable: " + r.title());
                            if (r.xp() > 0) p.giveExp(r.xp());
                        }
                        pdc.set(SEQUENCE, PersistentDataType.LONG, r.sequence());
                        pdc.set(STEP, PersistentDataType.INTEGER, ++step);
                        changed = true;
                    }
                }
                // A failed save retains the exact batch progress in memory and blocks transfers.
                // Even with no new items, confirm an ambiguous previous save before retirement.
                if (changed || blocked.contains(p.getUniqueId()) || step > items.length || applied > r.sequence()) {
                    dk.ondskabensherre.eventyr.admin.PlayerCommit.save(p, Map.of(
                        SEQUENCE, pdc.get(SEQUENCE, PersistentDataType.LONG),
                        STEP, pdc.get(STEP, PersistentDataType.INTEGER)));
                    blocked.remove(p.getUniqueId());
                }
                if (applied <= r.sequence() && step <= items.length) return;
                if (!store.acknowledge(entry.getKey())) return;
            } catch (Exception e) {
                blocked.add(p.getUniqueId());
                Eventyr.get().getLogger().log(Level.SEVERE, "Colosseum delivery protected; retry pending: " + entry.getKey(), e);
                return;
            }
        }
    }
}
