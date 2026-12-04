package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Fight-owned props; every allocation shares the body's 24-display budget. */
final class WProps {
    private WProps() {}

    static org.bukkit.entity.ItemDisplay item(WorldBossFight f, Location at, String model) {
        if (f.displayRoom() <= 0) return null;
        org.bukkit.inventory.ItemStack stack = new org.bukkit.inventory.ItemStack(Material.PAPER);
        stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, net.kyori.adventure.key.Key.key("eventyr", model));
        org.bukkit.entity.ItemDisplay d = at.getWorld().spawn(at, org.bukkit.entity.ItemDisplay.class, x -> {
            x.setItemStack(stack); x.setPersistent(false); x.addScoreboardTag(WorldBossModule.TAG);
            x.setBillboard(Display.Billboard.CENTER);
            x.setBrightness(new Display.Brightness(15, 15)); x.setTeleportDuration(1); x.setViewRange(4f);
        });
        f.track(d); return d;
    }

    static BlockDisplay block(WorldBossFight f, Location at, Material material, float size) {
        if (f.displayRoom() <= 0) return null;
        Location flat = at.clone(); flat.setYaw(0); flat.setPitch(0);
        BlockDisplay d = at.getWorld().spawn(flat, BlockDisplay.class, x -> {
            x.setPersistent(false);
            x.addScoreboardTag(WorldBossModule.TAG);
            x.setBlock(material.createBlockData());
            x.setBrightness(new Display.Brightness(15, 15));
            x.setTeleportDuration(1); x.setInterpolationDuration(2); x.setViewRange(4f);
            x.setTransformationMatrix(new Matrix4f().translate(-size / 2, -size / 2, -size / 2).scale(size));
        });
        f.track(d);
        return d;
    }

    static void beam(BlockDisplay d, Location from, Location to, float thickness) {
        if (d == null || !d.isValid()) return;
        Vector v = to.toVector().subtract(from.toVector());
        float len = (float) Math.max(0.001, v.length());
        Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0, 0, 1),
                new Vector3f((float) v.getX(), (float) v.getY(), (float) v.getZ()).normalize());
        Location flat = from.clone(); flat.setYaw(0); flat.setPitch(0);
        d.teleport(flat);
        d.setInterpolationDelay(0);
        d.setTransformationMatrix(new Matrix4f().rotate(rotation).translate(-thickness / 2, -thickness / 2, 0).scale(thickness, thickness, len));
    }
}
