package dk.ondskabensherre.eventyr.train;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

/**
 * A sky rail stop: the block you click (a halt's station bell or a Sky Rail Beacon), the spot a rider is set down
 * on when a ride is cancelled ({@code r*}), the point on the sky line where the seat stops ({@code s*}), the
 * direction trains leave in ({@code f*}) and the side the climb turns to ({@code v*}).
 */
record Station(String id, String name, String kind, String world, int bx, int by, int bz,
               double rx, double ry, double rz, double sx, double sy, double sz,
               double fx, double fz, double vx, double vz, String owner) {

    static final String HALT = "halt", BEACON = "beacon", TEMP = "temp";

    World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    boolean is(Block b) {
        return b.getX() == bx && b.getY() == by && b.getZ() == bz && b.getWorld().getName().equals(world);
    }

    Location block() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, bx + 0.5, by + 0.5, bz + 0.5);
    }

    /** Where a rider stands again after a cancelled ride. */
    Location back() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, rx, ry, rz, TrainModel.yaw(forward()), 0);
    }

    Vector stop() {
        return new Vector(sx, sy, sz);
    }

    Vector forward() {
        return new Vector(fx, 0, fz);
    }

    Vector side() {
        return new Vector(vx, 0, vz);
    }
}
