package dk.ondskabensherre.eventyr.mob;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * A small model of block displays that follows an entity: every tick the displays are moved to the entity's feet
 * with its yaw (client-interpolated), and animated parts (swinging limbs, spinning rotors, bobbing) get a new
 * transformation every other tick. Displays are never saved with the chunk; {@link #remove()} deletes them.
 */
public final class Rig {

    /** Scoreboard tag on every rig display (lets stray ones be found and removed). */
    public static final String TAG = "eventyr_rig";

    public enum Anim { NONE, SWING_A, SWING_B, SPIN, BOB }

    /**
     * One box of a model in model units: origin = feet center, +Z = forward, (x,y,z) = min corner, (w,h,d) = size.
     * {@code lit} renders full-bright, {@code glow} adds a colored outline.
     */
    public record Part(BlockData block, float x, float y, float z, float w, float h, float d, Anim anim, boolean lit, boolean glow) {

        public static Part of(Material m, double x, double y, double z, double w, double h, double d) {
            return new Part(m.createBlockData(), (float) x, (float) y, (float) z, (float) w, (float) h, (float) d, Anim.NONE, false, false);
        }

        public static Part of(String blockData, double x, double y, double z, double w, double h, double d) {
            return new Part(Bukkit.createBlockData(blockData), (float) x, (float) y, (float) z, (float) w, (float) h, (float) d, Anim.NONE, false, false);
        }

        public Part anim(Anim a) {
            return new Part(block, x, y, z, w, h, d, a, lit, glow);
        }

        public Part bright() {
            return new Part(block, x, y, z, w, h, d, anim, true, glow);
        }

        public Part glowing() {
            return new Part(block, x, y, z, w, h, d, anim, true, true);
        }
    }

    private final List<Part> parts;
    private final List<BlockDisplay> displays = new ArrayList<>();
    private final float scale;
    private Location last;
    private float lastYaw;
    private double phase;
    private boolean moving;

    private Rig(List<Part> parts, float scale) {
        this.parts = parts;
        this.scale = scale;
    }

    /** Spawns the model at {@code at}. {@code glow} colors the outline of parts marked glowing (null = none). */
    public static Rig spawn(Location at, List<Part> parts, float scale, Color glow, float viewRange) {
        Rig rig = new Rig(parts, scale);
        Location base = at.clone();
        base.setPitch(0);
        for (Part p : parts) {
            BlockDisplay d = at.getWorld().spawn(base, BlockDisplay.class, bd -> {
                bd.setPersistent(false);
                bd.addScoreboardTag(TAG);
                bd.setBlock(p.block());
                bd.setTeleportDuration(2);
                bd.setInterpolationDuration(2);
                bd.setViewRange(viewRange);
                if (p.lit()) bd.setBrightness(new Display.Brightness(15, 15));
                if (p.glow() && glow != null) {
                    bd.setGlowing(true);
                    bd.setGlowColorOverride(glow);
                }
                bd.setTransformationMatrix(rig.matrix(p));
            });
            rig.displays.add(d);
        }
        rig.last = base;
        rig.lastYaw = base.getYaw();
        return rig;
    }

    /** Moves the model to {@code feet} facing {@code yaw}; call once per tick. */
    public void follow(Location feet, float yaw, long tick) {
        if (displays.isEmpty()) return;
        if (last.getWorld() != feet.getWorld()) return;
        double moved = last.distanceSquared(feet);
        moving = moved > 0.0009;
        phase += moving ? 0.35 : 0.12;
        if (moved > 1e-6 || Math.abs(yaw - lastYaw) > 0.4) {
            Location l = feet.clone();
            l.setYaw(yaw);
            l.setPitch(0);
            for (BlockDisplay d : displays) d.teleport(l);
            last = l;
            lastYaw = yaw;
        }
        if (tick % 2 != 0) return;
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            if (p.anim() == Anim.NONE) continue;
            BlockDisplay d = displays.get(i);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTransformationMatrix(matrix(p));
        }
    }

    /** True while every display still exists. */
    public boolean valid() {
        for (BlockDisplay d : displays) if (!d.isValid()) return false;
        return !displays.isEmpty();
    }

    public org.bukkit.World world() {
        return last == null ? null : last.getWorld();
    }

    public int size() {
        return displays.size();
    }

    public void remove() {
        for (BlockDisplay d : displays) d.remove();
        displays.clear();
    }

    private Matrix4f matrix(Part p) {
        Matrix4f m = new Matrix4f().scale(scale);
        switch (p.anim()) {
            case SWING_A, SWING_B -> {
                float a = moving ? (float) Math.sin(phase) * 0.55f * (p.anim() == Anim.SWING_A ? 1 : -1) : 0f;
                m.translate(p.x() + p.w() / 2, p.y() + p.h(), p.z() + p.d() / 2).rotateX(a).translate(-p.w() / 2, -p.h(), -p.d() / 2);
            }
            case SPIN -> m.translate(p.x() + p.w() / 2, p.y() + p.h() / 2, p.z() + p.d() / 2)
                    .rotateY((float) (phase * 2.2)).translate(-p.w() / 2, -p.h() / 2, -p.d() / 2);
            case BOB -> m.translate(p.x(), p.y() + (float) Math.sin(phase * 0.6) * 0.06f, p.z());
            default -> m.translate(p.x(), p.y(), p.z());
        }
        return m.scale(p.w(), p.h(), p.d());
    }
}
