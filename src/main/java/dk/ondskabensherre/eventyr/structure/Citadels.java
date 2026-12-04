package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.TrapDoor;

import static org.bukkit.Material.*;
import static org.bukkit.block.BlockFace.*;

/**
 * The walled strongholds: the Ashen Keep (tower keep, bailey, gatehouse and a working forge yard), the Throne of
 * Cinders (a burned throne hall whose floor is the boss arena, the altar is the seat) and the Derelict Foundry (a
 * sawtooth-roofed factory with smokestacks, assembly lines and a gantry crane, half buried in sand).
 */
final class Citadels {

    private Citadels() {}

    // ------------------------------------------------------------------ shared pieces

    /** Glass pane or iron bars joined along x ({@code alongX}) or z. */
    private static void pane(Builder b, int x, int y, int z, Material m, boolean alongX) {
        BlockData d = m.createBlockData();
        if (d instanceof MultipleFacing mf) {
            mf.setFace(alongX ? EAST : NORTH, true);
            mf.setFace(alongX ? WEST : SOUTH, true);
        }
        b.set(x, y, z, d);
    }

    /** Arch corner of an opening: an upside-down stair whose full side is toward {@code wallSide}. */
    private static void archStair(Builder b, int x, int y, int z, BlockFace wallSide) {
        b.stairs(x, y, z, wallSide, true);
    }

    /** Merlons on every other block of a square ring of half-size {@code half} at height y. */
    private static void merlons(Builder b, int cx, int y, int cz, int half) {
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != half || ((dx + dz) & 1) != 0) continue;
                b.wall(cx + dx, y, cz + dz);
            }
        }
    }

    /** Hollow square tower: base course, walls, floor and trim course at the top, merlons above. */
    private static void squareTower(Builder b, int tx, int y, int tz, int half, int height) {
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                boolean edge = Math.abs(dx) == half || Math.abs(dz) == half;
                boolean corner = Math.abs(dx) == half && Math.abs(dz) == half;
                for (int h = 1; h <= height; h++) {
                    int x = tx + dx, z = tz + dz;
                    if (h == height) b.trim(x, y + h, z);
                    else if (!edge) b.air(x, y + h, z);
                    else if (corner) b.axis(x, y + h, z, b.p.pillar, Axis.Y);
                    else if (h == 1) b.base(x, y + h, z);
                    else b.wall(x, y + h, z);
                }
            }
        }
        merlons(b, tx, y + height + 1, tz, half);
    }

    private static void slit(Builder b, int x, int y, int z) {
        b.air(x, y, z);
        b.air(x, y + 1, z);
    }

    private static void lanternPost(Builder b, int x, int y, int z) {
        b.set(x, y, z, b.p.fence);
        b.set(x, y + 1, z, b.p.fence);
        b.light(x, y + 2, z, false);
    }

    private static BlockData cauldron(int level) {
        BlockData d = WATER_CAULDRON.createBlockData();
        if (d instanceof Levelled l) l.setLevel(level);
        return d;
    }

    private static BlockData grindstone(BlockFace f) {
        BlockData d = GRINDSTONE.createBlockData();
        if (d instanceof FaceAttachable fa) fa.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        if (d instanceof Directional dir) dir.setFacing(f);
        return d;
    }

    // ------------------------------------------------------------------ ashen keep

    static void ashenKeep(Builder b, int cx, int y, int cz, int reach) {
        int s = Math.max(10, Math.min(13, reach - 4));
        Generators.level(b, cx, y, cz, Math.min(reach - 1, s * 1.42 + 1), 16, Generators.ground(b, cx, y, cz));
        int kz = cz - s + 5;
        // bailey floor: causeway from the gate to the keep door, a gutter line along the walls
        for (int dx = -s + 1; dx < s; dx++) {
            for (int dz = -s + 1; dz < s; dz++) {
                int x = cx + dx, z = cz + dz;
                boolean causeway = Math.abs(dx) <= 1 && z > kz + 4;
                boolean edge = Math.abs(dx) == 2 && z > kz + 4;
                boolean gutter = Math.abs(dx) == s - 1 || Math.abs(dz) == s - 1;
                b.pave(x, y, z, causeway || gutter ? 1 : edge ? 2 : 0);
            }
        }
        // curtain wall with merlons
        for (int dx = -s; dx <= s; dx++) {
            for (int dz = -s; dz <= s; dz++) {
                if (Math.abs(dx) != s && Math.abs(dz) != s) continue;
                b.wallColumn(cx + dx, cz + dz, y + 1, y + 7, true);
                b.base(cx + dx, y, cz + dz);
            }
        }
        merlons(b, cx, y + 8, cz, s);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) {
            squareTower(b, cx + sx * s, y, cz + sz * s, 2, 10);
            b.brazier(cx + sx * s, y + 11, cz + sz * s);
        }
        gatehouse(b, cx, y, cz + s);
        keep(b, cx, y, kz);
        forgeYard(b, cx + 5, y, cz - 3, cx + s - 1);
        barracks(b, cx - s + 1, y, cz - 1);
        // lantern posts along the causeway, banners inside the gate
        for (int z = kz + 7; z < cz + s - 2; z += 4) {
            lanternPost(b, cx - 3, y + 1, z);
            lanternPost(b, cx + 3, y + 1, z);
        }
        b.spawn(cx - 5, y + 1, cz + 4);
        b.spawn(cx + 3, y + 1, cz + 6);
        b.spawn(cx, y + 1, cz + s - 4);
        b.spawn(cx - 1, y + 1, kz + 1);
        b.spawn(cx, y + 7, kz - 1);
        b.spawn(cx - 2, y + 19, kz + 1);
    }

    /** Gatehouse over the south gate: arched passage with a half-lowered portcullis, banners on the front. */
    private static void gatehouse(Builder b, int cx, int y, int gz) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = cx + dx, z = gz + dz;
                boolean edge = Math.abs(dx) == 4 || Math.abs(dz) == 1;
                boolean passage = Math.abs(dx) <= 1;
                b.set(x, y, z, passage ? b.p.inlay : b.p.base);
                for (int h = 1; h <= 9; h++) {
                    if (passage && h <= 4) b.air(x, y + h, z);
                    else if (h == 9 || h == 5) b.trim(x, y + h, z);
                    else if (edge && Math.abs(dx) == 4 && Math.abs(dz) == 1) b.axis(x, y + h, z, b.p.pillar, Axis.Y);
                    else if (edge || h == 1) b.wall(x, y + h, z);
                    else b.air(x, y + h, z);
                }
            }
        }
        for (int dz : new int[]{-1, 1}) {
            archStair(b, cx - 1, y + 4, gz + dz, WEST);
            archStair(b, cx + 1, y + 4, gz + dz, EAST);
        }
        for (int dx = -1; dx <= 1; dx++) {
            pane(b, cx + dx, y + 4, gz, IRON_BARS, true);
            pane(b, cx + dx, y + 3, gz, IRON_BARS, true);
        }
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((Math.abs(dx) == 4 || Math.abs(dz) == 1) && ((dx + dz) & 1) == 0) b.wall(cx + dx, y + 10, gz + dz);
            }
        }
        for (int sx : new int[]{-3, 3}) {
            b.banner(cx + sx, y + 7, gz + 2, SOUTH);
            b.light(cx + sx, y + 1, gz + 2, false);
        }
        b.set(cx, y + 7, gz + 1, b.p.accent);
        slit(b, cx - 2, y + 6, gz + 1);
        slit(b, cx + 2, y + 6, gz + 1);
    }

    /**
     * The keep: a 9x9 tower against the back wall with three floors on a ladder, arrow slits, an overhanging parapet
     * on corbels and stepped corner turrets.
     */
    private static void keep(Builder b, int cx, int y, int kz) {
        int top = 17;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int x = cx + dx, z = kz + dz;
                boolean edge = Math.abs(dx) == 4 || Math.abs(dz) == 4;
                boolean corner = Math.abs(dx) == 4 && Math.abs(dz) == 4;
                b.pave(x, y, z, edge ? 1 : Math.abs(dx) + Math.abs(dz) <= 1 ? 2 : 0);
                for (int h = 1; h <= top; h++) {
                    if (corner) b.axis(x, y + h, z, b.p.pillar, Axis.Y);
                    else if (edge) {
                        if (h == 1) b.base(x, y + h, z);
                        else if (h == 6 || h == 12 || h == top) b.trim(x, y + h, z);
                        else b.wall(x, y + h, z);
                    } else if (h == 6 || h == 12) {
                        b.floor(x, y + h, z);
                    } else {
                        b.air(x, y + h, z);
                    }
                }
                b.set(x, y + top + 1, z, b.p.trim);
            }
        }
        // door with a trim frame and a lintel, arrow slits on every floor
        for (int h = 1; h <= 3; h++) b.air(cx, y + h, kz + 4);
        for (int h = 1; h <= 4; h++) {
            b.trim(cx - 1, y + h, kz + 4);
            b.trim(cx + 1, y + h, kz + 4);
        }
        b.set(cx, y + 4, kz + 4, b.p.accent);
        b.stairs(cx, y + 5, kz + 5, NORTH, true);
        for (int fy : new int[]{8, 14}) {
            slit(b, cx, y + fy, kz - 4);
            slit(b, cx - 4, y + fy, kz);
            slit(b, cx + 4, y + fy, kz - 2);
            slit(b, cx, y + fy, kz + 4);
        }
        slit(b, cx - 4, y + 2, kz);
        // ladder up the east wall through all floors to the roof
        for (int h = 1; h <= top + 1; h++) {
            b.air(cx + 3, y + h, kz);
            Generators.ladder(b, cx + 3, y + h, kz, WEST);
        }
        // parapet: corbels, overhanging walk, merlons, stepped corner turrets
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != 5) continue;
                int x = cx + dx, z = kz + dz;
                boolean corner = Math.abs(dx) == 5 && Math.abs(dz) == 5;
                if (!corner) b.stairs(x, y + top, z, Math.abs(dx) == 5 ? (dx > 0 ? WEST : EAST) : (dz > 0 ? NORTH : SOUTH), true);
                b.trim(x, y + top + 1, z);
                int near = Math.min(5 - Math.abs(dx), 5 - Math.abs(dz)) == 0 ? Math.max(5 - Math.abs(dx), 5 - Math.abs(dz)) : 0;
                if (corner) {
                    for (int h = top + 2; h <= top + 4; h++) b.wall(x, y + h, z);
                    b.brazier(x, y + top + 5, z);
                } else if (near <= 1) {
                    b.wall(x, y + top + 2, z);
                    b.wall(x, y + top + 3, z);
                } else if (((dx + dz) & 1) == 0) {
                    b.wall(x, y + top + 2, z);
                }
            }
        }
        for (int sx : new int[]{-2, 2}) b.banner(cx + sx, y + 6, kz + 5, SOUTH);
        for (int sx : new int[]{-2, 2}) b.banner(cx + sx, y + 13, kz + 5, SOUTH);
        // ground floor: hall with the quest lectern, a table and a weapon wall
        b.lectern(cx - 2, y + 1, kz + 2, SOUTH);
        for (int dx = -1; dx <= 1; dx++) b.slab(cx + dx, y + 1, kz - 1, b.p.slab, true);
        b.stairs(cx - 2, y + 1, kz - 1, EAST, false);
        b.stairs(cx + 2, y + 1, kz - 1, WEST, false);
        b.facing(cx - 3, y + 1, kz - 3, BLAST_FURNACE, SOUTH);
        b.facing(cx - 2, y + 1, kz - 3, BARREL, SOUTH);
        b.hangLight(cx, y + 6, kz, 1);
        // middle floor: bunks and a strongbox
        b.facing(cx - 2, y + 7, kz - 3, BARREL, SOUTH);
        b.chest(cx + 1, y + 7, kz - 3, SOUTH);
        b.set(cx - 3, y + 7, kz + 2, BLACK_CARPET);
        b.set(cx - 3, y + 7, kz + 1, BLACK_CARPET);
        b.hangLight(cx, y + 12, kz, 1);
        // top floor: the captain's chest
        b.chest(cx - 2, y + 13, kz - 3, SOUTH);
        b.facing(cx - 3, y + 13, kz - 3, SMITHING_TABLE, SOUTH);
        b.light(cx - 3, y + 13, kz + 3, false);
        b.light(cx - 1, y + top + 2, kz - 1, false);
    }

    /**
     * The forge yard on the east side of the bailey: two hearths (lava in a closed basin, hood, chimney with smoke),
     * blast furnaces, anvils, a grindstone, smithing tables and a quenching cauldron, under a slab shed roof.
     */
    private static void forgeYard(Builder b, int x0, int y, int z0, int x1) {
        int z1 = z0 + 12;
        // shed roof on posts
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                boolean edge = x == x0 || z == z0 || z == z1;
                b.slab(x, y + 6, z, b.p.slab, false);
                if (edge && (x == x0 || x == x1) && ((z - z0) % 4 == 0)) b.pillar(x, y + 1, z, y + 5);
                if (edge && x == x0) b.set(x, y + 6, z, b.p.trim);
            }
        }
        for (int x = x0; x <= x1; x += 3) {
            b.set(x, y + 6, z0, b.p.trim);
            b.set(x, y + 6, z1, b.p.trim);
        }
        int hx = x1 - 2;
        for (int hz : new int[]{z0 + 3, z0 + 9}) {
            hearth(b, hx, y, hz);
            b.facing(hx - 2, y + 1, hz, ANVIL, NORTH);
            b.set(hx - 2, y + 1, hz - 2, grindstone(EAST));
            b.facing(hx + 1, y + 1, hz - 2, BLAST_FURNACE, WEST);
            b.facing(hx + 1, y + 1, hz + 2, BLAST_FURNACE, WEST);
            b.set(hx - 1, y + 1, hz + 2, cauldron(3));
            b.hangLight(hx - 3, y + 6, hz, 2);
        }
        b.facing(x0 + 1, y + 1, z0 + 6, SMITHING_TABLE, EAST);
        b.facing(x0 + 1, y + 1, z0 + 5, CHIPPED_ANVIL, NORTH);
        b.facing(x0 + 1, y + 1, z1 - 1, BLAST_FURNACE, EAST);
        b.chest(x0 + 1, y + 1, z1 - 2, EAST);
        b.set(x0 + 2, y + 1, z1 - 1, IRON_BLOCK);
        b.chain(x0 + 2, y + 4, z0 + 1, y + 5);
        b.chain(x0 + 4, y + 3, z0 + 1, y + 5);
        b.banner(x0 - 1, y + 4, z0 + 4, WEST);
    }

    /** Forge hearth facing west: lava sealed in a basin (solid on all four sides and below), hood and chimney. */
    private static void hearth(Builder b, int hx, int y, int hz) {
        for (int dx = 0; dx <= 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                b.set(hx + dx, y, hz + dz, b.p.base);
                b.set(hx + dx, y + 1, hz + dz, dx == 1 && dz == 0 ? LAVA : b.p.wall);
                if (Math.abs(dz) == 1 && dx != 1) b.axis(hx + dx, y + 2, hz + dz, b.p.pillar, Axis.Y);
                else b.air(hx + dx, y + 2, hz + dz);
                if (dx == 0) b.stairs(hx, y + 3, hz + dz, EAST, true);
                else b.trim(hx + dx, y + 3, hz + dz);
            }
        }
        b.stairs(hx + 1, y + 4, hz, EAST, false);
        for (int h = 4; h <= 11; h++) {
            if (h == 7 || h == 11) b.trim(hx + 2, y + h, hz);
            else b.wall(hx + 2, y + h, hz);
        }
        b.set(hx + 2, y + 12, hz, CAMPFIRE);
    }

    /** Barracks lean-to along the west wall: bunks, a weapon wall with banners, barrels. */
    private static void barracks(Builder b, int x0, int y, int zc) {
        for (int dz = -5; dz <= 5; dz++) {
            int z = zc + dz;
            b.stairs(x0 + 3, y + 4, z, b.p.roofStairs, WEST, false);
            for (int dx = 0; dx <= 2; dx++) b.set(x0 + dx, y + 5, z, b.p.roof);
            if (Math.abs(dz) == 5 || dz == 0) b.pillar(x0 + 3, y + 1, z, y + 3);
            if (Math.abs(dz) == 5) for (int h = 1; h <= 4; h++) b.set(x0 + 2, y + h, z, b.p.fence);
        }
        for (int dz : new int[]{-4, -2, 2, 4}) {
            b.set(x0, y + 1, zc + dz, BLACK_WOOL);
            b.set(x0, y + 2, zc + dz, BLACK_CARPET);
        }
        b.facing(x0 + 1, y + 1, zc - 3, BARREL, EAST);
        b.facing(x0 + 1, y + 1, zc + 3, BARREL, EAST);
        b.set(x0 + 1, y + 1, zc, grindstone(EAST));
        b.banner(x0, y + 3, zc - 1, EAST);
        b.banner(x0, y + 3, zc + 1, EAST);
        b.hangLight(x0 + 2, y + 5, zc - 2, 0);
        b.hangLight(x0 + 2, y + 5, zc + 2, 0);
    }

    // ------------------------------------------------------------------ throne of cinders

    /**
     * The burned throne hall. The hall floor (23 wide, 29 long, flat) is the boss arena; the colonnade stands against
     * the walls, the roof is gone except for charred trusses, and the altar is the seat of the throne on a three-step
     * dais at the back. Ozrahl is a 6-block-tall giant: everything above the seat stays clear to the trusses.
     */
    static void throneOfCinders(Builder b, int cx, int y, int cz, int reach) {
        int hw = 11, hl = Math.max(10, Math.min(14, reach - 3)), height = 12;
        double rad = Math.min(reach - 1, 21.5);
        Material ground = Generators.ground(b, cx, y, cz);
        Generators.level(b, cx, y, cz, rad, height + 8, ground);
        // ruined flagstones around the hall
        int ir = (int) rad;
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                if (dx * dx + dz * dz > rad * rad || (Math.abs(dx) <= hw + 1 && Math.abs(dz) <= hl + 1)) continue;
                if (b.cluster(cx + dx, y, cz + dz, 0.4, 3, 27)) b.floor(cx + dx, y, cz + dz);
            }
        }
        for (int dx = -2; dx <= 2; dx++) for (int dz = hl + 2; dz <= ir; dz++) b.pave(cx + dx, y, cz + dz, Math.abs(dx) == 2 ? 1 : 0);
        // hall floor: border line, cross bands, red runner to the dais
        for (int dx = -hw; dx <= hw; dx++) {
            for (int dz = -hl; dz <= hl; dz++) {
                boolean border = Math.abs(dx) == hw - 1;
                boolean band = (dz + hl) % 5 == 0;
                b.pave(cx + dx, y, cz + dz, border && band ? 2 : border || band ? 1 : 0);
                for (int h = 1; h <= height + 6; h++) b.air(cx + dx, y + h, cz + dz);
                if (Math.abs(dx) <= 1 && dz > -hl + 6) b.set(cx + dx, y + 1, cz + dz, RED_CARPET);
            }
        }
        hallWalls(b, cx, y, cz, hw, hl, height);
        trusses(b, cx, y, cz, hw, hl, height);
        throneDais(b, cx, y, cz - hl);
        // front gate towers with an arch between them, outer wall stubs
        for (int sx : new int[]{-1, 1}) {
            int tx = cx + sx * 5;
            for (int dx = -2; dx <= 1; dx++) {
                for (int dz = 0; dz <= 3; dz++) {
                    int x = tx + dx * sx, z = cz + hl + 1 + dz;
                    boolean edge = dx == -2 || dx == 1 || dz == 0 || dz == 3;
                    int top = 15 - (int) (b.noise(x, y, z, 2.5, 28) * 5);
                    for (int h = 1; h <= top; h++) {
                        if (!edge) b.air(x, y + h, z);
                        else if (h == 1) b.base(x, y + h, z);
                        else if (h == 7) b.trim(x, y + h, z);
                        else b.wall(x, y + h, z);
                    }
                    if (edge) b.set(x, y + top, z, BLACKSTONE);
                }
            }
            b.banner(tx, y + 9, cz + hl + 5, SOUTH);
            b.brazier(tx - sx * 2, y + 1, cz + hl + 5);
        }
        int az = cz + hl + 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int h = 7; h <= 8; h++) b.wall(cx + dx, y + h, az);
            b.trim(cx + dx, y + 9, az);
        }
        archStair(b, cx - 2, y + 6, az, WEST);
        archStair(b, cx + 2, y + 6, az, EAST);
        pane(b, cx - 1, y + 6, az, IRON_BARS, true);
        pane(b, cx + 1, y + 6, az, IRON_BARS, true);
        for (int sx : new int[]{-1, 1}) {
            int x = cx + sx * (hw + 5);
            for (int z = cz - hl + 2; z <= cz + hl - 4; z++) stub(b, x, y, z);
            for (int k = 0; k <= 4; k++) stub(b, cx + sx * (7 + k), y, cz + hl + 4);
        }
        // spawns along the hall and at the gate
        b.spawn(cx - 6, y + 1, cz + 2);
        b.spawn(cx + 6, y + 1, cz + 2);
        b.spawn(cx - 5, y + 1, cz + hl - 4);
        b.spawn(cx + 5, y + 1, cz - 4);
        b.spawn(cx, y + 1, cz + hl + 6);
    }

    /** One column of a ruined outer wall: 0–5 high by noise, charred on top. */
    private static void stub(Builder b, int x, int y, int z) {
        int h = (int) Math.round(b.noise(x, y, z, 3.5, 29) * 7) - 1;
        for (int k = 1; k <= h; k++) {
            if (k == 1) b.base(x, y + k, z);
            else if (k == h) b.set(x, y + k, z, BLACKSTONE);
            else b.wall(x, y + k, z);
        }
    }

    /** Hall walls with clustered collapse, the colonnade against them, tall windows, banners and the front gate. */
    private static void hallWalls(Builder b, int cx, int y, int cz, int hw, int hl, int height) {
        for (int dx = -hw - 1; dx <= hw + 1; dx++) {
            for (int dz = -hl - 1; dz <= hl + 1; dz++) {
                if (Math.abs(dx) != hw + 1 && Math.abs(dz) != hl + 1) continue;
                int x = cx + dx, z = cz + dz;
                b.base(x, y, z);
                double n = b.noise(x, y + 6, z, 5, 21);
                boolean back = dz == -hl - 1;
                int top = n > 0.64 && !back ? Math.max(2, height - (int) ((n - 0.64) * 32)) : height;
                boolean gate = dz == hl + 1 && Math.abs(dx) <= 2;
                boolean corner = Math.abs(dx) == hw + 1 && Math.abs(dz) == hl + 1;
                for (int h = 1; h <= top; h++) {
                    if (gate && h <= 6) continue;
                    if (corner) b.axis(x, y + h, z, b.p.pillar, Axis.Y);
                    else if (h == 1) b.base(x, y + h, z);
                    else if (h == top && top < height) b.set(x, y + h, z, BLACKSTONE);
                    else if (h == height || h == 4) b.trim(x, y + h, z);
                    else b.wall(x, y + h, z);
                }
                boolean side = Math.abs(dx) == hw + 1 && !corner;
                int k = (dz + hl) % 8;
                if (side && k == 2 && top >= height - 1) {
                    for (int h = 6; h <= 9; h++) {
                        if (b.cluster(x, y + h, z, 0.3, 2, 22)) b.air(x, y + h, z);
                        else pane(b, x, y + h, z, IRON_BARS, false);
                    }
                    b.stairs(x, y + 10, z, dx > 0 ? WEST : EAST, true);
                }
                if (side && k == 6 && top >= height - 1) {
                    int bx = x - Integer.signum(dx);
                    b.banner(bx, y + 9, z, Material.RED_WALL_BANNER, dx > 0 ? WEST : EAST);
                    b.banner(bx, y + 7, z, Material.RED_WALL_BANNER, dx > 0 ? WEST : EAST);
                }
                if (top < height - 4 && !back && Math.abs(dx) == hw + 1 && b.chance(0.25)) {
                    Generators.rubble(b, x - Integer.signum(dx), y + 1, z);
                }
            }
        }
        // gate arch and lintel
        archStair(b, cx - 2, y + 6, cz + hl + 1, WEST);
        archStair(b, cx + 2, y + 6, cz + hl + 1, EAST);
        for (int dx = -1; dx <= 1; dx++) b.air(cx + dx, y + 6, cz + hl + 1);
        b.set(cx, y + 7, cz + hl + 1, b.p.accent);
        // colonnade standing against the side walls
        for (int dz = -hl; dz <= hl; dz += 4) {
            for (int sx : new int[]{-1, 1}) {
                int x = cx + sx * hw, z = cz + dz;
                boolean broken = b.cluster(x, y + 5, z, 0.25, 6, 26);
                int top = broken ? b.between(3, 6) : height - 2;
                b.column(x, y + 1, z, y + top);
                if (!broken) b.stairs(x, y + height - 1, z, sx > 0 ? WEST : EAST, true);
            }
        }
    }

    /** Charred roof trusses over every other column pair: tie beam, rafters, king post, ridge stubs, hanging lanterns. */
    private static void trusses(Builder b, int cx, int y, int cz, int hw, int hl, int height) {
        int ty = y + height + 1;
        for (int dz = -hl + 2; dz <= hl; dz += 8) {
            int z = cz + dz;
            for (int dx = -hw - 1; dx <= hw + 1; dx++) {
                int x = cx + dx;
                if (!b.cluster(x, ty, z, 0.2, 3, 23)) b.axis(x, ty, z, POLISHED_BASALT, Axis.X);
                int ry = ty + (hw + 1 - Math.abs(dx)) / 3;
                if (dx != 0 && ry > ty && !b.cluster(x, ry, z, 0.3, 3, 24)) b.set(x, ry, z, BLACKSTONE);
            }
            for (int h = 1; h <= 4; h++) b.axis(cx, ty + h, z, POLISHED_BASALT, Axis.Y);
            for (int sx : new int[]{-6, 6}) {
                if (dz > -hl + 8 && b.type(cx + sx, ty, z) == POLISHED_BASALT) b.hangLight(cx + sx, ty, z, 2);
            }
            for (int k = 1; k <= 2; k++) {
                if (dz + k <= hl) b.axis(cx, ty + 4, z + k, POLISHED_BASALT, Axis.Z);
                b.axis(cx, ty + 4, z - k, POLISHED_BASALT, Axis.Z);
            }
        }
    }

    /**
     * Three-step dais against the back wall; the altar (lodestone) is the seat of the throne, between stair arms and
     * in front of a tall back with a gold crown. Chests beside the throne, soul braziers flanking the steps.
     */
    private static void throneDais(Builder b, int cx, int y, int backZ) {
        int[][] steps = {{7, 6}, {5, 4}, {3, 2}};
        for (int i = 0; i < 3; i++) {
            int half = steps[i][0], depth = steps[i][1], h = y + 1 + i;
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = 0; dz <= depth; dz++) {
                    int x = cx + dx, z = backZ + dz;
                    if (dz == depth) b.stairs(x, h, z, NORTH, false);
                    else if (Math.abs(dx) == half) b.stairs(x, h, z, dx > 0 ? WEST : EAST, false);
                    else b.set(x, h, z, i == 2 ? b.p.floorAccent : b.p.inlay);
                }
            }
        }
        int seatZ = backZ + 1, sy = y + 4;
        b.altar(cx, sy, seatZ);
        for (int sx : new int[]{-1, 1}) {
            BlockData cushion = b.p.slab.createBlockData();
            if (cushion instanceof Slab sl) sl.setType(Slab.Type.BOTTOM);
            b.set(cx + sx, sy, seatZ, cushion);
            b.stairs(cx + sx * 2, sy, seatZ, sx > 0 ? EAST : WEST, false);
            b.set(cx + sx * 2, sy, backZ, b.p.trim);
            b.set(cx + sx, sy, backZ, b.p.wall);
            b.set(cx + sx, sy + 1, backZ, b.p.wall);
            b.stairs(cx + sx, sy + 2, backZ, sx > 0 ? WEST : EAST, false);
        }
        for (int h = 0; h <= 2; h++) b.set(cx, sy + h, backZ, b.p.accent);
        b.set(cx, sy + 3, backZ, GOLD_BLOCK);
        b.lantern(cx, sy + 4, backZ, SOUL_LANTERN, false);
        for (int sx : new int[]{-1, 1}) {
            b.chest(cx + sx * 4, y + 3, backZ, SOUTH);
            b.banner(cx + sx * 5, y + 8, backZ, Material.RED_WALL_BANNER, SOUTH);
            b.banner(cx + sx * 5, y + 6, backZ, Material.RED_WALL_BANNER, SOUTH);
            int bx = cx + sx * 9, bz = backZ + 5;
            b.column(bx, y + 1, bz, y + 3);
            b.brazier(bx, y + 4, bz);
        }
    }

    // ------------------------------------------------------------------ derelict foundry

    /**
     * The derelict foundry: a 25x15 factory hall with a sawtooth roof (stair slopes and glazing), pilasters with
     * copper bulbs, two assembly lines with presses, half-built robots along the back wall, a foreman's office, two
     * smokestacks behind and a gantry crane over the yard in front. Sand drifts bury the west side.
     */
    static void derelictFoundry(Builder b, int cx, int y, int cz, int reach) {
        Material ground = Generators.ground(b, cx, y, cz);
        Material sand = ground == RED_SAND || ground.name().endsWith("TERRACOTTA") ? RED_SAND : SAND;
        Generators.level(b, cx, y, cz, Math.min(reach - 1, 21.5), 16, ground);
        int hx = 12, hz = 7, wallTop = 8;
        // hall floor: bay lines, hazard edging along the assembly lines
        for (int dx = -hx + 1; dx < hx; dx++) {
            for (int dz = -hz + 1; dz < hz; dz++) {
                boolean bay = (dx + hx) % 5 == 0;
                boolean edge = dz == -4 || dz == -2 || dz == 1 || dz == 3;
                b.pave(cx + dx, y, cz + dz, bay ? 1 : edge && dx < 7 && dx > -11 ? 2 : 0);
                for (int h = 1; h <= 13; h++) b.air(cx + dx, y + h, cz + dz);
            }
        }
        // walls with pilasters on the bay lines, copper bulbs, clerestory windows, loading door
        for (int dx = -hx; dx <= hx; dx++) {
            for (int dz = -hz; dz <= hz; dz++) {
                if (Math.abs(dx) != hx && Math.abs(dz) != hz) continue;
                int x = cx + dx, z = cz + dz;
                boolean corner = Math.abs(dx) == hx && Math.abs(dz) == hz;
                boolean pil = corner || (Math.abs(dz) == hz ? (dx + hx) % 5 == 0 : Math.abs(dz) % 4 == 3);
                if (pil) {
                    b.base(x, y + 1, z);
                    b.pillar(x, y + 2, z, y + wallTop);
                    if (Math.abs(dz) == hz || Math.abs(dx) == hx) b.set(x, y + 6, z, bulb());
                } else {
                    b.wallColumn(x, z, y + 1, y + wallTop, true);
                    boolean window = Math.abs(dz) == hz ? Math.abs((dx + hx) % 5 - 2) <= 1 : Math.abs(dz) <= 1;
                    if (window) {
                        for (int h = 4; h <= 6; h++) {
                            if (b.cluster(x, y + h, z, 0.3, 2, 32)) b.air(x, y + h, z);
                            else pane(b, x, y + h, z, GLASS_PANE, Math.abs(dz) == hz);
                        }
                    }
                }
            }
        }
        for (int dx = -6; dx <= -3; dx++) {
            for (int h = 1; h <= 4; h++) b.air(cx + dx, y + h, cz + hz);
            BlockData shutter = IRON_TRAPDOOR.createBlockData();
            if (shutter instanceof TrapDoor t) {
                t.setFacing(SOUTH);
                t.setHalf(org.bukkit.block.data.Bisected.Half.TOP);
            }
            b.set(cx + dx, y + 5, cz + hz, shutter);
            b.set(cx + dx, y, cz + hz, b.p.inlay);
        }
        sawtoothRoof(b, cx, y, cz, hx, hz, wallTop);
        // assembly lines with presses on the bay lines
        for (int lz : new int[]{cz - 3, cz + 2}) {
            for (int x = cx - 10; x <= cx + 5; x++) {
                b.slab(x, y + 1, lz, SMOOTH_STONE_SLAB, true);
                BlockData rail = RAIL.createBlockData();
                if (rail instanceof Rail r) r.setShape(Rail.Shape.EAST_WEST);
                b.set(x, y + 2, lz, rail);
            }
            b.facing(cx - 11, y + 1, lz, CRAFTER, EAST);
            b.facing(cx - 11, y + 2, lz, DROPPER, EAST);
            b.facing(cx + 6, y + 1, lz, BLAST_FURNACE, WEST);
            b.facing(cx + 6, y + 2, lz, HOPPER, DOWN);
            for (int px : new int[]{cx - 7, cx - 2, cx + 3}) {
                b.axis(px, y + 1, lz - 1, POLISHED_BASALT, Axis.Y);
                b.axis(px, y + 1, lz + 1, POLISHED_BASALT, Axis.Y);
                for (int h = 2; h <= 4; h++) {
                    b.axis(px, y + h, lz - 1, POLISHED_BASALT, Axis.Y);
                    b.axis(px, y + h, lz + 1, POLISHED_BASALT, Axis.Y);
                }
                for (int dz = -1; dz <= 1; dz++) b.axis(px, y + 5, lz + dz, b.p.trim, Axis.Z);
                b.facing(px, y + 4, lz, PISTON, DOWN);
                b.lantern(px + 2, y + 5, lz, b.p.light, true);
                b.chain(px + 2, y + 6, lz, y + wallTop + 2);
            }
        }
        // half-built robots along the back wall, the pipe above them
        int rz = cz - 6;
        int[] robots = {cx - 9, cx - 4, cx + 1};
        for (int i = 0; i < robots.length; i++) robot(b, robots[i], y, rz, i);
        for (int x = cx - 11; x <= cx + 6; x++) b.facing(x, y + 7, rz, WAXED_LIGHTNING_ROD, EAST);
        // foreman's office in the east end
        office(b, cx + 7, y, cz + 1, cx + hx - 1, cz + hz - 1);
        // stock by the loading door
        for (int[] s : new int[][]{{-10, 4}, {-10, 5}, {-9, 5}, {-10, 6}, {-9, 6}, {-8, 6}}) {
            b.facing(cx + s[0], y + 1, cz + s[1], BARREL, UP);
            if ((s[0] + s[1]) % 2 == 0) b.facing(cx + s[0], y + 2, cz + s[1], BARREL, UP);
        }
        for (int[] s : new int[][]{{-2, 5}, {-1, 5}}) b.set(cx + s[0], y + 1, cz + s[1], IRON_BLOCK);
        // sand drifting in along the west wall
        for (int dx = -hx + 1; dx <= -hx + 3; dx++) {
            for (int dz = -hz + 1; dz < hz; dz++) {
                int x = cx + dx, z = cz + dz;
                if (dz == -3 || dz == 2) continue;
                if (b.cluster(x, y + 1, z, dx == -hx + 1 ? 0.55 : 0.25, 2.5, 33)) b.set(x, y + 1, z, sand);
            }
        }
        smokestack(b, cx - 8, y, cz - hz - 4, 27);
        smokestack(b, cx + 6, y, cz - hz - 4, 23);
        for (int z = cz - hz - 2; z < cz - hz; z++) {
            b.facing(cx - 8, y + 6, z, WAXED_LIGHTNING_ROD, SOUTH);
            b.facing(cx + 6, y + 6, z, WAXED_LIGHTNING_ROD, SOUTH);
        }
        crane(b, cx, y, cz + hz + 2);
        // drifts against the outside of the west wall and the back corner
        for (int dx = -hx - 4; dx < -hx; dx++) {
            for (int dz = -hz - 3; dz <= hz + 2; dz++) {
                int x = cx + dx, z = cz + dz;
                int dist = -hx - dx;
                double n = b.noise(x, y, z, 4, 34);
                int h = (int) Math.round((5.5 - dist * 1.3) * (0.45 + n * 0.9));
                for (int k = 1; k <= Math.min(h, wallTop - 1); k++) if (b.type(x, y + k, z).isAir()) b.set(x, y + k, z, sand);
            }
        }
        for (int dx = -hx; dx <= -hx + 6; dx++) {
            for (int dz = -hz - 3; dz < -hz; dz++) {
                int x = cx + dx, z = cz + dz;
                int dist = -hz - dz;
                int h = (int) Math.round((3.5 - dist * 1.1) * (0.4 + b.noise(x, y, z, 4, 35)) - (dx + hx) * 0.4);
                for (int k = 1; k <= h; k++) if (b.type(x, y + k, z).isAir()) b.set(x, y + k, z, sand);
            }
        }
        b.spawn(cx - 6, y + 1, cz);
        b.spawn(cx, y + 1, cz);
        b.spawn(cx + 4, y + 1, cz - 5);
        b.spawn(cx + 9, y + 1, cz + 3);
        b.spawn(cx, y + 1, cz + hz + 5);
        b.spawn(cx - 6, y + 1, cz + hz + 7);
    }

    private static BlockData bulb() {
        BlockData d = WAXED_EXPOSED_COPPER_BULB.createBlockData();
        if (d instanceof Lightable l) l.setLit(true);
        return d;
    }

    /** Sawtooth roof: per 5-block bay four rising stair rows and a vertical glazing strip, gable walls at the ends. */
    private static void sawtoothRoof(Builder b, int cx, int y, int cz, int hx, int hz, int wallTop) {
        for (int dx = -hx; dx <= hx; dx++) {
            int i = (dx + hx) % 5, x = cx + dx;
            boolean glazing = i == 4;
            int top = y + wallTop + 1 + (glazing ? 3 : i);
            for (int dz = -hz; dz <= hz; dz++) {
                int z = cz + dz;
                boolean gable = Math.abs(dz) == hz;
                if (gable) {
                    for (int h = y + wallTop + 1; h < top; h++) b.wall(x, h, z);
                    if (glazing) b.wall(x, top, z);
                }
                if (glazing) {
                    if (!gable) {
                        for (int h = y + wallTop + 1; h <= top; h++) {
                            if (b.cluster(x, h, z, 0.28, 2, 36)) b.air(x, h, z);
                            else b.set(x, h, z, GLASS);
                        }
                    }
                    b.slab(x, top + 1, z, b.p.roofSlab, false);
                    if (!gable && dx < hx) b.axis(x, y + wallTop, z, POLISHED_BASALT, Axis.Z);
                } else if (!b.cluster(x, top, z, 0.1, 3, 31) || gable) {
                    b.stairs(x, top, z, b.p.roofStairs, EAST, false);
                }
            }
            if (glazing && dx < hx) {
                for (int dz : new int[]{-hz + 3, 0}) b.hangLight(x, y + wallTop, cz + dz, 1);
            }
        }
    }

    /** One robot on its assembly stand; {@code stage} 0 = complete, 1 = no head (on the hoist), 2 = one arm only. */
    private static void robot(Builder b, int x, int y, int z, int stage) {
        b.set(x - 1, y + 1, z, IRON_BARS);
        b.set(x + 1, y + 1, z, IRON_BARS);
        b.set(x, y + 1, z, POLISHED_BASALT);
        for (int dx = -1; dx <= 1; dx++) {
            b.set(x + dx, y + 2, z, IRON_BLOCK);
            b.set(x + dx, y + 3, z, dx == 0 ? WAXED_EXPOSED_COPPER : IRON_BLOCK);
        }
        if (stage != 2) pane(b, x - 2, y + 3, z, IRON_BARS, false);
        pane(b, x + 2, y + 3, z, IRON_BARS, false);
        if (stage != 1) b.facing(x, y + 4, z, OBSERVER, SOUTH);
        else b.chain(x, y + 5, z, y + 6);
        b.set(x, y, z + 1, b.p.floorAccent);
    }

    /** Foreman's office: low walls with windows, a desk, filing barrels, the strongbox, a copper lantern. */
    private static void office(Builder b, int x0, int y, int z0, int x1, int z1) {
        for (int z = z0; z <= z1; z++) {
            for (int h = 1; h <= 4; h++) {
                if (z == z0 + 3 && h <= 2) b.air(x0, y + h, z);
                else if (h == 1 || h == 4) b.trim(x0, y + h, z);
                else if (z != z0 + 3) pane(b, x0, y + h, z, GLASS_PANE, false);
                else b.wall(x0, y + h, z);
            }
        }
        for (int x = x0; x <= x1; x++) {
            for (int h = 1; h <= 4; h++) {
                if (h == 1 || h == 4) b.trim(x, y + h, z0);
                else pane(b, x, y + h, z0, GLASS_PANE, true);
            }
        }
        for (int x = x0 + 1; x <= x1; x++) for (int z = z0 + 1; z <= z1; z++) b.slab(x, y + 4, z, b.p.slab, false);
        b.slab(x1 - 1, y + 1, z0 + 2, b.p.slab, true);
        b.slab(x1 - 1, y + 1, z0 + 3, b.p.slab, true);
        b.lantern(x1 - 1, y + 2, z0 + 2, b.p.light, false);
        b.facing(x1 - 2, y + 1, z0 + 3, POLISHED_DEEPSLATE_STAIRS, WEST);
        b.chest(x1, y + 1, z1, WEST);
        b.facing(x1, y + 1, z1 - 1, BARREL, WEST);
        b.facing(x1, y + 2, z1 - 1, BARREL, WEST);
        b.facing(x1 - 1, y + 1, z1, CHISELED_BOOKSHELF, NORTH);
    }

    /** Brick smokestack on a deepslate plinth with copper bands, a cap, and a campfire smoking inside the top. */
    private static void smokestack(Builder b, int sx, int y, int sz, int height) {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            b.base(sx + dx, y + 1, sz + dz);
            b.trim(sx + dx, y + 2, sz + dz);
        }
        for (int h = 3; h <= height; h++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = sx + dx, z = sz + dz;
                    if (dx == 0 && dz == 0) {
                        if (h < height - 1) b.set(x, y + h, z, BRICKS);
                        else if (h == height - 1) b.set(x, y + h, z, CAMPFIRE);
                        else b.air(x, y + h, z);
                    } else if (h % 8 == 0 || h == height) {
                        b.trim(x, y + h, z);
                    } else {
                        b.set(x, y + h, z, BRICKS);
                    }
                }
            }
        }
    }

    /** Gantry crane over the yard: rusted legs and girders, a trolley beam, a chain and hook over a rail spur. */
    private static void crane(Builder b, int cx, int y, int z0) {
        int z1 = z0 + 6, top = y + 11;
        for (int sx : new int[]{-8, 8}) {
            for (int z : new int[]{z0, z1}) {
                b.base(cx + sx, y + 1, z);
                for (int h = y + 2; h < top; h++) b.set(cx + sx, h, z, b.p.trim);
            }
            for (int z = z0; z <= z1; z++) b.set(cx + sx, top, z, b.p.trim);
            for (int h = y + 3; h < top; h += 3) for (int z = z0 + 1; z < z1; z++) pane(b, cx + sx, h, z, IRON_BARS, false);
        }
        for (int x = cx - 8; x <= cx + 8; x++) {
            b.set(x, top, z0, b.p.trim);
            b.set(x, top, z1, b.p.trim);
        }
        int tx = cx + 2;
        for (int z = z0 + 1; z < z1; z++) b.set(tx, top, z, IRON_BLOCK);
        int hz = z0 + 3;
        b.chain(tx, y + 6, hz, top - 1);
        b.set(tx, y + 5, hz, IRON_BLOCK);
        b.facing(tx, y + 4, hz, WAXED_LIGHTNING_ROD, DOWN);
        // rail spur from the loading door, scrap and crates under the crane
        for (int z = z0 - 1; z <= z1 + 2; z++) {
            BlockData rail = RAIL.createBlockData();
            if (rail instanceof Rail r) r.setShape(Rail.Shape.NORTH_SOUTH);
            b.set(cx - 5, y, z, b.p.floor);
            b.set(cx - 5, y + 1, z, rail);
        }
        for (int dx = 4; dx <= 6; dx++) {
            for (int dz = 2; dz <= 4; dz++) {
                int x = cx + dx, z = z0 + dz;
                double n = b.noise(x, y, z, 1.6, 37);
                if (n > 0.35) b.set(x, y + 1, z, n > 0.7 ? WAXED_EXPOSED_CUT_COPPER : n > 0.5 ? COBBLED_DEEPSLATE : IRON_BLOCK);
                if (n > 0.62) b.set(x, y + 2, z, IRON_BARS);
            }
        }
        b.chest(cx - 1, y + 1, z1, NORTH);
        b.facing(cx, y + 1, z1, BARREL, UP);
        b.facing(cx - 2, y + 1, z1, BARREL, UP);
        b.facing(cx - 1, y + 2, z1, BARREL, UP);
        b.light(cx - 8, top + 1, z0, false);
        b.light(cx + 8, top + 1, z1, false);
    }
}
