package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Bell;
import org.bukkit.block.data.type.Candle;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;

/**
 * A rotated building plot for the hand-laid structures (Driftstone Isles, Saltfang Hold, Sunmarket, ...): local
 * coordinates u (east), v (south) and h (up from the floor) turned clockwise by {@code rot} quarter turns around the
 * center, so one drawing faces any of four directions. Everything goes through the {@link Builder}, which keeps the
 * bounding box and the chests, spawns and lecterns.
 */
final class Plot {

    final Builder b;
    final int cx, y, cz, rot;

    Plot(Builder b, int cx, int y, int cz, int rot) {
        this.b = b;
        this.cx = cx;
        this.y = y;
        this.cz = cz;
        this.rot = rot & 3;
    }

    // ------------------------------------------------------------------ coordinates

    int x(int u, int v) {
        return cx + switch (rot) {
            case 1 -> -v;
            case 2 -> -u;
            case 3 -> v;
            default -> u;
        };
    }

    int z(int u, int v) {
        return cz + switch (rot) {
            case 1 -> u;
            case 2 -> -v;
            case 3 -> -u;
            default -> v;
        };
    }

    /** A local direction (NORTH = -v, EAST = +u, ...) turned into the world. Up and down stay. */
    BlockFace f(BlockFace local) {
        for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == local) return Builder.CARDINAL[(i + rot) & 3];
        return local;
    }

    Axis axis(Axis a) {
        if ((rot & 1) == 0 || a == Axis.Y) return a;
        return a == Axis.X ? Axis.Z : Axis.X;
    }

    Material type(int u, int h, int v) {
        return b.type(x(u, v), y + h, z(u, v));
    }

    boolean open(int u, int h, int v) {
        return type(u, h, v).isAir();
    }

    // ------------------------------------------------------------------ blocks

    void set(int u, int h, int v, Material m) {
        b.set(x(u, v), y + h, z(u, v), m);
    }

    void set(int u, int h, int v, BlockData d) {
        b.set(x(u, v), y + h, z(u, v), d);
    }

    void air(int u, int h, int v) {
        b.air(x(u, v), y + h, z(u, v));
    }

    /** Fills a box (inclusive corners, any order). */
    void box(int u1, int h1, int v1, int u2, int h2, int v2, Material m) {
        for (int u = Math.min(u1, u2); u <= Math.max(u1, u2); u++)
            for (int h = Math.min(h1, h2); h <= Math.max(h1, h2); h++)
                for (int v = Math.min(v1, v2); v <= Math.max(v1, v2); v++) set(u, h, v, m);
    }

    /** Clears a box to air (water underwater). */
    void clear(int u1, int h1, int v1, int u2, int h2, int v2) {
        for (int u = Math.min(u1, u2); u <= Math.max(u1, u2); u++)
            for (int h = Math.min(h1, h2); h <= Math.max(h1, h2); h++)
                for (int v = Math.min(v1, v2); v <= Math.max(v1, v2); v++) air(u, h, v);
    }

    void axis(int u, int h, int v, Material m, Axis a) {
        b.axis(x(u, v), y + h, z(u, v), m, axis(a));
    }

    void facing(int u, int h, int v, Material m, BlockFace local) {
        b.facing(x(u, v), y + h, z(u, v), m, f(local));
    }

    void stairs(int u, int h, int v, Material m, BlockFace local, boolean top) {
        b.stairs(x(u, v), y + h, z(u, v), m, f(local), top);
    }

    void slab(int u, int h, int v, Material m, boolean top) {
        b.slab(x(u, v), y + h, z(u, v), m, top);
    }

    void doubleSlab(int u, int h, int v, Material m) {
        BlockData d = m.createBlockData();
        if (d instanceof Slab s) s.setType(Slab.Type.DOUBLE);
        set(u, h, v, d);
    }

    void lantern(int u, int h, int v, Material m, boolean hanging) {
        b.lantern(x(u, v), y + h, z(u, v), m, hanging);
    }

    /** Lantern on {@code len} chain links under the ceiling block at local height {@code ceilH}. */
    void hang(int u, int ceilH, int v, int len, Material chain, Material lantern) {
        for (int k = 1; k <= len; k++) axis(u, ceilH - k, v, chain, Axis.Y);
        lantern(u, ceilH - len - 1, v, lantern, true);
    }

    /** Leaves that never decay (world generation does not set their distance). */
    void leaves(int u, int h, int v, Material m) {
        BlockData d = m.createBlockData();
        if (d instanceof Leaves l) l.setPersistent(true);
        set(u, h, v, d);
    }

    void door(int u, int h, int v, Material m, BlockFace local, boolean open) {
        for (boolean upper : new boolean[]{false, true}) {
            BlockData d = m.createBlockData();
            if (d instanceof Door door) {
                door.setFacing(f(local));
                door.setHalf(upper ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
                door.setHinge(Door.Hinge.LEFT);
                door.setOpen(open);
            }
            set(u, h + (upper ? 1 : 0), v, d);
        }
    }

    void trapdoor(int u, int h, int v, Material m, BlockFace local, boolean top, boolean open) {
        BlockData d = m.createBlockData();
        if (d instanceof TrapDoor t) {
            t.setFacing(f(local));
            t.setHalf(top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            t.setOpen(open);
        }
        set(u, h, v, d);
    }

    void ladder(int u, int h, int v, BlockFace local) {
        facing(u, h, v, Material.LADDER, local);
    }

    void bed(int u, int h, int v, Material m, BlockFace headLocal) {
        int hu = u + headLocal.getModX(), hv = v + headLocal.getModZ();
        for (boolean head : new boolean[]{false, true}) {
            BlockData d = m.createBlockData();
            if (d instanceof Bed bed) {
                bed.setFacing(f(headLocal));
                bed.setPart(head ? Bed.Part.HEAD : Bed.Part.FOOT);
            }
            set(head ? hu : u, h, head ? hv : v, d);
        }
    }

    void candles(int u, int h, int v, Material m, int count) {
        BlockData d = m.createBlockData();
        if (d instanceof Candle c) {
            c.setCandles(Math.max(1, Math.min(4, count)));
            c.setLit(true);
        }
        set(u, h, v, d);
    }

    /** Any block that has a lit state (copper bulbs, redstone lamps, furnaces, campfires). */
    void lit(int u, int h, int v, Material m, boolean on) {
        BlockData d = m.createBlockData();
        if (d instanceof Lightable l) l.setLit(on);
        set(u, h, v, d);
    }

    void openable(int u, int h, int v, Material m, BlockFace local, boolean open) {
        BlockData d = m.createBlockData();
        if (d instanceof Directional dir && dir.getFaces().contains(f(local))) dir.setFacing(f(local));
        if (d instanceof Openable o) o.setOpen(open);
        set(u, h, v, d);
    }

    void cauldron(int u, int h, int v, Material m, int level) {
        BlockData d = m.createBlockData();
        if (d instanceof Levelled l) l.setLevel(Math.max(l.getMinimumLevel(), Math.min(l.getMaximumLevel(), level)));
        set(u, h, v, d);
    }

    /** Skull or standing banner turned to a local direction. */
    void rotated(int u, int h, int v, Material m, BlockFace local) {
        BlockData d = m.createBlockData();
        if (d instanceof Rotatable r) r.setRotation(f(local));
        set(u, h, v, d);
    }

    /** Grindstone, lever or button on the floor ({@code FLOOR}), wall or ceiling. */
    void attached(int u, int h, int v, Material m, FaceAttachable.AttachedFace on, BlockFace local) {
        BlockData d = m.createBlockData();
        if (d instanceof FaceAttachable fa) fa.setAttachedFace(on);
        if (d instanceof Directional dir) dir.setFacing(f(local));
        set(u, h, v, d);
    }

    void bell(int u, int h, int v, BlockFace local) {
        BlockData d = Material.BELL.createBlockData();
        if (d instanceof Bell bell) {
            bell.setAttachment(Bell.Attachment.CEILING);
            bell.setFacing(f(local));
        }
        set(u, h, v, d);
    }

    void banner(int u, int h, int v, Material m, BlockFace local) {
        b.banner(x(u, v), y + h, z(u, v), m, f(local));
    }

    // ------------------------------------------------------------------ special points

    void chest(int u, int h, int v, BlockFace local) {
        b.chest(x(u, v), y + h, z(u, v), f(local));
    }

    void spawn(int u, int h, int v) {
        b.spawn(x(u, v), y + h, z(u, v));
    }

    void lectern(int u, int h, int v, BlockFace local) {
        b.lectern(x(u, v), y + h, z(u, v), f(local));
    }

    // ------------------------------------------------------------------ ground work

    /** Floor block on a column with solid fill below down to the ground (nothing floats on slopes). */
    void footing(int u, int v, Material top, Material fill) {
        int wx = x(u, v), wz = z(u, v);
        b.set(wx, y, wz, top);
        for (int k = 1; k < 24; k++) {
            if (Builder.solidGround(b.type(wx, y - k, wz))) break;
            b.set(wx, y - k, wz, fill);
        }
    }

    /** Clears plants and terrain above the floor of a column. */
    void clearColumn(int u, int v, int fromH, int height) {
        for (int h = fromH; h < fromH + height; h++) if (!open(u, h, v)) air(u, h, v);
    }

    /** Straight 1-wide line of {@code m} between two local points at the same height. */
    void line(int u1, int h, int v1, int u2, int v2, Material m) {
        int n = Math.max(Math.abs(u2 - u1), Math.abs(v2 - v1));
        for (int i = 0; i <= n; i++) {
            int u = u1 + (int) Math.round((u2 - u1) * (double) i / Math.max(1, n));
            int v = v1 + (int) Math.round((v2 - v1) * (double) i / Math.max(1, n));
            set(u, h, v, m);
        }
    }

    /** Stair block of {@code m} if it is a stairs material, used by roofs: facing the local direction {@code up}. */
    void roofStep(int u, int h, int v, Material stairs, BlockFace up) {
        BlockData d = stairs.createBlockData();
        if (d instanceof Stairs s) {
            s.setFacing(f(up));
            s.setHalf(Bisected.Half.BOTTOM);
        }
        set(u, h, v, d);
    }
}
