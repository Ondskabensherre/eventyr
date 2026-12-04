package dk.ondskabensherre.eventyr.awaken;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * Per-player awakening tier (Axiom-level power), stored in the player's PDC under "awakening_tier".
 * 0 = none (default), 1 = awakened, 2 = ascended. Only the getter/setter live here for now; the awakening /
 * rarity-choice system that sets it is designed separately with the owner. Feral Steve gates on tier >= 1.
 */
public final class Awakening {
   public static final NamespacedKey TIER = Keys.key("awakening_tier");

   private Awakening() {
   }

   public static int tier(Player p) {
      if (p == null) {
         return 0;
      } else {
         Integer t = p.getPersistentDataContainer().get(TIER, PersistentDataType.INTEGER);
         return t == null ? 0 : Math.max(0, t);
      }
   }

   public static void set(Player p, int tier) {
      if (tier <= 0) {
         p.getPersistentDataContainer().remove(TIER);
      } else {
         p.getPersistentDataContainer().set(TIER, PersistentDataType.INTEGER, tier);
      }

      p.saveData();
   }
}
