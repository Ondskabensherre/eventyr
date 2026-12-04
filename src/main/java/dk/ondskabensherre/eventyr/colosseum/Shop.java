package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Laurel Shrine at the Colosseum gate (task 67): spends Laurel Tokens on Colosseum-only items and titles.
 * Tokens live in colosseum.yml (not as items), so they cannot be duplicated, dropped or traded; the shrine only sells
 * what content/colosseum.json lists and checks the buyer's best wave against each entry's {@code min_wave}.
 */
final class Shop implements InventoryHolder {

    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor LEAF = TextColor.color(0x9FE07A);

    private final ColosseumModule mod;
    private final Inventory inv;
    private final List<ColosseumDef.ShopEntry> slots = new ArrayList<>();

    Shop(ColosseumModule mod, Player p) {
        this.mod = mod;
        this.inv = Bukkit.createInventory(this, 54, Component.text("Laurel Shrine - " + mod.store.tokens(p.getUniqueId()) + " laurels", GOLD));
        int best = mod.store.best(p.getUniqueId());
        for (ColosseumDef.ShopEntry e : mod.def().shop) {
            if (slots.size() >= 45) break;
            ItemStack icon = icon(e, p, best);
            if (icon == null) continue;
            inv.setItem(slots.size(), icon);
            slots.add(e);
        }
        ItemStack info = new ItemStack(Material.SUNFLOWER);
        ItemMeta m = info.getItemMeta();
        m.displayName(Component.text("Your Laurel Tokens: " + mod.store.tokens(p.getUniqueId()), LEAF).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(
                Component.text("Earned every wave, from set pieces, champions", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("and when the crowd roars. They join your spoils:", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("claim to bank them, fall and they are lost.", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Your best wave: " + best, GOLD).decoration(TextDecoration.ITALIC, false)));
        info.setItemMeta(m);
        inv.setItem(49, info);
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    private ItemStack icon(ColosseumDef.ShopEntry e, Player p, int best) {
        ItemStack s;
        boolean owned = false;
        if (e.title_id != null) {
            s = new ItemStack(Material.NAME_TAG);
            ItemMeta m = s.getItemMeta();
            m.displayName(Component.text("Title: " + e.title_name, TextColor.color(CFx.color(e.title_color, org.bukkit.Color.YELLOW).asRGB()))
                    .decoration(TextDecoration.ITALIC, false));
            s.setItemMeta(m);
            owned = TitleModule.has(p, e.title_id);
        } else if (e.pet != null) {
            var pets = dk.ondskabensherre.eventyr.gang.PetModule.get();
            s = pets == null ? null : pets.charm(p, e.pet);
            if (s == null) return null;
        } else {
            s = ItemModule.get().create(e.item, Math.max(1, e.amount));
            if (s == null) return null;
        }
        ItemMeta m = s.getItemMeta();
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.add(Component.empty());
        if (!e.note.isEmpty()) lore.add(Component.text(e.note, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("Price: " + e.price + " Laurel Tokens", LEAF).decoration(TextDecoration.ITALIC, false));
        if (e.min_wave > 0) lore.add(Component.text("Requires best wave " + e.min_wave + (best >= e.min_wave ? " (done)" : " (yours: " + best + ")"),
                best >= e.min_wave ? NamedTextColor.GREEN : NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
        if (owned) lore.add(Component.text("Already yours", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
        else lore.add(Component.text("Click to buy", GOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(lore);
        s.setItemMeta(m);
        return s;
    }

    void click(InventoryClickEvent ev) {
        ev.setCancelled(true);
        if (!(ev.getWhoClicked() instanceof Player p) || ev.getClickedInventory() != inv) return;
        int slot = ev.getRawSlot();
        if (slot < 0 || slot >= slots.size()) return;
        ColosseumDef.ShopEntry e = slots.get(slot);
        int best = mod.store.best(p.getUniqueId());
        if (best < e.min_wave) { deny(p, "You need to have cleared wave " + e.min_wave + " first."); return; }
        if (e.title_id != null && TitleModule.has(p, e.title_id)) { deny(p, "You already own that title."); return; }
        if (mod.delivery.blocked(p) || dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(p)) return;
        if (mod.store.tokens(p.getUniqueId()) < e.price) { deny(p, "Not enough Laurel Tokens."); return; }
        List<ItemStack> goods = new ArrayList<>();
        if (e.title_id == null) {
            var pets = dk.ondskabensherre.eventyr.gang.PetModule.get();
            ItemStack item = e.pet == null ? ItemModule.get().create(e.item, Math.max(1, e.amount))
                    : pets == null ? null : pets.charm(p, e.pet);
            if (item == null) { deny(p, "That item is not available right now."); return; }
            goods.add(item);
        }
        String payload = Delivery.encode(goods);
        if (!mod.store.transact("buy-" + java.util.UUID.randomUUID(), p.getUniqueId(), e.price, 0,
                payload, 0, e.title_id, false, p.getName(), 0)) {
            deny(p, "The purchase could not be saved. Nothing was charged. Try again later."); return;
        }
        mod.delivery.deliver(p);
        p.sendMessage(Component.text("Purchase saved. Rewards wait safely if your inventory is full. "
                + mod.store.tokens(p.getUniqueId()) + " laurels left.", GOLD));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1.1f);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f);
        mod.store.save();
        p.closeInventory();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.Shop").runTask(dk.ondskabensherre.eventyr.Eventyr.get(), () -> p.openInventory(new Shop(mod, p).getInventory()));
    }

    private static void deny(Player p, String why) {
        p.sendMessage(Component.text(why, TextColor.color(0xFF5A4D)));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
    }
}
