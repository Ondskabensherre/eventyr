package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * Journal of temporary blocks (the ghost ship's barrier deck) in plugins/Eventyr/boss2_blocks.yml, so a crash or a
 * kill mid-fight never leaves them in the world: on enable every listed block that is still the placed one is put
 * back to what it was.
 */
final class TempBlocks {

    private final Map<String, String[]> open = new LinkedHashMap<>();
    private boolean dirty;

    void add(Block b, BlockData original) {
        open.put(key(b), new String[]{original.getAsString(), b.getBlockData().getAsString()});
        dirty = true;
    }

    void remove(Block b) {
        if (open.remove(key(b)) != null) dirty = true;
    }

    /** Puts back every block left by an earlier run (called on enable). */
    void restoreLeftovers() {
        Path f = file();
        if (!Files.exists(f)) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
        int n = 0;
        for (String line : y.getStringList("blocks")) {
            String[] p = line.split("\\|", 3);
            String[] pos = p[0].split(";");
            if (p.length != 3 || pos.length != 4) continue;
            World w = Bukkit.getWorld(pos[0]);
            if (w == null) continue;
            try {
                Block b = w.getBlockAt(Integer.parseInt(pos[1]), Integer.parseInt(pos[2]), Integer.parseInt(pos[3]));
                if (b.getBlockData().getAsString().equals(p[2])) {
                    b.setBlockData(Bukkit.createBlockData(p[1]), false);
                    n++;
                }
            } catch (IllegalArgumentException ignored) {
                // a malformed line: skip it
            }
        }
        open.clear();
        dirty = true;
        flush(false);
        if (n > 0) Eventyr.get().getLogger().info("boss2: restored " + n + " temporary block(s) left by an earlier fight");
    }

    void flush(boolean async) {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        List<String> lines = new ArrayList<>();
        open.forEach((k, v) -> lines.add(k + "|" + v[0] + "|" + v[1]));
        y.set("blocks", lines);
        String text = y.saveToString();
        Runnable write = () -> {
            try {
                Files.createDirectories(file().getParent());
                Files.writeString(file(), text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not save boss2_blocks.yml", e);
            }
        };
        if (async && Eventyr.get().isEnabled()) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss2.TempBlocks").runTaskAsynchronously(Eventyr.get(), write);
        else write.run();
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private static Path file() {
        return Eventyr.get().getDataPath().resolve("boss2_blocks.yml");
    }
}
