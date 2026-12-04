package dk.ondskabensherre.eventyr.pantheon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Bounded warning samples taken from the attack's collision predicate, never a second hitbox. */
final class TelegraphGeometry {
    interface Area { boolean contains(double x, double z); }
    record Point(double x, double z) {}
    record Samples(List<Point> edge, List<Point> fill) {}

    static Samples sample(double x, double z, double radius, Area area) {
        List<Point> edge = new ArrayList<>(), fill = new ArrayList<>();
        for (double a = -radius; a <= radius; a += .75) {
            for (double b = -radius; b <= radius; b += .75) {
                double px = x + a, pz = z + b;
                if (!area.contains(px, pz)) continue;
                if (!area.contains(px + .8, pz) || !area.contains(px - .8, pz)
                        || !area.contains(px, pz + .8) || !area.contains(px, pz - .8))
                    edge.add(new Point(px, pz));
                else fill.add(new Point(px, pz));
            }
        }
        // Thin spatially before sorting so every part of a large hazard remains represented.
        fill = thin(fill, 128);
        fill.sort(Comparator.comparingDouble(p -> Math.hypot(p.x - x, p.z - z)));
        return new Samples(List.copyOf(thin(edge, 160)), List.copyOf(fill));
    }

    static List<Point> thin(List<Point> points, int limit) {
        if (points.size() <= limit) return new ArrayList<>(points);
        List<Point> out = new ArrayList<>();
        for (int i = 0; i < limit; i++) out.add(points.get(i * points.size() / limit));
        return out;
    }
}
