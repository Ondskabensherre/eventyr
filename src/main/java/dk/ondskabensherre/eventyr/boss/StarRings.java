package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.Rig;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.LivingEntity;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Starwarden's three tilted rings of glowing stones orbiting its chest plus a spinning star over its head
 * (19 displays). The displays sit at the boss's feet; the orbit lives in their transformations, updated every
 * other tick with interpolation so the motion is smooth on the client.
 */
final class StarRings extends BossBody {

    private static final int PER_RING = 6;
    private static final Material[] STONES = {Material.GOLD_BLOCK, Material.QUARTZ_BLOCK, Material.GLOWSTONE};
    private static final float[][] TILT = {{0.35f, 0f}, {-0.6f, 0.5f}, {1.2f, -0.3f}};
    private static final float[] RADIUS = {1.0f, 1.25f, 1.5f};
    private static final float[] SPEED = {0.07f, -0.05f, 0.04f};

    private final float scale;
    private final List<BlockDisplay> stones = new ArrayList<>();
    private ItemDisplay star;
    private float pace = 1f;
    private double turn;

    StarRings(LivingEntity boss, float scale) {
        super(boss);
        this.scale = scale;
    }

    @Override
    void tick(long age) {
        if (star == null || !star.isValid() || star.getWorld() != boss.getWorld()) {
            remove();
            spawn();
        }
        Location feet = boss.getLocation();
        feet.setYaw(0);
        feet.setPitch(0);
        star.teleport(feet);
        for (BlockDisplay d : stones) d.teleport(feet);
        if (age % 2 != 0) return;
        turn += 2 * pace;
        float cy = (float) (boss.getHeight() * 0.55);
        for (int r = 0; r < 3; r++) {
            for (int j = 0; j < PER_RING; j++) {
                BlockDisplay d = stones.get(r * PER_RING + j);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(2);
                d.setTransformationMatrix(stone(r, j, cy));
            }
        }
        star.setInterpolationDelay(0);
        star.setInterpolationDuration(2);
        star.setTransformationMatrix(new Matrix4f().translate(0, (float) boss.getHeight() + 0.6f * scale / 3.5f, 0)
                .rotateY((float) (turn * 0.12)).scale(1.4f * scale / 3.5f));
    }

    @Override
    void phase(int index, boolean enraged) {
        pace = 1f + index * 0.45f + (enraged ? 0.6f : 0f);
    }

    @Override
    int displays() {
        return stones.size() + (star == null ? 0 : 1);
    }

    @Override
    void remove() {
        stones.forEach(BlockDisplay::remove);
        stones.clear();
        if (star != null) star.remove();
        star = null;
    }

    private Matrix4f stone(int ring, int j, float cy) {
        float s = 0.55f * scale / 3.5f;
        double angle = turn * SPEED[ring] + 2 * Math.PI * j / PER_RING;
        return new Matrix4f().translate(0, cy, 0).rotateX(TILT[ring][0]).rotateZ(TILT[ring][1]).rotateY((float) angle)
                .translate(RADIUS[ring] * scale, 0, 0).rotateY((float) (angle * 2)).translate(-s / 2, -s / 2, -s / 2).scale(s);
    }

    private void spawn() {
        Location feet = boss.getLocation();
        feet.setYaw(0);
        feet.setPitch(0);
        float cy = (float) (boss.getHeight() * 0.55);
        for (int r = 0; r < 3; r++) {
            for (int j = 0; j < PER_RING; j++) {
                Matrix4f m = stone(r, j, cy);
                Material mat = STONES[r];
                stones.add(feet.getWorld().spawn(feet, BlockDisplay.class, d -> {
                    d.setPersistent(false);
                    d.addScoreboardTag(Rig.TAG);
                    d.setBlock(mat.createBlockData());
                    d.setBrightness(new Display.Brightness(15, 15));
                    d.setTeleportDuration(2);
                    d.setViewRange(3f);
                    d.setTransformationMatrix(m);
                }));
            }
        }
        star = feet.getWorld().spawn(feet, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(Rig.TAG);
            d.setItemStack(new ItemStack(Material.NETHER_STAR));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(2);
            d.setViewRange(3f);
        });
    }
}
