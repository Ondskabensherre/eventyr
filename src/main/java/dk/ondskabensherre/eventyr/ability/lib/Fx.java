package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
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
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.logging.Level;

/**
 * Shared helpers for the library abilities: aiming (players aim with their eyes, mobs at their target), victim
 * filtering on top of {@link Targets}, particles/sounds, tracked timers and temporary entities that are cleaned up
 * when an effect ends or the plugin disables.
 */
final class Fx {
    private Fx() {}

    /** PDC key on summoned allies: uuid of the player who owns them. */
    static final NamespacedKey OWNER = Keys.key("owner");

    private static final Map<BukkitTask, Runnable> LOOPS = new HashMap<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    static LivingEntity shadowCaster;
    private static final Map<BukkitTask, LivingEntity> SHADOW_TASKS = new HashMap<>();

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    // ------------------------------------------------------------------ timers and temporary entities

    /**
     * Runs {@code step} every {@code period} ticks (argument = run index) until it returns false. {@code end} runs
     * once when the loop stops for any reason, including plugin disable.
     */
    static void loop(long delay, long period, IntPredicate step, Runnable end) {
        LivingEntity shadow = shadowCaster;
        BukkitTask[] ref = new BukkitTask[1];
        int[] n = {0};
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.Fx").runTaskTimer(Eventyr.get(), () -> {
            if (shadow != null && !dk.ondskabensherre.eventyr.mythic.MythicModule.activeShadow(shadow)) { stop(ref[0]); return; }
            boolean go;
            LivingEntity before = shadowCaster; shadowCaster = shadow;
            try {
                go = step.test(n[0]++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Ability effect failed", t);
                go = false;
            } finally { shadowCaster = before; }
            if (!go) stop(ref[0]);
        }, delay, period);
        LOOPS.put(ref[0], end);
        if (shadow != null) SHADOW_TASKS.put(ref[0], shadow);
    }

    static void later(long delay, Runnable r) {
        loop(delay, 1, i -> { r.run(); return false; }, null);
    }

    private static void stop(BukkitTask task) {
        task.cancel();
        SHADOW_TASKS.remove(task);
        Runnable end = LOOPS.remove(task);
        if (end != null) {
            try { end.run(); } catch (Throwable t) { Eventyr.get().getLogger().log(Level.WARNING, "Ability cleanup failed", t); }
        }
    }

    /** Registers an entity that only lives as long as an effect (not saved with the chunk, removed on disable). */
    static <T extends Entity> T temp(T e) {
        if (shadowCaster != null) dk.ondskabensherre.eventyr.mythic.ShadowArmy.link(e, shadowCaster);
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
        for (BukkitTask t : new ArrayList<>(LOOPS.keySet())) stop(t);
        for (Entity e : new ArrayList<>(TEMP)) e.remove();
        TEMP.clear();
        SHADOW_TASKS.clear();
    }

    static void cancelShadow(LivingEntity caster) {
        for (var entry : new ArrayList<>(SHADOW_TASKS.entrySet())) if (entry.getValue().equals(caster)) stop(entry.getKey());
        for (Entity entity : new ArrayList<>(TEMP)) {
            String root = entity.getPersistentDataContainer().get(Keys.key("monarch_shadow_root"), PersistentDataType.STRING);
            if (caster.getUniqueId().toString().equals(root)) { TEMP.remove(entity); entity.remove(); }
        }
    }

    // ------------------------------------------------------------------ aiming

    static Location center(Entity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    /** Where the caster aims: eye direction for players, toward the target for mobs. */
    static Vector dir(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (!(c instanceof Player) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) {
            Vector v = center(ctx.target()).toVector().subtract(c.getEyeLocation().toVector());
            if (v.lengthSquared() > 1e-4) return v.normalize();
        }
        return c.getEyeLocation().getDirection().normalize();
    }

    /** {@link #dir} flattened to the horizontal plane. */
    static Vector flat(AbilityContext ctx) {
        Vector v = dir(ctx).setY(0);
        if (v.lengthSquared() < 1e-4) {
            double yaw = Math.toRadians(ctx.caster().getLocation().getYaw());
            v = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        return v.normalize();
    }

    /** Ground point the ability lands on: a mob's target, or the block a player looks at. */
    static Location aim(AbilityContext ctx, double range) {
        LivingEntity c = ctx.caster();
        if (!(c instanceof Player) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) return ctx.target().getLocation();
        return Targets.aim(c, range);
    }

    /** The entity an ability is aimed at: the event target, the mob's target, or what the player looks at. */
    static LivingEntity focus(AbilityContext ctx, double range) {
        LivingEntity c = ctx.caster();
        LivingEntity t = ctx.target();
        if (t != null && t.isValid() && t.getWorld().equals(c.getWorld()) && foe(c, t)
                && t.getLocation().distanceSquared(c.getLocation()) <= range * range * 1.5) return t;
        if (!(c instanceof Player) && c instanceof Mob m && m.getTarget() != null && foe(c, m.getTarget())) return m.getTarget();
        LivingEntity look = Targets.looking(c, range);
        if (look != null && foe(c, look)) return look;
        for (LivingEntity e : Targets.cone(c, range, 24)) if (foe(c, e) && c.hasLineOfSight(e)) return e;
        return null;
    }

    static Location ground(Location l) {
        Location g = l.clone();
        World w = g.getWorld();
        int y = g.getBlockY();
        for (int i = 0; i < 6; i++) {
            if (w.getBlockAt(g.getBlockX(), y - 1, g.getBlockZ()).isSolid() && !w.getBlockAt(g.getBlockX(), y, g.getBlockZ()).isSolid()) break;
            if (w.getBlockAt(g.getBlockX(), y, g.getBlockZ()).isSolid()) y++; else y--;
        }
        g.setY(y);
        return g;
    }

    static BlockData groundData(Location l) {
        Block b = l.getWorld().getBlockAt(l.getBlockX(), l.getBlockY() - 1, l.getBlockZ());
        return b.getType().isSolid() ? b.getBlockData() : Material.DIRT.createBlockData();
    }

    // ------------------------------------------------------------------ victims

    static UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }

    /**
     * {@link Targets#canHit} plus: players never hit their own or teammates' summons, and mobs only hit players,
     * player allies (pets, summons) and their own target, never other monsters.
     */
    static boolean foe(LivingEntity caster, Entity e) {
        if (!Targets.canHit(caster, e)) return false;
        UUID owner = ownerOf(e);
        if (caster instanceof Player p) {
            if (owner == null) return true;
            if (owner.equals(p.getUniqueId())) return false;
            Player op = Bukkit.getPlayer(owner);
            return op == null || !Targets.teammates(p, op);
        }
        UUID casterOwner = ownerOf(caster);
        if (casterOwner != null) {
            // a player's summon fights like its owner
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
        for (LivingEntity e : near(caster, from.clone().add(d.clone().multiply(range / 2)), range / 2 + width + 1)) {
            Vector to = center(e).toVector().subtract(from.toVector());
            double along = to.dot(d);
            if (along < -0.5 || along > range + 0.5) continue;
            double off = to.clone().subtract(d.clone().multiply(along)).length();
            if (off <= width + e.getWidth() / 2 + 0.3) out.add(e);
        }
        out.sort((a, b) -> Double.compare(a.getLocation().distanceSquared(from), b.getLocation().distanceSquared(from)));
        return out;
    }

    /** How far a straight line from {@code from} travels before hitting a block (max {@code range}). */
    static double clear(Location from, Vector dir, double range) {
        var r = from.getWorld().rayTraceBlocks(from, dir, range, org.bukkit.FluidCollisionMode.NEVER, true);
        return r == null ? range : r.getHitPosition().distance(from.toVector());
    }

    // ------------------------------------------------------------------ effects

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        PotionEffect cur = e.getPotionEffect(type);
        if (cur != null && cur.getAmplifier() > amp && cur.getDuration() > ticks) return;
        e.addPotionEffect(new PotionEffect(type, ticks, Math.max(0, amp), false, true, true));
    }

    static PotionEffectType potion(String name) {
        if (name == null) return null;
        String k = name.toLowerCase(java.util.Locale.ROOT);
        k = switch (k) {
            case "slow", "slowness" -> "slowness";
            case "jump", "jump_boost" -> "jump_boost";
            case "fast_digging", "haste" -> "haste";
            case "damage_resistance", "resistance" -> "resistance";
            case "increase_damage", "strength" -> "strength";
            default -> k;
        };
        return org.bukkit.Registry.EFFECT.get(NamespacedKey.minecraft(k));
    }

    static void heal(LivingEntity e, double amount) {
        var attr = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        double max = attr == null ? 20 : attr.getValue();
        if (e.isDead()) return;
        e.setHealth(Math.min(max, e.getHealth() + Math.max(0, amount)));
    }

    static double maxHealth(LivingEntity e) {
        var attr = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        return attr == null ? 20 : attr.getValue();
    }

    // ------------------------------------------------------------------ particles and sound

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

    static void block(Location l, BlockData data, int count, double spread) {
        l.getWorld().spawnParticle(Particle.BLOCK, l, count, spread, 0.1, spread, 0, data);
    }

    static void ring(Location c, double r, int points, Consumer<Location> each) {
        double off = rnd().nextDouble() * Math.PI;
        for (int i = 0; i < points; i++) {
            double a = off + Math.PI * 2 * i / points;
            each.accept(c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
        }
    }

    static void ringDust(Location c, double r, Color color, float size) {
        ring(c, r, Math.max(12, (int) (r * 10)), l -> dust(l, color, size, 1, 0));
    }

    static void line(Location a, Location b, double step, Consumer<Location> each) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-4) { each.accept(a.clone()); return; }
        d.multiply(1 / len);
        for (double t = 0; t <= len; t += step) each.accept(a.clone().add(d.clone().multiply(t)));
    }

    /** A jagged electric arc between two points. */
    static void arc(Location a, Location b, Color color) {
        Location prev = a.clone();
        int seg = Math.max(3, (int) (a.distance(b) / 1.2));
        for (int i = 1; i <= seg; i++) {
            Location next = a.clone().add(b.toVector().subtract(a.toVector()).multiply(i / (double) seg));
            if (i < seg) next.add(rnd().nextGaussian() * 0.25, rnd().nextGaussian() * 0.25, rnd().nextGaussian() * 0.25);
            line(prev, next, 0.25, l -> dust(l, color, 0.8f, 1, 0));
            prev = next;
        }
        p(b, Particle.ELECTRIC_SPARK, 8, 0.2, 0.1);
    }

    // ------------------------------------------------------------------ display entities

    static ItemStack model(Material base, String model) {
        ItemStack s = new ItemStack(base);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, model));
        return s;
    }

    static ItemDisplay itemDisplay(Location at, ItemStack item, float scale) {
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return temp(at.getWorld().spawn(l, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
        }));
    }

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
            d.setTransformation(new Transformation(new Vector3f(h, h, h), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
        }));
    }

    /** Translation that keeps a unit block display of {@code scale} centered on its location under rotation {@code q}. */
    static Vector3f pivot(Quaternionf q, Vector3f scale) {
        return new Vector3f(scale).mul(0.5f).rotate(q).negate();
    }

    /** Sets a display's transform with a smooth interpolation over {@code ticks}. */
    static void morph(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
    }

    // ------------------------------------------------------------------ elements

    /** Visual identity and impact rider of an element. */
    record Element(Particle trail, Color color, Sound cast, Sound hit) {}

    static Element element(String id) {
        return switch (id == null ? "none" : id) {
            case "fire" -> new Element(Particle.FLAME, Color.fromRGB(0xFF6A1A), Sound.ENTITY_BLAZE_SHOOT, Sound.ITEM_FIRECHARGE_USE);
            case "frost" -> new Element(Particle.SNOWFLAKE, Color.fromRGB(0xA8E6FF), Sound.BLOCK_POWDER_SNOW_STEP, Sound.BLOCK_GLASS_BREAK);
            case "storm" -> new Element(Particle.ELECTRIC_SPARK, Color.fromRGB(0xE6F0FF), Sound.ENTITY_BREEZE_SHOOT, Sound.ENTITY_LIGHTNING_BOLT_IMPACT);
            case "water" -> new Element(Particle.SPLASH, Color.fromRGB(0x2F8CFF), Sound.ENTITY_DOLPHIN_SPLASH, Sound.ENTITY_GENERIC_SPLASH);
            case "earth" -> new Element(Particle.FALLING_DUST, Color.fromRGB(0x8A6A3A), Sound.BLOCK_GRAVEL_BREAK, Sound.BLOCK_STONE_BREAK);
            case "void" -> new Element(Particle.REVERSE_PORTAL, Color.fromRGB(0x4B1A7A), Sound.ENTITY_ENDERMAN_TELEPORT, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE);
            case "nature" -> new Element(Particle.HAPPY_VILLAGER, Color.fromRGB(0x5BD15B), Sound.BLOCK_ROOTED_DIRT_BREAK, Sound.ENTITY_SLIME_SQUISH);
            case "holy" -> new Element(Particle.END_ROD, Color.fromRGB(0xFFE9A0), Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.BLOCK_BELL_RESONATE);
            case "shadow" -> new Element(Particle.SQUID_INK, Color.fromRGB(0x2A1A3A), Sound.ENTITY_ILLUSIONER_CAST_SPELL, Sound.ENTITY_WITHER_SHOOT);
            case "blood" -> new Element(Particle.DAMAGE_INDICATOR, Color.fromRGB(0xB0121F), Sound.ENTITY_EVOKER_CAST_SPELL, Sound.ENTITY_PLAYER_HURT);
            case "arcane" -> new Element(Particle.WITCH, Color.fromRGB(0xC060FF), Sound.ENTITY_ILLUSIONER_CAST_SPELL, Sound.BLOCK_AMETHYST_BLOCK_RESONATE);
            default -> new Element(Particle.CRIT, Color.fromRGB(0xFFFFFF), Sound.ENTITY_SHULKER_SHOOT, Sound.ENTITY_SHULKER_BULLET_HIT);
        };
    }

    /** Trail particle for an element (some trail particles need data, so this does the spawning). */
    static void trail(Location l, String element) {
        Element el = element(element);
        if (el.trail() == Particle.FALLING_DUST) l.getWorld().spawnParticle(Particle.FALLING_DUST, l, 2, 0.08, 0.08, 0.08, 0, Material.COARSE_DIRT.createBlockData());
        else p(l, el.trail(), 2, 0.06, 0.01);
        dust(l, el.color(), 1.1f, 1, 0.05);
    }

    /** The extra effect an element adds on hit. */
    static void elementHit(LivingEntity caster, LivingEntity t, String element) {
        switch (element == null ? "none" : element) {
            case "fire" -> t.setFireTicks(Math.max(t.getFireTicks(), 60));
            case "frost" -> { t.setFreezeTicks(Math.max(t.getFreezeTicks(), 140)); effect(t, PotionEffectType.SLOWNESS, 50, 1); }
            case "storm" -> t.setVelocity(t.getVelocity().add(new Vector(0, 0.25, 0)));
            case "water" -> { t.setFireTicks(0); dk.ondskabensherre.eventyr.util.Damage.knock(t, caster.getLocation(), 0.5, 0.15); }
            case "earth" -> effect(t, PotionEffectType.SLOWNESS, 40, 0);
            case "void" -> effect(t, PotionEffectType.LEVITATION, 15, 0);
            case "nature" -> effect(t, PotionEffectType.POISON, 60, 0);
            case "holy" -> effect(t, PotionEffectType.GLOWING, 80, 0);
            case "shadow" -> effect(t, PotionEffectType.DARKNESS, 50, 0);
            case "blood" -> heal(caster, 1.5);
            case "arcane" -> effect(t, PotionEffectType.WEAKNESS, 60, 0);
            default -> { }
        }
    }

    static String elementOf(AbilityContext ctx) {
        String el = ctx.str("element", null);
        if (el == null && ctx.def() != null) el = ctx.def().element;
        return el == null ? "none" : el;
    }
}
