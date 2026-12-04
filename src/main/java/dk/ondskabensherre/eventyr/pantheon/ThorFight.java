package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.WeatherType;
import org.bukkit.Particle.DustOptions;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Slime;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

final class ThorFight {
   static final String[] MOVES = new String[]{"Mjolnir's Sentence", "Black Bifrost", "The Broken Oath", "Ragnarok Cross"};
   static final NamespacedKey SEEN = Keys.key("thor_intro_seen");
   static final NamespacedKey DEATH_SEEN = Keys.key("thor_death_seen");
   final PantheonModule module;
   final Location home;
   final boolean practice;
   final ThorHealth health = new ThorHealth();
   final Map<UUID, Double> contributions = new LinkedHashMap<>();
   final Map<Player, ThorFight.Sky> skies = new HashMap<>();
   final Map<Player, PantheonCamera> cameras = new HashMap<>();
   Slime base;
   Rig rig;
   BossBar bar;
   ThorShape shape;
   final PantheonPhase phaseScene = new PantheonPhase();
   ThorStorm storm;
   int age;
   int castAt;
   int moveIndex;
   int next = 140;
   int death = -1;
   int absent;
   int phase;
   boolean closed;

   ThorFight(PantheonModule m, Location home) {
      this(m, home, true);
   }

   ThorFight(PantheonModule m, Location home, boolean practice) {
      this.module = m;
      this.home = home.clone();
      this.practice = practice;
   }

   void spawn() {
      if (!this.practice && !PantheonModule.enabled()) {
         throw new IllegalStateException("Pantheon disabled");
      } else {
         this.base = proxy(this.home.clone().add(0.0, -9.0, 0.0), 10);
         this.rig = RigModule.get().spawn("thor", this.base);
         if (this.rig == null) {
            this.base.remove();
            throw new IllegalStateException("Thor rig unavailable");
         } else {
            this.rig.playOnce("arrival");
            this.bar = Bukkit.createBossBar(
               "Thor · The storm remembers" + (this.practice ? " [PRACTICE · NO LOOT]" : ""), BarColor.PURPLE, BarStyle.SEGMENTED_10
            );

            for (Player p : this.audience()) {
               this.skies.put(p, new ThorFight.Sky(p.getPlayerTimeOffset(), p.isPlayerTimeRelative(), p.getPlayerWeather()));
               // The storm is an overhead particle canopy; daylight and weather remain readable.
               p.sendMessage(Component.text("The golden hall falls silent. A black storm has learned his name."));
               p.playSound(this.home, "eventyr:music.boss_thor", SoundCategory.MUSIC, 0.65F, 1.0F);
               this.cameras.put(p, new PantheonCamera(p, this.home, false));
            }
         }
      }
   }

   static Slime proxy(Location at, int size) {
      return at.getWorld().spawn(at, Slime.class, SpawnReason.CUSTOM, s -> {
         s.setSize(size);
         s.setAI(false);
         s.setGravity(false);
         s.setInvisible(true);
         s.setSilent(true);
         s.setPersistent(false);
         s.setRemoveWhenFarAway(false);
         s.setCollidable(false);
         s.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000.0);
         s.setHealth(1000.0);
         AttributeInstance a = s.getAttribute(Attribute.ATTACK_DAMAGE);
         if (a != null) {
            a.setBaseValue(0.0);
         }

         AttributeInstance armor = s.getAttribute(Attribute.ARMOR);
         if (armor != null) {
            armor.setBaseValue(0.0);
         }

         s.addScoreboardTag("eventyr_pantheon_prop");
         s.addScoreboardTag("eventyr_boss");
         s.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
      });
   }

   List<Player> audience() {
      return this.home
         .getWorld()
         .getPlayers()
         .stream()
         .filter(PantheonModule::allowed)
         .filter(p -> !p.isDead() && p.getLocation().distanceSquared(this.home) < 5184.0)
         .toList();
   }

   List<Player> fighters() {
      return this.audience()
         .stream()
         .filter(p -> p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
         .filter(
            p -> p.getLocation().getY() >= 99.0
               && p.getLocation().getY() < 116.0
               && Math.hypot(p.getLocation().getX() - this.home.getX(), p.getLocation().getZ() - this.home.getZ()) < 35.0
         )
         .toList();
   }

   void damage(EntityDamageEvent e) {
      double amount = e.getFinalDamage();
      e.setCancelled(true);
      if (!this.closed && this.age >= 100 && this.death < 0 && e instanceof EntityDamageByEntityEvent hit) {
         Player p = hit.getDamager() instanceof Player ax
            ? ax
            : (hit.getDamager() instanceof Projectile a && a.getShooter() instanceof Player b ? b : ShadowArmy.owner(hit.getDamager()));
         if (p != null && this.fighters().contains(p) && Double.isFinite(amount) && !(amount <= 0.0)) {
            this.health.calibrate(PantheonBalance.gear(p));
            if (!this.contributions.containsKey(p.getUniqueId())) {
               this.health.grow(this.contributions.size() + 1);
            }

            double credited = Math.min(amount, this.health.hp);
            this.health.hit(amount);
            this.contributions.merge(p.getUniqueId(), credited, Double::sum);
            this.rig.hurt();
         }
      }
   }

   void tick() {
      if (!this.closed) {
         this.age++;
         if (this.base.isValid() && this.age <= 42000) {
            List<Player> viewers = this.audience();
            List<Player> players = this.fighters();
            this.absent = players.isEmpty() ? this.absent + 1 : 0;
            if (this.absent > 600) {
               this.module.reset("Thor loses interest in an empty hall. The storm sleeps again.");
            } else {
               for (Player p : List.copyOf(this.bar.getPlayers())) {
                  if (!viewers.contains(p)) {
                     this.bar.removePlayer(p);
                  }
               }

               viewers.forEach(px -> {
                  if (!this.bar.getPlayers().contains(px)) {
                     this.bar.addPlayer(px);
                  }
               });
               this.bar.setTitle("Thor · " + ThorHealth.PHASES[this.health.phase] + (this.practice ? " [PRACTICE · NO LOOT]" : ""));
               this.bar.setProgress(Math.clamp(this.health.hp / this.health.max, 0.0, 1.0));
               if (this.health.hp <= 0.0 && this.death < 0) {
                  this.death = this.age;
                  this.shape = null;
                  this.storm = null;
                  this.rig.die();

                  for (Player px : viewers) {
                     px.sendMessage(Component.text("Mjolnir falls. Beneath the thunder, a god remembers the light."));
                     px.playSound(px.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.0F, 0.5F);
                     this.cameras.put(px, new PantheonCamera(px, this.home, true));
                  }
               }

               if (this.death >= 0) {
                  this.deathScene(viewers);
               } else if (this.age <= 100) {
                  this.cameras.values().forEach(c -> c.tick(this.home, this.age / 100.0, false));
                  this.base.teleport(this.home.clone().add(0.0, -9.0 * (1.0 - this.age / 100.0), 0.0));
                  if (this.age == 20 || this.age == 52 || this.age == 82) {
                     for (Player px : viewers) {
                        px.getWorld().strikeLightningEffect(this.home.clone().add(this.age == 52 ? 7.0 : -7.0, 0.0, -2.0));
                        px.playSound(px.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0F, 0.65F);
                     }
                  }

                  if (this.age == 100) {
                     this.closeCameras();

                     for (Player px : viewers) {
                        px.getPersistentDataContainer().set(SEEN, PersistentDataType.BYTE, (byte)1);
                        px.saveData();
                     }
                  }
               } else if (MythicControl.disabled(this.base)) {
                  this.shape = null;
                  this.storm = null;
                  this.next = this.age + 60;
                  this.rig.stop();
               } else {
                  if (this.health.phase != this.phase) {
                     this.phase = this.health.phase;
                     this.shape = null;
                     this.storm = null;
                     this.next = this.age + 80;
                     this.rig.playOnce("phase");
                     this.phaseScene.begin(PantheonGod.THOR, this.home, this.age, this.phase, ThorHealth.PHASES[this.phase], viewers);

                     for (Player px : viewers) {
                        px.sendMessage(Component.text(ThorHealth.PHASES[this.phase]));
                     }
                  }

                  this.phaseScene.tick(PantheonGod.THOR, this.home, this.age, this.phase, viewers);
                  if (this.phaseScene.active(this.age)) return;
                  this.storm(players, viewers);
                  if (this.shape != null) {
                     this.cast(players);
                  } else if (this.age >= this.next && !players.isEmpty()) {
                     this.begin(players.getFirst());
                  } else if (!players.isEmpty()) {
                     this.walk(players.getFirst());
                  }

                  if (this.age % 6 == 0) {
                     for (Player px : viewers) {
                        Location beard = this.rig.bone("beard");
                        Location hammer = this.rig.bone("hammer");
                        if (beard != null) {
                           px.spawnParticle(Particle.ELECTRIC_SPARK, beard, 4, 0.6, 0.8, 0.4, 0.015);
                        }

                        if (hammer != null) {
                           px.spawnParticle(Particle.DUST, hammer, 5, 0.5, 0.5, 0.5, 0.0, new DustOptions(Color.fromRGB(2298674), 1.5F));
                        }
                     }
                  }
               }
            }
         } else {
            this.module.reset("The storm outlasts its challengers. Thor sleeps again.");
         }
      }
   }

   void walk(Player target) {
      Vector d = target.getLocation().toVector().subtract(this.base.getLocation().toVector()).setY(0);
      if (d.length() < 8.0) {
         this.rig.setWalking(false);
      } else {
         d.normalize();
         Location to = this.base.getLocation().add(d.clone().multiply(0.085));
         if (!(Math.hypot(to.getX() - this.home.getX(), to.getZ() - this.home.getZ()) > 29.0)) {
            to.setY(this.home.getY());
            to.setDirection(d);
            this.base.teleport(to);
            this.base.setBodyYaw(to.getYaw());
            this.rig.setWalking(true);
         }
      }
   }

   int warning() {
      return this.shape != null && this.shape.kind() >= 2 ? 56 : 48;
   }

   void begin(Player p) {
      int kind = this.moveIndex++ % 4;
      Location at = this.base.getLocation();
      Vector d = p.getLocation().toVector().subtract(at.toVector()).setY(0);
      if (d.lengthSquared() < 0.001) {
         d = new Vector(0, 0, 1);
      }

      d.normalize();
      if (kind == 0) {
         at = p.getLocation();
      }

      this.shape = new ThorShape(kind, at.getX(), at.getZ(), d.getX(), d.getZ());
      this.castAt = this.age;
      this.base.setBodyYaw((float)Math.toDegrees(Math.atan2(-d.getX(), d.getZ())));
      this.rig.setWalking(false);
      this.rig.playSpan("windup_" + kind, this.warning());

      String hint = switch (kind) {
         case 0 -> "leave the hammer circle";
         case 1 -> "sidestep the fixed lightning lane";
         case 2 -> "jump the low storm ring or move inside";
         default -> "move into a gap between the four arms";
      };

      PantheonTelegraph.windup(PantheonGod.THOR, this.base.getLocation(), this.audience());
      for (Player player : this.audience()) {
         player.sendActionBar(Component.text(MOVES[kind] + " · " + hint));
      }
   }

   void cast(List<Player> players) {
      if ((this.age - this.castAt) % 4 == 0) {
         this.draw(this.shape, this.audience());
      }

      if (this.age - this.castAt >= this.warning()) {
         int kind = this.shape.kind();

         for (Player p : players) {
            Location at = p.getLocation();
            if (this.shape.contains(at.getX(), at.getY(), at.getZ()) && dk.ondskabensherre.eventyr.pantheon.PantheonBalance.sees(this.base, p)) {
               Damage.deal(this.base, p, (18 + this.health.phase * 2 + (kind == 3 ? 2 : 0)) * this.health.damageScale(), DamageType.MOB_ATTACK);
            }
         }

         this.impact(this.shape, this.audience());

         for (Player px : this.audience()) {
            px.playSound(this.base.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 1.4F, 0.6F);
         }

         this.rig.playOnce("strike_" + kind);
         this.shape = null;
         this.next = this.age + Math.max(kind == 1 ? 64 : 48, 86 - this.health.phase * 12);
      }
   }

   void storm(List<Player> players, List<Player> viewers) {
      if (this.storm == null && this.age % 200 == 0 && !players.isEmpty()) {
         Location at = players.getFirst().getLocation();
         this.storm = new ThorStorm(at.getX(), at.getZ(), this.age);

         PantheonTelegraph.windup(PantheonGod.THOR, this.home, viewers);
         for (Player p : viewers) {
            p.sendMessage(Component.text("The roof vortex locks a strike. Leave the glowing four-block circle!"));
         }
      }

      if (this.storm != null) {
         if ((this.age - this.storm.warnedAt()) % 4 == 0) {
            ThorStorm locked = this.storm;
            PantheonTelegraph.draw(PantheonGod.THOR, this.home, locked, locked.x(), locked.z(), 5,
                  (x, z) -> locked.contains(x, 99, z), this.age - locked.warnedAt(), ThorStorm.WARNING, viewers);
         }

         if (this.storm.ready(this.age)) {
            for (Player p : players) {
               Location at = p.getLocation();
               if (this.storm.contains(at.getX(), at.getY(), at.getZ())) {
                  Damage.deal(this.base, p, (14 + this.health.phase * 2) * this.health.damageScale(), DamageType.MOB_ATTACK);
               }
            }

            for (Player px : viewers) {
               for (int j = 0; j < 45; j++) {
                  double bend = j == 0 ? 0.0 : Math.sin(j * 2.4) * 0.7;
                  PantheonAtmosphere.dust(
                     px,
                     new Location(this.home.getWorld(), this.storm.x() + bend, 99.0 + j * 1.7, this.storm.z() - bend),
                     j % 3 == 0 ? 13481471 : 1051419,
                     2.5F
                  );
               }

               px.playSound(new Location(this.home.getWorld(), this.storm.x(), 99.0, this.storm.z()), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0F, 0.7F);
            }

            this.storm = null;
         }
      }
   }

   void impact(ThorShape s, List<Player> viewers) {
      if (s.kind() == 2) {
         for (Player p : viewers) {
            for (double radius : new double[]{8.0, 15.0}) {
               for (int k = 0; k < 32; k++) {
                  double a = k * Math.PI / 16.0;
                  Location at = new Location(this.home.getWorld(), s.x() + Math.cos(a) * radius, 99.2, s.z() + Math.sin(a) * radius);
                  p.spawnParticle(Particle.DUST, at, 1, 0.0, 0.0, 0.0, 0.0, new DustOptions(Color.fromRGB(8513279), 1.6F));
               }
            }
         }
      } else {
         int forks = s.kind() == 3 ? 4 : (s.kind() == 1 ? 3 : 1);

         for (Player p : viewers) {
            for (int fork = 0; fork < forks; fork++) {
               for (int j = 0; j < 18; j++) {
                  double along = s.kind() == 1 ? 5 + fork * 9 : (s.kind() == 3 ? (fork == 0 ? 12 : (fork == 1 ? -12 : 0)) : 0.0);
                  double side = s.kind() == 3 ? (fork == 2 ? 12 : (fork == 3 ? -12 : 0)) : 0.0;
                  double bend = Math.sin(j * 2.3 + fork) * (0.2 + j * 0.04);
                  Location at = new Location(
                     this.home.getWorld(), s.x() + s.dx() * along + s.dz() * side + bend, 99.0 + (17 - j) * 0.85, s.z() + s.dz() * along - s.dx() * side - bend
                  );
                  p.spawnParticle(Particle.DUST, at, 1, 0.0, 0.0, 0.0, 0.0, new DustOptions(Color.fromRGB(1051160), 2.0F));
                  p.spawnParticle(Particle.DUST, at.clone().add(0.13, 0.0, 0.13), 1, 0.0, 0.0, 0.0, 0.0, new DustOptions(Color.fromRGB(12887039), 0.65F));
               }
            }
         }
      }
   }

   void draw(ThorShape s, List<Player> players) {
      PantheonTelegraph.draw(PantheonGod.THOR, this.home, s, s.x(), s.z(), 41,
            (x, z) -> s.contains(x, 99, z), this.age - this.castAt, this.warning(), players);
      PantheonTelegraph.countdown(MOVES[s.kind()], this.age - this.castAt, this.warning(), players);
   }

   void deathScene(List<Player> viewers) {
      int t = this.age - this.death;
      this.cameras.values().forEach(c -> c.tick(this.home, t / 90.0, true));
      if (t % 8 == 0) {
         for (Player p : viewers) {
            p.spawnParticle(Particle.END_ROD, this.home.clone().add(0.0, 2.0 + t * 0.06, 0.0), 20, 2.0, 0.4, 2.0, 0.02);
            if (t == 32) {
               p.resetPlayerWeather();
               p.playSound(this.home, Sound.BLOCK_BEACON_ACTIVATE, 1.0F, 0.6F);
            }
         }
      }

      if (t >= 90) {
         for (Player px : viewers) {
            px.getPersistentDataContainer().set(DEATH_SEEN, PersistentDataType.BYTE, (byte)1);
            px.saveData();
         }

         if (!this.practice && PantheonModule.enabled()) {
            PantheonProgress.award(PantheonGod.THOR, this.contributions, Math.max(1, this.death - 100) / 20.0);
         }

         this.module.stop();
      }
   }

   void skip(Player p) {
      if (!PantheonModule.allSeen(this.audience(), p, this.death >= 0 ? DEATH_SEEN : SEEN)) {
         p.sendMessage(Component.text("Everyone here must have watched this cinematic once before it can be skipped."));
      } else {
         if (this.death >= 0) {
            this.death = this.age - 89;
         } else if (this.age < 100) {
            this.age = 100;
            this.closeCameras();
            this.base.teleport(this.home);
            this.next = this.age + 40;
            this.rig.stop();
         }
      }
   }

   /** A player leaves mid-encounter (quit, death, /pantheon leave): restore only their view; the fight goes on. */
   void release(Player p) {
      PantheonCamera c = this.cameras.remove(p);
      if (c != null) {
         try {
            c.close();
         } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon camera restore pending in durable receipt", (Throwable)ex);
         }
      }

      if (this.bar != null) {
         this.bar.removePlayer(p);
      }

      ThorFight.Sky s = this.skies.remove(p);
      if (s != null) {
         restoreWeather(p, s);
      }

      p.stopSound("eventyr:music.boss_thor", SoundCategory.MUSIC);
   }

   static void restoreSky(Player p, ThorFight.Sky s) {
      p.setPlayerTime(s.time(), s.relative());
      restoreWeather(p, s);
   }

   static void restoreWeather(Player p, ThorFight.Sky s) {
      if (s.weather() == null) {
         p.resetPlayerWeather();
      } else {
         p.setPlayerWeather(s.weather());
      }
   }

   void closeCameras() {
      for (PantheonCamera camera : this.cameras.values()) {
         try {
            camera.close();
         } catch (RuntimeException var4) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon camera restore pending in durable receipt", (Throwable)var4);
         }
      }

      this.cameras.clear();
   }

   void close() {
      if (!this.closed) {
         this.closed = true;
         this.shape = null;
         this.storm = null;
         this.closeCameras();
         if (this.bar != null) {
            this.bar.removeAll();
         }

         if (this.rig != null) {
            this.rig.remove();
         }

         if (this.base != null) {
            this.base.remove();
         }

         for (Entry<Player, ThorFight.Sky> e : this.skies.entrySet()) {
            if (e.getKey().isOnline()) {
               Player p = e.getKey();
               ThorFight.Sky s = e.getValue();
               p.stopSound("eventyr:music.boss_thor", SoundCategory.MUSIC);
               if (s.weather() == null) {
                  p.resetPlayerWeather();
               } else {
                  p.setPlayerWeather(s.weather());
               }
            }
         }

         this.skies.clear();
      }
   }

   record Sky(long time, boolean relative, WeatherType weather) {
   }
}
