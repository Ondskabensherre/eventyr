package dk.ondskabensherre.eventyr.structure;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.logging.Level;

/**
 * Reflective links to the creature modules (MobModule.spawn, BossModule.registerAltar), so structures work whether or
 * not those modules are built. Without MobModule a structure mob is spawned as its vanilla base with
 * {@link Keys#MOB_ID} and the "eventyr_spawn_request" tag, which the mob module finishes when it appears.
 */
final class Bridges {

    private Bridges() {}

    static LivingEntity spawnMob(String mobId, Location loc) {
        Object r = call("dk.ondskabensherre.eventyr.mob.MobModule", "spawn", new Class<?>[]{String.class, Location.class}, mobId, loc);
        if (r instanceof LivingEntity le) return le;
        if (r != FAILED) return null;
        EntityType type = baseOf(mobId);
        if (type == null || loc.getWorld() == null) return null;
        Entity e = loc.getWorld().spawnEntity(loc, type);
        e.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, mobId);
        e.addScoreboardTag("eventyr_spawn_request");
        return e instanceof LivingEntity le ? le : null;
    }

    /** True once the boss module accepted the altar. */
    static boolean registerAltar(Location loc, String bossId) {
        return call("dk.ondskabensherre.eventyr.boss.BossModule", "registerAltar", new Class<?>[]{Location.class, String.class}, loc, bossId) != FAILED;
    }

    /** Returned by {@link #call} when the class, method or module is missing or the call threw. */
    private static final Object FAILED = new Object();

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object call(String cls, String name, Class<?>[] types, Object... args) {
        try {
            Class c = Class.forName(cls);
            Method m = c.getMethod(name, types);
            Object target = null;
            if (!Modifier.isStatic(m.getModifiers())) {
                if (!Module.class.isAssignableFrom(c)) return FAILED;
                target = Eventyr.get().module(c);
                if (target == null) return FAILED;
            }
            return m.invoke(target, args);
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return FAILED;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, cls + "." + name + " failed", e);
            return FAILED;
        }
    }

    private static EntityType baseOf(String mobId) {
        JsonElement mobs = Eventyr.get().content().raw("mobs");
        if (mobs == null || !mobs.isJsonArray()) return null;
        for (JsonElement el : mobs.getAsJsonArray()) {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !mobId.equals(o.get("id").getAsString()) || !o.has("base")) continue;
            try {
                return EntityType.valueOf(o.get("base").getAsString().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }
}
