package dk.ondskabensherre.eventyr.title;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * /titles: every title, earned ones first in each group (glowing = worn). Click an earned title to wear it. The bottom
 * row has paging, "no title" and the switch for the head display.
 */
final class TitleMenu implements InventoryHolder {

    private static final int PER_PAGE = 45;
    private static final TextColor GOLD = TextColor.color(0xFFC94A);

    private final TitleModule module;
    private final Player player;
    private final int page;
    private final List<String> slots = new ArrayList<>();
    private Inventory inv;

    TitleMenu(TitleModule module, Player player, int page) {
        this.module = module;
        this.player = player;
        this.page = page;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    void open() {
        Map<String, TitleDef> defs = module.defs();
        Set<String> own = TitleModule.owned(player);
        String worn = TitleModule.worn(player);
        List<TitleDef> list = new ArrayList<>(defs.values());
        // earned first inside each group, the group order stays
        list.sort((a, b) -> a.groupIndex() != b.groupIndex() ? Integer.compare(a.groupIndex(), b.groupIndex())
                : Boolean.compare(!own.contains(a.id()), !own.contains(b.id())));
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        int pg = Math.max(0, Math.min(page, pages - 1));
        long earned = list.stream().filter(d -> own.contains(d.id())).count();
        inv = Bukkit.createInventory(this, 54, Component.text("Titles · " + earned + "/" + list.size()));
        for (int i = pg * PER_PAGE; i < Math.min(list.size(), (pg + 1) * PER_PAGE); i++) {
            TitleDef d = list.get(i);
            inv.setItem(slots.size(), icon(d, own.contains(d.id()), d.id().equals(worn)));
            slots.add(d.id());
        }
        if (pg > 0) inv.setItem(45, button(Material.ARROW, "Previous page", NamedTextColor.WHITE, List.of()));
        if (pg < pages - 1) inv.setItem(53, button(Material.ARROW, "Next page", NamedTextColor.WHITE, List.of()));
        boolean head = player.getPersistentDataContainer().getOrDefault(TitleModule.NO_HEAD, PersistentDataType.BYTE, (byte) 0) == 0;
        inv.setItem(47, button(head ? Material.LIME_DYE : Material.GRAY_DYE, "Above my head: " + (head ? "ON" : "OFF"),
                head ? NamedTextColor.GREEN : NamedTextColor.GRAY, List.of("Chat and the player list always show it.", "Click to switch.")));
        inv.setItem(49, button(Material.BARRIER, "Wear no title", NamedTextColor.RED, List.of("Hide your title everywhere.")));
        inv.setItem(51, button(Material.BOOK, "How titles work", GOLD, List.of(
                "Earn titles from bounties, bosses,", "fishing, the Colosseum and exploring.",
                "Gold \"First of the ...\" titles go to the", "team that beats a boss first.",
                "You have " + earned + " of " + list.size() + ".")));
        player.openInventory(inv);
    }

    private ItemStack icon(TitleDef d, boolean owned, boolean worn) {
        if (!owned && d.secret()) return button(Material.GRAY_DYE, "???", NamedTextColor.DARK_GRAY, List.of("A secret title."));
        ItemStack s = new ItemStack(owned ? Material.NAME_TAG : Material.PAPER);
        List<Component> lore = new ArrayList<>();
        lore.add(TitleModule.plain(d.how(), NamedTextColor.GRAY));
        if (d.id().startsWith("first_")) {
            List<String> names = new ArrayList<>();
            for (String u : module.firstHolders(d.id().substring(6))) {
                var op = Bukkit.getOfflinePlayer(java.util.UUID.fromString(u));
                if (op.getName() != null) names.add(op.getName());
            }
            lore.add(TitleModule.plain(names.isEmpty() ? "Nobody has it yet!" : "Held by: " + String.join(", ", names), NamedTextColor.DARK_AQUA));
        }
        lore.add(Component.empty());
        if (worn) lore.add(TitleModule.plain("You wear this title.", NamedTextColor.GREEN));
        else if (owned) lore.add(TitleModule.plain("Click to wear it.", NamedTextColor.YELLOW));
        else lore.add(TitleModule.plain("Not earned yet.", NamedTextColor.DARK_GRAY));
        s.editMeta(m -> {
            m.displayName(TitleModule.plain(d.name(), owned ? d.color() : NamedTextColor.DARK_GRAY));
            m.lore(lore);
            if (worn) m.setEnchantmentGlintOverride(true);
        });
        return s;
    }

    private static ItemStack button(Material mat, String name, TextColor c, List<String> lines) {
        ItemStack s = new ItemStack(mat);
        s.editMeta(m -> {
            m.displayName(TitleModule.plain(name, c));
            m.lore(lines.stream().map(l -> TitleModule.plain(l, NamedTextColor.GRAY)).toList());
        });
        return s;
    }

    void click(InventoryClickEvent e) {
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= 54) return;
        if (slot == 45) { new TitleMenu(module, player, page - 1).open(); return; }
        if (slot == 53) { new TitleMenu(module, player, page + 1).open(); return; }
        if (slot == 47) {
            var pdc = player.getPersistentDataContainer();
            boolean off = pdc.getOrDefault(TitleModule.NO_HEAD, PersistentDataType.BYTE, (byte) 0) == 1;
            if (off) pdc.remove(TitleModule.NO_HEAD); else pdc.set(TitleModule.NO_HEAD, PersistentDataType.BYTE, (byte) 1);
            module.refresh(player);
            new TitleMenu(module, player, page).open();
            return;
        }
        if (slot == 49) {
            module.wear(player, null);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 0.8f);
            new TitleMenu(module, player, page).open();
            return;
        }
        if (slot >= slots.size()) return;
        String id = slots.get(slot);
        if (!TitleModule.owned(player).contains(id)) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
            return;
        }
        module.wear(player, id);
        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 0.8f, 1.2f);
        new TitleMenu(module, player, page).open();
    }
}
