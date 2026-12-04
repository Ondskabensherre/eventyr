package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.ability.lib.Freeze;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.mythic.ShadowStyle;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

final class TwinWardens {
   final TwinHealth health = new TwinHealth();
   private final WorldBossFight f;
   private LivingEntity ice;
   private Body iceBody;
   private final List<BlockDisplay> links = new ArrayList<>();
   private double angle;
   private long sweepEnd;
   private boolean primaryDown;
   private boolean iceDown;

   TwinWardens(WorldBossFight fight) {
      this.f = fight;
      this.ice = this.f.spawnProxy(this.f.ground.center().add(-7.0, 0.0, 0.0));
      this.iceBody = Body.of("glacies", Color.fromRGB(9431807));
      this.iceBody.spawn(this.ice.getLocation(), this.ice);
      this.f.boss().teleport(this.f.ground.center().add(7.0, 0.0, 0.0));

      for (int i = 0; i < 3; i++) {
         BlockDisplay d = WProps.block(this.f, this.f.ground.center(), Material.IRON_BLOCK, 0.2F);
         if (d != null) {
            this.links.add(d);
         }
      }

      this.f.hint("twins", "Ignis and Glacies must fall within 10 seconds of each other, or the fallen Warden revives at 40%!");
   }

   boolean owns(Entity e) {
      return this.ice != null && this.ice.equals(e);
   }

   int displays() {
      return this.iceBody == null ? 0 : this.iceBody.count();
   }

   boolean canAttack() {
      return this.health.merged || this.health.fraction(0) > 0.0 && this.health.fraction(1) > 0.0;
   }

   boolean timeStopped() {
      boolean held = Freeze.locked(this.f.boss()) || !this.health.merged && this.ice != null && Freeze.locked(this.ice);
      if (held) {
         freeze(this.f.boss());
         if (this.ice != null && this.ice.isValid()) {
            freeze(this.ice);
         }
      }

      return held;
   }

   double damage(Entity proxy, double amount) {
      boolean wasFallen = this.health.fallen();
      double dealt = this.health.damage(this.owns(proxy) ? 1 : 0, amount, this.f.maxHealth(), this.f.now());
      this.syncBodies();
      if (!wasFallen && this.health.fallen()) {
         this.f.cancelAttacks();
         this.f.actionBar("A Warden has fallen! Finish the other within 10 seconds!", TextColor.color(16769126));
         WFx.sound(this.f.ground.center(), Sound.BLOCK_BELL_USE, 3.0F, 0.6F);
      }

      return dealt;
   }

   void sweep(int duration) {
      if (this.canAttack() && !this.health.merged) {
         this.sweepEnd = this.f.now() + duration;
         this.f.hint("chain_rope", "The chain drops ankle-high and rotates. JUMP over it!");
      }
   }

   private void syncBodies() {
      boolean down = !this.health.merged && this.health.fraction(0) <= 0.0;
      if (down != this.primaryDown) {
         this.primaryDown = down;
         if (down) {
            this.f.body().remove();
            freeze(this.f.boss());
         } else {
            this.f.body().spawn(this.f.boss().getLocation(), this.f.boss());
         }
      }

      down = !this.health.merged && this.health.fraction(1) <= 0.0;
      if (down != this.iceDown) {
         this.iceDown = down;
         if (down) {
            this.iceBody.remove();
            freeze(this.ice);
         } else {
            this.iceBody.spawn(this.ice.getLocation(), this.ice);
         }
      }
   }

   private static void freeze(LivingEntity e) {
      if (e instanceof Mob m) {
         m.setTarget(null);
         m.getPathfinder().stopPathfinding();
      }

      e.setVelocity(new Vector());
   }

   void shadowIdle() {
      if (this.ice != null && this.ice.isValid() && !this.health.merged) {
         Player owner = ShadowArmy.owner(this.f.boss());
         if (owner != null) {
            ShadowArmy.link(this.ice, this.f.boss());
            Location dock = this.f.boss().getLocation().add(-14.0 * ShadowStyle.size(this.f.boss()), 0.0, 0.0);
            if (!ShadowArmy.allowedPosition(owner, dock)) {
               dock = this.f.boss().getLocation();
            }

            freeze(this.ice);
            this.ice.teleport(dock);
            this.iceBody.follow(this.ice.getLocation(), this.ice.getBodyYaw(), Bukkit.getCurrentTick());
         }
      }
   }

   void tick() {
      if (this.health.revive(this.f.now())) {
         this.f.say("revive");
         this.syncBodies();
         WFx.sound(this.f.ground.center(), Sound.ITEM_TOTEM_USE, 3.0F, 0.7F);
      }

      if (!this.health.merged && this.f.now() >= 3600L) {
         this.merge();
      }

      if (this.health.merged) {
         this.chase(this.f.boss(), false);
         if (this.f.now() % 4L == 0L) {
            this.f.world().spawnParticle(Particle.CLOUD, this.f.boss().getLocation().add(0.0, 3.0, 0.0), 7, 1.2, 1.0, 1.2, 0.06);
         }
      } else {
         if (!this.ice.isValid() || this.ice.isDead()) {
            this.iceBody.remove();
            this.ice = this.f.spawnProxy(this.f.ground.center().add(-7.0, 0.0, 0.0));
            if (!this.iceDown) {
               this.iceBody.spawn(this.ice.getLocation(), this.ice);
            }
         }

         boolean sweep = this.sweepEnd > this.f.now() && !this.health.fallen();
         if (sweep) {
            this.angle = this.angle + (0.028 + this.f.phaseIndex() * 0.004);

            for (int i = 0; i < 2; i++) {
               LivingEntity knight = i == 0 ? this.f.boss() : this.ice;
               Location l = this.f.ground.center().add(Math.cos(this.angle + i * Math.PI) * 11.0, 0.0, Math.sin(this.angle + i * Math.PI) * 11.0);
               l.setY(this.f.floorAt(l));
               knight.teleport(l);
               freeze(knight);
            }
         } else {
            if (!this.primaryDown) {
               this.chase(this.f.boss(), true);
            } else {
               freeze(this.f.boss());
            }

            if (!this.iceDown) {
               this.chase(this.ice, true);
            } else {
               freeze(this.ice);
            }
         }

         if (!this.iceDown) {
            this.iceBody.follow(this.ice.getLocation(), this.ice.getBodyYaw(), this.f.now());
         }

         if (!this.iceDown && !this.health.fallen() && !sweep) {
            long until = 65L - this.f.now() % 65L;
            this.iceBody.windup(until <= 18L ? 1.0F : 0.0F);
            if (until <= 18L && this.f.now() % 4L == 0L) {
               this.f.world().spawnParticle(Particle.SNOWFLAKE, this.ice.getLocation().add(0.0, 3.1, 0.0), 5, 0.3, 0.3, 0.3, 0.02);
               WFx.sound(this.ice.getLocation(), Sound.BLOCK_GLASS_HIT, 1.0F, 1.2F);
            }
         }

         if (this.f.now() % 10L == 0L) {
            this.f
               .actionBar(
                  String.format(
                     Locale.ROOT,
                     "Ignis %.0f%% | Glacies %.0f%%%s",
                     this.health.fraction(0) * 100.0,
                     this.health.fraction(1) * 100.0,
                     this.health.fallen() ? " | REVIVE IN " + (this.health.remaining(this.f.now()) + 19L) / 20L + "s" : ""
                  ),
                  TextColor.color(12576511)
               );
         }

         Location a = this.f.boss().getLocation().add(0.0, sweep ? 0.35 : 1.8, 0.0);
         Location b = this.ice.getLocation().add(0.0, sweep ? 0.35 : 1.8, 0.0);
         if (!sweep) {
            a = this.f.body().collar(a);
            b = this.iceBody.collar(b);
         }

         Vector span = b.toVector().subtract(a.toVector());

         for (int i = 0; i < this.links.size(); i++) {
            Location from = a.clone().add(span.clone().multiply(i / 3.0));
            Location to = a.clone().add(span.clone().multiply((i + 1) / 3.0));
            if (!sweep) {
               from.subtract(0.0, i == 1 ? 0.45 : 0.0, 0.0);
               to.subtract(0.0, i < 2 ? 0.45 : 0.0, 0.0);
            }

            WProps.beam(this.links.get(i), from, to, sweep ? 0.18F : 0.12F);
         }

         if (sweep && this.f.now() % 8L == 0L) {
            for (LivingEntity t : this.f.targets()) {
               Vector v = t.getLocation().toVector().subtract(a.toVector());
               double q = Math.max(0.0, Math.min(1.0, v.dot(span) / Math.max(0.01, span.lengthSquared())));
               Location at = a.clone().add(span.clone().multiply(q));
               if (Attacks.Cast.flatDist(at, t.getLocation()) < 0.75 && this.f.grounded(t)) {
                  this.f.hit(t, 16.0);
                  Damage.knock(t, at, 0.5, 0.3);
               }
            }
         }

         if (this.f.now() % 65L == 0L && !this.health.fallen() && !sweep) {
            this.strike(this.ice, true);
         }
      }
   }

   private void chase(LivingEntity e, boolean apart) {
      if ((!e.equals(this.f.boss()) || !this.f.rooted()) && (this.health.merged || !e.equals(this.ice) || 65L - this.f.now() % 65L > 18L)) {
         if (this.f.now() % 10L == 0L && e instanceof Mob m) {
            if (!this.f.ground.inside(e.getLocation()) || e.getLocation().getY() < this.f.ground.center().getY() - 3.0) {
               e.teleport(this.f.ground.center());
            }

            LivingEntity target = this.f.randomTarget();
            m.setTarget(target);
            MobModule.speed(e, this.f.def.speed * this.f.phaseDef().speed_mult * (this.health.merged ? 1.3 : 1.0));
            if (target != null && apart && target.getLocation().distanceSquared(e.getLocation()) > 12.0) {
               m.getPathfinder().moveTo(target, 1.0);
            }
         }
      } else {
         freeze(e);
         MobModule.speed(e, 0.0);
      }
   }

   void mergeForTest() {
      if (this.f.test) {
         this.merge();
      }
   }

   private void merge() {
      if (this.health.merge()) {
         this.f.cancelAttacks();
         this.iceBody.remove();
         this.ice.remove();

         for (BlockDisplay d : this.links) {
            this.f.untrack(d);
         }

         this.links.clear();
         this.f.replaceBody("steam_colossus");
         MobModule.base(this.f.boss(), Attribute.SCALE, 2.8);
         this.f.forcePhase(2);
      }
   }

   private void strike(LivingEntity e, boolean cold) {
      Location at = e.getLocation();

      for (LivingEntity t : this.f.targets()) {
         if (t.getLocation().distanceSquared(at) < 20.0) {
            this.f.hit(t, 12.0);
            if (cold) {
               t.setFreezeTicks(Math.max(t.getFreezeTicks(), 100));
            } else {
               t.setFireTicks(Math.max(t.getFireTicks(), 40));
            }
         }
      }

      this.f.world().spawnParticle(cold ? Particle.SNOWFLAKE : Particle.FLAME, at.clone().add(0.0, 1.5, 0.0), 18, 1.5, 0.4, 1.5, 0.03);
   }

   void cleanup() {
      if (this.iceBody != null) {
         this.iceBody.remove();
      }

      if (this.ice != null) {
         this.ice.remove();
      }
   }
}
