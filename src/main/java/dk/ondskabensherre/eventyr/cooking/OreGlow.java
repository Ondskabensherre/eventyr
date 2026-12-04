package dk.ondskabensherre.eventyr.cooking;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The ore-glow buff: glowing block displays that only the buff owner can see, so nearby ores show through walls.
 * At most {@link #MAX} per player, rebuilt only when the set of ores in range changes.
 */
final class OreGlow {

    private static final int MAX = 10;
    private static final Set<Material> ORES = EnumSet.noneOf(Material.class);

    static {
        for (Material m : Material.values()) {
            if (m.isBlock() && !m.isLegacy() && (m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS)) ORES.add(m);
        }
    }

    private final CookingModule module;
    private final Map<UUID, List<BlockDisplay>> shown = new HashMap<>();
    private final Map<UUID, List<Long>> shownAt = new HashMap<>();

    OreGlow(CookingModule module) {
        this.module = module;
    }

    /** Rescans the area around the player and updates the glowing outlines. */
    void update(Player p, int radius) {
        Location c = p.getLocation();
        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        List<Block> found = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) continue;
                for (int y = -radius; y <= radius; y++) {
                    if (x * x + y * y + z * z > radius * radius) continue;
                    Block b = p.getWorld().getBlockAt(cx + x, cy + y, cz + z);
                    if (ORES.contains(b.getType())) found.add(b);
                }
            }
        }
        found.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0.5, 0.5).distanceSquared(c)));
        if (found.size() > MAX) found = found.subList(0, MAX);
        List<Long> keys = new ArrayList<>();
        for (Block b : found) keys.add(b.getBlockKey());
        List<Long> old = shownAt.get(p.getUniqueId());
        List<BlockDisplay> list = shown.get(p.getUniqueId());
        if (old != null && old.equals(keys) && list != null && list.stream().allMatch(Entity::isValid)) return;
        clear(p);
        List<BlockDisplay> fresh = new ArrayList<>();
        for (Block b : found) fresh.add(spawn(p, b));
        shown.put(p.getUniqueId(), fresh);
        shownAt.put(p.getUniqueId(), keys);
    }

    private BlockDisplay spawn(Player p, Block b) {
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        Material type = b.getType();
        BlockDisplay d = p.getWorld().spawn(at, BlockDisplay.class, e -> {
            e.setBlock(type.createBlockData());
            e.setGlowing(true);
            e.setGlowColorOverride(color(type));
            e.setPersistent(false);
            e.setVisibleByDefault(false);
            e.setInvulnerable(true);
            e.setTransformation(new Transformation(new Vector3f(-0.49f, -0.49f, -0.49f), new Quaternionf(),
                    new Vector3f(0.98f, 0.98f, 0.98f), new Quaternionf()));
        });
        p.showEntity(module.plugin(), d);
        return d;
    }

    void clear(Player p) {
        List<BlockDisplay> list = shown.remove(p.getUniqueId());
        shownAt.remove(p.getUniqueId());
        if (list != null) for (BlockDisplay d : list) d.remove();
    }

    void clearAll() {
        for (List<BlockDisplay> list : shown.values()) for (BlockDisplay d : list) d.remove();
        shown.clear();
        shownAt.clear();
    }

    private static Color color(Material m) {
        String n = m.name();
        if (n.contains("DIAMOND")) return Color.fromRGB(0x4AEDD9);
        if (n.contains("EMERALD")) return Color.fromRGB(0x17DD62);
        if (n.contains("LAPIS")) return Color.fromRGB(0x3A5FCD);
        if (n.contains("REDSTONE")) return Color.fromRGB(0xFF2A2A);
        if (n.contains("GOLD")) return Color.fromRGB(0xFFD83A);
        if (n.contains("IRON")) return Color.fromRGB(0xE0B9A0);
        if (n.contains("COPPER")) return Color.fromRGB(0xE8814A);
        if (n.contains("COAL")) return Color.fromRGB(0x9A9A9A);
        if (n.contains("QUARTZ")) return Color.fromRGB(0xF4EEE4);
        if (n.contains("ANCIENT")) return Color.fromRGB(0xB07A5A);
        return Color.WHITE;
    }
}
