package dk.ondskabensherre.eventyr.creature;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Brains of the seven land creatures. */
final class LandBrains {
    private LandBrains() {}

    private static final BlockData SAND = Material.SAND.createBlockData();

    // ================================================================================================ Barkhide Stag
    /** Bellows now and then; the first time it sees you it rears and paws the ground before its charges start. */
    static final class Stag extends Brain {
        private long nextBellow = 200 + CFx.rnd().nextInt(400);
        private boolean warned;

        Stag(CreatureModule m, Mob mob) {
            super(m, mob, "barkhide_stag");
        }

        @Override
        void tick() {
            if (age >= nextBellow) {
                nextBellow = age + 500 + CFx.rnd().nextInt(600);
                clip("bellow", 14, () -> CFx.sound(mob.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_1, 2.5f, 0.75f));
            }
            if (age % 10 != 0) return;
            LivingEntity t = mob.getTarget();
            if (t instanceof Player p && !warned && dist(p) < 14) {
                warned = true;
                clip("rear", 12, () -> {
                    CFx.blockDust(mob.getLocation(), CFx.groundData(mob.getLocation()), 20, 0.6);
                    CFx.sound(mob.getLocation(), Sound.ENTITY_HOGLIN_ANGRY, 1.6f, 0.6f);
                });
            }
        }
    }

    // ================================================================================================ Sand Wyrm
    /**
     * Swims through sand: while hidden it is invisible, invulnerable and AI-less and slides toward a player, leaving a
     * ripple of sand. Under the player it rumbles for 0.8 s, then bursts up (damage + launch) and fights above ground
     * for 8-11 s before it dives again.
     */
    static final class Wyrm extends Brain {
        private int mode;   // 0 under, 1 surfaced
        private long modeUntil;
        private Player prey;
        private boolean rumbling;
        private long nextSpikes;

        Wyrm(CreatureModule m, Mob mob) {
            super(m, mob, "sand_wyrm");
            CFx.later(1, this::submerge);
        }

        private void submerge() {
            if (!valid()) return;
            mode = 0;
            modeUntil = age + 40;
            mob.setTarget(null);
            CFx.effect(mob, PotionEffectType.INVISIBILITY, 20 * 600, 0);
            mob.setInvulnerable(true);
            mob.setAI(false);
            mob.setGravity(false);
            mob.setCollidable(false);
            mob.teleport(CFx.ground(mob.getLocation()).add(0, -1.6, 0));   // inside the sand: nothing can touch or see it
        }

        private void surface() {
            mode = 1;
            modeUntil = age + 160 + CFx.rnd().nextInt(60);
            mob.removePotionEffect(PotionEffectType.INVISIBILITY);
            mob.setInvulnerable(false);
            mob.setAI(true);
            mob.setGravity(true);
            mob.setCollidable(true);
        }

        @Override
        void tick() {
            if (mode == 1) {
                if (age >= nextSpikes && mob.getTarget() instanceof Player t && huntable(t) && dist(t) < 10) {
                    nextSpikes = age + 140;
                    face(CFx.center(t));
                    clip("earth_spikes", 13, () -> {
                        if (huntable(t)) Spikes.fire(mob, t);
                    });
                }
                if (age >= modeUntil && mob.isOnGround()) {
                    mode = 2;
                    clip("burrow", 18, () -> {
                        CFx.blockDust(mob.getLocation(), SAND, 30, 1.0);
                        CFx.sound(mob.getLocation(), Sound.BLOCK_SAND_BREAK, 1.6f, 0.6f);
                        submerge();
                    });
                }
                return;
            }
            if (mode != 0 || rumbling) return;
            if (age % 10 == 0) {
                if (prey != null && (!huntable(prey) || dist(prey) > 32)) prey = null;
                if (prey == null) prey = nearest(22, p -> p.isOnGround());
            }
            if (prey == null || age < modeUntil) return;
            Location here = mob.getLocation(), there = prey.getLocation();
            double d = flatDist(here, there);
            if (d < 1.3) {
                erupt(prey);
                return;
            }
            Vector step = there.toVector().subtract(here.toVector()).setY(0).normalize().multiply(Math.min(0.32, d));
            Location next = CFx.ground(here.clone().add(step));
            next.setYaw((float) Math.toDegrees(Math.atan2(-step.getX(), step.getZ())));
            mob.teleport(next.clone().add(0, -1.6, 0));
            if (age % 2 == 0) next.getWorld().spawnParticle(Particle.BLOCK, next.clone().add(0, 0.1, 0), 6, 0.4, 0.05, 0.4, 0, CFx.groundData(next));
            if (age % 8 == 0) CFx.sound(next, Sound.BLOCK_SAND_HIT, 1f, 0.6f);
        }

        private void erupt(Player p) {
            rumbling = true;
            Location at = p.getLocation();
            p.sendActionBar(Component.text("The sand shifts under your feet!", TextColor.color(0xE8C46A)));
            CFx.loop(0, 2, i -> {
                CFx.blockDust(at, CFx.groundData(at), 10, 1.0);
                if (i % 4 == 0) CFx.sound(at, Sound.ENTITY_WARDEN_DIG, 0.8f, 1.3f);
                return i < 8;
            }, () -> {
                rumbling = false;
                if (!valid()) return;
                mob.teleport(CFx.ground(at));
                surface();
                clip("erupt", 2, null);
                CFx.blockDust(at, CFx.groundData(at), 60, 1.4);
                CFx.p(at, Particle.EXPLOSION, 1, 0.2, 0);
                CFx.sound(at, Sound.BLOCK_SAND_BREAK, 2f, 0.5f);
                CFx.sound(at, Sound.ENTITY_RAVAGER_ROAR, 0.8f, 1.6f);
                for (Player t : players(3)) {
                    hit(t, 8);
                    t.setVelocity(t.getVelocity().add(new Vector(0, 1.1, 0)));
                }
                if (huntable(p)) mob.setTarget(p);
            });
        }

        @Override
        void cleanup() {
            if (mob.isValid()) {
                mob.setInvulnerable(false);
                mob.setAI(true);
                mob.setGravity(true);
                mob.setCollidable(true);
            }
        }
    }

    /** The library earth_spikes, cast by the wyrm itself only while it is above ground. */
    private static final class Spikes {
        private static final dk.ondskabensherre.eventyr.content.AbilityRef REF = ref();

        private static dk.ondskabensherre.eventyr.content.AbilityRef ref() {
            var r = new dk.ondskabensherre.eventyr.content.AbilityRef();
            r.id = "earth_spikes";
            r.trigger = "mob";
            r.params = new com.google.gson.JsonObject();
            r.params.addProperty("count", 4);
            r.params.addProperty("damage", 6);
            r.params.addProperty("range", 8);
            return r;
        }

        static void fire(Mob caster, Player target) {
            var abilities = dk.ondskabensherre.eventyr.ability.AbilityModule.get();
            if (abilities != null) abilities.fire(caster, REF, "mob", null, null, target, null, null);
        }
    }

    // ================================================================================================ Rimeback Yeti
    /**
     * Roars when it first sees you, throws ice boulders from range (a lobbed block that lands where you stood:
     * damage + slowness) and uses the library ground slam up close.
     */
    static final class Yeti extends Brain {
        private long nextToss = 80;
        private boolean roared;

        Yeti(CreatureModule m, Mob mob) {
            super(m, mob, "rimeback_yeti");
        }

        @Override
        void tick() {
            if (age % 10 != 0) return;
            if (!(mob.getTarget() instanceof Player p) || !huntable(p)) return;
            if (!roared) {
                roared = true;
                clip("roar", 14, () -> {
                    CFx.sound(mob.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 2.5f, 0.5f);
                    CFx.p(mob.getEyeLocation(), Particle.SNOWFLAKE, 40, 1.0, 0.1);
                });
                nextToss = age + 40;
                return;
            }
            double d = dist(p);
            if (age >= nextToss && d > 5 && d < 22 && mob.hasLineOfSight(p)) {
                nextToss = age + 120 + CFx.rnd().nextInt(60);
                face(CFx.center(p));
                clip("toss", 18, () -> toss(p));
            }
        }

        private void toss(Player p) {
            if (!huntable(p)) return;
            Location from = bone("hand_r");
            Location to = p.getLocation();
            BlockDisplay rock = CFx.block(from, Material.PACKED_ICE.createBlockData(), 1.1f, 1.1f, 1.1f, false);
            CFx.sound(from, Sound.ENTITY_SNOWBALL_THROW, 2f, 0.4f);
            int flight = 16;
            CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(mob.getUniqueId(), () -> rock.getLocation(), i -> {
                if (!rock.isValid()) return false;
                double t = Math.min(1, (double) (i + 1) / flight);
                Location l = from.clone().add(to.clone().subtract(from).toVector().multiply(t));
                l.add(0, Math.sin(Math.PI * t) * 4.5, 0);
                rock.teleport(l);
                CFx.morph(rock, new Transformation(new Vector3f(-0.55f, -0.55f, -0.55f), new AxisAngle4f(i * 0.6f, 1, 0.3f, 0),
                        new Vector3f(1.1f, 1.1f, 1.1f), new AxisAngle4f()), 1);
                if (i % 2 == 0) l.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 3, 0.2, 0.2, 0.2, 0.01);
                return i + 1 < flight || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(rock.getLocation(), mob.getUniqueId());
            }), () -> {
                Location l = rock.isValid() ? rock.getLocation() : to;
                CFx.kill(rock);
                CFx.blockDust(l, Material.PACKED_ICE.createBlockData(), 40, 1.0);
                CFx.p(l, Particle.SNOWFLAKE, 30, 1.2, 0.1);
                CFx.sound(l, Sound.BLOCK_GLASS_BREAK, 1.8f, 0.5f);
                for (Player t : players(64)) {
                    if (t.getLocation().distance(l) > 2.4) continue;
                    hit(t, 7);
                    CFx.effect(t, PotionEffectType.SLOWNESS, 60, 1);
                }
            });
        }
    }

    // ================================================================================================ Cragtalon Roc
    /**
     * When its dive lands it may (40 %, every 15 s at most) grab the player: it flies straight up for 2 s carrying them,
     * then lets go. Dealing 12 damage to it makes it drop you early. Stops climbing under a ceiling.
     */
    static final class Roc extends Brain {
        private long nextGrab = 100;
        private boolean carrying;

        Roc(CreatureModule m, Mob mob) {
            super(m, mob, "cragtalon_roc");
        }

        @Override
        void tick() {
            if (carrying) return;
            if (age % 200 == 0) CFx.sound(mob.getLocation(), Sound.ENTITY_PHANTOM_AMBIENT, 2.5f, 0.45f);
        }

        @Override
        void onDealt(EntityDamageByEntityEvent e, Player victim) {
            if (carrying || age < nextGrab || module.held(victim) || CFx.rnd().nextDouble() > 0.4) return;
            nextGrab = age + 300;
            carrying = true;
            mob.setAI(false);
            hold("grab", 44);
            CFx.sound(mob.getLocation(), Sound.ENTITY_PHANTOM_SWOOP, 2f, 0.5f);
            victim.sendActionBar(Component.text("The roc grabs you! Hit it before it climbs too high!", TextColor.color(0xFFB04A)));
            module.grab(victim, mob, () -> mob.getLocation().add(0, -2.2, 0), 44, 0, 20, 12, () -> {
                carrying = false;
                if (mob.isValid()) mob.setAI(true);
            });
            CFx.loop(1, 1, i -> {
                if (!valid() || !carrying) return false;
                Location l = mob.getLocation();
                if (!l.clone().add(0, 2.5, 0).getBlock().isPassable()) return false;
                Vector fwd = l.getDirection().setY(0);
                if (fwd.lengthSquared() > 1e-4) fwd.normalize().multiply(0.08);
                l.add(fwd).add(0, 0.24, 0);
                mob.teleport(l);
                if (i % 6 == 0) CFx.sound(l, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.8f, 1.5f);
                if (i % 3 == 0) CFx.p(l, Particle.CLOUD, 3, 0.6, 0.02);
                return i < 42;
            }, null);
        }

        @Override
        void cleanup() {
            if (mob.isValid()) mob.setAI(true);
        }
    }

    // ================================================================================================ Jadecoil Serpent
    /** Its bites may (30 %, every 12 s at most) turn into a coil: the player is held in place and squeezed for 3 s. */
    static final class Serpent extends Brain {
        private long nextCoil = 60;
        private boolean coiling;

        Serpent(CreatureModule m, Mob mob) {
            super(m, mob, "jadecoil_serpent");
        }

        @Override
        void tick() {
            if (coiling && age % 5 == 0) {
                Location l = mob.getLocation();
                l.getWorld().spawnParticle(Particle.DUST, l.add(0, 0.8, 0), 4, 0.6, 0.5, 0.6, 0, new Particle.DustOptions(Color.fromRGB(0x3FA35A), 1.2f));
            }
        }

        @Override
        void onDealt(EntityDamageByEntityEvent e, Player victim) {
            if (coiling || age < nextCoil || module.held(victim) || CFx.rnd().nextDouble() > 0.3) return;
            nextCoil = age + 240;
            coiling = true;
            Location spot = victim.getLocation();
            mob.setAI(false);
            Location wrap = spot.clone().add(spot.getDirection().setY(0).normalize().multiply(-0.6));
            wrap.setYaw(spot.getYaw());
            mob.teleport(wrap);
            hold("constrict", 60);
            CFx.sound(spot, Sound.ENTITY_SPIDER_AMBIENT, 1.5f, 0.5f);
            module.grab(victim, mob, () -> spot, 60, 2, 15, 14, () -> {
                coiling = false;
                if (mob.isValid()) mob.setAI(true);
            });
            CFx.effect(victim, PotionEffectType.SLOWNESS, 60, 3);
        }

        @Override
        void cleanup() {
            if (mob.isValid()) mob.setAI(true);
        }
    }

    // ================================================================================================ Bogjaw Crocodile
    /** Lies low in water; its bites may (35 %, every 10 s at most) become a death roll: held, spun and chewed for 2 s. */
    static final class Croc extends Brain {
        private long nextRoll = 60;
        private boolean rolling;

        Croc(CreatureModule m, Mob mob) {
            super(m, mob, "bogjaw_crocodile");
        }

        @Override
        void tick() {
            if (rolling || age % 20 != 0) return;
            if (mob.getTarget() == null && mob.isInWater()) {
                lurk();
                mob.setVelocity(mob.getVelocity().setY(Math.min(mob.getVelocity().getY(), -0.02)));
            }
        }

        private void lurk() {
            var r = rig();
            if (r != null && r.has("lurk") && !r.busy()) r.playFor("lurk", 30);
        }

        @Override
        void onDealt(EntityDamageByEntityEvent e, Player victim) {
            if (rolling || age < nextRoll || module.held(victim) || CFx.rnd().nextDouble() > 0.35) return;
            nextRoll = age + 200;
            rolling = true;
            hold("roll", 40);
            CFx.sound(mob.getLocation(), Sound.ENTITY_HOGLIN_ATTACK, 1.6f, 0.5f);
            CFx.effect(victim, PotionEffectType.NAUSEA, 100, 0);
            module.grab(victim, mob, () -> front(1.4, 0.2), 40, 2.5, 10, 12, () -> rolling = false);
            CFx.loop(0, 4, i -> {
                if (!valid() || !rolling) return false;
                if (mob.isInWater()) CFx.p(mob.getLocation(), Particle.SPLASH, 12, 0.6, 0.1);
                else CFx.blockDust(mob.getLocation(), CFx.groundData(mob.getLocation()), 10, 0.6);
                return i < 10;
            }, null);
        }
    }

    // ================================================================================================ Gravelmaw Behemoth
    /**
     * The rare mini-boss. Boss bar while fighting, a roar that throws everyone back when it first sees a player, and
     * below 75 % health a rockfall every 14-18 s: red rings under up to four players, then boulders crash down
     * 1.5 s later. Below 30 % it enrages: faster, red outline. Arrows and bolts deal 40 % less (thick plates).
     */
    static final class Behemoth extends Brain {
        private boolean roared, enraged;
        private long nextRockfall = 200, fighting = -10000;

        Behemoth(CreatureModule m, Mob mob) {
            super(m, mob, "gravelmaw_behemoth");
        }

        @Override
        String bar() {
            return age - fighting < 20 * 40 ? "Gravelmaw Behemoth" : null;
        }

        @Override
        void tick() {
            if (age % 10 != 0) return;
            if (!(mob.getTarget() instanceof Player p) || !huntable(p)) return;
            fighting = age;
            if (!roared && dist(p) < 20) {
                roared = true;
                roar();
                return;
            }
            double hf = CFx.healthFraction(mob);
            if (!enraged && hf < 0.3) {
                enraged = true;
                var speed = mob.getAttribute(Attribute.MOVEMENT_SPEED);
                if (speed != null) speed.setBaseValue(speed.getBaseValue() * 1.25);
                var r = rig();
                if (r != null) r.outline(0xFF4A2A);
                roar();
                return;
            }
            if (hf < 0.75 && age >= nextRockfall) {
                nextRockfall = age + (enraged ? 220 : 300) + CFx.rnd().nextInt(80);
                rockfall();
            }
        }

        private void roar() {
            clip("roar", 16, () -> {
                CFx.sound(mob.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 3f, 0.6f);
                CFx.p(mob.getLocation().add(0, 1.5, 0), Particle.EXPLOSION, 3, 1.5, 0);
                CFx.blockDust(mob.getLocation(), CFx.groundData(mob.getLocation()), 50, 2.5);
                for (Player t : players(8)) {
                    knock(t, 1.6, 0.6);
                    CFx.effect(t, PotionEffectType.SLOWNESS, 40, 1);
                }
            });
        }

        private void rockfall() {
            List<Location> spots = new ArrayList<>();
            for (Player p : players(26)) {
                if (spots.size() >= 4) break;
                spots.add(CFx.ground(p.getLocation()));
            }
            if (spots.isEmpty()) return;
            clip("rockfall", 14, null);
            CFx.sound(mob.getLocation(), Sound.ENTITY_RAVAGER_STUNNED, 2f, 0.5f);
            CFx.loop(0, 5, i -> {
                for (Location s : spots) {
                    CFx.dustRing(s, 2.2, Color.fromRGB(0xD9502A), 1.6f, 18);
                    if (i % 2 == 0) s.getWorld().spawnParticle(Particle.FALLING_DUST, s.clone().add(0, 10, 0), 6, 1.2, 0.3, 1.2, 0,
                            Material.RED_SAND.createBlockData());
                }
                if (i == 0) for (Location s : spots) CFx.sound(s, Sound.BLOCK_POINTED_DRIPSTONE_FALL, 1.5f, 0.5f);
                return i < 4;
            }, () -> {
                for (Location s : spots) drop(s);
            });
        }

        private void drop(Location s) {
            Location top = s.clone().add(0, 11, 0);
            BlockData data = (CFx.rnd().nextBoolean() ? Material.RED_TERRACOTTA : Material.GRANITE).createBlockData();
            BlockDisplay rock = CFx.block(top, data, 1.8f, 1.8f, 1.8f, false);
            CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(mob.getUniqueId(), () -> rock.getLocation(), i -> {
                if (!rock.isValid()) return false;
                rock.teleport(top.clone().add(0, -11.0 * Math.min(6, i + 1) / 6, 0));
                return i < 5 || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(rock.getLocation(), mob.getUniqueId());
            }), () -> {
                CFx.kill(rock);
                CFx.blockDust(s, data, 50, 1.4);
                CFx.p(s.clone().add(0, 0.5, 0), Particle.EXPLOSION, 2, 0.5, 0);
                CFx.sound(s, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.7f);
                CFx.sound(s, Sound.BLOCK_GRAVEL_BREAK, 2f, 0.5f);
                for (Player t : players(48)) {
                    if (t.getLocation().distance(s) > 2.4) continue;
                    hit(t, 10);
                    t.setVelocity(t.getVelocity().add(new Vector(0, 0.5, 0)));
                }
            });
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            fighting = age;
        }
    }
}
