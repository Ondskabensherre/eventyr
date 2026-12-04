package dk.ondskabensherre.eventyr.mage;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemEnchantments;
import io.papermc.paper.datacomponent.item.MapDecorations;
import io.papermc.paper.datacomponent.item.MapId;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The mage's wares: the stock rolled when he spawns (shared by every customer, limited quantities) and the chest GUI
 * that sells it. Payment is plain emeralds plus emerald blocks (9 each) from the main inventory, with change in
 * emeralds. The GUI is display-only: every click and drag in it is cancelled and only a plain left/right click on a
 * stock slot buys one; bought items are always freshly built, never the icon.
 */
final class MageShop {

    static final int SIZE = 36;
    static final int[] SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
    static final int INFO = 4, PURSE = 31;
    static final TextColor EMERALD = TextColor.color(0x55D86B);
    static final TextColor VIOLET = TextColor.color(0xB070FF);
    static final TextColor LEGEND = TextColor.color(0xFFAA00);

    /** One line of stock. {@code tier} is common, epic or legendary. */
    static final class Item {
        final MageConfig.Entry entry;
        final String tier;
        final int price;
        int left;

        Item(MageConfig.Entry entry, String tier) {
            this.entry = entry;
            this.tier = tier;
            this.price = Math.max(1, entry.price);
            this.left = entry.rollQty();
        }
    }

    /** The GUI's holder: marks an inventory as a mage shop view. */
    static final class Holder implements InventoryHolder {
        final MageModule.Mage mage;
        Inventory inventory;

        Holder(MageModule.Mage mage) {
            this.mage = mage;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private MageShop() {}

    // ------------------------------------------------------------------ rolling

    /** Rolls a stock for a mage at {@code at}: distinct common lines, plus a lucky epic and/or legendary. */
    static List<Item> roll(MageConfig cfg, Location at) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        MageConfig.Stock s = cfg.stock;
        int lo = s.common_rolls == null || s.common_rolls.length == 0 ? 5 : s.common_rolls[0];
        int hi = s.common_rolls == null || s.common_rolls.length < 2 ? lo : Math.max(lo, s.common_rolls[1]);
        int want = Math.min(SLOTS.length - 2, r.nextInt(lo, hi + 1));
        List<MageConfig.Entry> pool = new ArrayList<>();
        for (MageConfig.Entry e : s.common) if (valid(e, at)) pool.add(e);
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (out.size() < want && !pool.isEmpty()) {
            MageConfig.Entry e = MageConfig.pick(pool);
            if (e == null) break;
            pool.remove(e);
            if (seen.add(e.key())) out.add(new Item(e, "common"));
        }
        if (r.nextDouble() < s.epic_chance) lucky(s.epic, "epic", at, out);
        if (r.nextDouble() < s.legendary_chance) lucky(s.legendary, "legendary", at, out);
        return out;
    }

    private static void lucky(List<MageConfig.Entry> from, String tier, Location at, List<Item> out) {
        List<MageConfig.Entry> ok = new ArrayList<>();
        for (MageConfig.Entry e : from) if (valid(e, at)) ok.add(e);
        MageConfig.Entry e = MageConfig.pick(ok);
        if (e != null) out.add(new Item(e, tier));
    }

    /** True if the entry can be built here: a known non-mythic item, a registered enchantment, a placed structure. */
    static boolean valid(MageConfig.Entry e, Location at) {
        if (e.item != null) {
            if (isMythic(e.item)) return false;
            ItemModule im = ItemModule.get();
            return im != null && im.resolve(e.item, 1) != null;
        }
        if (e.enchant != null) return enchantment(e.enchant) != null;
        if (e.map != null) {
            StructureModule sm = StructureModule.get();
            return sm != null && at != null && sm.nearest(e.map, at) != null;
        }
        return false;
    }

    static boolean isMythic(String ref) {
        String id = ref.startsWith("eventyr:") ? ref.substring(8) : ref;
        var c = Eventyr.get().content();
        if (c.mythics.containsKey(id)) return true;
        var m = c.materials.get(id);
        if (m != null && "mythic".equals(m.rarity)) return true;
        var d = c.items.get(id);
        return d != null && "mythic".equals(d.rarity);
    }

    static Enchantment enchantment(String id) {
        try {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(Key.key(id));
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ building the goods

    /** A fresh copy of the goods (what the buyer receives). Null if it can no longer be built. */
    static ItemStack goods(Item it, Location at, boolean forIcon) {
        MageConfig.Entry e = it.entry;
        if (e.item != null) {
            ItemModule im = ItemModule.get();
            return im == null ? null : im.resolve(e.item, 1);
        }
        if (e.enchant != null) {
            Enchantment en = enchantment(e.enchant);
            if (en == null) return null;
            ItemStack b = new ItemStack(Material.ENCHANTED_BOOK);
            b.setData(DataComponentTypes.STORED_ENCHANTMENTS, ItemEnchantments.itemEnchantments().add(en, Math.max(1, e.level)).build());
            return b;
        }
        StructureModule sm = StructureModule.get();
        Location target = sm == null || at == null ? null : sm.nearest(e.map, at);
        if (target == null) return null;
        String name = sm.name(e.map);
        ItemStack m = new ItemStack(Material.FILLED_MAP);
        m.setData(DataComponentTypes.ITEM_NAME, Component.text("Map to the " + (name == null ? e.map : name), VIOLET));
        List<Component> lore = new ArrayList<>();
        if (forIcon) {                                  // shop icon: never give the location away before it is bought
            lore.add(plain("The mage's own sketch, rolled up tight.", NamedTextColor.GRAY));
            lore.add(plain("Buy it to see where X marks the spot.", NamedTextColor.WHITE));
        } else {
            lore.add(plain("The mage's own sketch. X marks the spot:", NamedTextColor.GRAY));
            lore.add(plain("around " + target.getBlockX() + ", " + target.getBlockZ(), NamedTextColor.WHITE));
        }
        m.lore(lore);
        if (!forIcon) {
            World w = target.getWorld();
            MapView view = Bukkit.createMap(w);
            view.setScale(MapView.Scale.NORMAL);
            view.setCenterX(target.getBlockX());
            view.setCenterZ(target.getBlockZ());
            view.setTrackingPosition(true);
            view.setUnlimitedTracking(true);
            m.setData(DataComponentTypes.MAP_ID, MapId.mapId(view.getId()));
            m.setData(DataComponentTypes.MAP_DECORATIONS, MapDecorations.mapDecorations().put("eventyr_target",
                    MapDecorations.decorationEntry(MapCursor.Type.TARGET_X, target.getBlockX(), target.getBlockZ(), 180f)).build());
        }
        return m;
    }

    // ------------------------------------------------------------------ GUI

    static Inventory open(MageModule.Mage mage, MageModule module) {
        Holder h = new Holder(mage);
        Inventory inv = Bukkit.createInventory(h, SIZE, Component.text("✦ The Wandering Mage's Wares", VIOLET));
        h.inventory = inv;
        return inv;
    }

    /** Fills a view from the shared stock (called on open and after every sale). */
    static void render(Inventory inv, MageModule.Mage mage, int purse, long secondsLeft) {
        ItemStack pane = icon(Material.PURPLE_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < SIZE; i++) inv.setItem(i, pane);
        for (int i = 0; i < SLOTS.length; i++) {
            if (i >= mage.stock.size()) {
                inv.setItem(SLOTS[i], null);
                continue;
            }
            inv.setItem(SLOTS[i], stockIcon(mage.stock.get(i), mage.home, purse));
        }
        inv.setItem(INFO, icon(Material.AMETHYST_CLUSTER, Component.text("The Wandering Mage", VIOLET).decorate(TextDecoration.BOLD), List.of(
                plain("A rare roaming merchant of odd wonders.", NamedTextColor.GRAY),
                plain("Leaves in " + secondsLeft / 60 + "m " + secondsLeft % 60 + "s.", NamedTextColor.WHITE),
                plain("Stock is shared and limited: first come, first served.", NamedTextColor.GRAY),
                plain("Click a ware to buy one.", NamedTextColor.YELLOW))));
        inv.setItem(PURSE, icon(purse >= 9 ? Material.EMERALD_BLOCK : Material.EMERALD, Component.text("Your purse: " + emeralds(purse), EMERALD), List.of(
                plain("Emeralds and emerald blocks in your inventory.", NamedTextColor.GRAY),
                plain("1 emerald block = 9 emeralds. Change is paid in emeralds.", NamedTextColor.GRAY))));
    }

    private static ItemStack stockIcon(Item it, Location at, int purse) {
        ItemStack s = goods(it, at, true);
        if (s == null) s = new ItemStack(Material.BARRIER);
        s.setAmount(Math.max(1, Math.min(it.left, s.getMaxStackSize())));
        List<Component> lore = new ArrayList<>();
        List<Component> old = s.lore();
        if (old != null) lore.addAll(old);
        lore.add(Component.empty());
        if (it.tier.equals("legendary")) lore.add(plain("★ A legendary find! ★", LEGEND).decorate(TextDecoration.BOLD));
        else if (it.tier.equals("epic")) lore.add(plain("✦ A lucky find ✦", VIOLET));
        lore.add(plain("Price: " + emeralds(it.price), EMERALD));
        lore.add(plain(it.left > 0 ? "Stock: " + it.left + " left" : "SOLD OUT", it.left > 0 ? NamedTextColor.WHITE : NamedTextColor.RED));
        if (it.left > 0) lore.add(plain(purse >= it.price ? "Click to buy one." : "You need " + (it.price - purse) + " more emeralds.",
                purse >= it.price ? NamedTextColor.YELLOW : NamedTextColor.RED));
        s.lore(lore);
        mark(s);
        return s;
    }

    private static ItemStack icon(Material m, Component name, List<Component> lore) {
        ItemStack s = new ItemStack(m);
        s.setData(DataComponentTypes.ITEM_NAME, name);
        s.lore(lore);
        mark(s);
        return s;
    }

    /** Tags a display icon so it can be recognised (and destroyed) if it ever escapes the GUI. */
    static void mark(ItemStack s) {
        s.editPersistentDataContainer(pdc -> pdc.set(Keys.key("mage_icon"), PersistentDataType.BYTE, (byte) 1));
    }

    static boolean isIcon(ItemStack s) {
        return s != null && !s.isEmpty() && s.getPersistentDataContainer().has(Keys.key("mage_icon"));
    }

    private static Component plain(String text, TextColor c) {
        return Component.text(text, c).decoration(TextDecoration.ITALIC, false);
    }

    /** "20 emeralds" / "2 emerald blocks + 3 emeralds (21)". */
    static String emeralds(int n) {
        if (n < 9) return n + (n == 1 ? " emerald" : " emeralds");
        int b = n / 9, e = n % 9;
        return n + " emeralds (" + b + (b == 1 ? " block" : " blocks") + (e > 0 ? " + " + e : "") + ")";
    }

    /**
     * Which stock index a click buys, or -1. Only a plain left or right click on a stock slot of the shop (top)
     * inventory buys; shift, number keys, the offhand swap, double-click, drops, middle/creative clicks never do.
     */
    static int decide(ClickType click, boolean inTop, int slot, int stockSize) {
        if (!inTop || (click != ClickType.LEFT && click != ClickType.RIGHT)) return -1;
        for (int i = 0; i < SLOTS.length && i < stockSize; i++) if (SLOTS[i] == slot) return i;
        return -1;
    }

    // ------------------------------------------------------------------ money

    private static boolean plainEmerald(ItemStack s, Material m) {
        return s != null && s.getType() == m && !ItemModule.isCustom(s) && !isIcon(s);
    }

    /** Emeralds the wallet holds, emerald blocks counted as 9. */
    static int purse(Inventory wallet) {
        int n = 0;
        for (ItemStack s : wallet.getStorageContents()) {
            if (plainEmerald(s, Material.EMERALD)) n += s.getAmount();
            else if (plainEmerald(s, Material.EMERALD_BLOCK)) n += s.getAmount() * 9;
        }
        return n;
    }

    /**
     * Takes {@code price} from the wallet: plain emeralds first; if they are not enough, as few blocks as cover the
     * rest (plus any emeralds still needed), and the overpay comes back as emeralds via {@code change}. Returns the
     * change paid, or -1 (wallet untouched) if the wallet cannot afford it.
     */
    static int pay(Inventory wallet, int price, java.util.function.Consumer<ItemStack> change) {
        int e = 0, b = 0;
        for (ItemStack s : wallet.getStorageContents()) {
            if (plainEmerald(s, Material.EMERALD)) e += s.getAmount();
            else if (plainEmerald(s, Material.EMERALD_BLOCK)) b += s.getAmount();
        }
        if (e + b * 9 < price) return -1;
        int takeE, takeB, back;
        if (e >= price) {
            takeE = price;
            takeB = 0;
            back = 0;
        } else {
            takeB = (price - e + 8) / 9;
            takeE = Math.max(0, price - takeB * 9);
            back = takeB * 9 + takeE - price;
        }
        take(wallet, Material.EMERALD, takeE);
        take(wallet, Material.EMERALD_BLOCK, takeB);
        if (back > 0) change.accept(new ItemStack(Material.EMERALD, back));
        return back;
    }

    private static void take(Inventory wallet, Material m, int n) {
        ItemStack[] c = wallet.getStorageContents();
        for (int i = 0; i < c.length && n > 0; i++) {
            ItemStack s = c[i];
            if (!plainEmerald(s, m)) continue;
            int k = Math.min(n, s.getAmount());
            s.setAmount(s.getAmount() - k);
            n -= k;
            c[i] = s.getAmount() <= 0 ? null : s;
        }
        wallet.setStorageContents(c);
    }
}
