package dk.ondskabensherre.eventyr.mythic;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A physical chain for the Chain of the Hellgate: real link models (pack add-on tools/pack_addons/hellgate.py) laid
 * along a curve every tick, alternate links turned 90 degrees like a real chain, an optional sickle hook on the end.
 *
 * <p>Links keep their true size: a short curve shows few links (the rest are parked, scale 0), a long one shows them
 * all and stretches them up to {@link #MAX_STRETCH} before gaps open. Every display is a temporary, owned MFx entity
 * (removed on end, death, quit, world change, unload and disable). One holder can never have more than
 * {@link #PLAYER_CAP} chain displays alive at once.
 */
final class HellChain {
    /** Model length of one link along +Z at scale 1, and how much of it the next link overlaps. */
    private static final double LINK_LEN = 0.75, PITCH = 0.78;
    private static final double MAX_STRETCH = 2.0;
    static final int PLAYER_CAP = 96;
    private static final Map<UUID, Integer> LIVE = new HashMap<>();

    /** A point on the chain for t in [0, 1] (0 = anchor, 1 = tip). */
    interface Curve {
        Location at(double t);
    }

    final Player owner;
    private final List<ItemDisplay> links = new ArrayList<>();
    private final boolean[] shown;
    private final ItemDisplay hook;
    final float size;
    private boolean removed;
    /** Roll added to every link (twists the chain while it spins). */
    double twist;

    private HellChain(Player owner, Location at, int count, float size, boolean withHook) {
        this.owner = owner;
        this.size = size;
        int room = Math.max(0, PLAYER_CAP - LIVE.getOrDefault(owner.getUniqueId(), 0));
        int want = Math.min(count, Math.max(0, room - (withHook ? 1 : 0)));
        Location park = MFx.flat0(at);
        for (int i = 0; i < want; i++) links.add(display(owner, park, "link"));
        shown = new boolean[links.size()];
        hook = withHook && room > want ? display(owner, park, "hook") : null;
        LIVE.merge(owner.getUniqueId(), links.size() + (hook == null ? 0 : 1), Integer::sum);
    }

    /** A new chain of up to {@code count} links (fewer when the holder's chain budget is spent). */
    static HellChain of(Player owner, Location at, int count, float size, boolean withHook) {
        return new HellChain(owner, at, count, size, withHook);
    }

    static ItemStack art(String name) {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr:hellgate_" + name));
        return stack;
    }

    /** One owned model display, hidden (scale 0) until posed. */
    static ItemDisplay display(Player owner, Location at, String name) {
        ItemDisplay d = MFx.own(owner, MFx.item(MFx.flat0(at), art(name), 0f));
        d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        d.setViewRange(3f);
        d.setShadowRadius(0f);
        d.setShadowStrength(0f);
        d.setBrightness(new Display.Brightness(15, 15));
        d.setTeleportDuration(1);
        return d;
    }

    int capacity() { return links.size(); }

    boolean alive() { return !removed; }

    /** Pitch between link centres at this size, in blocks. */
    double pitch() { return LINK_LEN * size * PITCH; }

    /** Longest curve this chain covers before gaps open. */
    double reach() { return links.size() * pitch() * MAX_STRETCH; }

    /** Arc length of {@code c}, sampled. */
    static double length(Curve c) {
        double len = 0;
        Location prev = c.at(0);
        for (int i = 1; i <= 10; i++) {
            Location next = c.at(i / 10.0);
            len += next.distance(prev);
            prev = next;
        }
        return len;
    }

    /**
     * Lays the chain along {@code c}: as many links as its length needs, each centred on the curve, pointing along
     * it and turned 90 degrees from its neighbour. The hook sits on the tip pointing the way the chain runs.
     */
    void pose(Curve c) {
        if (removed) return;
        int n = links.size();
        if (n == 0) return;
        // arc-length table, so links are evenly spaced even where the curve coils tightly
        final int samples = 24;
        double[] cum = new double[samples + 1];
        Location prev = c.at(0);
        for (int k = 1; k <= samples; k++) {
            Location next = c.at(k / (double) samples);
            cum[k] = cum[k - 1] + next.distance(prev);
            prev = next;
        }
        double len = cum[samples];
        double pitch = pitch();
        int show = (int) Math.min(n, Math.max(1, Math.ceil(len / pitch)));
        double stretch = Math.max(1, Math.min(MAX_STRETCH, len / (n * pitch)));
        // links fill the curve from the tip backwards, so a short chain is still hooked at its end
        for (int i = 0; i < n; i++) {
            ItemDisplay d = links.get(i);
            if (!d.isValid()) continue;
            if (i >= show) {
                if (shown[i]) {
                    shown[i] = false;
                    d.teleport(MFx.flat0(c.at(0)));
                    MFx.shape(d, new Vector3f(), new Quaternionf(), new Vector3f(0f), 1);
                }
                continue;
            }
            double t = paramAt(cum, len * (1 - (i + 0.5) / show));
            Location at = c.at(t);
            Vector dir = c.at(Math.min(1, t + 0.02)).toVector().subtract(c.at(Math.max(0, t - 0.02)).toVector());
            Quaternionf q = facing(dir).rotateZ((float) ((i % 2 == 0 ? 0 : Math.PI / 2) + twist));
            d.teleport(MFx.flat0(at));
            MFx.shape(d, new Vector3f(), q, new Vector3f(size, size, (float) (size * stretch)), shown[i] ? 1 : 0);
            shown[i] = true;
        }
        if (hook != null && hook.isValid()) {
            Location tip = c.at(1);
            Vector dir = tip.toVector().subtract(c.at(0.94).toVector());
            float hs = size * 1.7f;
            // the collar sits a little past the last link
            Vector off = dir.lengthSquared() > 1e-6 ? dir.clone().normalize().multiply(hs * 0.12) : new Vector();
            hook.teleport(MFx.flat0(tip.clone().add(off)));
            MFx.shape(hook, new Vector3f(), facing(dir), new Vector3f(hs), 1);
        }
    }

    /** The curve parameter at arc length {@code s}, from the table built in {@link #pose}. */
    private static double paramAt(double[] cum, double s) {
        int samples = cum.length - 1;
        if (s <= 0) return 0;
        for (int k = 1; k <= samples; k++) {
            if (cum[k] >= s) {
                double seg = cum[k] - cum[k - 1];
                double f = seg < 1e-9 ? 0 : (s - cum[k - 1]) / seg;
                return (k - 1 + f) / samples;
            }
        }
        return 1;
    }

    /** Rotation that turns model +Z onto {@code dir} and keeps model +Y as close to world up as possible. */
    static Quaternionf facing(Vector dir) {
        if (dir.lengthSquared() < 1e-8) return new Quaternionf();
        Vector f = dir.clone().normalize();
        float yaw = (float) Math.atan2(f.getX(), f.getZ());
        float pitch = (float) -Math.asin(Math.max(-1, Math.min(1, f.getY())));
        return new Quaternionf().rotateY(yaw).rotateX(pitch);
    }

    /** Shrinks every display away over {@code ticks} and frees the holder's budget. */
    void fade(int ticks) {
        if (removed) return;
        removed = true;
        release();
        for (ItemDisplay d : links) Cine.fadeOut(d, ticks);
        if (hook != null) Cine.fadeOut(hook, ticks);
    }

    void remove() {
        if (removed) return;
        removed = true;
        release();
        for (ItemDisplay d : links) MFx.remove(d);
        if (hook != null) MFx.remove(hook);
    }

    private void release() {
        int used = links.size() + (hook == null ? 0 : 1);
        LIVE.computeIfPresent(owner.getUniqueId(), (k, v) -> v - used <= 0 ? null : v - used);
    }

    static void clear() { LIVE.clear(); }

    // ------------------------------------------------------------------ curves

    /**
     * The everyday chain shape from {@code a} to {@code b}: a sag in the middle (gravity, more when slack) and a
     * sideways bow {@code bend} (the trailing belly of a whip), both zero at the ends.
     */
    static Curve span(Location a, Location b, double sag, Vector bend) {
        Location a0 = a.clone(), b0 = b.clone();
        Vector d = b0.toVector().subtract(a0.toVector());
        Vector bow = bend == null ? new Vector() : bend.clone();
        return t -> {
            double belly = 4 * t * (1 - t);
            return a0.clone().add(d.clone().multiply(t)).add(0, -sag * belly, 0).add(bow.clone().multiply(Math.sin(Math.PI * t) * (1 - t * 0.35)));
        };
    }

    /**
     * A chain from {@code a} that runs to {@code target} and coils its last {@code coil} fraction around it: a
     * tightening helix of {@code turns} turns, radius {@code radius}, spinning with {@code phase}.
     */
    static Curve wrap(Location a, Location target, double height, double radius, double coil, double turns, double phase, double sag) {
        Location a0 = a.clone();
        Location bottom = target.clone().add(0, height * 0.15, 0);
        Vector flat = bottom.toVector().subtract(a0.toVector()).setY(0);
        if (flat.lengthSquared() < 1e-4) flat = new Vector(1, 0, 0);
        flat.normalize();
        double start = Math.atan2(-flat.getZ(), -flat.getX());
        Location entry = bottom.clone().add(Math.cos(start) * radius, 0, Math.sin(start) * radius);
        Vector d = entry.toVector().subtract(a0.toVector());
        double split = 1 - coil;
        return t -> {
            if (t <= split) {
                double u = t / split;
                return a0.clone().add(d.clone().multiply(u)).add(0, -sag * 4 * u * (1 - u), 0);
            }
            double u = (t - split) / coil;
            double ang = start + phase + u * turns * Math.PI * 2;
            double r = radius * (1 - u * 0.15);
            return bottom.clone().add(Math.cos(ang) * r, u * height * 0.7, Math.sin(ang) * r);
        };
    }
}
