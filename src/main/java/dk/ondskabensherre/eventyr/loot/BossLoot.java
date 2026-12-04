package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.forge.ArmorStats;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.inventory.ItemStack;

/** Reward tiers are carried by the same family item, using the existing Forge stats rather than counterfeit IDs. */
public final class BossLoot {
    private BossLoot() {}
    public static ItemStack armor(ItemStack item, int minimumTier) {
        var def = ItemModule.defOf(item);
        if (def != null && def.isArmor()) {
            int target = Math.clamp(minimumTier, 0, 8);
            while (ArmorStats.tier(item) < target) ArmorStats.forge(item, ArmorStats.tier(item) + 1);
        }
        return item;
    }
}
