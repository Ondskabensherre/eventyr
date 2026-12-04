package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.mythic.ShadowStyle;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

abstract class Fight extends Arena {
   final Boss2Module mod;
   final String id;
   final LivingEntity boss;
   final Location home;
   final TextColor color;
   Player shadowOwner;
   private final double[] thresholds;
   int phase;
   long age;
   double rage = 1.0;
   private boolean ended;

   Fight(Boss2Module mod, String id, LivingEntity boss, double[] thresholds, TextColor color) {
      this.mod = mod;
      this.id = id;
      this.boss = boss;
      this.home = boss.getLocation().clone();
      this.thresholds = thresholds;
      this.color = color;
   }

   final void start() {
      this.onStart();
      String l = this.line("intro");
      if (l != null) {
         this.later(50, () -> this.say(l));
      }
   }

   final void tick() {
      if (!this.ended) {
         if (this.shadowOwner == null || ShadowStyle.fighting(this.boss)) {
            if (!MythicControl.disabled(this.boss)) {
               this.age++;
               BossModule bm = BossModule.get();
               if (this.boss.isValid() && !this.boss.isDead() && (this.shadowOwner != null || bm != null && bm.isBoss(this.boss))) {
                  int want = this.phase;
                  double r = this.ratio();

                  while (want + 1 <= this.thresholds.length && r < this.thresholds[want]) {
                     want++;
                  }

                  if (want > this.phase) {
                     this.phase = want;
                     this.onPhase(this.phase);
                     String l = this.line("phase_" + (this.phase + 1));
                     if (l != null) {
                        this.later(45, () -> this.say(l));
                     }
                  }

                  this.tickJobs();
                  this.onTick();
               } else {
                  this.end();
               }
            }
         }
      }
   }

   final void end() {
      if (!this.ended) {
         this.ended = true;

         try {
            this.onEnd();
         } finally {
            this.cleanup();
         }
      }
   }

   boolean ended() {
      return this.ended;
   }

   void onStart() {
   }

   void onTick() {
   }

   void onPhase(int p) {
   }

   void onEnd() {
   }

   void onDeath() {
      String l = this.line("death");
      if (l != null) {
         this.say(l);
      }
   }

   void onBossDamaged(EntityDamageEvent e) {
   }

   void onPartDamaged(LivingEntity part, EntityDamageEvent e) {
   }

   void onPartDeath(LivingEntity part) {
   }

   abstract String line(String var1);

   abstract boolean cast(String var1, AbilityContext var2);

   double ratio() {
      AttributeInstance max = this.boss.getAttribute(Attribute.MAX_HEALTH);
      return max != null && !(max.getValue() <= 0.0) ? this.boss.getHealth() / max.getValue() : 0.0;
   }

   Rig rig() {
      RigModule m = RigModule.get();
      return m == null ? null : m.of(this.boss);
   }

   void play(String clip) {
      Rig r = this.rig();
      if (r != null && r.has(clip)) {
         r.playOnce(clip);
      }
   }

   List<Player> fighters(double r) {
      List<Player> out = new ArrayList<>();
      Location c = this.boss.getLocation();

      for (Player p : c.getWorld().getNearbyPlayers(c, r)) {
         if ((this.shadowOwner == null || Targets.canHit(this.shadowOwner, p))
            && !p.isDead()
            && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) {
            out.add(p);
         }
      }

      return out;
   }

   LivingEntity target() {
      if (this.boss instanceof Mob m
         && m.getTarget() != null
         && m.getTarget().isValid()
         && m.getTarget().getWorld() == this.boss.getWorld()
         && (this.shadowOwner == null || Targets.canHit(this.shadowOwner, m.getTarget()))) {
         return m.getTarget();
      } else if (this.shadowOwner != null) {
         List<LivingEntity> targets = Targets.near(this.shadowOwner, this.boss.getLocation(), 40.0);
         return targets.isEmpty() ? null : targets.getFirst();
      } else {
         Player best = null;
         double d = Double.MAX_VALUE;

         for (Player p : this.fighters(48.0)) {
            double dd = p.getLocation().distanceSquared(this.boss.getLocation());
            if (dd < d) {
               d = dd;
               best = p;
            }
         }

         return best;
      }
   }

   void hit(LivingEntity victim, double amount) {
      Damage.deal(this.boss, victim, amount * this.rage);
   }

   void say(String line) {
      Component c = Component.text(this.plainName() + ": ", this.color).append(Component.text(line, NamedTextColor.WHITE));

      for (Player p : this.fighters(72.0)) {
         p.sendActionBar(c);
      }
   }

   String plainName() {
      Component n = this.boss.customName();
      return n == null ? this.id : PlainTextComponentSerializer.plainText().serialize(n);
   }

   void title(String big, String small) {
      Title t = Title.title(
         Component.text(big, this.color),
         Component.text(small, NamedTextColor.GRAY),
         Times.times(Duration.ofMillis(200L), Duration.ofMillis(1800L), Duration.ofMillis(500L))
      );

      for (Player p : this.fighters(72.0)) {
         p.showTitle(t);
      }
   }

   boolean owns(Entity e) {
      return this.temps.contains(e);
   }
}
