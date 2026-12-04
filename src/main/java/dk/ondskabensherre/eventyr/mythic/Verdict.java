package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class Verdict implements Moveset {
   private static final int GOLD = 16765530;
   private static final NamespacedKey KB = MFx.MOD_KEYS.get(1);
   private static final double CONDEMN_PER_STACK = 0.15;
   private static final int TELEGRAPH = 50;
   private static final int STRIKE_GAP = 4;
   private static final int SPEARS = 6;

   private static double pw() {
      return Power.of("astraeons_verdict");
   }

   @Override
   public boolean melee() {
      return true;
   }

   @Override
   public int color() {
      return 16765530;
   }

   @Override
   public String glyph() {
      return "✦";
   }

   @Override
   public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
      Cine.Cast cast = new Cine.Cast(p, false);
      if (hit != null) {
         hit.setCancelled(true);
      }

      double dmg = Moves.weapon(def, 22.0);
      switch (step) {
         case 1:
            List<LivingEntity> v = Moves.arc(p, 4.5, 110.0, direct);

            for (LivingEntity e : v) {
               cast.hit(e, dmg * 0.9);
            }

            boolean c = !v.isEmpty();
            Moves.slash(p, 3.4, 70.0, -45.0, 90.0, c, 16765530, Particle.END_ROD);
            Moves.slash(p, 2.6, 70.0, -45.0, 90.0, c, 16773824, Particle.FIREWORK);
            Moves.swingSound(p, c, 0.7F);
            if (c) {
               impact(p, v, 1);
            }
            break;
         case 2:
            List<LivingEntity> v2 = Moves.arc(p, 4.5, 110.0, direct);

            for (LivingEntity e : v2) {
               cast.hit(e, dmg * 0.9);
            }

            boolean c2 = !v2.isEmpty();
            Moves.slash(p, 3.4, -45.0, 75.0, 90.0, c2, 16765530, Particle.END_ROD);
            Moves.slash(p, 2.6, -45.0, 75.0, 90.0, c2, 16773824, Particle.FIREWORK);
            Moves.swingSound(p, c2, 0.9F);
            if (c2) {
               impact(p, v2, 2);
               MFx.later(0, () -> {
                  for (LivingEntity ex : v2) {
                     if (ex.isValid() && !Moves.isBoss(ex) && ex.getHealth() < 60.0) {
                        ex.setVelocity(ex.getVelocity().setY(0.95));
                     }
                  }
               });
            }
            break;
         default:
            this.slam(p, cast, dmg);
      }
   }

   private static void impact(Player p, List<LivingEntity> v, int step) {
      int n = 0;

      for (LivingEntity e : v) {
         Location c = MFx.center(e);
         MFx.fx(Particle.END_ROD, c, 8, 0.25, 0.14);
         MFx.dust(c, 16765530, 1.8F, 5, 0.3);
         if (n++ < 4) {
            MFx.flash(c, 16771488);
         }
      }

      Location at = MFx.center(v.get(0));
      MFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0F, step == 1 ? 1.5F : 1.8F);
      MFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0F, 0.8F);
      MFx.sound(at, Sound.BLOCK_BELL_USE, 0.35F, step == 1 ? 1.6F : 1.9F);
      MFx.quake(p.getLocation(), 5.0, 1);
   }

   private void slam(final Player p, final Cine.Cast cast, final double dmg) {
      p.setVelocity(p.getVelocity().add(MFx.flat(p.getLocation().getDirection()).multiply(0.25)).setY(0.62));
      Location start = p.getLocation();
      MFx.sound(start, Sound.ITEM_ARMOR_EQUIP_GOLD, 0.8F, 0.6F);
      MFx.sound(start, Sound.BLOCK_BEACON_POWER_SELECT, 0.6F, 1.7F);
      MFx.sound(start, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.5F, 1.4F);
      MFx.arc(p, 2.6, 80.0, -20.0, 90.0, 10, 4, l -> MFx.dust(l, 16765530, 1.0F, 1, 0.0));
      final Display blade = cast.room(1) ? Mythic77Fx.block("verdict", p, MFx.hand(p), Material.GOLD_BLOCK, 0.12F, 0.12F, 2.6F, null) : null;
      if (blade != null) {
         blade.setViewRange(3.0F);
      }

      final boolean[] driven = new boolean[]{false};
      MFx.start(
         new MFx.Effect() {
            {
               Objects.requireNonNull(Verdict.this);
            }

            @Override
            public boolean tick(int age) {
               if (p.isOnline() && !p.isDead()) {
                  p.setFallDistance(0.0F);
                  Location h = MFx.hand(p);
                  Vector f = MFx.flat(p.getLocation().getDirection());
                  boolean landed = p.getVelocity().getY() <= 0.0 && p.getLocation().subtract(0.0, 0.15, 0.0).getBlock().isSolid();
                  if (!driven[0] && age >= 4 && p.getVelocity().getY() < 0.05) {
                     driven[0] = true;
                     p.setVelocity(p.getVelocity().setY(-1.3));
                     MFx.flash(h.clone().add(0.0, 2.4, 0.0), 16773824);
                     MFx.sound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 1.0F, 1.9F);
                     MFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0F, 0.6F);
                     MFx.sound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_2, 0.6F, 1.6F);
                  }

                  Location tip = driven[0]
                     ? h.clone().add(f.clone().multiply(2.2)).add(0.0, -0.8, 0.0)
                     : h.clone().add(f.clone().multiply(-0.3)).add(0.0, 2.6, 0.0);
                  MFx.stretch(blade, h, tip, 0.16F, 1);
                  MFx.fx(Particle.END_ROD, tip, 1, 0.05, 0.01);
                  Location ground = p.getLocation();

                  for (int i = 0; i < 6 && ground.getBlockY() > ground.getWorld().getMinHeight() && !ground.getBlock().isSolid(); i++) {
                     ground.subtract(0.0, 1.0, 0.0);
                  }

                  ground = ground.getBlock().isSolid() ? ground.add(0.0, 1.1, 0.0) : p.getLocation().add(0.0, 0.1, 0.0);
                  ground.setY(Math.floor(ground.getY()) + 0.1);
                  if (age % 2 == 0) {
                     double r = Math.max(0.6, 4.0 - age * 0.35);
                     MFx.ring(ground, r, 14, l -> MFx.dust(l, 16765530, 1.2F, 1, 0.0));
                     if (age % 4 == 0) {
                        MFx.sound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7F, 0.8F + age * 0.06F);
                     }
                  }

                  if (age >= 30 || age >= 4 && landed) {
                     Verdict.this.land(p, cast, dmg);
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
               MFx.remove(blade);
               p.setFallDistance(0.0F);
            }
         }
      );
   }

   private void land(Player p, Cine.Cast cast, double dmg) {
      Location at = p.getLocation();
      List<LivingEntity> v = Targets.near(p, at, 7.0);
      int detonated = 0;

      for (LivingEntity e : v) {
         int stacks = Status.consumeCondemn(p, e);
         detonated += stacks;
         cast.hit(e, dmg * 1.25 + pw() * 14.0 * stacks);
         Vector out = MFx.flat(e.getLocation().toVector().subtract(at.toVector())).multiply(1.0).setY(0.65);
         Moves.push(e, out);
         if (stacks > 0) {
            Location c = e.getLocation();
            MFx.line(c, c.clone().add(0.0, 3 + stacks, 0.0), 0.4, l -> MFx.fx(Particle.END_ROD, l, 1, 0.03, 0.0));
            MFx.flash(MFx.center(e), 16771488);
            MFx.fx(Particle.FIREWORK, MFx.center(e), 6 + 3 * stacks, 0.2, 0.18);
         }
      }

      boolean c = !v.isEmpty();
      MFx.sound(at, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.0F, 0.8F);
      MFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.55F, 1.5F);
      MFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 0.35F, 1.8F);
      MFx.sound(at, c ? Sound.BLOCK_BELL_USE : Sound.BLOCK_STONE_BREAK, c ? 0.9F : 0.6F, c ? 1.6F : 0.7F);
      MFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.0F, 1.2F);
      if (detonated > 0) {
         MFx.sound(at, Sound.BLOCK_BEACON_DEACTIVATE, 1.0F, 1.8F);
         MFx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.8F, 0.8F);
      }

      MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.5F, 1.4F);
      MFx.quake(at, 14.0, 4);
      Location g = at.clone().add(0.0, 0.15, 0.0);
      MFx.disc(g, 7.0, 5, 16771488);
      aftershock(p, cast, at, dmg);
      MFx.flash(at.clone().add(0.0, 0.6, 0.0), 16773824);
      MFx.fx(Particle.EXPLOSION, at.clone().add(0.0, 0.4, 0.0), 1, 0.0, 0.0);
      MFx.fx(Particle.END_ROD, at.clone().add(0.0, 0.4, 0.0), 8, 0.3, 0.12);
      MFx.fx(Particle.CLOUD, g, 10, 0.7, 0.06);
      int[] r = new int[]{0};
      MFx.start(age -> {
         double rad = 1.0 + age * 0.9;
         int pts = Math.min(44, 12 + age * 5);
         MFx.ring(g, rad, pts, l -> MFx.dust(l, c ? 16765530 : 15260072, c ? 1.6F : 1.0F, 1, 0.0));
         if (age % 2 == 0) {
            MFx.ring(g.clone().add(0.0, 0.25, 0.0), rad * 0.85, 12, l -> MFx.fx(Particle.END_ROD, l, 1, 0.0, 0.02));
         }

         return ++r[0] < 7;
      });
      Display core = cast.room(1) ? MFx.own(p, Mythic77Fx.pillar("verdict", at, 0.32F, 7.0F, 2, 16773824)) : null;
      MFx.later(4, () -> MFx.pillarTo(core, 0.02F, 9.0F, 6));
      MFx.later(11, () -> MFx.remove(core));

      for (int i = 0; i < 8; i++) {
         double ang = (Math.PI * 2) * i / 8.0 + Math.random() * 0.3;
         Location sp = at.clone().add(Math.cos(ang) * 2.3, 0.0, Math.sin(ang) * 2.3);
         float h = (float)(1.6 + Math.random() * 1.4);
         Display shard = Mythic77Fx.block("verdict", MFx.flat0(sp), Material.WHITE_CONCRETE, 0.3F, 0.01F, 0.3F, Color.fromRGB(16765530));
         Quaternionf tilt = new Quaternionf().rotateAxis((float)Math.toRadians(25.0), (float)(-Math.sin(ang)), 0.0F, (float)Math.cos(ang));
         Vector3f off = tilt.transform(new Vector3f(-0.15F, 0.0F, -0.15F));
         shard.setTransformation(new Transformation(off, tilt, new Vector3f(0.3F, 0.01F, 0.3F), new Quaternionf()));
         int delay = i % 2;
         MFx.later(delay, () -> {
            if (shard.isValid()) {
               MFx.shape(shard, off, tilt, new Vector3f(0.3F, h, 0.3F), 2);
            }
         });
         MFx.later(6 + delay, () -> {
            if (shard.isValid()) {
               MFx.shape(shard, off, tilt, new Vector3f(0.04F, 0.01F, 0.04F), 5);
            }
         });
         MFx.later(12 + delay, () -> MFx.remove(shard));
      }

      MythicVisuals.orbit(p.getLocation().add(0.0, 0.12, 0.0), 2.2, 0.0, 0.0, 16765530, 16);
      if (MythicModule.awakened("astraeons_verdict")) {
         pool(p, cast, at);
      }
   }

   private static void aftershock(Player p, Cine.Cast cast, Location at, double dmg) {
      Location g = at.clone().add(0.0, 0.2, 0.0);
      MFx.later(8, () -> {
         if (p.isOnline()) {
            MFx.flash(g.clone().add(0.0, 0.5, 0.0), 16773824);
            MFx.fx(Particle.EXPLOSION_EMITTER, g, 1, 0.0, 0.0);
            MFx.sound(g, Sound.ENTITY_GENERIC_EXPLODE, 1.0F, 0.6F);
            MFx.sound(g, Sound.BLOCK_BELL_RESONATE, 1.0F, 0.6F);
            MFx.sound(g, Sound.ITEM_TRIDENT_THUNDER, 0.6F, 0.9F);
            MFx.quake(g, 14.0, 3);

            for (LivingEntity e : Targets.near(p, g, 10.0)) {
               cast.hit(e, dmg * 0.45);
               Moves.push(e, MFx.flat(e.getLocation().toVector().subtract(g.toVector())).multiply(0.8).setY(0.4));
               MFx.fx(Particle.END_ROD, MFx.center(e), 6, 0.2, 0.1);
            }

            int[] r = new int[]{0};
            MFx.start(age -> {
               double rad = 3.0 + age * 1.4;
               MFx.ring(g, rad, 40, l -> MFx.dust(l, 16773824, 1.5F, 1, 0.0));
               MFx.ring(g.clone().add(0.0, 0.4, 0.0), rad - 0.6, 14, l -> MFx.fx(Particle.CLOUD, l, 1, 0.05, 0.02));
               return ++r[0] < 6;
            });
            MFx.start(age -> {
               if (age >= 24) {
                  return false;
               } else {
                  if (age % 2 == 0) {
                     for (int i = 0; i < 6; i++) {
                        MFx.dust(MFx.onSphere(g.clone().add(0.0, 3.0, 0.0), 4.0, false), 16765530, 0.9F, 1, 0.0);
                     }

                     MFx.fx(Particle.END_ROD, g.clone().add(0.0, 1.5, 0.0), 3, 2.5, 0.01);
                  }

                  return true;
               }
            });
         }
      });
   }

   private static void pool(Player p, Cine.Cast cast, Location at) {
      MFx.start(age -> {
         if (age >= 80) {
            return false;
         } else {
            if (age % 4 == 0) {
               MFx.ring(at.clone().add(0.0, 0.1, 0.0), 2.6, 16, l -> MFx.dust(l, 16765530, 1.1F, 1, 0.0));
               MFx.fx(Particle.END_ROD, at.clone().add(0.0, 0.3, 0.0), 2, 1.2, 0.02);
            }

            if (age % 10 == 0 && p.isOnline()) {
               for (LivingEntity e : Targets.near(p, at, 2.8)) {
                  cast.hit(e, pw() * 5.0);
                  e.setFireTicks(Math.max(e.getFireTicks(), 30));
               }
            }

            return true;
         }
      });
   }

   @Override
   public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
      int stacks = Status.condemned(p, victim);
      if (stacks > 0) {
         e.setDamage(e.getDamage() * (1.0 + 0.15 * stacks));
      }

      Status.condemn(p, victim);
   }

   @Override
   public void skill3(Player p, PState s, ItemDef def) {
      if (Moves.ready(p, "dawn_parry", "Dawn Parry")) {
         long now = Bukkit.getCurrentTick();
         s.parryUntil = now + 10L;
         Moves.cooldown(p, "dawn_parry", 160);
         MFx.sound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.5F, 2.0F);
         MFx.sound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 0.8F, 1.4F);
         MFx.start(age -> {
            if (p.isOnline() && age <= 10 && s.parryUntil >= Bukkit.getCurrentTick()) {
               Location h = MFx.hand(p).add(MFx.flat(p.getLocation().getDirection()).multiply(0.3));
               MFx.line(h, h.clone().add(0.0, 1.4, 0.0), 0.2, l -> MFx.dust(l, 16765530, 0.8F, 1, 0.0));
               if (age % 3 == 0) {
                  MFx.fx(Particle.END_ROD, h.clone().add(0.0, 1.4, 0.0), 1, 0.05, 0.01);
               }

               return true;
            } else {
               return false;
            }
         });
      }
   }

   @Override
   public void guard(Player p, PState s, EntityDamageEvent e) {
      long now = Bukkit.getCurrentTick();
      if (s.parryUntil >= now && e instanceof EntityDamageByEntityEvent ee) {
         LivingEntity atk = null;
         if (ee.getDamager() instanceof LivingEntity le) {
            atk = le;
         } else {
            if (!(ee.getDamager() instanceof Projectile pr)) {
               return;
            }

            if (pr.getShooter() instanceof LivingEntity le) {
               atk = le;
            }
         }

         e.setCancelled(true);
         s.parryUntil = 0L;
         Location c = MFx.hand(p).add(0.0, 0.6, 0.0);
         MFx.flash(c, 16773824);
         MFx.fx(Particle.END_ROD, c, 5, 0.12, 0.06);
         MFx.sound(c, Sound.ITEM_SHIELD_BLOCK, 1.0F, 1.4F);
         MFx.sound(c, Sound.BLOCK_BELL_USE, 1.0F, 1.9F);
         if (atk != null && !atk.equals(p)) {
            atk.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 4, false, true, true));
            atk.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, true, true));
            MFx.flash(MFx.center(atk), 16773824);
            MFx.line(c, MFx.center(atk), 0.3, l -> MFx.dust(l, 16765530, 0.9F, 1, 0.0));
            if (Targets.canHit(p, atk)) {
               new Cine.Cast(p, false).hit(atk, pw() * 30.0);
               Moves.push(atk, MFx.flat(atk.getLocation().toVector().subtract(p.getLocation().toVector())).multiply(1.1).setY(0.45));
               MFx.fx(Particle.END_ROD, MFx.center(atk), 18, 0.3, 0.25);
            }
         }

         MFx.disc(p.getLocation().add(0.0, 0.12, 0.0), 3.5, 3, 16771488);
         MFx.fx(Particle.FIREWORK, c, 20, 0.3, 0.2);
         MFx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.5F, 1.8F);
         MFx.sound(c, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.0F, 1.5F);
         MFx.quake(p.getLocation(), 8.0, 2);
         AbilityModule am = AbilityModule.get();
         if (am != null) {
            Moves.cooldown(p, "dawn_parry", (int)(am.cooldownLeft(p, "mythic:dawn_parry") / 2L));
         }

         p.sendActionBar(Component.text("Parried!", TextColor.color(16765530)));
         MythicModule.pauseHud(p, 25);
      }
   }

   @Override
   public String hud(Player p, PState s, long now) {
      LivingEntity t = Targets.looking(p, 12.0);
      int n = t == null ? 0 : Status.condemned(p, t);
      String marks = n == 0 ? null : "Condemned " + "●".repeat(n) + "○".repeat(3 - n);
      AbilityModule am = AbilityModule.get();
      long cd = am == null ? 0L : am.cooldownLeft(p, "mythic:dawn_parry");
      String parry = cd > 0L ? "Parry " + (cd + 19L) / 20L + "s" : null;
      if (marks == null) {
         return parry;
      } else {
         return parry == null ? marks : marks + "  " + parry;
      }
   }

   @Override
   public void held(Player p, PState s, long now) {
      MythicVisuals.idle(p, now, MythicVisuals.Theme.VERDICT, s.meter >= MythicModule.rules().ultimate_meter.max);
   }

   @Override
   public boolean ultimate(final Player p, PState s, ItemDef def) {
      final Cine.Cast cast = new Cine.Cast(p, true);
      long now = Bukkit.getCurrentTick();
      List<LivingEntity> near = new ArrayList<>(Targets.near(p, p.getLocation(), 22.0));
      if (near.size() > 14) {
         near = new ArrayList<>(near.subList(0, 14));
      }
      final List<LivingEntity> targets = near;

      final int strikesEnd = 50 + 4 * targets.size();
      final int finale = strikesEnd + 8;
      final int total = finale + 30;
      s.ultUntil = now + total;
      Mythic77Fx.beat(cast, "Heaven's Ledger - WEIGHING", GOLD);
      MFx.mod(p, Attribute.KNOCKBACK_RESISTANCE, KB, 1.0, Operation.ADD_NUMBER);
      final Location center = p.getLocation();
      final double hoverY = center.getY() + 3.0;
      MFx.sound(center, Sound.BLOCK_BEACON_ACTIVATE, 1.5F, 0.6F);
      MFx.sound(center, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.4F, 1.8F);
      MFx.sound(center, Sound.BLOCK_END_PORTAL_SPAWN, 0.35F, 1.6F);
      MFx.sound(center, Sound.BLOCK_BELL_RESONATE, 1.0F, 0.7F);
      MFx.sound(center, Sound.ITEM_TRIDENT_THUNDER, 0.7F, 0.6F);
      MFx.quake(center, 16.0, 3);
      MFx.flash(p.getEyeLocation().add(0.0, 1.0, 0.0), 16773824);
      MFx.fx(Particle.END_ROD, center.clone().add(0.0, 1.0, 0.0), 40, 0.6, 0.4);

      for (LivingEntity t : targets) {
         if (!Moves.isBoss(t)) {
            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3, false, true, true));
         }

         t.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, total, 0, false, false, true));
      }

      final List<Display> columns = new ArrayList<>();

      for (LivingEntity t : targets) {
         columns.add(Mythic80Fx.pillar(cast, t.getLocation(), 2.2F, 18.0F, 50));
      }

      final Display beam = Mythic80Fx.pillar(cast, p.getLocation().add(0.0, 2.2, 0.0), 2.8F, 40.0F, 10);
      final Display court = Mythic80Fx.prop(cast, Cine.groundUnder(center).add(0,.07,0), "verdict_court");
      final List<Display> spears = new ArrayList<>();

      for (int i = 0; i < 6 && cast.room(1); i++) {
         Display sp = Mythic77Fx.block("verdict", p.getLocation().add(0.0, 3.0, 0.0), Material.WHITE_CONCRETE, 0.12F, 0.12F, 0.1F, Color.fromRGB(16765530));
         sp.setViewRange(4.0F);
         spears.add(sp);
      }

      final boolean[] landed = new boolean[]{false};
      MFx.start(p, new MFx.Effect() {
         {
            Objects.requireNonNull(Verdict.this);
         }

         @Override
         public boolean tick(int age) {
            if (p.isOnline() && !p.isDead() && age < total) {
               Location pl = p.getLocation();
               if (age < finale) {
                  Vector v = p.getVelocity();
                  double dy = hoverY - pl.getY();
                  p.setVelocity(new Vector(v.getX() * 0.5, Math.max(-0.1, Math.min(0.35, dy * 0.25)), v.getZ() * 0.5));
                  p.setFallDistance(0.0F);
               }

               if (court != null && age % 2 == 0) {
                  float size = 20 * Math.min(1,(age+1)/18f);
                  Mythic80Fx.shape(court,size,.05f,size,new Quaternionf().rotateY(age*.003f),2);
               }
               if (beam != null && beam.isValid()) {
                  beam.teleport(pl.clone().add(0.0, 2.2, 0.0));
                  if (age % 10 == 0) {
                     MFx.pillarTo(beam, age % 20 == 0 ? 1.7F : 2.8F, 40.0F, 10);
                  }
               }

               double spin = age * (0.08 + Math.min(age, 50) * 0.004);
               Location crown = pl.clone().add(0.0, 2.9, 0.0);
               if (age < finale) {
                  for (int i = 0; i < spears.size(); i++) {
                     Display sp = spears.get(i);
                     if (sp.isValid()) {
                        double a = spin + (Math.PI * 2) * i / 6.0;
                        double rr = 1.3 + Math.min(1.0, age / 20.0) * 0.6;
                        Location root = crown.clone().add(Math.cos(a) * rr, 1.6, Math.sin(a) * rr);
                        Location tip = crown.clone().add(Math.cos(a) * (rr + 1.0), -3.0, Math.sin(a) * (rr + 1.0));
                        MFx.stretch(sp, root, tip, 1.8F, 1);
                        if (age % 3 == i % 3) {
                           MFx.fx(Particle.END_ROD, tip, 1, 0.02, 0.01);
                        }
                     }
                  }
               }

               if (age % 2 == 0 && age < finale) {
                  for (int ix = 0; ix < 10; ix++) {
                     MFx.dust(MFx.onSphere(center, 22.0, true), 723742, 2.4F, 1, 0.0);
                  }

                  Location chest = pl.clone().add(0.0, 1.2, 0.0);

                  for (int ix = 0; ix < 5; ix++) {
                     Location from = MFx.onSphere(chest, 4.0, false);
                     Vector to = chest.toVector().subtract(from.toVector());
                     MFx.particle(p.getWorld(), Particle.END_ROD, from, 0, to.getX(), to.getY(), to.getZ(), 0.09, null, false);
                  }
               }

               if (age < 50) {
                  if (age % 8 == 0) {
                     MFx.sound(center, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0F, 0.5F + age / 50.0F * 1.4F);
                  }

                  if (age % 10 == 5) {
                     MFx.sound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0F, 0.6F + age / 50.0F * 1.3F);
                  }

                  if (age == 25) {
                     MFx.sound(center, Sound.BLOCK_BEACON_POWER_SELECT, 1.2F, 0.7F);
                     MFx.quake(center, 16.0, 2);
                  }

                  for (int ix = 0; ix < targets.size(); ix++) {
                     LivingEntity t = targets.get(ix);
                     if (t.isValid()) {
                        Location b = t.getLocation();
                        Display col = columns.get(ix);
                        if (col != null && col.isValid()) {
                           col.teleport(MFx.flat0(b));
                        }

                        if (age % 2 == 0) {
                           double h = (age + 1) / 50.0 * 18.0;
                           MFx.dust(b.clone().add(0.0, h, 0.0), 16773824, 1.4F, 1, 0.05);
                           if (age % 8 == 0) {
                              MFx.ring(b.clone().add(0.0, 0.1, 0.0), 0.8 + age % 16 / 16.0, 10, l -> MFx.dust(l, 16765530, 0.9F, 1, 0.0));
                           }
                        }
                     }
                  }

                  if (age == 49) {
                     Mythic77Fx.beat(cast, "Heaven's Ledger - SENTENCE", GOLD);
                     MFx.sound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8F, 1.2F);
                     MFx.sound(center, Sound.BLOCK_BELL_USE, 1.2F, 0.5F);
                     MFx.flash(crown, 16773824);
                     MFx.quake(center, 18.0, 3);
                  }

                  return true;
               } else if (age < strikesEnd) {
                  if ((age - 50) % 4 == 0) {
                     int k = (age - 50) / 4;
                     if (k < targets.size()) {
                        Verdict.strike(p, cast, crown, targets.get(k), columns.get(k));
                     }
                  }

                  return true;
               } else {
                  if (age == strikesEnd) {
                     MFx.sound(pl, Sound.BLOCK_BEACON_DEACTIVATE, 1.2F, 0.6F);
                     MFx.sound(pl, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.9F, 1.4F);
                     MFx.flash(crown, 16773824);
                  }

                  if (age > strikesEnd && age < finale) {
                     p.setVelocity(new Vector(0.0, 0.05, 0.0));
                     MFx.ring(pl.clone().add(0.0, 0.2, 0.0), 4.5 - (age - strikesEnd) * 0.5, 20, l -> MFx.dust(l, 16765530, 1.4F, 1, 0.0));
                  }

                  if (age == finale) {
                     p.setVelocity(new Vector(0.0, -2.2, 0.0));
                     MFx.sound(pl, Sound.ITEM_TRIDENT_RIPTIDE_3, 1.0F, 0.8F);

                     for (Display sp : spears) {
                        MFx.remove(sp);
                     }
                  }

                  if (age >= finale && !landed[0]) {
                     p.setFallDistance(0.0F);
                     boolean ground = pl.clone().subtract(0.0, 0.2, 0.0).getBlock().isSolid();
                     if (ground || age >= finale + 10) {
                        landed[0] = true;
                        Verdict.judgement(p, cast, pl);
                     }

                     return true;
                  } else {
                     if (age % 2 == 0) {
                        for (int ixx = 0; ixx < 8; ixx++) {
                           MFx.dust(MFx.onSphere(pl.clone().add(0.0, 4.0, 0.0), 7.0, false), 16765530, 1.0F, 1, 0.0);
                        }

                        MFx.fx(Particle.END_ROD, pl.clone().add(0.0, 3.0, 0.0), 3, 4.0, 0.01);
                     }

                     return true;
                  }
               }
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            MFx.unmod(p, Attribute.KNOCKBACK_RESISTANCE, Verdict.KB);

            for (Display d : columns) {
               MFx.remove(d);
            }

            for (Display d : spears) {
               MFx.remove(d);
            }

            MFx.remove(beam);
            MFx.remove(court);
            p.setFallDistance(0.0F);
         }
      });
      return true;
   }

   private static void strike(Player p, Cine.Cast cast, Location crown, LivingEntity t, Display col) {
      if (t.isValid() && !t.isDead()) {
         Location base = t.getLocation();
         if (col != null && col.isValid()) {
            col.teleport(MFx.flat0(base));
            MFx.pillarTo(col, 4.5F, 30.0F, 2);
            MFx.later(6, () -> MFx.pillarTo(col, 0.02F, 30.0F, 5));
            MFx.later(12, () -> MFx.remove(col));
         }

         MFx.line(crown, MFx.center(t), 0.5, l -> MFx.dust(l, 16773824, 1.1F, 1, 0.0));
         Location top = base.clone().add(0.0, 26.0, 0.0);
         MFx.line(top, base, 0.6, l -> MFx.fx(Particle.END_ROD, l, 1, 0.02, 0.0));
         MFx.line(base.clone().add(0.0, 6.0, 0.0), base, 0.3, l -> MFx.dust(l, 16773824, 2.0F, 1, 0.05));
         MFx.flash(MFx.center(t), 16771488);
         MFx.flash(base.clone().add(0.0, 0.3, 0.0), 16773824);
         MFx.ring(base.clone().add(0.0, 0.1, 0.0), 1.6, 16, l -> MFx.dust(l, 16765530, 1.3F, 1, 0.0));
         MFx.ring(base.clone().add(0.0, 0.1, 0.0), 3.0, 20, l -> MFx.fx(Particle.END_ROD, l, 1, 0.0, 0.03));
         MFx.fx(Particle.FIREWORK, MFx.center(t), 18, 0.3, 0.3);
         MFx.fx(Particle.EXPLOSION, base.clone().add(0.0, 0.5, 0.0), 1, 0.0, 0.0);
         MFx.sound(base, Sound.ITEM_TRIDENT_THUNDER, 1.0F, 1.4F);
         MFx.sound(base, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.9F, 1.6F);
         MFx.sound(base, Sound.BLOCK_BELL_USE, 0.7F, 1.1F);
         MFx.sound(base, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0F, 0.7F);
         MFx.sound(base, Sound.ENTITY_GENERIC_EXPLODE, 0.4F, 1.7F);
         MFx.quake(base, 8.0, 2);
         cast.hit(t, pw() * (300 + 14 * Status.consumeCondemn(p, t)));
         if (t.isValid() && !t.isDead()) {
            Moves.push(t, new Vector(0.0, 0.65, 0.0));
         }
      } else {
         MFx.remove(col);
      }
   }

   private static void judgement(Player p, Cine.Cast cast, Location at) {
      Location g = at.clone().add(0.0, 0.15, 0.0);
      MFx.flash(g.clone().add(0.0, 1.0, 0.0), 16773824);
      MFx.flash(g.clone().add(0.0, 3.0, 0.0), 16771488);
      MFx.fx(Particle.EXPLOSION_EMITTER, g.clone().add(0.0, 0.5, 0.0), 1, 0.0, 0.0);
      MFx.fx(Particle.END_ROD, g.clone().add(0.0, 1.0, 0.0), 60, 0.6, 0.6);
      MFx.fx(Particle.FIREWORK, g.clone().add(0.0, 1.0, 0.0), 40, 0.5, 0.45);
      MFx.sound(g, Sound.ENTITY_GENERIC_EXPLODE, 1.4F, 0.55F);
      MFx.sound(g, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0F, 0.8F);
      MFx.sound(g, Sound.ITEM_TRIDENT_THUNDER, 1.0F, 0.8F);
      MFx.sound(g, Sound.BLOCK_BELL_USE, 1.4F, 0.5F);
      MFx.sound(g, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.0F, 0.6F);
      MFx.sound(g, Sound.BLOCK_BEACON_DEACTIVATE, 1.2F, 1.2F);
      MFx.quake(g, 24.0, 5);
      MFx.disc(g, 10.0, 6, 16771488);

      for (LivingEntity e : Targets.near(p, g, 10.0)) {
         cast.hit(e, pw() * (240 + 10 * Status.consumeCondemn(p, e)));
         Moves.push(e, MFx.flat(e.getLocation().toVector().subtract(g.toVector())).multiply(1.4).setY(0.8));
         MFx.flash(MFx.center(e), 16771488);
      }

      int[] r = new int[]{0};
      MFx.start(age -> {
         double rad = 1.5 + age * 1.3;
         MFx.ring(g, rad, Math.min(60, 16 + age * 6), l -> MFx.dust(l, 16765530, 1.8F, 1, 0.0));
         MFx.ring(g.clone().add(0.0, 0.3, 0.0), rad * 0.9, 16, l -> MFx.fx(Particle.END_ROD, l, 1, 0.0, 0.03));
         if (age % 2 == 0) {
            MFx.ring(g.clone().add(0.0, 0.4, 0.0), rad * 0.7, 12, l -> MFx.fx(Particle.CLOUD, l, 1, 0.05, 0.03));
         }

         return ++r[0] < 8;
      });
      MythicVisuals.orbit(p.getLocation().add(0.0, 0.12, 0.0), 2.2, 0.0, 0.0, 16765530, 16);
      p.setFallDistance(0.0F);
   }
}
