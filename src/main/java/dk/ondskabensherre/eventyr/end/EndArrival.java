package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World.Environment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;

final class EndArrival implements Listener {
   private static final NamespacedKey SEEN = Keys.key("end_arrival");

   @EventHandler
   public void enter(PlayerChangedWorldEvent event) {
      this.arrive(event.getPlayer());
   }

   @EventHandler
   public void join(PlayerJoinEvent event) {
      this.arrive(event.getPlayer());
   }

   private void arrive(Player p) {
      if (p.getWorld().getEnvironment() == Environment.THE_END && !p.getPersistentDataContainer().has(SEEN)) {
         p.getPersistentDataContainer().set(SEEN, PersistentDataType.BYTE, (byte)1);
         AdvancementModule.addUnique(p, "unique_discoveries", "end_journey");
         p.showTitle(
            Title.title(
               Component.text("THE END", NamedTextColor.LIGHT_PURPLE),
               Component.text("Beyond the dragon, something waits beneath the shore.", NamedTextColor.GRAY)
            )
         );
         p.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.7F, 0.65F);
         p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.0F, 0.55F);
         EndAmbience ambience = Eventyr.get().module(EndAmbience.class);
         if (ambience != null) {
            ambience.arrival(p);
         }

         p.sendMessage(
            Component.text("Journal added: Beyond the Dragon [read]", NamedTextColor.LIGHT_PURPLE)
               .clickEvent(ClickEvent.runCommand("/wiki secret:end_journey"))
         );
         p.sendMessage(
            Component.text("Defeat the Dragon, explore the three outer regions, then bring the landmark sigils home to awaken the Hydra. /endjourney", NamedTextColor.GRAY)
         );
      }
   }
}
