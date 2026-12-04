package dk.ondskabensherre.eventyr.boss;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Color;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

public final class ShadowStructure implements AutoCloseable {
   private final LivingEntity source;
   private final Player owner;
   private final BossDef def;
   private final BossBody body;
   private final Map<String, Long> ready = new HashMap<>();
   private MobAbility pending;
   private LivingEntity aimed;
   private EndCombat end;
   private Telegraph telegraph;
   private long age;
   private long releaseAt;
   private long next = 30L;
   private int phase = -1;
   private boolean closed;

   public ShadowStructure(LivingEntity source, Player owner, String snapshot) {
      this.source = source;
      this.owner = owner;
      this.def = new Gson().fromJson(snapshot, BossDef.class);
      this.def.prepare();
      this.body = BossBody.create(this.def.id, source, (float)this.def.scale);
   }

   public void idle() {
      if (!this.closed && this.source.isValid() && !this.source.isDead()) {
         if (this.telegraph != null) {
            this.telegraph.close(this.source, false);
            this.telegraph = null;
         }

         this.pending = null;
         this.aimed = null;
         this.end = null;
         this.next = Math.max(this.next, this.age + 20L);
         if (this.body != null) {
            this.body.cancel();
            this.body.tick(++this.age);
         }
      }
   }

   public void tick() {
      if (!this.closed && this.source.isValid() && !this.source.isDead()) {
         this.age++;
         if (this.body != null) {
            this.body.tick(this.age);
         }

         double ratio = this.source.getHealth() / Math.max(1.0, this.source.getAttribute(Attribute.MAX_HEALTH).getValue());
         int wanted = 0;

         for (int i = 1; i < this.def.phases.size(); i++) {
            if (ratio < this.def.phases.get(i).hp_below) {
               wanted = i;
            }
         }

         if (wanted > this.phase) {
            if (this.telegraph != null) {
               this.telegraph.close(this.source, false);
               this.telegraph = null;
            }

            this.phase = wanted;
            this.pending = null;
            this.end = null;
            if (this.body != null) {
               this.body.cancel();
               this.body.phase(this.phase, false);
            }

            MobModule.speed(this.source, this.def.speed * this.def.phases.get(this.phase).speed_mult);
         }

         if (this.end != null && this.pending == null) {
            if (this.end.tick()) {
               return;
            }

            this.end = null;
         }

         if (this.pending == null) {
            if (this.age >= this.next && this.source instanceof Mob mob) {
               this.aimed = mob.getTarget();
               if (this.aimed != null && Targets.canHit(this.owner, this.aimed)) {
                  List<MobAbility> options = this.def.phases.get(this.phase)
                     .abilities
                     .stream()
                     .filter(
                        a -> a.id != null
                           && this.ready.getOrDefault(a.id, 0L) <= this.age
                           && this.source.getLocation().distanceSquared(this.aimed.getLocation()) <= a.range * a.range
                           && ThreadLocalRandom.current().nextDouble() <= a.chance
                     )
                     .toList();
                  if (!options.isEmpty()) {
                     this.pending = options.get(ThreadLocalRandom.current().nextInt(options.size()));
                     int warning = Math.max(16, this.pending.telegraph_ticks);
                     this.releaseAt = this.age + warning;
                     this.next = this.releaseAt + Math.round(36.0 / Math.max(0.1, this.def.phases.get(this.phase).speed_mult));
                     MobModule.face(this.source, this.aimed.getLocation());
                     if (this.body != null) {
                        this.body.windup(this.pending, warning);
                     }

                     if (EndPattern.handles(this.pending.id)) {
                        this.end = new EndCombat(this.source, null, this.def.id, this.pending, this.aimed, this.owner);
                     }

                     this.telegraph = new Telegraph(this.source, this.pending, this.aimed, warning, Color.fromRGB(7421096), null);
                  }
               }
            }
         } else {
            if (this.telegraph != null) {
               this.telegraph.tick(this.source);
            }

            if (this.end != null && this.age % 3L == 0L) {
               this.end.warning();
            }

            if (this.age >= this.releaseAt) {
               MobAbility a = this.pending;
               this.pending = null;
               Telegraph warningx = this.telegraph;
               if (this.telegraph != null) {
                  this.telegraph.close(this.source, true);
                  this.telegraph = null;
               }

               if (this.aimed != null && this.aimed.isValid() && Targets.canHit(this.owner, this.aimed)) {
                  if (this.body != null) {
                     this.body.release(a);
                  }

                  if (EndPattern.handles(a.id)) {
                     this.end.release();
                     this.next = this.age + this.end.duration() + 36L;
                  } else if ("summon_minions".equals(a.id)) {
                     String id = a.has("mob") ? a.params.get("mob").getAsString() : (this.def.minions.isEmpty() ? null : this.def.minions.getFirst());
                     if (id != null && MobModule.get() != null) {
                        for (int ix = 0; ix < Math.min(6, (int)a.num("count", 3.0)); ix++) {
                           LivingEntity minion = MobModule.get().spawn(id, this.source.getLocation().add(Math.cos(ix) * 2.0, 0.0, Math.sin(ix) * 2.0));
                           if (minion != null) {
                              MythicModule.shadowMinion(this.source, minion);
                           }
                        }
                     }
                  } else {
                     LivingEntity target = this.aimed;
                     if (warningx != null && warningx.kind == Telegraph.Kind.LINE) {
                        MobModule.face(this.source, warningx.lockedPoint(this.source));
                        if (!warningx.inLane(this.source, target)) {
                           target = null;
                        }
                     }

                     AbilityModule.get().fire(this.source, a.ref(), "mob", null, null, target, null, null);
                  }

                  this.ready.put(a.id, this.age + a.cooldown);
               } else {
                  this.end = null;
                  if (this.body != null) {
                     this.body.cancel();
                  }
               }
            }
         }
      }
   }

   @Override
   public void close() {
      this.closed = true;
      this.pending = null;
      this.end = null;
      if (this.telegraph != null) {
         this.telegraph.close(this.source, false);
      }

      if (this.body != null) {
         this.body.remove();
      }
   }
}
