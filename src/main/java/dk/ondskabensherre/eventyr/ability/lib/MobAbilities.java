package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.util.Damage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class MobAbilities implements Listener {
   private static final NamespacedKey ENRAGED = Keys.key("lib_enraged");
   private static final NamespacedKey BURROWED = Keys.key("lib_burrowed");
   private static final Map<Block, Long> WEBS = new HashMap<>();
   private static final Set<UUID> EXPLODED = new HashSet<>();
   private static Map<String, Double> bombs = Map.of();
   private static Content bombsFrom;

   static void register(AbilityModule m) {
      m.register("teleport_behind", MobAbilities::teleportBehind);
      m.register("web_trap", MobAbilities::webTrap);
      m.register("summon_minions", MobAbilities::summonMinions);
      m.register("explode_on_death", MobAbilities::explodeOnDeath);
      m.register("burrow", MobAbilities::burrow);
      m.register("enrage", MobAbilities::enrage);
      m.register("sonic_blast", MobAbilities::sonicBlast);
      m.register("life_drain", MobAbilities::lifeDrain);
      m.register("arrow_rain", MobAbilities::arrowRain);
      m.register("call_lightning", MobAbilities::callLightning);
   }

   static void shutdown() {
      for (Block b : new ArrayList<>(WEBS.keySet())) {
         unweb(b);
      }

      WEBS.clear();
      EXPLODED.clear();
   }

   private static long now() {
      return Bukkit.getCurrentTick();
   }

   private static void face(LivingEntity c, LivingEntity t) {
      if (c instanceof Mob m && t != null) {
         m.lookAt(t);
         m.getPathfinder().stopPathfinding();
      }
   }

   private static Location behind(LivingEntity t, double distance) {
      Vector back = t.getLocation().getDirection().setY(0);
      if (back.lengthSquared() < 1.0E-4) {
         back = new Vector(0, 0, 1);
      }

      back.normalize().multiply(-distance);

      for (double turn : new double[]{0.0, 50.0, -50.0, 100.0, -100.0}) {
         Location l = Fx.ground(t.getLocation().add(back.clone().rotateAroundY(Math.toRadians(turn))).add(0.0, 0.5, 0.0));
         Block feet = l.getBlock();
         if (!(Math.abs(l.getY() - t.getLocation().getY()) > 2.5)
            && feet.isPassable()
            && feet.getRelative(0, 1, 0).isPassable()
            && feet.getType() != Material.LAVA) {
            Vector look = t.getLocation().toVector().subtract(l.toVector());
            l.setDirection(look.lengthSquared() < 1.0E-4 ? t.getLocation().getDirection() : look);
            return l;
         }
      }

      return null;
   }

   private static boolean teleportBehind(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      double range = ctx.num("range", 16.0);
      LivingEntity t = Fx.focus(ctx, range);
      if (t == null || !t.getWorld().equals(c.getWorld()) || t.getLocation().distanceSquared(c.getLocation()) > range * range) {
         return false;
      } else if (behind(t, 1.8) == null) {
         return false;
      } else {
         int delay = c instanceof Player ? 0 : 8;
         Fx.sound(c.getLocation(), Sound.ENTITY_ENDERMAN_AMBIENT, 0.8F, 1.6F);
         Fx.loop(0L, 2L, i -> {
            if (c.isValid() && !c.isDead()) {
               Fx.ring(c.getLocation().add(0.0, 0.1 + i * 0.25, 0.0), c.getWidth() * 0.6 + 0.4, 10, l -> Fx.p(l, Particle.REVERSE_PORTAL, 1, 0.02, 0.0));
               if (i * 2 < delay) {
                  return true;
               } else {
                  Location dest = t.isValid() ? behind(t, 1.8) : null;
                  if (dest == null) {
                     return false;
                  } else {
                     MovementAbilities.teleportFx(c, dest);
                     if (c instanceof Mob m) {
                        m.setTarget(t);
                     }

                     Fx.p(Fx.center(t), Particle.SQUID_INK, 6, 0.3, 0.02);
                     return false;
                  }
               }
            } else {
               return false;
            }
         }, null);
         return true;
      }
   }

   private static boolean webTrap(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      double radius = Math.max(1.0, Math.min(5.0, ctx.num("radius", 2.0)));
      int seconds = (int)Math.max(1.0, ctx.num("seconds", 5.0));
      LivingEntity t = Fx.focus(ctx, 24.0);
      if (t == null && !(c instanceof Player)) {
         return false;
      } else {
         Location start = c.getEyeLocation().subtract(0.0, 0.3, 0.0);
         Vector dir = t != null ? Fx.center(t).toVector().subtract(start.toVector()).normalize() : Fx.dir(ctx);
         ItemDisplay glob = Fx.itemDisplay(start, new ItemStack(Material.COBWEB), 0.9F);
         glob.setBillboard(Billboard.CENTER);
         Fx.sound(start, Sound.ENTITY_SPIDER_AMBIENT, 1.0F, 0.7F);
         Fx.sound(start, Sound.ENTITY_LLAMA_SPIT, 1.0F, 0.6F);
         new Missile(c, start, dir)
            .speed(0.9)
            .range(26.0)
            .radius(0.6)
            .visual(glob)
            .trail(l -> Fx.p(l, Particle.WHITE_ASH, 2, 0.08, 0.0))
            .impact((at, hit, block) -> {
               Location center = Fx.ground(hit != null ? hit.getLocation() : at);
               spin(center, radius, seconds * 20);
               if (hit != null) {
                  Fx.effect(hit, PotionEffectType.SLOWNESS, 40, 2);
                  Damage.deal(c, hit, ctx.num("damage", 2.0));
               }
            })
            .launch();
         return true;
      }
   }

   private static void spin(Location center, double radius, int ticks) {
      World w = center.getWorld();
      List<Block> placed = new ArrayList<>();
      int r = (int)Math.ceil(radius);

      for (int dx = -r; dx <= r; dx++) {
         for (int dz = -r; dz <= r; dz++) {
            for (int dy = 0; dy <= 1; dy++) {
               double d = Math.sqrt(dx * dx + dz * dz + dy * dy * 2);
               if (!(d > radius + 0.3) && (!(d > 0.9) || !(Fx.rnd().nextDouble() > 0.6))) {
                  Block b = w.getBlockAt(center.getBlockX() + dx, center.getBlockY() + dy, center.getBlockZ() + dz);
                  if (b.getType().isAir() && !WEBS.containsKey(b) && placed.size() < 40) {
                     b.setType(Material.COBWEB, false);
                     WEBS.put(b, now() + ticks);
                     placed.add(b);
                  }
               }
            }
         }
      }

      Fx.p(center.clone().add(0.0, 0.6, 0.0), Particle.WHITE_ASH, 30, radius * 0.5, 0.02);
      Fx.block(center.clone().add(0.0, 0.3, 0.0), Material.COBWEB.createBlockData(), 20, radius * 0.5);
      Fx.sound(center, Sound.BLOCK_WOOL_PLACE, 1.0F, 0.7F);
      Fx.sound(center, Sound.ENTITY_SPIDER_STEP, 1.0F, 0.6F);
      if (!placed.isEmpty()) {
         Fx.loop(ticks, 1L, i -> false, () -> {
            for (Block bx : placed) {
               unweb(bx);
            }
         });
      }
   }

   private static void unweb(Block b) {
      if (WEBS.remove(b) != null) {
         if (b.getType() == Material.COBWEB) {
            b.setType(Material.AIR, false);
            if (Fx.rnd().nextInt(3) == 0) {
               b.getWorld().spawnParticle(Particle.WHITE_ASH, b.getLocation().add(0.5, 0.5, 0.5), 3, 0.3, 0.3, 0.3, 0.0);
            }
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onWebBreak(BlockBreakEvent e) {
      if (WEBS.remove(e.getBlock()) != null) {
         e.setDropItems(false);
      }
   }

   static int burnWebs(Location at, double radius) {
      if (WEBS.isEmpty()) {
         return 0;
      } else {
         int burnt = 0;
         double r2 = radius * radius;

         for (Block b : new ArrayList<>(WEBS.keySet())) {
            if (b.getWorld().equals(at.getWorld()) && !(b.getLocation().add(0.5, 0.5, 0.5).distanceSquared(at) > r2)) {
               WEBS.remove(b);
               if (b.getType() == Material.COBWEB) {
                  b.setType(Material.AIR, false);
                  Location c = b.getLocation().add(0.5, 0.5, 0.5);
                  if (burnt++ < 16) {
                     Fx.p(c, Particle.FLAME, 4, 0.3, 0.02);
                     Fx.p(c, Particle.SMOKE, 2, 0.25, 0.01);
                  }
               }
            }
         }

         if (burnt > 0) {
            Fx.sound(at, Sound.BLOCK_FIRE_AMBIENT, 1.0F, 1.4F);
            Fx.sound(at, Sound.ITEM_FIRECHARGE_USE, 0.6F, 1.6F);
         }

         return burnt;
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH
   )
   public void onWebIgnite(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND && e.getClickedBlock() != null && WEBS.containsKey(e.getClickedBlock())) {
         if (e.getAction() == Action.RIGHT_CLICK_BLOCK || e.getAction() == Action.LEFT_CLICK_BLOCK) {
            Material held = e.getPlayer().getInventory().getItemInMainHand().getType();
            boolean flame = held == Material.FLINT_AND_STEEL
               || held == Material.FIRE_CHARGE
               || held == Material.TORCH
               || held == Material.SOUL_TORCH
               || held == Material.LAVA_BUCKET
               || held == Material.BLAZE_ROD
               || e.getPlayer().getFireTicks() > 0;
            if (flame) {
               if (burnWebs(e.getClickedBlock().getLocation().add(0.5, 0.5, 0.5), 2.6) > 0) {
                  e.setCancelled(true);
                  if (held == Material.FLINT_AND_STEEL) {
                     e.getPlayer().getInventory().getItemInMainHand().damage(1, e.getPlayer());
                  }
               }
            }
         }
      }
   }

   private static boolean summonMinions(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      String mob = ctx.str("mob", null);
      if (mob != null && SupportAbilities.summonType(mob) != null) {
         int count = Math.max(1, Math.min(8, (int)ctx.num("count", 3.0)));
         int dur = Math.max(40, (int)ctx.num("duration", 900.0));
         String me = c.getUniqueId().toString();
         int alive = 0;

         for (Entity e : c.getNearbyEntities(40.0, 20.0, 40.0)) {
            PersistentDataContainer pdc = e.getPersistentDataContainer();
            if (e instanceof LivingEntity le
               && !le.isDead()
               && (me.equals(pdc.get(SupportAbilities.SUMMONER, PersistentDataType.STRING)) || me.equals(pdc.get(Fx.OWNER, PersistentDataType.STRING)))) {
               alive++;
            }
         }

         int n = Math.min(count, count * 2 - alive - SupportAbilities.pending(c));
         if (n <= 0) {
            return false;
         } else {
            LivingEntity target = ctx.target() != null ? ctx.target() : (c instanceof Mob m ? m.getTarget() : null);
            List<Location> spots = SupportAbilities.ringSpots(c, n, 2.8);
            face(c, target);
            Fx.sound(c.getLocation(), Sound.ENTITY_EVOKER_PREPARE_WOLOLO, 1.0F, 0.7F);
            SupportAbilities.reserve(c, n);
            SupportAbilities.summonCircle(spots, Color.fromRGB(9059024), 20, () -> {
               SupportAbilities.reserve(c, -n);
               if (c.isValid() && !c.isDead()) {
                  long until = Bukkit.getCurrentTick() + dur;

                  for (Location l : spots) {
                     BlockData ground = Fx.groundData(l);
                     LivingEntity s = SupportAbilities.spawn(l, mob, ex -> {
                        if (c instanceof Player px) {
                           ex.getPersistentDataContainer().set(Fx.OWNER, PersistentDataType.STRING, px.getUniqueId().toString());
                        } else {
                           ex.getPersistentDataContainer().set(SupportAbilities.SUMMONER, PersistentDataType.STRING, me);
                        }

                        if (ex instanceof Mob mx && target != null && target.isValid() && Fx.foe(c, target)) {
                           mx.setTarget(target);
                        }
                     });
                     if (s != null && (!ShadowArmy.isShadow(c) || MythicModule.shadowMinion(c, s))) {
                        Fx.temp(s);
                        SupportAbilities.guard(s, c, c instanceof Player p ? p : null, until);
                        Fx.block(l.clone().add(0.0, 0.2, 0.0), ground, 24, 0.5);
                        Fx.p(Fx.center(s), Particle.LARGE_SMOKE, 6, 0.3, 0.02);
                     }
                  }

                  Fx.sound(c.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1.0F, 0.8F);
                  Fx.sound(c.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 1.0F, 0.6F);
               }
            });
            return true;
         }
      } else {
         return false;
      }
   }

   private static boolean explodeOnDeath(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      if (!c.isDead() && c.getHealth() > 0.0) {
         return false;
      } else {
         boom(c, ctx.num("power", 2.0), ctx.num("damage", -1.0));
         return true;
      }
   }

   private static void boom(LivingEntity c, double power, double damage) {
      if (EXPLODED.add(c.getUniqueId())) {
         Fx.loop(40L, 1L, t -> false, () -> EXPLODED.remove(c.getUniqueId()));
         double radius = 1.5 + power * 1.5;
         double dmg = damage >= 0.0 ? damage : 4.0 + power * 5.0;
         Location at = Fx.center(c);
         Fx.sound(at, Sound.ENTITY_CREEPER_PRIMED, 1.0F, 1.2F);
         Fx.loop(0L, 2L, t -> {
            Fx.dust(at, Color.fromRGB(t % 2 == 0 ? 16777215 : 16734762), 1.2F + t * 0.25F, 6, 0.2 + t * 0.06);
            Fx.ringDust(at.clone().subtract(0.0, c.getHeight() / 2.0 - 0.1, 0.0), radius * (t + 1) / 6.0, Color.fromRGB(16734762), 0.8F);
            if (t < 5) {
               return true;
            } else {
               ProjectileAbilities.explode(c, at, null, dmg, radius, false);
               return false;
            }
         }, null);
      }
   }

   private static double bombPower(String mobId) {
      Content content = Eventyr.get().content();
      if (content != bombsFrom) {
         Map<String, Double> m = new HashMap<>();

         for (MobAbilities.MobDefLite d : content.parse("mobs", MobAbilities.MobDefLite.class)) {
            if (d.id != null && d.abilities != null) {
               for (MobAbilities.MobDefLite.Ab a : d.abilities) {
                  if ("explode_on_death".equals(a.id)) {
                     double p = 2.0;
                     if (a.params != null && a.params.get("power") instanceof Number num) {
                        p = num.doubleValue();
                     }

                     m.put(d.id, p);
                  }
               }
            }
         }

         bombs = m;
         bombsFrom = content;
      }

      return bombs.getOrDefault(mobId, -1.0);
   }

   @EventHandler(
      priority = EventPriority.MONITOR
   )
   public void onDeath(EntityDeathEvent e) {
      LivingEntity dead = e.getEntity();
      String id = dead.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
      if (id != null) {
         double power = bombPower(id);
         if (power >= 0.0) {
            boom(dead, power, -1.0);
         }
      }
   }

   private static boolean burrow(AbilityContext ctx) {
      if (ctx.caster() instanceof Mob c && !c.getPersistentDataContainer().has(BURROWED)) {
         LivingEntity t = Fx.focus(ctx, 32.0);
         if (t != null && c.isOnGround()) {
            Block under = c.getLocation().subtract(0.0, 0.2, 0.0).getBlock();
            if (!under.getType().isSolid()) {
               return false;
            } else {
               int travel = Math.max(10, (int)ctx.num("duration", 40.0));
               double dmg = ctx.num("damage", 6.0);
               double depth = c.getHeight() + 0.4;
               BlockData soil = under.getBlockData();
               int total = 6 + travel + 4;
               c.getPersistentDataContainer().set(BURROWED, PersistentDataType.BYTE, (byte)1);
               Freeze.hold(c, total + 10, true);
               c.setInvulnerable(true);
               Location surface = c.getLocation();
               Fx.sound(surface, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.0F, 0.6F);
               boolean[] up = new boolean[]{false};
               Fx.loop(0L, 1L, i -> {
                  if (c.isValid() && !c.isDead()) {
                     Location cur = c.getLocation();
                     if (i < 6) {
                        c.teleport(cur.clone().subtract(0.0, depth / 6.0, 0.0));
                        Fx.block(surface.clone().add(0.0, 0.1, 0.0), soil, 10, c.getWidth() * 0.5);
                        if (i == 5) {
                           c.setInvisible(true);
                        }

                        return true;
                     } else if (i < 6 + travel) {
                        Location goal = t.isValid() && t.getWorld().equals(c.getWorld()) ? t.getLocation() : cur;
                        Vector step = goal.toVector().subtract(cur.toVector()).setY(0);
                        if (step.lengthSquared() > 0.36) {
                           step.normalize().multiply(0.6);
                        }

                        Location next = cur.clone().add(step);
                        Location top = Fx.ground(next.clone().add(0.0, depth + 0.5, 0.0));
                        next.setY(top.getY() - depth);
                        c.teleport(next);
                        if (i % 2 == 0) {
                           Fx.block(top.clone().add(0.0, 0.1, 0.0), Fx.groundData(top), 6, 0.35);
                        }

                        if (i % 6 == 0) {
                           Fx.sound(top, Sound.BLOCK_GRAVEL_STEP, 1.0F, 0.6F);
                        }

                        if (i >= 6 + travel - 12 && i % 2 == 0) {
                           Fx.ringDust(top.clone().add(0.0, 0.1, 0.0), 1.6, Color.fromRGB(9071162), 1.1F);
                        }

                        return true;
                     } else {
                        Location topx = Fx.ground(cur.clone().add(0.0, depth + 0.5, 0.0));
                        surface(c, topx);
                        up[0] = true;
                        c.setVelocity(new Vector(0.0, 0.6, 0.0));
                        Passives.safeFall(c, 40);
                        Fx.block(topx.clone().add(0.0, 0.2, 0.0), Fx.groundData(topx), 40, 1.0);
                        Fx.p(topx.clone().add(0.0, 0.5, 0.0), Particle.EXPLOSION, 1, 0.0, 0.0);
                        Fx.sound(topx, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.2F, 0.5F);
                        Fx.sound(topx, Sound.ENTITY_RAVAGER_ATTACK, 1.0F, 0.8F);

                        for (LivingEntity v : Fx.near(c, topx, 2.6)) {
                           Damage.deal(c, v, dmg);
                           v.setVelocity(v.getVelocity().add(new Vector(0.0, 0.7, 0.0)));
                        }

                        c.setTarget(t.isValid() ? t : null);
                        return false;
                     }
                  } else {
                     return false;
                  }
               }, () -> {
                  if (!up[0] && c.isValid()) {
                     surface(c, Fx.ground(c.getLocation().add(0.0, depth + 0.5, 0.0)));
                  }
               });
               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static void surface(Mob c, Location top) {
      top.setYaw(c.getLocation().getYaw());
      c.teleport(top);
      c.setInvisible(false);
      c.setInvulnerable(false);
      c.getPersistentDataContainer().remove(BURROWED);
      Freeze.release(c);
   }

   @EventHandler
   public void onLoad(EntitiesLoadEvent e) {
      for (Entity en : e.getEntities()) {
         if (en instanceof Mob m && m.getPersistentDataContainer().has(BURROWED)) {
            surface(m, Fx.ground(m.getLocation().add(0.0, m.getHeight() + 0.9, 0.0)));
         }
      }
   }

   private static boolean enrage(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      if (c.getPersistentDataContainer().has(ENRAGED)) {
         return false;
      } else if (c.getHealth() / Fx.maxHealth(c) > ctx.num("below", 0.3)) {
         return false;
      } else {
         c.getPersistentDataContainer().set(ENRAGED, PersistentDataType.BYTE, (byte)1);
         int str = Math.max(0, (int)ctx.num("strength", 1.0));
         int spd = Math.max(0, (int)ctx.num("speed", 1.0));
         c.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, -1, str, false, false, false));
         c.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, -1, spd, false, false, false));
         Location at = Fx.center(c);
         Fx.sound(at, Sound.ENTITY_RAVAGER_ROAR, 1.3F, 0.8F);
         Fx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 1.0F, 0.8F);
         Fx.p(c.getEyeLocation().add(0.0, 0.4, 0.0), Particle.ANGRY_VILLAGER, 6, 0.4, 0.0);
         Fx.dust(at, Color.fromRGB(13637656), 2.0F, 30, c.getWidth() * 0.6);
         Fx.loop(0L, 1L, t -> {
            Fx.ringDust(c.getLocation().add(0.0, 0.2, 0.0), 0.8 + t * 0.7, Color.fromRGB(13637656), 1.3F);
            return t < 6;
         }, null);
         Fx.loop(20L, 20L, t -> {
            if (c.isValid() && !c.isDead()) {
               Fx.dust(c.getEyeLocation(), Color.fromRGB(13637656), 1.0F, 2, 0.25);
               return true;
            } else {
               return false;
            }
         }, null);
         return true;
      }
   }

   private static boolean sonicBlast(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      double dmg = ctx.num("damage", 10.0);
      double range = ctx.num("range", 20.0);
      LivingEntity t = Fx.focus(ctx, range);
      if (t == null && !(c instanceof Player)) {
         return false;
      } else {
         int charge = c instanceof Player ? 8 : 16;
         Fx.sound(c.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.5F, 1.0F);
         face(c, t);
         Fx.loop(0L, 1L, i -> {
            if (c.isValid() && !c.isDead()) {
               Location chest = c.getEyeLocation().subtract(0.0, 0.3, 0.0);
               Vector d = t != null && t.isValid() ? Fx.center(t).toVector().subtract(chest.toVector()).normalize() : c.getEyeLocation().getDirection();
               if (i < charge) {
                  if (c instanceof Mob m && t != null) {
                     m.lookAt(t);
                  }

                  if (i % 2 == 0) {
                     double r = 1.4 * (1.0 - (double)i / charge) + 0.2;
                     Location front = chest.clone().add(d.clone().multiply(0.8));
                     Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
                     if (side.lengthSquared() < 1.0E-4) {
                        side = new Vector(1, 0, 0);
                     }

                     side.normalize();
                     Vector upv = side.clone().crossProduct(d).normalize();

                     for (int k = 0; k < 10; k++) {
                        double a = (Math.PI * 2) * k / 10.0;
                        Location l = front.clone().add(side.clone().multiply(Math.cos(a) * r)).add(upv.clone().multiply(Math.sin(a) * r));
                        Fx.dust(l, Color.fromRGB(2744299), 1.0F, 1, 0.0);
                     }
                  }

                  return true;
               } else {
                  double len = Fx.clear(chest, d, range);

                  for (double s = 1.0; s <= len; s++) {
                     c.getWorld().spawnParticle(Particle.SONIC_BOOM, chest.clone().add(d.clone().multiply(s)), 1, 0.0, 0.0, 0.0, 0.0);
                  }

                  Fx.sound(chest, Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0F, 1.0F);

                  for (LivingEntity v : Fx.line(c, chest, d, len, 1.0)) {
                     Damage.deal(c, v, dmg, DamageType.SONIC_BOOM);
                     v.setVelocity(v.getVelocity().add(d.clone().multiply(1.2)).setY(0.45));
                     Fx.p(Fx.center(v), Particle.SCULK_SOUL, 4, 0.3, 0.03);
                  }

                  if (len < range - 0.5) {
                     Location end = chest.clone().add(d.clone().multiply(len));
                     Fx.dust(end, Color.fromRGB(2744299), 2.0F, 12, 0.5);
                     Fx.p(end, Particle.SCULK_SOUL, 6, 0.4, 0.05);
                     Fx.sound(end, Sound.BLOCK_SCULK_SHRIEKER_BREAK, 1.0F, 0.6F);
                  }

                  return false;
               }
            } else {
               return false;
            }
         }, null);
         return true;
      }
   }

   private static boolean lifeDrain(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      double dmg = ctx.num("damage", 4.0);
      double range = ctx.num("range", 10.0);
      LivingEntity t = Fx.focus(ctx, range);
      if (t != null && c.hasLineOfSight(t)) {
         Color blood = Color.fromRGB(10358314);
         Fx.sound(c.getLocation(), Sound.ENTITY_EVOKER_PREPARE_ATTACK, 1.0F, 0.6F);
         Fx.loop(
            0L,
            2L,
            i -> {
               if (c.isValid()
                  && !c.isDead()
                  && t.isValid()
                  && !t.isDead()
                  && t.getWorld().equals(c.getWorld())
                  && !(t.getLocation().distanceSquared(c.getLocation()) > range * range * 2.0)
                  && c.hasLineOfSight(t)) {
                  Location from = Fx.center(t);
                  Location to = c.getEyeLocation().subtract(0.0, 0.2, 0.0);
                  Vector seg = to.toVector().subtract(from.toVector());

                  for (int k = 0; k < 8; k++) {
                     double f = (k + i * 0.35) % 8.0 / 8.0;
                     Fx.dust(from.clone().add(seg.clone().multiply(f)), blood, 1.1F, 1, 0.02);
                  }

                  if (i % 5 == 4) {
                     Damage.deal(c, t, dmg / 3.0);
                     Fx.heal(c, dmg / 3.0);
                     Fx.p(Fx.center(t), Particle.DAMAGE_INDICATOR, 3, 0.25, 0.05);
                     Fx.p(to, Particle.HEART, 1, 0.2, 0.0);
                     Fx.sound(t.getLocation(), Sound.ENTITY_PHANTOM_BITE, 0.8F, 0.6F);
                  }

                  return i < 14;
               } else {
                  if (c.isValid()) {
                     Fx.sound(c.getLocation(), Sound.BLOCK_CHAIN_BREAK, 0.8F, 1.2F);
                  }

                  return false;
               }
            },
            null
         );
         return true;
      } else {
         return false;
      }
   }

   private static boolean arrowRain(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      double radius = Math.max(1.0, ctx.num("radius", 6.0));
      int arrows = Math.max(1, Math.min(60, (int)ctx.num("arrows", 20.0)));
      double dmg = ctx.num("damage", 4.0);
      Location center = Fx.ground(Fx.aim(ctx, 40.0));
      double height = Math.max(4.0, Fx.clear(center.clone().add(0.0, 0.5, 0.0), new Vector(0, 1, 0), 16.0) - 1.0);
      Color red = Color.fromRGB(14694954);
      Fx.sound(c.getLocation(), Sound.ENTITY_SKELETON_SHOOT, 1.2F, 0.5F);
      Fx.sound(center, Sound.ITEM_CROSSBOW_LOADING_END, 1.2F, 0.6F);
      int warn = 20;
      int volley = 16;
      int perTick = (int)Math.ceil((double)arrows / volley);
      int[] shot = new int[]{0};
      Fx.loop(0L, 1L, t -> {
         if (t < warn) {
            if (t % 4 == 0) {
               Fx.ringDust(center.clone().add(0.0, 0.15, 0.0), radius, red, 1.2F);
               Fx.ringDust(center.clone().add(0.0, 0.15, 0.0), radius * 0.4, red, 0.9F);
            }

            return true;
         } else {
            if (t == warn) {
               Fx.sound(center, Sound.ENTITY_ARROW_SHOOT, 1.5F, 0.6F);
            }

            int k = 0;

            while (k < perTick && shot[0] < arrows) {
               double a = Fx.rnd().nextDouble() * Math.PI * 2.0;
               double r = Math.sqrt(Fx.rnd().nextDouble()) * radius;
               Location from = center.clone().add(Math.cos(a) * r, height, Math.sin(a) * r);
               Vector v = new Vector(Fx.rnd().nextGaussian() * 0.04, -2.2, Fx.rnd().nextGaussian() * 0.04);
               ProjectileAbilities.shootArrow(c, from, v, dmg);
               k++;
               shot[0]++;
            }

            return shot[0] < arrows && c.isValid();
         }
      }, null);
      return true;
   }

   private static boolean callLightning(AbilityContext ctx) {
      LivingEntity c = ctx.caster();
      int count = Math.max(1, Math.min(10, (int)ctx.num("count", 3.0)));
      double dmg = ctx.num("damage", 8.0);
      double radius = ctx.num("radius", 2.5);
      LivingEntity focus = Fx.focus(ctx, 32.0);
      Location center = focus != null ? focus.getLocation() : Fx.ground(Fx.aim(ctx, 32.0));
      if (focus == null && !(c instanceof Player)) {
         return false;
      } else {
         List<LivingEntity> foes = Fx.near(c, center, 10.0);

         for (int i = 0; i < count; i++) {
            int n = i;
            Fx.later(i * 8L, () -> {
               if (c.isValid() && center.getWorld().equals(c.getWorld())) {
                  Location spot;
                  if (n == 0 && focus != null && focus.isValid()) {
                     spot = focus.getLocation();
                  } else if (n < foes.size() + 1 && n > 0 && foes.get(n - 1).isValid()) {
                     spot = foes.get(n - 1).getLocation();
                  } else {
                     spot = center.clone().add(Fx.rnd().nextGaussian() * 3.0, 0.0, Fx.rnd().nextGaussian() * 3.0);
                  }

                  strike(c, Fx.ground(spot), dmg, radius);
               }
            });
         }

         return true;
      }
   }

   private static void strike(LivingEntity c, Location at, double dmg, double radius) {
      Color white = Color.fromRGB(14543871);
      Fx.sound(at, Sound.BLOCK_BEACON_POWER_SELECT, 0.8F, 2.0F);
      Fx.loop(0L, 2L, t -> {
         Fx.ringDust(at.clone().add(0.0, 0.1, 0.0), radius * (1.0 - t / 8.0) + 0.3, white, 1.1F);
         Fx.p(at.clone().add(0.0, 0.3 + t * 0.6, 0.0), Particle.ELECTRIC_SPARK, 3, 0.15, 0.02);
         if (t < 7) {
            return true;
         } else {
            at.getWorld().strikeLightningEffect(at);
            Fx.p(at.clone().add(0.0, 0.5, 0.0), Particle.ELECTRIC_SPARK, 30, radius * 0.4, 0.2);
            Fx.block(at.clone().add(0.0, 0.1, 0.0), Fx.groundData(at), 16, 0.6);

            for (LivingEntity v : Fx.near(c, at, radius)) {
               Damage.deal(c, v, dmg, DamageType.LIGHTNING_BOLT);
               Damage.knock(v, at, 0.4, 0.3);
            }

            return false;
         }
      }, null);
   }

   static final class MobDefLite {
      String id;
      List<MobAbilities.MobDefLite.Ab> abilities;

      static final class Ab {
         String id;
         Map<String, Object> params;
      }
   }
}
