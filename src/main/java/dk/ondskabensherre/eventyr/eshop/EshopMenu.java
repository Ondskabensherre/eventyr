package dk.ondskabensherre.eventyr.eshop;

import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The /eshop screens: the counter (categories + daily deals), a paged category, the confirm screen for big buys and
 * the satchel. Every button is a closure in {@link #actions}; buying always re-checks the live offer, so a stale
 * screen can never sell at a stale price.
 */
final class EshopMenu implements InventoryHolder {

    private static final TextColor EM = Exclusives.EMERALD;
    private static final TextColor GOLD = TextColor.color(0xFFD24A);
    private static final TextColor DEAL = TextColor.color(0xFF8A3D);
    private static final int[] CATEGORY_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
    private static final int[] DEAL_SLOTS = {30, 32, 34};
    private static final int PAGE = 36;

    private final EshopModule mod;
    private final Player player;
    private Inventory inv;
    private final Map<Integer, Runnable> actions = new HashMap<>();

    EshopMenu(EshopModule mod, Player player) {
        this.mod = mod;
        this.player = player;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    Player viewer() {
        return player;
    }

    void click(int slot) {
        Runnable r = actions.get(slot);
        if (r == null) return;
        if (!mod.debounce(player)) return;
        r.run();
    }

    /** Switches screens on the next tick (never open an inventory inside its own click event). */
    private void later(Runnable r) {
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.eshop.EshopMenu").runTask(Eventyr.get(), () -> {
            if (player.isOnline()) r.run();
        });
    }

    private void show(int size, String title) {
        actions.clear();
        inv = Bukkit.createInventory(this, size, Component.text(title, TextColor.color(0x1E7B45)));
        ItemStack pane = pane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack dark = pane(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < size; i++) inv.setItem(i, i < 9 || i >= size - 9 || i % 9 == 0 || i % 9 == 8 ? pane : dark);
    }

    private void open() {
        player.openInventory(inv);
    }

    // ------------------------------------------------------------------ screens

    void main() {
        int bal = EshopModule.balance(player);
        show(54, "Emerald Shop  ·  " + bal + " emeralds");
        List<Component> head = new ArrayList<>();
        head.add(line("You carry " + bal + " emeralds" + blocks(bal) + ".", NamedTextColor.WHITE));
        head.add(Component.empty());
        head.add(line("Pay with emeralds and emerald blocks", NamedTextColor.GRAY));
        head.add(line("from your inventory (1 block = 9).", NamedTextColor.GRAY));
        head.add(line("Exact change is given back.", NamedTextColor.GRAY));
        head.add(line("Ender chest, backpacks and the satchel", NamedTextColor.DARK_GRAY));
        head.add(line("do not count.", NamedTextColor.DARK_GRAY));
        head.add(line("Over " + mod.def().settings.confirm_above + " emeralds asks you to confirm.", NamedTextColor.DARK_GRAY));
        inv.setItem(4, item(Material.EMERALD_BLOCK, "The Emerald Shop", EM, head, true));
        List<EshopDef.Category> cats = mod.categories();
        for (int i = 0; i < cats.size() && i < CATEGORY_SLOTS.length; i++) {
            EshopDef.Category c = cats.get(i);
            Material m = Material.matchMaterial(c.icon == null ? "" : c.icon);
            int count = mod.offers(c.id).size();
            List<Component> lore = new ArrayList<>();
            if (c.blurb != null && !c.blurb.isEmpty()) lore.add(line(c.blurb, NamedTextColor.GRAY));
            lore.add(line(count + " for sale" + ("books".equals(c.id) ? " today" : ""), NamedTextColor.DARK_GRAY));
            lore.add(line("Click to browse", GOLD));
            inv.setItem(CATEGORY_SLOTS[i], item(m == null ? Material.CHEST : m, c.name, color(c.color), lore, false));
            String id = c.id;
            actions.put(CATEGORY_SLOTS[i], () -> later(() -> category(id, 0)));
        }
        long ms = mod.untilTomorrow();
        inv.setItem(28, item(Material.CLOCK, "Daily deals", DEAL, List.of(
                line("Three offers at " + Math.round(mod.def().deals.discount * 100) + "% off, new every day.", NamedTextColor.GRAY),
                line("New deals and books in " + (ms / 3_600_000) + " h " + (ms / 60_000 % 60) + " min.", NamedTextColor.GRAY)), false));
        List<EshopModule.Offer> deals = mod.deals();
        for (int i = 0; i < deals.size() && i < DEAL_SLOTS.length; i++) offer(DEAL_SLOTS[i], deals.get(i), () -> main());
        inv.setItem(45, item(Material.BOOK, "How it works", NamedTextColor.WHITE, List.of(
                line("Click an offer to buy it.", NamedTextColor.GRAY),
                line("Full inventory? Purchases wait in your", NamedTextColor.GRAY),
                line("crate claims and arrive when a slot frees", NamedTextColor.GRAY),
                line("up (/crates claim).", NamedTextColor.GRAY),
                line("Some strong offers have daily limits.", NamedTextColor.GRAY),
                line("Caps reset at midnight (Danish time).", NamedTextColor.DARK_GRAY)), false));
        balanceButton(49);
        close(53);
        open();
    }

    void category(String id, int page) {
        EshopDef.Category cat = null;
        for (EshopDef.Category c : mod.categories()) if (c.id.equals(id)) cat = c;
        if (cat == null) { main(); return; }
        List<EshopModule.Offer> all = mod.offers(id);
        int pages = Math.max(1, (all.size() + PAGE - 1) / PAGE);
        int pg = Math.clamp(page, 0, pages - 1);
        show(54, cat.name + (pages > 1 ? "  ·  " + (pg + 1) + "/" + pages : ""));
        Material icon = Material.matchMaterial(cat.icon == null ? "" : cat.icon);
        List<Component> lore = new ArrayList<>();
        if (cat.blurb != null && !cat.blurb.isEmpty()) lore.add(line(cat.blurb, NamedTextColor.GRAY));
        if ("books".equals(id)) {
            long ms = mod.untilTomorrow();
            lore.add(line("New books in " + (ms / 3_600_000) + " h " + (ms / 60_000 % 60) + " min.", NamedTextColor.DARK_GRAY));
        }
        inv.setItem(4, item(icon == null ? Material.CHEST : icon, cat.name, color(cat.color), lore, false));
        for (int i = pg * PAGE, slot = 9; i < all.size() && slot < 45; i++, slot++) {
            inv.setItem(slot, null);
            int p = pg;
            offer(slot, all.get(i), () -> category(id, p));
        }
        for (int s = 9 + Math.min(PAGE, all.size() - pg * PAGE); s < 45; s++) inv.setItem(s, null);
        inv.setItem(45, item(Material.ARROW, "Back to the counter", NamedTextColor.WHITE, List.of(), false));
        actions.put(45, () -> later(this::main));
        if (pg > 0) {
            inv.setItem(48, item(Material.SPECTRAL_ARROW, "Previous page", NamedTextColor.WHITE, List.of(), false));
            actions.put(48, () -> later(() -> category(id, pg - 1)));
        }
        if (pg < pages - 1) {
            inv.setItem(50, item(Material.SPECTRAL_ARROW, "Next page", NamedTextColor.WHITE, List.of(), false));
            actions.put(50, () -> later(() -> category(id, pg + 1)));
        }
        balanceButton(49);
        close(53);
        open();
    }

    private void confirm(EshopModule.Offer o, Runnable back) {
        show(27, "Confirm: " + o.price() + " emeralds");
        ItemStack icon = decorate(o, false);
        inv.setItem(13, icon);
        int bal = EshopModule.balance(player);
        inv.setItem(11, item(Material.LIME_CONCRETE, "Buy for " + o.price() + " emeralds", NamedTextColor.GREEN, List.of(
                line("That is" + blocks(o.price()).replace(" (", " ").replace(")", "") + ".", NamedTextColor.GRAY),
                line("You carry " + bal + "; " + Math.max(0, bal - o.price()) + " left after.", NamedTextColor.GRAY)), true));
        actions.put(11, () -> {
            pay(o);
            later(back);
        });
        inv.setItem(15, item(Material.RED_CONCRETE, "Cancel", NamedTextColor.RED, List.of(line("Nothing is taken.", NamedTextColor.GRAY)), false));
        actions.put(15, () -> later(back));
        open();
    }

    void satchel() {
        long have = mod.satchel(player.getUniqueId());
        show(27, "Emerald Satchel  ·  " + have);
        inv.setItem(4, item(Material.BUNDLE, "Emerald Satchel", EM, List.of(
                line("Holds " + have + " emeralds" + blocks((int) Math.min(Integer.MAX_VALUE, have)) + ".", NamedTextColor.WHITE),
                line("Only emeralds go in. The satchel is bound", NamedTextColor.GRAY),
                line("to you: any of your satchels opens the same", NamedTextColor.GRAY),
                line("purse, and nobody else can open yours.", NamedTextColor.GRAY),
                line("Take emeralds out before you shop.", NamedTextColor.DARK_GRAY)), true));
        inv.setItem(10, item(Material.HOPPER, "Put all emeralds in", EM, List.of(
                line("Every emerald and emerald block", NamedTextColor.GRAY), line("in your inventory goes in.", NamedTextColor.GRAY)), false));
        actions.put(10, () -> {
            boolean ok = mod.deposit(player);
            feedback(ok, ok ? "Into the satchel." : "No emeralds to put in (or the satchel is full).");
            later(this::satchel);
        });
        int[][] takes = {{12, 9}, {13, 81}, {14, 576}};
        for (int[] t : takes) {
            int amt = t[1];
            ItemStack s = item(Material.EMERALD_BLOCK, "Take " + amt + " emeralds", EM,
                    List.of(line("Comes out as" + blocks(amt).replace(" (", " ").replace(")", "") + ".", NamedTextColor.GRAY)), false);
            s.setAmount(Math.max(1, Math.min(64, amt / 9)));
            inv.setItem(t[0], s);
            actions.put(t[0], () -> {
                boolean ok = mod.withdraw(player, amt);
                feedback(ok, ok ? "Taken out." : "Not enough in the satchel, or no room in your inventory.");
                later(this::satchel);
            });
        }
        if (have > 0) {
            int all = (int) Math.min(have, 64L * 9 * 20);
            inv.setItem(16, item(Material.CHEST, "Take " + all + " emeralds", EM, List.of(line("As much as fits, up to 20 stacks of blocks.", NamedTextColor.GRAY)), false));
            actions.put(16, () -> {
                boolean ok = mod.withdraw(player, all);
                feedback(ok, ok ? "Taken out." : "No room for all of it: free some slots or take less.");
                later(this::satchel);
            });
        }
        close(22);
        open();
    }

    // ------------------------------------------------------------------ offers

    private void offer(int slot, EshopModule.Offer o, Runnable redraw) {
        ItemStack icon = decorate(o, true);
        if (icon == null) return;
        inv.setItem(slot, icon);
        actions.put(slot, () -> {
            String why = blocked(o);
            if (why != null) { feedback(false, why); return; }
            if (o.price() > mod.def().settings.confirm_above) later(() -> confirm(o, redraw));
            else {
                pay(o);
                later(redraw);
            }
        });
    }

    /** Why a click cannot buy right now (shown without opening the confirm screen), or null. */
    private String blocked(EshopModule.Offer o) {
        if (mod.left(player.getUniqueId(), o) <= 0) return o.lifetime() ? "You already bought the most allowed." : "Sold out for you today. Back tomorrow.";
        if (mod.owned(player, o.entry())) return "You already own that.";
        int bal = EshopModule.balance(player);
        if (bal < o.price()) return "Not enough emeralds: you carry " + bal + ", it costs " + o.price() + ".";
        return null;
    }

    private void pay(EshopModule.Offer o) {
        EshopModule.Result r = mod.buy(player, o, o.price());
        String msg = switch (r) {
            case OK -> null;
            case OFFLINE -> "You cannot shop right now.";
            case GONE -> "That offer is gone (a new day, or it is unavailable). The shop was refreshed.";
            case PRICE_CHANGED -> "The price changed (a new day started). Nothing was taken; look again.";
            case CAP -> "Sold out for you. Nothing was taken.";
            case OWNED -> "You already own that.";
            case FUNDS -> "Not enough emeralds in your inventory.";
            case CHANGE_ROOM -> "No room for your change: free one inventory slot. Nothing was taken.";
            case NO_ROOM -> "No room and the claim queue is unavailable: free some slots. Nothing was taken.";
            case CHANGED -> "Your inventory changed mid-purchase. Nothing was taken; try again.";
            case RECOVERY -> "Your payment receipt needs recovery. Rejoin before trading; the journal will reconcile it safely.";
            case STORAGE -> "The shop cannot save right now, so it is not selling. Nothing was taken; tell an admin.";
        };
        if (r == EshopModule.Result.OK) {
            player.sendActionBar(Component.text("Bought " + plainName(o) + " for " + o.price() + " emeralds.", EM));
        } else feedback(false, msg);
    }

    private ItemStack decorate(EshopModule.Offer o, boolean forList) {
        EshopDef.Entry e = o.entry();
        ItemStack s = mod.icon(e);
        if (s == null) return null;
        List<Component> lore = s.lore() == null ? new ArrayList<>() : new ArrayList<>(s.lore());
        if (lore.size() > 14) lore = new ArrayList<>(lore.subList(0, 14));
        if (e.item.equals("crate:emerald")) {
            s.editMeta(m -> m.displayName(line(mod.def().crate.name, EM).decorate(TextDecoration.BOLD)));
            lore.add(line("One random prize. The odds:", NamedTextColor.GRAY));
            int total = 0;
            for (EshopDef.Prize z : mod.def().crate.odds) if (z.weight > 0 && mod.forbidden(z.item, false) == null) total += z.weight;
            for (EshopDef.Prize z : mod.def().crate.odds) {
                if (z.weight <= 0 || mod.forbidden(z.item, false) != null) continue;
                List<ItemStack> g = mod.build(z.item, 1);
                String name = g == null || g.isEmpty() ? z.item : plain(g.getFirst());
                lore.add(line(String.format(java.util.Locale.ROOT, " %5.1f%%  %dx %s", z.weight * 100.0 / total, z.amount, name), NamedTextColor.WHITE));
            }
            lore.add(line("No mythics, no exclusives.", NamedTextColor.DARK_GRAY));
        } else if (e.item.startsWith("title:")) {
            s.editMeta(m -> m.displayName(line("Title: Emerald Patron", EM)));
            lore.add(line("A title shown before your name. Pick it in /titles.", NamedTextColor.GRAY));
        } else if (e.item.startsWith("trail:")) {
            s.editMeta(m -> m.displayName(line("Emerald Trail", EM)));
            lore.add(line("Green sparkles follow your steps.", NamedTextColor.GRAY));
            lore.add(line("Turn it on and off with /eshop trail.", NamedTextColor.GRAY));
        }
        lore.add(Component.empty());
        if (e.note != null && !e.note.isEmpty()) lore.add(line(e.note, NamedTextColor.GRAY));
        if (e.amount > 1 && !e.item.equals("crate:emerald")) lore.add(line("Amount: " + e.amount, NamedTextColor.WHITE));
        if (o.deal()) lore.add(line("DAILY DEAL: " + o.price() + " emeralds (was " + e.price + ")", DEAL).decorate(TextDecoration.BOLD));
        else lore.add(line("Price: " + o.price() + " emeralds" + blocks(o.price()), EM));
        int left = mod.left(player.getUniqueId(), o);
        if ("peak".equals(e.category)) lore.add(line("One per day; lifetime limit " + e.lifetime_cap + ". Full price, no daily deals.",NamedTextColor.DARK_GRAY));
        if (o.cap() > 0 || left != Integer.MAX_VALUE) {
            String scope = o.lifetime() ? "per player, ever" : "per day";
            lore.add(line("Limit " + (o.cap() > 0 ? o.cap() : left) + " " + scope + " · " + (left == Integer.MAX_VALUE ? "no limit" : left + " left"),
                    left > 0 ? NamedTextColor.GRAY : NamedTextColor.RED));
        }
        if (forList) {
            String why = blocked(o);
            if (why != null) lore.add(line(why, NamedTextColor.RED));
            else lore.add(line(o.price() > mod.def().settings.confirm_above ? "Click, then confirm" : "Click to buy", GOLD));
        }
        s.lore(lore);
        if (o.deal()) s.editMeta(m -> m.setEnchantmentGlintOverride(true));
        return s;
    }

    private String plainName(EshopModule.Offer o) {
        if (o.entry().item.equals("crate:emerald")) return mod.def().crate.name;
        if (o.entry().item.startsWith("title:")) return "the Emerald Patron title";
        if (o.entry().item.startsWith("trail:")) return "the Emerald Trail";
        ItemStack s = mod.icon(o.entry());
        return (o.entry().amount > 1 ? o.entry().amount + "x " : "") + (s == null ? o.key() : plain(s));
    }

    private static String plain(ItemStack s) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(s.effectiveName());
    }

    // ------------------------------------------------------------------ bits

    private void balanceButton(int slot) {
        int bal = EshopModule.balance(player);
        inv.setItem(slot, item(Material.EMERALD, "You carry " + bal + " emeralds", EM, List.of(
                line(blocks(bal).isEmpty() ? "Loose emeralds only." : "That is" + blocks(bal).replace(" (", " ").replace(")", "") + ".", NamedTextColor.GRAY),
                line("Satchel (not spendable here): " + mod.satchel(player.getUniqueId()), NamedTextColor.DARK_GRAY)), false));
    }

    private void close(int slot) {
        inv.setItem(slot, item(Material.BARRIER, "Close", NamedTextColor.RED, List.of(), false));
        actions.put(slot, () -> later(player::closeInventory));
    }

    private void feedback(boolean ok, String msg) {
        if (msg != null) player.sendMessage(Component.text(msg, ok ? EM : TextColor.color(0xFF5A4D)));
        player.playSound(player.getLocation(), ok ? Sound.ENTITY_VILLAGER_YES : Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
    }

    /** " (12 blocks + 3)" for amounts of a block or more. */
    static String blocks(int emeralds) {
        if (emeralds < 9) return "";
        int b = emeralds / 9, r = emeralds % 9;
        return " (" + b + (b == 1 ? " block" : " blocks") + (r > 0 ? " + " + r : "") + ")";
    }

    private static TextColor color(String hex) {
        TextColor c = hex == null ? null : TextColor.fromHexString(hex);
        return c == null ? EM : c;
    }

    private static ItemStack pane(Material m) {
        ItemStack s = ItemStack.of(m);
        s.editMeta(meta -> meta.setHideTooltip(true));
        return s;
    }

    static Component line(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack item(Material m, String name, TextColor c, List<Component> lore, boolean glint) {
        ItemStack s = ItemStack.of(m);
        s.editMeta(meta -> {
            meta.displayName(line(name, c));
            meta.lore(lore);
            if (glint) meta.setEnchantmentGlintOverride(true);
        });
        return s;
    }
}
