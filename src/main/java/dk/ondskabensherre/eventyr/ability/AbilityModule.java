package dk.ondskabensherre.eventyr.ability;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.lib.LibraryAbilities;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mole.MoleModule;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.TitlePart;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class AbilityModule implements Module, Listener {
   private static final EquipmentSlot[] EQUIPMENT_SLOTS = EquipmentSlot.values();
   private final Map<String, AbilityHandler> library = new HashMap<>();
   private final Map<String, AbilityHandler> signatures = new HashMap<>();
   private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
   private final Set<String> warned = new HashSet<>();
   private final List<Consumer<AbilityContext>> useListeners = new ArrayList<>();
   private BukkitTask passiveTask;
   public static ToDoubleFunction<LivingEntity> COOLDOWN_FACTOR;
   public static ToDoubleFunction<LivingEntity> ECHO_CHANCE;
   private static final Map<UUID, long[]> SNEAKS = new HashMap<>();
   private final Map<String, ItemStack> projectileWeapons = new HashMap<>();

   public static AbilityModule get() {
      return Eventyr.get().module(AbilityModule.class);
   }

   @Override
   public void enable() {
      this.passiveTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.AbilityModule").runTaskTimer(Eventyr.get(), this::passiveTick, 20L, 10L);
   }

   @Override
   public void disable() {
      if (this.passiveTask != null) {
         this.passiveTask.cancel();
      }
   }

   public void register(String abilityId, AbilityHandler handler) {
      this.library.put(abilityId, handler);
   }

   public void registerSignature(String signatureId, AbilityHandler handler) {
      this.signatures.put(signatureId, handler);
   }

   public boolean hasHandler(AbilityRef ref) {
      return ref.isSignature() ? this.signatures.containsKey(ref.signatureId()) : this.library.containsKey(ref.id);
   }

   public void onUse(Consumer<AbilityContext> listener) {
      this.useListeners.add(listener);
   }

   public Set<String> registeredLibrary() {
      return this.library.keySet();
   }

   public Set<String> registeredSignatures() {
      return this.signatures.keySet();
   }

   public long cooldownLeft(LivingEntity caster, String key) {
      Map<String, Long> m = this.cooldowns.get(caster.getUniqueId());
      if (m == null) {
         return 0L;
      } else {
         Long until = m.get(key);
         return until == null ? 0L : Math.max(0L, until - this.tick());
      }
   }

   public void setCooldown(LivingEntity caster, String key, int ticks) {
      if (ticks > 0) {
         ToDoubleFunction<LivingEntity> f = COOLDOWN_FACTOR;
         if (f != null) {
            ticks = (int)Math.max(1L, Math.round(ticks * f.applyAsDouble(caster)));
         }

         this.cooldowns.computeIfAbsent(caster.getUniqueId(), u -> new HashMap<>()).put(key, this.tick() + ticks);
      }
   }

   public void resetCooldowns(LivingEntity caster) {
      this.cooldowns.remove(caster.getUniqueId());
   }

   public long tick() {
      return Bukkit.getCurrentTick();
   }

   public boolean fire(
      LivingEntity caster, AbilityRef ref, String trigger, ItemStack item, ItemDef def, LivingEntity target, Event event, Projectile projectile
   ) {
      if (MythicControl.disabled(caster)) {
         return false;
      } else {
         if (def != null && def.isMythic() && Eventyr.get().content().mythics.containsKey(def.id)) {
            if (!(caster instanceof Player player)) {
               return false;
            }

            boolean valid = MythicModule.canUseHeld(player, item);
            if (!valid
               && projectile != null
               && "on_hit".equals(trigger)
               && def.id.equals(projectile.getPersistentDataContainer().get(Keys.PROJECTILE_WEAPON, PersistentDataType.STRING))) {
               valid = MythicModule.canUseProjectile(player, def.id);
            }

            if (!valid) {
               return false;
            }
         }

         AbilityRef effective = ref;
         AbilityHandler h;
         if (ref.isSignature()) {
            h = this.signatures.get(ref.signatureId());
            SignatureDef s = Eventyr.get().content().signatures.get(ref.signatureId());
            if (s != null) {
               effective = ref.withParams(s.params);
            }
         } else {
            h = this.library.get(ref.id);
         }

         if (h == null) {
            if (this.warned.add(ref.id)) {
               Eventyr.get().getLogger().warning("Ability not implemented yet: " + ref.id);
            }

            return false;
         } else {
            String key = (def != null ? def.id : "_") + ":" + ref.id;
            long left = this.cooldownLeft(caster, key);
            if (left > 0L) {
               if (caster instanceof Player p && isActive(trigger)) {
                  p.sendTitlePart(TitlePart.TIMES, Times.times(Duration.ZERO, Duration.ofMillis(700L), Duration.ofMillis(200L)));
                  p.sendTitlePart(TitlePart.TITLE, Component.empty());
                  p.sendTitlePart(
                     TitlePart.SUBTITLE,
                     Component.text("⏳ " + this.name(ref) + " · " + String.format(Locale.ROOT, "%.1f", left / 20.0) + "s", TextColor.color(16751226))
                  );
               }

               return false;
            } else {
               double chance = effective.num("chance", 1.0);
               if (chance < 1.0 && ThreadLocalRandom.current().nextDouble() >= chance) {
                  return false;
               } else {
                  AbilityContext ctx = new AbilityContext(caster, effective, trigger, item, def, target, event, projectile);

                  boolean ran;
                  try {
                     ran = LibraryAbilities.runScoped(h, ctx);
                  } catch (Throwable var23) {
                     Eventyr.get().getLogger().log(Level.WARNING, "Ability " + ref.id + " threw", var23);
                     return false;
                  }

                  if (!ran) {
                     return false;
                  } else {
                     ToDoubleFunction<LivingEntity> echo = ECHO_CHANCE;
                     if (echo == null || ThreadLocalRandom.current().nextDouble() >= echo.applyAsDouble(caster)) {
                        this.setCooldown(caster, key, ref.cooldown);
                     }

                     for (Consumer<AbilityContext> l : this.useListeners) {
                        try {
                           l.accept(ctx);
                        } catch (Throwable var22) {
                           Eventyr.get().getLogger().log(Level.WARNING, "Ability listener threw", var22);
                        }
                     }

                     return true;
                  }
               }
            }
         }
      }
   }

   public boolean fireItem(LivingEntity caster, ItemStack item, String trigger, LivingEntity target, Event event, Projectile projectile) {
      ItemDef def = ItemModule.defOf(item);
      if (def == null) {
         return false;
      } else {
         boolean any = false;

         for (AbilityRef a : def.abilities) {
            if (trigger.equals(a.trigger)) {
               any |= this.fire(caster, a, trigger, item, def, target, event, projectile);
            }
         }

         return any;
      }
   }

   public static boolean isActive(String trigger) {
      return switch (trigger) {
         case "sneak_left_click", "right_click", "sneak_right_click", "swap_hand", "on_shoot", "on_sneak" -> true;
         default -> false;
      };
   }

   public static boolean has(ItemDef def, String trigger) {
      if (def == null) {
         return false;
      } else {
         for (AbilityRef a : def.abilities) {
            if (trigger.equals(a.trigger)) {
               return true;
            }
         }

         return false;
      }
   }

   private String name(AbilityRef ref) {
      if (ref.isSignature()) {
         SignatureDef s = Eventyr.get().content().signatures.get(ref.signatureId());
         if (s != null) {
            return s.name;
         }
      }

      return ItemModule.cap(ref.id.replace('_', ' '));
   }

   public static List<ItemStack> equipped(LivingEntity e) {
      return equipped(e, true);
   }

   public static List<ItemStack> equipped(LivingEntity e, boolean mainHand) {
      List<ItemStack> out = new ArrayList<>(6);
      EntityEquipment eq = e.getEquipment();
      if (eq == null) {
         return out;
      } else {
         for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
            if (slot != EquipmentSlot.BODY && slot != EquipmentSlot.SADDLE && (mainHand || slot != EquipmentSlot.HAND)) {
               ItemStack s;
               try {
                  s = eq.getItem(slot);
               } catch (IllegalArgumentException var10) {
                  continue;
               }

               if (ItemModule.isCustom(s)) {
                  out.add(s);
               }
            }
         }

         ArtifactModule.appendWorn(e, out);
         return out;
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH
   )
   public void onInteract(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND) {
         if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Player p = e.getPlayer();
            if (!Input.skip(p)) {
               ItemStack item = p.getInventory().getItemInMainHand();
               ItemDef def = ItemModule.defOf(item);
               if (def != null && !def.type.equals("bow") && !def.type.equals("crossbow")) {
                  if (!p.isSneaking() || !def.isMythic() || has(def, "sneak_right_click")) {
                     String trigger = p.isSneaking() && has(def, "sneak_right_click") ? "sneak_right_click" : "right_click";
                     if (has(def, trigger) && !Input.blockFirst(e)) {
                        Input.claim(p);
                        this.fireItem(p, item, trigger, null, e, null);
                        e.setUseItemInHand(Result.DENY);
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onSwap(PlayerSwapHandItemsEvent e) {
      Player p = e.getPlayer();
      ItemStack item = p.getInventory().getItemInMainHand();
      ItemDef def = ItemModule.defOf(item);
      if (def == null || !def.isMythic() || !p.isSneaking()) {
         if (has(def, "swap_hand")) {
            e.setCancelled(true);
            this.fireItem(p, item, "swap_hand", null, e, null);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR
   )
   public void onDrop(PlayerDropItemEvent e) {
      Input.claim(e.getPlayer());
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSneak(PlayerToggleSneakEvent e) {
      if (e.isSneaking()) {
         boolean dbl = doubleSneak(e.getPlayer());

         for (ItemStack s : equipped(e.getPlayer())) {
            ItemDef def = ItemModule.defOf(s);
            if (def == null || !def.isArmor() || dbl) {
               this.fireItem(e.getPlayer(), s, "on_sneak", null, e, null);
            }
         }
      }
   }

   public static boolean doubleSneak(Player p) {
      long now = Bukkit.getCurrentTick();
      long[] t = SNEAKS.computeIfAbsent(p.getUniqueId(), k -> new long[]{-1000L, -1000L});
      if (t[1] != now) {
         t[0] = t[1];
         t[1] = now;
      }

      return now - t[0] <= 8L;
   }

   @EventHandler(
      ignoreCancelled = true,
      priority = EventPriority.HIGH
   )
   public void onBreak(BlockBreakEvent e) {
      if (!MoleModule.drilling()) {
         ItemStack s = e.getPlayer().getInventory().getItemInMainHand();
         this.fireItem(e.getPlayer(), s, "on_break", null, e, null);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onShoot(EntityShootBowEvent e) {
      ItemStack bow = e.getBow();
      ItemDef def = ItemModule.defOf(bow);
      if (def != null) {
         if (!def.isMythic() || e.getEntity() instanceof Player player && MythicModule.canUse(player, bow)) {
            if (e.getProjectile() instanceof Projectile proj) {
               this.tagProjectile(proj, def, e.getForce());
               this.fireItem(e.getEntity(), bow, "on_shoot", null, e, proj);
            }
         } else {
            e.setCancelled(true);
         }
      }
   }

   public void tagProjectile(Projectile proj, ItemDef def, float force) {
      proj.getPersistentDataContainer().set(Keys.PROJECTILE_WEAPON, PersistentDataType.STRING, def.id);
      double dmg = def.stat("projectile_damage", 0.0) * Math.max(0.2, (double)Math.min(1.0F, force));
      if (dmg > 0.0) {
         proj.getPersistentDataContainer().set(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE, dmg);
      }

      if (proj instanceof AbstractArrow arrow && dmg > 0.0) {
         arrow.setDamage(Math.max(0.5, dmg / 3.0));
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onLaunch(ProjectileLaunchEvent e) {
      if (e.getEntity() instanceof Trident t) {
         ItemDef def = ItemModule.defOf(t.getItemStack());
         if (def != null) {
            if (def.isMythic() && (!(t.getShooter() instanceof Player player) || !MythicModule.canUse(player, t.getItemStack()))) {
               e.setCancelled(true);
               return;
            }

            this.tagProjectile(t, def, 1.0F);
            t.getWorld().spawnParticle(Particle.SPLASH, t.getLocation(), 12, 0.2, 0.2, 0.2, 0.1);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true,
      priority = EventPriority.HIGH
   )
   public void onDamage(EntityDamageByEntityEvent e) {
      if (!Damage.isAbilityDamage() && e.getEntity() instanceof LivingEntity victim) {
         Entity var14 = e.getDamager();
         LivingEntity attacker = null;
         ItemStack weapon = null;
         Projectile proj = null;
         if (var14 instanceof Projectile p && p.getShooter() instanceof LivingEntity shooter) {
            proj = p;
            attacker = shooter;
            String wid = p.getPersistentDataContainer().get(Keys.PROJECTILE_WEAPON, PersistentDataType.STRING);
            ItemDef shot = wid == null ? null : Eventyr.get().content().items.get(wid);
            if (shot != null
               && shot.isMythic()
               && (
                  !(shooter instanceof Player player)
                     || !MythicModule.canUseProjectile(player, wid)
                        && (!(p instanceof Trident trident) || !MythicModule.canUse(player, trident.getItemStack()))
               )) {
               e.setCancelled(true);
               return;
            }

            Double pd = p.getPersistentDataContainer().get(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE);
            if (pd != null) {
               e.setDamage(pd);
            }

            if (wid != null) {
               weapon = this.projectileWeapon(wid);
            }
         } else if (var14 instanceof LivingEntity le) {
            attacker = le;
            if (le.getEquipment() != null) {
               weapon = le.getEquipment().getItemInMainHand();
            }
         }

         if (attacker != null) {
            if (weapon != null && ItemModule.isCustom(weapon)) {
               this.fireItem(attacker, weapon, "on_hit", victim, e, proj);
            }

            for (ItemStack s : equipped(attacker, proj != null && weapon == null)) {
               this.fireItem(attacker, s, "on_hit", victim, e, proj);
            }
         }

         for (ItemStack s : equipped(victim)) {
            this.fireItem(victim, s, "on_hurt", attacker, e, proj);
         }
      }
   }

   private ItemStack projectileWeapon(String id) {
      String key = id + "@" + Eventyr.get().content().version;
      ItemStack s = this.projectileWeapons.get(key);
      if (s == null) {
         if (this.projectileWeapons.size() > 512) {
            this.projectileWeapons.clear();
         }

         s = ItemModule.get().template(id, 1);
         if (s == null) {
            return null;
         }

         this.projectileWeapons.put(key, s);
      }

      return s.clone();
   }

   @EventHandler(
      ignoreCancelled = true,
      priority = EventPriority.HIGH
   )
   public void onOtherDamage(EntityDamageEvent e) {
      if (!(e instanceof EntityDamageByEntityEvent) && !Damage.isAbilityDamage()) {
         if (e.getEntity() instanceof Player p) {
            for (ItemStack s : equipped(p)) {
               this.fireItem(p, s, "on_hurt", null, e, null);
            }
         }
      }
   }

   @EventHandler
   public void onDeath(EntityDeathEvent e) {
      if (!PracticeRules.inside(e.getEntity())) {
         LivingEntity dead = e.getEntity();
         Player killer = dead.getKiller();
         if (killer != null) {
            ItemStack hand = killer.getInventory().getItemInMainHand();
            this.fireItem(killer, hand, "on_kill", dead, e, null);

            for (ItemStack s : equipped(killer, false)) {
               this.fireItem(killer, s, "on_kill", dead, e, null);
            }
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      this.cooldowns.remove(e.getPlayer().getUniqueId());
   }

   private void passiveTick() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         for (ItemStack s : equipped(p)) {
            this.fireItem(p, s, "passive", null, null, null);
         }
      }
   }
}
