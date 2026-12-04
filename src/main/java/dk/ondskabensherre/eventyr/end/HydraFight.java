package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.Cine;
import dk.ondskabensherre.eventyr.mythic.CombatFeedback;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.mythic.ShadowStyle;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Particle.DustOptions;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Endermite;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Tameable;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class HydraFight {
   static final String[] HEADS = new String[]{"Pyre", "Rime", "Null"};
   static final String[] BONES = new String[]{"head", "jaw", "neck1", "neck2", "neck3"};
   static final int[] COLORS = new int[]{16746829, 8382975, 11894271};
   final HydraModule module;
   final Location home;
   final EnderDragon dragon;
   final boolean practice;
   final HydraHealth hp = new HydraHealth();
   final Map<UUID, Double> damage = new LinkedHashMap<>();
   final UUID id = UUID.randomUUID();
   final Slime[] heads = new Slime[3];
   final Rig[] necks = new Rig[3];
   final List<Endermite> adds = new ArrayList<>();
   final List<Chunk> tickets = new ArrayList<>();
   Slime body;
   Rig rig;
   BossBar bar;
   int age;
   int absent;
   int castAt;
   int nextAttack = 120;
   int moveIndex;
   int deathAt = -1;
   String move;
   HydraShape shape;
   Location reemerge;
   int activeHead = -1;
   final List<HydraBeam> beams = new ArrayList<>();
   int beamAt = -1;
   Player killer;
   final Set<UUID> paid = new HashSet<>();
   final Set<UUID> participants = new java.util.LinkedHashSet<>();
   dk.ondskabensherre.eventyr.mythic.EndMythicDrops.HydraPrize dragonPrize;
   int nextPayoutAttempt;
   final Map<UUID, HydraPower.Estimate> power = new LinkedHashMap<>();
   final Map<UUID, double[]> poolPower = new LinkedHashMap<>();
   final HydraBurst burst = new HydraBurst();
   final Map<UUID, Integer> hardenCue = new HashMap<>();
   final Map<UUID, Integer> flightWarnings = new HashMap<>();
   final Map<Integer, UUID> burningOwner = new HashMap<>();
   final Map<Integer, Integer> burningUntil = new HashMap<>();
   List<LivingEntity> allies = List.of();
   HydraAmbush ambush;
   Player shadowOwner;
   List<LivingEntity> shadowTargets = List.of();
   private int tideStarted = -1;
   final HydraSpectacle spectacle = new HydraSpectacle(this);

   HydraFight(HydraModule module, Location home, EnderDragon dragon, boolean practice) {
      this.module = module;
      this.home = home.clone();
      this.dragon = dragon;
      this.practice = practice;
   }

   void attachShadow(Player owner, LivingEntity root) {
      if (root instanceof Slime slime) {
         this.shadowOwner = owner;
         this.body = slime;
         this.rig = RigModule.get().of(root);
         if (this.rig == null) {
            throw new IllegalStateException("Hydra body rig unavailable");
         } else {
            root.setAI(false);
            root.setGravity(false);
            root.setInvisible(true);
            AttributeInstance attack = root.getAttribute(Attribute.ATTACK_DAMAGE);
            if (attack != null) {
               attack.setBaseValue(0.0);
            }

            try {
               for (int h = 0; h < 3; h++) {
                  this.heads[h] = this.home.getWorld().spawn(this.headAt(h, false), Slime.class, SpawnReason.CUSTOM, e -> {
                     ShadowArmy.link(e, root);
                     e.setSize(3);
                     e.setAI(false);
                     e.setGravity(false);
                     e.setSilent(true);
                     e.setPersistent(false);
                     e.setCollidable(false);
                     e.setInvisible(true);
                     e.setCanPickupItems(false);
                     ShadowStyle.originalScale(e);
                     AttributeInstance scale = e.getAttribute(Attribute.SCALE);
                     if (scale != null) {
                        scale.setBaseValue(Math.clamp(ShadowStyle.size(root), 0.0625, 4.0));
                     }
                  });
                  if (!this.heads[h].isValid()) {
                     throw new IllegalStateException("Hydra head spawn denied");
                  }

                  this.necks[h] = RigModule.get().spawn("hydra_" + List.of("fire", "frost", "void").get(h), this.heads[h]);
                  if (this.necks[h] == null) {
                     throw new IllegalStateException("Hydra head rig unavailable");
                  }
               }
            } catch (RuntimeException var7) {
               this.closeShadow();
               throw var7;
            }

            this.nextAttack = 30;
         }
      } else {
         throw new IllegalArgumentException("Hydra carrier must be a slime");
      }
   }

   private List<LivingEntity> combatants(List<Player> players) {
      return (List<LivingEntity>)(this.shadowOwner == null
         ? new ArrayList<>(players)
         : this.shadowTargets.stream().filter(e -> Targets.canHit(this.shadowOwner, e)).toList());
   }

   private int combatPhase() {
      if (this.shadowOwner == null) {
         return this.hp.phase();
      } else {
         double ratio = this.body.getHealth() / Math.max(1.0, this.body.getAttribute(Attribute.MAX_HEALTH).getValue());
         return Math.max(this.hp.phase(), ratio < 0.25 ? 3 : (ratio < 0.5 ? 2 : (ratio < 0.75 ? 1 : 0)));
      }
   }

   void positionShadow() {
      this.home.setX(this.body.getLocation().getX());
      this.home.setY(this.body.getLocation().getY());
      this.home.setZ(this.body.getLocation().getZ());

      for (int h = 0; h < 3; h++) {
         if (this.heads[h] != null) {
            ShadowArmy.link(this.heads[h], this.body);
            AttributeInstance scale = this.heads[h].getAttribute(Attribute.SCALE);
            if (scale != null) {
               scale.setBaseValue(Math.clamp(ShadowStyle.size(this.body), 0.0625, 4.0));
            }

            Location at = this.headAt(h, this.hp.state[h] != HydraHealth.State.ALIVE);
            if (ShadowArmy.allowedPosition(this.shadowOwner, at) && at.isChunkLoaded()) {
               this.heads[h].teleport(at);
            }

            this.heads[h].setBodyYaw(this.body.getLocation().getYaw());
         }
      }
   }

   void shadowTick(boolean fighting) {
      if (this.body != null && this.body.isValid() && !this.body.isDead()) {
         this.positionShadow();
         if (!fighting) {
            this.shape = null;
            this.clearBeams();
            this.shadowTargets = List.of();
            this.nextAttack = Math.max(this.nextAttack, this.age + 20);
         } else if (!MythicControl.disabled(this.body)) {
            this.age++;
            this.shadowTargets = Targets.near(this.shadowOwner, this.body.getLocation(), 36.0);
            List<Player> players = this.shadowTargets.stream().filter(e -> e instanceof Player).map(e -> (Player)e).toList();

            for (int h = 0; h < 3; h++) {
               if (this.hp.regrow(h, this.age)) {
                  for (String bone : BONES) {
                     this.necks[h].modelScale(bone, 1.0F);
                  }

                  this.necks[h].playOnce("roar");
               }
            }

            if (this.beamAt >= 0) {
               this.tickBeams(players);
            } else if (this.shape != null) {
               this.cast(players);
            } else if (this.age >= this.nextAttack && !this.shadowTargets.isEmpty()) {
               this.begin(players);
            }

            if (this.combatPhase() == 3) {
               this.tide(players);
            }

            this.groundFliers(players);
            this.adds.removeIf(e -> !e.isValid() || e.isDead());
         }
      }
   }

   void shadowHurt(EntityDamageEvent event) {
      int h = this.part(event.getEntity());
      if (h >= 0) {
         double maximum = this.body.getAttribute(Attribute.MAX_HEALTH).getValue();
         if (this.hp.state[h] == HydraHealth.State.STUMP) {
            if (fire(event, credit(event))) {
               this.burn(h);
            }
         } else {
            this.hp.hit(h, event.getFinalDamage() / Math.max(1.0, maximum) * this.hp.maximum(h) * 3.0, this.age, true);
            if (this.hp.state[h] == HydraHealth.State.STUMP) {
               for (String bone : BONES) {
                  this.necks[h].modelScale(bone, 0.0F);
               }

               if (fire(event, credit(event))) {
                  this.burn(h);
               }
            }
         }
      }
   }

   void closeShadow() {
      this.clearBeams();
      this.shape = null;

      for (Rig neck : this.necks) {
         if (neck != null) {
            neck.remove();
         }
      }

      for (Slime head : this.heads) {
         if (head != null) {
            head.remove();
         }
      }

      this.adds.forEach(Entity::remove);
      this.adds.clear();
   }

   void spawn() {
      RigModule rigs = RigModule.get();
      if (rigs != null && rigs.has("hydra") && rigs.has("hydra_fire") && rigs.has("hydra_frost") && rigs.has("hydra_void")) {
         int cx = this.home.getBlockX() >> 4;
         int cz = this.home.getBlockZ() >> 4;

         for (int x = cx - 2; x <= cx + 2; x++) {
            for (int z = cz - 2; z <= cz + 2; z++) {
               if (this.home.getWorld().isChunkLoaded(x, z)) {
                  Chunk c = this.home.getWorld().getChunkAt(x, z);
                  c.addPluginChunkTicket(Eventyr.get());
                  this.tickets.add(c);
               }
            }
         }

         this.body = this.proxy(this.home.clone().add(0.0, -6.0, 0.0), 6);
         this.rig = rigs.spawn("hydra", this.body);

         for (int h = 0; h < 3; h++) {
            this.heads[h] = this.proxy(this.headAt(h, false), 3);
            this.necks[h] = rigs.spawn("hydra_" + List.of("fire", "frost", "void").get(h), this.heads[h]);
         }

         this.bar = Bukkit.createBossBar("Hydra · The void stirs", BarColor.PURPLE, BarStyle.SEGMENTED_10);
         if (this.dragon == null) {
            AudioModule.bossMusic(this.home, "hydra", true);
         }

         this.scaleParty(this.fighters());
         if (this.dragon != null && this.dragon.getWorld().getEnderDragonBattle() != null) {
            this.dragon.getWorld().getEnderDragonBattle().getBossBar().setVisible(false);
         }

         for (Player p : this.fighters()) {
            p.sendMessage(Component.text("The dragon's last cry wakes something beneath the island…", NamedTextColor.LIGHT_PURPLE));
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.8F, 0.5F);
         }

         this.rig.playOnce("emerge");

         for (Rig r : this.necks) {
            r.playOnce("emerge");
         }

         if (this.dragon != null) {
            this.bar.setVisible(false);
            this.ambush = new HydraAmbush(this);
         }
      } else {
         throw new IllegalStateException("Hydra rigs unavailable");
      }
   }

   private Slime proxy(Location at, int size) {
      return this.home.getWorld().spawn(at, Slime.class, SpawnReason.CUSTOM, s -> {
         s.setSize(size);
         s.setBodyYaw(at.getYaw());
         s.setAI(false);
         s.setGravity(false);
         s.setSilent(true);
         s.setPersistent(false);
         s.setRemoveWhenFarAway(false);
         s.setCollidable(false);
         s.setInvisible(true);
         s.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000.0);
         s.setHealth(1000.0);
         AttributeInstance attack = s.getAttribute(Attribute.ATTACK_DAMAGE);
         if (attack != null) {
            attack.setBaseValue(0.0);
         }

         AttributeInstance armor = s.getAttribute(Attribute.ARMOR);
         if (armor != null) {
            armor.setBaseValue(0.0);
         }

         s.getPersistentDataContainer().set(HydraModule.PART, PersistentDataType.STRING, this.id.toString());
         s.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
         s.addScoreboardTag("eventyr_boss");
      });
   }

   int part(Entity e) {
      if (e == this.body) {
         return -1;
      } else {
         for (int h = 0; h < 3; h++) {
            if (e == this.heads[h]) {
               return h;
            }
         }

         return -2;
      }
   }

   boolean owns(Entity e) {
      return this.spectacle.owns(e) || this.part(e) != -2 || this.adds.contains(e) || this.ambush != null && this.ambush.owns(e) || this.beams.stream().anyMatch(b -> b.owns(e));
   }

   List<Player> fighters() {
      List<Player> out = new ArrayList<>();

      for (Player p : this.home.getWorld().getPlayers()) {
         if (p.isOnline()
            && !p.isDead()
            && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
            && p.getLocation().distanceSquared(this.home) < 12544.0
            && (!PracticeRules.owns(this.home) || PracticeRules.samePit(this.home, p.getLocation()))) {
            out.add(p);
         }
      }

      return out;
   }

   void tick() {
      if (this.ambush != null) {
         if (this.dragon.isValid() && !this.dragon.isDead() && this.body.isValid() && !Arrays.stream(this.heads).anyMatch(hx -> hx == null || !hx.isValid())) {
            if (this.ambush.tick()) {
               this.ambush.clear();
               this.ambush = null;
               this.age = 80;
               this.bar.setVisible(true);
               AudioModule.bossMusic(this.home, "hydra", true);
            }
         } else {
            this.module.stop(this, false);
         }
      } else {
         this.age++;

         if (this.body.isValid() && !Arrays.stream(this.heads).anyMatch(hx -> hx == null || !hx.isValid())) {
            List<Player> players = this.fighters();
            if (players.isEmpty()) {
               this.absent++;
            } else {
               this.absent = 0;
            }

            if (this.deathAt < 0) for (Player player : players) {
               if (player.getLocation().distanceSquared(this.home) <= 48*48) this.participants.add(player.getUniqueId());
            }
            this.spectacle.tick(players);
            if (this.absent <= 1200 && this.age <= 54000 && (!this.practice || this.age <= 30000)) {
               if (this.deathAt >= 0) {
                  if (this.age - this.deathAt >= HydraSpectacle.DEATH_TICKS) {
                     this.module.stop(this, true);
                  }
               } else if (!MythicControl.disabled(this.body)) {
                  if (this.hp.dead()) {
                     // Durable owner shares must exist before the death animation or dragon release.
                     if (this.age < this.nextPayoutAttempt) return;
                     this.nextPayoutAttempt = this.age + 20;
                     if (!this.pay()) return;
                     this.deathAt = this.age;
                     this.shape = null;
                     this.clearBeams();
                     this.spectacle.beginDeath(players);
                     this.adds.forEach(Entity::remove);
                     this.adds.clear();
                     this.rig.die();

                     for (Rig r : this.necks) {
                        r.die();
                     }
                  } else {
                     if (this.age % 20 == 0 || players.stream().anyMatch(p -> !this.power.containsKey(p.getUniqueId()))) {
                        this.scaleParty(players);
                     }

                     if (this.age > 80 && (this.age - 80) % 3600 == 0) {
                        this.say("The Hydra enrages - its blows grow stronger!");
                     }

                     if (this.age <= 80) {
                        this.spectacle.emergence(this.age, players);
                        Location rise = this.home.clone().add(0.0, -6.0 * (1.0 - this.age / 80.0), 0.0);
                        this.body.teleport(rise);

                        for (int h = 0; h < 3; h++) {
                           this.heads[h].teleport(this.headAt(h, false));
                        }

                        if (this.age % 8 == 0) {
                           for (Player p : players) {
                              p.spawnParticle(Particle.REVERSE_PORTAL, rise.clone().add(0.0, 3.0, 0.0), 12, 4.0, 1.0, 4.0, 0.05);
                              p.spawnParticle(Particle.BUBBLE_POP, rise.clone().add(0.0, 2.0, 0.0), 6, 3.0, 0.5, 3.0, 0.01);
                              p.playSound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.35F, 0.5F);
                              if (this.age == 16 || this.age == 40 || this.age == 64) {
                                 p.sendHurtAnimation(this.age == 40 ? 90.0F : -90.0F);
                              }

                              p.spawnParticle(
                                 Particle.DUST, p.getLocation().add(0.0, 0.1, 0.0), 8, 2.0, 0.02, 2.0, 0.0, new DustOptions(Color.fromRGB(9004494), 1.0F)
                              );
                           }
                        }

                        this.updateBar(players);
                     } else {
                        for (int h = 0; h < 3; h++) {
                           if (this.hp.regrow(h, this.age)) {
                              for (String bone : BONES) {
                                 this.necks[h].modelScale(bone, 1.0F);
                              }

                              this.necks[h].playOnce("roar");
                              this.say(HEADS[h] + " regrows at 45% health. Burn the next stump!");
                           }

                           this.heads[h].teleport(this.headAt(h, this.hp.state[h] != HydraHealth.State.ALIVE));
                           this.heads[h].setBodyYaw(this.body.getLocation().getYaw());
                           if (this.hp.state[h] == HydraHealth.State.STUMP) {
                              if (this.heads[h].getFireTicks() <= 0 && !this.hot(this.heads[h].getLocation())) {
                                 if (this.age % 10 == 0) {
                                    for (Player p : players) {
                                       p.spawnParticle(
                                          Particle.DUST,
                                          this.heads[h].getLocation().add(0.0, 0.8, 0.0),
                                          5,
                                          0.4,
                                          0.2,
                                          0.4,
                                          0.0,
                                          new DustOptions(Color.fromRGB(16738621), 1.3F)
                                       );
                                    }
                                 }
                              } else {
                                 this.burn(h);
                              }
                           }

                           if (this.age % 10 == 0) {
                              String label = this.hp.state[h] == HydraHealth.State.ALIVE
                                 ? HEADS[h] + " · " + (int)Math.ceil(this.hp.heads[h]) + " HP"
                                 : (
                                    this.hp.state[h] == HydraHealth.State.BURNED
                                       ? HEADS[h] + " · cauterized"
                                       : "BURN IT! " + HEADS[h] + " · " + Math.max(0, (this.hp.regrowAt[h] - this.age + 19) / 20) + "s"
                                 );
                              this.heads[h]
                                 .customName(
                                    Component.text(label, this.hp.state[h] == HydraHealth.State.STUMP ? NamedTextColor.GOLD : NamedTextColor.LIGHT_PURPLE)
                                 );
                              this.heads[h].setCustomNameVisible(true);
                           }
                        }

                        if (this.beamAt >= 0) {
                           this.tickBeams(players);
                        } else if (this.shape != null) {
                           this.cast(players);
                        } else if (this.age >= this.nextAttack && !players.isEmpty()) {
                           this.begin(players);
                        } else if (!players.isEmpty()) {
                           this.walk(players.getFirst());
                        }

                        if (this.combatPhase() == 3) {
                           this.tide(players);
                        }

                        this.groundFliers(players);
                        this.adds.removeIf(a -> {
                           if (a.isValid() && !a.isDead()) {
                              if (a.getLocation().distanceSquared(this.home) > 1600.0) {
                                 a.remove();
                                 return true;
                              } else {
                                 return false;
                              }
                           } else {
                              return true;
                           }
                        });

                        for (Endermite a : this.adds) {
                           LivingEntity target = this.allies
                              .stream()
                              .filter(e -> e.isValid() && !e.isDead())
                              .min(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(a.getLocation())))
                              .orElse(null);
                           if (target == null && !players.isEmpty()) {
                              target = players.getFirst();
                           }

                           a.setTarget(target);
                        }

                        this.updateBar(players);
                     }
                  }
               }
            } else {
               this.module.stop(this, false);
            }
         } else {
            this.module.stop(this, false);
         }
      }
   }

   private void updateBar(List<Player> players) {
      this.bar.setTitle("Hydra · " + this.hp.phaseName() + " · " + this.hp.burned() + "/3 sealed" + (this.practice ? " [PRACTICE]" : ""));
      this.bar.setProgress(this.hp.progress());

      for (Player p : List.copyOf(this.bar.getPlayers())) {
         if (!players.contains(p)) {
            this.bar.removePlayer(p);
         }
      }

      for (Player px : players) {
         if (!this.bar.getPlayers().contains(px)) {
            this.bar.addPlayer(px);
         }
      }
   }

   private void scaleParty(List<Player> players) {
      Set<UUID> owners = new HashSet<>();

      for (Player p : players) {
         owners.add(p.getUniqueId());
      }

      this.allies = this.home
         .getWorld()
         .getNearbyEntities(this.home, 112.0, 112.0, 112.0)
         .stream()
         .filter(e -> e instanceof LivingEntity && !(e instanceof Player) && !this.owns(e) && e.isValid() && !e.isDead())
         .map(e -> HydraPower.root((LivingEntity)e))
         .distinct()
         .filter(e -> {
            Player owner = HydraPower.owner(e);
            return owner != null && owners.contains(owner.getUniqueId());
         })
         .toList();

      for (Player p : players) {
         HydraPower.Estimate next = HydraPower.measure(p, this.allies);
         HydraPower.Estimate old = this.power.get(p.getUniqueId());
         double[] peak = this.poolPower.computeIfAbsent(p.getUniqueId(), key -> new double[4]);
         boolean changed = old == null;

         for (int part = 0; part < 4; part++) {
            double value = part == 3 ? next.dps() : next.headDps().get(part);
            if (value > peak[part] + 0.01) {
               changed = true;
            }

            peak[part] = Math.max(peak[part], value);
         }

         if (changed) {
            this.power.put(p.getUniqueId(), next);
            Eventyr.get().getLogger().info("[Hydra power] encounter=" + this.id + " player=" + p.getName() + " " + next);
         }
      }

      double[] pools = new double[4];

      for (double[] peak : this.poolPower.values()) {
         for (int part = 0; part < 4; part++) {
            pools[part] += peak[part];
         }
      }

      this.hp.growPower(pools, this.power.size());
   }

   double attackScale() {
      return this.hp.damageScale() * (1.0 + 0.1 * Math.max(0, (this.age - 80) / 3600));
   }

   private void strike(LivingEntity source, LivingEntity target, double raw) {
      if (this.shadowOwner == null || Targets.canHit(this.shadowOwner, target)) {
         Damage.deal(source, target, raw * this.attackScale(), DamageType.MOB_ATTACK);
      }
   }

   Location headAt(int h, boolean stump) {
      Location at = this.body == null ? this.home.clone() : this.body.getLocation();
      double x = (h - 1) * (stump ? 2.1 : 3.6);
      double z = stump ? 1.5 : 5.8;
      double y = stump ? 2.1875 : 8.6 + (h == 1 ? 0.5 : 0.0);
      double a = Math.toRadians(at.getYaw());
      double scale = this.shadowOwner == null ? 1.0 : ShadowStyle.size(this.body);
      return at.add((x * Math.cos(a) - z * Math.sin(a)) * scale, y * scale, (x * Math.sin(a) + z * Math.cos(a)) * scale);
   }

   private void walk(Player player) {
      Vector delta = player.getLocation().toVector().subtract(this.body.getLocation().toVector()).setY(0);
      if (!(delta.length() < 8.0)) {
         Location next = this.body.getLocation().add(delta.normalize().multiply(0.065));
         if (!(next.distanceSquared(this.home) > 576.0)) {
            next = surface(next);
            if (next != null) {
               next.setYaw((float)Math.toDegrees(Math.atan2(-delta.getX(), delta.getZ())));
               this.body.teleport(next);
               this.body.setBodyYaw(next.getYaw());

               for (int h = 0; h < 3; h++) {
                  this.heads[h].teleport(this.headAt(h, this.hp.state[h] != HydraHealth.State.ALIVE));
                  this.heads[h].setBodyYaw(this.body.getLocation().getYaw());
                  this.heads[h].setBodyYaw(next.getYaw());
               }

               this.rig.setWalking(true);
            }
         }
      }
   }

   private void begin(List<Player> players) {
      this.clearBeams();
      String[] moves = new String[]{"fire_breath", "frost_spit", "void_lunge", "tail_sweep", "triple_roar", "submerge", "minions", "bite"};
      this.move = moves[this.moveIndex++ % moves.length];
      String moveName = this.move;

      this.activeHead = switch (moveName) {
         case "fire_breath" -> 0;
         case "frost_spit" -> 1;
         case "void_lunge" -> 2;
         case "bite" -> this.moveIndex % 3;
         default -> -1;
      };
      if (this.activeHead >= 0 && this.hp.state[this.activeHead] != HydraHealth.State.ALIVE) {
         this.move = "tail_sweep";
         this.activeHead = -1;
      }

      if (this.combatPhase() >= 2 && this.moveIndex % 3 == 1 && Arrays.stream(this.hp.state).anyMatch(s -> s == HydraHealth.State.ALIVE)) {
         this.move = "triune_ray";
         this.activeHead = -1;
      }

      LivingEntity target = this.combatants(players)
         .stream()
         .min(Comparator.comparingDouble(px -> px.getLocation().distanceSquared(this.body.getLocation())))
         .orElseThrow();
      Location origin = this.activeHead >= 0 ? this.mouthAt(this.activeHead) : this.body.getLocation();
      origin.setY(this.body.getLocation().getY());
      Vector d = target.getLocation().toVector().subtract(origin.toVector()).setY(0);
      if (d.lengthSquared() < 0.01) {
         d = new Vector(0, 0, 1);
      }

      d.normalize();
      HydraShape.Kind kind = HydraShape.Kind.DISC;
      double radius = 8.0;
      if (this.move.equals("bite")) {
         kind = HydraShape.Kind.CONE;
         radius = 7.0;
      }

      if (Set.of("fire_breath", "frost_spit", "void_lunge").contains(this.move)) {
         kind = HydraShape.Kind.LANE;
         radius = 24.0;
      }

      if (this.move.equals("tail_sweep")) {
         kind = HydraShape.Kind.RING;
         radius = 9.0;
      }

      if (this.move.equals("submerge")) {
         Location mark = surface(target.getLocation().clone().add(d.clone().multiply(-4)));
         this.reemerge = mark != null && mark.distanceSquared(this.home) < 576.0 ? mark : this.body.getLocation();
         origin = this.reemerge.clone();
         radius = 6.0;
      }

      this.shape = new HydraShape(kind, origin.getX(), origin.getY(), origin.getZ(), d.getX(), d.getZ(), radius);
      this.castAt = this.age;
      this.rig.setWalking(false);
      this.rig.playSpan("windup", this.warning());
      if (Set.of("fire_breath", "frost_spit", "void_lunge", "triune_ray").contains(this.move)) {
         this.clearBeams();
         Vector center = target.getLocation().toVector().subtract(this.body.getLocation().toVector()).setY(0);
         if (center.lengthSquared() < 0.01) {
            center = new Vector(0, 0, 1);
         }

         center.normalize();

         for (int h = 0; h < 3; h++) {
            if (this.hp.state[h] == HydraHealth.State.ALIVE && (h == this.activeHead || this.move.equals("triune_ray"))) {
               Location mouth = this.mouthAt(h);
               Vector aim = this.move.equals("triune_ray")
                  ? center.clone().rotateAroundY(Math.toRadians((h - 1) * 24))
                  : target.getLocation().toVector().subtract(mouth.toVector()).setY(0);
               if (aim.lengthSquared() < 0.01) {
                  aim = center.clone();
               }

               this.beams.add(new HydraBeam(h, mouth, aim, this.body.getLocation().getY()));
            }
         }

         this.shape = this.beams.getFirst().lane;
      }

      for (int hx = 0; hx < 3; hx++) {
         if (this.hp.state[hx] == HydraHealth.State.ALIVE) {
            this.necks[hx].playSpan("windup", this.warning());
         }
      }

      if (this.move.equals("submerge")) {
         this.rig.playOnce("submerge");

         for (int hxx = 0; hxx < 3; hxx++) {
            if (this.hp.state[hxx] == HydraHealth.State.ALIVE) {
               this.necks[hxx].playOnce("submerge");
            }
         }
      }

      String var19 = this.move;

      String hint = switch (var19) {
         case "triune_ray" -> "TRIUNE RAY - dodge through the gaps between the three fixed lanes";
         case "fire_breath" -> "PYRE RAY — leave the orange lane";
         case "frost_spit" -> "RIME RAY — leave the cyan lane";
         case "void_lunge" -> "NULL RAY — sidestep the violet lane";
         case "tail_sweep" -> "TAIL SWEEP — jump or leave the ring";
         case "triple_roar" -> "THREEFOLD ROAR — leave the circle";
         case "submerge" -> "VOID RETURN — leave the marked shore";
         case "minions" -> "THE BROOD STIRS — mites emerge";
         default -> "BITE — sidestep the jaws";
      };

      for (Player p : players) {
         p.sendActionBar(Component.text(hint, NamedTextColor.GOLD));
      }

      if (this.shadowOwner == null) HydraSpectacle.sound(players, this.body.getLocation(), "warn", 1.3f);
      this.home.getWorld().playSound(this.body.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.4F, 0.65F);
   }

   int warning() {
      if (Set.of("fire_breath", "frost_spit", "void_lunge", "triune_ray").contains(this.move)) {
         return 44;
      } else {
         return Set.of("tail_sweep", "triple_roar", "submerge", "minions").contains(this.move) ? 44 : 36;
      }
   }

   private void cast(List<Player> players) {
      if (this.activeHead >= 0 && this.hp.state[this.activeHead] != HydraHealth.State.ALIVE) {
         this.shape = null;
         this.clearBeams();
         this.nextAttack = this.age + 36;
      } else {
         int elapsed = this.age - this.castAt;
         if (!this.beams.isEmpty()) {
            this.beams.removeIf(b -> {
               if (this.hp.state[b.head] == HydraHealth.State.ALIVE) {
                  return false;
               } else {
                  b.clear();
                  return true;
               }
            });
            if (this.beams.isEmpty()) {
               this.shape = null;
               this.nextAttack = this.age + 36;
            } else {
               for (HydraBeam b : this.beams) {
                  if (elapsed % 4 == 0) {
                     this.draw(players, b.lane, COLORS[b.head]);
                     b.particles(players, elapsed);
                  }

                  if (elapsed % 2 == 0) {
                     b.show(elapsed, this.id, this.shadowOwner == null ? null : this.body);
                  }
               }

               if (elapsed >= this.warning()) {
                  for (LivingEntity p : this.combatants(players)) {
                     for (HydraBeam b : this.beams) {
                        Location l = p.getLocation();
                        if (b.lane.contains(l.getX(), l.getY(), l.getZ()) && this.heads[b.head].hasLineOfSight(p)) {
                           this.strike(this.heads[b.head], p, 27 + this.combatPhase() * 3);
                           if (b.head == 1) {
                              p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 0));
                           }
                           break;
                        }
                     }
                  }

                  for (HydraBeam bx : this.beams) {
                     this.necks[bx.head].playOnce("breath");
                     this.beamTerrain(bx, players);
                     if (this.shadowOwner == null) HydraSpectacle.sound(players, bx.mouth, List.of("fire", "frost", "void").get(bx.head), 1.6f);
                  }

                  this.rig.playOnce("roar");
                  this.beamAt = this.age;
                  this.shape = null;
                  this.home.getWorld().playSound(this.body.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 1.4F, 0.7F);
               }
            }
         } else if (elapsed < this.warning()) {
            if (elapsed % 4 == 0) {
               this.draw(players, this.shape, this.activeHead < 0 ? 12025080 : COLORS[this.activeHead]);
            }
         } else {
            this.rig.playOnce(this.move.equals("submerge") ? "emerge" : (this.move.equals("tail_sweep") ? "tail_sweep" : "roar"));
            if (this.activeHead >= 0) {
               this.necks[this.activeHead].playOnce(!this.move.equals("bite") && !this.move.equals("void_lunge") ? "breath" : "bite");
            } else {
               for (int h = 0; h < 3; h++) {
                  if (this.hp.state[h] == HydraHealth.State.ALIVE) {
                     this.necks[h].playOnce(this.move.equals("submerge") ? "emerge" : "roar");
                  }
               }
            }

            if (this.move.equals("submerge") && (this.shadowOwner == null || ShadowArmy.allowedPosition(this.shadowOwner, this.reemerge))) {
               this.body.teleport(this.reemerge);
            }

            if (this.move.equals("minions")) {
               this.summon();
            } else {
               for (LivingEntity p : this.combatants(players)) {
                  Location loc = p.getLocation();
                  if (this.shape.contains(loc.getX(), loc.getY(), loc.getZ())
                     && this.body.hasLineOfSight(p)
                     && (!this.move.equals("tail_sweep") || !(loc.getY() - this.shape.y() > 0.65))) {
                     double raw = (Set.of("tail_sweep", "triple_roar", "submerge").contains(this.move) ? 36 : 27) + this.combatPhase() * 3;
                     this.strike(this.body, p, raw);
                     if (this.move.equals("frost_spit")) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 0));
                     }

                     if (this.move.equals("triple_roar") || this.move.equals("tail_sweep")) {
                        this.safeKnock(p);
                     }
                  }
               }
            }

            if (this.move.equals("tail_sweep")) {
               for (LivingEntity ally : this.allies) {
                  Location loc = ally.getLocation();
                  if (ally.isValid() && !ally.isDead() && this.shape.contains(loc.getX(), this.shape.y(), loc.getZ())) {
                     this.strike(this.body, ally, 36 + this.combatPhase() * 3);
                  }
               }
            }

            this.draw(players, this.shape, 15782911);

            for (Player px : players) {
               Particle effect = this.activeHead == 0 ? Particle.FLAME : (this.activeHead == 1 ? Particle.SNOWFLAKE : Particle.REVERSE_PORTAL);
               double[] q = this.shape.point(0.5, 0);
               px.spawnParticle(effect, new Location(this.home.getWorld(), q[0], q[1] + 1.0, q[2]), 12, 1.5, 0.4, 1.5, 0.03);
               px.playSound(
                  this.body.getLocation(), this.move.equals("triple_roar") ? Sound.ENTITY_ENDER_DRAGON_GROWL : Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.8F, 0.8F
               );
            }

            this.shape = null;
            this.nextAttack = this.age + (this.combatPhase() > 0 ? 48 : 64);
         }
      }
   }

   private void draw(List<Player> players, HydraShape s, int color) {
      DustOptions dust = new DustOptions(Color.fromRGB(color), 1.2F);

      for (Player p : players) {
         for (int side = 0; side < 2; side++) {
            for (int j = 0; j <= 16; j++) {
               double[] q = s.point(j / 16.0, side);
               p.spawnParticle(Particle.DUST, new Location(this.home.getWorld(), q[0], q[1], q[2]), 1, 0.0, 0.0, 0.0, 0.0, dust);
            }
         }
      }
   }

   private void safeKnock(LivingEntity p) {
      Vector v = p.getLocation().toVector().subtract(this.body.getLocation().toVector()).setY(0);
      if (!(v.lengthSquared() < 0.001)) {
         v.normalize().multiply(0.55);
         Vector direction = v.clone().normalize();

         for (int step = 1; step <= 8; step++) {
            if (surface(p.getLocation().add(direction.clone().multiply(step))) == null) {
               return;
            }
         }

         p.setVelocity(v.setY(0.25));
      }
   }

   private void summon() {
      this.adds.removeIf(e -> !e.isValid() || e.isDead());

      for (int j = 0; j < 3 && this.adds.size() < 6; j++) {
         Location at = surface(this.body.getLocation().add((j - 1) * 3, 0.0, 6.0));
         if (at != null) {
            Endermite a = this.home.getWorld().spawn(at, Endermite.class, SpawnReason.CUSTOM, e -> {
               e.setPersistent(false);
               e.setPlayerSpawned(false);
               e.getAttribute(Attribute.MAX_HEALTH).setBaseValue(45.0);
               e.setHealth(45.0);
               if (this.shadowOwner != null) {
                  ShadowArmy.link(e, this.body);
               } else {
                  e.getPersistentDataContainer().set(HydraModule.PART, PersistentDataType.STRING, this.id.toString());
               }

               e.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
            });
            if (this.shadowOwner == null || MythicModule.shadowMinion(this.body, a)) {
               this.adds.add(a);
            }
         }
      }
   }

   private void tide(List<Player> players) {
      if (this.tideStarted < 0) {
         this.tideStarted = this.age;
      }

      HydraShape tide = new HydraShape(HydraShape.Kind.RING, this.home.getX(), this.home.getY(), this.home.getZ(), 0.0, 1.0, 24.0);
      if (this.age % 10 == 0) {
         this.draw(players, tide, 6369715);
      }

      if (this.age % 60 == 0) {
         for (LivingEntity p : this.combatants(players)) {
            Location l = p.getLocation();
            if (tide.contains(l.getX(), l.getY(), l.getZ())) {
               if (p instanceof Player viewer) {
                  viewer.sendActionBar(Component.text("Void tide — move inward from the violet shore!", NamedTextColor.LIGHT_PURPLE));
               }

               if (this.tideStarted < 0) {
                  this.tideStarted = this.age;
               }

               if (this.age - this.tideStarted >= 60) {
                  this.strike(this.body, p, 18.0);
               }
            }
         }

         if (this.age - this.tideStarted >= 60) {
            for (LivingEntity ally : this.allies) {
               Location l = ally.getLocation();
               if (ally.isValid() && !ally.isDead() && tide.contains(l.getX(), tide.y(), l.getZ())) {
                  this.strike(this.body, ally, 18.0);
               }
            }
         }
      }
   }

   private void groundFliers(List<Player> players) {
      this.flightWarnings.keySet().removeIf(id -> players.stream().noneMatch(px -> px.getUniqueId().equals(id)));

      for (Player p : players) {
         boolean airborne = p.isFlying() || p.isGliding() || !p.isOnGround() && p.getLocation().getY() > this.home.getY() + 2.5;
         if (!airborne) {
            this.flightWarnings.remove(p.getUniqueId());
         } else {
            int began = this.flightWarnings.computeIfAbsent(p.getUniqueId(), id -> this.age);
            if (this.age - began < 40) {
               if ((this.age - began) % 10 == 0) {
                  p.sendActionBar(Component.text("NULL'S VOID TIDE - land! A downward pull gathers...", NamedTextColor.LIGHT_PURPLE));
                  p.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation(), 8, 0.5, 0.4, 0.5, 0.01);
               }
            } else {
               Location at = p.getLocation();
               Location landing = at.clone();
               int top = at.getWorld().getHighestBlockYAt(at.getBlockX(), at.getBlockZ());
               landing.setY(top + 1);
               boolean safe = top >= at.getWorld().getMinHeight() + 2 && landing.getY() <= at.getY() && floor(landing);
               if (!safe) {
                  Vector inward = this.home.toVector().subtract(at.toVector()).setY(0);
                  if (inward.lengthSquared() > 0.01) {
                     p.setVelocity(inward.normalize().multiply(0.35).setY(Math.max(0.0, p.getVelocity().getY())));
                  }

                  if ((this.age - began) % 60 == 40) {
                     this.strike(this.heads[2], p, 18.0);
                  }
               } else {
                  MythicModule.hydraGround(p);
                  p.setFlying(false);
                  p.setGliding(false);
                  p.setFallDistance(0.0F);
                  p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 60, 0));
                  p.setVelocity(p.getVelocity().multiply(0.3).setY(-0.45));
                  if ((this.age - began) % 60 == 40) {
                     this.strike(this.heads[2], p, 18.0);
                  }
               }
            }
         }
      }
   }

   void damage(EntityDamageEvent event) {
      int h = this.part(event.getEntity());
      if (h != -2 && this.ambush == null && this.age > 80 && this.deathAt < 0) {
         Player player = credit(event);
         boolean fire = fire(event, player);
         if (player == null && fire && this.age <= this.burningUntil.getOrDefault(h, -1)) {
            player = Bukkit.getPlayer(this.burningOwner.get(h));
         }

         if (h >= 0 && this.hp.state[h] == HydraHealth.State.STUMP) {
            if (fire) {
               this.burn(h);
               if (player != null) {
                  this.damage.merge(player.getUniqueId(), 1.0, Double::sum);
               }
            }
         } else if (player != null && this.fighters().contains(player)) {
            if (fire) {
               this.burningOwner.put(h, player.getUniqueId());
               this.burningUntil.put(h, this.age + Math.max(200, event.getEntity().getFireTicks() + 20));
            }

            if (!this.power.containsKey(player.getUniqueId())) {
               this.scaleParty(this.fighters());
            }

            double amount = event.getFinalDamage();
            if (Double.isFinite(amount) && !(amount <= 0.0)) {
               ItemDef weapon = ItemModule.get() == null ? null : Eventyr.get().content().items.get(attackItem(event, player));
               boolean burning = Set.of("FIRE", "FIRE_TICK", "LAVA", "HOT_FLOOR").contains(event.getCause().name());
               boolean ranged = !burning && (event.getDamageSource().getDirectEntity() instanceof Projectile || weapon != null && weapon.isRanged());
               String element = burning ? "fire" : (weapon == null ? "" : Objects.toString(weapon.element, ""));
               boolean resisted = h == 0 && fire || h == 1 && Set.of("frost", "ice").contains(element) || h == 2 && Set.of("void", "shadow").contains(element);
               if (resisted) {
                  amount *= 0.25;
                  if (this.age % 10 == 0) {
                     player.sendActionBar(Component.text(HEADS[h] + " absorbs its own element - switch heads!", NamedTextColor.GOLD));
                  }
               }

               double multiplier = h < 0 ? (this.hp.exposed() ? 1.25 : (ranged ? 0.3 : 0.0)) : 1.0;
               if (multiplier == 0.0) {
                  amount = 0.0;
               }

               double wanted = amount * multiplier;
               double remaining = h < 0 ? Math.max(0.0, this.hp.body - (this.hp.exposed() ? 0 : 1)) : this.hp.heads[h];
               double allowed = this.burst.take(player.getUniqueId(), h, this.age, this.hp.maximum(h), Math.min(wanted, remaining));
               if (allowed + 1.0E-5 < wanted && this.age >= this.hardenCue.getOrDefault(player.getUniqueId(), 0)) {
                  player.sendActionBar(Component.text("The scales harden...", NamedTextColor.GRAY));
                  player.spawnParticle(Particle.ENCHANT, event.getEntity().getLocation(), 6, 0.5, 0.5, 0.5, 0.1);
                  this.hardenCue.put(player.getUniqueId(), this.age + 20);
               }

               double actual = this.hp.hit(h, multiplier == 0.0 ? 0.0 : allowed / multiplier, this.age, ranged);
               if (actual <= 0.0) {
                  if (h < 0 && !this.hp.exposed()) {
                     player.sendActionBar(Component.text("The heart is armored. Sever all three heads and BURN their stumps!", NamedTextColor.GOLD));
                  }
               } else {
                  this.damage.merge(player.getUniqueId(), actual, Double::sum);
                  if (!this.practice) dk.ondskabensherre.eventyr.mastery.WeaponMastery.bossDamage(player,
                          event.getDamageSource().getDirectEntity(), actual);
                  CombatFeedback.show(player, (LivingEntity)event.getEntity(), actual);
                  if (h < 0) {
                     this.rig.hurt();
                  } else {
                     this.necks[h].hurt();
                  }

                  if (h >= 0 && this.hp.state[h] == HydraHealth.State.STUMP) {
                     for (String bone : BONES) {
                        this.necks[h].modelScale(bone, 0.0F);
                     }

                     this.heads[h].teleport(this.headAt(h, true));
                     this.say(HEADS[h] + " falls! BURN IT with fire, Fire Aspect, Skyfire, flint and steel or a fire charge — 20 seconds!");
                     if (fire) {
                        this.burn(h);
                     }
                  }

                  if (h < 0 && this.hp.dead()) {
                     this.killer = player;
                     this.body.setKiller(player);
                  }
               }
            }
         }
      }
   }

   static Player credit(EntityDamageEvent event) {
      Entity e = event.getDamageSource().getCausingEntity();
      if (e == null && event instanceof EntityDamageByEntityEvent by) {
         e = by.getDamager();
      }

      if (e instanceof Projectile p && p.getShooter() instanceof Entity shooter) {
         e = shooter;
      }

      if (e instanceof Player p) {
         return p;
      } else {
         return e instanceof Tameable pet && pet.getOwnerUniqueId() != null ? Bukkit.getPlayer(pet.getOwnerUniqueId()) : HydraPower.owner(e);
      }
   }

   static String attackItem(EntityDamageEvent event, Player player) {
      if (ShadowArmy.shadowSource(event)) {
         return "shadowblade_of_the_monarch";
      } else {
         String cast = Cine.damageItem();
         if (cast != null) {
            return cast;
         } else {
            Entity direct = event.getDamageSource().getDirectEntity();
            if (direct instanceof Projectile) {
               String captured = direct.getPersistentDataContainer().get(Keys.key("hydra_weapon"), PersistentDataType.STRING);
               if (captured != null) {
                  return captured;
               }
            }

            return player == null ? null : ItemModule.idOf(player.getInventory().getItemInMainHand());
         }
      }
   }

   static boolean fire(EntityDamageEvent event, Player player) {
      String cause = event.getCause().name();
      String type = event.getDamageSource().getDamageType().key().value();
      if (cause.contains("FIRE")
         || cause.equals("LAVA")
         || cause.equals("HOT_FLOOR")
         || type.contains("fire")
         || type.contains("lava")
         || type.equals("dragon_breath")
         || event.getDamageSource().getDirectEntity() instanceof Projectile projectile && projectile.getFireTicks() > 0) {
         return true;
      } else if (player == null) {
         return false;
      } else {
         ItemStack hand = player.getInventory().getItemInMainHand();
         ItemDef def = Eventyr.get().content().items.get(attackItem(event, player));
         return hand.getEnchantments().entrySet().stream().anyMatch(e -> e.getKey().key().value().equals("fire_aspect") && e.getValue() > 0)
            || "skyfire_scepter".equals(attackItem(event, player))
            || def != null && "fire".equals(def.element);
      }
   }

   boolean lookingAtStump(Player p, int h) {
      if (this.hp.state[h] != HydraHealth.State.STUMP) {
         return false;
      } else {
         Vector d = this.heads[h].getLocation().add(0.0, 0.6, 0.0).toVector().subtract(p.getEyeLocation().toVector());
         return d.lengthSquared() < 30.25
            && d.lengthSquared() > 0.001
            && d.normalize().dot(p.getEyeLocation().getDirection()) > 0.91
            && p.hasLineOfSight(this.heads[h]);
      }
   }

   boolean ignite(Player player, int h) {
      if (this.hp.state[h] == HydraHealth.State.STUMP
         && this.fighters().contains(player)
         && !(player.getLocation().distanceSquared(this.heads[h].getLocation()) > 36.0)) {
         ItemStack hand = player.getInventory().getItemInMainHand();
         Material type = hand.getType();
         if (type != Material.FLINT_AND_STEEL && type != Material.FIRE_CHARGE) {
            return false;
         } else if (!player.hasLineOfSight(this.heads[h])) {
            return false;
         } else {
            this.burn(h);
            this.damage.merge(player.getUniqueId(), 1.0, Double::sum);
            if (player.getGameMode() != GameMode.CREATIVE) {
               if (type == Material.FIRE_CHARGE) {
                  hand.setAmount(hand.getAmount() - 1);
               } else if (hand.getItemMeta() instanceof Damageable meta) {
                  meta.setDamage(meta.getDamage() + 1);
                  if (meta.getDamage() >= type.getMaxDurability()) {
                     hand.setAmount(hand.getAmount() - 1);
                  } else {
                     hand.setItemMeta(meta);
                  }
               }
            }

            return true;
         }
      } else {
         return false;
      }
   }

   private boolean hot(Location at) {
      Material m = at.getBlock().getType();
      return m == Material.FIRE || m == Material.SOUL_FIRE || m == Material.LAVA;
   }

   private void burn(int h) {
      if (this.hp.burn(h)) {
         this.say(HEADS[h] + " is cauterized!" + (this.hp.exposed() ? " All three sealed — strike the exposed heart!" : ""));
         this.home.getWorld().playSound(this.heads[h].getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1.6F, 0.6F);
         if (this.hp.exposed()) {
            this.rig.playOnce("roar");
            this.shape = null;
            this.clearBeams();
            this.nextAttack = this.age + 44;
            if (this.shadowOwner == null) this.spectacle.heart(this.fighters());
         }
      }
   }

   void say(String text) {
      for (Player p : this.fighters()) {
         p.sendMessage(Component.text(text, NamedTextColor.GOLD));
      }
   }

   boolean pay() {
      if (this.practice) {
         return true;
      } else {
         Set<UUID> eligible = new java.util.LinkedHashSet<>(this.participants);
         this.damage.forEach((id, amount) -> { if (amount > 0) eligible.add(id); });
         List<UUID> contributors = eligible.stream().filter(id -> !this.paid.contains(id)).toList();
         if (!CrateModule.awardHydra(contributors, this.id.toString())) {
            return false;
         } else {
            if (this.dragon != null) {
               if (this.dragonPrize == null) {
                  UUID recipient = this.killer != null ? this.killer.getUniqueId()
                        : eligible.stream().findFirst().orElse(null);
                  this.dragonPrize = dk.ondskabensherre.eventyr.mythic.EndMythicDrops.prepareHydra(recipient);
               }
               if (!this.dragonPrize.persist(this.id.toString(), this.dragon)) return false;
            }
            this.paid.addAll(contributors);
            return true;
         }
      }
   }

   static boolean floor(Location at) {
      return !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
         ? false
         : at.clone().subtract(0.0, 1.0, 0.0).getBlock().getType().isSolid()
            && at.getBlock().isPassable()
            && at.clone().add(0.0, 1.0, 0.0).getBlock().isPassable();
   }

   static Location surface(Location at) {
      for (int dy = 3; dy >= -4; dy--) {
         Location test = at.clone().add(0.0, dy, 0.0);
         test.setY(test.getBlockY());
         if (floor(test)) {
            return test;
         }
      }

      return null;
   }

   private Location mouthAt(int h) {
      Location at = this.headAt(h, false);
      double a = Math.toRadians(at.getYaw() - (h - 1) * 23);
      double scale = this.shadowOwner == null ? 1.0 : ShadowStyle.size(this.body);
      return at.add(-Math.sin(a) * 1.44 * scale, 0.3 * scale, Math.cos(a) * 1.44 * scale);
   }

   private void tickBeams(List<Player> players) {
      this.beams.removeIf(bx -> {
         if (this.hp.state[bx.head] == HydraHealth.State.ALIVE) {
            return false;
         } else {
            bx.clear();
            return true;
         }
      });
      if (!this.beams.isEmpty() && this.age - this.beamAt < 24) {
         int elapsed = 44 + this.age - this.beamAt;

         for (HydraBeam b : this.beams) {
            if (this.age % 2 == 0) {
               b.show(elapsed, this.id, this.shadowOwner == null ? null : this.body);
            }

            if (this.age % 4 == 0) {
               b.particles(players, elapsed);
            }
         }
      } else {
         this.clearBeams();
         this.nextAttack = this.age + (this.combatPhase() > 0 ? 48 : 64);
      }
   }

   private void clearBeams() {
      this.beams.forEach(HydraBeam::clear);
      this.beams.clear();
      this.beamAt = -1;
   }

   private void beamTerrain(HydraBeam b, List<Player> players) {
      this.spectacle.scar(b);
   }

   void clear() {
      if (this.ambush != null) {
         this.ambush.clear();
         this.ambush = null;
      }

      this.clearBeams();
      this.spectacle.clear();
      if (this.shadowOwner == null && this.module != null && this.module.journal != null) {
         try { this.module.journal.restoreTerrain(this.home.getWorld().getUID()); }
         catch (java.io.IOException ex) { HydraModule.error("Terrain restoration remains journaled for retry", ex); }
      }
      if (this.bar != null) {
         this.bar.removeAll();
      }

      AudioModule.bossMusic(this.home, "hydra", false);
      if (this.dragon != null && this.dragon.getWorld().getEnderDragonBattle() != null) {
         this.dragon.getWorld().getEnderDragonBattle().getBossBar().setVisible(true);
      }

      if (this.rig != null) {
         this.rig.remove();
      }

      for (Rig r : this.necks) {
         if (r != null) {
            r.remove();
         }
      }

      if (this.body != null) {
         this.body.remove();
      }

      for (Slime h : this.heads) {
         if (h != null) {
            h.remove();
         }
      }

      this.adds.forEach(Entity::remove);
      this.adds.clear();

      for (Chunk chunk : this.tickets) {
         chunk.removePluginChunkTicket(Eventyr.get());
      }

      this.tickets.clear();
   }
}
