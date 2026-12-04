package dk.ondskabensherre.eventyr.trophy;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Banner;
import org.bukkit.block.Block;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.persistence.PersistentDataType;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Hall of Records' own small void world (like the duel arena's): one long Norse/marble gallery running south
 * (+Z) from the entrance, nine alcoves on each side and a domed apse at the far end. The geometry is a pure
 * function of (x, y, z), built when the world is first made or when {@link #BUILD} changes, and repaired block by
 * block every time the world is loaded again. Nothing here is player-editable (TrophyModule cancels it).
 *
 * <pre>
 *   z  -6  exit door          x: -15 ..... -7 | -6 .. 6 nave | 7 ..... 15
 *   z   2  arrival            each alcove: 7 wide (z = cz-3..cz+3), 8 deep, plinth + statue, board, 4 heads
 *   z  14 + 10*i  alcove i (i = 0..8), piers and columns between them at cz+5
 *   z 100..110 apse (radius 10) with the Hall of Firsts
 * </pre>
 */
final class HallWorld {

    static final String WORLD = "eventyr_trophyhall";
    /** Bump when the geometry below changes: the next load rebuilds the hall. */
    static final int BUILD = 1;
    static final int FLOOR = 64;
    static final int BAYS = 9;
    private static final NamespacedKey BUILT = Keys.key("trophyhall_build");

    private World world;

    static int cz(int bay) {
        return 14 + 10 * bay;
    }

    static boolean owns(World w) {
        return w != null && WORLD.equals(w.getName());
    }

    /** The Hall's world if it is loaded (also one left loaded by the code before a /eventyr reload code). */
    World loaded() {
        world = Bukkit.getWorld(WORLD);
        return world;
    }

    Location arrival() {
        return new Location(world, 0.5, FLOOR + 1, 2.5, 0, 0);
    }

    /** Standing in the vestibule in front of the exit door. */
    static boolean inExit(Location l) {
        return l.getZ() < -3.0 && Math.abs(l.getX() - 0.5) < 2.5 && l.getY() < FLOOR + 5;
    }

    World prepare() {
        if (loaded() != null) return world;
        world = Bukkit.getWorld(WORLD);
        if (world == null) world = new WorldCreator(WORLD).generateStructures(false).generator(new ChunkGenerator() {
            @Override public boolean shouldGenerateNoise() { return false; }
            @Override public boolean shouldGenerateSurface() { return false; }
            @Override public boolean shouldGenerateCaves() { return false; }
            @Override public boolean shouldGenerateDecorations() { return false; }
            @Override public boolean shouldGenerateMobs() { return false; }
            @Override public boolean shouldGenerateStructures() { return false; }
        }).createWorld();
        if (world == null) throw new IllegalStateException("Could not create the trophy hall world");
        world.setPVP(false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.FALL_DAMAGE, false);
        world.setTime(18000);
        world.setStorm(false);
        world.setThundering(false);
        world.setSpawnLocation(0, FLOOR + 1, 2);
        for (var e : world.getEntities()) if (!(e instanceof org.bukkit.entity.Player)) e.remove();
        long t0 = System.nanoTime();
        int changed = build(world);
        world.getPersistentDataContainer().set(BUILT, PersistentDataType.INTEGER, BUILD);
        Eventyr.get().getLogger().info("Trophy hall ready: " + changed + " blocks placed/repaired in "
                + (System.nanoTime() - t0) / 1_000_000 + " ms");
        return world;
    }

    /** Removes every entity and unloads the world (saved). Only call with nobody inside. */
    void unload() {
        World w = loaded();
        if (w == null || !w.getPlayers().isEmpty()) return;
        for (var e : w.getEntities()) e.remove();
        if (Bukkit.unloadWorld(w, true)) world = null;
    }

    // ------------------------------------------------------------------ geometry

    private static int bayOf(int z) {
        int i = Math.round((z - 14) / 10f);
        return i >= 0 && i < BAYS && Math.abs(z - cz(i)) <= 3 ? i : -1;
    }

    /** True where a player can stand or see: the air of the hall. */
    static boolean interior(int x, int y, int z) {
        if (y <= FLOOR) return false;
        int ax = Math.abs(x);
        if (ax <= 6 && z >= -5 && z <= 100) return y <= FLOOR + 13;
        int r2 = x * x + (z - 100) * (z - 100);
        if (z > 100 && r2 <= 100) return y <= FLOOR + 15 - Math.round(r2 * 3 / 100f);
        if (ax >= 7 && ax <= 14 && bayOf(z) >= 0) return y <= FLOOR + 10;
        return false;
    }

    private static Material wall(int x, int y, int z) {
        if (y < FLOOR) return Material.POLISHED_DEEPSLATE;
        if (y == FLOOR) return floor(x, z);
        int dy = y - FLOOR;
        if (dy == 1) return Material.POLISHED_BLACKSTONE_BRICKS;
        if (dy <= 6) return Material.QUARTZ_BRICKS;
        if (dy == 7) return Material.CHISELED_QUARTZ_BLOCK;
        if (dy <= 13) return Material.SMOOTH_QUARTZ;
        return Material.DARK_OAK_PLANKS;
    }

    private static Material floor(int x, int z) {
        int ax = Math.abs(x);
        if (ax <= 6 && z <= 100) {
            if (ax == 6) return Material.POLISHED_BLACKSTONE_BRICKS;
            if (ax <= 1) return Material.POLISHED_DEEPSLATE;
            if (ax == 2 || (z - 9) % 10 == 0) return Material.CHISELED_QUARTZ_BLOCK;
            return ((x + z) & 1) == 0 ? Material.CALCITE : Material.POLISHED_DIORITE;
        }
        int r2 = x * x + (z - 100) * (z - 100);
        if (z > 100 && r2 <= 100) {
            if (r2 >= 72) return Material.POLISHED_BLACKSTONE_BRICKS;
            if (r2 <= 12) return Material.GILDED_BLACKSTONE;
            return ((x + z) & 1) == 0 ? Material.CALCITE : Material.POLISHED_DIORITE;
        }
        int bay = bayOf(z);
        if (bay >= 0 && ax >= 7 && ax <= 14) {
            return Math.abs(z - cz(bay)) == 3 || ax == 14 || ax == 7 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_BLACKSTONE;
        }
        return Material.POLISHED_DEEPSLATE;
    }

    /** Every block of the hall, in placement order (shell first, then decoration over it). */
    private static Map<Long, BlockData> plan() {
        Map<Long, BlockData> out = new LinkedHashMap<>(120_000);
        for (int x = -18; x <= 18; x++) for (int z = -8; z <= 112; z++) for (int y = FLOOR - 2; y <= FLOOR + 18; y++) {
            out.put(key(x, y, z), interior(x, y, z) ? Material.AIR.createBlockData() : wall(x, y, z).createBlockData());
        }
        // red runner down the nave
        for (int z = -4; z <= 100; z++) for (int x = -1; x <= 1; x++) put(out, x, FLOOR + 1, z, "minecraft:red_carpet");
        // columns, beams, banners and lanterns at every pier line
        for (int bay = -1; bay < BAYS; bay++) {
            int pz = cz(bay) + 5;
            for (int s : new int[]{-1, 1}) {
                for (int y = FLOOR + 1; y <= FLOOR + 13; y++) {
                    String m = y == FLOOR + 1 ? "minecraft:polished_blackstone_bricks"
                            : y >= FLOOR + 12 ? "minecraft:chiseled_quartz_block" : "minecraft:quartz_pillar[axis=y]";
                    put(out, s * 6, y, pz, m);
                }
                put(out, s * 5, FLOOR + 8, pz, "minecraft:red_wall_banner[facing=" + (s > 0 ? "west" : "east") + "]");
                put(out, s * 5, FLOOR + 1, pz, "minecraft:quartz_stairs[facing=" + (s > 0 ? "east" : "west") + "]");
            }
            for (int x = -5; x <= 5; x++) put(out, x, FLOOR + 13, pz, "minecraft:stripped_dark_oak_log[axis=x]");
            for (int x : new int[]{-3, 0, 3}) put(out, x, FLOOR + 12, pz, "minecraft:lantern[hanging=true]");
        }
        for (int z = -5; z <= 100; z++) for (int s : new int[]{-1, 1}) {
            if ((z - 9) % 10 != 0) put(out, s * 6, FLOOR + 13, z, "minecraft:stripped_spruce_log[axis=z]");
        }
        for (int z = -4; z <= 100; z += 6) put(out, 0, FLOOR + 10, z, "minecraft:light[level=15]");
        // alcoves
        for (int bay = 0; bay < BAYS; bay++) {
            int c = cz(bay);
            for (int s : new int[]{-1, 1}) {
                String glass = GLASS[(bay * 2 + (s > 0 ? 1 : 0)) % GLASS.length];
                // arch over the opening
                put(out, s * 7, FLOOR + 10, c - 3, "minecraft:quartz_stairs[half=top,facing=north]");
                put(out, s * 7, FLOOR + 10, c + 3, "minecraft:quartz_stairs[half=top,facing=south]");
                put(out, s * 7, FLOOR + 11, c, "minecraft:chiseled_quartz_block");
                // plinth: blackstone foot with gold corners, quartz top the statue stands on
                for (int dx = 9; dx <= 11; dx++) for (int dz = -1; dz <= 1; dz++) {
                    boolean corner = dx != 10 && dz != 0;
                    put(out, s * dx, FLOOR + 1, c + dz, corner ? "minecraft:gold_block" : "minecraft:polished_blackstone_bricks");
                    put(out, s * dx, FLOOR + 2, c + dz, corner ? "minecraft:chiseled_quartz_block" : "minecraft:quartz_block");
                }
                for (int dz = -1; dz <= 1; dz++)
                    put(out, s * 8, FLOOR + 1, c + dz, "minecraft:quartz_stairs[facing=" + (s > 0 ? "east" : "west") + "]");
                // four head pedestals for #2..#5
                for (int dx : new int[]{8, 12}) for (int dz : new int[]{-2, 2})
                    put(out, s * dx, FLOOR + 1, c + dz, "minecraft:quartz_pillar[axis=y]");
                // two tall windows lit from behind, in the exhibit's colour
                for (int dz : new int[]{-2, 2}) for (int y = FLOOR + 3; y <= FLOOR + 8; y++) {
                    put(out, s * 15, y, c + dz, glass);
                    put(out, s * 16, y, c + dz, "minecraft:shroomlight");
                }
                // a dark oak frame around the board
                for (int y = FLOOR + 3; y <= FLOOR + 9; y++) put(out, s * 15, y, c, "minecraft:stripped_dark_oak_log[axis=y]");
                put(out, s * 11, FLOOR + 9, c, "minecraft:light[level=15]");
                put(out, s * 8, FLOOR + 4, c, "minecraft:light[level=12]");
            }
        }
        // apse: plinth, columns, rose window
        for (int x = -2; x <= 2; x++) for (int z = 103; z <= 107; z++) {
            boolean edge = Math.abs(x) == 2 || z == 103 || z == 107;
            boolean corner = Math.abs(x) == 2 && (z == 103 || z == 107);
            put(out, x, FLOOR + 1, z, corner ? "minecraft:gold_block" : edge ? "minecraft:polished_blackstone_bricks" : "minecraft:gilded_blackstone");
            if (!edge) put(out, x, FLOOR + 2, z, Math.abs(x) + Math.abs(z - 105) == 0 ? "minecraft:chiseled_quartz_block" : "minecraft:quartz_block");
        }
        for (int x = -1; x <= 1; x++) put(out, x, FLOOR + 1, 102, "minecraft:quartz_stairs[facing=south]");
        for (int deg : new int[]{25, 55, 125, 155}) {
            int x = (int) Math.round(9 * Math.cos(Math.toRadians(deg))), z = 100 + (int) Math.round(9 * Math.sin(Math.toRadians(deg)));
            for (int y = FLOOR + 1; y <= FLOOR + 11; y++)
                put(out, x, y, z, y == FLOOR + 1 ? "minecraft:polished_blackstone_bricks" : y == FLOOR + 11 ? "minecraft:chiseled_quartz_block" : "minecraft:quartz_pillar[axis=y]");
            put(out, x - Integer.signum(x), FLOOR + 10, z - 1, "minecraft:light[level=15]");
        }
        for (int x : new int[]{-3, 3}) for (int z : new int[]{103, 107}) put(out, x, FLOOR + 1, z, "minecraft:quartz_pillar[axis=y]");
        for (int x = -3; x <= 3; x++) {
            int zw = 100 + (int) Math.floor(Math.sqrt(100 - x * x)) + 1;
            for (int y = FLOOR + 4; y <= FLOOR + 11; y++) {
                boolean rim = Math.abs(x) == 3 || y == FLOOR + 4 || y == FLOOR + 11;
                put(out, x, y, zw, rim ? "minecraft:yellow_stained_glass" : (x + y) % 2 == 0 ? "minecraft:orange_stained_glass" : "minecraft:yellow_stained_glass");
                put(out, x, y, zw + 1, "minecraft:shroomlight");
            }
        }
        put(out, 0, FLOOR + 13, 104, "minecraft:light[level=15]");
        put(out, 0, FLOOR + 6, 101, "minecraft:light[level=13]");
        // the exit: a dark oak door in a blackstone frame at the north end
        for (int x = -2; x <= 2; x++) for (int y = FLOOR + 1; y <= FLOOR + 4; y++) put(out, x, y, -6, "minecraft:polished_blackstone_bricks");
        put(out, 0, FLOOR + 1, -6, "minecraft:dark_oak_door[half=lower,facing=south,hinge=left]");
        put(out, 0, FLOOR + 2, -6, "minecraft:dark_oak_door[half=upper,facing=south,hinge=left]");
        for (int x = -1; x <= 1; x++) for (int z = -5; z <= -4; z++) put(out, x, FLOOR, z, "minecraft:crying_obsidian");
        for (int x = -1; x <= 1; x++) for (int z = -5; z <= -4; z++) put(out, x, FLOOR + 1, z, "minecraft:air");
        put(out, -2, FLOOR + 5, -5, "minecraft:soul_lantern[hanging=false]");
        put(out, 2, FLOOR + 5, -5, "minecraft:soul_lantern[hanging=false]");
        put(out, 0, FLOOR + 6, -4, "minecraft:light[level=14]");
        return out;
    }

    private static final String[] GLASS = {
            "minecraft:orange_stained_glass", "minecraft:light_blue_stained_glass", "minecraft:red_stained_glass",
            "minecraft:cyan_stained_glass", "minecraft:purple_stained_glass", "minecraft:yellow_stained_glass",
            "minecraft:lime_stained_glass", "minecraft:magenta_stained_glass", "minecraft:blue_stained_glass"};

    private static void put(Map<Long, BlockData> out, int x, int y, int z, String data) {
        out.put(key(x, y, z), Bukkit.createBlockData(data));
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static int kx(long k) { return (int) (k >> 38); }
    private static int kz(long k) { return (int) (k << 26 >> 38); }
    private static int ky(long k) { return (int) (k << 52 >> 52); }

    /** Places every block that differs from the plan; returns how many changed. Also re-dresses the banners. */
    private static int build(World w) {
        Map<Long, BlockData> plan = plan();
        int changed = 0;
        for (var e : plan.entrySet()) {
            long k = e.getKey();
            Block b = w.getBlockAt(kx(k), ky(k), kz(k));
            if (!b.getBlockData().matches(e.getValue())) {
                b.setBlockData(e.getValue(), false);
                changed++;
            }
        }
        for (int bay = -1; bay < BAYS; bay++) for (int s : new int[]{-1, 1}) dress(w.getBlockAt(s * 5, FLOOR + 8, cz(bay) + 5));
        return changed;
    }

    /** Red war banner: gold border, gold lozenge, black roundel (a Norse shield on cloth). */
    private static void dress(Block b) {
        if (!(b.getState() instanceof Banner banner)) return;
        if (banner.numberOfPatterns() == 4) return;
        banner.setPatterns(java.util.List.of(
                new Pattern(DyeColor.YELLOW, PatternType.RHOMBUS),
                new Pattern(DyeColor.BLACK, PatternType.CIRCLE),
                new Pattern(DyeColor.RED, PatternType.CURLY_BORDER),
                new Pattern(DyeColor.YELLOW, PatternType.BORDER)));
        banner.update(true, false);
    }
}
