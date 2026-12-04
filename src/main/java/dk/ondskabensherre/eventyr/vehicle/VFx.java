package dk.ondskabensherre.eventyr.vehicle;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.logging.Level;

/**
 * Shared helpers of the vehicle package: tracked timers and entities (all cleaned up on disable), the PDC tag that
 * marks every entity a vehicle spawned, model stacks, sounds and action-bar text.
 */
final class VFx {
    private VFx() {}

    /** Marks every entity this package spawns (value = the vehicle id, or "glider"). */
    static final NamespacedKey TAG = Keys.key("vehicle");

    private static final Map<BukkitTask, Runnable> LOOPS = new HashMap<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static boolean closing;

    static long now() {
        return Bukkit.getCurrentTick();
    }

    /**
     * Runs {@code step} every {@code period} ticks (argument = run index) until it returns false; {@code end} runs
     * once when the loop stops for any reason, including plugin disable.
     */
    static void loop(long delay, long period, IntPredicate step, Runnable end) {
        if (closing) {
            if (end != null) end.run();
            return;
        }
        BukkitTask[] ref = new BukkitTask[1];
        int[] n = {0};
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.vehicle.VFx").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try {
                go = step.test(n[0]++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Vehicle task failed", t);
                go = false;
            }
            if (!go) stop(ref[0]);
        }, delay, period);
        LOOPS.put(ref[0], end);
    }

    static void later(long delay, Runnable r) {
        loop(delay, 1, i -> { r.run(); return false; }, null);
    }

    private static void stop(BukkitTask task) {
        task.cancel();
        Runnable end = LOOPS.remove(task);
        if (end != null) {
            try { end.run(); } catch (Throwable t) { Eventyr.get().getLogger().log(Level.WARNING, "Vehicle cleanup failed", t); }
        }
    }

    /** Tracks a spawned entity: it is never saved with the chunk and is removed on disable. */
    static <T extends Entity> T temp(T e, String owner) {
        e.setPersistent(false);
        e.getPersistentDataContainer().set(TAG, PersistentDataType.STRING, owner);
        TEMP.add(e);
        return e;
    }

    static void kill(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        e.remove();
    }

    static boolean ours(Entity e) {
        return e != null && e.getPersistentDataContainer().has(TAG, PersistentDataType.STRING);
    }

    static String tagOf(Entity e) {
        return e == null ? null : e.getPersistentDataContainer().get(TAG, PersistentDataType.STRING);
    }

    static void shutdown() {
        closing = true;
        try {
            for (BukkitTask t : new ArrayList<>(LOOPS.keySet())) stop(t);
            for (Entity e : new ArrayList<>(TEMP)) e.remove();
            TEMP.clear();
        } finally {
            closing = false;
        }
    }

    // ------------------------------------------------------------------ displays

    /** An item stack that renders as the resource-pack model eventyr:&lt;model&gt;. */
    static ItemStack model(String model) {
        ItemStack s = new ItemStack(Material.IRON_NUGGET);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, model));
        return s;
    }

    /**
     * Right rotation that cancels the item display renderer's built-in 180 degree turn about Y, so a model's +Z side
     * faces the display's yaw direction (same convention as the gadget and rig packages).
     */
    static Quaternionf flip() {
        return new Quaternionf().rotationY((float) Math.PI);
    }

    static ItemDisplay itemDisplay(Location at, String model, String owner) {
        return temp(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            if (model != null) d.setItemStack(model(model));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        }), owner);
    }

    // ------------------------------------------------------------------ sound and text

    static void sound(Location l, Sound s, float volume, float pitch) {
        l.getWorld().playSound(l, s, SoundCategory.NEUTRAL, volume, pitch);
    }

    /** One-off line on the action bar. */
    static void bar(Player p, String text, int rgb) {
        ActionBar.message(p, Component.text(text, TextColor.color(rgb)));
    }

    static void tell(Player p, String text, int rgb) {
        p.sendMessage(Component.text(text, TextColor.color(rgb)));
    }

    /** True if the stack is the Eventyr item {@code id}. */
    static boolean is(ItemStack s, String id) {
        return s != null && !s.isEmpty() && id.equals(ItemModule.idOf(s));
    }

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    /** Wraps degrees into -180..180. */
    static double wrap(double deg) {
        deg %= 360;
        if (deg >= 180) deg -= 360;
        if (deg < -180) deg += 360;
        return deg;
    }

    static String clock(double ticks) {
        long s = Math.max(0, Math.round(ticks / 20.0));
        return s / 60 + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60);
    }
}
