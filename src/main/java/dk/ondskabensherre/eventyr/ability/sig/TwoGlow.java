package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Glowing outlines visible only to chosen players. Vanilla glowing is global, so the target gets a hidden glass
 * box display riding on it (glowing, coloured) that is shown to the viewers only: the outline renders through walls
 * for them and nobody else sees anything.
 */
final class TwoGlow {
    private TwoGlow() {}

    private record Mark(BlockDisplay box, Set<UUID> viewers, long[] until) {}

    private static final Map<UUID, Mark> MARKS = new HashMap<>();
    private static boolean ticking;

    /** Outlines {@code target} for {@code viewers} for {@code ticks} (refreshes and widens an existing mark). */
    static void mark(Collection<? extends Player> viewers, LivingEntity target, int ticks, Color color) {
        if (viewers.isEmpty() || !target.isValid()) return;
        long end = TwoFx.now() + ticks;
        Mark m = MARKS.get(target.getUniqueId());
        if (m == null || !m.box().isValid()) {
            if (MARKS.size() >= 48) return;
            float w = (float) target.getWidth() + 0.12f;
            float h = (float) target.getHeight() + 0.12f;
            BlockDisplay box = TwoFx.temp(target.getWorld().spawn(target.getLocation().add(0, target.getHeight(), 0), BlockDisplay.class, d -> {
                d.setPersistent(false);
                d.setVisibleByDefault(false);
                d.setBlock(Material.GLASS.createBlockData());
                d.setGlowing(true);
                d.setGlowColorOverride(color);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new Transformation(new Vector3f(-w / 2, -h - 0.06f, -w / 2), new Quaternionf(), new Vector3f(w, h, w), new Quaternionf()));
            }));
            target.addPassenger(box);
            m = new Mark(box, new HashSet<>(), new long[]{end});
            MARKS.put(target.getUniqueId(), m);
        } else {
            m.until()[0] = Math.max(m.until()[0], end);
            m.box().setGlowColorOverride(color);
        }
        for (Player v : viewers) {
            if (v.equals(target)) continue;
            if (m.viewers().add(v.getUniqueId())) v.showEntity(Eventyr.get(), m.box());
        }
        start();
    }

    static void clear(LivingEntity target) {
        Mark m = MARKS.remove(target.getUniqueId());
        if (m != null) TwoFx.kill(m.box());
    }

    private static void start() {
        if (ticking) return;
        ticking = true;
        TwoFx.loop(5, 5, i -> {
            long now = TwoFx.now();
            for (UUID id : new ArrayList<>(MARKS.keySet())) {
                Mark m = MARKS.get(id);
                var vehicle = m.box().getVehicle();
                if (m.until()[0] <= now || !m.box().isValid() || vehicle == null || !vehicle.isValid() || vehicle.isDead()) {
                    MARKS.remove(id);
                    TwoFx.kill(m.box());
                }
            }
            return !MARKS.isEmpty();
        }, () -> ticking = false);
    }

    static void shutdown() {
        for (Mark m : MARKS.values()) m.box().remove();
        MARKS.clear();
    }

    /** The shooter plus every online teammate in the same world. */
    static Collection<Player> team(Player p) {
        Collection<Player> out = new ArrayList<>();
        out.add(p);
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (!o.equals(p) && o.getWorld().equals(p.getWorld()) && dk.ondskabensherre.eventyr.util.Targets.teammates(p, o)) out.add(o);
        }
        return out;
    }
}
