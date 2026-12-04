package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;

final class ZeusEagle {
   final Location mark;
   final Slime base;
   final Rig rig;
   final int born;
   boolean closed;

   ZeusEagle(Location at, int age) {
      this.mark = at.clone();
      this.mark.setY(133.0);
      this.born = age;
      this.base = ThorFight.proxy(this.mark.clone().add(0.0, 11.0, 0.0), 2);

      try {
         this.rig = RigModule.get().spawn("storm_eagle", this.base);
      } catch (RuntimeException var4) {
         this.base.remove();
         throw var4;
      }

      if (this.rig == null) {
         this.base.remove();
         throw new IllegalStateException("Eagle rig unavailable");
      } else {
         this.rig.setWalking(true);
         this.rig.playSpan("windup", 48);
      }
   }

   void tick(int age, List<Player> players, List<Player> viewers, double scale) {
      if (!this.closed) {
         if (this.base.isValid() && !MythicControl.disabled(this.base)) {
            int t = age - this.born;
            if (t == 0) PantheonTelegraph.windup(PantheonGod.ZEUS, this.mark, viewers);
            if (t < 56 && t % 4 == 0) {
               PantheonTelegraph.draw(PantheonGod.ZEUS, PantheonGod.ZEUS.home(this.mark.getWorld()), this,
                     this.mark.getX(), this.mark.getZ(), 4,
                     (x, z) -> Math.hypot(x - this.mark.getX(), z - this.mark.getZ()) <= 3, t, 56, viewers);
            }
            if (t < 48) {

               this.base.teleport(this.mark.clone().add(Math.sin(t * 0.07) * 2.0, 11.0, Math.cos(t * 0.07) * 2.0));
            } else if (t < 56) {
               this.base.teleport(this.mark.clone().add(0.0, Math.max(1.0, 11.0 - (t - 48) * 1.4), 0.0));
               this.rig.playOnce("attack");
            } else {
               for (Player p : players) {
                  if (p.getLocation().distanceSquared(this.mark) <= 9.0 && dk.ondskabensherre.eventyr.pantheon.PantheonBalance.sees(this.base, p)) {
                     Damage.deal(this.base, p, 18.0 * scale, DamageType.MOB_ATTACK);
                  }
               }

               for (Player px : viewers) {
                  px.playSound(this.mark, Sound.ENTITY_PHANTOM_SWOOP, 0.8F, 1.4F);
               }

               this.close();
            }
         } else {
            this.close();
         }
      }
   }

   void close() {
      if (!this.closed) {
         this.closed = true;
         if (this.rig != null) {
            this.rig.remove();
         }

         this.base.remove();
      }
   }
}
