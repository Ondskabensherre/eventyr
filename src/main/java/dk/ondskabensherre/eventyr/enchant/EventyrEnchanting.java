package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.util.Map;

/** Eventyr applicability is based on the authored gear, never its cosmetic vanilla carrier. */
public final class EventyrEnchanting implements Listener {
    private static ItemDef gear(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        return d != null && !"secret".equals(d.rarity)
                && (d.isMythic() || d.isWeapon() || d.isTool() || d.isArmor()) ? d : null;
    }

    public static boolean accepts(ItemStack stack, Enchantment enchant) {
        if (enchant == null) return false;
        ItemDef d = gear(stack);
        if (d == null) return false;
        Material surrogate = d.isTool() ? ItemModule.baseMaterial(d) : d.isArmor() ? ItemModule.baseMaterial(d) : Material.IRON_SWORD;
        return enchant.canEnchantItem(new ItemStack(surrogate));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void anvil(PrepareAnvilEvent e) {
        ItemStack left = e.getInventory().getFirstItem(), right = e.getInventory().getSecondItem();
        if (gear(left) == null || left.getAmount() != 1 || right == null || ItemModule.isCustom(right)
                || !(right.getItemMeta() instanceof EnchantmentStorageMeta book)) return;
        ItemStack out = left.clone(); // preserves the issued serial, bond, gems and prefix verbatim
        int cost = 0;
        for (var entry : book.getStoredEnchants().entrySet()) {
            Enchantment en = entry.getKey();
            if (!accepts(left, en) || out.getEnchantments().keySet().stream()
                    .anyMatch(existing -> !existing.equals(en) && existing.conflictsWith(en))) continue;
            int old = out.getEnchantmentLevel(en), incoming = entry.getValue();
            int level = Math.min(en.getMaxLevel(), old == incoming ? old + 1 : Math.max(old, incoming));
            if (level <= old) continue;
            out.addUnsafeEnchantment(en, level);
            cost += Math.max(1, level);
        }
        if (cost == 0) { e.setResult(null); return; }
        String rename = e.getView().getRenameText();
        if (rename != null && !rename.isBlank()) out.editMeta(m -> m.customName(Component.text(rename)));
        decorate(out);
        e.setResult(out);
        e.getView().setRepairCost(Math.min(39, cost));
        e.getView().setRepairItemCountCost(1);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void offers(PrepareItemEnchantEvent e) {
        ItemDef d = gear(e.getItem());
        if (d == null || !e.getItem().getEnchantments().isEmpty()) return;
        // Native offers can be empty for CARROT_ON_A_STICK even when ENCHANTABLE is present.
        ItemStack surrogate = new ItemStack(d.isTool() || d.isArmor() ? ItemModule.baseMaterial(d) : Material.IRON_SWORD);
        surrogate.setData(io.papermc.paper.datacomponent.DataComponentTypes.ENCHANTABLE,
                io.papermc.paper.datacomponent.item.Enchantable.enchantable(8+d.tier*2));
        EnchantmentOffer[] rolled = EnchantmentOffer.rollEnchantmentOffers(surrogate, e.getEnchanter().getEnchantmentSeed(),
                Math.min(15, Math.max(0, e.getEnchantmentBonus())), e.getOffers().length);
        System.arraycopy(rolled, 0, e.getOffers(), 0, Math.min(rolled.length, e.getOffers().length));
        e.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void enchant(EnchantItemEvent e) {
        if (gear(e.getItem()) == null) return;
        e.getEnchantsToAdd().entrySet().removeIf(x -> !accepts(e.getItem(), x.getKey()));
        if (accepts(e.getItem(), e.getEnchantmentHint()))
            e.getEnchantsToAdd().put(e.getEnchantmentHint(), e.getLevelHint());
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.enchant.EventyrEnchanting").runTask(dk.ondskabensherre.eventyr.Eventyr.get(), () -> {
            if (!e.getEnchanter().isOnline()) return;
            for (ItemStack item : e.getEnchanter().getInventory().getContents()) if (item != null) decorate(item);
            decorate(e.getItem());
        });
        // The station charges native levels/lapis and applies this map to the actual issued stack.
    }

    /** Combined damage enchant allowance on scripted mythic hits, evaluated against the actual victim. */
    public static double damageBonus(ItemStack stack, org.bukkit.entity.LivingEntity target) {
        if (gear(stack) == null || stack.getEnchantments().isEmpty()) return 0;
        int sharp = stack.getEnchantmentLevel(Enchantment.SHARPNESS);
        if (sharp == 0 && stack.getEnchantmentLevel(Enchantment.SMITE) == 0
                && stack.getEnchantmentLevel(Enchantment.BANE_OF_ARTHROPODS) == 0) return 0;
        int specialist = 0;
        if (target.getType().getKey().getKey().matches(".*(zombie|zombified|zoglin|skeleton|wither|phantom|drowned|husk|stray|bogged|parched).*"))
            specialist = stack.getEnchantmentLevel(Enchantment.SMITE);
        if (target.getType().getKey().getKey().matches(".*(spider|silverfish|endermite|bee).*"))
            specialist = Math.max(specialist, stack.getEnchantmentLevel(Enchantment.BANE_OF_ARTHROPODS));
        return Math.min(.06, Math.max(sharp * .012, specialist * .012));
    }

    public static void decorate(ItemStack stack) {
        ItemDef d = gear(stack);
        if (d == null || !d.isMythic()) return;
        var lore = stack.lore();
        if (lore == null) lore = new java.util.ArrayList<>();
        else lore = new java.util.ArrayList<>(lore);
        lore.removeIf(c -> "eventyr:enchant".equals(c.insertion()));
        for (Map.Entry<Enchantment, Integer> en : stack.getEnchantments().entrySet())
            lore.add(Component.text(en.getKey().getKey().getKey().replace('_', ' ') + " " + en.getValue(), NamedTextColor.AQUA)
                    .insertion("eventyr:enchant"));
        lore.add(Component.text("Scripted hits: upgrades give up to +18%", NamedTextColor.GRAY).insertion("eventyr:enchant"));
        lore.add(Component.text("Offensive gem/reforge stats become damage", NamedTextColor.GRAY).insertion("eventyr:enchant"));
        stack.lore(lore);
    }
}
