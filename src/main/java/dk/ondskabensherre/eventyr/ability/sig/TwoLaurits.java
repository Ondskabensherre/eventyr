package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Laurits' secret ranged weapons: Inferno (minigun_draw), Zeus' Repeater (thunder_lock) and the Singularity
 * Crossbow (singularity_bolt).
 */
final class TwoLaurits implements Listener {

    private static final NamespacedKey STREAM = Keys.key("inferno_stream");
    private static final NamespacedKey VOLLEYS = Keys.key("zeus_volleys");
    private static final Color SPARK = Color.fromRGB(0x9FE8FF);
    private static final Color BOLT = Color.fromRGB(0xE8F6FF);
    private static final Color VOID = Color.fromRGB(0x2A0838);
    private static final Color VIOLET = Color.fromRGB(0x9B3BFF);

    static void register(AbilityModule m) {
        org.bukkit.Bukkit.getPluginManager().registerEvents(new TwoLaurits(), dk.ondskabensherre.eventyr.Eventyr.get());
        org.bukkit.Bukkit.getPluginManager().registerEvents(new ShotSkins(), dk.ondskabensherre.eventyr.Eventyr.get());
        TwoFx.onShutdown(TwoLaurits::shutdown);
        TwoFx.onShutdown(ShotSkins::shutdown);
        m.registerSignature("minigun_draw", TwoLaurits::minigunShot);
        m.registerSignature("thunder_lock", TwoLaurits::thunderLock);
        m.registerSignature("singularity_bolt", TwoLaurits::singularity);
    }

    // ================================================================== Inferno (minigun_draw)

    private static final class Spin {
        boolean polling;
        int heat;
        long lockUntil;
        long nextVolley;
    }

    private static final Map<UUID, Spin> SPIN = new HashMap<>();

    /** Normal bow release: the arrow burns and cannot be picked up. */
    private static boolean minigunShot(AbilityContext ctx) {
        if (ctx.projectile() instanceof AbstractArrow a) {
            a.setFireTicks(400);
            a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        }
        return true;
    }

    private static ItemDef infernoDef() {
        return dk.ondskabensherre.eventyr.Eventyr.get().content().items.get(TwoFx.itemOf("minigun_draw"));
    }

    private static Arrow fireArrow(Player p, Vector dir, double speed, float force, boolean stream) {
        Location eye = p.getEyeLocation();
        Vector vel = dir.clone().normalize().multiply(speed);
        Arrow a = p.launchProjectile(Arrow.class, vel);
        a.teleport(eye.clone().add(dir.clone().normalize().multiply(0.4)).add(0, -0.1, 0));
        a.setVelocity(vel);                                 // teleporting resets a projectile's motion: give it back
        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        a.setFireTicks(400);
        a.setCritical(!stream);
        a.setLifetimeTicks(1140); // vanish ~3 s after sticking
        ItemDef def = infernoDef();
        AbilityModule m = AbilityModule.get();
        if (def != null && m != null) m.tagProjectile(a, def, force);
        if (stream) a.getPersistentDataContainer().set(STREAM, PersistentDataType.BYTE, (byte) 1);
        ShotSkins.dress(a, p, "fire", !stream);
        return a;
    }

    private static Vector jitter(Vector d, double degrees) {
        double r = Math.toRadians(degrees);
        Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
        side.normalize();
        Vector up = side.clone().crossProduct(d).normalize();
        return d.clone().add(side.multiply(TwoFx.rnd().nextGaussian() * r * 0.6)).add(up.multiply(TwoFx.rnd().nextGaussian() * r * 0.6)).normalize();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerArmSwingEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (!TwoFx.wields(p, "minigun_draw") || Input.skip(p)) return;
        Spin s = SPIN.computeIfAbsent(p.getUniqueId(), u -> new Spin());
        long now = TwoFx.now();
        if (now < s.lockUntil) {
            TwoFx.bar(p, "Inferno overheated · " + String.format(java.util.Locale.ROOT, "%.1f", (s.lockUntil - now) / 20.0) + "s", 0xFF5A2A);
            return;
        }
        if (now < s.nextVolley) return;
        s.nextVolley = now + 22;
        burst(p);
    }

    /**
     * Left-click: a spin-up whir, then a rapid 3-shot burst of fiery bolts (glowing magma core, flame tracer, ember
     * burst on impact), each with a muzzle flash and a rising pitch. Damage per bolt = 70% of the bow's projectile
     * damage plus the bow's on-hit abilities.
     */
    private static void burst(Player p) {
        ItemDef def = infernoDef();
        double dmg = (def != null ? def.stat("projectile_damage", 13) : 13) * 0.7;
        ItemStack item = p.getInventory().getItemInMainHand().clone();
        int shots = (int) Math.max(1, TwoFx.param("minigun_draw", "burst_shots", 3));
        Location eye0 = p.getEyeLocation();
        TwoFx.sound(eye0, Sound.ENTITY_MINECART_RIDING, 0.5f, 1.6f);
        TwoFx.sound(eye0, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 1f, 1.4f);
        TwoFx.sound(eye0, Sound.ITEM_CROSSBOW_LOADING_START, 0.7f, 1.8f);
        TwoFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead() || !TwoFx.wields(p, "minigun_draw")) return false;
            Location eye = p.getEyeLocation();
            Vector d = eye.getDirection().normalize();
            Location muzzle = muzzle(p, d);
            if (t < 2) {                                    // whir: embers spin into the barrels
                spinRing(muzzle, d, t * 1.4, 0.3, Color.fromRGB(0xFF9A3A));
                TwoFx.sound(muzzle, Sound.BLOCK_PISTON_EXTEND, 0.25f, 1.6f + t * 0.3f);
                return true;
            }
            int shot = (t - 2) / 3;
            if ((t - 2) % 3 == 0 && shot < shots) bolt(p, item, muzzle, jitter(d, 1.2), dmg, shot);
            else spinRing(muzzle, d, t * 1.4, 0.25, Color.fromRGB(0xFF5A10));
            return shot < shots - 1 || (t - 2) % 3 < 2;
        }, null);
    }

    private static Location muzzle(Player p, Vector d) {
        Location eye = p.getEyeLocation();
        Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
        return eye.add(d.clone().multiply(1.0)).add(side.normalize().multiply(0.25)).add(0, -0.25, 0);
    }

    /** Three embers turning around the barrel axis. */
    private static void spinRing(Location muzzle, Vector d, double angle, double r, Color c) {
        Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
        side.normalize();
        Vector up = side.clone().crossProduct(d).normalize();
        for (int k = 0; k < 3; k++) {
            double a = angle + k * Math.PI * 2 / 3;
            Location pt = muzzle.clone().add(side.clone().multiply(Math.cos(a) * r)).add(up.clone().multiply(Math.sin(a) * r));
            TwoFx.dust(pt, c, 0.7f, 1, 0);
        }
    }

    /** Muzzle flash and kick, then a glowing magma bolt that flies straight and bursts in embers. */
    private static void bolt(Player p, ItemStack item, Location muzzle, Vector d, double dmg, int shot) {
        TwoFx.flash(muzzle, Color.fromRGB(0xFFB347));
        TwoFx.p(muzzle, Particle.FLAME, 6, 0.06, 0.08);
        TwoFx.p(muzzle, Particle.SMOKE, 2, 0.05, 0.02);
        TwoFx.sound(muzzle, Sound.ENTITY_BLAZE_SHOOT, 0.7f, 1.5f + shot * 0.12f);
        TwoFx.sound(muzzle, Sound.ITEM_FIRECHARGE_USE, 0.45f, 1.7f);
        TwoFx.sound(muzzle, Sound.ENTITY_BREEZE_SHOOT, 0.4f, 1.9f);
        BlockDisplay core = TwoFx.blockDisplay(muzzle, Material.MAGMA_BLOCK.createBlockData(), new Vector3f(0.16f, 0.16f, 0.75f));
        core.setGlowing(true);
        core.setGlowColorOverride(Color.fromRGB(0xFF7A1A));
        TwoFx.later(40, () -> TwoFx.kill(core));            // safety: a missile stopped by an unloaded chunk
        Location[] prev = {muzzle.clone()};
        new TwoMissile(p, muzzle, d).speed(2.6).range(48).radius(0.4)
                .visual(core, true)
                .trail(pt -> {
                    if (pt.distanceSquared(prev[0]) < 0.25) return;
                    TwoFx.dust(pt, Color.fromRGB(0xFF5A10), 1.0f, 1, 0.02);
                    if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(pt, Particle.FLAME, 1, 0.03, 0.01);
                    if (TwoFx.rnd().nextInt(5) == 0) TwoFx.dust(pt, Color.fromRGB(0xFFE08A), 0.6f, 1, 0.05);
                    prev[0] = pt.clone();
                })
                .impact((at, hit, face) -> {
                    TwoFx.kill(core);
                    TwoFx.flash(at, Color.fromRGB(0xFF7A1A));
                    TwoFx.p(at, Particle.FLAME, 10, 0.2, 0.08);
                    TwoFx.p(at, Particle.LAVA, 2, 0.1, 0);
                    TwoFx.p(at, Particle.SMALL_FLAME, 6, 0.25, 0.12);
                    TwoFx.sound(at, Sound.ITEM_FIRECHARGE_USE, 0.7f, 1.3f);
                    TwoFx.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 0.35f, 1.6f);
                    if (hit != null) {
                        Damage.deal(p, hit, dmg);
                        hit.setFireTicks(Math.max(hit.getFireTicks(), 80));
                        AbilityModule m = AbilityModule.get();
                        if (m != null) m.fireItem(p, item, "on_hit", hit, null, null);
                    }
                }).launch();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDraw(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (TwoFx.wields(p, "minigun_draw")) startSpin(p);
        else if (TwoFx.wields(p, "thunder_lock")) startLock(p);
    }

    private static void startSpin(Player p) {
        Spin s = SPIN.computeIfAbsent(p.getUniqueId(), u -> new Spin());
        if (s.polling) return;
        s.polling = true;
        int spinup = (int) TwoFx.param("minigun_draw", "spinup_ticks", 60);
        int interval = (int) Math.max(1, TwoFx.param("minigun_draw", "fire_interval", 2));
        int overheat = (int) Math.max(10, TwoFx.param("minigun_draw", "overheat_ticks", 80));
        int lockout = (int) TwoFx.param("minigun_draw", "lockout_ticks", 100);
        int[] idle = {0};
        TwoFx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead()) return false;
            long now = TwoFx.now();
            boolean drawing = p.isHandRaised() && TwoFx.wields(p, "minigun_draw")
                    && itemIs(p.getActiveItem(), TwoFx.itemOf("minigun_draw"));
            if (!drawing) {
                s.heat = Math.max(0, s.heat - 2);
                return ++idle[0] < 40 || s.heat > 0;
            }
            idle[0] = 0;
            if (now < s.lockUntil) {
                if (now % 10 == 0) TwoFx.bar(p, "Inferno overheated · " + String.format(java.util.Locale.ROOT, "%.1f", (s.lockUntil - now) / 20.0) + "s", 0xFF5A2A);
                return true;
            }
            int used = p.getActiveItemUsedTime();
            Location eye = p.getEyeLocation();
            Vector d = eye.getDirection().normalize();
            Location muzzle = eye.clone().add(d.clone().multiply(1.0)).add(0, -0.2, 0);
            if (used < spinup) {
                double f = used / (double) spinup;
                if (used % 3 == 0) TwoFx.sound(muzzle, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 0.7f, (float) (0.5 + 1.5 * f));
                if (used % 6 == 0) TwoFx.sound(muzzle, Sound.ENTITY_MINECART_RIDING, 0.15f + (float) f * 0.25f, (float) (0.6 + f));
                if (used % 4 == 0) TwoFx.sound(muzzle, Sound.BLOCK_PISTON_CONTRACT, 0.12f + (float) f * 0.2f, (float) (0.8 + 1.1 * f));
                // embers are sucked into the barrels, faster as the spin builds
                if (used % 2 == 0) {
                    Vector off = new Vector(TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian());
                    if (off.lengthSquared() > 1e-4) TwoFx.trail(muzzle.clone().add(off.normalize().multiply(1.2)), muzzle,
                            f > 0.6 ? Color.fromRGB(0xFFE08A) : Color.fromRGB(0xFF7A1A), 6);
                }
                double a = used * (0.35 + f * 0.9);
                for (int k = 0; k < 3; k++) {
                    double ang = a + k * Math.PI * 2 / 3;
                    Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
                    if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
                    side.normalize();
                    Vector up = side.clone().crossProduct(d).normalize();
                    Location pt = muzzle.clone().add(side.multiply(Math.cos(ang) * 0.35)).add(up.multiply(Math.sin(ang) * 0.35));
                    if (f > 0.5) TwoFx.p(pt, Particle.SMALL_FLAME, 1, 0, 0);
                    else TwoFx.dust(pt, Color.fromRGB(0xFF9A3A), 0.6f, 1, 0);
                }
                TwoFx.bar(p, "SPINNING " + TwoFx.meter(f, 12, '▮', '▯'), 0xFFB347);
                return true;
            }
            if (used == spinup) {                            // fully spun: the barrels catch
                TwoFx.flash(muzzle, Color.fromRGB(0xFFB347));
                TwoFx.p(muzzle, Particle.FLAME, 12, 0.12, 0.1);
                TwoFx.sound(muzzle, Sound.ITEM_FIRECHARGE_USE, 1f, 0.7f);
                TwoFx.sound(muzzle, Sound.ENTITY_BLAZE_SHOOT, 0.8f, 0.6f);
                TwoFx.sound(muzzle, Sound.BLOCK_PISTON_EXTEND, 0.6f, 1.4f);
            }
            s.heat++;
            if (used % 4 == 0) TwoFx.sound(muzzle, Sound.ENTITY_MINECART_RIDING, 0.35f, 1.7f);   // steady whir under the shots
            if (s.heat % interval == 0) {
                int barrel = (s.heat / interval) % 3;              // the flash walks around the three barrels
                Vector side = d.clone().crossProduct(new Vector(0, 1, 0));
                if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
                side.normalize();
                Vector up = side.clone().crossProduct(d).normalize();
                double ang = barrel * Math.PI * 2 / 3 + used * 0.9;
                Location bm = muzzle.clone().add(side.clone().multiply(Math.cos(ang) * 0.18)).add(up.multiply(Math.sin(ang) * 0.18));
                fireArrow(p, jitter(d, 3), 3.2, 0.35f, true);
                if (barrel == 0) TwoFx.flash(bm, Color.fromRGB(0xFFB347));
                TwoFx.p(bm, Particle.FLAME, 3, 0.04, 0.06);
                TwoFx.p(bm, Particle.SMALL_FLAME, 2, 0.05, 0.04);
                TwoFx.p(muzzle.clone().add(side.multiply(0.35)), Particle.SMOKE, 1, 0.03, 0.03); // spent heat vents to the side
                TwoFx.sound(muzzle, Sound.ENTITY_ARROW_SHOOT, 0.55f, 1.5f + TwoFx.rnd().nextFloat() * 0.4f);
                TwoFx.sound(muzzle, Sound.ITEM_FIRECHARGE_USE, 0.18f, 1.8f + barrel * 0.1f);
                if (s.heat % (interval * 3) == 0) TwoFx.sound(muzzle, Sound.ENTITY_BLAZE_SHOOT, 0.35f, 1.8f);
            }
            double h = s.heat / (double) overheat;
            int col = h < 0.5 ? 0xFFB347 : h < 0.8 ? 0xFF7A2A : 0xFF2A2A;
            TwoFx.bar(p, "HEAT " + TwoFx.meter(h, 16, '█', '░'), col);
            if (h > 0.75) TwoFx.p(muzzle, Particle.SMOKE, 2, 0.1, 0.02);
            if (s.heat >= overheat) {
                s.lockUntil = now + lockout;
                s.heat = 0;
                p.clearActiveItem();
                TwoFx.p(muzzle, Particle.LARGE_SMOKE, 18, 0.25, 0.04);
                TwoFx.p(muzzle, Particle.LAVA, 6, 0.2, 0);
                TwoFx.sound(muzzle, Sound.BLOCK_FIRE_EXTINGUISH, 1f, 0.8f);
                TwoFx.sound(muzzle, Sound.BLOCK_LAVA_EXTINGUISH, 0.8f, 0.6f);
                TwoFx.bar(p, "OVERHEATED", 0xFF2A2A);
                // smoke keeps pouring for a moment
                TwoFx.loop(2, 4, i -> {
                    if (!p.isOnline() || i > lockout / 4) return false;
                    TwoFx.p(p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.8)).add(0, -0.3, 0), Particle.SMOKE, 2, 0.08, 0.02);
                    return true;
                }, null);
            }
            return true;
        }, () -> s.polling = false);
    }

    private static boolean itemIs(ItemStack s, String id) {
        return s != null && id.equals(ItemModule.idOf(s));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArrowHit(ProjectileHitEvent e) {
        if (e.getHitEntity() instanceof LivingEntity le && e.getEntity().getPersistentDataContainer().has(STREAM, PersistentDataType.BYTE)) {
            le.setNoDamageTicks(0); // a minigun stream is not swallowed by invulnerability frames
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        SPIN.remove(e.getPlayer().getUniqueId());
        LOCKS.remove(e.getPlayer().getUniqueId());
    }

    // ================================================================== Zeus' Repeater (thunder_lock)

    private record Lock(LivingEntity target, long until) {}

    private static final Map<UUID, Lock> LOCKS = new HashMap<>();
    private static final Set<UUID> LOCK_POLL = new HashSet<>();
    private static final Map<UUID, Integer> MOB_VOLLEYS = new HashMap<>();

    private static void startLock(Player p) {
        if (!LOCK_POLL.add(p.getUniqueId())) return;
        double range = TwoFx.param("thunder_lock", "lock_range", 30);
        String id = TwoFx.itemOf("thunder_lock");
        TwoFx.loop(1, 2, t -> {
            if (!p.isOnline() || !p.isHandRaised() || !itemIs(p.getActiveItem(), id)) return false;
            LivingEntity pick = TwoFx.crosshair(p, range, 10);
            Lock cur = LOCKS.get(p.getUniqueId());
            if (pick != null) {
                if (cur == null || !pick.equals(cur.target())) {
                    if (cur != null) TwoGlow.clear(cur.target());
                    TwoFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 2f);
                    p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.4f, 2f);
                }
                LOCKS.put(p.getUniqueId(), new Lock(pick, TwoFx.now() + 100));
                TwoGlow.mark(List.of(p), pick, 100, Color.fromRGB(0x7FE3FF));
                TwoFx.dust(TwoFx.center(pick).add(0, pick.getHeight() / 2 + 0.4, 0), SPARK, 1.0f, 2, 0.15);
                TwoFx.bar(p, "⚡ LOCKED · " + name(pick) + " · " + (int) p.getLocation().distance(pick.getLocation()) + "m", 0x7FE3FF);
            } else if (cur == null) {
                TwoFx.bar(p, "⚡ searching…", 0x5A8FA8);
            }
            return true;
        }, () -> LOCK_POLL.remove(p.getUniqueId()));
    }

    private static String name(LivingEntity e) {
        return e instanceof Player pl ? pl.getName() : ItemModule.cap(e.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
    }

    private static int nextVolley(LivingEntity c, AbilityContext ctx) {
        if (c instanceof Player p) {
            String id = TwoFx.itemOf("thunder_lock");
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
                ItemStack s = p.getInventory().getItem(slot);
                if (!itemIs(s, id)) continue;
                int[] n = {0};
                s.editPersistentDataContainer(pdc -> {
                    n[0] = pdc.getOrDefault(VOLLEYS, PersistentDataType.INTEGER, 0) + 1;
                    pdc.set(VOLLEYS, PersistentDataType.INTEGER, n[0]);
                });
                return n[0];
            }
        }
        return MOB_VOLLEYS.merge(c.getUniqueId(), 1, Integer::sum);
    }

    private static boolean thunderLock(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Projectile proj = ctx.projectile();
        if (proj != null) proj.remove();
        int bolts = (int) Math.max(1, ctx.num("bolts", 3));
        int every = (int) Math.max(1, ctx.num("explosion_every", 3));
        double exDamage = ctx.num("explosion_damage", 10);
        double turn = ctx.num("turn_rate", 0.25);
        boolean explosive = nextVolley(c, ctx) % every == 0;
        double dmg = (ctx.def() != null ? ctx.def().stat("projectile_damage", 15) : 15) * 0.6;
        LivingEntity lock = null;
        Lock l = LOCKS.get(c.getUniqueId());
        if (l != null && l.until() >= TwoFx.now() && l.target().isValid() && !l.target().isDead()
                && l.target().getWorld().equals(c.getWorld())) lock = l.target();
        if (lock == null && !(c instanceof Player)) lock = ctx.target();
        LivingEntity target = lock;
        ItemStack item = ctx.item();
        if (explosive && c instanceof Player p) TwoFx.bar(p, "⚡ THUNDER VOLLEY ⚡", 0xFFF07A);
        for (int i = 0; i < bolts; i++) {
            boolean last = i == bolts - 1;
            TwoFx.later(i * 4L, () -> {
                if (!c.isValid() || c.isDead()) return;
                Vector d = TwoFx.dir(ctx);
                Location eye = c.getEyeLocation();
                Location start = eye.clone().add(d.clone().multiply(0.7)).add(0, -0.15, 0);
                TwoFx.sound(start, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.55f, 1.6f + TwoFx.rnd().nextFloat() * 0.3f);
                TwoFx.sound(start, Sound.ITEM_CROSSBOW_SHOOT, 0.8f, 1.4f);
                TwoFx.p(start, Particle.ELECTRIC_SPARK, 8, 0.15, 0.2);
                Location[] prev = {start.clone()};
                TwoMissile mis = new TwoMissile(c, start, d).speed(3.0).range(64).radius(0.45)
                        .trail(pt -> {
                            if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(pt, Particle.ELECTRIC_SPARK, 1, 0.05, 0.02);
                            if (pt.distanceSquared(prev[0]) > 1.4) {
                                TwoFx.arc(prev[0], pt, BOLT, 0.7f);
                                prev[0] = pt.clone();
                            }
                        })
                        .impact((at, hit, face) -> {
                            TwoFx.p(at, Particle.ELECTRIC_SPARK, 14, 0.25, 0.3);
                            TwoFx.flash(at, SPARK);
                            TwoFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.7f, 1.3f);
                            if (hit != null) {
                                Damage.deal(c, hit, dmg);
                                AbilityModule m = AbilityModule.get();
                                if (m != null && item != null) m.fireItem(c, item, "on_hit", hit, null, null);
                            }
                            if (last && explosive) thunderBlast(c, at, exDamage);
                        });
                if (target != null) mis.homing(target, turn);
                mis.launch();
            });
        }
        return true;
    }

    private static void thunderBlast(LivingEntity c, Location at, double damage) {
        World w = at.getWorld();
        w.strikeLightningEffect(at);
        TwoFx.p(at, Particle.EXPLOSION, 3, 0.6, 0);
        TwoFx.flash(at, Color.WHITE);
        TwoFx.ring(at, 3, 28, l -> TwoFx.dust(l, SPARK, 1.4f, 1, 0));
        for (int k = 0; k < 6; k++) {
            Location end = at.clone().add(TwoFx.rnd().nextGaussian() * 2, TwoFx.rnd().nextDouble() * 2, TwoFx.rnd().nextGaussian() * 2);
            TwoFx.arc(at, end, BOLT, 0.8f);
        }
        TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.4f);
        for (LivingEntity e : TwoFx.near(c, at, 3)) {
            Damage.deal(c, e, damage);
            Damage.knock(e, at, 0.6, 0.35);
        }
    }

    // ================================================================== Singularity Crossbow

    private static boolean singularity(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Projectile proj = ctx.projectile();
        Vector d = proj != null && proj.getVelocity().lengthSquared() > 0.01 ? proj.getVelocity().normalize() : TwoFx.dir(ctx);
        if (proj != null) proj.remove();
        double radius = ctx.num("radius", 7);
        double pull = ctx.num("pull", 0.35);
        int duration = (int) ctx.num("duration", 40);
        double damage = ctx.num("damage", 16);
        Location start = c.getEyeLocation().add(d.clone().multiply(0.8)).add(0, -0.1, 0);
        ItemDisplay orb = TwoFx.itemDisplay(start, new ItemStack(Material.BLACK_CONCRETE), 0.45f);
        orb.setBrightness(new Display.Brightness(0, 0));
        TwoFx.spin(orb, new Vector3f(0.3f, 1, 0.2f), 0.5f, new Vector3f(0.45f), new Quaternionf(), false, i -> i < 200);
        TwoFx.sound(start, Sound.ITEM_CROSSBOW_SHOOT, 1f, 0.6f);
        TwoFx.sound(start, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 0.5f);
        new TwoMissile(c, start, d).speed(1.4).gravity(0.012).range(56).radius(0.5)
                .visual(orb, false)
                .trail(pt -> {
                    TwoFx.p(pt, Particle.SQUID_INK, 1, 0.04, 0.01);
                    TwoFx.p(pt, Particle.REVERSE_PORTAL, 2, 0.08, 0.02);
                })
                .impact((at, hit, face) -> {
                    TwoFx.kill(orb);
                    Location centre = at.clone();
                    if (face != null) centre.add(face.getDirection().multiply(0.6));
                    if (hit != null) centre = TwoFx.center(hit);
                    blackHole(c, centre.add(0, 0.6, 0), radius, pull, duration, damage);
                }).launch();
        return true;
    }

    private static void blackHole(LivingEntity c, Location centre, double radius, double pull, int duration, double damage) {
        World w = centre.getWorld();
        BlockDisplay core = TwoFx.blockDisplay(centre, Material.BLACK_CONCRETE.createBlockData(), 0.01f);
        core.setBrightness(new Display.Brightness(0, 0));
        BlockDisplay horizon = TwoFx.blockDisplay(centre, Material.PURPLE_STAINED_GLASS.createBlockData(), 0.01f);
        BlockDisplay disk = TwoFx.blockDisplay(centre, Material.MAGENTA_STAINED_GLASS.createBlockData(), 0.01f);
        TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(1.3f), 6);
        TwoFx.morphCentered(horizon, new Quaternionf(), new Vector3f(2.1f), 8);
        boolean[] alive = {true};
        TwoFx.later(7, () -> {
            TwoFx.spin(core, new Vector3f(1, 1, 0), 0.22f, new Vector3f(1.3f), new Quaternionf(), true, i -> alive[0]);
            TwoFx.spin(horizon, new Vector3f(-0.4f, 1, 0.6f), -0.15f, new Vector3f(2.1f), new Quaternionf(), true, i -> alive[0]);
            Quaternionf tilt = new Quaternionf().rotationX((float) Math.toRadians(18));
            TwoFx.spin(disk, new Vector3f(0, 1, 0), 0.3f, new Vector3f(5.2f, 0.05f, 5.2f), tilt, true, i -> alive[0]);
        });
        TwoFx.sound(centre, Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.4f, 0.6f);
        TwoFx.sound(centre, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.5f);
        TwoFx.flash(centre, VIOLET);
        Set<Projectile> captured = new HashSet<>();
        Vector up = new Vector(0, 1, 0);
        TwoFx.loop(0, 1, t -> {
            if (t >= duration || !centre.isChunkLoaded()) return false;
            // accretion ring and inflow
            double spin = t * 0.35;
            for (int k = 0; k < 20; k++) {
                double a = spin + Math.PI * 2 * k / 20;
                double r = 2.4 + 0.3 * Math.sin(a * 3 + t * 0.2);
                Location pt = centre.clone().add(Math.cos(a) * r, Math.sin(a) * r * 0.32, Math.sin(a) * r);
                TwoFx.dust(pt, k % 3 == 0 ? VIOLET : VOID, 1.1f, 1, 0);
            }
            for (int k = 0; k < 7; k++) {
                Vector v = new Vector(TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian());
                if (v.lengthSquared() < 1e-4) continue;
                Location from = centre.clone().add(v.normalize().multiply(radius * (0.6 + TwoFx.rnd().nextDouble() * 0.4)));
                TwoFx.trail(from, centre, k % 2 == 0 ? VIOLET : Color.fromRGB(0x16001F), 12 + TwoFx.rnd().nextInt(8));
            }
            TwoFx.p(centre, Particle.PORTAL, 6, 0.6, 0.6);
            if (t % 3 == 0) TwoFx.p(centre, Particle.SQUID_INK, 2, 0.3, 0.02);
            if (t % 10 == 0) TwoFx.sound(centre, Sound.BLOCK_BEACON_AMBIENT, 1.2f, 0.5f);
            // pull victims
            for (LivingEntity e : TwoFx.near(c, centre, radius)) {
                Vector to = centre.toVector().subtract(TwoFx.center(e).toVector());
                double dist = to.length();
                if (dist < 0.6) { e.setVelocity(e.getVelocity().multiply(0.3)); continue; }
                double f = pull * (0.55 + 0.45 * (1 - dist / radius));
                Vector v = to.normalize().multiply(f).add(up.clone().multiply(0.04));
                TwoFx.push(e, e.getVelocity().multiply(0.55).add(v));
                e.setFallDistance(0);
            }
            // capture projectiles: they spiral in
            for (Projectile pr : w.getNearbyEntitiesByType(Projectile.class, centre, radius)) {
                if (pr.getLocation().distanceSquared(centre) > radius * radius) continue;
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(pr.getLocation(), pr.getShooter() instanceof org.bukkit.entity.Entity shooter ? shooter.getUniqueId() : null)) continue;
                captured.add(pr);
                pr.setGravity(false);
                Vector radial = centre.toVector().subtract(pr.getLocation().toVector());
                double dist = radial.length();
                if (dist < 0.4) { pr.setVelocity(new Vector()); continue; }
                radial.normalize();
                Vector tangent = up.clone().crossProduct(radial).normalize();
                pr.setVelocity(radial.multiply(0.22 + 0.2 * (1 - dist / radius)).add(tangent.multiply(0.4)));
            }
            return true;
        }, () -> {
            alive[0] = false;
            TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(0.05f), 3);
            TwoFx.morphCentered(horizon, new Quaternionf(), new Vector3f(0.05f), 3);
            TwoFx.morphCentered(disk, new Quaternionf(), new Vector3f(0.05f, 0.02f, 0.05f), 3);
            TwoFx.sound(centre, Sound.BLOCK_BEACON_DEACTIVATE, 1.4f, 0.5f);
            TwoFx.later(4, () -> collapse(c, centre, radius, damage, captured, core, horizon, disk));
        });
    }

    private static void collapse(LivingEntity c, Location centre, double radius, double damage, Set<Projectile> captured, BlockDisplay... displays) {
        for (BlockDisplay d : displays) TwoFx.kill(d);
        for (Projectile pr : captured) {
            if (!pr.isValid()) continue;
            TwoFx.p(pr.getLocation(), Particle.SMOKE, 3, 0.05, 0.02);
            pr.remove();
        }
        TwoFx.flash(centre, VIOLET);
        TwoFx.p(centre, Particle.EXPLOSION_EMITTER, 1, 0, 0);
        TwoFx.p(centre, Particle.SONIC_BOOM, 1, 0, 0);
        TwoFx.p(centre, Particle.REVERSE_PORTAL, 80, 0.4, 0.9);
        TwoFx.sound(centre, Sound.ENTITY_GENERIC_EXPLODE, 1.8f, 0.6f);
        TwoFx.sound(centre, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.2f, 0.8f);
        BlockData ground = TwoFx.groundData(TwoFx.ground(centre));
        for (int k = 0; k < 3; k++) {
            int step = k;
            TwoFx.later(k * 2L, () -> {
                double r = radius * (0.35 + 0.33 * step);
                TwoFx.ringDust(centre, r, step % 2 == 0 ? VIOLET : VOID, 1.8f);
                TwoFx.ring(TwoFx.ground(centre).add(0, 0.1, 0), r, 18, l -> TwoFx.block(l, ground, 2, 0.2));
            });
        }
        for (LivingEntity e : TwoFx.near(c, centre, radius)) {
            Damage.deal(c, e, damage);
            Vector out = TwoFx.center(e).toVector().subtract(centre.toVector());
            if (out.lengthSquared() < 1e-3) out = new Vector(TwoFx.rnd().nextGaussian(), 0, TwoFx.rnd().nextGaussian());
            TwoFx.push(e, out.normalize().multiply(1.6).setY(0.65));
        }
    }

    private static void shutdown() {
        SPIN.clear();
        LOCKS.clear();
        LOCK_POLL.clear();
        MOB_VOLLEYS.clear();
    }
}
