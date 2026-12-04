package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;

import java.util.HashSet;
import java.util.Set;

/**
 * The minigame world: an empty void world of its own (like eventyr_duels / eventyr_testing), so no game ever touches
 * the survival world. It is never saved (autosave off, unloaded with save=false): every arena is rebuilt from code
 * before each round and cleared to air when the match ends.
 */
final class MiniWorld {
    static final String NAME = "eventyr_minigames";
    private static World world;
    private static final Set<Chunk> TICKETS = new HashSet<>();

    private MiniWorld() {}

    static boolean owns(World w) { return w != null && NAME.equals(w.getName()); }
    static boolean owns(Location l) { return l != null && owns(l.getWorld()); }
    static boolean inside(Entity e) { return e != null && owns(e.getWorld()); }

    static World get() {
        if (world != null && Bukkit.getWorld(NAME) == world) return world;
        world = Bukkit.getWorld(NAME);
        if (world == null) {
            world = new WorldCreator(NAME).generateStructures(false).generator(new ChunkGenerator() {
                @Override public boolean shouldGenerateNoise() { return false; }
                @Override public boolean shouldGenerateSurface() { return false; }
                @Override public boolean shouldGenerateCaves() { return false; }
                @Override public boolean shouldGenerateDecorations() { return false; }
                @Override public boolean shouldGenerateMobs() { return false; }
                @Override public boolean shouldGenerateStructures() { return false; }
            }).createWorld();
        }
        if (world == null) throw new IllegalStateException("Could not create the minigame world");
        world.setAutoSave(false);
        world.setPVP(true);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.DO_MOB_LOOT, false);
        world.setGameRule(GameRule.DO_TILE_DROPS, false);
        world.setGameRule(GameRule.DO_ENTITY_DROPS, false);
        world.setGameRule(GameRule.FALL_DAMAGE, false);
        world.setGameRule(GameRule.SHOW_DEATH_MESSAGES, false);
        world.setTime(6000);
        world.setStorm(false);
        world.setThundering(false);
        world.setSpawnLocation(0, 140, 0);
        return world;
    }

    /** Keeps the chunks of an arena loaded while a match runs. */
    static void hold(World w, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            Chunk c = w.getChunkAt(cx, cz);
            c.addPluginChunkTicket(Eventyr.get());
            TICKETS.add(c);
        }
    }

    static void set(World w, int x, int y, int z, Material m) {
        Block b = w.getBlockAt(x, y, z);
        if (b.getType() != m) b.setType(m, false);
    }

    static void set(World w, int x, int y, int z, BlockData d) {
        w.getBlockAt(x, y, z).setBlockData(d, false);
    }

    /** Air in a box (end-of-match cleanup). */
    static void clear(World w, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            Block b = w.getBlockAt(x, y, z);
            if (!b.getType().isAir()) b.setType(Material.AIR, false);
        }
    }

    /** Unloads the world once no match runs and nobody is inside (never saved). */
    static void unloadIfIdle(boolean anyMatch) {
        World w = Bukkit.getWorld(NAME);
        if (w == null || anyMatch) return;
        for (Player p : w.getPlayers()) return;
        for (Entity e : w.getEntities()) e.remove();
        TICKETS.forEach(c -> c.removePluginChunkTicket(Eventyr.get()));
        TICKETS.clear();
        if (Bukkit.unloadWorld(w, false)) world = null;
    }

    static Location fallback() {
        return Bukkit.getWorlds().stream().filter(w -> !owns(w)).findFirst().orElseThrow().getSpawnLocation();
    }
}
