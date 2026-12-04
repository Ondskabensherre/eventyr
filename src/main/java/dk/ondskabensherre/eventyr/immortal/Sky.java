package dk.ondskabensherre.eventyr.immortal;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Axiom v2 "Starfall" visuals: emissive animated models from tools/pack_addons/axiom_v2.py on ItemDisplays (beams,
 * falling stars with comet tails, starbursts, shockwave rings, a targeting sigil, a glassed scorch and the crescent
 * slash). Every prop is a temporary {@link Fx} entity (removed on disable, never saved) and every timeline runs on the
 * Axiom's one tick task. Tinted parts take a prism colour through DYED_COLOR, so one texture serves all seven.
 * Optional cosmetics ask {@link Fx#room} first, so a crowded moment drops a star instead of adding lag.
 */
final class Sky {
    private Sky() {}

    static final String PREFIX = "axiom_v2_";
    private static final Map<String, ItemStack> STACKS = new HashMap<>();

    static ItemStack stack(String part, int tint) {
        return STACKS.computeIfAbsent(part + "#" + tint, k -> {
            ItemStack s = Prism.model(PREFIX + part, Material.PAPER);
            if (tint >= 0) s.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(tint)));
            return s;
        }).clone();
    }

    /** A prop at scale 0: full bright, no shadow, never culled early (long beams), smooth 1-tick teleports. */
    static ItemDisplay prop(Location at, String part, int tint, boolean facing, float view) {
        return Fx.spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(stack(part, tint));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBillboard(facing ? Display.Billboard.CENTER : Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(view);
            d.setDisplayWidth(200);
            d.setDisplayHeight(200);
            d.setShadowRadius(0);
            d.setShadowStrength(0);
            d.setTeleportDuration(1);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0), new Quaternionf()));
        });
    }

    static Quaternionf along(Vector dir) {
        Vector n = dir.clone().normalize();
        return new Quaternionf().rotationTo(new Vector3f(0, 0, 1), new Vector3f((float) n.getX(), (float) n.getY(), (float) n.getZ()));
    }

    /** The rotation whose +Z is {@code forward} and +Y is {@code up} (both world vectors, need not be exact). */
    static Quaternionf basis(Vector forward, Vector up) {
        Vector3f z = new Vector3f((float) forward.getX(), (float) forward.getY(), (float) forward.getZ()).normalize();
        Vector3f y0 = new Vector3f((float) up.getX(), (float) up.getY(), (float) up.getZ());
        Vector3f x = new Vector3f(y0).cross(z).normalize();
        Vector3f y = new Vector3f(z).cross(x).normalize();
        return new Matrix3f(x, y, z).getNormalizedRotation(new Quaternionf());
    }

    static void scale(Display d, float s, int ticks) {
        Fx.shape(d, new Vector3f(), new Quaternionf(), new Vector3f(s, s, s), ticks);
    }

    /** Places a beam-shaped prop (model along +Z) on segment a..b, {@code width} thick, rolled by {@code spin}. */
    static void segment(Display d, Location a, Location b, float width, float spin, int ticks) {
        if (d == null || !d.isValid()) return;
        Vector v = b.toVector().subtract(a.toVector());
        double len = v.length();
        if (len < 0.02 || width < 0.005) {
            Fx.shape(d, new Vector3f(), new Quaternionf(), new Vector3f(0), ticks);
            return;
        }
        d.teleport(Fx.flat0(a.clone().add(v.clone().multiply(0.5))));
        Fx.shape(d, new Vector3f(), along(v).rotateZ(spin), new Vector3f(width, width, (float) len), ticks);
    }

    /** A horizontal decal (ring, reticle, scorch) of diameter {@code size}, turned {@code yaw} about the vertical. */
    static void decal(Display d, float size, float yaw, int ticks) {
        Fx.shape(d, new Vector3f(), new Quaternionf().rotateY(yaw), new Vector3f(size, 1, size), ticks);
    }

    // ------------------------------------------------------------------ one-shot pieces

    /** A beam that snaps out a..b, holds {@code life} ticks with a slow roll and thins away. */
    static void flashBeam(Location a, Location b, String part, int tint, float width, int life) {
        ItemDisplay d = prop(a, part, tint, false, 4f);
        segment(d, a, b, width * 0.25f, 0, 0);
        Fx.start(age -> {
            if (!d.isValid()) return false;
            if (age == 1) segment(d, a, b, width * 1.25f, 0.4f, 2);
            else if (age == 3) segment(d, a, b, width, 0.8f, Math.max(1, life - 3));
            else if (age == life) segment(d, a, b, 0.01f, 1.2f, 4);
            else if (age >= life + 4) {
                Fx.remove(d);
                return false;
            }
            return true;
        });
    }

    /** A camera-facing starburst: pops to {@code peak} in 2 ticks, settles, shrinks out after {@code life}. */
    static void flare(Location at, int tint, float peak, int life) {
        if (!Fx.room(1)) return;
        ItemDisplay d = prop(at, tint < 0 ? "flare" : "flare_t", tint, true, 4f);
        Fx.start(age -> {
            if (!d.isValid()) return false;
            if (age == 1) scale(d, peak, 2);
            else if (age == 3) scale(d, peak * 0.65f, Math.max(1, life - 3));
            else if (age == life) scale(d, 0, 3);
            else if (age >= life + 3) {
                Fx.remove(d);
                return false;
            }
            return true;
        });
    }

    /** A shockwave ring on the ground that runs out from {@code from} to {@code to} blocks across over {@code life}. */
    static void ring(Location at, float from, float to, int life) {
        if (!Fx.room(1)) return;
        float yaw = (float) (ThreadLocalRandom.current().nextDouble() * Math.PI * 2);
        ItemDisplay d = prop(at.clone().add(0, 0.12, 0), "ring", -1, false, 5f);
        decal(d, from, yaw, 0);
        Fx.start(age -> {
            if (!d.isValid()) return false;
            if (age == 1) decal(d, to, yaw + 0.6f, life);
            else if (age >= life + 1) {
                Fx.remove(d);
                return false;
            }
            return true;
        });
    }

    /** A glassed, prism-cracked scorch on the ground that grows in, stays {@code life} ticks and shrinks away. */
    static void scorch(Location at, float size, int life) {
        if (!Fx.room(1)) return;
        float yaw = (float) (ThreadLocalRandom.current().nextDouble() * Math.PI * 2);
        ItemDisplay d = prop(at.clone().add(0, 0.06, 0), "scorch", -1, false, 4f);
        Fx.start(age -> {
            if (!d.isValid()) return false;
            if (age == 1) decal(d, size, yaw, 4);
            else if (age == life) decal(d, 0.01f, yaw, 10);
            else if (age >= life + 10) {
                Fx.remove(d);
                return false;
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ falling star

    /** Where stars come from: high above {@code to}, set back along a fixed slant so a shower streaks in parallel. */
    static Location skyPoint(Location to, Vector slant, double height) {
        Location from = to.clone().add(slant.clone().multiply(-height * 0.55)).add(0, height, 0);
        double max = to.getWorld().getMaxHeight() + 60;
        if (from.getY() > max) from.setY(max);
        return from;
    }

    /**
     * A falling star: a white head with a comet tail streaks from {@code from} into {@code target} (re-read every tick,
     * so it follows a moving foe) over {@code flight} ticks, accelerating. On arrival {@code impact} runs with the hit
     * point and the head bursts. Returns false (and does nothing) when the display budget is full.
     */
    static boolean star(Location from, Supplier<Location> target, int flight, float size, int tint, Consumer<Location> impact) {
        if (!Fx.room(2)) return false;
        Location first = target.get();
        if (first == null || first.getWorld() != from.getWorld()) return false;
        World w = from.getWorld();
        ItemDisplay head = prop(from, "star", -1, true, 6f);
        ItemDisplay tail = prop(from, "trail", -1, false, 6f);
        Location[] to = {first.clone()};
        float tailLen = (float) Math.min(16, Math.max(4, from.distance(first) * 0.45));
        Fx.sound(from, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.6f, 1.9f);
        Fx.start(new Fx.Effect() {
            Location at = from.clone();

            @Override
            public boolean tick(int age) {
                if (!head.isValid() || !tail.isValid()) return false;
                Location t = target.get();
                if (t != null && t.getWorld() == w) to[0] = t;
                if (age < flight) {
                    double f = (age + 1) / (double) flight;
                    double e = Math.pow(f, 1.5);
                    Vector path = to[0].toVector().subtract(from.toVector());
                    Location next = from.clone().add(path.clone().multiply(e));
                    Vector dir = next.toVector().subtract(at.toVector());
                    if (dir.lengthSquared() < 1e-6) dir = path.clone();
                    at = next;
                    head.teleport(Fx.flat0(at));
                    tail.teleport(Fx.flat0(at));
                    if (age == 0) scale(head, size, 2);
                    Quaternionf q = along(dir);
                    float len = Math.min(tailLen, (float) from.distance(at) + 0.5f);
                    Vector3f back = q.transform(new Vector3f(0, 0, -len / 2));
                    Fx.shape(tail, back, q, new Vector3f(size * 0.55f, size * 0.55f, len), 1);
                    if (age % 2 == 0) Fx.fx(Particle.END_ROD, at, 1, 0.15, 0.02);
                    Fx.dust(at.clone().subtract(dir.clone().normalize().multiply(len * 0.5)), Fx.prism(age), 1.3f, 1, 0.25);
                    return true;
                }
                Location hit = to[0].clone();
                head.teleport(Fx.flat0(hit));
                Fx.shape(tail, new Vector3f(), new Quaternionf(), new Vector3f(0), 2);
                scale(head, size * 2.2f, 2);
                Fx.later(3, () -> Fx.remove(head));
                Fx.later(3, () -> Fx.remove(tail));
                impact.accept(hit);
                return false;
            }
        });
        if (tint >= 0) Fx.dust(from, tint, 2f, 2, 0.3);
        return true;
    }

    /** The standard landing of a star: burst, ring, glass sparks and a deep crack. Pure looks. */
    static void starLanding(Location at, float scale, boolean loud) {
        flare(at.clone().add(0, 0.4, 0), -1, 2.6f * scale, 5);
        Location g = Fx.ground(at.clone().add(0, 0.5, 0), 3);
        ring(g, 0.4f * scale, 5.5f * scale, 7);
        Fx.fx(Particle.END_ROD, at, (int) (6 * scale), 0.25, 0.18);
        Fx.fx(Particle.FIREWORK, at, (int) (4 * scale), 0.2, 0.12);
        if (loud) {
            Fx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.4f, 0.7f);
            Fx.sound(at, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.2f, 0.8f);
        } else {
            Fx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.9f, 0.6f + (float) ThreadLocalRandom.current().nextDouble() * 0.5f);
        }
    }

    // ------------------------------------------------------------------ orbital beam

    /** Highest open point up to {@code height} above {@code ground}: a roof stops the beam at its underside. */
    static Location sky(Location ground, double height) {
        Location from = ground.clone().add(0, 1.2, 0);
        var hit = ground.getWorld().rayTraceBlocks(from, new Vector(0, 1, 0), height, FluidCollisionMode.NEVER, true);
        double top = hit == null ? height : Math.max(4, hit.getHitPosition().getY() - from.getY() - 0.3);
        top = Math.min(top, ground.getWorld().getMaxHeight() + 40 - ground.getY());
        return ground.clone().add(0, Math.max(4, top), 0);
    }

    /**
     * An orbital strike, five displays: a white-hot core, the dispersing prism glow, two counter-turning tinted
     * ribbons and a ground starburst. Charge = a pencil-thin targeting line from the sky that swells and hums; strike =
     * the beam slams to full width with an overshoot ({@code onStrike} runs then); hold = it burns and breathes; fade =
     * the top end falls into the ground and the beam thins out after it.
     */
    static final class Orbital implements Fx.Effect {
        final Location ground, top;
        final float width;
        final int charge, hold, fade;
        final Runnable onStrike;
        final int tintA, tintB;
        ItemDisplay core, glow, ribA, ribB, burst;
        private boolean ok = true;

        Orbital(Location ground, double height, float width, int charge, int hold, int fade, int tintA, int tintB, Runnable onStrike) {
            this.ground = ground.clone();
            this.top = sky(ground, height);
            this.width = width;
            this.charge = Math.max(1, charge);
            this.hold = hold;
            this.fade = fade;
            this.tintA = tintA;
            this.tintB = tintB;
            this.onStrike = onStrike;
        }

        Orbital start() {
            if (!Fx.room(5)) ok = false;
            String rib = top.getY() - ground.getY() < 14 ? "ribbon_s" : top.getY() - ground.getY() < 30 ? "ribbon_m" : "ribbon_l";
            if (ok) {
                core = prop(ground, "beam_core", -1, false, 8f);
                glow = prop(ground, "beam_prism", -1, false, 8f);
                ribA = prop(ground, rib, tintA, false, 8f);
                ribB = prop(ground, rib, tintB, false, 8f);
                burst = prop(ground.clone().add(0, 0.6, 0), "flare", -1, true, 8f);
            }
            Fx.start(this);
            return this;
        }

        private void draw(Location a, float w, int age, int ticks) {
            segment(core, a, ground, w * 0.32f, age * 0.05f, ticks);
            segment(glow, a, ground, w, -age * 0.09f, ticks);
            segment(ribA, a, ground, w * 0.86f, age * 0.38f, ticks);
            segment(ribB, a, ground, w * 0.72f, -age * 0.31f + 1.4f, ticks);
        }

        @Override
        public boolean tick(int age) {
            if (age < charge) {
                if (ok && age % 2 == 1) {
                    float f = age / (float) charge;
                    float thin = Math.max(0.08f, width * 0.03f) * (1 + f * 1.6f) * (1 + 0.15f * (float) Math.sin(age * 1.3));
                    segment(core, top, ground, thin * 0.5f, 0, 2);
                    segment(glow, top, ground, thin * 1.5f, age * 0.1f, 2);
                    scale(burst, width * 0.25f * f, 2);
                }
                if (age % 4 == 0) Fx.dust(ground.clone().add(0, 0.3, 0), Fx.prism(age / 4), 1.6f, 3, width * 0.2);
                if (age % 10 == 0) Fx.sound(ground, Sound.BLOCK_BEACON_AMBIENT, 2f, 0.6f + age / (float) charge * 1.2f);
                return true;
            }
            int t = age - charge;
            if (t == 0) {
                if (ok) {
                    draw(top, width * 1.35f, age, 2);
                    scale(burst, width * 2.4f, 2);
                }
                Fx.flash(ground.clone().add(0, 1, 0), 0xFFFFFF);
                Fx.sound(ground, Sound.ENTITY_WARDEN_SONIC_BOOM, 3f, 0.7f);
                Fx.sound(ground, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 3f, 0.6f);
                Fx.sound(ground, Sound.BLOCK_BEACON_POWER_SELECT, 3f, 1.4f);
                onStrike.run();
                return true;
            }
            if (t < hold) {
                if (ok && t % 2 == 0) {
                    float pulse = 1 + 0.07f * (float) Math.sin(t * 0.9);
                    draw(top, width * pulse, age, 2);
                    if (t == 2) scale(burst, width * 1.5f, 6);
                }
                if (t % 2 == 0) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    double a = r.nextDouble() * Math.PI * 2, rr = width * (0.4 + r.nextDouble() * 0.6);
                    Location l = ground.clone().add(Math.cos(a) * rr, 0.3, Math.sin(a) * rr);
                    ground.getWorld().spawnParticle(Particle.END_ROD, l, 0, -Math.cos(a) * 0.1, 0.6, -Math.sin(a) * 0.1, 0.5);
                    Fx.dust(l, Fx.prism(t), 2f, 2, 0.3);
                }
                if (t % 8 == 0) Fx.sound(ground, Sound.BLOCK_BEACON_AMBIENT, 2.5f, 1.6f);
                return true;
            }
            int u = t - hold;
            if (u <= fade) {
                if (ok) {
                    float f = u / (float) Math.max(1, fade);
                    Location a = top.clone().add(ground.toVector().subtract(top.toVector()).multiply(f * f));
                    draw(a, width * (1 - 0.7f * f), age, 1);
                    scale(burst, width * 1.5f * (1 - f), 1);
                }
                if (u == 0) Fx.sound(ground, Sound.BLOCK_BEACON_DEACTIVATE, 2.5f, 0.8f);
                return u < fade;
            }
            return false;
        }

        @Override
        public void end() {
            for (ItemDisplay d : new ItemDisplay[]{core, glow, ribA, ribB, burst}) if (d != null) Fx.remove(d);
        }
    }

    /** A standing column of light (core + prism glow), for the ASCENSION pillar: grow, then fade. */
    static final class Column {
        final ItemDisplay core, glow;
        final Location a, b;

        Column(Location a, Location b, float width) {
            this.a = a;
            this.b = b;
            core = prop(a, "beam_core", -1, false, 10f);
            glow = prop(a, "beam_prism", -1, false, 10f);
            segment(core, a, a.clone().add(0, 0.05, 0), 0.01f, 0, 0);
            segment(glow, a, a.clone().add(0, 0.05, 0), 0.01f, 0, 0);
            Fx.later(1, () -> {
                segment(core, a, b, width * 0.35f, 0.5f, 8);
                segment(glow, a, b, width, -0.5f, 8);
            });
        }

        void fade(int ticks) {
            segment(core, b.clone().subtract(0, 0.5, 0), b, 0.01f, 0, ticks);
            segment(glow, b.clone().subtract(0, 0.5, 0), b, 0.01f, 0, ticks);
            Fx.later(ticks + 1, this::remove);
        }

        void remove() {
            Fx.remove(core);
            Fx.remove(glow);
        }
    }
}
