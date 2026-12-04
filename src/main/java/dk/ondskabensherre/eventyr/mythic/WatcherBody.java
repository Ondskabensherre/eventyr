package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;

/** Nine private displays, 3.35 blocks tall. Visibility is disabled BEFORE the spawn packet can be sent. */
final class WatcherBody implements AutoCloseable {
    static final String TAG = "eventyr_watcher";
    final List<BlockDisplay> parts = new ArrayList<>();
    private final List<Vector3f> offsets = new ArrayList<>();
    private final Player viewer;
    private final float scale;
    Location feet;
    WatcherBody(Player p, Location at) { this(p,at,1); }
    WatcherBody(Player p, Location at, float scale) {
        viewer = p; feet = at.clone(); this.scale=scale;
        try {
            part(-.18, 1.72, -.10, .36, 1.05, .20, false, 0);
            part(-.19, 2.79, -.13, .38, .48, .26, false, -.18);
            part(-.14, 0, -.07, .105, 1.78, .14, false, -.035);
            part(.055, 0, -.07, .105, 1.78, .14, false, .035);
            part(-.34, .86, -.065, .09, 1.84, .13, false, -.07);
            part(.25, .86, -.065, .09, 1.84, .13, false, .07);
            part(-.105, 3.03, -.148, .055, .035, .025, true, 0);
            part(.045, 3.01, -.148, .055, .035, .025, true, 0);
            part(-.11, 2.67, -.075, .22, .20, .15, false, 0);
            move(at);
        } catch (RuntimeException ex) { close(); throw ex; }
    }
    private void part(double x, double y, double z, double sx, double sy, double sz, boolean eye, double tilt) {
        x*=scale;y*=scale;z*=scale;
        final double width=sx*scale,height=sy*scale,depth=sz*scale;
        BlockDisplay d = feet.getWorld().spawn(feet, BlockDisplay.class, e -> {
            e.setVisibleByDefault(false); e.setPersistent(false); e.addScoreboardTag(TAG);
            e.setBlock((eye ? Material.LIGHT_GRAY_CONCRETE : Material.BLACK_CONCRETE).createBlockData());
            e.setBrightness(new Display.Brightness(eye ? 9 : 0, 0)); e.setViewRange(5);
            e.setShadowRadius(0); e.setTeleportDuration(1);
            e.setTransformation(new Transformation(new Vector3f((float)-width/2,0,(float)-depth/2), new Quaternionf().rotateZ((float) tilt),
                    new Vector3f((float) width, (float) height, (float) depth), new Quaternionf()));
        });
        parts.add(d); offsets.add(new Vector3f((float)(x+width/2),(float)y,(float)(z+depth/2)));
        viewer.showEntity(Eventyr.get(), d);
    }
    void move(Location at) {
        feet = at.clone();
        double a = Math.toRadians(at.getYaw()+180);
        for (int i = 0; i < parts.size(); i++) {
            Vector3f v = offsets.get(i);
            Location part=at.clone().add(v.x * Math.cos(a) - v.z * Math.sin(a), v.y,
                    v.x * Math.sin(a) + v.z * Math.cos(a));
            part.setYaw(at.getYaw()+180);parts.get(i).teleport(part);
        }
    }
    void eyesOnly(boolean on) {
        for (int i = 0; i < parts.size(); i++) {
            if (i == 6 || i == 7) continue;
            if (on) viewer.hideEntity(Eventyr.get(), parts.get(i)); else viewer.showEntity(Eventyr.get(), parts.get(i));
        }
    }
    void show(Player p, boolean visible) {
        for(BlockDisplay d:parts)if(visible)p.showEntity(Eventyr.get(),d);else p.hideEntity(Eventyr.get(),d);
    }
    @Override public void close() { parts.forEach(org.bukkit.entity.Entity::remove); parts.clear(); offsets.clear(); }
}
