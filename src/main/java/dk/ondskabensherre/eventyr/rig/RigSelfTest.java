package dk.ondskabensherre.eventyr.rig;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-math self-checks of the rig engine, run on enable and by /eventyr rig test: easing curves, keyframe sampling,
 * the axis/rotation conventions of tasks/rig_format.md through the bone hierarchy, the display transformation
 * against the item renderer's own 180° turn, chain trailing, look angles, event timing of time-scaled clips,
 * quaternion cross-fades of multi-turn spins, sustained (looped) ability clips, vanish windows and rig extents.
 * Returns readable failures (empty = all good); never touches the world.
 */
final class RigSelfTest {
    private RigSelfTest() {}

    private static final double TOL = 1e-3;

    private static final String RIG = """
            {"id": "selftest", "scale": 1.0,
             "bones": [
              {"name": "root", "parent": null, "pivot": [0, 0, 0]},
              {"name": "body", "parent": "root", "pivot": [0, 1, 0], "model": "x:body"},
              {"name": "head", "parent": "body", "pivot": [0, 1.8, 0.1], "model": "x:head"},
              {"name": "arm", "parent": "body", "pivot": [0.5, 1.5, 0], "model": "x:arm"},
              {"name": "hand", "parent": "arm", "pivot": [0.5, 0.5, 0], "model": "x:hand"},
              {"name": "tail", "parent": "body", "pivot": [0, 1, -0.5], "model": "x:tail", "chain": true}
             ],
             "animations": {
              "idle": {"length": 20, "loop": true, "events": [[0, "tick0"]], "bones": {"body": {"rotation": [[0, [0,0,0]], [10, [4,0,0], "catmull"], [20, [0,0,0], "catmull"]]}}},
              "walk": {"length": 10, "loop": true, "bones": {}},
              "swing": {"length": 1, "bones": {"arm": {"rotation": [[0, [90, 0, 0]]]}}},
              "order": {"length": 1, "bones": {"arm": {"rotation": [[0, [90, 90, 0]]]}}},
              "turn": {"length": 1, "bones": {"body": {"rotation": [[0, [0, 90, 0]]]}}},
              "roll": {"length": 1, "bones": {"body": {"rotation": [[0, [0, 0, 90]]]}}},
              "strike": {"length": 20, "events": [[10, "hit"]], "bones": {"arm": {"rotation": [[0, [0,0,0]], [10, [-60,0,0], "back"], [20, [0,0,0], "smooth"]]}}},
              "volley": {"length": 20, "events": [[5, "fire"], [12, "fire"]], "bones": {}},
              "spin": {"length": 40, "events": [[0, "hit"]], "bones": {"body": {"rotation": [[0, [0,0,0]], [40, [0,-1080,0]]]}}},
              "rest": {"length": 40, "bones": {"body": {"rotation": [[0, [0,0,0]]]}}},
              "whirl": {"length": 40, "events": [[4, "hit"]], "bones": {
                  "body": {"rotation": [[0, [0,0,0]], [40, [0,-720,0]]]},
                  "arm": {"rotation": [[0, [0,0,0]], [8, [-80,0,0]], [30, [-80,0,0]], [40, [0,0,0]]]}}},
              "blink": {"length": 20, "events": [[4, "hit"]], "bones": {
                  "body": {"scale": [[0, [1,1,1]], [4, [0.05,0.05,0.05]], [10, [0.05,0.05,0.05]], [16, [1,1,1]]]},
                  "head": {"scale": [[0, [1,1,1]], [4, [0.02,1.6,0.02]], [10, [0.02,1.6,0.02]], [16, [1,1,1]]]},
                  "arm": {"scale": [[0, [1,1,1]], [4, [0.05,0.05,0.05]], [10, [0.05,0.05,0.05]], [16, [1,1,1]]]},
                  "hand": {"scale": [[0, [1,1,1]], [4, [0.05,0.05,0.05]], [10, [0.05,0.05,0.05]], [16, [1,1,1]]]},
                  "tail": {"scale": [[0, [1,1,1]], [4, [0.05,0.05,0.05]], [10, [0.05,0.05,0.05]], [16, [1,1,1]]]}}}
             }}""";

    static List<String> run() {
        List<String> f = new ArrayList<>();
        try {
            easing(f);
            sampling(f);
            RigDef def = RigDef.parse("selftest", JsonParser.parseString(RIG).getAsJsonObject());
            bones(f, def);
            display(f, def);
            chain(f, def);
            look(f);
            timing(f, def);
            front(f);
            spins(f, def);
            sustain(f, def);
            vanish(f, def);
            extent(f, def);
        } catch (Throwable t) {
            f.add("crashed: " + t);
        }
        return f;
    }

    // ------------------------------------------------------------------ curves

    private static void easing(List<String> f) {
        for (Ease e : Ease.values()) {
            if (e == Ease.STEP) continue;
            if (Math.abs(e.apply(0)) > TOL || Math.abs(e.apply(1) - 1) > TOL) f.add("ease " + e + " does not run 0..1");
        }
        check(f, Math.abs(Ease.SMOOTH.apply(0.5) - 0.5) < TOL, "smooth(0.5) != 0.5");
        boolean over = false;
        for (double t = 0.05; t < 1; t += 0.05) over |= Ease.BACK.apply(t) > 1;
        check(f, over, "back never overshoots");
        check(f, Ease.STEP.apply(0.99) == 0 && Ease.STEP.apply(1) == 1, "step does not hold until the key");
        check(f, Ease.IN.apply(0.5) < 0.5 && Ease.OUT.apply(0.5) > 0.5, "in/out are mirrored");
        check(f, near(Ease.catmull(0, 1, 2, 3, 0), 1) && near(Ease.catmull(0, 1, 2, 3, 1), 2)
                && near(Ease.catmull(0, 1, 2, 3, 0.5f), 1.5f), "catmull does not pass through its keys");
    }

    private static void sampling(List<String> f) {
        RigAnim.Channel c = new RigAnim.Channel(new float[]{0, 10}, new float[][]{{0, 0, 0}, {10, 20, -10}},
                new Ease[]{Ease.LINEAR, Ease.LINEAR}, false);
        float[] o = new float[3];
        c.sample(5, o, 0);
        check(f, near(o[0], 5) && near(o[1], 10) && near(o[2], -5), "linear midpoint");
        c.sample(-3, o, 0);
        check(f, near(o[0], 0), "value held before the first key");
        c.sample(99, o, 0);
        check(f, near(o[1], 20), "value held after the last key");
    }

    // ------------------------------------------------------------------ hierarchy and conventions

    private static Vector3d pose(RigDef def, String clip, String bone, float yaw) {
        Animator a = new Animator(def);
        a.locomotion(null);
        if (clip != null) a.action(def.anim(clip), 1, null, false, true);
        for (int i = 0; i < 8; i++) a.tick(1, (c, n) -> {});
        Skeleton s = new Skeleton(def);
        float[] zero = new float[def.bones.size()];
        s.solve(a, zero, zero, 0, 0, 0, 0, yaw, 1);
        return s.world(def.index.get(bone), new Vector3d());
    }

    private static void bones(List<String> f, RigDef def) {
        check(f, close(pose(def, null, "hand", 0), 0.5, 0.5, 0), "rest pose: hand not at its pivot");
        // +x pitches the top forward: a hanging hand swings back (-Z at yaw 0 = north, behind a south-facing body)
        check(f, close(pose(def, "swing", "hand", 0), 0.5, 1.5, -1), "+x pitch does not swing a hanging limb back");
        // +y turns left: a forward point moves to +X (left)
        check(f, close(pose(def, "turn", "head", 0), 0.1, 1.8, 0), "+y does not turn left");
        // +z rolls the top toward the right (-X)
        check(f, close(pose(def, "roll", "head", 0), -0.8, 1, 0.1), "+z does not roll the top to the right");
        // Z·Y·X: X first (down -> back), then Y (back -> right)
        check(f, close(pose(def, "order", "hand", 0), -0.5, 1.5, 0), "rotation order is not Z*Y*X (X first)");
        // Minecraft yaw 90 faces west: the creature's left (+X) is south (+Z)
        check(f, close(pose(def, null, "arm", 90), 0, 1.5, 0.5), "body yaw 90 does not put the left side south");
        check(f, close(pose(def, null, "head", 90), -0.1, 1.8, 0), "body yaw 90 does not face west");
    }

    /** The transformation sent to a display, through the client's renderer, lands each model where the skeleton says. */
    private static void display(List<String> f, RigDef def) {
        Animator a = new Animator(def);
        a.action(def.anim("order"), 1, null, false, true);
        for (int i = 0; i < 6; i++) a.tick(1, (c, n) -> {});
        Skeleton s = new Skeleton(def);
        float[] zero = new float[def.bones.size()];
        float yaw = 37, scale = 1.7f;
        s.solve(a, zero, zero, 0, 10, 64, -5, yaw, scale);
        int hand = def.index.get("hand"), arm = def.index.get("arm");
        // renderer: entity yaw, then translation * left * scale * right, then the ItemDisplay's own Y 180°
        Matrix4f m = new Matrix4f().rotateY((float) Math.toRadians(-yaw))
                .translate(new Vector3f(s.pos[hand]).mul(scale)).rotate(s.rot[hand]).scale(new Vector3f(s.size[hand]).mul(scale))
                .rotate(Skeleton.FLIP).rotateY((float) Math.PI);
        Vector3f origin = m.transformPosition(new Vector3f());
        Vector3d w = s.world(hand, new Vector3d());
        check(f, Math.abs(origin.x + 10 - w.x) < TOL && Math.abs(origin.y + 64 - w.y) < TOL && Math.abs(origin.z - 5 - w.z) < TOL,
                "display origin != bone pivot");
        // the model's +Z (front) must point where the bone's +Z points
        Vector3f front = m.transformDirection(new Vector3f(0, 0, 1)).normalize();
        Vector3f expect = new Quaternionf().rotationY((float) Math.toRadians(-yaw)).mul(s.rot[hand]).transform(new Vector3f(0, 0, 1));
        check(f, front.distance(expect) < TOL, "model front does not follow the bone (FLIP)");
        // a child's pivot sits where its parent's model space says it does
        Vector3d wa = s.world(arm, new Vector3d());
        Vector3f off = new Vector3f(def.bones.get(hand).offset()).mul(scale);
        new Quaternionf().rotationY((float) Math.toRadians(-yaw)).mul(s.rot[arm]).transform(off);
        check(f, Math.abs(wa.x + off.x - w.x) < TOL && Math.abs(wa.y + off.y - w.y) < TOL && Math.abs(wa.z + off.z - w.z) < TOL,
                "child pivot not carried by its parent");
    }

    private static void front(List<String> f) {
        JsonObject o = JsonParser.parseString("{\"bones\":[{\"name\":\"a\",\"model\":\"x:a\"}],\"model_front\":\"north\"}").getAsJsonObject();
        RigDef d = RigDef.parse("front", o);
        // north-front models keep the renderer's turn: model -Z ends up in front
        Vector3f front = new Matrix4f().rotate(Skeleton.KEEP).rotateY((float) Math.PI).transformDirection(new Vector3f(0, 0, -1));
        check(f, d.northFront && front.z > 0.999f, "model_front north does not face model -Z forward");
        JsonObject c = JsonParser.parseString("{\"bones\":[{\"name\":\"a\"}],\"conventions\":\"model front = model north (-Z)\"}").getAsJsonObject();
        check(f, RigDef.parse("c", c).northFront, "conventions note 'model front = model north' not recognised");
    }

    private static void chain(List<String> f, RigDef def) {
        Animator a = new Animator(def);
        Skeleton s = new Skeleton(def);
        float[] zero = new float[def.bones.size()];
        int tail = def.index.get("tail"), body = def.index.get("body");
        s.solve(a, zero, zero, 0, 0, 0, 0, 0, 1);
        Vector3d t = s.world(tail, new Vector3d());
        check(f, close(t, 0, 1, -0.5), "chain not laid out along its rest offset");
        // walk 3 blocks east while facing east: the tail must end up west of the body, 0.5 away
        for (int i = 1; i <= 30; i++) s.solve(a, zero, zero, 0, i * 0.1, 0, 0, -90, 1);
        Vector3d b = s.world(body, new Vector3d());
        t = s.world(tail, new Vector3d());
        check(f, Math.abs(t.distance(b) - 0.5) < 1e-2 && t.x < b.x - 0.45, "chain does not trail behind its parent");
        Vector3f fwd = s.rot[tail].transform(new Vector3f(0, 0, 1));
        check(f, fwd.x > 0.99f, "chain segment not turned toward its parent");
    }

    private static void look(List<String> f) {
        float[] l = Skeleton.lookAngles(1, 0, 0, 0);
        check(f, near(l[0], 90) && near(l[1], 0), "target on the left (yaw 0) is not +90 yaw");
        l = Skeleton.lookAngles(0, 0, 1, 90);
        check(f, near(l[0], 90), "target on the left (yaw 90) is not +90 yaw");
        l = Skeleton.lookAngles(0, -1, 1, 0);
        check(f, near(l[0], 0) && near(l[1], 45), "target below is not a positive (nose down) pitch");
    }

    // ------------------------------------------------------------------ clocks

    private static void timing(List<String> f, RigDef def) {
        check(f, hitAfter(def, "strike", 1f, false) == 10, "hit at tick 10 does not fire on the 10th tick");
        check(f, hitAfter(def, "strike", 10f / 7f, false) == 7, "time-scaled hit (7 ticks) is off");
        check(f, hitAfter(def, "volley", 1f, false) == 5, "clip without 'hit' does not use its first event once");
        // stretched over 20 ticks to the hit, then full speed: 10 more ticks to the end
        Animator a = new Animator(def);
        a.action(def.anim("strike"), 0.5f, null, false, false, true);
        int n = 0;
        while (a.busy() && n < 100) {
            a.tick(1, (c, e) -> {});
            n++;
        }
        check(f, n == 30, "normal speed after the hit not restored (" + n + " ticks)");
        // loop events: once per cycle, including tick 0
        int[] count = {0};
        Animator b = new Animator(def);
        for (int i = 0; i < 40; i++) b.tick(1, (c, e) -> {
            if (e.equals("tick0")) count[0]++;
        });
        check(f, count[0] == 3, "looping event at tick 0 fired " + count[0] + "x in 2 cycles (expected 3: start + 2 wraps)");
        // a finished clip fades back to the locomotion pose
        Animator c = new Animator(def);
        c.locomotion(null);
        c.action(def.anim("swing"), 1, null, false, false);
        for (int i = 0; i < 12; i++) c.tick(1, (x, e) -> {});
        check(f, Math.abs(c.rot[def.index.get("arm") * 3]) < TOL, "pose did not fade back after the clip");
    }

    /** Ticks until onHit runs (-1 = never within 60). */
    private static int hitAfter(RigDef def, String clip, float rate, boolean loop) {
        Animator a = new Animator(def);
        int[] at = {-1};
        int[] tick = {0};
        a.action(def.anim(clip), rate, () -> {
            if (at[0] < 0) at[0] = tick[0];
            else at[0] = 1000;
        }, loop, false);
        for (tick[0] = 1; tick[0] <= 60; tick[0]++) a.tick(1, (c, e) -> {});
        return at[0];
    }

    // ------------------------------------------------------------------ spins, sustain, vanish, extent

    private static final Animator.Listener NOP = (clip, event) -> {};

    private static Quaternionf quat(float[] e) {
        return new Quaternionf().rotationZ((float) Math.toRadians(e[2])).rotateY((float) Math.toRadians(e[1])).rotateX((float) Math.toRadians(e[0]));
    }

    /** Degrees of the shortest rotation between two Euler triples in the rig's Z*Y*X order. */
    private static double between(float[] a, float[] b) {
        float dot = Math.min(1f, Math.abs(quat(a).dot(quat(b))));
        return Math.toDegrees(2 * Math.acos(dot));
    }

    private static float[] rot(Animator a, int bone) {
        return new float[]{a.rot[bone * 3], a.rot[bone * 3 + 1], a.rot[bone * 3 + 2]};
    }

    /**
     * A multi-turn spin keyed past 360 degrees keeps its authored degrees inside the clip, but interrupting it
     * cross-fades along the shortest arc: the fade travels at most half a turn in total (an Euler lerp from -540 to 0
     * would travel one and a half), lands exactly on the next clip's pose and never swings the long way round.
     */
    private static void spins(List<String> f, RigDef def) {
        int body = def.index.get("body");
        // inside the clip: the authored degrees (20 of 40 ticks = -540, one and a half turns, not 180)
        Animator a = new Animator(def);
        a.locomotion(null);
        a.action(def.anim("spin"), 1, null, false, true);
        for (int i = 0; i < 20; i++) a.tick(1, NOP);
        check(f, Math.abs(a.rot[body * 3 + 1] + 540) < 1.5,
                "spin clip does not follow its authored degrees (" + a.rot[body * 3 + 1] + " at tick 20, expected -540)");
        // interrupted mid-spin by a clip at rest, at different phases of the spin
        for (int stopAt : new int[]{13, 21, 29, 37}) {
            Animator b = new Animator(def);
            b.locomotion(null);
            b.action(def.anim("spin"), 1, null, false, true);
            for (int i = 0; i < stopAt; i++) b.tick(1, NOP);
            float[] last = rot(b, body);
            double start = between(last, new float[3]), travel = 0, farthest = 0;
            b.action(def.anim("rest"), 1, null, false, true);
            for (int i = 0; i < 8; i++) {
                b.tick(1, NOP);
                float[] now = rot(b, body);
                travel += between(last, now);
                farthest = Math.max(farthest, between(new float[3], now));
                last = now;
            }
            check(f, between(last, new float[3]) < 0.5, "cross-fade from a spin does not land on the next pose (interrupted at tick " + stopAt + ")");
            check(f, travel <= start + 1, "cross-fade from a spin travelled " + Math.round(travel) + " degrees for a " + Math.round(start)
                    + " degree gap (wound the long way, interrupted at tick " + stopAt + ")");
            check(f, farthest <= start + 1, "cross-fade from a spin swung out to " + Math.round(farthest) + " degrees (interrupted at tick " + stopAt + ")");
        }
        // first fade tick out of a spin that sits exactly half a turn away (-540): about a quarter of the way, not 140 degrees
        Animator c = new Animator(def);
        c.locomotion(null);
        c.action(def.anim("spin"), 1, null, false, true);
        for (int i = 0; i < 20; i++) c.tick(1, NOP);
        float[] mid = rot(c, body);
        c.action(def.anim("rest"), 1, null, false, true);
        c.tick(1, NOP);
        check(f, between(mid, rot(c, body)) < 60, "first tick of a fade out of a spin jumps " + Math.round(between(mid, rot(c, body))) + " degrees");
        // the Euler triple the blend writes back is the same rotation, and the clip's own angles are used once the fade is over
        Quaternionf q = new Quaternionf().rotationZ(0.3f).rotateY(1.2f).rotateX(-2.5f), r = new Quaternionf();
        Vector3f eu = new Vector3f();
        q.getEulerAnglesZYX(eu);
        r.rotationZYX(eu.z, eu.y, eu.x);
        check(f, Math.abs(Math.abs(q.dot(r)) - 1) < 1e-4, "getEulerAnglesZYX does not invert rotationZYX (Z*Y*X)");
        check(f, near(Math.abs(Animator.wrap(-540)), 180) && near(Animator.wrap(-370), -10), "Animator.wrap is off");
        Animator d = new Animator(def);
        d.locomotion(null);
        d.action(def.anim("spin"), 1, null, false, true);
        for (int i = 0; i < 30; i++) d.tick(1, NOP);
        check(f, Math.abs(d.rot[body * 3 + 1] + 810) < 1.5, "spin angles are not the authored ones after a fade-in (" + d.rot[body * 3 + 1] + ", expected -810)");
    }

    /** A long ability clip keeps its pose for the ability's whole duration, then plays its wind-out and ends. */
    private static void sustain(List<String> f, RigDef def) {
        RigAnim whirl = def.anim("whirl");
        RigAnim.Span span = whirl.span();
        check(f, span != null && span.from() >= 7 && span.to() <= 37 && span.len() >= 6, "whirl has no sensible loop stretch");
        if (span == null) return;
        int body = def.index.get("body"), arm = def.index.get("arm");
        Animator a = new Animator(def);
        a.locomotion(null);
        a.action(whirl, 1, null, false, true);
        a.sustain(100 - whirl.length);
        check(f, a.sustaining(), "sustain() did not take");
        int ticks = 0;
        float lastY = a.rot[body * 3 + 1];
        double armMax = -999, slowest = 999, speedJump = 0;
        while (a.busy() && ticks < 300) {
            a.tick(1, NOP);
            ticks++;
            float y = a.rot[body * 3 + 1];
            if (ticks > 14 && ticks < 88) armMax = Math.max(armMax, a.rot[arm * 3]);
            if (ticks > 4 && ticks < 95) {
                slowest = Math.min(slowest, lastY - y);
                speedJump = Math.max(speedJump, Math.abs((y - lastY) + 18));
            }
            lastY = y;
        }
        check(f, ticks >= 98 && ticks <= 102, "sustained clip lasted " + ticks + " ticks instead of 100");
        // the arm stays up through every repeat, the spin (-18 degrees per tick) keeps turning one way through every seam
        check(f, armMax < -60, "the raised arm sagged to " + armMax + " degrees during the sustained part");
        check(f, slowest > 5, "spin stalled or reversed at a loop seam (slowest step " + slowest + " degrees/tick)");
        check(f, speedJump < 12, "spin speed jumped by " + speedJump + " degrees/tick at a loop seam");
        // without sustain it ends after its own length
        Animator b = new Animator(def);
        b.locomotion(null);
        b.action(whirl, 1, null, false, true);
        int plain = 0;
        while (b.busy() && plain < 300) {
            b.tick(1, NOP);
            plain++;
        }
        check(f, plain == 40, "plain clip lasted " + plain + " ticks");
        // the hit callback of a sustained clip runs once, not once per repeat
        int[] hits = {0};
        Animator d = new Animator(def);
        d.action(whirl, 1, () -> hits[0]++, false, true);
        d.sustain(120);
        for (int i = 0; i < 200; i++) d.tick(1, NOP);
        check(f, hits[0] == 1, "sustained clip ran its hit callback " + hits[0] + "x");
        // a looping clip is left alone
        Animator g = new Animator(def);
        g.action(def.anim("walk"), 1, null, true, true);
        g.sustain(50);
        check(f, !g.sustaining(), "a looping clip was sustained");
    }

    /** Blink/burrow clips are recognised by the window in which (nearly) every part is shrunk away. */
    private static void vanish(List<String> f, RigDef def) {
        RigAnim blink = def.anim("blink");
        check(f, blink.vanish != null && blink.vanish[0] >= 3 && blink.vanish[0] <= 4.5f && blink.vanish[1] >= 10.5f && blink.vanish[1] <= 11.5f,
                "blink vanish window is " + (blink.vanish == null ? "missing" : blink.vanish[0] + ".." + blink.vanish[1]) + ", expected ~3.5..11");
        check(f, def.anim("strike").vanish == null && def.anim("spin").vanish == null && def.anim("idle").vanish == null,
                "a clip that does not shrink anything was marked as vanishing");
    }

    /** The rig's reach covers the farthest bone plus its model, so culling can add it to the view range. */
    private static void extent(List<String> f, RigDef def) {
        // hand: body offset 1 + arm offset |(0.5,0.5,0)| + hand offset |(0,-1,0)|, plus the 1.5 block model reach
        double expect = 1 + Math.sqrt(0.5) + 1 + 1.5;
        check(f, def.extent >= expect - 0.05, "rig extent " + def.extent + " is smaller than the farthest bone's reach " + expect);
        check(f, def.extent < expect + 1, "rig extent " + def.extent + " is far larger than the rig (expected about " + expect + ")");
    }

    // ------------------------------------------------------------------ helpers

    private static void check(List<String> f, boolean ok, String what) {
        if (!ok) f.add(what);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < TOL;
    }

    private static boolean close(Vector3d v, double x, double y, double z) {
        return Math.abs(v.x - x) < TOL && Math.abs(v.y - y) < TOL && Math.abs(v.z - z) < TOL;
    }
}
