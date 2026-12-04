package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Bed;

import static org.bukkit.Material.*;

/**
 * The bandit camp: a sharpened palisade with a gate, four canvas tents and the leader's tent around a cookfire, a
 * lookout platform by the gate, the barred lean-to with the stolen strongbox, and a hitching rail with a trough
 * outside. Drawn on a local grid (gate to the south) that is turned to one of four directions.
 */
final class Camps {

    private Camps() {}

    /** Local grid: u east, v south, h up from the floor; turned clockwise {@code rot} quarter turns. */
    private record Frame(Builder b, int cx, int y, int cz, int rot) {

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

        BlockFace f(BlockFace local) {
            for (int i = 0; i < 4; i++) if (Builder.CARDINAL[i] == local) return Builder.CARDINAL[(i + rot) & 3];
            return local;
        }

        Axis axis(Axis a) {
            if ((rot & 1) == 0 || a == Axis.Y) return a;
            return a == Axis.X ? Axis.Z : Axis.X;
        }

        void set(int u, int h, int v, Material m) {
            b.set(x(u, v), y + h, z(u, v), m);
        }

        void set(int u, int h, int v, BlockData d) {
            b.set(x(u, v), y + h, z(u, v), d);
        }

        void air(int u, int h, int v) {
            b.air(x(u, v), y + h, z(u, v));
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

        /** Iron bars joined along the local u axis ({@code alongU}) or the v axis. */
        void bars(int u, int h, int v, boolean alongU) {
            BlockData d = IRON_BARS.createBlockData();
            if (d instanceof MultipleFacing mf) {
                BlockFace a = f(alongU ? BlockFace.EAST : BlockFace.NORTH);
                mf.setFace(a, true);
                mf.setFace(a.getOppositeFace(), true);
            }
            set(u, h, v, d);
        }
    }

    static void banditCamp(Builder b, int cx, int y, int cz, int reach) {
        Material groundTop = Generators.ground(b, cx, y, cz);
        Generators.level(b, cx, y, cz, Math.min(reach - 1, 14.5), 9, groundTop);
        Frame f = new Frame(b, cx, y, cz, b.r.nextInt(4));

        // trodden ground: clustered coarse dirt, a scorched pit around the fire, and the paths
        for (int u = -12; u <= 12; u++) {
            for (int v = -12; v <= 12; v++) {
                if (u * u + v * v > 110) continue;
                if (u * u + v * v <= 5) f.set(u, 0, v, b.cluster(f.x(u, v), y, f.z(u, v), 0.5, 1.5, 14) ? GRAVEL : COARSE_DIRT);
                else if (b.cluster(f.x(u, v), y, f.z(u, v), 0.2, 2.5, 11)) f.set(u, 0, v, COARSE_DIRT);
            }
        }
        path(f, 0, 14, 0, 2);
        path(f, -2, -2, -4, -4);
        path(f, 2, -2, 4, -4);
        path(f, -2, 2, -4, 2);
        path(f, 2, 2, 4, 2);
        path(f, 0, -2, 0, -4);
        path(f, 0, 7, 2, 7);
        path(f, 0, 5, -4, 5);

        palisade(b, f);

        // cookfire: stone ring, spit over the flames, log benches east and west, stumps to the north
        f.set(0, 1, 0, CAMPFIRE);
        for (int[] s : new int[][]{{0, -1}, {0, 1}, {-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) {
            BlockData d = COBBLESTONE_SLAB.createBlockData();
            f.set(s[0], 1, s[1], d);
        }
        for (int s : new int[]{-1, 1}) {
            f.set(s, 1, 0, SPRUCE_FENCE);
            f.set(s, 2, 0, SPRUCE_FENCE);
        }
        f.axis(0, 2, 0, IRON_CHAIN, Axis.X);
        for (int v = -1; v <= 1; v++) {
            f.axis(-3, 1, v, SPRUCE_LOG, Axis.Z);
            f.axis(3, 1, v, SPRUCE_LOG, Axis.Z);
        }
        f.axis(-1, 1, -3, STRIPPED_SPRUCE_LOG, Axis.Y);
        f.axis(1, 1, -3, STRIPPED_SPRUCE_LOG, Axis.Y);
        BlockData pot = WATER_CAULDRON.createBlockData();
        if (pot instanceof Levelled l) l.setLevel(2);
        f.set(2, 1, 1, pot);

        // tents: four around the fire and the leader's tent at the back
        tent(f, -6, -4, BlockFace.EAST, 2, 2, BROWN_WOOL, RED_WOOL, 1);
        tent(f, -6, 2, BlockFace.EAST, 2, 2, RED_WOOL, BROWN_WOOL, 1);
        tent(f, 6, -4, BlockFace.WEST, 2, 2, RED_WOOL, BROWN_WOOL, -1);
        tent(f, 6, 2, BlockFace.WEST, 2, 2, BROWN_WOOL, RED_WOOL, -1);
        tent(f, 0, -7, BlockFace.SOUTH, 3, 3, BROWN_WOOL, RED_WOOL, 1);
        // leader's tent inside: carpet runner, bed, the second chest, the quest lectern, a fletching table
        for (int v = -9; v <= -5; v++) f.set(0, 1, v, RED_CARPET);
        bed(f, 1, -7, BlockFace.NORTH);
        b.chest(f.x(-2, -9), y + 1, f.z(-2, -9), f.f(BlockFace.SOUTH));
        b.lectern(f.x(0, -9), y + 1, f.z(0, -9), f.f(BlockFace.SOUTH));
        f.facing(2, 1, -9, FLETCHING_TABLE, BlockFace.SOUTH);
        b.lantern(f.x(0, -7), y + 3, f.z(0, -7), LANTERN, true);

        lookout(b, f);
        strongbox(b, f);

        // weapon rack by the gate with a whetstone
        f.set(-3, 1, 9, SPRUCE_FENCE);
        f.set(-2, 1, 9, SPRUCE_FENCE);
        f.axis(-3, 2, 9, STRIPPED_SPRUCE_LOG, Axis.X);
        f.axis(-2, 2, 9, STRIPPED_SPRUCE_LOG, Axis.X);
        b.banner(f.x(-3, 10), y + 2, f.z(-3, 10), BROWN_WALL_BANNER, f.f(BlockFace.SOUTH));
        BlockData grind = GRINDSTONE.createBlockData();
        if (grind instanceof FaceAttachable fa) fa.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        if (grind instanceof Directional d) d.setFacing(f.f(BlockFace.EAST));
        f.set(-1, 1, 9, grind);

        // supplies: barrels on one side of the leader's tent, hay on the other
        for (int[] s : new int[][]{{5, -8}, {6, -8}, {5, -9}}) f.facing(s[0], 1, s[1], BARREL, BlockFace.NORTH);
        BlockData up = BARREL.createBlockData();
        if (up instanceof Directional d) d.setFacing(BlockFace.UP);
        f.set(5, 2, -8, up);
        for (int[] s : new int[][]{{-5, -8}, {-6, -8}, {-5, -9}}) f.axis(s[0], 1, s[1], HAY_BLOCK, Axis.Y);
        f.axis(-5, 2, -8, HAY_BLOCK, Axis.X);

        // hitching rail and trough outside the gate
        f.set(-6, 1, 13, SPRUCE_FENCE);
        f.set(-3, 1, 13, SPRUCE_FENCE);
        for (int u = -6; u <= -3; u++) f.axis(u, 2, 13, STRIPPED_SPRUCE_LOG, Axis.X);
        f.axis(-5, 1, 13, IRON_CHAIN, Axis.Y);
        for (int u = -5; u <= -4; u++) {
            BlockData trough = WATER_CAULDRON.createBlockData();
            if (trough instanceof Levelled l) l.setLevel(3);
            f.set(u, 1, 12, trough);
        }
        f.axis(-7, 1, 12, HAY_BLOCK, Axis.Y);

        b.spawn(f.x(-2, -1), y + 1, f.z(-2, -1));
        b.spawn(f.x(2, -1), y + 1, f.z(2, -1));
        b.spawn(f.x(0, -6), y + 1, f.z(0, -6));
        b.spawn(f.x(0, 9), y + 1, f.z(0, 9));
        b.spawn(f.x(4, 7), y + 6, f.z(4, 7));
    }

    /** Dirt path along a straight line (ground level). */
    private static void path(Frame f, int u1, int v1, int u2, int v2) {
        int n = Math.max(Math.abs(u2 - u1), Math.abs(v2 - v1));
        for (int i = 0; i <= n; i++) {
            int u = u1 + (int) Math.round((u2 - u1) * (double) i / Math.max(1, n));
            int v = v1 + (int) Math.round((v2 - v1) * (double) i / Math.max(1, n));
            f.set(u, 0, v, DIRT_PATH);
        }
    }

    /** Ring of sharpened spruce posts (2–3 high, lower where it has rotted), with a gate and skull-topped gateposts. */
    private static void palisade(Builder b, Frame f) {
        for (int u = -12; u <= 12; u++) {
            for (int v = -12; v <= 12; v++) {
                double d = Math.sqrt(u * u + v * v);
                if (d <= 10.5 || d > 11.5) continue;
                if (v > 0 && Math.abs(u) <= 2) continue;
                int x = f.x(u, v), z = f.z(u, v);
                int h = Math.min(3, 2 + (int) (b.noise(x, f.y(), z, 2.2, 12) * 2.2));
                if (b.cluster(x, f.y(), z, 0.07, 3, 13)) h = 1;
                for (int k = 1; k <= h; k++) f.axis(u, k, v, SPRUCE_LOG, Axis.Y);
                f.set(u, h + 1, v, SPRUCE_FENCE);
            }
        }
        for (int s : new int[]{-2, 2}) {
            for (int k = 1; k <= 4; k++) f.axis(s, k, 11, SPRUCE_LOG, Axis.Y);
            BlockData skull = SKELETON_SKULL.createBlockData();
            if (skull instanceof Rotatable r) r.setRotation(f.f(BlockFace.SOUTH));
            f.set(s, 6, 11, skull);
        }
        for (int u = -2; u <= 2; u++) f.axis(u, 5, 11, STRIPPED_SPRUCE_LOG, Axis.X);
        b.banner(f.x(0, 12), f.y() + 5, f.z(0, 12), RED_WALL_BANNER, f.f(BlockFace.SOUTH));
        f.b().lantern(f.x(-1, 12), f.y() + 1, f.z(-1, 12), LANTERN, false);
    }

    /**
     * A-frame tent: canvas sloping from the ground edges to a ridge of the second colour, closed at the back, open at
     * the front ({@code face}), bedrolls inside, guy stakes and a lantern post on side {@code lampSide}.
     */
    private static void tent(Frame f, int tu, int tv, BlockFace face, int hw, int hl, Material canvas, Material ridge,
                             int lampSide) {
        int du = face.getModX(), dv = face.getModZ();
        int pu = -dv, pv = du;
        for (int l = -hl; l <= hl; l++) {
            for (int w = -hw; w <= hw; w++) {
                int u = tu - du * l + pu * w, v = tv - dv * l + pv * w;
                int h = hw + 1 - Math.abs(w);
                f.set(u, h, v, w == 0 ? ridge : canvas);
                for (int k = 1; k < h; k++) {
                    if (l == hl) f.set(u, k, v, canvas);
                    else f.air(u, k, v);
                }
                if (hw == 2 && Math.abs(w) == 1 && l < hl) f.set(u, 1, v, l <= 0 ? WHITE_CARPET : LIGHT_GRAY_CARPET);
            }
        }
        for (int s : new int[]{-1, 1}) f.set(tu + pu * s * (hw + 1), 1, tv + pv * s * (hw + 1), SPRUCE_FENCE);
        int lu = tu + du * (hl + 1) + pu * hw * lampSide, lv = tv + dv * (hl + 1) + pv * hw * lampSide;
        f.set(lu, 1, lv, SPRUCE_FENCE);
        f.b().lantern(f.x(lu, lv), f.y() + 2, f.z(lu, lv), LANTERN, false);
        if (hw == 2) f.facing(tu - du * (hl - 1), 1, tv - dv * (hl - 1), BARREL, face);
    }

    private static void bed(Frame f, int u, int v, BlockFace headLocal) {
        BlockFace head = f.f(headLocal);
        int hu = u + headLocal.getModX(), hv = v + headLocal.getModZ();
        for (boolean isHead : new boolean[]{false, true}) {
            BlockData d = RED_BED.createBlockData();
            if (d instanceof Bed bed) {
                bed.setFacing(head);
                bed.setPart(isHead ? Bed.Part.HEAD : Bed.Part.FOOT);
            }
            f.set(isHead ? hu : u, 1, isHead ? hv : v, d);
        }
    }

    /** Lookout platform by the gate: log legs, plank deck with a railing, ladder, slab roof, lantern and banner. */
    private static void lookout(Builder b, Frame f) {
        for (int[] leg : new int[][]{{3, 6}, {5, 6}, {3, 8}, {5, 8}, {3, 7}}) {
            for (int k = 1; k <= 4; k++) f.axis(leg[0], k, leg[1], SPRUCE_LOG, Axis.Y);
        }
        for (int u = 3; u <= 5; u++) {
            for (int v = 6; v <= 8; v++) {
                f.set(u, 5, v, b.p.wall);
                boolean edge = u != 4 || v != 7;
                if (edge && !(u == 3 && v == 7)) f.set(u, 6, v, SPRUCE_FENCE);
                f.set(u, 8, v, SPRUCE_SLAB);
            }
        }
        for (int[] post : new int[][]{{3, 6}, {5, 6}, {3, 8}, {5, 8}}) f.set(post[0], 7, post[1], SPRUCE_FENCE);
        for (int k = 1; k <= 5; k++) Generators.ladder(b, f.x(2, 7), f.y() + k, f.z(2, 7), f.f(BlockFace.WEST));
        b.lantern(f.x(4, 7), f.y() + 7, f.z(4, 7), LANTERN, true);
        b.banner(f.x(4, 9), f.y() + 5, f.z(4, 9), RED_WALL_BANNER, f.f(BlockFace.SOUTH));
    }

    /** The barred lean-to holding the stolen strongbox (the loot chest). */
    private static void strongbox(Builder b, Frame f) {
        for (int[] post : new int[][]{{-6, 6, 2}, {-3, 6, 2}, {-6, 8, 3}, {-3, 8, 3}}) {
            for (int k = 1; k <= post[2]; k++) f.axis(post[0], k, post[1], SPRUCE_LOG, Axis.Y);
        }
        for (int u = -7; u <= -2; u++) {
            f.stairs(u, 3, 5, SPRUCE_STAIRS, BlockFace.SOUTH, false);
            f.stairs(u, 3, 6, SPRUCE_STAIRS, BlockFace.SOUTH, false);
            f.stairs(u, 4, 7, SPRUCE_STAIRS, BlockFace.SOUTH, false);
            f.set(u, 4, 8, b.p.wall);
        }
        for (int u = -5; u <= -4; u++) for (int k = 1; k <= 3; k++) f.set(u, k, 8, b.p.wall);
        for (int k = 1; k <= 2; k++) {
            f.bars(-6, k, 7, false);
            f.bars(-3, k, 7, false);
            f.bars(-5, k, 6, true);
        }
        f.air(-4, 1, 6);
        f.air(-4, 2, 6);
        b.chest(f.x(-5, 7), f.y() + 1, f.z(-5, 7), f.f(BlockFace.NORTH));
        b.lantern(f.x(-4, 7), f.y() + 3, f.z(-4, 7), LANTERN, true);
        for (int u = -5; u <= -4; u++) f.set(u, 0, 7, b.p.floor);
    }
}
