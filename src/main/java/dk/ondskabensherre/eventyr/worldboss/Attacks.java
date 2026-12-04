package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * World-boss attacks. Each is telegraphed for its telegraph ticks (ground rings, lanes, tethers, safe circles, a
 * rising tick sound and a hint the first time) and then resolved. Every attack has a clear counterplay: step out of
 * rings and lanes, jump shockwaves and sweeps, sneak to brace against gusts, spread out against chain lightning,
 * stand in the eye/last light, kite the orbs, hit the boss while it perches.
 */
final class Attacks {
    private Attacks() {}

    private static final Set<String> WARNED = new HashSet<>();

    static Cast create(WorldBossFight f, WorldBossDef.AttackDef a) {
        if (SpectacleCast.IDS.contains(a.id)) return new SpectacleCast(f, a);
        if (Sovereigns.supports(f.def.id)) return new SovereignCast(f, a);
        if (dk.ondskabensherre.eventyr.boss.EndPattern.RESERVE_IDS.contains(a.id)) return new ReserveCast(f, a);
        return switch (a.id) {
            case "slam" -> new Slam(f, a);
            case "shockwave" -> new Shockwave(f, a);
            case "boulders" -> new Boulders(f, a);
            case "lanes" -> new Lanes(f, a);
            case "sweep" -> new Sweep(f, a);
            case "safe_zone" -> new SafeZone(f, a);
            case "gust" -> new Gust(f, a);
            case "vortex" -> new Vortex(f, a);
            case "minions" -> new Minions(f, a);
            case "dive" -> new Dive(f, a);
            case "perch" -> new Perch(f, a);
            case "orbs" -> new Orbs(f, a);
            case "chain_lightning" -> new ChainLightning(f, a);
            case "blink" -> new Blink(f, a);
            case "crescents" -> new Crescents(f, a);
            case "geysers" -> new Geysers(f, a);
            case "sky_rend", "storm_cross", "molten_fault", "eclipse_beam" -> new ArenaSpecial(f, a);
            case "spear_combo", "shield_bash", "sun_throw", "solar_dash", "solar_slam", "flame_sweep", "sun_counter", "last_light",
                    "war_combo", "war_charge", "war_cleave", "war_onslaught", "chain_rope" -> new DuelCast(f, a);
            default -> {
                if (WARNED.add(a.id)) Eventyr.get().getLogger().warning("worldbosses.json: unknown attack " + a.id);
                yield null;
            }
        };
    }

    /** Fixed fighter strikes share their exact telegraph geometry with structure bosses and army copies. */
    private static final class ReserveCast extends Cast {
        private final dk.ondskabensherre.eventyr.boss.EndCombat combat;
        private int recovery;
        ReserveCast(WorldBossFight f, WorldBossDef.AttackDef a) {
            super(f, a);
            LivingEntity target = f.nearestTarget();
            var ability = new dk.ondskabensherre.eventyr.mob.MobAbility();
            ability.id = a.id;
            ability.params = a.params;
            combat = new dk.ondskabensherre.eventyr.boss.EndCombat(f.boss(), f.def.id, ability,
                    target == null ? f.boss().getLocation().add(0, 0, 6) : target.getLocation(), f::targets, f::hit);
            f.root(tele + 100);
        }
        @Override void telegraph(double progress) { if (t % 3 == 0) combat.warning(); }
        @Override boolean resolve() { combat.release(); combat.tick(); return false; }
        @Override boolean after(int age) {
            if (recovery > 0) return --recovery == 0;
            if (!combat.valid()) return true;
            if (!combat.tick()) recovery = 36;
            return false;
        }
        @Override void cancel() { super.cancel(); f.root(1); }
    }

    /** One attack in progress. */
    abstract static class Cast {
        final WorldBossFight f;
        final WorldBossDef.AttackDef def;
        final int tele;
        final World w;
        final Particle.DustOptions edge, fill, hot;
        int t;
        boolean released;

        Cast(WorldBossFight f, WorldBossDef.AttackDef def) {
            this.f = f;
            this.def = def;
            this.tele = Math.max(8, def.telegraph);
            this.w = f.world();
            this.edge = WFx.dust(f.color, 1.8f);
            this.fill = WFx.dust(f.color, 1.2f);
            this.hot = WFx.dust(Color.WHITE, 2.0f);
            f.body().windup(1f);
            f.body().cast(def.id, tele);
        }

        /** True while no other attack may start. */
        boolean blocking() {
            return true;
        }

        /** Advances one tick; true when finished. */
        boolean frozen() { return false; }

        final boolean tick() {
            if (frozen()) return false;
            t++;
            if (t < tele) {
                telegraph((double) t / tele);
                if (t % 10 == 0) WFx.tick(f.boss().getLocation(), (double) t / tele);
                return false;
            }
            if (t == tele) {
                released = true;
                f.body().windup(0f);
                f.body().release(def.id);
                return resolve();
            }
            return after(t - tele);
        }

        void telegraph(double progress) {}

        /** Returns true if the attack is over right away. */
        abstract boolean resolve();

        boolean after(int s) {
            return true;
        }

        void cancel() {}

        Particle.DustOptions edge(double progress) {
            return progress > 0.82 ? hot : edge;
        }

        Location bossFloor() {
            Location l = f.boss().getLocation();
            l.setY(f.floorAt(l) + 0.15);
            return l;
        }

        double num(String k, double d) {
            return def.num(k, d);
        }

        static double flatDist(Location a, Location b) {
            double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
            return Math.sqrt(dx * dx + dz * dz);
        }

        static Vector flat(Vector v) {
            v.setY(0);
            return v.lengthSquared() < 1e-6 ? new Vector(1, 0, 0) : v.normalize();
        }

        Location snap(Location l) {
            Location c = l.clone();
            c.setY(f.floorAt(l) + 0.15);
            return c;
        }
    }

    // ------------------------------------------------------------------ slam

    static final class Slam extends Cast {
        private final double r;

        Slam(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 6);
            f.root(tele + 12);
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_IRON_GOLEM_HURT, 3f, 0.4f);
            f.hint("slam", "Rings on the ground fill up before they hit - step outside the ring!");
        }

        @Override void telegraph(double p) {
            if (t % 2 != 0) return;
            Location c = bossFloor();
            WFx.ring(w, c, r, edge(p), 54);
            WFx.ring(w, c, Math.max(0.6, r * p), fill, 30);
        }

        @Override boolean resolve() {
            Location at = f.boss().getLocation();
            Location c = bossFloor();
            BlockData floor = at.clone().subtract(0, 0.5, 0).getBlock().getBlockData();
            if (floor.getMaterial().isAir()) floor = Material.STONE.createBlockData();
            w.spawnParticle(Particle.EXPLOSION, c, 4, r * 0.4, 0.2, r * 0.4, 0, null, true);
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                w.spawnParticle(Particle.BLOCK, c.clone().add(Math.cos(a) * r * 0.7, 0.3, Math.sin(a) * r * 0.7), 6, 0.5, 0.3, 0.5, 0, floor, true);
            }
            WFx.ring(w, c.clone().add(0, 0.3, 0), r, Particle.CLOUD, 40, 0.05);
            WFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.6f);
            WFx.sound(at, Sound.BLOCK_ANVIL_LAND, 2f, 0.5f);
            for (LivingEntity t : f.targets()) {
                if (flatDist(t.getLocation(), at) > r || !f.grounded(t)) continue;
                f.hit(t, num("damage", 18));
                Damage.knock(t, at, 0.9, num("knockup", 0.6));
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ shockwave rings (jump them)

    static final class Shockwave extends Cast {
        private final int rings;
        private final double max, speed;
        private Location origin;
        private final List<Set<UUID>> hit = new ArrayList<>();
        private BlockData floor;

        Shockwave(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            rings = (int) Math.max(1, num("rings", 1));
            max = num("radius", 20);
            speed = num("speed", 0.7);
            f.root(tele + 20);
            for (int i = 0; i < rings; i++) hit.add(new HashSet<>());
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_WARDEN_ATTACK_IMPACT, 3f, 0.5f);
            f.hint("shockwave", "Shockwaves roll along the floor - jump over them as they pass!");
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            Location c = bossFloor();
            WFx.ring(w, c, 1.5 + p * 1.5, edge(p), 20);
            w.spawnParticle(Particle.DUST_PLUME, c, 4, 1.2, 0.1, 1.2, 0.02, null, true);
        }

        @Override boolean resolve() {
            origin = bossFloor();
            floor = origin.clone().subtract(0, 0.6, 0).getBlock().getBlockData();
            if (floor.getMaterial().isAir()) floor = Material.STONE.createBlockData();
            WFx.sound(origin, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.5f);
            return false;
        }

        @Override boolean after(int s) {
            boolean any = false;
            for (int i = 0; i < rings; i++) {
                int age = s - i * 18;
                if (age < 0) { any = true; continue; }
                double r = 1 + age * speed;
                if (r > max) continue;
                any = true;
                if (age % 2 == 0) {
                    WFx.ring(w, origin.clone().add(0, 0.25, 0), r, WFx.dust(f.color, 2.2f), 56);
                    if (age % 4 == 0) for (int k = 0; k < 8; k++) {
                        double a = f.rnd.nextDouble() * Math.PI * 2;
                        w.spawnParticle(Particle.BLOCK, origin.clone().add(Math.cos(a) * r, 0.4, Math.sin(a) * r), 3, 0.2, 0.2, 0.2, 0, floor, true);
                    }
                }
                if (age == 0 && i > 0) WFx.sound(origin, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 2.5f, 0.6f);
                for (LivingEntity t : f.targets()) {
                    double d = flatDist(t.getLocation(), origin);
                    if (Math.abs(d - r) > 0.85 || !f.grounded(t) || !hit.get(i).add(t.getUniqueId())) continue;
                    f.hit(t, num("damage", 14));
                    t.setVelocity(t.getVelocity().setY(0.45));
                }
            }
            return !any;
        }
    }

    // ------------------------------------------------------------------ boulders / meteors

    static final class Boulders extends Cast {
        private static final int FALL = 14;
        private final List<Location> points = new ArrayList<>();
        private final List<BlockDisplay> rocks = new ArrayList<>();
        private final Map<Integer, Integer> ages = new HashMap<>();
        private final Set<UUID> victims = new HashSet<>();
        private final double r;
        private final BlockData block;

        Boulders(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 3.5);
            BlockData b;
            try { b = org.bukkit.Bukkit.createBlockData(d.str("block", "minecraft:cobblestone")); }
            catch (IllegalArgumentException e) { b = Material.COBBLESTONE.createBlockData(); }
            block = b;
            int per = (int) num("per_target", 1);
            List<LivingEntity> ts = new ArrayList<>(f.targets());
            Collections.shuffle(ts, f.rnd);
            for (LivingEntity t : ts) {
                for (int k = 0; k < per && points.size() < 12; k++) {
                    Location l = t.getLocation();
                    if (k > 0) l.add(t.getVelocity().clone().setY(0).multiply(12)).add(f.rnd.nextGaussian() * 2, 0, f.rnd.nextGaussian() * 2);
                    points.add(snap(l));
                }
            }
            for (int i = 0; i < (int) num("random", 1) && points.size() < 14; i++) points.add(snap(f.ground.randomPoint(f.rnd, f.ground.radius() - 1)));
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_RAVAGER_ROAR, 2.5f, 0.6f);
            f.hint("boulders", "Shadows on the floor mark where rocks will land - get out from under them!");
        }

        @Override void telegraph(double p) {
            int left = tele - t;
            if (left == FALL) {
                int room = Math.min(6, f.displayRoom());
                for (int i = 0; i < points.size() && i < room; i++) {
                    Location l = points.get(i).clone().add(-1.2, FALL + 2, -1.2);
                    BlockDisplay d = w.spawn(l, BlockDisplay.class, bd -> {
                        bd.setPersistent(false);
                        bd.addScoreboardTag(WorldBossModule.TAG);
                        bd.setBlock(block);
                        bd.setTeleportDuration(1);
                        bd.setViewRange(6f);
                        bd.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateXYZ(0.3f, 0.7f, 0.2f),
                                new Vector3f(2.4f), new Quaternionf()));
                    });
                    rocks.add(d);
                    f.track(d);
                }
                WFx.sound(points.getFirst(), Sound.ENTITY_BREEZE_CHARGE, 3f, 0.5f);
            }
            if (left < FALL) fall(false);
            if (t % 3 != 0) return;
            for (Location c : points) {
                WFx.ring(w, c, r, edge(p), 22);
                WFx.ring(w, c, Math.max(0.4, r * p), fill, 10);
            }
        }

        @Override boolean resolve() { return fall(true); }

        @Override boolean after(int s) { return fall(true); }

        /** Every rock has a local fall age, including rocks drawn only with particles. */
        private boolean fall(boolean impact) {
            boolean done = true;
            for (int i = 0; i < points.size(); i++) {
                int age = ages.getOrDefault(i, 0);
                if (age > FALL) continue;
                Location c = points.get(i);
                double q = (FALL - age) / (double) FALL;
                Location pos = c.clone().add(0, (FALL + 2) * q * q, 0);
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(pos, f.boss().getUniqueId())) {
                    dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.hang(pos);
                    done = false; continue;
                }
                age = Math.min(FALL, age + 1);
                ages.put(i, age);
                q = (FALL - age) / (double) FALL;
                pos = c.clone().add(0, (FALL + 2) * q * q, 0);
                if (i < rocks.size()) rocks.get(i).teleport(pos.clone().add(-1.2, 0, -1.2));
                else w.spawnParticle(Particle.LARGE_SMOKE, pos, 2, 0.3, 0.3, 0.3, 0, null, true);
                if (age < FALL || !impact || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(pos, f.boss().getUniqueId())) { done = false; continue; }
                ages.put(i, FALL + 1);
                w.spawnParticle(Particle.EXPLOSION, c, 1, 0.5, 0.2, 0.5, 0, null, true);
                w.spawnParticle(Particle.BLOCK, c.clone().add(0, 0.5, 0), 14, r * 0.4, 0.4, r * 0.4, 0, block, true);
                if (block.getMaterial() == Material.MAGMA_BLOCK) w.spawnParticle(Particle.LAVA, c, 6, 1, 0.2, 1, 0, null, true);
                if (i < 4) WFx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 2.5f, 0.7f + i * 0.05f);
                if (i < rocks.size()) f.untrack(rocks.get(i));
                for (LivingEntity target : f.targets()) {
                    if (flatDist(target.getLocation(), c) > r || Math.abs(target.getLocation().getY() - c.getY()) > 3
                            || !victims.add(target.getUniqueId())) continue;
                    f.hit(target, num("damage", 20));
                    Damage.knock(target, c, 0.6, 0.4);
                    if (block.getMaterial() == Material.MAGMA_BLOCK) target.setFireTicks(Math.max(target.getFireTicks(), 60));
                }
            }
            if (done) cancel();
            return done;
        }

        @Override void cancel() {
            for (BlockDisplay d : rocks) f.untrack(d);
            rocks.clear();
        }
    }

    // ------------------------------------------------------------------ lanes (lightning / fire / shadow)

    static final class Lanes extends Cast {
        private final List<Vector> dirs = new ArrayList<>();
        private final List<LivingEntity> aims = new ArrayList<>();
        private final double width, len;
        private final String style;

        Lanes(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            width = num("width", 1.6);
            len = f.ground.radius() * 2 + 4;
            style = d.str("style", "lightning");
            int count = (int) Math.max(1, num("count", 3));
            List<LivingEntity> ts = new ArrayList<>(f.targets());
            Collections.shuffle(ts, f.rnd);
            double base = f.rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < count; i++) {
                LivingEntity t = i < ts.size() ? ts.get(i) : null;
                aims.add(t);
                double a = base + i * Math.PI * 2 / count;
                dirs.add(new Vector(Math.cos(a), 0, Math.sin(a)));
            }
            aim();
            if (!f.def.flying) f.root(tele + 6);
            WFx.sound(f.boss().getLocation(), style.equals("fire") ? Sound.ENTITY_BLAZE_AMBIENT : Sound.ENTITY_EVOKER_PREPARE_ATTACK, 3f, 0.6f);
            f.hint("lanes", "Lanes across the floor flash before they strike - step sideways out of them!");
        }

        private void aim() {
            Location o = bossFloor();
            for (int i = 0; i < aims.size(); i++) {
                LivingEntity t = aims.get(i);
                if (t != null && t.isValid() && t.getWorld() == w) dirs.set(i, flat(t.getLocation().toVector().subtract(o.toVector())));
            }
        }

        @Override void telegraph(double p) {
            if (p < 0.5) aim();
            if (t % 3 != 0) return;
            Location o = bossFloor();
            double step = Math.max(1.4, len / 20);
            for (Vector d : dirs) {
                Vector side = new Vector(-d.getZ(), 0, d.getX()).multiply(width);
                for (double s = 1; s <= len; s += step) {
                    Location l = o.clone().add(d.clone().multiply(s));
                    w.spawnParticle(Particle.DUST, l.clone().add(side), 1, 0, 0, 0, 0, edge(p), true);
                    w.spawnParticle(Particle.DUST, l.clone().subtract(side), 1, 0, 0, 0, 0, edge(p), true);
                    if (s <= len * p) w.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, fill, true);
                }
            }
        }

        @Override boolean resolve() {
            Location o = bossFloor();
            for (Vector d : dirs) {
                Location a = o.clone().add(d.clone().multiply(2)), b = o.clone().add(d.clone().multiply(len));
                switch (style) {
                    case "fire" -> {
                        WFx.line(w, a, b, Particle.FLAME, null, 0.9);
                        WFx.line(w, a.clone().add(0, 0.6, 0), b.clone().add(0, 0.6, 0), Particle.LAVA, null, 3);
                    }
                    case "shadow" -> WFx.line(w, a.clone().add(0, 0.5, 0), b.clone().add(0, 0.5, 0), Particle.SQUID_INK, null, 0.9);
                    default -> {
                        w.strikeLightningEffect(o.clone().add(d.clone().multiply(len * 0.35)));
                        w.strikeLightningEffect(o.clone().add(d.clone().multiply(len * 0.75)));
                        WFx.line(w, a.clone().add(0, 0.4, 0), b.clone().add(0, 0.4, 0), Particle.ELECTRIC_SPARK, null, 0.8);
                    }
                }
            }
            WFx.sound(o, style.equals("fire") ? Sound.ITEM_FIRECHARGE_USE : Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 3f, 0.7f);
            for (LivingEntity t : f.targets()) {
                Vector to = t.getLocation().toVector().subtract(o.toVector()).setY(0);
                if (Math.abs(t.getLocation().getY() - o.getY()) > 3.5) continue;
                for (Vector d : dirs) {
                    double along = to.dot(d);
                    if (along < -1 || along > len) continue;
                    if (to.clone().subtract(d.clone().multiply(along)).length() > width + 0.4) continue;
                    f.hit(t, num("damage", 18));
                    if (style.equals("fire")) t.setFireTicks(Math.max(t.getFireTicks(), 60));
                    if (style.equals("lightning")) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1));
                    break;
                }
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ sweeping beam (jump it)

    static final class Sweep extends Cast {
        private final double r;
        private final int duration;
        private final double turns;
        private double a0, prev;
        private final int dir;
        private final Map<UUID, Integer> last = new HashMap<>();

        Sweep(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 18);
            duration = (int) num("duration", 60);
            turns = num("turns", 1);
            dir = f.rnd.nextBoolean() ? 1 : -1;
            LivingEntity t = f.randomTarget();
            Location o = f.boss().getLocation();
            a0 = t == null ? 0 : Math.atan2(t.getLocation().getZ() - o.getZ(), t.getLocation().getX() - o.getX());
            prev = a0;
            f.root(tele + duration + 5);
            WFx.sound(o, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 3f, 0.5f);
            f.hint("sweep", "A beam of fire sweeps the floor - jump over it as it passes!");
        }

        @Override void telegraph(double p) {
            if (t % 2 != 0) return;
            Location o = bossFloor().add(0, 0.3, 0);
            for (double s = 1.5; s <= r; s += 1.4) {
                w.spawnParticle(Particle.DUST, o.getX() + Math.cos(a0) * s, o.getY(), o.getZ() + Math.sin(a0) * s, 1, 0, 0, 0, 0, edge(p), true);
            }
            for (int i = 1; i <= 6; i++) {
                double a = a0 + dir * i * 0.12;
                w.spawnParticle(Particle.DUST, o.getX() + Math.cos(a) * r * 0.8, o.getY(), o.getZ() + Math.sin(a) * r * 0.8, 1, 0, 0, 0, 0, fill, true);
            }
        }

        @Override boolean resolve() {
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_BLAZE_SHOOT, 3f, 0.5f);
            return false;
        }

        @Override boolean after(int s) {
            double a = a0 + dir * turns * Math.PI * 2 * s / duration;
            Location o = bossFloor().add(0, 0.5, 0);
            for (double d = 1.5; d <= r; d += 1.2) {
                double x = o.getX() + Math.cos(a) * d, z = o.getZ() + Math.sin(a) * d;
                w.spawnParticle(Particle.FLAME, x, o.getY(), z, 1, 0, 0.05, 0, 0.01, null, true);
                if (((int) d) % 4 == 0) w.spawnParticle(Particle.LAVA, x, o.getY(), z, 1, 0, 0, 0, 0, null, true);
            }
            if (s % 6 == 0) WFx.sound(o, Sound.ITEM_FIRECHARGE_USE, 1.5f, 0.6f);
            for (LivingEntity t : f.targets()) {
                Location l = t.getLocation();
                double d = flatDist(l, o);
                if (d > r + 0.5 || d < 0.5 || !f.grounded(t)) continue;
                double ta = Math.atan2(l.getZ() - o.getZ(), l.getX() - o.getX());
                if (!between(ta, prev, a)) continue;
                Integer lt = last.get(t.getUniqueId());
                if (lt != null && s - lt < 10) continue;
                last.put(t.getUniqueId(), s);
                f.hit(t, num("damage", 18));
                t.setFireTicks(Math.max(t.getFireTicks(), 40));
                t.setVelocity(t.getVelocity().add(new Vector(-Math.sin(a) * dir, 0.3, Math.cos(a) * dir).multiply(0.5)));
            }
            prev = a;
            return s >= duration;
        }

        private static boolean between(double x, double a, double b) {
            double lo = Math.min(a, b), hi = Math.max(a, b);
            double span = hi - lo;
            double rel = ((x - lo) % (Math.PI * 2) + Math.PI * 2) % (Math.PI * 2);
            return rel <= span + 0.12 || rel >= Math.PI * 2 - 0.12;
        }
    }

    // ------------------------------------------------------------------ safe zones (eye of the storm / last light)

    static final class SafeZone extends Cast {
        private final List<Location> safe = new ArrayList<>();
        private final double sr;
        private final boolean center;

        SafeZone(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            sr = num("safe_radius", 4);
            center = d.str("mode", "center").equals("center");
            if (center) safe.add(snap(f.ground.center()));
            else {
                int n = (int) Math.max(1, num("circles", 3));
                for (int tries = 0; tries < 60 && safe.size() < n; tries++) {
                    Location p = snap(f.ground.randomPoint(f.rnd, f.ground.radius() - 3));
                    if (flatDist(p, f.ground.center()) < 4) continue;
                    boolean ok = true;
                    for (Location s : safe) if (flatDist(s, p) < 8) { ok = false; break; }
                    if (ok) safe.add(p);
                }
                if (safe.isEmpty()) safe.add(snap(f.ground.center()));
            }
            if (f.def.flying) f.setHover(f.ground.center().add(0, center ? 9 : 4, 0));
            String head = center ? "Get into the eye of the storm!" : "Find the last light!";
            for (LivingEntity t : f.targets()) if (t instanceof Player p) {
                p.showTitle(Title.title(Component.text(head, TextColor.color(0xFFE066)),
                        Component.text(center ? "Only the center of the wheel is safe" : "Stand inside a circle of light", TextColor.color(0xE8E0D0)),
                        Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2200), Duration.ofMillis(400))));
            }
            WFx.sound(f.boss().getLocation(), center ? Sound.ITEM_TRIDENT_THUNDER : Sound.BLOCK_BEACON_DEACTIVATE, 5f, 0.5f);
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            Particle.DustOptions gold = WFx.dust(Color.fromRGB(0xFFF2B0), 2.0f);
            for (Location s : safe) {
                WFx.ring(w, s.clone().add(0, 0.2, 0), sr, gold, 30);
                for (int i = 0; i < 5; i++) w.spawnParticle(Particle.END_ROD, s.clone().add(0, 0.5 + i * 1.4, 0), 1, 0.1, 0.2, 0.1, 0, null, true);
            }
            Particle danger = center ? Particle.ELECTRIC_SPARK : Particle.SQUID_INK;
            for (int i = 0; i < 24; i++) {
                Location l = f.ground.randomPoint(f.rnd, f.ground.radius());
                if (inSafe(l)) continue;
                w.spawnParticle(danger, l.add(0, 0.4 + f.rnd.nextDouble(), 0), 1, 0.2, 0.2, 0.2, 0.01, null, true);
            }
            int left = (tele - t + 19) / 20;
            if (t % 20 == 0) {
                f.actionBar((center ? "The storm breaks in " : "Totality in ") + left + "...", TextColor.color(0xFFE066));
                WFx.sound(f.ground.center(), Sound.BLOCK_NOTE_BLOCK_BELL, 3f, (float) (0.6 + p));
            }
        }

        private boolean inSafe(Location l) {
            for (Location s : safe) if (flatDist(l, s) <= sr + 0.5) return true;
            return false;
        }

        @Override boolean resolve() {
            Location c = f.ground.center();
            if (center) {
                for (int i = 0; i < 6; i++) {
                    double a = i * Math.PI / 3 + f.rnd.nextDouble() * 0.4;
                    w.strikeLightningEffect(snap(c.clone().add(Math.cos(a) * (f.ground.radius() - 3), 0, Math.sin(a) * (f.ground.radius() - 3))));
                }
                WFx.sound(c, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 5f, 0.6f);
            } else {
                for (int i = 0; i < 10; i++) w.spawnParticle(Particle.SQUID_INK, f.ground.randomPoint(f.rnd, f.ground.radius()).add(0, 1, 0), 10, 1.2, 0.8, 1.2, 0.05, null, true);
                w.spawnParticle(Particle.SONIC_BOOM, c.clone().add(0, 2, 0), 1, 0, 0, 0, 0, null, true);
                WFx.sound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 4f, 0.5f);
            }
            for (LivingEntity t : f.targets()) {
                if (inSafe(t.getLocation())) {
                    w.spawnParticle(Particle.END_ROD, t.getLocation().add(0, 1, 0), 6, 0.3, 0.6, 0.3, 0.02, null, true);
                    continue;
                }
                f.hit(t, num("damage", 30));
                t.addPotionEffect(WorldBossFight.effect(def.str("effect", "SLOWNESS"), 100));
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ gust (sneak to brace)

    static final class Gust extends Cast {
        Gust(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            f.root(tele + 4);
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_BREEZE_INHALE, 4f, 0.5f);
            f.hint("gust", "When the colossus inhales, SNEAK to brace yourself or the gale throws you off!");
        }

        @Override void telegraph(double p) {
            if (t % 10 == 0) f.actionBar("Sneak to brace against the gale!", TextColor.color(0xBFE6FF));
            if (t % 2 != 0) return;
            Location c = f.boss().getLocation().add(0, 1.5, 0);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4 + t * 0.05;
                double d = 2 + (t % 12) * 1.2;
                w.spawnParticle(Particle.CLOUD, c.getX() + Math.cos(a) * d, c.getY() - 1, c.getZ() + Math.sin(a) * d, 1,
                        -Math.cos(a) * 0.3, 0, -Math.sin(a) * 0.3, 0.3, null, true);
            }
            w.spawnParticle(Particle.GUST, c, 1, 1, 1, 1, 0, null, true);
        }

        @Override boolean resolve() {
            Location at = f.boss().getLocation();
            w.spawnParticle(Particle.GUST_EMITTER_LARGE, at.clone().add(0, 1, 0), 1, 0, 0, 0, 0, null, true);
            WFx.sound(at, Sound.ENTITY_BREEZE_WIND_BURST, 5f, 0.5f);
            WFx.sound(at, Sound.ENTITY_ENDER_DRAGON_FLAP, 4f, 0.6f);
            double strength = num("strength", 2.2);
            for (LivingEntity t : f.targets()) {
                boolean brace = t instanceof Player p && p.isSneaking();
                Vector dir = flat(t.getLocation().toVector().subtract(at.toVector()));
                double s = strength * (brace ? 0.15 : 1.0);
                t.setVelocity(t.getVelocity().add(dir.multiply(s)).setY(brace ? 0.05 : 0.4));
                f.hit(t, num("damage", 6) * (brace ? 0.5 : 1));
                if (brace && t instanceof Player p) p.sendActionBar(Component.text("Braced!", TextColor.color(0x9CFF9C)));
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ vortex rift

    static final class Vortex extends Cast {
        private final Location point;
        private final double r;
        private final int duration;

        Vortex(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 9);
            duration = (int) num("duration", 60);
            LivingEntity t = f.randomTarget();
            point = snap(t != null ? t.getLocation() : f.ground.center());
            WFx.sound(point, Sound.BLOCK_PORTAL_TRIGGER, 2f, 1.4f);
            f.hint("vortex", "A void rift pulls everything in - run against the pull and stay out of its center!");
        }

        @Override boolean blocking() {
            return !released;
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            WFx.ring(w, point, r, edge(p), 36);
            WFx.ring(w, point, Math.max(0.5, 2.5 * p), fill, 14);
            w.spawnParticle(Particle.REVERSE_PORTAL, point.clone().add(0, 0.6, 0), 10, 1, 0.4, 1, 0.05, null, true);
        }

        @Override boolean resolve() {
            WFx.sound(point, Sound.ENTITY_ENDERMAN_SCREAM, 2f, 0.5f);
            return false;
        }

        @Override boolean after(int s) {
            for (int i = 0; i < 10; i++) {
                double a = s * 0.3 + i * Math.PI / 5;
                double d = r * (1 - ((s + i * 3) % 20) / 20.0);
                w.spawnParticle(i % 2 == 0 ? Particle.PORTAL : Particle.SQUID_INK, point.getX() + Math.cos(a) * d, point.getY() + 0.5,
                        point.getZ() + Math.sin(a) * d, 1, 0, 0, 0, 0, null, true);
            }
            w.spawnParticle(Particle.DUST, point.clone().add(0, 1, 0), 3, 0.3, 0.6, 0.3, 0, WFx.dust(Color.BLACK, 2.5f), true);
            double strength = num("strength", 0.22);
            for (LivingEntity t : f.targets()) {
                double d = flatDist(t.getLocation(), point);
                if (d > r) continue;
                Vector pull = flat(point.toVector().subtract(t.getLocation().toVector())).multiply(strength * (1 - d / r * 0.5));
                Vector v = t.getVelocity().add(pull);
                if (v.clone().setY(0).length() > 0.8) v = v.clone().setY(0).normalize().multiply(0.8).setY(v.getY());
                t.setVelocity(v);
                if (s % 20 == 0 && d < 2.5) f.hit(t, num("damage", 8));
            }
            if (s >= duration) {
                w.spawnParticle(Particle.SONIC_BOOM, point.clone().add(0, 1, 0), 1, 0, 0, 0, 0, null, true);
                WFx.sound(point, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.5f);
                for (LivingEntity t : f.targets()) if (flatDist(t.getLocation(), point) < 3) f.hit(t, num("damage", 8) * 1.5);
                return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ minions

    static final class Minions extends Cast {
        private final List<Location> points = new ArrayList<>();

        Minions(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            int n = (int) Math.round(num("count", 2) + num("per_player", 0.5) * (f.participants() - 1));
            n = Math.min(n, f.def.max_minions - f.minionCount());
            for (int i = 0; i < n; i++) points.add(f.ground.randomPoint(f.rnd, f.ground.radius() - 3));
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, 3f, 0.6f);
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            for (Location l : points) {
                WFx.ring(w, l.clone().add(0, 0.15, 0), 1.0, edge(p), 12);
                w.spawnParticle(Particle.REVERSE_PORTAL, l.clone().add(0, 0.6, 0), 4, 0.3, 0.5, 0.3, 0.02, null, true);
            }
        }

        @Override boolean resolve() {
            MobModule mobs = MobModule.get();
            if (mobs == null || f.def.minions.isEmpty()) return true;
            for (Location l : points) {
                String id = f.def.minions.get(f.rnd.nextInt(f.def.minions.size()));
                LivingEntity m = mobs.spawn(id, l);
                if (m == null) continue;
                f.addMinion(m);
                w.spawnParticle(Particle.EXPLOSION, l, 1, 0, 0, 0, 0, null, true);
            }
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 3f, 0.6f);
            return true;
        }
    }

    // ------------------------------------------------------------------ dive (flyer)

    static final class Dive extends Cast {
        private final LivingEntity target;
        private Vector dir;
        private Location start, low, end;
        private final Set<UUID> hit = new HashSet<>();
        private final double width;

        Dive(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            target = f.randomTarget();
            width = num("width", 2.2);
            aim();
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_PHANTOM_AMBIENT, 4f, 0.4f);
            f.hint("dive", "A lane marks the dive - step out of it!");
        }

        private void aim() {
            Location o = bossFloor();
            Location to = target != null && target.isValid() ? target.getLocation() : f.ground.center();
            dir = flat(to.toVector().subtract(o.toVector()));
            start = o;
        }

        @Override void telegraph(double p) {
            if (p < 0.6) aim();
            f.body().flap(2.5);
            if (t % 3 != 0) return;
            double len = f.ground.radius() * 2;
            WFx.lane(w, start, dir, len, width, p, edge(p), fill);
        }

        @Override boolean resolve() {
            Location from = f.boss().getLocation();
            double len = f.ground.radius() * 2;
            // bottom out where the target stands on the lane (a fixed point mid-lane missed anyone not standing there)
            double along = len * 0.45;
            if (target != null && target.isValid() && target.getWorld() == w)
                along = Math.max(3, Math.min(len * 0.9, target.getLocation().toVector().subtract(start.toVector()).setY(0).dot(dir)));
            Location mid = start.clone().add(dir.clone().multiply(along));
            mid.setY(f.floorAt(mid));
            low = mid.clone().add(0, 1.2, 0);
            end = start.clone().add(dir.clone().multiply(len)).add(0, 6, 0);
            Location begin = from.clone();
            int dur = 22;
            int[] k = {0};
            f.move(tick -> {
                int s = ++k[0];
                if (s > dur) return null;
                double q = (double) s / dur;
                Location a = q < 0.5 ? lerp(begin, low, q * 2) : lerp(low, end, (q - 0.5) * 2);
                return a;
            });
            WFx.sound(from, Sound.ENTITY_PHANTOM_SWOOP, 5f, 0.5f);
            return false;
        }

        private static Location lerp(Location a, Location b, double q) {
            return a.clone().add(b.toVector().subtract(a.toVector()).multiply(q));
        }

        @Override boolean after(int s) {
            Location at = f.boss().getLocation();
            w.spawnParticle(Particle.CLOUD, at, 4, 1.5, 0.3, 1.5, 0.02, null, true);
            w.spawnParticle(Particle.ELECTRIC_SPARK, at, 6, 2, 0.5, 2, 0.1, null, true);
            for (LivingEntity t : f.targets()) {
                Location tl = t.getLocation().add(0, 0.9, 0);
                if (Math.abs(tl.getY() - at.getY()) > 3.5 || flatDist(tl, at) > width + 1.5 || !hit.add(t.getUniqueId())) continue;
                f.hit(t, num("damage", 20));
                t.setVelocity(t.getVelocity().add(dir.clone().multiply(1.2)).setY(0.5));
            }
            if (s >= 24) {
                f.body().flap(1.2);
                return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ perch (vulnerable window)

    static final class Perch extends Cast {
        private final int ticks;

        Perch(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            ticks = (int) (num("seconds", 6) * 20);
            Location goal = f.ground.center().add(0, 0.2, 0);
            Location from = f.boss().getLocation();
            int[] k = {0};
            f.move(tick -> {
                int s = ++k[0];
                if (s > tele) return null;
                return from.clone().add(goal.toVector().subtract(from.toVector()).multiply((double) s / tele));
            });
            WFx.sound(from, Sound.ENTITY_PHANTOM_FLAP, 4f, 0.5f);
        }

        @Override boolean resolve() {
            f.ground(ticks, num("bonus", 0.3));
            f.body().flap(0.4);
            Location c = f.ground.center();
            w.spawnParticle(Particle.CLOUD, c, 40, 3, 0.3, 3, 0.08, null, true);
            WFx.sound(c, Sound.ENTITY_IRON_GOLEM_DAMAGE, 3f, 0.5f);
            for (LivingEntity t : f.targets()) if (t instanceof Player p) {
                p.showTitle(Title.title(Component.empty(), Component.text(f.def.displayName() + " is grounded - strike now!", TextColor.color(0xFFE066)),
                        Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1500), Duration.ofMillis(300))));
            }
            return false;
        }

        @Override boolean after(int s) {
            if (s % 10 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, f.boss().getLocation().add(0, 1, 0), 8, 1.5, 0.5, 1.5, 0.05, null, true);
            if (s < ticks) return false;
            Location c = f.boss().getLocation();
            w.spawnParticle(Particle.GUST_EMITTER_SMALL, c, 1, 0, 0, 0, 0, null, true);
            WFx.sound(c, Sound.ENTITY_ENDER_DRAGON_FLAP, 4f, 0.7f);
            for (LivingEntity t : f.targets()) if (t.getLocation().distanceSquared(c) < 36) Damage.knock(t, c, 0.9, 0.3);
            f.body().flap(1.2);
            return true;
        }
    }

    // ------------------------------------------------------------------ homing storm orbs (kite them)

    static final class Orbs extends Cast {
        private final class Orb {
            Location pos;
            Vector vel;
            final LivingEntity target;
            int life;
            boolean dead;
            BlockDisplay display;

            Orb(Location pos, LivingEntity target) {
                this.pos = pos;
                this.target = target;
                this.vel = new Vector(f.rnd.nextGaussian(), 0.4, f.rnd.nextGaussian()).normalize().multiply(0.3);
            }
        }

        private final List<Orb> orbs = new ArrayList<>();
        private final int n;

        Orbs(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            n = (int) Math.min(8, Math.round(num("count", 2) + num("per_player", 0.5) * (f.participants() - 1)));
            WFx.sound(f.boss().getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 3f, 1.6f);
            f.hint("orbs", "Storm orbs hunt you - keep moving and turn sharply, they cannot turn as fast!");
        }

        @Override boolean blocking() {
            return !released;
        }

        @Override void telegraph(double p) {
            Location c = f.boss().getLocation().add(0, 1, 0);
            for (int i = 0; i < 4; i++) {
                double a = t * 0.4 + i * Math.PI / 2;
                double d = 3 * (1 - p) + 0.5;
                w.spawnParticle(Particle.ELECTRIC_SPARK, c.getX() + Math.cos(a) * d, c.getY(), c.getZ() + Math.sin(a) * d, 1, 0, 0, 0, 0, null, true);
            }
        }

        @Override boolean resolve() {
            List<LivingEntity> ts = f.targets();
            for (int i = 0; i < n && !ts.isEmpty(); i++) {
                Orb orb = new Orb(f.boss().getLocation().add(f.rnd.nextGaussian(), 1, f.rnd.nextGaussian()), ts.get(i % ts.size()));
                orb.display = WProps.block(f, orb.pos, Material.SEA_LANTERN, 0.38f);
                orbs.add(orb);
            }
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_BREEZE_SHOOT, 3f, 1.4f);
            return orbs.isEmpty();
        }

        @Override boolean after(int s) {
            double speed = num("speed", 0.32);
            int life = (int) num("life", 140);
            Particle.DustOptions blue = WFx.dust(Color.fromRGB(0x9FE8FF), 2.2f);
            boolean any = false;
            for (Orb o : orbs) {
                if (o.dead) continue;
                any = true;
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.paused(o.pos, f.boss().getUniqueId())) continue;
                o.life++;
                if (o.target.isValid() && !o.target.isDead() && o.target.getWorld() == w) {
                    Vector to = o.target.getLocation().add(0, 1, 0).toVector().subtract(o.pos.toVector());
                    if (to.lengthSquared() > 1e-4) o.vel = o.vel.multiply(0.88).add(to.normalize().multiply(0.25));
                }
                if (o.vel.lengthSquared() > 1e-6) o.vel.normalize().multiply(speed);
                o.pos.add(o.vel);
                if (o.display != null) o.display.teleport(o.pos);
                w.spawnParticle(Particle.DUST, o.pos, 1, 0.1, 0.1, 0.1, 0, blue, true);
                w.spawnParticle(Particle.ELECTRIC_SPARK, o.pos, 2, 0.2, 0.2, 0.2, 0.02, null, true);
                w.spawnParticle(Particle.END_ROD, o.pos, 1, 0, 0, 0, 0, null, true);
                if (o.life % 20 == 0) WFx.sound(o.pos, Sound.BLOCK_BEACON_AMBIENT, 1.2f, 2f);
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(o.pos, f.boss().getUniqueId())) continue;
                boolean boom = o.life >= life || o.pos.getY() < f.ground.center().getY() - 4;
                for (LivingEntity t : f.targets()) if (t.getLocation().add(0, 1, 0).distanceSquared(o.pos) < 1.7) { boom = true; break; }
                if (!boom) continue;
                o.dead = true;
                if (o.display != null) { f.untrack(o.display); o.display = null; }
                w.spawnParticle(Particle.EXPLOSION, o.pos, 1, 0, 0, 0, 0, null, true);
                w.spawnParticle(Particle.ELECTRIC_SPARK, o.pos, 20, 0.8, 0.8, 0.8, 0.3, null, true);
                WFx.sound(o.pos, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.5f, 1.6f);
                for (LivingEntity t : f.targets()) if (t.getLocation().add(0, 1, 0).distanceSquared(o.pos) < 4.9) f.hit(t, num("damage", 16));
            }
            return !any;
        }

        @Override void cancel() {
            for (Orb o : orbs) if (o.display != null) { f.untrack(o.display); o.display = null; }
        }
    }

    // ------------------------------------------------------------------ chain lightning (spread out)

    static final class ChainLightning extends Cast {
        private final LivingEntity first;

        ChainLightning(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            first = f.randomTarget();
            WFx.sound(f.boss().getLocation(), Sound.ITEM_TRIDENT_THUNDER, 3f, 1.2f);
            f.hint("chain", "Chain lightning jumps between players standing close - spread out!");
        }

        @Override void telegraph(double p) {
            if (t % 2 != 0 || first == null || !first.isValid()) return;
            WFx.line(w, f.boss().getLocation().add(0, 1, 0), first.getLocation().add(0, 1, 0), Particle.ELECTRIC_SPARK, null, 1.2);
            if (t % 10 == 0 && first instanceof Player p2) p2.sendActionBar(Component.text("The storm has chosen you - move away from your friends!", TextColor.color(0x9FE8FF)));
        }

        @Override boolean resolve() {
            if (first == null || !first.isValid()) return true;
            Set<UUID> hit = new HashSet<>();
            LivingEntity cur = first;
            int jumps = (int) num("jumps", 4);
            double range = num("range", 7);
            Location from = f.boss().getLocation().add(0, 1, 0);
            for (int j = 0; j <= jumps && cur != null; j++) {
                hit.add(cur.getUniqueId());
                Location at = cur.getLocation();
                if (j % 2 == 0) w.strikeLightningEffect(at);
                WFx.line(w, from, at.clone().add(0, 1, 0), Particle.ELECTRIC_SPARK, null, 0.7);
                f.hit(cur, num("damage", 14));
                cur.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 0));
                from = at.clone().add(0, 1, 0);
                LivingEntity next = null;
                double best = range * range;
                for (LivingEntity t : f.targets()) {
                    if (hit.contains(t.getUniqueId())) continue;
                    double d = t.getLocation().distanceSquared(at);
                    if (d < best) { best = d; next = t; }
                }
                cur = next;
            }
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 4f, 1.1f);
            return true;
        }
    }

    // ------------------------------------------------------------------ blink (shadow step)

    static final class Blink extends Cast {
        private final Location dest;
        private final double r;
        private Location echo;
        private final List<BlockDisplay> clone = new ArrayList<>();

        Blink(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 5);
            LivingEntity t = f.randomTarget();
            Location base = t != null ? t.getLocation() : f.ground.center();
            double a = f.rnd.nextDouble() * Math.PI * 2;
            Location p = base.clone().add(Math.cos(a) * 3.5, 0, Math.sin(a) * 3.5);
            if (!f.ground.inside(p) || f.ground.stand((int) Math.floor(p.getX() - f.ground.center().getBlockX()),
                    (int) Math.floor(p.getZ() - f.ground.center().getBlockZ())) == null) p = base.clone();
            dest = snap(p);
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_ENDERMAN_STARE, 2f, 0.6f);
            f.hint("blink", "She marks where she will step out of the shadows - leave both rings!");
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            Location o = bossFloor();
            WFx.ring(w, o, r, edge(p), 30);
            WFx.ring(w, o, Math.max(0.5, r * p), fill, 14);
            WFx.ring(w, dest, r, edge(p), 30);
            WFx.ring(w, dest, Math.max(0.5, r * p), fill, 14);
            w.spawnParticle(Particle.SQUID_INK, f.boss().getLocation().add(0, 1, 0), 3, 0.5, 1, 0.5, 0.01, null, true);
            w.spawnParticle(Particle.REVERSE_PORTAL, dest.clone().add(0, 0.6, 0), 5, 0.6, 0.5, 0.6, 0.02, null, true);
        }

        @Override boolean resolve() {
            Location old = bossFloor();
            if (f.phaseIndex() > 0) {
                echo = old.clone();
                BlockDisplay torso = WProps.block(f, echo.clone().add(0, 1.8, 0), Material.BLACK_CONCRETE, 1.2f);
                BlockDisplay head = WProps.block(f, echo.clone().add(0, 3, 0), Material.CRYING_OBSIDIAN, 0.7f);
                if (torso != null) clone.add(torso);
                if (head != null) clone.add(head);
            }
            Location to = dest.clone().add(0, f.def.flying ? 1.0 : 0.05, 0);
            to.setYaw(f.boss().getLocation().getYaw());
            if (f.def.flying) f.setHover(to);
            f.boss().teleport(to);
            for (Location l : List.of(old, dest)) {
                w.spawnParticle(Particle.REVERSE_PORTAL, l.clone().add(0, 1, 0), 40, 1.2, 1, 1.2, 0.1, null, true);
                w.spawnParticle(Particle.SQUID_INK, l.clone().add(0, 0.5, 0), 25, r * 0.4, 0.3, r * 0.4, 0.05, null, true);
                WFx.sound(l, Sound.ENTITY_ENDERMAN_TELEPORT, 3f, 0.5f);
            }
            WFx.sound(dest, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 3f, 0.6f);
            for (LivingEntity t : f.targets()) {
                if (flatDist(t.getLocation(), old) <= r || flatDist(t.getLocation(), dest) <= r) {
                    f.hit(t, num("damage", 20));
                    t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 40, 0));
                }
            }
            return echo == null;
        }

        @Override boolean after(int s) {
            if (s < 22) {
                if (s % 3 == 0) WFx.ring(w, echo.clone().add(0, 0.1, 0), r, edge(s / 22.0), 24);
                return false;
            }
            for (LivingEntity target : f.targets()) if (flatDist(target.getLocation(), echo) < r && Math.abs(target.getLocation().getY() - echo.getY()) < 3)
                f.hit(target, num("damage", 20) * 0.65);
            w.spawnParticle(Particle.SWEEP_ATTACK, echo.clone().add(0, 1, 0), 3, 0.8, 0.2, 0.8, 0);
            WFx.sound(echo, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 2f, 0.5f);
            cancel(); return true;
        }

        @Override void cancel() { for (BlockDisplay d : clone) f.untrack(d); clone.clear(); }
    }

    // ------------------------------------------------------------------ crescent blades

    static final class Crescents extends Cast {
        private final List<Vector> dirs = new ArrayList<>();
        private final List<Set<UUID>> hit = new ArrayList<>();
        private final LivingEntity target;
        private final int count;
        private final double spread, len;
        private Location origin;
        private final List<BlockDisplay> blades = new ArrayList<>();

        Crescents(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            count = (int) Math.max(1, num("count", 3));
            spread = Math.toRadians(num("spread", 30));
            len = f.ground.radius() * 2 + 2;
            target = f.randomTarget();
            for (int i = 0; i < count; i++) { dirs.add(new Vector()); hit.add(new HashSet<>()); }
            aim();
            WFx.sound(f.boss().getLocation(), Sound.ENTITY_WITHER_SHOOT, 2f, 0.5f);
            f.hint("crescents", "Crescent blades fly along the marked lanes - slip between them!");
        }

        private void aim() {
            Location o = bossFloor();
            Location to = target != null && target.isValid() ? target.getLocation() : f.ground.center();
            Vector base = flat(to.toVector().subtract(o.toVector()));
            double a0 = Math.atan2(base.getZ(), base.getX());
            for (int i = 0; i < count; i++) {
                double a = count == 1 ? a0 : a0 - spread / 2 + spread * i / (count - 1);
                dirs.set(i, new Vector(Math.cos(a), 0, Math.sin(a)));
            }
        }

        @Override boolean blocking() {
            return !released;
        }

        @Override void telegraph(double p) {
            if (p < 0.6) aim();
            if (t % 3 != 0) return;
            Location o = bossFloor();
            double step = Math.max(1.5, len / 14);
            for (Vector d : dirs) {
                for (double s = 1.5; s <= len; s += step) {
                    w.spawnParticle(Particle.DUST, o.clone().add(d.clone().multiply(s)), 1, 0, 0, 0, 0, s <= len * p ? edge(p) : fill, true);
                }
            }
        }

        @Override boolean resolve() {
            origin = bossFloor().add(0, 0.9, 0);
            for (int i = 0; i < Math.min(3, count); i++) {
                BlockDisplay d = WProps.block(f, origin, Material.CRYING_OBSIDIAN, 0.5f);
                if (d != null) blades.add(d);
            }
            WFx.sound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 3f, 0.5f);
            return false;
        }

        private final Map<Integer, Integer> ages = new HashMap<>();

        @Override boolean after(int ignored) {
            boolean any = false;
            Particle.DustOptions purple = WFx.dust(f.color, 1.6f);
            for (int i = 0; i < dirs.size(); i++) {
                Vector d = dirs.get(i);
                int previous = ages.getOrDefault(i, 0);
                Location held = origin.clone().add(d.clone().multiply(previous * num("speed", 0.9)));
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(held, f.boss().getUniqueId())) { any = true; dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.hang(held); continue; }
                if ((previous + 1) * num("speed", 0.9) > len) continue;
                any = true;
                int s = previous + 1;
                ages.put(i, s);
                double dist = s * num("speed", 0.9);
                Location c = origin.clone().add(d.clone().multiply(dist));
                if (i < blades.size()) {
                    BlockDisplay blade = blades.get(i);
                    blade.teleport(c);
                    blade.setTransformationMatrix(new org.joml.Matrix4f().rotateY(s * 0.35f).translate(-0.9f, -0.06f, -0.15f).scale(1.8f, 0.12f, 0.3f));
                }
                Vector side = new Vector(-d.getZ(), 0, d.getX());
                for (int k = -3; k <= 3; k++) {
                    double bend = (9 - k * k) * 0.06;
                    w.spawnParticle(Particle.DUST, c.clone().add(side.clone().multiply(k * 0.4)).add(d.clone().multiply(bend)), 1, 0, 0, 0, 0, purple, true);
                }
                if (s % 2 == 0) w.spawnParticle(Particle.SWEEP_ATTACK, c, 1, 0, 0, 0, 0, null, true);
                if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(c, f.boss().getUniqueId())) continue;
                if (s % 8 == 0 && i == 0) WFx.sound(c, Sound.ENTITY_PHANTOM_FLAP, 1.5f, 1.6f);
                for (LivingEntity t : f.targets()) {
                    if (flatDist(t.getLocation(), c) > 1.5 || Math.abs(t.getLocation().getY() - origin.getY()) > 2.5) continue;
                    if (!hit.get(i).add(t.getUniqueId())) continue;
                    f.hit(t, num("damage", 18));
                    t.setVelocity(t.getVelocity().add(d.clone().multiply(0.6)).setY(0.25));
                }
            }
            if (!any) cancel();
            return !any;
        }

        @Override void cancel() { for (BlockDisplay d : blades) f.untrack(d); blades.clear(); }
    }

    // ------------------------------------------------------------------ magma geysers

    static final class Geysers extends Cast {
        private final List<Location> points = new ArrayList<>();
        private final double r;

        Geysers(WorldBossFight f, WorldBossDef.AttackDef d) {
            super(f, d);
            r = num("radius", 2.5);
            int n = (int) Math.min(12, Math.round(num("count", 4) + num("per_player", 1) * (f.participants() - 1)));
            for (LivingEntity t : f.targets()) if (points.size() < n / 2 + 1) points.add(snap(t.getLocation()));
            while (points.size() < n) points.add(snap(f.ground.randomPoint(f.rnd, f.ground.radius() - 1)));
            WFx.sound(f.boss().getLocation(), Sound.BLOCK_LAVA_AMBIENT, 4f, 0.5f);
            f.hint("geysers", "Bubbling rings are geysers about to erupt - keep off them!");
        }

        @Override void telegraph(double p) {
            if (t % 3 != 0) return;
            for (Location c : points) {
                WFx.ring(w, c, r, edge(p), 18);
                WFx.ring(w, c, Math.max(0.3, r * p), fill, 8);
                w.spawnParticle(Particle.DRIPPING_LAVA, c.clone().add(0, 0.6, 0), 1, 0.6, 0.1, 0.6, 0, null, true);
            }
            if (t % 15 == 0) WFx.sound(f.ground.center(), Sound.BLOCK_LAVA_POP, 3f, 0.6f);
        }

        @Override boolean resolve() {
            return false;
        }

        @Override boolean after(int s) {
            int idx = s / 3;
            if (s % 3 != 0) return idx >= points.size();
            if (idx >= points.size()) return true;
            Location c = points.get(idx);
            for (int i = 0; i < 8; i++) w.spawnParticle(Particle.FLAME, c.clone().add(0, i * 0.8, 0), 3, 0.4, 0.2, 0.4, 0.03, null, true);
            w.spawnParticle(Particle.LAVA, c.clone().add(0, 1, 0), 5, 0.5, 0.5, 0.5, 0, null, true);
            w.spawnParticle(Particle.LARGE_SMOKE, c.clone().add(0, 5, 0), 3, 0.5, 0.5, 0.5, 0.02, null, true);
            WFx.sound(c, Sound.ENTITY_BLAZE_SHOOT, 2f, 0.5f);
            for (LivingEntity t : f.targets()) {
                if (flatDist(t.getLocation(), c) > r || Math.abs(t.getLocation().getY() - c.getY()) > 4) continue;
                f.hit(t, num("damage", 18));
                t.setVelocity(t.getVelocity().setY(0.9));
                t.setFireTicks(Math.max(t.getFireTicks(), 60));
            }
            return false;
        }
    }
}
