package dk.ondskabensherre.eventyr.rig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * One animation clip of a rig: per-bone keyframe channels (rotation in degrees, position in blocks, model scale),
 * named event ticks and playback options. Immutable after parsing; times are in ticks (fractions allowed).
 */
final class RigAnim {

    /** A named moment of a clip ("hit" = apply the damage now). */
    record Event(float tick, String name) {}

    final String name;
    final float length;
    final boolean loop, additive, hold;
    final float speed;
    final int fadeIn, fadeOut;
    final List<Event> events;
    /** Indexed by bone index; null where the clip does not drive that channel. */
    final Channel[] rot, pos, scl;
    /** Window [from, to] (ticks) in which almost every displayed bone is shrunk away (blink/burrow clips), or null. */
    float[] vanish;
    private Span span;
    private boolean spanDone;

    RigAnim(String name, float length, boolean loop, boolean additive, boolean hold, float speed, int fadeIn, int fadeOut,
            List<Event> events, Channel[] rot, Channel[] pos, Channel[] scl) {
        this.name = name;
        this.length = length;
        this.loop = loop;
        this.additive = additive;
        this.hold = hold;
        this.speed = speed;
        this.fadeIn = fadeIn;
        this.fadeOut = fadeOut;
        this.events = events;
        this.rot = rot;
        this.pos = pos;
        this.scl = scl;
    }

    /** True if this clip drives any channel of {@code bone}. */
    boolean animates(int bone) {
        return rot[bone] != null || pos[bone] != null || scl[bone] != null;
    }

    /**
     * The clip's impact moment: its first "hit" event, else its first event of any name (a "fire", "slam" or
     * "summon" beat), else -1. Telegraphs are time-scaled so this lands when the attack fires.
     */
    float impactTick() {
        float hit = eventTick("hit");
        return hit >= 0 ? hit : events.isEmpty() ? -1 : events.get(0).tick();
    }

    /** Tick of the first event called {@code name}, or -1. */
    float eventTick(String name) {
        for (Event e : events) if (e.name.equals(name)) return e.tick;
        return -1;
    }

    /** Total ticks the clip takes at its own speed. */
    float duration() {
        return length / speed;
    }

    /**
     * Finds the window in which at least 70 % of the displayed bones are (nearly) invisible: a volume scale below
     * 0.02 (e.g. a 0.05 cube, or a 0.02 x 1.6 x 0.02 needle) for at least 1.5 ticks. The game can then teleport the
     * creature in that window without a visible pop. Called once by {@link RigDef} after parsing.
     */
    void findVanish(List<RigDef.Bone> bones) {
        vanish = null;
        if (loop || additive || name.equals("death") || name.equals("hurt")) return;
        List<Integer> shown = new ArrayList<>();
        for (RigDef.Bone b : bones) if (b.model() != null) shown.add(b.index());
        if (shown.isEmpty()) return;
        float[] v = new float[3];
        float runFrom = -1;
        for (float t = 0; t <= length + 1e-3f; t += 0.5f) {
            int gone = 0;
            for (int b : shown) {
                if (scl[b] == null) continue;
                scl[b].sample(t, v, 0);
                if (Math.abs(v[0] * v[1] * v[2]) < 0.02f) gone++;
            }
            boolean out = gone >= 0.7f * shown.size();
            if (out && runFrom < 0) runFrom = t;
            if (!out && runFrom >= 0) {
                if (t - 0.5f - runFrom >= 1.5f) {
                    vanish = new float[]{runFrom, t - 0.5f};
                    return;
                }
                runFrom = -1;
            }
        }
        if (runFrom >= 0 && length - runFrom >= 1.5f) vanish = new float[]{runFrom, length};
    }

    /**
     * The part of a one-shot clip that may repeat while its ability keeps going (a beam, a whirlwind, a sweep):
     * events {@code loop_start} / {@code loop_end} if the clip has them, else everything between the impact plus a
     * quarter of what follows it and the end minus that quarter (so the wind-in and the wind-out play once). Null
     * for clips too short to loop.
     */
    Span span() {
        if (!spanDone) {
            span = computeSpan();
            spanDone = true;
        }
        return span;
    }

    private Span computeSpan() {
        if (loop || additive || length < 10) return null;
        float impact = Math.max(0, impactTick());
        float margin = Math.max(3, Math.min(14, 0.25f * (length - impact)));
        float from = impact + margin, to = length - margin;
        float ls = eventTick("loop_start"), le = eventTick("loop_end");
        if (ls >= 0) from = ls;
        if (le > from) to = le;
        if (to - from < 6) return null;
        float[][] spin = new float[rot.length][];
        float[] a = new float[3], b = new float[3];
        for (int i = 0; i < rot.length; i++) {
            if (rot[i] == null) continue;
            for (int k = 0; k < 3; k++) {
                if (!rot[i].turns(k)) continue;
                rot[i].sample(from, a, 0);
                rot[i].sample(to, b, 0);
                if (spin[i] == null) spin[i] = new float[3];
                spin[i][k] = b[k] - a[k];
            }
        }
        return new Span(from, to, Math.min(6, (to - from) / 3), spin);
    }

    /** A loopable stretch of a clip: [from, to] in clip ticks, a cross-blend of {@code seam} ticks at the end and, per bone, the degrees a spinning axis advances per pass ({@code spin[bone]} may be null). */
    record Span(float from, float to, float seam, float[][] spin) {
        float len() {
            return to - from;
        }
    }

    static RigAnim parse(String name, JsonObject o, Map<String, Integer> boneIndex) {
        int n = boneIndex.size();
        Channel[] rot = new Channel[n], pos = new Channel[n], scl = new Channel[n];
        boolean loop = o.has("loop") && o.get("loop").getAsBoolean();
        float maxKey = 0;
        if (o.has("bones") && o.get("bones").isJsonObject()) {
            for (Map.Entry<String, JsonElement> b : o.getAsJsonObject("bones").entrySet()) {
                Integer idx = boneIndex.get(b.getKey());
                if (idx == null) throw new IllegalArgumentException("animation " + name + ": unknown bone " + b.getKey());
                JsonObject ch = b.getValue().getAsJsonObject();
                for (Map.Entry<String, JsonElement> c : ch.entrySet()) {
                    String what = c.getKey();
                    Channel parsed = Channel.parse(name + "/" + b.getKey() + "/" + what, c.getValue().getAsJsonArray(), loop);
                    maxKey = Math.max(maxKey, parsed.ticks[parsed.ticks.length - 1]);
                    switch (what) {
                        case "rotation" -> rot[idx] = parsed;
                        case "position" -> pos[idx] = parsed;
                        case "scale" -> scl[idx] = parsed;
                        default -> throw new IllegalArgumentException("animation " + name + ": unknown channel " + what);
                    }
                }
            }
        }
        float length = o.has("length") ? o.get("length").getAsFloat() : maxKey;
        if (length <= 0) length = Math.max(1, maxKey);
        List<Event> events = new ArrayList<>();
        if (o.has("events")) {
            for (JsonElement e : o.getAsJsonArray("events")) {
                if (e.isJsonArray()) {
                    JsonArray a = e.getAsJsonArray();
                    events.add(new Event(a.get(0).getAsFloat(), a.get(1).getAsString()));
                } else {
                    JsonObject eo = e.getAsJsonObject();
                    events.add(new Event(eo.get("tick").getAsFloat(), eo.get("name").getAsString()));
                }
            }
        }
        events.sort((a, b) -> Float.compare(a.tick, b.tick));
        boolean additive = o.has("additive") ? o.get("additive").getAsBoolean() : name.equals("hurt");
        boolean hold = o.has("hold") && o.get("hold").getAsBoolean();
        float speed = o.has("speed") ? o.get("speed").getAsFloat() : 1f;
        if (!(speed > 0)) throw new IllegalArgumentException("animation " + name + ": speed must be > 0");
        int fadeIn = o.has("fade_in") ? o.get("fade_in").getAsInt() : 3;
        int fadeOut = o.has("fade_out") ? o.get("fade_out").getAsInt() : 4;
        return new RigAnim(name, length, loop, additive, hold, speed, Math.max(0, fadeIn), Math.max(0, fadeOut),
                List.copyOf(events), rot, pos, scl);
    }

    /** Keyframes of one channel: sorted ticks, xyz values and the easing used to arrive at each keyframe. */
    static final class Channel {
        final float[] ticks;
        final float[][] values;
        final Ease[] ease;
        final boolean loop;

        Channel(float[] ticks, float[][] values, Ease[] ease, boolean loop) {
            this.ticks = ticks;
            this.values = values;
            this.ease = ease;
            this.loop = loop;
        }

        static Channel parse(String where, JsonArray keys, boolean loop) {
            if (keys.isEmpty()) throw new IllegalArgumentException(where + ": no keyframes");
            record K(float t, float[] v, Ease e) {}
            List<K> list = new ArrayList<>();
            for (JsonElement k : keys) {
                JsonArray a = k.getAsJsonArray();
                float t = a.get(0).getAsFloat();
                JsonElement val = a.get(1);
                float[] v;
                if (val.isJsonArray()) {
                    JsonArray va = val.getAsJsonArray();
                    if (va.size() != 3) throw new IllegalArgumentException(where + ": value at tick " + t + " needs 3 numbers");
                    v = new float[]{va.get(0).getAsFloat(), va.get(1).getAsFloat(), va.get(2).getAsFloat()};
                } else {
                    float f = val.getAsFloat();
                    v = new float[]{f, f, f};
                }
                for (float f : v) if (!Float.isFinite(f)) throw new IllegalArgumentException(where + ": non-finite value");
                Ease e;
                try {
                    e = Ease.parse(a.size() > 2 && !a.get(2).isJsonNull() ? a.get(2).getAsString() : null);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException(where + ": " + ex.getMessage());
                }
                list.add(new K(t, v, e));
            }
            list.sort((a, b) -> Float.compare(a.t, b.t));
            float[] ticks = new float[list.size()];
            float[][] values = new float[list.size()][];
            Ease[] ease = new Ease[list.size()];
            for (int i = 0; i < list.size(); i++) {
                ticks[i] = list.get(i).t;
                values[i] = list.get(i).v;
                ease[i] = list.get(i).e;
            }
            return new Channel(ticks, values, ease, loop);
        }

        /**
         * True if axis {@code k} only ever turns one way through the whole channel and by 300 degrees or more: a
         * multi-turn spin (whirlwind, halo, ring). Such an axis keeps advancing when its clip is looped.
         */
        boolean turns(int k) {
            if (ticks.length < 2) return false;
            int dir = 0;
            for (int i = 1; i < ticks.length; i++) {
                float d = values[i][k] - values[i - 1][k];
                if (Math.abs(d) < 1e-3f) continue;
                int s = d > 0 ? 1 : -1;
                if (dir != 0 && s != dir) return false;
                dir = s;
            }
            return Math.abs(values[ticks.length - 1][k] - values[0][k]) >= 300f;
        }

        /** Samples the channel at {@code t} into {@code out[o..o+2]}. */
        void sample(float t, float[] out, int o) {
            int n = ticks.length;
            if (n == 1 || t <= ticks[0]) {
                copy(values[0], out, o);
                return;
            }
            if (t >= ticks[n - 1]) {
                copy(values[n - 1], out, o);
                return;
            }
            int i = Arrays.binarySearch(ticks, t);
            if (i >= 0) {
                copy(values[i], out, o);
                return;
            }
            int next = -i - 1, prev = next - 1;
            float span = ticks[next] - ticks[prev];
            float u = span <= 0 ? 1 : (t - ticks[prev]) / span;
            Ease e = ease[next];
            float[] a = values[prev], b = values[next];
            if (e == Ease.CATMULL) {
                float[] p0 = values[prev > 0 ? prev - 1 : loop && n > 2 ? n - 2 : prev];
                float[] p3 = values[next < n - 1 ? next + 1 : loop && n > 2 ? 1 : next];
                for (int k = 0; k < 3; k++) out[o + k] = Ease.catmull(p0[k], a[k], b[k], p3[k], u);
                return;
            }
            float w = (float) e.apply(u);
            for (int k = 0; k < 3; k++) out[o + k] = a[k] + (b[k] - a[k]) * w;
        }

        private static void copy(float[] v, float[] out, int o) {
            out[o] = v[0];
            out[o + 1] = v[1];
            out[o + 2] = v[2];
        }
    }
}
