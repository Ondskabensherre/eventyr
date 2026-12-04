package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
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
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.WeatherType;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Slime;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

final class ZeusFight {
   static final String[] MOVES = new String[]{"Edict of the Sky King", "The Royal Schism", "Black Aegis", "Olympus Unmade"};
   static final NamespacedKey SEEN = Keys.key("zeus_intro_seen");
   static final NamespacedKey DEATH_SEEN = Keys.key("zeus_death_seen");
   final PantheonModule module;
   final Location home;
   final boolean practice;
   final ZeusHealth health = new ZeusHealth();
   final Map<UUID, Double> contributions = new LinkedHashMap<>();
   final Map<Player, ThorFight.Sky> skies = new HashMap<>();
   final Map<Player, PantheonCamera> cameras = new HashMap<>();
   final List<ZeusEagle> eagles = new ArrayList<>();
   Slime base;
   Rig rig;
   BossBar bar;
   ZeusShape shape;
   final PantheonPhase phaseScene = new PantheonPhase();
   ZeusTerrace terrace;
   int age;
   int castAt;
   int moveIndex;
   int next = 150;
   int death = -1;
   int absent;
   int phase;
   int eagleAt = 300;
   boolean closed;

   ZeusFight(PantheonModule m, Location home) {
      this(m, home, true);
   }

   ZeusFight(PantheonModule m, Location home, boolean practice) {
      this.module = m;
      this.home = home.clone();
      this.practice = practice;
   }

   void spawn() {
      if (!this.practice && !PantheonModule.enabled()) {
         throw new IllegalStateException("Pantheon disabled");
      } else {
         this.base = ThorFight.proxy(this.home.clone().add(0.0, 19.0, 0.0), 10);
         this.rig = RigModule.get().spawn("zeus", this.base);
         if (this.rig == null) {
            this.base.remove();
            throw new IllegalStateException("Zeus rig unavailable");
         } else {
            this.rig.playOnce("arrival");
            this.terrace = new ZeusTerrace(this.home);
            this.bar = Bukkit.createBossBar("Zeus · The sky splits" + (this.practice ? " [PRACTICE · NO LOOT]" : ""), BarColor.BLUE, BarStyle.SEGMENTED_10);

            for (Player p : this.audience()) {
               this.skies.put(p, new ThorFight.Sky(p.getPlayerTimeOffset(), p.isPlayerTimeRelative(), p.getPlayerWeather()));
               // Olympus darkens through overhead clouds, without changing the player clock.
               p.sendMessage(Component.text("The sky splits above the empty throne. A king descends on black lightning."));
               p.playSound(this.home, "eventyr:music.boss_zeus", SoundCategory.MUSIC, 0.65F, 1.0F);
               PantheonCamera camera = new PantheonCamera(p, this.home, false);
               camera.tick(this.home, 0.0, false, 19.0);
               this.cameras.put(p, camera);
            }
         }
      }
   }

   List<Player> audience() {
      return this.home
         .getWorld()
         .getPlayers()
         .stream()
         .filter(PantheonModule::allowed)
         .filter(p -> !p.isDead() && p.getLocation().distanceSquared(this.home) < 5776.0)
         .toList();
   }

   List<Player> fighters() {
      return this.audience()
         .stream()
         .filter(p -> p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
         .filter(
            p -> p.getLocation().getY() >= 133.0
               && p.getLocation().getY() < 148.0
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
               this.module.reset("Zeus looks down on an empty terrace. The sky closes.");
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
               this.bar.setTitle("Zeus · " + ZeusHealth.PHASES[this.health.phase] + (this.practice ? " [PRACTICE · NO LOOT]" : ""));
               this.bar.setProgress(Math.clamp(this.health.hp / this.health.max, 0.0, 1.0));
               if (this.health.hp <= 0.0 && this.death < 0) {
                  this.death = this.age;
                  this.cancelCasts();
                  this.terrace.close();
                  this.rig.die();

                  for (Player px : viewers) {
                     px.sendMessage(Component.text("The black laurel shatters. For one breath, Olympus sees its king."));
                     px.playSound(this.home, Sound.BLOCK_BEACON_DEACTIVATE, 1.0F, 0.55F);
                     this.cameras.put(px, new PantheonCamera(px, this.home, true));
                  }
               }

               if (this.death >= 0) {
                  this.deathScene(viewers);
               } else if (this.age <= 100) {
                  double lift = 19.0 * Math.pow(1.0 - this.age / 100.0, 2.0);
                  this.cameras.values().forEach(c -> c.tick(this.home, this.age / 100.0, false, lift));
                  this.base.teleport(this.home.clone().add(0.0, lift, 0.0));
                  if (this.age % 4 == 0) {
                     for (Player px : viewers) {
                        for (int j = 0; j < 30; j++) {
                           PantheonAtmosphere.dust(
                              px, this.home.clone().add((j - 15) * 1.5, 25.0 + Math.sin(j) * 0.7, 0.0), j % 3 == 0 ? 15192831 : 1051420, 2.4F
                           );
                        }

                        lightning(px, this.home.clone().add(0.0, Math.max(0.0, 19.0 * (1.0 - this.age / 100.0)), 0.0), 22);
                     }
                  }

                  if (this.age == 24 || this.age == 64 || this.age == 88) {
                     for (Player px : viewers) {
                        px.playSound(this.home, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0F, 0.65F);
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
                  this.cancelCasts();
                  this.terrace.cancelWarning();
                  this.next = this.age + 70;
                  this.eagleAt = this.age + 180;
                  this.rig.stop();
               } else {
                  if (this.health.phase != this.phase) {
                     this.phase = this.health.phase;
                     this.cancelCasts();
                     this.next = this.age + 100;
                     this.eagleAt = this.age + 150;
                     this.rig.playOnce("phase");
                     this.phaseScene.begin(PantheonGod.ZEUS, this.home, this.age, this.phase, ZeusHealth.PHASES[this.phase], viewers);

                     for (Player px : viewers) {
                        px.sendMessage(Component.text(ZeusHealth.PHASES[this.phase] + (this.phase >= 2 ? " · The king rises above the ruined floor." : "")));
                     }
                  }

                  this.phaseScene.tick(PantheonGod.ZEUS, this.home, this.age, this.phase, viewers);
                  if (this.phaseScene.active(this.age)) return;
                  this.terrace.tick(this.age, this.phase, viewers);
                  if (this.phase >= 1 && this.age >= this.eagleAt && !players.isEmpty()) {
                     this.summon(players, viewers);
                     this.eagleAt = this.age + (this.phase == 3 ? 200 : 260);
                  }

                  for (ZeusEagle eagle : this.eagles) {
                     eagle.tick(this.age, players, viewers, this.health.damageScale());
                  }

                  this.eagles.removeIf(e -> e.closed);
                  if (this.shape != null) {
                     this.cast(players);
                  } else if (this.age >= this.next && !players.isEmpty()) {
                     this.begin(players.getFirst());
                  } else if (!players.isEmpty()) {
                     this.move(players.getFirst());
                  }

                  if (this.age % 8 == 0) {
                     for (Player px : viewers) {
                        Location beard = this.rig.bone("beard");
                        if (beard != null) {
                           px.spawnParticle(Particle.CLOUD, beard, 3, 0.5, 0.4, 0.5, 0.008);
                        }
                     }
                  }
               }
            }
         } else {
            this.module.reset("The sky outlasts its challengers. Zeus sleeps again.");
         }
      }
   }

   void move(Player target) {
      Vector d = target.getLocation().toVector().subtract(this.base.getLocation().toVector()).setY(0);
      Location to = this.base.getLocation();
      if (d.lengthSquared() > 100.0) {
         to.add(d.clone().normalize().multiply(this.phase >= 2 ? 0.065 : 0.04));
      }

      if (!(Math.hypot(to.getX() - this.home.getX(), to.getZ() - this.home.getZ()) > 24.0)) {
         if (this.home.getWorld().isChunkLoaded(to.getBlockX() >> 4, to.getBlockZ() >> 4)) {
            to.setY(this.home.getY() + (this.phase >= 2 ? 3.0 + Math.sin(this.age * 0.04) * 0.5 : 0.0));
            if (d.lengthSquared() > 0.001) {
               to.setDirection(d);
            }

            this.base.teleport(to);
            this.base.setBodyYaw(to.getYaw());
            if (this.phase >= 2) {
               this.rig.setWalking(false);
               if (!this.rig.busy()) {
                  this.rig.play("hover");
               }
            } else {
               this.rig.setWalking(d.lengthSquared() > 100.0);
            }
         }
      }
   }

   int warning() {
      return this.shape != null && this.shape.kind() >= 2 ? 60 : 52;
   }

   void begin(Player target) {
      int kind = this.moveIndex++ % 4;
      Location at = this.base.getLocation();
      Vector d = target.getLocation().toVector().subtract(at.toVector()).setY(0);
      if (d.lengthSquared() < 0.001) {
         d = new Vector(0, 0, 1);
      }

      d.normalize();
      if (kind == 0) {
         at = target.getLocation();
      }

      this.shape = new ZeusShape(kind, at.getX(), at.getZ(), d.getX(), d.getZ());
      this.castAt = this.age;
      this.base.setBodyYaw((float)Math.toDegrees(Math.atan2(-d.getX(), d.getZ())));
      this.rig.setWalking(false);
      this.rig.playSpan("windup_" + kind, this.warning());

      String hint = switch (kind) {
         case 0 -> "leave the five-block circle";
         case 1 -> "stand between the three fixed lanes";
         case 2 -> "jump the low ring, or leave it";
         default -> "move into a diagonal gap";
      };

      PantheonTelegraph.windup(PantheonGod.ZEUS, this.base.getLocation(), this.audience());
      for (Player p : this.audience()) {
         p.sendActionBar(Component.text(MOVES[kind] + " · " + hint));
      }
   }

   void draw(ZeusShape s, List<Player> viewers) {
      PantheonTelegraph.draw(PantheonGod.ZEUS, this.home, s, s.x(), s.z(), 44,
            (x, z) -> s.contains(x, 133, z), this.age - this.castAt, this.warning(), viewers);
      PantheonTelegraph.countdown(MOVES[s.kind()], this.age - this.castAt, this.warning(), viewers);
   }

   void cast(List<Player> players) {
      if (this.shape != null && !this.closed) {
         if ((this.age - this.castAt) % 4 == 0) {
            this.draw(this.shape, this.audience());
         }

         if (this.age - this.castAt >= this.warning()) {
            ZeusShape s = this.shape;
            int kind = s.kind();

            for (Player p : players) {
               Location at = p.getLocation();
               if (s.contains(at.getX(), at.getY(), at.getZ()) && dk.ondskabensherre.eventyr.pantheon.PantheonBalance.sees(this.base, p)) {
                  Damage.deal(this.base, p, (20 + this.phase * 2 + (kind == 3 ? 4 : 0)) * this.health.damageScale(), DamageType.MOB_ATTACK);
               }
            }

            for (Player px : this.audience()) {
               if (kind == 0) {
                  lightning(px, new Location(this.home.getWorld(), s.x(), 133.0, s.z()), 21);
               } else if (kind == 2) {
                  this.draw(s, List.of(px));
               } else {
                  for (int j = 0; j < 6; j++) {
                     double along = kind == 1 ? 7 + j % 2 * 15 : (j % 3 - 1) * 18;
                     double side = kind == 1 ? (j / 2 - 1) * 10 : 0.0;
                     if (kind == 3 && j >= 3) {
                        side = along;
                        along = 0.0;
                     }

                     lightning(
                        px, new Location(this.home.getWorld(), s.x() + s.dx() * along + s.dz() * side, 133.0, s.z() + s.dz() * along - s.dx() * side), 14
                     );
                  }
               }

               px.playSound(this.base.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 1.2F, 0.6F);
            }

            this.rig.playOnce("strike_" + kind);
            this.shape = null;
            this.next = this.age + Math.max(48, 90 - this.phase * 12);
         }
      }
   }

   static void lightning(Player p, Location at, int height) {
      for (int j = 0; j < 18; j++) {
         double bend = j == 0 ? 0.0 : Math.sin(j * 2.3) * 0.35;
         Location node = at.clone().add(bend, j * height / 17.0, -bend);
         PantheonAtmosphere.dust(p, node, 591632, 2.2F);
         PantheonAtmosphere.dust(p, node.clone().add(0.12, 0.0, 0.12), 13346283, 0.7F);
      }
   }

   void summon(List<Player> players, List<Player> viewers) {
      for (Player p : viewers) {
         p.sendMessage(Component.text("Eagles of the empty throne · leave their fixed dive circles."));
      }

      int count = this.phase >= 3 ? 2 : 1;

      for (int i = 0; i < count && this.eagles.size() < 2; i++) {
         Location at = players.get(i % players.size()).getLocation().clone().add(i == 0 ? 0.0 : 6.0, 0.0, 0.0);
         if (Math.hypot(at.getX() - this.home.getX(), at.getZ() - this.home.getZ()) > 30.0) {
            at = this.home.clone().add(0.0, 0.0, 18.0);
         }

         if (at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            this.eagles.add(new ZeusEagle(at, this.age));
         }
      }
   }

   void cancelCasts() {
      this.shape = null;

      for (ZeusEagle e : this.eagles) {
         e.close();
      }

      this.eagles.clear();
   }

   void deathScene(List<Player> viewers) {
      int t = this.age - this.death;
      this.cameras.values().forEach(c -> c.tick(this.home, t / 100.0, true));
      if (t % 8 == 0) {
         for (Player p : viewers) {
            p.spawnParticle(Particle.END_ROD, this.home.clone().add(0.0, 3.0 + t * 0.09, 0.0), 16, 2.0, 0.5, 2.0, 0.02);
            if (t == 40) {
               p.resetPlayerWeather();
               p.playSound(this.home, Sound.BLOCK_BEACON_ACTIVATE, 1.0F, 0.8F);
            }
         }
      }

      if (t >= 100) {
         for (Player px : viewers) {
            px.getPersistentDataContainer().set(DEATH_SEEN, PersistentDataType.BYTE, (byte)1);
            px.saveData();
         }

         if (!this.practice && PantheonModule.enabled()) {
            PantheonProgress.award(PantheonGod.ZEUS, this.contributions, Math.max(1, this.death - 100) / 20.0);
         }

         this.module.stop();
      }
   }

   void skip(Player p) {
      if (!PantheonModule.allSeen(this.audience(), p, this.death >= 0 ? DEATH_SEEN : SEEN)) {
         p.sendMessage(Component.text("Everyone here must have watched this cinematic once before it can be skipped."));
      } else {
         if (this.death >= 0) {
            this.death = this.age - 99;
         } else if (this.age < 100) {
            this.age = 100;
            this.closeCameras();
            this.base.teleport(this.home);
            this.next = this.age + 50;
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
         ThorFight.restoreWeather(p, s);
      }

      p.stopSound("eventyr:music.boss_zeus", SoundCategory.MUSIC);
   }

   void closeCameras() {
      for (PantheonCamera c : this.cameras.values()) {
         try {
            c.close();
         } catch (RuntimeException var4) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Pantheon camera restore pending in durable receipt", (Throwable)var4);
         }
      }

      this.cameras.clear();
   }

   void close() {
      if (!this.closed) {
         this.closed = true;
         this.cancelCasts();
         if (this.terrace != null) {
            this.terrace.close();
         }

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
               if (s.weather() == null) {
                  p.resetPlayerWeather();
               } else {
                  p.setPlayerWeather(s.weather());
               }

               p.stopSound("eventyr:music.boss_zeus", SoundCategory.MUSIC);
            }
         }

         this.skies.clear();
      }
   }
}
