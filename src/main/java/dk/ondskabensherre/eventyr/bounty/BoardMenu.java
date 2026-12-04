package dk.ondskabensherre.eventyr.bounty;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.bounty.BountyState.Bounty;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The board screen: the day's three bounties in the middle row, the weekly big bounty under them, reputation and a
 * link to /titles at the bottom. Progress bars live in the item lore. Click a finished bounty to turn it in (only at a
 * board, not through /bounties); shift-click an unfinished daily to swap it (once a day).
 */
final class BoardMenu implements InventoryHolder {

    static final int[] DAILY_SLOTS = {11, 13, 15};
    static final int WEEKLY_SLOT = 31;
    static final int REP_SLOT = 39;
    static final int TITLES_SLOT = 41;
    static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor WEEKLY = TextColor.color(0xFF9A3C);

    private final BountyModule module;
    final Player player;
    /** Opened at a board (turn-ins allowed) rather than with /bounties. */
    final boolean atBoard;
    private Inventory inv;

    BoardMenu(BountyModule module, Player player, boolean atBoard) {
        this.module = module;
        this.player = player;
        this.atBoard = atBoard;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    void open() {
        BountyState s = module.state(player);
        String region = s == null ? "" : " · " + BountyModule.pretty(s.region);
        inv = Bukkit.createInventory(this, 45, Component.text("Bounty Board" + region));
        draw(s);
        player.openInventory(inv);
    }

    void draw(BountyState s) {
        inv.clear();
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, null, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);
        BountyConfig cfg = module.cfg();
        List<Component> head = new ArrayList<>();
        head.add(line("New bounties in " + BountyModule.duration(module.untilDaily()) + ".", NamedTextColor.GRAY));
        head.add(line("New big bounty in " + BountyModule.duration(module.untilWeekly()) + ".", NamedTextColor.GRAY));
        head.add(Component.empty());
        head.add(line("Each day you get " + cfg.settings.daily_count + " bounties of your own,", NamedTextColor.GRAY));
        head.add(line("drawn for the land around the board.", NamedTextColor.GRAY));
        head.add(line("The big bounty is the same for everyone.", NamedTextColor.GRAY));
        head.add(line("Finish all of today's for a bonus!", NamedTextColor.YELLOW));
        if (!atBoard) head.add(line("Turn bounties in at any Bounty Board.", NamedTextColor.AQUA));
        inv.setItem(4, item(Material.OAK_SIGN, "bounty_board", "Bounty Board", GOLD, head));
        BossBounties hunts = BossBounties.get();
        if (hunts != null) inv.setItem(22, item(Material.SUNFLOWER, null, "Daily boss bounties", GOLD, hunts.lines(player)));
        var challenges = dk.ondskabensherre.eventyr.weekly.WeeklyModule.get();
        if (challenges != null) inv.setItem(24, item(Material.CLOCK, null, "Six weekly challenges", GOLD, challenges.lines(player)));
        if (s == null) return;
        for (int i = 0; i < DAILY_SLOTS.length; i++) {
            inv.setItem(DAILY_SLOTS[i], i < s.daily.size() ? icon(s.daily.get(i), false, s) : null);
        }
        if (s.weekly != null) inv.setItem(WEEKLY_SLOT, icon(s.weekly, true, s));
        int rep = BountyModule.rep(player);
        BountyConfig.Rank rank = module.rank(rep), next = module.nextRank(rep);
        List<Component> rl = new ArrayList<>();
        rl.add(line("Reputation: " + rep, NamedTextColor.WHITE));
        rl.add(line("Bounties turned in: " + BountyModule.num(player, "bounty_done"), NamedTextColor.GRAY));
        if (next != null) {
            rl.add(Component.empty());
            rl.add(bar(rep - (rank == null ? 0 : rank.rep), next.rep - (rank == null ? 0 : rank.rep)));
            rl.add(line("Next rank: " + next.name + " at " + next.rep, NamedTextColor.GRAY));
            rl.add(line("(each rank is also a title)", NamedTextColor.DARK_GRAY));
        }
        inv.setItem(REP_SLOT, item(Material.EMERALD, "bounty_rep", "Rank: " + (rank == null ? "Newcomer" : rank.name), GOLD, rl));
        inv.setItem(TITLES_SLOT, item(Material.NAME_TAG, null, "Your titles", TextColor.color(0x7FE3FF),
                List.of(line("Pick the title shown before your name.", NamedTextColor.GRAY), line("Click to open.", NamedTextColor.YELLOW))));
    }

    private ItemStack icon(Bounty b, boolean weekly, BountyState s) {
        BountyConfig cfg = module.cfg();
        List<Component> lore = new ArrayList<>();
        if (weekly) lore.add(line("Weekly big bounty · same for everyone", WEEKLY));
        lore.add(bar(b.have, b.need));
        lore.add(Component.empty());
        lore.add(line("Reward: " + module.rewardText(b, weekly), NamedTextColor.GREEN));
        lore.add(Component.empty());
        if (b.claimed) lore.add(line("Turned in. Well done!", NamedTextColor.DARK_GREEN));
        else if (b.done()) lore.add(line(atBoard ? "Click to turn it in!" : "Done! Turn it in at a Bounty Board.", NamedTextColor.YELLOW));
        else {
            lore.add(line(hint(b), NamedTextColor.GRAY));
            if (!weekly) {
                int left = cfg.settings.rerolls_per_day - s.rerolls;
                if (left > 0) lore.add(line("Shift-click to swap it for another (" + left + " left today).", NamedTextColor.DARK_GRAY));
            }
        }
        String model = b.claimed ? "bounty_done" : weekly ? "bounty_weekly" : "bounty_" + b.type;
        TextColor color = b.claimed ? NamedTextColor.DARK_GREEN : b.done() ? NamedTextColor.GREEN : weekly ? WEEKLY : NamedTextColor.WHITE;
        ItemStack it = item(b.claimed ? Material.LIME_DYE : fallback(b.type, weekly), model, b.label, color, lore);
        if (b.done() && !b.claimed) it.editMeta(m -> m.setEnchantmentGlintOverride(true));
        return it;
    }

    private static String hint(Bounty b) {
        return switch (b.type) {
            case "kill" -> "Teammates close by share the kill.";
            case "fish" -> b.target.startsWith("rarity:") ? "Any rare, legendary or rarer fish counts." : "Use the fishing rod minigame.";
            case "mine" -> "Mine it yourself; silk touch does not count.";
            case "cook" -> "Any meal in a cooking pot counts.";
            case "explore" -> "Walk into a ruin, camp or other place.";
            case "boss" -> "Anyone near the boss when it falls counts.";
            default -> "";
        };
    }

    private static Material fallback(String type, boolean weekly) {
        if (weekly) return Material.NETHER_STAR;
        return switch (type) {
            case "kill" -> Material.BONE;
            case "fish" -> Material.COD;
            case "mine" -> Material.RAW_IRON;
            case "cook" -> Material.BOWL;
            case "explore" -> Material.COMPASS;
            case "boss" -> Material.WITHER_SKELETON_SKULL;
            default -> Material.PAPER;
        };
    }

    /** {@code ■■■■■□□□□□ 3/6} */
    static Component bar(int have, int need) {
        int n = 10, full = need <= 0 ? n : (int) Math.round(Math.min(1.0, have / (double) need) * n);
        return Component.text("■".repeat(full), NamedTextColor.GREEN)
                .append(Component.text("■".repeat(n - full), NamedTextColor.DARK_GRAY))
                .append(Component.text("  " + Math.min(have, need) + "/" + need, NamedTextColor.WHITE))
                .decoration(TextDecoration.ITALIC, false);
    }

    static Component line(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack item(Material mat, String model, String name, TextColor c, List<Component> lore) {
        boolean custom = model != null && module.cfg().settings.custom_icons;
        ItemStack s = ItemStack.of(custom ? Material.PAPER : mat);
        s.editMeta(m -> {
            m.displayName(line(name, c));
            m.lore(lore);
        });
        if (custom) s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, model));
        return s;
    }

    void click(InventoryClickEvent e) {
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot == 24) {
            player.closeInventory();
            var challenges = dk.ondskabensherre.eventyr.weekly.WeeklyModule.get();
            if (challenges != null) challenges.show(player);
            return;
        }
        if (slot == TITLES_SLOT) {
            player.closeInventory();
            dk.ondskabensherre.eventyr.title.TitleModule.open(player);
            return;
        }
        boolean shift = e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT;
        for (int i = 0; i < DAILY_SLOTS.length; i++) {
            if (slot != DAILY_SLOTS[i]) continue;
            if (shift) module.reroll(player, i);
            else module.claim(this, i);
        }
        if (slot == WEEKLY_SLOT && !shift) module.claim(this, -1);
        if (player.getOpenInventory().getTopInventory() == inv) draw(module.state(player));
    }
}
