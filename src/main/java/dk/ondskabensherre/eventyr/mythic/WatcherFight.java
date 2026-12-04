package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Color;
import net.kyori.adventure.bossbar.BossBar.Flag;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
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
import org.bukkit.entity.Zombie;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class WatcherFight implements AutoCloseable {
   private final WatcherModule.Session s;
   private final WatcherModule m = WatcherModule.instance;
   private final Player p;
   final Location center;
   private Zombie boss;
   private Zombie mirror;
   private WatcherBody copy;
   private final BossBar bar = BossBar.bossBar((Component)Component.text("The Watcher"), 1.0F, Color.WHITE, Overlay.NOTCHED_20);
   private Runnable sky = () -> {};
   private double hp = 50000.0;
   private int age;
   private int phase = -1;
   private int clock;
   private int attack;
   private int chain;
   private Location mark;
   private Location lineStart;
   private Location bossDock;
   private Vector direction;
   private boolean closed;
   private boolean attacking;
   private final Map<UUID, Location> mobOutside = new HashMap<>();
   private final List<BlockDisplay> stage = new ArrayList<>();
   private int phaseStart;
   private double previousRadius = 20.0;

   static boolean canStart(WatcherModule.Session s) {
      return s.duel.watcherFighting(s) && DuelArena.contains(s.p.getLocation(), false) && DuelArena.contains(s.at, false);
   }

   WatcherFight(WatcherModule.Session session) {
      this.s = session;
      this.p = this.s.p;
      this.center = new Location(this.p.getWorld(), 0.0, 97.0, 0.0);
      if (!canStart(this.s)) {
         throw new IllegalStateException("Watcher must start in its reserved duel arena");
      } else {
         try {
            this.boss = this.proxy(this.s.at);
            this.bossDock = this.boss.getLocation();
            this.bar.addFlag(Flag.DARKEN_SCREEN);
            this.bar.addFlag(Flag.CREATE_WORLD_FOG);
            this.p.showBossBar(this.bar);
            this.sky = MythicSky.privateTime(this.p, 18000L);
            AudioModule.music(this.p, "boss_generic");
            this.p.sendMessage(Component.text("No time limit. Every pale mark is a warning. /duel leave forfeits.", NamedTextColor.GRAY));
            this.enterPhase();
         } catch (RuntimeException var3) {
            this.close();
            throw var3;
         }
      }
   }

   private Zombie proxy(Location at) {
      Zombie z = at.getWorld().spawn(at, Zombie.class, e -> {
         e.setVisibleByDefault(false);
         e.setPersistent(false);
         e.addScoreboardTag("eventyr_watcher");
         e.setSilent(true);
         e.setAI(false);
         e.setInvisible(true);
         e.setCanPickupItems(false);
         e.setRemoveWhenFarAway(false);
         e.setGravity(false);
         e.setShouldBurnInDay(false);
         e.setCollidable(false);
         MobModule.base(e, Attribute.MAX_HEALTH, 1024.0);
         MobModule.base(e, Attribute.KNOCKBACK_RESISTANCE, 1.0);
         MobModule.base(e, Attribute.SCALE, 1.7);
         e.setHealth(1024.0);
         MobModule.markSummoned(e);
      });
      this.p.showEntity(Eventyr.get(), z);
      return z;
   }

   private void enterPhase() {
      this.p.showBossBar(this.bar);
      this.previousRadius = this.radius();
      this.phaseStart = this.age;
      this.clearStage();
      this.phase = WatcherRules.phase(this.hp);
      this.clock = 0;
      this.attacking = false;
      this.clearCopy();
      WatcherModule.log("phase " + (this.phase + 1) + " for " + this.p.getName() + ", HP " + this.hp);
      String name = this.phase == 0 ? "The Gaze" : (this.phase == 1 ? "The Long Night" : "Nothing Behind You");
      Cine.ultFlash(this.p, 10266808, "The Watcher — " + name);
      this.p
         .sendMessage(
            Component.text(
               this.phase == 0
                  ? "The pale lanes cut forward. Step aside."
                  : (this.phase == 1 ? "The eyes remain. Break the mirror before it strikes." : "The fog closes. Listen for the chain; move after each mark."),
               NamedTextColor.GRAY
            )
         );
      this.p.playSound(this.p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.8F, 0.5F);
      if (this.phase > 0) {
         this.p.sendMessage(Component.text("The fog begins closing in three seconds. Move inward.", NamedTextColor.GRAY));
      }

      for (int side : new int[]{-1, 1}) {
         BlockDisplay pillar = this.center.getWorld().spawn(this.center.clone().add(side * 6, 0.0, 0.0), BlockDisplay.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.addScoreboardTag("eventyr_watcher");
            e.setBlock(Material.BLACK_CONCRETE.createBlockData());
            e.setBrightness(new Brightness(0, 0));
            e.setInterpolationDuration(3);
            e.setShadowRadius(0.0F);
         });
         this.stage.add(pillar);
         this.p.showEntity(Eventyr.get(), pillar);
      }
   }

   void tick() {
      if (this.s.p.isFlying()) {
         this.s.p.setFlying(false);
      }

      if (!this.closed) {
         this.age++;
         if (this.p.getWorld() == this.center.getWorld()
            && this.p.isOnline()
            && !this.p.isDead()
            && this.boss.isValid()
            && DuelArena.contains(this.p.getLocation(), false)) {
            if (WatcherRules.phase(this.hp) > this.phase) {
               this.enterPhase();
            }

            if (!WatcherModule.loaded(this.bossDock)) {
               this.lose();
            } else {
               if (!this.boss.getWorld().equals(this.bossDock.getWorld()) || this.boss.getLocation().distanceSquared(this.bossDock) > 0.04) {
                  if (!this.boss.teleport(this.bossDock)
                     || !this.boss.getWorld().equals(this.bossDock.getWorld())
                     || this.boss.getLocation().distanceSquared(this.bossDock) > 0.25) {
                     this.lose();
                     return;
                  }

                  this.s.body.move(this.bossDock);
               }

               this.boss.setVelocity(new Vector());
               this.boss.setFireTicks(0);
               this.boss.setNoDamageTicks(0);
               this.boss.setHealth(1024.0);
               if (this.mirror != null) {
                  if (this.mirror.getWorld() != this.copy.feet.getWorld() || this.mirror.getLocation().distanceSquared(this.copy.feet) > 0.04) {
                     this.mirror.teleport(this.copy.feet);
                  }

                  this.mirror.setVelocity(new Vector());
                  this.mirror.setNoDamageTicks(0);
                  this.mirror.setHealth(1024.0);
               }

               if (this.age % 5 == 0) {
                  this.fog();
                  this.excludeMobs();
               }

               if (this.age % 4 == 0) {
                  Location feet = this.boss.getLocation();
                  this.p.spawnParticle(Particle.SMOKE, feet.clone().add(0.0, 1.0, 0.0), 3, 0.25, 0.8, 0.25, 0.01);
                  this.dust(feet.clone().add(0.0, 0.3, 0.0), 2429747, 1.1F);
               }

               if (this.age % 80 < 12 && this.age % 4 == 0) {
                  DuelArena.watcherLights(this.center.getWorld(), this.age % 8 != 0);
               } else if (this.age % 80 == 12) {
                  DuelArena.watcherLights(this.center.getWorld(), true);
               }

               this.stageTick();
               if (this.age % 20 == 0) {
                  this.bar.progress((float)Math.max(0.0, this.hp / 50000.0));
                  if (this.phase >= 1) {
                     this.s.body.eyesOnly(this.age % 240 < 100);
                     this.p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 35, 0, false, false));
                  }

                  if (this.phase == 2 && this.age % 160 < 40) {
                     this.p.sendActionBar(Component.empty());
                  }
               }

               if (this.hp < 5000.0 && this.age % 40 == 0) {
                  this.p.playSound(this.p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.25F, 0.5F);
                  this.bar.name((Component)Component.text("The Watcher · ENRAGED"));
               }

               if (this.age - this.phaseStart >= 60) {
                  if (!this.attacking && this.clock++ >= (this.hp < 5000.0 ? 18 : (this.phase == 0 ? 45 : 30))) {
                     this.startAttack();
                  }

                  if (this.attacking) {
                     this.attackTick();
                  } else if (this.age % 8 == 0 && this.boss.getLocation().distanceSquared(this.p.getLocation()) > 25.0) {
                     Vector toward = this.p.getLocation().toVector().subtract(this.boss.getLocation().toVector()).setY(0);
                     if (toward.lengthSquared() > 1.0) {
                        Location at = this.m.floor(this.boss.getLocation().add(toward.normalize().multiply(0.8)), 2);
                        if (this.inRing(at)) {
                           this.moveBoss(at);
                        }
                     }
                  }
               }
            }
         } else {
            this.lose();
         }
      }
   }

   double radius() {
      double wanted = WatcherRules.radius(this.phase, this.age);
      double progress = Math.max(0.0, Math.min(1.0, (this.age - this.phaseStart - 60) / 80.0));
      return this.previousRadius + (wanted - this.previousRadius) * progress;
   }

   private void clearStage() {
      this.stage.forEach(Entity::remove);
      this.stage.clear();
   }

   private void stageTick() {
      int t = this.age - this.phaseStart;
      if (t >= 48) {
         this.clearStage();
      } else if (t % 3 == 0) {
         float height = (float)(Math.sin(t / 48.0 * Math.PI) * 11.0 + 0.1);

         for (BlockDisplay d : this.stage) {
            d.setInterpolationDelay(0);
            d.setTransformation(
               new Transformation(
                  new Vector3f(-0.3F, 0.0F, -0.3F), new Quaternionf().rotateZ((float)(t * 0.008)), new Vector3f(0.6F, height, 0.6F), new Quaternionf()
               )
            );
         }

         MFx.ring(this.center.clone().add(0.0, Math.min(8.0, t * 0.18), 0.0), Math.max(2.0, 18.0 - t * 0.3), 40, l -> this.dust(l, 7701654, 1.2F));
         if (t == 24) {
            this.p.playSound(this.center, Sound.BLOCK_END_PORTAL_SPAWN, 0.3F, 0.5F);
         }
      }
   }

   boolean owns(Entity e) {
      return e != null && (e.equals(this.boss) || e.equals(this.mirror));
   }

   boolean hidesHud() {
      return !this.closed && this.attacking && this.attack == 5;
   }

   boolean excludes(Entity entity, Location at) {
      return !this.closed
         && !this.owns(entity)
         && !entity.equals(this.p)
         && !entity.getScoreboardTags().contains("eventyr_watcher")
         && at.getWorld().equals(this.center.getWorld())
         && WatcherModule.horizontal(at, this.center) < Math.pow(this.radius() + 1.0, 2.0)
         && Math.abs(at.getY() - this.center.getY()) < 12.0;
   }

   boolean isolated(EntityDamageEvent e) {
      Entity target = e.getEntity();
      Entity source = e.getDamageSource().getCausingEntity();
      if (this.owns(target)) {
         return !this.p.equals(source);
      } else {
         return target.equals(this.p)
            ? source != null && !this.owns(source) && !source.equals(this.p)
            : source != null && source.equals(this.p) && target instanceof LivingEntity;
      }
   }

   private boolean inRing(Location at) {
      return at != null && at.getWorld().equals(this.center.getWorld()) && DuelArena.contains(at, false);
   }

   private void startAttack() {
      this.attacking = true;
      this.clock = 0;
      this.chain = 0;
      this.attack = Math.floorMod(this.age / 31, this.phase == 0 ? 2 : (this.phase == 1 ? 4 : 6));
      this.mark = this.p.getLocation().clone();
      this.lineStart = this.boss.getLocation().clone();
      this.direction = this.mark.toVector().subtract(this.lineStart.toVector()).setY(0);
      if (this.direction.lengthSquared() < 0.01) {
         this.direction = new Vector(1, 0, 0);
      }

      this.direction.normalize();

      String cue = switch (this.attack) {
         case 0 -> "Long Reach — leave the pale lane";
         case 1 -> "Nothing Behind — turn and step aside";
         case 2 -> "Mirror Hunger — break the copy";
         case 3 -> "The Empty Sky — leave the circle";
         case 4 -> "Three Footsteps — dodge each new circle";
         default -> "Light Theft — reach the clear eye";
      };
      this.p.sendActionBar(Component.text(cue, NamedTextColor.WHITE));
      this.p.playSound(this.mark, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.4F, 0.5F);
      if (this.attack == 1 || this.attack == 4) {
         this.blinkBehind();
         this.mark = this.p.getLocation().clone();
      }

      if (this.attack == 2) {
         this.spawnCopy();
      }

      if (this.attack == 5) {
         this.p.hideBossBar(this.bar);
         this.s.body.eyesOnly(true);
         this.mark = this.center.clone().add(this.direction.clone().multiply(5));
      }
   }

   private int windup() {
      return this.hp < 5000.0 ? 24 : (this.phase == 0 ? 36 : 30);
   }

   private void attackTick() {
      this.clock++;
      if (this.clock <= this.windup()) {
         if (this.clock % 3 == 0) {
            this.telegraph();
         }
      } else {
         if (this.attack == 0) {
            if (inLane(this.p.getLocation(), this.lineStart, this.direction, 9.0, 1.2)) {
               this.hurt(this.phase == 0 ? 24.0 : 36.0);
            }
         } else if (this.attack == 1) {
            if (this.p.getLocation().distanceSquared(this.mark) < 16.0) {
               this.hurt(32 + this.phase * 5);
            }
         } else if (this.attack == 2) {
            if (this.mirror != null && this.p.getLocation().distanceSquared(this.copy.feet) < 49.0) {
               this.hurt(38.0);
            }

            this.clearCopy();
         } else if (this.attack == 3) {
            if (this.clock == this.windup() + 1 && this.p.getLocation().distanceSquared(this.mark) < 12.25) {
               this.p.setVelocity(new Vector(0.0, 0.65, 0.0));
               this.p.playSound(this.p.getLocation(), Sound.ENTITY_ENDERMAN_STARE, 0.25F, 0.5F);
               this.hurt(22.0);
               this.mark = this.p.getLocation().clone();
            }

            if (this.clock < this.windup() + 30) {
               if (this.clock % 3 == 0) {
                  this.warningCircle(this.mark, 3.5);
               }

               return;
            }

            if (WatcherModule.horizontal(this.p.getLocation(), this.mark) < 12.25) {
               this.hurt(28.0);
            }
         } else if (this.attack == 4) {
            if (this.p.getLocation().distanceSquared(this.mark) < 9.0) {
               this.hurt(28.0);
            }

            if (++this.chain < 3) {
               this.clock = 0;
               this.blinkBehind();
               this.mark = this.p.getLocation().clone();
               return;
            }
         } else if (this.attack == 5) {
            if (WatcherModule.horizontal(this.p.getLocation(), this.mark) > 9.0) {
               this.hurt(42.0);
            }

            this.p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 45, 0, false, false));
         }

         if (!this.closed) {
            this.p.playSound(this.mark, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.6F, 0.5F);
            this.p.spawnParticle(Particle.LARGE_SMOKE, this.mark.clone().add(0.0, 1.0, 0.0), 24, 1.2, 1.2, 1.2, 0.03);
            this.p.showBossBar(this.bar);
            this.s.body.eyesOnly(false);
            this.attacking = false;
            this.clock = 0;
         }
      }
   }

   static boolean inLane(Location target, Location start, Vector direction, double length, double width) {
      Vector delta = target.toVector().subtract(start.toVector());
      double along = delta.dot(direction);
      return Math.abs(delta.getY()) < 4.0
         && along >= -0.6
         && along <= length
         && delta.clone().setY(0).subtract(direction.clone().multiply(along)).lengthSquared() < width * width;
   }

   private void telegraph() {
      if (this.attack == 0) {
         for (double d = 0.0; d <= 9.0; d += 0.6) {
            for (double side : new double[]{-1.2, 1.2}) {
               Location l = this.lineStart
                  .clone()
                  .add(this.direction.clone().multiply(d))
                  .add(-this.direction.getZ() * side, 0.15, this.direction.getX() * side);
               this.dust(l, 11912911, 0.65F);
            }
         }
      } else if (this.attack == 2 && this.copy != null) {
         this.warningCircle(this.copy.feet, 7.0);
      } else {
         this.warningCircle(this.mark, this.attack == 5 ? 3.0 : (this.attack == 3 ? 3.5 : (this.attack == 4 ? 3.0 : 4.0)));
      }

      if (this.clock == this.windup() - 6) {
         this.p.playSound(this.mark, Sound.BLOCK_NOTE_BLOCK_BELL, 0.5F, 0.5F);
      }
   }

   private void warningCircle(Location at, double r) {
      MFx.ring(at.clone().add(0.0, 0.15, 0.0), r, 24, l -> this.dust(l, 11912911, 0.8F));
   }

   private void dust(Location at, int rgb, float size) {
      this.p.spawnParticle(Particle.DUST, at, 1, 0.0, 0.0, 0.0, 0.0, MFx.dust(rgb, size));
   }

   private void fog() {
      MFx.ring(this.center.clone().add(0.0, 0.3, 0.0), this.radius(), 48, l -> {
         this.p.spawnParticle(Particle.LARGE_SMOKE, l, 1, 0.0, 0.5, 0.0, 0.01);
         this.dust(l, 3158844, 1.5F);
      });
   }

   private void blinkBehind() {
      Vector back = this.p.getLocation().getDirection().setY(0);
      if (back.lengthSquared() < 0.01) {
         back = new Vector(0, 0, 1);
      }

      Location at = this.m.floor(this.p.getLocation().subtract(back.normalize().multiply(4)), 3);
      if (this.inRing(at)) {
         this.moveBoss(at);
      }

      this.p.playSound(this.boss.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.25F, 0.5F);
   }

   private void moveBoss(Location at) {
      at.setDirection(this.p.getLocation().toVector().subtract(at.toVector()));
      if (this.boss.teleport(at)) {
         if (this.boss.getWorld() == at.getWorld() && !(this.boss.getLocation().distanceSquared(at) > 0.25)) {
            this.bossDock = this.boss.getLocation();
            this.s.body.move(this.bossDock);
         } else {
            this.lose();
         }
      }
   }

   private void spawnCopy() {
      this.clearCopy();
      Location at = this.m.floor(this.p.getLocation().add(this.direction.clone().multiply(5)), 3);
      if (this.inRing(at)) {
         this.mirror = this.proxy(at);
         this.copy = new WatcherBody(this.p, at);
      }
   }

   private void clearCopy() {
      if (this.copy != null) {
         this.copy.close();
      }

      this.copy = null;
      if (this.mirror != null) {
         this.mirror.remove();
      }

      this.mirror = null;
   }

   private void hurt(double amount) {
      if (!this.closed && this.p.isOnline() && !this.p.isDead() && this.boss.isValid() && this.p.getWorld() == this.center.getWorld()) {
         Damage.deal(this.boss, this.p, Math.min(amount, Cine.maxHp(this.p) * 0.7));
      }
   }

   boolean damage(EntityDamageEvent e) {
      Entity target = e.getEntity();
      Entity source = e.getDamageSource().getCausingEntity();
      if (!target.equals(this.boss) && !target.equals(this.mirror)) {
         if (target.equals(this.p) && source != null && !source.equals(this.boss) && !source.equals(this.mirror) && !source.equals(this.p)) {
            e.setCancelled(true);
            return true;
         } else if (source != null && source.equals(this.p) && target instanceof LivingEntity && !target.equals(this.p)) {
            e.setCancelled(true);
            return true;
         } else {
            return false;
         }
      } else if (!this.s.duel.watcherFighting(this.s) || !this.p.equals(source) || !this.inRing(this.p.getLocation()) || !Double.isFinite(e.getFinalDamage())) {
         e.setCancelled(true);
         return true;
      } else if (target.equals(this.mirror)) {
         e.setCancelled(true);
         this.clearCopy();
         return true;
      } else {
         double dealt = WatcherRules.take(this.hp, e.getFinalDamage());
         this.hp -= dealt;
         e.setDamage(0.001);
         CombatFeedback.show(this.p, this.boss, dealt);
         if (this.hp <= 0.0) {
            e.setCancelled(true);
            this.win();
         }

         return true;
      }
   }

   void move(PlayerMoveEvent e) {
      if (!this.closed && e.getTo() != null) {
         if (!e.getPlayer().equals(this.p) && DuelArena.owns(e.getTo())) {
            e.setCancelled(true);
         }
      }
   }

   private void excludeMobs() {
      for (Entity e : this.center
         .getWorld()
         .getNearbyEntities(this.center, 24.0, 12.0, 24.0, ex -> ex instanceof Mob && !ex.equals(this.boss) && !ex.equals(this.mirror))) {
         if (WatcherModule.horizontal(e.getLocation(), this.center) > Math.pow(this.radius() + 1.0, 2.0)) {
            this.mobOutside.put(e.getUniqueId(), e.getLocation());
         } else {
            Location previous = this.mobOutside.get(e.getUniqueId());
            if (previous != null && WatcherModule.loaded(previous)) {
               e.teleport(previous);
            } else if (e instanceof Mob mob) {
               mob.setTarget(null);
               mob.getPathfinder().stopPathfinding();
            }
         }
      }

      if (this.age % 100 == 0) {
         this.mobOutside.keySet().removeIf(id -> Bukkit.getEntity(id) == null);
      }
   }

   boolean touches(Chunk c) {
      return c.getWorld().equals(this.center.getWorld())
         && Math.abs((this.center.getBlockX() >> 4) - c.getX()) <= 2
         && Math.abs((this.center.getBlockZ() >> 4) - c.getZ()) <= 2;
   }

   private void win() {
      if (!this.closed) {
         WatcherModule.log("victory for " + this.p.getName() + "; awarding existing unique relic pool");
         if ("shadowblade_of_the_monarch".equals(MythicModule.mythicId(this.p.getInventory().getItemInMainHand()))) {
            Eventyr.get().getLogger().info("[shadows] Watcher capture excluded: private encounter tied to its viewer and arena");
            this.p.sendMessage(Component.text("The Watcher cannot be stored: it is bound to its private encounter.", NamedTextColor.GRAY));
         }

         Location death = this.boss.getLocation();
         this.p.spawnParticle(Particle.LARGE_SMOKE, death.clone().add(0.0, 1.7, 0.0), 80, 0.6, 1.4, 0.6, 0.04);
         this.p.playSound(death, Sound.ENTITY_WARDEN_DEATH, 0.8F, 0.5F);
         this.s.close();
         this.m.rewards.award(this.p);
         this.p
            .getInventory()
            .addItem(new ItemStack[]{new ItemStack(Material.DIAMOND, 64), new ItemStack(Material.NETHERITE_INGOT, 4)})
            .values()
            .forEach(item -> this.p.getWorld().dropItem(this.p.getLocation(), item));
         AdvancementModule.event(this.p, "watcher_defeated");
         TitleModule.grant(this.p, "faced_the_watcher");
         this.p
            .getPersistentDataContainer()
            .set(
               WatcherModule.NEXT,
               PersistentDataType.LONG,
               System.currentTimeMillis() + Math.max(86400L, Eventyr.get().getConfig().getLong("scary.watcher.victory_cooldown_seconds", 604800L)) * 1000L
            );
         Bukkit.broadcast(Component.text(this.p.getName() + " has faced the Watcher and won.", NamedTextColor.GRAY));
      }
   }

   private void lose() {
      if (!this.closed) {
         WatcherModule.log("fight lost/invalidated for " + this.p.getName());
         this.p.sendMessage(Component.text("You looked away.", NamedTextColor.GRAY));
         this.s.close();
      }
   }

   @Override
   public void close() {
      if (!this.closed) {
         this.closed = true;
         this.clearCopy();
         this.clearStage();
         if (this.boss != null) {
            this.boss.remove();
         }

         this.p.hideBossBar(this.bar);
         this.sky.run();
         DuelArena.watcherLights(this.center.getWorld(), true);
         AudioModule.music(this.p, "stop");
         this.mobOutside.clear();
      }
   }
}
