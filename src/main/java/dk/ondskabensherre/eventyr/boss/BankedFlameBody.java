package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.MobAbility;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/** Veyr's visible shoulder plates, broken heat-halo and posed blade. Eight non-persistent displays. */
final class BankedFlameBody extends BossBody {
    private final List<BlockDisplay> parts = new ArrayList<>();
    private int windup, remaining, release;
    private boolean low;

    BankedFlameBody(LivingEntity boss) {
        super(boss);
        for (Material m : List.of(Material.CUT_COPPER, Material.CUT_COPPER, Material.ORANGE_STAINED_GLASS,
                Material.ORANGE_STAINED_GLASS, Material.OCHRE_FROGLIGHT, Material.BLACKSTONE,
                Material.SMOOTH_QUARTZ, Material.CUT_COPPER)) {
            parts.add(boss.getWorld().spawn(boss.getLocation(), BlockDisplay.class, d -> {
                d.setPersistent(false);
                d.addScoreboardTag(dk.ondskabensherre.eventyr.mob.Rig.TAG);
                d.setBlock(m.createBlockData());
                d.setTeleportDuration(1);
                d.setInterpolationDuration(2);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setViewRange(1.5f);
            }));
        }
    }

    @Override
    void tick(long age) {
        float progress = windup == 0 ? 0 : 1 - remaining / (float) windup;
        if (remaining > 0) remaining--;
        if (release > 0) release--;
        pose(0, -0.65f, 2.1f, -0.15f, 0.5f, 0.32f, 0.5f, 0);
        pose(1, 0.3f, 2.1f, -0.15f, 0.5f, 0.32f, 0.5f, 0);
        pose(2, -0.8f, 2.5f, -0.4f, 0.15f, 1.1f, 0.15f, -0.4f);
        pose(3, 0.65f, 2.5f, -0.4f, 0.15f, 1.1f, 0.15f, 0.4f);
        pose(4, -0.2f, 3.6f, -0.4f, 0.4f, 0.15f, 0.15f, 0);
        float angle = release > 0 ? -1.4f : low ? -0.9f : 0.2f + progress * 0.6f;
        pose(5, 0.7f, low ? 1.1f : 1.8f, 0.25f, 0.12f, 0.8f, 0.12f, angle);
        pose(6, 0.7f, low ? 1.65f : 2.35f, 0.25f, 0.18f, 1.5f, 0.12f, angle);
        pose(7, 0.4f, low ? 1.7f : 2.4f, 0.25f, 0.75f, 0.12f, 0.2f, angle);
    }

    private void pose(int i, float x, float y, float z, float sx, float sy, float sz, float angle) {
        BlockDisplay d = parts.get(i);
        Location at = boss.getLocation();
        d.teleport(at);
        d.setInterpolationDelay(0);
        d.setTransformationMatrix(new Matrix4f().rotateY((float) Math.toRadians(-at.getYaw()))
                .translate(x, y, z).rotateX(angle).scale(sx, sy, sz));
    }

    @Override
    void windup(MobAbility ability, int ticks) {
        remaining = windup = ticks;
        low = "nether_kiln_thrust".equals(ability.id);
        String tell = switch (ability.id) {
            case "nether_measured_cut" -> "Measured Cut - step aside";
            case "nether_kiln_thrust" -> "Kiln Thrust - sidestep the low blade";
            case "nether_returning_cut" -> "Returning Cut - the blue line strikes twice";
            default -> "Last Measure - two bells, then punish";
        };
        for (var p : boss.getWorld().getNearbyPlayers(boss.getLocation(), 48))
            p.sendActionBar(Component.text(tell, NamedTextColor.GOLD));
    }

    @Override
    void release(MobAbility ability) {
        remaining = windup = 0;
        release = 6;
    }

    @Override
    void cancel() {
        remaining = windup = release = 0;
    }

    @Override
    int displays() { return parts.size(); }

    @Override
    void remove() {
        parts.forEach(BlockDisplay::remove);
        parts.clear();
    }
}
