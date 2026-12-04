package dk.ondskabensherre.eventyr.boss;

import com.destroystokyo.paper.entity.ai.GoalType;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.mob.Glow;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Damage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.Particle.DustOptions;
import org.bukkit.World.Environment;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.block.Block;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class BossFight {
   static final double HEALTH_CAP = 1024.0;
   private static final int ENRAGE_TICKS = 6000;
   private static final int MAX_MINIONS = 8;
   private static final double VIEW = 64.0;
   private static final double ARENA = 48.0;
   private static final double LEASH = 40.0;
   private static final NamespacedKey PHASE_SPEED = Keys.key("boss_phase_speed");
   private static final NamespacedKey PLANT = Keys.key("boss_plant");
   final BossModule module;
   final BossDef def;
   final LivingEntity boss;
   final Location home;
   final String altarKey;
   final boolean ascended;
   final boolean leash;
   final boolean resets;
   final boolean drops;
   final boolean test;
   final UUID summoner;
   double virtualMax;
   double hpScale;
   final double soloMax;
   final boolean partyScaling;
   private int party = 1;
   final List<BossDef.Phase> phases;
   final Map<UUID, Double> damage = new HashMap<>();
   final Set<UUID> hurt = new HashSet<>();
   final Set<UUID> seen = new HashSet<>();
   final List<LivingEntity> minions = new ArrayList<>();
   ItemStack refund;
   LivingEntity dummy;
   int testTicks;
   double dmgMult;
   int attacks;
   int fails;
   int minionsSpawned;
   int errors;
   int peakDisplays;
   final Map<String, Integer> failedIds = new TreeMap<>();
   String error;
   private final Color color;
   private final BossBar bar;
   private final Set<UUID> viewers = new HashSet<>();
   private final Map<UUID, Player> shownTo = new HashMap<>();
   private final Set<UUID> heardMusic = new HashSet<>();
   private final Map<String, Long> ownCooldowns = new HashMap<>();
   private final List<Chunk> tickets = new ArrayList<>();
   private BossBody body;
   private Telegraph pending;
   private String lastFailed;
   private long age;
   private long nextAttack = 60L;
   private long invulnUntil;
   private long phaseStart;
   private long lastKillLine = -1000L;
   private long musicAt;
   private int phase;
   private int empty;
   private boolean enraged;
   private boolean lowSaid;
   private boolean ended;
   private long netherRecoveryUntil;
   private EndCombat endCombat;
   private final Map<UUID, Double> gearPeaks = new java.util.LinkedHashMap<>();

   private boolean endDuel() {
      return this.def.gear_seconds > 0 || Set.of("vaelith", "vorun", "elysara").contains(this.def.id)
         || this.def.phases.stream().flatMap(p -> p.abilities.stream()).anyMatch(a -> a.id.startsWith("reserve_"));
   }

   BossFight(
      BossModule module,
      BossDef def,
      LivingEntity boss,
      Location home,
      String altarKey,
      boolean ascended,
      boolean leash,
      boolean resets,
      boolean drops,
      boolean test,
      UUID summoner,
      double soloMax,
      boolean partyScaling
   ) {
      this.module = module;
      this.def = def;
      this.boss = boss;
      this.home = home;
      this.altarKey = altarKey;
      this.ascended = ascended;
      this.leash = leash;
      this.resets = resets;
      this.drops = drops;
      this.test = test;
      this.summoner = summoner;
      this.soloMax = soloMax * BossHealth.mult();
      this.partyScaling = partyScaling;
      this.virtualMax = this.soloMax;
      this.hpScale = Math.min(1.0, 1024.0 / soloMax);
      this.dmgMult = ascended ? 1.2 : 1.0;
      this.phases = buildPhases(def, ascended);
      this.color = ascended ? Color.fromRGB(16763210) : barColor(def.boss_bar_color);
      this.bar = BossBar.bossBar(
         this.barName(), 1.0F, ascended ? net.kyori.adventure.bossbar.BossBar.Color.YELLOW : bossBarColor(def.boss_bar_color), Overlay.NOTCHED_10
      );
   }

   private static List<BossDef.Phase> buildPhases(BossDef def, boolean ascended) {
      List<BossDef.Phase> list = new ArrayList<>(def.phases);
      if (!ascended) {
         return list;
      } else {
         BossDef.Phase last = list.get(list.size() - 1);
         BossDef.Phase extra = new BossDef.Phase();
         extra.name = "Ascension";
         extra.hp_below = Math.max(0.05, last.hp_below * 0.45);
         extra.speed_mult = last.speed_mult * 1.15;
         Map<String, MobAbility> all = new HashMap<>();

         for (BossDef.Phase p : list) {
            for (MobAbility a : p.abilities) {
               if (a.id != null) {
                  all.put(a.id, a);
               }
            }
         }

         extra.abilities = new ArrayList<>(all.values());
         MobAbility convergence = new MobAbility();
         convergence.id = "ascended_convergence";
         convergence.cooldown = 220;
         convergence.telegraph_ticks = 40;
         convergence.params = new JsonObject();
         convergence.params.addProperty("damage", 48);
         convergence.params.addProperty("radius", 10);
         extra.abilities.add(convergence);
         list.add(extra);
         return list;
      }
   }

   void begin() {
      if (this.boss instanceof Mob m) {
         if (!"veyr".equals(this.def.id) && !this.endDuel()) {
            Bukkit.getMobGoals().removeAllGoals(m, GoalType.TARGET);
         } else {
            Bukkit.getMobGoals().removeAllGoals(m);
         }
      }

      if (this.ascended) {
         Glow.apply(this.boss, "#FFAA00");
      }

      this.body = BossBody.create(this.def.id, this.boss, (float)this.def.scale);
      if (this.resets && this.home != null && this.def.gear_seconds <= 0) {
         int cx = this.home.getBlockX() >> 4;
         int cz = this.home.getBlockZ() >> 4;

         for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
               Chunk c = this.home.getWorld().getChunkAt(cx + dx, cz + dz);
               if (c.addPluginChunkTicket(Eventyr.get())) {
                  this.tickets.add(c);
               }
            }
         }
      }

      this.applySpeed();
      Location at = this.boss.getLocation();
      this.module.bridges.dialogue(this.def.id, this.ascended ? "ascended_intro" : "intro", at, 64.0);
      if (this.module.bridges.hasAudio()) {
         this.module.bridges.music(this.arena(), this.def.id, true);
      }

      Component name = Component.text(this.ascended ? "Ascended " + this.def.displayName() : this.def.displayName(), this.textColor());
      Title title = Title.title(
         name.decorate(TextDecoration.BOLD),
         Component.text(this.def.title == null ? "" : this.def.title, NamedTextColor.GRAY),
         Times.times(Duration.ofMillis(300L), Duration.ofMillis(2500L), Duration.ofMillis(800L))
      );

      for (Player p : this.boss.getWorld().getNearbyPlayers(at, 48.0)) {
         p.showTitle(title);
         if (this.ascended) {
            AdvancementModule.discover(p, "ascended_boss");
         }
      }

      at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, SoundCategory.HOSTILE, 1.2F, this.ascended ? 1.3F : 0.8F);
      this.module.bridges.creature(this.boss, "roar");
      this.boss.setInvulnerable(true);
      this.invulnUntil = 40L;
      this.phaseStart = 0L;
      this.nextAttack = 80L;
      this.updateViewers();
      if (this.partyScaling || this.def.gear_seconds > 0) {
         this.rescale();
      }

      this.updateBody();
   }

   void tick() {
      if (!this.ended) {
         if (!MythicControl.disabled(this.boss)) {
            this.age++;
            if (this.age >= 12000L && this.boss.getPersistentDataContainer().has(BossReserve.PRACTICE)) {
               this.module.end(this, BossFight.End.ADMIN);
            } else if (!this.boss.isValid()) {
               this.module.end(this, BossFight.End.LOST);
            } else {
               this.updateBody();
               if (this.test) {
                  this.testStep();
               }

               if (this.age % 10L == 0L) {
                  this.slow();
               }

               if (this.age % 5L == 0L) {
                  this.checkPhase();
               }

               if (this.invulnUntil > 0L) {
                  if (this.age < this.invulnUntil) {
                     this.transitionFx();
                     return;
                  }

                  this.invulnUntil = 0L;
                  this.boss.setInvulnerable(false);
               }

               if (this.endCombat != null && this.pending == null && !this.endCombat.tick()) {
                  this.endCombat = null;
               }

               if (this.pending != null) {
                  this.pending.tick(this.boss);
                  if (this.endCombat != null && this.age % 3L == 0L) {
                     this.endCombat.warning();
                  }

                  if (this.pending.done()) {
                     this.release();
                  }
               } else {
                  if (("veyr".equals(this.def.id) || this.endDuel()) && this.boss instanceof Mob m) {
                     if (this.age < this.netherRecoveryUntil) {
                        m.getPathfinder().stopPathfinding();
                     } else if (this.age % 10L == 0L) {
                        LivingEntity aim = this.target();
                        if (aim != null && aim.getWorld() == this.boss.getWorld() && aim.getLocation().distanceSquared(this.boss.getLocation()) > 16.0) {
                           m.getPathfinder().moveTo(aim);
                           MobModule.face(this.boss, aim.getLocation());
                        } else {
                           m.getPathfinder().stopPathfinding();
                        }
                     }
                  }

                  if (this.age >= this.nextAttack) {
                     if ("veyr".equals(this.def.id) || this.endDuel()) {
                        this.plant(false);
                     }

                     this.choose();
                  }
               }
            }
         }
      }
   }

   private void updateBody() {
      if (this.body != null) {
         this.body.tick(this.age);
         this.peakDisplays = Math.max(this.peakDisplays, this.body.budget() + (this.pending == null ? 0 : this.pending.displays()));
      }
   }

   private void slow() {
      double ratio = this.ratio();
      this.bar.progress((float)Math.max(0.0, Math.min(1.0, ratio)));
      if (!this.lowSaid && ratio < 0.15) {
         this.lowSaid = true;
         this.module.bridges.dialogue(this.def.id, "low_health", this.boss.getLocation(), 64.0);
      }

      this.updateViewers();
      if (this.def.gear_seconds > 0 ? this.age % 40 == 0 : this.partyScaling) {
         this.rescale();
      }

      this.minions.removeIf(m -> !m.isValid() || m.isDead());
      if (this.test && this.dummy != null && this.dummy.isValid()) {
         AttributeInstance max = this.dummy.getAttribute(Attribute.MAX_HEALTH);
         if (max != null) {
            this.dummy.setHealth(max.getValue());
         }
      }

      if (this.age % 40L == 0L) {
         this.retarget();
      }

      if (!this.test && !this.enraged && this.age == 4800L) {
         Component warn = Component.text(this.def.displayName() + " grows restlessâ€¦ one minute until it enrages.", NamedTextColor.RED);

         for (UUID id : this.viewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
               p.sendActionBar(warn);
            }
         }
      }

      if (!this.test && !this.enraged && this.age >= 6000L) {
         this.enrage();
      }

      if (this.leash && this.home != null && (this.boss.getWorld() != this.home.getWorld() || this.boss.getLocation().distanceSquared(this.home) > 1600.0)) {
         this.boss
            .getWorld()
            .spawnParticle(Particle.REVERSE_PORTAL, this.boss.getLocation().add(0.0, this.boss.getHeight() / 2.0, 0.0), 40, 1.0, 1.0, 1.0, 0.1);
         this.boss.teleport(this.home);
         this.boss.getWorld().playSound(this.home, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.HOSTILE, 2.0F, 0.5F);
      }

      if (this.resets && this.home != null) {
         boolean anyone = false;

         for (Player p : this.home.getWorld().getNearbyPlayers(this.home, 48.0)) {
            if (fighter(p)) {
               anyone = true;
               break;
            }
         }

         this.empty = anyone ? 0 : this.empty + 10;
         if (this.empty >= 1200) {
            this.module.end(this, BossFight.End.RESET);
            return;
         }
      }

      if (!this.module.bridges.hasAudio()) {
         this.fallbackMusic();
      }
   }

   private void updateViewers() {
      Location c = this.boss.getLocation();
      Set<UUID> now = new HashSet<>();

      for (Player p : c.getWorld().getNearbyPlayers(c, 64.0)) {
         if (!PracticeRules.owns(c) || PracticeRules.samePit(c, p.getLocation())) {
            now.add(p.getUniqueId());
            if (this.viewers.add(p.getUniqueId()) || this.shownTo.get(p.getUniqueId()) != p) {
               p.showBossBar(this.bar);
               this.shownTo.put(p.getUniqueId(), p);
            }

            if (fighter(p) && p.getLocation().distanceSquared(c) <= 2304.0) {
               this.seen.add(p.getUniqueId());
            }
         }
      }

      for (UUID id : new ArrayList<>(this.viewers)) {
         if (!now.contains(id)) {
            this.viewers.remove(id);
            this.shownTo.remove(id);
            Player px = Bukkit.getPlayer(id);
            if (px != null) {
               px.hideBossBar(this.bar);
            }
         }
      }
   }

   private void fallbackMusic() {
      Sound s = this.music();
      boolean loop = this.age - this.musicAt >= 3600L;
      if (loop) {
         this.musicAt = this.age;
         this.heardMusic.clear();
      }

      for (UUID id : this.viewers) {
         Player p = Bukkit.getPlayer(id);
         if (p != null && this.heardMusic.add(id)) {
            if (loop) {
               p.stopSound(s, SoundCategory.MUSIC);
            }

            p.playSound(p.getLocation(), s, SoundCategory.MUSIC, 1.0F, 1.0F);
         }
      }
   }

   private Sound music() {
      if (this.def.tier >= 7 || this.boss.getWorld().getEnvironment() == Environment.THE_END) {
         return Sound.MUSIC_DRAGON;
      } else if (this.boss.getWorld().getEnvironment() == Environment.NETHER) {
         return Sound.MUSIC_NETHER_BASALT_DELTAS;
      } else {
         return this.boss.getType() == EntityType.ELDER_GUARDIAN ? Sound.MUSIC_UNDER_WATER : Sound.MUSIC_OVERWORLD_DEEP_DARK;
      }
   }

   void rescale() {
      if (this.def.gear_seconds > 0 && !this.test) {
         for (Player p : this.boss.getWorld().getNearbyPlayers(this.arena(), 32).stream()
               .sorted(java.util.Comparator.comparing(Player::getUniqueId)).toList()) {
            if (!fighter(p) || PracticeRules.owns(this.arena()) && !PracticeRules.samePit(this.arena(), p.getLocation())) continue;
            if (!this.gearPeaks.containsKey(p.getUniqueId()) && this.gearPeaks.size() >= 6) continue;
            var allies = this.boss.getWorld().getNearbyEntitiesByType(LivingEntity.class, this.arena(), 32).stream()
                  .filter(a -> a != this.boss && !(a instanceof Player)).toList();
            double output = dk.ondskabensherre.eventyr.end.HydraPower.measure(p, allies).dps();
            this.gearPeaks.merge(p.getUniqueId(), output, Math::max);
         }
         double output = this.gearPeaks.values().stream().mapToDouble(Double::doubleValue).sum();
         double wanted = RelicRules.health(this.def.gear_seconds, output) * (this.ascended ? 1.4 : 1) * BossHealth.mult();
         if (wanted > this.virtualMax) {
            double ratio = this.ratio();
            this.virtualMax = wanted;
            double real = Math.min(wanted, HEALTH_CAP);
            this.hpScale = real / wanted;
            MobModule.base(this.boss, Attribute.MAX_HEALTH, real);
            this.boss.setHealth(Math.max(1, ratio * real));
         }
         return;
      }
      int n = 0;

      for (UUID id : this.seen) {
         Player p = Bukkit.getPlayer(id);
         if (p != null
            && fighter(p)
            && this.damage.containsKey(id)
            && (!PracticeRules.owns(this.arena()) || PracticeRules.samePit(this.arena(), p.getLocation()))) {
            n++;
         }
      }

      n = Math.max(1, Math.min(6, n));
      int size = Math.max(this.party, n);
      double wanted = this.soloMax * (1.0 + 0.5 * (size - 1));
      if (!(wanted <= this.virtualMax)) {
         this.party = size;
         double ratio = this.ratio();
         this.virtualMax = wanted;
         double real = Math.min(this.virtualMax, 1024.0);
         this.hpScale = real / this.virtualMax;
         MobModule.base(this.boss, Attribute.MAX_HEALTH, real);
         this.boss.setHealth(Math.max(1.0, Math.min(real, ratio * real)));
      }
   }

   private void checkPhase() {
      double ratio = this.ratio();
      int want = this.phase;

      while (want + 1 < this.phases.size() && ratio < this.phases.get(want + 1).hp_below) {
         want++;
      }

      if (want != this.phase) {
         this.transition(want);
      }
   }

   private void transition(int index) {
      this.phase = index;
      this.endCombat = null;
      this.cancelPending();
      this.boss.setInvulnerable(true);
      this.invulnUntil = this.age + 40L;
      this.phaseStart = this.age;
      this.nextAttack = this.invulnUntil + 20L;
      BossDef.Phase p = this.phases.get(index);
      this.bar.name(this.barName());
      boolean extra = this.ascended && index == this.phases.size() - 1;
      Component sub = Component.text(this.ascended ? "Ascended " + this.def.displayName() : this.def.displayName(), NamedTextColor.GRAY);
      Title t = Title.title(
         Component.text(p.name, this.textColor()).decorate(TextDecoration.BOLD),
         sub,
         Times.times(Duration.ofMillis(200L), Duration.ofMillis(1800L), Duration.ofMillis(600L))
      );

      for (UUID id : this.viewers) {
         Player pl = Bukkit.getPlayer(id);
         if (pl != null) {
            pl.showTitle(t);
         }
      }

      Location at = this.boss.getLocation();
      at.getWorld().playSound(at, Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.HOSTILE, 2.5F, extra ? 1.2F : 0.7F);
      this.module.bridges.creature(this.boss, "roar");
      this.module.bridges.dialogue(this.def.id, "phase_" + (index + 1), at, 64.0);
      if (!"veyr".equals(this.def.id)) {
         for (Player pl : at.getWorld().getNearbyPlayers(at, 10.0)) {
            if (fighter(pl)) {
               Damage.knock(pl, at, 1.3, 0.55);
            }
         }
      }

      at.getWorld()
         .spawnParticle(
            extra ? Particle.TOTEM_OF_UNDYING : Particle.EXPLOSION,
            at.clone().add(0.0, this.boss.getHeight() / 2.0, 0.0),
            extra ? 80 : 6,
            1.5,
            1.5,
            1.5,
            extra ? 0.4 : 0.0
         );
      this.applySpeed();
      if (this.body != null) {
         this.body.phase(index, this.enraged);
      }
   }

   private void transitionFx() {
      if ((this.age - this.phaseStart) % 2L == 0L) {
         double r = 1.5 + (this.age - this.phaseStart) * 0.45;
         if (!(r > 14.0)) {
            Telegraph.ring(this.boss.getWorld(), this.boss.getLocation().add(0.0, 0.3, 0.0), r, new DustOptions(this.color, 2.2F));
         }
      }
   }

   private void enrage() {
      this.enraged = true;
      this.dmgMult *= 1.3;
      this.bar.color(net.kyori.adventure.bossbar.BossBar.Color.RED);
      this.bar.name(this.barName());
      Title t = Title.title(
         Component.text("ENRAGED", NamedTextColor.DARK_RED, TextDecoration.BOLD),
         Component.text(this.def.displayName() + " has lost all patience.", NamedTextColor.RED)
      );

      for (UUID id : this.viewers) {
         Player p = Bukkit.getPlayer(id);
         if (p != null) {
            p.showTitle(t);
         }
      }

      this.boss.getWorld().playSound(this.boss.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.HOSTILE, 3.0F, 0.5F);
      this.module.bridges.creature(this.boss, "roar");
      this.applySpeed();
      if (this.body != null) {
         this.body.phase(this.phase, true);
      }
   }

   private void applySpeed() {
      AttributeInstance a = this.boss.getAttribute(Attribute.MOVEMENT_SPEED);
      if (a != null) {
         a.removeModifier(PHASE_SPEED);
         double mult = this.phases.get(this.phase).speed_mult * (this.enraged ? 1.25 : 1.0) - 1.0;
         if (Math.abs(mult) > 0.001) {
            a.addTransientModifier(new AttributeModifier(PHASE_SPEED, mult, Operation.MULTIPLY_SCALAR_1));
         }
      }
   }

   private void plant(boolean on) {
      AttributeInstance a = this.boss.getAttribute(Attribute.MOVEMENT_SPEED);
      if (a != null) {
         a.removeModifier(PLANT);
         if (on) {
            a.addTransientModifier(new AttributeModifier(PLANT, !"veyr".equals(this.def.id) && !this.endDuel() ? -0.75 : -1.0, Operation.MULTIPLY_SCALAR_1));
         }
      }
   }

   private void choose() {
      LivingEntity target = this.target();
      if (target == null) {
         this.nextAttack = this.age + 20L;
      } else {
         double dist = target.getLocation().distance(this.boss.getLocation());
         List<MobAbility> options = new ArrayList<>();
         List<MobAbility> list = this.phases.get(this.phase).abilities;

         for (MobAbility a : list) {
            if (a.id != null && (!a.id.equals(this.lastFailed) || list.size() <= 1) && this.cooldown(a) <= 0L) {
               Telegraph.Kind k = Telegraph.kind(a.id);
               if ((!this.endDuel() || !(dist > ("end_wing_cleave".equals(a.id) ? 9 : 16)))
                  && (!"veyr".equals(this.def.id) || !(dist > a.num("range", 6.0) + 1.0))
                  && (k == Telegraph.Kind.SELF ? !(dist > Telegraph.selfRadius(a) + 3.0) : !(dist > 48.0))
                  && (!"blink".equals(a.id) || !(dist < 5.0 + this.boss.getWidth() / 2.0))) {
                  options.add(a);
               }
            }
         }

         this.lastFailed = null;
         if (options.isEmpty()) {
            this.nextAttack = this.age + 10L;
         } else {
            MobAbility ax = options.get(ThreadLocalRandom.current().nextInt(options.size()));
            boolean summon = "summon_minions".equals(ax.id);
            if (!summon && !EndPattern.handles(ax.id) && !AbilityModule.get().hasHandler(ax.ref())) {
               this.fails++;
               this.failedIds.merge(ax.id, 1, Integer::sum);
               this.lastFailed = ax.id;
               this.nextAttack = this.age + 2L;
            } else {
               List<Location> points = summon ? this.plan(ax) : null;
               if (summon && points.isEmpty()) {
                  this.lastFailed = ax.id;
                  this.nextAttack = this.age + 5L;
               } else {
                  int ticks = ax.telegraph_ticks > 0 ? ax.telegraph_ticks : 20;
                  if (this.ascended && this.phase == this.phases.size() - 1) {
                     ticks = (int)(ticks * 0.85);
                  }

                  this.pending = new Telegraph(
                     this.boss, ax, target, Math.max(16, ticks), this.color, points, Math.max(0, 24 - (this.body == null ? 0 : this.body.budget()))
                  );
                  if (EndPattern.handles(ax.id)) {
                     this.endCombat = new EndCombat(this, ax, target);
                  }

                  if (("veyr".equals(this.def.id) || this.endDuel()) && this.boss instanceof Mob m) {
                     m.getPathfinder().stopPathfinding();
                  }

                  if (this.body != null) {
                     this.body.windup(ax, Math.max(16, ticks));
                  }

                  this.plant(true);
                  this.module.bridges.creature(this.boss, "windup");
               }
            }
         }
      }
   }

   private void release() {
      Telegraph t = this.pending;
      this.pending = null;
      t.close(this.boss, true);
      this.plant(false);
      MobAbility a = t.ability;
      if (this.body != null) {
         this.body.release(a);
      }

      boolean ok;
      if (EndPattern.handles(a.id) && this.endCombat != null) {
         this.endCombat.release();
         this.ownCooldowns.put(a.id, this.age + Math.round(a.cooldown * this.cooldownMult()));
         ok = true;
      } else if ("summon_minions".equals(a.id)) {
         this.spawnMinions(t);
         this.ownCooldowns.put(a.id, this.age + Math.round(a.cooldown * this.cooldownMult()));
         ok = true;
      } else {
         LivingEntity target = t.target != null && t.target.isValid() && t.target.getWorld() == this.boss.getWorld() ? t.target : null;
         if (t.kind == Telegraph.Kind.LINE) {
            MobModule.face(this.boss, t.lockedPoint(this.boss));
            if (!t.inLane(this.boss, target)) {
               target = null;
            }
         } else if (target != null) {
            MobModule.face(this.boss, target.getLocation().add(0.0, target.getHeight() / 2.0, 0.0));
         }

         ok = AbilityModule.get().fire(this.boss, a.ref(this.cooldownMult()), "mob", null, null, target, null, null);
      }

      if (ok) {
         this.attacks++;
      } else {
         this.fails++;
         this.failedIds.merge(a.id, 1, Integer::sum);
         this.lastFailed = a.id;
      }

      ThreadLocalRandom r = ThreadLocalRandom.current();
      double pace = this.phases.get(this.phase).speed_mult * (this.enraged ? 1.4 : 1.0);
      this.nextAttack = this.age + (ok ? (long)((25 + r.nextInt(20)) / pace) : 5L);
      if (ok && this.endCombat != null) {
         this.nextAttack = this.age + this.endCombat.duration() + 36L;
         this.netherRecoveryUntil = this.nextAttack;
         this.plant(true);
      }

      if (ok && "veyr".equals(this.def.id)) {
         this.nextAttack = this.age + Math.max(30L, (long)a.num("recovery_ticks", 36.0));
         this.netherRecoveryUntil = this.nextAttack;
         this.plant(true);
      }
   }

   private void cancelPending() {
      this.endCombat = null;
      if (this.pending != null) {
         this.pending.close(this.boss, false);
         this.pending = null;
         this.plant(false);
         if (this.body != null) {
            this.body.cancel();
         }
      }
   }

   private double cooldownMult() {
      double m = this.enraged ? 0.6 : 1.0;
      if (this.ascended && this.phase == this.phases.size() - 1) {
         m *= 0.8;
      }

      return m;
   }

   private long cooldown(MobAbility a) {
      return !"summon_minions".equals(a.id) && !EndPattern.handles(a.id)
         ? AbilityModule.get().cooldownLeft(this.boss, "_:" + a.id)
         : Math.max(0L, this.ownCooldowns.getOrDefault(a.id, 0L) - this.age);
   }

   private List<Location> plan(MobAbility a) {
      List<Location> out = new ArrayList<>();
      if (MobModule.get() == null) {
         return out;
      } else {
         int count = Math.min((int)a.num("count", 3.0), 8 - this.minions.size());
         ThreadLocalRandom r = ThreadLocalRandom.current();
         Location c = this.boss.getLocation();

         for (int i = 0; i < count; i++) {
            double ang = r.nextDouble() * Math.PI * 2.0;
            double dist = 3.0 + r.nextDouble() * 4.0 + this.boss.getWidth() / 2.0;
            Location p = ground(c.clone().add(Math.cos(ang) * dist, 0.0, Math.sin(ang) * dist));
            if (p != null) {
               out.add(p);
            }
         }

         return out;
      }
   }

   private void spawnMinions(Telegraph t) {
      MobModule mobs = MobModule.get();
      String id = t.ability.params != null && t.ability.params.has("mob")
         ? t.ability.params.get("mob").getAsString()
         : (this.def.minions.isEmpty() ? null : this.def.minions.get(ThreadLocalRandom.current().nextInt(this.def.minions.size())));
      if (mobs != null && id != null && t.points != null) {
         LivingEntity target = this.target();

         for (Location p : t.points) {
            if (this.minions.size() >= 8) {
               break;
            }

            LivingEntity m = mobs.spawn(id, p);
            if (m != null) {
               MobModule.markSummoned(m);
               m.getPersistentDataContainer().set(BossModule.MINION, PersistentDataType.BYTE, (byte)1);
               if (m instanceof Mob mob) {
                  mob.setRemoveWhenFarAway(false);
                  if (target != null) {
                     mob.setTarget(target);
                  }
               }

               this.minions.add(m);
               this.module.minionOf(m, this);
               this.minionsSpawned++;
               p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, p.clone().add(0.0, 1.0, 0.0), 30, 0.4, 0.8, 0.4, 0.05);
            }
         }

         this.boss.getWorld().playSound(this.boss.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, SoundCategory.HOSTILE, 2.0F, 0.7F);
      }
   }

   private static Location ground(Location l) {
      World w = l.getWorld();
      int x = l.getBlockX();
      int z = l.getBlockZ();
      int y0 = l.getBlockY() + 2;
      if (!w.isChunkLoaded(x >> 4, z >> 4)) {
         return null;
      } else {
         for (int y = y0; y > y0 - 8; y--) {
            Block below = w.getBlockAt(x, y - 1, z);
            if (below.isSolid() && w.getBlockAt(x, y, z).isPassable() && w.getBlockAt(x, y + 1, z).isPassable()) {
               return new Location(w, x + 0.5, y, z + 0.5);
            }
         }

         return null;
      }
   }

   private LivingEntity target() {
      if (!this.test) {
         if (this.boss instanceof Mob m
            && m.getTarget() instanceof Player p
            && fighter(p)
            && p.getWorld() == this.boss.getWorld()
            && p.getLocation().distanceSquared(this.boss.getLocation()) <= 2304.0) {
            return p;
         } else {
            this.retarget();
            return this.boss instanceof Mob m ? m.getTarget() : null;
         }
      } else {
         return this.dummy != null && this.dummy.isValid() ? this.dummy : null;
      }
   }

   private void retarget() {
      if (this.boss instanceof Mob m) {
         if (this.test) {
            if (this.dummy != null && this.dummy.isValid()) {
               m.setTarget(this.dummy);
            }
         } else {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            if (!(
               m.getTarget() instanceof Player cur
                  && fighter(cur)
                  && cur.getWorld() == this.boss.getWorld()
                  && cur.getLocation().distanceSquared(this.boss.getLocation()) <= 1600.0
                  && r.nextDouble() > 0.25
            )) {
               boolean byThreat = r.nextBoolean();
               Player best = null;
               double score = -Double.MAX_VALUE;

               for (Player p : this.boss.getWorld().getNearbyPlayers(this.boss.getLocation(), 40.0)) {
                  if (fighter(p) && (!PracticeRules.owns(this.boss.getLocation()) || PracticeRules.samePit(this.arena(), p.getLocation()))) {
                     double s = byThreat ? this.damage.getOrDefault(p.getUniqueId(), 0.0) : -p.getLocation().distanceSquared(this.boss.getLocation());
                     if (s > score) {
                        score = s;
                        best = p;
                     }
                  }
               }

               m.setTarget(best);
            }
         }
      }
   }

   static boolean fighter(Player p) {
      return !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
   }

   void credit(Player p, double amount) {
      if (!this.test && !(amount <= 0.0)) {
         this.damage.merge(p.getUniqueId(), amount, Double::sum);
         this.seen.add(p.getUniqueId());
      }
   }

   void hurt(Player p) {
      this.hurt.add(p.getUniqueId());
      this.seen.add(p.getUniqueId());
   }

   void playerKilled(Player p) {
      if (this.age - this.lastKillLine >= 200L) {
         this.lastKillLine = this.age;
         this.module.bridges.dialogue(this.def.id, "player_killed", this.boss.getLocation(), 64.0);
      }
   }

   long ageTicks() {
      return this.age;
   }

   double ratio() {
      AttributeInstance max = this.boss.getAttribute(Attribute.MAX_HEALTH);
      return max != null && !(max.getValue() <= 0.0) ? this.boss.getHealth() / max.getValue() : 0.0;
   }

   Location arena() {
      return this.home != null ? this.home : this.boss.getLocation();
   }

   String bodyKind() {
      return this.body == null ? "none" : (this.body instanceof BossBody.Skinned ? "rig" : this.body.getClass().getSimpleName());
   }

   private void testStep() {
      int n = this.phases.size();
      long step = Math.max(40, this.testTicks / Math.max(1, n));
      if (this.age % step == 0L && this.age / step < n) {
         int k = (int)(this.age / step);
         AttributeInstance max = this.boss.getAttribute(Attribute.MAX_HEALTH);
         if (max != null) {
            this.boss.setHealth(Math.max(1.0, Math.min(max.getValue(), this.phases.get(k).hp_below * max.getValue() - 1.0)));
         }
      }

      if (this.age >= this.testTicks) {
         this.module.end(this, BossFight.End.TEST);
      }
   }

   void finish(BossFight.End how) {
      if (!this.ended) {
         this.ended = true;
         this.cancelPending();

         for (UUID id : this.viewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
               p.hideBossBar(this.bar);
               if (!this.module.bridges.hasAudio()) {
                  p.stopSound(this.music(), SoundCategory.MUSIC);
               }
            }
         }

         this.viewers.clear();
         this.shownTo.clear();
         if (this.module.bridges.hasAudio()) {
            this.module.bridges.music(this.arena(), this.def.id, false);
         }

         if (this.body != null) {
            this.body.remove();
         }

         Set<LivingEntity> own = new HashSet<>(this.minions);
         own.add(this.boss);

         for (Projectile pr : this.boss.getWorld().getNearbyEntitiesByType(Projectile.class, this.boss.getLocation(), 64.0)) {
            if (pr.getShooter() instanceof LivingEntity s && own.contains(s)) {
               pr.remove();
            }
         }

         for (LivingEntity m : this.minions) {
            if (m.isValid()) {
               m.getWorld().spawnParticle(Particle.POOF, m.getLocation().add(0.0, m.getHeight() / 2.0, 0.0), 8, 0.3, 0.4, 0.3, 0.02);
               m.remove();
            }
         }

         this.minions.clear();
         if (this.dummy != null) {
            this.dummy.remove();
         }

         for (Chunk c : this.tickets) {
            c.removePluginChunkTicket(Eventyr.get());
         }

         this.tickets.clear();
         Glow.clear(this.boss);
         if (how != BossFight.End.KILLED && this.boss.isValid()) {
            this.boss
               .getWorld()
               .spawnParticle(Particle.REVERSE_PORTAL, this.boss.getLocation().add(0.0, this.boss.getHeight() / 2.0, 0.0), 60, 1.0, 1.5, 1.0, 0.08);
            this.boss.remove();
         }

         if ((how == BossFight.End.RESET || how == BossFight.End.DISABLED) && this.refund != null) {
            this.giveBack();
         }

         if (how == BossFight.End.RESET) {
            Component msg = Component.text(this.def.displayName() + " returns to slumber. The altar gives back its offering.", NamedTextColor.GRAY);

            for (UUID idx : this.seen) {
               Player p = Bukkit.getPlayer(idx);
               if (p != null) {
                  p.sendMessage(msg);
               }
            }
         }
      }
   }

   private void giveBack() {
      ItemStack item = this.refund;
      this.refund = null;
      Player p = this.summoner == null ? null : Bukkit.getPlayer(this.summoner);
      if (p != null) {
         p.getInventory().addItem(new ItemStack[]{item}).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
      } else if (this.home != null && this.home.isWorldLoaded() && this.home.getWorld().isChunkLoaded(this.home.getBlockX() >> 4, this.home.getBlockZ() >> 4)) {
         this.home.getWorld().dropItem(this.home, item);
      }
   }

   TextColor textColor() {
      return TextColor.color(this.color.asRGB());
   }

   private Component barName() {
      String name = (this.ascended ? "Ascended " : "")
         + this.def.displayName()
         + " | "
         + (this.phase + 1)
         + ": "
         + this.phases.get(this.phase).name
         + (this.enraged ? "  ENRAGED" : "");
      return Component.text(name, (TextColor)(this.ascended ? TextColor.color(16763210) : NamedTextColor.WHITE));
   }

   static Color barColor(String c) {
      String var1 = c == null ? "" : c.toUpperCase(Locale.ROOT);

      return switch (var1) {
         case "BLUE" -> Color.fromRGB(3900159);
         case "GREEN" -> Color.fromRGB(3932010);
         case "PINK" -> Color.fromRGB(16739029);
         case "PURPLE" -> Color.fromRGB(11032055);
         case "WHITE" -> Color.fromRGB(15791359);
         case "YELLOW" -> Color.fromRGB(16765499);
         default -> Color.fromRGB(16726832);
      };
   }

   private static net.kyori.adventure.bossbar.BossBar.Color bossBarColor(String c) {
      try {
         return net.kyori.adventure.bossbar.BossBar.Color.valueOf(c == null ? "RED" : c.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var2) {
         return net.kyori.adventure.bossbar.BossBar.Color.RED;
      }
   }

   static enum End {
      KILLED,
      RESET,
      ADMIN,
      DISABLED,
      LOST,
      TEST;
   }
}
