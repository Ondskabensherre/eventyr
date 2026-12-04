package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** Paying at the anvil: plain emeralds (emerald blocks count as 9, change is given back) and Eventyr materials. */
final class Wallet {
    private Wallet() {}

    /** Reforge price by rarity: emeralds plus a few of an ore material. */
    record Cost(int emeralds, String material, int amount) {}

    static Cost cost(String rarity) {
        return switch (rarity == null ? "" : rarity) {
            case "uncommon" -> new Cost(6, "raw_magnetite", 3);
            case "rare" -> new Cost(10, "blood_ruby", 2);
            case "epic" -> new Cost(16, "blood_ruby", 3);
            case "legendary", "boss" -> new Cost(24, "astral_dust", 2);
            default -> new Cost(4, "raw_magnetite", 2);
        };
    }

    static String materialName(String id) {
        MaterialDef m = Eventyr.get().content().materials.get(id);
        return m == null ? id.replace('_', ' ') : m.name;
    }

    private static boolean plain(ItemStack s, Material m) {
        return s != null && s.getType() == m && !ItemModule.isCustom(s);
    }

    static int emeralds(Player p) {
        int n = 0;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (plain(s, Material.EMERALD)) n += s.getAmount();
            else if (plain(s, Material.EMERALD_BLOCK)) n += 9 * s.getAmount();
        }
        return n;
    }

    /** Takes {@code n} emeralds (loose ones first, then blocks with change back); false and nothing taken if short. */
    static boolean payEmeralds(Player p, int n) {
        if (n <= 0) return true;
        if (emeralds(p) < n) return false;
        int left = take(p, Material.EMERALD, n);
        if (left > 0) {
            int blocks = (left + 8) / 9;
            take(p, Material.EMERALD_BLOCK, blocks);
            int change = blocks * 9 - left;
            if (change > 0) give(p, new ItemStack(Material.EMERALD, change));
        }
        return true;
    }

    private static int take(Player p, Material m, int n) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 36 && n > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!plain(s, m)) continue;
            int t = Math.min(n, s.getAmount());
            s.setAmount(s.getAmount() - t);
            inv.setItem(i, s.getAmount() <= 0 ? null : s);
            n -= t;
        }
        return n;
    }

    static int count(Player p, String eventyrId) {
        int n = 0;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s != null && eventyrId.equals(ItemModule.idOf(s))) n += s.getAmount();
        }
        return n;
    }

    /** Removes {@code n} of an Eventyr item/material; false and nothing taken if short. */
    static boolean takeItem(Player p, String eventyrId, int n) {
        if (count(p, eventyrId) < n) return false;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 36 && n > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (s == null || !eventyrId.equals(ItemModule.idOf(s))) continue;
            int t = Math.min(n, s.getAmount());
            s.setAmount(s.getAmount() - t);
            inv.setItem(i, s.getAmount() <= 0 ? null : s);
            n -= t;
        }
        return true;
    }

    static void give(Player p, ItemStack s) {
        if (s == null || s.isEmpty()) return;
        p.getInventory().addItem(s).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
    }
}
