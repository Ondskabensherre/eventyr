package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.generator.ChunkGenerator;

import java.util.Random;

/** A small, dedicated void world: no player terrain or Colosseum blocks are borrowed. */
final class DuelArena {
    static final String WORLD = "eventyr_duels";
    static final int FLOOR = 96;
    private World world;

    World prepare() {
        if (world == null) {
            world = Bukkit.getWorld(WORLD);
            if (world == null) world = new WorldCreator(WORLD).generateStructures(false).generator(new ChunkGenerator() {
                @Override public boolean shouldGenerateNoise() { return false; }
                @Override public boolean shouldGenerateSurface() { return false; }
                @Override public boolean shouldGenerateCaves() { return false; }
                @Override public boolean shouldGenerateDecorations() { return false; }
                @Override public boolean shouldGenerateMobs() { return false; }
                @Override public boolean shouldGenerateStructures() { return false; }
                @Override
                public ChunkData generateChunkData(World w, Random random, int x, int z, BiomeGrid biomes) {
                    return createChunkData(w);
                }
            }).createWorld();
            if (world == null) throw new IllegalStateException("Could not create the duel world");
            world.setPVP(true);
            world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            world.setGameRule(GameRule.DO_FIRE_TICK, false);
            world.setGameRule(GameRule.MOB_GRIEFING, false);
            world.setGameRule(GameRule.KEEP_INVENTORY, true);
            world.setTime(6000);
            world.setStorm(false);
            world.setThundering(false);
            world.setSpawnLocation(0, FLOOR + 9, -25);
        }
        // Repair between matches, including temporary terrain left by abilities. Never reset player inventories.
        for (var e : world.getEntities()) if (!(e instanceof org.bukkit.entity.Player)) e.remove();
        for (int x = -27; x <= 27; x++) for (int z = -27; z <= 27; z++) {
            for (int y = FLOOR - 1; y <= FLOOR + 18; y++) {
                Material m = Material.AIR;
                int edge = Math.max(Math.abs(x), Math.abs(z));
                if (y == FLOOR - 1 && edge <= 23) m = Material.BEDROCK;
                if (y == FLOOR && edge <= 23) {
                    m = edge == 23 || x == 0 || z == 0 ? Material.CHISELED_POLISHED_BLACKSTONE : Material.POLISHED_DEEPSLATE;
                    if (Math.abs(x) <= 2 && Math.abs(z) <= 2) m = Material.GILDED_BLACKSTONE;
                    if (Math.abs(x) == 12 && Math.abs(z) <= 1) m = Material.SEA_LANTERN;
                }
                if (edge == 24 && y >= FLOOR && y <= FLOOR + 5) m = Material.TINTED_GLASS;
                if (edge == 25 && y == FLOOR + 7) m = Material.POLISHED_BLACKSTONE_BRICKS;
                if (edge == 26 && y >= FLOOR + 7 && y <= FLOOR + 9) m = Material.TINTED_GLASS;
                if (edge == 24 && y == FLOOR + 8) m = Material.GLASS;
                if (edge == 24 && y == FLOOR + 7) m = Material.SEA_LANTERN;
                if (world.getBlockAt(x, y, z).getType() != m) world.getBlockAt(x, y, z).setType(m, false);
            }
        }
        return world;
    }

    Location start(boolean first) { return new Location(world, first ? -12.5 : 12.5, FLOOR + 1, 0.5, first ? -90 : 90, 0); }
    Location balcony() { return new Location(world, 0.5, FLOOR + 9, -24.5, 0, 20); }

    /** Only the private Watcher match calls this; finish restores the six existing floor lights. */
    static void watcherLights(World world, boolean on) {
        if (world == null || !WORLD.equals(world.getName())) return;
        for (int x : new int[]{-12,12}) for (int z=-1;z<=1;z++)
            world.getBlockAt(x,FLOOR,z).setType(on?Material.SEA_LANTERN:Material.POLISHED_DEEPSLATE,false);
    }

    static boolean owns(Location at) { return at != null && at.getWorld() != null && WORLD.equals(at.getWorld().getName()); }

    static boolean contains(Location at, boolean spectator) {
        if (!owns(at)) return false;
        double limit = spectator ? 26.5 : 23.5;
        return Math.abs(at.getX()) <= limit && Math.abs(at.getZ()) <= limit
                && at.getY() >= FLOOR + (spectator ? 7 : 1) && at.getY() <= FLOOR + (spectator ? 18 : 16);
    }
}
