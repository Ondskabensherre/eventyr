package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.CombatFeedback;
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
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

final class GodFight {
   final PantheonModule module;
   final PantheonGod god;
   final Location home;
   final boolean practice;
   final Map<UUID, Double> contributions = new LinkedHashMap<>();
   final Map<UUID, Integer> sin = new HashMap<>();
   final Map<Player, ThorFight.Sky> skies = new HashMap<>();
   final Map<Player, PantheonCamera> cameras = new HashMap<>();
   final List<GodFight.Minion> minions = new ArrayList<>();
   LivingEntity base;
   Rig rig;
   /** Feral Steve's own controller (phases, attacks, awakening gate, temporary blocks); null for every other god. */
   SteveFight steve;
   /** Steve's "joined the game" act before the fight; null once he punches. */
   SteveIntro intro;
   BossBar bar;
   GodShape shape;
   final PantheonPhase phaseScene = new PantheonPhase();
   String move = "";
   String hint = "";
   double hp;
   double max;
   double gear = 1.0;
   int age;
   int phase;
   int next = 150;
   int castAt;
   int warning = 60;
   int moveIndex;
   int death = -1;
   int absent;
   int feral = -1;
   int light = 4;
   boolean closed;
   boolean calibrated;
   boolean burst;
   boolean awakened;
   int[] pillars = new int[]{0, 0, 0, 0};

   GodFight(PantheonModule module, PantheonGod god) {
      this(module, god, true);
   }

   GodFight(PantheonModule module, PantheonGod god, boolean practice) {
      this.module = module;
      this.god = god;
      this.practice = practice;
      this.home = god.home(module.world);
      this.hp = this.max = god.hp;
   }

   NamespacedKey seen(boolean dying) {
      return Keys.key(this.god.id() + (dying ? "_death_seen" : "_intro_seen"));
   }

   void spawn() {
      if (!this.practice && !PantheonModule.enabled()) {
         throw new IllegalStateException("Pantheon disabled");
      } else {
         this.base = ThorFight.proxy(this.home, this.god == PantheonGod.STEVE ? 2 : 8);
         this.rig = RigModule.get().spawn(this.god.id(), this.base);
         if (this.rig == null) {
            this.base.remove();
            throw new IllegalStateException(this.god.id() + " rig unavailable");
         } else {
            this.rig.playOnce("arrival");
            this.bar = Bukkit.createBossBar(
               this.god.display + (this.practice ? " [PRACTICE - NO LOOT]" : ""),
               this.god == PantheonGod.RA ? BarColor.YELLOW : BarColor.PURPLE,
               BarStyle.SEGMENTED_10
            );

            boolean steve = this.god == PantheonGod.STEVE;
            if (steve) {
               // Steve has no arrival camera: he simply joins the game (SteveIntro). The bar stays hidden until he punches.
               this.bar.setVisible(false);
               this.age = 100;
               this.rig.stop();
            }

            for (Player p : this.audience()) {
               if (steve) {
                  this.skies.put(p, new ThorFight.Sky(p.getPlayerTimeOffset(), p.isPlayerTimeRelative(), p.getPlayerWeather()));
                  p.setPlayerTime(6000L, false);
               }
               if (!steve) {
                  p.sendMessage(Component.text(this.arrival()));
                  this.cameras.put(p, new PantheonCamera(p, this.home, false));
               }

               this.music(p, false);
            }
         }
      }
   }

   String arrival() {
      return switch (this.god) {
         case HEL -> "Behind the frost, one eye weeps. The other has forgotten how.";
         case POSEIDON -> "The sea lifts its broken crown. The drowned king draws breath.";
         case ANUBIS -> "No sword can lighten a heart. Two feathers wait beside the scales.";
         case RA -> "A sun that once crossed the heavens now struggles to rise.";
         case STEVE -> "There is someone standing beneath the seal. Just Steve.";
         default -> this.god.display;
      };
   }

   void music(Player p, boolean stop) {
      String key = "eventyr:music.boss_" + this.god.id();
      if (stop) {
         p.stopSound(key, SoundCategory.MUSIC);
      } else {
         p.playSound(p.getLocation(), key, SoundCategory.MUSIC, 0.65F, 1.0F);
      }
   }

   List<Player> audience() {
      return this.home
         .getWorld()
         .getPlayers()
         .stream()
         .filter(PantheonModule::allowed)
         .filter(p -> !p.isDead() && p.getLocation().distanceSquared(this.home) < 5625.0)
         .toList();
   }

   List<Player> fighters() {
      return this.audience()
         .stream()
         .filter(p -> p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
         .filter(
            p -> p.getLocation().getY() >= this.home.getY() - 0.1
               && p.getLocation().getY() < this.home.getY() + 16.0
               && horizontal(p.getLocation(), this.home) < 35.0
         )
         .toList();
   }

   static double horizontal(Location a, Location b) {
      return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
   }

   static Player credit(EntityDamageEvent e) {
      if (e instanceof EntityDamageByEntityEvent hit) {
         Entity d = hit.getDamager();
         if (d instanceof Player p) {
            return p;
         } else {
            return d instanceof Projectile projectile && projectile.getShooter() instanceof Player p ? p : ShadowArmy.owner(d);
         }
      } else {
         return null;
      }
   }

   boolean owns(Entity e) {
      return e == this.base || this.minions.stream().anyMatch(m -> m.body == e) || this.steve != null && this.steve.owns(e);
   }

   /** Gear calibration on the first hit and party growth on each new contributor (pool only grows, keeps its fraction). */
   void scale(Player p) {
      if (!this.calibrated) {
         this.gear = PantheonBalance.gear(p);
         this.hp = this.hp * this.gear;
         this.max = this.max * this.gear;
         this.calibrated = true;
      }

      if (!this.contributions.containsKey(p.getUniqueId())) {
         double fraction = this.hp / this.max;
         this.max = this.god.hp * this.gear * PantheonBalance.party(this.contributions.size() + 1);
         this.hp = this.max * fraction;
      }
   }

   void damage(EntityDamageEvent e) {
      double amount = e.getFinalDamage();
      e.setCancelled(true);
      Player p = credit(e);
      if (!this.closed
         && this.death < 0
         && this.age >= 100
         && (this.feral < 0 || this.age - this.feral >= 100)
         && p != null
         && this.fighters().contains(p)
         && Double.isFinite(amount)
         && !(amount <= 0.0)) {
         if (this.steve != null) {
            this.steve.damage(e.getEntity(), p, amount, e instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Projectile);
            return;
         }

         for (GodFight.Minion m : this.minions) {
            if (e.getEntity() == m.body) {
               m.hp -= amount;
               if (m.hp <= 0.0) {
                  m.close();
               } else {
                  m.bodyRig.hurt();
               }

               return;
            }
         }

         if (e.getEntity() == this.base) {
            if (this.god == PantheonGod.STEVE && this.feral < 0) {
               this.awakened = true;
            } else {
               if (!this.calibrated) {
                  this.gear = PantheonBalance.gear(p);
                  this.hp = this.hp * this.gear;
                  this.max = this.max * this.gear;
                  this.calibrated = true;
               }

               if (!this.contributions.containsKey(p.getUniqueId())) {
                  double fraction = this.hp / this.max;
                  this.max = this.god.hp * this.gear * PantheonBalance.party(this.contributions.size() + 1);
                  this.hp = this.max * fraction;
               }

               if (this.god == PantheonGod.HEL) {
                  String element = Objects.toString(
                     ItemModule.defOf(p.getInventory().getItemInMainHand()) == null ? null : ItemModule.defOf(p.getInventory().getItemInMainHand()).element, ""
                  );
                  boolean light = Set.of("fire", "light", "holy", "solar", "storm").contains(element);
                  boolean dark = Set.of("void", "shadow", "frost", "ice").contains(element);
                  double yaw = Math.toRadians(this.base.getBodyYaw());
                  double side = (p.getLocation().getX() - this.base.getLocation().getX()) * Math.cos(yaw)
                     + (p.getLocation().getZ() - this.base.getLocation().getZ()) * Math.sin(yaw);
                  if (side >= 0.0 ? !light : !dark) {
                     amount *= 0.75;
                  }
               }

               double dealt = Math.min(amount, this.hp);
               this.hp = Math.max(0.0, this.hp - amount);
               this.contributions.merge(p.getUniqueId(), dealt, Double::sum);
               this.rig.hurt();
               CombatFeedback.show(p, this.base, dealt);
            }
         }
      }
   }

   void tick() {
      if (!this.closed) {
         this.age++;
         // Time cap: 20 minutes per god, 90 for Steve (awakening-gated; STEVE_FINAL.md shows the unawakened math).
         if (this.base.isValid() && this.age <= 1200 * (this.god == PantheonGod.STEVE ? 90 : 20)) {
            List<Player> viewers = this.audience();
            List<Player> players = this.fighters();
            this.absent = players.isEmpty() ? this.absent + 1 : 0;
            if (this.absent > 600) {
               this.module.reset(this.god.display + " returns to slumber; no one is left in the arena.");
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
               this.bar.setTitle(
                  this.steve != null ? this.steve.title() : this.god.display + " - " + this.god.phases[this.phase] + (this.practice ? " [PRACTICE - NO LOOT]" : "")
               );
               this.bar.setProgress(Math.clamp(this.steve != null ? this.steve.barProgress() : this.hp / this.max, 0.0, 1.0));
               if (this.hp <= 0.0 && this.death < 0) {
                  this.death = this.age;
                  this.cancel();
                  this.closeCameras();
                  this.rig.die();

                  for (Player px : viewers) {
                     this.cameras.put(px, new PantheonCamera(px, this.home, true));
                     px.sendMessage(Component.text(this.victory()));
                  }
               }

               if (this.death >= 0) {
                  this.scene(viewers, true);
               } else if (this.age <= 100) {
                  this.scene(viewers, false);
               } else if (this.steve == null && MythicControl.disabled(this.base)) {
                  this.cancel();
                  this.next = this.age + 80;
                  this.rig.stop();
               } else {
                  int wanted = this.hp / this.max <= 0.2 ? 3 : (this.hp / this.max <= 0.45 ? 2 : (this.hp / this.max <= 0.72 ? 1 : 0));
                  if (this.god == PantheonGod.STEVE && this.feral < 0) {
                     if (this.intro == null) {
                        this.intro = new SteveIntro(this, viewers);
                     }

                     if (this.intro.tick(players, viewers)) {
                        this.intro.close();
                        this.intro = null;
                        // feral = age - 100 keeps GodFight's old feral-cinematic window closed for good.
                        this.feral = this.age - 100;
                        this.bar.setVisible(true);
                        this.steve = new SteveFight(this);
                     }
                  } else if (this.steve != null) {
                     this.steve.tick(players, viewers);
                  } else if (this.god != PantheonGod.STEVE || this.feral >= 0) {
                     if (wanted > this.phase) {
                        this.phase = wanted;
                        this.cancel();
                        this.next = this.age + 100;
                        this.rig.playOnce("phase");
                        this.phaseScene.begin(this.god, this.home, this.age, this.phase, this.god.phases[this.phase], viewers);

                        for (Player px : viewers) {
                           px.sendMessage(Component.text(this.god.phases[this.phase]));
                        }
                     }

                     this.phaseScene.tick(this.god, this.home, this.age, this.phase, viewers);
                     if (this.phaseScene.active(this.age)) return;
                     this.resources(players, viewers);
                     this.minions.removeIf(m -> {
                        m.tick(players, viewers);
                        return m.closed;
                     });
                     if (this.shape != null) {
                        this.cast(players, viewers);
                     } else if (this.age >= this.next && !players.isEmpty()) {
                        this.begin(players.getFirst());
                     } else if (!players.isEmpty()) {
                        this.walk(players.getFirst());
                     }
                  }
               }
            }
         } else {
            this.module.reset(this.god.display + " outlasts its challengers and returns to slumber.");
         }
      }
   }

   void scene(List<Player> viewers, boolean dying) {
      int t = dying ? this.age - this.death : this.age;
      this.cameras.values().forEach(c -> c.tick(this.home, t / 100.0, dying));
      if (t % 8 == 0) {
         for (Player p : viewers) {
            p.spawnParticle(dying ? Particle.END_ROD : Particle.REVERSE_PORTAL, this.home.clone().add(0.0, 2.0 + t * 0.035, 0.0), 16, 3.0, 0.5, 3.0, 0.015);
            if (!dying && t == 40) {
               p.playSound(this.home, Sound.BLOCK_BEACON_ACTIVATE, 1.0F, 0.7F);
            }
         }
      }

      if (t >= 100) {
         for (Player px : viewers) {
            px.getPersistentDataContainer().set(this.seen(dying), PersistentDataType.BYTE, (byte)1);
            px.saveData();
         }

         this.closeCameras();
         if (dying) {
            if (!this.practice && PantheonModule.enabled()) {
               PantheonProgress.award(this.god, this.contributions, Math.max(1, this.death - 100) / 20.0);
            }

            this.module.stop();
            return;
         }

         this.next = this.age + 60;
         this.rig.stop();
      }
   }

   String victory() {
      return switch (this.god) {
         case HEL -> "For the first time, both halves close their eyes.";
         case POSEIDON -> "The tide withdraws. A crown of coral rests upon the shore.";
         case ANUBIS -> "The scales are still. Your heart is your own.";
         case RA -> "The dying sun becomes a dawn.";
         case STEVE -> "The thrones remember every name. Steve is only Steve again.";
         default -> "Silence.";
      };
   }

   void walk(Player p) {
      if (this.god != PantheonGod.RA) {
         Vector d = p.getLocation().toVector().subtract(this.base.getLocation().toVector()).setY(0);
         if (d.lengthSquared() < 49.0) {
            this.rig.setWalking(false);
         } else {
            d.normalize();
            Location to = this.base.getLocation().add(d.clone().multiply(this.god == PantheonGod.STEVE ? 0.16 : 0.055));
            to.setY(this.home.getY());
            if (!(horizontal(to, this.home) > 26.0) && this.home.getWorld().isChunkLoaded(to.getBlockX() >> 4, to.getBlockZ() >> 4)) {
               if (to.getBlock().isPassable()) {
                  to.setDirection(d);
                  this.base.teleport(to);
                  this.base.setBodyYaw(to.getYaw());
                  this.rig.setWalking(true);
               }
            }
         }
      }
   }

   void begin(Player p) {
      int k = this.moveIndex++ % 4;
      this.castAt = this.age;
      this.warning = 60;
      this.burst = false;
      Location at = this.base.getLocation();
      Vector d = p.getLocation().toVector().subtract(at.toVector()).setY(0);
      if (d.lengthSquared() < 0.01) {
         d = new Vector(0, 0, 1);
      }

      d.normalize();
      double x = at.getX();
      double z = at.getZ();
      double dx = d.getX();
      double dz = d.getZ();

      GodShape var10001_1 = switch (this.god) {
         case HEL -> {
            switch (k) {
               case 0:
                  yield new GodShape(GodShape.Kind.HALF, x, z, 1.0, 0.0, 0.0, 32.0);
               case 1:
                  yield new GodShape(GodShape.Kind.HALF, x, z, -1.0, 0.0, 0.0, 32.0);
               case 2:
                  yield new GodShape(GodShape.Kind.RING, x, z, dx, dz, 10.0, 22.0);
               default:
                  yield new GodShape(GodShape.Kind.CIRCLE, p.getLocation().getX(), p.getLocation().getZ(), dx, dz, 5.0, 0.0);
            }
         }
         case POSEIDON -> {
            switch (k) {
               case 0:
                  this.warning = 80;
                  yield new GodShape(GodShape.Kind.CIRCLE, this.home.getX(), this.home.getZ(), 0.0, 1.0, 34.0, 0.0);
               case 1:
                  yield new GodShape(GodShape.Kind.CIRCLE, p.getLocation().getX(), p.getLocation().getZ(), dx, dz, 6.0, 0.0);
               case 2:
                  yield new GodShape(GodShape.Kind.LANE, x, z, dx, dz, 2.8, 30.0);
               default:
                  yield new GodShape(GodShape.Kind.RING, this.home.getX(), this.home.getZ(), dx, dz, 12.0, 29.0);
            }
         }
         case ANUBIS -> {
            switch (k) {
               case 0:
               case 1:
                  yield new GodShape(GodShape.Kind.CIRCLE, p.getLocation().getX(), p.getLocation().getZ(), dx, dz, 4.5, 0.0);
               case 2:
                  yield new GodShape(GodShape.Kind.LANE, x, z, dx, dz, 3.0, 30.0);
               default:
                  this.warning = 80;
                  yield new GodShape(GodShape.Kind.CIRCLE, this.home.getX(), this.home.getZ(), 0.0, 1.0, 34.0, 0.0);
            }
         }
         case RA -> {
            switch (k) {
               case 0:
                  yield new GodShape(GodShape.Kind.LANE, x, z, dx, dz, 3.0, 31.0);
               case 1:
                  yield new GodShape(GodShape.Kind.RING, x, z, dx, dz, 9.0, 23.0);
               case 2:
                  yield new GodShape(GodShape.Kind.CIRCLE, p.getLocation().getX(), p.getLocation().getZ(), dx, dz, 5.0, 0.0);
               default:
                  this.warning = 80;
                  this.burst = true;
                  yield new GodShape(GodShape.Kind.CIRCLE, this.home.getX(), this.home.getZ(), 0.0, 1.0, 13.0, 0.0);
            }
         }
         case STEVE -> {
            switch (k) {
               case 0:
                  yield new GodShape(GodShape.Kind.CIRCLE, p.getLocation().getX(), p.getLocation().getZ(), dx, dz, 4.0, 0.0);
               case 1:
                  yield new GodShape(GodShape.Kind.LANE, x, z, dx, dz, 2.0, 32.0);
               case 2:
                  yield new GodShape(GodShape.Kind.CROSS, x, z, dx, dz, 2.0, 30.0);
               default:
                  yield new GodShape(GodShape.Kind.RING, x, z, dx, dz, 9.0, 25.0);
            }
         }
         default -> throw new IllegalStateException("Dedicated Thor/Zeus controller required");
      };

      this.shape = var10001_1;

      String[] names = switch (this.god) {
         case HEL -> new String[]{"The Living Hand", "The Dead Hand", "Winter's Boundary", "Your Own Funeral"};
         case POSEIDON -> new String[]{"The Palace Floods", "The Whirlpool", "The King's Trident", "The Retreating Sea"};
         case ANUBIS -> new String[]{"Mark of the Heart", "Mark of the Heart", "The Judge's Crook", "The Weighing"};
         case RA -> new String[]{"Horizon Spear", "Night on the River", "A Shadow Takes Shape", "The Collapsing Sun"};
         default -> new String[]{"One Punch", "The Sprint", "No Escape?", "The Floor Remembers"};
      };
      this.move = names[k];
      this.hint = this.god == PantheonGod.POSEIDON && k == 0
         ? "climb a turquoise platform - four seconds"
         : (
            this.god == PantheonGod.ANUBIS && k == 3
               ? "cleanse at the white feathers before judgement"
               : (
                  this.burst
                     ? "leave the gold core, then strike"
                     : (
                        this.shape.kind() == GodShape.Kind.HALF
                           ? "cross to the unmarked half"
                           : (this.shape.kind() == GodShape.Kind.RING ? "move inside or outside the ring" : "leave the fixed glowing shape")
                     )
               )
         );
      this.rig.setWalking(false);
      this.rig
         .playSpan(
            this.god == PantheonGod.ANUBIS && k == 3 ? (this.sin.values().stream().anyMatch(n -> n >= 3) ? "weigh_heavy" : "weigh_light") : "windup_" + k,
            this.warning
         );

      PantheonTelegraph.windup(this.god, this.base.getLocation(), this.audience());
      for (Player viewer : this.audience()) {
         viewer.sendActionBar(Component.text(this.move + " - " + this.hint));
      }
   }

   void cast(List<Player> players, List<Player> viewers) {
      int k = (this.moveIndex - 1) % 4;
      if ((this.age - this.castAt) % 4 == 0) {
         PantheonTelegraph.draw(this.god, this.home, this.shape, this.age - this.castAt, this.warning, viewers);
         PantheonTelegraph.countdown(this.move + " - " + this.hint, this.age - this.castAt, this.warning, viewers);
         if (this.god == PantheonGod.POSEIDON && k == 0) {
            for (int i = 0; i < 4; i++) {
               double a = i * Math.PI / 2;
               PantheonTelegraph.refuge(this.home.clone().add(Math.cos(a) * 21, 3, Math.sin(a) * 21), viewers);
            }
         } else if (this.god == PantheonGod.ANUBIS && k == 3) {
            for (int side : new int[]{-1, 1}) PantheonTelegraph.refuge(this.home.clone().add(side * 25, 0, 0), viewers);
         }
      }

      if (this.age - this.castAt >= this.warning) {
         if (this.god == PantheonGod.ANUBIS && k == 3) {
            for (Player p : players) {
               if (this.sin.getOrDefault(p.getUniqueId(), 0) >= 3) {
                  this.summon("devourer", this.home.clone().add(10.0, 0.0, 0.0), 700.0);
                  this.sin.put(p.getUniqueId(), 0);
                  p.sendMessage(Component.text("The Devourer rises. Defeat it; your heart is light again."));
               }
            }
         } else {
            for (Player px : players) {
               Location at = px.getLocation();
               if (this.shape.contains(at.getX(), at.getZ())
                  && PantheonBalance.sees(this.base, px)
                  && (this.god != PantheonGod.POSEIDON || k != 0 || !(at.getY() >= this.home.getY() + 2.4))) {
                  Damage.deal(this.base, px, this.god.damage, DamageType.MOB_ATTACK);
                  if (this.god == PantheonGod.ANUBIS && k <= 1) {
                     this.sin.merge(px.getUniqueId(), 1, Integer::sum);
                  }
               }
            }
         }

         if (this.god == PantheonGod.HEL && k == 3) {
            for (Player pxx : players) {
               if (System.currentTimeMillis() - pxx.getPersistentDataContainer().getOrDefault(Keys.key("pantheon_recent_death"), PersistentDataType.LONG, 0L)
                  < 1800000L) {
                  int before = this.minions.size();
                  this.summon("fallen_soul", this.home.clone().add(-12.0, 0.0, 8.0), 450.0);
                  if (this.minions.size() > before) {
                     GodFight.Minion echo = this.minions.getLast();
                     echo.body.customName(Component.text(pxx.getName() + " - echo of your last death"));
                     echo.body.setCustomNameVisible(true);
                  }
               }
            }
         }

         if (this.god == PantheonGod.RA && k == 2 && this.light < 3) {
            this.summon("ra_shadow", this.home.clone().add(12.0, 0.0, -6.0), 350.0);
         }

         for (Player pxxx : viewers) {
            pxxx.playSound(
               this.base.getLocation(), this.god == PantheonGod.POSEIDON ? Sound.ENTITY_GENERIC_SPLASH : Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.9F, 0.65F
            );
            pxxx.spawnParticle(Particle.END_ROD, this.base.getLocation().add(0.0, 3.0, 0.0), 16, 2.0, 2.0, 2.0, 0.04);
         }

         this.rig.playOnce("strike_" + k);
         this.shape = null;
         this.next = this.age + (this.burst ? 140 : 100 - this.phase * 10);
      }
   }

   void resources(List<Player> players, List<Player> viewers) {
      if (this.god == PantheonGod.ANUBIS && this.age % 10 == 0) {
         for (Player p : players) {
            for (int side : new int[]{-1, 1}) {
               Location feather = this.home.clone().add(side * 25, 0.0, 0.0);
               p.spawnParticle(Particle.END_ROD, feather.clone().add(0.0, 1.0, 0.0), 2, 0.3, 0.8, 0.3, 0.005);
               if (horizontal(p.getLocation(), feather) < 3.0) {
                  this.sin.put(p.getUniqueId(), 0);
                  p.sendActionBar(Component.text("The feather lifts the weight from your heart."));
               }
            }

            p.sendActionBar(Component.text("Heart weight: " + this.sin.getOrDefault(p.getUniqueId(), 0) + " / 3 - white feathers cleanse"));
         }
      }

      if (this.god == PantheonGod.RA) {
         int active = 0;

         for (int i = 0; i < 4; i++) {
            if (this.pillars[i] > this.age) {
               active++;
            }
         }

         this.light = Math.max(0, 4 - this.phase - this.activeDarkness()) + active;
         this.light = Math.min(4, this.light);
         // Sunlight is a combat resource, expressed by pillar flames and the overhead eclipse, never night.

         if (this.age % 8 == 0) {
            for (int ix = 0; ix < 4; ix++) {
               for (Player p : viewers) {
                  Location at = this.pillar(ix);
                  p.spawnParticle(this.pillars[ix] > this.age ? Particle.FLAME : Particle.SOUL, at.clone().add(0.0, 1.0, 0.0), 3, 0.4, 0.7, 0.4, 0.005);
               }
            }
         }

         if (this.age % 100 == 0) {
            for (Player p : players) {
               p.sendActionBar(Component.text("Sunlight " + this.light + "/4 - right-click a gold pillar to rekindle it for 30 seconds"));
            }
         }
      }
   }

   int activeDarkness() {
      return this.phase >= 2 ? 1 : 0;
   }

   Location pillar(int i) {
      double a = i * Math.PI / 2.0;
      return this.home.clone().add(Math.cos(a) * 25.0, 0.0, Math.sin(a) * 25.0);
   }

   boolean interact(Player p, Block block) {
      if (this.god == PantheonGod.RA
         && !this.closed
         && this.death < 0
         && this.age > 100
         && this.fighters().contains(p)
         && block != null
         && block.getType() == Material.GOLD_BLOCK
         && !(Math.abs(block.getY() - this.home.getY()) > 2.0)) {
         for (int i = 0; i < 4; i++) {
            if (horizontal(block.getLocation(), this.pillar(i)) < 3.0 && horizontal(p.getLocation(), this.pillar(i)) < 5.0) {
               this.pillars[i] = this.age + 600;
               p.playSound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1.0F, 1.0F);
               p.sendActionBar(Component.text("A sun pillar burns again."));
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   void summon(String id, Location at, double hp) {
      if (this.minions.size() < 2 && this.home.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
         this.minions.add(new GodFight.Minion(id, at, hp));
      }
   }

   void skip(Player p) {
      if (this.god == PantheonGod.STEVE && this.feral >= 0 && this.age - this.feral < 100) {
         if (!PantheonModule.allSeen(this.audience(), p, Keys.key("steve_feral_seen"))) {
            p.sendMessage(Component.text("Everyone here must have watched Steve's change once before it can be skipped."));
         } else {
            this.feral = this.age - 98;
         }
      } else if (!PantheonModule.allSeen(this.audience(), p, this.seen(this.death >= 0))) {
         p.sendMessage(Component.text("Everyone here must have watched this cinematic once before it can be skipped."));
      } else {
         if (this.death >= 0) {
            this.death = this.age - 99;
         } else if (this.age < 100) {
            this.age = 100;
            this.closeCameras();
            this.next = this.age + 60;
            this.rig.stop();
         }
      }
   }

   void cancel() {
      this.shape = null;
      if (this.intro != null) {
         this.intro.close();
      }
      if (this.steve != null) {
         this.steve.close();
      }

      for (GodFight.Minion m : this.minions) {
         m.close();
      }

      this.minions.clear();
   }

   /** A player leaves mid-encounter (quit, death, /pantheon leave): restore only their view; the fight goes on. */
   void release(Player p) {
      PantheonCamera c = this.cameras.remove(p);
      if (c != null) {
         try {
            c.close();
         } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "God camera recovery receipt retained", (Throwable)ex);
         }
      }

      if (this.bar != null) {
         this.bar.removePlayer(p);
      }

      ThorFight.Sky s = this.skies.remove(p);
      if (s != null) {
         ThorFight.restoreSky(p, s);
      }

      this.music(p, true);
      p.stopSound("eventyr:music.boss_steve_feral", SoundCategory.MUSIC);
      p.stopSound("eventyr:music.boss_final", SoundCategory.MUSIC);
   }

   void closeCameras() {
      for (PantheonCamera c : this.cameras.values()) {
         try {
            c.close();
         } catch (RuntimeException var4) {
            Eventyr.get().getLogger().log(Level.SEVERE, "God camera recovery receipt retained", (Throwable)var4);
         }
      }

      this.cameras.clear();
   }

   void close() {
      if (!this.closed) {
         this.closed = true;
         this.cancel();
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
               p.setPlayerTime(s.time(), s.relative());
               if (s.weather() == null) {
                  p.resetPlayerWeather();
               } else {
                  p.setPlayerWeather(s.weather());
               }

               this.music(p, true);
               p.stopSound("eventyr:music.boss_steve_feral", SoundCategory.MUSIC);
               p.stopSound("eventyr:music.boss_final", SoundCategory.MUSIC);
            }
         }

         this.skies.clear();
      }
   }

   final class Minion {
      final LivingEntity body;
      final Rig bodyRig;
      final String id;
      double hp;
      int warn;
      int ready;
      GodShape mark;
      boolean closed;

      Minion(String id, Location at, double hp) {
         Objects.requireNonNull(GodFight.this);
         super();
         this.warn = -1;
         this.id = id;
         this.hp = hp;
         this.body = ThorFight.proxy(at, 3);
         this.bodyRig = RigModule.get().spawn(id, this.body);
         if (this.bodyRig == null) {
            this.body.remove();
            throw new IllegalStateException(id + " missing");
         } else {
            this.ready = GodFight.this.age + 80;
         }
      }

      void tick(List<Player> players, List<Player> viewers) {
         if (this.closed || !this.body.isValid()) {
            this.close();
         } else if (!players.isEmpty()) {
            if (MythicControl.disabled(this.body)) {
               this.warn = -1;
               this.mark = null;
               this.ready = GodFight.this.age + 80;
               this.bodyRig.stop();
            } else {
               if (this.warn < 0 && GodFight.this.age >= this.ready) {
                  Location at = players.getFirst().getLocation();
                  this.mark = new GodShape(GodShape.Kind.CIRCLE, at.getX(), at.getZ(), 0.0, 1.0, 3.5, 0.0);
                  this.warn = GodFight.this.age;
                  this.bodyRig.playSpan("windup", 48);
                  PantheonTelegraph.windup(GodFight.this.god, this.body.getLocation(), viewers);
               }

               if (this.warn >= 0) {
                  if ((GodFight.this.age - this.warn) % 4 == 0) {
                     PantheonTelegraph.draw(GodFight.this.god, GodFight.this.home, this.mark, GodFight.this.age - this.warn, 48, viewers);
                  }

                  if (GodFight.this.age - this.warn >= 48) {
                     for (Player p : players) {
                        if (this.mark.contains(p.getLocation().getX(), p.getLocation().getZ()) && PantheonBalance.sees(this.body, p)) {
                           Damage.deal(this.body, p, 14.0, DamageType.MOB_ATTACK);
                        }
                     }

                     this.bodyRig.playOnce("attack");
                     this.warn = -1;
                     this.mark = null;
                     this.ready = GodFight.this.age + 140;
                  }
               }
            }
         }
      }

      void close() {
         if (!this.closed) {
            this.closed = true;
            this.mark = null;
            if (this.bodyRig != null) {
               this.bodyRig.remove();
            }

            this.body.remove();
         }
      }
   }
}
