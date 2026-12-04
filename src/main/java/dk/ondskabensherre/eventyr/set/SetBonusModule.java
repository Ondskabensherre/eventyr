package dk.ondskabensherre.eventyr.set;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Particle.DustOptions;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

public final class SetBonusModule implements Module, Listener {
   private static final TextColor GOLD = TextColor.color(16763210);
   private static final TextColor GREY = TextColor.color(10132122);
   private static final Map<String, SetBonusModule.Stat> STATS = new LinkedHashMap<>();
   private final Map<UUID, String> active = new HashMap<>();
   private final Set<UUID> pending = new HashSet<>();
   private final Map<UUID, String> hinted = new HashMap<>();
   private BukkitTask task;
   private boolean enabled;

   public static SetBonusModule get() {
      return Eventyr.get().module(SetBonusModule.class);
   }

   @Override
   public void enable() {
      this.enabled = true;
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.set.SetBonusModule").runTaskTimer(Eventyr.get(), this::tick, 10L, 10L);
      CommandHub.register(Commands.literal("setbonus").executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.describe(p);
            return 1;
         } else {
            ctx.getSource().getSender().sendMessage(Component.text("Only players wear armor.", GREY));
            return 0;
         }
      }), "Shows your armor set bonus and which set pieces you wear");
   }

   private void describe(Player p) {
      SetDef on = this.activeSet(p);
      p.sendMessage(Component.text("Armor sets", GOLD));
      if (on != null) {
         p.sendMessage(Component.text(" Active: ", GREY).append(Component.text(on.name, GOLD)));
         if (on.bonus_text != null) {
            p.sendMessage(Component.text("  " + on.bonus_text, TextColor.color(15261896)));
         }
      }

      Map<String, Integer> worn = wornCounts(p);
      if (worn.isEmpty()) {
         p.sendMessage(Component.text(" You are not wearing any set pieces.", GREY));
      } else {
         Set<String> ids = new HashSet<>();

         for (ItemStack s : armor(p)) {
            ItemDef d = ItemModule.defOf(s);
            if (d != null) {
               ids.add(d.id);
            }
         }

         for (Entry<String, Integer> en : worn.entrySet()) {
            SetDef sx = Eventyr.get().content().sets.get(en.getKey());
            if (sx != null && sx != on) {
               p.sendMessage(Component.text(" " + sx.name + " " + en.getValue() + "/" + sx.pieces.size(), GREY));

               for (String piece : sx.pieces) {
                  ItemDef d = Eventyr.get().content().items.get(piece);
                  boolean has = ids.contains(piece);
                  p.sendMessage(
                     Component.text("  " + (has ? "✔ " : "✘ ") + (d != null ? d.name : piece), has ? TextColor.color(8378495) : TextColor.color(9079434))
                  );
               }

               if (sx.bonus_text != null) {
                  p.sendMessage(Component.text("  Bonus: " + sx.bonus_text, TextColor.color(12103840)));
               }
            }
         }
      }
   }

   private static ItemStack[] armor(Player p) {
      EntityEquipment eq = p.getEquipment();
      return new ItemStack[]{eq.getHelmet(), eq.getChestplate(), eq.getLeggings(), eq.getBoots()};
   }

   private static Map<String, Integer> wornCounts(Player p) {
      Map<String, Integer> m = new LinkedHashMap<>();

      for (ItemStack s : armor(p)) {
         ItemDef d = ItemModule.defOf(s);
         if (d != null && d.set != null) {
            m.merge(d.set, 1, Integer::sum);
         }
      }

      Map<String, Integer> sorted = new LinkedHashMap<>();
      m.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).forEach(en -> sorted.put(en.getKey(), en.getValue()));
      return sorted;
   }

   private void hint(Player p) {
      if (!this.active.containsKey(p.getUniqueId())) {
         Map<String, Integer> worn = wornCounts(p);
         String key = null;
         SetDef best = null;
         int n = 0;
         if (!worn.isEmpty()) {
            Entry<String, Integer> top = worn.entrySet().iterator().next();
            best = Eventyr.get().content().sets.get(top.getKey());
            n = top.getValue();
            if (best != null) {
               key = best.id + ":" + n;
            }
         }

         if (!Objects.equals(key, this.hinted.get(p.getUniqueId()))) {
            if (key == null) {
               this.hinted.remove(p.getUniqueId());
            } else {
               this.hinted.put(p.getUniqueId(), key);
               p.sendActionBar(Component.text(best.name + " ", GOLD).append(Component.text(n + "/" + best.pieces.size() + " pieces", GREY)));
            }
         }
      }
   }

   @Override
   public void disable() {
      this.enabled = false;
      if (this.task != null) {
         this.task.cancel();
      }

      this.task = null;

      for (UUID id : this.active.keySet()) {
         Player p = Bukkit.getPlayer(id);
         if (p != null) {
            removeStats(p);
         }
      }

      this.active.clear();
      this.pending.clear();
      this.hinted.clear();
   }

   @Override
   public void reload() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         if (this.active.containsKey(p.getUniqueId())) {
            removeStats(p);
         }
      }

      Map<UUID, String> before = new HashMap<>(this.active);
      this.active.clear();

      for (Player px : Bukkit.getOnlinePlayers()) {
         SetDef s = wornSet(px);
         if (s != null) {
            this.active.put(px.getUniqueId(), s.id);
            applyStats(px, s);
            if (!s.id.equals(before.get(px.getUniqueId()))) {
               announce(px, s);
            }
         }
      }
   }

   public SetDef activeSet(Player p) {
      String id = this.active.get(p.getUniqueId());
      return id == null ? null : Eventyr.get().content().sets.get(id);
   }

   private static SetDef wornSet(Player p) {
      ItemStack[] armor = armor(p);
      String setId = null;
      Set<String> pieces = new HashSet<>();

      for (ItemStack s : armor) {
         ItemDef d = ItemModule.defOf(s);
         if (d == null || d.set == null || setId != null && !setId.equals(d.set)) {
            return null;
         }

         setId = d.set;
         pieces.add(d.id);
      }

      SetDef set = Eventyr.get().content().sets.get(setId);
      return set != null && pieces.size() >= Math.min(4, set.pieces.size()) && set.pieces.containsAll(pieces) ? set : null;
   }

   private void update(Player p) {
      SetDef s = p.isOnline() && !p.isDead() ? wornSet(p) : null;
      String now = s == null ? null : s.id;
      String was = this.active.get(p.getUniqueId());
      if (!Objects.equals(was, now)) {
         if (was != null) {
            removeStats(p);
         }

         if (s == null) {
            this.active.remove(p.getUniqueId());
            if (p.isOnline() && !p.isDead()) {
               p.sendActionBar(Component.text("Set bonus lost", GREY));
            }
         } else {
            this.active.put(p.getUniqueId(), now);
            applyStats(p, s);
            announce(p, s);
            AdvancementModule.addStat(p, "set_bonuses", 1);
            AdvancementModule.addUnique(p, "unique_set_bonuses", s.id);
         }
      }
   }

   private static void announce(Player p, SetDef s) {
      p.sendActionBar(Component.text("Set bonus: ", GREY).append(Component.text(s.name, GOLD)));
      Location l = p.getLocation();
      p.playSound(l, Sound.ITEM_ARMOR_EQUIP_NETHERITE, SoundCategory.PLAYERS, 0.9F, 1.3F);
      p.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 1.0F, 1.2F);

      for (int i = 0; i < 16; i++) {
         double a = (Math.PI * 2) * i / 16.0;
         l.getWorld()
            .spawnParticle(
               Particle.DUST,
               l.clone().add(Math.cos(a) * 0.8, 0.15 + i * 0.11, Math.sin(a) * 0.8),
               1,
               0.0,
               0.0,
               0.0,
               0.0,
               new DustOptions(Color.fromRGB(16763210), 1.1F)
            );
      }
   }

   private void tick() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         this.update(p);
      }

      AbilityModule am = AbilityModule.get();
      if (am != null) {
         for (Entry<UUID, String> en : new ArrayList<>(this.active.entrySet())) {
            Player p = Bukkit.getPlayer(en.getKey());
            SetDef s = Eventyr.get().content().sets.get(en.getValue());
            if (p != null && s != null) {
               fire(am, p, s, "passive", null, null, null);
            }
         }
      }
   }

   private void schedule(Player p) {
      if (this.pending.add(p.getUniqueId()) && this.pending.size() <= 1) {
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.set.SetBonusModule").runTask(Eventyr.get(), () -> {
            if (this.enabled) {
               for (UUID id : new ArrayList<>(this.pending)) {
                  Player pl = Bukkit.getPlayer(id);
                  if (pl != null) {
                     this.update(pl);
                     this.hint(pl);
                  }
               }

               this.pending.clear();
            }
         });
      }
   }

   private static void applyStats(Player p, SetDef s) {
      if (s.bonus != null && s.bonus.stats != null) {
         for (Entry<String, Double> en : s.bonus.stats.entrySet()) {
            SetBonusModule.Stat st = STATS.get(en.getKey());
            if (st != null && en.getValue() != null && en.getValue() != 0.0) {
               AttributeInstance inst = p.getAttribute(st.attribute());
               if (inst != null) {
                  NamespacedKey key = Keys.key("set_" + en.getKey());
                  inst.removeModifier(key);
                  inst.addTransientModifier(new AttributeModifier(key, en.getValue(), st.op()));
               }
            }
         }
      }
   }

   private static void removeStats(Player p) {
      for (Entry<String, SetBonusModule.Stat> en : STATS.entrySet()) {
         AttributeInstance inst = p.getAttribute(en.getValue().attribute());
         if (inst != null) {
            inst.removeModifier(Keys.key("set_" + en.getKey()));
         }
      }

      AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
      if (max != null && !p.isDead() && p.getHealth() > max.getValue()) {
         p.setHealth(max.getValue());
      }
   }

   private static void fire(AbilityModule am, Player p, SetDef s, String trigger, LivingEntity target, Event event, Projectile projectile) {
      if (s.bonus != null && s.bonus.abilities != null) {
         for (AbilityRef a : s.bonus.abilities) {
            if (trigger.equals(a.trigger)) {
               am.fire(p, a, trigger, null, null, target, event, projectile);
            }
         }
      }
   }

   private void fire(Player p, String trigger, LivingEntity target, Event event, Projectile projectile) {
      AbilityModule am = AbilityModule.get();
      SetDef s = this.activeSet(p);
      if (am != null && s != null) {
         fire(am, p, s, trigger, target, event, projectile);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onHurt(EntityDamageEvent e) {
      if (!Damage.isAbilityDamage() && e.getEntity() instanceof Player p && this.active.containsKey(p.getUniqueId())) {
         LivingEntity attacker = null;
         Projectile proj = null;
         if (e instanceof EntityDamageByEntityEvent be) {
            if (be.getDamager() instanceof Projectile pr) {
               proj = pr;
               if (pr.getShooter() instanceof LivingEntity sh) {
                  attacker = sh;
               }
            } else if (be.getDamager() instanceof LivingEntity le) {
               attacker = le;
            }
         }

         this.fire(p, "on_hurt", attacker, e, proj);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onHit(EntityDamageByEntityEvent e) {
      if (!Damage.isAbilityDamage() && e.getEntity() instanceof LivingEntity victim) {
         Player var9 = null;
         Projectile proj = null;
         if (e.getDamager() instanceof Player dp) {
            var9 = dp;
         } else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player sp) {
            var9 = sp;
            proj = pr;
         }

         if (var9 != null && !var9.equals(victim) && this.active.containsKey(var9.getUniqueId())) {
            this.fire(var9, "on_hit", victim, e, proj);
         }
      }
   }

   @EventHandler
   public void onKill(EntityDeathEvent e) {
      Player killer = e.getEntity().getKiller();
      if (killer != null && this.active.containsKey(killer.getUniqueId())) {
         this.fire(killer, "on_kill", e.getEntity(), e, null);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSneak(PlayerToggleSneakEvent e) {
      if (e.isSneaking() && this.active.containsKey(e.getPlayer().getUniqueId()) && AbilityModule.doubleSneak(e.getPlayer())) {
         this.fire(e.getPlayer(), "on_sneak", null, e, null);
      }
   }

   @EventHandler
   public void onArmor(PlayerArmorChangeEvent e) {
      this.schedule(e.getPlayer());
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent e) {
      this.schedule(e.getPlayer());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      Player p = e.getPlayer();
      if (this.active.remove(p.getUniqueId()) != null) {
         removeStats(p);
      }

      this.pending.remove(p.getUniqueId());
      this.hinted.remove(p.getUniqueId());
   }

   static {
      STATS.put("max_health", new SetBonusModule.Stat(Attribute.MAX_HEALTH, Operation.ADD_NUMBER));
      STATS.put("armor", new SetBonusModule.Stat(Attribute.ARMOR, Operation.ADD_NUMBER));
      STATS.put("toughness", new SetBonusModule.Stat(Attribute.ARMOR_TOUGHNESS, Operation.ADD_NUMBER));
      STATS.put("knockback_resistance", new SetBonusModule.Stat(Attribute.KNOCKBACK_RESISTANCE, Operation.ADD_NUMBER));
      STATS.put("move_speed", new SetBonusModule.Stat(Attribute.MOVEMENT_SPEED, Operation.ADD_SCALAR));
      STATS.put("damage_bonus", new SetBonusModule.Stat(Attribute.ATTACK_DAMAGE, Operation.MULTIPLY_SCALAR_1));
      STATS.put("attack_speed_bonus", new SetBonusModule.Stat(Attribute.ATTACK_SPEED, Operation.ADD_SCALAR));
   }

   private record Stat(Attribute attribute, Operation op) {
   }
}
