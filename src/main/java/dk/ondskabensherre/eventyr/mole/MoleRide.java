package dk.ondskabensherre.eventyr.mole;

import dk.ondskabensherre.eventyr.util.ReturnTickets;
import dk.ondskabensherre.eventyr.util.Travel;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

final class MoleRide {
   final Player player;
   final MoleModule module;
   final MoleModule.Stop origin;
   final MoleTerrain terrain;
   final BorePath.Cell start;
   final BorePath.Cell goal;
   final ReturnTickets.Ticket ticket;
   final Set<BorePath.Cell> preferred;
   private BorePath planner;
   private BorePath.Cell waypoint;
   private List<BorePath.Cell> path;
   private final List<BorePath.Cell> dug = new ArrayList<>();
   private MoleModel model;
   MoleRide.Phase phase = MoleRide.Phase.PLAN;
   private int age;
   private int phaseTicks;
   private int index;
   private int cutAhead;
   private int replans;
   private double fraction;
   private Location position;
   private boolean boarded;
   private int legAttempt;
   boolean ejecting;

   MoleRide(MoleModule module, Player player, MoleModule.Stop origin, BorePath.Cell goal, ReturnTickets.Ticket ticket, Set<BorePath.Cell> preferred) {
      this.module = module;
      this.player = player;
      this.origin = origin;
      this.goal = goal;
      this.ticket = ticket;
      this.preferred = preferred;
      this.terrain = new MoleTerrain(module, player);
      this.position = player.getLocation();
      this.start = cell(this.position);
      this.terrain.endpoints(origin, this.start, goal);
      this.plot(this.start);
      this.dug.add(this.start);
   }

   private BorePath.Cell leg(BorePath.Cell from) {
      int distance = from.distance(this.goal);
      if (distance <= 96) {
         return this.goal;
      } else {
         double u = 96.0 / distance;
         int[][] detours = new int[][]{{0, 0}, {24, 0}, {-24, 0}, {0, 24}, {0, -24}, {48, 0}, {-48, 0}, {0, 48}, {0, -48}};
         int[] offset = detours[Math.min(this.legAttempt, detours.length - 1)];
         return new BorePath.Cell(
            from.x() + (int)Math.round((this.goal.x() - from.x()) * u) + offset[0],
            from.y() + (int)Math.round((this.goal.y() - from.y()) * u),
            from.z() + (int)Math.round((this.goal.z() - from.z()) * u) + offset[1]
         );
      }
   }

   private void plot(BorePath.Cell from) {
      this.waypoint = this.leg(from);
      this.planner = new BorePath(from, this.waypoint, this.terrain, this.preferred);
   }

   private boolean detour() {
      if (!this.waypoint.equals(this.goal) && ++this.legAttempt <= 8) {
         this.plot(cell(this.position));
         return true;
      } else {
         return false;
      }
   }

   boolean aboard() {
      return this.boarded;
   }

   static BorePath.Cell cell(Location at) {
      return new BorePath.Cell(at.getBlockX(), at.getBlockY(), at.getBlockZ());
   }

   Location at(BorePath.Cell c) {
      return new Location(this.terrain.world, c.x() + 0.5, c.y(), c.z() + 0.5, this.position.getYaw(), 0.0F);
   }

   private void next(MoleRide.Phase p) {
      this.phase = p;
      this.phaseTicks = 0;
   }

   boolean tick(int[] blockBudget, long deadline) {
      this.age++;
      this.phaseTicks++;
      if (this.phase == MoleRide.Phase.DONE) {
         return false;
      } else if (!this.player.isOnline() || this.player.isDead() || !this.player.getWorld().equals(this.terrain.world)) {
         this.close(null);
         return false;
      } else if (this.age > 54000) {
         this.close("The Mole timed out. Your return ticket is safe.");
         return false;
      } else if (this.phase == MoleRide.Phase.PLAN) {
         if (!this.boarded) {
            Boolean pickup = this.origin != null ? Boolean.TRUE : this.terrain.open(this.start);
            if (pickup == null) {
               return true;
            }

            if (!pickup) {
               this.close("The pickup chamber cannot be cleared safely. Move to an open area; keep your ticket.");
               return false;
            }
         }

         if (this.boarded && this.player.getVehicle() != this.model.seat()) {
            this.close("You left the Mole.");
            return false;
         } else if (!this.boarded && this.position.distanceSquared(this.player.getLocation()) > 36.0) {
            this.close("You left the Mole station. Booking cancelled.");
            return false;
         } else {
            Boolean destination = this.terrain.open(this.waypoint);
            if (destination == null) {
               return true;
            } else if (destination) {
               this.planner.step(24, deadline);
               if (this.planner.failed()) {
                  if (this.detour()) {
                     return true;
                  } else {
                     this.close("No safe tunnel found. Builds and stations have a ten-block buffer; structures and protected areas are avoided.");
                     return false;
                  }
               } else {
                  if (this.planner.result() != null) {
                     this.path = this.planner.result();
                     this.index = 0;
                     this.cutAhead = 0;
                     this.fraction = 0.0;
                     if (this.boarded) {
                        this.next(MoleRide.Phase.BORE);
                     } else {
                        this.model = new MoleModel(this.position.clone().add(0.0, -4.0, 0.0));
                        this.next(MoleRide.Phase.ARRIVE);
                     }
                  } else if (this.age % 40 == 0) {
                     this.player.sendActionBar(Component.text("Magma Mole: plotting a safe tunnel...", NamedTextColor.GOLD));
                  }

                  return true;
               }
            } else if (this.detour()) {
               return true;
            } else {
               this.close("The destination cannot be reached without damaging protected terrain or a build. Keep your ticket.");
               return false;
            }
         }
      } else if (this.model != null && this.model.valid()) {
         if (this.phase == MoleRide.Phase.ARRIVE) {
            if (this.position.distanceSquared(this.player.getLocation()) > 36.0) {
               this.close("Stay by the pickup point until the Mole arrives.");
               return false;
            }

            this.model.pose(this.position.clone().add(0.0, -4.0 * (1.0 - Math.min(1.0, this.phaseTicks / 35.0)), 0.0), 0.05);
            if (this.phaseTicks >= 35) {
               this.next(MoleRide.Phase.BOARD);
            }
         } else if (this.phase == MoleRide.Phase.BOARD) {
            String blocked = this.module.blocked(this.player, false);
            if (blocked != null) {
               this.close(blocked);
               return false;
            }

            if (!this.model.seat().addPassenger(this.player)) {
               this.close("The Mole hatch is blocked. Keep your ticket.");
               return false;
            }

            this.boarded = true;
            this.module.saveRecovery(this.player, this.position);
            this.next(MoleRide.Phase.BORE);
         } else if (this.phase == MoleRide.Phase.BORE) {
            if (this.player.getVehicle() != this.model.seat()) {
               this.close("You left the Mole (Shift). Your return ticket is kept.");
               return false;
            }

            int until;
            for (until = Math.min(this.path.size() - 1, this.index + 10);
               this.cutAhead <= until && blockBudget[0] > 0 && System.nanoTime() < deadline;
               this.cutAhead++
            ) {
               if (!this.terrain.cut(this.path.get(this.cutAhead), blockBudget, deadline)) {
                  if (this.terrain.failure != null) {
                     if (++this.replans > 5) {
                        this.close("The route changed too often. The Mole stopped safely.");
                        return false;
                     }

                     this.player.sendMessage(Component.text(this.terrain.failure, NamedTextColor.GOLD));
                     this.terrain.failure = null;
                     this.terrain.invalidate();
                     this.preferred.addAll(this.dug);
                     this.plot(cell(this.position));
                     this.next(MoleRide.Phase.PLAN);
                  }

                  return true;
               }
            }

            if (this.cutAhead <= until) {
               return true;
            }

            if (this.index >= this.path.size() - 1) {
               if (!this.path.get(this.index).equals(this.goal)) {
                  this.terrain.trim(cell(this.position));
                  this.terrain.invalidate();
                  this.legAttempt = 0;
                  this.plot(cell(this.position));
                  this.next(MoleRide.Phase.PLAN);
                  return true;
               }

               this.arrive();
               return false;
            }

            double step = Math.min(1.5, 0.35 + this.age % 100000 * 0.012);
            this.fraction += step;

            while (this.fraction >= 1.0 && this.index < this.path.size() - 1 && this.index + 1 < this.cutAhead) {
               this.fraction--;
               this.index++;
               this.dug.add(this.path.get(this.index));
            }

            if (this.index + 1 >= this.cutAhead || this.index >= this.path.size() - 1) {
               this.fraction = Math.min(this.fraction, 0.95);
            }

            int nextIdx = Math.min(this.path.size() - 1, this.index + 1);
            Location from = this.at(this.path.get(this.index));
            Location to = this.at(this.path.get(nextIdx));
            Vector delta = to.toVector().subtract(from.toVector());
            this.position = from.clone().add(delta.clone().multiply(nextIdx == this.index ? 0.0 : this.fraction));
            if (delta.getX() != 0.0 || delta.getZ() != 0.0) {
               this.position.setYaw((float)Math.toDegrees(Math.atan2(-delta.getX(), delta.getZ())));
            }

            this.model.pose(this.position, 1.0);
            if (this.age % 20 == 0) {
               this.player
                  .sendActionBar(
                     Component.text(
                        "Magma Mole  "
                           + Math.round(100.0 * this.index / Math.max(1, this.path.size() - 1))
                           + "%  |  "
                           + this.goal.x()
                           + " "
                           + this.goal.y()
                           + " "
                           + this.goal.z(),
                        NamedTextColor.GOLD
                     )
                  );
            }
         }

         return true;
      } else {
         this.close("The Mole stopped. Keep your ticket.");
         return false;
      }
   }

   private void arrive() {
      this.ejecting = true;
      this.player.leaveVehicle();
      this.ejecting = false;
      this.boarded = false;
      if (!Travel.teleport(this.player, this.at(this.goal))) {
         this.close("The destination teleport was refused. The Mole stopped safely.");
      } else {
         if (this.ticket != null) {
            if (!ReturnTickets.get().consume(this.player, this.ticket)) {
               this.player.sendMessage(Component.text("Return ticket save failed. Keep it and tell an admin.", NamedTextColor.RED));
            }
         } else {
            String route = this.module.saveRoute(this.dug);
            if (!ReturnTickets.get().issue(this.player, "mole", this.origin.location(), this.origin.name(), route)) {
               this.player.sendMessage(Component.text("Return ticket save failed. Tell an admin.", NamedTextColor.RED));
            }
         }

         this.player.sendMessage(Component.text("Magma Mole arrived. Your tunnel stays behind.", NamedTextColor.GOLD));
         this.close(null);
      }
   }

   void close(String message) {
      if (this.phase != MoleRide.Phase.DONE) {
         boolean seated = this.model != null && this.player.getVehicle() == this.model.seat();
         this.next(MoleRide.Phase.DONE);
         this.ejecting = true;
         if (seated) {
            this.player.leaveVehicle();
         }

         if (this.model != null) {
            this.model.remove();
         }

         this.terrain.close();
         if (this.ticket != null) {
            ReturnTickets.get().release(this.ticket);
         }

         if (this.player.isOnline() && !this.player.isDead()) {
            if (seated && this.player.getWorld().equals(this.terrain.world) && Travel.teleport(this.player, this.position)) {
               this.module.clearRecovery(this.player);
            } else if (!seated) {
               this.module.clearRecovery(this.player);
            }

            if (message != null) {
               this.player.sendMessage(Component.text(message, NamedTextColor.GOLD));
            }
         }

         this.ejecting = false;
         this.boarded = false;
      }
   }

   static enum Phase {
      PLAN,
      ARRIVE,
      BOARD,
      BORE,
      DONE;
   }
}
