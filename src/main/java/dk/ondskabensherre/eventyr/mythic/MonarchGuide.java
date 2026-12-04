package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.persistence.PersistentDataType;

final class MonarchGuide {
   static void firstUse(Player p) {
      NamespacedKey key = Keys.key("monarch_guide_v1");
      if (!p.getPersistentDataContainer().has(key) && p.getInventory().firstEmpty() >= 0) {
         ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
         if (book.getItemMeta() instanceof BookMeta meta) {
            meta.title(Component.text("Monarch's Guide"));
            meta.author(Component.text("The Monarch"));
            meta.pages(
               Component.text(
                  "MONARCH'S GUIDE\n\nCapture\nKills with your blade save shadows in your selected vault. Captures survive restart.\n\nSlots: normal 1, elite 5, boss 50, world boss 100.\nEach vault: 200 slots."
               ),
               Component.text(
                  "Controls\n\nRight-click: arise.\nSneak+right / Q: army menu.\nF: shadow form; F again drops you out.\n\nMenu: left summons, right dismisses (Shift changes nothing). Ctrl+Q twice releases."
               ),
               Component.text(
                  "Vaults & squads\n\nTabs select vaults after 10s out of combat. Squads save three field selections.\n\nSettings optional: aggressive, nearest, circle, 100%, violet.\nBoss: 30s field, 5m recovery."
               ),
               Component.text(
                  "Useful commands\n\n/shadows summon all\n/shadows dismiss\n/shadows vault list\n\n/shadows help for more.\nFallen shadows recover in 60s.\nSneak+F: ultimate when ready."
               )
            );
            book.setItemMeta(meta);
            if (p.getInventory().addItem(new ItemStack[]{book}).isEmpty()) {
               p.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte)1);
               p.sendMessage(Component.text("Monarch 1/3: kills with your blade capture shadows into the selected vault.", NamedTextColor.LIGHT_PURPLE));
               p.sendMessage(
                  Component.text(
                     "Monarch 2/3: Sneak+right or Q opens the army menu; Summon there. F: shadow form, F again drops out. Menu left summons; right dismisses.",
                     NamedTextColor.LIGHT_PURPLE
                  )
               );
               p.sendMessage(
                  Component.text(
                     "Monarch 3/3: vault tabs hold your captures; Squads save teams. Settings are optional. Your Monarch's Guide has the details.",
                     NamedTextColor.LIGHT_PURPLE
                  )
               );
            }
         }
      }
   }
}
