package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The fishmonger's sell screen: put fish in the top 45 slots, read the offer (with a price breakdown per fish) on the
 * emerald button, click it to sell. Price = species value x size x mutations x rarity x daily demand (x record).
 * Every fish carries a unique catch id and can only ever be sold once.
 */
final class SellMenu {
    static final int FISH_SLOTS = 45, INFO = 45, CONFIRM = 49, CLOSE = 53;

    static final class Holder implements InventoryHolder {
        final Villager monger;
        Inventory inventory;

        Holder(Villager monger) {
            this.monger = monger;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    record Quote(FishingData.Species species, double base, double size, double mutation, double rarity, double demand,
                 double record, double total) {}

    private final FishingModule module;

    SellMenu(FishingModule module) {
        this.module = module;
    }

    // ------------------------------------------------------------------ pricing

    static long day() {
        return Bukkit.getWorlds().isEmpty() ? 0 : Bukkit.getWorlds().get(0).getFullTime() / 24000L;
    }

    /** Daily demand for a species: 1 +- demand (deterministic per species and game day). */
    static double demand(FishingData d, String species, long day) {
        long h = (species.hashCode() * 31L + day * 0x9E3779B97F4A7C15L);
        h ^= (h >>> 29);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 32);
        double u = ((h & 0xFFFF) / 65535.0) * 2 - 1;
        return 1 + d.settings.price.demand * u;
    }

    Quote quote(ItemStack s) {
        FishingData d = module.data();
        if (!FishItems.isFish(s)) return null;
        FishingData.Species sp = d.species(FishItems.species(s));
        if (sp == null) return null;
        FishingData.Price pr = d.settings.price;
        double t = Math.max(0, FishItems.sizeFraction(sp, FishItems.weight(s)));
        double size = pr.min_size + (pr.max_size - pr.min_size) * Math.min(1, t) + (t > 1 ? pr.giant_bonus * (t - 1) : 0);
        double mut = 1;
        for (String v : FishItems.variants(s)) {
            FishingData.Variant var = d.variant(v);
            if (var != null) mut *= var.price;
        }
        double rar = d.rarity(sp.rarity).price;
        double dem = demand(d, sp.id, day());
        double rec = FishItems.isRecord(s) ? pr.record_mult : 1;
        return new Quote(sp, sp.value, size, mut, rar, dem, rec, sp.value * size * mut * rar * dem * rec);
    }

    // ------------------------------------------------------------------ screen

    void open(Player p, Villager monger) {
        Holder h = new Holder(monger);
        String name = monger.getPersistentDataContainer().getOrDefault(Fishmonger.TAG, org.bukkit.persistence.PersistentDataType.STRING, "Fishmonger");
        Inventory inv = Bukkit.createInventory(h, 54, Component.text(name + " buys fish", TextColor.color(0x1F5450)));
        h.inventory = inv;
        ItemStack filler = button(Material.BLACK_STAINED_GLASS_PANE, Component.empty(), List.of());
        filler.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        for (int i = FISH_SLOTS; i < 54; i++) inv.setItem(i, filler);
        inv.setItem(INFO, info());
        inv.setItem(CLOSE, button(Material.BARRIER, Component.text("Close", NamedTextColor.RED), List.of(line("Your fish are returned.", NamedTextColor.GRAY))));
        refresh(h);
        p.openInventory(inv);
        p.playSound(monger.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 1.1f);
    }

    private ItemStack info() {
        FishingData d = module.data();
        long day = day();
        List<FishingData.Species> hot = new ArrayList<>(d.species);
        hot.removeIf(s -> "trash".equals(s.rarity) || s.isWeapon());
        hot.sort(Comparator.comparingDouble(s -> -demand(d, s.id, day)));
        List<Component> lore = new ArrayList<>();
        lore.add(line("Put fish in the slots above.", NamedTextColor.GRAY));
        lore.add(line("Bigger, rarer and mutated fish pay more.", NamedTextColor.GRAY));
        lore.add(line("Big sums are paid in emerald blocks.", NamedTextColor.GRAY));
        lore.add(Component.empty());
        lore.add(line("In demand today:", TextColor.color(0x55D86B)));
        for (int i = 0; i < Math.min(6, hot.size()); i++) {
            FishingData.Species s = hot.get(i);
            int pct = (int) Math.round((demand(d, s.id, day) - 1) * 100);
            lore.add(Component.text("  " + s.name, FishItems.color(d.rarity(s.rarity).color)).decoration(TextDecoration.ITALIC, false)
                    .append(line(" +" + pct + "%", TextColor.color(0x55D86B))));
        }
        return button(Material.BOOK, Component.text("How selling works", TextColor.color(0xFFC94A)), lore);
    }

    /** Recomputes the offer on the confirm button. */
    void refresh(Holder h) {
        long total = 0;
        double sum = 0;
        int count = 0;
        List<Component> lore = new ArrayList<>();
        for (int i = 0; i < FISH_SLOTS; i++) {
            ItemStack s = h.inventory.getItem(i);
            if (s == null || s.isEmpty()) continue;
            Quote q = quote(s);
            if (q == null) continue;
            count++;
            if (module.store().sold(FishItems.catchId(s))) {
                if (lore.size() < 14) lore.add(line("• " + q.species().name + ": already sold once", NamedTextColor.RED));
                continue;
            }
            sum += q.total();
            if (lore.size() < 14) {
                lore.add(Component.text("• ", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
                        .append(Component.text(q.species().name + " " + FishItems.kg(FishItems.weight(s)) + "kg",
                                FishItems.color(module.data().rarity(q.species().rarity).color)).decoration(TextDecoration.ITALIC, false))
                        .append(line(" = " + emeralds(q.total()), TextColor.color(0x55D86B))));
                lore.add(line("   base " + fmt(q.base()) + " × size " + fmt(q.size()) + " × mutation " + fmt(q.mutation())
                        + " × rarity " + fmt(q.rarity()) + " × demand " + fmt(q.demand()) + (q.record() > 1 ? " × record " + fmt(q.record()) : "")
                        + (q.demand() >= 1.08 ? "  In demand!" : ""), NamedTextColor.GRAY));
            }
        }
        if (count > 7) lore.add(line("… and more", NamedTextColor.DARK_GRAY));
        if (sum > 0) total = Math.max(1, Math.round(sum));
        lore.add(0, line(count == 0 ? "Put fish above to see the offer." : count + " fish", NamedTextColor.GRAY));
        lore.add(Component.empty());
        lore.add(line("Total: " + payoutText(total), TextColor.color(0x55D86B)));
        if (total > 0) lore.add(line("[Click] Sell", TextColor.color(0xFFC94A)));
        h.inventory.setItem(CONFIRM, button(total >= module.data().settings.price.block_threshold ? Material.EMERALD_BLOCK : Material.EMERALD,
                Component.text(total > 0 ? "Sell for " + total + " emeralds" : "Nothing to sell", TextColor.color(0x55D86B)), lore));
    }

    static String emeralds(double v) {
        return v < 10 ? String.format(Locale.ROOT, "%.1f", v) : String.valueOf(Math.round(v));
    }

    String payoutText(long total) {
        if (total <= 0) return "0";
        int th = module.data().settings.price.block_threshold;
        if (total < th) return total + " emeralds";
        long blocks = total / 9, em = total % 9;
        long stacks = blocks / 64;
        return blocks + " emerald blocks" + (em > 0 ? " + " + em + " emeralds" : "") + (stacks > 0 ? " (" + stacks + " stacks)" : "");
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, v >= 10 ? "%.0f" : "%.2f", v);
    }

    private static Component line(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack button(Material m, Component name, List<Component> lore) {
        ItemStack s = ItemStack.of(m);
        s.setData(DataComponentTypes.ITEM_NAME, name.decoration(TextDecoration.ITALIC, false));
        if (!lore.isEmpty()) s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        return s;
    }

    // ------------------------------------------------------------------ events

    void click(InventoryClickEvent e, Holder h) {
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        boolean top = e.getClickedInventory() == h.inventory;
        if (top && raw >= FISH_SLOTS) {
            e.setCancelled(true);
            if (raw == CONFIRM) sell(p, h);
            else if (raw == CLOSE) p.closeInventory();
            return;
        }
        if (top) {
            ItemStack cursor = e.getCursor();
            if (!cursor.isEmpty() && !FishItems.isFish(cursor)) { e.setCancelled(true); return; }
            if (e.getHotbarButton() >= 0) {
                ItemStack hot = p.getInventory().getItem(e.getHotbarButton());
                if (hot != null && !hot.isEmpty() && !FishItems.isFish(hot)) { e.setCancelled(true); return; }
            }
        } else if (e.isShiftClick() && !FishItems.isFish(e.getCurrentItem())) {
            e.setCancelled(true);
            return;
        }
        later(h);
    }

    void drag(InventoryDragEvent e, Holder h) {
        for (int raw : e.getRawSlots()) {
            if (raw >= 54) continue;
            if (raw >= FISH_SLOTS || !FishItems.isFish(e.getOldCursor())) { e.setCancelled(true); return; }
        }
        later(h);
    }

    private void later(Holder h) {
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.fishing.SellMenu").runTask(module.plugin(), () -> refresh(h));
    }

    void close(Player p, Holder h) {
        for (int i = 0; i < FISH_SLOTS; i++) {
            ItemStack s = h.inventory.getItem(i);
            if (s == null || s.isEmpty()) continue;
            h.inventory.setItem(i, null);
            p.getInventory().addItem(s).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        }
    }

    private void sell(Player p, Holder h) {
        double sum = 0;
        int sold = 0;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < FISH_SLOTS; i++) {
            ItemStack s = h.inventory.getItem(i);
            if (s == null || s.isEmpty()) continue;
            Quote q = quote(s);
            String id = FishItems.catchId(s);
            if (q == null || id == null || module.store().sold(id)) continue;
            sum += q.total();
            ids.add(id);
            sold++;
            h.inventory.setItem(i, null);
        }
        if (sold == 0) {
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
            return;
        }
        module.store().markSold(ids);
        long total = Math.max(1, Math.round(sum));
        pay(p, total);
        Progress.sale(p, total);
        AdvancementModule.addStat(p, "fish_sold", sold);
        FishingData.Price pr = module.data().settings.price;
        if (total >= pr.big_sale_stacks * 64L) AdvancementModule.event(p, "big_sale");
        if (total >= pr.broadcast_stacks * 64L) {
            Bukkit.broadcast(Component.text("💰 " + p.getName() + " sold a catch for " + payoutText(total) + "!", TextColor.color(0x55D86B)));
        }
        p.sendMessage(Component.text("The fishmonger pays you " + payoutText(total) + ".", TextColor.color(0x55D86B)));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.9f, 1f);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, total >= 640 ? 0.6f : 1.2f);
        if (h.monger.isValid()) h.monger.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, h.monger.getLocation().add(0, 1.6, 0), 10, 0.4, 0.4, 0.4, 0);
        refresh(h);
    }

    private void pay(Player p, long total) {
        int th = module.data().settings.price.block_threshold;
        long blocks = total >= th ? total / 9 : 0;
        long em = total >= th ? total % 9 : total;
        give(p, Material.EMERALD_BLOCK, blocks);
        give(p, Material.EMERALD, em);
    }

    private static void give(Player p, Material m, long amount) {
        while (amount > 0) {
            int n = (int) Math.min(64, amount);
            amount -= n;
            p.getInventory().addItem(new ItemStack(m, n)).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        }
    }
}
