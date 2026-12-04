package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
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
import org.bukkit.entity.ElderGuardian;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Wither;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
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
 * Shared helpers for the part-two signatures: tracked timers and temporary entities (cleaned up when an effect ends
 * or the plugin disables), aiming, victim filtering on top of {@link Targets}, particles, sounds and displays.
 */
final class TwoFx {
    private TwoFx() {}

    static final NamespacedKey OWNER = Keys.key("owner");

    private static final Map<BukkitTask, Runnable> LOOPS = new HashMap<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static final List<Runnable> SHUTDOWN = new ArrayList<>();
    /** Players/mobs that ignore all damage while a signature sequence runs. */
    static final Set<UUID> INVULN = new HashSet<>();
    /** Entity uuid -> tick until which fall damage is cancelled. */
    static final Map<UUID, Long> NO_FALL = new HashMap<>();

    static ThreadLocalRandom rnd() {
        return ThreadLocalRandom.current();
    }

    static long now() {
        return Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ timers and temporary entities

    /** Runs {@code step} every {@code period} ticks until it returns false; {@code end} always runs once afterwards. */
    static void loop(long delay, long period, IntPredicate step, Runnable end) {
        BukkitTask[] ref = new BukkitTask[1];
        int[] n = {0};
        ref[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.TwoFx").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try {
                go = step.test(n[0]++);
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Signature effect failed", t);
                go = false;
            }
            if (!go) stop(ref[0]);
        }, Math.max(0, delay), Math.max(1, period));
        LOOPS.put(ref[0], end);
    }

    static void later(long delay, Runnable r) {
        loop(delay, 1, i -> { r.run(); return false; }, null);
    }

    private static void stop(BukkitTask task) {
        task.cancel();
        Runnable end = LOOPS.remove(task);
        if (end != null) {
            try { end.run(); } catch (Throwable t) { Bukkit.getLogger().log(Level.WARNING, "Signature cleanup failed", t); }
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

    /** Registers cleanup that must run when the plugin disables (restoring blocks, returning players...). */
    static void onShutdown(Runnable r) {
        SHUTDOWN.add(r);
    }

    static void shutdown() {
        for (BukkitTask t : new ArrayList<>(LOOPS.keySet())) stop(t);
        for (Runnable r : SHUTDOWN) {
            try { r.run(); } catch (Throwable t) { Bukkit.getLogger().log(Level.WARNING, "Signature shutdown failed", t); }
        }
        for (Entity e : new ArrayList<>(TEMP)) e.remove();
        TEMP.clear();
        INVULN.clear();
        NO_FALL.clear();
    }

    static void noFall(Entity e, int ticks) {
        NO_FALL.merge(e.getUniqueId(), now() + ticks, Math::max);
        e.setFallDistance(0);
    }

    // ------------------------------------------------------------------ cooldowns

    /** Cooldown key the ability module uses for this signature on this item. */
    static String key(AbilityContext ctx) {
        return (ctx.def() != null ? ctx.def().id : "_") + ":" + ctx.ability().id;
    }

    static void setCooldown(LivingEntity e, String key, int ticks) {
        AbilityModule m = AbilityModule.get();
        if (m != null) m.setCooldown(e, key, ticks);
    }

    static void bar(Player p, String text, int rgb) {
        if (p != null) p.sendActionBar(Component.text(text, net.kyori.adventure.text.format.TextColor.color(rgb)));
    }

    static String meter(double frac, int cells, char full, char empty) {
        int n = (int) Math.round(Math.max(0, Math.min(1, frac)) * cells);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < cells; i++) b.append(i < n ? full : empty);
        return b.toString();
    }

    // ------------------------------------------------------------------ aiming

    static Location center(Entity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    static Vector dir(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (!(c instanceof Player) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) {
            Vector v = center(ctx.target()).toVector().subtract(c.getEyeLocation().toVector());
            if (v.lengthSquared() > 1e-4) return v.normalize();
        }
        return c.getEyeLocation().getDirection().normalize();
    }

    static Vector flat(LivingEntity c) {
        Vector v = c.getEyeLocation().getDirection().setY(0);
        if (v.lengthSquared() < 1e-4) {
            double yaw = Math.toRadians(c.getLocation().getYaw());
            v = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        return v.normalize();
    }

    static Vector flat(AbilityContext ctx) {
        Vector v = dir(ctx).setY(0);
        return v.lengthSquared() < 1e-4 ? flat(ctx.caster()) : v.normalize();
    }

    static Location aim(AbilityContext ctx, double range) {
        LivingEntity c = ctx.caster();
        if (!(c instanceof Player) && ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())) return ctx.target().getLocation();
        return Targets.aim(c, range);
    }

    /** The enemy the caster aims at: event target, mob target, crosshair, then a narrow cone. */
    static LivingEntity focus(AbilityContext ctx, double range) {
        LivingEntity c = ctx.caster();
        LivingEntity t = ctx.target();
        if (t != null && t.isValid() && t.getWorld().equals(c.getWorld()) && foe(c, t)
                && t.getLocation().distanceSquared(c.getLocation()) <= range * range * 1.5) return t;
        if (!(c instanceof Player) && c instanceof Mob m && m.getTarget() != null && foe(c, m.getTarget())) return m.getTarget();
        return crosshair(c, range, 12);
    }

    /** The enemy nearest the crosshair within {@code range} and {@code degrees} of the look direction (line of sight). */
    static LivingEntity crosshair(LivingEntity c, double range, double degrees) {
        LivingEntity look = Targets.looking(c, range);
        if (look != null && foe(c, look)) return look;
        Location eye = c.getEyeLocation();
        Vector d = eye.getDirection().normalize();
        double best = Math.cos(Math.toRadians(degrees));
        LivingEntity pick = null;
        for (LivingEntity e : near(c, eye, range)) {
            Vector to = center(e).toVector().subtract(eye.toVector());
            if (to.lengthSquared() < 1e-4) continue;
            double dot = to.normalize().dot(d);
            if (dot > best && c.hasLineOfSight(e)) { best = dot; pick = e; }
        }
        return pick;
    }

    static Location ground(Location l) {
        Location g = l.clone();
        World w = g.getWorld();
        int y = g.getBlockY();
        for (int i = 0; i < 8; i++) {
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

    /** How far a ray from {@code from} travels before hitting a block (max {@code range}). */
    static double clear(Location from, Vector dir, double range) {
        RayTraceResult r = from.getWorld().rayTraceBlocks(from, dir, range, FluidCollisionMode.NEVER, true);
        return r == null ? range : r.getHitPosition().distance(from.toVector());
    }

    static boolean passable(Location l) {
        Block feet = l.getBlock();
        return feet.isPassable() && feet.getRelative(0, 1, 0).isPassable();
    }

    /** Farthest safe standing spot up to {@code dist} along {@code dir} (feet position), keeping the caster's facing. */
    static Location blinkTarget(LivingEntity c, Vector dir, double dist) {
        Location start = c.getLocation();
        Vector d = dir.clone().normalize();
        Location eye = c.getEyeLocation();
        double free = clear(eye, d, dist);
        Location best = start.clone();
        for (double t = Math.max(0, free - 0.6); t >= 0.5; t -= 0.5) {
            Location cand = start.clone().add(d.clone().multiply(t));
            if (passable(cand)) { best = cand; break; }
            Location up = cand.clone().add(0, 1, 0);
            if (passable(up)) { best = up; break; }
        }
        best.setYaw(start.getYaw());
        best.setPitch(start.getPitch());
        return best;
    }

    // ------------------------------------------------------------------ victims

    static UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }

    /** {@link Targets#canHit} plus: never the caster's or a teammate's summons; mobs only hit players and their allies. */
    static boolean foe(LivingEntity caster, Entity e) {
        if (!Targets.canHit(caster, e)) return false;
        UUID owner = ownerOf(e);
        if (caster instanceof Player p) {
            if (owner == null) return true;
            if (owner.equals(p.getUniqueId())) return false;
            Player op = Bukkit.getPlayer(owner);
            return op == null || !Targets.teammates(p, op);
        }
        if (e instanceof Player || owner != null) return true;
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
        for (LivingEntity e : near(caster, from.clone().add(d.clone().multiply(range / 2)), range / 2 + width + 1.5)) {
            if (distToSegment(center(e), from, d, range) <= width + e.getWidth() / 2 + 0.2) out.add(e);
        }
        out.sort((a, b) -> Double.compare(a.getLocation().distanceSquared(from), b.getLocation().distanceSquared(from)));
        return out;
    }

    static double distToSegment(Location p, Location from, Vector unitDir, double len) {
        Vector to = p.toVector().subtract(from.toVector());
        double along = Math.max(0, Math.min(len, to.dot(unitDir)));
        return to.subtract(unitDir.clone().multiply(along)).length();
    }

    /** Eventyr bosses (mob id listed in bosses.json) and vanilla bosses. */
    static boolean isBoss(Entity e) {
        if (e instanceof EnderDragon || e instanceof Wither || e instanceof Warden || e instanceof ElderGuardian) return true;
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        var raw = Eventyr.get().content().raw("bosses");
        if (raw != null && raw.isJsonArray()) {
            for (var el : raw.getAsJsonArray()) {
                if (el.isJsonObject() && el.getAsJsonObject().has("id") && id.equals(el.getAsJsonObject().get("id").getAsString())) return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ effects

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amp) {
        PotionEffect cur = e.getPotionEffect(type);
        if (cur != null && cur.getAmplifier() > amp && cur.getDuration() > ticks) return;
        e.addPotionEffect(new PotionEffect(type, ticks, Math.max(0, amp), false, true, true));
    }

    static double maxHealth(LivingEntity e) {
        var attr = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        return attr == null ? 20 : attr.getValue();
    }

    static void heal(LivingEntity e, double amount) {
        if (e.isDead()) return;
        e.setHealth(Math.min(maxHealth(e), e.getHealth() + Math.max(0, amount)));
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

    /** One particle moving with {@code vel} (count 0 makes the offset the velocity). */
    static void move(Location l, Particle p, Vector vel, double speed) {
        l.getWorld().spawnParticle(p, l, 0, vel.getX(), vel.getY(), vel.getZ(), speed);
    }

    static void dust(Location l, Color c, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, spread, spread, 0, new Particle.DustOptions(c, size));
    }

    static void fade(Location l, Color from, Color to, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, l, count, spread, spread, spread, 0, new Particle.DustTransition(from, to, size));
    }

    static void block(Location l, BlockData data, int count, double spread) {
        l.getWorld().spawnParticle(Particle.BLOCK, l, count, spread, 0.15, spread, 0, data);
    }

    static void flash(Location l, Color c) {
        l.getWorld().spawnParticle(Particle.FLASH, l, 1, 0, 0, 0, 0, c);
    }

    /** A particle that flies from {@code from} to {@code to} over {@code ticks} (TRAIL). */
    static void trail(Location from, Location to, Color c, int ticks) {
        from.getWorld().spawnParticle(Particle.TRAIL, from, 1, 0, 0, 0, 0, new Particle.Trail(to, c, ticks));
    }

    static void ring(Location c, double r, int points, Consumer<Location> each) {
        double off = rnd().nextDouble() * Math.PI;
        for (int i = 0; i < points; i++) {
            double a = off + Math.PI * 2 * i / points;
            each.accept(c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
        }
    }

    static void ringDust(Location c, double r, Color color, float size) {
        ring(c, r, Math.max(12, Math.min(90, (int) (r * 9))), l -> dust(l, color, size, 1, 0));
    }

    static void line(Location a, Location b, double step, Consumer<Location> each) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 1e-4) { each.accept(a.clone()); return; }
        d.multiply(1 / len);
        int n = 0;
        for (double t = 0; t <= len && n < 160; t += step, n++) each.accept(a.clone().add(d.clone().multiply(t)));
    }

    /** A jagged electric arc between two points. */
    static void arc(Location a, Location b, Color color, float size) {
        Location prev = a.clone();
        int seg = Math.max(3, Math.min(24, (int) (a.distance(b) / 1.2)));
        for (int i = 1; i <= seg; i++) {
            Location next = a.clone().add(b.toVector().subtract(a.toVector()).multiply(i / (double) seg));
            if (i < seg) next.add(rnd().nextGaussian() * 0.3, rnd().nextGaussian() * 0.3, rnd().nextGaussian() * 0.3);
            line(prev, next, 0.3, l -> dust(l, color, size, 1, 0));
            prev = next;
        }
        p(b, Particle.ELECTRIC_SPARK, 6, 0.2, 0.1);
    }

    // ------------------------------------------------------------------ display entities

    static ItemStack model(Material base, String model) {
        ItemStack s = new ItemStack(base);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, model));
        return s;
    }

    /** Display copy of an Eventyr item (its own item model). */
    static ItemStack itemModel(String itemId) {
        return model(Material.PAPER, itemId);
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

    /** Block display centred on {@code at}. */
    static BlockDisplay blockDisplay(Location at, BlockData data, float scale) {
        return blockDisplay(at, data, new Vector3f(scale, scale, scale));
    }

    static BlockDisplay blockDisplay(Location at, BlockData data, Vector3f scale) {
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return temp(at.getWorld().spawn(l, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(data);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(-scale.x / 2, -scale.y / 2, -scale.z / 2), new Quaternionf(), scale, new Quaternionf()));
        }));
    }

    static TextDisplay textDisplay(Location at, Component text, float scale) {
        return temp(at.getWorld().spawn(at.clone(), TextDisplay.class, d -> {
            d.setPersistent(false);
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setShadowed(true);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
        }));
    }

    /** Sets a display's transform with a smooth interpolation over {@code ticks}. */
    static void morph(Display d, Vector3f translation, Quaternionf rotation, Vector3f scale, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
    }

    /** Centred morph of a block display (keeps it centred on its position while scaling/rotating). */
    static void morphCentered(Display d, Quaternionf rotation, Vector3f scale, int ticks) {
        Vector3f half = new Vector3f(-scale.x / 2, -scale.y / 2, -scale.z / 2);
        rotation.transform(half);
        morph(d, half, rotation, scale, ticks);
    }

    /** Item-model rotation that lays a handheld item's tip along the display's facing (+Z). */
    static Quaternionf tipForward() {
        return new Quaternionf().rotationX((float) Math.PI / 2).mul(new Quaternionf().rotationZ((float) Math.PI / 4));
    }

    /** Display of an Eventyr weapon whose tip follows the display's facing (teleport with a direction to aim it). */
    static ItemDisplay weaponDisplay(Location at, String itemId, float scale) {
        ItemDisplay d = itemDisplay(at, itemModel(itemId), scale);
        d.setTransformation(new Transformation(new Vector3f(), tipForward(), new Vector3f(scale, scale, scale), new Quaternionf()));
        return d;
    }

    /** Puts an item back into {@code slot} if free, else anywhere in the inventory, else at the player's feet. */
    static void give(Player p, int slot, ItemStack item) {
        if (item == null || item.getType().isAir()) return;
        var inv = p.getInventory();
        ItemStack cur = slot >= 0 ? inv.getItem(slot) : null;
        if (slot >= 0 && (cur == null || cur.getType().isAir())) {
            inv.setItem(slot, item);
            return;
        }
        for (ItemStack left : inv.addItem(item).values()) p.getWorld().dropItem(p.getLocation(), left);
    }

    /** Vector rotated around the Y axis by {@code degrees}. */
    static Vector yaw(Vector v, double degrees) {
        return v.clone().rotateAroundY(Math.toRadians(degrees));
    }

    /** Reflection of {@code v} about a surface with normal {@code n}. */
    static Vector reflect(Vector v, Vector n) {
        Vector nn = n.clone().normalize();
        return v.clone().subtract(nn.multiply(2 * v.dot(nn)));
    }

    // ------------------------------------------------------------------ content lookups for listeners

    static SignatureDef sig(String sigId) {
        return Eventyr.get().content().signatures.get(sigId);
    }

    /** Item id that owns a signature ("" if unknown). */
    static String itemOf(String sigId) {
        SignatureDef s = sig(sigId);
        return s == null || s.item == null ? "" : s.item;
    }

    /** A signature param outside an ability context (listeners). */
    static double param(String sigId, String key, double fallback) {
        SignatureDef s = sig(sigId);
        if (s == null || s.params == null) return fallback;
        var e = s.params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    /** True if the entity holds the signature's item in its main hand. */
    static boolean wields(LivingEntity e, String sigId) {
        var eq = e.getEquipment();
        return eq != null && itemOf(sigId).equals(ItemModule.idOf(eq.getItemInMainHand()));
    }

    /** The player behind a plain melee swing (not ability damage, not a projectile). */
    static Player melee(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p)) return null;
        var cause = e.getCause();
        return cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK || cause == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK ? p : null;
    }

    /** The living entity responsible for a damager (shooter of a projectile, else the damager itself). */
    static LivingEntity source(Entity damager) {
        if (damager instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof LivingEntity le) return le;
        return damager instanceof LivingEntity le ? le : null;
    }

    /** Spins a display around {@code axis} by {@code radPerTick} every tick while it is valid and {@code alive} holds. */
    static void spin(Display d, Vector3f axis, float radPerTick, Vector3f scale, Quaternionf base, boolean centred, IntPredicate alive) {
        Vector3f ax = new Vector3f(axis).normalize();
        loop(0, 1, i -> {
            if (d == null || !d.isValid() || !alive.test(i)) return false;
            Quaternionf q = new Quaternionf().rotateAxis(radPerTick * i, ax).mul(base);
            if (centred) morphCentered(d, q, scale, 1);
            else morph(d, new Vector3f(), q, scale, 1);
            return true;
        }, null);
    }

    /** Pushes {@code e} with {@code v}; bosses take a fraction of it. */
    static void push(LivingEntity e, Vector v) {
        e.setVelocity(isBoss(e) ? v.clone().multiply(0.25) : v);
    }

    static void title(Player p, String title, int titleRgb, String sub, int subRgb, int in, int stay, int out) {
        if (p == null) return;
        p.showTitle(net.kyori.adventure.title.Title.title(
                Component.text(title, net.kyori.adventure.text.format.TextColor.color(titleRgb)),
                Component.text(sub, net.kyori.adventure.text.format.TextColor.color(subRgb)),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(in * 50L),
                        java.time.Duration.ofMillis(stay * 50L), java.time.Duration.ofMillis(out * 50L))));
    }
}
