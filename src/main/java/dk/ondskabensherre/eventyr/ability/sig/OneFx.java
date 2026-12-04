package dk.ondskabensherre.eventyr.ability.sig;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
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
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ElderGuardian;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;
import java.util.logging.Level;

/**
 * Shared toolkit of signature part one: victim selection on top of {@link Targets}, particles and sounds, display
 * entities, tracked timers, roots and bleeds, safe-spot search and temporary block changes. Everything spawned or
 * scheduled through here is cleaned up when its effect ends, when its chunk unloads (blocks) or when the plugin
 * disables.
 */
final class OneFx implements Listener {

    static final NamespacedKey OWNER = Keys.key("owner");
    /** The scope reticle glyph in font eventyr:hud. */
    static final String RETICLE = "";
    private static final NamespacedKey ROOT_KEY = Keys.key("one_root");

    private static final Set<Entity> ENTITIES = new HashSet<>();
    private static final Set<BukkitTask> TASKS = new HashSet<>();
    private static final List<Runnable> CLEANUPS = new ArrayList<>();
    private static final Map<Block, BlockData> TEMP = new LinkedHashMap<>();
    private static final Map<UUID, Long> ROOTED = new HashMap<>();
    private static final Map<UUID, Long> PRESSED = new HashMap<>();
    /** Ticks between the repeated use packets a client sends while right-click is held (4) plus leniency. */
    static final int HOLD_GAP = 7;
    private static final Set<EntityType> UNDEAD = Set.of(EntityType.ZOMBIE, EntityType.SKELETON, EntityType.WITHER_SKELETON,
            EntityType.DROWNED, EntityType.PHANTOM, EntityType.STRAY, EntityType.HUSK, EntityType.BOGGED,
            EntityType.ZOMBIE_VILLAGER, EntityType.ZOMBIFIED_PIGLIN, EntityType.ZOGLIN, EntityType.WITHER,
            EntityType.SKELETON_HORSE, EntityType.ZOMBIE_HORSE);
    private static Content bossContent;
    private static Set<String> bossIds = Set.of();

    private OneFx() {}

    static void init() {
        Bukkit.getPluginManager().registerEvents(new OneFx(), Eventyr.get());
    }

    static Eventyr pl() {
        return Eventyr.get();
    }

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    static long now() {
        return Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ content

    /** A param of a signature from the live content (for listeners that run outside an ability context). */
    static double param(String sigId, String key, double fallback) {
        SignatureDef s = pl().content().signatures.get(sigId);
        if (s == null || s.params == null) return fallback;
        JsonElement e = s.params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    /** The item id that owns a signature. */
    static String itemOf(String sigId) {
        SignatureDef s = pl().content().signatures.get(sigId);
        return s == null ? null : s.item;
    }

    /** True if the entity holds the item that owns {@code sigId} in its main hand. */
    static boolean wields(LivingEntity e, String sigId) {
        if (e == null || e.getEquipment() == null) return false;
        String id = ItemModule.idOf(e.getEquipment().getItemInMainHand());
        return id != null && id.equals(itemOf(sigId));
    }

    /** The player behind a plain melee hit (not ability damage, not a projectile), or null. */
    static Player melee(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p)) return null;
        EntityDamageEvent.DamageCause c = e.getCause();
        return c == EntityDamageEvent.DamageCause.ENTITY_ATTACK || c == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK ? p : null;
    }

    // ------------------------------------------------------------------ tasks

    /**
     * Runs {@code step} every {@code period} ticks (argument: ticks elapsed since the first run) until it returns
     * false; then runs {@code end}. On plugin disable the task is cancelled and {@code end} is not run, so effects
     * must not depend on it for safety-critical cleanup (use {@link #onDisable} / temp blocks for that).
     */
    static BukkitTask loop(long delay, long period, IntPredicate step, Runnable end) {
        final BukkitTask[] ref = new BukkitTask[1];
        final int[] t = {0};
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.OneFx").runTaskTimer(pl(), () -> {
            boolean go;
            try {
                go = step.test(t[0]);
            } catch (Throwable ex) {
                pl().getLogger().log(Level.WARNING, "Signature effect failed", ex);
                go = false;
            }
            t[0] += (int) period;
            if (!go) {
                ref[0].cancel();
                TASKS.remove(ref[0]);
                if (end != null) {
                    try { end.run(); } catch (Throwable ex) { pl().getLogger().log(Level.WARNING, "Signature effect end failed", ex); }
                }
            }
        }, delay, Math.max(1, period));
        TASKS.add(ref[0]);
        return ref[0];
    }

    static BukkitTask later(long delay, Runnable r) {
        final BukkitTask[] ref = new BukkitTask[1];
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.OneFx").runTaskLater(pl(), () -> {
            TASKS.remove(ref[0]);
            try { r.run(); } catch (Throwable ex) { pl().getLogger().log(Level.WARNING, "Signature effect failed", ex); }
        }, Math.max(1, delay));
        TASKS.add(ref[0]);
        return ref[0];
    }

    static void cancel(BukkitTask t) {
        if (t == null) return;
        t.cancel();
        TASKS.remove(t);
    }

    /** Extra cleanup run when the plugin disables (state maps, per-player time/weather, ...). */
    static void onDisable(Runnable r) {
        CLEANUPS.add(r);
    }

    // ------------------------------------------------------------------ entities

    static <T extends Entity> T track(T e) {
        e.setPersistent(false);
        ENTITIES.add(e);
        return e;
    }

    static void kill(Entity e) {
        if (e == null) return;
        ENTITIES.remove(e);
        if (e.isValid()) e.remove();
    }

    static void killAll(Iterable<? extends Entity> list) {
        for (Entity e : list) kill(e);
    }

    static boolean tracked(Entity e) {
        return ENTITIES.contains(e);
    }

    static BlockDisplay block(Location at, BlockData data, float sx, float sy, float sz) {
        return track(at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(data);
            d.setTransformation(new Transformation(new Vector3f(-sx / 2, 0, -sz / 2), new Quaternionf(),
                    new Vector3f(sx, sy, sz), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(1.5f);
        }));
    }

    static BlockDisplay block(Location at, Material m, float s) {
        return block(at, m.createBlockData(), s, s, s);
    }

    static ItemDisplay item(Location at, ItemStack stack, float scale) {
        return track(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(stack);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), new Quaternionf()));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(2);
            d.setViewRange(1.5f);
        }));
    }

    static TextDisplay text(Location at, Component text) {
        return track(at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setShadowed(true);
            d.setSeeThrough(false);
            d.setTeleportDuration(2);
        }));
    }

    /** Animates a display to a new transformation over {@code ticks}. */
    static void animate(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
    }

    static Quaternionf yaw(double radians) {
        return new Quaternionf(new AxisAngle4f((float) radians, 0, 1, 0));
    }

    /** An item that renders with the Eventyr model of {@code id} (fallback material if the model is missing). */
    static ItemStack model(String id, Material fallback) {
        ItemStack s = ItemStack.of(fallback);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, id));
        return s;
    }

    /** The wielded item for a display (a clean copy) or a fallback vanilla item. */
    static ItemStack shown(ItemStack item, Material fallback) {
        if (item == null || item.getType().isAir()) return ItemStack.of(fallback);
        ItemStack c = item.clone();
        c.setAmount(1);
        return c;
    }

    // ------------------------------------------------------------------ particles / sounds

    static void fx(Location l, Particle p, int n, double spread, double speed) {
        l.getWorld().spawnParticle(p, l, n, spread, spread, spread, speed, null, true);
    }

    static void fx(Location l, Particle p, int n, double dx, double dy, double dz, double speed) {
        l.getWorld().spawnParticle(p, l, n, dx, dy, dz, speed, null, true);
    }

    static <T> void fx(Location l, Particle p, int n, double spread, double speed, T data) {
        l.getWorld().spawnParticle(p, l, n, spread, spread, spread, speed, data, true);
    }

    static <T> void fx(Location l, Particle p, int n, double dx, double dy, double dz, double speed, T data) {
        l.getWorld().spawnParticle(p, l, n, dx, dy, dz, speed, data, true);
    }

    static void dust(Location l, Color c, float size, int n, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, n, spread, spread, spread, 0, new Particle.DustOptions(c, size), true);
    }

    /** Horizontal ring of particles. {@code data} may be null. */
    static <T> void ring(Location c, double r, int points, Particle p, T data) {
        World w = c.getWorld();
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            w.spawnParticle(p, c.getX() + Math.cos(a) * r, c.getY(), c.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, data, true);
        }
    }

    static void dustRing(Location c, double r, int points, Color color, float size) {
        ring(c, r, points, Particle.DUST, new Particle.DustOptions(color, size));
    }

    /** Particle line from a to b, one particle every {@code step} blocks (max 150 points). */
    static <T> void line(Location a, Location b, double step, Particle p, T data) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-3) return;
        int n = (int) Math.min(150, Math.ceil(len / step));
        d.multiply(1.0 / n);
        Location cur = a.clone();
        World w = a.getWorld();
        for (int i = 0; i <= n; i++) {
            w.spawnParticle(p, cur, 1, 0, 0, 0, 0, data, true);
            cur.add(d);
        }
    }

    static void snd(Location l, Sound s, float vol, float pitch) {
        l.getWorld().playSound(l, s, SoundCategory.PLAYERS, vol, pitch);
    }

    // ------------------------------------------------------------------ targets

    static Location center(Entity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    static UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }

    /**
     * {@link Targets#canHit} plus summons: players never hit their own or teammates' summons; a player's summon
     * fights like its owner; plain mobs only hit players, player allies and their own target.
     */
    static boolean foe(LivingEntity caster, Entity e) {
        if (caster == null || !Targets.canHit(caster, e)) return false;
        UUID owner = ownerOf(e);
        if (caster instanceof Player p) {
            if (owner == null) return true;
            if (owner.equals(p.getUniqueId())) return false;
            Player op = Bukkit.getPlayer(owner);
            return op == null || !Targets.teammates(p, op);
        }
        UUID casterOwner = ownerOf(caster);
        if (casterOwner != null) {
            Player op = Bukkit.getPlayer(casterOwner);
            return op != null && !e.equals(op) && foe(op, e);
        }
        if (e instanceof Player || owner != null) return true;
        if (e instanceof Tameable t && t.isTamed()) return true;
        return caster instanceof Mob m && e.equals(m.getTarget());
    }

    static List<LivingEntity> near(LivingEntity caster, Location c, double r) {
        List<LivingEntity> l = Targets.near(caster, c, r);
        l.removeIf(e -> !foe(caster, e));
        return l;
    }

    /** Victims within {@code width} of the segment {@code from + dir * [0, range]}. */
    static List<LivingEntity> line(LivingEntity caster, Location from, Vector dir, double range, double width) {
        List<LivingEntity> out = new ArrayList<>();
        Vector d = dir.clone().normalize();
        for (LivingEntity e : near(caster, from.clone().add(d.clone().multiply(range / 2)), range / 2 + width + 2)) {
            Vector to = center(e).toVector().subtract(from.toVector());
            double along = to.dot(d);
            if (along < -0.5 || along > range + 0.5) continue;
            double off = to.clone().subtract(d.clone().multiply(along)).length();
            if (off <= width + e.getWidth() / 2 + 0.3) out.add(e);
        }
        out.sort((a, b) -> Double.compare(a.getLocation().distanceSquared(from), b.getLocation().distanceSquared(from)));
        return out;
    }

    /** True if the projectile was shot by someone {@code owner} may fight. */
    static boolean hostileProjectile(LivingEntity owner, Projectile p) {
        ProjectileSource src = p.getShooter();
        return src instanceof LivingEntity le && !le.equals(owner) && foe(owner, le);
    }

    /**
     * The enemy the caster aims at: players use their crosshair (with a little leniency), mobs their current
     * target / the hinted entity.
     */
    static LivingEntity aimed(LivingEntity caster, LivingEntity hint, double range) {
        if (caster instanceof Player) {
            LivingEntity t = Targets.looking(caster, range);
            if (t != null && foe(caster, t)) return t;
            Location eye = caster.getEyeLocation();
            double clear = clear(eye, eye.getDirection(), range);
            for (LivingEntity e : line(caster, eye, eye.getDirection(), clear, 0.9)) {
                if (caster.hasLineOfSight(e)) return e;
            }
            return null;
        }
        LivingEntity t = hint;
        if (t == null && caster instanceof Mob m) t = m.getTarget();
        if (t != null && foe(caster, t) && t.getWorld().equals(caster.getWorld())
                && t.getLocation().distanceSquared(caster.getLocation()) <= range * range) return t;
        return null;
    }

    /** Ground point the caster aims at: players with their eyes, mobs at their target. */
    static Location aimPoint(LivingEntity caster, LivingEntity hint, double range) {
        if (!(caster instanceof Player)) {
            LivingEntity t = aimed(caster, hint, range);
            if (t != null) return t.getLocation();
        }
        Location eye = caster.getEyeLocation();
        RayTraceResult r = caster.getWorld().rayTrace(eye, eye.getDirection(), range, FluidCollisionMode.NEVER, true, 0.4,
                e -> foe(caster, e));
        if (r != null) {
            if (r.getHitEntity() != null) return r.getHitEntity().getLocation();
            return r.getHitPosition().toLocation(caster.getWorld());
        }
        return ground(eye.clone().add(eye.getDirection().multiply(range)), 12);
    }

    /** How far a straight line travels before hitting a block (max {@code range}). */
    static double clear(Location from, Vector dir, double range) {
        RayTraceResult r = from.getWorld().rayTraceBlocks(from, dir, range, FluidCollisionMode.NEVER, true);
        return r == null ? range : r.getHitPosition().distance(from.toVector());
    }

    /** First standing surface at or below {@code l} (searching {@code depth} blocks), else {@code l}. */
    static Location ground(Location l, int depth) {
        Block b = l.getBlock();
        for (int i = 0; i < depth && b.getY() > l.getWorld().getMinHeight(); i++) {
            Block below = b.getRelative(0, -1, 0);
            if (below.getType().isSolid() && b.isPassable()) {
                Location g = b.getLocation().add(0.5, 0, 0.5);
                g.setYaw(l.getYaw());
                g.setPitch(l.getPitch());
                return g;
            }
            b = below;
        }
        return l;
    }

    static boolean isBoss(Entity e) {
        if (e instanceof EnderDragon || e instanceof Wither || e instanceof Warden || e instanceof ElderGuardian) return true;
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        Content c = pl().content();
        if (c != bossContent) {
            Set<String> ids = new HashSet<>();
            JsonElement raw = c.raw("bosses");
            if (raw != null && raw.isJsonArray()) {
                for (JsonElement b : raw.getAsJsonArray()) {
                    if (b.isJsonObject() && b.getAsJsonObject().has("id")) ids.add(b.getAsJsonObject().get("id").getAsString());
                }
            }
            bossIds = ids;
            bossContent = c;
        }
        return bossIds.contains(id);
    }

    static boolean isUndead(Entity e) {
        return UNDEAD.contains(e.getType());
    }

    /** Iron golems and Eventyr machine mobs. */
    static boolean isTech(Entity e) {
        if (e.getType() == EntityType.IRON_GOLEM) return true;
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        for (String w : new String[]{"drone", "sentinel", "turret", "servo", "automaton", "construct", "golem", "mech"}) {
            if (id.contains(w)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ status effects

    /** Roots an entity: no walking, no jumping, for {@code ticks}. */
    static void root(LivingEntity e, int ticks) {
        e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 9, false, false, true));
        e.setVelocity(new Vector(0, Math.min(0, e.getVelocity().getY()), 0));
        AttributeInstance jump = e.getAttribute(Attribute.JUMP_STRENGTH);
        long until = now() + ticks;
        Long prev = ROOTED.get(e.getUniqueId());
        if (prev != null && prev >= until) return;
        ROOTED.put(e.getUniqueId(), until);
        if (jump != null && jump.getModifier(ROOT_KEY) == null) {
            jump.addTransientModifier(new AttributeModifier(ROOT_KEY, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
        later(ticks + 1, () -> {
            Long u = ROOTED.get(e.getUniqueId());
            if (u != null && u > now()) return;
            ROOTED.remove(e.getUniqueId());
            unroot(e);
        });
    }

    private static void unroot(LivingEntity e) {
        AttributeInstance jump = e.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null) jump.removeModifier(ROOT_KEY);
    }

    /** Damage over time: {@code perSecond} every 20 ticks for {@code seconds}, with blood particles. */
    static void bleed(LivingEntity caster, LivingEntity target, double perSecond, int seconds) {
        BlockData blood = Material.REDSTONE_BLOCK.createBlockData();
        loop(20, 20, t -> {
            if (!target.isValid() || target.isDead() || t / 20 >= seconds) return false;
            fx(center(target), Particle.BLOCK, 8, 0.25, 0.1, blood);
            Damage.deal(caster, target, perSecond);
            return true;
        }, null);
    }

    static void stopFall(Entity e) {
        e.setFallDistance(0);
    }

    /** A copy with yaw and pitch zeroed: display transformations here assume an unrotated entity. */
    static Location level(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    static double maxHealth(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    static void heal(LivingEntity e, double amount) {
        if (amount > 0 && !e.isDead()) e.setHealth(Math.min(maxHealth(e), e.getHealth() + amount));
    }

    /** Upward velocity that lifts an entity about {@code blocks} high (vanilla gravity and drag). */
    static double rise(double blocks) {
        double lo = 0, hi = 3.9;
        for (int i = 0; i < 30; i++) {
            double m = (lo + hi) / 2, v = m, y = 0;
            while (v > 0) { y += v; v = (v - 0.08) * 0.98; }
            if (y < blocks) lo = m; else hi = m;
        }
        return lo;
    }

    // ------------------------------------------------------------------ held right-click / cooldowns

    /** Records a right-click; true if it continues a hold that was already running (repeat packet). */
    static boolean press(LivingEntity c) {
        Long prev = PRESSED.put(c.getUniqueId(), now());
        return prev != null && now() - prev <= HOLD_GAP;
    }

    /** True while the caster keeps right-click held (players) – mobs "hold" until the effect ends itself. */
    static boolean held(LivingEntity c) {
        if (!(c instanceof Player)) return true;
        Long at = PRESSED.get(c.getUniqueId());
        return at != null && now() - at <= HOLD_GAP;
    }

    /** Starts the ability's content cooldown now (for effects whose cooldown begins when they end). */
    static void startCooldown(AbilityContext ctx) {
        AbilityModule m = AbilityModule.get();
        if (m != null && ctx.caster().isValid()) {
            m.setCooldown(ctx.caster(), (ctx.def() != null ? ctx.def().id : "_") + ":" + ctx.ability().id, ctx.ability().cooldown);
        }
    }

    /**
     * A flat ring of light: a huge text glyph lying face-down (seen from below and the side), centred on
     * {@code at}. {@code diameter} in blocks.
     */
    static TextDisplay halo(Location at, TextColor color, float diameter) {
        float s = diameter / 0.2f;
        return track(at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.text(Component.text("◯", color));
            d.setBillboard(Display.Billboard.FIXED);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setShadowed(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(8f);
            d.setRotation(0, 0);
            d.setTransformation(haloTransform(s, 0));
        }));
    }

    static Transformation haloTransform(float scale, double spin) {
        Quaternionf q = new Quaternionf().rotateY((float) spin).rotateX((float) Math.toRadians(90));
        Vector3f centre = q.transform(new Vector3f(0, 0.11f * scale, 0));
        return new Transformation(centre.negate(), q, new Vector3f(scale), new Quaternionf());
    }

    // ------------------------------------------------------------------ locations

    static boolean standable(Block feet) {
        Block below = feet.getRelative(0, -1, 0);
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()
                && !feet.getRelative(0, 1, 0).isLiquid() && below.getType().isSolid()
                && below.getType() != Material.LAVA && below.getType() != Material.MAGMA_BLOCK;
    }

    /** Nearest standable spot to {@code l} (same column first, then a small spiral), or null. */
    static Location safe(Location l) {
        Block base = l.getBlock();
        for (int r = 0; r <= 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    for (int dy : new int[]{0, 1, -1, 2, -2, 3}) {
                        Block b = base.getRelative(dx, dy, dz);
                        if (standable(b)) {
                            Location out = b.getLocation().add(0.5, 0, 0.5);
                            out.setYaw(l.getYaw());
                            out.setPitch(l.getPitch());
                            return out;
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Chorus-fruit style random spot within {@code dist}, never over the void or off a big drop. */
    static Location randomSafe(Location c, double dist) {
        World w = c.getWorld();
        for (int i = 0; i < 16; i++) {
            double x = c.getX() + (rnd().nextDouble() * 2 - 1) * dist;
            double z = c.getZ() + (rnd().nextDouble() * 2 - 1) * dist;
            int top = (int) Math.min(w.getMaxHeight() - 2, c.getY() + dist);
            int bottom = (int) Math.max(w.getMinHeight() + 1, c.getY() - dist);
            for (int y = top; y >= bottom; y--) {
                Block b = w.getBlockAt((int) Math.floor(x), y, (int) Math.floor(z));
                if (standable(b)) return b.getLocation().add(0.5, 0, 0.5);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ temporary blocks

    /** True if the block may be changed temporarily: air or replaceable, no block entity, not already temporary. */
    static boolean canTemp(Block b) {
        if (TEMP.containsKey(b)) return false;
        if (!(b.isEmpty() || b.isReplaceable()) || b.isLiquid() && b.getType() != Material.WATER) return false;
        return !(b.getState() instanceof TileState);
    }

    /** Sets a temporary block (snapshotting the original). Returns false if the block may not be changed. */
    static boolean tempSet(Block b, BlockData data) {
        if (!canTemp(b)) return false;
        TEMP.put(b, b.getBlockData());
        b.setBlockData(data, false);
        return true;
    }

    static void restore(Block b) {
        BlockData orig = TEMP.remove(b);
        if (orig != null) b.setBlockData(orig, false);
    }

    static void restoreAll(Iterable<Block> blocks) {
        for (Block b : blocks) restore(b);
    }

    static boolean isTemp(Block b) {
        return TEMP.containsKey(b);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (TEMP.remove(e.getBlock()) != null) {
            e.setDropItems(false);
            e.setExpToDrop(0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(TEMP::containsKey);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(TEMP::containsKey);
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent e) {
        Chunk c = e.getChunk();
        Iterator<Map.Entry<Block, BlockData>> it = TEMP.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Block, BlockData> en = it.next();
            Block b = en.getKey();
            if (b.getWorld().equals(c.getWorld()) && b.getX() >> 4 == c.getX() && b.getZ() >> 4 == c.getZ()) {
                b.setBlockData(en.getValue(), false);
                it.remove();
            }
        }
    }

    @EventHandler
    public void onDisable(PluginDisableEvent e) {
        if (e.getPlugin() != Eventyr.get()) return;
        for (Runnable r : CLEANUPS) {
            try { r.run(); } catch (Throwable t) { pl().getLogger().log(Level.WARNING, "Signature cleanup failed", t); }
        }
        CLEANUPS.clear();
        for (BukkitTask t : TASKS) t.cancel();
        TASKS.clear();
        for (Entity en : ENTITIES) if (en.isValid()) en.remove();
        ENTITIES.clear();
        for (Map.Entry<Block, BlockData> en : TEMP.entrySet()) en.getKey().setBlockData(en.getValue(), false);
        TEMP.clear();
        for (UUID u : ROOTED.keySet()) {
            Entity en = Bukkit.getEntity(u);
            if (en instanceof LivingEntity le) unroot(le);
        }
        ROOTED.clear();
    }
}
