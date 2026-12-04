package dk.ondskabensherre.eventyr.end;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

public final class ShadowHydraCombat implements AutoCloseable {
   private final HydraFight fight;

   public ShadowHydraCombat(Player owner, LivingEntity root) {
      this.fight = new HydraFight(null, root.getLocation(), null, false);
      this.fight.attachShadow(owner, root);
   }

   public void position() {
      this.fight.positionShadow();
   }

   public void tick() {
      this.fight.shadowTick(true);
   }

   public void idle() {
      this.fight.shadowTick(false);
   }

   public void hurt(EntityDamageEvent event) {
      this.fight.shadowHurt(event);
   }

   @Override
   public void close() {
      this.fight.closeShadow();
   }
}
