package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;

import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * Reflective bridge to the mythic module so loot, quests and structures work whether or not it is built.
 * A missing ownership module refuses unique mythic rewards.
 */
public final class Mythics {
    private Mythics() {}

    private static volatile boolean looked;
    private static Method isAvailable;
    private static Method consolationFor;

    private static void lookup() {
        if (looked) return;
        synchronized (Mythics.class) {
            if (looked) return;
            try {
                Class<?> c = Class.forName("dk.ondskabensherre.eventyr.mythic.MythicModule");
                isAvailable = c.getMethod("isAvailable", String.class);
                consolationFor = c.getMethod("consolationFor", String.class);
            } catch (ClassNotFoundException | NoSuchMethodException ignored) {
                // not built: everything is available
            }
            looked = true;
        }
    }

    /** True when the mythic item may be handed out right now (unclaimed), or when the item is not a mythic. */
    public static boolean isAvailable(String itemId) {
        ItemDef d = Eventyr.get().content().items.get(itemId);
        if (d == null || !d.isMythic()) return true;
        lookup();
        if (isAvailable == null) return false;
        try {
            return (Boolean) isAvailable.invoke(null, itemId);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "MythicModule.isAvailable failed for " + itemId, e);
            return false;
        }
    }

    /** The legendary given instead of a claimed mythic, or null if there is none. */
    public static String consolationFor(String itemId) {
        lookup();
        if (consolationFor == null) return null;
        try {
            return (String) consolationFor.invoke(null, itemId);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "MythicModule.consolationFor failed for " + itemId, e);
            return null;
        }
    }

    /** The item id to actually give as a reward for {@code itemId}: itself, or its consolation if it is a claimed mythic. */
    public static String rewardFor(String itemId) {
        return isAvailable(itemId) ? itemId : consolationFor(itemId);
    }
}
