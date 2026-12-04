package dk.ondskabensherre.eventyr.pantheon;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * "Steve joined the game." A friendly, goofy fake player for ~13 s (invulnerable, harmless), then the turn: music
 * cuts, he stares, "<Steve> ok", and one telegraphed ONE PUNCH that flings and takes up to half your health but can
 * never kill. Hitting him early skips straight to the turn. A party that woke him in the last 30 minutes gets a
 * 4-second version. tick() returns true when the fight proper should start.
 */
final class SteveIntro {
   static final Map<UUID, Long> WOKE = new HashMap<>();
   static final long REPEAT_MS = 30L * 60L * 1000L;
   static final int ACT = 255;
   static final int SHORT = 22;
   /** Ticks from the turn to the punch: 30 of silence + the 65-tick "I am Steve" sting. */
   static final int PUNCH = 95;
   final GodFight f;
   final boolean quick;
   final List<Display> props = new ArrayList<>();
   int t;
   int turn = -1;
   Player mark;
   ItemDisplay held;
   ItemDisplay dropped;
   Location dropAt;
   GodShape lane;
   String sword = "sword";

   SteveIntro(GodFight f, List<Player> viewers) {
      this.f = f;
      long now = System.currentTimeMillis();
      this.quick = !viewers.isEmpty() && viewers.stream().allMatch(p -> now - WOKE.getOrDefault(p.getUniqueId(), 0L) < REPEAT_MS);
      WOKE.values().removeIf(at -> now - at > REPEAT_MS);

      for (Player p : viewers) {
         WOKE.put(p.getUniqueId(), now);
         p.sendMessage(Component.text("Steve joined the game", NamedTextColor.YELLOW));
      }
   }

   void say(String line) {
      for (Player p : this.f.audience()) {
         p.sendMessage(Component.text("<Steve> " + line));
      }
   }

   Location hand() {
      return this.f.rig.bone("arm_r").add(0.0, -0.6, 0.0);
   }

   void hold(Material m) {
      if (this.held != null) {
         this.props.remove(this.held);
         this.held.remove();
         this.held = null;
      }

      if (m != null) {
         this.held = this.prop(this.hand(), m);
      }
   }

   ItemDisplay prop(Location at, Material m) {
      ItemDisplay d = at.getWorld().spawn(at, ItemDisplay.class, e -> {
         e.setItemStack(new ItemStack(m));
         e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
         e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.6F, 0.6F, 0.6F), new AxisAngle4f()));
         e.setPersistent(false);
         e.addScoreboardTag(PantheonModule.PROP);
         e.setTeleportDuration(2);
      });
      this.props.add(d);
      return d;
   }

   Player friend(List<Player> players) {
      Location b = this.f.base.getLocation();
      Player best = null;
      double bd = Double.MAX_VALUE;

      for (Player p : players) {
         double d = p.getLocation().distanceSquared(b);
         if (d < bd) {
            bd = d;
            best = p;
         }
      }

      return best;
   }

   void face(Location at) {
      Location b = this.f.base.getLocation();
      Vector d = at.toVector().subtract(b.toVector()).setY(0);
      if (d.lengthSquared() > 1.0E-4) {
         b.setDirection(d);
         this.f.base.setRotation(b.getYaw(), 0.0F);
      }

      this.f.rig.look(at.clone().add(0.0, 1.5, 0.0));
   }

   /** Walk toward a point like a player: stop at {@code keep} blocks, optional bunny-hop height. */
   void walk(Location to, double keep, double hop) {
      Location b = this.f.base.getLocation();
      Vector d = to.toVector().subtract(b.toVector()).setY(0);
      Location next = b.clone();
      if (d.length() > keep) {
         next.add(d.normalize().multiply(0.17));
         this.f.rig.setWalking(true);
      } else {
         this.f.rig.setWalking(false);
      }

      next.setY(this.f.home.getY() + hop);
      if (GodFight.horizontal(next, this.f.home) <= 30.0 && next.getBlock().isPassable()) {
         this.f.base.teleport(next);
      }
   }

   boolean tick(List<Player> players, List<Player> viewers) {
      this.t++;
      if (this.turn < 0 && (this.f.awakened || this.t >= (this.quick ? SHORT : ACT))) {
         this.startTurn(players, viewers);
      }

      if (this.turn >= 0) {
         return this.turnTick(players, viewers);
      } else {
         if (this.t % 2 == 0 && this.held != null && this.held.isValid()) {
            this.held.teleport(this.hand());
         }

         this.act(players, viewers);
         return false;
      }
   }

   void act(List<Player> players, List<Player> viewers) {
      Player p = this.friend(players.isEmpty() ? viewers : players);
      if (p != null) {
         int t = this.t;
         boolean hopping = t >= 70 && t < 112;
         double hop = hopping ? Math.max(0.0, Math.sin((t % 10) / 10.0 * Math.PI)) * 1.1 : 0.0;
         if (this.dropped != null && t >= 185) {
            this.walk(this.dropAt, 0.6, 0.0);
            this.face(this.dropAt);
         } else {
            this.walk(p.getLocation(), hopping ? 4.5 : 3.0, hop);
            this.face(p.getLocation());
         }

         if (this.quick) {
            if (t == 5) {
               this.say("hi");
            }
         } else {
            switch (t) {
               case 10 -> this.say("hi");
               case 45 -> this.say("hello!!");
               case 85 -> this.say("wanna team?");
               case 115, 127 -> {
                  this.f.rig.playOnce("strike_0");
                  Location feet = this.f.base.getLocation();
                  feet.getWorld().spawnParticle(Particle.BLOCK, feet.clone().add(0.0, 0.1, 0.0), 14, 0.3, 0.1, 0.3, 0.0, Material.GRASS_BLOCK.createBlockData());
                  feet.getWorld().playSound(feet, Sound.BLOCK_GRASS_HIT, 1.0F, 1.0F);
               }
               case 135 -> {
                  this.hold(Material.POPPY);
                  ItemStack chest = p.getInventory().getChestplate();
                  this.say(chest != null && !chest.getType().isAir() ? "nice armor" : "where is ur armor lol");
                  ItemStack hand = p.getInventory().getItemInMainHand();
                  this.sword = hand.getType().isAir() ? "stuff" : (hand.getType().name().contains("AXE") ? "axe" : "sword");
               }
               case 160 -> this.hold(Material.BREAD);
               case 170 -> {
                  this.hold(null);
                  this.dropAt = p.getLocation().clone();
                  this.dropAt.setY(this.f.home.getY());
                  this.dropped = this.prop(this.hand(), Material.BREAD);
                  this.dropped.setTeleportDuration(10);
                  ItemDisplay d = this.dropped;
                  Location to = this.dropAt.clone().add(0.0, 0.25, 0.0);
                  this.f.base.getWorld().playSound(this.f.base.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6F, 0.6F);
                  this.say("here");
                  dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.pantheon.SteveIntro").runTask(dk.ondskabensherre.eventyr.Eventyr.get(), () -> {
                     if (d.isValid()) {
                        d.teleport(to);
                     }
                  });
               }
               case 205 -> {
                  for (Player v : this.f.audience()) {
                     v.sendMessage(Component.text("Steve has made the advancement ").append(Component.text("[Getting an Upgrade]", NamedTextColor.GREEN)));
                  }
               }
               case 225 -> this.say("can i have ur " + this.sword);
               case 245 -> this.say("pls");
               default -> {
               }
            }

            // Crouch-spam hello.
            if (t >= 30 && t < 62) {
               if (t % 6 == 0) {
                  this.f.rig.playOnce("crouch");
               } else if (t % 6 == 3) {
                  this.f.rig.stop();
               }
            }

            // He picks the bread back up.
            if (this.dropped != null && t >= 190 && this.f.base.getLocation().distanceSquared(this.dropAt) < 1.5) {
               this.props.remove(this.dropped);
               this.dropped.remove();
               this.dropped = null;
               this.f.base.getWorld().playSound(this.dropAt, Sound.ENTITY_ITEM_PICKUP, 1.0F, 1.0F);
               this.say("lol");
            }

            if (this.dropped != null && t >= 230) {
               this.props.remove(this.dropped);
               this.dropped.remove();
               this.dropped = null;
            }
         }
      }
   }

   void startTurn(List<Player> players, List<Player> viewers) {
      this.turn = this.t;
      this.hold(null);
      if (this.dropped != null) {
         this.props.remove(this.dropped);
         this.dropped.remove();
         this.dropped = null;
      }

      this.f.rig.stop();
      this.f.rig.setWalking(false);
      this.mark = this.friend(players.isEmpty() ? viewers : players);
      if (this.mark != null) {
         this.face(this.mark.getLocation());
      }

      // Silence.
      for (Player p : viewers) {
         p.stopSound("eventyr:music.boss_steve", SoundCategory.MUSIC);
      }
   }

   boolean turnTick(List<Player> players, List<Player> viewers) {
      int k = this.t - this.turn;
      if (this.mark != null && k < 30) {
         this.face(this.mark.getLocation());
      }

      if (k == 30) {
         // Head snap, then the owner's sting from his position: "I am Steve" (3.25 s = 65 ticks). The punch lands as it ends.
         Location at = this.f.base.getLocation().add(0.0, 1.6, 0.0);
         for (Player p : viewers) {
            p.playSound(at, "eventyr:steve.i_am_steve", SoundCategory.HOSTILE, 2.0F, 1.0F);
         }

         Location b = this.f.base.getLocation();
         Player m = this.mark != null && this.mark.isValid() ? this.mark : this.friend(players.isEmpty() ? viewers : players);
         Vector d = m == null ? new Vector(0, 0, 1) : m.getLocation().toVector().subtract(b.toVector()).setY(0);
         if (d.lengthSquared() < 1.0E-4) {
            d = new Vector(0, 0, 1);
         }

         d.normalize();
         this.lane = new GodShape(GodShape.Kind.LANE, b.getX() + d.getX() * 7.0, b.getZ() + d.getZ() * 7.0, d.getX(), d.getZ(), 1.6, 7.0);
         this.f.rig.playSpan("windup_1", PUNCH - 30);
      }

      if (k == PUNCH - 8) {
         this.say("ok");
      }

      if (this.lane != null && k > 30 && k < PUNCH && k % 2 == 0) {
         for (Player p : viewers) {
            for (double[] at : this.lane.outline()) {
               PantheonAtmosphere.dust(p, new Location(this.f.home.getWorld(), at[0], this.f.home.getY() + 0.15, at[1]), 0xFF2020, 1.6F);
            }
         }
      }

      if (k == PUNCH && this.lane != null) {
         this.f.rig.playOnce("strike_1");
         Location b = this.f.base.getLocation();
         b.getWorld().playSound(b, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.HOSTILE, 2.0F, 0.5F);
         b.getWorld().playSound(b, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.HOSTILE, 1.2F, 1.4F);
         b.getWorld().spawnParticle(Particle.SONIC_BOOM, b.clone().add(this.lane.dx() * 4.0, 1.0, this.lane.dz() * 4.0), 1);

         for (Player p : players) {
            if (this.lane.contains(p.getLocation().getX(), p.getLocation().getZ())) {
               // Real damage, but never lethal: half of max health, capped at health - 1.
               AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
               double max = a == null ? 20.0 : a.getValue();
               double amount = Math.min(max * 0.5, p.getHealth() - 1.0);
               if (amount > 0.0) {
                  p.setNoDamageTicks(0);
                  p.damage(amount, DamageSource.builder(DamageType.MAGIC).withCausingEntity(this.f.base).withDirectEntity(this.f.base).build());
               }

               p.setVelocity(new Vector(this.lane.dx() * 2.2, 0.6, this.lane.dz() * 2.2));
               p.setFallDistance(0.0F);
            }
         }

         for (Player p : viewers) {
            p.sendHurtAnimation(0.0F);
         }
      }

      if (k == PUNCH + 10) {
         for (Player p : viewers) {
            p.showTitle(
               Title.title(
                  Component.text("STEVE", NamedTextColor.WHITE),
                  Component.text("Steve is not your friend.", NamedTextColor.GRAY),
                  Title.Times.times(Duration.ofMillis(150L), Duration.ofMillis(2200L), Duration.ofMillis(600L))
               )
            );
            p.playSound(this.f.home, "eventyr:music.boss_steve_feral", SoundCategory.MUSIC, 0.8F, 1.0F);
            p.getPersistentDataContainer().set(dk.ondskabensherre.eventyr.Keys.key("steve_feral_seen"), org.bukkit.persistence.PersistentDataType.BYTE, (byte)1);
         }

         return true;
      } else {
         return false;
      }
   }

   void close() {
      for (Display d : this.props) {
         d.remove();
      }

      this.props.clear();
      this.held = null;
      this.dropped = null;
   }
}
