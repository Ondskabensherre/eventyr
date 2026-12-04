package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.Vector;
import java.util.List;

/** Rapid seeking fire mage, earned Inferno, focused bombardment and a steerable meteor. No terrain mutation. */
final class Skyfire implements Moveset {
    static final int FIRE = 0xFF6028, SUN = 0xFFE9A0;
    static final int INFERNO_TICKS = 120, STORM_METEORS = 36;
    static final double EMBER = 30, FLARE = 50, STORM_HIT = 24, STORM_FINALE = 180;
    @Override public boolean melee() { return false; }
    @Override public int color() { return FIRE; }
    @Override public String glyph() { return "✹"; }

    /** Owner 2026-11-04: everything the Skyfire hits burns, so animals it kills drop cooked meat (vanilla smelts burning drops). */
    @Override public void dealt(Player p, PState s, LivingEntity victim, org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!(victim instanceof Player)) victim.setFireTicks(Math.max(victim.getFireTicks(), 40));
    }
    private static double pw() { return Power.of("skyfire_scepter"); }
    static boolean inferno(PState s, long now) { return now < s.infernoUntil; }
    static int cadence(PState s, long now) { return inferno(s, now) ? 5 : 6; }

    /** Entirely beneficial Heat. Spamming during Inferno cannot extend it indefinitely. */
    static double heat(PState s, long now) {
        s.lastCast = now;
        if (!inferno(s, now)) {
            s.heat = Math.min(100, s.heat + 20);
            if (s.heat >= 100) { s.heat = 0; s.infernoUntil = now + INFERNO_TICKS; }
        }
        return inferno(s, now) ? 1.25 : 1;
    }
    private static double castHeat(Player p, PState s) {
        long now = Bukkit.getCurrentTick();
        boolean active = inferno(s, now);
        double m = heat(s, now);
        if (!active && inferno(s, now)) {
            MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.5f);
            MFx.sound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1.1f, 0.6f);
            p.sendActionBar(Component.text("INFERNO · six seconds of solar fury", TextColor.color(SUN)));
            MythicModule.pauseHud(p, 25);
        }
        return m;
    }
    @Override public AbilityRef override(Player p, PState s, AbilityRef ref) {
        ItemDef def = dk.ondskabensherre.eventyr.Eventyr.get().content().items.get("skyfire_scepter");
        if (def == null) return null;
        AbilityRef fast = ref.withParams(ref.params);
        if (inferno(s, Bukkit.getCurrentTick())) fast.cooldown = Math.max(1, ref.cooldown * 4 / 5);
        return switch (ref.id) {
            case "fireball" -> Cine.takeOver(p, def, fast, "Fireball", () -> {
                double m = castHeat(p, s);
                fireball(p, s, ref.num("damage", 28.8) * 2 * m, (ref.num("power", 3) + 3) * Math.sqrt(m));
            });
            case "meteor" -> Cine.takeOver(p, def, fast, "Skyfall", () -> {
                double m = castHeat(p, s);
                skyfall(p, (int) ref.num("count", 6), ref.num("damage", 64.8) * m, ref.num("radius", 6) * Math.sqrt(m));
            });
            case "sig:sunlance_descent" -> Cine.takeOver(p, def, fast, "Sunlance Descent", () -> sunlance(p, s, castHeat(p, s)));
            default -> null;
        };
    }
    /** Owned gather: never repeatedly applies Slowness or recoil to the caster. */
    private static void gather(Player p, PState s, int ticks, Runnable release) {
        int duration = inferno(s, Bukkit.getCurrentTick()) ? Math.max(1, ticks - 1) : ticks;
        MFx.start(p, age -> {
            flame(MFx.hand(p), age, 0.3);
            if (age + 1 < duration) return true;
            release.run(); return false;
        });
    }
    /** White core, orange body, dark smoke, corkscrew embers and translucent heat ripples. */
    static void flame(Location at, int age, double scale) {
        MFx.fx(Particle.FLAME, at, 2, scale * 0.2, 0.015);
        MFx.dust(at.clone().add(0, -0.1, 0), 0x291318, (float) (0.8 + scale * 0.3), 1, 0);
        MFx.dust(at, SUN, (float) (0.5 + scale * 0.25), 1, 0);
        double a = age * 0.9;
        Location ember = at.clone().add(Math.cos(a) * scale, Math.sin(a) * scale, Math.sin(a * 0.7) * scale);
        MFx.dust(ember, FIRE, 1.1f, 1, 0);
        if (age % 3 == 0) MFx.fx(Particle.SMOKE, at, 1, scale * 0.2, 0.006);
    }
    private static LivingEntity lock(Player p, double range) {
        LivingEntity looking = Targets.looking(p, range);
        if (looking != null) return looking;
        return Targets.cone(p, range, 28).stream().filter(p::hasLineOfSight)
                .min(java.util.Comparator.comparingDouble(e -> e.getLocation().distanceSquared(p.getLocation()))).orElse(null);
    }
    private static void seek(Bolt b, Player p, double range) { b.seek = lock(p, range); b.turn = 0.32; }
    private static void telegraph(Player p, Location at, double radius, int ticks, int rgb) {
        MFx.start(p, age -> { Cine.telegraph(at, radius, ticks, rgb, Particle.SMALL_FLAME); return false; });
    }
    private static void fireball(Player p, PState s, double damage, double radius) {
        Cine.Cast c = new Cine.Cast(p, false);
        gather(p, s, 2, () -> {
            Location eye = p.getEyeLocation();
            Bolt b = new Bolt(p, eye, eye.getDirection().multiply(4.2));
            b.range = 56; b.radius = 0.9; seek(b, p, 56);
            Display orb = MFx.own(p, Mythic77Fx.orb("solar", c, eye, Material.MAGMA_BLOCK, 0.65f, SUN));
            int[] age = {0};
            b.each = bolt -> {
                if (orb != null && orb.isValid()) { orb.teleport(MFx.flat0(bolt.pos)); Cine.size(orb, 0.65f, age[0] * 0.4f, age[0] * 0.3f, 1); }
                flame(bolt.pos, age[0]++, 0.6);
            };
            b.trail = l -> MFx.fx(Particle.SMALL_FLAME, l, 1, 0.06, 0.01);
            b.onEnd = (at, hit) -> { MFx.remove(orb); if (b.completed() && valid(p, at)) explode(p, c, at, damage, radius, true); };
            b.fire(); // inherits gather's owner and existing Bolt time-stop/block tracing
            MFx.sound(eye, Sound.ENTITY_BLAZE_SHOOT, 1.2f, 0.6f);
            MFx.sound(eye, Sound.ENTITY_GHAST_SHOOT, 0.8f, 0.9f);
        });
    }
    private static void skyfall(Player p, int count, double damage, double radius) {
        Cine.Cast c = new Cine.Cast(p, false);
        LivingEntity target = lock(p, 56);
        Location at = target != null ? target.getLocation() : Cine.groundUnder(Targets.aim(p, 56));
        if (!at.isChunkLoaded()) return;
        telegraph(p, at, radius, 16, FIRE);
        for (int i = 0; i < Math.max(1, Math.min(8, count)); i++) {
            int k = i;
            MFx.later(p, 2 + i * 3, () -> {
                Location hit = target != null && target.isValid() && !target.isDead() && target.getWorld().equals(p.getWorld())
                        && target.getLocation().distanceSquared(at) < 400 && p.hasLineOfSight(target)
                        ? target.getLocation() : at.clone().add(Math.cos(k * 2.4) * 1.4, 0, Math.sin(k * 2.4) * 1.4);
                meteor(p, c, Cine.groundUnder(hit.clone().add(0, 2, 0)), damage, radius, k % 3 == 0, null);
            });
        }
    }
    /** Each meteor has its own frozen clock and swept field entry, including display-budget fallback. */
    private static void meteor(Player p, Cine.Cast c, Location ground, double damage, double radius, boolean big, Runnable landed) {
        if (!valid(p, ground)) { if (landed != null) landed.run(); return; }
        Location start = ground.clone().add(-5, 22, -3);
        start.setY(Math.min(start.getY(), ground.getWorld().getMaxHeight() - 1));
        Display rock = Mythic80Fx.prop(c,start,"solar_meteor");
        Display trail = Mythic80Fx.prop(c,start,"solar_trail");
        float rockSize = big ? 3.6f : 2.7f;
        Cine.size(rock,rockSize,0,0,0);
        MFx.start(p, new MFx.Effect() {
            Location pos = start.clone();
            @Override public boolean frozen() { return TimeStopWorld.paused(pos, p.getUniqueId()); }
            @Override public boolean tick(int age) {
                if (c.cancelled || !valid(p, pos) || !ground.isChunkLoaded()) return false;
                Vector delta = ground.toVector().subtract(pos.toVector());
                double distance = delta.length();
                if (distance < 0.08) { Mythic80Fx.crater(c,pos,big?8f:5.5f); explode(p, c, pos.clone().add(0, 0.4, 0), damage, radius, big); return false; }
                Vector direction = delta.multiply(1 / distance);
                double step = TimeStopWorld.travel(pos, direction, Math.min(4.5, distance), p.getUniqueId());
                var block = pos.getWorld().rayTraceBlocks(pos, direction, Math.max(0.001, step), org.bukkit.FluidCollisionMode.NEVER, true);
                Location next = block == null ? pos.clone().add(direction.multiply(step)) : block.getHitPosition().toLocation(pos.getWorld());
                if (!next.isChunkLoaded()) return false;
                pos = next;
                if (block != null) { Mythic80Fx.crater(c,pos,big?8f:5.5f); explode(p, c, pos.clone().subtract(direction.clone().multiply(0.12)), damage, radius, big); return false; }
                if (rock != null && rock.isValid()) { rock.teleport(MFx.flat0(pos)); Cine.size(rock, rockSize, age * 0.6f, age * 0.4f, 1); }
                if (trail != null && trail.isValid()) {
                    Vector wake = ground.toVector().subtract(start.toVector()).normalize().multiply(-(big?12:9));
                    MFx.stretch(trail,pos,pos.clone().add(wake),big?4.8f:3.8f,1);
                }
                flame(pos, age, big ? 2.2 : 1.6);
                MFx.fx(Particle.LARGE_SMOKE,pos.clone().add(0,2,0),3,.8,.025);
                if (age % 3 == 0) MFx.sound(pos, Sound.ENTITY_PHANTOM_SWOOP, 0.6f, 0.7f);
                return true;
            }
            @Override public void end() {
                MFx.remove(rock);
                if (rock != null) c.releaseDisplay();
                MFx.remove(trail);
                if (trail != null) c.releaseDisplay();
                if (landed != null) landed.run();
            }
        });
    }
    static boolean valid(Player p, Location at) { return p.isOnline() && !p.isDead() && p.getWorld().equals(at.getWorld()) && at.isChunkLoaded(); }
    static void explode(Player p, Cine.Cast c, Location at, double damage, double radius, boolean big) {
        if (c.cancelled || !valid(p, at)) return;
        for (LivingEntity e : Targets.near(p, at, radius)) {
            if (!clearImpact(at, e)) continue;
            c.hit(e, damage);
            // Players get the capped fire hit, never additional uncapped vanilla burning.
            if (!(e instanceof Player)) e.setFireTicks(Math.max(e.getFireTicks(), 80));
            Cine.knock(e, at, big ? 0.65 : 0.25, big ? 0.45 : 0.15);
        }
        MFx.fx(Particle.EXPLOSION, at, big ? 2 : 1, 0.35, 0);
        MFx.fx(Particle.FLAME, at, big ? 24 : 10, radius * 0.25, 0.07);
        MFx.fx(Particle.LAVA, at, big ? 5 : 2, 0.6, 0);
        MFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, big ? 1.5f : 0.8f, big ? 0.6f : 1.1f);
        MFx.sound(at, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.7f, 0.8f);
        MFx.sound(at, Sound.BLOCK_LAVA_POP, 0.7f, 0.6f);
        MFx.start(p, age -> {
            if (age >= 9) return false;
            double r = radius * (age + 1) / 9;
            MFx.ring(at.clone().add(0, 0.1 + age * 0.04, 0), r, big ? 24 : 14,
                    l -> MFx.dust(l, age < 3 ? SUN : FIRE, age < 3 ? 1.8f : 1.1f, 1, 0));
            if (age % 3 == 0) MFx.fx(Particle.SMALL_FLAME, at.clone().add(0, age * 0.2, 0), 4, radius * 0.25, 0.01);
            return true;
        });
        if (big) Cine.shake(at, Math.min(30, radius * 3), 1);
    }
    private static boolean clearImpact(Location at, LivingEntity e) {
        Vector delta = MFx.center(e).toVector().subtract(at.toVector());
        double distance = delta.length();
        return distance < 0.05 || at.getWorld().rayTraceBlocks(at.clone().add(0, 0.12, 0), delta.normalize(), distance,
                org.bukkit.FluidCollisionMode.NEVER, true) == null;
    }
    @Override public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        double m = castHeat(p, s);
        Cine.Cast c = new Cine.Cast(p, false);
        gather(p, s, step == 3 ? 2 : 1, () -> {
            if (step == 3) { flare(p, c, m); return; }
            Location eye = p.getEyeLocation();
            Bolt b = new Bolt(p, eye, eye.getDirection().multiply(4.0));
            b.range = 48; b.radius = 0.8 * Math.sqrt(m); seek(b, p, 48);
            int[] age = {0};
            b.each = bolt -> flame(bolt.pos, age[0]++, 0.35);
            b.trail = l -> MFx.fx(Particle.SMALL_FLAME, l, 1, 0.03, 0);
            b.onEnd = (at, any) -> {
                if (!b.completed() || !valid(p, at)) return;
                explode(p, c, at, pw() * EMBER * m, 3.5 * Math.sqrt(m), false);
                if (MythicModule.awakened("skyfire_scepter")) burnTrail(p, c, at);
            };
            b.fire();
            MFx.sound(eye, Sound.ENTITY_BLAZE_SHOOT, 0.8f, step == 1 ? 1.6f : 1.85f);
        });
    }
    private static void flare(Player p, Cine.Cast c, double m) {
        Location eye = p.getEyeLocation();
        double range = 12 * Math.sqrt(m);
        for (LivingEntity e : Targets.cone(p, range, 100)) if (p.hasLineOfSight(e)) {
            c.hit(e, pw() * FLARE * m);
            if (!(e instanceof Player)) e.setFireTicks(Math.max(e.getFireTicks(), 80));
            Cine.knock(e, eye, 0.45, 0.2);
        }
        Vector dir = eye.getDirection(), right = MFx.right(eye);
        MFx.start(p, age -> {
            if (age >= 6) return false;
            double d = (age + 1) * range / 6;
            for (int i = -1; i <= 1; i++) flame(eye.clone().add(dir.clone().multiply(d)).add(right.clone().multiply(i * d * 0.6)), age + i, 0.5);
            return true;
        });
        MFx.sound(eye, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1.3f, 0.65f);
        MFx.sound(eye, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.7f);
    }
    private static void burnTrail(Player p, Cine.Cast c, Location at) {
        MFx.start(p, age -> {
            if (age >= 30) return false;
            if (age % 5 == 0) {
                MFx.fx(Particle.SMALL_FLAME, at, 4, 0.8, 0.01);
                if (!TimeStopWorld.frozen(at, p.getUniqueId())) for (LivingEntity e : Targets.near(p, at, 2))
                    if (clearImpact(at, e)) c.hit(e, pw() * 2);
            }
            return true;
        });
    }
    /** Fast aimed solar spear replaces the uncontrolled launch/dive plus launch-point echo. */
    private static void sunlance(Player p, PState s, double m) {
        Cine.Cast c = new Cine.Cast(p, false);
        LivingEntity target = lock(p, 48);
        Location at = target == null ? Cine.groundUnder(Targets.aim(p, 48)) : target.getLocation();
        telegraph(p, at, 7 * Math.sqrt(m), 4, SUN);
        gather(p, s, 3, () -> {
            meteor(p, c, at, pw() * 120 * m, 7 * Math.sqrt(m), true, null);
            MFx.line(at.clone().add(0, 20, 0), at, 0.7, l -> MFx.dust(l, SUN, 1.5f, 1, 0));
            MFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 1.1f, 1.3f);
        });
    }
    @Override public void skill3(Player p, PState s, ItemDef def) {
        if (s.meteorRide != null) { s.meteorRide.dismount(); return; }
        long now = Bukkit.getCurrentTick();
        if (now < s.rideReady) {
            p.sendActionBar(Component.text("Meteor Ride · " + String.format(java.util.Locale.ROOT, "%.1fs", (s.rideReady - now) / 20.0), TextColor.color(FIRE)));
            MythicModule.pauseHud(p, 20); return;
        }
        if (p.isFlying() || p.isGliding() || p.isInsideVehicle() || p.isSwimming()) return;
        castHeat(p, s); s.rideReady = now + 360;
        s.meteorRide = new MeteorRide(p, s); s.meteorRide.start();
    }
    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        if (s.meteorRide != null) s.meteorRide.dismount();
        s.ultUntil = Bukkit.getCurrentTick() + 120;
        s.infernoUntil = Math.max(s.infernoUntil, Bukkit.getCurrentTick() + INFERNO_TICKS);
        Cine.Cast c = new Cine.Cast(p, true);
        LivingEntity acquired = lock(p, 56);
        Location center = acquired == null ? Cine.groundUnder(Targets.aim(p, 56)) : acquired.getLocation();
        double area = 18;
        Cine.ultFlash(p, FIRE, "✹"); telegraph(p, center, area, 20, FIRE);
        Display sun = Mythic80Fx.prop(c,center.clone().add(0,23,0),"solar_meteor");
        Display canopy = Mythic80Fx.prop(c,center.clone().add(0,27,0),"solar_canopy");
        Mythic80Fx.shape(canopy,52,.1f,52,new org.joml.Quaternionf(),0);
        MFx.sound(center, Sound.ENTITY_ENDER_DRAGON_GROWL, 2f, 0.6f);
        MFx.sound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.6f, 0.5f);
        int[] pending = {0};
        MFx.start(p, new MFx.Effect() {
            int fired; boolean finale;
            @Override public boolean tick(int age) {
                if (!valid(p, center) || age >= 680) return false;
                s.ultUntil = Bukkit.getCurrentTick() + 2; // no meter income while frozen meteors remain
                if (age % 4 == 0 && sun != null && sun.isValid()) {
                    Cine.size(sun, 4.8f + (float) Math.sin(age * 0.25) * 0.3f, age * 0.04f, age * 0.06f, 4);
                    MythicVisuals.orbit(center.clone().add(0, 23, 0), 4.7, 0.65, age * 0.02, FIRE, 24);
                }
                // Crimson canopy over the battlefield; finite particles, no time or weather change.
                if (age % 6 == 0) for (int i = 0; i < 1; i++) {
                    double radius = 26;
                    MFx.ring(center.clone().add(0, 27 + i * 3, 0), radius, 28,
                            l -> MFx.dust(l, 0xA82B24, 1.25f, 1, 0.3));
                }
                if (age >= 8 && fired < STORM_METEORS && age % 2 == 0) {
                    List<LivingEntity> targets = Targets.near(p, center, area);
                    Location aim = !targets.isEmpty() && fired % 3 != 2 ? targets.get(fired % targets.size()).getLocation()
                            : center.clone().add(Math.cos(fired * 2.4) * (3 + fired % 12), 0, Math.sin(fired * 2.4) * (3 + fired % 12));
                    pending[0]++;
                    meteor(p, c, Cine.groundUnder(aim.clone().add(0, 2, 0)), pw() * STORM_HIT, 6.5, fired % 6 == 0, () -> pending[0]--);
                    if (fired % 6 == 0) { Cine.shake(center, 40, 1); MFx.sound(center, Sound.ENTITY_BLAZE_SHOOT, 1.5f, 0.5f); }
                    fired++;
                    if (fired % 6 == 0) Mythic77Fx.beat(c, "Meteor Storm - " + fired + "/" + STORM_METEORS, FIRE);
                    fired++;
                }
                if (fired == STORM_METEORS && pending[0] == 0 && age >= 88 && !TimeStopWorld.frozen(center, p.getUniqueId())) {
                    finale = true;
                    Mythic77Fx.beat(c, "Meteor Storm - SOLAR COLLAPSE", SUN);
                    explode(p, c, center.clone().add(0, 0.5, 0), pw() * STORM_FINALE, area, true);
                    Mythic77Fx.pillar("solar", c, center, 5f, 28f, SUN, 3, 9); Cine.shake(center, 48, 3); Cine.ultFlash(p, SUN, "✹"); return false;
                }
                return true;
            }
            @Override public void end() {
                if (!finale) c.cancelled = true;
                MFx.remove(sun); MFx.remove(canopy); s.ultUntil = Bukkit.getCurrentTick();
            }
        });
        return true;
    }
    @Override public void held(Player p, PState s, long now) {
        if (!inferno(s, now) && now - s.lastCast > 60) s.heat = Math.max(0, s.heat - 0.2);
        MythicVisuals.idle(p, now, MythicVisuals.Theme.SOLAR, inferno(s, now));
        if (inferno(s, now) && now % 8 == 0) MFx.fx(Particle.SMALL_FLAME, MFx.hand(p), 1, 0.04, 0.005);
    }
    @Override public String hud(Player p, PState s, long now) {
        if (s.meteorRide != null) return "METEOR RIDE · look to steer · F / Sneak to slam";
        return inferno(s, now) ? "INFERNO " + String.format(java.util.Locale.ROOT, "%.1fs", (s.infernoUntil - now) / 20.0)
                : "Heat " + (int) s.heat + "% · F: Ride · Sneak+L: Sunlance";
    }
    @Override public void guard(Player p, PState s, EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && s.meteorRide != null) { e.setCancelled(true); return; }
        if (!s.ulting(Bukkit.getCurrentTick()) && !inferno(s, Bukkit.getCurrentTick())) return;
        switch (e.getCause()) {
            case FIRE, FIRE_TICK, LAVA, HOT_FLOOR, CAMPFIRE -> { e.setCancelled(true); p.setFireTicks(0); }
            default -> { }
        }
    }
    @Override public void unheld(Player p, PState s) { if (s.meteorRide != null) s.meteorRide.cancel(); }
}
