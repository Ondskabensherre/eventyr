package dk.ondskabensherre.eventyr.pantheon;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Feral Steve's PvP brain (STEVE_FINAL.md "AI"). Cheap: one sample of every fighter each 5 ticks (position, velocity,
 * stillness, eating, threat) and a committed target re-scored each 10 ticks. It only chooses: where Steve stands, who
 * he focuses and which telegraphed attack fits the situation. It never shortens a lethal telegraph.
 */
final class SteveBrain {
   static final int SAMPLE = 5;
   final SteveFight s;
   final Random random;
   final Map<UUID, SteveBrain.Read> reads = new HashMap<>();
   Player target;
   int committedUntil;
   int strafe = 1;
   int strafeFlip;
   int wtap;
   int ranged;
   int rangedDecay;
   UUID archer;
   int coverReady;
   int rushUntil = -1;
   int announce;

   SteveBrain(SteveFight s) {
      this.s = s;
      this.random = s.random;
   }

   // ------------------------------------------------------------------ perception

   void sense(List<Player> players, int age) {
      if (age % SAMPLE == 0) {
         for (Player p : players) {
            SteveBrain.Read r = this.reads.computeIfAbsent(p.getUniqueId(), k -> new SteveBrain.Read(p.getLocation()));
            Location now = p.getLocation();
            Vector v = now.toVector().subtract(r.last.toVector()).multiply(1.0 / SAMPLE);
            r.vel = v.setY(0);
            double moved = now.toVector().setY(0).distance(r.last.toVector().setY(0));
            r.still = moved < 0.25 ? r.still + SAMPLE : 0;
            r.last = now.clone();
            if (age % 100 == 0) {
               r.bucket = (r.bucket + 1) % r.dmg.length;
               r.dmg[r.bucket] = 0.0;
            }

            // Kiting: moving away from him while far.
            Vector away = now.toVector().subtract(this.s.f.base.getLocation().toVector()).setY(0);
            r.kiting = away.lengthSquared() > 144.0 && r.vel.dot(away.normalize()) > 0.12 ? r.kiting + 1 : 0;
            r.high = now.getY() > this.s.home.getY() + 2.5 ? r.high + SAMPLE : 0;
            r.eating = p.isHandRaised() && consumable(p.getActiveItem());
            r.airborne = !p.isOnGround() && now.getY() > this.s.home.getY() + 0.9;
         }

         if (age % 100 == 0) {
            this.reads.keySet().removeIf(id -> players.stream().noneMatch(p -> p.getUniqueId().equals(id)));
         }

         if (--this.rangedDecay <= 0) {
            this.ranged = Math.max(0, this.ranged - 1);
            this.rangedDecay = 8;
         }
      }

      if (age % 10 == 0) {
         this.choose(players, age);
      }
   }

   static boolean consumable(ItemStack i) {
      if (i == null) {
         return false;
      } else {
         Material m = i.getType();
         return m.isEdible() || m == Material.POTION || m == Material.MILK_BUCKET || m == Material.HONEY_BOTTLE;
      }
   }

   SteveBrain.Read read(Player p) {
      return this.reads.computeIfAbsent(p.getUniqueId(), k -> new SteveBrain.Read(p.getLocation()));
   }

   static double hpFrac(Player p) {
      AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
      double max = a == null ? 20.0 : a.getValue();
      return max <= 0.0 ? 1.0 : p.getHealth() / max;
   }

   /** Called from SteveFight.damage: who hurts him and how (projectiles build ranged pressure). */
   void hurtBy(Player p, double amount, boolean projectile) {
      SteveBrain.Read r = this.read(p);
      r.dmg[r.bucket] += Math.max(0.0, amount);
      if (projectile) {
         this.ranged++;
         this.archer = p.getUniqueId();
      }
   }

   double isolation(Player p, List<Player> players) {
      double best = 40.0;

      for (Player o : players) {
         if (o != p) {
            best = Math.min(best, o.getLocation().distance(p.getLocation()));
         }
      }

      return players.size() <= 1 ? 0.0 : Math.min(1.5, best / 10.0);
   }

   static boolean support(Player p) {
      String n = p.getInventory().getItemInMainHand().getType().name();
      String id = dk.ondskabensherre.eventyr.item.ItemModule.idOf(p.getInventory().getItemInMainHand());
      return n.contains("POTION")
         || n.equals("GOLDEN_APPLE")
         || n.equals("TOTEM_OF_UNDYING")
         || id != null && (id.contains("staff") || id.contains("wand") || id.contains("heal") || id.contains("scepter"));
   }

   double score(Player p, List<Player> players, double maxThreat) {
      SteveBrain.Read r = this.read(p);
      // Damage dealt to him over the last 15-20 s dominates: he hunts the biggest damage dealers.
      double sc = (maxThreat > 0.0 ? r.threat() / maxThreat : 0.0) * 3.0
         + (1.0 - hpFrac(p)) * 1.6
         + this.isolation(p, players)
         + (support(p) ? 0.5 : 0.0)
         + (r.still >= 60 ? 0.6 : 0.0)
         + (r.eating ? 1.2 : 0.0);
      double d = p.getLocation().distance(this.s.f.base.getLocation());
      return sc - d * 0.02;
   }

   /** Focus with commitment: switch only when the commitment ran out or someone is clearly better (+0.6). */
   void choose(List<Player> players, int age) {
      if (players.isEmpty()) {
         this.target = null;
      } else {
         double maxThreat = 0.0;

         for (Player p : players) {
            maxThreat = Math.max(maxThreat, this.read(p).threat());
         }

         Player best = null;
         double bestScore = -1.0E9;

         for (Player p : players) {
            double sc = this.score(p, players, maxThreat);
            if (sc > bestScore) {
               bestScore = sc;
               best = p;
            }
         }

         // Unreachable: gone, or perched 2.5+ blocks up for 3 s.
         boolean lost = this.target == null || !players.contains(this.target) || this.read(this.target).high >= 60;
         double current = lost ? -1.0E9 : this.score(this.target, players, maxThreat);
         boolean overtaken = !lost && best != null && this.read(best).threat() > this.read(this.target).threat() * 1.3 + 20.0;
         if (lost || overtaken || age >= this.committedUntil && bestScore > current + 0.3) {
            if (best != this.target) {
               this.committedUntil = age + 120 + this.random.nextInt(80);
               if (best != null && maxThreat > 0.0 && this.read(best).threat() >= maxThreat && age >= this.announce) {
                  this.announce = age + 300;
                  best.sendActionBar(Component.text("Steve is hunting you - you hit him hardest.", NamedTextColor.RED));
                  if (this.random.nextInt(3) == 0) {
                     this.s.chat(this.s.f.audience(), "<Steve> " + (this.random.nextBoolean() ? "you." : best.getName().toLowerCase() + "."), NamedTextColor.WHITE);
                  }
               }
            }

            this.target = best;
         }

         // Someone eating or drinking near him gets rushed.
         if (this.target != null && this.read(this.target).eating && this.rushUntil < age) {
            this.rushUntil = age + 30;
         }
      }
   }

   Player target(List<Player> players) {
      return this.target != null && players.contains(this.target) ? this.target : players.get(this.random.nextInt(players.size()));
   }

   /** Where p will be in {@code ticks}: velocity lead, capped at 5 blocks so a telegraph is never off-screen. */
   Location lead(Player p, int ticks) {
      Vector v = this.read(p).vel.clone().multiply(ticks);
      if (v.lengthSquared() > 25.0) {
         v.normalize().multiply(5.0);
      }

      Location at = p.getLocation().clone().add(v);
      at.setY(this.s.home.getY());
      return at;
   }

   Player camper(List<Player> players) {
      Location b = this.s.f.base.getLocation();

      for (Player p : players) {
         if (this.read(p).still >= 60 && p.getLocation().distanceSquared(b) > 100.0) {
            return p;
         }
      }

      return null;
   }

   boolean grouped(List<Player> players) {
      for (int i = 0; i < players.size(); i++) {
         for (int j = i + 1; j < players.size(); j++) {
            if (players.get(i).getLocation().distanceSquared(players.get(j).getLocation()) < 25.0) {
               return true;
            }
         }
      }

      return false;
   }

   // ------------------------------------------------------------------ movement

   /** Desired step this tick: keep range, strafe to the target's back, W-tap in melee, rush eaters. */
   Vector step(Player p, int age, int phase) {
      Location b = this.s.f.base.getLocation();
      Vector to = p.getLocation().toVector().subtract(b.toVector()).setY(0);
      double dist = to.length();
      if (dist < 1.0E-3) {
         return new Vector();
      } else {
         to.multiply(1.0 / dist);
         Vector side = new Vector(-to.getZ(), 0.0, to.getX());
         if (age >= this.strafeFlip) {
            this.strafeFlip = age + 18 + this.random.nextInt(26);
            // Flank: strafe toward the side of the target's back when they face him, else random.
            Vector look = p.getLocation().getDirection().setY(0);
            this.strafe = look.dot(to) < -0.5 ? (look.dot(side) > 0.0 ? -1 : 1) : (this.random.nextBoolean() ? 1 : -1);
         }

         double speed = (0.30 + phase * 0.045) * (age < this.s.rageUntil ? 1.35 : 1.0);
         boolean rush = age < this.rushUntil;
         if (rush) {
            speed *= 1.8;
         }

         double range = 2.6;
         Vector move;
         if (dist > range + 0.6 || rush) {
            move = to.clone().multiply(1.0).add(side.clone().multiply(this.strafe * (dist < 8.0 ? 0.45 : 0.2)));
         } else if (dist < range - 0.8) {
            move = to.clone().multiply(-0.7).add(side.clone().multiply(this.strafe * 0.7));
         } else {
            // W-tap / sprint reset: two ticks back, then forward again, while circling.
            int w = (age + this.wtap) % 16;
            move = side.clone().multiply(this.strafe).add(to.clone().multiply(w < 2 ? -0.8 : 0.25));
         }

         return move.lengthSquared() < 1.0E-4 ? move : move.normalize().multiply(speed);
      }
   }

   // ------------------------------------------------------------------ attack choice

   /**
    * The situational pick: returns an attack the phase allows, or null for the weighted phase pool.
    * Order: camper -> pearl, ranged pressure -> cover/pearl to the archer, low HP target -> execute lane,
    * airborne -> juggle crit, grouped -> phase AoE, far -> phase ranged, close -> phase melee.
    */
   String situational(List<Player> players, int phase, List<String> allowed, int age) {
      Player t = this.target(players);
      SteveBrain.Read r = this.read(t);
      double dist = t.getLocation().distance(this.s.f.base.getLocation());
      if (r.kiting >= 2 && r.threat() > 0.0) {
         // The top damage dealer is kiting: blink onto them.
         return "hunt";
      } else if (this.camper(players) != null && allowed.contains("pearl")) {
         return "pearl";
      } else if (this.ranged >= 3 && age >= this.coverReady) {
         this.coverReady = age + 300;
         this.ranged = 0;
         return "cover";
      } else if (hpFrac(t) < 0.35 && allowed.contains("punch")) {
         return "punch";
      } else if (r.airborne) {
         return "juggle";
      } else if (this.grouped(players)) {
         String[] aoe = switch (phase) {
            case 0 -> new String[]{"pillar", "combo"};
            case 1 -> new String[]{"tnt", "crystal"};
            case 2 -> new String[]{"steal", "critchain"};
            case 3 -> new String[]{"anvils", "cage"};
            default -> dist < 6.0 ? new String[]{"killaura"} : new String[]{"tnt", "lag"};
         };
         return aoe[this.random.nextInt(aoe.length)];
      } else if (dist > 14.0) {
         String[] far = switch (phase) {
            case 0 -> new String[]{"bridge", "crit", "bait"};
            case 1 -> new String[]{"crossbow", "water", "bait"};
            case 2 -> new String[]{"pearl", "bait", "crossbow"};
            case 3 -> new String[]{"fillwall", "crossbow", "bait"};
            default -> new String[]{"reconnect", "lag", "bait"};
         };
         return far[this.random.nextInt(far.length)];
      } else if (dist < 5.0) {
         String[] near = switch (phase) {
            case 0, 1 -> new String[]{"combo", "crit"};
            case 2 -> new String[]{"combo", "steal", "critchain"};
            case 3 -> new String[]{"cage", "combo"};
            default -> new String[]{"killaura", "combo", "clones"};
         };
         return near[this.random.nextInt(near.length)];
      } else {
         return null;
      }
   }

   static final class Read {
      Location last;
      Vector vel = new Vector();
      int still;
      int kiting;
      int high;
      final double[] dmg = new double[4];
      int bucket;
      boolean eating;
      boolean airborne;

      Read(Location at) {
         this.last = at.clone();
      }

      /** Raw damage this player dealt to Steve in the last 15-20 s (four 5-second buckets). */
      double threat() {
         return this.dmg[0] + this.dmg[1] + this.dmg[2] + this.dmg[3];
      }
   }
}
