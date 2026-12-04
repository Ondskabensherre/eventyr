package dk.ondskabensherre.eventyr.rig;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Composes a pose through the bone hierarchy (pure math, no Bukkit).
 *
 * Frames: entity-local = +X left, +Y up, +Z forward; a display at the base's feet with the base's body yaw shows
 * that frame in the world. For each bone the result is its pivot position {@link #pos} (unscaled blocks, relative to
 * its anchor), its orientation {@link #rot} and its model scale {@link #size}. Rigid bones are anchored to the base;
 * a chain bone is its own anchor: a world point that trails its parent at the rest distance (follow-the-leader),
 * turned so its +Z faces the parent, and its rigid children hang off it.
 * <pre>
 *   root:   P = pivot + Rpitch * animPos          Q = Rpitch * Rlook * Ranim
 *   child:  P = P_parent + Q_parent * (offset + animPos)   Q = Q_parent * Rlook * Ranim
 *   Ranim = Rz * Ry * Rx (X applied first), degrees
 * </pre>
 */
final class Skeleton {

    /** Rotation that cancels the ItemDisplay renderer's built-in 180° turn about Y (sent as the right rotation). */
    static final Quaternionf FLIP = new Quaternionf().rotationY((float) Math.PI);
    /** Right rotation for "model_front": "north" rigs: the renderer's own 180° turn is what they were built for. */
    static final Quaternionf KEEP = new Quaternionf();
    private static final float DEG = (float) (Math.PI / 180);

    final RigDef def;
    final int n;
    final Vector3f[] pos, size;
    final Quaternionf[] rot;
    /** -1 = anchored to the base, else the index of the chain bone this bone hangs off. */
    final int[] anchor;
    /** World positions of chain bones (only meaningful for chain bones). */
    final Vector3d[] chain;
    private boolean chainReady;

    private final Quaternionf q = new Quaternionf(), ql = new Quaternionf(), baseRot = new Quaternionf(), rootRot = new Quaternionf();
    private final Vector3f v = new Vector3f();
    private final Vector3d w = new Vector3d(), lead = new Vector3d();
    private double bx, by, bz;
    private float scale;

    Skeleton(RigDef def) {
        this.def = def;
        this.n = def.bones.size();
        pos = new Vector3f[n];
        size = new Vector3f[n];
        rot = new Quaternionf[n];
        anchor = new int[n];
        chain = new Vector3d[n];
        for (int i = 0; i < n; i++) {
            pos[i] = new Vector3f();
            size[i] = new Vector3f(1);
            rot[i] = new Quaternionf();
            chain[i] = new Vector3d();
        }
    }

    /** Forgets the chain trail (spawn, teleports, world changes): chains are laid out straight behind again. */
    void resetChains() {
        chainReady = false;
    }

    /**
     * Solves every bone. {@code lookYaw/lookPitch} are extra degrees per bone (0 for non-look bones), {@code pitch}
     * the root pitch in degrees (positive = nose down), (x, y, z, yaw) the base's feet and body yaw (Minecraft
     * degrees) and {@code scale} the final rig scale in blocks per unit.
     */
    void solve(Animator a, float[] lookYaw, float[] lookPitch, float pitch, double x, double y, double z, float yaw, float scale) {
        if (chainReady && (x - bx) * (x - bx) + (y - by) * (y - by) + (z - bz) * (z - bz) > 64) chainReady = false;
        bx = x;
        by = y;
        bz = z;
        this.scale = scale;
        baseRot.rotationY(-yaw * DEG);
        rootRot.rotationX(pitch * DEG);
        for (RigDef.Bone b : def.bones) {
            int i = b.index(), o = i * 3;
            Quaternionf local = q.rotationZ(a.rot[o + 2] * DEG).rotateY(a.rot[o + 1] * DEG).rotateX(a.rot[o] * DEG);
            if (b.look() && (lookYaw[i] != 0 || lookPitch[i] != 0)) {
                local.premul(ql.rotationY(lookYaw[i] * DEG).rotateX(lookPitch[i] * DEG));
            }
            size[i].set(b.size() * a.scl[o], b.size() * a.scl[o + 1], b.size() * a.scl[o + 2]);
            if (b.chain()) {
                if (def.fixedChains) solveFixedChain(b, a);
                else solveChain(b);
                anchor[i] = i;
                pos[i].zero();
                // chain orientation already in rot[i]; the clip's own rotation wiggles it in its local frame
                rot[i].mul(local);
                if (a.pos[o] != 0 || a.pos[o + 1] != 0 || a.pos[o + 2] != 0) {
                    rot[i].transform(v.set(a.pos[o], a.pos[o + 1], a.pos[o + 2]), pos[i]);
                }
                continue;
            }
            if (b.parent() < 0) {
                anchor[i] = -1;
                rootRot.transform(v.set(a.pos[o], a.pos[o + 1], a.pos[o + 2]));
                pos[i].set(b.pivot()[0], b.pivot()[1], b.pivot()[2]).add(v);
                rot[i].set(rootRot).mul(local);
            } else {
                int p = b.parent();
                anchor[i] = anchor[p];
                v.set(b.offset()[0] + a.pos[o], b.offset()[1] + a.pos[o + 1], b.offset()[2] + a.pos[o + 2]);
                rot[p].transform(v);
                pos[i].set(pos[p]).add(v);
                rot[i].set(rot[p]).mul(local);
            }
        }
        chainReady = true;
    }

    /**
     * Head-tracking angles toward a world-space offset (dx, dy, dz) from the look bone, for a body facing Minecraft
     * {@code yaw}: [yaw degrees (+ = turn left), pitch degrees (+ = nose down)] in the creature's frame.
     */
    static float[] lookAngles(double dx, double dy, double dz, float yaw) {
        Vector3f dir = new Quaternionf().rotationY(yaw * DEG).transform(new Vector3f((float) dx, (float) dy, (float) dz));
        float ty = (float) Math.toDegrees(Math.atan2(dir.x, dir.z));
        float tp = (float) Math.toDegrees(Math.atan2(-dir.y, Math.sqrt(dir.x * dir.x + dir.z * dir.z)));
        return new float[]{ty, tp};
    }

    /** World position of bone {@code i}'s pivot (call after {@link #solve}). */
    Vector3d world(int i, Vector3d out) {
        int an = anchor[i];
        Vector3f p = new Vector3f(pos[i]).mul(scale);
        if (an < 0) {
            baseRot.transform(p);
            return out.set(bx + p.x, by + p.y, bz + p.z);
        }
        return out.set(chain[an]).add(p.x, p.y, p.z);
    }

    /** Places chain bone {@code b} behind its parent and orients it toward the parent. */
    private void solveFixedChain(RigDef.Bone b, Animator a) {
        int root = b.parent();
        while (def.bones.get(root).parent() >= 0) root = def.bones.get(root).parent();
        int o = root * 3;
        // All three sockets follow the root's translation, but never its skull/jaw rotation.
        float[] p = b.pivot(), pp = def.bones.get(b.parent()).pivot();
        rootRot.transform(v.set(p[0] + a.pos[o], p[1] + a.pos[o+1], p[2] + a.pos[o+2]));
        baseRot.transform(v).mul(scale);
        chain[b.index()].set(bx + v.x, by + v.y, bz + v.z);
        rootRot.transform(v.set(pp[0]-p[0], pp[1]-p[1], pp[2]-p[2]));
        baseRot.transform(v);
        rot[b.index()].rotationY((float)Math.atan2(v.x, v.z))
                .rotateX((float)Math.atan2(-v.y, Math.hypot(v.x, v.z)));
    }

    private void solveChain(RigDef.Bone b) {
        int i = b.index();
        float[] off = b.offset();
        double dist = Math.sqrt(off[0] * off[0] + off[1] * off[1] + off[2] * off[2]) * scale;
        world(b.parent(), lead);
        Vector3d c = chain[i];
        if (!chainReady) {
            // straight out along the rest offset, turned with the base
            Vector3f d = new Vector3f(off[0], off[1], off[2]).normalize();
            rootRot.transform(d);
            baseRot.transform(d);
            c.set(lead).add(d.x * dist, d.y * dist, d.z * dist);
        } else {
            w.set(c).sub(lead);
            double len = w.length();
            if (len < 1e-6) {
                Vector3f d = baseRot.transform(new Vector3f(0, 0, -1));
                w.set(d.x, d.y, d.z);
                len = 1;
            }
            c.set(lead).add(w.mul(dist / len));
        }
        double dx = lead.x - c.x, dy = lead.y - c.y, dz = lead.z - c.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yawR = (float) Math.atan2(dx, dz), pitchR = (float) Math.atan2(-dy, h);
        rot[i].rotationY(yawR).rotateX(pitchR);
    }
}
