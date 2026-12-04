package dk.ondskabensherre.eventyr.immortal;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * The ground ASCENSION lifts: a square of cells, each a few blocks deep. Blocks are only ever moved, never destroyed:
 * every block is recorded (in memory and in plugins/Eventyr/immortal_restore.txt) before it is set to air, and put
 * back exactly when the cell comes down, on module disable, or on the next enable after a crash.
 * Never touched: block entities (chests, beds, signs, spawners...), unbreakable blocks, liquids and anything touching
 * them, the Colosseum, the area round world spawn, and chunks players have lived in for more than an hour.
 * All work is spread over ticks with a time budget.
 */
final class Terrain {

    private static final long INHABITED_LIMIT = 72_000L;

    /** One moved block. */
    record Rec(int x, int y, int z, BlockData data) {}

    /** One cell of the grid. */
    static final class Cell {
        final int ix, iz, x0, z0;
        final List<Rec> recs = new ArrayList<>();
        boolean skip;
        BlockData face;
        double top;
        int bottom = Integer.MAX_VALUE;
        boolean lifted, restored;
        Display display;

        Cell(int ix, int iz, int x0, int z0) {
            this.ix = ix;
            this.iz = iz;
            this.x0 = x0;
            this.z0 = z0;
        }

        boolean hasGround() {
            return !skip && face != null;
        }
    }

    final World world;
    final int minX, minZ, size, n, depth, aimY;
    final List<Cell> cells = new ArrayList<>();
    private int scanCell, scanCol, liftCell;
    private boolean scanned;
    private long movedBlocks;

    Terrain(World world, int centreX, int centreZ, int aimY, int cellSize, int perSide, int depth) {
        this.world = world;
        this.size = cellSize;
        this.n = perSide;
        this.depth = depth;
        this.aimY = aimY;
        this.minX = centreX - cellSize * perSide / 2;
        this.minZ = centreZ - cellSize * perSide / 2;
        for (int iz = 0; iz < n; iz++) for (int ix = 0; ix < n; ix++) cells.add(new Cell(ix, iz, minX + ix * size, minZ + iz * size));
        // centre first: the lift and the fall run outward like a wave
        double mid = (n - 1) / 2.0;
        cells.sort(Comparator.comparingDouble(c -> Math.hypot(c.ix - mid, c.iz - mid)));
    }

    boolean scanned() {
        return scanned;
    }

    long moved() {
        return movedBlocks;
    }

    // ------------------------------------------------------------------ scan

    /** Scans columns until {@code budgetNs} is used up. True when the whole square is scanned. */
    boolean scan(long budgetNs) {
        long until = System.nanoTime() + budgetNs;
        while (scanCell < cells.size()) {
            Cell c = cells.get(scanCell);
            if (scanCol == 0) c.skip = excluded(c);
            if (!c.skip) {
                while (scanCol < size * size) {
                    column(c, c.x0 + scanCol % size, c.z0 + scanCol / size);
                    scanCol++;
                    if (System.nanoTime() > until) return false;
                }
                finish(c);
            }
            scanCell++;
            scanCol = 0;
            if (System.nanoTime() > until) break;
        }
        if (scanCell >= cells.size()) scanned = true;
        return scanned;
    }

    private boolean excluded(Cell c) {
        double protect = Eventyr.get().getConfig().getDouble("mythics.heliarch_protected_radius", 64);
        Location spawn = world.getSpawnLocation();
        for (int k = 0; k < 5; k++) {
            int x = k == 4 ? c.x0 + size / 2 : c.x0 + (k % 2) * (size - 1);
            int z = k == 4 ? c.z0 + size / 2 : c.z0 + (k / 2) * (size - 1);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
            Chunk ch = world.getChunkAt(x >> 4, z >> 4);
            if (ch.getInhabitedTime() > INHABITED_LIMIT) return true;
            if (Math.hypot(spawn.getX() - x, spawn.getZ() - z) < protect) return true;
            for (int y = aimY - 16; y <= aimY + 24; y += 8) {
                if (ColosseumModule.protects(new Location(world, x, y, z))) return true;
            }
        }
        // item frames and paintings (map walls) pop off a lifted block; leave such cells alone
        return !world.getNearbyEntities(new org.bukkit.util.BoundingBox(c.x0 - 1, aimY - 24, c.z0 - 1, c.x0 + size + 1, aimY + 24, c.z0 + size + 1),
                x -> x instanceof org.bukkit.entity.Hanging).isEmpty();
    }

    private final Map<BlockData, Integer> faces = new HashMap<>();
    private double topSum;
    private int topCount;

    private void column(Cell c, int x, int z) {
        int maxY = world.getMaxHeight() - 1, minY = world.getMinHeight() + 1;
        int y = Math.max(minY, Math.min(maxY, aimY + 16));
        Block b = world.getBlockAt(x, y, z);
        if (ground(b)) {
            for (int i = 0; i < 24 && y < maxY && ground(world.getBlockAt(x, y + 1, z)); i++) y++;
        } else {
            int i = 0;
            while (i < 40 && y > minY && !ground(world.getBlockAt(x, y, z))) { y--; i++; }
            if (!ground(world.getBlockAt(x, y, z))) return;
        }
        if (y >= maxY) return;
        Block top = world.getBlockAt(x, y, z);
        if (!removable(top)) return;
        // plants, snow layers and the like resting on the ground go with it
        for (int k = 1; k <= 2; k++) {
            Block a = world.getBlockAt(x, y + k, z);
            Material m = a.getType();
            if (m.isAir() || m.isSolid() || !removable(a)) break;
            c.recs.add(new Rec(x, y + k, z, a.getBlockData()));
        }
        int taken = 0;
        for (int d = 0; d < depth; d++) {
            Block g = world.getBlockAt(x, y - d, z);
            if (!removable(g)) break;
            c.recs.add(new Rec(x, y - d, z, g.getBlockData()));
            c.bottom = Math.min(c.bottom, y - d);
            taken++;
        }
        if (taken == 0) return;
        faces.merge(top.getBlockData(), 1, Integer::sum);
        topSum += y + 1;
        topCount++;
    }

    private void finish(Cell c) {
        if (topCount >= size * size / 4) {
            c.face = faces.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
            c.top = topSum / topCount;
        } else {
            c.recs.clear();
            c.skip = true;
        }
        faces.clear();
        topSum = 0;
        topCount = 0;
    }

    /** Solid terrain the scan stops on (tree trunks, leaves and block entities are looked through). */
    private static boolean ground(Block b) {
        Material m = b.getType();
        if (!m.isSolid() || Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m)) return false;
        return !(b.getState(false) instanceof TileState);
    }

    /** A block this effect may move: no block entity, no liquid nearby, breakable, not a bed. */
    private static boolean removable(Block b) {
        Material m = b.getType();
        if (m.isAir() || m == Material.WATER || m == Material.LAVA || m.getHardness() < 0) return false;
        if (Tag.BEDS.isTagged(m) || Tag.ALL_SIGNS.isTagged(m) || Tag.DOORS.isTagged(m) || m == Material.BUBBLE_COLUMN) return false;
        BlockData d = b.getBlockData();
        if (d instanceof Waterlogged w && w.isWaterlogged()) return false;
        if (b.getState(false) instanceof TileState) return false;
        for (BlockFace f : new BlockFace[]{BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block n = b.getRelative(f);
            if (!b.getWorld().isChunkLoaded(n.getX() >> 4, n.getZ() >> 4)) return false;   // never load a chunk for a look
            Material o = n.getType();
            if (o == Material.WATER || o == Material.LAVA || o == Material.BUBBLE_COLUMN) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ lift

    /** Moves the next cells out of the world until the budget is used; {@code each} gets every cell as it empties. */
    boolean lift(long budgetNs, java.util.function.Consumer<Cell> each) {
        long until = System.nanoTime() + budgetNs;
        while (liftCell < cells.size()) {
            Cell c = cells.get(liftCell++);
            if (!c.hasGround()) continue;
            for (java.util.Iterator<Rec> it = c.recs.iterator(); it.hasNext(); ) {
                Rec r = it.next();
                Block b = world.getBlockAt(r.x, r.y, r.z);
                // mined or replaced since the scan: leave it alone (else it would come back as a dupe, or a chest be deleted)
                if (!b.getBlockData().equals(r.data)) { it.remove(); continue; }
                b.setType(Material.AIR, false);
            }
            movedBlocks += c.recs.size();
            c.lifted = true;
            each.accept(c);
            if (System.nanoTime() > until) break;
        }
        return liftCell >= cells.size();
    }

    // ------------------------------------------------------------------ restore

    /** Puts one cell back (bottom up), lifting anything in its holes (mobs, players, dropped loot) onto the surface first. */
    void restore(Cell c) {
        if (!c.lifted || c.restored) return;
        c.restored = true;
        double topY = c.top + 0.05;
        for (Entity e : world.getNearbyEntities(new org.bukkit.util.BoundingBox(c.x0, c.bottom - 1, c.z0, c.x0 + size, topY + 0.5, c.z0 + size))) {
            // passengers move with their vehicle (a plain teleport does not move a mount that carries a rider)
            if (e instanceof Display || e.getVehicle() != null || e.getLocation().getY() >= topY) continue;
            e.teleport(e.getLocation().add(0, topY - e.getLocation().getY() + 0.1, 0), io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
        put(world, c.recs);
    }

    /** Restores every lifted cell at once (disable, or the end of the effect). */
    void restoreAll() {
        for (Cell c : cells) restore(c);
    }

    boolean allRestored() {
        for (Cell c : cells) if (c.lifted && !c.restored) return false;
        return true;
    }

    private static void put(World w, List<Rec> recs) {
        List<Rec> sorted = new ArrayList<>(recs);
        sorted.sort(Comparator.comparingInt(Rec::y));
        for (Rec r : sorted) {
            Block b = w.getBlockAt(r.x, r.y, r.z);
            Material now = b.getType();
            if (b.getBlockData().equals(r.data)) continue;
            if (!now.isAir() && now != Material.WATER && now != Material.LAVA && now != Material.FIRE && now != Material.SOUL_FIRE) {
                b.breakNaturally(); // something placed into the hole meanwhile: it drops, the ground comes back
            }
            b.setBlockData(r.data, false);
        }
    }

    // ------------------------------------------------------------------ crash journal

    static Path journal() {
        return Eventyr.get().getDataPath().resolve("immortal_restore.txt");
    }

    /** Writes every block of the square (async from a snapshot), so a crash can never lose ground. */
    void writeJournal() {
        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append("w ").append(world.getName()).append('\n');
        for (Cell c : cells) {
            for (Rec r : c.recs) sb.append("b ").append(r.x).append(' ').append(r.y).append(' ').append(r.z).append(' ')
                    .append(r.data.getAsString()).append('\n');
        }
        String text = sb.toString();
        Runnable write = () -> {
            synchronized (Terrain.class) {
                try {
                    Path f = journal();
                    Files.createDirectories(f.getParent());
                    Path tmp = f.resolveSibling("immortal_restore.txt.tmp");
                    Files.writeString(tmp, text, StandardCharsets.UTF_8);
                    Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Eventyr.get().getLogger().log(Level.WARNING, "Could not write immortal_restore.txt", e);
                }
            }
        };
        if (Eventyr.get().isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.immortal.Terrain").runTaskAsynchronously(Eventyr.get(), write);
        else write.run();
    }

    /** Deletes the journal (everything is back). Synchronous so a later async write can never resurrect it. */
    static void clearJournal() {
        synchronized (Terrain.class) {
            try {
                Files.deleteIfExists(journal());
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not delete immortal_restore.txt", e);
            }
        }
    }

    /**
     * Replays a journal left by a crash: every recorded block whose spot is not already that block is put back.
     * Returns the number of blocks restored; the journal is deleted afterwards.
     */
    static int recover() {
        Path f = journal();
        if (!Files.exists(f)) return 0;
        List<String> lines;
        synchronized (Terrain.class) {
            try {
                lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.SEVERE, "Could not read immortal_restore.txt; keeping it", e);
                return 0;
            }
        }
        World w = null;
        List<Rec> recs = new ArrayList<>();
        for (String l : lines) {
            try {
                if (l.startsWith("w ")) w = Bukkit.getWorld(l.substring(2).trim());
                else if (l.startsWith("b ")) {
                    String[] p = l.split(" ", 5);
                    recs.add(new Rec(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]), Bukkit.createBlockData(p[4])));
                }
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().warning("Skipping a bad restore line: " + l);
            }
        }
        if (w == null) {
            Eventyr.get().getLogger().severe("immortal_restore.txt names a world that is not loaded; keeping it for later");
            return 0;
        }
        put(w, recs);
        clearJournal();
        return recs.size();
    }
}
