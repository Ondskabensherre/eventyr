package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.Rig;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Voidcoil's body: a skull of four displays on the (invisible) phantom head and 17 tapering segments laid along the
 * path the head flew, each turned along the path. 21 displays, moved every tick with client interpolation.
 */
final class Serpent extends BossBody {

    private static final int SEGMENTS = 17;

    private final float k;
    private final List<BlockDisplay> head = new ArrayList<>();
    private final List<BlockDisplay> body = new ArrayList<>();
    private final ArrayDeque<Vector> path = new ArrayDeque<>();
    private final double spacing;
    private boolean spawned;

    Serpent(LivingEntity boss, float scale) {
        super(boss);
        this.k = scale / 6f;
        this.spacing = 2.2 * k;
    }

    @Override
    void tick(long age) {
        Location h = center();
        if (!spawned || !valid()) {
            remove();
            spawn(h);
        }
        Vector now = h.toVector();
        Vector first = path.peekFirst();
        if (first == null || first.distanceSquared(now) > 36) resetPath(h);
        else if (first.distanceSquared(now) > 0.06) {
            path.addFirst(now);
            while (path.size() > SEGMENTS * 12) path.removeLast();
        }
        for (BlockDisplay d : head) d.teleport(h);
        place();
    }

    @Override
    int displays() {
        return head.size() + body.size();
    }

    @Override
    void remove() {
        head.forEach(BlockDisplay::remove);
        body.forEach(BlockDisplay::remove);
        head.clear();
        body.clear();
        spawned = false;
    }

    private Location center() {
        Location l = boss.getLocation().add(0, boss.getHeight() / 2, 0);
        l.setYaw(boss.getLocation().getYaw());
        l.setPitch(Math.max(-60, Math.min(60, boss.getLocation().getPitch())));
        return l;
    }

    private boolean valid() {
        for (BlockDisplay d : head) if (!d.isValid() || d.getWorld() != boss.getWorld()) return false;
        for (BlockDisplay d : body) if (!d.isValid()) return false;
        return true;
    }

    private void spawn(Location h) {
        Color eye = Color.fromRGB(0xC77DFF);
        head.add(display(h, Material.OBSIDIAN.createBlockData(), box(-1.6f, -1.1f, -1.8f, 3.2f, 2.2f, 3.6f), false, null));
        head.add(display(h, Material.CRYING_OBSIDIAN.createBlockData(), box(-1.3f, -1.7f, -0.3f, 2.6f, 0.6f, 2.7f), true, null));
        head.add(display(h, Material.PEARLESCENT_FROGLIGHT.createBlockData(), box(-1.25f, 0.15f, 1.55f, 0.6f, 0.4f, 0.4f), true, eye));
        head.add(display(h, Material.PEARLESCENT_FROGLIGHT.createBlockData(), box(0.65f, 0.15f, 1.55f, 0.6f, 0.4f, 0.4f), true, eye));
        for (int i = 0; i < SEGMENTS; i++) {
            float s = (float) (3.0 - 2.1 * i / (SEGMENTS - 1));
            boolean vein = i % 3 == 2;
            BlockData b = (i == SEGMENTS - 1 ? Material.AMETHYST_BLOCK : vein ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN).createBlockData();
            body.add(display(h, b, box(-s / 2, -s * 0.4f, -s * 0.65f, s, s * 0.8f, s * 1.3f), vein, null));
        }
        resetPath(h);
        spawned = true;
    }

    private Matrix4f box(float x, float y, float z, float w, float hgt, float d) {
        return new Matrix4f().scale(k).translate(x, y, z).scale(w, hgt, d);
    }

    private BlockDisplay display(Location at, BlockData data, Matrix4f m, boolean lit, Color glow) {
        return at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(Rig.TAG);
            d.setBlock(data);
            d.setTeleportDuration(2);
            d.setViewRange(4f);
            d.setTransformationMatrix(m);
            if (lit) d.setBrightness(new Display.Brightness(15, 15));
            if (glow != null) {
                d.setGlowing(true);
                d.setGlowColorOverride(glow);
            }
        });
    }

    /** Lays the path out straight behind the head (spawn, teleports). */
    private void resetPath(Location h) {
        path.clear();
        Vector back = h.getDirection().multiply(-0.5);
        Vector p = h.toVector();
        for (int i = 0; i < SEGMENTS * 5 * spacing + 4; i++) {
            path.addLast(p.clone());
            p.add(back);
        }
    }

    private void place() {
        Iterator<Vector> it = path.iterator();
        if (!it.hasNext()) return;
        Vector prev = it.next();
        double walked = 0, nextAt = spacing * 1.3;
        int seg = 0;
        Vector lastDir = boss.getLocation().getDirection();
        while (seg < body.size()) {
            Vector cur;
            if (it.hasNext()) cur = it.next();
            else cur = prev.clone().add(lastDir.clone().multiply(-spacing));
            Vector step = cur.clone().subtract(prev);
            double len = step.length();
            if (len > 1e-4) lastDir = step.clone().multiply(-1 / len);
            while (seg < body.size() && walked + len >= nextAt) {
                double t = len < 1e-4 ? 0 : (nextAt - walked) / len;
                Vector pos = prev.clone().add(step.clone().multiply(t));
                Location l = pos.toLocation(boss.getWorld());
                l.setDirection(lastDir);
                body.get(seg).teleport(l);
                seg++;
                nextAt += spacing;
            }
            walked += len;
            prev = cur;
        }
    }
}
