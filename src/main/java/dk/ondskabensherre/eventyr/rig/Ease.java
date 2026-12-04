package dk.ondskabensherre.eventyr.rig;

import java.util.Locale;

/**
 * Keyframe easing curves. The easing of a keyframe shapes the travel from the previous keyframe into it: {@code apply}
 * maps the linear segment progress 0..1 to the eased progress (BACK overshoots above 1 before settling).
 * CATMULL is not a curve on its own: the channel samples a Catmull-Rom spline through the neighbouring keyframes.
 */
enum Ease {
    LINEAR, SMOOTH, IN, OUT, BACK, BOUNCE, STEP, CATMULL;

    static Ease parse(String s) {
        if (s == null || s.isEmpty()) return LINEAR;
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "smooth", "ease", "ease_in_out", "easeinout", "inout", "in_out", "sine" -> SMOOTH;
            case "in", "ease_in", "easein" -> IN;
            case "out", "ease_out", "easeout" -> OUT;
            case "back", "overshoot", "ease_out_back" -> BACK;
            case "bounce", "ease_out_bounce" -> BOUNCE;
            case "step", "hold", "constant" -> STEP;
            case "catmull", "catmullrom", "catmull_rom", "spline" -> CATMULL;
            case "linear", "lerp" -> LINEAR;
            default -> throw new IllegalArgumentException("unknown easing '" + s + "'");
        };
    }

    double apply(double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return switch (this) {
            case LINEAR, CATMULL -> t;
            case SMOOTH -> 0.5 - 0.5 * Math.cos(Math.PI * t);
            case IN -> t * t * t;
            case OUT -> 1 - (1 - t) * (1 - t) * (1 - t);
            case BACK -> {
                double c1 = 1.70158, c3 = c1 + 1, u = t - 1;
                yield 1 + c3 * u * u * u + c1 * u * u;
            }
            case BOUNCE -> bounce(t);
            case STEP -> 0;
        };
    }

    private static double bounce(double t) {
        double n = 7.5625, d = 2.75;
        if (t < 1 / d) return n * t * t;
        if (t < 2 / d) { t -= 1.5 / d; return n * t * t + 0.75; }
        if (t < 2.5 / d) { t -= 2.25 / d; return n * t * t + 0.9375; }
        t -= 2.625 / d;
        return n * t * t + 0.984375;
    }

    /** Uniform Catmull-Rom between p1 and p2 at u (0..1), with neighbours p0 and p3. */
    static float catmull(float p0, float p1, float p2, float p3, float u) {
        float u2 = u * u, u3 = u2 * u;
        return 0.5f * (2 * p1 + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 + (-p0 + 3 * p1 - 3 * p2 + p3) * u3);
    }
}
