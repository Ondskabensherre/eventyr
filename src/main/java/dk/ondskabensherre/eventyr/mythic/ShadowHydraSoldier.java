package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.end.ShadowHydraCombat;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

final class ShadowHydraSoldier implements AutoCloseable {
   private final ShadowHydraCombat combat;

   ShadowHydraSoldier(Player owner, LivingEntity root) {
      this.combat = new ShadowHydraCombat(owner, root);
   }

   void tick() {
      this.combat.position();
   }

   void fight() {
      this.combat.tick();
   }

   void idle() {
      this.combat.idle();
   }

   void hurt(EntityDamageEvent event) {
      this.combat.hurt(event);
   }

   @Override
   public void close() {
      this.combat.close();
   }
}
