package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;

/**
 * The procedural generators. Each draws around (cx, y, cz) where y is the floor level, stays within {@code reach}
 * blocks of the center, and records chests, spawn points, lecterns and the altar through the {@link Builder}.
 */
final class Generators {

    private Generators() {}

    interface Gen {
        void build(Builder b, int cx, int y, int cz, int reach);
    }

    /** The generator for one structure: a dedicated layout for the named structures, else the generic one. */
    static Gen of(StructureDef def) {
        Gen special = switch (def.id == null ? "" : def.id) {
            case "overgrown_ruin" -> ExpeditionSites::chapel;
            case "sandsworn_crypt" -> ExpeditionSites::crypt;
            case "mirefen_shrine" -> ExpeditionSites::shrine;
            case "arcanist_tower" -> ExpeditionSites::tower;
            case "buried_data_vault" -> ExpeditionSites::archive;
            case "wayfarers_rest" -> ExpeditionSites::rest;
            case "stormglass_observatory" -> ExpeditionSites::observatory;
            case "chorus_waystation" -> ExpeditionSites::waystation;
            case "bandit_camp" -> Camps::banditCamp;
            case "silkhollow_den" -> Arenas::silkhollowDen;
            case "glacial_seat" -> Arenas::glacialSeat;
            case "geode_sanctum" -> Arenas::geodeSanctum;
            case "hushed_amphitheater" -> Halls::hushedAmphitheater;
            case "kharzuls_crucible" -> Halls::crucible;
            case "leviathans_maw" -> Arenas::leviathansMaw;
            case "silent_assembly" -> Halls::silentAssembly;
            case "eye_of_the_tempest" -> Skies::eyeOfTheTempest;
            case "starfall_sanctum" -> Skies::starfallSanctum;
            case "orbital_relay_station" -> Skies::orbitalRelay;
            case "voidspire" -> Skies::voidspire;
            case "serpents_spire" -> Skies::serpentsSpire;
            case "ashen_keep" -> Citadels::ashenKeep;
            case "throne_of_cinders" -> Citadels::throneOfCinders;
            case "derelict_foundry" -> Citadels::derelictFoundry;
            case "resonant_grotto" -> Generators::grotto;
            // new structures (2026-11-03), one hand-laid generator each
            case "driftstone_isles" -> SkyIsles::driftstoneIsles;
            case "saltfang_hold" -> PirateFort::saltfangHold;
            case "sunmarket_bazaar" -> Bazaar::sunmarket;
            case "drowned_athenaeum" -> SunkenLibrary::drownedAthenaeum;
            case "gutterfang_warren" -> GoblinWarren::gutterfangWarren;
            case "gearwrights_clockworks" -> Clocktower::gearwrightsClockworks;
            case "ironvale_halt" -> RailHalt::ironvaleHalt;
            case "toppled_spire" -> WizardRuin::toppledSpire;
            case "mooncap_hollow" -> BogcapGrove::mooncapHollow;
            case "cinderwick_lanternworks" -> Lanternworks::cinderwickLanternworks;
            case "soulglass_hospice" -> NetherSites::hospice;
            case "basalt_loom" -> NetherSites::loom;
            case "court_of_banked_flame" -> NetherSites::court;
            case "horizon_bastion" -> EndCourts::bastion;
            case "starless_orrery" -> EndCourts::orrery;
            case "chorus_court" -> EndCourts::chorus;
            case "hollow_oak_court" -> ReserveCourts::oak;
            case "chainbound_tribunal" -> ReserveCourts::tribunal;
            case "unblinking_cloister" -> ReserveCourts::cloister;
            case "drowned_belfry" -> ReserveCourts::belfry;
            default -> null;
        };
        return special != null ? special : of(def.generator);
    }

    static Gen of(String id) {
        return switch (id == null ? "" : id) {
            case "crypt" -> Generators::crypt;
            case "tower" -> Generators::tower;
            case "shrine" -> Generators::shrine;
            case "camp" -> Generators::camp;
            case "sunken_ruin" -> Generators::sunkenRuin;
            case "arena" -> Generators::arena;
            case "citadel" -> Generators::citadel;
            case "spire" -> Generators::spire;
            case "vault" -> Generators::vault;
            case "sky_temple" -> Generators::skyTemple;
            default -> Generators::ruin;
        };
    }

    // ------------------------------------------------------------------ helpers

    static void ladder(Builder b, int x, int y, int z, BlockFace facing) {
        BlockData d = Material.LADDER.createBlockData();
        if (d instanceof Directional dir) dir.setFacing(facing);
        b.set(x, y, z, d);
    }

    static void log(Builder b, int x, int y, int z, Material m, Axis axis) {
        BlockData d = m.createBlockData();
        if (d instanceof Orientable o) o.setAxis(axis);
        b.set(x, y, z, d);
    }

    /** Ground block of the surroundings, so outdoor floors blend into the terrain. */
    static Material ground(Builder b, int x, int y, int z) {
        Material m = b.type(x, y, z);
        return Builder.solidGround(m) ? m : b.p.foundation;
    }

    /** Levels a disk: solid under it, cleared above it. {@code top} = block for the surface (null = palette floor). */
    static void level(Builder b, int cx, int y, int cz, double rad, int clear, Material top) {
        int ir = (int) Math.ceil(rad);
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                if (dx * dx + dz * dz > rad * rad) continue;
                b.foundation(cx + dx, y, cz + dz);
                if (top != null) b.set(cx + dx, y, cz + dz, top);
                b.clearAbove(cx + dx, y + 1, cz + dz, clear);
            }
        }
    }

    /** A fallen block: slab, tipped stair or a broken wall block. */
    static void rubble(Builder b, int x, int y, int z) {
        switch (b.r.nextInt(3)) {
            case 0 -> b.slab(x, y, z, false);
            case 1 -> b.stairs(x, y, z, Builder.CARDINAL[b.r.nextInt(4)], false);
            default -> b.wall(x, y, z);
        }
    }

    /** A vertical ladder shaft from {@code fromY} up to the surface, topped with a small ruined marker. */
    static void shaft(Builder b, int x, int fromY, int z) {
        int top = Sites.topGround(b.c, x, z);
        if (top <= fromY + 2 || top >= b.c.maxY() - 4) return;
        for (int y = fromY; y <= top + 1; y++) {
            b.air(x, y, z);
            ladder(b, x, y, z, BlockFace.SOUTH);
            b.wall(x, y, z - 1);
            if (y > fromY + 5) {
                b.wall(x + 1, y, z);
                b.wall(x - 1, y, z);
                b.wall(x, y, z + 1);
            }
        }
        // marker: broken ring of wall pieces and a lantern post
        for (BlockFace f : Builder.CARDINAL) {
            int mx = x + f.getModX() * 2, mz = z + f.getModZ() * 2;
            if (b.chance(0.75)) b.set(mx, top + 1, mz, b.p.fence);
        }
        b.set(x + 1, top + 1, z + 1, b.p.pillar);
        b.light(x + 1, top + 2, z + 1, false);
        b.air(x, top + 1, z);
        b.air(x, top + 2, z);
    }

    // ------------------------------------------------------------------ ruin

    /**
     * A ruined chapel (nave, inlaid aisle, pews, apse altar) or, for the jungle variant, a temple court: a taller
     * crenellated wall with a carved gate, guardian statues and a stepped shrine at the back.
     */
    static void ruin(Builder b, int cx, int y, int cz, int reach) {
        boolean temple = "vinewrapped_ruin".equals(b.def.id);
        int hw = Math.min(reach - 2, temple ? 6 : b.between(4, 5)), hl = Math.min(reach - 2, temple ? 8 : b.between(6, 8));
        double phase = b.r.nextDouble() * 6;
        for (int x = cx - hw; x <= cx + hw; x++) {
            for (int z = cz - hl; z <= cz + hl; z++) {
                b.foundation(x, y, z);
                int ax = Math.abs(x - cx);
                boolean aisle = ax <= (temple ? 1 : 0) && z > cz - hl + 1;
                boolean border = x == cx - hw + 1 || x == cx + hw - 1 || z == cz - hl + 1 || z == cz + hl - 1;
                b.pave(x, y, z, aisle ? (temple && ax == 0 ? 2 : 1) : border ? 1 : 0);
                b.clearAbove(x, y + 1, z, 11);
            }
        }
        // perimeter walls: broken in a smooth wave, base course, trim on intact stretches, framed windows
        for (int x = cx - hw; x <= cx + hw; x++) {
            for (int z = cz - hl; z <= cz + hl; z++) {
                boolean edge = x == cx - hw || x == cx + hw || z == cz - hl || z == cz + hl;
                if (!edge) continue;
                boolean gate = z == cz + hl && Math.abs(x - cx) <= 1;
                boolean corner = (x == cx - hw || x == cx + hw) && (z == cz - hl || z == cz + hl);
                double t = (x - cx) * 0.6 + (z - cz) * 0.45;
                int h = (temple ? 3 : 1) + (int) Math.round(2.5 + 2.5 * Math.sin(t + phase)) + (z == cz - hl ? 2 : 0);
                if (corner) {
                    b.column(x, y + 1, z, y + Math.max(h, temple ? 7 : 5));
                    continue;
                }
                if (gate) {
                    if (temple) for (int yy = 5; yy <= Math.max(5, h); yy++) b.trim(x, y + yy, z);
                    continue;
                }
                for (int yy = 1; yy <= h; yy++) {
                    boolean window = !temple && yy == 3 && h >= 4 && ((x + z) & 3) == 0 && z != cz - hl;
                    if (yy == 1) b.base(x, y + yy, z);
                    else if (window) b.set(x, y + yy, z, b.p.window);
                    else if (yy == h && h >= 4) b.trim(x, y + yy, z);
                    else b.wall(x, y + yy, z);
                }
                if (temple && h >= 4 && ((x + z) & 1) == 0) b.wall(x, y + h + 1, z);
                else if (!temple && h > 1 && h < 4 && b.cluster(x, y + h, z, 0.35, 2, 7)) b.slab(x, y + h + 1, z, false);
            }
        }
        if (temple) templeCourt(b, cx, y, cz, hw, hl);
        else chapel(b, cx, y, cz, hw, hl);
        // rubble and plants in clusters along the walls
        for (int x = cx - hw + 1; x < cx + hw; x++) {
            for (int z = cz - hl + 1; z < cz + hl; z++) {
                if (!b.type(x, y + 1, z).isAir() || Math.abs(x - cx) <= 1) continue;
                boolean nearWall = x == cx - hw + 1 || x == cx + hw - 1 || z == cz - hl + 1 || z == cz + hl - 1;
                if (nearWall && b.cluster(x, y, z, 0.25, 2.5, 8)) rubble(b, x, y + 1, z);
                else if (b.cluster(x, y, z, 0.18, 2, 9)) b.decor(x, y + 1, z);
            }
        }
        b.spawn(cx, y + 1, cz);
        b.spawn(cx - 2, y + 1, cz + hl - 2);
        b.spawn(cx + 2, y + 1, cz - 2);
    }

    private static void chapel(Builder b, int cx, int y, int cz, int hw, int hl) {
        // colonnade, some columns still carrying a slab
        for (int z = cz - hl + 2; z <= cz + hl - 3; z += 3) {
            for (int sx : new int[]{cx - hw + 2, cx + hw - 2}) {
                int h = 2 + (int) Math.round(2.5 + 2.5 * Math.sin(z * 0.9 + sx));
                b.column(sx, y + 1, z, y + h);
                if (h >= 4) b.slab(sx, y + h + 1, z, false);
            }
        }
        // pews either side of the aisle
        for (int z = cz - hl + 5; z <= cz + hl - 3; z += 2) {
            for (int px : new int[]{cx - 2, cx - 1, cx + 1, cx + 2}) {
                if (!b.cluster(px, y, z, 0.2, 2, 10)) b.stairs(px, y + 1, z, BlockFace.SOUTH, false);
            }
        }
        // apse altar, candles, banners on the back wall, the chest and lectern
        int az = cz - hl + 2;
        b.set(cx, y + 1, az, b.p.accent);
        b.stairs(cx - 1, y + 1, az, BlockFace.EAST, false);
        b.stairs(cx + 1, y + 1, az, BlockFace.WEST, false);
        b.set(cx, y + 2, az, Material.CANDLE);
        for (int sx : new int[]{-2, 2}) {
            if (b.type(cx + sx, y + 4, cz - hl).isSolid()) b.banner(cx + sx, y + 4, cz - hl + 1, BlockFace.SOUTH);
            b.set(cx + sx, y + 1, az - 1, b.p.fence);
            b.light(cx + sx, y + 2, az - 1, false);
        }
        b.chest(cx + hw - 1, y + 1, cz - hl + 1, BlockFace.SOUTH);
        b.lectern(cx, y + 1, az + 2, BlockFace.SOUTH);
    }

    private static void templeCourt(Builder b, int cx, int y, int cz, int hw, int hl) {
        // carved gate: accent keystone and stair corbels under the lintel
        int gz = cz + hl;
        b.set(cx, y + 5, gz, b.p.accent);
        b.stairs(cx - 1, y + 4, gz, BlockFace.EAST, true);
        b.stairs(cx + 1, y + 4, gz, BlockFace.WEST, true);
        // guardian statues outside the gate
        for (int sx : new int[]{-3, 3}) {
            b.base(cx + sx, y + 1, gz + 1);
            b.pillar(cx + sx, y + 2, gz + 1, y + 3);
            b.set(cx + sx, y + 4, gz + 1, b.p.accent);
            b.stairs(cx + sx, y + 5, gz + 1, BlockFace.NORTH, false);
        }
        // stepped shrine at the back, stairs up the front, the chest on top under a lantern arch
        int sz = cz - hl + 4;
        for (int tier = 0; tier < 3; tier++) {
            int s = 3 - tier;
            for (int dx = -s; dx <= s; dx++) {
                for (int dz = -s; dz <= s; dz++) {
                    boolean rim = Math.abs(dx) == s || Math.abs(dz) == s;
                    if (dz == s && Math.abs(dx) <= 1) b.stairs(cx + dx, y + 1 + tier, sz + dz, BlockFace.NORTH, false);
                    else if (rim) b.trim(cx + dx, y + 1 + tier, sz + dz);
                    else b.wall(cx + dx, y + 1 + tier, sz + dz);
                }
            }
        }
        b.chest(cx, y + 4, sz - 1, BlockFace.SOUTH);
        for (int sx : new int[]{-1, 1}) {
            b.pillar(cx + sx, y + 4, sz - 1, y + 5);
            b.set(cx + sx, y + 4, sz, b.p.fence);
        }
        b.trim(cx - 1, y + 6, sz - 1);
        b.set(cx, y + 6, sz - 1, b.p.accent);
        b.trim(cx + 1, y + 6, sz - 1);
        b.light(cx, y + 5, sz - 1, true);
        // fallen columns in the court
        for (int k = 0; k < 2; k++) {
            int fz = cz + 1 + k * 3, fx = k == 0 ? cx - hw + 2 : cx + 1;
            for (int i = 0; i < 3; i++) b.axis(fx + i, y + 1, fz, b.p.pillar, Axis.X);
        }
        b.lectern(cx + 3, y + 1, cz + hl - 2, BlockFace.SOUTH);
        for (int sx : new int[]{-hw + 1, hw - 1}) {
            b.set(cx + sx, y + 1, cz, b.p.fence);
            b.light(cx + sx, y + 2, cz, false);
        }
    }

    // ------------------------------------------------------------------ crypt

    static void crypt(Builder b, int cx, int y, int cz, int reach) {
        // central hall: columns, an inlaid cross with a ring around the sarcophagus, lanterns on chains
        b.room(cx - 4, y, cz - 4, cx + 4, y + 6, cz + 4, 0, true);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                int role = dx == 0 || dz == 0 ? 1 : 0;
                if (d > 1.6 && d < 2.6) role = 2;
                b.pave(cx + dx, y, cz + dz, role);
            }
        }
        for (int sx : new int[]{-2, 2}) for (int sz : new int[]{-2, 2}) b.column(cx + sx, y + 1, cz + sz, y + 5);
        for (int sx : new int[]{-2, 2}) for (int sz = -1; sz <= 1; sz++) b.trim(cx + sx, y + 5, cz + sz);
        // sarcophagus: accent body, slab lid, stair foot, candles
        b.set(cx, y + 1, cz - 1, b.p.accent);
        b.set(cx, y + 1, cz, b.p.accent);
        b.stairs(cx, y + 1, cz - 2, BlockFace.SOUTH, false);
        b.slab(cx, y + 2, cz - 1, false);
        b.slab(cx, y + 2, cz, false);
        b.set(cx - 1, y + 1, cz - 2, Material.CANDLE);
        b.set(cx + 1, y + 1, cz - 2, Material.CANDLE);
        b.lectern(cx, y + 1, cz + 2, BlockFace.SOUTH);
        b.hangLight(cx, y + 6, cz + 3, 1);
        b.hangLight(cx, y + 6, cz - 3, 1);
        b.banner(cx - 3, y + 4, cz - 3, BlockFace.SOUTH);
        b.banner(cx + 3, y + 4, cz - 3, BlockFace.SOUTH);
        b.spawn(cx + 2, y + 1, cz);
        b.spawn(cx - 2, y + 1, cz);
        // corridors to side rooms, ribbed every third step
        int corridor = Math.max(2, Math.min(5, reach - 12));
        int rooms = 0;
        BlockFace[] dirs = Builder.CARDINAL.clone();
        for (int i = dirs.length - 1; i > 0; i--) {
            int j = b.r.nextInt(i + 1);
            BlockFace t = dirs[i]; dirs[i] = dirs[j]; dirs[j] = t;
        }
        for (BlockFace d : dirs) {
            if (rooms >= 3 && b.chance(0.6)) break;
            rooms++;
            int dx = d.getModX(), dz = d.getModZ();
            int px = -dz, pz = dx; // perpendicular
            for (int s = 4; s <= 4 + corridor; s++) {
                boolean rib = (s - 4) % 3 == 1;
                for (int w = -2; w <= 2; w++) {
                    int x = cx + dx * s + px * w, z = cz + dz * s + pz * w;
                    if (Math.abs(w) == 2) b.base(x, y, z);
                    else b.pave(x, y, z, w == 0 ? 1 : 0);
                    for (int yy = 1; yy <= 3; yy++) {
                        if (Math.abs(w) == 2) {
                            if (rib) b.set(x, y + yy, z, b.p.pillar);
                            else b.wall(x, y + yy, z);
                        } else b.air(x, y + yy, z);
                    }
                    if (rib) b.trim(x, y + 4, z);
                    else b.roof(x, y + 4, z);
                }
                if (rib) {
                    b.stairs(cx + dx * s + px, y + 3, cz + dz * s + pz, faceOf(-px, -pz), true);
                    b.stairs(cx + dx * s - px, y + 3, cz + dz * s - pz, faceOf(px, pz), true);
                }
                if (s == 4 + corridor / 2) {
                    if (!rib) b.light(cx + dx * s, y + 3, cz + dz * s, true);
                    if (b.chance(0.6)) b.set(cx + dx * s + px, y + 1, cz + dz * s + pz, Material.COBWEB);
                }
            }
            int rx = cx + dx * (8 + corridor), rz = cz + dz * (8 + corridor);
            b.room(rx - 3, y, rz - 3, rx + 3, y + 5, rz + 3, 0.0, true);
            for (int ex = -2; ex <= 2; ex++)
                for (int ez = -2; ez <= 2; ez++)
                    if (Math.abs(ex) == 2 || Math.abs(ez) == 2) b.inlay(rx + ex, y, rz + ez);
            // doorway into the room
            for (int w = -1; w <= 1; w++)
                for (int yy = 1; yy <= 3; yy++) b.air(cx + dx * (5 + corridor) + px * w, y + yy, cz + dz * (5 + corridor) + pz * w);
            // burial niches along the side walls
            for (int k = -2; k <= 2; k += 2) {
                for (int side : new int[]{-3, 3}) {
                    int nx = rx + px * side + dx * k, nz = rz + pz * side + dz * k;
                    b.slab(nx, y + 2, nz, true);
                    b.set(nx, y + 1, nz, b.cluster(nx, y, nz, 0.45, 2, 11) ? Material.BONE_BLOCK : Material.SKELETON_SKULL);
                }
            }
            b.chest(rx + dx * 2, y + 1, rz + dz * 2, d.getOppositeFace());
            b.banner(rx + dx * 2 + px, y + 3, rz + dz * 2 + pz, d.getOppositeFace());
            for (int[] corner : new int[][]{{-2, -2}, {2, 2}, {-2, 2}}) {
                int fx = rx + corner[0], fz = rz + corner[1];
                if (b.type(fx, y + 1, fz).isAir())
                    b.furniture(fx, y + 1, fz, Material.DECORATED_POT, Material.DECORATED_POT, Material.CANDLE);
            }
            b.spawn(rx, y + 1, rz);
            b.hangLight(rx, y + 5, rz, 1);
            for (int k = 0; k < 4; k++) {
                int ox = rx + b.between(-2, 2), oz = rz + b.between(-2, 2);
                if (b.type(ox, y + 1, oz).isAir() && b.cluster(ox, y, oz, 0.5, 2, 12)) b.decor(ox, y + 1, oz);
            }
        }
        shaft(b, cx - 3, y + 1, cz - 3);
    }

    private static BlockFace faceOf(int dx, int dz) {
        if (dx > 0) return BlockFace.EAST;
        if (dx < 0) return BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    // ------------------------------------------------------------------ tower

    /**
     * A round tower with a base course, string courses at every floor and framed windows. The arcanist's tower ends in
     * a study under a conical slate roof with a finial; the watchtower in a corbelled, crenellated signal platform.
     */
    static void tower(Builder b, int cx, int y, int cz, int reach) {
        boolean study = "arcanist_tower".equals(b.def.id);
        int rad = Math.min(reach - 2, b.between(3, 5));
        int floors = b.between(3, 4), story = 6, height = floors * story;
        int top = study ? height + 4 : height;
        level(b, cx, y, cz, rad + 2.5, top + 10, null);
        for (int dx = -rad - 2; dx <= rad + 2; dx++) {
            for (int dz = -rad - 2; dz <= rad + 2; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 0.5 && d <= rad + 2.5) b.pave(cx + dx, y, cz + dz, d > rad + 1.5 ? 1 : 0);
            }
        }
        for (int h = 1; h <= top; h++) {
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > rad + 0.5) continue;
                    int x = cx + dx, z = cz + dz;
                    if (d > rad - 0.5) {
                        boolean window = (h % story == 3 || (study && h == height + 2)) && (dx == 0 || dz == 0);
                        boolean door = h <= 2 && dx == 0 && dz == rad;
                        if (door) b.air(x, y + h, z);
                        else if (window) b.set(x, y + h, z, b.p.window);
                        else if (h == 1) b.base(x, y + h, z);
                        else if (h % story == 0) b.trim(x, y + h, z);
                        else b.wall(x, y + h, z);
                    } else if (h % story == 0 && h <= height) {
                        if (!(dx == rad - 1 && dz == 0)) b.floor(x, y + h, z);
                        else b.air(x, y + h, z);
                    } else {
                        b.air(x, y + h, z);
                    }
                }
            }
        }
        // door frame, banners, lanterns
        b.trim(cx, y + 3, cz + rad);
        b.banner(cx - 1, y + 3, cz + rad + 1, BlockFace.SOUTH);
        b.banner(cx + 1, y + 3, cz + rad + 1, BlockFace.SOUTH);
        b.light(cx - 2, y + 1, cz + rad + 1, false);
        b.light(cx + 2, y + 1, cz + rad + 1, false);
        // window sills
        for (int k = 0; k < floors; k++) {
            int wy = y + k * story + 2;
            b.stairs(cx, wy, cz - rad - 1, BlockFace.SOUTH, true);
            b.stairs(cx + rad + 1, wy, cz, BlockFace.WEST, true);
            b.stairs(cx - rad - 1, wy, cz, BlockFace.EAST, true);
        }
        for (int h = 1; h <= height; h++) ladder(b, cx + rad - 1, y + h, cz, BlockFace.WEST);
        if (study) {
            studyRoof(b, cx, y + top, cz, rad);
            b.chest(cx, y + height + 1, cz - rad + 1, BlockFace.SOUTH);
            b.furniture(cx - 1, y + height + 1, cz - rad + 1, Material.CHISELED_BOOKSHELF, Material.BOOKSHELF);
            b.furniture(cx + 1, y + height + 1, cz - rad + 1, Material.BREWING_STAND, Material.BOOKSHELF);
            b.set(cx - rad + 1, y + height + 1, cz, Material.ENCHANTING_TABLE);
            b.hangLight(cx, y + top + 1, cz, 2);
        } else {
            // corbels under an overhanging parapet, merlons, and the signal fire
            for (int dx = -rad - 1; dx <= rad + 1; dx++) {
                for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d <= rad + 0.5 || d > rad + 1.5) continue;
                    b.stairs(cx + dx, y + height - 1, cz + dz, Builder.facingTo(cx + dx, cz + dz, cx, cz), true);
                    b.trim(cx + dx, y + height, cz + dz);
                    if (((dx + dz) & 1) == 0) b.wall(cx + dx, y + height + 1, cz + dz);
                }
            }
            b.set(cx, y + height + 1, cz, b.p.accent);
            b.brazier(cx, y + height + 2, cz);
            b.chest(cx - 1, y + height + 1, cz - rad + 1, BlockFace.SOUTH);
        }
        for (int k = 1; k <= floors; k++) {
            int fy = y + (k - 1) * story;
            b.spawn(cx - 1, fy + 1, cz - 1);
            b.hangLight(cx, fy + story, cz, 1);
            for (int fx : new int[]{cx - 1, cx + 1}) {
                b.furniture(fx, fy + 1, cz - rad + 1, Material.BOOKSHELF, Material.CHISELED_BOOKSHELF,
                        Material.BARREL, Material.CAULDRON, Material.BREWING_STAND, Material.LOOM);
            }
            b.set(cx - rad + 1, fy + 1, cz - 1, b.p.carpet);
        }
        b.lectern(cx - rad + 2, y + 1, cz + 1, BlockFace.EAST);
    }

    /** Conical roof of roof stairs with eaves one block out, a finial and a lightning rod. */
    private static void studyRoof(Builder b, int cx, int yTop, int cz, int rad) {
        int r0 = rad + 1;
        int level = 0;
        for (double rr = r0; rr >= 0.5; rr -= 0.5, level++) {
            for (int dx = -r0; dx <= r0; dx++) {
                for (int dz = -r0; dz <= r0; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > rr + 0.5) continue;
                    int x = cx + dx, z = cz + dz;
                    if (d > rr - 0.5) b.stairs(x, yTop + 1 + level, z, b.p.roofStairs, Builder.facingTo(x, z, cx, cz), false);
                    else if (d > rr - 1.5) b.roof(x, yTop + 1 + level, z);
                }
            }
        }
        int peak = yTop + 1 + level;
        b.set(cx, peak, cz, b.p.roof);
        b.set(cx, peak + 1, cz, b.p.accent);
        b.set(cx, peak + 2, cz, Material.LIGHTNING_ROD);
    }

    // ------------------------------------------------------------------ shrine

    /** A raised open shrine: stepped platform with an inlaid cross, four columns, a hipped stair roof, lantern posts. */
    static void shrine(Builder b, int cx, int y, int cz, int reach) {
        level(b, cx, y, cz, 6.5, 10, null);
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                if (dx * dx + dz * dz > 42) continue;
                int m = Math.max(Math.abs(dx), Math.abs(dz));
                if (m == 5 && (dx == 0 || dz == 0)) b.inlay(cx + dx, y, cz + dz);
                else if (m >= 5 && b.cluster(cx + dx, y, cz + dz, 0.3, 2.5, 13)) b.floor(cx + dx, y, cz + dz);
            }
        }
        // raised platform with steps on all sides and a base course under the rim
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int ax = Math.abs(dx), az = Math.abs(dz);
                if (ax == 4 || az == 4) {
                    BlockFace f = ax >= az ? (dx > 0 ? BlockFace.WEST : BlockFace.EAST) : (dz > 0 ? BlockFace.NORTH : BlockFace.SOUTH);
                    if (ax == 4 && az == 4) b.base(cx + dx, y + 1, cz + dz);
                    else b.stairs(cx + dx, y + 1, cz + dz, f, false);
                } else {
                    b.pave(cx + dx, y + 1, cz + dz, ax == 3 || az == 3 ? 1 : (dx == 0 || dz == 0) ? 2 : 0);
                }
            }
        }
        int top = y + 2;
        for (int sx : new int[]{-3, 3}) {
            for (int sz : new int[]{-3, 3}) {
                b.column(cx + sx, top, cz + sz, top + 3);
                b.banner(cx + sx + Integer.signum(sx), top + 2, cz + sz, sx > 0 ? BlockFace.EAST : BlockFace.WEST);
            }
        }
        // hipped roof of roof stairs over a trim beam ring
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++)
                if (Math.max(Math.abs(dx), Math.abs(dz)) == 3) b.trim(cx + dx, top + 3, cz + dz);
        for (int lvl = 0; lvl <= 4; lvl++) {
            int ring = 4 - lvl;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    int m = Math.max(Math.abs(dx), Math.abs(dz));
                    if (m != ring) continue;
                    if (ring == 0) b.roof(cx, top + 4 + lvl, cz);
                    else b.stairs(cx + dx, top + 4 + lvl, cz + dz, b.p.roofStairs, Builder.facingTo(cx + dx, cz + dz, cx, cz), false);
                    if (ring <= 2 && ring > 0) b.roof(cx + dx, top + 3 + lvl, cz + dz);
                }
            }
        }
        b.set(cx, top + 9, cz, b.p.accent);
        b.hangLight(cx, top + 8, cz, 5);
        // altar
        b.set(cx, top, cz, b.p.accent);
        b.set(cx, top + 1, cz, Material.CANDLE);
        b.stairs(cx - 1, top, cz, BlockFace.EAST, false);
        b.stairs(cx + 1, top, cz, BlockFace.WEST, false);
        b.chest(cx, top, cz - 2, BlockFace.SOUTH);
        b.set(cx - 1, top, cz - 2, Material.DECORATED_POT);
        b.set(cx + 1, top, cz - 2, Material.DECORATED_POT);
        b.lectern(cx, top, cz + 2, BlockFace.SOUTH);
        // lantern posts on the diagonals and clustered plants around the platform
        for (int sx : new int[]{-6, 6}) {
            for (int sz : new int[]{-5, 5}) {
                b.set(cx + sx, y + 1, cz + sz, b.p.fence);
                b.set(cx + sx, y + 2, cz + sz, b.p.fence);
                b.light(cx + sx, y + 3, cz + sz, false);
            }
        }
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                int m = Math.max(Math.abs(dx), Math.abs(dz));
                if (m < 5 || dx * dx + dz * dz > 40 || !b.type(cx + dx, y + 1, cz + dz).isAir()) continue;
                if (b.cluster(cx + dx, y, cz + dz, 0.2, 2, 14)) b.decor(cx + dx, y + 1, cz + dz);
            }
        }
        b.spawn(cx + 6, y + 1, cz);
        b.spawn(cx - 6, y + 1, cz + 2);
        b.spawn(cx, y + 1, cz + 6);
    }

    // ------------------------------------------------------------------ camp

    static void camp(Builder b, int cx, int y, int cz, int reach) {
        Material groundTop = ground(b, cx, y, cz);
        level(b, cx, y, cz, 8.5, 7, groundTop);
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                if (dx * dx + dz * dz <= 5 && b.chance(0.7)) b.set(cx + dx, y, cz + dz, b.p.patch[b.r.nextInt(b.p.patch.length)]);
        b.set(cx, y + 1, cz, Material.CAMPFIRE);
        // log benches around the fire
        log(b, cx - 2, y + 1, cz, Material.STRIPPED_SPRUCE_LOG, Axis.Z);
        log(b, cx + 2, y + 1, cz, Material.STRIPPED_SPRUCE_LOG, Axis.Z);
        log(b, cx, y + 1, cz + 2, Material.STRIPPED_SPRUCE_LOG, Axis.X);
        int tents = b.between(2, 3);
        double start = b.r.nextDouble() * Math.PI * 2;
        for (int t = 0; t < tents; t++) {
            double a = start + t * (Math.PI * 2 / tents);
            int tx = cx + (int) Math.round(Math.cos(a) * 5.5), tz = cz + (int) Math.round(Math.sin(a) * 5.5);
            boolean alongX = Math.abs(Math.cos(a)) < Math.abs(Math.sin(a));
            tent(b, tx, y, tz, alongX);
            b.spawn(tx, y + 1, tz);
        }
        // strongbox, supplies, lantern post
        b.chest(cx + 3, y + 1, cz - 3, BlockFace.SOUTH);
        b.set(cx + 4, y + 1, cz - 3, Material.BARREL);
        b.set(cx + 3, y + 1, cz - 4, b.p.treasure);
        b.set(cx - 3, y + 1, cz - 3, Material.CRAFTING_TABLE);
        b.set(cx - 2, y + 1, cz - 2, Material.CAULDRON);
        b.set(cx + 1, y + 1, cz + 3, Material.HAY_BLOCK);
        b.furniture(cx + 2, y + 1, cz + 3, Material.BARREL, Material.SMOKER, Material.COMPOSTER);
        b.set(cx - 4, y + 1, cz + 3, b.p.fence);
        b.set(cx - 4, y + 2, cz + 3, b.p.fence);
        b.light(cx - 4, y + 3, cz + 3, false);
        b.lectern(cx - 3, y + 1, cz - 2, BlockFace.EAST);
        b.spawn(cx + 1, y + 1, cz - 1);
    }

    private static void tent(Builder b, int x, int y, int z, boolean alongX) {
        Material cloth = b.p.cloth;
        for (int l = -1; l <= 2; l++) {
            for (int w = -2; w <= 2; w++) {
                int px = alongX ? x + l : x + w, pz = alongX ? z + w : z + l;
                int aw = Math.abs(w);
                int h = 3 - aw;
                if (h >= 1) b.set(px, y + h, pz, aw == 0 ? b.p.pillar : cloth);
                for (int yy = 1; yy < h; yy++) {
                    if (l == 2 && aw < 2) b.set(px, y + yy, pz, cloth); // closed back
                    else b.air(px, y + yy, pz);
                }
            }
        }
        // poles at the open end
        int fx = alongX ? x - 2 : x, fz = alongX ? z : z - 2;
        b.set(fx, y + 1, fz, b.p.fence);
        b.set(x, y + 1, z, Material.BROWN_CARPET);
    }

    // ------------------------------------------------------------------ sunken ruin

    /** A drowned temple: colonnade of base-and-capital columns, the back wall with its cornice, an inlaid aisle. */
    static void sunkenRuin(Builder b, int cx, int y, int cz, int reach) {
        int hw = Math.min(reach - 2, 5), hl = Math.min(reach - 2, 7);
        for (int x = cx - hw; x <= cx + hw; x++) {
            for (int z = cz - hl; z <= cz + hl; z++) {
                b.foundation(x, y, z);
                boolean aisle = Math.abs(x - cx) <= 1 && z > cz - hl + 1;
                boolean border = x == cx - hw || x == cx + hw || z == cz - hl || z == cz + hl;
                b.pave(x, y, z, aisle ? (x == cx && (z - cz) % 3 == 0 ? 2 : 1) : border ? 1 : 0);
                for (int yy = 1; yy <= 9; yy++) b.air(x, y + yy, z);
            }
        }
        // colonnade along the long sides: column heights fall off in a smooth wave
        for (int z = cz - hl; z <= cz + hl; z += 2) {
            for (int sx : new int[]{cx - hw, cx + hw}) {
                int h = 2 + (int) Math.round(2.5 + 2.5 * Math.cos(z * 0.55 + sx * 0.3));
                b.column(sx, y + 1, z, y + h);
                if (h >= 5) b.slab(sx, y + h + 1, z, false);
            }
        }
        // the back wall still standing, with base course, cornice and a lintel across the front columns
        for (int x = cx - hw + 1; x < cx + hw; x++) {
            int h = 4 + (int) Math.round(1.5 * Math.sin(x * 0.8));
            b.wallColumn(x, cz - hl, y + 1, y + h, true);
            b.stairs(x, y + h + 1, cz - hl, BlockFace.SOUTH, false);
        }
        b.set(cx, y + 3, cz - hl, b.p.accent);
        // fallen lintel across the nave
        for (int x = cx - 3; x <= cx + 1; x++) b.axis(x, y + 1, cz + 2, b.p.pillar, Axis.X);
        // altar on steps, lights, sea life
        int az = cz - hl + 2;
        b.set(cx, y + 1, az, b.p.accent);
        b.set(cx, y + 2, az, Material.SEA_LANTERN);
        b.stairs(cx - 1, y + 1, az, BlockFace.EAST, false);
        b.stairs(cx + 1, y + 1, az, BlockFace.WEST, false);
        b.stairs(cx, y + 1, az + 1, BlockFace.NORTH, false);
        b.chest(cx - 2, y + 1, cz - hl + 1, BlockFace.SOUTH);
        b.chest(cx + 3, y + 1, cz + 3, BlockFace.WEST);
        b.lectern(cx, y + 1, cz - hl + 4, BlockFace.SOUTH);
        for (int x = cx - hw + 1; x < cx + hw; x++) {
            for (int z = cz - hl + 1; z < cz + hl; z++) {
                if (Math.abs(x - cx) <= 1 || b.type(x, y + 1, z) != Material.WATER) continue;
                if (b.cluster(x, y, z, 0.25, 2.2, 15)) b.decor(x, y + 1, z);
                else if (b.cluster(x, y, z, 0.06, 2, 16)) rubble(b, x, y + 1, z);
            }
        }
        b.set(cx + hw - 1, y + 1, cz - hl + 1, Material.SEA_LANTERN);
        b.set(cx - hw + 1, y + 1, cz + hl - 1, Material.SEA_LANTERN);
        b.spawn(cx, y + 1, cz);
        b.spawn(cx - 2, y + 1, cz + hl - 2);
        b.spawn(cx + 2, y + 1, cz - 3);
    }

    // ------------------------------------------------------------------ arena

    static void arena(Builder b, int cx, int y, int cz, int reach) {
        int rad = Math.max(12, Math.min(22, reach - 1));
        boolean underground = "underground".equals(b.def.y_mode);
        int clear = underground ? 13 : 16;
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5) continue;
                int x = cx + dx, z = cz + dz;
                if (underground) {
                    // dome: higher in the middle, rock stays as the ceiling
                    int h = (int) Math.round(clear * Math.sqrt(Math.max(0, 1 - (d * d) / ((rad + 2.0) * (rad + 2.0))))) + 3;
                    b.set(x, y, z, b.p.foundation);
                    for (int yy = 1; yy <= h; yy++) b.air(x, y + yy, z);
                } else {
                    b.foundation(x, y, z);
                    b.clearAbove(x, y + 1, z, clear);
                }
                // floor: concentric bands and radial spokes
                int band = (int) d;
                boolean spoke = dx == 0 || dz == 0 || Math.abs(dx) == Math.abs(dz);
                if (d <= rad) {
                    if (band == rad / 2 || band == rad - 2) b.set(x, y, z, b.p.accent);
                    else if (spoke && d > 4) b.set(x, y, z, b.p.pillar);
                    else b.floor(x, y, z);
                }
            }
        }
        // rim wall with crenels, entrances on the surface
        boolean gates = !underground;
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 1.5 || d <= rad + 0.5) continue;
                if (gates && (Math.abs(dx) <= 1 || Math.abs(dz) <= 1)) continue;
                int h = 4 + (((dx * 31 + dz * 17) & 7) == 0 ? -2 : 0);
                for (int yy = 1; yy <= h; yy++) b.wall(cx + dx, y + yy, cz + dz);
                if (((dx + dz) & 1) == 0) b.set(cx + dx, y + h + 1, cz + dz, b.p.fence);
            }
        }
        for (int dx = -rad; dx <= rad; dx++) {
            for (int dz = -rad; dz <= rad; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > rad + 0.5 || d <= rad - 0.5) continue;
                if (gates && (Math.abs(dx) <= 1 || Math.abs(dz) <= 1)) continue;
                b.slab(cx + dx, y + 1, cz + dz, false);
            }
        }
        // pillars with braziers, some broken
        for (int k = 0; k < 8; k++) {
            double a = Math.PI / 8 + k * Math.PI / 4;
            int px = cx + (int) Math.round(Math.cos(a) * (rad - 4)), pz = cz + (int) Math.round(Math.sin(a) * (rad - 4));
            boolean broken = b.chance(0.2);
            int h = broken ? b.between(2, 4) : b.between(6, 8);
            b.pillar(px, y + 1, pz, y + h);
            if (!broken) {
                b.set(px, y + h + 1, pz, b.p.accent);
                b.brazier(px, y + h + 2, pz);
            } else {
                rubble(b, px + 1, y + 1, pz);
            }
        }
        // dais and altar
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.4) continue;
                if (d > 2.4) {
                    BlockFace f = Builder.facingTo(cx + dx, cz + dz, cx, cz);
                    b.stairs(cx + dx, y + 1, cz + dz, f, false);
                } else {
                    b.set(cx + dx, y + 1, cz + dz, b.p.accent);
                    if (d <= 1.5) b.set(cx + dx, y + 2, cz + dz, b.p.floor);
                }
            }
        }
        b.altar(cx, y + 3, cz);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) b.set(cx + sx, y + 3, cz + sz, Material.CANDLE);
        // hoard behind the altar, spawn points around the floor
        b.chest(cx - 2, y + 1, cz - rad + 3, BlockFace.SOUTH);
        b.chest(cx + 2, y + 1, cz - rad + 3, BlockFace.SOUTH);
        b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (rad - 7)), y + 1, cz + (int) Math.round(Math.sin(a) * (rad - 7)));
        }
        for (int k = 0; k < 14; k++) {
            int ox = cx + b.between(-rad + 3, rad - 3), oz = cz + b.between(-rad + 3, rad - 3);
            double d = Math.sqrt((ox - cx) * (ox - cx) + (oz - cz) * (oz - cz));
            if (d > 5 && d < rad - 2 && b.type(ox, y + 1, oz).isAir()) {
                if (b.chance(0.4)) rubble(b, ox, y + 1, oz);
                else b.decor(ox, y + 1, oz);
            }
        }
        if (underground) shaft(b, cx + rad - 1, y + 1, cz);
    }

    // ------------------------------------------------------------------ citadel

    static void citadel(Builder b, int cx, int y, int cz, int reach) {
        int s = Math.max(10, Math.min(14, reach - 3));
        boolean boss = b.def.boss != null;
        level(b, cx, y, cz, s * 1.42 + 1, 16, null);
        // courtyard
        for (int x = cx - s; x <= cx + s; x++)
            for (int z = cz - s; z <= cz + s; z++) b.floor(x, y, z);
        // curtain wall
        for (int x = cx - s; x <= cx + s; x++) {
            for (int z = cz - s; z <= cz + s; z++) {
                boolean edge = x == cx - s || x == cx + s || z == cz - s || z == cz + s;
                if (!edge) continue;
                boolean gate = z == cz + s && Math.abs(x - cx) <= 1;
                for (int yy = 1; yy <= 7; yy++) {
                    if (gate && yy <= 4) {
                        if (yy == 4) b.set(x, y + yy, z, Material.IRON_BARS);
                        else b.air(x, y + yy, z);
                    } else if (b.chance(0.02) && yy > 4) {
                        b.air(x, y + yy, z);
                    } else {
                        b.wall(x, y + yy, z);
                    }
                }
                if (((x + z) & 1) == 0) b.wall(x, y + 8, z);
            }
        }
        // corner towers
        for (int sx : new int[]{-1, 1}) {
            for (int sz : new int[]{-1, 1}) {
                int tx = cx + sx * s, tz = cz + sz * s;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                        for (int yy = 1; yy <= 11; yy++) {
                            if (edge) b.wall(tx + dx, y + yy, tz + dz);
                            else b.air(tx + dx, y + yy, tz + dz);
                        }
                        b.floor(tx + dx, y + 11, tz + dz);
                        if (edge && ((dx + dz) & 1) == 0) b.wall(tx + dx, y + 12, tz + dz);
                    }
                }
                b.brazier(tx, y + 12, tz);
            }
        }
        // the keep at the back
        int kz = cz - s + 6;
        b.room(cx - 4, y, kz - 4, cx + 4, y + 13, kz + 4, 0.01, true);
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++)
                if (!(dx == 3 && dz == 0)) b.floor(cx + dx, y + 7, kz + dz);
        for (int h = 1; h <= 7; h++) ladder(b, cx + 3, y + h, kz, BlockFace.WEST);
        for (int yy = 1; yy <= 3; yy++) b.air(cx, y + yy, kz + 4);
        for (int yy : new int[]{3, 10}) {
            b.set(cx - 4, y + yy, kz, b.p.window);
            b.set(cx + 4, y + yy, kz + 2, b.p.window);
            b.set(cx, y + yy, kz - 4, b.p.window);
        }
        b.set(cx, y + 14, kz, b.p.accent);
        b.brazier(cx, y + 15, kz);
        b.chest(cx - 2, y + 8, kz - 3, BlockFace.SOUTH);
        for (int fx = cx - 1; fx <= cx + 2; fx++) {
            if (b.chance(0.7)) b.furniture(fx, y + 8, kz - 3, Material.BOOKSHELF, Material.BARREL, Material.CHISELED_BOOKSHELF);
        }
        // forge corner in the courtyard
        b.furniture(cx + s - 4, y + 1, cz + s - 4, Material.ANVIL, Material.CHIPPED_ANVIL, Material.DAMAGED_ANVIL);
        b.set(cx + s - 5, y + 1, cz + s - 4, Material.SMITHING_TABLE);
        b.set(cx + s - 4, y + 1, cz + s - 5, Material.LAVA_CAULDRON);
        b.furniture(cx + s - 6, y + 1, cz + s - 4, Material.BLAST_FURNACE, Material.FURNACE);
        b.chest(cx + 3, y + 1, kz - 3, BlockFace.WEST);
        b.lectern(cx - 2, y + 1, kz + 2, BlockFace.SOUTH);
        b.light(cx, y + 6, kz, true);
        b.light(cx, y + 12, kz, true);
        b.spawn(cx, y + 8, kz + 1);
        b.spawn(cx + 1, y + 1, kz - 1);
        // courtyard: braziers along the walls, rubble, and either the altar or a well
        for (int z = cz - s + 13; z <= cz + s - 2; z += 4) {
            b.brazier(cx - s + 1, y + 1, z);
            b.brazier(cx + s - 1, y + 1, z);
        }
        int oz = cz + Math.max(3, (s - 6) / 2 + 2);
        if (boss) {
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2) b.slab(cx + dx, y + 1, oz + dz, false);
                    else b.set(cx + dx, y + 1, oz + dz, b.p.accent);
            b.altar(cx, y + 2, oz);
        } else {
            b.set(cx, y + 1, oz, b.p.accent);
            b.light(cx, y + 2, oz, false);
        }
        b.spawn(cx - 5, y + 1, oz + 2);
        b.spawn(cx + 5, y + 1, oz - 1);
        b.spawn(cx, y + 1, cz + s - 3);
        for (int k = 0; k < 10; k++) {
            int rx = cx + b.between(-s + 2, s - 2), rz = cz + b.between(-s + 12, s - 2);
            if (b.type(rx, y + 1, rz).isAir()) rubble(b, rx, y + 1, rz);
        }
    }

    // ------------------------------------------------------------------ spire

    static void spire(Builder b, int cx, int y, int cz, int reach) {
        boolean boss = b.def.boss != null;
        int plaza = boss ? Math.max(12, Math.min(19, reach - 1)) : 9;
        level(b, cx, y, cz, plaza + 0.5, 8, null);
        for (int dx = -plaza; dx <= plaza; dx++) {
            for (int dz = -plaza; dz <= plaza; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plaza + 0.5) continue;
                if (d > plaza - 0.5) b.set(cx + dx, y + 1, cz + dz, b.p.fence);
                else if (((int) d) % 4 == 3) b.set(cx + dx, y, cz + dz, b.p.accent);
            }
        }
        int height = b.between(30, 38), chamber = height - 12;
        int baseX = cx, baseZ = boss ? cz - plaza / 2 : cz;
        for (int h = 1; h <= height; h++) {
            double rad = 5.0 - 4.0 * h / height;
            int ir = (int) Math.ceil(rad);
            for (int dx = -ir; dx <= ir; dx++) {
                for (int dz = -ir; dz <= ir; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > rad + 0.3) continue;
                    int x = baseX + dx, z = baseZ + dz;
                    boolean shell = d > rad - 0.8 || h > chamber + 3;
                    boolean door = h <= 3 && dx == 0 && dz > 0;
                    if (dx == 0 && dz == 0 && h <= chamber) b.set(x, y + h, z, b.p.pillar);
                    else if (door) b.air(x, y + h, z);
                    else if (shell) b.wall(x, y + h, z);
                    else if (h == chamber) b.floor(x, y + h, z);
                    else b.air(x, y + h, z);
                }
            }
            if (h < chamber) ladder(b, baseX + 1, y + h, baseZ, BlockFace.EAST);
        }
        b.air(baseX + 1, y + chamber, baseZ);
        ladder(b, baseX + 1, y + chamber, baseZ, BlockFace.EAST);
        // balcony ring outside the chamber and the crown
        double cr = 5.0 - 4.0 * chamber / height + 1;
        b.ring(baseX, y + chamber, baseZ, Math.ceil(cr), b.p.slab);
        b.ring(baseX, y + chamber + 1, baseZ, Math.ceil(cr), b.p.fence);
        for (int k = 1; k <= 3; k++) b.set(baseX, y + height + k, baseZ, k == 3 ? b.p.light : b.p.pillar);
        b.chest(baseX - 1, y + chamber + 1, baseZ, BlockFace.EAST);
        b.light(baseX, y + chamber + 1, baseZ - 1, false);
        b.spawn(baseX, y + chamber + 1, baseZ + 1);
        b.lectern(baseX - 2, y + 1, baseZ + 2, BlockFace.SOUTH);
        if (boss) {
            int az = cz + plaza / 2 + 1;
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    b.set(cx + dx, y + 1, az + dz, Math.abs(dx) == 2 || Math.abs(dz) == 2 ? b.p.slab : b.p.accent);
            b.altar(cx, y + 2, az);
            for (int sx : new int[]{-3, 3}) {
                b.pillar(cx + sx, y + 1, az, y + 4);
                b.brazier(cx + sx, y + 5, az);
            }
        }
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + 0.6;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (plaza - 3)), y + 1, cz + (int) Math.round(Math.sin(a) * (plaza - 3)));
        }
    }

    // ------------------------------------------------------------------ vault

    /**
     * A sealed treasure chamber: thick shell, ringed floor, four columns with lanterns on chains, caged chests in
     * alcoves. The data vault variant lines its walls with glowing screens and server racks instead of urns.
     */
    static void vault(Builder b, int cx, int y, int cz, int reach) {
        int h = 6;
        boolean lab = "lab".equals(b.p.id);
        for (int x = cx - 6; x <= cx + 6; x++) {
            for (int z = cz - 6; z <= cz + 6; z++) {
                for (int yy = -1; yy <= h + 1; yy++) {
                    boolean outer = x == cx - 6 || x == cx + 6 || z == cz - 6 || z == cz + 6 || yy == -1 || yy == h + 1;
                    if (outer) b.set(x, y + yy, z, b.p.foundation);
                }
            }
        }
        b.room(cx - 5, y, cz - 5, cx + 5, y + h, cz + 5, 0, true);
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                int m = Math.max(Math.abs(dx), Math.abs(dz));
                b.pave(cx + dx, y, cz + dz, d <= 1.2 ? 2 : (d > 2.5 && d <= 3.3) || m == 4 ? 1 : 0);
            }
        }
        for (int sx : new int[]{-3, 3}) {
            for (int sz : new int[]{-3, 3}) {
                b.column(cx + sx, y + 1, cz + sz, y + h - 1);
                b.hangLight(cx + sx, y + h, cz + sz + Integer.signum(-sz), 1);
            }
        }
        // ceiling beams between the columns
        for (int k = -3; k <= 3; k++) {
            b.trim(cx + k, y + h, cz - 3);
            b.trim(cx + k, y + h, cz + 3);
        }
        // treasure alcoves and caged chests along the walls
        int n = 0;
        for (BlockFace f : Builder.CARDINAL) {
            int wx = cx + f.getModX() * 4, wz = cz + f.getModZ() * 4;
            int px = -f.getModZ(), pz = f.getModX();
            b.set(wx + px * 2, y + 1, wz + pz * 2, b.p.treasure);
            b.set(wx - px * 2, y + 1, wz - pz * 2, b.p.treasure);
            if (n < 2 || b.chance(0.6)) {
                b.chest(wx, y + 1, wz, f.getOppositeFace());
                b.set(wx + px, y + 1, wz + pz, b.p.window);
                b.set(wx - px, y + 1, wz - pz, b.p.window);
                n++;
            }
            int bx = cx + f.getModX() * 5, bz = cz + f.getModZ() * 5;
            if (lab) {
                for (int w = -1; w <= 1; w++) b.set(bx + px * w, y + 3, bz + pz * w, Material.LIGHT_BLUE_STAINED_GLASS);
                b.set(bx, y + 4, bz, Material.SEA_LANTERN);
            } else {
                b.banner(wx, y + 3, wz, f.getOppositeFace());
            }
        }
        for (int sx : new int[]{-4, 4}) {
            for (int sz : new int[]{-4, 4}) {
                if (!b.type(cx + sx, y + 1, cz + sz).isAir()) continue;
                if (lab) {
                    b.set(cx + sx, y + 1, cz + sz, Material.IRON_BLOCK);
                    b.facing(cx + sx, y + 2, cz + sz, Material.OBSERVER, BlockFace.UP);
                    b.set(cx + sx, y + 3, cz + sz, Material.IRON_BLOCK);
                } else {
                    b.furniture(cx + sx, y + 1, cz + sz, Material.DECORATED_POT, Material.BARREL);
                }
            }
        }
        // central plinth
        b.set(cx, y + 1, cz, b.p.accent);
        b.set(cx, y + 2, cz, b.p.treasure);
        b.lectern(cx, y + 1, cz + 2, BlockFace.SOUTH);
        for (int k = 0; k < 8; k++) {
            int ox = cx + b.between(-4, 4), oz = cz + b.between(-4, 4);
            if (b.type(ox, y + 1, oz).isAir() && b.cluster(ox, y, oz, 0.35, 2, 17)) b.decor(ox, y + 1, oz);
        }
        b.spawn(cx + 2, y + 1, cz - 1);
        b.spawn(cx - 2, y + 1, cz + 1);
    }

    // ------------------------------------------------------------------ resonant grotto

    /**
     * A sealed geode chamber: an egg-shaped cavity lined in real geode layers (smooth basalt, calcite, amethyst with
     * budding blocks), crystals growing inward, a tuff floor with a calcite ring and a resonating crystal on a plinth.
     */
    static void grotto(Builder b, int cx, int y, int cz, int reach) {
        double rh = 6.5, rv = 6.0;
        int cy = y + 4;
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                for (int dy = -6; dy <= 9; dy++) {
                    int x = cx + dx, yy = cy + dy, z = cz + dz;
                    double wob = (b.noise(x, yy, z, 3.5, 40) - 0.5) * 1.4;
                    double e = Math.sqrt((dx * dx + dz * dz) / (rh * rh) + (dy * dy) / (rv * rv)) * rh + wob;
                    if (e > rh + 2.6) continue;
                    if (yy <= y) {
                        if (e <= rh + 2.6) b.set(x, yy, z, yy == y && e <= rh ? Material.POLISHED_TUFF : Material.SMOOTH_BASALT);
                        continue;
                    }
                    if (e <= rh) b.air(x, yy, z);
                    else if (e <= rh + 0.9) b.set(x, yy, z, b.cluster(x, yy, z, 0.08, 1.6, 41) ? Material.BUDDING_AMETHYST : Material.AMETHYST_BLOCK);
                    else if (e <= rh + 1.8) b.set(x, yy, z, Material.CALCITE);
                    else b.set(x, yy, z, Material.SMOOTH_BASALT);
                }
            }
        }
        // floor: calcite ring and cross inlay, amethyst heart
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 6.2 || !b.type(cx + dx, y + 1, cz + dz).isAir()) continue;
                if (Math.abs(d - 4) < 0.5 || ((dx == 0 || dz == 0) && d < 3.5)) b.set(cx + dx, y, cz + dz, Material.CALCITE);
                if (d < 1.2) b.set(cx + dx, y, cz + dz, Material.AMETHYST_BLOCK);
            }
        }
        // crystals growing inward from the shell (pointing away from the block they grow on)
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                for (int dy = 1; dy <= 10; dy++) {
                    int x = cx + dx, yy = y + dy, z = cz + dz;
                    if (!b.type(x, yy, z).isAir()) continue;
                    BlockFace grow = null;
                    if (b.type(x, yy + 1, z) == Material.AMETHYST_BLOCK || b.type(x, yy + 1, z) == Material.BUDDING_AMETHYST) grow = BlockFace.DOWN;
                    else for (BlockFace f : Builder.CARDINAL) {
                        Material m = b.type(x + f.getModX(), yy, z + f.getModZ());
                        if (m == Material.AMETHYST_BLOCK || m == Material.BUDDING_AMETHYST) { grow = f.getOppositeFace(); break; }
                    }
                    if (grow == null || !b.cluster(x, yy, z, 0.22, 1.5, 42)) continue;
                    Material bud = b.noise(x, yy, z, 1.2, 43) > 0.55 ? Material.AMETHYST_CLUSTER : Material.LARGE_AMETHYST_BUD;
                    b.facing(x, yy, z, bud, grow);
                }
            }
        }
        // the resonating crystal: calcite plinth, amethyst core, a cluster on top, lanterns hung from the crown
        b.set(cx, y + 1, cz, Material.CALCITE);
        b.set(cx, y + 2, cz, Material.AMETHYST_BLOCK);
        b.facing(cx, y + 3, cz, Material.AMETHYST_CLUSTER, BlockFace.UP);
        for (BlockFace f : Builder.CARDINAL) b.stairs(cx + f.getModX(), y + 1, cz + f.getModZ(), Material.TUFF_BRICK_STAIRS, f.getOppositeFace(), false);
        for (int[] o : new int[][]{{-3, -3}, {3, 3}, {-3, 3}, {3, -3}}) {
            int top = y + 1;
            while (top < y + 12 && b.type(cx + o[0], top + 1, cz + o[1]).isAir()) top++;
            if (top - y >= 5) b.hangLight(cx + o[0], top + 1, cz + o[1], Math.min(3, top - y - 4));
        }
        // caged chests in the walls' foot
        int n = 0;
        for (BlockFace f : Builder.CARDINAL) {
            int wx = cx + f.getModX() * 5, wz = cz + f.getModZ() * 5;
            int px = -f.getModZ(), pz = f.getModX();
            if (n >= 2 && !b.chance(0.5)) continue;
            b.set(wx, y, wz, Material.CALCITE);
            b.chest(wx, y + 1, wz, f.getOppositeFace());
            b.set(wx + px, y + 1, wz + pz, Material.AMETHYST_BLOCK);
            b.set(wx - px, y + 1, wz - pz, Material.AMETHYST_BLOCK);
            b.air(wx, y + 2, wz);
            n++;
        }
        b.lectern(cx + 2, y + 1, cz + 2, BlockFace.SOUTH);
        b.spawn(cx + 3, y + 1, cz - 1);
        b.spawn(cx - 3, y + 1, cz + 1);
    }

    // ------------------------------------------------------------------ sky temple

    static void skyTemple(Builder b, int cx, int y, int cz, int reach) {
        boolean boss = b.def.boss != null;
        int plat = boss ? Math.max(13, Math.min(20, reach - 1)) : b.between(9, 11);
        // floating island: platform with an inverted rocky cone beneath
        for (int dx = -plat; dx <= plat; dx++) {
            for (int dz = -plat; dz <= plat; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > plat + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                b.floor(x, y, z);
                if (((int) d) % 5 == 4) b.set(x, y, z, b.p.accent);
                int depth = (int) Math.round((plat - d) * 0.9 + b.r.nextInt(3));
                for (int k = 1; k <= depth; k++) b.set(x, y - k, z, k <= 1 ? b.p.foundation : b.p.roof);
                if (d > plat - 0.5) {
                    if (b.chance(0.5)) b.set(x, y + 1, z, b.p.fence);
                    if (b.chance(0.06)) for (int k = 1; k <= b.between(3, 8); k++) b.set(x, y - k, z, Material.IRON_CHAIN);
                }
            }
        }
        // ring of columns with a broken entablature
        int ring = plat - 3;
        int cols = boss ? 12 : 8;
        for (int k = 0; k < cols; k++) {
            double a = k * Math.PI * 2 / cols;
            int px = cx + (int) Math.round(Math.cos(a) * ring), pz = cz + (int) Math.round(Math.sin(a) * ring);
            boolean broken = b.chance(0.2);
            int top = broken ? b.between(2, 4) : 6;
            b.pillar(px, y + 1, pz, y + top);
            if (!broken) {
                b.set(px, y + 7, pz, b.p.accent);
                b.brazier(px, y + 8, pz);
                b.light(px, y + 1, pz + (pz > cz ? -1 : 1), false);
            }
        }
        if (!boss) {
            // small domed sanctum in the middle
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > 3.5) continue;
                    for (int yy = 1; yy <= 5; yy++) {
                        double shell = Math.sqrt(d * d + (yy - 1) * (yy - 1) * 0.6);
                        if (shell > 2.8 && shell <= 3.6 && !(dz == 3 && Math.abs(dx) <= 1 && yy <= 2)) b.wall(cx + dx, y + yy, cz + dz);
                        else if (shell <= 2.8) b.air(cx + dx, y + yy, cz + dz);
                    }
                }
            }
            b.set(cx, y + 6, cz, b.p.accent);
            b.chest(cx, y + 1, cz - 1, BlockFace.SOUTH);
            b.light(cx, y + 4, cz, true);
            b.lectern(cx, y + 1, cz + 1, BlockFace.SOUTH);
        } else {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    if (d > 3.4) continue;
                    if (d > 2.4) b.stairs(cx + dx, y + 1, cz + dz, Builder.facingTo(cx + dx, cz + dz, cx, cz), false);
                    else b.set(cx + dx, y + 1, cz + dz, b.p.accent);
                }
            }
            b.altar(cx, y + 2, cz);
            b.chest(cx - 2, y + 1, cz - plat + 2, BlockFace.SOUTH);
            b.chest(cx + 2, y + 1, cz - plat + 2, BlockFace.SOUTH);
            b.lectern(cx, y + 1, cz + 5, BlockFace.SOUTH);
        }
        for (int k = 0; k < 4; k++) {
            double a = k * Math.PI / 2 + Math.PI / 4;
            b.spawn(cx + (int) Math.round(Math.cos(a) * (ring - 2)), y + 1, cz + (int) Math.round(Math.sin(a) * (ring - 2)));
        }
    }
}
