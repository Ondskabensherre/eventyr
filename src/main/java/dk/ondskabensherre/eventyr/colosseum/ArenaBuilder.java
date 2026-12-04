package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Places the arena in batches (a few thousand blocks per tick) from {@link ArenaShape}: full build, repair of the
 * fighting volume after a run, and the barrier dome on/off. Chunks are loaded asynchronously and held with plugin
 * chunk tickets only while a job needs them. Also chooses the site on first start.
 */
final class ArenaBuilder {

    private static final int EVALS_PER_TICK = 40_000;
    private static final int SETS_PER_TICK = 3_000;
    private static final Set<Material> STATEFUL = Set.of(Material.QUARTZ_STAIRS, Material.QUARTZ_PILLAR, Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE, Material.RED_WALL_BANNER, Material.YELLOW_WALL_BANNER, Material.POLISHED_BLACKSTONE_BRICK_SLAB);

    private interface Step {
        /** Does up to the budget of work; returns true when finished. */
        boolean run(int[] budget);
    }

    private final ArenaShape shape;
    private final Deque<Step> steps = new ArrayDeque<>();
    private final Set<Long> tickets = new HashSet<>();
    private BukkitTask task;

    ArenaBuilder(ArenaShape shape) {
        this.shape = shape;
    }

    boolean busy() {
        return !steps.isEmpty();
    }

    void cancel() {
        steps.clear();
        if (task != null) task.cancel();
        task = null;
        releaseTickets();
    }

    // ------------------------------------------------------------------ jobs

    /** Full build (idempotent): loads every chunk it touches, places everything, then the gate foundation. */
    void build(Runnable done) {
        List<ArenaShape.Box> boxes = shape.buildBoxes();
        load(boxes, () -> {
            for (ArenaShape.Box b : boxes) steps.add(boxStep(b, false));
            steps.add(budget -> { foundation(); return true; });
            steps.add(budget -> { releaseTickets(); done.run(); return true; });
            start();
        });
    }

    /** Restores the fighting volume exactly (removes barriers, leftover blocks, repairs damage). */
    void repair(Runnable done) {
        List<ArenaShape.Box> boxes = List.of(shape.interiorBox());
        load(boxes, () -> {
            steps.add(boxStep(boxes.getFirst(), true));
            steps.add(budget -> { releaseTickets(); done.run(); return true; });
            start();
        });
    }

    /** Puts the barrier dome up (only into air) or takes it down (only barriers). */
    void dome(boolean on, Runnable done) {
        int[] shell = shape.shell();
        int[] i = {0};
        steps.add(budget -> {
            World w = shape.world;
            while (i[0] < shell.length && budget[0] > 0) {
                int p = shell[i[0]++];
                int x = shape.cx + ArenaShape.unpackX(p), y = shape.floor + ArenaShape.unpackY(p), z = shape.cz + ArenaShape.unpackZ(p);
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block b = w.getBlockAt(x, y, z);
                if (on ? b.getType() == Material.AIR || b.getType() == Material.CAVE_AIR : b.getType() == Material.BARRIER) {
                    b.setType(on ? Material.BARRIER : Material.AIR, false);
                    budget[0] -= 1;
                }
            }
            return i[0] >= shell.length;
        });
        steps.add(budget -> { done.run(); return true; });
        start();
    }

    /** Synchronous dome removal for disable. */
    void domeOffNow() {
        World w = shape.world;
        for (int p : shape.shell()) {
            int x = shape.cx + ArenaShape.unpackX(p), y = shape.floor + ArenaShape.unpackY(p), z = shape.cz + ArenaShape.unpackZ(p);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() == Material.BARRIER) b.setType(Material.AIR, false);
        }
    }

    /** Sets one block now (brazier swap). */
    void set(Location l, BlockData data) {
        if (l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) l.getBlock().setBlockData(data, false);
    }

    private Step boxStep(ArenaShape.Box box, boolean repair) {
        int[] cur = {box.x0(), box.z0(), box.y0()};
        World w = shape.world;
        int minY = w.getMinHeight(), maxY = w.getMaxHeight() - 1;
        return budget -> {
            int evals = 0;
            while (budget[0] > 0 && evals < EVALS_PER_TICK) {
                if (cur[0] > box.x1()) return true;
                int dx = cur[0], dz = cur[1], ry = cur[2];
                if (++cur[2] > box.y1()) {
                    cur[2] = box.y0();
                    if (++cur[1] > box.z1()) { cur[1] = box.z0(); cur[0]++; }
                }
                evals++;
                int y = shape.floor + ry;
                if (y < minY || y > maxY) continue;
                BlockData exp = shape.at(dx, ry, dz);
                int x = shape.cx + dx, z = shape.cz + dz;
                if (exp == null) {
                    if (!repair) continue;
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() == Material.BARRIER) { b.setType(Material.AIR, false); budget[0]--; }
                    continue;
                }
                Block b = w.getBlockAt(x, y, z);
                Material m = b.getType();
                boolean same = exp.getMaterial() == Material.AIR ? m.isAir() : m == exp.getMaterial()
                        && (!STATEFUL.contains(m) || exp.matches(b.getBlockData()));
                if (same) continue;
                b.setBlockData(exp, false);
                budget[0]--;
            }
            return false;
        };
    }

    /** Fills air/fluid under the gate platform down to the ground so it never floats. */
    private void foundation() {
        World w = shape.world;
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                for (int y = shape.gy - 2; y > shape.gy - 16 && y > w.getMinHeight(); y--) {
                    Block b = w.getBlockAt(shape.gx + x, y, shape.gz + z);
                    if (!b.isPassable() && !b.isLiquid()) break;
                    b.setType(Material.STONE_BRICKS, false);
                }
            }
        }
    }

    private void start() {
        if (task != null) return;
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.ArenaBuilder").runTaskTimer(Eventyr.get(), () -> {
            int[] budget = {SETS_PER_TICK};
            while (!steps.isEmpty() && budget[0] > 0) {
                Step s = steps.peekFirst();
                boolean finished;
                try {
                    finished = s.run(budget);
                } catch (Throwable t) {
                    Eventyr.get().getLogger().warning("Colosseum build step failed: " + t);
                    finished = true;
                }
                if (!finished) break;
                steps.pollFirst();
            }
            if (steps.isEmpty() && task != null) {
                task.cancel();
                task = null;
            }
        }, 1L, 1L);
    }

    // ------------------------------------------------------------------ chunks

    private void load(List<ArenaShape.Box> boxes, Runnable then) {
        Set<Long> need = new HashSet<>();
        for (ArenaShape.Box b : boxes) {
            for (int x = (shape.cx + b.x0()) >> 4; x <= (shape.cx + b.x1()) >> 4; x++)
                for (int z = (shape.cz + b.z0()) >> 4; z <= (shape.cz + b.z1()) >> 4; z++) need.add(chunkKey(x, z));
        }
        int[] left = {need.size()};
        World w = shape.world;
        for (long k : need) {
            int x = (int) (k >> 32), z = (int) k;
            w.getChunkAtAsync(x, z, true, chunk -> {
                if (tickets.add(k)) w.addPluginChunkTicket(x, z, Eventyr.get());
                if (--left[0] == 0) then.run();
            });
        }
    }

    void releaseTickets() {
        World w = shape.world;
        for (long k : tickets) w.removePluginChunkTicket((int) (k >> 32), (int) k, Eventyr.get());
        tickets.clear();
    }

    /** Holds the arena chunks loaded for a whole run. */
    void hold() {
        int r = (int) Math.ceil(ArenaShape.ISLAND_R);
        for (int x = (shape.cx - r) >> 4; x <= (shape.cx + r) >> 4; x++)
            for (int z = (shape.cz - r) >> 4; z <= (shape.cz + r) >> 4; z++) {
                long k = chunkKey(x, z);
                if (tickets.add(k)) shape.world.addPluginChunkTicket(x, z, Eventyr.get());
            }
    }

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    // ------------------------------------------------------------------ site

    /**
     * Picks the arena site: 650-900 blocks from spawn inside the border, the ground gate on land if possible.
     * Loads candidate chunks asynchronously; calls {@code done} on the main thread.
     */
    static void chooseSite(World w, ColosseumDef def, Consumer<Store.Site> done) {
        Location spawn = w.getSpawnLocation();
        long seed = w.getSeed();
        double base = ((seed >>> 7) % 3600) / 10.0;
        List<double[]> cand = new ArrayList<>();
        int lo = def.location.min_distance, hi = Math.max(lo, def.location.max_distance);
        for (int i = 0; i < 12; i++) {
            double a = Math.toRadians(base + i * 30);
            double d = lo + (i % 3) * (hi - lo) / 2.0;
            cand.add(new double[]{spawn.getX() + Math.cos(a) * d, spawn.getZ() + Math.sin(a) * d});
        }
        tryCandidate(w, def, cand, 0, done);
    }

    private static void tryCandidate(World w, ColosseumDef def, List<double[]> cand, int i, Consumer<Store.Site> done) {
        boolean last = i >= cand.size() - 1;
        int cx = (int) Math.floor(cand.get(i)[0]), cz = (int) Math.floor(cand.get(i)[1]);
        int gx = cx + def.location.gate_offset, gz = cz;
        WorldBorder border = w.getWorldBorder();
        double half = border.getSize() / 2 - 120;
        Location bc = border.getCenter();
        boolean inside = Math.abs(cx - bc.getX()) < half && Math.abs(cz - bc.getZ()) < half
                && Math.abs(gx - bc.getX()) < half && Math.abs(gz - bc.getZ()) < half;
        if (!inside && !last) {
            tryCandidate(w, def, cand, i + 1, done);
            return;
        }
        w.getChunkAtAsync(gx >> 4, gz >> 4, true, gateChunk -> w.getChunkAtAsync(cx >> 4, cz >> 4, true, centerChunk -> {
            int gy = w.getHighestBlockYAt(gx, gz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Material top = w.getBlockAt(gx, gy, gz).getType();
            boolean wet = top == Material.WATER || top == Material.LAVA || top == Material.ICE || top == Material.PACKED_ICE
                    || top == Material.BLUE_ICE || top == Material.KELP_PLANT || top == Material.SEAGRASS;
            if (wet && !last) {
                tryCandidate(w, def, cand, i + 1, done);
                return;
            }
            int ground = w.getHighestBlockYAt(cx, cz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            int floor = Math.max(def.location.floor_y, ground + def.location.clearance_above_terrain);
            floor = Math.min(floor, w.getMaxHeight() - ArenaShape.TOP - 8);
            done.accept(new Store.Site(w.getName(), cx, floor, cz, gx, gy, gz));
        }));
    }
}
