package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;

/** Narrow access to the existing cinematic toolkit for temporary world-event scenery. */
public final class WorldEventFx {
    private WorldEventFx() {}

    public static BlockDisplay block(Location at, Material material, float x, float y, float z, int rgb) {
        return MFx.block(at, material, x, y, z, org.bukkit.Color.fromRGB(rgb));
    }

    public static void remove(Entity entity) { MFx.remove(entity); }

    public static void ring(Location at, double radius, int points, int rgb) {
        MFx.ring(at, radius, points, p -> MFx.dust(p, rgb, 1.5f, 1, 0));
    }

    public static void impact(Location at, int rgb) {
        CombatFx.burst(at, rgb);
        MFx.quake(at, 32, 3);
        MFx.sound(at, org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.65f);
        MFx.sound(at, org.bukkit.Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 0.7f);
    }

    /** Animate an already budgeted crater fragment; no extra entities and no terrain changes. */
    public static void land(BlockDisplay display, Location from, Location to) {
        Location start = from.clone(), finish = to.clone();
        MFx.start(MFx.projectile(null, () -> display.getLocation(), age -> {
            if (!display.isValid() || !start.isChunkLoaded() || !finish.isChunkLoaded()) return false;
            double t = Math.min(1, age / 10.0);
            Location at = start.clone().add(finish.toVector().subtract(start.toVector()).multiply(t));
            at.add(0, Math.sin(t * Math.PI) * 1.1, 0);
            if (!at.isChunkLoaded()) return false;
            display.teleport(at);
            return age < 10;
        }));
    }

    /** The existing portal scenery contracts into its seal over eight ticks; event close remains the backstop. */
    public static void collapse(java.util.List<Entity> scenery, Location center) {
        java.util.List<Entity> parts = java.util.List.copyOf(scenery);
        java.util.Map<BlockDisplay, org.bukkit.util.Transformation> shapes = new java.util.HashMap<>();
        java.util.Map<BlockDisplay, Location> positions = new java.util.HashMap<>();
        for (Entity entity : parts) {
            if (entity instanceof BlockDisplay d) { shapes.put(d, d.getTransformation()); positions.put(d, d.getLocation()); }
            else remove(entity);
        }
        MFx.start(new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age >= 8 || !center.isChunkLoaded() || shapes.keySet().stream().noneMatch(Entity::isValid)) return false;
                float scale = 1 - age / 8f;
                for (var entry : shapes.entrySet()) {
                    BlockDisplay d = entry.getKey();
                    if (!d.isValid()) continue;
                    Location pos = positions.get(d);
                    Location at = center.clone().add(pos.toVector().subtract(center.toVector()).multiply(scale));
                    if (!at.isChunkLoaded()) return false;
                    d.teleport(at);
                    var shape = entry.getValue();
                    MFx.shape(d, new org.joml.Vector3f(shape.getTranslation()).mul(scale), shape.getLeftRotation(),
                            new org.joml.Vector3f(shape.getScale()).mul(scale), 2);
                }
                return true;
            }
            @Override public void end() { parts.forEach(WorldEventFx::remove); }
        });
    }
}
