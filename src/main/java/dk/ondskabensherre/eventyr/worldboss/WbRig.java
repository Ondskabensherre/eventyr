package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * Optional rigged body for a world boss: when {@code rigs/<bossId>.json} ships in the jar and
 * {@code dk.ondskabensherre.eventyr.rig.RigModule} is loaded, the boss uses that rig (found by reflection, so the world bosses
 * build and run without the rig engine) instead of its block-display {@link Body} parts.
 */
final class WbRig {

    private final Object rig;
    private final Map<String, Method> methods = new HashMap<>();
    private boolean broken;

    private WbRig(Object rig) {
        this.rig = rig;
    }

    /** True if a rig definition for {@code bossId} ships with the plugin. */
    static boolean defined(String bossId) {
        try (InputStream in = Eventyr.get().getResource("rigs/" + bossId + ".json")) {
            return in != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** Attaches the rig {@code bossId} to {@code base}, or returns null (no rig file, no engine, spawn failed). */
    @SuppressWarnings("unchecked")
    static WbRig spawn(String bossId, LivingEntity base) {
        if (base == null || !defined(bossId)) return null;
        try {
            Class<?> c = Class.forName("dk.ondskabensherre.eventyr.rig.RigModule");
            if (!Module.class.isAssignableFrom(c)) return null;
            Object module = Eventyr.get().module((Class<? extends Module>) c);
            if (module == null) return null;
            Object r = c.getMethod("spawn", String.class, LivingEntity.class).invoke(module, bossId, base);
            return r == null ? null : new WbRig(r);
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().warning("World boss " + bossId + ": rig could not be attached, using the block body: " + e);
            return null;
        }
    }

    private Object call(String name, Class<?>[] types, Object... args) {
        if (broken) return null;
        String key = name + types.length + (types.length > 0 ? types[types.length - 1].getSimpleName() : "");
        try {
            Method m = methods.get(key);
            if (m == null) {
                m = rig.getClass().getMethod(name, types);
                methods.put(key, m);
            }
            return m.invoke(rig, args);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            Eventyr.get().getLogger().warning("World boss rig call " + name + " failed: " + e);
            return null;
        }
    }

    private static final Class<?>[] NONE = {};
    private static final Class<?>[] STR = {String.class};

    boolean has(String anim) {
        return Boolean.TRUE.equals(call("has", STR, anim));
    }

    boolean valid() {
        return !broken && Boolean.TRUE.equals(call("valid", NONE));
    }

    int displays() {
        int live = call("displays", NONE) instanceof Integer i ? i : 0;
        // Rigs hide their displays beyond view range. Reserve their capacity so reappearing cannot exceed 24.
        int capacity = call("capacity", NONE) instanceof Integer i ? i : live;
        return Math.max(live, capacity);
    }

    void play(String anim) {
        call("play", STR, anim);
    }

    void playOnce(String anim) {
        call("playOnce", STR, anim);
    }

    /** Plays a clip time-scaled so its "hit" lands {@code hitIn} ticks from now. */
    void playOnce(String anim, int hitIn) {
        call("playOnce", new Class<?>[]{String.class, int.class, Runnable.class}, anim, hitIn, null);
    }

    void playSpan(String anim, int ticks) {
        call("playSpan", new Class<?>[]{String.class, int.class}, anim, ticks);
    }

    void look(Entity e) {
        call("look", new Class<?>[]{Entity.class}, e);
    }

    void modelScale(String bone, float value) {
        call("modelScale", new Class<?>[]{String.class, float.class}, bone, value);
    }

    org.bukkit.Location bone(String name) {
        return call("bone", STR, name) instanceof org.bukkit.Location at ? at : null;
    }

    void die() {
        call("die", NONE);
    }

    void remove() {
        call("remove", NONE);
    }
}
