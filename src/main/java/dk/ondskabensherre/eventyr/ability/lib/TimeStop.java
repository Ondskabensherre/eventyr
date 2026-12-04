package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleFunction;

/**
 * The timestop library ability. Everything inside the radius stops except the caster and the caster's teammates
 * (and their pets and summons): mobs and bosses lose AI and gravity, enemy players are pinned (no movement, jumping,
 * attacks or item use; the camera stays free), and projectiles, falling blocks, primed TNT and items in flight hang
 * in the air with their velocity, fuse and pickup delay saved. Things that enter the radius while time is stopped
 * stop too. When time resumes (or the plugin disables) every saved value is put back exactly.
 * Visuals: a grey/sepia shockwave to the radius, a ticking clock, a faint shimmer on everything frozen and a
 * contracting "time resumes" ring with a whoosh.
 */
public final class TimeStop {
    private TimeStop() {}

    private static final Color SEPIA = Color.fromRGB(0xB89B72);
    private static final Color GREY = Color.fromRGB(0xA7A7A7);
    private static final Color PALE = Color.fromRGB(0xE8DCC4);
    private static final int OPEN = 8, CLOSE = 6, SHIMMER_CAP = 40;

    /** Non-living things hung by any running stop (so two overlapping stops never save each other's frozen state). */
    private static final Map<UUID, Hung> HUNG = new HashMap<>();

    /** Saved state of a hung projectile, falling block, primed TNT or item. */
    private static final class Hung {
        int users;
        final Entity e;
        final Vector velocity, acceleration, pos;
        final boolean gravity;
        final int fuse, pickup;

        Hung(Entity e) {
            this.e = e;
            this.velocity = e.getVelocity();
            this.acceleration = e instanceof Fireball fb ? fb.getAcceleration() : null;
            this.pos = e.getLocation().toVector();
            this.gravity = e.hasGravity();
            this.fuse = e instanceof TNTPrimed t ? t.getFuseTicks() : 0;
            this.pickup = e instanceof Item i ? i.getPickupDelay() : 0;
            e.setGravity(false);
            e.setVelocity(new Vector());
            if (e instanceof Fireball fb) fb.setAcceleration(new Vector());
            if (e instanceof Item i) i.setPickupDelay(Short.MAX_VALUE);
        }

        void hold() {
            e.setVelocity(new Vector());
            if (e instanceof TNTPrimed t) t.setFuseTicks(fuse);
            Location l = e.getLocation();
            if (l.toVector().distanceSquared(pos) > 0.0025) e.teleport(pos.toLocation(e.getWorld(), l.getYaw(), l.getPitch()));
        }

        void restore() {
            if (!e.isValid()) return;
            e.setGravity(gravity);
            if (e instanceof Fireball fb && acceleration != null) fb.setAcceleration(acceleration);
            if (e instanceof TNTPrimed t) t.setFuseTicks(fuse);
            if (e instanceof Item i) i.setPickupDelay(pickup);
            e.setVelocity(velocity);
        }
    }

    /** Saved state of a frozen living thing. */
    private record Frozen(LivingEntity e) {}

    static boolean cast(AbilityContext ctx, Map<UUID, double[]> stored, DoubleFunction<String> hearts) {
        return start(ctx.caster(), Math.max(2, ctx.num("radius", 10)), Math.max(20, (int) ctx.num("duration", 100)), stored, hearts);
    }

    /** Last Second shares the library freeze, including entrants, projectiles and half-duration bosses. */
    public static void start(LivingEntity caster, double radius, int ticks) {
        start(caster, radius, ticks, new HashMap<>(), n -> Long.toString(Math.round(n)));
    }

    public static boolean boss(LivingEntity e) {
        return !(e instanceof Player) && (e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS)
                || e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY) || Fx.maxHealth(e) > 150);
    }

    public static java.util.List<LivingEntity> targets(LivingEntity caster, Location center, double radius) {
        java.util.List<LivingEntity> out = new java.util.ArrayList<>();
        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (e instanceof LivingEntity le && stops(caster, le) && e.getLocation().distanceSquared(center) <= radius * radius) out.add(le);
        }
        return out;
    }

    private static boolean start(LivingEntity c, double radius, int dur, Map<UUID, double[]> stored, DoubleFunction<String> hearts) {
        UUID source = UUID.randomUUID();
        Location center = c.getLocation();
        World w = center.getWorld();
        Fx.sound(center, Sound.BLOCK_BELL_RESONATE, 1.4f, 0.5f);
        Fx.sound(center, Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.6f);
        Fx.sound(center, Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1f, 0.5f);
        Fx.sound(center, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.6f, 1.6f);
        dk.ondskabensherre.eventyr.mythic.Cine.glint(center.clone().add(0, 0.15, 0), 0x9FD8FF);
        Map<UUID, Frozen> frozen = new LinkedHashMap<>();
        Map<UUID, Hung> hung = new LinkedHashMap<>();
        long start = Bukkit.getCurrentTick(), end = start + dur;
        Runnable worldEnd = TimeStopWorld.begin(center, radius, dur, c);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || !c.getWorld().equals(w)) return false;
            long now = Bukkit.getCurrentTick();
            int left = (int) (end - now);
            if (t < OPEN) shockwave(center, radius * (t + 1) / OPEN, t);
            if (t % 2 == 0) scan(c, center, radius, left, frozen, hung, stored, source);
            for (Hung h : hung.values()) if (h.e.isValid()) h.hold();
            for (Frozen f : frozen.values()) {
                LivingEntity v = f.e();
                if (!v.isValid()) continue;
                if (Freeze.held(v)) v.setVelocity(new Vector());
            }
            if (t % 2 == 1) shimmer(frozen, hung);
            if (t >= OPEN && t % 10 == 0) Fx.ringDust(center.clone().add(0, 0.15, 0), radius, SEPIA, 1.1f);
            if (t % 10 == 0) {
                boolean tock = (t / 10) % 2 == 1;
                Fx.sound(center, Sound.BLOCK_NOTE_BLOCK_HAT, 1f, tock ? 0.55f : 0.75f);
                Fx.sound(center, Sound.BLOCK_COMPARATOR_CLICK, 0.8f, tock ? 0.6f : 0.8f);
            }
            if (t % 10 == 0 && c instanceof Player cp) {
                cp.sendActionBar(Component.text("Time stopped · " + String.format(Locale.ROOT, "%.1f", Math.max(0, left) / 20.0) + "s",
                        TextColor.color(0xE8DCC4)));
            }
            if (left <= CLOSE && left > 0) {                       // the world inhales before time resumes
                double rr = radius * left / (double) CLOSE;
                Fx.ring(center.clone().add(0, 0.3, 0), rr, Math.min(60, (int) (rr * 6)), l -> Fx.dust(l, PALE, 1.3f, 1, 0));
                if (left == CLOSE) Fx.sound(center, Sound.ITEM_TRIDENT_RIPTIDE_1, 1f, 0.6f);
            }
            return now < end;
        }, () -> { worldEnd.run(); resume(c, center, radius, frozen, hung, stored, hearts, source); });
        return true;
    }

    // ------------------------------------------------------------------ who stops

    /** Living things that stop: everyone but the caster, its teammates and their pets/summons. */
    private static boolean stops(LivingEntity c, LivingEntity e) {
        if (e.equals(c) || e.isDead() || !e.isValid() || e.isInvulnerable() && !boss(e)) return false;
        if (e instanceof ArmorStand || e instanceof Mannequin && !dk.ondskabensherre.eventyr.dummy.DummyModule.isDummy(e) || e instanceof Display) return false;
        return hostileOwner(c, e);
    }

    /** Allegiance is independent of whether a projectile's shooter is still alive or damageable. */
    private static boolean hostileOwner(LivingEntity c, LivingEntity e) {
        if (!(c instanceof Player cp)) return Fx.foe(c, e);         // a mob's timestop spares its fellow monsters
        if (e instanceof Player tp) {
            if (tp.getGameMode() == GameMode.CREATIVE || tp.getGameMode() == GameMode.SPECTATOR) return false;
            // teammates are spared, except an opponent in a /duel (same rule as hits) or when the caster turned
            // /teamfreeze on
            return tp.getWorld().getPVP() && (!Targets.teammates(cp, tp) || dk.ondskabensherre.eventyr.util.DuelOverrides.allowed(cp, tp)
                    || dk.ondskabensherre.eventyr.util.TeamFreeze.on(cp));
        }
        UUID owner = Fx.ownerOf(e);
        if (owner == null && e instanceof Tameable tm && tm.isTamed()) owner = tm.getOwnerUniqueId();
        if (owner != null) {
            if (owner.equals(cp.getUniqueId())) return false;
            Player op = Bukkit.getPlayer(owner);
            if (op != null && Targets.teammates(cp, op)) return false;
        }
        return true;
    }

    /** Shares the living-target allegiance rules with every scripted and vanilla projectile. */
    static boolean stopsProjectile(LivingEntity caster, UUID source) {
        if (source == null) return true; // environmental projectiles have no friendly owner
        if (source.equals(caster.getUniqueId())) return false;
        Entity entity = Bukkit.getEntity(source);
        if (entity instanceof LivingEntity living) return hostileOwner(caster, living);
        return true;
    }

    private static UUID projectileSource(Entity entity) {
        if (entity instanceof Projectile p && p.getShooter() instanceof Entity shooter) return shooter.getUniqueId();
        if (entity instanceof TNTPrimed t && t.getSource() != null) return t.getSource().getUniqueId();
        if (entity instanceof Item item) return item.getThrower();
        return null;
    }

    /** Non-living things that hang: projectiles in flight, falling blocks, primed TNT, items in the air. */
    private static boolean hangs(Entity e) {
        if (e instanceof AbstractArrow a) return !a.isInBlock() && !a.isOnGround();
        if (e instanceof Projectile) return true;
        if (e instanceof FallingBlock || e instanceof TNTPrimed) return true;
        return e instanceof Item i && !i.isOnGround();
    }

    private static void scan(LivingEntity c, Location center, double radius, int left, Map<UUID, Frozen> frozen,
                             Map<UUID, Hung> hung, Map<UUID, double[]> stored, UUID source) {
        if (left <= 0) return;
        double r2 = radius * radius;
        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            UUID id = e.getUniqueId();
            if (frozen.containsKey(id) || hung.containsKey(id) || e.getLocation().distanceSquared(center) > r2) continue;
            if (e instanceof LivingEntity v) {
                if (!stops(c, v)) continue;
                int hold = boss(v) ? left / 2 : left;
                if (hold <= 0) continue;
                Frozen f = new Frozen(v);
                frozen.put(id, f);
                stored.putIfAbsent(id, new double[1]);
                Freeze.holdStop(v, source, hold);
                if (v instanceof Player vp) {
                    vp.sendActionBar(Component.text("Time has stopped", TextColor.color(0xE8DCC4)));
                    vp.playSound(vp.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.8f, 0.5f);
                }
                Fx.dust(Fx.center(v), GREY, 1.5f, 8, v.getWidth() * 0.5);
            } else if (hangs(e) && stopsProjectile(c, projectileSource(e))) {
                Hung h = HUNG.computeIfAbsent(id, key -> new Hung(e));
                h.users++;
                hung.put(id, h);
                HUNG.put(id, h);
                Fx.p(e.getLocation(), Particle.END_ROD, 2, 0.05, 0);
            }
        }
    }

    // ------------------------------------------------------------------ visuals

    /** Grey/sepia shockwave: a ground ring and a fainter ring at chest height racing out to the radius. */
    private static void shockwave(Location center, double rr, int t) {
        Fx.ring(center.clone().add(0, 0.2, 0), rr, Math.min(70, (int) (rr * 6)), l -> Fx.dust(l, t % 2 == 0 ? SEPIA : GREY, 1.6f, 1, 0));
        Fx.ring(center.clone().add(0, 1.4, 0), rr * 0.92, Math.min(36, (int) (rr * 3)), l -> Fx.dust(l, PALE, 1.0f, 1, 0));
        if (t == 0) Fx.p(center.clone().add(0, 1, 0), Particle.END_ROD, 20, 0.3, 0.25);
        if (t % 2 == 0) Fx.sound(center, Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1.2f - t * 0.08f);
    }

    /** A faint outline on frozen things: two specks on each one's bounding box (capped). */
    private static void shimmer(Map<UUID, Frozen> frozen, Map<UUID, Hung> hung) {
        int shown = 0;
        for (Frozen f : frozen.values()) {
            if (shown >= SHIMMER_CAP) return;
            if (!f.e().isValid() || !Freeze.held(f.e())) continue;
            speck(f.e().getBoundingBox(), f.e().getWorld(), 2);
            shown++;
        }
        for (Hung h : hung.values()) {
            if (shown++ >= SHIMMER_CAP) return;
            if (h.e.isValid()) speck(h.e.getBoundingBox(), h.e.getWorld(), 1);
        }
    }

    private static void speck(BoundingBox b, World w, int n) {
        var r = Fx.rnd();
        for (int i = 0; i < n; i++) {
            double x = b.getMinX() + r.nextDouble() * b.getWidthX();
            double y = b.getMinY() + r.nextDouble() * b.getHeight();
            double z = b.getMinZ() + r.nextDouble() * b.getWidthZ();
            switch (r.nextInt(3)) {                      // snap one axis to a face so the specks trace the outline
                case 0 -> x = r.nextBoolean() ? b.getMinX() : b.getMaxX();
                case 1 -> y = r.nextBoolean() ? b.getMinY() : b.getMaxY();
                default -> z = r.nextBoolean() ? b.getMinZ() : b.getMaxZ();
            }
            Fx.dust(new Location(w, x, y, z), r.nextBoolean() ? SEPIA : PALE, 0.6f, 1, 0);
        }
    }

    // ------------------------------------------------------------------ time resumes

    private static void resume(LivingEntity c, Location center, double radius, Map<UUID, Frozen> frozen, Map<UUID, Hung> hung,
                               Map<UUID, double[]> stored, DoubleFunction<String> hearts, UUID source) {
        for (Iterator<Map.Entry<UUID, Hung>> it = hung.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Hung> en = it.next();
            if (--en.getValue().users <= 0) {
                HUNG.remove(en.getKey(), en.getValue());
                en.getValue().restore();
            }
            it.remove();
        }
        for (Frozen f : frozen.values()) {
            LivingEntity v = f.e();
            double[] s = stored.remove(v.getUniqueId());
            Freeze.releaseStop(v, source);
            if (!v.isValid()) continue;
            if (s != null && s[0] > 0 && !v.isDead() && c.isValid()) { // every blow lands at once
                Location at = Fx.center(v);
                Damage.deal(c, v, s[0]);
                Fx.p(at, Particle.CRIT, 20, 0.4, 0.4);
                Fx.p(at, Particle.SWEEP_ATTACK, 2, 0.3, 0);
                Fx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
                OnHitAbilities.popup(v, hearts.apply(s[0]) + "❤", 0xE8DCC4);
            }
        }
        frozen.clear();
        if (center.getWorld() == null) return;
        Location mid = center.clone().add(0, 1, 0);
        dk.ondskabensherre.eventyr.mythic.Cine.glint(mid, 0xE8D7A8);
        Fx.p(mid, Particle.END_ROD, 24, 0.4, 0.35);
        Fx.p(mid, Particle.CLOUD, 16, 0.6, 0.2);
        Fx.ring(center.clone().add(0, 0.4, 0), Math.min(radius, 4), 24, l -> Fx.dust(l, PALE, 1.6f, 1, 0));
        Fx.sound(center, Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, 0.6f);
        Fx.sound(center, Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 0.8f);
        Fx.sound(center, Sound.BLOCK_BELL_USE, 1.2f, 0.7f);
        Fx.sound(center, Sound.BLOCK_BEACON_DEACTIVATE, 1f, 0.7f);
        Fx.sound(center, Sound.BLOCK_GLASS_BREAK, 0.8f, 0.6f);
    }

}
