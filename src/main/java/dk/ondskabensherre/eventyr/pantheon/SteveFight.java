package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.awaken.Awakening;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.mythic.CombatFeedback;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Feral Steve, the Pantheon's final god (STEVE_FINAL.md). Owned by GodFight once the feral cinematic ends; GodFight
 * keeps the boss bar, cameras, skies, music hand-off, contributions and the death scene, this class owns the five
 * phases, every attack, the awakening gate and every temporary entity/block. close() is idempotent and restores all.
 */
final class SteveFight {
   static final double[] GATES = new double[]{0.80, 0.60, 0.42, 0.25};
   static final String[] PHASES = new String[]{"The Default Player", "Survival Mode", "PvP God", "Creative Mode", "The Last Player"};
   static final double COLLAPSE_AT = 0.12;
   static final int ENRAGE_AFTER = 20 * 60 * 20;
   static final int MAX_DISPLAYS = 72;
   static final int DRAW_BUDGET = 240;
   static final double LETHAL = PantheonBalance.STEVE_DAMAGE;
   // Awakening gate (STEVE_FINAL.md "The gate").
   static final double UNAWAKENED_MULT = 0.05;
   static final double UNAWAKENED_HIT_CAP = 6.0;
   static final double UNAWAKENED_SECOND_CAP = 20.0;
   static final double AWAKENED_MULT = 2.0;
   static final double ASCENDED_MULT = 3.0;
   static final double AWAKENED_HIT_CAP = 0.01;
   static final double AWAKENED_SECOND_CAP = 0.02;
   static final double REGEN_PER_SECOND = 0.00025;
   static final int REGEN_GRACE = 200;
   static final int WALL = 0x8A8A8A;
   final GodFight f;
   final World world;
   final Location home;
   final SteveBlocks blocks;
   final Random random = new Random();
   final SteveBrain brain;
   final List<SteveFight.Hazard> hazards = new ArrayList<>();
   final List<SteveFight.Later> tasks = new ArrayList<>();
   final List<Display> displays = new ArrayList<>();
   final List<SteveFight.Echo> echoes = new ArrayList<>();
   final List<SteveFight.Clone> clones = new ArrayList<>();
   final List<Block> cover = new ArrayList<>();
   final Map<UUID, double[]> windows = new HashMap<>();
   final int start;
   int phase;
   int transition = -1;
   int busyUntil;
   int nextAt;
   int lastAwakened = -100000;
   int shieldUntil = -1;
   int shieldHits;
   int stunUntil = -1;
   int offlineUntil = -1;
   int swingAt;
   int collapseAt = -1;
   int warded;
   String last = "";
   String last2 = "";
   int rageUntil = -1;
   int rageNext = -1;
   SteveFight.Motion motion;
   SteveFight.Wall wall;
   ItemDisplay held;
   ItemDisplay shield;
   boolean collapse;
   boolean closed;
   final boolean[] sectorOpen = new boolean[6];

   SteveFight(GodFight f) {
      this.f = f;
      this.home = f.home.clone();
      this.world = this.home.getWorld();
      this.blocks = new SteveBlocks(this.world);
      this.brain = new SteveBrain(this);
      this.start = f.age;
      this.nextAt = f.age + 40;
      // Counts as a boss for every boss check (Apocalypse 75% boss reduction, TimeStop, CombatFeedback).
      f.base.getPersistentDataContainer().set(BossModule.BOSS, PersistentDataType.BYTE, (byte)1);
      this.hold(new ItemStack(Material.DIAMOND_SWORD));
      f.bar.setColor(BarColor.WHITE);
   }

   // ------------------------------------------------------------------ tick

   String title() {
      String s = "Steve - " + PHASES[this.phase];
      if (this.collapse) {
         s = s + " - THE HALL FALLS";
      }

      if (this.enraged()) {
         s = s + " - HARD MODE";
      }

      if (this.f.age - this.lastAwakened > REGEN_GRACE) {
         s = s + " [warded: only the awakened wound him]";
      }

      return s + (this.f.practice ? " [PRACTICE - NO LOOT]" : "");
   }

   /** The bar fills over two seconds after the punch, then shows real HP. */
   double barProgress() {
      return Math.min(this.f.hp / this.f.max, (this.f.age - this.start) / 40.0);
   }

   boolean enraged() {
      return this.f.age - this.start > ENRAGE_AFTER;
   }

   boolean vulnerable() {
      return !this.closed && this.transition < 0 && this.f.age >= this.offlineUntil;
   }

   void tick(List<Player> players, List<Player> viewers) {
      if (!this.closed) {
         int age = this.f.age;
         this.blocks.tick();
         this.brain.sense(players, age);
         this.runTasks(age);
         this.regen(viewers);
         this.moveTick(age);
         this.heldTick(age);
         this.drawHazards(viewers, age);
         this.fireHazards(players, viewers, age);
         this.wallTick(players, viewers, age);
         this.echoes.removeIf(e -> {
            e.tick(players, age);
            return e.closed;
         });
         this.clones.removeIf(c -> c.closed || !c.body.isValid());
         this.collapseTick(players, viewers, age);
         if (this.shield != null && age >= this.shieldUntil) {
            this.dropShield(viewers, false);
         }

         if (this.transition >= 0) {
            this.transitionTick(viewers, age);
         } else {
            double frac = this.f.hp / this.f.max;
            int wanted = 0;

            while (wanted < GATES.length && frac <= GATES[wanted]) {
               wanted++;
            }

            if (wanted > this.phase) {
               this.beginTransition(wanted, viewers);
            } else {
               if (this.phase >= 2 && this.rageNext > 0 && age >= this.rageNext) {
                  this.rageNext = age + 700 + this.random.nextInt(400);
                  this.rage(viewers, 120, this.random.nextBoolean() ? "stop running" : "1v" + players.size() + " me");
               }

               if (age < this.rageUntil && age % 4 == 0) {
                  this.world.spawnParticle(Particle.ANGRY_VILLAGER, this.f.base.getLocation().add(0.0, 2.1, 0.0), 1, 0.3, 0.2, 0.3, 0.0);
               }

               if (this.phase == 4 && !this.collapse && frac <= COLLAPSE_AT) {
                  this.startCollapse(viewers);
               }

               if (!players.isEmpty() && age >= this.offlineUntil && age >= this.stunUntil) {
                  if (age >= this.busyUntil && age >= this.nextAt) {
                     this.attack(players, viewers);
                  } else if (age >= this.busyUntil) {
                     this.chase(players, viewers, age);
                  }
               }
            }
         }
      }
   }

   void regen(List<Player> viewers) {
      if (this.f.age % 20 == 0 && this.f.death < 0 && this.f.age - this.lastAwakened > REGEN_GRACE && this.f.hp < this.f.max) {
         this.f.hp = Math.min(this.f.max, this.f.hp + this.f.max * REGEN_PER_SECOND);
         if (++this.warded % 6 == 0) {
            for (Player p : viewers) {
               p.spawnParticle(Particle.HAPPY_VILLAGER, this.f.base.getLocation().add(0.0, 1.2, 0.0), 6, 0.4, 0.6, 0.4, 0.0);
            }
         }
      }
   }

   // ------------------------------------------------------------------ damage + gate

   boolean owns(Entity e) {
      for (SteveFight.Echo x : this.echoes) {
         if (x.body == e) {
            return true;
         }
      }

      for (SteveFight.Clone c : this.clones) {
         if (c.body == e) {
            return true;
         }
      }

      return false;
   }

   static boolean axe(Player p) {
      ItemStack hand = p.getInventory().getItemInMainHand();
      if (hand.getType().name().endsWith("_AXE")) {
         return true;
      } else {
         var def = dk.ondskabensherre.eventyr.item.ItemModule.defOf(hand);
         return def != null && def.type != null && def.type.toLowerCase().contains("axe") && !def.type.toLowerCase().contains("pickaxe");
      }
   }

   /** The awakening gate: what a hit of {@code amount} from {@code p} is actually worth against Steve and his echoes. */
   double gate(Player p, double amount) {
      int tier = Awakening.tier(p);
      double mult = tier >= 2 ? ASCENDED_MULT : (tier >= 1 ? AWAKENED_MULT : UNAWAKENED_MULT);
      double hitCap = tier >= 1 ? this.f.max * AWAKENED_HIT_CAP : UNAWAKENED_HIT_CAP;
      double secondCap = tier >= 1 ? this.f.max * AWAKENED_SECOND_CAP : UNAWAKENED_SECOND_CAP;
      double d = Math.min(amount * mult, hitCap);
      double[] w = this.windows.computeIfAbsent(p.getUniqueId(), k -> new double[]{this.f.age, 0.0});
      if (this.f.age - w[0] >= 20.0) {
         w[0] = this.f.age;
         w[1] = 0.0;
      }

      d = Math.max(0.0, Math.min(d, secondCap - w[1]));
      w[1] += d;
      if (tier >= 1 && d > 0.0) {
         this.lastAwakened = this.f.age;
      }

      return d;
   }

   void damage(Entity victim, Player p, double amount, boolean projectile) {
      for (SteveFight.Clone c : this.clones) {
         if (c.body == victim) {
            c.pop();
            return;
         }
      }

      for (SteveFight.Echo e : this.echoes) {
         if (e.body == victim) {
            double dealt = this.gate(p, amount);
            if (dealt > 0.0) {
               e.hp -= dealt;
               this.f.contributions.merge(p.getUniqueId(), dealt, Double::sum);
               e.rig.hurt();
               CombatFeedback.show(p, e.body, dealt);
               if (e.hp <= 0.0) {
                  e.shatter();
               }
            }

            return;
         }
      }

      if (victim == this.f.base) {
         if (!this.vulnerable()) {
            p.sendActionBar(Component.text("Steve cannot be hurt right now.", NamedTextColor.GRAY));
         } else {
            this.f.scale(p);
            if (this.shield != null) {
               if (axe(p) || Awakening.tier(p) >= 1 && amount >= 40.0) {
                  this.shieldHits++;
                  this.world.playSound(this.f.base.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0F, 0.6F + this.shieldHits * 0.15F);
                  if (this.shieldHits >= 3) {
                     this.dropShield(this.f.audience(), true);
                  } else {
                     p.sendActionBar(Component.text("Shield cracking " + this.shieldHits + "/3", NamedTextColor.YELLOW));
                  }

                  return;
               }

               amount *= 0.1;
               this.world.playSound(this.f.base.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0F, 0.8F);
            }

            if (this.f.age < this.stunUntil) {
               amount *= 1.5;
            }

            if (!this.echoes.isEmpty()) {
               amount *= 0.3;
            }

            double dealt = Math.min(this.gate(p, amount), this.f.hp);
            if (dealt > 0.0) {
               this.f.hp = Math.max(0.0, this.f.hp - dealt);
               this.f.contributions.merge(p.getUniqueId(), dealt, Double::sum);
               this.f.rig.hurt();
               CombatFeedback.show(p, this.f.base, dealt);
            }

            this.brain.hurtBy(p, amount, projectile);
            // Burst rage: 3% of his pool in raw damage from one player inside the newest 5 s bucket.
            SteveBrain.Read r = this.brain.read(p);
            if (r.dmg[r.bucket] > this.f.max * 0.03 && this.f.age >= this.rageUntil + 200) {
               this.rage(this.f.audience(), 120, ">:(");
            }

            if (Awakening.tier(p) <= 0 && this.f.age % 40 == 0) {
               p.sendActionBar(Component.text("Your blow barely scratches him. Only the awakened can wound Steve.", NamedTextColor.DARK_GRAY));
            }
         }
      }
   }

   /** Steve's own damage, after the awakening defense and Hard Mode. dmg >= 200 is a telegraphed one-shot. */
   void hurt(Player p, double dmg, double knock, Location from) {
      if (!p.isDead()) {
         int tier = Awakening.tier(p);
         double scale = this.enraged() ? 1.5 : 1.0;
         p.setNoDamageTicks(0);
         if (dmg >= 200.0) {
            AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
            double hp = a == null ? 20.0 : a.getValue();
            double amount = tier >= 2 ? hp * 0.3 : (tier >= 1 ? hp * 0.45 : Math.max(dmg, hp * 6.0));
            p.damage(amount * (tier >= 1 ? scale : 1.0), DamageSource.builder(DamageType.MAGIC).withCausingEntity(this.f.base).withDirectEntity(this.f.base).build());
         } else {
            double m = tier >= 2 ? 0.35 : (tier >= 1 ? 0.5 : 1.0);
            p.damage(dmg * m * scale, DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(this.f.base).withDirectEntity(this.f.base).build());
         }

         if (knock > 0.0 && from != null && !p.isDead()) {
            Vector v = p.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (v.lengthSquared() < 1.0E-4) {
               v = new Vector(this.random.nextDouble() - 0.5, 0.0, this.random.nextDouble() - 0.5);
            }

            p.setVelocity(p.getVelocity().add(v.normalize().multiply(knock).setY(0.35)));
         }
      }
   }

   // ------------------------------------------------------------------ hazards (every attack is one of these)

   SteveFight.Hazard hazard(GodShape shape, int warn, double dmg, int color, Sound sound) {
      SteveFight.Hazard h = new SteveFight.Hazard(shape, this.f.age, this.f.age + Math.max(8, warn), dmg, color, sound);
      h.y = this.home.getY();
      if (this.hazards.size() < 40) {
         this.hazards.add(h);
      }

      return h;
   }

   void drawHazards(List<Player> viewers, int age) {
      if (age % 3 == 0 && !this.hazards.isEmpty()) {
         List<double[]> pts = new ArrayList<>();
         List<SteveFight.Hazard> owners = new ArrayList<>();

         for (SteveFight.Hazard h : this.hazards) {
            if (age < h.fireAt || h.until > age) {
               boolean lethal = h.dmg >= 200.0;
               for (double[] m : h.shape.outline()) {
                  pts.add(m);
                  owners.add(h);
               }

               // Growing inner ring: reaches the edge exactly when the circle fires.
               if (h.shape.kind() == GodShape.Kind.CIRCLE && age < h.fireAt) {
                  double t = (double)(age - h.castAt) / Math.max(1, h.fireAt - h.castAt);
                  double r = h.shape.a() * Math.min(1.0, t);
                  for (int i = 0; i < (lethal ? 24 : 12); i++) {
                     double a = i * Math.PI * 2.0 / (lethal ? 24 : 12);
                     pts.add(new double[]{h.shape.x() + Math.cos(a) * r, h.shape.z() + Math.sin(a) * r});
                     owners.add(h);
                  }
               }
            }
         }

         int stride = Math.max(1, (pts.size() + DRAW_BUDGET - 1) / DRAW_BUDGET);

         for (Player p : viewers) {
            for (int i = 0; i < pts.size(); i += stride) {
               SteveFight.Hazard h = owners.get(i);
               double[] m = pts.get(i);
               PantheonAtmosphere.dust(p, new Location(this.world, m[0], h.y + 0.15, m[1]), h.color, h.dmg >= 200.0 ? 1.8F : 1.2F);
            }
         }
      }
   }

   void fireHazards(List<Player> players, List<Player> viewers, int age) {
      Iterator<SteveFight.Hazard> it = this.hazards.iterator();

      while (it.hasNext()) {
         SteveFight.Hazard h = it.next();
         boolean due = age == h.fireAt || h.until > 0 && age >= h.fireAt && age <= h.until && (age - h.fireAt) % h.period == 0;
         if (age >= h.fireAt && !h.fired) {
            h.fired = true;
            if (h.onFire != null) {
               this.safe(h.onFire);
            }

            if (h.sound != null) {
               this.world.playSound(new Location(this.world, h.shape.x(), h.y, h.shape.z()), h.sound, SoundCategory.HOSTILE, 1.4F, h.pitch);
            }

            due = true;
         }

         if (due && h.dmg > 0.0) {
            for (Player p : players) {
               Location at = p.getLocation();
               if (h.shape.contains(at.getX(), at.getZ())
                  && at.getY() >= h.y - 0.6
                  && at.getY() <= h.y + h.height
                  && (!h.los || this.f.base.hasLineOfSight(p))
                  && (h.until > 0 || h.hit.add(p.getUniqueId()))) {
                  this.hurt(p, h.dmg, h.knock, h.from == null ? new Location(this.world, h.shape.x(), h.y, h.shape.z()) : h.from);
                  if (h.fire > 0) {
                     p.setFireTicks(Math.max(p.getFireTicks(), h.fire));
                  }

                  if (h.push != null) {
                     p.setVelocity(p.getVelocity().add(h.push));
                  }
               }
            }
         }

         if (age >= h.fireAt && age >= h.until) {
            it.remove();
         }
      }
   }

   // ------------------------------------------------------------------ helpers

   void later(int delay, Runnable r) {
      this.tasks.add(new SteveFight.Later(this.f.age + Math.max(1, delay), r));
   }

   void runTasks(int age) {
      if (!this.tasks.isEmpty()) {
         List<SteveFight.Later> due = new ArrayList<>();
         this.tasks.removeIf(t -> {
            if (t.at <= age) {
               due.add(t);
               return true;
            } else {
               return false;
            }
         });

         for (SteveFight.Later t : due) {
            if (this.closed) {
               return;
            }

            this.safe(t.run);
         }
      }
   }

   void safe(Runnable r) {
      try {
         r.run();
      } catch (RuntimeException ex) {
         Eventyr.get().getLogger().log(Level.WARNING, "Steve step failed", (Throwable)ex);
      }
   }

   Location ground(double x, double z) {
      return new Location(this.world, x, this.home.getY(), z);
   }

   Location clampArena(Location at, double r) {
      double dx = at.getX() - this.home.getX();
      double dz = at.getZ() - this.home.getZ();
      double d = Math.hypot(dx, dz);
      if (d > r) {
         at.setX(this.home.getX() + dx / d * r);
         at.setZ(this.home.getZ() + dz / d * r);
      }

      return at;
   }

   Vector dir(Location from, Location to) {
      Vector d = to.toVector().subtract(from.toVector()).setY(0);
      return d.lengthSquared() < 1.0E-4 ? new Vector(0, 0, 1) : d.normalize();
   }

   /** The brain's committed target most of the time, someone else now and then so nobody is ever safe. */
   Player pick(List<Player> players) {
      return this.random.nextDouble() < 0.7 ? this.brain.target(players) : players.get(this.random.nextInt(players.size()));
   }

   /** Telegraph spot for a ground attack on p: led by their velocity for half the warning (max 5 blocks). */
   Location aim(Player p, int warn) {
      return this.clampArena(this.brain.lead(p, warn / 2), 31.0);
   }

   Player nearest(List<Player> players) {
      Location at = this.f.base.getLocation();
      return players.stream().min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at))).orElse(players.getFirst());
   }

   Player farthest(List<Player> players) {
      Location at = this.f.base.getLocation();
      return players.stream().max(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at))).orElse(players.getFirst());
   }

   void face(Location at) {
      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, at);
      b.setDirection(d);
      this.f.base.setRotation(b.getYaw(), 0.0F);
      this.f.rig.look(at.clone().add(0.0, 1.0, 0.0));
   }

   void teleport(Location to) {
      Location b = to.clone();
      b.setYaw(this.f.base.getLocation().getYaw());
      this.f.base.teleport(b);
   }

   void leap(Location to, int dur, double arc) {
      this.motion = new SteveFight.Motion(this.f.base.getLocation(), to.clone(), this.f.age, Math.max(1, dur), arc);
      this.face(to);
   }

   void moveTick(int age) {
      if (this.motion != null) {
         double t = Math.min(1.0, (double)(age - this.motion.start) / this.motion.dur);
         Location a = this.motion.from;
         Location b = this.motion.to;
         Location at = new Location(
            this.world, a.getX() + (b.getX() - a.getX()) * t, a.getY() + (b.getY() - a.getY()) * t + Math.sin(t * Math.PI) * this.motion.arc, a.getZ() + (b.getZ() - a.getZ()) * t
         );
         this.teleport(at);
         if (age % 2 == 0) {
            this.world.spawnParticle(Particle.CLOUD, at.clone().add(0.0, 0.3, 0.0), 1, 0.1, 0.1, 0.1, 0.0);
         }

         if (t >= 1.0) {
            this.motion = null;
         }
      }
   }

   void chase(List<Player> players, List<Player> viewers, int age) {
      Player p = this.brain.target(players);
      Location b = this.f.base.getLocation();
      double dist = p.getLocation().toVector().subtract(b.toVector()).setY(0).length();
      if (b.getY() > this.home.getY() + 0.5 && this.motion == null) {
         this.leap(this.ground(b.getX(), b.getZ()), 10, 0.0);
      } else if (this.motion == null) {
         Vector step = this.brain.step(p, age, this.phase);
         Location to = b.clone().add(step);
         to.setY(this.home.getY());
         if (step.lengthSquared() > 1.0E-4 && GodFight.horizontal(to, this.home) <= 30.0 && to.getBlock().isPassable()) {
            this.teleport(to);
            this.f.rig.setWalking(true);
         } else {
            this.f.rig.setWalking(false);
         }

         this.face(p.getLocation());
         // Rushing someone who eats or drinks: a jump crit as soon as he is in reach.
         if (age < this.brain.rushUntil && dist < 7.0 && age + 4 >= this.nextAt - 20) {
            this.nextAt = age;
         }
      }

      // Hugging him is never free: a quick, short-telegraphed swing punishes anyone inside 3.4 blocks.
      if (dist < 3.4 && age >= this.swingAt) {
         this.swingAt = age + 26;
         Vector fv = this.dir(b, p.getLocation());
         this.hazard(new GodShape(GodShape.Kind.HALF, b.getX(), b.getZ(), fv.getX(), fv.getZ(), -0.5, 4.2), 12, 16.0, 0xF0F0F0, null).sound(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0F)
            .knock(0.6);
         this.f.rig.playOnce("strike_0");
      }
   }

   // ------------------------------------------------------------------ displays

   BlockDisplay block(Location at, Material m, float sx, float sy, float sz, int glow) {
      if (this.displays.size() >= MAX_DISPLAYS) {
         return null;
      } else {
         BlockDisplay d = this.world.spawn(at, BlockDisplay.class, e -> {
            e.setBlock(m.createBlockData());
            e.setTransformation(new Transformation(new Vector3f(-sx / 2.0F, 0.0F, -sz / 2.0F), new AxisAngle4f(), new Vector3f(sx, sy, sz), new AxisAngle4f()));
            e.setPersistent(false);
            e.addScoreboardTag(PantheonModule.PROP);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTeleportDuration(2);
            if (glow >= 0) {
               e.setGlowing(true);
               e.setGlowColorOverride(Color.fromRGB(glow));
            }
         });
         this.displays.add(d);
         return d;
      }
   }

   ItemDisplay item(Location at, ItemStack stack, float scale) {
      if (this.displays.size() >= MAX_DISPLAYS) {
         return null;
      } else {
         ItemDisplay d = this.world.spawn(at, ItemDisplay.class, e -> {
            e.setItemStack(stack);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
            e.setPersistent(false);
            e.addScoreboardTag(PantheonModule.PROP);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTeleportDuration(2);
         });
         this.displays.add(d);
         return d;
      }
   }

   void drop(Display d) {
      if (d != null) {
         this.displays.remove(d);
         d.remove();
      }
   }

   void dropLater(Display d, int ticks) {
      if (d != null) {
         this.later(ticks, () -> this.drop(d));
      }
   }

   /** Lob a display from Steve's hand to a point (teleport interpolation does the arc-less flight). */
   void lob(Display d, Location to, int ticks) {
      if (d != null) {
         d.setTeleportDuration(Math.min(59, ticks));
         this.later(1, () -> {
            if (d.isValid()) {
               d.teleport(to);
            }
         });
      }
   }

   void hold(ItemStack stack) {
      this.drop(this.held);
      this.held = this.item(this.hand("arm_r"), stack, 0.7F);
   }

   Location hand(String bone) {
      return this.f.rig.bone(bone).add(0.0, -0.6, 0.0);
   }

   void heldTick(int age) {
      if (age % 2 == 0) {
         if (this.held != null && this.held.isValid()) {
            this.held.teleport(this.hand("arm_r"));
         }

         if (this.shield != null && this.shield.isValid()) {
            this.shield.teleport(this.hand("arm_l"));
         }
      }
   }

   void say(List<Player> viewers, String move, String hint) {
      Component c = Component.text(move, NamedTextColor.WHITE).append(Component.text(" - " + hint, NamedTextColor.GRAY));
      for (Player p : viewers) {
         p.sendActionBar(c);
      }
   }

   void shake(List<Player> viewers) {
      for (Player p : viewers) {
         p.sendHurtAnimation(this.random.nextFloat() * 360.0F);
      }
   }

   void chat(List<Player> viewers, String text, NamedTextColor color) {
      for (Player p : viewers) {
         p.sendMessage(Component.text(text, color));
      }
   }

   // ------------------------------------------------------------------ attack selection

   void attack(List<Player> players, List<Player> viewers) {
      String[] pool = switch (this.phase) {
         case 0 -> new String[]{"crit", "crit", "bridge", "pillar", "combo", "combo", "punch"};
         case 1 -> new String[]{"tnt", "crystal", "lava", "water", "crossbow", "crossbow", "crit", "combo", "punch"};
         case 2 -> new String[]{"shield", "pearl", "pearl", "critchain", "steal", "combo", "crossbow", "punch"};
         case 3 -> new String[]{"cage", "fillwall", "anvils", "anvils", "crossbow", "pearl", "tnt"};
         default -> new String[]{"lag", "clones", "killaura", "reconnect", "combo", "tnt", "fillwall", "critchain", "anvils"};
      };
      List<String> allowed = List.of(pool);
      String move = this.brain.situational(players, this.phase, allowed, this.f.age);
      // Situational picks win 65% of the time so he reads the room but never becomes a lookup table.
      if (move == null || this.random.nextDouble() > 0.65 || move.equals(this.last) && move.equals(this.last2)) {
         move = pool[this.random.nextInt(pool.length)];
         if (move.equals(this.last) || move.equals(this.last2)) {
            move = pool[this.random.nextInt(pool.length)];
         }
      }

      if (this.phase == 2 && this.shield == null && this.shieldUntil < 0) {
         move = "shield";
      }

      if (move.equals("fillwall") && this.wall != null || move.equals("shield") && this.shield != null) {
         move = "combo";
      }

      this.last2 = this.last;
      this.last = move;
      this.f.rig.setWalking(false);

      int dur = switch (move) {
         case "crit" -> this.crit(players, viewers, 1);
         case "critchain" -> this.crit(players, viewers, 3);
         case "bridge" -> this.bridge(players, viewers);
         case "pillar" -> this.pillar(players, viewers);
         case "combo" -> this.combo(players, viewers);
         case "punch" -> this.punch(players, viewers);
         case "tnt" -> this.tnt(players, viewers);
         case "crystal" -> this.crystal(players, viewers);
         case "lava" -> this.lava(players, viewers);
         case "water" -> this.water(players, viewers);
         case "crossbow" -> this.crossbow(players, viewers);
         case "shield" -> this.raiseShield(viewers);
         case "pearl" -> this.pearl(players, viewers);
         case "steal" -> this.steal(players, viewers);
         case "cage" -> this.cage(players, viewers);
         case "fillwall" -> this.fillWall(players, viewers);
         case "anvils" -> this.anvils(players, viewers);
         case "lag" -> this.lag(players, viewers);
         case "clones" -> this.desync(players, viewers);
         case "killaura" -> this.killaura(viewers);
         case "reconnect" -> this.reconnect(players, viewers);
         case "cover" -> this.cover(players, viewers);
         case "juggle" -> this.juggle(players, viewers);
         case "bait" -> this.bait(players, viewers);
         case "hunt" -> this.hunt(players, viewers);
         default -> 20;
      };
      int[] gaps = new int[]{28, 24, 20, 18, 14};
      // Cadence varies 0.6x..1.4x so the rhythm cannot be counted; every telegraph keeps its full length.
      double g = gaps[this.phase]
         * (this.enraged() ? 0.7 : 1.0)
         * (this.collapse ? 0.75 : 1.0)
         * (this.f.age < this.rageUntil ? 0.5 : 1.0)
         * (0.6 + this.random.nextDouble() * 0.8);
      // From Survival Mode on he layers a second, cheaper telegraphed attack on top of the main one.
      double[] overlap = new double[]{0.0, 0.1, 0.3, 0.45, 0.6};
      if (this.random.nextDouble() < overlap[this.phase] * (this.f.age < this.rageUntil ? 1.5 : 1.0)) {
         this.later(6 + this.random.nextInt(14), () -> this.overlay(this.f.fighters()));
      }

      this.busyUntil = this.f.age + dur;
      this.nextAt = this.busyUntil + (int)g;
   }

   // ------------------------------------------------------------------ phase 1: the default player

   int crit(List<Player> players, List<Player> viewers, int count) {
      this.say(viewers, count > 1 ? "Crit Chain" : "Sprint-Jump Crit", "he lands where the ring closes - step out");

      for (int i = 0; i < count; i++) {
         int delay = i * 24;
         this.later(delay + 1, () -> {
            List<Player> now = this.f.fighters();
            if (!now.isEmpty()) {
               Location t = this.aim(this.pick(now), 24);
               SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.2, 0.0), 24, 38.0, 0xFFFFFF, null)
                  .sound(Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8F)
                  .knock(0.9);
               h.onFire = () -> {
                  this.world.spawnParticle(Particle.CRIT, t.clone().add(0.0, 0.4, 0.0), 40, 1.6, 0.3, 1.6, 0.3);
                  this.f.rig.playOnce("strike_0");
               };
               this.later(12, () -> this.leap(t, 12, 3.5));
               this.f.rig.playSpan("windup_0", 12);
            }
         });
      }

      return count * 24 + 16;
   }

   int bridge(List<Player> players, List<Player> viewers) {
      Player target = this.pick(players);
      Location s = this.f.base.getLocation();
      s.setY(this.home.getY());
      Vector d = this.dir(s, target.getLocation());
      int len = 22;
      this.say(viewers, "Speedbridge", "he builds a bridge, then sprints down it - get off the line");
      this.f.rig.playSpan("crouch", 30);
      List<Block> placed = new ArrayList<>();

      for (int i = 1; i <= len; i++) {
         int step = i;
         this.later(step + 2, () -> {
            Location at = s.clone().add(d.clone().multiply(step));
            if (GodFight.horizontal(at, this.home) <= 33.0) {
               Block b = at.getBlock();
               if (SteveBlocks.free(b) && this.blocks.set(b, Material.COBBLESTONE)) {
                  placed.add(b);
                  this.world.playSound(at, Sound.BLOCK_STONE_PLACE, 0.8F, 1.2F);
               }
            }
         });
      }

      Location mid = s.clone().add(d.clone().multiply(len / 2.0));
      SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.LANE, mid.getX(), mid.getZ(), d.getX(), d.getZ(), 1.7, len / 2.0), 36, 48.0, 0xC0C0C0, null)
         .sound(Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.7F)
         .knock(1.2);
      h.height = 4.0;
      h.onFire = () -> {
         Location end = this.clampArena(s.clone().add(d.clone().multiply(len)), 30.0);
         end.setY(this.home.getY() + 1.0);
         this.leap(end, 8, 0.3);
         this.f.rig.playOnce("strike_1");
      };
      this.later(110, () -> this.blocks.restore(placed));
      return 50;
   }

   int pillar(List<Player> players, List<Player> viewers) {
      Location s = this.f.base.getLocation();
      s.setY(this.home.getY());
      Block foot = s.getBlock();
      List<Block> placed = new ArrayList<>();
      this.say(viewers, "Pillar Up", "arrows rain on the marked circles - and he lands hard");
      this.hold(new ItemStack(Material.BOW));
      int height = 5;

      for (int i = 0; i < height; i++) {
         int k = i;
         this.later(i * 3 + 1, () -> {
            Block b = foot.getRelative(0, k, 0);
            if (SteveBlocks.free(b) && this.blocks.set(b, Material.DIRT)) {
               placed.add(b);
            }

            this.teleport(s.clone().add(0.0, k + 1.05, 0.0));
            this.world.playSound(s, Sound.BLOCK_GRAVEL_PLACE, 1.0F, 1.0F);
            this.f.rig.playOnce("pillar");
         });
      }

      for (int v = 0; v < 3; v++) {
         this.later(height * 3 + 6 + v * 22, () -> {
            this.f.rig.playSpan("bow", 20);
            for (Player p : this.f.fighters()) {
               Location t = this.aim(p, 20);
               SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 2.4, 0.0), 20, 22.0, 0xE0E0E0, null)
                  .sound(Sound.ENTITY_ARROW_HIT, 1.0F);
               h.los = true;
               h.onFire = () -> this.trail(this.f.base.getLocation().add(0.0, 1.5, 0.0), new Location(this.world, h.shape.x(), this.home.getY(), h.shape.z()), Particle.CRIT);
            }

            this.world.playSound(this.f.base.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1.2F, 1.0F);
         });
      }

      int down = height * 3 + 6 + 3 * 22 + 4;
      Player t = this.pick(players);
      this.later(down - 26, () -> {
         Location at = this.clampArena(t.getLocation().clone(), 30.0);
         at.setY(this.home.getY());
         SteveFight.Hazard land = this.hazard(new GodShape(GodShape.Kind.CIRCLE, at.getX(), at.getZ(), 0.0, 1.0, 4.5, 0.0), 26, 36.0, 0xFFFFFF, null)
            .sound(Sound.ENTITY_GENERIC_BIG_FALL, 0.6F)
            .knock(1.0);
         land.onFire = () -> this.world.spawnParticle(Particle.BLOCK, at.clone().add(0.0, 0.2, 0.0), 60, 2.0, 0.2, 2.0, 0.0, Material.DIRT.createBlockData());
         this.later(4, () -> {
            this.blocks.restore(placed);
            this.leap(at, 22, 2.0);
            this.hold(new ItemStack(Material.DIAMOND_SWORD));
         });
      });
      return down + 10;
   }

   void trail(Location a, Location b, Particle p) {
      Vector d = b.toVector().subtract(a.toVector());
      double len = d.length();
      if (len > 0.1) {
         d.multiply(1.0 / len);

         for (double s = 0.0; s < len; s += 0.8) {
            this.world.spawnParticle(p, a.clone().add(d.clone().multiply(s)), 1, 0.0, 0.0, 0.0, 0.0);
         }
      }
   }

   int combo(List<Player> players, List<Player> viewers) {
      this.say(viewers, "Sword Combo", "three swings in front of him - get behind or away");

      for (int i = 0; i < 3; i++) {
         this.later(i * 16 + 1, () -> {
            List<Player> now = this.f.fighters();
            if (!now.isEmpty()) {
               Player p = this.nearest(now);
               Location b = this.f.base.getLocation();
               if (b.distanceSquared(p.getLocation()) > 25.0) {
                  Location to = this.clampArena(p.getLocation().clone().add(this.dir(p.getLocation(), b).multiply(2.0)), 30.0);
                  to.setY(this.home.getY());
                  this.leap(to, 6, 0.6);
                  b = to;
               }

               Vector d = this.dir(b, p.getLocation());
               this.face(p.getLocation());
               this.hazard(new GodShape(GodShape.Kind.HALF, b.getX(), b.getZ(), d.getX(), d.getZ(), -0.5, 5.0), 14, 22.0, 0xF0F0F0, null)
                  .sound(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9F)
                  .knock(0.7).onFire = () -> this.f.rig.playOnce("strike_0");
            }
         });
      }

      return 52;
   }

   int punch(List<Player> players, List<Player> viewers) {
      Player p = this.brain.target(players);
      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, this.brain.lead(p, 20));
      Location mid = b.clone().add(d.clone().multiply(10.0));
      this.face(p.getLocation());
      this.say(viewers, "ONE PUNCH", "the red lane kills - leave it");
      this.f.rig.playSpan("windup_1", 50);
      this.hazard(new GodShape(GodShape.Kind.LANE, mid.getX(), mid.getZ(), d.getX(), d.getZ(), 1.9, 10.0), 50, LETHAL, 0xFF2020, null)
         .sound(Sound.ENTITY_GENERIC_EXPLODE, 0.5F)
         .knock(2.0).onFire = () -> {
         this.f.rig.playOnce("strike_1");
         this.trail(b.clone().add(0.0, 1.0, 0.0), mid.clone().add(d.clone().multiply(10.0)).add(0.0, 1.0, 0.0), Particle.SONIC_BOOM);
         this.shake(this.f.audience());
      };
      return 60;
   }

   // ------------------------------------------------------------------ AI reactions (any phase)

   /** Ranged pressure: he blocks up like a real player (3x2 cobblestone toward the archer), then pearls onto them. */
   int cover(List<Player> players, List<Player> viewers) {
      Player archer = players.stream().filter(p -> p.getUniqueId().equals(this.brain.archer)).findFirst().orElse(this.farthest(players));
      Location b = this.f.base.getLocation();
      b.setY(this.home.getY());
      Vector d = this.dir(b, archer.getLocation());
      Vector side = new Vector(-d.getZ(), 0.0, d.getX());
      Location c = b.clone().add(d.clone().multiply(2.0));
      List<Block> placed = new ArrayList<>();
      this.say(viewers, "Blocks Up", "arrows will not work - he is coming for " + archer.getName());
      this.f.rig.playSpan("crouch", 10);

      for (int sx = -1; sx <= 1; sx++) {
         for (int y = 0; y < 2; y++) {
            int k = (sx + 1) * 2 + y;
            Block blk = c.clone().add(side.clone().multiply(sx)).add(0.0, y, 0.0).getBlock();
            this.later(k + 1, () -> {
               if (SteveBlocks.free(blk) && this.blocks.set(blk, Material.COBBLESTONE)) {
                  placed.add(blk);
                  this.world.playSound(blk.getLocation(), Sound.BLOCK_STONE_PLACE, 1.0F, 1.1F);
               }
            });
         }
      }

      this.later(90, () -> this.blocks.restore(placed));
      this.later(24, () -> {
         if (this.f.fighters().contains(archer)) {
            this.pearlOnto(archer, 30);
         }
      });
      return 60;
   }

   /** Pearl blink onto p with a full ring telegraph (shared by bait/cover). */
   void pearlOnto(Player p, int warn) {
      Location t = this.clampArena(this.brain.lead(p, warn / 2), 30.0);
      t.setY(this.home.getY());
      ItemDisplay e = this.item(this.hand("arm_r"), new ItemStack(Material.ENDER_PEARL), 0.6F);
      this.f.rig.playOnce("throw");
      this.lob(e, t.clone().add(0.0, 0.4, 0.0), Math.max(8, warn - 6));
      SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.6, 0.0), warn, 50.0, 0xB040FF, Sound.ENTITY_ENDERMAN_TELEPORT).knock(1.0);
      h.onFire = () -> {
         this.drop(e);
         this.teleport(t);
         this.f.rig.playOnce("strike_0");
         this.world.spawnParticle(Particle.REVERSE_PORTAL, t.clone().add(0.0, 1.0, 0.0), 40, 0.6, 0.8, 0.6, 0.05);
      };
   }

   /** The top damage dealer is kiting: pearl straight onto them (full ring telegraph). */
   int hunt(List<Player> players, List<Player> viewers) {
      Player p = this.brain.target(players);
      if (this.random.nextInt(3) == 0) {
         this.chat(viewers, "<Steve> " + (this.random.nextBoolean() ? "where u going" : "no"), NamedTextColor.WHITE);
      }

      this.say(viewers, "Hunt", p.getName() + " is running - he blinks onto the purple ring");
      this.pearlOnto(p, 26);
      return 34;
   }

   /** Rage moment: faster feet, half pauses, more overlap, angry particles. Telegraphs stay full length. */
   void rage(List<Player> viewers, int ticks, String line) {
      this.rageUntil = this.f.age + ticks;
      this.chat(viewers, "<Steve> " + line, NamedTextColor.RED);
      this.world.playSound(this.f.base.getLocation(), Sound.ENTITY_RAVAGER_ROAR, SoundCategory.HOSTILE, 1.4F, 1.3F);
      this.shake(viewers);
   }

   /** Overlap layer: arrows from the sky on every fighter (led), plus a TNT in the last two phases. */
   void overlay(List<Player> players) {
      if (!players.isEmpty() && this.transition < 0) {
         for (Player p : players) {
            Location t = this.aim(p, 26);
            this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 2.2, 0.0), 26, 20.0, 0xE0E0E0, Sound.ENTITY_ARROW_HIT).onFire = () -> this.world
               .spawnParticle(Particle.CRIT, t.clone().add(0.0, 0.3, 0.0), 20, 0.8, 0.2, 0.8, 0.2);
         }

         if (this.phase >= 3 && this.random.nextBoolean()) {
            Player p = this.brain.target(players);
            Location t = this.aim(p, 60);
            BlockDisplay d = this.block(t.clone().add(0.0, 10.0, 0.0), Material.TNT, 0.9F, 0.9F, 0.9F, 0xFF3030);
            this.lob(d, t, 16);
            this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 4.0, 0.0), 60, 60.0, 0xFF6020, Sound.ENTITY_GENERIC_EXPLODE).knock(1.2).onFire = () -> {
               this.drop(d);
               this.world.spawnParticle(Particle.EXPLOSION_EMITTER, t.clone().add(0.0, 0.5, 0.0), 1);
            };
         }
      }
   }

   /** Bait: a fake retreat (he backs off fast, looks hurt), then a pearl blink onto whoever chased. */
   int bait(List<Player> players, List<Player> viewers) {
      Player p = this.brain.target(players);
      Location b = this.f.base.getLocation();
      Vector away = this.dir(p.getLocation(), b);
      Location back = this.clampArena(b.clone().add(away.multiply(7.0)), 28.0);
      back.setY(this.home.getY());
      this.leap(back, 22, 0.4);
      this.f.rig.playOnce("hurt");
      if (this.random.nextInt(3) == 0) {
         this.chat(viewers, "<Steve> " + (this.random.nextBoolean() ? "brb" : "gg"), NamedTextColor.WHITE);
      }

      this.later(26, () -> {
         List<Player> now = this.f.fighters();
         if (!now.isEmpty()) {
            this.say(this.f.audience(), "Bait", "he was never retreating - leave the purple ring");
            this.pearlOnto(this.brain.target(now), 24);
         }
      });
      return 56;
   }

   /** Juggle: someone is airborne - crit at their landing spot, then a sweep where they will be knocked. */
   int juggle(List<Player> players, List<Player> viewers) {
      Player p = this.brain.target(players);
      Location land = this.aim(p, 22);
      this.say(viewers, "Juggle", "you are in the air - he is waiting where you land");
      SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, land.getX(), land.getZ(), 0.0, 1.0, 3.0, 0.0), 22, 30.0, 0xFFFFFF, Sound.ENTITY_PLAYER_ATTACK_CRIT).knock(1.1);
      h.onFire = () -> this.f.rig.playOnce("strike_0");
      this.later(10, () -> this.leap(land, 12, 2.5));
      this.later(24, () -> {
         Location b = this.f.base.getLocation();
         Vector d = this.dir(b, p.getLocation());
         this.hazard(new GodShape(GodShape.Kind.HALF, b.getX(), b.getZ(), d.getX(), d.getZ(), -0.5, 5.5), 16, 24.0, 0xF0F0F0, Sound.ENTITY_PLAYER_ATTACK_SWEEP).knock(0.9).onFire = () -> this.f.rig.playOnce("strike_0");
      });
      return 46;
   }

   // ------------------------------------------------------------------ phase 2: survival mode

   int tnt(List<Player> players, List<Player> viewers) {
      this.say(viewers, "TNT", "four seconds of fuse - leave the circles");
      this.f.rig.playOnce("throw");
      int n = Math.min(6, 2 + players.size());

      for (int i = 0; i < n; i++) {
         Location t = i < players.size()
            ? this.aim(players.get(i), 70)
            : this.home.clone().add(this.random.nextGaussian() * 12.0, 0.0, this.random.nextGaussian() * 12.0);
         this.clampArena(t, 31.0);
         t.setY(this.home.getY());
         BlockDisplay d = this.block(this.hand("arm_r"), Material.TNT, 0.9F, 0.9F, 0.9F, 0xFF3030);
         this.lob(d, t, 14);
         SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 4.5, 0.0), 70, 70.0, 0xFF6020, null).knock(1.4);
         h.onFire = () -> {
            this.drop(d);
            this.world.spawnParticle(Particle.EXPLOSION_EMITTER, t.clone().add(0.0, 0.5, 0.0), 1);
            this.world.playSound(t, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 1.6F, 0.9F);
         };
         this.later(16, () -> this.world.playSound(t, Sound.ENTITY_TNT_PRIMED, 1.2F, 1.0F));
      }

      return 40;
   }

   int crystal(List<Player> players, List<Player> viewers) {
      this.say(viewers, "END CRYSTALS", "the red rings are lethal - stand outside all of them");
      this.f.rig.playOnce("throw");
      int n = Math.min(4, 2 + players.size() / 2);
      List<Location> spots = new ArrayList<>();

      for (int i = 0; i < n; i++) {
         Location t = this.pick(players).getLocation().clone();
         t.add(this.random.nextGaussian() * 2.0, 0.0, this.random.nextGaussian() * 2.0);
         this.clampArena(t, 28.0);
         t.setY(this.home.getY());
         boolean close = spots.stream().anyMatch(s -> s.distanceSquared(t) < 49.0);
         if (!close) {
            spots.add(t);
         }
      }

      for (Location t : spots) {
         Block b = t.getBlock();
         List<Block> placed = new ArrayList<>();
         if (SteveBlocks.free(b) && this.blocks.set(b, Material.OBSIDIAN)) {
            placed.add(b);
         }

         ItemDisplay c = this.item(t.clone().add(0.0, 1.8, 0.0), new ItemStack(Material.END_CRYSTAL), 1.6F);
         SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 5.5, 0.0), 75, LETHAL, 0xFF2020, null).knock(2.0);
         h.height = 6.0;
         h.onFire = () -> {
            this.drop(c);
            this.blocks.restore(placed);
            this.world.spawnParticle(Particle.EXPLOSION_EMITTER, t.clone().add(0.0, 1.0, 0.0), 2, 0.6, 0.6, 0.6);
            this.world.playSound(t, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 2.0F, 0.6F);
            this.shake(this.f.audience());
         };

         for (int k = 0; k < 75; k += 10) {
            this.later(k + 1, () -> this.trail(this.f.base.getLocation().add(0.0, 1.6, 0.0), t.clone().add(0.0, 1.8, 0.0), Particle.END_ROD));
         }
      }

      return 50;
   }

   int lava(List<Player> players, List<Player> viewers) {
      this.say(viewers, "Lava Bucket", "the orange pools burn for eight seconds - stay out");
      this.hold(new ItemStack(Material.LAVA_BUCKET));
      this.f.rig.playOnce("throw");

      for (Player p : players.subList(0, Math.min(3, players.size()))) {
         Location t = this.clampArena(p.getLocation().clone(), 31.0);
         t.setY(this.home.getY());
         BlockDisplay pool = this.block(t.clone().add(0.0, 0.02, 0.0), Material.MAGMA_BLOCK, 5.4F, 0.12F, 5.4F, -1);
         SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.0, 0.0), 26, 8.0, 0xFF8800, Sound.ITEM_BUCKET_EMPTY_LAVA);
         h.until = h.fireAt + 160;
         h.period = 10;
         h.fire = 40;
         this.dropLater(pool, 26 + 160);

         for (int k = 26; k < 186; k += 8) {
            this.later(k, () -> this.world.spawnParticle(Particle.LAVA, t.clone().add(0.0, 0.3, 0.0), 3, 1.5, 0.1, 1.5, 0.0));
         }
      }

      this.later(30, () -> this.hold(new ItemStack(Material.DIAMOND_SWORD)));
      return 34;
   }

   int water(List<Player> players, List<Player> viewers) {
      Player p = this.pick(players);
      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, p.getLocation());
      Location mid = b.clone().add(d.clone().multiply(15.0));
      this.say(viewers, "Water Bucket Clutch", "the wave throws you down the blue lane - into the lava if you stay");
      this.hold(new ItemStack(Material.WATER_BUCKET));
      this.f.rig.playSpan("throw", 30);
      SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.LANE, mid.getX(), mid.getZ(), d.getX(), d.getZ(), 2.6, 15.0), 30, 18.0, 0x3070FF, Sound.ITEM_BUCKET_EMPTY);
      h.push = d.clone().multiply(1.9).setY(0.4);
      h.onFire = () -> {
         for (int s = 0; s < 30; s += 2) {
            this.world.spawnParticle(Particle.SPLASH, b.clone().add(d.clone().multiply(s)).add(0.0, 0.6, 0.0), 12, 1.2, 0.4, 1.2, 0.1);
         }

         this.hold(new ItemStack(Material.DIAMOND_SWORD));
      };
      return 40;
   }

   int crossbow(List<Player> players, List<Player> viewers) {
      Player p = this.pick(players);
      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, this.brain.lead(p, 20));
      this.face(p.getLocation());
      this.hold(new ItemStack(Material.CROSSBOW));
      this.f.rig.playSpan("bow", 40);
      this.say(viewers, "Firework Crossbow", "three lanes - hide behind cover or step between them");

      for (double ang : new double[]{-0.38, 0.0, 0.38}) {
         Vector v = d.clone().rotateAroundY(ang);
         Location mid = b.clone().add(v.clone().multiply(15.0));
         SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.LANE, mid.getX(), mid.getZ(), v.getX(), v.getZ(), 1.3, 15.0), 40, 44.0, 0xFF60FF, null).knock(0.8);
         h.los = true;
         h.height = 4.0 + (b.getY() - this.home.getY());
         h.onFire = () -> {
            this.trail(b.clone().add(0.0, 1.5, 0.0), mid.clone().add(v.clone().multiply(15.0)).add(0.0, 1.0, 0.0), Particle.FIREWORK);
            this.world.spawnParticle(Particle.FIREWORK, mid.clone().add(v.clone().multiply(15.0)).add(0.0, 1.0, 0.0), 30, 0.6, 0.6, 0.6, 0.15);
         };
      }

      this.later(41, () -> this.world.playSound(b, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.HOSTILE, 1.6F, 1.0F));
      this.later(46, () -> this.hold(new ItemStack(Material.DIAMOND_SWORD)));
      return 48;
   }

   // ------------------------------------------------------------------ phase 3: pvp god

   int raiseShield(List<Player> viewers) {
      this.drop(this.shield);
      this.shield = this.item(this.hand("arm_l"), new ItemStack(Material.SHIELD), 0.9F);
      this.shieldUntil = this.f.age + 240;
      this.shieldHits = 0;
      this.f.rig.playFor("block", 30);
      this.world.playSound(this.f.base.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1.2F, 0.7F);
      this.chat(viewers, "Steve raises a shield. Three axe hits break it.", NamedTextColor.YELLOW);
      this.say(viewers, "Shield Up", "90% blocked - three AXE hits break it and stun him");
      return 20;
   }

   void dropShield(List<Player> viewers, boolean broken) {
      this.drop(this.shield);
      this.shield = null;
      this.shieldUntil = this.f.age + 400;
      if (broken) {
         this.stunUntil = this.f.age + 80;
         this.busyUntil = this.f.age + 80;
         this.hazards.removeIf(h -> h.from == null && !h.fired && h.dmg >= 200.0);
         this.f.rig.playOnce("phase");
         this.world.playSound(this.f.base.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.6F, 0.5F);
         this.world.spawnParticle(Particle.BLOCK, this.f.base.getLocation().add(0.0, 1.0, 0.0), 40, 0.4, 0.6, 0.4, 0.0, Material.OAK_PLANKS.createBlockData());
         this.chat(viewers, "The shield shatters. Steve is stunned - he takes 50% more for four seconds.", NamedTextColor.GOLD);
      }
   }

   int pearl(List<Player> players, List<Player> viewers) {
      Player camper = this.brain.camper(players);
      Player p = camper != null ? camper : (this.random.nextBoolean() ? this.farthest(players) : this.brain.target(players));
      if (camper != null) {
         this.chat(this.f.audience(), "<Steve> " + (this.random.nextBoolean() ? "camping?" : "found u"), NamedTextColor.WHITE);
      }

      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, p.getLocation());
      Location t = this.clampArena(this.brain.lead(p, 15).add(d.clone().multiply(2.5)), 30.0);
      t.setY(this.home.getY());
      this.say(viewers, "Ender Pearl", "he blinks to the purple ring and crits on arrival");
      this.f.rig.playOnce("throw");
      ItemDisplay e = this.item(this.hand("arm_r"), new ItemStack(Material.ENDER_PEARL), 0.6F);
      this.lob(e, t.clone().add(0.0, 0.4, 0.0), 18);
      SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.6, 0.0), 30, 50.0, 0xB040FF, Sound.ENTITY_ENDERMAN_TELEPORT).knock(1.0);
      h.onFire = () -> {
         this.drop(e);
         this.world.spawnParticle(Particle.PORTAL, this.f.base.getLocation().add(0.0, 1.0, 0.0), 40, 0.4, 0.8, 0.4, 0.4);
         this.teleport(t);
         this.f.rig.playOnce("strike_0");
         this.world.spawnParticle(Particle.REVERSE_PORTAL, t.clone().add(0.0, 1.0, 0.0), 40, 0.6, 0.8, 0.6, 0.05);
      };
      return 40;
   }

   int steal(List<Player> players, List<Player> viewers) {
      Player p = this.pick(players);
      ItemStack hand = p.getInventory().getItemInMainHand();
      ItemStack copy = hand.getType().isAir() ? new ItemStack(Material.NETHERITE_SWORD) : hand.asOne();
      this.hold(copy);
      this.chat(viewers, "Steve is holding " + p.getName() + "'s weapon. It looks better on him.", NamedTextColor.RED);
      Location b = this.f.base.getLocation();
      Vector d = this.dir(b, p.getLocation());
      this.face(p.getLocation());
      this.say(viewers, "Stolen Sweep", "a cross of steel around him - stand in a corner of the X");
      this.f.rig.playSpan("windup_2", 40);
      this.hazard(new GodShape(GodShape.Kind.CROSS, b.getX(), b.getZ(), d.getX(), d.getZ(), 2.0, 14.0), 40, 60.0, 0xFF4040, Sound.ENTITY_PLAYER_ATTACK_SWEEP)
         .knock(1.2).onFire = () -> {
         this.f.rig.playOnce("strike_2");
         this.world.spawnParticle(Particle.SWEEP_ATTACK, b.clone().add(0.0, 1.0, 0.0), 12, 4.0, 0.2, 4.0, 0.0);
      };
      return 50;
   }

   // ------------------------------------------------------------------ phase 4: creative mode

   void hover(int ticks) {
      Location b = this.f.base.getLocation();
      Location up = b.clone();
      up.setY(this.home.getY() + 6.0);
      this.leap(up, 10, 0.0);
      this.f.rig.playFor("fly", ticks);
      this.later(ticks, () -> {
         Location down = this.f.base.getLocation();
         down.setY(this.home.getY());
         this.leap(down, 12, 0.0);
      });
   }

   int cage(List<Player> players, List<Player> viewers) {
      this.hover(110);
      this.say(viewers, "Glass Cage", "a TNT block is caged in with you - get out through the GOLD gap");
      this.chat(viewers, "<Steve> /fill ~-2 ~ ~-2 ~2 ~2 ~2 glass hollow", NamedTextColor.GRAY);
      int n = Math.min(2, players.size());

      for (int i = 0; i < n; i++) {
         Location c = players.get(i).getLocation().getBlock().getLocation().add(0.5, 0.0, 0.5);
         c.setY(this.home.getY());
         int gap = this.random.nextInt(4);
         List<Block> placed = new ArrayList<>();
         List<Location> gapAt = new ArrayList<>();

         for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
               if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
                  boolean hole = gap == 0 && dx == 2 && Math.abs(dz) <= 0
                     || gap == 1 && dx == -2 && dz == 0
                     || gap == 2 && dz == 2 && dx == 0
                     || gap == 3 && dz == -2 && dx == 0;
                  if (hole) {
                     gapAt.add(c.clone().add(dx, 0.0, dz));
                  } else {
                     for (int y = 0; y < 3; y++) {
                        Block b = c.clone().add(dx, y, dz).getBlock();
                        if (SteveBlocks.free(b) && this.blocks.set(b, Material.LIGHT_GRAY_STAINED_GLASS)) {
                           placed.add(b);
                        }
                     }
                  }
               }
            }
         }

         BlockDisplay tnt = this.block(c.clone().add(0.0, 0.0, 0.0), Material.TNT, 0.9F, 0.9F, 0.9F, 0xFF2020);
         SteveFight.Hazard h = this.hazard(new GodShape(GodShape.Kind.CIRCLE, c.getX(), c.getZ(), 0.0, 1.0, 2.6, 0.0), 80, LETHAL, 0xFF2020, null);
         h.onFire = () -> {
            this.drop(tnt);
            this.world.spawnParticle(Particle.EXPLOSION_EMITTER, c.clone().add(0.0, 1.0, 0.0), 1);
            this.world.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 1.8F, 0.8F);
            this.blocks.restore(placed);
         };

         for (int k = 2; k < 80; k += 6) {
            this.later(k, () -> {
               for (Location g : gapAt) {
                  this.world.spawnParticle(Particle.DUST, g.clone().add(0.0, 1.2, 0.0), 6, 0.2, 0.7, 0.2, 0.0, new Particle.DustOptions(Color.fromRGB(0xFFD700), 1.6F));
               }
            });
         }

         this.later(4, () -> this.world.playSound(c, Sound.ENTITY_TNT_PRIMED, 1.2F, 0.8F));
      }

      return 90;
   }

   int fillWall(List<Player> players, List<Player> viewers) {
      int axis = this.random.nextInt(4);
      Vector d = switch (axis) {
         case 0 -> new Vector(1, 0, 0);
         case 1 -> new Vector(-1, 0, 0);
         case 2 -> new Vector(0, 0, 1);
         default -> new Vector(0, 0, -1);
      };
      Vector side = new Vector(-d.getZ(), 0.0, d.getX());
      double gap = this.random.nextDouble() * 22.0 - 11.0;
      this.hover(60);
      this.chat(viewers, "<Steve> //set tnt", NamedTextColor.GRAY);
      this.say(viewers, "//SET TNT", "a wall sweeps the Hall - run through the GREEN gap");
      this.wall = new SteveFight.Wall(d, side, gap, this.f.age + 50, -34.0);
      // The green lane is the only safe path; draw it for the whole sweep.
      Location c = this.home.clone().add(side.clone().multiply(gap));
      SteveFight.Hazard lane = this.hazard(new GodShape(GodShape.Kind.LANE, c.getX(), c.getZ(), d.getX(), d.getZ(), 2.0, 34.0), 50 + 180, 0.0, 0x30FF30, null);
      lane.height = 0.0;
      this.wall.lane = lane;

      for (int s = 0; s < 2; s++) {
         double from = s == 0 ? -36.0 : gap + 2.0;
         double to = s == 0 ? gap - 2.0 : 36.0;
         float len = (float)(to - from);
         if (len > 0.5F) {
            boolean x = Math.abs(side.getX()) > 0.5;
            BlockDisplay seg = this.block(this.home.clone(), Material.TNT, x ? len : 0.8F, 3.0F, x ? 0.8F : len, 0xFF2020);
            if (seg != null) {
               seg.setTeleportDuration(1);
               this.wall.segs.add(seg);
               this.wall.offsets.add((from + to) / 2.0);
            }
         }
      }

      return 70;
   }

   void wallTick(List<Player> players, List<Player> viewers, int age) {
      SteveFight.Wall w = this.wall;
      if (w != null) {
         if (age >= w.start) {
            w.pos += 0.38;
         }

         for (int i = 0; i < w.segs.size(); i++) {
            Location at = this.home.clone().add(w.dir.clone().multiply(w.pos)).add(w.side.clone().multiply(w.offsets.get(i)));
            at.setY(this.home.getY());
            w.segs.get(i).teleport(at);
         }

         if (age >= w.start) {
            for (Player p : players) {
               Vector rel = p.getLocation().toVector().subtract(this.home.toVector());
               double along = rel.getX() * w.dir.getX() + rel.getZ() * w.dir.getZ();
               double off = rel.getX() * w.side.getX() + rel.getZ() * w.side.getZ();
               if (Math.abs(along - w.pos) < 0.9 && Math.abs(off - w.gap) > 2.0 && p.getLocation().getY() < this.home.getY() + 3.2 && w.hit.add(p.getUniqueId())) {
                  this.hurt(p, LETHAL, 1.5, p.getLocation().subtract(w.dir));
                  this.world.spawnParticle(Particle.EXPLOSION_EMITTER, p.getLocation(), 1);
               }
            }

            if (age % 10 == 0) {
               this.world.playSound(this.home.clone().add(w.dir.clone().multiply(w.pos)), Sound.ENTITY_TNT_PRIMED, SoundCategory.HOSTILE, 1.0F, 0.7F);
            }
         }

         if (w.pos > 34.0) {
            for (BlockDisplay seg : w.segs) {
               this.drop(seg);
            }

            this.wall = null;
         }
      }
   }

   int anvils(List<Player> players, List<Player> viewers) {
      this.hover(80);
      this.say(viewers, "Anvil Rain", "small grey circles - keep moving");
      this.chat(viewers, "<Steve> /summon falling_block ~ ~20 ~ {BlockState:anvil}", NamedTextColor.GRAY);
      int n = Math.min(14, 6 + players.size() * 2);

      for (int i = 0; i < n; i++) {
         int k = i;
         this.later(i * 4 + 1, () -> {
            List<Player> now = this.f.fighters();
            if (!now.isEmpty()) {
               Location t = now.get(k % now.size()).getLocation().clone().add(this.random.nextGaussian() * 1.5, 0.0, this.random.nextGaussian() * 1.5);
               this.clampArena(t, 32.0);
               t.setY(this.home.getY());
               BlockDisplay a = this.block(t.clone().add(0.0, 14.0, 0.0), Material.ANVIL, 1.0F, 1.0F, 1.0F, -1);
               this.later(30, () -> {
                  if (a != null) {
                     a.setTeleportDuration(10);
                     a.teleport(t);
                  }
               });
               this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 1.8, 0.0), 40, 45.0, 0xA0A0A0, Sound.BLOCK_ANVIL_LAND).onFire = () -> this.dropLater(a, 6);
            }
         });
      }

      return n * 4 + 44;
   }

   // ------------------------------------------------------------------ phase 5: the last player (hacker)

   int lag(List<Player> players, List<Player> viewers) {
      this.say(viewers, "Lag Switch", "he rubber-bands onto each white ring in order");
      this.chat(viewers, "[Server] Steve moved too quickly! (" + (20 + this.random.nextInt(80)) + ", 0, " + this.random.nextInt(80) + ")", NamedTextColor.DARK_GRAY);
      this.f.rig.playFor("glitch", 70);

      for (int i = 0; i < 3; i++) {
         Location t = this.clampArena(this.pick(players).getLocation().clone().add(this.random.nextGaussian() * 2.0, 0.0, this.random.nextGaussian() * 2.0), 30.0);
         t.setY(this.home.getY());
         this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.0, 0.0), 26 + i * 20, 40.0, 0xFFFFFF, Sound.BLOCK_GLASS_BREAK).knock(0.8).onFire = () -> {
            this.world.spawnParticle(Particle.ELECTRIC_SPARK, this.f.base.getLocation().add(0.0, 1.0, 0.0), 30, 0.4, 0.8, 0.4, 0.2);
            this.teleport(t);
            this.shake(this.f.audience());
         };
      }

      return 76;
   }

   int desync(List<Player> players, List<Player> viewers) {
      this.say(viewers, "Desync", "every Steve fires a lane - dodge them all (one hit pops a clone)");
      this.chat(viewers, "[Server] Steve joined the game", NamedTextColor.YELLOW);

      for (int i = 0; i < 3 && this.clones.size() < 3; i++) {
         double a = this.random.nextDouble() * Math.PI * 2.0;
         Location at = this.home.clone().add(Math.cos(a) * 15.0, 0.0, Math.sin(a) * 15.0);

         try {
            this.clones.add(new SteveFight.Clone(at));
         } catch (RuntimeException ex) {
            break;
         }
      }

      List<LivingEntity> shooters = new ArrayList<>();
      shooters.add(this.f.base);
      this.clones.forEach(c -> shooters.add(c.body));

      for (LivingEntity s : shooters) {
         Location b = s.getLocation();
         Player p = this.pick(players);
         Vector d = this.dir(b, p.getLocation());
         Location mid = b.clone().add(d.clone().multiply(12.0));
         this.hazard(new GodShape(GodShape.Kind.LANE, mid.getX(), mid.getZ(), d.getX(), d.getZ(), 1.3, 12.0), 40, 26.0, 0xD0D0FF, Sound.ENTITY_PLAYER_ATTACK_STRONG);
      }

      this.later(60, () -> {
         for (SteveFight.Clone c : List.copyOf(this.clones)) {
            c.pop();
         }
      });
      return 54;
   }

   int killaura(List<Player> viewers) {
      Location b = this.f.base.getLocation();
      this.say(viewers, "KILLAURA", "three pulses around him - get 6 blocks away");
      this.chat(viewers, "[Anticheat] Steve failed KillAura (VL " + (90 + this.random.nextInt(9)) + ")", NamedTextColor.DARK_GRAY);
      this.f.rig.playFor("spin", 60);

      for (int i = 0; i < 3; i++) {
         this.hazard(new GodShape(GodShape.Kind.CIRCLE, b.getX(), b.getZ(), 0.0, 1.0, 6.0, 0.0), 30 + i * 12, 24.0, 0xFF3030, Sound.ENTITY_PLAYER_ATTACK_SWEEP).knock(0.9).onFire = () -> this.world
            .spawnParticle(Particle.SWEEP_ATTACK, b.clone().add(0.0, 1.0, 0.0), 16, 3.5, 0.3, 3.5, 0.0);
      }

      return 60;
   }

   int reconnect(List<Player> players, List<Player> viewers) {
      Player p = this.brain.target(players);
      Location t = this.clampArena(p.getLocation().clone(), 31.0);
      t.setY(this.home.getY());
      this.chat(viewers, "Steve left the game", NamedTextColor.YELLOW);
      this.say(viewers, "Timed Out", p.getName() + ": he reconnects ON the red ring - lethal");
      this.offlineUntil = this.f.age + 60;
      this.teleport(this.home.clone().add(0.0, 40.0, 0.0));
      this.f.rig.setWalking(false);
      this.hazard(new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 3.5, 0.0), 60, LETHAL, 0xFF2020, Sound.ENTITY_LIGHTNING_BOLT_THUNDER).knock(1.6).onFire = () -> {
         this.teleport(t);
         this.chat(this.f.audience(), "Steve joined the game", NamedTextColor.YELLOW);
         this.world.spawnParticle(Particle.EXPLOSION, t.clone().add(0.0, 1.0, 0.0), 6, 1.0, 0.6, 1.0, 0.0);
         this.shake(this.f.audience());
         this.f.rig.playOnce("strike_3");
      };
      return 70;
   }

   // ------------------------------------------------------------------ transitions + arena changes

   void beginTransition(int to, List<Player> viewers) {
      this.phase = to;
      this.transition = this.f.age;
      this.clearCombat();
      this.teleport(this.home.clone());
      this.f.rig.playOnce("phase");
      String[] subs = new String[]{
         "",
         "He opens his inventory. It is full of TNT.",
         "He stops building. He starts fighting like you do.",
         "/gamemode creative",
         "Every god he ate answers him. The Hall forgets it was built."
      };

      for (Player p : viewers) {
         p.showTitle(
            Title.title(
               Component.text(PHASES[to], to == 4 ? NamedTextColor.DARK_RED : NamedTextColor.WHITE),
               Component.text(subs[to], NamedTextColor.GRAY),
               Title.Times.times(Duration.ofMillis(250L), Duration.ofMillis(3000L), Duration.ofMillis(700L))
            )
         );
         p.playSound(this.home, Sound.ENTITY_WITHER_SPAWN, SoundCategory.HOSTILE, 0.8F, 1.4F - to * 0.15F);
      }

      this.f.bar.setColor(to == 4 ? BarColor.RED : (to == 3 ? BarColor.YELLOW : BarColor.WHITE));
   }

   void transitionTick(List<Player> viewers, int age) {
      int t = age - this.transition;
      if (t < 60) {
         Location b = this.home.clone().add(0.0, t * 0.05, 0.0);
         this.teleport(b);
         if (t % 4 == 0) {
            this.world.spawnParticle(this.phase == 4 ? Particle.SOUL_FIRE_FLAME : Particle.END_ROD, this.home.clone().add(0.0, 1.0, 0.0), 30, 3.0, 2.0, 3.0, 0.04);
         }

         if (t % 10 == 0) {
            this.shake(viewers);
         }
      }

      if (t == 50) {
         this.arenaChange(viewers);
      }

      if (t == 60) {
         // A shockwave that pushes, never damages: clears the centre so nobody is under him when he lands.
         for (Player p : this.f.fighters()) {
            if (GodFight.horizontal(p.getLocation(), this.home) < 9.0) {
               Vector v = this.dir(this.home, p.getLocation()).multiply(1.6).setY(0.5);
               p.setVelocity(v);
            }
         }

         this.world.playSound(this.home, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 1.4F, 0.5F);
         this.world.spawnParticle(Particle.EXPLOSION_EMITTER, this.home.clone().add(0.0, 1.0, 0.0), 2);
      }

      if (t >= 100) {
         this.rage(viewers, 120, this.phase == 4 ? "GG" : (this.phase == 3 ? "ez" : ">:("));
         this.rageNext = age + 700 + this.random.nextInt(400);
         this.transition = -1;
         this.teleport(this.home.clone());
         this.busyUntil = age;
         this.nextAt = age + 20;
      }
   }

   void arenaChange(List<Player> viewers) {
      switch (this.phase) {
         case 1 -> {
            // Four cobblestone cover walls: bows and crossbows need line of sight, so cover is real.
            for (int k = 0; k < 4; k++) {
               double a = Math.PI / 4.0 + k * Math.PI / 2.0;
               Location c = this.home.clone().add(Math.cos(a) * 15.0, 0.0, Math.sin(a) * 15.0);
               Vector side = new Vector(-Math.sin(a), 0.0, Math.cos(a));

               for (int s = -2; s <= 2; s++) {
                  for (int y = 0; y < 3; y++) {
                     Block b = c.clone().add(side.clone().multiply(s)).add(0.0, y, 0.0).getBlock();
                     if (SteveBlocks.free(b) && this.blocks.set(b, Material.COBBLESTONE)) {
                        this.cover.add(b);
                     }
                  }
               }
            }

            this.chat(viewers, "Steve builds cover. So can you hide behind it.", NamedTextColor.GRAY);
         }
         case 3 -> {
            this.blocks.restore(this.cover);
            this.cover.clear();

            for (Player p : viewers) {
               p.setPlayerTime(6000L, false);
            }

            this.chat(viewers, "[Server] Set own game mode to Creative Mode", NamedTextColor.GRAY);
            this.hold(new ItemStack(Material.COMMAND_BLOCK));
         }
         case 4 -> {
            for (Player p : viewers) {
               p.setPlayerTime(18000L, false);
               p.stopSound("eventyr:music.boss_steve_feral", SoundCategory.MUSIC);
               p.playSound(this.home, "eventyr:music.boss_final", SoundCategory.MUSIC, 0.85F, 1.0F);
            }

            this.hold(new ItemStack(Material.NETHERITE_SWORD));
            String[] ids = new String[]{"hel", "poseidon", "anubis", "ra"};
            int[] colors = new int[]{9360838, 6479817, 14925161, 16767370};

            for (int i = 0; i < 4; i++) {
               if (RigModule.exists(ids[i])) {
                  double a = i * Math.PI / 2.0 + Math.PI / 4.0;

                  try {
                     this.echoes.add(new SteveFight.Echo(ids[i], colors[i], this.home.clone().add(Math.cos(a) * 18.0, 0.0, Math.sin(a) * 18.0), i * 25));
                  } catch (RuntimeException ex) {
                     Eventyr.get().getLogger().log(Level.WARNING, "Steve echo " + ids[i] + " unavailable", (Throwable)ex);
                  }
               }
            }

            this.chat(viewers, "The shadows of Hel, Poseidon, Anubis and Ra rise for him. While any stands, Steve takes 70% less.", NamedTextColor.DARK_PURPLE);
         }
         default -> {
         }
      }
   }

   void startCollapse(List<Player> viewers) {
      this.collapse = true;
      this.collapseAt = this.f.age + 40;
      this.chat(viewers, "The Hall of All Gods starts to fall into the void. Red floor drops in three seconds.", NamedTextColor.DARK_RED);
      this.shake(viewers);
   }

   /** Six floor sectors between r14 and r33; at most two are open at once; the inner 14 blocks never fall. */
   void collapseTick(List<Player> players, List<Player> viewers, int age) {
      if (this.collapse && age >= this.collapseAt) {
         this.collapseAt = age + 170;
         int first = this.random.nextInt(6);
         for (int s : new int[]{first, (first + 3) % 6}) {
            if (!this.sectorOpen[s]) {
               this.sectorOpen[s] = true;
               List<Block> floor = this.sector(s);
               for (Block b : floor) {
                  this.blocks.set(b, Material.RED_CONCRETE);
               }

               this.world.playSound(this.sectorCenter(s), Sound.BLOCK_DEEPSLATE_BREAK, SoundCategory.HOSTILE, 2.0F, 0.5F);
               this.later(60, () -> {
                  for (Block b : floor) {
                     this.blocks.set(b, Material.AIR);
                  }

                  this.world.playSound(this.sectorCenter(s), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 2.0F, 0.4F);
                  this.shake(this.f.audience());
               });
               this.later(200, () -> {
                  this.blocks.restore(floor);
                  this.sectorOpen[s] = false;
               });
            }
         }

         this.say(viewers, "THE HALL FALLS", "red floor drops into the void in three seconds - the centre always holds");
      }
   }

   Location sectorCenter(int s) {
      double a = (s + 0.5) * Math.PI / 3.0;
      return this.home.clone().add(Math.cos(a) * 24.0, 0.0, Math.sin(a) * 24.0);
   }

   List<Block> sector(int s) {
      List<Block> out = new ArrayList<>();
      int y = this.home.getBlockY() - 1;
      int cx = this.home.getBlockX();
      int cz = this.home.getBlockZ();

      for (int dx = -33; dx <= 33; dx++) {
         for (int dz = -33; dz <= 33; dz++) {
            double r = Math.hypot(dx, dz);
            if (r >= 14.0 && r <= 33.0) {
               double a = Math.atan2(dz, dx);
               if (a < 0.0) {
                  a += Math.PI * 2.0;
               }

               if ((int)(a / (Math.PI / 3.0)) == s) {
                  Block b = this.world.getBlockAt(cx + dx, y, cz + dz);
                  if (!b.getType().isAir()) {
                     out.add(b);
                  }
               }
            }
         }
      }

      return out;
   }

   // ------------------------------------------------------------------ cleanup

   /** Clears attacks in flight (phase transitions). Keeps echoes, cover and the collapse state. */
   void clearCombat() {
      this.hazards.clear();
      this.tasks.clear();
      this.motion = null;
      if (this.wall != null) {
         for (BlockDisplay seg : this.wall.segs) {
            this.drop(seg);
         }

         this.wall = null;
      }

      for (SteveFight.Clone c : List.copyOf(this.clones)) {
         c.pop();
      }

      this.clones.clear();
      this.drop(this.shield);
      this.shield = null;
      this.shieldUntil = -1;
      this.stunUntil = -1;
      this.offlineUntil = -1;

      // Every temporary display except the held item goes (TNT, crystals, pools, anvils).
      for (Display d : List.copyOf(this.displays)) {
         if (d != this.held) {
            this.drop(d);
         }
      }

      // Temporary blocks from attacks go back now; cover walls and collapse sectors keep their own lifecycle.
      List<Block> keep = new ArrayList<>(this.cover);
      this.restoreExcept(keep);
      if (this.collapse) {
         this.collapseAt = this.f.age + 100;
      }
   }

   void restoreExcept(List<Block> keep) {
      Set<SteveBlocks.Pos> k = new HashSet<>();

      for (Block b : keep) {
         k.add(new SteveBlocks.Pos(b.getX(), b.getY(), b.getZ()));
      }

      for (SteveBlocks.Pos p : List.copyOf(this.blocks.originals.keySet())) {
         if (!k.contains(p)) {
            this.blocks.restore(this.world.getBlockAt(p.x(), p.y(), p.z()));
         }
      }

      for (int i = 0; i < this.sectorOpen.length; i++) {
         this.sectorOpen[i] = false;
      }
   }

   /** Idempotent: removes every display, echo and clone and restores every block. Called on death/stop/disable/unload. */
   void close() {
      if (!this.closed) {
         this.closed = true;
         this.hazards.clear();
         this.tasks.clear();
         this.wall = null;

         for (Display d : this.displays) {
            d.remove();
         }

         this.displays.clear();
         this.held = null;
         this.shield = null;

         for (SteveFight.Echo e : this.echoes) {
            e.close();
         }

         this.echoes.clear();

         for (SteveFight.Clone c : this.clones) {
            c.close();
         }

         this.clones.clear();
         this.blocks.restoreAll();

         for (Player p : this.world.getPlayers()) {
            p.stopSound("eventyr:music.boss_final", SoundCategory.MUSIC);
         }
      }
   }

   // ------------------------------------------------------------------ inner types

   static final class Hazard {
      final GodShape shape;
      final int castAt;
      final int fireAt;
      final double dmg;
      final int color;
      final Set<UUID> hit = new HashSet<>();
      Sound sound;
      float pitch = 1.0F;
      double y;
      double height = 3.2;
      double knock;
      boolean los;
      boolean fired;
      int until = -1;
      int period = 10;
      int fire;
      Vector push;
      Location from;
      Runnable onFire;

      Hazard(GodShape shape, int castAt, int fireAt, double dmg, int color, Sound sound) {
         this.shape = shape;
         this.castAt = castAt;
         this.fireAt = fireAt;
         this.dmg = dmg;
         this.color = color;
         this.sound = sound;
      }

      SteveFight.Hazard sound(Sound s, float pitch) {
         this.sound = s;
         this.pitch = pitch;
         return this;
      }

      SteveFight.Hazard knock(double k) {
         this.knock = k;
         return this;
      }
   }

   record Later(int at, Runnable run) {
   }

   record Motion(Location from, Location to, int start, int dur, double arc) {
   }

   static final class Wall {
      final Vector dir;
      final Vector side;
      final double gap;
      final int start;
      double pos;
      final List<BlockDisplay> segs = new ArrayList<>();
      final List<Double> offsets = new ArrayList<>();
      final Set<UUID> hit = new HashSet<>();
      SteveFight.Hazard lane;

      Wall(Vector dir, Vector side, double gap, int start, double pos) {
         this.dir = dir;
         this.side = side;
         this.gap = gap;
         this.start = start;
         this.pos = pos;
      }
   }

   /** A shadow of an eaten god: real HP behind the awakening gate, casts its own god's signature shape. */
   final class Echo {
      final LivingEntity body;
      final Rig rig;
      final String id;
      final int color;
      double hp;
      int next;
      boolean closed;

      Echo(String id, int color, Location at, int offset) {
         this.id = id;
         this.color = color;
         this.hp = SteveFight.this.f.max * 0.02;
         this.body = ThorFight.proxy(at, 3);
         this.body.getPersistentDataContainer().set(BossModule.BOSS, PersistentDataType.BYTE, (byte)1);
         this.rig = RigModule.get().spawn(id, this.body);
         if (this.rig == null) {
            this.body.remove();
            throw new IllegalStateException(id + " rig missing");
         } else {
            this.rig.outline(0x2A0A3A);
            this.rig.playOnce("arrival");
            this.body.customName(Component.text("Shadow of " + Character.toUpperCase(id.charAt(0)) + id.substring(1), NamedTextColor.DARK_PURPLE));
            this.body.setCustomNameVisible(true);
            this.next = SteveFight.this.f.age + 80 + offset;
         }
      }

      void tick(List<Player> players, int age) {
         if (!this.closed && this.body.isValid()) {
            if (age >= this.next && !players.isEmpty() && SteveFight.this.transition < 0) {
               this.next = age + 120;
               Player p = SteveFight.this.pick(players);
               Location b = this.body.getLocation();
               Vector d = SteveFight.this.dir(b, p.getLocation());
               Location t = p.getLocation();

               GodShape s = switch (this.id) {
                  case "hel" -> new GodShape(GodShape.Kind.HALF, b.getX(), b.getZ(), d.getX(), d.getZ(), 0.0, 14.0);
                  case "poseidon" -> new GodShape(GodShape.Kind.LANE, b.getX() + d.getX() * 14.0, b.getZ() + d.getZ() * 14.0, d.getX(), d.getZ(), 2.2, 14.0);
                  case "anubis" -> new GodShape(GodShape.Kind.CIRCLE, t.getX(), t.getZ(), 0.0, 1.0, 4.0, 0.0);
                  default -> new GodShape(GodShape.Kind.RING, b.getX(), b.getZ(), d.getX(), d.getZ(), 4.0, 10.0);
               };
               SteveFight.this.hazard(s, 45, 34.0, this.color, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE).knock(0.6);
               this.rig.playSpan(this.rig.find("windup_0", "windup", "attack") == null ? "attack" : this.rig.find("windup_0", "windup", "attack"), 45);
            }
         } else {
            this.close();
         }
      }

      void shatter() {
         SteveFight.this.world.spawnParticle(Particle.SOUL, this.body.getLocation().add(0.0, 2.0, 0.0), 40, 1.0, 1.5, 1.0, 0.05);
         SteveFight.this.world.playSound(this.body.getLocation(), Sound.ENTITY_WARDEN_DEATH, 1.0F, 1.4F);
         SteveFight.this.chat(SteveFight.this.f.audience(), "A shadow returns to its throne.", NamedTextColor.DARK_PURPLE);
         this.close();
      }

      void close() {
         if (!this.closed) {
            this.closed = true;
            if (this.rig != null) {
               this.rig.remove();
            }

            this.body.remove();
         }
      }
   }

   /** A desync clone: a second default-skin Steve that fires one lane, then pops. One hit pops it early. */
   final class Clone {
      final LivingEntity body;
      final Rig rig;
      boolean closed;

      Clone(Location at) {
         this.body = ThorFight.proxy(at, 2);
         this.rig = RigModule.get().spawn("steve", this.body);
         if (this.rig == null) {
            this.body.remove();
            throw new IllegalStateException("steve clone rig missing");
         } else {
            this.rig.playFor("glitch", 60);
            SteveFight.this.world.spawnParticle(Particle.ELECTRIC_SPARK, at.clone().add(0.0, 1.0, 0.0), 20, 0.3, 0.8, 0.3, 0.1);
         }
      }

      void pop() {
         if (!this.closed) {
            SteveFight.this.world.spawnParticle(Particle.ELECTRIC_SPARK, this.body.getLocation().add(0.0, 1.0, 0.0), 24, 0.3, 0.8, 0.3, 0.2);
            SteveFight.this.world.playSound(this.body.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.8F, 1.6F);
            SteveFight.this.hazards.removeIf(h -> !h.fired && Math.abs(h.shape.x() - (this.body.getLocation().getX() + h.shape.dx() * h.shape.b())) < 0.01
               && Math.abs(h.shape.z() - (this.body.getLocation().getZ() + h.shape.dz() * h.shape.b())) < 0.01);
         }

         this.close();
      }

      void close() {
         if (!this.closed) {
            this.closed = true;
            if (this.rig != null) {
               this.rig.remove();
            }

            this.body.remove();
         }
      }
   }
}
