package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.Random;

/** Where a world-boss fight takes place: a temporary sky arena or (for the stress test) a flat test spot. */
interface Ground {

    World world();

    /** Standing position at the arena center. */
    Location center();

    /** Fighting radius (players further out are near the edge). */
    int radius();

    /** Standing position above floor column (dx, dz) relative to the center, or null if there is no floor. */
    Location stand(int dx, int dz);

    /** A random standing position within {@code maxR} of the center (falls back to the center). */
    default Location randomPoint(Random r, double maxR) {
        for (int i = 0; i < 16; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = Math.sqrt(r.nextDouble()) * maxR;
            Location l = stand((int) Math.round(Math.cos(a) * d), (int) Math.round(Math.sin(a) * d));
            if (l != null) return l;
        }
        return center();
    }

    /** True if {@code l} is inside the fight volume (the arena and the air above it). */
    default boolean inside(Location l) {
        Location c = center();
        if (l.getWorld() != c.getWorld()) return false;
        double dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
        double dy = l.getY() - c.getY();
        return dx * dx + dz * dz <= (radius() + 6.0) * (radius() + 6.0) && dy > -8 && dy < 30;
    }

    /** A flat test spot (no blocks are placed). */
    record Flat(Location centerPoint, int radius) implements Ground {
        @Override public World world() { return centerPoint.getWorld(); }
        @Override public Location center() { return centerPoint.clone(); }
        @Override public Location stand(int dx, int dz) {
            if (dx * dx + dz * dz > radius * radius) return null;
            return centerPoint.clone().add(dx, 0, dz);
        }
    }
}
