package dk.ondskabensherre.eventyr.mythic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class MythicSky {
   private static final Map<UUID, MythicSky.View> VIEWS = new HashMap<>();

   private MythicSky() {
   }

   static Runnable privateTime(Player p, long time) {
      Object lease = new Object();
      MythicSky.View view = VIEWS.computeIfAbsent(p.getUniqueId(), id -> new MythicSky.View(p));
      view.layers.put(lease, time);
      view.apply();
      return () -> release(view, lease);
   }

   static Runnable open(Cine.Cast c, final Location at, final double radius, final int life, final long time) {
      final Object lease = new Object();
      final boolean[] active = new boolean[]{true};
      final Runnable close = () -> {
         active[0] = false;

         for (MythicSky.View view : new ArrayList<>(VIEWS.values())) {
            release(view, lease);
         }
      };
      MFx.start(
         c.p,
         new MFx.Effect() {
            @Override
            public boolean tick(int age) {
               if (active[0] && age < life) {
                  if (age % 5 != 0) {
                     return true;
                  } else {
                     for (MythicSky.View view : new ArrayList<>(MythicSky.VIEWS.values())) {
                        if (view.layers.containsKey(lease)
                           && (
                              !view.player.isOnline()
                                 || view.player.isDead()
                                 || view.player.getWorld() != at.getWorld()
                                 || view.player.getLocation().distanceSquared(at) > radius * radius
                           )) {
                           MythicSky.release(view, lease);
                        }
                     }

                     for (Player p : at.getWorld().getPlayers()) {
                        if (!p.isDead() && !(p.getLocation().distanceSquared(at) > radius * radius)) {
                           MythicSky.View viewx = MythicSky.VIEWS.computeIfAbsent(p.getUniqueId(), id -> new MythicSky.View(p));
                           if (viewx.layers.putIfAbsent(lease, time) == null) {
                              viewx.apply();
                           }
                        }
                     }

                     return true;
                  }
               } else {
                  return false;
               }
            }

            @Override
            public void end() {
               close.run();
            }
         }
      );
      return close;
   }

   private static void release(MythicSky.View view, Object lease) {
      if (view.layers.remove(lease) != null) {
         view.apply();
         if (view.layers.isEmpty()) {
            VIEWS.remove(view.player.getUniqueId());
         }
      }
   }

   static void quit(Player p) {
      MythicSky.View view = VIEWS.remove(p.getUniqueId());
      if (view != null) {
         view.layers.clear();
         view.apply();
      }
   }

   static void clear() {
      for (MythicSky.View view : new ArrayList<>(VIEWS.values())) {
         quit(view.player);
      }
   }

   private static final class View {
      final Player player;
      final long original;
      final boolean relative;
      final Map<Object, Long> layers = new LinkedHashMap<>();
      long applied;

      View(Player p) {
         this.player = p;
         this.relative = p.isPlayerTimeRelative();
         this.original = this.relative ? p.getPlayerTimeOffset() : p.getPlayerTime();
      }

      boolean dark;

      /**
       * 2026-11-06 (owner: "make sure it goes back after"): the apply branch was lost in the decompile restore, so the
       * sky never changed and the restore check never matched. Now the newest layer sets the private sky, and once the
       * last layer is released the player's own sky (fixed or normal day cycle) is always put back exactly.
       */
      void apply() {
         if (!this.player.isOnline()) return;
         if (this.layers.isEmpty()) {
            if (this.dark) {
               if (this.relative && this.original == 0) this.player.resetPlayerTime();
               else this.player.setPlayerTime(this.original, this.relative);
               this.dark = false;
            }
            return;
         }
         long t = 0;
         for (long v : this.layers.values()) t = v;   // newest lease wins
         this.player.setPlayerTime(t, false);
         this.applied = t;
         this.dark = true;
      }
   }
}
