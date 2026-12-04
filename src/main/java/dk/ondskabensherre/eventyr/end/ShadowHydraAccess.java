package dk.ondskabensherre.eventyr.end;

import java.util.UUID;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

public final class ShadowHydraAccess {
   private ShadowHydraAccess() {
   }

   public static ShadowHydraAccess.State state(Entity part, Player player) {
      HydraModule module = HydraModule.get();
      if (module == null) {
         return null;
      } else {
         for (HydraFight fight : module.fights.values()) {
            if (fight.part(part) != -2) {
               return state(fight, player);
            }
         }

         return null;
      }
   }

   public static ShadowHydraAccess.State state(UUID id, Player player) {
      HydraModule module = HydraModule.get();
      if (module == null) {
         return null;
      } else {
         for (HydraFight fight : module.fights.values()) {
            if (fight.id.equals(id)) {
               return state(fight, player);
            }
         }

         return null;
      }
   }

   private static ShadowHydraAccess.State state(HydraFight fight, Player player) {
      return new ShadowHydraAccess.State(
         fight.id,
         fight.body,
         fight.practice,
         fight.hp.dead(),
         player == null ? 0.0 : fight.damage.getOrDefault(player.getUniqueId(), 0.0),
         45900.0 * fight.hp.scale()
      );
   }

   public record State(UUID id, LivingEntity root, boolean practice, boolean victory, double contributed, double health) {
   }
}
