package dk.ondskabensherre.eventyr.boss;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.loot.LootPolicy;
import dk.ondskabensherre.eventyr.loot.RareFinds;
import dk.ondskabensherre.eventyr.mob.Drop;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.mythic.CombatFeedback;
import dk.ondskabensherre.eventyr.mythic.EndArsenal;
import dk.ondskabensherre.eventyr.mythic.ReserveArsenal;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import dk.ondskabensherre.eventyr.testing.PracticeEncounter;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.Particle.DustOptions;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class BossModule implements Module, Listener {
   public static final NamespacedKey BOSS = Keys.key("boss");
   public static final NamespacedKey MINION = Keys.key("boss_minion");
   private static final double ASCENDED_CHANCE = 0.03;
   final Bridges bridges = new Bridges();
   private Map<String, BossDef> defs = Map.of();
   private final Map<String, String> altars = new LinkedHashMap<>();
   private final Object altarWriteLock = new Object();
   private long altarSnapshots;
   private long altarWritten;
   private final Map<UUID, BossFight> fights = new HashMap<>();
   private final Map<UUID, BossFight> minions = new HashMap<>();
   private final Map<String, BossModule.Ceremony> ceremonies = new HashMap<>();
   private final Set<String> sensed = new HashSet<>();
   private final List<Entity> strays = new ArrayList<>();
   private BukkitTask task;
   private long ticks;
   private final Map<UUID, BossModule.ShadowEnd> shadowEnds = new HashMap<>();
   private final Map<UUID, BossModule.AltarAsk> altarAsked = new HashMap<>();

   public static BossModule get() {
      return Eventyr.get().module(BossModule.class);
   }

   @Override
   public void enable() {
      this.reload();
      EndArsenal.register();
      ReserveArsenal.register();

      for (String id : java.util.stream.Stream.of(EndPattern.IDS, EndPattern.B76_IDS, EndPattern.B83_IDS).flatMap(java.util.Collection::stream).toList()) {
         AbilityModule.get().register(id, this::shadowEnd);
      }

      this.loadAltars();
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss.BossModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);

      for (World w : Bukkit.getWorlds()) {
         for (Entity e : w.getEntities()) {
            if (this.stray(e)) {
               e.remove();
            }
         }
      }

      this.registerCommand();
   }

   @Override
   public void disable() {
      if (this.task != null) {
         this.task.cancel();
      }

      this.shadowEnds.clear();

      for (BossModule.Ceremony c : new ArrayList<>(this.ceremonies.values())) {
         c.task().cancel();
         give(c.summoner(), c.refund());
      }

      this.ceremonies.clear();
      this.altarAsked.clear();

      for (BossFight f : new ArrayList<>(this.fights.values())) {
         this.end(f, BossFight.End.DISABLED);
      }

      this.saveAltars(false);
   }

   @Override
   public void reload() {
      Map<String, BossDef> d = new LinkedHashMap<>();

      for (BossDef b : Eventyr.get().content().parse("bosses", BossDef.class)) {
         if (b.id != null && b.base != null) {
            b.prepare();
            d.put(b.id, b);
         }
      }

      this.defs = d;
   }

   public void registerAltar(Location loc, String bossId) {
      if (loc.getWorld() != null && bossId != null) {
         this.altars.put(key(loc.getBlock()), bossId);
         this.saveAltars(true);
      }
   }

   public boolean isAltar(Block b) {
      return b != null && this.altars.containsKey(key(b));
   }

   /** Landmark transaction rollback; do not remove a subsequently reassigned altar. */
   public void unregisterAltar(Location loc, String bossId) {
      if (loc.getWorld() != null && this.altars.remove(key(loc.getBlock()), bossId)) this.saveAltars(true);
   }

   public LivingEntity summonBoss(String bossId, Location at, double healthMultiplier, boolean arenaBound) {
      BossDef d = this.defs.get(bossId);
      if (d != null && this.enabled(bossId)) {
         BossFight f = this.start(d, at, null, null, null, Math.max(0.05, healthMultiplier), arenaBound, false, false, false, false, null);
         return f == null ? null : f.boss;
      } else {
         return null;
      }
   }

   public void testFight(String bossId, Location at, int seconds) {
      BossDef d = this.defs.get(bossId);
      if (d != null && at.getWorld() != null) {
         try {
            BossFight f = this.start(d, at, null, null, null, 1.0, true, false, false, false, true, false);
            if (f == null) {
               Eventyr.get().getLogger().warning("EVENTYR-BOSSTEST " + bossId + " error spawn failed");
               return;
            }

            f.testTicks = Math.max(10, seconds) * 20;
            Location dummyAt = at.clone().add(6.0, 0.0, 0.0);
            f.dummy = at.getWorld().spawn(dummyAt, IronGolem.class, g -> {
               g.setPersistent(false);
               g.setAI(false);
               g.setGlowing(true);
               g.setPlayerCreated(true);
               g.getPersistentDataContainer().set(MobModule.DUMMY, PersistentDataType.BYTE, (byte)1);
               MobModule.base(g, Attribute.MAX_HEALTH, 1024.0);
               g.setHealth(1024.0);
               g.customName(Component.text("Test Dummy", NamedTextColor.GRAY));
            });
            if (f.boss instanceof Mob m) {
               m.setTarget(f.dummy);
            }
         } catch (Throwable var9) {
            Eventyr.get().getLogger().log(Level.WARNING, "EVENTYR-BOSSTEST " + bossId + " error " + var9, var9);
         }
      } else {
         Eventyr.get().getLogger().warning("EVENTYR-BOSSTEST " + bossId + " error unknown boss or world");
      }
   }

   public boolean isBoss(Entity e) {
      return e != null && this.fights.containsKey(e.getUniqueId());
   }

   public double mythicHealth(LivingEntity entity) {
      BossFight fight = this.fights.get(entity.getUniqueId());
      return fight == null ? 0.0 : fight.virtualMax;
   }

   public double shadowDamageMultiplier(LivingEntity entity) {
      BossFight fight = this.fights.get(entity.getUniqueId());
      return fight == null ? 1.0 : fight.dmgMult;
   }

   public String shadowDefinition(LivingEntity entity) {
      BossFight fight = this.fights.get(entity.getUniqueId());
      if (fight == null) {
         return null;
      } else {
         Gson gson = new Gson();
         JsonObject copy = gson.toJsonTree(fight.def).getAsJsonObject();
         copy.add("phases", gson.toJsonTree(fight.phases));
         return gson.toJson((JsonElement)copy);
      }
   }

   public Collection<String> ids() {
      return this.defs.keySet();
   }

   public boolean enabled(String id) {
      BossDef def = this.defs.get(id);
      return def != null && BossReserve.enabled(id, def.enabled, false);
   }

   public boolean practice(String id, Location at) {
      BossDef def = this.defs.get(id);
      if (def != null && at.getWorld() != null) {
         BossFight fight = this.start(def, at, null, null, null, 1.0, true, true, false, true, false, false);
         if (fight == null) {
            return false;
         } else {
            fight.boss.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
            return true;
         }
      } else {
         return false;
      }
   }

   public PracticeEncounter startPractice(String id, Location at) {
      if (this.enabled(id) && PracticeRules.owns(at)) {
         BossDef def = this.defs.get(id);
         BossFight f = this.start(def, at, null, null, null, 1.0, true, true, false, true, false, true);
         return f == null ? null : new PracticeEncounter(() -> this.fights.containsKey(f.boss.getUniqueId()), () -> this.end(f, BossFight.End.ADMIN));
      } else {
         return null;
      }
   }

   private BossFight start(
      BossDef d,
      Location at,
      String altar,
      Player summoner,
      ItemStack refund,
      double hpMult,
      boolean leash,
      boolean resets,
      boolean drops,
      boolean party,
      boolean test,
      Boolean ascended
   ) {
      if (altar != null && !this.enabled(d.id)) {
         return null;
      } else {
         EntityType type;
         try {
            type = EntityType.valueOf(d.base.toUpperCase(Locale.ROOT));
         } catch (IllegalArgumentException var26) {
            Eventyr.get().getLogger().warning("bosses.json: unknown base " + d.base + " for " + d.id);
            return null;
         }

         if (type.getEntityClass() != null && LivingEntity.class.isAssignableFrom(type.getEntityClass())) {
            if (summoner != null
               && Arrays.asList(summoner.getPersistentDataContainer().getOrDefault(Keys.key("set_unique_bosses"), PersistentDataType.STRING, "").split(","))
                  .contains(d.id)) {
               boolean var30 = true;
            } else {
               boolean var10000 = false;
            }

            if (!test && party) {
               for (Player p : at.getWorld().getNearbyPlayers(at, 48.0)) {
                  if (BossFight.fighter(p)
                     && Arrays.asList(p.getPersistentDataContainer().getOrDefault(Keys.key("set_unique_bosses"), PersistentDataType.STRING, "").split(","))
                        .contains(d.id)) {
                     boolean beaten = true;
                  }
               }
            }

            boolean asc = !test && (PracticeRules.owns(at) ? Boolean.TRUE.equals(ascended) : Boolean.TRUE.equals(ascended));
            double virtual = d.health * hpMult * (asc ? 1.4 : 1.0);
            double real = Math.min(virtual, 1024.0);
            if (at.getWorld().spawnEntity(at, type, SpawnReason.CUSTOM, en -> {
               if (PracticeRules.owns(at)) {
                  en.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
               }

               prepare((LivingEntity)en, d, real, asc);
            }) instanceof LivingEntity boss && boss.isValid()) {
               Location home = !leash && !resets ? null : at.clone();
               BossFight f = new BossFight(
                  this, d, boss, home, altar, asc, leash, resets, drops, test, summoner == null ? null : summoner.getUniqueId(), virtual, party
               );
               f.refund = refund;
               if (test) {
                  boss.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
               }

               this.fights.put(boss.getUniqueId(), f);

               try {
                  f.begin();
                  return f;
               } catch (RuntimeException var27) {
                  f.refund = null;
                  this.end(f, BossFight.End.LOST);
                  if (boss.isValid()) {
                     boss.remove();
                  }

                  throw var27;
               }
            } else {
               return null;
            }
         } else {
            return null;
         }
      }
   }

   private static void prepare(LivingEntity e, BossDef d, double health, boolean ascended) {
      e.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, d.id);
      e.getPersistentDataContainer().set(BOSS, PersistentDataType.BYTE, (byte)1);
      MobModule.base(e, Attribute.MAX_HEALTH, health);
      e.setHealth(health);
      MobModule.base(e, Attribute.ATTACK_DAMAGE, d.damage);
      MobModule.base(e, Attribute.ARMOR, Math.min(30.0, d.armor));
      MobModule.base(e, Attribute.SCALE, d.scale);
      MobModule.base(e, Attribute.KNOCKBACK_RESISTANCE, 0.8);
      MobModule.base(e, Attribute.FOLLOW_RANGE, 48.0);
      MobModule.speed(e, d.speed);
      e.customName(Component.text((ascended ? "Ascended " : "") + d.displayName(), (TextColor)(ascended ? TextColor.color(16763210) : NamedTextColor.WHITE)));
      e.setCustomNameVisible(false);
      e.setCanPickupItems(false);
      e.setPersistent(false);
      if (e instanceof Mob m) {
         m.setRemoveWhenFarAway(false);
      }

      if (BossBody.HIDDEN_BASE.contains(d.id)) {
         e.setInvisible(true);
      }

      EntityEquipment eq = e.getEquipment();
      if (eq != null) {
         eq.clear();

         for (EquipmentSlot s : new EquipmentSlot[]{
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
         }) {
            try {
               eq.setDropChance(s, 0.0F);
            } catch (UnsupportedOperationException | IllegalArgumentException var11) {
            }
         }
      }
   }

   void minionOf(LivingEntity minion, BossFight f) {
      this.minions.put(minion.getUniqueId(), f);
   }

   void end(BossFight f, BossFight.End how) {
      this.fights.remove(f.boss.getUniqueId());

      for (LivingEntity m : f.minions) {
         this.minions.remove(m.getUniqueId());
      }

      List<LivingEntity> owned = new ArrayList<>(f.minions);

      try {
         f.finish(how);
      } catch (Throwable var5) {
         f.error = String.valueOf(var5);
         Eventyr.get().getLogger().log(Level.WARNING, "Boss fight cleanup failed for " + f.def.id, var5);
      }

      if (f.test) {
         if (Eventyr.get().isEnabled()) {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss.BossModule").runTaskLater(Eventyr.get(), () -> testReport(f, owned), 3L);
         } else {
            testReport(f, owned);
         }
      }
   }

   private static void testReport(BossFight f, List<LivingEntity> owned) {
      int leftovers = 0;

      for (LivingEntity m : owned) {
         if (m.isValid()) {
            leftovers++;
         }
      }

      if (f.boss.isValid()) {
         leftovers++;
      }

      if (f.dummy != null && f.dummy.isValid()) {
         leftovers++;
      }

      Location arena = f.arena();

      for (Entity e : arena.getWorld()
         .getNearbyEntities(arena, 64.0, 64.0, 64.0, ex -> ex instanceof Display && ex.getScoreboardTags().contains("eventyr_rig"))) {
         if (e.isValid()) {
            leftovers++;
         }
      }

      boolean ok = f.error == null && leftovers == 0 && f.peakDisplays <= 24;
      String line = "EVENTYR-BOSSTEST "
         + f.def.id
         + " "
         + (ok ? "ok" : "error")
         + " phases="
         + f.phases.size()
         + " attacks="
         + f.attacks
         + " failed="
         + f.fails
         + (f.failedIds.isEmpty() ? "" : f.failedIds.toString())
         + " minions="
         + f.minionsSpawned
         + " body="
         + f.bodyKind()
         + " displays="
         + f.peakDisplays
         + " tickErrors="
         + f.errors
         + " leftovers="
         + leftovers
         + (f.error == null ? "" : " cause=" + f.error);
      if (ok) {
         Eventyr.get().getLogger().info(line);
      } else {
         Eventyr.get().getLogger().warning(line);
      }
   }

   private void tick() {
      this.ticks++;
      Iterator<BossModule.ShadowEnd> it = this.shadowEnds.values().iterator();

      while (it.hasNext()) {
         BossModule.ShadowEnd s = it.next();
         if (!s.combat.valid()) {
            it.remove();
         } else if (s.left > 0) {
            if (--s.left % 3 == 0) {
               s.combat.warning();
            }

            if (s.left == 0) {
               s.combat.release();
            }
         } else if (!s.combat.tick()) {
            it.remove();
         }
      }

      if (!this.strays.isEmpty()) {
         this.strays.forEach(Entity::remove);
         this.strays.clear();
      }

      for (BossFight f : new ArrayList<>(this.fights.values())) {
         try {
            f.tick();
         } catch (Throwable var4) {
            f.errors++;
            f.error = String.valueOf(var4);
            Eventyr.get().getLogger().log(Level.WARNING, "Boss fight tick failed for " + f.def.id, var4);
            if (f.test || f.errors > 20) {
               this.end(f, f.test ? BossFight.End.TEST : BossFight.End.LOST);
            }
         }
      }

      if (this.ticks % 40L == 0L) {
         this.senseArenas();
      }
   }

   private boolean shadowEnd(AbilityContext ctx) {
      Player owner = ShadowArmy.owner(ctx.caster());
      if (owner != null && ctx.target() != null && !this.shadowEnds.containsKey(ctx.caster().getUniqueId()) && Targets.canHit(owner, ctx.target())) {
         MobAbility ability = new MobAbility();
         ability.id = ctx.ability().id;
         ability.params = ctx.ability().params;
         String bossId = ctx.caster().getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
         EndCombat combat = new EndCombat(ctx.caster(), null, bossId == null ? "elysara" : bossId, ability, ctx.target(), owner);
         this.shadowEnds.put(ctx.caster().getUniqueId(), new BossModule.ShadowEnd(ctx.caster(), combat));
         return true;
      } else {
         return false;
      }
   }

   private void senseArenas() {
      if (!this.altars.isEmpty()) {
         for (Player p : Bukkit.getOnlinePlayers()) {
            Location pl = p.getLocation();

            for (Entry<String, String> a : this.altars.entrySet()) {
               if (this.enabled(a.getValue())) {
                  Location loc = parse(a.getKey());
                  if (loc != null
                     && loc.getWorld() == pl.getWorld()
                     && !(loc.distanceSquared(pl) > 1024.0)
                     && this.sensed.add(p.getUniqueId() + "|" + a.getKey())) {
                     AdvancementModule.event(p, "arena_found");
                     BossDef d = this.defs.get(a.getValue());
                     if (d != null) {
                        p.sendActionBar(
                           Component.text(
                              "You sense " + d.displayName() + (d.title == null ? "" : ", " + d.title) + ", sleeping beneath this place.", NamedTextColor.GRAY
                           )
                        );
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void onInteract(PlayerInteractEvent e) {
      if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getHand() == EquipmentSlot.HAND && e.getClickedBlock() != null) {
         String k = key(e.getClickedBlock());
         String bossId = this.altars.get(k);
         if (bossId != null) {
            e.setUseInteractedBlock(Result.DENY);
            BossDef d = this.defs.get(bossId);
            Player p = e.getPlayer();
            if (d != null && this.enabled(bossId) && !Input.skip(p)) {
               ItemStack hand = p.getInventory().getItemInMainHand();
               boolean summon = d.summonId() != null && d.summonId().equals(ItemModule.idOf(hand));
               if (summon || !Input.sneakUse(p)) {
                  Input.claim(p);
                  e.setUseItemInHand(Result.DENY);
                  if (this.ceremonies.containsKey(k) || this.fightAt(k) != null) {
                     p.sendActionBar(Component.text(d.displayName() + " is already awake.", NamedTextColor.RED));
                  } else if (!summon) {
                     this.payAndSummon(p, k, e.getClickedBlock().getLocation(), d);
                  } else {
                     ItemStack refund = hand.asOne();
                     if (p.getGameMode() != GameMode.CREATIVE) {
                        hand.subtract(1);
                     }

                     this.ceremony(k, e.getClickedBlock().getLocation(), d, p, refund);
                  }
               }
            }
         }
      }
   }

   private void payAndSummon(Player p, String k, Location altar, BossDef d) {
      int cost = Math.max(0, Eventyr.get().getConfig().getInt("bosses.altar_emeralds", 10));
      ItemStack price = new ItemStack(Material.EMERALD, Math.max(1, cost));
      boolean free = p.getGameMode() == GameMode.CREATIVE || cost == 0;
      if (!free && !p.getInventory().containsAtLeast(price, cost)) {
         this.altarAsked.remove(p.getUniqueId());
         p.sendActionBar(Component.text("Wake " + d.displayName() + " with " + itemName(d.summonId()) + " or " + cost + " emeralds.", NamedTextColor.GRAY));
      } else {
         long now = System.currentTimeMillis();
         BossModule.AltarAsk asked = this.altarAsked.get(p.getUniqueId());
         if (asked != null && asked.altar().equals(k) && now - asked.at() <= 5000L) {
            this.altarAsked.remove(p.getUniqueId());
            ItemStack refund = null;
            if (!free) {
               p.getInventory().removeItem(new ItemStack[]{price.clone()});
               refund = price.clone();
            }

            this.ceremony(k, altar, d, p, refund);
         } else {
            this.altarAsked.put(p.getUniqueId(), new BossModule.AltarAsk(k, now));
            p.sendActionBar(Component.text("Right-click again to pay " + cost + " emeralds and wake " + d.displayName() + ".", NamedTextColor.GOLD));
         }
      }
   }

   private void ceremony(String k, Location altar, BossDef d, Player p, ItemStack refund) {
      ItemStack off = p.getInventory().getItemInOffHand();
      boolean asc = off != null && off.getType() == Material.NETHER_STAR && !RecipeModule.isEventyr(off);
      if (asc) {
         if (p.getGameMode() != GameMode.CREATIVE) {
            off.subtract(1);
         }

         p.sendMessage(Component.text("The Nether Star burns away: " + d.displayName() + " wakes ASCENDED.", NamedTextColor.GOLD));
      } else {
         p.sendActionBar(Component.text("Tip: hold a Nether Star in your off-hand to summon the Ascended form.", NamedTextColor.GRAY));
      }

      Location c = altar.clone().add(0.5, 1.0, 0.5);
      DustOptions dust = new DustOptions(asc ? Color.fromRGB(16763210) : BossFight.barColor(d.boss_bar_color), 1.8F);
      c.getWorld().playSound(c, Sound.BLOCK_END_PORTAL_FRAME_FILL, SoundCategory.HOSTILE, 2.0F, 0.6F);
      int[] t = new int[]{0};
      BukkitTask task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss.BossModule").runTaskTimer(Eventyr.get(), () -> {
         t[0]++;
         double r = 3.0 - t[0] * 0.045;

         for (int i = 0; i < 3; i++) {
            double a = t[0] * 0.35 + i * Math.PI * 2.0 / 3.0;
            c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(a) * r, t[0] * 0.05, Math.sin(a) * r), 1, 0.0, 0.0, 0.0, 0.0, dust);
         }

         if (t[0] % 10 == 0) {
            c.getWorld().playSound(c, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, SoundCategory.HOSTILE, 2.0F, 0.5F + t[0] / 120.0F);
         }

         if (t[0] >= 60) {
            BossModule.Ceremony done = this.ceremonies.remove(k);
            if (done != null) {
               done.task().cancel();
            }

            c.getWorld().spawnParticle(Particle.EXPLOSION, c, 3, 0.5, 0.5, 0.5, 0.0);

            try {
               BossFight f = this.start(d, altar.clone().add(0.5, 1.0, 0.5), k, p, refund, 1.0, true, true, true, true, false, asc);
               if (f == null) {
                  give(p, refund);
               }
            } catch (RuntimeException var15) {
               give(p, refund);
               Eventyr.get().getLogger().log(Level.WARNING, "Boss altar spawn failed; price refunded", (Throwable)var15);
            }
         }
      }, 1L, 1L);
      this.ceremonies.put(k, new BossModule.Ceremony(task, p, refund));
   }

   private BossFight fightAt(String altarKey) {
      for (BossFight f : this.fights.values()) {
         if (altarKey.equals(f.altarKey)) {
            return f;
         }
      }

      return null;
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBreak(BlockBreakEvent e) {
      String k = key(e.getBlock());
      if (this.altars.containsKey(k)) {
         if (e.getPlayer().getGameMode() == GameMode.CREATIVE && e.getPlayer().hasPermission("eventyr.admin")) {
            this.altars.remove(k);
            this.saveAltars(true);
            e.getPlayer().sendMessage(Component.text("Boss altar removed.", NamedTextColor.YELLOW));
         } else {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onExplode(EntityExplodeEvent e) {
      if (!this.altars.isEmpty()) {
         e.blockList().removeIf(this::isAltar);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBlockExplode(BlockExplodeEvent e) {
      if (!this.altars.isEmpty()) {
         e.blockList().removeIf(this::isAltar);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPistonPush(BlockPistonExtendEvent e) {
      if (!this.altars.isEmpty() && e.getBlocks().stream().anyMatch(this::isAltar)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPistonPull(BlockPistonRetractEvent e) {
      if (!this.altars.isEmpty() && e.getBlocks().stream().anyMatch(this::isAltar)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onDamage(EntityDamageEvent e) {
      BossFight f = this.fights.get(e.getEntity().getUniqueId());
      if (f != null) {
         if (f.hpScale < 1.0) {
            e.setDamage(e.getDamage() * f.hpScale);
         }
      } else {
         Entity causer = e.getDamageSource().getCausingEntity();
         if (causer != null) {
            BossFight by = this.fights.get(causer.getUniqueId());
            if (by != null && by.dmgMult != 1.0) {
               e.setDamage(e.getDamage() * by.dmgMult);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void onDamaged(EntityDamageEvent e) {
      Entity victim = e.getEntity();
      BossFight f = this.fights.get(victim.getUniqueId());
      if (f != null) {
         Player p = credit(e.getDamageSource().getCausingEntity());
         if (p != null) {
            double amount = e.getFinalDamage() / f.hpScale;
            f.credit(p, amount);
            if (!f.test && f.drops && !f.boss.getPersistentDataContainer().has(BossReserve.PRACTICE)
                    && !ShadowArmy.noRewards(f.boss)) dk.ondskabensherre.eventyr.mastery.WeaponMastery.bossDamage(p,
                            e.getDamageSource().getDirectEntity(), Math.min(amount, f.boss.getHealth() / f.hpScale));
            CombatFeedback.show(p, f.boss, amount);
         }
      } else {
         if (victim instanceof Player p) {
            BossFight by = this.owner(e.getDamageSource().getCausingEntity());
            if (by != null) {
               by.hurt(p);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH
   )
   public void onDeath(EntityDeathEvent e) {
      LivingEntity dead = e.getEntity();
      if (dead instanceof Player p && e instanceof PlayerDeathEvent pd) {
         BossFight by = this.owner(pd.getDamageSource().getCausingEntity());
         if (by != null) {
            by.playerKilled(p);
         }
      } else {
         BossFight m = this.minions.remove(dead.getUniqueId());
         if (m != null) {
            m.minions.remove(dead);
         }

         BossFight f = this.fights.get(dead.getUniqueId());
         if (f != null) {
            e.getDrops().clear();
            e.setDroppedExp(f.drops ? 60 * (f.def.tier + 1) : 0);
            if (!f.test && !ShadowArmy.noRewards(dead)) {
               try {
                  this.reward(f);
               } catch (Throwable var6) {
                  Eventyr.get().getLogger().log(Level.WARNING, "Boss rewards failed for " + f.def.id, var6);
               }
            }

            this.end(f, BossFight.End.KILLED);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void onTransform(EntityTransformEvent e) {
      BossFight f = this.minions.remove(e.getEntity().getUniqueId());
      if (f != null) {
         f.minions.remove(e.getEntity());

         for (Entity t : e.getTransformedEntities()) {
            if (t instanceof LivingEntity le) {
               le.getPersistentDataContainer().set(MINION, PersistentDataType.BYTE, (byte)1);
               le.setPersistent(false);
               f.minions.add(le);
               this.minionOf(le, f);
            }
         }
      }
   }

   @EventHandler
   public void onRemove(EntityRemoveFromWorldEvent e) {
      BossFight m = this.minions.remove(e.getEntity().getUniqueId());
      if (m != null) {
         m.minions.remove(e.getEntity());
      }
   }

   @EventHandler
   public void onLoad(EntitiesLoadEvent e) {
      for (Entity en : e.getEntities()) {
         if (this.stray(en)) {
            this.strays.add(en);
         }
      }
   }

   private boolean stray(Entity e) {
      PersistentDataContainer pdc = e.getPersistentDataContainer();
      if (pdc.has(BOSS)) {
         return !this.fights.containsKey(e.getUniqueId());
      } else {
         return pdc.has(MINION) ? !this.minions.containsKey(e.getUniqueId()) : pdc.has(MobModule.DUMMY);
      }
   }

   private BossFight owner(Entity causer) {
      if (causer == null) {
         return null;
      } else {
         BossFight f = this.fights.get(causer.getUniqueId());
         return f != null ? f : this.minions.get(causer.getUniqueId());
      }
   }

   private static Player credit(Entity causer) {
      if (causer instanceof Player p) {
         return p;
      } else if (causer instanceof Tameable t && t.getOwnerUniqueId() != null) {
         return Bukkit.getPlayer(t.getOwnerUniqueId());
      } else {
         if (causer != null) {
            String owner = causer.getPersistentDataContainer().get(MobModule.OWNER, PersistentDataType.STRING);
            if (owner != null) {
               try {
                  return Bukkit.getPlayer(UUID.fromString(owner));
               } catch (IllegalArgumentException var3) {
               }
            }
         }

         return null;
      }
   }

   private void reward(BossFight f) {
      if (!f.boss.getPersistentDataContainer().has(BossReserve.PRACTICE)) {
         BossDef d = f.def;
         Location at = f.boss.getLocation();
         if (f.drops && f.boss.getEntitySpawnReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.COMMAND)
            dk.ondskabensherre.eventyr.bounty.BossBounties.victory(d.id, f.damage);
         Set<UUID> ids = new HashSet<>(f.damage.keySet());
         ids.addAll(f.hurt);
         ids.addAll(f.seen);
         List<Player> participants = new ArrayList<>();

         for (UUID id : ids) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
               participants.add(p);
            }
         }

         Component fallen = Component.text(d.displayName() + " has fallen!", f.textColor());
         int near = 0;

         for (Player p : participants) {
            if (p.getWorld() == at.getWorld() && p.getLocation().distanceSquared(at) <= 4096.0) {
               near++;
            }
         }

         for (Player px : participants) {
            px.showTitle(Title.title(fallen, Component.text("Victory", NamedTextColor.GOLD)));
            px.playSound(px.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 1.0F, 1.0F);
            AdvancementModule.criterion(px, "kill_boss:" + d.id);
            if (d.gear_seconds > 0) AdvancementModule.discover(px, "b76_" + d.id + "_victory");
            AdvancementModule.addUnique(px, "unique_bosses", d.id);
            if (!f.hurt.contains(px.getUniqueId())) {
               AdvancementModule.event(px, "boss_no_hit");
            }

            if (d.tier >= 7 && near == 1 && px.getWorld() == at.getWorld() && px.getLocation().distanceSquared(at) <= 4096.0) {
               AdvancementModule.event(px, "boss_solo_endgame");
            }

            if (f.ascended) {
               AdvancementModule.discover(px, "ascended_boss");
            }
         }

         List<Player> damagers = new ArrayList<>();
         for (UUID id : f.damage.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
               damagers.add(p);
            }
         }

         dk.ondskabensherre.eventyr.trophy.Records.bossKilled(d.id, d.displayName(), f.ageTicks() / 20.0, damagers, f.boss.getKiller());
         if (f.drops && f.boss.getEntitySpawnReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.COMMAND)
            dk.ondskabensherre.eventyr.weekly.WeeklyModule.event("boss", 1, d.id, damagers, f.boss.getUniqueId().toString());
         this.bridges.dialogue(d.id, "death", at, 64.0);
         at.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at.clone().add(0.0, f.boss.getHeight() / 2.0, 0.0), 120, 1.2, 1.5, 1.2, 0.5);
         at.getWorld().spawnParticle(Particle.EXPLOSION, at.clone().add(0.0, f.boss.getHeight() / 2.0, 0.0), 4, 1.0, 1.0, 1.0, 0.0);
         at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 2.0F, 0.6F);
         Component board = leaderboard(f);

         for (Player px : participants) {
            px.sendMessage(board);
         }

         if (f.drops) {
            Set<String> mythicsGiven = new HashSet<>();
            Content c = Eventyr.get().content();
            Drop guaranteed = f.ascended ? rarestDrop(d, c) : null;

            for (Player px : participants) {
               if (!(f.damage.getOrDefault(px.getUniqueId(), 0.0) < f.virtualMax * 0.05)) {
                  List<ItemStack> loot = new ArrayList<>();
                  CrateModule.awardStructure(px, d.id, f.ascended, f.boss.getUniqueId().toString());
                  if (f.boss.getEntitySpawnReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.COMMAND)
                     dk.ondskabensherre.eventyr.gang.PetModule.reward(px, "boss:" + d.id);
                  ThreadLocalRandom r = ThreadLocalRandom.current();
                  boolean legendary = false;

                  for (Drop dr : d.drops) {
                     double chance = dk.ondskabensherre.eventyr.loot.MythicDropRates.chance(dr.item, dr.chance);
                     if (LootPolicy.allows(dr.item) && (dr == guaranteed || !(r.nextDouble() >= chance))) {
                        ItemStack s = this.drop(dr.item, dr.amount(), c, mythicsGiven);
                        if (s != null) {
                           dk.ondskabensherre.eventyr.loot.BossLoot.armor(s, d.loot_armor_tier);
                           RareFinds.mark(s, dr == guaranteed ? 1.0 : chance);
                           loot.add(s);
                           ItemDef def = ItemModule.defOf(s);
                           legendary |= def != null && ("legendary".equals(def.rarity) || def.isMythic());
                        }
                     }
                  }

                  if (f.ascended && !legendary) {
                     String extra = randomLegendary(c, d.tier);
                     ItemStack s = extra == null ? null : ItemModule.get().create(extra, 1);
                     if (s != null) {
                        loot.add(s);
                     }
                  }

                  deliver(px, loot, at);
               }
            }
         }
      }
   }

   private static Component leaderboard(BossFight f) {
      double total = 0.0;

      for (double v : f.damage.values()) {
         total += v;
      }

      List<Entry<UUID, Double>> rows = new ArrayList<>(f.damage.entrySet());
      rows.sort(Entry.<UUID, Double>comparingByValue().reversed());
      List<Component> parts = new ArrayList<>();

      for (Entry<UUID, Double> row : rows) {
         String name = Bukkit.getOfflinePlayer(row.getKey()).getName();
         long pct = total <= 0.0 ? 0L : Math.round(row.getValue() * 100.0 / total);
         parts.add(Component.text((name == null ? "?" : name) + " ", NamedTextColor.WHITE).append(Component.text(pct + "%", NamedTextColor.YELLOW)));
      }

      long secs = f.ageTicks() / 20L;
      return Component.text(
            "Damage dealt (" + secs / 60L + "m " + secs % 60L + "s, " + Math.round(total / Math.max(1L, secs)) + " party DPS): ", NamedTextColor.GOLD
         )
         .append(Component.join(JoinConfiguration.separator(Component.text(" Â· ", NamedTextColor.DARK_GRAY)), parts));
   }

   private ItemStack drop(String ref, int amount, Content c, Set<String> mythicsGiven) {
      if (ref.startsWith("eventyr:")) {
         String id = ref.substring(8);
         ItemDef def = c.items.get(id);
         if (def != null && def.isMythic()) {
            if (mythicsGiven.add(id) && this.bridges.mythicAvailable(id)) {
               return ItemModule.get().create(id, 1);
            }

            String cons = this.bridges.consolation(id);
            return cons == null ? null : ItemModule.get().create(cons, 1);
         }
      }

      return ItemModule.get().resolve(ref, amount);
   }

   private static Drop rarestDrop(BossDef d, Content c) {
      List<String> order = List.of("common", "uncommon", "rare", "epic", "legendary", "boss", "mythic");
      Drop best = null;
      int bestRank = -1;

      for (Drop dr : d.drops) {
         if (!(dr.chance >= 1.0) && dr.eventyrId() != null) {
            ItemDef def = c.items.get(dr.eventyrId());
            if (def != null && def.isMythic() && dk.ondskabensherre.eventyr.loot.MythicDropRates.factor(def.id) < 1) continue;
            int rank = def == null ? -1 : order.indexOf(def.rarity);
            if (rank > bestRank) {
               bestRank = rank;
               best = dr;
            }
         }
      }

      return best;
   }

   private static String randomLegendary(Content c, int tier) {
      List<String> pool = new ArrayList<>();
      List<String> any = new ArrayList<>();

      for (ItemDef i : c.items.values()) {
         if (i.tier >= tier && !LootPolicy.lateTool(i) && !LootPolicy.dedicated(i) && "legendary".equals(i.rarity)) {
            String src = i.sourceKind();
            if ("boss".equals(src) || "loot".equals(src) || "drop".equals(src)) {
               any.add(i.id);
               if (Math.abs(i.tier - tier) <= 1) {
                  pool.add(i.id);
               }
            }
         }
      }

      List<String> from = pool.isEmpty() ? any : pool;
      return from.isEmpty() ? null : from.get(ThreadLocalRandom.current().nextInt(from.size()));
   }

   private static void deliver(Player p, List<ItemStack> loot, Location at) {
      if (!loot.isEmpty()) {
         Location where = p.getWorld() == at.getWorld() && p.getLocation().distanceSquared(at) < 2304.0 ? at : p.getLocation();
         List<Component> names = new ArrayList<>();

         for (ItemStack s : loot) {
            Item it = where.getWorld().dropItem(where, s, i -> {
               i.setOwner(p.getUniqueId());
               i.setVisibleByDefault(false);
               i.setCanMobPickup(false);
               i.setUnlimitedLifetime(true);
               i.setGlowing(true);
            });
            p.showEntity(Eventyr.get(), it);
            names.add(Component.text(s.getAmount() + "Ã— ", NamedTextColor.GRAY).append(s.effectiveName()));
         }

         p.sendMessage(
            Component.text("Your spoils: ", NamedTextColor.GOLD)
               .append(Component.join(JoinConfiguration.separator(Component.text(", ", NamedTextColor.DARK_GRAY)), names))
         );
      }
   }

   private static void give(Player p, ItemStack item) {
      if (p != null && item != null) {
         p.getInventory().addItem(new ItemStack[]{item}).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
      }
   }

   private Path altarFile() {
      return Eventyr.get().getDataPath().resolve("altars.yml");
   }

   private void loadAltars() {
      this.altars.clear();
      Path file = this.altarFile();
      if (Files.exists(file)) {
         YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());

         for (String line : y.getStringList("altars")) {
            int cut = line.lastIndexOf(61);
            if (cut > 0) {
               this.altars.put(line.substring(0, cut), line.substring(cut + 1));
            }
         }
      }
   }

   private void saveAltars(boolean async) {
      YamlConfiguration y = new YamlConfiguration();
      List<String> lines = new ArrayList<>();
      this.altars.forEach((k, v) -> lines.add(k + "=" + v));
      y.set("altars", lines);
      String text = y.saveToString();
      Path file = this.altarFile();
      long mine = ++this.altarSnapshots;
      Runnable write = () -> {
         synchronized (this.altarWriteLock) {
            if (mine >= this.altarWritten) {
               try {
                  Files.createDirectories(file.getParent());
                  Path tmp = file.resolveSibling("altars.yml.tmp");
                  Files.writeString(tmp, text, StandardCharsets.UTF_8);
                  Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                  this.altarWritten = mine;
               } catch (IOException var8x) {
                  Eventyr.get().getLogger().log(Level.WARNING, "Could not save altars.yml", (Throwable)var8x);
               }
            }
         }
      };
      if (async) {
         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss.BossModule").runTaskAsynchronously(Eventyr.get(), write);
      } else {
         write.run();
      }
   }

   private static String key(Block b) {
      return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
   }

   private static Location parse(String key) {
      String[] p = key.split(";");
      if (p.length != 4) {
         return null;
      } else {
         World w = Bukkit.getWorld(p[0]);
         if (w == null) {
            return null;
         } else {
            try {
               return new Location(w, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 0.5, Integer.parseInt(p[3]) + 0.5);
            } catch (NumberFormatException var4) {
               return null;
            }
         }
      }
   }

   private static Component itemName(String id) {
      if (id == null) {
         return Component.text("its offering");
      } else {
         ItemDef d = Eventyr.get().content().items.get(id);
         return Component.text(d != null ? d.name : id, NamedTextColor.GOLD);
      }
   }

   private void registerCommand() {
      SuggestionProvider<CommandSourceStack> bossIds = (ctx, b) -> {
         String rem = b.getRemainingLowerCase();

         for (String id : this.defs.keySet()) {
            if (id.startsWith(rem)) {
               b.suggest(id);
            }
         }

         return b.buildFuture();
      };
      SuggestionProvider<CommandSourceStack> active = (ctx, b) -> {
         for (BossFight f : this.fights.values()) {
            if (f.def.id.startsWith(b.getRemainingLowerCase())) {
               b.suggest(f.def.id);
            }
         }

         return b.buildFuture();
      };
      SuggestionProvider<CommandSourceStack> modes = (ctx, b) -> {
         b.suggest("normal");
         b.suggest("ascended");
         return b.buildFuture();
      };
      CommandHub.register(
         Commands.literal("boss")
            .requires(s -> s.getSender().hasPermission("eventyr.admin"))
            .then(
               Commands.literal("summon")
                  .then(
                     Commands.argument("id", StringArgumentType.word())
                        .suggests(bossIds)
                        .executes(ctx -> this.summonCmd(ctx, null))
                        .then(
                           Commands.argument("mode", StringArgumentType.word())
                              .suggests(modes)
                              .executes(ctx -> this.summonCmd(ctx, "ascended".equalsIgnoreCase(StringArgumentType.getString(ctx, "mode"))))
                        )
                  )
            )
            .then(Commands.literal("list").executes(this::listCmd))
            .then(
               Commands.literal("kill")
                  .executes(ctx -> this.killCmd(ctx, null))
                  .then(
                     Commands.argument("id", StringArgumentType.word())
                        .suggests(active)
                        .executes(ctx -> this.killCmd(ctx, StringArgumentType.getString(ctx, "id")))
                  )
            )
            .then(
               Commands.literal("test")
                  .then(
                     Commands.argument("id", StringArgumentType.word())
                        .suggests(bossIds)
                        .executes(ctx -> this.testCmd(ctx, 60))
                        .then(
                           Commands.argument("seconds", IntegerArgumentType.integer(10, 600))
                              .executes(ctx -> this.testCmd(ctx, IntegerArgumentType.getInteger(ctx, "seconds")))
                        )
                  )
            ),
         "Eventyr bosses (admin)"
      );
   }

   private int summonCmd(CommandContext<CommandSourceStack> ctx, Boolean ascended) {
      String id = StringArgumentType.getString(ctx, "id");
      BossDef d = this.defs.get(id);
      CommandSender sender = ctx.getSource().getSender();
      if (d == null) {
         sender.sendMessage(Component.text("Unknown boss: " + id, NamedTextColor.RED));
         return 0;
      } else {
         Location at = ctx.getSource().getLocation();
         at = at.clone().add(at.getDirection().setY(0).normalize().multiply(6));
         Player p = ctx.getSource().getExecutor() instanceof Player pl ? pl : null;
         BossFight f = this.start(d, at, null, p, null, 1.0, true, true, true, true, false, ascended);
         sender.sendMessage(
            f == null
               ? Component.text("Could not summon " + id, NamedTextColor.RED)
               : Component.text("Summoned " + (f.ascended ? "Ascended " : "") + d.displayName() + ".", NamedTextColor.GREEN)
         );
         return f == null ? 0 : 1;
      }
   }

   private int listCmd(CommandContext<CommandSourceStack> ctx) {
      CommandSender s = ctx.getSource().getSender();
      s.sendMessage(Component.text("Bosses: " + String.join(", ", this.defs.keySet()), NamedTextColor.GOLD));
      s.sendMessage(Component.text("Altars registered: " + this.altars.size(), NamedTextColor.GRAY));

      for (BossFight f : this.fights.values()) {
         Location l = f.boss.getLocation();
         s.sendMessage(
            Component.text(
               " â€¢ "
                  + (f.ascended ? "Ascended " : "")
                  + f.def.displayName()
                  + " â€” "
                  + Math.round(f.ratio() * 100.0)
                  + "% at "
                  + l.getWorld().getName()
                  + " "
                  + l.getBlockX()
                  + " "
                  + l.getBlockY()
                  + " "
                  + l.getBlockZ()
                  + (f.test ? " (test)" : ""),
               NamedTextColor.YELLOW
            )
         );
      }

      if (this.fights.isEmpty()) {
         s.sendMessage(Component.text("No active fights.", NamedTextColor.GRAY));
      }

      return 1;
   }

   private int killCmd(CommandContext<CommandSourceStack> ctx, String id) {
      int n = 0;

      for (BossFight f : new ArrayList<>(this.fights.values())) {
         if (id == null || id.equals(f.def.id)) {
            this.end(f, BossFight.End.ADMIN);
            n++;
         }
      }

      ctx.getSource().getSender().sendMessage(Component.text("Ended " + n + " boss fight(s), no drops.", NamedTextColor.YELLOW));
      return n;
   }

   private int testCmd(CommandContext<CommandSourceStack> ctx, int seconds) {
      String id = StringArgumentType.getString(ctx, "id");
      Location at = ctx.getSource().getLocation();
      this.testFight(id, at.clone().add(at.getDirection().setY(0).normalize().multiply(8)), seconds);
      ctx.getSource()
         .getSender()
         .sendMessage(Component.text("Boss test started for " + id + " (" + seconds + " s); watch the log for EVENTYR-BOSSTEST.", NamedTextColor.YELLOW));
      return 1;
   }

   private record AltarAsk(String altar, long at) {
   }

   private record Ceremony(BukkitTask task, Player summoner, ItemStack refund) {
   }

   private static final class ShadowEnd {
      final LivingEntity source;
      final EndCombat combat;
      int left = 30;

      ShadowEnd(LivingEntity source, EndCombat combat) {
         this.source = source;
         this.combat = combat;
      }
   }
}
