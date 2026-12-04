package dk.ondskabensherre.eventyr.immortal;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Boss;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Effect machinery of the Axiom: tick-driven effects (driven by ImmortalModule's one task), temporary display
 * entities that never outlive the module, the seven prism colours, particle shapes, boss checks and the PvP-capped hit.
 */
final class Fx {
    private Fx() {}

    static final NamespacedKey FX = Keys.key("immortal_fx");

    /** The seven prism colours, red to violet. */
    static final int[] PRISM = {0xFF3B4E, 0xFF9A2E, 0xFFE83A, 0x4DFF6A, 0x3AD8FF, 0x4A6BFF, 0xC04DFF};
    /** Stained glass in the same order. */
    static final Material[] GLASS = {Material.RED_STAINED_GLASS, Material.ORANGE_STAINED_GLASS, Material.YELLOW_STAINED_GLASS,
            Material.LIME_STAINED_GLASS, Material.LIGHT_BLUE_STAINED_GLASS, Material.BLUE_STAINED_GLASS, Material.MAGENTA_STAINED_GLASS};
    /** Concrete in the same order (solid bars and beams). */
    static final Material[] CONCRETE = {Material.RED_CONCRETE, Material.ORANGE_CONCRETE, Material.YELLOW_CONCRETE,
            Material.LIME_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.BLUE_CONCRETE, Material.MAGENTA_CONCRETE};

    static int prism(int i) {
        return PRISM[Math.floorMod(i, PRISM.length)];
    }

    /** A timed effect: {@link #tick} gets its age (0, 1, 2, ...) once per tick until it returns false. */
    interface Effect {
        boolean tick(int age);

        default void end() {}
    }

    private static final class Running {
        final Effect effect;
        int age;

        Running(Effect effect) {
            this.effect = effect;
        }
    }

    private static final List<Running> RUNNING = new ArrayList<>();
    private static final List<Running> STARTING = new ArrayList<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static int pruneClock;

    /** Axiom-wide caps: particles sent per tick, and temporary displays alive at once (optional cosmetics yield). */
    static final int PARTICLES_PER_TICK = 700, MAX_DISPLAYS = 240;
    private static int particles;

    /** True if {@code n} more optional displays fit under the cap. */
    static boolean room(int n) {
        return TEMP.size() + n <= MAX_DISPLAYS;
    }

    /** Spends {@code count} particles from this tick's allowance; false = skip this emission. */
    private static boolean spend(int count) {
        if (particles + count > PARTICLES_PER_TICK) return false;
        particles += count;
        return true;
    }

    static void start(Effect e) {
        STARTING.add(new Running(e));
    }

    /** Runs {@code r} after {@code ticks} ticks (0 = next tick). */
    static void later(int ticks, Runnable r) {
        start(age -> {
            if (age < ticks) return true;
            r.run();
            return false;
        });
    }

    static void tickAll() {
        particles = 0;
        RUNNING.addAll(STARTING);
        STARTING.clear();
        for (Iterator<Running> it = RUNNING.iterator(); it.hasNext(); ) {
            Running r = it.next();
            boolean keep;
            try {
                keep = r.effect.tick(r.age++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Axiom effect failed", t);
                keep = false;
            }
            if (!keep) {
                it.remove();
                endQuietly(r.effect);
            }
        }
        if (++pruneClock >= 100) {
            pruneClock = 0;
            TEMP.removeIf(e -> !e.isValid());
        }
    }

    /** Ends every effect and removes every temporary entity (module disable). */
    static void stopAll() {
        RUNNING.addAll(STARTING);
        STARTING.clear();
        for (Running r : new ArrayList<>(RUNNING)) endQuietly(r.effect);
        RUNNING.clear();
        for (Entity e : TEMP) e.remove();
        TEMP.clear();
    }

    private static void endQuietly(Effect e) {
        try {
            e.end();
        } catch (Throwable t) {
            Eventyr.get().getLogger().log(Level.WARNING, "Axiom effect cleanup failed", t);
        }
    }

    /** Temporary displays alive right now (for the budget log). */
    static int live() {
        return TEMP.size();
    }

    // ------------------------------------------------------------------ temporary entities

    static <T extends Entity> T spawn(Location at, Class<T> type, Consumer<T> init) {
        T ent = at.getWorld().spawn(flat0(at), type, e -> {
            e.setPersistent(false);
            e.getPersistentDataContainer().set(FX, PersistentDataType.BYTE, (byte) 1);
            init.accept(e);
        });
        TEMP.add(ent);
        return ent;
    }

    static void remove(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        e.remove();
    }

    static boolean isFx(Entity e) {
        return e.getPersistentDataContainer().has(FX, PersistentDataType.BYTE);
    }

    /** A centred cube-ish block display of {@code m}, full bright, optionally glowing in {@code glow}. */
    static BlockDisplay block(Location at, BlockData data, float sx, float sy, float sz, int glow) {
        return spawn(at, BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setTransformation(new Transformation(new Vector3f(-sx / 2, -sy / 2, -sz / 2), new Quaternionf(), new Vector3f(sx, sy, sz), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(2);
            d.setViewRange(4f);
            if (glow >= 0) {
                d.setGlowing(true);
                d.setGlowColorOverride(Color.fromRGB(glow));
            }
        });
    }

    static BlockDisplay block(Location at, Material m, float sx, float sy, float sz, int glow) {
        return block(at, m.createBlockData(), sx, sy, sz, glow);
    }

    static ItemDisplay item(Location at, ItemStack stack, float scale) {
        return spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(stack);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(2);
            d.setViewRange(3f);
        });
    }

    /** Re-shapes a display, interpolated over {@code ticks}. */
    static void shape(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
    }

    /** A box of size {@code s} centred on {@code centre} (relative to the entity), turned by {@code q}, over {@code ticks}. */
    static void box(Display d, Vector3f centre, Quaternionf q, Vector3f s, int ticks) {
        Vector3f off = new Vector3f(-s.x / 2, -s.y / 2, -s.z / 2);
        q.transform(off);
        shape(d, off.add(centre), q, s, ticks);
    }

    /**
     * A bar from {@code a} to {@code b} (relative to the entity's own location), {@code thick} wide, turned as a whole
     * by {@code whole} around the entity's location. Used for wireframe edges that share one origin.
     */
    static void edge(Display d, Vector3f a, Vector3f b, float thick, Quaternionf whole, int ticks) {
        Vector3f wa = whole.transform(new Vector3f(a)), wb = whole.transform(new Vector3f(b));
        Vector3f v = new Vector3f(wb).sub(wa);
        float len = Math.max(0.01f, v.length());
        Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), v.normalize());
        Vector3f half = new Vector3f(-thick / 2, -thick / 2, 0);
        rot.transform(half);
        shape(d, half.add(wa), rot, new Vector3f(thick, thick, len), ticks);
    }

    /** A bar display from world point {@code a} to {@code b} (moves the entity to {@code a}). */
    static void stretch(Display d, Location a, Location b, float thick, int ticks) {
        if (d == null || !d.isValid()) return;
        d.teleport(flat0(a));
        Vector v = b.toVector().subtract(a.toVector());
        edge(d, new Vector3f(), new Vector3f((float) v.getX(), (float) v.getY(), (float) v.getZ()), thick, new Quaternionf(), ticks);
    }

    /** Shrinks a display to nothing over {@code ticks}, then removes it. */
    static void fadeOut(Display d, int ticks) {
        if (d == null || !d.isValid()) return;
        Transformation t = d.getTransformation();
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(t.getTranslation().mul(0.02f), t.getLeftRotation(), new Vector3f(0.001f, 0.001f, 0.001f), t.getRightRotation()));
        later(ticks + 1, () -> remove(d));
    }

    static Location flat0(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    // ------------------------------------------------------------------ particles and sound

    static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), size);
    }

    /** Dust visible from far away ({@code force}), for the caster high above the grid. */
    static void dust(Location at, int rgb, float size, int count, double spread, boolean force) {
        if (!spend(Math.max(1, count) * (force ? 2 : 1))) return;
        at.getWorld().spawnParticle(Particle.DUST, at, count, spread, spread, spread, 0, dust(rgb, size), force);
    }

    static void dust(Location at, int rgb, float size, int count, double spread) {
        dust(at, rgb, size, count, spread, false);
    }

    static void fx(Particle particle, Location at, int count, double spread, double speed) {
        if (!spend(Math.max(1, count))) return;
        at.getWorld().spawnParticle(particle, at, count, spread, spread, spread, speed, null, false);
    }

    static void flash(Location at, int rgb) {
        at.getWorld().spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.fromRGB(rgb), true);
    }

    static void sound(Location at, Sound s, float volume, float pitch) {
        at.getWorld().playSound(at, s, SoundCategory.PLAYERS, volume, pitch);
    }

    /** Calls {@code each} at points every {@code step} blocks from {@code a} to {@code b}. */
    static void line(Location a, Location b, double step, Consumer<Location> each) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-6) {
            each.accept(a.clone());
            return;
        }
        d.multiply(1 / len);
        int n = (int) Math.min(200, Math.ceil(len / step));
        for (int i = 0; i <= n; i++) each.accept(a.clone().add(d.clone().multiply(Math.min(len, i * step))));
    }

    static void ring(Location c, double radius, int points, double spin, Consumer<Location> each) {
        for (int i = 0; i < points; i++) {
            double a = spin + Math.PI * 2 * i / points;
            each.accept(c.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
    }

    /** Camera kick (damage-free hurt tilt) for every survival/adventure player within {@code radius}. */
    static void quake(Location at, double radius, int pulses) {
        World w = at.getWorld();
        List<Player> near = new ArrayList<>();
        for (Player o : w.getPlayers()) {
            if (o.getGameMode() == org.bukkit.GameMode.CREATIVE || o.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            if (o.getLocation().distanceSquared(at) <= radius * radius) near.add(o);
        }
        if (near.isEmpty()) return;
        start(age -> {
            if (age % 2 == 0) {
                float yaw = (age / 2) % 2 == 0 ? 90f : 270f;
                for (Player o : near) if (o.isOnline() && o.getWorld().equals(w)) o.sendHurtAnimation(yaw);
            }
            return age < pulses * 2 - 2;
        });
    }

    // ------------------------------------------------------------------ geometry

    static Vector right(Location l) {
        double yaw = Math.toRadians(l.getYaw());
        return new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
    }

    static Vector flat(Vector v) {
        Vector f = v.clone().setY(0);
        return f.lengthSquared() < 1e-6 ? new Vector(0, 0, 1) : f.normalize();
    }

    /** Roughly where a player's main hand holds the staff. */
    static Location hand(Player p) {
        Location l = p.getLocation();
        Vector f = flat(l.getDirection());
        return l.clone().add(right(l).multiply(0.38)).add(f.multiply(0.35)).add(0, 1.05, 0);
    }

    static Location center(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    /** First point along the look line that is still free of blocks, at most {@code range} away. */
    static Location reach(Location from, Vector dir, double range) {
        var hit = from.getWorld().rayTraceBlocks(from, dir, range, org.bukkit.FluidCollisionMode.NEVER, true);
        double d = hit == null ? range : Math.max(0, hit.getHitPosition().distance(from.toVector()) - 0.4);
        return from.clone().add(dir.clone().normalize().multiply(d));
    }

    /** The first solid ground at or below {@code l} (up to {@code depth} blocks), as the top of that block. */
    static Location ground(Location l, int depth) {
        org.bukkit.block.Block b = l.getBlock();
        for (int i = 0; i < depth && b.isPassable(); i++) b = b.getRelative(0, -1, 0);
        Location out = b.isPassable() ? l.clone() : b.getLocation().add(0.5, 1, 0.5);
        out.setX(l.getX());
        out.setZ(l.getZ());
        return out;
    }

    // ------------------------------------------------------------------ hits

    static double maxHp(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    private static Set<String> bossIds = Set.of();
    private static String bossVersion = "";

    /** Bosses and world bosses (vanilla bosses, the eventyr_boss tag, or a boss / world boss id in content). */
    static boolean isBoss(LivingEntity e) {
        if (e instanceof Boss || e.getScoreboardTags().contains("eventyr_boss")) return true;
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        Content c = Eventyr.get().content();
        if (!c.version.equals(bossVersion)) {
            Set<String> ids = new HashSet<>();
            for (String file : List.of("bosses", "worldbosses")) {
                JsonElement raw = c.raw(file);
                if (raw != null && raw.isJsonObject() && raw.getAsJsonObject().has(file)) raw = raw.getAsJsonObject().get(file);
                if (raw == null || !raw.isJsonArray()) continue;
                for (JsonElement b : raw.getAsJsonArray()) {
                    if (b.isJsonObject() && b.getAsJsonObject().has("id")) ids.add(b.getAsJsonObject().get("id").getAsString());
                }
            }
            bossIds = ids;
            bossVersion = c.version;
        }
        return bossIds.contains(id);
    }

    /** Pushes a non-boss target; bosses only flinch. */
    static void push(LivingEntity t, Vector v) {
        if (!t.isValid()) return;
        t.setVelocity(t.getVelocity().add(isBoss(t) ? v.clone().multiply(0.15) : v));
    }

    /**
     * One cast's damage book: monsters and bosses take the full number; players (PvP only, through Targets) take 40%
     * of it and one cast never takes more than 55% of a player's max health (90% for ASCENSION), like the mythics.
     */
    static final class Cast {
        final Player p;
        final boolean ult;
        private final Map<UUID, Double> pvp = new HashMap<>();

        Cast(Player p, boolean ult) {
            this.p = p;
            this.ult = ult;
        }

        boolean hit(LivingEntity t, double amount) {
            if (amount <= 0 || !p.isOnline() || !Targets.canHit(p, t)) return false;
            if (t instanceof Player tp) {
                double cap = maxHp(tp) * (ult ? 0.9 : 0.55);
                double done = pvp.getOrDefault(tp.getUniqueId(), 0.0);
                double give = Math.min(amount * 0.4, cap - done);
                if (give <= 0.05) return false;
                pvp.put(tp.getUniqueId(), done + give);
                amount = give;
            }
            Damage.deal(p, t, amount);
            return true;
        }
    }
}
