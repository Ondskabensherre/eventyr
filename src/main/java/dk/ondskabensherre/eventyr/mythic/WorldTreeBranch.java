package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class WorldTreeBranch implements Moveset {
   static final String ID = "world_tree_branch";
   private static final int GREEN = 8644762;
   private static final int GOLD = 16767350;
   private final Map<UUID, Long> bark = new HashMap<>();
   private final Map<UUID, Cine.Cast> thornsCasts = new HashMap<>();
   private final Map<UUID, CastBudget> thornsBudgets = new HashMap<>();
   private boolean thorns;
   private final Map<UUID, WorldTreeBranch.Ride> rides = new HashMap<>();

   private static double pw() {
      return Power.of("world_tree_branch");
   }

   @Override
   public boolean melee() {
      return true;
   }

   @Override
   public int color() {
      return 8644762;
   }

   @Override
   public String glyph() {
      return "❀";
   }

   static void heal(Player p, Location center, double radius, double amount) {
      Cine.Cast bloom = new Cine.Cast(p, false);

      for (Player ally : center.getWorld().getPlayers()) {
         if (!ally.isDead() && Targets.teammates(p, ally) && !Targets.canHit(p, ally) && ally.getLocation().distanceSquared(center) <= radius * radius) {
            ally.setHealth(Math.min(Cine.maxHp(ally), ally.getHealth() + amount));
            MFx.fx(Particle.HEART, ally.getLocation().add(0.0, 1.6, 0.0), 1, 0.3, 0.0);
            MFx.ring(ally.getLocation().add(0.0, 0.15, 0.0), 0.7, 8, l -> MFx.dust(l, 8644762, 0.5F, 1, 0.0));
            MythicVisuals.aftermath(bloom, ally.getLocation(), 0.7, 14, MythicVisuals.Theme.BLOOM, 1);
         }
      }
   }

   @Override
   public void held(Player p, PState s, long now) {
      MythicVisuals.idle(p, now, MythicVisuals.Theme.BLOOM, s.meter >= MythicModule.rules().ultimate_meter.max);
      if (now % 12L == 0L && p.getVelocity().lengthSquared() > 0.003) {
         Location foot = Cine.groundUnder(p.getLocation());
         MFx.fx(Particle.CHERRY_LEAVES, foot.add(0.0, 0.12, 0.0), 2, 0.2, 0.01);
      }

      Material soil = p.getLocation().subtract(0.0, 0.2, 0.0).getBlock().getType();
      if (now % 40L == 0L
         && !MythicControl.disabled(p)
         && (soil == Material.GRASS_BLOCK || soil == Material.DIRT || soil == Material.COARSE_DIRT || soil == Material.ROOTED_DIRT || soil == Material.PODZOL)) {
         heal(p, p.getLocation(), 6.0, 1.0);
      }
   }

   @Override
   public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
      if (Targets.canHit(p, victim)) {
         victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 0, false, false, true));
         root(new Cine.Cast(p, false), victim.getLocation(), 18, 0.9F);
         MythicVisuals.contact(new Cine.Cast(p, false), MFx.center(victim), 0.8, MythicVisuals.Theme.BLOOM, false);
      }
   }

   @Override
   public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
      if (hit != null) {
         hit.setCancelled(true);
      }

      Cine.Cast c = new Cine.Cast(p, false);
      Cine.windup(c, () -> MFx.hand(p), step == 3 ? 8 : 4, 8644762, Particle.CHERRY_LEAVES, Sound.BLOCK_WOOD_HIT, 0.6F, 1.3F, 1.3, null, false, () -> {
         List<LivingEntity> victims = Moves.arc(p, 4.5, 115.0, direct);
         Moves.slash(p, 3.8, step == 2 ? -65.0 : 65.0, step == 2 ? 65.0 : -65.0, 65.0, !victims.isEmpty(), 8644762, Particle.CHERRY_LEAVES);

         for (LivingEntity v : victims) {
            c.hit(v, pw() * (step == 3 ? 92 : 54));
            if (step == 3) {
               root(c, v.getLocation(), 24, 2.5F);
               Moves.push(v, new Vector(0.0, 0.8, 0.0));
            }
         }

         MythicVisuals.contact(c, MFx.hand(p), step == 3 ? 3.4 : 1.6, MythicVisuals.Theme.BLOOM, true);
         if (step == 3) {
            Cine.shake(p.getLocation(), 8.0, 2);
         }
      });
   }

   boolean grasp(Player p) {
      this.barkSkin(p);
      Cine.Cast c = new Cine.Cast(p, false);
      Location at = Cine.groundUnder(Targets.aim(p, 24.0));
      Cine.telegraph(at, 7.0, 12, 8644762, Particle.CHERRY_LEAVES);
      Cine.windup(c, at, 12, 8644762, Particle.CHERRY_LEAVES, Sound.BLOCK_ROOTED_DIRT_BREAK, 0.5F, 1.2F, 2.0, null, false, () -> {
         MythicVisuals.contact(c, at, 7.0, MythicVisuals.Theme.BLOOM, true);

         for (LivingEntity v : Targets.near(p, at, 7.0)) {
            int hold = Moves.isBoss(v) ? 10 : (v instanceof Player ? 20 : 40);
            List<Display> crushing = tree(c, v.getLocation(), 9.0F, 10, false);
            MFx.later(p, hold + 12, () -> crushing.forEach(d -> Cine.fadeOut(d, 10)));
            MythicControl.freeze(v, hold);
            root(c, v.getLocation(), hold, 2.2F);
            MFx.later(p, hold, () -> {
               if (p.isOnline() && !p.isDead() && v.isValid() && v.getWorld() == p.getWorld()) {
                  c.hit(v, pw() * 170.0);
                  MFx.flash(MFx.center(v), 8644762);
                  MFx.sound(v.getLocation(), Sound.BLOCK_WOOD_BREAK, 1.2F, 0.5F);
                  MythicVisuals.contact(c, MFx.center(v), 1.8, MythicVisuals.Theme.BLOOM, false);
               }
            });
         }

         Cine.shake(at, 9.0, 2);
      });
      return true;
   }

   @Override
   public void sneakUse(Player p, PState s) {
      if (Moves.ready(p, "world_tree_grove", "Grove")) {
         Moves.cooldown(p, "world_tree_grove", 400);
         Cine.Cast c = new Cine.Cast(p, false);
         Location at = Cine.groundUnder(p.getLocation());
         Cine.windup(c, at, 16, 8644762, Particle.CHERRY_LEAVES, Sound.BLOCK_AZALEA_LEAVES_BREAK, 0.6F, 1.4F, 3.0, null, false, () -> this.grove(p, c, at));
      }
   }

   private void grove(final Player p, final Cine.Cast c, final Location at) {
      final List<Display> trees = new ArrayList<>();

      for (int i = 0; i < 8; i++) {
         double a = i * Math.PI / 4.0;
         trees.addAll(tree(c, at.clone().add(Math.cos(a) * 6.0, 0.0, Math.sin(a) * 6.0), 7.0F, 12, false));
      }

      MythicVisuals.contact(c, at, 6.0, MythicVisuals.Theme.BLOOM, true);
      MFx.start(p, new MFx.Effect() {
         {
            Objects.requireNonNull(WorldTreeBranch.this);
         }

         @Override
         public boolean tick(int age) {
            if (age < 200 && p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
               if (age % 20 == 0) {
                  WorldTreeBranch.heal(p, at, 9.0, 2.0);

                  for (LivingEntity v : Targets.near(p, at, 9.0)) {
                     c.hit(v, WorldTreeBranch.pw() * 42.0);
                     v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1, false, false, true));
                     WorldTreeBranch.root(c, v.getLocation(), 12, 2.5F);
                  }
               }

               if (age % 5 == 0) {
                  MFx.ring(at.clone().add(0.0, 0.12, 0.0), 6.0, 24, l -> MFx.dust(l, 8644762, 0.8F, 1, 0.0));
               }

               return true;
            } else {
               return false;
            }
         }

         @Override
         public void end() {
            trees.forEach(d -> Cine.fadeOut(d, 10));
         }
      });
   }

   private void barkSkin(final Player p) {
      if (Moves.ready(p, "bark_skin", "Bark Skin")) {
         Moves.cooldown(p, "bark_skin", 360);
         this.bark.put(p.getUniqueId(), Bukkit.getCurrentTick() + 100L);
         Cine.Cast skin = new Cine.Cast(p, false);
         this.thornsCasts.put(p.getUniqueId(), skin);
         this.thornsBudgets.put(p.getUniqueId(), new CastBudget());
         MFx.sound(p.getLocation(), Sound.BLOCK_WOOD_PLACE, 1.4F, 0.5F);
         final List<Display> plates = new ArrayList<>();

         for (int i = 0; i < 6 && skin.room(1); i++) {
            plates.add(MFx.own(p, Mythic77Fx.block("bloom", p.getLocation(), Material.OAK_WOOD, 0.35F, 0.7F, 0.18F, Color.fromRGB(8644762))));
         }

         MythicVisuals.awaken(skin, p.getLocation(), 2.2, 5, MythicVisuals.Theme.BLOOM);
         MFx.start(
            p,
            new MFx.Effect() {
               {
                  Objects.requireNonNull(WorldTreeBranch.this);
               }

               @Override
               public boolean tick(int age) {
                  if (age < 100 && p.isOnline() && !p.isDead()) {
                     for (int i = 0; i < plates.size(); i++) {
                        double a = i * Math.PI / 3.0 + age * 0.07;
                        plates.get(i).teleport(p.getLocation().add(Math.cos(a) * 0.85, 0.65 + i % 2 * 0.25, Math.sin(a) * 0.85));
                        float grow = Math.min(1.0F, (age + 1) / 6.0F);
                        MFx.shape(
                           plates.get(i),
                           new Vector3f(-0.175F * grow, -0.35F * grow, -0.09F * grow),
                           new Quaternionf().rotateY((float)(-a)),
                           new Vector3f(0.35F * grow, 0.7F * grow, 0.18F * grow),
                           2
                        );
                     }

                     return true;
                  } else {
                     return false;
                  }
               }

               @Override
               public void end() {
                  WorldTreeBranch.this.bark.remove(p.getUniqueId());
                  WorldTreeBranch.this.thornsCasts.remove(p.getUniqueId());
                  WorldTreeBranch.this.thornsBudgets.remove(p.getUniqueId());
                  plates.forEach(MFx::remove);
               }
            }
         );
      }
   }

   @Override
   public void guard(Player p, PState s, EntityDamageEvent e) {
      if (this.bark.getOrDefault(p.getUniqueId(), 0L) > Bukkit.getCurrentTick()) {
         Damage.reduce(e, 0.5);
         LivingEntity source = MythicLocks.source(e);
         if (!this.thorns && source != null && Targets.canHit(p, source)) {
            this.thorns = true;

            try {
               Cine.Cast cast = this.thornsCasts.get(p.getUniqueId());
               CastBudget budget = this.thornsBudgets.get(p.getUniqueId());
               if (cast != null && budget != null) {
                  cast.hit(source, budget.take(source.getUniqueId(), 60.0 * pw(), 10.0 * pw()));
               }
            } finally {
               this.thorns = false;
            }

            MFx.fx(Particle.CRIT, MFx.center(source), 8, 0.3, 0.1);
            MFx.sound(p.getLocation(), Sound.BLOCK_WOOD_HIT, 0.8F, 0.5F);
            Cine.Cast visual = this.thornsCasts.get(p.getUniqueId());
            if (visual != null) {
               MythicVisuals.contact(visual, MFx.center(source), 0.8, MythicVisuals.Theme.BLOOM, false);
            }
         }
      }
   }

   @Override
   public boolean ultimate(Player p, PState s, ItemDef def) {
      Cine.Cast c = new Cine.Cast(p, true);
      Location at = Cine.groundUnder(Targets.aim(p, 18.0));
      s.ultUntil = Bukkit.getCurrentTick() + 240L;
      Cine.ultFlash(p, 16767350, "❀");
      Cine.telegraph(at, 16.0, 40, 8644762, Particle.END_ROD);
      Cine.windup(
         c,
         at.clone().add(0.0, 4.0, 0.0),
         40,
         16767350,
         Particle.END_ROD,
         Sound.BLOCK_BEACON_ACTIVATE,
         0.4F,
         1.3F,
         6.0,
         null,
         true,
         () -> {
            final List<Display> crown = tree(c, at, 35.0F, 35, true);
            Mythic77Fx.beat(c, "Yggdrasil - THE CROWN RISES", GOLD);
            Mythic77Fx.impact("bloom",
               c,
               at,
               16.0,
               16767350,
               Particle.CHERRY_LEAVES,
               Material.OAK_WOOD,
               3,
               Sound.ENTITY_WARDEN_EMERGE,
               0.5F,
               Sound.BLOCK_BEACON_ACTIVATE,
               0.6F,
               Sound.ITEM_TOTEM_USE,
               0.7F
            );
            MFx.start(p, new MFx.Effect() {
               int turn;

               {
                  Objects.requireNonNull(WorldTreeBranch.this);
               }

               @Override
               public boolean tick(int age) {
                  if (age < 200 && p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
                     if (age % 10 == 0) {
                        for (LivingEntity v : Targets.near(p, at, 16.0)) {
                           WorldTreeBranch.root(c, v.getLocation(), 16, 4.0F);
                           c.hit(v, WorldTreeBranch.pw() * 52.0);
                           MythicControl.freeze(v, Moves.isBoss(v) ? 4 : (v instanceof Player ? 6 : 12));
                           if (age == 0) {
                              Cine.knock(v, at, 0.45, v instanceof Player ? 0.3 : 0.8);
                              if (v instanceof Player player) {
                                 player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 120, 0, false, false, true));
                              }
                           }
                        }

                        Cine.shake(at, 28.0, 1);
                     }

                     if (age % 20 == 0) {
                        WorldTreeBranch.heal(p, at, 18.0, 2.0);
                        MFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.3F, 0.6F);
                     }

                     if (age % 4 == 0) {
                        MFx.fx(Particle.CHERRY_LEAVES, at.clone().add(0.0, 17.0, 0.0), 18, 7.0, 0.02);
                        MFx.dust(at.clone().add(0.0, 7.0, 0.0), 16767350, 1.4F, 16, 6.0);
                     }

                     return true;
                  } else {
                     return false;
                  }
               }

               @Override
               public void end() {
                  crown.forEach(d -> Cine.fadeOut(d, 16));
                  MythicVisuals.aftermath(c, at, 14.0, 36, MythicVisuals.Theme.BLOOM, 0);
               }
            });
         }
      );
      return true;
   }

   private static List<Display> tree(Cine.Cast c, Location at, float height, int grow, boolean giant) {
      List<Display> out = new ArrayList<>();
      if (!c.room(giant ? 24 : 2)) {
         return out;
      } else {
         int trunks = giant ? 3 : 1;

         for (int i = 0; i < trunks; i++) {
            float width = giant ? 3.6F - i * 1.1F : 0.65F;
            float section = height * 0.8F / trunks;
            Display trunk = Mythic77Fx.block("bloom", c.p, MFx.flat0(at).add(i * 0.28, section * i, 0.0), Material.DARK_OAK_WOOD, 0.01F, 0.01F, 0.01F, null);
            MFx.shape(
               trunk, new Vector3f(-width / 2.0F, 0.0F, -width / 2.0F), new Quaternionf().rotateZ(i * -0.035F), new Vector3f(width, section, width), grow
            );
            out.add(trunk);
         }

         int crowns = giant ? 8 : 1;

         for (int i = 0; i < crowns; i++) {
            double a = i * Math.PI * 2.0 / crowns + 0.18;
            Location fork = at.clone().add(0.2, height * (0.42 + i % 3 * 0.08), 0.0);
            Location tip = at.clone()
               .add(
                  Math.cos(a) * height * (giant ? 0.27 : 0.0),
                  height * (giant ? (i == 7 ? 0.94 : 0.65 + i % 3 * 0.09) : 0.84),
                  Math.sin(a) * height * (giant ? 0.27 : 0.0)
               );
            if (giant) {
               Display limb = Mythic77Fx.block("bloom", c.p, MFx.flat0(fork), Material.DARK_OAK_WOOD, 0.01F, 0.01F, 0.01F, null);
               MFx.stretch(limb, fork, tip, i % 2 == 0 ? 0.65F : 0.4F, grow);
               out.add(limb);
            }

            Display leaves = Mythic77Fx.block("bloom", c.p, MFx.flat0(tip), Material.AZALEA_LEAVES, 0.01F, 0.01F, 0.01F, null);
            float width = giant ? (i == 7 ? 8.0F : 9.5F) : 3.0F;
            MFx.shape(
               leaves,
               new Vector3f(-width / 2.0F, -0.25F, -width / 2.0F),
               new Quaternionf().rotateY((float)a),
               new Vector3f(width, giant ? 4.5F : 1.6F, width),
               grow
            );
            out.add(leaves);
         }

         if (giant) {
            for (int i = 0; i < 5; i++) {
               double a = i * Math.PI * 2.0 / 5.0;
               Location start = at.clone().add(0.0, 3.0, 0.0);
               Location tip = at.clone().add(Math.cos(a) * 13.0, 0.2, Math.sin(a) * 13.0);
               Display root = Mythic77Fx.block("bloom", c.p, start, Material.MANGROVE_ROOTS, 0.01F, 0.01F, 0.01F, null);
               MFx.stretch(root, start, tip, 0.8F, grow);
               out.add(root);
            }
         }

         return out;
      }
   }

   private static void root(Cine.Cast c, Location at, int duration, float height) {
      if (!c.room(1)) {
         MFx.dust(at.clone().add(0.0, 0.5, 0.0), 8644762, 1.4F, 5, 0.4);
      } else {
         Display root = Mythic77Fx.block("bloom", c.p, at, Material.MANGROVE_ROOTS, 0.05F, 0.05F, 0.05F, Color.fromRGB(8644762));
         MFx.shape(root, new Vector3f(-0.1F, 0.0F, -0.1F), new Quaternionf().rotateZ(0.15F), new Vector3f(0.2F, height, 0.2F), 5);
         MythicVisuals.column(c, at, 0.45, height, duration, 8644762);
         MFx.later(c.p, duration, () -> Cine.fadeOut(root, 6));
      }
   }

   @Override
   public void skill3(Player p, PState s, ItemDef def) {
      WorldTreeBranch.Ride current = this.rides.get(p.getUniqueId());
      if (current != null) {
         current.end();
      } else if (rideHolding(p, p.getWorld())
         && !p.isSneaking()
         && !p.isFlying()
         && !p.isGliding()
         && !p.isInsideVehicle()
         && Moves.ready(p, "branch:ride", "Living Branch")) {
         this.barkSkin(p);
         WorldTreeBranch.Ride ride = new WorldTreeBranch.Ride(p, s);
         this.rides.put(p.getUniqueId(), ride);
         MFx.start(p, ride);
      }
   }

   private static boolean rideHolding(Player p, World world) {
      return p.isOnline()
         && !p.isDead()
         && p.getWorld().equals(world)
         && "world_tree_branch".equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))
         && !MythicControl.disabled(p)
         && !MythicLocks.locked(p);
   }

   @Override
   public String hud(Player p, PState s, long now) {
      WorldTreeBranch.Ride ride = this.rides.get(p.getUniqueId());
      return ride == null ? "F: ride branch" : "Living Branch " + Math.max(0L, (ride.deadline - now + 19L) / 20L) + "s | F: land";
   }

   @Override
   public void unheld(Player p, PState s) {
      WorldTreeBranch.Ride ride = this.rides.get(p.getUniqueId());
      if (ride != null) {
         ride.end();
      }
   }

   void clear() {
      for (WorldTreeBranch.Ride ride : List.copyOf(this.rides.values())) {
         ride.end();
      }

      this.rides.clear();
      this.bark.clear();
      this.thornsCasts.clear();
      this.thornsBudgets.clear();
   }

   private final class Ride implements MFx.Effect {
      final Player p;
      final PState state;
      final World world;
      final long deadline;
      final List<Display> board;
      Vector steering;
      boolean finished;

      Ride(Player p, PState state) {
         Objects.requireNonNull(WorldTreeBranch.this);
         super();
         this.deadline = Bukkit.getCurrentTick() + 1200L;
         this.board = new ArrayList<>();
         this.p = p;
         this.state = state;
         this.world = p.getWorld();
         this.steering = p.getEyeLocation().getDirection().setY(0.3).normalize();
         Cine.Cast c = new Cine.Cast(p, false);

         for (int i = 0; i < 3; i++) {
            if (c.room(1)) {
               this.board
                  .add(
                     Mythic77Fx.block("bloom",
                        p, p.getLocation(), i == 1 ? Material.FLOWERING_AZALEA_LEAVES : Material.MANGROVE_ROOTS, 0.4F, 0.22F, 1.8F, Color.fromRGB(8644762)
                     )
                  );
            }
         }

         Whisperwind.protectFall(p, state, this.world, () -> !this.finished);
         MFx.sound(p.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 1.2F, 0.6F);
      }

      @Override
      public boolean frozen() {
         if (!this.finished && WorldTreeBranch.rideHolding(this.p, this.world) && Bukkit.getCurrentTick() < this.deadline) {
            boolean paused = TimeStopWorld.paused(this.p.getLocation(), this.p.getUniqueId());
            if (paused) {
               this.p.setVelocity(new Vector());
               this.p.setFallDistance(0.0F);
            }

            return paused && !this.finished;
         } else {
            return false;
         }
      }

      @Override
      public boolean tick(int age) {
         if (!this.finished
            && WorldTreeBranch.rideHolding(this.p, this.world)
            && Bukkit.getCurrentTick() < this.deadline
            && !this.p.isFlying()
            && !this.p.isGliding()
            && !this.p.isInsideVehicle()) {
            Location at = this.p.getLocation();
            this.steering = MeteorRide.steer(this.steering, this.p.getEyeLocation().getDirection());
            if (age < 6) {
               this.steering.setY(Math.max(0.55, this.steering.getY())).normalize();
            }

            double wanted = MeteorRide.speed(age);
            double allowed = Whisperwind.flightClearance(this.p, at, this.steering, wanted);
            if (allowed < wanted * 0.25) {
               Vector look = this.p.getEyeLocation().getDirection().normalize();
               double free = Whisperwind.flightClearance(this.p, at, look, wanted);
               if (free > allowed) {
                  this.steering = look.clone();
                  allowed = free;
               }
            }

            if (DuelArena.owns(at)) {
               for (double d = 0.0; d <= allowed + 0.2; d += 0.2) {
                  if (!DuelArena.contains(at.clone().add(this.steering.clone().multiply(Math.min(d, allowed))), false)) {
                     allowed = Math.max(0.0, d - 0.2);
                     break;
                  }
               }
            }

            allowed = TimeStopWorld.travel(at, this.steering, allowed, this.p.getUniqueId());
            this.p.setVelocity(this.steering.clone().multiply(allowed));
            this.p.setFallDistance(0.0F);
            this.state.noFallUntil = Bukkit.getCurrentTick() + 20;
            Vector right = Whisperwind.horizontal(at).crossProduct(new Vector(0, 1, 0)).normalize();

            for (int i = 0; i < this.board.size(); i++) {
               Display dx = this.board.get(i);
               dx.teleport(at.clone().add(right.clone().multiply((i - 1) * 0.38)).add(0.0, -0.15, 0.0));
               MFx.shape(
                  dx, new Vector3f(-0.2F, -0.11F, -0.9F), new Quaternionf().rotateY((float)(-Math.toRadians(at.getYaw()))), new Vector3f(0.4F, 0.22F, 1.8F), 1
               );
            }

            if (age % 2 == 0) {
               MFx.fx(Particle.CHERRY_LEAVES, at.clone().subtract(this.steering), 4, 0.35, 0.02);
               MFx.dust(at, 8644762, 0.9F, 3, 0.25);
            }

            return true;
         } else {
            return false;
         }
      }

      @Override
      public void end() {
         if (!this.finished) {
            this.finished = true;
            WorldTreeBranch.this.rides.remove(this.p.getUniqueId(), this);
            this.board.forEach(MFx::remove);
            Moves.cooldown(this.p, "branch:ride", 200);
            this.state.noFallUntil = Math.max(this.state.noFallUntil, (long)(Bukkit.getCurrentTick() + 40));
            this.p.setFallDistance(0.0F);
            if (this.p.isOnline() && !this.p.isDead() && this.p.getWorld() == this.world) {
               this.p.setVelocity(this.p.getVelocity().multiply(0.5));
               MFx.start(this.p, age -> {
                  if (!this.p.isOnline() || this.p.isDead() || this.p.getWorld() != this.world || age > 1200) {
                     return false;
                  } else if (!this.p.isOnGround()) {
                     return true;
                  } else {
                     WorldTreeBranch.root(new Cine.Cast(this.p, false), this.p.getLocation(), 24, 2.0F);
                     MFx.sound(this.p.getLocation(), Sound.BLOCK_ROOTED_DIRT_PLACE, 1.0F, 0.6F);
                     return false;
                  }
               });
            }
         }
      }
   }
}
