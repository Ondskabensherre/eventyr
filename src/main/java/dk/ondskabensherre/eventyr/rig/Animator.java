package dk.ondskabensherre.eventyr.rig;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays a rig's clips and produces one blended pose per tick (pure logic, no Bukkit).
 *
 * Layers: a looping locomotion clip (idle/walk, its time advanced by a caller-given rate so the walk cycle follows
 * the ground speed), an action clip that overrides only the channels it animates (attacks, roars, death) and an
 * additive overlay (hurt flinch) that never interrupts anything. Every change of locomotion or action snapshots the
 * last output pose and cross-fades from it (ease-in-out over the clip's fade ticks), so switches never pop.
 * Keyframes INSIDE a clip interpolate Euler degrees like Blockbench (a multi-turn spin keyed to -1080 turns three
 * times), but cross-fades between two poses blend each bone's rotation as a quaternion along the shortest arc, so
 * interrupting a spin never winds it backwards. A one-shot clip can also be sustained: its middle part repeats (see
 * {@link #sustain}) so a long ability keeps its pose for as long as it lasts.
 */
final class Animator {

    static final int LOCO_FADE = 5;
    /** Events within this many ticks of a clock position count as reached (float clocks never miss a beat). */
    private static final float EPS = 1e-3f;
    private static final float DEG = (float) (Math.PI / 180);

    /** Something to run when a clip reaches a named event. */
    interface Listener {
        void event(String clip, String name);
    }

    final RigDef def;
    final int n;
    /** Output pose: position offsets (blocks), Euler rotations (degrees), model scales. 3 floats per bone. */
    final float[] pos, rot, scl;
    private final float[] basePos, baseRot, baseScl, tmp, tmp2;
    private final float[] snapPos, snapRot, snapScl;
    private int fadeT, fadeLen;

    private RigAnim loco;
    private float locoTime;
    private boolean locoFrozen, locoFresh = true;

    private RigAnim action;
    private float actionTime, actionRate = 1, rateAfterHit = -1;
    private boolean actionFresh, actionLoop, actionHold;
    private Runnable onHit;
    private boolean hitFired;
    /** Sustained action: the repeating stretch, the clip time still to insert and the clip time inserted so far. */
    private RigAnim.Span sus;
    private float susExtra, susShift;

    private final Quaternionf qa = new Quaternionf(), qb = new Quaternionf();
    private final Vector3f euler = new Vector3f();

    private RigAnim add;
    private float addTime;

    private final List<String[]> fired = new ArrayList<>();

    Animator(RigDef def) {
        this.def = def;
        this.n = def.bones.size();
        pos = new float[n * 3];
        rot = new float[n * 3];
        scl = new float[n * 3];
        basePos = new float[n * 3];
        baseRot = new float[n * 3];
        baseScl = new float[n * 3];
        snapPos = new float[n * 3];
        snapRot = new float[n * 3];
        snapScl = new float[n * 3];
        tmp = new float[3];
        tmp2 = new float[3];
        java.util.Arrays.fill(scl, 1);
        java.util.Arrays.fill(baseScl, 1);
        java.util.Arrays.fill(snapScl, 1);
        loco = def.anim(def.idleAnim);
    }

    // ------------------------------------------------------------------ control

    /** Switches the locomotion clip (cross-fades); null = rest pose. */
    void locomotion(RigAnim a) {
        if (a == loco) return;
        snapshot(LOCO_FADE);
        loco = a;
        locoTime = 0;
        locoFresh = true;
    }

    RigAnim locomotion() {
        return loco;
    }

    /**
     * Starts an action clip. {@code rate} scales its playback (1 = authored speed x the clip's own speed); the
     * {@code hit} callback runs at every "hit" event (a clip without one: once at its first event, else at its end). {@code loop} repeats it
     * until stopped, {@code hold} keeps the last frame until something else plays.
     */
    void action(RigAnim a, float rate, Runnable hit, boolean loop, boolean hold) {
        action(a, rate, hit, loop, hold, false);
    }

    /**
     * Like {@link #action(RigAnim, float, Runnable, boolean, boolean)}; with {@code normalAfterHit} the clip returns
     * to its authored speed once its impact moment has passed (a stretched wind-up, then a full-speed strike).
     */
    void action(RigAnim a, float rate, Runnable hit, boolean loop, boolean hold, boolean normalAfterHit) {
        snapshot(a.fadeIn);
        action = a;
        actionLoop = loop;
        actionHold = hold;
        actionTime = 0;
        actionRate = rate * a.speed;
        rateAfterHit = normalAfterHit ? a.speed : -1;
        actionFresh = true;
        onHit = hit;
        hitFired = false;
        sus = null;
    }

    /**
     * Makes the running one-shot action last {@code extra} clip ticks longer: when it reaches the end of its
     * repeatable stretch ({@link RigAnim#span()}) it jumps back to the start of it, until the extra time is used up,
     * then the rest of the clip plays out. Spinning axes keep turning across the jump and everything else is
     * cross-blended over the seam. Does nothing for looping clips or clips without a loopable stretch.
     */
    void sustain(float extra) {
        if (action == null || action.loop || !(extra > 0.5f)) return;
        RigAnim.Span s = action.span();
        if (s == null) return;
        sus = s;
        susExtra = extra;
        susShift = 0;
    }

    /** True while a sustained action still has repeats to play. */
    boolean sustaining() {
        return sus != null && susExtra > 0.25f;
    }

    /** Ends the action clip (fading back to locomotion); pending hit callbacks are dropped. */
    void stopAction() {
        if (action == null) return;
        snapshot(action.fadeOut);
        action = null;
        onHit = null;
        sus = null;
    }

    RigAnim action() {
        return action;
    }

    /** Plays an additive overlay (restarts it if it is already playing). */
    void additive(RigAnim a) {
        add = a;
        addTime = 0;
    }

    RigAnim additive() {
        return add;
    }

    float additiveTime() {
        return addTime;
    }

    /** Stops the locomotion clock (a dying creature keeps its last idle pose under the death clip). */
    void freezeLocomotion() {
        locoFrozen = true;
    }

    /** True while a non-looping action is still running (not finished, not holding its last frame). */
    boolean busy() {
        return action != null && (actionLoop || actionTime < action.length);
    }

    float actionTime() {
        return actionTime;
    }

    // ------------------------------------------------------------------ ticking

    /**
     * Advances one tick ({@code locoRate} = locomotion speed factor), evaluates the pose into pos/rot/scl and
     * reports the events that were crossed to {@code listener} (hit callbacks run before the listener).
     */
    void tick(float locoRate, Listener listener) {
        fired.clear();
        // locomotion clock
        if (loco != null && !locoFrozen) {
            float prev = locoFresh ? -1f : locoTime;
            locoFresh = false;
            locoTime += locoRate * loco.speed;
            if (loco.loop && loco.length > 0) {
                if (locoTime >= loco.length) {
                    collect(loco, prev, loco.length + 1e-4f);
                    locoTime %= loco.length;
                    collect(loco, -1f, locoTime);
                } else collect(loco, prev, locoTime);
            } else {
                collect(loco, prev, locoTime);
                locoTime = Math.min(locoTime, loco.length);
            }
        }
        // action clock
        Runnable hitNow = null;
        int hits = 0;
        if (action != null) {
            // the first tick after a start already advances, so an event at tick T fires exactly T/rate ticks later
            float prev = actionFresh ? -1f : actionTime;
            actionFresh = false;
            actionTime += actionRate;
            int before = fired.size();
            if (actionLoop && action.length > 0) {
                if (actionTime >= action.length) {
                    collect(action, prev, action.length + 1e-4f);
                    actionTime %= action.length;
                    collect(action, -1f, actionTime);
                } else collect(action, prev, actionTime);
            } else if (sus != null && actionTime >= sus.to() && susExtra > 0.25f) {
                // end of the repeating stretch: jump back by one pass (or by whatever extra time is left)
                collect(action, prev, sus.to() + 1e-4f);
                float s = Math.min(sus.len(), susExtra);
                susExtra -= s;
                susShift += s;
                actionTime -= s;
                collect(action, sus.to() - s - 2 * EPS, actionTime);
            } else collect(action, prev, Math.min(actionTime, action.length + 1e-4f));
            float impact = action.impactTick();
            for (int i = before; i < fired.size(); i++) if (fired.get(i)[1].equals("hit")) hits++;
            // a sustained clip repeats its "hit" beats for the look of it: the game callback still runs only once
            if (sus != null && hitFired) hits = 0;
            if (rateAfterHit > 0 && impact >= 0 && actionTime >= impact - EPS) {
                actionRate = rateAfterHit;
                rateAfterHit = -1;
            }
            if (onHit != null) {
                if (hits > 0) {
                    hitNow = onHit;
                    hitFired = true;
                } else if (!hitFired && action.eventTick("hit") < 0
                        && (impact >= 0 ? actionTime >= impact - EPS : !actionLoop && actionTime >= action.length - EPS)) {
                    // no "hit" event: the clip's first event is the impact (once), or else its end
                    hitNow = onHit;
                    hitFired = true;
                    hits = 1;
                }
            }
        }
        // additive clock
        if (add != null) {
            addTime += add.speed;
            if (addTime > add.length + 2) add = null;
        }

        evaluate();

        // a finished one-shot fades back to locomotion after its last frame has been shown
        if (action != null && !actionLoop && !actionHold && actionTime >= action.length - EPS) {
            Runnable keep = hitNow;
            stopAction();
            hitNow = keep;
        }
        if (hitNow != null) for (int i = 0; i < hits; i++) hitNow.run();
        for (String[] e : fired) listener.event(e[0], e[1]);
    }

    private void collect(RigAnim a, float from, float to) {
        for (RigAnim.Event e : a.events) {
            if (e.tick() > from + EPS && e.tick() <= to + EPS) fired.add(new String[]{a.name, e.name()});
        }
    }

    private void evaluate() {
        // base = locomotion (rest where it does not animate)
        for (int b = 0; b < n; b++) {
            int o = b * 3;
            basePos[o] = basePos[o + 1] = basePos[o + 2] = 0;
            baseRot[o] = baseRot[o + 1] = baseRot[o + 2] = 0;
            baseScl[o] = baseScl[o + 1] = baseScl[o + 2] = 1;
            if (loco != null) sample(loco, b, locoTime, basePos, baseRot, baseScl);
            if (action != null) {
                if (sus != null) sampleSustained(b);
                else sample(action, b, Math.min(actionTime, action.length), basePos, baseRot, baseScl);
            }
        }
        // cross-fade from the snapshot
        float w = fadeT < fadeLen ? (float) Ease.SMOOTH.apply((fadeT + 1) / (float) fadeLen) : 1f;
        if (fadeT < fadeLen) fadeT++;
        for (int i = 0; i < n * 3; i++) {
            pos[i] = snapPos[i] + (basePos[i] - snapPos[i]) * w;
            scl[i] = snapScl[i] + (baseScl[i] - snapScl[i]) * w;
        }
        for (int b = 0; b < n; b++) blendRotation(b * 3, w);
        // keep the pre-additive pose as the next snapshot source
        System.arraycopy(pos, 0, basePos, 0, n * 3);
        System.arraycopy(rot, 0, baseRot, 0, n * 3);
        System.arraycopy(scl, 0, baseScl, 0, n * 3);
        if (add != null) {
            float t = Math.min(addTime, add.length);
            float env = Math.min(1f, Math.max(0f, (add.length + 2 - addTime) / 2f));
            for (int b = 0; b < n; b++) {
                int o = b * 3;
                if (add.pos[b] != null) {
                    add.pos[b].sample(t, tmp, 0);
                    for (int k = 0; k < 3; k++) pos[o + k] += tmp[k] * env;
                }
                if (add.rot[b] != null) {
                    add.rot[b].sample(t, tmp, 0);
                    for (int k = 0; k < 3; k++) rot[o + k] += tmp[k] * env;
                }
                if (add.scl[b] != null) {
                    add.scl[b].sample(t, tmp, 0);
                    for (int k = 0; k < 3; k++) scl[o + k] *= 1 + (tmp[k] - 1) * env;
                }
            }
        }
    }

    private void sample(RigAnim a, int b, float t, float[] p, float[] r, float[] s) {
        int o = b * 3;
        if (a.pos[b] != null) a.pos[b].sample(t, p, o);
        if (a.rot[b] != null) a.rot[b].sample(t, r, o);
        if (a.scl[b] != null) a.scl[b].sample(t, s, o);
    }

    /**
     * Cross-fade of one bone's rotation: slerp (shortest arc) between the snapshot and the clip pose, written back as
     * the Euler triple closest to the clip's own degrees. A pose that is a whole number of turns away from where the
     * bone was never swings the long way round, and once the fade is over the clip's authored angles are used as they are.
     */
    private void blendRotation(int o, float w) {
        float[] s = snapRot, t = baseRot;
        if (w >= 1f || (s[o] == t[o] && s[o + 1] == t[o + 1] && s[o + 2] == t[o + 2])) {
            rot[o] = t[o];
            rot[o + 1] = t[o + 1];
            rot[o + 2] = t[o + 2];
            return;
        }
        qa.rotationZYX(s[o + 2] * DEG, s[o + 1] * DEG, s[o] * DEG);
        qb.rotationZYX(t[o + 2] * DEG, t[o + 1] * DEG, t[o] * DEG);
        qa.slerp(qb, w);
        qa.getEulerAnglesZYX(euler);
        float x = euler.x / DEG, y = euler.y / DEG, z = euler.z / DEG;
        // the same rotation has a second Euler triple (x+180, 180-y, z+180): take the one nearer the clip's angles
        float direct = Math.abs(wrap(x - t[o])) + Math.abs(wrap(y - t[o + 1])) + Math.abs(wrap(z - t[o + 2]));
        float flipped = Math.abs(wrap(x + 180 - t[o])) + Math.abs(wrap(180 - y - t[o + 1])) + Math.abs(wrap(z + 180 - t[o + 2]));
        if (flipped < direct) {
            x += 180;
            y = 180 - y;
            z += 180;
        }
        rot[o] = t[o] + wrap(x - t[o]);
        rot[o + 1] = t[o + 1] + wrap(y - t[o + 1]);
        rot[o + 2] = t[o + 2] + wrap(z - t[o + 2]);
    }

    /** Degrees folded into -180..180. */
    static float wrap(float deg) {
        deg %= 360f;
        if (deg > 180f) deg -= 360f;
        if (deg < -180f) deg += 360f;
        return deg;
    }

    /**
     * Samples the sustained action for one bone: the clip pose at the folded clip time plus the turns a spinning axis
     * has already made; over the last {@code seam} ticks of the repeating stretch it fades into the pose of the next
     * pass, so the jump back is invisible.
     */
    private void sampleSustained(int b) {
        int o = b * 3;
        float t = Math.min(actionTime, action.length);
        float len = sus.len();
        float[] spin = sus.spin()[b];
        boolean seam = sus.seam() > 0 && susExtra > 0.25f && t > sus.to() - sus.seam();
        float next = seam ? Math.min(len, susExtra) : 0;
        float w = seam ? (float) Ease.SMOOTH.apply(Math.min(1f, (t - (sus.to() - sus.seam())) / sus.seam())) : 0;
        sampleSustained(action.pos[b], t, t - next, w, null, 0, 0, basePos, o);
        sampleSustained(action.rot[b], t, t - next, w, spin, susShift / len, (susShift + next) / len, baseRot, o);
        sampleSustained(action.scl[b], t, t - next, w, null, 0, 0, baseScl, o);
    }

    private void sampleSustained(RigAnim.Channel c, float t, float t2, float w, float[] spin, float turns, float turns2,
                                 float[] out, int o) {
        if (c == null) return;
        c.sample(t, tmp, 0);
        if (w > 0) c.sample(t2, tmp2, 0);
        for (int k = 0; k < 3; k++) {
            float v = tmp[k] + (spin == null ? 0 : spin[k] * turns);
            if (w > 0) v += (tmp2[k] + (spin == null ? 0 : spin[k] * turns2) - v) * w;
            out[o + k] = v;
        }
    }

    /** Freezes the current (pre-additive) output as the start of a cross-fade of {@code ticks}. */
    private void snapshot(int ticks) {
        System.arraycopy(basePos, 0, snapPos, 0, n * 3);
        System.arraycopy(baseRot, 0, snapRot, 0, n * 3);
        System.arraycopy(baseScl, 0, snapScl, 0, n * 3);
        fadeT = 0;
        fadeLen = Math.max(1, ticks);
    }
}
