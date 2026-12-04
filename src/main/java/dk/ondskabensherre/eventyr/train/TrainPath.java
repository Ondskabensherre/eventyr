package dk.ondskabensherre.eventyr.train;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * The line a sky train follows: a polyline sampled about every half block, read by arc length. The origin line
 * comes in along the station track, stops at the platform, winds up a helix to cruising height and then runs
 * straight toward the destination; the destination line glides down to a hover point above the landing spot and
 * climbs away behind it. Plain math, no world access.
 */
final class TrainPath {

    private final double[] x, y, z, s;
    private final int n;
    /** Arc length of named points along the line (stop, top of the climb, hover point...). */
    final double mark1, mark2;

    private TrainPath(List<Vector> pts, int i1, int i2) {
        n = pts.size();
        x = new double[n];
        y = new double[n];
        z = new double[n];
        s = new double[n];
        for (int i = 0; i < n; i++) {
            Vector v = pts.get(i);
            x[i] = v.getX();
            y[i] = v.getY();
            z[i] = v.getZ();
            if (i > 0) s[i] = s[i - 1] + Math.sqrt(sq(x[i] - x[i - 1]) + sq(y[i] - y[i - 1]) + sq(z[i] - z[i - 1]));
        }
        mark1 = s[Math.max(0, Math.min(n - 1, i1))];
        mark2 = s[Math.max(0, Math.min(n - 1, i2))];
    }

    private static double sq(double v) {
        return v * v;
    }

    double length() {
        return s[n - 1];
    }

    /** Point at arc length {@code at} (clamped to the line). */
    Vector at(double at) {
        if (at <= 0) return new Vector(x[0], y[0], z[0]);
        if (at >= s[n - 1]) return new Vector(x[n - 1], y[n - 1], z[n - 1]);
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (s[mid] <= at) lo = mid;
            else hi = mid;
        }
        double span = s[hi] - s[lo];
        double f = span < 1e-9 ? 0 : (at - s[lo]) / span;
        return new Vector(x[lo] + (x[hi] - x[lo]) * f, y[lo] + (y[hi] - y[lo]) * f, z[lo] + (z[hi] - z[lo]) * f);
    }

    /** Unit direction of travel at {@code at}. */
    Vector dir(double at) {
        Vector d = at(at + 0.6).subtract(at(at - 0.6));
        return d.lengthSquared() < 1e-9 ? new Vector(0, 0, 1) : d.normalize();
    }

    // ------------------------------------------------------------------ builders

    static double smooth(double u) {
        u = Math.max(0, Math.min(1, u));
        return u * u * (3 - 2 * u);
    }

    /**
     * 0..1 climb profile: eases in over the first {@code EASE} of the turn, climbs at a steady slope, eases out at
     * the top. Leaves the ground faster than a smoothstep (fewer blocks to fly through) with a lower top slope.
     */
    static double climb(double u) {
        u = Math.max(0, Math.min(1, u));
        double m = 1 / (1 - EASE);
        if (u < EASE) return m * u * u / (2 * EASE);
        if (u > 1 - EASE) return 1 - m * (1 - u) * (1 - u) / (2 * EASE);
        return m * (u - EASE / 2);
    }

    private static final double EASE = 0.12;

    /** Angle in [0, 2pi) that turns {@code from} toward {@code to}, positive toward {@code side}. */
    private static double turn(Vector from, Vector side, Vector to) {
        double a = Math.atan2(to.dot(side), to.dot(from));
        return a < 0 ? a + Math.PI * 2 : a;
    }

    /**
     * The departure line of a station: {@code lead} blocks of track behind the stop, the stop point {@code nose}
     * (where the locomotive's nose halts), a helix that turns toward {@code side} while it climbs to {@code top}
     * and leaves it pointing along {@code heading}, then {@code cruise} blocks straight at that height.
     * mark1 = the stop, mark2 = the end of the climb.
     */
    static TrainPath origin(Vector nose, Vector forward, Vector side, Vector heading, double top, double lead, double cruise) {
        List<Vector> pts = new ArrayList<>();
        Vector f = forward.clone().setY(0).normalize();
        Vector v = side.clone().setY(0).normalize();
        Vector h = heading.clone().setY(0).normalize();
        for (double d = -lead; d < 0; d += 0.5) pts.add(nose.clone().add(f.clone().multiply(d)));
        int stop = pts.size();
        pts.add(nose.clone());
        double rise = Math.max(8, top - nose.getY());
        double horiz = rise / Math.tan(Math.toRadians(38));
        double end = turn(f, v, h);
        while (end < horiz / 30) end += Math.PI * 2;
        double r = Math.max(10, horiz / end);
        Vector c = nose.clone().add(v.clone().multiply(r));
        int steps = (int) Math.ceil(end * r / 0.5);
        for (int i = 1; i <= steps; i++) {
            double th = end * i / steps;
            Vector p = c.clone().subtract(v.clone().multiply(r * Math.cos(th))).add(f.clone().multiply(r * Math.sin(th)));
            p.setY(nose.getY() + rise * climb(th / end));
            pts.add(p);
        }
        int climbed = pts.size() - 1;
        Vector last = pts.get(climbed);
        for (double d = 1; d <= cruise; d += 1) pts.add(last.clone().add(h.clone().multiply(d)));
        return new TrainPath(pts, stop, climbed);
    }

    /**
     * The arrival line: {@code lead} blocks straight at {@code startY}, an {@code approach}-block glide down to the
     * hover point {@code hover} along {@code heading}, then a steep climb {@code away} blocks past it.
     * mark1 = the start of the glide, mark2 = the hover point.
     */
    static TrainPath arrival(Vector hover, Vector heading, double startY, double lead, double approach, double away) {
        List<Vector> pts = new ArrayList<>();
        Vector h = heading.clone().setY(0).normalize();
        Vector a = hover.clone().subtract(h.clone().multiply(approach));
        for (double d = -lead; d < 0; d += 1) {
            Vector p = a.clone().add(h.clone().multiply(d));
            p.setY(startY);
            pts.add(p);
        }
        int glide = pts.size();
        double drop = startY - hover.getY();
        for (double d = 0; d < approach; d += 0.5) {
            Vector p = a.clone().add(h.clone().multiply(d));
            p.setY(startY - drop * smooth(d / approach));
            pts.add(p);
        }
        int at = pts.size();
        pts.add(hover.clone());
        for (double d = 1; d <= away; d += 1) {
            Vector p = hover.clone().add(h.clone().multiply(d));
            p.setY(hover.getY() + d * d / (away * 0.9));
            pts.add(p);
        }
        return new TrainPath(pts, glide, at);
    }
}
