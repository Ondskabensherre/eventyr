package dk.ondskabensherre.eventyr.worldboss;

import com.destroystokyo.paper.entity.ai.GoalType;
import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.end.HydraPower;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.mythic.CombatFeedback;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.mythic.MythicLocks;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

final class WorldBossFight {
   private static final String[] ROMAN = new String[]{"I", "II", "III", "IV", "V", "VI"};
   static final int DISPLAY_BUDGET = 24;
   final WorldBossDef def;
   final WorldBossDef.Scaling scaling;
   final Ground ground;
   final boolean empowered;
   final boolean test;
   boolean practice;
   private final boolean reserveFighter;
   final Color color;
   final Random rnd = new Random();
   private final WorldBossFight.End end;
   private LivingEntity boss;
   private Body body;
   private TwinWardens twins;
   private BossScene scene;
   private Sovereigns sovereign;
   private final ProgressionPool progression = new ProgressionPool();
   private boolean progressionSized;
   private final Map<UUID, Long> powerSampled = new HashMap<>();
   private int counterTicks;
   private double rage;
   private BlockDisplay rageMeter;
   private long lowerStrike;
   private final BossBar bar;
   private final Set<UUID> viewers = new HashSet<>();
   final Map<UUID, Double> damage = new LinkedHashMap<>();
   final String weeklyReceipt = UUID.randomUUID().toString();
   final Map<UUID, String> names = new HashMap<>();
   private final Map<UUID, Long> seen = new HashMap<>();
   private final Set<UUID> minions = new HashSet<>();
   private final List<Display> props = new ArrayList<>();
   private final List<BlockDisplay> deathShards = new ArrayList<>();
   private final List<Attacks.Cast> casts = new ArrayList<>();
   private final Map<WorldBossDef.AttackDef, Long> ready = new HashMap<>();
   private final Set<String> hinted = new HashSet<>();
   private double hp;
   private double maxHp;
   private int participants = 1;
   private int phase = -1;
   private long tick;
   private long nextAttack = 60L;
   private int invulnerable;
   private int rooted;
   private int dying = -1;
   private Player killer;
   private boolean lowSaid;
   private boolean over;
   private int respawns;
   private WorldBossFight.Mover mover;
   private Location hover;
   private double orbit;
   private double groundedBonus;
   private int groundedTicks;
   private LivingEntity dummy;
   private Player shadowOwner;
   private double shadowDamageMultiplier = 1.0;
   boolean shadowVictory;
   int casted;
   int peakDisplays;
   private final Map<UUID, Long> lastContact = new HashMap<>();
   Location lastDeath;
   private long testLength = 900L;

   WorldBossFight(WorldBossDef def, WorldBossDef.Scaling scaling, Ground ground, boolean empowered, boolean test, WorldBossFight.End end) {
      this.def = def;
      this.scaling = scaling;
      this.ground = ground;
      this.empowered = empowered;
      this.test = test;
      this.reserveFighter = def.phases.stream().flatMap(p -> p.attacks.stream()).anyMatch(a -> a.id.startsWith("reserve_"));
      this.end = end;
      this.color = WFx.color(def.color, Color.fromRGB(16728128));
      this.bar = BossBar.bossBar((Component)Component.text(def.displayName()), 1.0F, barColor(def.boss_bar_color), Overlay.NOTCHED_10);
      this.maxHp = def.health * (empowered ? 1.3 : 1.0) * dk.ondskabensherre.eventyr.boss.BossHealth.mult();
      this.hp = this.maxHp;
   }

   void attachShadow(LivingEntity entity, Player owner) {
      this.boss = entity;
      this.shadowOwner = owner;
      this.hover = entity.getLocation();
      this.phase = 0;
      this.shadowDamageMultiplier = this.def.damage > 0.0 && entity.getAttribute(Attribute.ATTACK_DAMAGE) != null
         ? entity.getAttribute(Attribute.ATTACK_DAMAGE).getBaseValue() / this.def.damage
         : 1.0;
      this.body = Body.of(this.def.id, Color.fromRGB(10176731));
      this.body.spawn(this.bodyFeet(), this.boss);
      this.boss.setInvisible(true);
      if (this.def.id.equals("aurelion") || this.def.id.equals("kragh") || this.def.id.equals("twin_wardens")) {
         MobModule.base(this.boss, Attribute.ATTACK_DAMAGE, 0.0);
      }

      if (this.flying()) {
         this.boss.setAI(false);
         this.boss.setGravity(false);
      }

      if (this.def.id.equals("twin_wardens")) {
         this.twins = new TwinWardens(this);
      }

      if (this.def.id.equals("kragh")) {
         this.rageMeter = WProps.block(this, this.boss.getLocation().add(0.0, 1.4, 0.0), Material.CRYING_OBSIDIAN, 0.1F);
      }

      if (this.practice || this.test) {
         this.boss.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
      }

      this.enterPhase(0, false);
   }

   void shadowIdle() {
      if (!this.over && this.boss != null && this.boss.isValid()) {
         this.body.follow(this.bodyFeet(), this.boss.getBodyYaw(), Bukkit.getCurrentTick());
         if (this.twins != null) {
            this.twins.shadowIdle();
         }
      }
   }

   void shadowTick() {
      if (!this.over && this.boss != null && this.boss.isValid() && !this.boss.isDead()) {
         if (!MythicControl.disabled(this.boss)) {
            this.tick++;
            int wanted = this.phaseFor(this.boss.getHealth() / Math.max(1.0, this.boss.getAttribute(Attribute.MAX_HEALTH).getValue()));
            if (wanted > this.phase) {
               this.enterPhase(wanted, false);
            }

            if (this.rooted > 0 && --this.rooted == 0 && !this.flying()) {
               MobModule.speed(this.boss, this.def.speed * this.phaseDef().speed_mult);
            }

            if (this.groundedTicks > 0) {
               this.groundedTicks--;
            }

            if (this.counterTicks > 0) {
               this.counterTicks--;
            }

            if (this.twins != null) {
               this.twins.tick();
               if (this.twins.health.merged) {
                  this.movement();
               }
            } else {
               this.movement();
            }

            if (this.def.id.equals("kragh")) {
               this.rageTick();
            }

            if (this.tick % 20L == 0L && this.body.rigged()) {
               this.body.look(this.nearestTarget());
            }

            this.body.follow(this.bodyFeet(), this.boss.getBodyYaw(), this.tick);
            if (this.flying()) {
               this.contact();
            }

            Iterator<Attacks.Cast> it = this.casts.iterator();

            while (it.hasNext()) {
               if (it.next().tick()) {
                  it.remove();
               }
            }

            if (this.tick >= this.nextAttack && this.casts.stream().noneMatch(Attacks.Cast::blocking)) {
               this.chooseAttack();
            }
         }
      }
   }

   void start() {
      this.spawnBoss(this.ground.center());
      if (Sovereigns.supports(this.def.id)) {
         this.sovereign = new Sovereigns(this);
      }

      if (this.def.id.equals("twin_wardens")) {
         this.twins = new TwinWardens(this);
      }

      this.scene = new BossScene(this);
      if (this.def.id.equals("kragh")) {
         this.rageMeter = WProps.block(this, this.boss.getLocation().add(0.0, 2.4, 0.0), Material.REDSTONE_BLOCK, 0.1F);
      }

      this.enterPhase(0, false);
      if (this.test) {
         this.spawnDummy();
      }

      this.say("intro");
      Voice.music(this.ground.center(), this.def.id, true);
      Location c = this.ground.center();
      World w = c.getWorld();
      w.spawnParticle(Particle.EXPLOSION_EMITTER, c, 2, 1.0, 1.0, 1.0, 0.0, null, true);
      w.spawnParticle(Particle.FLASH, c.clone().add(0.0, 2.0, 0.0), 1, 0.0, 0.0, 0.0, 0.0, this.color, true);
      WFx.sound(c, Sound.ENTITY_WITHER_SPAWN, 5.0F, 0.6F);
      WFx.sound(c, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 5.0F, 0.5F);

      for (Player p : this.near()) {
         p.showTitle(
            Title.title(
               this.name(true),
               Component.text(this.def.title == null ? "" : this.def.title, TextColor.color(15261904)),
               Times.times(Duration.ofMillis(300L), Duration.ofSeconds(3L), Duration.ofMillis(800L))
            )
         );
      }
   }

   boolean shadowDefend(EntityDamageEvent event) {
      if ("aurelion".equals(this.def.id) && this.shadowOwner != null) {
         Entity cause = event.getDamageSource().getCausingEntity();
         if (cause instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            cause = shooter;
         }

         if (cause instanceof LivingEntity attacker && Targets.canHit(this.shadowOwner, attacker)) {
            Vector incoming = attacker.getLocation().toVector().subtract(this.boss.getLocation().toVector()).setY(0);
            if (event.getDamageSource().getDirectEntity() instanceof Projectile pr) {
               incoming = pr.getVelocity().multiply(-1).setY(0);
            }

            boolean frontal = incoming.lengthSquared() > 0.001 && incoming.normalize().dot(Attacks.Cast.flat(this.boss.getLocation().getDirection())) > 0.35;
            if (this.counterTicks > 0 || this.phase < 2 && frontal) {
               event.setCancelled(true);
               WFx.sound(this.boss.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.8F, this.counterTicks > 0 ? 1.6F : 0.6F);
               if (this.counterTicks > 0 && this.lastContact.getOrDefault(attacker.getUniqueId(), -100L) <= this.tick - 20L) {
                  this.lastContact.put(attacker.getUniqueId(), this.tick);
                  this.hit(attacker, 24.0);
                  Damage.knock(attacker, this.boss.getLocation(), 0.9, 0.3);
               }

               return true;
            } else {
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   void shadowHurt(double fraction) {
      if (this.shadowOwner != null && "kragh".equals(this.def.id) && Double.isFinite(fraction) && fraction > 0.0) {
         this.rage = Math.min(100.0, this.rage + 2.0 + fraction * 500.0);
      }
   }

   private void spawnBoss(Location at) {
      EntityType type;
      try {
         type = EntityType.valueOf(this.def.base.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var5) {
         type = this.flying() ? EntityType.GHAST : EntityType.IRON_GOLEM;
      }

      Location spawnAt = this.flying() ? at.clone().add(0.0, 6.0, 0.0) : at.clone();
      Entity e = at.getWorld().spawnEntity(spawnAt, type, SpawnReason.CUSTOM, en -> this.setup((LivingEntity)en));
      this.boss = (LivingEntity)e;
      this.hover = spawnAt.clone();
      if (this.body != null) {
         this.body.remove();
      }

      this.body = Body.of(this.def.id, this.color);
      this.body.spawn(this.bodyFeet(), this.boss);
   }

   private void setup(LivingEntity e) {
      if (this.practice || this.test) {
         e.getPersistentDataContainer().set(BossReserve.PRACTICE, PersistentDataType.BYTE, (byte)1);
      }

      e.getPersistentDataContainer().set(WorldBossModule.BOSS_KEY, PersistentDataType.STRING, this.def.id);
      e.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, "worldboss_" + this.def.id);
      e.addScoreboardTag("eventyr_worldboss");
      e.setPersistent(false);
      e.setInvisible(true);
      e.setSilent(true);
      e.setCanPickupItems(false);
      e.customName(this.name(false));
      e.setCustomNameVisible(false);
      MobModule.base(e, Attribute.MAX_HEALTH, 1000.0);
      e.setHealth(1000.0);
      MobModule.base(e, Attribute.SCALE, this.def.scale);
      MobModule.base(e, Attribute.KNOCKBACK_RESISTANCE, 1.0);
      MobModule.base(e, Attribute.ARMOR, 0.0);
      MobModule.base(e, Attribute.FOLLOW_RANGE, 48.0);
      EntityEquipment eq = e.getEquipment();
      if (eq != null) {
         eq.clear();
      }

      if (e instanceof Mob m) {
         m.setRemoveWhenFarAway(false);
         if (this.reserveFighter) {
            Bukkit.getMobGoals().removeAllGoals(m);
         } else {
            Bukkit.getMobGoals().removeAllGoals(m, GoalType.TARGET);
         }

         if (this.flying()) {
            m.setAI(false);
            m.setGravity(false);
         }
      }

      this.updateStats(e);
   }

   private boolean flying() {
      return this.def.flying || this.def.id.equals("vespera") && this.phase >= 3;
   }

   private void updateStats(LivingEntity e) {
      if (this.def.id.equals("vespera")) {
         e.setAI(!this.flying());
         e.setGravity(!this.flying());
      }

      double speed = this.def.speed * this.phaseDef().speed_mult;
      if (this.def.id.equals("kragh")) {
         speed *= 1.0 + this.rage * 0.003;
      }

      if (!this.flying()) {
         MobModule.speed(e, this.rooted > 0 ? 0.0 : speed);
      }

      boolean scripted = this.def.id.equals("aurelion") || this.def.id.equals("kragh") || this.def.id.equals("twin_wardens");
      MobModule.base(e, Attribute.ATTACK_DAMAGE, scripted ? 0.0 : this.def.damage * this.mult());
      if (scripted && e instanceof Zombie z) {
         z.setShouldBurnInDay(false);
      }
   }

   LivingEntity spawnProxy(Location at) {
      if (this.shadowOwner != null) {
         if (!ShadowArmy.allowedPosition(this.shadowOwner, at)) {
            at = this.boss.getLocation();
         }

         return (LivingEntity)this.world().spawnEntity(at, EntityType.ZOMBIE, SpawnReason.CUSTOM, e -> {
            LivingEntity proxy = (LivingEntity)e;
            ShadowArmy.link(proxy, this.boss);
            proxy.setPersistent(false);
            proxy.setInvisible(true);
            proxy.setSilent(true);
            proxy.setCanPickupItems(false);
            MobModule.base(proxy, Attribute.MAX_HEALTH, 1000.0);
            proxy.setHealth(1000.0);
            MobModule.base(proxy, Attribute.SCALE, this.boss.getAttribute(Attribute.SCALE).getValue());
            MobModule.base(proxy, Attribute.ATTACK_DAMAGE, 0.0);
            if (proxy instanceof Zombie zombie) {
               zombie.setShouldBurnInDay(false);
            }
         });
      } else {
         return (LivingEntity)this.world().spawnEntity(at, EntityType.ZOMBIE, SpawnReason.CUSTOM, e -> this.setup((LivingEntity)e));
      }
   }

   boolean owns(Entity e) {
      return this.boss != null && this.boss.equals(e) || this.twins != null && this.twins.owns(e) || this.sovereign != null && this.sovereign.owns(e);
   }

   Sovereigns sovereign() {
      return this.sovereign;
   }

   void addCast(Attacks.Cast cast) {
      this.casts.add(cast);
   }

   TwinWardens twins() {
      return this.twins;
   }

   double rage() {
      return this.rage;
   }

   void counter(int ticks) {
      this.counterTicks = ticks;
   }

   void forcePhase(int index) {
      if (index > this.phase) {
         this.enterPhase(index, true);
      }
   }

   void replaceBody(String id) {
      if (this.body != null) {
         this.body.remove();
      }

      this.body = Body.of(id, this.color);
      this.body.spawn(this.boss.getLocation(), this.boss);
      this.body.stage(this.phase);
   }

   void restoreTime(Player p) {
      if (this.scene != null) {
         this.scene.restore(p.getUniqueId());
      }
   }

   void cancelAttacks() {
      this.casts.forEach(Attacks.Cast::cancel);
      this.casts.clear();
      this.mover = null;
      this.counterTicks = 0;
      this.body.windup(0.0F);
      this.body.lowerWindup(0.0F);
   }

   private void spawnDummy() {
      Location at = this.ground.center().add(6.0, 0.0, 0.0);
      this.dummy = at.getWorld().spawn(at, Zombie.class, z -> {
         z.setPersistent(false);
         z.setAI(false);
         z.setSilent(true);
         z.addScoreboardTag("eventyr_worldboss");
         z.getPersistentDataContainer().set(MobModule.DUMMY, PersistentDataType.BYTE, (byte)1);
         MobModule.base(z, Attribute.MAX_HEALTH, 1000.0);
         z.setHealth(1000.0);
         z.setGlowing(true);
         z.customName(Component.text("World boss test dummy"));
      });
   }

   void cleanup() {
      this.over = true;
      if (this.sovereign != null) {
         this.sovereign.cleanup();
      }

      if (this.scene != null) {
         this.scene.restoreAll();
      }

      if (this.twins != null) {
         this.twins.cleanup();
      }

      for (Attacks.Cast c : this.casts) {
         c.cancel();
      }

      this.casts.clear();

      for (Display d : this.props) {
         d.remove();
      }

      this.props.clear();
      this.deathShards.clear();
      if (this.body != null) {
         this.body.remove();
      }

      if (this.boss != null) {
         this.boss.remove();
      }

      if (this.dummy != null) {
         this.dummy.remove();
      }

      for (UUID u : this.minions) {
         Entity m = Bukkit.getEntity(u);
         if (m != null) {
            m.remove();
         }
      }

      this.minions.clear();

      for (UUID ux : this.viewers) {
         Player p = Bukkit.getPlayer(ux);
         if (p != null) {
            p.hideBossBar(this.bar);
         }
      }

      this.viewers.clear();
      if (this.shadowOwner == null) {
         Voice.music(this.ground.center(), this.def.id, false);
      }
   }

   void escape() {
      if (!this.over) {
         this.say("escape");
         Location at = this.boss != null && this.boss.isValid() ? this.boss.getLocation() : this.ground.center();
         World w = at.getWorld();

         for (int i = 0; i < 6; i++) {
            w.spawnParticle(Particle.CLOUD, at.clone().add(0.0, i * 2, 0.0), 12, 1.2, 0.6, 1.2, 0.05, null, true);
         }

         WFx.sound(at, Sound.ENTITY_PHANTOM_FLAP, 4.0F, 0.4F);
         WFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 3.0F, 0.6F);
         this.cleanup();
      }
   }

   boolean over() {
      return this.over;
   }

   LivingEntity boss() {
      return this.boss;
   }

   World world() {
      return this.ground.world();
   }

   Body body() {
      return this.body;
   }

   int participants() {
      return this.participants;
   }

   long now() {
      return this.tick;
   }

   double mult() {
      return this.shadowOwner != null
         ? this.shadowDamageMultiplier
         : (1.0 + (this.def.damage_per_player == null ? this.scaling.damage_per_player : this.def.damage_per_player) * (this.participants - 1))
            * (this.empowered ? 1.15 : 1.0);
   }

   WorldBossDef.Phase phaseDef() {
      return this.def.phases.get(Math.max(0, this.phase));
   }

   List<LivingEntity> targets() {
      if (this.shadowOwner != null) {
         return Targets.near(this.shadowOwner, this.boss.getLocation(), 36.0);
      } else {
         List<LivingEntity> out = new ArrayList<>();

         for (Player p : this.world().getPlayers()) {
            if (!p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && this.ground.inside(p.getLocation())) {
               out.add(p);
            }
         }

         if (this.dummy != null && this.dummy.isValid()) {
            out.add(this.dummy);
         }

         return out;
      }
   }

   LivingEntity randomTarget() {
      if (this.shadowOwner != null && this.boss instanceof Mob mob && mob.getTarget() != null && Targets.canHit(this.shadowOwner, mob.getTarget())) {
         return mob.getTarget();
      } else {
         List<LivingEntity> t = this.targets();
         return t.isEmpty() ? null : t.get(this.rnd.nextInt(t.size()));
      }
   }

   void hit(LivingEntity t, double base) {
      if (this.boss != null && t.isValid() && Targets.canHit(this.boss, t)) {
         Damage.deal(this.boss, t, base * this.mult(), DamageType.MOB_ATTACK);
         if (this.def.id.equals("aurelion") && this.phase >= 3) {
            t.setFireTicks(Math.max(t.getFireTicks(), 60));
         }

         if (t == this.dummy) {
            this.dummy.setHealth(1000.0);
         }
      }
   }

   double floorAt(Location l) {
      Location c = this.ground.center();
      Location s = this.ground.stand((int)Math.floor(l.getX() - c.getBlockX()), (int)Math.floor(l.getZ() - c.getBlockZ()));
      return s == null ? c.getY() : s.getY();
   }

   boolean grounded(LivingEntity t) {
      return t instanceof Player p && p.isFlying() ? false : t.getLocation().getY() - this.floorAt(t.getLocation()) < 0.9;
   }

   int displayRoom() {
      int used = this.displayCount();
      return Math.max(0, 24 - used);
   }

   void track(Display d) {
      this.props.add(d);
      this.peakDisplays = Math.max(this.peakDisplays, this.displayCount());
   }

   private int displayCount() {
      return (this.body == null ? 0 : this.body.count())
         + (this.twins == null ? 0 : this.twins.displays())
         + (this.sovereign == null ? 0 : this.sovereign.displays())
         + this.props.size();
   }

   void untrack(Display d) {
      this.props.remove(d);
      d.remove();
   }

   void root(int ticks) {
      this.rooted = Math.max(this.rooted, ticks);
      if (this.boss != null && !this.flying()) {
         MobModule.speed(this.boss, 0.0);
         if (this.boss instanceof Mob m) {
            m.getPathfinder().stopPathfinding();
         }
      }
   }

   boolean rooted() {
      return this.rooted > 0;
   }

   double mythicHealth() {
      return this.maxHp;
   }

   double mythicRawDamage(double amount) {
      return amount / (1.0 - Math.max(0.0, Math.min(0.8, this.def.armor))) / (this.perched() ? 1.0 + this.groundedBonus : 1.0);
   }

   void mythicSlice(Player caster, double fraction) {
      this.mythicSlice(caster, this.boss, fraction);
   }

   void mythicSlice(Player caster, LivingEntity proxy, double fraction) {
      if (this.boss != null && !this.over && this.dying < 0) {
         double pool = this.twins != null && !this.twins.health.merged ? this.maxHp / 2.0 : this.maxHp;
         MythicLocks.exactHit(caster, proxy, pool * Math.max(0.0, Math.min(0.4, fraction)));
      }
   }

   void move(WorldBossFight.Mover m) {
      this.mover = m;
   }

   void setHover(Location l) {
      this.hover = l.clone();
   }

   Location hover() {
      return this.hover;
   }

   void ground(int ticks, double bonus) {
      this.groundedTicks = ticks;
      this.groundedBonus = bonus;
   }

   boolean perched() {
      return this.groundedTicks > 0;
   }

   void hint(String key, String text) {
      if (this.hinted.add(key)) {
         for (LivingEntity t : this.targets()) {
            if (t instanceof Player p) {
               p.sendMessage(Component.text("  » " + text, TextColor.color(12572927)));
            }
         }
      }
   }

   void actionBar(String text, TextColor c) {
      for (LivingEntity t : this.targets()) {
         if (t instanceof Player p) {
            p.sendActionBar(Component.text(text, c));
         }
      }
   }

   int minionCount() {
      this.minions.removeIf(u -> {
         Entity e = Bukkit.getEntity(u);
         return e == null || e.isDead() || !e.isValid();
      });
      return this.minions.size();
   }

   void addMinion(LivingEntity e) {
      if (this.shadowOwner != null) {
         if (MythicModule.shadowMinion(this.boss, e)) {
            this.minions.add(e.getUniqueId());
         }
      } else {
         this.minions.add(e.getUniqueId());
         e.setPersistent(false);
         e.addScoreboardTag("eventyr_worldboss");
         MobModule.markSummoned(e);
         if (e instanceof Mob m) {
            m.setRemoveWhenFarAway(false);
            LivingEntity t = this.randomTarget();
            if (t != null) {
               m.setTarget(t);
            }
         }
      }
   }

   boolean isMinion(Entity e) {
      return this.minions.contains(e.getUniqueId());
   }

   void tick() {
      if (!this.over) {
         if (this.dying >= 0 || this.twins == null || !this.twins.timeStopped()) {
            if (this.boss == null || this.dying >= 0 || !MythicControl.disabled(this.boss)) {
               this.tick++;
               if (this.dying >= 0) {
                  this.dyingTick();
               } else {
                  if (this.boss == null || !this.boss.isValid() || this.boss.isDead()) {
                     if (this.respawns++ >= 3) {
                        this.end.ended(this, false, null);
                        return;
                     }

                     this.spawnBoss(this.ground.center());
                  }

                  if (this.tick % 20L == 0L) {
                     this.countParticipants();
                  }

                  if (this.sovereign != null) {
                     this.sovereign.tick();
                  }

                  if (this.counterTicks > 0) {
                     this.counterTicks--;
                  }

                  if (this.rooted > 0 && --this.rooted == 0 && this.boss != null) {
                     this.updateStats(this.boss);
                  }

                  if (this.invulnerable > 0) {
                     this.invulnerable--;
                  }

                  if (this.groundedTicks > 0) {
                     this.groundedTicks--;
                  }

                  if (this.twins != null) {
                     this.twins.tick();
                     this.hp = this.twins.health.total() * this.maxHp;
                     if (this.twins.health.merged) {
                        this.movement();
                     }
                  } else {
                     this.movement();
                  }

                  if (this.tick % 40L == 0L
                     && !this.body.valid()
                     && (this.twins == null || this.twins.health.merged || this.twins.health.fraction(0) > 0.0)
                     && (this.sovereign == null || this.sovereign.primaryAlive())) {
                     this.body.spawn(this.bodyFeet(), this.boss);
                  }

                  if (this.tick % 20L == 0L && this.body.rigged()) {
                     this.body.look(this.nearestTarget());
                  }

                  this.body.follow(this.bodyFeet(), this.boss.getBodyYaw(), this.tick);
                  if (this.scene != null) {
                     this.scene.tick(-1);
                  }

                  if (this.def.id.equals("kragh")) {
                     this.rageTick();
                  }

                  if (this.def.id.equals("aurelion") && this.phase > 0 && this.tick % 4L == 0L) {
                     Location halo = this.boss.getLocation().add(0.0, 3.5, 0.0);
                     this.world().spawnParticle(this.phase >= 3 ? Particle.FLAME : Particle.END_ROD, halo, 3 + this.phase * 2, 0.9, 0.9, 0.2, 0.04, null, true);
                  }

                  if (this.flying()) {
                     this.idleFx();
                     this.contact();
                  }

                  int want = this.phaseFor(this.hp / this.maxHp);
                  if (this.twins != null && !this.twins.health.merged) {
                     want = Math.min(1, want);
                  }

                  if (want > this.phase) {
                     this.enterPhase(want, true);
                  }

                  if (!this.lowSaid && this.hp / this.maxHp < 0.15) {
                     this.lowSaid = true;
                     this.say("low_health");
                  }

                  Iterator<Attacks.Cast> it = this.casts.iterator();

                  while (it.hasNext()) {
                     Attacks.Cast c = it.next();

                     boolean done;
                     try {
                        done = c.tick();
                     } catch (RuntimeException var6) {
                        Eventyr.get().getLogger().warning("World boss attack " + c.def.id + " threw: " + var6);
                        c.cancel();
                        done = true;
                     }

                     if (done) {
                        it.remove();
                     }
                  }

                  if (this.tick >= this.nextAttack
                     && this.invulnerable == 0
                     && (this.twins == null || this.twins.canAttack())
                     && this.casts.stream().noneMatch(Attacks.Cast::blocking)) {
                     this.chooseAttack();
                  }

                  if (this.tick % 5L == 0L) {
                     this.updateBar();
                  }

                  if (this.tick % 40L == 0L) {
                     this.minionCount();
                  }

                  if (this.test) {
                     this.testTick();
                  }

                  this.peakDisplays = Math.max(this.peakDisplays, this.displayCount());
               }
            }
         }
      }
   }

   private void rageTick() {
      this.rage = Math.max(0.0, this.rage - 0.015);
      if (this.tick % 20L == 0L) {
         this.updateStats(this.boss);
      }

      Vector forward = Attacks.Cast.flat(this.boss.getLocation().getDirection());
      Vector right = new Vector(-forward.getZ(), 0.0, forward.getX());
      Location chest = this.boss.getLocation().add(forward.multiply(0.53)).add(0.0, 2.4, 0.0);
      Location begin = chest.clone().subtract(right.clone().multiply(0.7));
      WProps.beam(this.rageMeter, begin, begin.clone().add(right.multiply(Math.max(0.01, this.rage / 100.0 * 1.4))), 0.14F);
      if (this.tick % 4L == 0L) {
         this.world()
            .spawnParticle(
               Particle.DUST, chest, 1 + (int)(this.rage / 15.0), 0.32, 0.25, 0.05, 0.0, WFx.dust(Color.fromRGB(255, (int)(150.0 - this.rage), 35), 1.7F), true
            );
      }

      if (this.invulnerable <= 0) {
         if (this.lowerStrike == 0L) {
            this.lowerStrike = this.tick + 75L;
         }

         long left = this.lowerStrike - this.tick;
         this.body.lowerWindup(left <= 18L ? 1.0F : 0.0F);
         if (left <= 18L && left > 0L && this.tick % 5L == 0L) {
            WFx.sound(chest, Sound.BLOCK_ANVIL_PLACE, 0.8F, 0.5F + (float)(18L - left) / 20.0F);
         }

         if (left <= 0L) {
            Location at = this.boss.getLocation();

            for (LivingEntity target : this.targets()) {
               if (Attacks.Cast.flatDist(target.getLocation(), at) < 4.5 && this.grounded(target)) {
                  this.hit(target, 12 + this.phase * 2);
                  Damage.knock(target, at, 0.65, 0.45);
               }
            }

            WFx.ring(this.world(), at.clone().add(0.0, 0.15, 0.0), 4.5, WFx.dust(this.color, 2.0F), 22);
            WFx.sound(at, Sound.BLOCK_ANVIL_LAND, 2.0F, 0.6F);
            this.lowerStrike = this.tick + (long)(75.0 - this.rage * 0.27);
         }
      }
   }

   private void contact() {
      if (this.tick % 10L == 0L && this.boss != null && this.boss.isValid() && this.dying < 0) {
         Location at = this.boss.getLocation();
         double reach = this.boss.getWidth() / 2.0 + 1.6;

         for (LivingEntity t : this.targets()) {
            Location tl = t.getLocation();
            double dy = tl.getY() - at.getY();
            if (!(dy < -4.5)
               && !(dy > this.boss.getHeight() + 1.0)
               && !(Attacks.Cast.flatDist(tl, at) > reach)
               && this.lastContact.getOrDefault(t.getUniqueId(), -100L) <= this.tick - 20L) {
               this.lastContact.put(t.getUniqueId(), this.tick);
               this.hit(t, this.def.damage);
               Damage.knock(t, at, 0.8, 0.35);
               this.world().spawnParticle(Particle.ELECTRIC_SPARK, tl.clone().add(0.0, 1.0, 0.0), 12, 0.4, 0.6, 0.4, 0.1, null, true);
            }
         }
      }
   }

   private Location bodyFeet() {
      Location l = this.boss.getLocation();
      if (this.def.id.equals("kaelthyr")) {
         l.add(0.0, 0.9, 0.0);
      }

      return l;
   }

   private void idleFx() {
      World w = this.world();
      Location l = this.boss.getLocation();
      if (this.tick % 6L == 0L) {
         if (!this.def.id.equals("kaelthyr") && !this.def.id.equals("shrike_galewing")) {
            w.spawnParticle(Particle.SQUID_INK, l.clone().add(0.0, 0.4, 0.0), 3, 0.6, 0.2, 0.6, 0.01, null, true);
            w.spawnParticle(Particle.REVERSE_PORTAL, l.clone().add(0.0, 4.5, -0.9), 4, 1.0, 1.0, 0.1, 0.02, null, true);
         } else {
            w.spawnParticle(Particle.ELECTRIC_SPARK, l.clone().add(0.0, 1.0, 0.0), 4, 2.5, 0.5, 1.5, 0.05, null, true);
            if (this.tick % 60L == 0L) {
               w.spawnParticle(Particle.CLOUD, l.clone().add(0.0, 0.5, 0.0), 10, 3.0, 0.3, 2.0, 0.02, null, true);
            }
         }
      }
   }

   private void movement() {
      Location c = this.ground.center();
      if (!this.flying() && this.mover != null) {
         Location next = this.mover.next(this.tick);
         if (next != null) {
            this.boss.teleport(next);
            this.boss.setBodyYaw(next.getYaw());
            this.boss.setVelocity(new Vector());
            return;
         }

         this.mover = null;
      }

      if (!this.flying()) {
         if (this.tick % 10L == 0L) {
            Location l = this.boss.getLocation();
            double dx = l.getX() - c.getX();
            double dz = l.getZ() - c.getZ();
            if (dx * dx + dz * dz > (this.ground.radius() - 1.5) * (this.ground.radius() - 1.5) || l.getY() < c.getY() - 3.0) {
               this.world().spawnParticle(Particle.CLOUD, l, 30, 1.0, 1.0, 1.0, 0.1, null, true);
               this.boss.teleport(c);
               WFx.sound(c, Sound.ENTITY_ENDERMAN_TELEPORT, 2.0F, 0.5F);
            }
         }

         if (this.tick % 20L == 0L && this.boss instanceof Mob m) {
            LivingEntity cur = m.getTarget();
            List<LivingEntity> ts = this.targets();
            if (cur == null || !ts.contains(cur) || this.shadowOwner == null && this.rnd.nextInt(5) == 0) {
               LivingEntity best = null;
               double bd = Double.MAX_VALUE;

               for (LivingEntity t : ts) {
                  double d = t.getLocation().distanceSquared(this.boss.getLocation());
                  if (d < bd) {
                     bd = d;
                     best = t;
                  }
               }

               if (this.rnd.nextInt(4) == 0 && !ts.isEmpty()) {
                  best = ts.get(this.rnd.nextInt(ts.size()));
               }

               m.setTarget(best);
            }

            if (this.reserveFighter) {
               LivingEntity aim = m.getTarget();
               if (!this.rooted() && aim != null && this.boss.getLocation().distanceSquared(aim.getLocation()) > 16.0) {
                  m.getPathfinder().moveTo(aim);
               } else {
                  m.getPathfinder().stopPathfinding();
               }
            }
         }
      } else {
         Location want;
         if (this.mover != null) {
            want = this.mover.next(this.tick);
            if (want == null) {
               this.mover = null;
            }
         } else {
            want = null;
         }

         if (want == null) {
            LivingEntity tx = this.nearestTarget();
            if (!this.def.id.equals("kaelthyr") && !this.def.id.equals("shrike_galewing")) {
               if (tx != null && this.hover.distanceSquared(tx.getLocation()) > 25.0 && this.tick % 40L == 0L) {
                  Vector away = this.hover.toVector().subtract(tx.getLocation().toVector()).setY(0);
                  if (away.lengthSquared() < 0.001) {
                     away = new Vector(1, 0, 0);
                  }

                  Location goal = tx.getLocation().add(away.normalize().multiply(3.5));
                  goal.setY(this.floorAt(goal) + (this.def.id.equals("vespera") && this.phase >= 3 ? 4.0 : 1.0));
                  Location c2 = goal.clone();
                  if (this.ground.inside(c2)) {
                     this.hover = c2;
                  }
               }

               want = this.hover.clone().add(0.0, Math.sin(this.tick * 0.08) * 0.25, 0.0);
            } else if (this.perched()) {
               want = c.clone();
            } else {
               this.orbit = this.orbit + 0.012 * this.phaseDef().speed_mult;
               want = c.clone().add(Math.cos(this.orbit) * 9.0, 4.2 + Math.sin(this.tick * 0.05) * 0.8, Math.sin(this.orbit) * 9.0);
            }
         }

         Location curx = this.boss.getLocation();
         Vector step = want.toVector().subtract(curx.toVector());
         double max = this.mover != null ? 2.0 : 0.35 * this.phaseDef().speed_mult;
         PotionEffect slow = this.boss.getPotionEffect(PotionEffectType.SLOWNESS);
         if (slow != null) {
            max *= Math.max(0.2, 1.0 - 0.15 * (slow.getAmplifier() + 1));
         }

         if (step.length() > max) {
            step.normalize().multiply(max);
         }

         Location next = curx.clone().add(step);
         LivingEntity look = this.nearestTarget();
         float yaw = curx.getYaw();
         if (look != null) {
            Vector d = look.getLocation().toVector().subtract(next.toVector());
            if (d.lengthSquared() > 0.01) {
               yaw = (float)Math.toDegrees(Math.atan2(-d.getX(), d.getZ()));
            }
         } else if (step.lengthSquared() > 0.001) {
            yaw = (float)Math.toDegrees(Math.atan2(-step.getX(), step.getZ()));
         }

         next.setYaw(yaw);
         next.setPitch(0.0F);
         this.boss.teleport(next);
         this.boss.setBodyYaw(yaw);
         this.boss.setVelocity(new Vector());
      }
   }

   LivingEntity nearestTarget() {
      if (this.shadowOwner != null && this.boss instanceof Mob mob && mob.getTarget() != null && Targets.canHit(this.shadowOwner, mob.getTarget())) {
         return mob.getTarget();
      } else {
         LivingEntity best = null;
         double bd = Double.MAX_VALUE;

         for (LivingEntity t : this.targets()) {
            double d = t.getLocation().distanceSquared(this.boss.getLocation());
            if (d < bd) {
               bd = d;
               best = t;
            }
         }

         return best;
      }
   }

   private void countParticipants() {
      long now = this.tick;
      int n = 0;

      for (long s : this.seen.values()) {
         if (now - s < 1200L) {
            n++;
         }
      }

      n = Math.max(this.participants, Math.max(1, Math.min(this.scaling.max_players, n)));
      if (this.test) {
         n = Math.max(n, 3);
      }

      if (n != this.participants) {
         double frac = this.hp / this.maxHp;
         this.participants = n;
         if (!this.def.gear_aware) {
            this.maxHp = this.def.health
               * (1.0 + (this.def.health_per_player == null ? this.scaling.health_per_player : this.def.health_per_player) * (n - 1))
               * (this.empowered ? 1.3 : 1.0) * dk.ondskabensherre.eventyr.boss.BossHealth.mult();
         }

         this.hp = Math.max(1.0, frac * this.maxHp);
         if (this.boss != null) {
            this.updateStats(this.boss);
         }
      }

      if (this.def.gear_aware) {
         for (UUID id : this.damage.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !p.isDead() && p.getWorld().equals(this.world()) && this.ground.inside(p.getLocation())) {
               this.sizeFor(p);
            }
         }
      }

      if (!this.test && this.targets().isEmpty() && now > 1200L && this.seen.values().stream().allMatch(sx -> now - sx > 1200L) && this.hp < this.maxHp) {
         this.hp = Math.min(this.maxHp, this.hp + this.maxHp * 0.04);
      }
   }

   private int phaseFor(double frac) {
      int idx = 0;

      for (int i = 0; i < this.def.phases.size(); i++) {
         if (frac <= this.def.phases.get(i).hp_below) {
            idx = i;
         }
      }

      return idx;
   }

   private void enterPhase(int index, boolean announce) {
      this.phase = index;
      this.body.stage(index);
      if (this.def.id.equals("tidewrought_leviathan") || this.def.id.equals("ashen_colossus")) {
         this.world().playSound(this.ground.center(), "eventyr:boss." + this.def.id + ".phase_" + (index + 1),
            org.bukkit.SoundCategory.HOSTILE, 2f, 1f);
         if (!announce) this.body.playClip("phase_1");
      }
      if (this.sovereign != null) {
         this.sovereign.phase(index);
      }

      this.lowerStrike = 0L;
      WorldBossDef.Phase p = this.phaseDef();
      long t = this.tick + 40L;

      for (WorldBossDef.AttackDef a : p.attacks) {
         this.ready.put(a, t);
         t += 25 + this.rnd.nextInt(30);
      }

      this.nextAttack = this.tick + (announce ? 70 : 60);
      if (this.boss != null) {
         this.updateStats(this.boss);
      }

      if (announce) {
         this.invulnerable = 50;

         for (Attacks.Cast c : this.casts) {
            c.cancel();
         }

         this.casts.clear();
         this.say("phase_" + (index + 1));
         Location at = this.boss.getLocation();
         World w = this.world();
         w.spawnParticle(Particle.EXPLOSION_EMITTER, at.clone().add(0.0, 2.0, 0.0), 1, 0.0, 0.0, 0.0, 0.0, null, true);
         w.spawnParticle(Particle.FLASH, at.clone().add(0.0, 2.0, 0.0), 1, 0.0, 0.0, 0.0, 0.0, this.color, true);
         WFx.ring(w, at.clone().add(0.0, 0.3, 0.0), 6.0, WFx.dust(this.color, 2.4F), 48);
         WFx.sound(at, Sound.ENTITY_ENDER_DRAGON_GROWL, 4.0F, 0.6F);
         WFx.sound(at, Sound.ENTITY_WARDEN_ROAR, 3.0F, 0.7F);

         for (LivingEntity v : this.targets()) {
            if (v.getLocation().distanceSquared(at) < 64.0) {
               Damage.knock(v, at, 1.1, 0.35);
            }

            if (v instanceof Player pl) {
               pl.showTitle(
                  Title.title(
                     Component.text("Phase " + ROMAN[Math.min(index, ROMAN.length - 1)], TextColor.color(16765562)),
                     Component.text(p.name, TextColor.color(15261904)),
                     Times.times(Duration.ofMillis(200L), Duration.ofMillis(1800L), Duration.ofMillis(500L))
                  )
               );
            }
         }

         this.body.flap(1.0 + index * 0.25);
         this.body.phaseChange();
      }
   }

   private void chooseAttack() {
      List<LivingEntity> ts = this.targets();
      if (ts.isEmpty()) {
         this.nextAttack = this.tick + 40L;
      } else if (this.reserveFighter && ts.stream().noneMatch(t -> t.getLocation().distanceSquared(this.boss.getLocation()) <= 256.0)) {
         this.nextAttack = this.tick + 10L;
      } else {
         List<WorldBossDef.AttackDef> options = new ArrayList<>();

         for (WorldBossDef.AttackDef a : this.phaseDef().attacks) {
            if (this.ready.getOrDefault(a, 0L) <= this.tick
               && (this.flying() || !a.id.equals("dive") && !a.id.equals("perch"))
               && (!a.id.equals("minions") || this.minionCount() < this.def.max_minions)
               && (!this.perched() || !a.id.equals("dive") && !a.id.equals("perch"))) {
               options.add(a);
            }
         }

         if (options.isEmpty()) {
            this.nextAttack = this.tick + 10L;
         } else {
            WorldBossDef.AttackDef ax = options.get(this.rnd.nextInt(options.size()));
            Attacks.Cast c = Attacks.create(this, ax);
            double speed = this.phaseDef().speed_mult * (this.empowered ? 1.1 : 1.0);
            if (this.def.id.equals("kragh")) {
               speed *= 1.0 + this.rage * 0.004;
            }

            this.ready.put(ax, this.tick + Math.max(40L, Math.round(ax.cooldown / speed)) / (this.test ? 2 : 1));
            if (c == null) {
               this.nextAttack = this.tick + 20L;
            } else {
               this.casts.add(c);
               this.casted++;
               this.nextAttack = this.tick + Math.max(25L, Math.round((ax.telegraph + 30) / speed));
            }
         }
      }
   }

   private void updateBar() {
      double range = this.scaling.range;
      Location c = this.ground.center();
      Component title = this.name(true)
         .append(
            (Component)Component.text(
               "  ·  Phase " + ROMAN[Math.min(Math.max(0, this.phase), ROMAN.length - 1)] + ": " + this.phaseDef().name, TextColor.color(15261904)
            )
         );
      if (this.participants > 1) {
         title = title.append((Component)Component.text("  ·  " + this.participants + " fighters", TextColor.color(10526880)));
      }

      if (this.perched()) {
         title = title.append((Component)Component.text("  ·  GROUNDED", TextColor.color(16769126)));
      }

      if (this.def.id.equals("kragh")) {
         title = title.append((Component)Component.text("  Rage " + Math.round(this.rage) + "%", TextColor.color(16734013)));
      }

      this.bar.name(title);
      this.bar.progress((float)Math.max(0.0, Math.min(1.0, this.hp / this.maxHp)));
      Set<UUID> now = new HashSet<>();

      for (Player p : c.getWorld().getPlayers()) {
         if (p.getLocation().distanceSquared(c) <= range * range) {
            now.add(p.getUniqueId());
         }
      }

      for (UUID u : now) {
         if (this.viewers.add(u)) {
            Player px = Bukkit.getPlayer(u);
            if (px != null) {
               px.showBossBar(this.bar);
            }
         }
      }

      Iterator<UUID> it = this.viewers.iterator();

      while (it.hasNext()) {
         UUID ux = it.next();
         if (!now.contains(ux)) {
            Player px = Bukkit.getPlayer(ux);
            if (px != null) {
               px.hideBossBar(this.bar);
            }

            it.remove();
         }
      }
   }

   void onDamaged(EntityDamageEvent e) {
      if (this.dying < 0 && !this.over) {
         Player p = credit(e.getDamageSource().getCausingEntity());
         if (p == null && this.test && e.getDamageSource().getCausingEntity() instanceof Player) {
            p = (Player)e.getDamageSource().getCausingEntity();
         }

         if (p == null) {
            e.setCancelled(true);
         } else if (this.invulnerable > 0) {
            e.setCancelled(true);
            this.world().spawnParticle(Particle.ENCHANTED_HIT, this.boss.getLocation().add(0.0, this.boss.getHeight() / 2.0, 0.0), 8, 0.6, 0.6, 0.6, 0.2);
            p.playSound(p.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.8F, 0.6F);
         } else {
            if (this.def.gear_aware) {
               this.sizeFor(p);
            }

            if (this.def.id.equals("aurelion")) {
               Vector incoming = p.getLocation().toVector().subtract(this.boss.getLocation().toVector()).setY(0);
               if (e.getDamageSource().getDirectEntity() instanceof Projectile projectile) {
                  incoming = projectile.getVelocity().multiply(-1).setY(0);
               }

               boolean frontal = incoming.lengthSquared() > 0.001 && incoming.normalize().dot(Attacks.Cast.flat(this.boss.getLocation().getDirection())) > 0.35;
               if (this.counterTicks > 0 || this.phase < 2 && frontal) {
                  e.setCancelled(true);
                  p.playSound(p.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0F, this.counterTicks > 0 ? 1.6F : 0.6F);
                  this.hint("sun_guard", "Flank Aurelion's shield. Stop attacking while his counter stance glows!");
                  if (this.counterTicks > 0 && p.getWorld() == this.world() && this.ground.inside(p.getLocation())) {
                     if (this.lastContact.getOrDefault(p.getUniqueId(), -100L) <= this.tick - 20L) {
                        this.lastContact.put(p.getUniqueId(), this.tick);
                        this.hit(p, 24.0);
                        Damage.knock(p, this.boss.getLocation(), 0.9, 0.3);
                     }

                     this.world().spawnParticle(Particle.FLASH, this.boss.getLocation().add(0.0, 2.0, 0.0), 1, 0.0, 0.0, 0.0, 0.0, this.color, true);
                  }

                  return;
               }
            }

            double amount = e.getFinalDamage() * (1.0 - Math.max(0.0, Math.min(0.8, this.def.armor)));
            if (!Damage.isAbilityDamage()
               && e.getDamageSource().getDirectEntity() instanceof Player attacker
               && "apocalypse".equals(ItemModule.idOf(attacker.getInventory().getItemInMainHand()))) {
               amount *= 0.5;
            }

            if (this.perched()) {
               amount *= 1.0 + this.groundedBonus;
            }

            if (this.sovereign != null) {
               amount = this.sovereign.damage(e.getEntity(), amount);
            }

            amount = this.twins == null ? Math.min(this.hp, amount) : this.twins.damage(e.getEntity(), amount);
            if (!(amount <= 0.0) && Double.isFinite(amount)) {
               if (this.twins == null) {
                  this.hp -= amount;
               } else {
                  this.hp = this.twins.health.total() * this.maxHp;
               }

               if (this.def.id.equals("kragh")) {
                  this.rage = Math.min(100.0, this.rage + 2.0 + amount / this.maxHp * 500.0);
               }

               this.damage.merge(p.getUniqueId(), amount, Double::sum);
               if (!this.practice && !this.test && this.shadowOwner == null)
                   dk.ondskabensherre.eventyr.mastery.WeaponMastery.bossDamage(p, e.getDamageSource().getDirectEntity(), amount);
               if (!ShadowArmy.shadowSource(e)) {
                  MythicModule.shadowContribution(p, this.boss);
               }

               if (e.getEntity() instanceof LivingEntity struck) {
                  CombatFeedback.show(p, struck, amount);
               }

               this.names.put(p.getUniqueId(), p.getName());
               this.seen.put(p.getUniqueId(), this.tick);
               e.setDamage(0.001);
               if (e.getEntity() instanceof LivingEntity proxy && proxy.isValid()) {
                  proxy.setHealth(Math.max(1.0, Math.min(999.0, 1000.0 * this.hp / this.maxHp)) + 0.001);
               }

               if (this.hp <= 0.0) {
                  this.hp = 0.0;
                  this.shadowVictory = ShadowArmy.shadowSource(e);
                  this.boss.getPersistentDataContainer().set(Keys.key("shadow_boss_snapshot"), PersistentDataType.STRING, new Gson().toJson(this.def));
                  MythicModule.worldBossFallen(this.boss, this.maxHp, this.def.damage * this.mult(), this.shadowVictory, p);
                  this.killer = p;
                  this.dying = 0;
                  if (this.sovereign != null) {
                     this.sovereign.cleanup();
                  }

                  if (this.twins != null) {
                     this.twins.cleanup();
                  }

                  if (this.boss instanceof Mob m) {
                     m.setAI(false);
                     this.boss.setGravity(false);
                     this.boss.setVelocity(new Vector());
                  }

                  this.casts.forEach(Attacks.Cast::cancel);
                  this.casts.clear();
                  this.say("death");
                  this.updateBar();
               }
            } else {
               e.setCancelled(true);
            }
         }
      } else {
         e.setCancelled(true);
      }
   }

   private void sizeFor(Player p) {
      if (this.powerSampled.getOrDefault(p.getUniqueId(), -100L) <= this.tick - 20L) {
         this.powerSampled.put(p.getUniqueId(), this.tick);
         List<LivingEntity> allies = new ArrayList<>();

         for (Entity e : this.world().getNearbyEntities(this.ground.center(), 64.0, 24.0, 64.0)) {
            if (e instanceof LivingEntity living && HydraPower.owner(living) != null) {
               allies.add(living);
            }
         }

         double wanted = this.progression.observe(p, allies, this.def.armor, this.def.health_per_player == null ? 0.5 : this.def.health_per_player)
            * (this.empowered ? 1.3 : 1.0) * dk.ondskabensherre.eventyr.boss.BossHealth.mult();
         if (!this.progressionSized || wanted > this.maxHp) {
            double fraction = this.hp / this.maxHp;
            this.maxHp = wanted;
            this.hp = Math.max(1.0, fraction * this.maxHp);
            this.progressionSized = true;
         }
      }
   }

   static Player credit(Entity e) {
      if (e instanceof Player p) {
         return p;
      } else if (e instanceof Projectile pr) {
         return pr.getShooter() instanceof Entity se ? credit(se) : null;
      } else if (e instanceof Tameable t && t.getOwnerUniqueId() != null) {
         return Bukkit.getPlayer(t.getOwnerUniqueId());
      } else {
         if (e != null) {
            String o = e.getPersistentDataContainer().get(Keys.key("owner"), PersistentDataType.STRING);
            if (o != null) {
               try {
                  return Bukkit.getPlayer(UUID.fromString(o));
               } catch (IllegalArgumentException var4) {
               }
            }
         }

         return null;
      }
   }

   private void dyingTick() {
      this.dying++;
      World w = this.world();
      Location at = this.boss != null && this.boss.isValid() ? this.boss.getLocation() : this.ground.center();
      this.body.windup(this.dying % 10 < 5 ? 1.0F : 0.3F);
      this.body.shatter(this.dying);
      if (this.scene != null) {
         this.scene.tick(this.dying);
      }

      this.body.follow(this.bodyFeet(), at.getYaw() + this.dying * 3, this.tick);
      if (this.dying == 40) {
         this.body.remove();
         String deathAt = this.def.id;

         Material shard = switch (deathAt) {
            case "nocthera" -> Material.CRYING_OBSIDIAN;
            case "kaelthyr" -> Material.SEA_LANTERN;
            case "gorrmoth" -> Material.MAGMA_BLOCK;
            case "aurelion" -> Material.GOLD_BLOCK;
            case "kragh" -> Material.NETHERITE_BLOCK;
            default -> Material.MOSSY_COBBLESTONE;
         };

         for (int i = 0; i < 6; i++) {
            BlockDisplay d = WProps.block(this, at.clone().add(0.0, 2.0, 0.0), shard, 0.6F);
            if (d != null) {
               this.deathShards.add(d);
            }
         }
      }

      if (this.dying > 40) {
         for (int ix = 0; ix < this.deathShards.size(); ix++) {
            BlockDisplay d = this.deathShards.get(ix);
            double angle = ix * Math.PI / 3.0;
            d.teleport(d.getLocation().add(Math.cos(angle) * 0.22, 0.23 - (this.dying - 40) * 0.025, Math.sin(angle) * 0.22));
            float size = Math.max(0.02F, 0.6F * (60 - this.dying) / 20.0F);
            d.setTransformationMatrix(new Matrix4f().rotateXYZ(this.dying * 0.15F, ix, this.dying * 0.1F).scale(size));
         }
      }

      if (this.dying % 6 == 0) {
         Location p = at.clone().add(this.rnd.nextGaussian() * 1.5, 1.0 + this.rnd.nextDouble() * 4.0, this.rnd.nextGaussian() * 1.5);
         w.spawnParticle(Particle.EXPLOSION, p, 2, 0.4, 0.4, 0.4, 0.0, null, true);
         w.spawnParticle(Particle.DUST, p, 12, 0.6, 0.6, 0.6, 0.0, WFx.dust(this.color, 2.5F), true);
         WFx.sound(p, Sound.ENTITY_GENERIC_EXPLODE, 2.0F, 0.6F + this.dying * 0.01F);
      }

      if (this.dying == 1) {
         this.body.die();
         WFx.sound(at, Sound.ENTITY_WITHER_DEATH, 4.0F, 0.7F);
         this.updateBar();
      }

      if (this.dying >= 60) {
         w.spawnParticle(Particle.EXPLOSION_EMITTER, at.clone().add(0.0, 2.0, 0.0), 3, 1.5, 1.5, 1.5, 0.0, null, true);
         w.spawnParticle(Particle.FLASH, at.clone().add(0.0, 2.0, 0.0), 1, 0.0, 0.0, 0.0, 0.0, this.color, true);
         w.spawnParticle(Particle.TOTEM_OF_UNDYING, at.clone().add(0.0, 2.0, 0.0), 60, 2.0, 2.0, 2.0, 0.6, null, true);
         WFx.sound(at, Sound.UI_TOAST_CHALLENGE_COMPLETE, 3.0F, 1.0F);
         Player k = this.killer;
         Location deathAt = at.clone();
         this.cleanup();
         this.lastDeath = deathAt;
         this.end.ended(this, true, k);
      }
   }

   Component name(boolean bold) {
      Component c = Component.text(
         (this.empowered ? "Empowered " : "") + this.def.displayName(), this.empowered ? TextColor.color(16765514) : TextColor.color(this.color.asRGB())
      );
      return bold ? c.decorate(TextDecoration.BOLD) : c;
   }

   void say(String key) {
      String line = this.def.line(key);
      if (line != null) {
         if (!this.test) {
            Component msg = Component.text(this.def.displayName() + ": ", TextColor.color(this.color.asRGB()))
               .decorate(TextDecoration.BOLD)
               .append(Component.text(line, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false).decorate(TextDecoration.ITALIC));

            for (Player p : this.near()) {
               p.sendMessage(msg);
            }
         }

         Voice.line(this.def.id, key, this.ground.center(), this.scaling.range);
      }
   }

   List<Player> near() {
      List<Player> out = new ArrayList<>();
      Location c = this.ground.center();

      for (Player p : c.getWorld().getPlayers()) {
         if (p.getLocation().distanceSquared(c) <= this.scaling.range * this.scaling.range
            && (!PracticeRules.owns(c) || PracticeRules.samePit(c, p.getLocation()))) {
            out.add(p);
         }
      }

      return out;
   }

   double health() {
      return this.hp;
   }

   double maxHealth() {
      return this.maxHp;
   }

   int phaseIndex() {
      return this.phase;
   }

   void testLength(int seconds) {
      this.testLength = Math.max(200L, seconds * 20L);
   }

   private void testTick() {
      if (this.dummy != null && this.dummy.isValid() && this.dummy.getHealth() < 500.0) {
         this.dummy.setHealth(1000.0);
      }

      int phases = this.def.phases.size();
      long per = Math.max(60L, (this.testLength - 120L) / phases);
      int want = (int)Math.min((long)(phases - 1), this.tick / per);
      if (this.twins != null) {
         if (want >= 2) {
            this.twins.mergeForTest();
         } else {
            this.forcePhase(want);
         }
      } else {
         if (want > this.phase) {
            this.hp = Math.min(this.hp, this.maxHp * this.def.phases.get(want).hp_below - 1.0);
         }
      }
   }

   private static net.kyori.adventure.bossbar.BossBar.Color barColor(String c) {
      try {
         return net.kyori.adventure.bossbar.BossBar.Color.valueOf(c == null ? "RED" : c.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var2) {
         return net.kyori.adventure.bossbar.BossBar.Color.RED;
      }
   }

   static PotionEffect effect(String name, int ticks) {
      String var3 = name == null ? "" : name.toUpperCase(Locale.ROOT);

      PotionEffectType t = switch (var3) {
         case "DARKNESS" -> PotionEffectType.DARKNESS;
         case "BLINDNESS" -> PotionEffectType.BLINDNESS;
         case "WEAKNESS" -> PotionEffectType.WEAKNESS;
         default -> PotionEffectType.SLOWNESS;
      };
      return new PotionEffect(t, ticks, 1, false, true, true);
   }

   static double rand(double a, double b) {
      return ThreadLocalRandom.current().nextDouble(a, b);
   }

   interface End {
      void ended(WorldBossFight var1, boolean var2, Player var3);
   }

   interface Mover {
      Location next(long var1);
   }
}
