package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import static org.bukkit.Material.*;

/** Three outer-island courts. Continuous floors, bounded generation and open sight lines for fixed attack marks. */
final class EndCourts {
    private EndCourts() {}

    static void bastion(Builder b, int x, int y, int z, int reach) { build(b, x, y, z, reach, 0); }
    static void orrery(Builder b, int x, int y, int z, int reach) { build(b, x, y, z, reach, 1); }
    static void chorus(Builder b, int x, int y, int z, int reach) { build(b, x, y, z, reach, 2); }

    private static void build(Builder b, int x, int y, int z, int reach, int kind) {
        Plot p = new Plot(b, x, y, z, b.r.nextInt(4));
        int radius = Math.min(21, reach - 1);
        Material stone = kind == 0 ? POLISHED_DEEPSLATE : kind == 1 ? OBSIDIAN : PURPUR_BLOCK;
        Material edge = kind == 0 ? CRYING_OBSIDIAN : kind == 1 ? AMETHYST_BLOCK : END_STONE_BRICKS;
        for (int u = -radius; u <= radius; u++) for (int v = -radius; v <= radius; v++) {
            double d = Math.hypot(u, v);
            if (d > radius) continue;
            p.set(u, -2, v, END_STONE);
            p.set(u, -1, v, END_STONE_BRICKS);
            boolean inlay = Math.abs(d - 6) < .45 || Math.abs(d - 15) < .45;
            p.set(u, 0, v, d > radius - 1 || inlay ? edge : stone);
            for (int h = 1; h <= 9; h++) p.air(u, h, v);
            // The low rim prevents incidental edge falls; four broad entrances stay open.
            if (d > radius - 1 && Math.abs(u) > 2 && Math.abs(v) > 2) p.set(u, 1, v, END_STONE_BRICK_WALL);
            if (Math.abs(u) <= 1 && Math.abs(v) <= 1) p.set(u, 0, v, LODESTONE);
        }
        if (kind == 0) {
            // Two dragon-wing ramparts framing the north approach, with a broken central arch.
            for (int s : new int[]{-1, 1}) {
                for (int k = 0; k < 8; k++) {
                    int u = s * (7 + k), h = 12 - k;
                    p.box(u, h, -15, u, h + 1, -14, edge);
                    if (k % 2 == 0) p.box(u, 2, -15, u, h, -15, stone);
                }
                p.box(s * 8, 1, -15, s * 8, 11, -14, stone);
                p.set(s * 8, 12, -14, END_ROD);
            }
        } else if (kind == 1) {
            // A suspended, tilted orrery arch: all orbital furniture remains above fighting height.
            for (int k = 0; k < 40; k++) {
                double a = k * Math.PI * 2 / 40;
                int u = (int) Math.round(Math.cos(a) * 14), h = 10 + (int) Math.round(Math.sin(a) * 5);
                p.set(u, h, -12, k % 5 == 0 ? SEA_LANTERN : edge);
                if (k % 5 == 0) p.set(u, h + 1, -12, END_ROD);
            }
            p.box(-14, 1, -12, -14, 10, -12, stone);
            p.box(14, 1, -12, 14, 10, -12, stone);
        } else {
            // Six chorus organs around the court; the centre stays completely walkable.
            for (int k = 0; k < 6; k++) {
                double a = k * Math.PI / 3;
                int u = (int) Math.round(Math.cos(a) * 18), v = (int) Math.round(Math.sin(a) * 18);
                p.box(u, 1, v, u, 8, v, PURPUR_PILLAR);
                p.set(u, 9, v, CHORUS_FLOWER);
                for (int s : new int[]{-1, 1}) {
                    p.box(u + s, 5, v, u + s, 7, v, PURPUR_PILLAR);
                    p.set(u + s, 8, v, AMETHYST_CLUSTER);
                }
            }
        }
        // One reachable central altar; treasury and warning lectern lie outside the duel's inner sixteen blocks.
        b.altar(x, y, z);
        p.chest(-5, 1, 18, BlockFace.NORTH);
        p.chest(5, 1, 18, BlockFace.NORTH);
        p.lectern(0, 1, 18, BlockFace.NORTH);
        p.spawn(-15, 1, -6);
        p.spawn(15, 1, -6);
        p.spawn(0, 1, -17);
    }
}
