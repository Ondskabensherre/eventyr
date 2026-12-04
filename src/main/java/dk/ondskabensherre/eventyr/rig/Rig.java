package dk.ondskabensherre.eventyr.rig;

import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import dk.ondskabensherre.eventyr.mythic.ShadowStyle;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.entity.ItemDisplay.ItemDisplayTransform;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

public final class Rig {
   public static final String TAG = "eventyr_rig";
   static final String ENGINE_TAG = "eventyr_rig_engine";
   private static final int TELEPORT = 3;
   private static final int FLASH = 5;
   private static final double JUMP = 3.5;
   private static final float MAX_VIEW = 128.0F;
   private static final Set<String> SUSTAINED = Set.of("whirlwind", "vortex", "quake", "magnet", "timestop", "shield", "sweep", "black_hole");
   private static final int MAX_SUSTAIN = 200;
   private static final int AIRBORNE = 6;
   private static final Color FLASH_OUTLINE = Color.fromRGB(16722474);
   private final RigModule module;
   private final LivingEntity base;
   private final float extra;
   private RigDef def;
   private Animator anim;
   private Skeleton skel;
   private ItemDisplay[] displays;
   private ItemStack[] stacks;
   private ItemStack[] flashStacks;
   private float[][] sent;
   private double[][] placed;
   private float[] lookYaw;
   private float[] lookPitch;
   private int firstLook = -1;
   private float curYaw;
   private float curPitch;
   private int shadowBone = -1;
   private int jumpHold = -1;
   private int snapBack;
   private boolean spawned;
   private boolean removed;
   private boolean dying;
   private boolean hidden;
   private int age;
   private int farFor;
   private int period = 1;
   private int flash;
   private int deathLeft = -1;
   private int stopIn = -1;
   private int outline = -1;
   private int airborne;
   private World world;
   private double x;
   private double y;
   private double z;
   private double speed;
   private float yaw;
   private float pitch;
   private boolean moving;
   private Boolean forcedWalk;
   private Location lookAt;
   private Entity lookEntity;
   private Consumer<String> listener;
   private final Map<String, Float> modelScales = new HashMap<>();
   private ShadowStyle.Tint shadowTint;

   public void modelScale(String bone, float value) {
      if (Float.isFinite(value) && !(value < 0.0F) && !(value > 4.0F)) {
         if (value == 1.0F) {
            this.modelScales.remove(bone);
         } else {
            this.modelScales.put(bone, value);
         }
      } else {
         throw new IllegalArgumentException("Invalid bone scale");
      }
   }

   Rig(RigModule module, RigDef def, LivingEntity base, float extra) {
      this.module = module;
      this.base = base;
      this.extra = extra;
      Location l = base.getLocation();
      this.world = l.getWorld();
      this.x = l.getX();
      this.y = l.getY();
      this.z = l.getZ();
      this.yaw = base.getBodyYaw();
      this.define(def);
      this.age = 9;
   }

   private void define(RigDef d) {
      this.def = d;
      this.anim = new Animator(d);
      this.skel = new Skeleton(d);
      int n = d.bones.size();
      this.displays = new ItemDisplay[n];
      this.stacks = new ItemStack[n];
      this.flashStacks = new ItemStack[n];
      this.sent = new float[n][];
      this.placed = new double[n][];
      this.lookYaw = new float[n];
      this.lookPitch = new float[n];
      this.firstLook = -1;
      this.shadowBone = -1;
      boolean[] rigid = new boolean[n];

      for (RigDef.Bone b : d.bones) {
         rigid[b.index()] = !b.chain() && (b.parent() < 0 || rigid[b.parent()]);
         if (b.look() && this.firstLook < 0) {
            this.firstLook = b.index();
         }

         if (b.model() != null) {
            if (this.shadowBone < 0 && rigid[b.index()]) {
               this.shadowBone = b.index();
            }

            String model = ShadowArmy.isShadow(this.base) ? ShadowStyle.model(this.base, b.model()) : b.model();
            this.stacks[b.index()] = stack(model, -1);
            this.flashStacks[b.index()] = stack(model, d.hurtTint);
         }
      }
   }

   private static ItemStack stack(String model, int tint) {
      ItemStack s = new ItemStack(Material.PAPER);
      s.setData(DataComponentTypes.ITEM_MODEL, Key.key(model));
      if (tint >= 0) {
         Color c = Color.fromRGB(tint);
         s.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(c));
         s.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addColor(c).build());
      }

      return s;
   }

   public String id() {
      return this.def.id;
   }

   public LivingEntity base() {
      return this.base;
   }

   public boolean valid() {
      return !this.removed;
   }

   public boolean dying() {
      return this.dying;
   }

   public int capacity() {
      return this.def.displayCount;
   }

   public int displays() {
      if (!this.spawned) {
         return 0;
      } else {
         int c = 0;

         for (ItemDisplay d : this.displays) {
            if (d != null) {
               c++;
            }
         }

         return c;
      }
   }

   public boolean has(String animation) {
      return this.def.anims.containsKey(animation);
   }

   public Set<String> clips() {
      return this.def.anims.keySet();
   }

   public String find(String... names) {
      return this.def.find(names);
   }

   public float length(String animation) {
      RigAnim a = this.def.anim(animation);
      return a == null ? 0.0F : a.length / a.speed;
   }

   public float eventTick(String animation, String event) {
      RigAnim a = this.def.anim(animation);
      if (a == null) {
         return -1.0F;
      } else {
         float t = a.eventTick(event);
         return t < 0.0F ? -1.0F : t / a.speed;
      }
   }

   public boolean play(String animation) {
      RigAnim a = this.def.anim(animation);
      if (a != null && !this.dying && !this.removed) {
         this.anim.action(a, 1.0F, null, a.loop, true);
         this.stopIn = -1;
         return true;
      } else {
         return false;
      }
   }

   public boolean playOnce(String animation) {
      return this.playOnce(animation, null);
   }

   public boolean playOnce(String animation, Runnable onHit) {
      RigAnim a = this.def.anim(animation);
      if (a != null && !this.dying && !this.removed) {
         this.anim.action(a, 1.0F, this.safe(onHit), false, a.hold);
         this.stopIn = -1;
         return true;
      } else {
         return false;
      }
   }

   public boolean playOnce(String animation, int hitIn, Runnable onHit) {
      RigAnim a = this.def.anim(animation);
      if (a != null && !this.dying && !this.removed) {
         float hit = a.impactTick();
         float rate = hit > 0.0F && hitIn > 0 ? clamp(hit / (a.speed * hitIn), 0.1F, 8.0F) : 1.0F;
         this.anim.action(a, rate, this.safe(onHit), false, a.hold, true);
         this.stopIn = -1;
         return true;
      } else {
         return false;
      }
   }

   public boolean vanishes(String animation) {
      RigAnim a = this.def.anim(animation);
      return a != null && a.vanish != null;
   }

   public static int activeTicks(String abilityId, double duration) {
      return abilityId != null && SUSTAINED.contains(abilityId) && duration > 0.0 ? (int)Math.min(200.0, duration) : 0;
   }

   public float impactTick(String animation) {
      RigAnim a = this.def.anim(animation);
      if (a == null) {
         return -1.0F;
      } else {
         float t = a.impactTick();
         return t < 0.0F ? -1.0F : t / a.speed;
      }
   }

   public boolean loops(String animation) {
      RigAnim a = this.def.anim(animation);
      return a != null && a.loop;
   }

   public boolean playFor(String animation, int ticks) {
      RigAnim a = this.def.anim(animation);
      if (a != null && !this.dying && !this.removed) {
         this.anim.action(a, 1.0F, null, a.loop, true);
         if (!a.loop) {
            this.anim.sustain(ticks * a.speed - a.length);
         }

         this.stopIn = Math.max(1, ticks);
         return true;
      } else {
         return false;
      }
   }

   public boolean playOnce(String animation, int hitIn, int activeTicks, Runnable onHit) {
      if (!this.playOnce(animation, hitIn, onHit)) {
         return false;
      } else {
         RigAnim a = this.def.anim(animation);
         float after = a.length - Math.max(0.0F, a.impactTick());
         if (activeTicks > 0 && !a.loop) {
            this.anim.sustain(activeTicks * a.speed - after);
         }

         return true;
      }
   }

   public boolean playSpan(String animation, int ticks) {
      RigAnim a = this.def.anim(animation);
      if (a != null && !this.dying && !this.removed) {
         this.anim.action(a, clamp(a.length / (a.speed * Math.max(1, ticks)), 0.1F, 10.0F), null, false, true);
         this.stopIn = -1;
         return true;
      } else {
         return false;
      }
   }

   public void stop() {
      if (!this.dying) {
         this.anim.stopAction();
      }

      this.stopIn = -1;
   }

   public boolean busy() {
      return this.anim.busy();
   }

   public String current() {
      RigAnim a = this.anim.action();
      return a == null ? null : a.name;
   }

   public void setWalking(boolean walking) {
      this.forcedWalk = walking;
   }

   public void autoWalk() {
      this.forcedWalk = null;
   }

   public void look(Location at) {
      this.lookAt = at == null ? null : at.clone();
      if (at != null) {
         this.lookEntity = null;
      }
   }

   public void look(Entity e) {
      this.lookEntity = e;
      if (e != null) {
         this.lookAt = null;
      }
   }

   public void onEvent(Consumer<String> listener) {
      this.listener = listener;
   }

   public void outline(int rgb) {
      if (this.outline != rgb) {
         this.outline = rgb;
         if (this.spawned) {
            for (RigDef.Bone b : this.def.bones) {
               ItemDisplay d = this.displays[b.index()];
               if (d != null && d.isValid()) {
                  this.outline(d, b, this.flash > 0);
               }
            }
         }
      }
   }

   public Location bone(String name) {
      Integer i = this.def.index.get(name);
      if (i != null && this.world != null) {
         if (!this.spawned) {
            this.solve();
         }

         Vector3d w = this.skel.world(i, new Vector3d());
         return new Location(this.world, w.x, w.y, w.z);
      } else {
         return new Location(this.world, this.x, this.y, this.z);
      }
   }

   public void hurt() {
      if (!this.dying && !this.removed) {
         RigAnim h = this.def.anim("hurt");
         if (h != null) {
            if (h.additive) {
               if (this.anim.additive() != h || this.anim.additiveTime() > 5.0F) {
                  this.anim.additive(h);
               }
            } else if (!this.anim.busy()) {
               this.anim.action(h, 1.0F, null, false, false);
            }
         }

         if (this.flash <= 0 && this.spawned) {
            this.setFlash(true);
         }

         this.flash = 5;
      }
   }

   public void die() {
      if (!this.dying && !this.removed) {
         this.dying = true;
         if (this.jumpHold >= 0) {
            Location l = this.base.getLocation();
            if (l.getWorld() == this.world) {
               this.x = l.getX();
               this.y = l.getY();
               this.z = l.getZ();
            }

            this.jumpHold = -1;
            this.teleportDuration(3);
         }

         if (this.flash > 0 && this.spawned) {
            this.setFlash(false);
         }

         this.flash = 0;
         if (!this.spawned) {
            this.destroy();
         } else {
            this.stopIn = -1;
            RigAnim d = this.def.anim("death");
            this.anim.freezeLocomotion();
            this.anim.action(d, 1.0F, null, false, true);
            this.deathLeft = Math.round(d.length / d.speed) + 16;
         }
      }
   }

   public void remove() {
      if (!this.removed && !this.dying) {
         if (this.base.isDead() && this.spawned) {
            this.die();
         } else {
            this.destroy();
         }
      }
   }

   void kill() {
      this.deathLeft = 0;
      this.dying = false;
      this.destroy();
   }

   private void destroy() {
      if (!this.removed) {
         this.removed = true;
         this.despawn();
         this.module.forget(this);
      }
   }

   void redefine(RigDef d) {
      if (d != this.def) {
         boolean was = this.spawned;
         this.despawn();
         this.define(d);
         if (this.dying) {
            this.kill();
         } else {
            if (was) {
               this.spawn();
            }
         }
      }
   }

   float scale() {
      float s = this.def.scale * this.extra;
      if (ShadowArmy.isShadow(this.base)) {
         if (this.def.scaleWithEntity) {
            s *= (float)ShadowStyle.originalScale(this.base);
         }

         return s * (float)ShadowStyle.size(this.base);
      } else {
         if (this.def.scaleWithEntity) {
            AttributeInstance a = this.base.getAttribute(Attribute.SCALE);
            if (a != null) {
               s *= (float)a.getValue();
            }
         }

         return s;
      }
   }

   private float reach() {
      return this.def.extent * this.scale();
   }

   private float viewRange() {
      float range = this.def.viewRange > 0.0F ? this.def.viewRange : (this.def.displayCount <= 10 && !(this.scale() >= 2.0F) ? 48.0F : 96.0F);
      return Math.min(128.0F, range + this.reach());
   }

   private int tpDuration() {
      return this.jumpHold < 0 && this.snapBack <= 0 ? 3 : 0;
   }

   private void teleportDuration(int ticks) {
      for (ItemDisplay d : this.displays) {
         if (d != null && d.isValid()) {
            d.setTeleportDuration(ticks);
         }
      }
   }

   private void refreshShadow() {
      if (ShadowArmy.isShadow(this.base)) {
         ShadowStyle.Tint tint = ShadowStyle.tint(this.base);
         if (this.shadowTint != tint) {
            this.shadowTint = tint;

            for (RigDef.Bone b : this.def.bones) {
               if (b.model() != null) {
                  String model = ShadowStyle.model(this.base, b.model());
                  this.stacks[b.index()] = stack(model, -1);
                  this.flashStacks[b.index()] = stack(model, this.def.hurtTint);
                  ItemDisplay display = this.displays[b.index()];
                  if (display != null && display.isValid()) {
                     display.setItemStack(this.flash > 0 ? this.flashStacks[b.index()] : this.stacks[b.index()]);
                     this.outline(display, b, this.flash > 0);
                  }
               }
            }
         }
      }
   }

   void tick() {
      this.refreshShadow();
      if (!this.removed) {
         this.age++;
         if (!this.dying) {
            if (this.base.isDead()) {
               this.die();
            } else if (!this.base.isValid()) {
               this.destroy();
               return;
            }
         }

         if (!this.removed) {
            if (!this.dying) {
               this.follow();
            }

            if (this.age % 10 == 0) {
               this.cull();
            }

            float rate = 1.0F;
            if (!this.dying) {
               boolean walk = this.forcedWalk != null ? this.forcedWalk : this.moving;
               this.airborne = !this.base.isOnGround() && !this.base.isInWater() ? this.airborne + 1 : 0;
               String move = !this.def.moveExplicit && this.airborne >= 6 && this.def.anims.containsKey("fly") ? "fly" : this.def.moveAnim;
               RigAnim want = this.def.anim(walk ? move : this.def.idleAnim);
               this.anim.locomotion(want);
               if (walk && this.moving && want != null && !want.name.equals(this.def.idleAnim)) {
                  rate = clamp((float)(this.speed / (this.def.walkSpeed * this.extra)), 0.45F, 2.2F);
               }
            }

            if (this.stopIn > 0 && --this.stopIn == 0) {
               this.anim.stopAction();
            }

            this.anim.tick(rate, this::event);
            if (!this.removed) {
               this.updateLook();
               if (this.flash > 0 && --this.flash == 0 && this.spawned) {
                  this.setFlash(false);
               }

               if (this.dying) {
                  this.deathLeft--;
                  if (this.deathLeft == 6) {
                     this.shrink();
                  }

                  if (this.deathLeft <= 0) {
                     this.kill();
                     return;
                  }

                  if (this.deathLeft < 6) {
                     return;
                  }
               }

               if (this.spawned) {
                  for (ItemDisplay d : this.displays) {
                     if (d != null && !d.isValid()) {
                        if (this.dying) {
                           this.kill();
                           return;
                        }

                        this.despawn();
                        this.spawn();
                        return;
                     }
                  }

                  this.send(this.age % this.period == 0);
               }
            }
         }
      }
   }

   private Runnable safe(Runnable r) {
      return r == null ? null : () -> {
         try {
            r.run();
         } catch (Throwable var3) {
            this.module.warn("hit callback of " + this.def.id + " failed: " + var3);
         }
      };
   }

   private void event(String clip, String name) {
      if (name.equals("step") && this.world != null && this.spawned) {
         this.step();
      }

      if (name.startsWith("sound:") && this.world != null) {
         String[] p = name.substring(6).trim().split(" +");
         float vol = p.length > 1 ? parse(p[1], 1.0F) : 1.0F;
         float pitchV = p.length > 2 ? parse(p[2], 1.0F) : 1.0F;
         this.world.playSound(new Location(this.world, this.x, this.y + 0.5, this.z), p[0], SoundCategory.HOSTILE, vol, pitchV);
      }

      if (this.listener != null) {
         try {
            this.listener.accept(name);
         } catch (Throwable var6) {
            this.module.warn("event listener of " + this.def.id + " failed: " + var6);
         }
      }
   }

   private void step() {
      Block ground = this.world.getBlockAt((int)Math.floor(this.x), (int)Math.floor(this.y - 0.2), (int)Math.floor(this.z));
      if (!ground.getType().isAir()) {
         float s = this.scale();
         this.world
            .playSound(
               new Location(this.world, this.x, this.y, this.z),
               ground.getBlockData().getSoundGroup().getStepSound(),
               SoundCategory.HOSTILE,
               clamp(0.25F * s, 0.15F, 1.6F),
               clamp(1.1F / (float)Math.sqrt(s), 0.5F, 1.3F)
            );
         if (s >= 1.8F) {
            this.world
               .spawnParticle(
                  Particle.BLOCK,
                  new Location(this.world, this.x, this.y + 0.1, this.z),
                  Math.min(14, (int)(4.0F * s)),
                  0.3 * s,
                  0.05,
                  0.3 * s,
                  0.0,
                  ground.getBlockData()
               );
         }
      }
   }

   private void follow() {
      Location l = this.base.getLocation();
      if (l.getWorld() != this.world) {
         this.world = l.getWorld();
         this.despawn();
         this.skel.resetChains();
         this.x = l.getX();
         this.y = l.getY();
         this.z = l.getZ();
         this.speed = 0.0;
         this.age = this.age - this.age % 10 + 9;
         this.jumpHold = -1;
      } else {
         if (this.snapBack > 0 && --this.snapBack == 0 && this.jumpHold < 0) {
            this.teleportDuration(3);
         }

         double dx = l.getX() - this.x;
         double dy = l.getY() - this.y;
         double dz = l.getZ() - this.z;
         boolean jumped = dx * dx + dy * dy + dz * dz > 12.25;
         if (jumped && this.jumpHold < 0 && this.spawned) {
            RigAnim a = this.anim.action();
            if (a != null && a.vanish != null && this.anim.actionTime() < a.vanish[1]) {
               this.jumpHold = 0;
               this.teleportDuration(0);
            }
         }

         if (this.jumpHold >= 0) {
            this.jumpHold++;
            RigAnim a = this.anim.action();
            boolean waiting = this.jumpHold <= 1 || a != null && a.vanish != null && this.anim.actionTime() < a.vanish[0] && this.jumpHold < 40;
            if (waiting) {
               this.yaw = this.base.getBodyYaw();
               if (this.def.pitch) {
                  this.pitch = this.pitch + (clamp(l.getPitch(), -60.0F, 60.0F) - this.pitch) * 0.35F;
               }

               return;
            }

            this.jumpHold = -1;
            this.snapBack = 2;
         }

         double d = this.def.pitch ? Math.sqrt(dx * dx + dy * dy + dz * dz) : Math.sqrt(dx * dx + dz * dz);
         if (d > 6.0 || jumped) {
            d = 0.0;
            this.skel.resetChains();
         }

         this.speed = this.speed * 0.6 + d * 0.4;
         this.moving = this.moving ? this.speed > 0.012 : this.speed > 0.025;
         this.x = l.getX();
         this.y = l.getY();
         this.z = l.getZ();
         this.yaw = this.base.getBodyYaw();
         if (this.def.pitch) {
            this.pitch = this.pitch + (clamp(l.getPitch(), -60.0F, 60.0F) - this.pitch) * 0.35F;
         }
      }
   }

   private void cull() {
      if (this.world != null) {
         double best = Double.MAX_VALUE;

         for (Player p : this.world.getPlayers()) {
            Location pl = p.getLocation();
            double dx = pl.getX() - this.x;
            double dy = pl.getY() - this.y;
            double dz = pl.getZ() - this.z;
            best = Math.min(best, dx * dx + dy * dy + dz * dz);
         }

         double range = this.viewRange() + 8.0F;
         this.period = Math.sqrt(best) - this.reach() < 28.0 ? 1 : 2;
         this.hidden = !this.dying && this.base.hasPotionEffect(PotionEffectType.INVISIBILITY);
         if (best <= range * range && !this.hidden) {
            this.farFor = 0;
            if (!this.spawned && !this.dying) {
               this.spawn();
            }
         } else if (this.spawned) {
            this.farFor += 10;
            if (this.hidden || this.farFor >= 40) {
               this.despawn();
               if (this.dying) {
                  this.kill();
               }
            }
         }
      }
   }

   private void updateLook() {
      if (this.firstLook >= 0) {
         float ty = 0.0F;
         float tp = 0.0F;
         if (!this.dying) {
            Location target = null;
            if (this.lookAt != null && this.lookAt.getWorld() == this.world) {
               target = this.lookAt;
            } else if (this.lookEntity != null && this.lookEntity.isValid() && this.lookEntity.getWorld() == this.world) {
               target = this.lookEntity instanceof LivingEntity le ? le.getEyeLocation() : this.lookEntity.getLocation();
            } else if (this.base instanceof Mob m && m.getTarget() != null && m.getTarget().getWorld() == this.world) {
               target = m.getTarget().getEyeLocation();
            }

            if (target != null) {
               Vector3d head = this.spawned ? this.skel.world(this.firstLook, new Vector3d()) : new Vector3d(this.x, this.base.getEyeLocation().getY(), this.z);
               float[] look = Skeleton.lookAngles(target.getX() - head.x, target.getY() - head.y, target.getZ() - head.z, this.yaw);
               ty = look[0];
               tp = look[1];
            } else {
               Location l = this.base.getLocation();
               ty = -wrap(l.getYaw() - this.yaw);
               tp = l.getPitch();
            }

            tp -= this.pitch;
            ty = clamp(ty, -75.0F, 75.0F);
            tp = clamp(tp, -50.0F, 50.0F);
         }

         this.curYaw = this.curYaw + (ty - this.curYaw) * 0.3F;
         this.curPitch = this.curPitch + (tp - this.curPitch) * 0.3F;
         float share = 1.0F / this.def.lookBones;

         for (RigDef.Bone b : this.def.bones) {
            if (b.look()) {
               this.lookYaw[b.index()] = this.curYaw * share;
               this.lookPitch[b.index()] = this.curPitch * share;
            }
         }
      }
   }

   private void solve() {
      this.skel.solve(this.anim, this.lookYaw, this.lookPitch, this.pitch, this.x, this.y, this.z, this.yaw, this.scale());
   }

   private void spawn() {
      if (this.world != null && !this.removed && !this.hidden && this.world.isChunkLoaded((int)Math.floor(this.x) >> 4, (int)Math.floor(this.z) >> 4)) {
         this.solve();
         float view = this.viewRange() / 64.0F;
         float s = this.scale();

         for (RigDef.Bone b : this.def.bones) {
            if (b.model() != null) {
               this.displays[b.index()] = this.create(b, view, s);
            }
         }

         this.spawned = true;
         this.farFor = 0;
      }
   }

   private ItemDisplay create(RigDef.Bone b, float view, float s) {
      int i = b.index();
      Location at = this.place(i);
      if (!this.world.isChunkLoaded((int)Math.floor(at.getX()) >> 4, (int)Math.floor(at.getZ()) >> 4)) {
         return null;
      } else {
         float shadowRadius = i == this.shadowBone ? clamp((float)this.base.getWidth() * 0.6F, 0.3F, 4.0F) : 0.0F;
         Transformation t = this.transformation(i, s);
         ItemStack item = this.flash > 0 ? this.flashStacks[i] : this.stacks[i];
         int tp = this.tpDuration();
         ItemDisplay display = this.world.spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag("eventyr_rig");
            d.addScoreboardTag("eventyr_rig_engine");
            ShadowArmy.link(d, this.base);
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplayTransform.NONE);
            d.setViewRange(view);
            d.setShadowRadius(shadowRadius);
            d.setShadowStrength(0.7F);
            d.setTeleportDuration(tp);
            d.setInterpolationDuration(this.period);
            d.setTransformation(t);
            if (b.glow()) {
               d.setBrightness(new Brightness(15, 15));
            }

            this.outline(d, b, this.flash > 0);
         });
         this.placed[i] = new double[]{at.getX(), at.getY(), at.getZ(), at.getYaw()};
         this.sent[i] = pack(t);
         return display;
      }
   }

   private void despawn() {
      for (int i = 0; i < this.displays.length; i++) {
         if (this.displays[i] != null) {
            this.displays[i].remove();
         }

         this.displays[i] = null;
         this.sent[i] = null;
         this.placed[i] = null;
      }

      this.spawned = false;
   }

   private void send(boolean transforms) {
      this.solve();
      float s = this.scale();

      for (RigDef.Bone b : this.def.bones) {
         int i = b.index();
         ItemDisplay d = this.displays[i];
         if (d == null) {
            if (b.model() != null && !this.dying && this.age % 10 == 0) {
               this.displays[i] = this.create(b, this.viewRange() / 64.0F, s);
            }
         } else {
            Location at = this.place(i);
            double[] p = this.placed[i];
            if (p == null
               || Math.abs(p[0] - at.getX()) > 1.0E-4
               || Math.abs(p[1] - at.getY()) > 1.0E-4
               || Math.abs(p[2] - at.getZ()) > 1.0E-4
               || Math.abs(p[3] - at.getYaw()) > 0.01) {
               d.teleport(at);
                 if (p == null) p = this.placed[i] = new double[4];
                 p[0] = at.getX(); p[1] = at.getY(); p[2] = at.getZ(); p[3] = at.getYaw();
            }

            if (transforms) {
               Transformation t = this.transformation(i, s);
               float[] packed = pack(t);
               if (!same(this.sent[i], packed)) {
                  d.setInterpolationDelay(0);
                  d.setInterpolationDuration(this.period);
                  d.setTransformation(t);
                  this.sent[i] = packed;
               }
            }
         }
      }
   }

   private void shrink() {
      if (this.spawned) {
         for (RigDef.Bone b : this.def.bones) {
            ItemDisplay d = this.displays[b.index()];
            if (d != null && d.isValid()) {
               Transformation t = d.getTransformation();
               d.setInterpolationDelay(0);
               d.setInterpolationDuration(6);
               d.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(), new Vector3f(0.0F), t.getRightRotation()));
            }
         }

         float s = this.scale();
         this.world
            .spawnParticle(
               Particle.POOF,
               new Location(this.world, this.x, this.y + 0.6 * s, this.z),
               10 + Math.min(20, this.def.displayCount * 2),
               0.35 * s,
               0.4 * s,
               0.35 * s,
               0.02
            );
      }
   }

   private Location place(int i) {
      int an = this.skel.anchor[i];
      if (an < 0) {
         return new Location(this.world, this.x, this.y, this.z, this.yaw, 0.0F);
      } else {
         Vector3d c = this.skel.chain[an];
         return new Location(this.world, c.x, c.y, c.z, 0.0F, 0.0F);
      }
   }

   private Transformation transformation(int i, float s) {
      float reveal = ShadowArmy.isShadow(this.base) ? ShadowStyle.reveal(this.base) : 1.0F;
      float ease = reveal * reveal * (3.0F - 2.0F * reveal);
      return new Transformation(
         new Vector3f(this.skel.pos[i]).mul(s).add(0.0F, -0.8F * (1.0F - ease), 0.0F),
         new Quaternionf(this.skel.rot[i]),
         new Vector3f(this.skel.size[i]).mul(s * this.modelScales.getOrDefault(this.def.bones.get(i).name(), 1.0F) * (0.6F + 0.4F * ease)),
         new Quaternionf(this.def.northFront ? Skeleton.KEEP : Skeleton.FLIP)
      );
   }

   private void setFlash(boolean on) {
      for (RigDef.Bone b : this.def.bones) {
         ItemDisplay d = this.displays[b.index()];
         if (d != null && d.isValid()) {
            d.setItemStack(on ? this.flashStacks[b.index()] : this.stacks[b.index()]);
            this.outline(d, b, on);
         }
      }
   }

   private void outline(ItemDisplay d, RigDef.Bone b, boolean flashing) {
      int own = b.outline() >= 0 ? b.outline() : this.outline;
      if (!flashing && ShadowArmy.isShadow(this.base)) {
         d.setGlowing(true);
         d.setGlowColorOverride(Color.fromRGB(ShadowStyle.tint(this.base).rgb));
         d.setBrightness(new Brightness(6, 6));
      } else if (flashing) {
         d.setGlowing(true);
         d.setGlowColorOverride(FLASH_OUTLINE);
      } else if (own >= 0) {
         d.setGlowing(false);
         d.setGlowColorOverride(null);
         d.setBrightness(new Brightness(15, 15));
      } else {
         d.setGlowing(false);
         d.setGlowColorOverride(null);
      }
   }

   private static float[] pack(Transformation t) {
      Vector3f p = t.getTranslation();
      Vector3f s = t.getScale();
      Quaternionf q = t.getLeftRotation();
      return new float[]{p.x, p.y, p.z, q.x, q.y, q.z, q.w, s.x, s.y, s.z};
   }

   private static boolean same(float[] a, float[] b) {
      if (a == null) {
         return false;
      } else {
         for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > 2.0E-4F) {
               return false;
            }
         }

         return true;
      }
   }

   static float clamp(float v, float lo, float hi) {
      return v < lo ? lo : (v > hi ? hi : v);
   }

   private static float wrap(float deg) {
      deg %= 360.0F;
      if (deg > 180.0F) {
         deg -= 360.0F;
      }

      if (deg < -180.0F) {
         deg += 360.0F;
      }

      return deg;
   }

   private static float parse(String s, float fallback) {
      try {
         return Float.parseFloat(s);
      } catch (NumberFormatException var3) {
         return fallback;
      }
   }
}
