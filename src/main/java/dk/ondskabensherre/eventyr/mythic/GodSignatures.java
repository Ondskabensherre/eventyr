package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.pantheon.GodRewards;
import dk.ondskabensherre.eventyr.pantheon.GodShape;
import dk.ondskabensherre.eventyr.pantheon.PantheonGod;
import dk.ondskabensherre.eventyr.pantheon.PantheonModule;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.util.Vector;

public final class GodSignatures implements Listener {
   final Map<UUID, Long> cooldown = new HashMap<>();
   boolean active = true;

   public void close() {
      this.active = false;
      this.cooldown.clear();
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void use(PlayerSwapHandItemsEvent e) {
      final Player p = e.getPlayer();
      final PantheonGod god = GodRewards.god(ItemModule.idOf(p.getInventory().getItemInMainHand()));
      if (god != null) {
         e.setCancelled(true);
         if (this.active && PantheonModule.enabled() && PantheonModule.enabled() && !MythicControl.disabled(p)) {
            long now = Bukkit.getCurrentTick();
            if (now >= this.cooldown.getOrDefault(p.getUniqueId(), 0L)) {
               final Location from = p.getLocation();
               Vector direction = from.getDirection().setY(0);
               if (!(direction.lengthSquared() < 0.001)) {
                  direction.normalize();
                  final int delay = god == PantheonGod.RA ? 56 : (god == PantheonGod.POSEIDON ? 44 : 36);
                  double range = god == PantheonGod.HEL ? 2.0 : (god == PantheonGod.STEVE ? 3.0 : 6.0);
                  double radius = god == PantheonGod.RA ? 5.0 : (god == PantheonGod.ANUBIS ? 4.0 : 3.0);
                  final Location mark = from.clone().add(direction.clone().multiply(range));
                  final GodShape shape = god == PantheonGod.POSEIDON
                     ? new GodShape(GodShape.Kind.LANE, mark.getX(), mark.getZ(), direction.getX(), direction.getZ(), 1.6, 5.0)
                     : new GodShape(GodShape.Kind.CIRCLE, mark.getX(), mark.getZ(), 0.0, 1.0, radius, 0.0);
                  this.cooldown
                     .put(p.getUniqueId(), now + (god == PantheonGod.RA ? 520 : (god == PantheonGod.POSEIDON ? 440 : (god == PantheonGod.STEVE ? 400 : 480))));
                  final Cine.Cast cast = new Cine.Cast(p, false);
                  MFx.start(
                     p,
                     new MFx.Effect() {
                        {
                           Objects.requireNonNull(GodSignatures.this);
                        }

                        @Override
                        public boolean tick(int age) {
                           if (GodSignatures.this.active
                              && PantheonModule.enabled()
                              && p.isOnline()
                              && !p.isDead()
                              && p.getWorld() == from.getWorld()
                              && !MythicControl.disabled(p)) {
                              if (age % 6 == 0) {
                                 for (double[] at : shape.outline()) {
                                    MFx.dust(new Location(from.getWorld(), at[0], from.getY() + 0.15, at[1]), god.color, 1.0F, 1, 0.0);
                                 }
                              }

                              if (age == delay) {
                                 int hits = 0;
                                 double damage = god == PantheonGod.POSEIDON
                                    ? 22.0
                                    : (god == PantheonGod.ANUBIS ? 24.0 : (god == PantheonGod.HEL ? 18.0 : 20.0));

                                 for (LivingEntity target : Targets.near(p, mark, 7.0)) {
                                    Location at = target.getLocation();
                                    if (!(Math.abs(at.getY() - from.getY()) > 4.0) && shape.contains(at.getX(), at.getZ()) && p.hasLineOfSight(target)) {
                                       cast.hitType(target, damage, DamageType.MOB_ATTACK);
                                       if (++hits >= 3) {
                                          break;
                                       }
                                    }
                                 }

                                 if (god == PantheonGod.HEL && hits > 0) {
                                    p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + 4.0));
                                 }

                                 MFx.sound(mark, Sound.BLOCK_BEACON_ACTIVATE, 0.7F, 0.9F);
                                 mark.getWorld().spawnParticle(Particle.END_ROD, mark, 16, 1.0, 0.5, 1.0, 0.02);
                              }

                              return age < delay + 4;
                           } else {
                              return false;
                           }
                        }
                     }
                  );
               }
            }
         }
      }
   }
}
