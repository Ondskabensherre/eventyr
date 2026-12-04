package dk.ondskabensherre.eventyr.backpack;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The backpack upgrades. Pickup, Void and Restock react to events; Magnet and Feeding run on one slow timer that only
 * looks at the 41 inventory slots of each online player. A backpack whose window is open is never touched here: the
 * open window owns its contents.
 */
final class PackUpgrades implements Listener {

    private static final int TICK = 10;
    private static final int FEED_COOLDOWN_TICKS = 30;

    private final BackpackModule module;
    private final Random rnd = new Random();
    private final Map<UUID, Integer> lastFed = new HashMap<>();
    private BukkitTask task;
    private int counter;

    PackUpgrades(BackpackModule module) {
        this.module = module;
    }

    void start() {
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.PackUpgrades").runTaskTimer(Eventyr.get(), this::tick, 40L, TICK);
    }

    void stop() {
        if (task != null) task.cancel();
        lastFed.clear();
    }

    /** Slot index of the worn backpack, next to the inventory slots 0-40. */
    private static final int BACK = PackView.BACK;

    /** A backpack in this slot with the upgrade installed and active, and no window open on it. */
    private boolean usable(ItemStack s, String upgrade) {
        return Backpacks.isBackpack(s) && Backpacks.active(s, upgrade) && !module.isLocked(s);
    }

    /** Slots (the worn pack is -1) whose backpack has the upgrade active and is not open. Usually empty. */
    private List<Integer> slotsWith(Player p, String upgrade) {
        List<Integer> out = new ArrayList<>(2);
        if (Backpacks.backActive(p, upgrade) && !module.backOpen(p)) out.add(BACK);
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i <= 40; i++) if (usable(inv.getItem(i), upgrade)) out.add(i);
        return out;
    }

    private static ItemStack stackAt(Player p, int slot) {
        return slot == BACK ? Backpacks.back(p) : p.getInventory().getItem(slot);
    }

    private static void store(Player p, int slot, ItemStack pack) {
        if (slot == BACK) Backpacks.setBack(p, pack);
        else p.getInventory().setItem(slot, pack);
    }

    // ------------------------------------------------------------------ pickup + void

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Item entity = e.getItem();
        ItemStack stack = entity.getItemStack();
        if (stack.isEmpty() || Backpacks.forbidden(stack)) return;
        for (int i : slotsWith(p, "void")) {
            ItemStack pack = stackAt(p, i);
            if (pack == null) continue;
            for (ItemStack ghost : Backpacks.filter(pack)) {
                if (!Backpacks.filterMatches(ghost, stack)) continue;
                e.setCancelled(true);
                entity.remove();
                p.playSound(p.getLocation(), Sound.BLOCK_LAVA_EXTINGUISH, SoundCategory.PLAYERS, 0.12f, 1.6f);
                return;
            }
        }

        int remaining = stack.getAmount();
        for (int i : slotsWith(p, "pickup")) {
            if (remaining <= 0) break;
            ItemStack pack = stackAt(p, i);
            if (pack == null) continue;
            ItemStack[] contents = Backpacks.read(pack, module.tierFor(pack).slots);
            if (!Backpacks.containsSimilar(contents, stack)) continue;
            int left = Backpacks.insert(contents, stack.asQuantity(remaining), contents.length);
            if (left == remaining) continue;
            remaining = left;
            Backpacks.write(pack, contents, module.config());
            store(p, i, pack);
        }
        if (remaining == stack.getAmount()) return;
        e.setCancelled(true);
        if (remaining <= 0) {
            p.playPickupItemAnimation(entity);
            entity.remove();
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.2f, 1.3f + rnd.nextFloat() * 0.6f);
        } else {
            entity.setItemStack(stack.asQuantity(remaining));
        }
    }

    // ------------------------------------------------------------------ restock

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        restockLater(e.getPlayer(), e.getHand(), e.getItemInHand());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        restockLater(e.getPlayer(), e.getHand(), e.getItem());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(PlayerItemBreakEvent e) {
        restockLater(e.getPlayer(), EquipmentSlot.HAND, e.getBrokenItem());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onThrow(PlayerInteractEvent e) {
        if (e.getItem() == null || e.getHand() == null || !e.getAction().isRightClick()) return;
        restockLater(e.getPlayer(), e.getHand(), e.getItem());
    }

    /**
     * When the hand's last item of a kind is used up, the next tick refills the slot from a Restock backpack
     * (same item, same type): blocks, food, ender pearls, snowballs, potions, even a broken tool of the same kind.
     */
    private void restockLater(Player p, EquipmentSlot hand, ItemStack used) {
        if (used == null || used.isEmpty() || (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND)) return;
        if (used.getAmount() > 1 || !hasRestock(p)) return;
        ItemStack model = used.clone();
        int slot = hand == EquipmentSlot.HAND ? p.getInventory().getHeldItemSlot() : 40;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.PackUpgrades").runTask(Eventyr.get(), () -> restock(p, slot, model));
    }

    private boolean hasRestock(Player p) {
        return !slotsWith(p, "restock").isEmpty();
    }

    private void restock(Player p, int slot, ItemStack model) {
        if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return;
        PlayerInventory inv = p.getInventory();
        ItemStack now = inv.getItem(slot);
        if (now != null && !now.isEmpty()) return;
        if (Backpacks.forbidden(model)) return;
        for (int i : slotsWith(p, "restock")) {
            ItemStack pack = stackAt(p, i);
            if (pack == null) continue;
            ItemStack[] contents = Backpacks.read(pack, module.tierFor(pack).slots);
            int best = -1;
            for (int c = 0; c < contents.length; c++) {
                ItemStack s = contents[c];
                if (s == null || !sameKind(s, model)) continue;
                if (best < 0 || s.getAmount() > contents[best].getAmount()) best = c;
            }
            if (best < 0) continue;
            ItemStack taken = contents[best];
            contents[best] = null;
            inv.setItem(slot, taken);
            Backpacks.write(pack, contents, module.config());
            store(p, i, pack);
            p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_REMOVE_ONE, SoundCategory.PLAYERS, 0.4f, 1.4f);
            return;
        }
    }

    /** Same Eventyr id, or the same vanilla type for plain items; damaged tools count as the same kind. */
    private static boolean sameKind(ItemStack a, ItemStack b) {
        if (a.getType() != b.getType()) return false;
        String ia = dk.ondskabensherre.eventyr.item.ItemModule.idOf(a);
        String ib = dk.ondskabensherre.eventyr.item.ItemModule.idOf(b);
        if (ia != null || ib != null) return ia != null && ia.equals(ib);
        return a.getMaxStackSize() > 1 ? a.isSimilar(b) : !RecipeModule.isEventyr(a);
    }

    // ------------------------------------------------------------------ magnet + feeding

    private void tick() {
        counter++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (counter % 2 == 0) {
                for (int i : slotsWith(p, "feeding")) {
                    ItemStack pack = stackAt(p, i);
                    if (pack != null && feed(p, i, pack)) break;
                }
            }
            if (!p.isSneaking() && !slotsWith(p, "magnet").isEmpty()) pull(p);
        }
        lastFed.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    private void pull(Player p) {
        BackpackConfig.UpgradeDef def = module.config().upgrade("magnet");
        double radius = Math.max(1, Math.min(16, def == null ? 6 : def.num("radius", 6)));
        int max = (int) Math.max(1, def == null ? 24 : def.num("max_items", 24));
        PlayerInventory inv = p.getInventory();
        if (inv.firstEmpty() < 0) return;
        Location target = p.getLocation().add(0, 0.7, 0);
        Collection<Item> items = p.getWorld().getNearbyEntitiesByType(Item.class, p.getLocation(), radius);
        int moved = 0;
        for (Item item : items) {
            if (moved >= max) break;
            if (item.isDead() || item.getPickupDelay() > TICK || !item.canPlayerPickup()) continue;
            UUID owner = item.getOwner();
            if (owner != null && !owner.equals(p.getUniqueId())) continue;
            Vector to = target.toVector().subtract(item.getLocation().toVector());
            double d = to.length();
            if (d < 0.9) continue;
            item.setVelocity(to.normalize().multiply(Math.min(0.55, 0.18 + d * 0.05)));
            moved++;
        }
    }

    /** Feeds one plain food item out of the backpack. Returns true if the player ate. */
    private boolean feed(Player p, int slot, ItemStack pack) {
        BackpackConfig.UpgradeDef def = module.config().upgrade("feeding");
        int threshold = (int) (def == null ? 14 : def.num("hunger_threshold", 14));
        int food = p.getFoodLevel();
        if (food > threshold || food >= 20 || p.getGameMode() == GameMode.CREATIVE) return false;
        int now = Bukkit.getCurrentTick();
        Integer last = lastFed.get(p.getUniqueId());
        if (last != null && now - last < FEED_COOLDOWN_TICKS) return false;

        ItemStack[] contents = Backpacks.read(pack, module.tierFor(pack).slots);
        int best = -1, bestNutrition = -1;
        for (int c = 0; c < contents.length; c++) {
            FoodProperties f = plainFood(contents[c]);
            if (f == null || f.nutrition() <= 0 || f.nutrition() > 20 - food) continue; // never waste food
            if (f.nutrition() > bestNutrition) {
                best = c;
                bestNutrition = f.nutrition();
            }
        }
        if (best < 0) return false;
        FoodProperties f = plainFood(contents[best]);
        ItemStack eaten = contents[best];
        eaten.setAmount(eaten.getAmount() - 1);
        if (eaten.getAmount() <= 0) contents[best] = null;
        Backpacks.write(pack, contents, module.config());
        store(p, slot, pack);
        p.setFoodLevel(Math.min(20, food + f.nutrition()));
        p.setSaturation(Math.min(p.getFoodLevel(), p.getSaturation() + f.saturation()));
        lastFed.put(p.getUniqueId(), now);
        p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EAT, SoundCategory.PLAYERS, 0.6f, 0.9f + rnd.nextFloat() * 0.2f);
        p.sendActionBar(Component.translatable(eaten.translationKey()).append(Component.text(" from your backpack")).color(NamedTextColor.GRAY));
        return true;
    }

    /** Food without side effects (no status effects, teleport, stew bowl or other remainder) and not an Eventyr item. */
    static FoodProperties plainFood(ItemStack s) {
        if (s == null || s.isEmpty() || RecipeModule.isEventyr(s)) return null;
        FoodProperties f = s.getData(DataComponentTypes.FOOD);
        if (f == null || s.hasData(DataComponentTypes.USE_REMAINDER)) return null;
        Consumable c = s.getData(DataComponentTypes.CONSUMABLE);
        if (c != null) for (ConsumeEffect effect : c.consumeEffects()) if (!(effect instanceof ConsumeEffect.PlaySound)) return null;
        return f;
    }
}
