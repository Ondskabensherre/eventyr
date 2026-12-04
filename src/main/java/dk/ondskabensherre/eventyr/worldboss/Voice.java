package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Location;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Optional hooks into the audio module (found by reflection, so the world bosses work without it):
 * {@code AudioModule.dialogue(bossId, lineKey, at, radius)} voices a line, {@code AudioModule.bossMusic(at, bossId, on)}
 * starts/stops the fight music. World-boss lines live in content/worldbosses.json under "dialogue".
 */
final class Voice {

    private static Method dialogue, music;
    private static boolean looked;

    private Voice() {}

    static void reset() {
        looked = false;
        dialogue = null;
        music = null;
    }

    private static void look() {
        if (looked) return;
        looked = true;
        try {
            Class<?> c = Class.forName("dk.ondskabensherre.eventyr.audio.AudioModule");
            dialogue = staticMethod(c, "dialogue", String.class, String.class, Location.class, double.class);
            music = staticMethod(c, "bossMusic", Location.class, String.class, boolean.class);
        } catch (ClassNotFoundException ignored) {
            // audio not built: text only
        }
    }

    private static Method staticMethod(Class<?> c, String name, Class<?>... args) {
        try {
            Method m = c.getMethod(name, args);
            return Modifier.isStatic(m.getModifiers()) ? m : null;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    static void line(String bossId, String key, Location at, double radius) {
        look();
        if (dialogue == null) return;
        try {
            dialogue.invoke(null, bossId, key, at, radius);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (Eventyr.get().debug()) Eventyr.get().getLogger().warning("World boss voice failed: " + e);
        }
    }

    static void music(Location at, String bossId, boolean on) {
        look();
        if (music == null) return;
        try {
            music.invoke(null, at, bossId, on);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (Eventyr.get().debug()) Eventyr.get().getLogger().warning("World boss music failed: " + e);
        }
    }
}
