package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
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
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Shared machinery of the mythic movesets: tick-driven effects (one server task drives all of them), temporary
 * display entities that never outlive the plugin, transient attribute modifiers, and particle shapes.
 */
final class MFx {
    private MFx() {}

    static final NamespacedKey FX = Keys.key("mythic_fx");
    /** Attribute modifier keys this package may leave on a player; removed on join in case of a crash. */
    static final List<NamespacedKey> MOD_KEYS = List.of(Keys.key("mythic_root"), Keys.key("mythic_kb"), Keys.key("mythic_stance"));

    /** A timed effect. {@link #tick} is called once per tick with its age (0, 1, 2, ...) until it returns false. */
    interface Effect {
        boolean tick(int age);

        default void end() {}

        /** Pauses only this effect's local clock; owner cleanup still runs normally. */
        default boolean frozen() { return false; }
    }

    private static final class Running {
        final Effect effect;
        final Player owner;
        final World world;
        final boolean limited;
        int age;
        boolean cancelled, ended;

        Running(Effect effect, Player owner) {
            this.effect = effect;
            this.owner = owner;
            this.world = owner == null ? null : owner.getWorld();
            this.limited = owner != null && (scopeRun != null && owner.equals(scopeRun.owner) ? scopeRun.limited
                    : Mythic77Fx.polished(dk.ondskabensherre.eventyr.item.ItemModule.idOf(owner.getInventory().getItemInMainHand())));
        }
    }

    private static final List<Running> RUNNING = new ArrayList<>();
    private static final List<Running> STARTING = new ArrayList<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static final Map<Entity, UUID> OWNERS = new HashMap<>();
    private static Player scope;
    private static Running scopeRun;
    private static final Set<UUID> STOPPING = new HashSet<>();
    private static boolean stoppingAll;
    private static int pruneClock;
    private static final ParticleBudget PARTICLES = new ParticleBudget();

    /** Top-level inputs need the same ownership scope as their delayed children. */
    static <T> T owned(Player owner, java.util.function.Supplier<T> action) {
        Player previous = scope;
        scope = owner;
        try { return action.get(); }
        finally { scope = previous; }
    }

    static void runOwned(Player owner, Runnable action) {
        owned(owner, () -> { action.run(); return null; });
    }

    /** Cancel the full owning timeline before its props unload, so callbacks cannot recreate them. */
    static void unload(org.bukkit.Chunk chunk) {
        Set<UUID> owners = new HashSet<>();
        List<Entity> props = new ArrayList<>();
        for (Entity e : TEMP) {
            Location at = e.getLocation();
            if (at.getWorld().equals(chunk.getWorld()) && (at.getBlockX() >> 4) == chunk.getX()
                    && (at.getBlockZ() >> 4) == chunk.getZ()) {
                props.add(e);
                UUID owner = OWNERS.get(e);
                if (owner != null) owners.add(owner);
            }
        }
        for (UUID id : owners) {
            Player owner = org.bukkit.Bukkit.getPlayer(id);
            if (owner != null) stopOwned(owner);
        }
        props.forEach(MFx::remove);
    }

    static void start(Effect e) {
        start(scope, e);
    }

    /** Children inherit their cinematic owner's lifetime, including delayed callbacks and spawned displays. */
    static void start(Player owner, Effect e) {
        if (stoppingAll || owner != null && (!owner.isOnline() || owner.isDead() || STOPPING.contains(owner.getUniqueId())
                || owner.equals(scope) && scopeRun != null && scopeRun.cancelled)) return;
        STARTING.add(new Running(e, owner));
    }

    /** Opt-in projectile timeline, keeping its existing owner and end callback. */
    static Effect projectile(java.util.UUID caster, java.util.function.Supplier<Location> position, Effect effect) {
        return new Effect() {
            @Override public boolean frozen() {
                Location at = position.get();
                boolean held = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(at, caster);
                if (held) dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.hang(at);
                return held;
            }
            @Override public boolean tick(int age) { return effect.tick(age); }
            @Override public void end() { effect.end(); }
        };
    }

    static <T extends Entity> T own(Player owner, T entity) {
        if (entity != null) {
            if (!owner.isOnline() || owner.isDead() || STOPPING.contains(owner.getUniqueId())
                    || owner.equals(scope) && scopeRun != null && scopeRun.cancelled) remove(entity);
            else OWNERS.put(entity, owner.getUniqueId());
        }
        return entity;
    }

    /** Immediate death/quit cleanup; end callbacks run once so fields release locks and restore the sky. */
    static void stopOwned(Player owner) {
        STOPPING.add(owner.getUniqueId());
        List<Running> ending = new ArrayList<>();
        // Mark in place: a death event can arrive from inside the currently iterated effect's damage callback.
        for (List<Running> list : List.of(RUNNING, STARTING)) for (Running r : list) {
            if (!owner.equals(r.owner) || r.cancelled) continue;
            r.cancelled = true; ending.add(r);
        }
        for (Running r : ending) endRunning(r);
        for (Entity e : new ArrayList<>(OWNERS.keySet())) if (owner.getUniqueId().equals(OWNERS.get(e))) remove(e);
        STOPPING.remove(owner.getUniqueId());
        PARTICLES.remove(owner.getUniqueId());
    }

    /** Runs {@code r} after {@code ticks} ticks (0 = next tick). */
    static void later(int ticks, Runnable r) {
        start(age -> {
            if (age < ticks) return true;
            r.run();
            return false;
        });
    }

    static void later(Player owner, int ticks, Runnable r) {
        start(owner, age -> {
            if (age < ticks) return true;
            r.run(); return false;
        });
    }

    static void tickAll() {
        RUNNING.addAll(STARTING);
        STARTING.clear();
        for (Iterator<Running> it = RUNNING.iterator(); it.hasNext(); ) {
            Running r = it.next();
            boolean keep;
            Player previous = scope;
            Running previousRun = scopeRun;
            scope = r.owner;
            scopeRun = r;
            try {
                keep = !r.cancelled && (r.owner == null || r.owner.isOnline() && !r.owner.isDead() && r.owner.getWorld().equals(r.world));
                if (keep && !r.effect.frozen()) keep = r.effect.tick(r.age++);
                keep &= !r.cancelled;
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Mythic effect failed", t);
                keep = false;
            } finally {
                scope = previous;
                scopeRun = previousRun;
            }
            if (!keep) {
                it.remove();
                endRunning(r);
            }
        }
        if (++pruneClock >= 100) {
            pruneClock = 0;
            TEMP.removeIf(e -> !e.isValid());
            OWNERS.keySet().removeIf(e -> !e.isValid());
        }
    }

    /** Ends every running effect and removes every temporary entity (plugin disable). */
    static void stopAll() {
        stoppingAll = true;
        RUNNING.addAll(STARTING);
        STARTING.clear();
        for (Running r : RUNNING) endRunning(r);
        RUNNING.clear();
        for (Entity e : TEMP) e.remove();
        TEMP.clear();
        OWNERS.clear();
        PARTICLES.clear();
        stoppingAll = false;
    }

    private static void endRunning(Running r) {
        if (r.ended) return;
        r.ended = true;
        Player previous = scope;
        Running previousRun = scopeRun;
        scope = r.owner;
        scopeRun = r;
        try { endQuietly(r.effect); }
        finally { scope = previous; scopeRun = previousRun; }
    }

    private static void endQuietly(Effect e) {
        try {
            e.end();
        } catch (Throwable t) {
            Eventyr.get().getLogger().log(Level.WARNING, "Mythic effect cleanup failed", t);
        }
    }

    // ------------------------------------------------------------------ temporary entities

    static <T extends Entity> T spawn(Location at, Class<T> type, Consumer<T> init) {
        T ent = at.getWorld().spawn(at, type, e -> {
            e.setPersistent(false);
            e.getPersistentDataContainer().set(FX, PersistentDataType.BYTE, (byte) 1);
            init.accept(e);
        });
        TEMP.add(ent);
        if (scope != null) own(scope, ent);
        return ent;
    }

    static void remove(Entity e) {
        if (e == null) return;
        TEMP.remove(e);
        OWNERS.remove(e);
        e.remove();
    }

    static boolean isFx(Entity e) {
        return e.getPersistentDataContainer().has(FX, PersistentDataType.BYTE);
    }

    static BlockDisplay block(Location at, Material m, float sx, float sy, float sz, Color glow) {
        return spawn(at, BlockDisplay.class, d -> {
            d.setBlock(m.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(-sx / 2, -sy / 2, -sz / 2), new Quaternionf(), new Vector3f(sx, sy, sz), new Quaternionf()));
            boolean dark = m == Material.BLACK_CONCRETE || m == Material.BLACKSTONE || m == Material.OBSIDIAN;
            d.setBrightness(new Display.Brightness(dark ? 0 : 15, dark ? 0 : 15));
            d.setTeleportDuration(1);
            d.setViewRange(1.5f);
            if (glow != null && !dark) {
                d.setGlowing(true);
                d.setGlowColorOverride(glow);
            }
        });
    }

    static BlockDisplay block(Player owner, Location at, Material m, float sx, float sy, float sz, Color glow) {
        return own(owner, block(at, m, sx, sy, sz, glow));
    }

    static ItemDisplay item(Location at, ItemStack stack, float scale) {
        return spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(stack);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(1);
            d.setViewRange(1.5f);
        });
    }

    /** Re-shapes a display, interpolated over {@code ticks}. */
    static void shape(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
    }

    /** A thin bar from {@code a} to {@code b}: a block display stretched along the segment (centred on it). */
    static void stretch(Display d, Location a, Location b, float thickness, int ticks) {
        Vector v = b.toVector().subtract(a.toVector());
        float len = (float) Math.max(0.01, v.length());
        Location mid = a.clone().add(v.clone().multiply(0.5));
        mid.setYaw(0);
        mid.setPitch(0);
        d.teleport(mid);
        Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), new Vector3f((float) v.getX(), (float) v.getY(), (float) v.getZ()).normalize());
        Vector3f half = new Vector3f(-thickness / 2, -thickness / 2, -len / 2);
        rot.transform(half);
        shape(d, half, rot, new Vector3f(thickness, thickness, len), ticks);
    }

    // ------------------------------------------------------------------ attributes

    static void mod(LivingEntity e, Attribute attr, NamespacedKey key, double amount, AttributeModifier.Operation op) {
        AttributeInstance a = e.getAttribute(attr);
        if (a == null) return;
        a.removeModifier(key);
        a.addTransientModifier(new AttributeModifier(key, amount, op, EquipmentSlotGroup.ANY));
    }

    static void unmod(LivingEntity e, Attribute attr, NamespacedKey key) {
        AttributeInstance a = e.getAttribute(attr);
        if (a != null) a.removeModifier(key);
    }

    /** Removes every modifier this package could have left on a player. */
    static void clearMods(Player p) {
        for (Attribute attr : List.of(Attribute.JUMP_STRENGTH, Attribute.KNOCKBACK_RESISTANCE, Attribute.MOVEMENT_SPEED)) {
            for (NamespacedKey k : MOD_KEYS) unmod(p, attr, k);
        }
    }

    // ------------------------------------------------------------------ particles and sound

    static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), size);
    }

    static void dust(Location at, int rgb, float size, int count, double spread) {
        particle(at.getWorld(), Particle.DUST, at, count, spread, spread, spread, 0, dust(rgb, size), false);
    }

    static <T> void particle(World world, Particle type, Location at, int count, double x, double y, double z,
                             double speed, T data, boolean force) {
        if (!at.isChunkLoaded()) return;
        int allowed = Math.max(1,count);
        if (scope != null && (scopeRun != null && scope.equals(scopeRun.owner) ? scopeRun.limited : Mythic77Fx.polished(
                dk.ondskabensherre.eventyr.item.ItemModule.idOf(scope.getInventory().getItemInMainHand())))) {
            allowed = PARTICLES.take(scope.getUniqueId(),org.bukkit.Bukkit.getCurrentTick(),allowed);
        }
        if (allowed > 0) world.spawnParticle(type,at,count == 0 ? 0 : allowed,x,y,z,speed,data,force);
    }

    static void particle(World world, Particle type, Location at, int count, double x, double y, double z, double speed) {
        particle(world,type,at,count,x,y,z,speed,null,false);
    }

    static void fx(Particle particle, Location at, int count, double spread, double speed) {
        Particle visible = particle == Particle.EXPLOSION_EMITTER ? Particle.EXPLOSION : particle;
        int visibleCount = particle == Particle.EXPLOSION_EMITTER ? 1 : Math.min(16, count);
        particle(at.getWorld(), visible, at, visibleCount, spread, spread, spread, Math.min(0.2, speed), null, false);
    }

    static void flash(Location at, int rgb) {
        // FLASH fills the whole screen even at the caster's hand. A small split glint reads as contact instead.
        for (int i = 0; i < 3; i++) {
            double a = i * Math.PI * 2 / 3;
            Location edge = at.clone().add(Math.cos(a) * 0.28, -0.12, Math.sin(a) * 0.28);
            dust(edge, 0x100F19, 0.85f, 1, 0);
            dust(edge.clone().add(0, 0.04, 0), rgb, 0.4f, 1, 0);
        }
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
        int n = (int) Math.min(400, Math.ceil(len / step));
        for (int i = 0; i <= n; i++) each.accept(a.clone().add(d.clone().multiply(Math.min(len, i * step))));
    }

    /** Horizontal ring of {@code points} around {@code c}. */
    static void ring(Location c, double radius, int points, Consumer<Location> each) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            each.accept(c.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
    }

    /** Random point on a sphere of {@code radius} (upper half only if {@code dome}). */
    static Location onSphere(Location c, double radius, boolean dome) {
        double u = Math.random() * 2 - 1, t = Math.random() * Math.PI * 2;
        if (dome) u = Math.abs(u);
        double s = Math.sqrt(1 - u * u);
        return c.clone().add(Math.cos(t) * s * radius, u * radius, Math.sin(t) * s * radius);
    }

    // ------------------------------------------------------------------ geometry

    /** Horizontal unit vector to the right of where {@code l} faces. */
    static Vector right(Location l) {
        double yaw = Math.toRadians(l.getYaw());
        return new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
    }

    static Vector flat(Vector v) {
        Vector f = v.clone().setY(0);
        return f.lengthSquared() < 1e-6 ? new Vector(0, 0, 1) : f.normalize();
    }

    /** Roughly where a player's main hand holds the weapon. */
    static Location hand(Player p) {
        Location l = p.getLocation();
        Vector f = flat(l.getDirection());
        return l.clone().add(right(l).multiply(0.38)).add(f.multiply(0.35)).add(0, 1.05, 0);
    }

    static Location center(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    /**
     * A slash arc in front of the player, drawn as a sweep over {@code ticks} ticks. The arc lies in the plane of the
     * look direction tilted by {@code tilt} degrees around it (0 = horizontal cut, 90 = vertical, 45 = diagonal) and
     * runs from angle {@code from} to {@code to} (degrees, 0 = straight ahead, positive = right/up).
     */
    static void arc(Player p, double radius, double from, double to, double tilt, int points, int ticks, Consumer<Location> each) {
        Location eye = p.getEyeLocation().subtract(0, 0.25, 0);
        Vector f = eye.getDirection().normalize();
        Vector r = right(eye);
        Vector u = r.clone().crossProduct(f).normalize();
        double tr = Math.toRadians(tilt);
        Vector side = r.clone().multiply(Math.cos(tr)).add(u.clone().multiply(Math.sin(tr)));
        World w = eye.getWorld();
        int perTick = Math.max(1, (int) Math.ceil(points / (double) Math.max(1, ticks)));
        start(p, age -> {
            if (!w.equals(p.getWorld())) return false;
            for (int i = age * perTick; i < Math.min(points, (age + 1) * perTick); i++) {
                double a = Math.toRadians(from + (to - from) * i / Math.max(1, points - 1));
                each.accept(eye.clone().add(f.clone().multiply(Math.cos(a) * radius)).add(side.clone().multiply(Math.sin(a) * radius)));
            }
            return (age + 1) * perTick < points;
        });
    }

    /**
     * Camera kick for every player within {@code radius} of {@code at}: the damage-free hurt tilt, alternating sides
     * every other tick for {@code pulses} pulses, which reads as a short screen shake on vanilla clients.
     */
    static void quake(Location at, double radius, int pulses) {
        World w = at.getWorld();
        List<Player> near = new ArrayList<>();
        for (Player o : w.getPlayers()) if (o.getLocation().distanceSquared(at) <= radius * radius) near.add(o);
        if (near.isEmpty()) return;
        start(age -> {
            if (age % 2 == 0) {
                float yaw = (age / 2) % 2 == 0 ? 90f : 270f;
                for (Player o : near) if (o.isOnline() && o.getWorld().equals(w)) o.sendHurtAnimation(yaw);
            }
            return age < pulses * 2 - 2;
        });
    }

    /**
     * A glowing column of light standing on {@code base}: starts {@code width} wide and {@code height} tall (grown
     * over {@code grow} ticks from nothing). Removed by the caller (or on disable like every temp entity).
     */
    static BlockDisplay pillar(Location base, float width, float height, int grow, int glow) {
        BlockDisplay d = block(flat0(base), Material.WHITE_CONCRETE, width, 0.01f, width, Color.fromRGB(glow));
        d.setViewRange(4f);
        d.setTransformation(new Transformation(new Vector3f(-width / 2, 0, -width / 2), new Quaternionf(), new Vector3f(width, 0.01f, width), new Quaternionf()));
        later(0, () -> {
            if (d.isValid()) shape(d, new Vector3f(-width / 2, 0, -width / 2), new Quaternionf(), new Vector3f(width, height, width), Math.max(1, grow));
        });
        return d;
    }

    /** A copy of {@code l} with no yaw or pitch (display entities rotate their model with the entity). */
    static Location flat0(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    /** Re-sizes a {@link #pillar} (still standing on its base) over {@code ticks}. */
    static void pillarTo(Display d, float width, float height, int ticks) {
        if (d == null || !d.isValid()) return;
        shape(d, new Vector3f(-width / 2, 0, -width / 2), new Quaternionf(), new Vector3f(width, height, width), ticks);
    }

    /** Open shock front: dark trailing edge and a fine colored rim, with no filled slabs or entities. */
    static void disc(Location at, double radius, int grow, int glow) {
        disc(scope, at, radius, grow, glow);
    }

    static void disc(Player owner, Location at, double radius, int grow, int glow) {
        Location base = at.clone().add(0, 0.08, 0);
        int expansion = Math.max(1, grow);
        start(owner, age -> {
            if (age >= expansion + 8 || !base.isChunkLoaded()) return false;
            double f = Math.min(1, (age + 1) / (double) expansion);
            float fade = Math.min(1, (expansion + 8 - age) / 8f);
            if (age % 2 == 0) {
                ring(base, radius * f, Math.min(40, 12 + (int) (radius * 2)), l -> {
                    dust(l, 0x14121D, 0.95f * fade, 1, 0);
                    dust(l.clone().add(0, 0.045, 0), glow, 0.5f * fade, 1, 0);
                });
            }
            return true;
        });
    }

    /**
     * Points a bar display (standing on its own location) out horizontally at {@code angle} radians: a clock hand or
     * spoke of {@code len} blocks, pivoting on the entity's location, interpolated over {@code ticks}.
     */
    static void spoke(BlockDisplay d, double angle, float len, float thick, int ticks) {
        if (d == null || !d.isValid()) return;
        Quaternionf q = new Quaternionf().rotateY((float) -angle);
        shape(d, q.transform(new Vector3f(-thick / 2, 0, 0)), q, new Vector3f(thick, thick * 0.5f, len), ticks);
    }

    /** First point along the look line that is still free of blocks, at most {@code range} away. */
    static Location reach(Location from, Vector dir, double range) {
        var hit = from.getWorld().rayTraceBlocks(from, dir, range, org.bukkit.FluidCollisionMode.NEVER, true);
        double d = hit == null ? range : Math.max(0, hit.getHitPosition().distance(from.toVector()) - 0.4);
        return from.clone().add(dir.clone().normalize().multiply(d));
    }
}
