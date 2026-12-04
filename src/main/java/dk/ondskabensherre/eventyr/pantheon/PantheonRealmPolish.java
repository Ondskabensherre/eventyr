package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Keys;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.persistence.PersistentDataType;

/** Idempotent upgrade for already generated Pantheon arenas. At most 384 block visits per tick. */
final class PantheonRealmPolish {
    private static final NamespacedKey VERSION = Keys.key("pantheon_realm75");
    private final Map<Long, List<PantheonPlan.Stroke>> chunks = new HashMap<>();
    private Chunk current;
    private List<PantheonPlan.Stroke> strokes;
    private int stroke, x, y, z;

    PantheonRealmPolish() {
        for (var s : PantheonRealmPlan.build())
            for (int cx = s.x() >> 4; cx <= s.xx() >> 4; cx++)
                for (int cz = s.z() >> 4; cz <= s.zz() >> 4; cz++)
                    chunks.computeIfAbsent(PantheonGenerator.key(cx, cz), k -> new ArrayList<>()).add(s);
    }

    void tick(World world, int age) {
        if (!PantheonModule.owns(world)) return;
        if (current != null && (current.getWorld() != world || !current.isLoaded())) current = null;
        if (current == null) {
            if (age % 20 != 0) return;
            // Enumerating loaded chunks does not request generation or hold plugin chunk tickets.
            for (Chunk chunk : world.getLoadedChunks()) {
                var list = chunks.get(PantheonGenerator.key(chunk.getX(), chunk.getZ()));
                if (list != null && !chunk.getPersistentDataContainer().has(VERSION, PersistentDataType.BYTE)) {
                    current = chunk; strokes = list; stroke = 0; rewind(); break;
                }
            }
        }
        if (current == null) return;
        for (int budget = 0; budget < 384 && current != null; budget++) {
            var s = strokes.get(stroke);
            var block = world.getBlockAt(x, y, z);
            Material material = Material.valueOf(s.material());
            if (block.getType() != material) block.setType(material, false);
            if (++y <= s.yy()) continue;
            y = s.y();
            if (++z <= Math.min(s.zz(), (current.getZ() << 4) + 15)) continue;
            z = Math.max(s.z(), current.getZ() << 4);
            if (++x <= Math.min(s.xx(), (current.getX() << 4) + 15)) continue;
            if (++stroke < strokes.size()) rewind();
            else {
                current.getPersistentDataContainer().set(VERSION, PersistentDataType.BYTE, (byte) 1);
                current = null; strokes = null;
            }
        }
    }

    private void rewind() {
        var s = strokes.get(stroke);
        x = Math.max(s.x(), current.getX() << 4); y = s.y(); z = Math.max(s.z(), current.getZ() << 4);
    }

    void close() { current = null; strokes = null; }
}
