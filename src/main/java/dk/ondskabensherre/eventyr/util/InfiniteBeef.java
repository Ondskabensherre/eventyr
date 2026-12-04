package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Infinite Beef (owner 2026-11-05): a mythic-rarity steak that is never used up. 20% personal drop for every player who
 * earns world-boss spoils. Deliberately outside the content item system (no eventyr:item id), so recipes, refresh and
 * the vanilla purge leave it alone.
 */
public final class InfiniteBeef implements Module, Listener {
    static final NamespacedKey KEY = Keys.key("infinite_beef");
    static final TextColor GOLD = TextColor.color(0xFF4A4A);

    public static ItemStack create() {
        ItemStack s = ItemStack.of(Material.COOKED_BEEF);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text("Infinite Beef", GOLD).decoration(TextDecoration.ITALIC, false));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        s.setData(DataComponentTypes.LORE, ItemLore.lore(List.of(
                Component.text("Mythic food", TextColor.color(0x8A8A8A)).decoration(TextDecoration.ITALIC, false),
                Component.text("A steak carved from a world boss feast.", TextColor.color(0xBDBDBD)),
                Component.text("It is never used up, no matter how much you eat.", TextColor.color(0xBDBDBD)),
                Component.text("Each bite: full steak + 4 s Regeneration I.", TextColor.color(0xFFB040)).decoration(TextDecoration.ITALIC, false))));
        s.editPersistentDataContainer(pdc -> pdc.set(KEY, PersistentDataType.BYTE, (byte) 1));
        return s;
    }

    public static boolean is(ItemStack s) {
        return s != null && !s.isEmpty() && s.getType() == Material.COOKED_BEEF && s.getPersistentDataContainer().has(KEY);
    }

    /** 20% personal roll, called once per player who receives world-boss spoils. */
    public static void roll(Player p, String bossName) {
        if (ThreadLocalRandom.current().nextDouble() >= 0.20) return;
        for (ItemStack over : p.getInventory().addItem(create()).values()) p.getWorld().dropItemNaturally(p.getLocation(), over);
        p.showTitle(Title.title(Component.text("Infinite Beef", GOLD), Component.text("A feast that never ends")));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.8f);
        Bukkit.broadcast(Component.text(p.getName() + " carved the Infinite Beef from " + bossName + "!", GOLD));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void eat(PlayerItemConsumeEvent e) {
        if (!is(e.getItem())) return;
        ItemStack keep = e.getItem().clone();
        keep.setAmount(1);
        e.setReplacement(keep);   // the eaten stack is replaced by an identical one: it never runs out
        e.getPlayer().addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 80, 0, false, true, true));
    }
}
