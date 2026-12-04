package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.mythic.ShadowStyle;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Ravager;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.Vector;

final class GoblinKingFight extends Fight {
   private static final NamespacedKey RAGE = Keys.key("boss2_rage");
   private static final double SEAT = 1.6;
   private static final Color GOLD = Color.fromRGB(16762938);
   private Ravager throne;
   private boolean seated;
   private boolean hinted;
   private double throneMax;
   private final BossBar bar = BossBar.bossBar(
      (Component)Component.text("Junk Throne", NamedTextColor.GOLD), 1.0F, net.kyori.adventure.bossbar.BossBar.Color.YELLOW, Overlay.NOTCHED_6
   );
   private final Set<UUID> barViewers = new HashSet<>();

   GoblinKingFight(Boss2Module mod, LivingEntity boss, double[] thresholds) {
      super(mod, "goblin_king", boss, thresholds, TextColor.color(8115018));
   }

   @Override
   String line(String key) {
      return switch (key) {
         case "intro" -> "A present? For ME? Hand it over... and then hold still while I squash you!";
         case "phase_2" -> "You want gold? HAVE GOLD! Catch it, catch it!";
         case "phase_3" -> "My throne! Do you know how long that took to steal?!";
         case "death" -> "Not... the crown... it's mine... it's MINE...";
         default -> null;
      };
   }

   @Override
   void onStart() {
      int party = Math.max(1, this.fighters(48.0).size());
      this.throneMax = 200 + 60 * (party - 1);
      this.throne = this.temp(this.boss.getWorld().spawn(this.boss.getLocation(), Ravager.class, r -> {
         r.setPersistent(false);
         r.addScoreboardTag("eventyr_boss2");
         r.setInvisible(true);
         r.setRemoveWhenFarAway(false);
         r.setCanJoinRaid(false);
         r.setPatrolLeader(false);
         r.customName(Component.text("Junk Throne"));
         r.setCustomNameVisible(false);
         set(r, Attribute.MAX_HEALTH, this.throneMax);
         r.setHealth(this.throneMax);
         set(r, Attribute.ATTACK_DAMAGE, 9.0);
         set(r, Attribute.MOVEMENT_SPEED, 0.2);
         set(r, Attribute.KNOCKBACK_RESISTANCE, 1.0);
         set(r, Attribute.ARMOR, 6.0);
      }));
      RigModule rm = RigModule.get();
      if (rm != null) {
         rm.spawn("goblin_king_throne", this.throne);
      }

      this.seated = true;
      this.boss.setAI(false);
      this.boss.setGravity(false);
   }

   private static void set(LivingEntity e, Attribute a, double v) {
      AttributeInstance i = e.getAttribute(a);
      if (i != null) {
         i.setBaseValue(v);
      }
   }

   @Override
   void onTick() {
      if (this.seated) {
         if (this.throne == null || !this.throne.isValid() || this.throne.isDead()) {
            this.breakThrone(false);
            return;
         }

         Location seat = this.throne.getLocation().add(0.0, 1.6 * (this.shadowOwner == null ? 1.0 : ShadowStyle.size(this.boss)), 0.0);
         LivingEntity t = this.target();
         seat.setYaw(t != null ? Fx.yaw(Fx.flat(seat, t.getLocation())) : this.throne.getLocation().getYaw());
         seat.setPitch(0.0F);
         this.boss.teleport(seat);
         this.boss.setVelocity(new Vector());
         if (this.age % 20L == 0L) {
            if (this.throne.getTarget() != t && t != null) {
               this.throne.setTarget(t);
            }

            if (this.throne.getLocation().distanceSquared(this.home) > 900.0) {
               this.throne.teleport(this.home);
            }

            Rig r = this.rig();
            if (r != null) {
               r.setWalking(false);
            }
         }

         if (this.age % 3L == 0L) {
            Location stack = this.throne.getLocation().add(rot(new Vector(0.69, 3.56, -0.75), this.throne.getLocation().getYaw()));
            Fx.p(stack, Particle.CAMPFIRE_COSY_SMOKE, 1, 0.05, 0.02);
         }

         if (this.age % 10L == 0L) {
            this.updateBar();
         }
      }
   }

   private static Vector rot(Vector v, float yaw) {
      return v.clone().rotateAroundY(-Math.toRadians(yaw));
   }

   private void updateBar() {
      this.bar.progress((float)Math.max(0.0, Math.min(1.0, this.throne.getHealth() / this.throneMax)));
      Set<UUID> now = new HashSet<>();

      for (Player p : this.fighters(56.0)) {
         now.add(p.getUniqueId());
         if (this.barViewers.add(p.getUniqueId())) {
            p.showBossBar(this.bar);
         }
      }

      for (UUID id : new ArrayList<>(this.barViewers)) {
         if (!now.contains(id)) {
            this.barViewers.remove(id);
            Player px = this.boss.getServer().getPlayer(id);
            if (px != null) {
               px.hideBossBar(this.bar);
            }
         }
      }
   }

   private void hideBar() {
      for (UUID id : this.barViewers) {
         Player p = this.boss.getServer().getPlayer(id);
         if (p != null) {
            p.hideBossBar(this.bar);
         }
      }

      this.barViewers.clear();
   }

   private void crack(double amount) {
      if (this.seated && this.throne != null && this.throne.isValid()) {
         this.throne.damage(amount);
         Fx.p(this.throne.getLocation().add(0.0, 1.5, 0.0), Particle.BLOCK, 20, 0.8, 0.1, GoblinKingFight.Material2.PLANKS);
         Fx.sound(this.throne.getLocation(), Sound.BLOCK_WOOD_BREAK, 1.2F, 0.8F);
      }
   }

   private void breakThrone(boolean forced) {
      if (this.seated) {
         this.seated = false;
         this.hideBar();
         Location at = this.throne != null && this.throne.isValid() ? this.throne.getLocation() : this.boss.getLocation();
         if (this.throne != null && this.throne.isValid() && !this.throne.isDead()) {
            this.throne.setHealth(0.0);
         }

         this.boss.setGravity(true);
         this.boss.setAI(true);
         this.boss.teleport(Fx.ground(at.clone().add(0.0, 1.0, 0.0)));
         Rig r = this.rig();
         if (r != null) {
            r.autoWalk();
            if (r.has("throne_break")) {
               r.playOnce("throne_break");
            }
         }

         this.rage = 1.25;
         AttributeInstance speed = this.boss.getAttribute(Attribute.MOVEMENT_SPEED);
         if (speed != null) {
            speed.removeModifier(RAGE);
            speed.addTransientModifier(new AttributeModifier(RAGE, 0.3, Operation.MULTIPLY_SCALAR_1));
         }

         Fx.p(at.clone().add(0.0, 1.5, 0.0), Particle.EXPLOSION, 3, 1.0, 0.0);
         Fx.p(at.clone().add(0.0, 1.2, 0.0), Particle.BLOCK, 60, 1.2, 0.2, GoblinKingFight.Material2.PLANKS);
         Fx.sound(at, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 2.0F, 0.6F);
         Fx.sound(at, Sound.ENTITY_PIGLIN_ANGRY, 2.0F, 0.6F);
         this.later(10, () -> this.title("THE THRONE BREAKS!", forced ? "It could not take the weight any more." : "And now he is really angry."));
         if (!forced) {
            this.later(40, () -> this.say("MY THRONE! You'll pay for that! In GOLD! And in PAIN!"));
         }
      }
   }

   @Override
   void onPhase(int p) {
      if (p == 2) {
         this.breakThrone(true);
      }
   }

   @Override
   void onBossDamaged(EntityDamageEvent e) {
      if (this.seated) {
         this.crack(e.getFinalDamage() * 0.25);
      }
   }

   @Override
   void onPartDeath(LivingEntity part) {
      if (part == this.throne) {
         this.breakThrone(false);
      }
   }

   @Override
   void onEnd() {
      this.hideBar();
      AttributeInstance speed = this.boss.getAttribute(Attribute.MOVEMENT_SPEED);
      if (speed != null) {
         speed.removeModifier(RAGE);
      }
   }

   @Override
   boolean cast(String abilityId, AbilityContext ctx) {
      LivingEntity t = ctx.target() != null ? ctx.target() : this.target();
      switch (abilityId) {
         case "b2_bomb_toss":
            this.bombs((int)ctx.num("count", 3.0), ctx.num("damage", 10.0), ctx.num("radius", 3.2));
            break;
         case "b2_coin_rain":
            Location c = t != null ? t.getLocation() : this.boss.getLocation();
            Moves.coinRain(this, this.boss, c, (int)ctx.num("coins", 14.0), ctx.num("damage", 9.0), ctx.num("radius", 3.0), true);
            if (!this.hinted) {
               this.hinted = true;
               this.later(8, () -> this.say("Shiny! Go on, grab it! ...hehehe."));
            }
            break;
         case "b2_throne_ram":
            if (t == null) {
               return false;
            }

            this.ram(t, ctx.num("distance", 16.0), ctx.num("damage", 12.0), ctx.num("knockback", 1.8));
            break;
         case "b2_belly_flop":
            if (t == null) {
               return false;
            }

            this.flop(t.getLocation(), ctx.num("radius", 6.0), ctx.num("damage", 15.0));
            break;
         case "b2_tantrum":
            this.tantrum((int)ctx.num("duration", 50.0), ctx.num("radius", 4.5), ctx.num("damage", 5.0));
            break;
         default:
            return false;
      }

      return true;
   }

   private void bombs(int count, double damage, double radius) {
      List<Player> fs = this.fighters(32.0);
      if (!fs.isEmpty()) {
         Location hand = this.boss.getLocation().add(0.0, this.boss.getHeight() * 0.9, 0.0);

         for (int k = 0; k < count; k++) {
            Player p = fs.get(k % fs.size());
            double spread = k < fs.size() ? 1.2 : 4.0;
            Location to = Fx.ground(p.getLocation().add((Fx.rnd().nextDouble() - 0.5) * 2.0 * spread, 1.0, (Fx.rnd().nextDouble() - 0.5) * 2.0 * spread));
            this.later(k * 3, () -> Moves.bomb(this, this.boss, hand, to, 18, damage, radius, Color.fromRGB(16742954), land -> {
               if (this.seated && this.throne != null && this.throne.isValid() && this.throne.getLocation().distance(land) <= radius + 1.5) {
                  this.crack(30.0);
                  this.say("OW! Not the throne, you fools! ...wait, I threw that.");
               }
            }));
         }

         Fx.sound(hand, Sound.ENTITY_WITCH_CELEBRATE, 1.4F, 0.7F);
      }
   }

   private void ram(LivingEntity t, double distance, double damage, double knock) {
      LivingEntity mover = (LivingEntity)(this.seated && this.throne != null && this.throne.isValid() ? this.throne : this.boss);
      Location start = mover.getLocation();
      Vector dir = Fx.flat(start, t.getLocation());
      Location end = start.clone().add(dir.clone().multiply(distance));
      Set<UUID> hit = new HashSet<>();
      int warn = 10;
      int run = 14;
      if (mover == this.throne) {
         Rig tr = Moves.rigOf(this.throne);
         if (tr != null && tr.has("ram")) {
            tr.playOnce("ram", warn + 2, null);
         }
      }

      this.every(0, 1, i -> {
         if (!mover.isValid()) {
            return false;
         } else if (i < warn) {
            if (i % 2 == 0) {
               Fx.lane(start.clone().add(0.0, 0.2, 0.0), end.clone().add(0.0, 0.2, 0.0), 1.6, Color.fromRGB(16742954), i >= warn - 4);
            }

            return true;
         } else {
            int s = i - warn;
            Location cur = mover.getLocation();
            Location next = Fx.ground(cur.clone().add(dir.clone().multiply(distance / run)).add(0.0, 1.0, 0.0));
            if (!next.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()) {
               return false;
            } else {
               next.setYaw(Fx.yaw(dir));
               mover.teleport(next);
               Fx.p(next.clone().add(0.0, 0.3, 0.0), Particle.BLOCK, 10, 0.8, 0.1, GoblinKingFight.Material2.DIRT);
               if (s % 3 == 0) {
                  Fx.sound(next, Sound.ENTITY_RAVAGER_STEP, 1.6F, 0.8F);
               }

               Arena.once(hit, Arena.victims(this.boss, next.clone().add(0.0, 1.0, 0.0), 2.2), v -> {
                  this.hit(v, damage);
                  v.setVelocity(dir.clone().multiply(knock).setY(0.55));
                  Fx.sound(v.getLocation(), Sound.ENTITY_RAVAGER_ATTACK, 1.5F, 0.9F);
               });
               return s < run;
            }
         }
      }, null);
      Fx.sound(start, Sound.ENTITY_RAVAGER_ROAR, 1.6F, 1.1F);
   }

   private void flop(Location target, double radius, double damage) {
      Location start = this.boss.getLocation();
      Vector off = target.toVector().subtract(start.toVector()).setY(0);
      if (off.length() > 14.0) {
         off.normalize().multiply(14);
      }

      Location land = Fx.ground(start.clone().add(off).add(0.0, 2.0, 0.0));
      int air = 14;
      this.boss.setAI(false);
      this.boss.setGravity(false);
      this.every(0, 1, i -> {
         if (i % 2 == 0) {
            Fx.warn(land.clone().add(0.0, 0.15, 0.0), radius, GOLD, air - i, air);
         }

         Location p = Fx.arc(start, land, Math.min(1.0, (double)(i + 1) / air), 5.0);
         p.setYaw(this.boss.getLocation().getYaw());
         this.boss.teleport(p);
         if (i + 1 < air) {
            return true;
         } else {
            Fx.p(land.clone().add(0.0, 0.3, 0.0), Particle.EXPLOSION, 3, radius * 0.3, 0.0);
            Fx.p(land.clone().add(0.0, 0.2, 0.0), Particle.BLOCK, 80, radius * 0.45, 0.1, GoblinKingFight.Material2.DIRT);
            Fx.ring(land.clone().add(0.0, 0.3, 0.0), radius, Particle.CLOUD, 32);
            Fx.sound(land, Sound.BLOCK_ANVIL_LAND, 2.0F, 0.5F);
            Fx.sound(land, Sound.ENTITY_GENERIC_EXPLODE, 1.6F, 0.6F);

            for (LivingEntity v : Arena.victims(this.boss, land, radius)) {
               double d = v.getLocation().distance(land);
               this.hit(v, damage * (d < radius * 0.5 ? 1.0 : 0.55));
               Damage.knock(v, land, 1.0, 0.7);
            }

            return false;
         }
      }, () -> {
         if (this.boss.isValid()) {
            this.boss.setGravity(!this.seated);
            this.boss.setAI(!this.seated);
         }
      });
   }

   private void tantrum(int duration, double radius, double damage) {
      Fx.sound(this.boss.getLocation(), Sound.ENTITY_PIGLIN_ANGRY, 2.0F, 0.5F);
      this.every(0, 2, i -> {
         Location c = this.boss.getLocation();
         double a = i * 0.9;

         for (int k = 0; k < 3; k++) {
            double ang = a + k * Math.PI * 2.0 / 3.0;
            Fx.p(c.clone().add(Math.cos(ang) * radius * 0.8, 0.6, Math.sin(ang) * radius * 0.8), Particle.SWEEP_ATTACK, 1, 0.0, 0.0);
         }

         Fx.p(c.clone().add(0.0, 0.2, 0.0), Particle.BLOCK, 6, radius * 0.4, 0.05, GoblinKingFight.Material2.DIRT);
         if (i % 5 == 0) {
            Fx.sound(c, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.4F, 0.6F);

            for (LivingEntity v : Arena.victims(this.boss, c, radius)) {
               this.hit(v, damage);
               Damage.knock(v, c, 0.9, 0.35);
            }
         }

         if (this.boss instanceof Mob m && m.getTarget() != null && i % 5 == 0) {
            this.boss.setVelocity(Fx.flat(c, m.getTarget().getLocation()).multiply(0.35));
         }

         return i * 2 < duration;
      }, null);
   }

   private static final class Material2 {
      static final BlockData PLANKS = Material.SPRUCE_PLANKS.createBlockData();
      static final BlockData DIRT = Material.COARSE_DIRT.createBlockData();
   }
}
