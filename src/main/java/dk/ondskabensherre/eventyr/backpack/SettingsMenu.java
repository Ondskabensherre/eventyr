package dk.ondskabensherre.eventyr.backpack;

import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Settings of one backpack: installed upgrades (click to pause/resume, shift-click to take out) and the void
 * filter (ghost slots: clicking with an item sets a copy, nothing is ever moved). Every change goes straight
 * into the backpack item.
 */
final class SettingsMenu extends PackView {

    static final int INFO = 0;
    static final int SORT = 1;
    static final int FIRST_UPGRADE = 2;
    static final int LAST_UPGRADE = 7;
    static final int OPEN = 8;
    static final int FILTER_LABEL = 9;
    static final int FIRST_FILTER = 10;
    static final int BACK_SLOT = 18;
    static final int SHOW = 19;

    private static final TextColor GREY = TextColor.color(0xA8A8A8);
    private static final TextColor KEY = TextColor.color(0x8FB8DE);

    /** Upgrade id shown in each upgrade slot (null = empty slot). */
    final String[] shown = new String[LAST_UPGRADE - FIRST_UPGRADE + 1];
    boolean voidInstalled;

    SettingsMenu(UUID player, UUID packId, int slot, Component title) {
        super(player, packId, slot);
        this.inv = Bukkit.createInventory(this, 27, title);
    }

    void render(Player p, ItemStack pack, BackpackConfig cfg) {
        String tierId = Backpacks.tierOf(pack);
        BackpackConfig.Tier t = cfg.tier(tierId);
        if (t == null) t = BackpackConfig.unknownTier(tierId, 0);
        Map<String, Boolean> ups = Backpacks.upgrades(pack);

        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, Backpacks.filler(Material.GRAY_STAINED_GLASS_PANE));

        ItemStack info = Backpacks.ui(Backpacks.BASE, Component.text(t.name, Backpacks.rarity(t.rarity)),
                List.of(Backpacks.plain(t.slots + " slots · " + t.upgrade_slots + " upgrade slots", GREY),
                        Backpacks.plain("Craft upgrades together with the", KEY),
                        Backpacks.plain("backpack to install them.", KEY)));
        info.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "backpack_" + t.id));
        inv.setItem(INFO, info);

        List<String> ids = new ArrayList<>(ups.keySet());
        int slots = Math.min(shown.length, Math.max(t.upgrade_slots, ids.size()));
        for (int i = 0; i < shown.length; i++) {
            shown[i] = i < ids.size() ? ids.get(i) : null;
            if (i >= slots) continue;
            inv.setItem(FIRST_UPGRADE + i, shown[i] == null ? emptySlot() : upgradeButton(cfg.upgrade(shown[i]), shown[i], ups.get(shown[i])));
        }
        inv.setItem(SORT, Backpacks.ui(Material.BRUSH, Component.text("Sort contents", NamedTextColor.AQUA),
                List.of(Backpacks.plain("Merges stacks and orders the", GREY), Backpacks.plain("backpack by item.", GREY))));
        inv.setItem(OPEN, Backpacks.ui(Material.CHEST, Component.text("Open backpack", NamedTextColor.GREEN), null));

        renderBack(p);
        voidInstalled = ups.containsKey("void");
        if (voidInstalled) {
            inv.setItem(FILTER_LABEL, Backpacks.ui(Material.HOPPER, Component.text("Void filter", NamedTextColor.DARK_PURPLE),
                    List.of(Backpacks.plain("Picked-up items matching a slot", GREY),
                            Backpacks.plain("on the right are destroyed.", GREY),
                            Backpacks.plain("[Click with an item] Set slot", KEY),
                            Backpacks.plain("[Click empty-handed] Clear slot", KEY))));
            ItemStack[] ghosts = Backpacks.filter(pack);
            for (int i = 0; i < Backpacks.FILTER_SLOTS; i++) {
                inv.setItem(FIRST_FILTER + i, ghosts[i] == null
                        ? Backpacks.ui(Material.LIGHT_GRAY_STAINED_GLASS_PANE, Component.text("Empty filter slot", NamedTextColor.GRAY), null)
                        : ghost(ghosts[i]));
            }
        } else {
            inv.setItem(FILTER_LABEL, Backpacks.ui(Material.HOPPER, Component.text("Void filter", NamedTextColor.DARK_GRAY),
                    List.of(Backpacks.plain("Install a Void Upgrade to use it.", GREY))));
        }
    }

    /** The back slot (the worn backpack) and the "show on back" switch. */
    private void renderBack(Player p) {
        ItemStack worn = Backpacks.back(p);
        BackpackConfig cfg = dk.ondskabensherre.eventyr.backpack.BackpackModule.get().config();
        if (worn == null) {
            inv.setItem(BACK_SLOT, Backpacks.ui(Material.LEATHER_HORSE_ARMOR, Component.text("Back slot", NamedTextColor.GOLD),
                    List.of(Backpacks.plain("Empty. A worn backpack is shown on your", GREY),
                            Backpacks.plain("back and opens with Sneak + F.", GREY),
                            Backpacks.plain("[Click with a backpack on the cursor] Wear it", KEY),
                            Backpacks.plain("[Click a backpack in your inventory] Wear it", KEY),
                            Backpacks.plain("[Sneak + Right-click a backpack] Wear it", KEY))));
        } else {
            BackpackConfig.Tier t = cfg.tier(Backpacks.tierOf(worn));
            String name = t == null ? "Backpack" : t.name;
            boolean here = packId.equals(Backpacks.idOf(worn));
            ItemStack b = Backpacks.ui(Backpacks.BASE, Component.text("Back slot: " + name, NamedTextColor.GOLD),
                    List.of(Backpacks.plain(Backpacks.used(Backpacks.read(worn, 0)) + " slots used", GREY),
                            Backpacks.plain(here ? "This is the backpack you are viewing." : "[Click] Take it off", KEY),
                            Backpacks.plain("[Click with a backpack on the cursor] Swap", KEY)));
            b.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "backpack_" + (t == null ? "satchel" : t.id)));
            inv.setItem(BACK_SLOT, b);
        }
        boolean on = Backpacks.showOnBack(p);
        inv.setItem(SHOW, Backpacks.ui(on ? Material.ENDER_EYE : Material.ENDER_PEARL,
                Component.text("Show on back: " + (on ? "on" : "off"), on ? NamedTextColor.GREEN : NamedTextColor.RED),
                List.of(Backpacks.plain("Whether your backpack is drawn on", GREY), Backpacks.plain("your back for everyone to see.", GREY),
                        Backpacks.plain("[Click] Switch", KEY))));
    }

    /** Display copy of a filter item; tagged as UI so it can never be collected or merged as a real item. */
    private static ItemStack ghost(ItemStack g) {
        ItemStack s = g.asOne();
        s.editPersistentDataContainer(pdc -> pdc.set(Backpacks.UI, PersistentDataType.BYTE, (byte) 1));
        return s;
    }

    private static ItemStack emptySlot() {
        return Backpacks.ui(Material.LIGHT_GRAY_STAINED_GLASS_PANE, Component.text("Empty upgrade slot", NamedTextColor.GRAY),
                List.of(Backpacks.plain("Craft an upgrade together with", GREY), Backpacks.plain("the backpack to install it.", GREY)));
    }

    private static ItemStack upgradeButton(BackpackConfig.UpgradeDef u, String id, boolean on) {
        String name = u == null ? id : u.name;
        ItemStack s = Backpacks.ui(Backpacks.BASE, Component.text(name, on ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY),
                List.of(Backpacks.plain(on ? "Active" : "Paused", on ? NamedTextColor.GREEN : NamedTextColor.RED),
                        Backpacks.plain("[Click] " + (on ? "Pause" : "Resume"), KEY),
                        Backpacks.plain("[Shift-click] Take the upgrade out", KEY)));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "backpack_upgrade_" + id));
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, on);
        return s;
    }
}
