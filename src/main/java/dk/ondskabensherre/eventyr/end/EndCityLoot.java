package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.loot.LootModule;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.World.Environment;
import org.bukkit.block.Chest;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.LootGenerateEvent;

final class EndCityLoot implements Listener {
   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void generate(LootGenerateEvent event) {
      if (!event.isPlugin()
         && event.getWorld().getEnvironment() == Environment.THE_END
         && event.getLootTable().getKey().toString().equals("minecraft:chests/end_city_treasure")
         && event.getInventoryHolder() instanceof Chest chest
         && chest.getLootTable() != null
         && chest.getLootTable().getKey().equals(event.getLootTable().getKey())) {
         LootModule loot = LootModule.get();
         if (loot != null) {
            event.getLoot().addAll(loot.roll("end_city_eventyr", ThreadLocalRandom.current()));
         }
      }
   }
}
