package dk.ondskabensherre.eventyr.immortal;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * A wireframe drawn with glowing bar displays that all stand on one origin, so the whole frame moves with a single
 * teleport per bar and turns through interpolated transformations: a cube of 12 bars.
 */
final class Wire {

    private static final int[][] EDGES = {{0, 1}, {1, 3}, {3, 2}, {2, 0}, {4, 5}, {5, 7}, {7, 6}, {6, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};

    final List<BlockDisplay> bars = new ArrayList<>();
    private final float thick;

    /** {@code count} bars at {@code at}, coloured round the prism from {@code colourOffset}. */
    Wire(Location at, int count, float thick, int colourOffset) {
        this.thick = thick;
        for (int i = 0; i < count; i++) {
            int c = Fx.prism(i + colourOffset);
            BlockDisplay d = Fx.block(at, Fx.CONCRETE[Math.floorMod(i + colourOffset, Fx.CONCRETE.length)], 0.01f, 0.01f, 0.01f, c);
            d.setViewRange(8f);
            bars.add(d);
        }
    }

    static Vector3f[] corners(Quaternionf q, float half, Vector3f centre) {
        Vector3f[] c = new Vector3f[8];
        for (int i = 0; i < 8; i++) {
            Vector3f v = new Vector3f((i & 1) == 0 ? -half : half, (i & 2) == 0 ? -half : half, (i & 4) == 0 ? -half : half);
            c[i] = q.transform(v).add(centre);
        }
        return c;
    }

    /** Lays the first 12 bars out as a cube. */
    void cube(Quaternionf q, float half, Vector3f centre, int ticks) {
        Vector3f[] c = corners(q, half, centre);
        for (int i = 0; i < 12 && i < bars.size(); i++) Fx.edge(bars.get(i), c[EDGES[i][0]], c[EDGES[i][1]], thick, new Quaternionf(), ticks);
    }

    void teleport(Location at) {
        for (BlockDisplay d : bars) if (d.isValid()) d.teleport(Fx.flat0(at));
    }

    /** Shifts every bar's glow one colour along the prism. */
    void cycle(int phase) {
        for (int i = 0; i < bars.size(); i++) {
            BlockDisplay d = bars.get(i);
            if (d.isValid()) d.setGlowColorOverride(Color.fromRGB(Fx.prism(i + phase)));
        }
    }

    void fade(int ticks) {
        for (BlockDisplay d : bars) Fx.fadeOut(d, ticks);
        bars.clear();
    }

    void remove() {
        for (BlockDisplay d : bars) Fx.remove(d);
        bars.clear();
    }
}
