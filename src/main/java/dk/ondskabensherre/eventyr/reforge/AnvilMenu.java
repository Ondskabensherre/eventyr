package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Reforge Anvil menu (one per open view). Two tabs: Reforge (pay, watch the prefix reel spin, get a new prefix)
 * and Gem sockets (set gems, take them out, fuse three into a better grade). The item on the anvil lives only in
 * {@link #item}; the slot shows a copy, every click is cancelled, and the item goes back to the player on close.
 */
final class AnvilMenu implements InventoryHolder {

    static final int SIZE = 54;
    static final int TAB_REFORGE = 2, TAB_GEMS = 6, CURRENT = 13, ITEM = 22, POINTER = 31, INFO = 45, BUTTON = 49, CLOSE = 53;
    static final int[] REEL = {37, 38, 39, 40, 41, 42, 43};
    static final int[] FUSE_COST = {2, 5};
    private static final TextColor[] Q_COLOR = {NamedTextColor.WHITE, TextColor.color(0xD8D8D8), TextColor.color(0x7FD4FF), TextColor.color(0xFFC94A)};
    private static final Material[] Q_ICON = {Material.PAPER, Material.PAPER, Material.NAME_TAG, Material.NETHER_STAR};
    private static final TextColor GOLD = TextColor.color(0xFFD34D);

    final UUID owner;
    /** The anvil block (centre, top face) for effects; null when opened by command. */
    final Location at;
    Inventory inv;
    ItemStack item;
    boolean gemsTab;

    // spin state
    private BukkitTask task;
    private Prefix[] strip;
    private int step, wait;
    private Prefix result;
    private ItemStack shown;

    AnvilMenu(UUID owner, Location at) {
        this.owner = owner;
        this.at = at;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    void open(Player p) {
        inv = Bukkit.createInventory(this, SIZE, Component.text("⚒ Reforge Anvil"));
        draw();
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 0.6f, 1.2f);
    }

    boolean spinning() {
        return task != null;
    }

    // ------------------------------------------------------------------ drawing

    private static ItemStack icon(Material m, Component name, List<Component> lore, boolean glint) {
        ItemStack s = new ItemStack(m);
        s.editMeta(meta -> {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (Component c : lore) l.add(c.decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
        });
        if (glint) s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    private static Component grey(String s) {
        return Component.text(s, NamedTextColor.GRAY);
    }

    private static ItemStack pane(Material m) {
        return icon(m, Component.text(" "), List.of(), false);
    }

    void draw() {
        if (inv == null) return;
        ItemStack dark = pane(Material.BLACK_STAINED_GLASS_PANE);
        ItemStack trim = pane(gemsTab ? Material.PURPLE_STAINED_GLASS_PANE : Material.ORANGE_STAINED_GLASS_PANE);
        for (int i = 0; i < SIZE; i++) inv.setItem(i, i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8 ? trim : dark);
        inv.setItem(TAB_REFORGE, icon(Material.ANVIL, Component.text("Reforge", gemsTab ? NamedTextColor.GRAY : GOLD),
                List.of(grey("Roll a new prefix for your gear."), grey("Better rarity, better odds.")), !gemsTab));
        inv.setItem(TAB_GEMS, icon(Material.AMETHYST_CLUSTER, Component.text("Gem sockets", gemsTab ? GOLD : NamedTextColor.GRAY),
                List.of(grey("Set gems into your gear,"), grey("take them out or fuse them.")), gemsTab));
        inv.setItem(CLOSE, icon(Material.BARRIER, Component.text("Close", NamedTextColor.RED), List.of(grey("Your item goes back to you.")), false));
        ItemStack show = spinning() && shown != null ? shown : item;
        inv.setItem(ITEM, show != null ? show.clone() : icon(Material.LIGHT_GRAY_STAINED_GLASS_PANE, Component.text("Put an item here", NamedTextColor.WHITE),
                List.of(grey("Click a weapon, tool or armor piece"), grey("in your inventory to place it."), Component.empty(),
                        grey("Click the item again to take it back."), grey("Tools and rods: click an upgrade item"), grey("to install its next level (T1 / T4 / T7).")), false));
        if (gemsTab) drawGems();
        else drawReforge();
    }

    private void drawReforge() {
        ItemDef d = ItemModule.defOf(item);
        Category c = Category.of(d);
        inv.setItem(POINTER, icon(Material.YELLOW_STAINED_GLASS_PANE, Component.text("▼", GOLD), List.of(), false));
        Prefix cur = Upgrades.prefix(item);
        if (item == null) inv.setItem(CURRENT, icon(Material.PAPER, Component.text("No item", NamedTextColor.GRAY), List.of(), false));
        else if (cur == null) inv.setItem(CURRENT, icon(Material.PAPER, Component.text("No reforge yet", NamedTextColor.WHITE),
                List.of(grey("Reforge it to roll a prefix.")), false));
        else inv.setItem(CURRENT, icon(Material.NAME_TAG, Component.text("Now: " + cur.name(), Q_COLOR[cur.quality()]),
                List.of(Component.text(cur.summary(), GOLD), grey(Prefix.QUALITY[cur.quality()] + " prefix")), true));
        if (spinning()) {
            drawReel();
        } else if (c != null) {
            List<Prefix> pool = Prefix.pool(c);
            pool.sort(Comparator.comparingInt(Prefix::quality));
            for (int i = 0; i < REEL.length; i++) inv.setItem(REEL[i], i < pool.size() ? cell(pool.get(i), false) : pane(Material.GRAY_STAINED_GLASS_PANE));
        }
        if (c != null) {
            List<Component> odds = new ArrayList<>();
            String ex = cur == null ? null : cur.id();
            for (Prefix p : Prefix.pool(c)) {
                double ch = Prefix.chance(p, d.rarity, ex);
                odds.add(Component.text(p.name() + " ", Q_COLOR[p.quality()])
                        .append(Component.text(p.summary() + (p.id().equals(ex) ? " · current" : " · " + Math.round(ch * 100) + "%"), NamedTextColor.GRAY)));
            }
            odds.add(Component.empty());
            odds.add(grey("Odds for a " + ItemModule.cap(d.rarity) + " " + c.label + "."));
            odds.add(grey("A re-roll never gives the prefix you have."));
            inv.setItem(INFO, icon(Material.BOOK, Component.text("Possible prefixes", GOLD), odds, false));
        } else {
            inv.setItem(INFO, icon(Material.BOOK, Component.text("Reforging", GOLD), List.of(
                    grey("Put a weapon, tool or armor piece"), grey("on the anvil and pay to roll a prefix:"),
                    grey("a new name and a small bonus."), grey("Re-rolling replaces the old prefix.")), false));
        }
        if (spinning()) {
            inv.setItem(BUTTON, icon(Material.GRAY_DYE, Component.text("Reforging...", NamedTextColor.GRAY), List.of(), false));
        } else if (d != null && !Upgrades.reforgeable(d)) {
            inv.setItem(BUTTON, icon(Material.BARRIER, Component.text("Cannot be reforged", NamedTextColor.RED),
                    List.of(grey(ItemModule.cap(d.rarity) + " items keep their true form."), grey("They can still hold gems.")), false));
        } else if (d != null) {
            Wallet.Cost cost = Wallet.cost(d.rarity);
            String mat = Wallet.materialName(cost.material());
            inv.setItem(BUTTON, icon(Material.SMITHING_TABLE, Component.text("Reforge!", GOLD), List.of(
                    Component.text("Cost: " + cost.emeralds() + " emeralds + " + cost.amount() + " " + mat, NamedTextColor.GREEN),
                    grey("Rolls a new prefix and replaces the old one."), Component.empty(),
                    grey("Prefixes: name + a small bonus."), grey("Higher rarity rolls better prefixes.")), true));
        } else {
            inv.setItem(BUTTON, icon(Material.SMITHING_TABLE, Component.text("Reforge!", NamedTextColor.GRAY), List.of(grey("Put an item on the anvil first.")), false));
        }
    }

    private static ItemStack cell(Prefix p, boolean center) {
        return icon(Q_ICON[p.quality()], Component.text(p.name(), Q_COLOR[p.quality()]).decoration(TextDecoration.BOLD, center),
                List.of(Component.text(p.summary(), NamedTextColor.GRAY), Component.text(Prefix.QUALITY[p.quality()], Q_COLOR[p.quality()])),
                center || p.quality() == 3);
    }

    private void drawReel() {
        for (int i = 0; i < REEL.length; i++) {
            Prefix p = strip[Math.min(strip.length - 1, step + i)];
            inv.setItem(REEL[i], cell(p, i == 3));
        }
    }

    private void drawGems() {
        ItemDef d = ItemModule.defOf(item);
        Category c = Category.of(d);
        Gem.Socketed[] gems = item == null ? new Gem.Socketed[0] : Upgrades.gems(item);
        int n = gems.length;
        int used = 0;
        for (Gem.Socketed g : gems) if (g != null) used++;
        inv.setItem(CURRENT, icon(Material.AMETHYST_SHARD, Component.text(item == null ? "Sockets" : "Sockets: " + used + " of " + n + " used", GOLD),
                List.of(grey("Common: 0 · Uncommon, Rare: 1"), grey("Epic, Legendary, Boss: 2 · Mythic: 3"),
                        grey("One gem of each kind per item.")), false));
        int[] slots = socketSlots(n);
        if (item != null && n == 0) {
            inv.setItem(40, icon(Material.BLACK_STAINED_GLASS_PANE, Component.text("No sockets", NamedTextColor.GRAY),
                    List.of(grey("Common items have no sockets.")), false));
        }
        for (int i = 0; i < slots.length; i++) {
            Gem.Socketed g = gems[i];
            if (g == null) {
                inv.setItem(slots[i], icon(Material.LIGHT_GRAY_STAINED_GLASS_PANE, Component.text("◇ Empty socket", NamedTextColor.WHITE),
                        List.of(grey("Left-click a gem in your inventory"), grey("to set it here.")), false));
                continue;
            }
            ItemStack s = gemItem(g);
            Stat st = g.gem().statFor(c);
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(st == null ? "No effect on this item" : st.text(g.gem().value(c, g.grade())), g.gem().color));
            lore.add(Component.empty());
            lore.add(Component.text("Click to take it out: " + Gem.REMOVE_COST[g.grade()] + " emeralds", NamedTextColor.YELLOW));
            if (g.grade() == 0) lore.add(Component.text("Chipped gems may shatter (" + Math.round(Gem.SHATTER * 100) + "%).", NamedTextColor.RED));
            s.editMeta(meta -> {
                List<Component> l = new ArrayList<>();
                for (Component x : lore) l.add(x.decoration(TextDecoration.ITALIC, false));
                meta.lore(l);
            });
            inv.setItem(slots[i], s);
        }
        List<Component> guide = new ArrayList<>();
        for (Gem g : Gem.values()) {
            guide.add(Component.text("◆ " + g.name, g.color));
            guide.add(grey("  Weapon: " + statLine(g, Category.MELEE) + " · Armor: " + statLine(g, Category.ARMOR)
                    + (g.statFor(Category.TOOL) != null ? " · Tool: " + statLine(g, Category.TOOL) : "")));
        }
        guide.add(Component.empty());
        guide.add(grey("Shown for flawless gems. Chipped and clear give less."));
        inv.setItem(INFO, icon(Material.KNOWLEDGE_BOOK, Component.text("Gem guide", GOLD), guide, false));
        inv.setItem(BUTTON, icon(Material.AMETHYST_CLUSTER, Component.text("How gems work", GOLD), List.of(
                grey("Left-click a gem in your inventory: set it."),
                grey("Right-click a gem: fuse 3 into 1 better gem"),
                grey("  (chipped -> clear: " + FUSE_COST[0] + " emeralds, clear -> flawless: " + FUSE_COST[1] + ")."),
                grey("Click a gem in a socket: take it out."),
                Component.empty(),
                grey("Gems drop from custom ores, bosses and"), grey("sunken treasure.")), false));
    }

    private static String statLine(Gem g, Category c) {
        Stat st = g.statFor(c);
        return st == null ? "-" : st.text(g.value(c, 2));
    }

    static int[] socketSlots(int n) {
        if (n <= 0) return new int[0];
        if (n <= 3) {
            int[] s = new int[n];
            for (int i = 0; i < n; i++) s[i] = 40 - (n - 1) + i * 2;
            return s;
        }
        int[] s = new int[Math.min(7, n)];
        for (int i = 0; i < s.length; i++) s[i] = 40 - (s.length - 1) / 2 + i;
        return s;
    }

    static ItemStack gemItem(Gem.Socketed g) {
        ItemStack s = ItemModule.get().create(g.id(), 1);
        if (s != null) return s;
        return icon(Material.AMETHYST_SHARD, Component.text(g.gem().fullName(g.grade()), g.gem().color), List.of(), false);
    }

    // ------------------------------------------------------------------ clicks

    void click(InventoryClickEvent e, Player p) {
        if (spinning()) return;
        int raw = e.getRawSlot();
        if (raw >= SIZE) {
            if (e.getClickedInventory() == null) return;
            ItemStack cur = e.getCurrentItem();
            if (cur == null || cur.isEmpty()) return;
            fromInventory(p, cur, e.getSlot(), e.isRightClick());
            return;
        }
        if (raw == TAB_REFORGE || raw == TAB_GEMS) {
            gemsTab = raw == TAB_GEMS;
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
            draw();
        } else if (raw == ITEM) {
            if (item == null) return;
            Wallet.give(p, item);
            item = null;
            p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 0.7f, 1.0f);
            draw();
        } else if (raw == CLOSE) {
            p.closeInventory();
        } else if (raw == BUTTON && !gemsTab) {
            reforge(p);
        } else if (gemsTab && item != null) {
            int[] slots = socketSlots(Upgrades.gems(item).length);
            for (int i = 0; i < slots.length; i++) if (slots[i] == raw) { takeOut(p, i); return; }
        }
    }

    private void fromInventory(Player p, ItemStack cur, int slot, boolean right) {
        ToolUpgrades.Upgrade upgrade = ToolUpgrades.parse(ItemModule.idOf(cur));
        if (upgrade != null) {
            String reason = ToolUpgrades.rejection(item, upgrade);
            if (reason != null) { fail(p, reason); return; }
            ToolUpgrades.install(item, upgrade);
            cur.setAmount(cur.getAmount() - 1);
            p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, .7f, 1.3f);
            draw();
            return;
        }
        Gem.Socketed g = Gem.ofMaterial(ItemModule.idOf(cur));
        if (g != null) {
            if (!gemsTab) gemsTab = true;
            if (right) fuse(p, g);
            else setGem(p, cur, slot, g);
            draw();
            return;
        }
        ItemDef d = ItemModule.defOf(cur);
        if (Category.of(d) == null && !ToolUpgrades.rod(cur)) {
            p.sendActionBar(Component.text("Only weapons, tools and armor fit on the anvil.", NamedTextColor.RED));
            return;
        }
        ItemStack old = item;
        item = cur.clone();
        p.getInventory().setItem(slot, old);
        Upgrades.decorate(item);
        ToolUpgrades.decorate(item);
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 0.7f, 1.1f);
        draw();
    }

    private void fail(Player p, String msg) {
        p.sendActionBar(Component.text(msg, NamedTextColor.RED));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
    }

    // ------------------------------------------------------------------ reforge + spin

    private void reforge(Player p) {
        if (item == null) { fail(p, "Put a weapon, tool or armor piece on the anvil first."); return; }
        ItemDef d = ItemModule.defOf(item);
        Category c = Category.of(d);
        if (c == null) return;
        if (!Upgrades.reforgeable(d)) { fail(p, ItemModule.cap(d.rarity) + " items cannot be reforged."); return; }
        Wallet.Cost cost = Wallet.cost(d.rarity);
        String mat = Wallet.materialName(cost.material());
        if (Wallet.emeralds(p) < cost.emeralds() || Wallet.count(p, cost.material()) < cost.amount()) {
            fail(p, "You need " + cost.emeralds() + " emeralds and " + cost.amount() + " " + mat + ".");
            return;
        }
        Wallet.payEmeralds(p, cost.emeralds());
        Wallet.takeItem(p, cost.material(), cost.amount());
        Prefix old = Upgrades.prefix(item);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        result = Prefix.roll(c, d.rarity, old == null ? null : old.id(), r);
        if (result == null) return;
        shown = item.clone();
        Upgrades.setPrefix(item, result);
        Upgrades.decorate(item);
        int shifts = 24;
        strip = new Prefix[shifts + REEL.length];
        for (int i = 0; i < strip.length; i++) strip[i] = Prefix.roll(c, d.rarity, null, r);
        strip[shifts + 3] = result;
        step = 0;
        wait = 0;
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.2f);
        sparks(Particle.LAVA, 4);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.reforge.AnvilMenu").runTaskTimer(Eventyr.get(), () -> tick(p, shifts), 1L, 1L);
        draw();
    }

    /** Reel timing: fast at first, then each shift waits a little longer, like a wheel running down. */
    private static int delay(int step) {
        return step < 10 ? 1 : step < 16 ? 2 : step < 20 ? 3 : step < 22 ? 4 : 6;
    }

    private void tick(Player p, int shifts) {
        if (!p.isOnline() || p.getOpenInventory().getTopInventory().getHolder(false) != this) {
            finish(p, false);
            return;
        }
        if (++wait < delay(step)) return;
        wait = 0;
        step++;
        drawReel();
        float pitch = (float) Math.min(2.0, 0.7 + step * 0.05);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, pitch);
        if (step % 4 == 0) {
            p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.18f, 1.6f + step * 0.015f);
            sparks(Particle.ELECTRIC_SPARK, 4);
        }
        if (step >= shifts) finish(p, true);
    }

    /** Ends the spin: shows the result (or, if the menu was closed, just tells it). The prefix is already on the item. */
    private void finish(Player p, boolean show) {
        if (task != null) task.cancel();
        task = null;
        shown = null;
        Prefix res = result;
        result = null;
        if (res == null) return;
        ItemDef d = ItemModule.defOf(item);
        String base = d == null ? "item" : d.name;
        p.sendMessage(Component.text("⚒ ", GOLD).append(Component.text("Your " + base + " is now ", NamedTextColor.GRAY))
                .append(Component.text(res.name() + " " + base, Q_COLOR[res.quality()]))
                .append(Component.text(": " + res.summary() + " (" + Prefix.QUALITY[res.quality()] + ")", NamedTextColor.GRAY)));
        switch (res.quality()) {
            case 3 -> {
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.3f);
                sparks(Particle.TOTEM_OF_UNDYING, 40);
                sparks(Particle.FIREWORK, 16);
            }
            case 2 -> {
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                sparks(Particle.HAPPY_VILLAGER, 14);
                sparks(Particle.WAX_ON, 10);
            }
            default -> {
                p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 0.8f, 1.0f);
                sparks(Particle.WAX_OFF, 8);
            }
        }
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.35f, 1.5f);
        if (show && p.getOpenInventory().getTopInventory().getHolder(false) == this) {
            draw();
            for (int i = 0; i < REEL.length; i++) if (i != 3) inv.setItem(REEL[i], pane(Material.GRAY_STAINED_GLASS_PANE));
            inv.setItem(REEL[3], cell(res, true));
        }
    }

    private void sparks(Particle type, int count) {
        if (at == null || at.getWorld() == null) return;
        at.getWorld().spawnParticle(type, at.clone().add(0, 0.9, 0), count, 0.3, 0.25, 0.3, type == Particle.TOTEM_OF_UNDYING ? 0.35 : 0.05);
    }

    // ------------------------------------------------------------------ gems

    private void setGem(Player p, ItemStack cur, int slot, Gem.Socketed g) {
        if (item == null) { fail(p, "Put a weapon, tool or armor piece on the anvil first."); return; }
        Category c = Category.of(ItemModule.defOf(item));
        if (g.gem().statFor(c) == null) { fail(p, "A " + g.gem().name + " does nothing on a " + (c == null ? "item" : c.label) + "."); return; }
        Gem.Socketed[] gems = Upgrades.gems(item);
        if (gems.length == 0) { fail(p, "This item has no sockets."); return; }
        if (Upgrades.hasKind(gems, g.gem())) { fail(p, "It already holds a " + g.gem().name + ". One of each kind per item."); return; }
        int free = -1;
        for (int i = 0; i < gems.length; i++) if (gems[i] == null) { free = i; break; }
        if (free < 0) { fail(p, "No free socket. Click a socketed gem to take it out."); return; }
        cur.setAmount(cur.getAmount() - 1);
        p.getInventory().setItem(slot, cur.getAmount() <= 0 ? null : cur);
        gems[free] = g;
        Upgrades.setGems(item, gems);
        Upgrades.decorate(item);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f + g.grade() * 0.2f);
        p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 0.5f, 1.5f);
        sparks(Particle.WAX_ON, 8 + 4 * g.grade());
        p.sendActionBar(Component.text("◆ " + g.gem().fullName(g.grade()) + " set: " + g.gem().statFor(c).text(g.gem().value(c, g.grade())), g.gem().color));
    }

    private void takeOut(Player p, int index) {
        Gem.Socketed[] gems = Upgrades.gems(item);
        if (index >= gems.length || gems[index] == null) return;
        Gem.Socketed g = gems[index];
        int cost = Gem.REMOVE_COST[g.grade()];
        if (!Wallet.payEmeralds(p, cost)) { fail(p, "Taking it out costs " + cost + " emeralds."); return; }
        gems[index] = null;
        Upgrades.setGems(item, gems);
        Upgrades.decorate(item);
        if (g.grade() == 0 && ThreadLocalRandom.current().nextDouble() < Gem.SHATTER) {
            p.playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.8f, 1.3f);
            sparks(Particle.CRIT, 12);
            p.sendActionBar(Component.text("The " + g.gem().fullName(0) + " shattered.", NamedTextColor.RED));
        } else {
            Wallet.give(p, gemItem(g));
            p.playSound(p.getLocation(), Sound.BLOCK_GRINDSTONE_USE, 0.6f, 1.4f);
            p.sendActionBar(Component.text(g.gem().fullName(g.grade()) + " taken out.", g.gem().color));
        }
        draw();
    }

    private void fuse(Player p, Gem.Socketed g) {
        if (g.gem().rngOnly()) { fail(p, "Zircon and Aquamarine grades are found in the world; they cannot be fused."); return; }
        if (g.grade() >= 2) { fail(p, "Flawless is the best a gem can be."); return; }
        int cost = FUSE_COST[g.grade()];
        if (Wallet.count(p, g.id()) < 3) { fail(p, "Fusing needs 3 " + g.gem().fullName(g.grade()) + "s."); return; }
        if (Wallet.emeralds(p) < cost) { fail(p, "Fusing costs " + cost + " emeralds."); return; }
        Wallet.payEmeralds(p, cost);
        Wallet.takeItem(p, g.id(), 3);
        Gem.Socketed up = new Gem.Socketed(g.gem(), g.grade() + 1);
        Wallet.give(p, gemItem(up));
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.0f);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.8f);
        sparks(Particle.END_ROD, 12);
        p.sendActionBar(Component.text("◆ Fused into a " + up.gem().fullName(up.grade()) + "!", up.gem().color));
    }

    // ------------------------------------------------------------------ closing

    /** Stops the spin and hands the item back (safe to call twice). */
    void giveBack(Player p) {
        if (spinning() || result != null) finish(p, false);
        if (item == null) return;
        ItemStack s = item;
        item = null;
        Wallet.give(p, s);
    }

    /** Stops the spin and takes the item off the anvil without handing it over (the caller places it). */
    ItemStack takeItem(Player p) {
        if (spinning() || result != null) finish(p, false);
        ItemStack s = item;
        item = null;
        return s;
    }
}
