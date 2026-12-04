package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ore.OreModule;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deepsight Sonar: a pulse expands from the player over 8 ticks (the scan follows the visible ring, a shell per
 * tick, so the work is spread out), then the most valuable ores found glow through the walls for a few seconds.
 * The glowing markers are visible only to the user.
 */
final class Sonar {
    private Sonar() {}

    private record Ore(String name, int value, Color glow) {}

    private record Found(Block block, Ore ore, double dist) {}

    private static Ore classify(Material m) {
        OreModule.Ore custom = OreModule.Ore.of(m);
        if (custom != null) return new Ore(custom.display, 3 + custom.tier, Color.fromRGB(custom.color.value()));
        if (m == Material.ANCIENT_DEBRIS) return new Ore("Ancient Debris", 10, Color.fromRGB(0xB0703C));
        String n = m.name();
        if (!n.endsWith("_ORE")) return null;
        if (n.contains("DIAMOND")) return new Ore("Diamond", 9, Color.fromRGB(0x5DECF5));
        if (n.contains("EMERALD")) return new Ore("Emerald", 8, Color.fromRGB(0x17DD62));
        if (n.contains("GOLD")) return new Ore("Gold", 6, Color.fromRGB(0xFCEE4B));
        if (n.contains("REDSTONE")) return new Ore("Redstone", 5, Color.fromRGB(0xFF2A2A));
        if (n.contains("LAPIS")) return new Ore("Lapis", 5, Color.fromRGB(0x3A6BFF));
        if (n.contains("IRON")) return new Ore("Iron", 4, Color.fromRGB(0xE8B898));
        if (n.contains("QUARTZ")) return new Ore("Quartz", 3, Color.fromRGB(0xF2ECE4));
        if (n.contains("COPPER")) return new Ore("Copper", 3, Color.fromRGB(0xE8804F));
        if (n.contains("COAL")) return new Ore("Coal", 2, Color.fromRGB(0x9A9A9A));
        return new Ore(n.charAt(0) + n.substring(1, n.length() - 4).toLowerCase(java.util.Locale.ROOT).replace('_', ' '), 3, Color.WHITE);
    }

    static boolean ping(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        int radius = (int) Math.max(4, Math.min(20, ctx.num("radius", 14)));
        int duration = (int) Math.max(40, Math.min(400, ctx.num("duration", 160)));
        int marks = (int) Math.max(1, Math.min(24, ctx.num("marks", 20)));
        Location c = p.getLocation();
        World w = c.getWorld();
        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        int lo = Math.max(w.getMinHeight(), cy - radius), hi = Math.min(w.getMaxHeight() - 1, cy + radius);
        List<Found> found = new ArrayList<>();
        int steps = 8;
        GFx.sound(c, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.6f);
        GFx.sound(c, Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.9f);
        Color cyan = Color.fromRGB(0x5FE8FF);
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || !p.getWorld().equals(w)) return false;
            double rIn = radius * t / (double) steps, rOut = radius * (t + 1) / (double) steps;
            double in2 = t == 0 ? -1 : rIn * rIn, out2 = rOut * rOut;
            int r = (int) Math.ceil(rOut);
            for (int x = -r; x <= r; x++) {
                int bx = cx + x;
                for (int z = -r; z <= r; z++) {
                    int bz = cz + z;
                    if (!w.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                    for (int y = Math.max(lo - cy, -r); y <= Math.min(hi - cy, r); y++) {
                        double d2 = x * x + y * y + z * z;
                        if (d2 <= in2 || d2 > out2) continue;
                        Block b = w.getBlockAt(bx, cy + y, bz);
                        Ore ore = classify(b.getType());
                        if (ore != null) found.add(new Found(b, ore, Math.sqrt(d2)));
                    }
                }
            }
            // the visible pulse: a ring at waist height plus a fainter one above and below
            Location mid = p.getLocation().add(0, 1, 0);
            int pts = 10 + (int) (rOut * 2.5);
            for (int k = 0; k < pts; k++) {
                double a = Math.PI * 2 * k / pts;
                GFx.dust(mid.clone().add(Math.cos(a) * rOut, 0, Math.sin(a) * rOut), cyan, 1.3f, 1, 0);
            }
            if (t % 2 == 0) GFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.4f, 0.8f + t * 0.15f);
            if (t + 1 < steps) return true;
            reveal(p, found, marks, duration);
            return false;
        }, null);
        return true;
    }

    private static void reveal(Player p, List<Found> found, int marks, int duration) {
        found.sort(Comparator.comparingInt((Found f) -> -f.ore().value()).thenComparingDouble(Found::dist));
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Found f : found) counts.merge(f.ore().name(), 1, Integer::sum);
        if (found.isEmpty()) {
            GFx.bar(p, "Sonar: nothing but stone around here", 0xA0C8D0);
            GFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            return;
        }
        List<BlockDisplay> shown = new ArrayList<>();
        for (int i = 0; i < Math.min(marks, found.size()); i++) {
            Found f = found.get(i);
            Location at = f.block().getLocation();
            BlockDisplay d = GFx.temp(at.getWorld().spawn(at, BlockDisplay.class, e -> {
                e.setPersistent(false);
                e.setVisibleByDefault(false);
                e.setBlock(f.block().getBlockData());
                e.setBrightness(new Display.Brightness(15, 15));
                e.setTransformation(new Transformation(new Vector3f(0.03f), new Quaternionf(), new Vector3f(0.94f), new Quaternionf()));
                e.setGlowing(true);
                e.setGlowColorOverride(f.ore().glow());
            }));
            p.showEntity(Eventyr.get(), d);
            shown.add(d);
        }
        StringBuilder s = new StringBuilder("Sonar: ");
        int n = 0;
        for (Map.Entry<String, Integer> en : counts.entrySet()) {
            if (n++ >= 5) break;
            if (n > 1) s.append(" · ");
            s.append(en.getValue()).append(' ').append(en.getKey());
        }
        GFx.bar(p, s.toString(), 0x8FF0FF);
        GFx.sound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f);
        Location c = p.getLocation().add(0, 1, 0);
        c.getWorld().spawnParticle(Particle.GLOW, c, 12, 0.6, 0.6, 0.6, 0.02);
        GFx.later(duration, () -> shown.forEach(GFx::kill));
    }
}
