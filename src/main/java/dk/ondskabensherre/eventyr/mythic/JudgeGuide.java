package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.persistence.PersistentDataType;

/** First-held guide retries when the inventory is full, without dropping duplicate books. */
final class JudgeGuide {
    static void firstUse(Player p) {
        var key = Keys.key("judge_handbook_v1");
        if (p.getPersistentDataContainer().has(key) || p.getInventory().firstEmpty() < 0) return;
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        if (!(book.getItemMeta() instanceof BookMeta meta)) return;
        meta.title(Component.text("Judge's Handbook")); meta.author(Component.text("The Last Judge"));
        meta.pages(Component.text("JUDGE'S HANDBOOK\n\nLeft click: three-hit combo. Hits put up to 3 scales over an enemy.\n\nRight click: Order in Court pushes nearby enemies away."),
                Component.text("F: OBJECTION\n\nPress just before a hit. For 1 second you block and return damage. The bar shows ready, active and damage blocked. Then wait 20 seconds."),
                Component.text("Sneak + right click: TRIAL\n\nLook at an enemy within 12 blocks. If you miss, the nearest visible enemy is chosen. Sneak to see the red preview. Fight inside the ring."),
                Component.text("Sneak + F: FINAL VERDICT\n\nFill the meter by fighting. Players: LEFT chooses Death, RIGHT chooses Prison. After 3 seconds Death is picked. Monsters are judged automatically; bosses take a heavy hit."));
        book.setItemMeta(meta);
        if (p.getInventory().addItem(book).isEmpty()) p.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte)1);
    }
}
