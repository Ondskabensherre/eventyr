package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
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
import java.util.function.IntPredicate;

/** World-boss arsenals built directly on Cine/MFx: owned casts, real windups, returning spears and solar movement. */
public final class SolarArsenal {
    private static final int GOLD = 0xFFD166;
    private static final Set<Run> ACTIVE = new HashSet<>();
    private static final Map<UUID, Charge> CHARGE = new HashMap<>();
    private static int generation;
    private record Charge(int hits, int needed, int at) {}

    private SolarArsenal() {}

    public static void register(AbilityModule m) {
        m.registerSignature("sunbeam_return", SolarArsenal::sunbeam);
        m.registerSignature("thermal_verdict", c -> rupture(c, true));
        m.registerSignature("war_argument", c -> rupture(c, false));
        m.register("solar_arsenal_dash", SolarArsenal::dash);
        m.register("solar_arsenal_slam", SolarArsenal::slam);
        m.register("solar_arsenal_charge", SolarArsenal::charge);
    }

    public static void shutdown() {
        generation++;
        for (Run r : new ArrayList<>(ACTIVE)) r.end();
        CHARGE.clear();
    }

    public static void quit(Player p) {
        CHARGE.remove(p.getUniqueId());
        for (Run r : new ArrayList<>(ACTIVE)) if (r.p.equals(p)) r.end();
    }

    /** A cast has one owner and world. Cleanup is immediate on module shutdown, logout, death or world change. */
    private static final class Run implements MFx.Effect {
        final Player p;
        final World world;
        final int born = generation;
        final Cine.Cast cast;
        final List<Display> props = new ArrayList<>();
        IntPredicate step;
        boolean ended;
        boolean waiting = true;
        int actionAge;

        Run(Player player) { p = player; world = p.getWorld(); cast = new Cine.Cast(p, false); ACTIVE.add(this); }
        boolean alive() { return !ended && generation == born && p.isOnline() && !p.isDead() && p.getWorld() == world; }
        void windup(int ticks, int rgb, Runnable release) {
            MFx.start(this);
            Cine.windup(cast, () -> MFx.hand(p), ticks, rgb, Particle.END_ROD, Sound.BLOCK_BEACON_POWER_SELECT,
                    0.6f, 1.8f, 1.5, null, false, () -> {
                        if (!alive()) { end(); return; }
                        try {
                            release.run();
                            waiting = false;
                            if (step == null) end();
                        } catch (RuntimeException ex) {
                            end(); throw ex;
                        }
                    });
        }
        void own(Display d) { if (d != null) props.add(d); }
        @Override public boolean tick(int age) { return alive() && (waiting || step != null && step.test(actionAge++)); }
        @Override public void end() {
            if (ended) return;
            ended = true; cast.cancelled = true;
            for (Display d : props) MFx.remove(d);
            props.clear(); ACTIVE.remove(this);
        }
        void impact(Location at, double radius, int rgb, Particle particle) {
            Cine.impact(cast, at, radius, rgb, particle, null, 0, Sound.ENTITY_GENERIC_EXPLODE, 0.7f,
                    Sound.ITEM_TRIDENT_THUNDER, 1.3f, Sound.BLOCK_BEACON_DEACTIVATE, 0.8f);
        }
    }

    private static boolean charge(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.target() == null || Damage.isAbilityDamage() || !(ctx.event() instanceof EntityDamageEvent event)) return false;
        int epoch = generation;
        // World-boss shields/counters cancel at HIGHEST, after on_hit has fired at HIGH.
        MFx.later(1, () -> {
            if (epoch != generation || !p.isOnline() || p.isDead() || event.isCancelled() || event.getFinalDamage() <= 0) return;
            Charge previous = CHARGE.get(p.getUniqueId());
            int n = previous == null || Bukkit.getCurrentTick() - previous.at() > 1200 ? 1 : previous.hits() + 1;
            int max = (int) Math.max(1, ctx.num("hits", 6));
            CHARGE.put(p.getUniqueId(), new Charge(Math.min(max, n), max, Bukkit.getCurrentTick()));
            p.sendActionBar(Component.text(n >= max ? "SOLAR CHARGE FULL - next throw pierces!" : "Solar Charge " + n + "/" + max, TextColor.color(GOLD)));
            if (n >= max) { MFx.flash(MFx.hand(p), GOLD); MFx.sound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 1.6f); }
        });
        return true;
    }

    private static boolean ready(Player p) {
        return p != null && !p.isDead() && p.isOnline() && ACTIVE.stream().noneMatch(r -> r.p.equals(p));
    }

    private static boolean sunbeam(AbilityContext ctx) {
        Player p = ctx.player();
        if (!ready(p)) return false;
        Run run = new Run(p);
        run.windup(10, GOLD, () -> {
            Charge charge = CHARGE.get(p.getUniqueId());
            boolean charged = charge != null && charge.hits() >= charge.needed() && Bukkit.getCurrentTick() - charge.at() <= 1200;
            if (charged) CHARGE.remove(p.getUniqueId());
            Location from = MFx.hand(p);
            Vector dir = p.getEyeLocation().getDirection().normalize();
            Location end = MFx.reach(from, dir, ctx.num("range", 28) * (charged ? 1.4 : 1));
            double length = from.distance(end);
            ItemStack shown = ItemModule.get().create("spear_of_aurelion", 1);
            if (shown == null) shown = new ItemStack(Material.TRIDENT);
            ItemDisplay spear = MFx.item(MFx.flat0(from), shown, 1.8f); run.own(spear);
            if (charged) {
                BlockDisplay beam = Cine.beam(run.cast, from, end, 0.7f, Material.SHROOMLIGHT, GOLD, 12); run.own(beam);
                for (LivingEntity victim : segmentTargets(p, from, end, 1.2)) run.cast.hit(victim, ctx.num("damage", 28) * 1.8);
                run.impact(end, 3, GOLD, Particle.END_ROD);
            }
            Location pos = from.clone();
            Set<UUID> hit = new HashSet<>();
            boolean[] returning = {false};
            run.step = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(p.getUniqueId(), () -> pos, age -> {
                Location before = pos.clone();
                if (!returning[0]) {
                    double travelled = Math.min(length, (age + 1) * 1.5);
                    pos.setX(from.getX() + dir.getX() * travelled); pos.setY(from.getY() + dir.getY() * travelled); pos.setZ(from.getZ() + dir.getZ() * travelled);
                    if (travelled >= length) { returning[0] = true; hit.clear(); }
                } else {
                    Vector to = MFx.hand(p).toVector().subtract(pos.toVector());
                    if (to.lengthSquared() < 2.2 || age > 70) { MFx.sound(pos, Sound.ITEM_TRIDENT_RETURN, 1, 1.5f); return false; }
                    pos.add(to.normalize().multiply(1.8));
                }
                spear.teleport(MFx.flat0(pos));
                MFx.shape(spear, new Vector3f(), new Quaternionf().rotateY(age * 0.3f).rotateZ(-1.2f), new Vector3f(1.8f), 1);
                MFx.fx(Particle.END_ROD, pos, 3, 0.12, 0.01);
                MFx.dust(pos, GOLD, 1.4f, 2, 0.1);
                if (!charged) for (LivingEntity victim : segmentTargets(p, before, pos, 1)) if (hit.add(victim.getUniqueId())) {
                    run.cast.hit(victim, ctx.num("damage", 28));
                    victim.setFireTicks(Math.max(victim.getFireTicks(), 50));
                    MFx.flash(MFx.center(victim), GOLD);
                }
                return age < 80;
            });
        });
        return true;
    }

    /** Collision along the full travelled segment prevents fast display projectiles skipping targets. */
    private static List<LivingEntity> segmentTargets(Player p, Location a, Location b, double width) {
        Vector span = b.toVector().subtract(a.toVector());
        double length2 = span.lengthSquared();
        Location mid = a.clone().add(span.clone().multiply(0.5));
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity t : Targets.near(p, mid, Math.sqrt(length2) / 2 + width + 2)) {
            Vector off = MFx.center(t).toVector().subtract(a.toVector());
            double q = length2 < 0.001 ? 0 : Math.max(0, Math.min(1, off.dot(span) / length2));
            if (off.subtract(span.clone().multiply(q)).length() <= width + t.getWidth() / 2) out.add(t);
        }
        return out;
    }

    private static boolean dash(AbilityContext ctx) {
        Player p = ctx.player();
        if (!ready(p)) return false;
        Run run = new Run(p);
        run.windup(8, GOLD, () -> {
            Vector dir = MFx.flat(p.getLocation().getDirection());
            Set<UUID> hit = new HashSet<>();
            List<Location> trail = new ArrayList<>();
            double distance = Math.max(1, Math.min(16, ctx.num("distance", 10)));
            run.step = age -> {
                if (age < 10) {
                    Location before = p.getLocation();
                    Location next = MFx.reach(p.getEyeLocation(), dir, distance / 10).subtract(0, p.getEyeHeight(), 0);
                    if (safeBody(next) && next.distanceSquared(before) > 0.01) {
                        p.setVelocity(dir.clone().multiply(distance / 10).setY(Math.max(0, p.getVelocity().getY())));
                    } else p.setVelocity(new Vector(0, p.getVelocity().getY(), 0));
                    if (age % 2 == 0) trail.add(before);
                    for (LivingEntity victim : Targets.near(p, before.clone().add(0, 1, 0), 2.4)) if (hit.add(victim.getUniqueId())) {
                        run.cast.hit(victim, ctx.num("damage", 24)); Cine.knock(victim, before, 0.8, 0.3);
                    }
                } else if (age == 10) p.setVelocity(p.getVelocity().multiply(0.25));
                if (age % 4 == 0) for (Location at : trail) {
                    MFx.fx(Particle.SMALL_FLAME, at, 4, 0.3, 0.02);
                    if (age % 12 == 0) for (LivingEntity victim : Targets.near(p, at, 1.5)) {
                        run.cast.hit(victim, 5); victim.setFireTicks(Math.max(victim.getFireTicks(), 40));
                    }
                }
                return age < 48;
            };
        });
        return true;
    }

    private static boolean safeBody(Location l) {
        return l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4) && l.getBlock().isPassable()
                && l.clone().add(0, 1, 0).getBlock().isPassable() && l.getWorld().getWorldBorder().isInside(l);
    }

    private static boolean slam(AbilityContext ctx) {
        Player p = ctx.player();
        if (!ready(p) || !p.isOnGround() || p.isFlying() || p.isGliding()) return false;
        Run run = new Run(p);
        run.windup(12, GOLD, () -> {
            p.setVelocity(MFx.flat(p.getLocation().getDirection()).multiply(0.45).setY(0.9));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 70, 0, false, false, false));
            run.step = age -> {
                p.setFallDistance(0);
                MFx.fx(Particle.END_ROD, p.getLocation(), 4, 0.3, 0.02);
                if (age == 12) p.setVelocity(p.getVelocity().setY(-0.9));
                if (age < 13 || !p.isOnGround()) return age < 65;
                Location at = p.getLocation(); double radius = ctx.num("radius", 7);
                run.impact(at, radius, GOLD, Particle.FLAME);
                BlockDisplay beam = Cine.beam(run.cast, at, at.clone().add(0, 9, 0), 0.8f, Material.SHROOMLIGHT, GOLD, 8); run.own(beam);
                for (LivingEntity victim : Targets.near(p, at, radius)) {
                    run.cast.hit(victim, ctx.num("damage", 38)); Cine.knock(victim, at, 1.2, 0.7); victim.setFireTicks(80);
                }
                // Let the impact column decay before this cast releases its owned displays.
                run.step = tail -> tail < age + 14;
                return true;
            };
        });
        return true;
    }

    private static boolean rupture(AbilityContext ctx, boolean thermal) {
        Player p = ctx.player();
        if (!ready(p)) return false;
        Run run = new Run(p);
        int rgb = thermal ? 0x8FDCFF : 0xFF573D;
        run.windup(18, rgb, () -> {
            Location origin = p.getLocation(); Vector dir = MFx.flat(p.getLocation().getDirection());
            Set<UUID> hit = new HashSet<>();
            BlockDisplay crest = MFx.block(MFx.flat0(origin), thermal ? Material.BLUE_ICE : Material.REDSTONE_BLOCK,
                    1, 0.2f, 1, null); run.own(crest);
            run.step = dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(p.getUniqueId(), () -> crest.getLocation(), age -> {
                if (age > 32) return false;
                Location at = origin.clone().add(dir.clone().multiply(age * 0.7));
                if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return false;
                crest.teleport(MFx.flat0(at));
                MFx.shape(crest, new Vector3f(-2, 0, -0.25f), new Quaternionf().rotateY(age * 0.12f), new Vector3f(4, 1.4f, 0.5f), 1);
                if (age % 4 == 0) {
                    MFx.ring(at.clone().add(0, 0.2, 0), 2.5, 16, l -> MFx.dust(l, age < 16 ? rgb : GOLD, 1.5f, 1, 0));
                    MFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.5f, 0.6f + age / 40f);
                }
                boolean impact = false;
                for (LivingEntity victim : Targets.near(p, at, 3)) if (hit.add(victim.getUniqueId())) {
                    run.cast.hit(victim, ctx.num("damage", 34));
                    Cine.knock(victim, at, thermal ? 0.5 : 1.3, thermal ? 0.3 : 0.8);
                    if (thermal) {
                        victim.setFreezeTicks(Math.max(victim.getFreezeTicks(), 150));
                        victim.setFireTicks(Math.max(victim.getFireTicks(), 80));
                        victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 2, false, true));
                    }
                    impact = true;
                }
                if (impact) run.impact(at, 2, rgb, thermal ? Particle.SNOWFLAKE : Particle.CRIT);
                return true;
            });
        });
        return true;
    }
}
