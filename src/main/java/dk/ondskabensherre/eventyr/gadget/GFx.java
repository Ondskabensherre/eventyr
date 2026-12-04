package dk.ondskabensherre.eventyr.gadget;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;
import java.util.logging.Level;

/**
 * Shared helpers for the gadget package: tracked timers and temporary display entities (all cleaned up on disable),
 * particles and sounds, victim filtering on top of {@link Targets}, signature params and cooldowns.
 */
final class GFx {
    private GFx() {}

    private static final NamespacedKey OWNER = Keys.key("owner");
    private static final Map<BukkitTask, Runnable> LOOPS = new HashMap<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static boolean closing;

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    static long now() {
        return Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ timers and temporary entities

    /**
     * Runs {@code step} every {@code period} ticks (argument = run index) until it returns false; {@code end} runs
     * once when the loop stops for any reason, including plugin disable.
     */
    static void loop(long delay, long period, IntPredicate step, Runnable end) {
        if (closing) {                         // shutting down: clean-up code may not start new effects
            if (end != null) end.run();
            return;
        }
        BukkitTask[] ref = new BukkitTask[1];
        int[] n = {0};
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gadget.GFx").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try {
                go = step.test(n[0]++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Gadget effect failed", t);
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
            try { end.run(); } catch (Throwable t) { Eventyr.get().getLogger().log(Level.WARNING, "Gadget cleanup failed", t); }
        }
    }

    static <T extends Entity> T temp(T e) {
        e.setPersistent(false);
        TEMP.add(e);
        return e;
    }

    static void kill(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        e.remove();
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
     * Right rotation that cancels the item display renderer's built-in 180° turn about Y, so a model's +Z (south)
     * side faces the display's yaw direction (same convention as the rig package).
     */
    static Quaternionf flip() {
        return new Quaternionf().rotationY((float) Math.PI);
    }

    /** An item display at {@code at} (yaw/pitch of {@code at} kept), raw model space (transform NONE), full bright. */
    static ItemDisplay itemDisplay(Location at, ItemStack item, float scale) {
        return temp(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(1.5f);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), flip()));
        }));
    }

    /** A block display centred on {@code at} with uniform scale. */
    static BlockDisplay blockDisplay(Location at, BlockData data, float scale) {
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return temp(at.getWorld().spawn(l, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(data);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            float h = -scale / 2;
            d.setTransformation(new Transformation(new Vector3f(h, h, h), new Quaternionf(), new Vector3f(scale), new Quaternionf()));
        }));
    }

    /** Sets a display's transform with interpolation over {@code ticks} (item displays keep the {@link #flip}). */
    static void morph(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, d instanceof ItemDisplay ? flip() : new Quaternionf()));
    }

    // ------------------------------------------------------------------ particles and sounds

    static void sound(Location l, Sound s, float volume, float pitch) {
        l.getWorld().playSound(l, s, SoundCategory.PLAYERS, volume, pitch);
    }

    static void p(Location l, Particle p, int count, double spread, double speed) {
        l.getWorld().spawnParticle(p, l, count, spread, spread, spread, speed);
    }

    static void p(Location l, Particle p, int count, double dx, double dy, double dz, double speed) {
        l.getWorld().spawnParticle(p, l, count, dx, dy, dz, speed);
    }

    static void dust(Location l, Color c, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, spread, spread, 0, new Particle.DustOptions(c, size));
    }

    /** Dust dots from a to b every {@code step} blocks, at most {@code max} dots. */
    static void line(Location a, Location b, double step, int max, Color c, float size) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-3) return;
        int n = Math.min(max, (int) Math.ceil(len / step));
        d.multiply(1.0 / n);
        Location at = a.clone();
        for (int i = 0; i <= n; i++) {
            dust(at, c, size, 1, 0);
            at.add(d);
        }
    }

    /** Where the held tool sits in front of a player: right of the eyes, a bit low. */
    static Location hand(Player p, double forward) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        right.normalize();
        return eye.add(dir.multiply(forward)).add(right.multiply(0.32)).add(0, -0.38, 0);
    }

    static Vector flat(Player p) {
        Vector v = p.getEyeLocation().getDirection().setY(0);
        if (v.lengthSquared() < 1e-4) {
            double yaw = Math.toRadians(p.getLocation().getYaw());
            v = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        return v.normalize();
    }

    // ------------------------------------------------------------------ victims

    /** {@link Targets#canHit} and not a summon owned by the player or a teammate. */
    static boolean foe(Player p, Entity e) {
        if (!Targets.canHit(p, e)) return false;
        String s = e.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING);
        if (s == null) return true;
        if (s.equals(p.getUniqueId().toString())) return false;
        try {
            Player o = Bukkit.getPlayer(UUID.fromString(s));
            return o == null || !Targets.teammates(p, o);
        } catch (IllegalArgumentException ex) {
            return true;
        }
    }

    /** Things automatic gadgets (turret, flare) go after on their own: monsters, and players where PvP allows. */
    static boolean hostile(Player owner, Entity e) {
        return foe(owner, e) && (e instanceof Enemy || e instanceof Player);
    }

    static List<LivingEntity> foes(Player p, Location c, double r) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : Targets.near(p, c, r)) if (foe(p, e)) out.add(e);
        return out;
    }

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        e.addPotionEffect(new PotionEffect(type, ticks, amp, true, true, true));
    }

    // ------------------------------------------------------------------ content params / cooldowns / text

    /** Param of a signature from signatures.json (live content), or the fallback. */
    static double param(String sig, String key, double fallback) {
        SignatureDef s = Eventyr.get().content().signatures.get(sig);
        if (s == null || s.params == null) return fallback;
        JsonElement e = s.params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    static JsonObject params(String sig) {
        SignatureDef s = Eventyr.get().content().signatures.get(sig);
        return s == null || s.params == null ? new JsonObject() : s.params;
    }

    /** Ticks left on a gadget cooldown (0 = ready). */
    static long cooldown(Player p, String key) {
        AbilityModule m = AbilityModule.get();
        return m == null ? 0 : m.cooldownLeft(p, key);
    }

    static void setCooldown(Player p, String key, int ticks) {
        AbilityModule m = AbilityModule.get();
        if (m != null) m.setCooldown(p, key, ticks);
    }

    /** One-off line on the action bar. */
    static void bar(Player p, String text, int rgb) {
        ActionBar.message(p, Component.text(text, TextColor.color(rgb)));
    }

    static String secs(long ticks) {
        return String.format(java.util.Locale.ROOT, "%.1fs", ticks / 20.0);
    }

    /** True if the player holds the Eventyr item {@code id} in the main hand. */
    static boolean holds(Player p, String id) {
        return id.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()));
    }
}
