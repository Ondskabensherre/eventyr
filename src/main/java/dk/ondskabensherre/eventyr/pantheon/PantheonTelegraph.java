package dk.ondskabensherre.eventyr.pantheon;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.Component;

/** One warning stream per cast, shared by all viewers; no entities, terrain writes or chunk requests. */
final class PantheonTelegraph {
    private static final Map<Object, TelegraphGeometry.Samples> CACHE = new WeakHashMap<>();

    static Sound cue(PantheonGod god) {
        return switch (god) {
            case HEL -> Sound.BLOCK_AMETHYST_BLOCK_RESONATE;
            case THOR, ZEUS -> Sound.BLOCK_RESPAWN_ANCHOR_CHARGE;
            case POSEIDON -> Sound.BLOCK_CONDUIT_AMBIENT_SHORT;
            case ANUBIS -> Sound.BLOCK_BELL_RESONATE;
            case RA -> Sound.BLOCK_BEACON_POWER_SELECT;
            default -> Sound.BLOCK_NOTE_BLOCK_HAT;
        };
    }

    static void windup(PantheonGod god, Location at, List<Player> viewers) {
        for (Player p : viewers) p.playSound(at, cue(god), .75f, .7f);
    }

    static void countdown(String move, int elapsed, int duration, List<Player> viewers) {
        String label = move + " - " + Math.max(0, duration - elapsed) / 20.0 + "s";
        for (Player p : viewers) p.sendActionBar(Component.text(label));
    }

    static void draw(PantheonGod god, Location home, Object key, double x, double z, double radius,
                     TelegraphGeometry.Area area, int elapsed, int duration, List<Player> viewers) {
        TelegraphGeometry.Samples marks = CACHE.computeIfAbsent(key, k -> TelegraphGeometry.sample(x, z, radius, area));
        double progress = Math.clamp(elapsed / (double) duration, 0, 1);
        // Theme at lock-on, amber in the second half, scarlet in the final quarter. Shape also fills over time.
        int color = progress < .5 ? god.color : progress < .75 ? 0xFFBA52 : 0xFF4864;
        int fill = (int) Math.ceil(marks.fill().size() * progress);
        List<Location> edges = new ArrayList<>(), fills = new ArrayList<>();
        for (var mark : marks.edge()) { Location at = ground(home, mark); if (at != null) edges.add(at); }
        for (int i = 0; i < fill; i++) { Location at = ground(home, marks.fill().get(i)); if (at != null) fills.add(at); }
        boolean flood = god == PantheonGod.POSEIDON && key instanceof GodShape shape
                && shape.kind() == GodShape.Kind.CIRCLE && shape.a() == 34;
        for (Player p : viewers) {
            for (var at : edges) PantheonAtmosphere.dust(p, at, flood && at.getY() >= home.getY() + 2.4 ? 0x75F7BE : color, 1.25f);
            for (var at : fills) PantheonAtmosphere.dust(p, at, flood && at.getY() >= home.getY() + 2.4 ? 0x75F7BE : color, .8f);
            // Two final beats are per cast, not per sample; 2-5 players hear the same timing.
            if (elapsed == duration - 12 || elapsed == duration - 4)
                p.playSound(new Location(home.getWorld(), x, home.getY(), z), Sound.BLOCK_NOTE_BLOCK_HAT, .65f, 1.5f);
        }
    }

    static void draw(PantheonGod god, Location home, GodShape shape, int elapsed, int duration, List<Player> viewers) {
        draw(god, home, shape, shape.x(), shape.z(), Math.max(shape.a(), shape.b()) * 1.5 + 1,
                shape::contains, elapsed, duration, viewers);
    }

    static void refuge(Location at, List<Player> viewers) {
        for (Player p : viewers) for (int i = 0; i < 24; i++) {
            double a = i * Math.PI / 12;
            PantheonAtmosphere.dust(p, at.clone().add(Math.cos(a) * 2, .2, Math.sin(a) * 2), 0x75F7BE, 1.0f);
        }
    }

    private static Location ground(Location home, TelegraphGeometry.Point mark) {
        // Only the actual fighting disk is relevant. Check loaded chunks before looking up platform height.
        if (Math.hypot(mark.x() - home.getX(), mark.z() - home.getZ()) > 35.5) return null;
        int x = (int) Math.floor(mark.x()), z = (int) Math.floor(mark.z());
        if (!home.getWorld().isChunkLoaded(x >> 4, z >> 4)) return null;
        double y = home.getY() + .14;
        for (int h = 0; h <= 3; h++)
            if (home.getWorld().getBlockAt(x, home.getBlockY() + h, z).getType().isSolid()) y = home.getBlockY() + h + 1.14;
        return new Location(home.getWorld(), mark.x(), y, mark.z());
    }
}
