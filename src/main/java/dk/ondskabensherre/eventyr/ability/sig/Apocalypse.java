package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.end.HydraModule;
import dk.ondskabensherre.eventyr.mythic.Cine;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.mythic.WatcherModule;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

final class Apocalypse {
   static final int CAP = 536870911;
   private static final NamespacedKey STACKS = Keys.key("apocalypse_stacks");
   private static final NamespacedKey SPEED = Keys.key("apocalypse_speed");
   private static final NamespacedKey FRENZY_SPEED = Keys.key("apocalypse_frenzy_speed");
   private static final NamespacedKey READY = Keys.key("apocalypse_frenzy_ready");
   private static final Map<UUID, Apocalypse.Frenzy> active = new HashMap<>();
   private static final Map<Apocalypse.Counter, Apocalypse.Hits> hits = new HashMap<>();

   static void register(AbilityModule module) {
      module.registerSignature("reckoning", Apocalypse::use);
      TwoFx.loop(10L, 10L, age -> {
         for (Player p : Bukkit.getOnlinePlayers()) {
            Apocalypse.Frenzy f = active.get(p.getUniqueId());
            if (f != null && (TwoFx.now() >= f.until || p.isDead() || p.getWorld() != f.world || !TwoFx.wields(p, "reckoning"))) {
               quit(p);
            }

            speed(p);
            if (TwoFx.wields(p, "reckoning")) {
               int n = stacks(p);
               f = active.get(p.getUniqueId());
               long cd = Math.max(0L, p.getPersistentDataContainer().getOrDefault(READY, PersistentDataType.LONG, 0L) - System.currentTimeMillis());
               TwoFx.bar(p, "Reckoning " + n, 13704991);
               if (f != null) {
                  TwoFx.ringDust(p.getLocation().add(0.0, 0.2, 0.0), 1.1, Color.fromRGB(10357515), 1.1F);
                  TwoFx.p(p.getLocation().add(0.0, 1.0, 0.0), Particle.CRIMSON_SPORE, 5, 0.5, 0.02);
               }
            }
         }

         hits.entrySet().removeIf(e -> e.getValue().until < TwoFx.now());
         return true;
      }, null);
      TwoFx.onShutdown(() -> {
         for (Player p : Bukkit.getOnlinePlayers()) {
            quit(p);
         }

         active.clear();
         hits.clear();
      });
   }

   static int stacks(Player p) {
      int saved = p.getPersistentDataContainer().getOrDefault(STACKS, PersistentDataType.INTEGER, 0);
      int n = Math.clamp((long)saved, 0, 536870911);
      if (saved != n) {
         setStacks(p, n);
      }

      return n;
   }

   private static void setStacks(Player p, int n) {
      p.getPersistentDataContainer().set(STACKS, PersistentDataType.INTEGER, Math.clamp((long)n, 0, 536870911));
   }

   private static void speed(Player p) {
      AttributeInstance a = p.getAttribute(Attribute.ATTACK_SPEED);
      if (a != null) {
         a.removeModifier(SPEED);
         a.removeModifier(FRENZY_SPEED);
         if (!p.isDead() && TwoFx.wields(p, "reckoning")) {
            int n = stacks(p);
            if (n > 0) {
               a.addTransientModifier(new AttributeModifier(SPEED, n * 0.01, Operation.ADD_NUMBER));
            }

            if (active.containsKey(p.getUniqueId())) {
               a.addTransientModifier(new AttributeModifier(FRENZY_SPEED, 0.25, Operation.ADD_SCALAR));
            }
         }
      }
   }

   static boolean use(AbilityContext ctx) {
      Player p = ctx.player();
      if (p != null && TwoFx.wields(p, "reckoning") && !p.isDead()) {
         if (!active.containsKey(p.getUniqueId())
            && p.getPersistentDataContainer().getOrDefault(READY, PersistentDataType.LONG, 0L) <= System.currentTimeMillis()) {
            int n = stacks(p);
            if (n < 10) {
               TwoFx.bar(p, "Frenzy needs 10 stacks (" + n + "/10)", 13704991);
               return false;
            } else {
               setStacks(p, n - 10);
               p.getPersistentDataContainer().set(READY, PersistentDataType.LONG, System.currentTimeMillis() + 30000L);
               active.put(p.getUniqueId(), new Apocalypse.Frenzy(TwoFx.now() + 160L, p.getWorld(), new Cine.Cast(p, false), new HashSet<>()));
               speed(p);
               TwoFx.sound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1.4F, 0.6F);
               TwoFx.title(p, "", 0, "RECKONING FRENZY", 13704991, 0, 25, 10);
               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   static void hit(Player p, LivingEntity victim, EntityDamageByEntityEvent event) {
      event.setDamage(event.getDamage() + stacks(p) * 0.1);
      PersistentDataContainer bpdc = victim.getPersistentDataContainer();
      boolean world = bpdc.has(WorldBossModule.BOSS_KEY);
      boolean boss = world
         || bpdc.has(BossModule.BOSS)
         || bpdc.has(HydraModule.PART)
         || WatcherModule.isProxy(victim)
         || victim.getScoreboardTags().contains("eventyr_watcher")
         || victim.getScoreboardTags().contains("eventyr_boss");   // 2026-11-06: Pantheon gods (ThorFight.proxy) were missed
      if (boss) {
         event.setDamage(event.getDamage() * (world ? 0.5 : 0.25));
      }

      Apocalypse.Counter key = new Apocalypse.Counter(p.getUniqueId(), victim.getUniqueId());
      Apocalypse.Hits previous = hits.get(key);
      int count = previous != null && previous.until >= TwoFx.now() ? previous.count + 1 : 1;
      hits.put(key, new Apocalypse.Hits(count % 5, TwoFx.now() + 200L));
      Apocalypse.Frenzy f = active.get(p.getUniqueId());
      if (f != null && (TwoFx.now() >= f.until || p.getWorld() != f.world)) {
         quit(p);
         f = null;
      }

      if (f != null) {
         if (victim instanceof Player && !f.struckPlayers.contains(victim.getUniqueId())) {
            event.setCancelled(true);
         }

         strike(p, f.cast, victim, 440.0);
         if (victim instanceof Player) {
            f.struckPlayers.add(victim.getUniqueId());
         }

         for (LivingEntity target : Targets.cone(p, 5.0, 110.0)) {
            if (!target.equals(victim)) {
               strike(p, f.cast, target, 90.0);
               if (target instanceof Player) {
                  f.struckPlayers.add(target.getUniqueId());
               }
            }
         }

         for (int i = 0; i <= 16; i++) {
            double angle = Math.toRadians(p.getLocation().getYaw() - 60.0F + i * 7.5);
            TwoFx.dust(p.getLocation().add(-Math.sin(angle) * 3.0, 1.0, Math.cos(angle) * 3.0), Color.fromRGB(10357515), 1.1F, 1, 0.0);
         }

         TwoFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9F, 0.6F);
      }

      if (count % 5 == 0 && victim.getHealth() < TwoFx.maxHealth(victim) * 0.25) {
         if (f == null && victim instanceof Player) {
            event.setCancelled(true);
         }

         strike(p, f == null ? new Cine.Cast(p, false) : f.cast, victim, 120.0);
         TwoFx.p(TwoFx.center(victim), Particle.CRIT, 18, 0.5, 0.2);
         TwoFx.sound(victim.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7F, 0.6F);
      }
   }

   private static void strike(Player p, Cine.Cast cast, LivingEntity victim, double amount) {
      cast.hit(victim, amount * (victim.getPersistentDataContainer().has(WorldBossModule.BOSS_KEY) ? 0.5 : 1.0));
   }

   static void lifesteal(EntityDamageByEntityEvent event) {
      Entity target = event.getEntity();
      if (!target.getPersistentDataContainer().has(BossModule.BOSS)
         && !target.getPersistentDataContainer().has(WorldBossModule.BOSS_KEY)
         && !HydraModule.isPart(target)
         && !WatcherModule.isProxy(target)
         && !target.getScoreboardTags().contains("eventyr_boss")) {   // 2026-11-06: no lifesteal off Pantheon gods
         Player p = TwoFx.melee(event);
         if (p == null && "apocalypse".equals(Cine.damageItem()) && event.getDamager() instanceof Player owner) {
            p = owner;
         }

         if (p != null) {
            leech(p, event.getFinalDamage());
         }
      }
   }

   static void virtualHit(Player p, double amount) {
      if (!Damage.isAbilityDamage() || "apocalypse".equals(Cine.damageItem())) {
         leech(p, amount);
      }
   }

   private static void leech(Player p, double amount) {
      if (p != null && Double.isFinite(amount) && !(amount <= 0.0) && !p.isDead() && TwoFx.wields(p, "reckoning")) {
         Apocalypse.Frenzy f = active.get(p.getUniqueId());
         if (f != null && f.until > TwoFx.now() && f.world == p.getWorld()) {
            p.setHealth(Math.min(TwoFx.maxHealth(p), p.getHealth() + amount * 0.15));
         }
      }
   }

   static void kill(EntityDeathEvent event) {
      if (!ShadowArmy.noRewards(event.getEntity())) {
         Player p = event.getEntity().getKiller();
         if (p != null && !event.getEntity().equals(p) && TwoFx.wields(p, "reckoning")) {
            int old = stacks(p);
            int n = Math.min(536870911, old + 1);
            setStacks(p, n);
            speed(p);
            TwoFx.trail(TwoFx.center(event.getEntity()), TwoFx.center(p), Color.fromRGB(10357515), 10);
            if (n > old && n % 25 == 0) {
               TwoFx.title(p, "", 0, "RECKONING " + n, 13704991, 0, 25, 10);
               TwoFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.3F, 0.6F);
               TwoFx.ringDust(p.getLocation().add(0.0, 0.2, 0.0), 4.0, Color.fromRGB(10357515), 1.5F);
            }
         }
      }
   }

   static void death(Player p) {
      quit(p);
      hits.keySet().removeIf(k -> k.owner.equals(p.getUniqueId()) || k.target.equals(p.getUniqueId()));
      if (!PracticeRules.inside(p)) {
         setStacks(p, stacks(p) / 2);
      }
   }

   static void quit(Player p) {
      active.remove(p.getUniqueId());
      AttributeInstance a = p.getAttribute(Attribute.ATTACK_SPEED);
      if (a != null) {
         a.removeModifier(SPEED);
         a.removeModifier(FRENZY_SPEED);
      }
   }

   private record Counter(UUID owner, UUID target) {
   }

   private record Frenzy(long until, World world, Cine.Cast cast, Set<UUID> struckPlayers) {
   }

   private record Hits(int count, long until) {
   }
}
