package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Wolf.Variant;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Gjallar implements Moveset {
   static final String ID = "gjallar_horn_of_ending";
   private static final int RED = 16730425;
   private final Map<UUID, Integer> omens = new HashMap<>();
   private final Map<UUID, Long> fear = new HashMap<>();
   private final Map<UUID, Cine.Cast> fractures = new HashMap<>();
   private final Map<UUID, Cine.Cast> ultimates = new HashMap<>();

   private static double pw() {
      return Power.of("gjallar_horn_of_ending");
   }

   @Override
   public boolean melee() {
      return true;
   }

   @Override
   public int color() {
      return 16730425;
   }

   @Override
   public String glyph() {
      return "♜";
   }

   private static void horn(Location at, float volume, float pitch) {
      MFx.sound(at, Sound.ITEM_GOAT_HORN_SOUND_0, volume, pitch);
      MFx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, volume * 0.6F, 0.5F);
      MFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, volume * 0.5F, 0.5F);
   }

   @Override
   public void held(Player p, PState s, long now) {
      MythicVisuals.idle(p, now, MythicVisuals.Theme.RUIN, s.meter >= MythicModule.rules().ultimate_meter.max);
      if (now % 12L == 0L) {
         int count = this.omens.getOrDefault(p.getUniqueId(), 0);

         for (int i = 0; i < count; i++) {
            double a = i * Math.PI * 2.0 / 5.0;
            Location sky = p.getLocation().add(Math.cos(a) * 3.0, 10 + i % 2, Math.sin(a) * 3.0);
            MFx.line(sky, sky.clone().add(0.6, -0.6, 0.3), 0.3, l -> MFx.dust(l, 16730425, 1.2F, 1, 0.0));
         }
      }
   }

   @Override
   public void killed(Player p, PState s, LivingEntity dead) {
      this.omens.merge(p.getUniqueId(), 1, (a, b) -> Math.min(5, a + b));
      MFx.sound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8F, 0.5F + this.omens.get(p.getUniqueId()).intValue() * 0.15F);
      MFx.flash(MFx.hand(p), 16730425);
      Cine.Cast omen = new Cine.Cast(p, false);
      MythicVisuals.cue(omen, MFx.hand(p), 1.0, 4, MythicVisuals.Theme.RUIN);
      MythicVisuals.contact(omen, MFx.hand(p), 0.7, MythicVisuals.Theme.RUIN, true);
   }

   @Override
   public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
      if (this.omens.getOrDefault(p.getUniqueId(), 0) >= 5 && Targets.canHit(p, victim)) {
         this.omens.put(p.getUniqueId(), 0);
         meteor(
            s.ulting(Bukkit.getCurrentTick()) ? this.ultimates.getOrDefault(p.getUniqueId(), new Cine.Cast(p, false)) : new Cine.Cast(p, false),
            Cine.groundUnder(victim.getLocation()),
            4.0,
            60.0,
            14
         );
      }
   }

   @Override
   public String hud(Player p, PState s, long now) {
      return "Omen " + this.omens.getOrDefault(p.getUniqueId(), 0) + "/5";
   }

   @Override
   public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
      if (hit != null) {
         hit.setCancelled(true);
      }

      Cine.Cast c = new Cine.Cast(p, false);
      GjallarFx.seal(c, p.getLocation(), step == 3 ? 2.0 : 1.0, step == 3 ? 10 : 4);
      Cine.windup(
         c, () -> MFx.hand(p), step == 3 ? 10 : 4, 16730425, Particle.SMALL_FLAME, Sound.BLOCK_NETHER_BRICKS_HIT, 0.5F, 1.0F, 1.4, null, false, () -> {
            if (step == 3) {
               c.blast(Targets.cone(p, 7.0, 115.0), p.getLocation(), pw() * 78.0, 1.6, 0.4);
               Cine.shock(c, p.getLocation().add(0.0, 0.5, 0.0), 5.0F, Material.RED_STAINED_GLASS, 16730425, 5);
               Cine.shake(p.getLocation(), 12.0, 2);
               GjallarFx.horn(c, p.getLocation().add(0.0, 0.8, 0.0), Whisperwind.horizontal(p.getLocation()), 7.0, 12);
               GjallarFx.wave(c, p.getLocation(), 5.0, 14);
               MythicVisuals.contact(c, MFx.hand(p), 5.0, MythicVisuals.Theme.RUIN, true);
            } else {
               List<LivingEntity> list = Moves.arc(p, 4.0, 110.0, direct);

               for (LivingEntity v : list) {
                  c.hit(v, pw() * 45.0);
               }

               Moves.slash(p, 3.5, step == 1 ? 60.0 : -60.0, step == 1 ? -60.0 : 60.0, 70.0, !list.isEmpty(), 16730425, Particle.FLAME);
               GjallarFx.horn(c, p.getLocation().add(0.0, 0.65, 0.0), Whisperwind.horizontal(p.getLocation()), step == 1 ? 3.5 : 4.0, 8);
               MythicVisuals.contact(c, p.getLocation().add(MFx.flat(p.getLocation().getDirection()).multiply(2)), 0.8, MythicVisuals.Theme.RUIN, false);
            }
         }
      );
   }

   boolean wolves(Player p) {
      Cine.Cast c = new Cine.Cast(p, false);
      Vector forward = p.getLocation().getDirection().setY(0);
      if (forward.lengthSquared() < 0.001) {
         forward.setX(1);
      }

      Location rift = p.getLocation().add(forward.normalize().multiply(2));
      GjallarFx.seal(c, rift, 2.4, 16);
      Cine.telegraph(rift, 2.0, 16, 16730425, Particle.SMOKE);
      Cine.windup(c, rift, 16, 16730425, Particle.SOUL_FIRE_FLAME, Sound.ENTITY_WOLF_GROWL, 0.5F, 0.9F, 2.0, null, false, () -> {
         MythicVisuals.contact(c, rift, 2.5, MythicVisuals.Theme.RUIN, true);
         final List<Wolf> pack = new ArrayList<>();

         for (int i = 0; i < 6; i++) {
            Wolf wolf = MFx.spawn(rift.clone().add((i - 2.5) * 0.6, 0.3, 0.0), Wolf.class, w -> {
               w.setAI(false);
               w.setGravity(false);
               w.setSilent(true);
               w.setInvulnerable(true);
               w.setOwner(p);
               w.setGlowing(false);
               w.setCollidable(false);
               w.setVariant(Variant.BLACK);
               w.setCollarColor(DyeColor.BLACK);
               w.getPersistentDataContainer().set(MobModule.SUMMONED, PersistentDataType.BYTE, (byte)1);
            });
            pack.add(wolf);
         }

         MFx.start(p, new MFx.Effect() {
            {
               Objects.requireNonNull(Gjallar.this);
            }

            @Override
            public boolean tick(int age) {
               if (age < 200 && p.isOnline() && !p.isDead() && p.getWorld() == rift.getWorld()) {
                  for (int i = 0; i < pack.size(); i++) {
                     Wolf wolf = pack.get(i);
                     if (wolf.isValid()) {
                        List<LivingEntity> victims = Targets.near(p, wolf.getLocation(), 22.0);
                        LivingEntity target = victims.isEmpty() ? null : victims.get(Math.min(i, victims.size() - 1));
                        Location goal = target == null ? p.getLocation().add((i - 2.5) * 0.8, 0.3, 0.0) : target.getLocation().add(0.0, 0.2, 0.0);
                        Vector delta = goal.toVector().subtract(wolf.getLocation().toVector());
                        if (delta.lengthSquared() > 0.15) {
                           Location next = wolf.getLocation().add(delta.clone().normalize().multiply(Math.min(0.95, delta.length())));
                           next.setDirection(delta);
                           wolf.teleport(next.add(0.0, Math.sin(age % 20 * Math.PI / 20.0) * 0.12, 0.0));
                        }

                        GjallarFx.wolf(wolf, age, i);
                        if (target != null && delta.lengthSquared() < 5.0 && age % 20 == i * 3 % 20) {
                           c.hit(target, Gjallar.pw() * 4.0);   // owner 2026-11-06 "heavy nerf the wolves": 22 -> 4

                           for (int pulse = 1; pulse <= 3; pulse++) {
                              MFx.later(p, pulse * 10, () -> {
                                 if (target.isValid() && !target.isDead() && target.getWorld() == p.getWorld()) {
                                    c.hit(target, Gjallar.pw() * 0.8);   // bleed 4 -> 0.8
                                    MFx.dust(MFx.center(target), 16730425, 0.6F, 3, 0.15);
                                 }
                              });
                           }

                           MFx.sound(wolf.getLocation(), Sound.ENTITY_WOLF_GROWL, 0.8F, 0.6F);
                           MFx.flash(MFx.center(target), 16730425);
                           MythicVisuals.contact(c, MFx.center(target), 0.8, MythicVisuals.Theme.RUIN, false);
                           GjallarFx.horn(c, wolf.getLocation().add(0.0, 0.5, 0.0), delta, 1.5, 5);
                        }
                     }
                  }

                  return true;
               } else {
                  return false;
               }
            }

            @Override
            public void end() {
               pack.forEach(MFx::remove);
            }
         });
      });
      return true;
   }

   @Override
   public void sneakUse(Player p, PState s) {
      if (Moves.ready(p, "gjallar_ash", "Ash Fall")) {
         Moves.cooldown(p, "gjallar_ash", 360);
         Cine.Cast c = new Cine.Cast(p, false);
         Location at = Cine.groundUnder(Targets.aim(p, 26.0));
         GjallarFx.seal(c, at, 6.0, 20);
         Cine.telegraph(at, 6.0, 20, 16730425, Particle.ASH);
         Cine.windup(
            c,
            at.clone().add(0.0, 8.0, 0.0),
            20,
            16730425,
            Particle.FLAME,
            Sound.ENTITY_LIGHTNING_BOLT_THUNDER,
            0.5F,
            0.8F,
            3.0,
            null,
            false,
            () -> MFx.start(p, age -> {
               if (age < 180 && p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
                  if (age % 4 == 0) {
                     for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4.0 + age * 0.025;
                        Location rain = at.clone().add(Math.cos(a) * (2.5 + i % 3), 7.0 - age % 20 * 0.25, Math.sin(a) * (2.5 + i % 3));
                        MFx.line(rain, rain.clone().add(0.12, -0.85, 0.0), 0.25, l -> MFx.dust(l, 16738357, 0.5F, 1, 0.0));
                        MFx.fx(Particle.ASH, rain, 1, 0.12, 0.01);
                     }

                     crack(at.clone().add(0.0, 12.0, 0.0), age * 0.01, 6.0);
                  }

                  if (age % 20 == 0) {
                     for (LivingEntity v : Targets.near(p, at, 9.0)) {
                        c.hit(v, pw() * (age < 100 ? 50 : 18));
                     }

                     MFx.sound(at, Sound.BLOCK_FIRE_AMBIENT, 1.5F, 0.5F);
                     MythicVisuals.contact(c, at, 4.0, MythicVisuals.Theme.RUIN, age == 0);
                     GjallarFx.wave(c, at, 6.0, 16);
                  }

                  return true;
               } else {
                  return false;
               }
            })
         );
      }
   }

   @Override
   public void skill3(Player p, PState s, ItemDef def) {
      if (Moves.ready(p, "last_warning", "Last Warning")) {
         Moves.cooldown(p, "last_warning", 400);
         Cine.Cast c = new Cine.Cast(p, false);
         GjallarFx.seal(c, p.getLocation(), 2.0, 12);
         Cine.windup(c, () -> MFx.hand(p), 12, 16730425, Particle.SMOKE, Sound.ITEM_GOAT_HORN_SOUND_0, 0.4F, 0.7F, 2.0, null, false, () -> {
            final Location from = p.getLocation();
            MythicVisuals.contact(c, from, 7.0, MythicVisuals.Theme.RUIN, true);
            horn(from, 2.0F, 0.55F);
            GjallarFx.wave(c, from, 10.0, 20);
            GjallarFx.horn(c, from.clone().add(0.0, 0.6, 0.0), Whisperwind.horizontal(from), 10.0, 16);
            final List<LivingEntity> victims = Targets.near(p, from, 12.0);

            for (LivingEntity v : victims) {
               c.hit(v, pw() * 100.0);
               MythicControl.freeze(v, Moves.isBoss(v) ? 4 : 10);
               v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, Moves.isBoss(v) ? 2 : 0, false, false, true));
               this.fear.put(v.getUniqueId(), Bukkit.getCurrentTick() + 60L);
               this.fractures.put(v.getUniqueId(), c);
               AttributeInstance armor = v.getAttribute(Attribute.ARMOR);
               if (armor != null) {
                  NamespacedKey key = Keys.key("gjallar_fracture");
                  armor.removeModifier(key);
                  armor.addTransientModifier(new AttributeModifier(key, -0.2, Operation.ADD_SCALAR));
               }
            }

            MFx.start(p, new MFx.Effect() {
               {
                  Objects.requireNonNull(Gjallar.this);
               }

               @Override
               public boolean tick(int age) {
                  if (age < 60 && p.isOnline()) {
                     if (age % 4 == 0) {
                        for (LivingEntity vx : victims) {
                           if (vx.isValid() && !vx.isDead() && vx.getWorld() == from.getWorld() && !Moves.isBoss(vx) && Targets.canHit(p, vx)) {
                              if (vx instanceof Mob mob) {
                                 mob.setTarget(null);
                              }

                              Vector away = vx.getLocation().toVector().subtract(from.toVector()).setY(0);
                              if (away.lengthSquared() < 0.01) {
                                 away.setX(1);
                              }

                              vx.setVelocity(away.normalize().multiply(0.5).setY(vx.getVelocity().getY()));
                              MFx.fx(Particle.SMOKE, vx.getEyeLocation(), 2, 0.2, 0.0);
                           }
                        }
                     }

                     return true;
                  } else {
                     return false;
                  }
               }

               @Override
               public void end() {
                  for (LivingEntity vx : victims) {
                     if (Gjallar.this.fractures.remove(vx.getUniqueId(), c)) {
                        Gjallar.this.fear.remove(vx.getUniqueId());
                        AttributeInstance armor = vx.getAttribute(Attribute.ARMOR);
                        if (armor != null) {
                           armor.removeModifier(Keys.key("gjallar_fracture"));
                        }
                     }
                  }
               }
            });
            Cine.shake(from, 16.0, 2);
         });
      }
   }

   @Override
   public boolean ultimate(Player p, PState s, ItemDef def) {
      Cine.Cast c = new Cine.Cast(p, true);
      this.ultimates.put(p.getUniqueId(), c);
      MFx.later(p, 220, () -> this.ultimates.remove(p.getUniqueId(), c));
      Location at = Cine.groundUnder(Targets.aim(p, 20.0));
      s.ultUntil = Bukkit.getCurrentTick() + 220L;
      Cine.ultFlash(p, 16730425, "☄");
      Mythic77Fx.halo("ruin", c, at.clone().add(0.0, 25.0, 0.0), 17.0, 215, MythicVisuals.Theme.RUIN, 6);
      horn(at, 4.0F, 0.4F);
      Cine.telegraph(at, 18.0, 40, 16730425, Particle.ASH);
      GjallarFx.seal(c, at, 18.0, 40);
      Cine.windup(
         c,
         at.clone().add(0.0, 9.0, 0.0),
         40,
         16730425,
         Particle.FLAME,
         Sound.ITEM_GOAT_HORN_SOUND_0,
         0.4F,
         0.6F,
         6.0,
         null,
         true,
         () -> this.twilight(p, c, at)
      );
      return true;
   }

   private void twilight(final Player p, final Cine.Cast c, final Location at) {
      final Runnable closeGiant = GjallarFx.giant(c, at, Whisperwind.horizontal(p.getLocation()));
      MFx.start(
         p,
         new MFx.Effect() {
            {
               Objects.requireNonNull(Gjallar.this);
            }

            @Override
            public boolean tick(int age) {
               if (p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
                  if (age % 10 == 0) {
                     for (Player o : at.getWorld().getPlayers()) {
                        if (!(o.getLocation().distanceSquared(at) > 2304.0)) {
                           o.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 25, 0, false, false, false));
                        }
                     }
                  }

                  if (age % 4 == 0) {
                     Gjallar.crack(at.clone().add(0.0, 25.0, 0.0), age * 0.015, 18.0);
                     MFx.fx(Particle.ASH, at.clone().add(0.0, 12.0, 0.0), 18, 8.0, 0.03);
                  }

                  if (age % 20 == 0 && age < 160) {
                     List<LivingEntity> enemies = Targets.near(p, at, 18.0);
                     Location impact = enemies.isEmpty()
                        ? at.clone().add(Math.sin(age) * 8.0, 0.0, Math.cos(age) * 8.0)
                        : Cine.groundUnder(enemies.get(age / 20 % enemies.size()).getLocation());
                     Gjallar.meteor(c, impact, 7.0, 75.0, 16);
                     Cine.shake(at, 42.0, 2);
                     Gjallar.horn(at, 2.5F, 0.4F);
                  }

                  if (age % 40 == 0 && age < 160) {
                     Gjallar.spectralCharge(p, c, at, age / 40);
                  }

                  if (age == 160) {
                     Mythic77Fx.beat(c, "Twilight - THE LAST NOTE", 0xFFE3A1);
                     GjallarFx.wave(c, at, 18.0, 24);
                     GjallarFx.horn(c, at.clone().add(0.0, 1.0, 0.0), Whisperwind.horizontal(p.getLocation()), 18.0, 18);
                     c.blast(Targets.near(p, at, 18.0), at, Gjallar.pw() * 420.0, 1.8, 0.8);
                     Mythic77Fx.impact("ruin",
                        c,
                        at,
                        18.0,
                        16730425,
                        Particle.FLAME,
                        Material.BLACKSTONE,
                        4,
                        Sound.ENTITY_GENERIC_EXPLODE,
                        0.5F,
                        Sound.ENTITY_WITHER_SPAWN,
                        0.5F,
                        Sound.ENTITY_LIGHTNING_BOLT_THUNDER,
                        0.5F
                     );
                     Cine.shake(at, 48.0, 5);
                     MythicVisuals.aftermath(c, at, 18.0, 40, MythicVisuals.Theme.RUIN, 0);
                     return false;
                  } else {
                     return true;
                  }
               } else {
                  return false;
               }
            }

            @Override
            public void end() {
               Gjallar.this.ultimates.remove(p.getUniqueId(), c);
               closeGiant.run();
            }
         }
      );
   }

   private static void spectralCharge(final Player p, final Cine.Cast c, final Location at, int wave) {
      final Vector direction = new Vector(Math.cos(wave * Math.PI / 2.0), 0.0, Math.sin(wave * Math.PI / 2.0));
      final Vector side = direction.clone().crossProduct(new Vector(0, 1, 0));
      final List<Wolf> wolves = new ArrayList<>();

      for (int i = 0; i < 6; i++) {
         if (c.room(1)) {
            Location start = at.clone().subtract(direction.clone().multiply(18)).add(side.clone().multiply((i - 2.5) * 4.0));
            Wolf wolf = MFx.spawn(start, Wolf.class, w -> {
               w.setAI(false);
               w.setGravity(false);
               w.setInvulnerable(true);
               w.setSilent(true);
               w.setCollidable(false);
               w.setOwner(p);
               w.getPersistentDataContainer().set(MobModule.SUMMONED, PersistentDataType.BYTE, (byte)1);
               AttributeInstance scale = w.getAttribute(Attribute.SCALE);
               if (scale != null) {
                  scale.setBaseValue(3.0);
               }
            });
            wolves.add(wolf);
         }
      }

      final Set<UUID> hit = new HashSet<>();
      MFx.start(p, new MFx.Effect() {
         @Override
         public boolean tick(int age) {
            if (age < 30 && p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
               for (int ix = 0; ix < wolves.size(); ix++) {
                  Wolf wolf = wolves.get(ix);
                  Location next = at.clone().add(direction.clone().multiply(-18.0 + age * 1.25)).add(side.clone().multiply((ix - 2.5) * 4.0));
                  next.setDirection(direction);
                  wolf.teleport(next);
                  GjallarFx.wolf(wolf, age, ix);

                  for (LivingEntity v : Targets.near(p, next, 3.5)) {
                     if (hit.add(v.getUniqueId())) {
                        c.hit(v, Gjallar.pw() * 16.0);   // ultimate wolves 80 -> 16 (owner 2026-11-06)
                     }
                  }
               }

               return true;
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            wolves.forEach(MFx::remove);

            for (int ix = 0; ix < wolves.size(); ix++) {
               c.releaseDisplay();
            }
         }
      });
   }

   private static void meteor(final Cine.Cast c, final Location at, final double radius, final double damage, final int flight) {
      Cine.telegraph(at, radius, flight, 16730425, Particle.ASH);
      GjallarFx.seal(c, at, radius, flight);
      final Display rock = Mythic77Fx.orb("ruin", c, at.clone().add(5.0, 22.0, 0.0), Material.BLACKSTONE, c.ult ? 1.4F : 0.9F, 16730425);
      MFx.sound(at.clone().add(5.0, 22.0, 0.0), Sound.ENTITY_BLAZE_SHOOT, 0.8F, 0.6F);
      MFx.start(c.p, new MFx.Effect() {
         private Location projectilePos = at.clone().add(5.0, 22.0, 0.0).clone();

         @Override
         public boolean frozen() {
            return TimeStopWorld.paused(this.projectilePos, c.p.getUniqueId());
         }

         @Override
         public boolean tick(int age) {
            if (c.p.isOnline() && !c.p.isDead() && c.p.getWorld() == at.getWorld()) {
               double f = Math.min(1.0, (double)age / flight);
               Location l = at.clone().add(5.0 * (1.0 - f), 22.0 * (1.0 - f), 0.0);
               this.projectilePos = l;
               if (rock != null) {
                  rock.teleport(l);
                  Cine.size(rock, c.ult ? 1.4F : 0.9F, age * 0.25F, age * 0.13F, 1);
               }

               GjallarFx.meteor(l, c.ult ? 1.4 : 0.9);
               if (age < flight) {
                  return true;
               } else {
                  c.blast(Targets.near(c.p, at, radius), at, Gjallar.pw() * damage, 0.8, 0.4);
                  MFx.flash(at, 16730425);
                  MFx.fx(Particle.EXPLOSION, at, 2, 0.5, 0.0);
                  MFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 2.0F, 0.6F);
                  Cine.shake(at, 16.0, 2);
                  MythicVisuals.contact(c, at, radius, MythicVisuals.Theme.RUIN, !c.ult);
                  MythicVisuals.aftermath(c, at, radius, 28, MythicVisuals.Theme.RUIN, 0);
                  GjallarFx.wave(c, at, radius, 16);
                  MFx.sound(at, Sound.BLOCK_BASALT_BREAK, 1.5F, 0.65F);
                  MFx.later(c.p, 5, () -> MFx.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 0.7F, 0.5F));
                  return false;
               }
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            MFx.remove(rock);
            if (rock != null) c.releaseDisplay();
         }
      });
   }

   private static void crack(Location at, double rotation, double radius) {
      for (int i = 0; i < 3; i++) {
         double a = rotation + i * Math.PI * 2.0 / 3.0;
         Location end = at.clone().add(Math.cos(a) * radius, -1.5, Math.sin(a) * radius);
         MFx.line(at, end, 1.1, l -> {
            MFx.dust(l, 2166810, 1.2F, 1, 0.0);
            MFx.dust(l.clone().add(0.0, -0.06, 0.0), 16730425, 0.65F, 1, 0.0);
         });
      }
   }

   void clear() {
      this.omens.clear();
      this.fear.clear();
      this.fractures.clear();
      this.ultimates.clear();
   }

   void cancelVisuals(Player p) {
      this.ultimates.remove(p.getUniqueId());
   }
}
