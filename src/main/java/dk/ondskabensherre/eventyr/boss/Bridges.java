package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;

import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * Reflective calls into modules built by other agents (audio voices/music, mythic availability). Each lookup happens
 * once per module instance, so a code reload that adds the class is picked up; a missing class is simply skipped.
 */
final class Bridges {

    private static final String AUDIO = "dk.ondskabensherre.eventyr.audio.AudioModule";
    private static final String MYTHIC = "dk.ondskabensherre.eventyr.mythic.MythicModule";

    private boolean audioResolved, mythicResolved;
    private Method dialogue, music, creature, available, consolation;

    boolean hasAudio() {
        resolveAudio();
        return music != null;
    }

    void dialogue(String bossId, String key, Location at, double radius) {
        resolveAudio();
        call(dialogue, bossId, key, at, radius);
    }

    void music(Location arena, String bossId, boolean on) {
        resolveAudio();
        call(music, arena, bossId, on);
    }

    void creature(LivingEntity e, String kind) {
        resolveAudio();
        call(creature, e, kind);
    }

    /** True if the mythic item may drop now (or the mythic module is not present). */
    boolean mythicAvailable(String itemId) {
        resolveMythic();
        if (available == null) return true;
        Object r = call(available, itemId);
        return !(r instanceof Boolean b) || b;
    }

    /** The legendary given instead of a claimed mythic, or null. */
    String consolation(String itemId) {
        resolveMythic();
        Object r = call(consolation, itemId);
        return r instanceof String s ? s : null;
    }

    private void resolveAudio() {
        if (audioResolved) return;
        audioResolved = true;
        try {
            Class<?> c = Class.forName(AUDIO);
            dialogue = method(c, "dialogue", String.class, String.class, Location.class, double.class);
            music = method(c, "bossMusic", Location.class, String.class, boolean.class);
            creature = method(c, "creature", LivingEntity.class, String.class);
        } catch (ClassNotFoundException ignored) {
            // audio module not built: bosses fall back to vanilla music
        }
    }

    private void resolveMythic() {
        if (mythicResolved) return;
        mythicResolved = true;
        try {
            Class<?> c = Class.forName(MYTHIC);
            available = method(c, "isAvailable", String.class);
            consolation = method(c, "consolationFor", String.class);
        } catch (ClassNotFoundException ignored) {
            // no mythic module: every mythic counts as available
        }
    }

    private static Method method(Class<?> c, String name, Class<?>... args) {
        try {
            return c.getMethod(name, args);
        } catch (NoSuchMethodException e) {
            Eventyr.get().getLogger().warning(c.getSimpleName() + "." + name + " is missing; skipping it");
            return null;
        }
    }

    private static Object call(Method m, Object... args) {
        if (m == null) return null;
        try {
            return m.invoke(null, args);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Call to " + m.getDeclaringClass().getSimpleName() + "." + m.getName() + " failed", e);
            return null;
        }
    }
}
