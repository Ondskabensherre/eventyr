package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Travel;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

final class Gadgets {
   private static final Map<UUID, Long> NO_FALL = new HashMap<>();
   private static final Set<UUID> CABLES = new HashSet<>();
   private static final Map<UUID, Gadgets.Fuel> FUEL = new HashMap<>();
   private static final Map<UUID, Gadgets.Anchor> ANCHORS = new HashMap<>();
   private static final Map<UUID, Long> CHANNEL = new HashMap<>();

   private Gadgets() {
   }

   static void noFall(Player p, int ticks) {
      NO_FALL.merge(p.getUniqueId(), GFx.now() + ticks, Math::max);
   }

   static boolean consumeNoFall(Player p) {
      Long until = NO_FALL.remove(p.getUniqueId());
      return until != null && GFx.now() <= until;
   }

   static boolean ripcord(AbilityContext ctx) {
      Player p = ctx.player();
      if (p != null && !CABLES.contains(p.getUniqueId())) {
         double range = Math.max(6.0, Math.min(48.0, ctx.num("range", 28.0)));
         double speed = Math.max(0.6, Math.min(3.0, ctx.num("speed", 1.6)));
         double pull = Math.max(0.4, Math.min(2.5, ctx.num("pull", 1.25)));
         double damage = ctx.num("yank_damage", 4.0);
         Location eye = p.getEyeLocation();
         Vector dir = eye.getDirection().normalize();
         Location pos = eye.clone().add(dir.clone().multiply(0.8));
         Location look = pos.clone();
         look.setDirection(dir);
         ItemDisplay hook = GFx.itemDisplay(look, new ItemStack(Material.TRIPWIRE_HOOK), 0.7F);
         hook.setBillboard(Billboard.CENTER);
         CABLES.add(p.getUniqueId());
         GFx.sound(eye, Sound.ITEM_CROSSBOW_SHOOT, 1.0F, 1.3F);
         GFx.sound(eye, Sound.BLOCK_CHAIN_PLACE, 0.8F, 1.5F);
         Color steel = Color.fromRGB(10133930);
         int[] phase = new int[]{0};
         int[] reel = new int[]{0};
         double[] flown = new double[]{0.0};
         Location[] anchor = new Location[]{null};
         GFx.loop(
            1L,
            1L,
            TimeStopWorld.projectile(
               p.getUniqueId(),
               () -> hook.getLocation(),
               t -> {
                  if (p.isOnline() && !p.isDead() && hook.isValid() && p.getWorld().equals(pos.getWorld())) {
                     Location hand = GFx.hand(p, 0.5);
                     GFx.line(hand, hook.getLocation(), 0.9, 30, steel, 0.6F);
                     if (phase[0] == 0) {
                        RayTraceResult r = p.getWorld()
                           .rayTrace(pos, dir, speed, FluidCollisionMode.NEVER, true, 0.35, e -> e instanceof LivingEntity && !e.equals(p) && GFx.foe(p, e));
                        if (r != null && r.getHitEntity() instanceof LivingEntity le) {
                           yank(p, le, damage);
                           phase[0] = 2;
                           return true;
                        } else if (r != null && r.getHitBlock() != null) {
                           anchor[0] = r.getHitPosition().toLocation(p.getWorld());
                           hook.teleport(anchor[0].clone().setDirection(dir));
                           GFx.sound(anchor[0], Sound.BLOCK_CHAIN_HIT, 1.0F, 0.8F);
                           GFx.sound(anchor[0], Sound.ENTITY_ARROW_HIT, 0.8F, 0.6F);
                           anchor[0].getWorld().spawnParticle(Particle.BLOCK, anchor[0], 10, 0.2, 0.2, 0.2, 0.0, r.getHitBlock().getBlockData());
                           phase[0] = 1;
                           return true;
                        } else {
                           pos.add(dir.clone().multiply(speed));
                           flown[0] += speed;
                           hook.teleport(pos.clone().setDirection(dir));
                           if (flown[0] >= range) {
                              phase[0] = 2;
                           }

                           return true;
                        }
                     } else if (phase[0] != 1) {
                        Vector back = hand.toVector().subtract(hook.getLocation().toVector());
                        if (!(back.length() < 2.6) && t <= 80) {
                           hook.teleport(hook.getLocation().add(back.normalize().multiply(2.5)));
                           return true;
                        } else {
                           return false;
                        }
                     } else {
                        Vector to = anchor[0].toVector().subtract(p.getLocation().add(0.0, 0.9, 0.0).toVector());
                        double dist = to.length();
                        reel[0]++;
                        if (dist < 1.6 || reel[0] > 40 || p.isSneaking() && reel[0] > 3) {
                           Vector out = dist > 0.001 ? to.normalize().multiply(0.3) : new Vector();
                           p.setVelocity(out.setY(0.45));
                           noFall(p, 120);
                           GFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_BREAK, 0.7F, 1.4F);
                           return false;
                        } else {
                           p.setVelocity(to.normalize().multiply(pull).add(new Vector(0.0, 0.06, 0.0)));
                           p.setFallDistance(0.0F);
                           noFall(p, 120);
                           if (reel[0] % 4 == 1) {
                              GFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_STEP, 0.7F, 1.6F);
                           }

                           if (reel[0] % 2 == 0) {
                              p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0.0, 0.5, 0.0), 1, 0.1, 0.1, 0.1, 0.01);
                           }

                           return true;
                        }
                     }
                  } else {
                     return false;
                  }
               }
            ),
            () -> {
               CABLES.remove(p.getUniqueId());
               GFx.kill(hook);
            }
         );
         return true;
      } else {
         return false;
      }
   }

   private static void yank(Player p, LivingEntity e, double damage) {
      Damage.deal(p, e, damage);
      Vector to = p.getLocation().toVector().subtract(e.getLocation().toVector());
      double dist = to.length();
      if (dist > 0.001) {
         e.setVelocity(to.normalize().multiply(Math.min(1.7, 0.3 + dist * 0.11)).setY(0.38));
      }

      GFx.effect(e, PotionEffectType.SLOWNESS, 40, 1);
      Location c = e.getLocation().add(0.0, e.getHeight() / 2.0, 0.0);
      c.getWorld().spawnParticle(Particle.CRIT, c, 10, 0.3, 0.3, 0.3, 0.25);
      GFx.sound(c, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.0F, 0.7F);
      GFx.sound(c, Sound.BLOCK_CHAIN_HIT, 1.0F, 1.1F);
   }

   static boolean rocketHop(AbilityContext ctx) {
      Player p = ctx.player();
      if (p != null && !p.isFlying() && !p.isGliding() && !p.isSwimming() && !p.isInWater() && !p.isInsideVehicle() && !p.isOnGround()) {
         int max = (int)Math.max(1.0, Math.min(6.0, ctx.num("charges", 3.0)));
         Gadgets.Fuel f = FUEL.computeIfAbsent(p.getUniqueId(), u -> new Gadgets.Fuel(max));
         f.max = max;
         f.charges = Math.min(f.charges, max);
         if (f.charges <= 0) {
            GFx.sound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.7F, 1.4F);
            GFx.bar(p, "Out of rocket fuel: land to refuel", 16747098);
            return false;
         } else {
            f.charges--;
            double power = Math.max(0.4, Math.min(2.0, ctx.num("power", 1.05)));
            Vector look = p.getEyeLocation().getDirection();
            Vector v = look.getY() > 0.75 ? GFx.flat(p).multiply(0.2).setY(1.15 * power) : GFx.flat(p).multiply(power).setY(0.75);
            p.setVelocity(v);
            p.setFallDistance(0.0F);
            noFall(p, 400);
            Location feet = p.getLocation();
            GFx.sound(feet, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0F, 0.8F);
            GFx.sound(feet, Sound.ENTITY_BLAZE_SHOOT, 0.5F, 1.5F);
            feet.getWorld().spawnParticle(Particle.FLAME, feet, 14, 0.2, 0.05, 0.2, 0.08);
            feet.getWorld().spawnParticle(Particle.LARGE_SMOKE, feet, 6, 0.2, 0.05, 0.2, 0.02);
            feet.getWorld().spawnParticle(Particle.EXPLOSION, feet, 1, 0.0, 0.0, 0.0, 0.0);
            GFx.loop(1L, 1L, i -> {
               if (p.isOnline() && i < 10) {
                  Location l = p.getLocation();
                  l.getWorld().spawnParticle(Particle.FLAME, l, 2, 0.1, 0.02, 0.1, 0.02);
                  l.getWorld().spawnParticle(Particle.SMOKE, l, 1, 0.1, 0.02, 0.1, 0.01);
                  return true;
               } else {
                  return false;
               }
            }, null);
            if (f.charges == 0) {
               GFx.bar(p, "Rocket fuel empty: land to refuel", 16747098);
            }

            refuel(p, f, (int)Math.max(5.0, ctx.num("recharge_ticks", 30.0)));
            return true;
         }
      } else {
         return false;
      }
   }

   private static void pips(Player p, Gadgets.Fuel f) {
      StringBuilder s = new StringBuilder("Rocket fuel ");

      for (int i = 0; i < f.max; i++) {
         s.append(i < f.charges ? "◆" : "◇");
      }

      GFx.bar(p, s.toString(), 16757575);
   }

   private static void refuel(Player p, Gadgets.Fuel f, int recharge) {
      if (!f.refuelling) {
         f.refuelling = true;
         int[] ground = new int[]{0};
         GFx.loop(5L, 5L, i -> {
            if (p.isOnline() && f.charges < f.max) {
               if (p.isOnGround()) {
                  ground[0] += 5;
                  if (ground[0] >= recharge) {
                     ground[0] = 0;
                     f.charges++;
                     GFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.4F, 1.2F + f.charges * 0.2F);
                  }
               }

               return true;
            } else {
               return false;
            }
         }, () -> f.refuelling = false);
      }
   }

   static boolean homeward(AbilityContext ctx) {
      Player p = ctx.player();
      if (p != null && !CHANNEL.containsKey(p.getUniqueId())) {
         Gadgets.Anchor a = ANCHORS.get(p.getUniqueId());
         if (a != null && (a.gone || GFx.now() > a.expires)) {
            a = null;
         }

         if (a != null && !p.isSneaking()) {
            long cd = GFx.cooldown(p, "homeward_anchor:recall");
            if (cd > 0L) {
               GFx.bar(p, "The anchor is still recharging · " + GFx.secs(cd), 16751226);
               return false;
            } else {
               channel(p, a, (int)Math.max(10.0, ctx.num("channel", 30.0)), (int)ctx.num("recall_cooldown", 1200.0));
               return true;
            }
         } else {
            if (a != null) {
               drop(p.getUniqueId());
            }

            plant(p, 536870911);
            return true;
         }
      } else {
         return false;
      }
   }

   private static void plant(Player p, int life) {
      Location at = p.getLocation().getBlock().getLocation().add(0.5, 0.0, 0.5);
      Gadgets.Anchor a = new Gadgets.Anchor(at, 2305843009213693951L);
      ANCHORS.put(p.getUniqueId(), a);
      spawnBody(a);
      GFx.sound(at, Sound.BLOCK_LODESTONE_PLACE, 1.0F, 0.8F);
      GFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 0.8F, 1.3F);
      at.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, at.clone().add(0.0, 0.3, 0.0), 16, 0.3, 0.1, 0.3, 0.03);
      GFx.bar(p, "Anchor dropped. Right-click again to return here.", 9429247);
      UUID id = p.getUniqueId();
      GFx.loop(10L, 10L, i -> {
         if (a.gone || ANCHORS.get(id) != a) {
            return false;
         } else if (GFx.now() > a.expires) {
            Player o = p.getServer().getPlayer(id);
            if (o != null) {
               GFx.bar(o, "Your anchor faded away", 10526880);
            }

            return false;
         } else {
            World w = at.getWorld();
            if (!w.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
               return true;
            } else {
               if (a.d == null || !a.d.isValid()) {
                  GFx.kill(a.d);
                  spawnBody(a);
               }

               w.spawnParticle(Particle.SOUL_FIRE_FLAME, at.clone().add(0.0, 0.6 + i % 4 * 0.25, 0.0), 2, 0.08, 0.1, 0.08, 0.01);
               if (i % 3 == 0) {
                  w.spawnParticle(Particle.END_ROD, at.clone().add(0.0, 1.4, 0.0), 1, 0.05, 0.3, 0.05, 0.01);
               }

               return true;
            }
         }
      }, () -> {
         a.gone = true;
         GFx.kill(a.d);
         ANCHORS.remove(id, a);
      });
   }

   private static void spawnBody(Gadgets.Anchor a) {
      a.d = GFx.blockDisplay(a.loc.clone().add(0.0, 0.22, 0.0), Material.LODESTONE.createBlockData(), 0.42F);
      a.d.setViewRange(0.6F);
   }

   private static void drop(UUID id) {
      Gadgets.Anchor a = ANCHORS.remove(id);
      if (a != null) {
         a.gone = true;
         GFx.kill(a.d);
      }
   }

   private static void channel(Player p, Gadgets.Anchor a, int ticks, int cooldown) {
      UUID id = p.getUniqueId();
      Location start = p.getLocation();
      CHANNEL.put(id, GFx.now());
      GFx.sound(start, Sound.BLOCK_BEACON_POWER_SELECT, 0.8F, 0.8F);
      boolean[] done = new boolean[]{false};
      GFx.loop(0L, 1L, t -> {
         if (p.isOnline() && !p.isDead() && !a.gone) {
            Long hurt = CHANNEL.get(id);
            if (hurt != null && hurt >= 0L && p.getWorld().equals(start.getWorld()) && !(p.getLocation().distanceSquared(start) > 2.25)) {
               double f = (double)t / ticks;
               Location c = p.getLocation();

               for (int k = 0; k < 2; k++) {
                  double ang = t * 0.45 + k * Math.PI;
                  Location pt = c.clone().add(Math.cos(ang) * 0.9, 0.1 + f * 2.0, Math.sin(ang) * 0.9);
                  pt.getWorld().spawnParticle(Particle.REVERSE_PORTAL, pt, 2, 0.02, 0.02, 0.02, 0.0);
               }

               if (t % 6 == 0) {
                  GFx.sound(c, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6F, 0.7F + (float)f);
               }

               if (t % 10 == 0 && a.loc.getWorld().isChunkLoaded(a.loc.getBlockX() >> 4, a.loc.getBlockZ() >> 4)) {
                  a.loc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, a.loc.clone().add(0.0, 1.0, 0.0), 8, 0.3, 0.6, 0.3, 0.02);
               }

               if (t < ticks) {
                  return true;
               } else {
                  Location from = p.getLocation().add(0.0, 1.0, 0.0);
                  Location dest = a.loc.clone();
                  dest.setYaw(p.getLocation().getYaw());
                  dest.setPitch(p.getLocation().getPitch());
                  from.getWorld().spawnParticle(Particle.REVERSE_PORTAL, from, 50, 0.4, 0.8, 0.4, 0.15);
                  GFx.sound(from, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 0.8F);
                  if (!Travel.teleport(p, dest)) {
                     return false;
                  } else {
                     done[0] = true;
                     Location to = p.getLocation().add(0.0, 1.0, 0.0);
                     to.getWorld().spawnParticle(Particle.REVERSE_PORTAL, to, 50, 0.4, 0.8, 0.4, 0.15);
                     to.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, to, 20, 0.5, 0.6, 0.5, 0.05);
                     GFx.sound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.1F);
                     GFx.sound(to, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8F, 0.9F);
                     noFall(p, 60);
                     return false;
                  }
               }
            } else {
               GFx.sound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8F, 1.2F);
               GFx.bar(p, "The recall broke", 16747098);
               return false;
            }
         } else {
            return false;
         }
      }, () -> {
         CHANNEL.remove(id);
         if (done[0]) {
            drop(id);
            Player o = p.getServer().getPlayer(id);
            if (o != null) {
               GFx.setCooldown(o, "homeward_anchor:recall", cooldown);
            }
         }
      });
   }

   static void hurt(Player p) {
      CHANNEL.computeIfPresent(p.getUniqueId(), (k, v) -> -1L);
   }

   static boolean starshell(AbilityContext ctx) {
      Player p = ctx.player();
      if (p == null) {
         return false;
      } else {
         double radius = Math.max(4.0, Math.min(32.0, ctx.num("radius", 16.0)));
         int duration = (int)Math.max(40.0, Math.min(600.0, ctx.num("duration", 200.0)));
         double damage = ctx.num("damage", 4.0);
         Location eye = p.getEyeLocation();
         Vector dir = eye.getDirection().normalize();
         Location pos = GFx.hand(p, 0.7);
         Vector vel = dir.clone().multiply(1.0).add(new Vector(0.0, 0.55, 0.0));
         ItemDisplay shell = GFx.itemDisplay(pos, new ItemStack(Material.FIRE_CHARGE), 0.45F);
         shell.setBillboard(Billboard.CENTER);
         GFx.sound(eye, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0F, 0.6F);
         GFx.sound(eye, Sound.ENTITY_GENERIC_EXPLODE, 0.3F, 1.8F);
         eye.getWorld().spawnParticle(Particle.SMOKE, pos, 6, 0.1, 0.1, 0.1, 0.05);
         boolean[] burst = new boolean[]{false};
         int[] hang = new int[]{0};
         GFx.loop(1L, 1L, TimeStopWorld.projectile(p.getUniqueId(), () -> pos, t -> {
            if (shell.isValid() && (p.getWorld().equals(pos.getWorld()) || burst[0])) {
               World w = pos.getWorld();
               if (!burst[0]) {
                  RayTraceResult r = w.rayTraceBlocks(pos, vel, vel.length(), FluidCollisionMode.ALWAYS, true);
                  if (r != null) {
                     pos.set(r.getHitPosition().getX(), r.getHitPosition().getY(), r.getHitPosition().getZ()).subtract(vel.clone().normalize().multiply(0.3));
                  } else {
                     pos.add(vel);
                  }

                  vel.setY(vel.getY() - 0.05);
                  shell.teleport(pos);
                  w.spawnParticle(Particle.FLAME, pos, 1, 0.02, 0.02, 0.02, 0.01);
                  w.spawnParticle(Particle.SMOKE, pos, 1, 0.02, 0.02, 0.02, 0.01);
                  if (r != null || vel.getY() <= 0.02 || t > 50) {
                     burst[0] = true;
                     burst(p, pos, damage);
                  }

                  return true;
               } else {
                  hang[0]++;
                  if (hang[0] > duration) {
                     return false;
                  } else {
                     if (w.getBlockAt(pos.clone().add(0.0, -0.6, 0.0)).isPassable()) {
                        pos.add(0.0, -0.02, 0.0);
                     }

                     shell.teleport(pos);
                     if (hang[0] % 2 == 0) {
                        w.spawnParticle(Particle.FLAME, pos, 2, 0.12, 0.12, 0.12, 0.01);
                        w.spawnParticle(Particle.END_ROD, pos, 1, 0.15, 0.15, 0.15, 0.02);
                     }

                     if (hang[0] % 10 == 0) {
                        GFx.dust(pos, Color.fromRGB(16757575), 2.5F, 2, 0.3);
                     }

                     if (hang[0] % 20 == 1 && p.isOnline()) {
                        int lit = 0;

                        for (LivingEntity e : GFx.foes(p, pos, radius)) {
                           if (GFx.hostile(p, e)) {
                              GFx.effect(e, PotionEffectType.GLOWING, 60, 0);
                              lit++;
                           }
                        }

                        if (lit > 0) {
                           GFx.sound(pos, Sound.BLOCK_FIRE_AMBIENT, 0.8F, 1.4F);
                        }
                     }

                     return true;
                  }
               }
            } else {
               return false;
            }
         }), () -> {
            if (shell.isValid()) {
               shell.getWorld().spawnParticle(Particle.LARGE_SMOKE, shell.getLocation(), 6, 0.15, 0.15, 0.15, 0.02);
               GFx.sound(shell.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.6F, 1.2F);
            }

            GFx.kill(shell);
         });
         return true;
      }
   }

   private static void burst(Player p, Location at, double damage) {
      World w = at.getWorld();
      GFx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1.6F, 0.7F);
      GFx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.2F, 1.0F);
      w.spawnParticle(Particle.EXPLOSION, at, 1, 0.0, 0.0, 0.0, 0.0);
      w.spawnParticle(Particle.FLAME, at, 40, 0.1, 0.1, 0.1, 0.18);
      w.spawnParticle(Particle.FIREWORK, at, 30, 0.1, 0.1, 0.1, 0.22);
      w.spawnParticle(Particle.LAVA, at, 4, 0.3, 0.3, 0.3, 0.0);
      if (p.isOnline()) {
         for (LivingEntity e : GFx.foes(p, at, 4.0)) {
            Damage.deal(p, e, damage);
            e.setFireTicks(Math.max(e.getFireTicks(), 60));
         }
      }
   }

   static void forget(Player p) {
      UUID id = p.getUniqueId();
      NO_FALL.remove(id);
      FUEL.remove(id);
      drop(id);
      CHANNEL.remove(id);
   }

   static void shutdown() {
      NO_FALL.clear();
      CABLES.clear();
      FUEL.clear();

      for (Gadgets.Anchor a : ANCHORS.values()) {
         a.gone = true;
         GFx.kill(a.d);
      }

      ANCHORS.clear();
      CHANNEL.clear();
   }

   private static final class Anchor {
      final Location loc;
      BlockDisplay d;
      final long expires;
      boolean gone;

      Anchor(Location loc, long expires) {
         this.loc = loc;
         this.expires = expires;
      }
   }

   private static final class Fuel {
      int charges;
      int max;
      boolean refuelling;

      Fuel(int max) {
         this.max = max;
         this.charges = max;
      }
   }
}
