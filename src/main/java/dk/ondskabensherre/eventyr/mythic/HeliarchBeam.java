package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Heliarch continuous beam (TASK70): hold left-click to pour sun-plasma from the lens. Mechanics are the TASK65 ones
 * (hold to sustain, 48-block hitscan, a hit every 4 ticks, 7 s of fire then a 7 s cooldown, same DPS band as the shots);
 * the look is new and built like the Hydra beams: ItemDisplays with emissive animated models from
 * tools/pack_addons/heliarch_beam.py (crossed soft glow planes, a white-hot core, two counter-twisting ribbons, a
 * camera-facing starburst at lens and impact, and a scorch decal). Eight displays per beam, all reused every tick.
 * The offline preview (tools/pack_addons/_heliarch_beam_sheet.py) mirrors pose() and fadePose(): keep them in step.
 * config mythics.heliarch_beam: false brings back the old Pulse/Overload shots.
 */
final class HeliarchBeam {
    private HeliarchBeam() {}

    static final int FIRE_TICKS = 140, VENT_TICKS = 140, INPUT_GRACE = 10, RAMP = 5, FADE = 7, SCORCH_LINGER = 18;
    static final double RANGE = 48;
    // Owner 2026-11-05: small concentrated beam, 7 s on then 7 s cooldown. Old shots = 76.67 DPS before power;
    // compensate the 140/280 duty so average DPS stays the same.
    static final double DAMAGE = (92.0 / 6) * (280.0 / 140);
    private static final float W_CORE = 0.2f, W_GLOW = 0.42f, W_SELF = 0.26f, W_GOLD = 0.3f, W_CYAN = 0.26f;
    private static final double RIBBON_GAP = 1.2, SELF_GAP = 0.8;
    private static final int CORE = 0, GLOW = 1, SELF = 2, GOLD_RIB = 3, CYAN_RIB = 4, IMPACT = 5, MUZZLE = 6, SCORCH = 7;
    private static final String[] MODELS = {"core", "glow", "glow", "ribbon_gold_m", "ribbon_cyan_m", "flare", "flare", "scorch"};
    private static final Map<String, ItemStack> STACKS = new HashMap<>();
    private static final Map<PState, Reactor> REACTORS = new WeakHashMap<>();

    /** Config switch: true = continuous beam (default), false = the old Pulse/Overload shots. */
    static boolean enabled() {
        return Eventyr.get().getConfig().getBoolean("mythics.heliarch_beam", true);
    }

    private static ItemStack stack(String part) {
        return STACKS.computeIfAbsent(part, k -> {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            meta.setItemModel(Keys.key("heliarch_beam_" + k));
            item.setItemMeta(meta);
            return item;
        }).clone();
    }

    private static final class Reactor {
        int heat;
        long refreshed, cooledAt, readyAt, nextHit;
        Cine.Cast cast;
        Channel channel;

        boolean firing() { return channel != null && channel.fade < 0; }

        void cool(long now) {
            if (firing()) return;
            heat = Math.max(0, heat - (int) Math.min(FIRE_TICKS, Math.max(0, now - cooledAt)) * (now < readyAt ? 4 : 1));
            if (now >= readyAt && readyAt > 0) { heat = 0; readyAt = 0; }
            cooledAt = now;
        }
    }

    static void attack(Player p, PState s) {
        long now = Bukkit.getCurrentTick();
        if (p.isHandRaised() || s.ulting(now) || MythicControl.disabled(p)) return;
        Reactor r = REACTORS.computeIfAbsent(s, ignored -> new Reactor());
        r.cool(now);
        if (now < r.readyAt) { hud(p, s, now); return; }
        r.refreshed = now;
        if (r.channel != null) {
            r.channel.revive();   // pressed again during the wind-down: the same beam re-ignites, no flicker
            return;
        }
        if (r.heat == 0 || r.cast == null) r.cast = new Cine.Cast(p, false);
        if (!r.cast.room(MODELS.length)) {
            r.cast = new Cine.Cast(p, false);
            if (!r.cast.room(MODELS.length)) return;
        }
        Channel channel = new Channel(p, s, r);
        r.channel = channel;
        try {
            channel.spawn();
            MFx.start(p, channel);
        } catch (RuntimeException e) { channel.end(); throw e; }
        MFx.sound(lens(p), Sound.BLOCK_BEACON_ACTIVATE, 0.5f, 2f);
        MFx.sound(lens(p), Sound.ENTITY_BLAZE_SHOOT, 0.35f, 1.6f);
    }

    /** Item switched away: drop the beam at once. */
    static void stop(PState s) {
        Reactor r = REACTORS.get(s);
        if (r != null && r.channel != null) r.channel.end();
    }

    static void clear() {
        for (Reactor r : REACTORS.values()) if (r.channel != null) r.channel.end();
        REACTORS.clear();
    }

    static void hud(Player p, PState s, long now) {
        Reactor r = REACTORS.get(s);
        if (r == null) return;
        if (p.isHandRaised() || s.ulting(now)) { if (r.channel != null) r.channel.release(); return; }
        r.cool(now);
        if (now % 4 != 0 || !r.firing() && r.heat == 0 && now >= r.readyAt) return;
        String text = now < r.readyAt
                ? String.format(java.util.Locale.ROOT, "LENS OVERHEAT | venting %.1fs", (r.readyAt - now) / 20.0)
                : "PLASMA | " + (r.heat * 100 / FIRE_TICKS) + "% HEAT | " + (r.firing() ? "release to cool" : "cooling");
        ActionBar.message(p, Component.text(text, TextColor.color(now < r.readyAt ? HeliarchFx.RED
                : r.heat >= FIRE_TICKS * 3 / 4 ? HeliarchFx.GOLD : HeliarchFx.CYAN)), 6);
    }

    private static float easeOut(float x) {
        x = Math.max(0, Math.min(1, x));
        return 1 - (1 - x) * (1 - x) * (1 - x);
    }

    private static final class Channel implements MFx.Effect {
        final Player p;
        final PState state;
        final Reactor reactor;
        final Cine.Cast cast;
        final ItemDisplay[] props = new ItemDisplay[MODELS.length];
        final String[] shown = new String[MODELS.length];
        boolean ended;
        int live, fade = -1;
        float heatFrac;
        Location lensAt, endAt;
        Vector smooth;          // smoothed beam end (visual only; damage uses the true aim)
        boolean contact;
        Vector normal;          // block face under the scorch, null = no surface

        Channel(Player p, PState state, Reactor reactor) {
            this.p = p; this.state = state; this.reactor = reactor; this.cast = reactor.cast;
        }

        void spawn() {
            Location at = MFx.flat0(lens(p));
            for (int i = 0; i < MODELS.length; i++) {
                final int idx = i;
                props[i] = MFx.own(p, MFx.spawn(at, ItemDisplay.class, d -> {
                    d.setItemStack(stack(MODELS[idx]));
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setBillboard(idx == IMPACT || idx == MUZZLE ? Display.Billboard.CENTER : Display.Billboard.FIXED);
                    d.setBrightness(new Display.Brightness(15, 15));
                    d.setViewRange(idx == SELF ? 0.5f : 2f);
                    d.setDisplayWidth(100); d.setDisplayHeight(100);
                    d.setShadowRadius(0); d.setShadowStrength(0);
                    d.setTeleportDuration(1); d.setInterpolationDuration(1);
                    d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0), new Quaternionf()));
                    // the shooter sees a thinner glow that starts further out; everybody else sees the full volume
                    if (idx == SELF) d.setVisibleByDefault(false);
                }));
                shown[i] = MODELS[i];
            }
            p.hideEntity(Eventyr.get(), props[GLOW]);
            p.showEntity(Eventyr.get(), props[SELF]);
        }

        void revive() {
            if (fade < 0 || ended) return;
            fade = -1;
            live = Math.min(live, 2);   // short re-ignition swell instead of a full start-up
            swap(SCORCH, "scorch");
        }

        void release() {
            if (fade >= 0 || ended) return;
            fade = 0;
            reactor.cooledAt = Bukkit.getCurrentTick();
            swap(SCORCH, "scorch_cool");
            if (lensAt != null) MFx.sound(lensAt, Sound.BLOCK_BEACON_DEACTIVATE, 0.45f, 1.7f);
        }

        private void swap(int i, String model) {
            if (props[i] != null && !model.equals(shown[i])) { props[i].setItemStack(stack(model)); shown[i] = model; }
        }

        @Override public boolean tick(int age) {
            long now = Bukkit.getCurrentTick();
            if (ended || cast.cancelled || !p.isOnline() || p.isDead()
                    || !MythicModule.HELIARCH.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))) return false;
            for (ItemDisplay d : props) if (d == null || !d.isValid()) return false;
            if (fade >= 0) return windDown();
            if (p.isHandRaised() || state.ulting(now) || MythicControl.disabled(p)
                    || now - Math.max(reactor.refreshed, state.swingTick) > INPUT_GRACE) { release(); return windDown(); }
            Location from = lens(p);
            if (!from.isChunkLoaded()) return false;
            Moves.Shot shot = Moves.hitscan(p, RANGE, 0.3);
            Location to = shot.end();
            if (to.getWorld() != from.getWorld() || !to.isChunkLoaded()) return false;
            Vector ray = to.toVector().subtract(from.toVector());
            if (ray.lengthSquared() < 1e-4) return true;
            // The lens sits off the eye ray: nearby cover must also stop this visible segment.
            var cover = from.getWorld().rayTraceBlocks(from, ray.clone().normalize(), ray.length(), FluidCollisionMode.NEVER, true);
            boolean occluded = cover != null && cover.getHitPosition().distanceSquared(to.toVector()) > 0.0025;
            if (occluded) to = cover.getHitPosition().toLocation(from.getWorld());
            contact = occluded || shot.entity() != null || p.getEyeLocation().distanceSquared(to) < RANGE * RANGE - 0.01;
            normal = null;
            if (shot.entity() == null) {
                RayTraceResult face = occluded ? cover : p.getWorld().rayTraceBlocks(p.getEyeLocation(),
                        p.getEyeLocation().getDirection(), RANGE, FluidCollisionMode.NEVER, true);
                BlockFace bf = face == null ? null : face.getHitBlockFace();
                if (bf != null) normal = bf.getDirection();
            }
            // Smoothed visual end: the beam sweeps after the aim with a little weight instead of snapping.
            Vector target = to.toVector();
            if (smooth == null || smooth.distanceSquared(target) > 36) smooth = target.clone();
            else smooth.add(target.clone().subtract(smooth).multiply(0.55));
            lensAt = from;
            endAt = smooth.toLocation(from.getWorld());
            heatFrac = reactor.heat / (float) FIRE_TICKS;
            pose(from, endAt);
            if (now >= reactor.nextHit) {
                reactor.nextHit = now + 4;
                if (!occluded && shot.entity() != null) cast.hit(shot.entity(), DAMAGE * Power.of(MythicModule.HELIARCH));
            }
            accents(from, endAt);
            if (age % 8 == 0) {
                MFx.sound(from, Sound.ENTITY_GUARDIAN_ATTACK, 0.3f, 0.65f + heatFrac * 1.15f);
                MFx.sound(from, Sound.BLOCK_BEACON_AMBIENT, 0.3f, 0.8f + heatFrac * 0.9f);
            }
            live++;
            reactor.heat++;
            reactor.cooledAt = now;
            hud(p, state, now);
            if (reactor.heat >= FIRE_TICKS) {
                reactor.readyAt = now + VENT_TICKS;
                ActionBar.message(p, Component.text("LENS OVERHEAT | cooldown " + (VENT_TICKS / 20) + "s", TextColor.color(HeliarchFx.RED)), 6);
                MFx.sound(from, Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 0.7f);
                MFx.fx(Particle.SMOKE, from, 8, 0.12, 0.04);
                MFx.fx(Particle.CLOUD, from, 3, 0.08, 0.02);
                release();
            }
            return true;
        }

        /** The beam detaches from the lens and runs into the target while it thins; the scorch cools after it. */
        private boolean windDown() {
            fade++;
            if (lensAt == null || endAt == null) return false;
            if (fade <= FADE) {
                float f = fade / (float) FADE;
                draw(lensAt, endAt, Math.min(1f, f * f * 0.95f), 1f,
                        (float) Math.pow(Math.max(0, 1 - f), 0.8) * (1 + 0.25f * (float) Math.sin(Math.PI * f)),
                        (contact ? 1.8f : 0.7f) * (1 + 0.8f * (float) Math.sin(Math.PI * f)) * Math.max(0, 1 - f),
                        f > 0.3f ? 0 : 0.4f * (1 - f / 0.3f));
                if (fade == 2 && contact) MFx.fx(Particle.END_ROD, endAt, 6, 0.1, 0.12);
            } else {
                draw(lensAt, endAt, 1f, 1f, 0, 0, 0);
            }
            scorch(1 - Math.max(0, fade - FADE) / (float) SCORCH_LINGER);
            if (fade > FADE && fade % 4 == 0 && normal != null) MFx.fx(Particle.SMOKE, endAt, 1, 0.1, 0.01);
            return fade < FADE + (normal != null ? SCORCH_LINGER : 0);
        }

        private void pose(Location from, Location to) {
            float ext = easeOut(live / (float) RAMP);
            float pulse = 1 + (0.04f + 0.07f * heatFrac) * (float) Math.sin(live * 0.9);
            float wm = live < RAMP ? 0.45f + 0.55f * ext + 0.35f * (float) Math.sin(Math.PI * ext) : pulse;
            float impact = (contact ? 0.75f : 0.3f) * (1 + 0.12f * (float) Math.sin(live * 1.3) + 0.35f * heatFrac) * (live < RAMP ? ext : 1);
            float muzzle = 0.2f * (1 + 1.2f * Math.max(0, 1 - live / 3f)) * (1 + 0.08f * (float) Math.sin(live * 1.7));
            draw(from, to, 0, ext, wm * (1 + 0.08f * heatFrac), impact, muzzle);
            scorch(1);
        }

        /** Places every layer for a beam covering [tail, ext] of lens->end, widths times {@code wm}. */
        private void draw(Location from, Location to, float tail, float ext, float wm, float impact, float muzzle) {
            Vector ray = to.toVector().subtract(from.toVector());
            double full = ray.length();
            if (full < 0.01) return;
            Vector unit = ray.clone().multiply(1 / full);
            int age = live + Math.max(0, fade);
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1),
                    new Vector3f((float) unit.getX(), (float) unit.getY(), (float) unit.getZ()));
            double a = full * tail, b = full * ext;
            String size = full < 14 ? "s" : full < 30 ? "m" : "l";
            swap(GOLD_RIB, "ribbon_gold_" + size);
            swap(CYAN_RIB, "ribbon_cyan_" + size);
            segment(CORE, from, unit, q, a, b, W_CORE * wm, age * 0.06f);
            segment(GLOW, from, unit, q, a, b, W_GLOW * wm, -age * 0.11f);
            segment(SELF, from, unit, q, Math.max(a, SELF_GAP), b, W_SELF * wm, -age * 0.11f);
            segment(GOLD_RIB, from, unit, q, Math.max(a, RIBBON_GAP), b, W_GOLD * wm, age * 0.42f);
            segment(CYAN_RIB, from, unit, q, Math.max(a, RIBBON_GAP), b, W_CYAN * wm, -age * 0.36f + 0.8f);
            sprite(IMPACT, to.clone().subtract(unit.clone().multiply(0.15)), impact);
            sprite(MUZZLE, from.clone().add(unit.clone().multiply(0.12)), muzzle);
        }

        private void segment(int i, Location from, Vector unit, Quaternionf q, double a, double b, float width, float spin) {
            ItemDisplay d = props[i];
            double len = b - a;
            if (len < 0.05 || width < 0.01) { hide(d); return; }
            d.teleport(MFx.flat0(from.clone().add(unit.clone().multiply((a + b) / 2))));
            MFx.shape(d, new Vector3f(), new Quaternionf(q).rotateZ(spin), new Vector3f(width, width, (float) len), 1);
        }

        private void sprite(int i, Location at, float scale) {
            ItemDisplay d = props[i];
            if (scale < 0.01) { hide(d); return; }
            d.teleport(MFx.flat0(at));
            MFx.shape(d, new Vector3f(), new Quaternionf(), new Vector3f(scale), 1);
        }

        private void scorch(float k) {
            ItemDisplay d = props[SCORCH];
            if (normal == null || endAt == null || k <= 0.02 || !contact) { hide(d); return; }
            float grow = Math.min(1.6f, 0.55f + live * 0.03f) * k;
            d.teleport(MFx.flat0(endAt.clone().add(normal.clone().multiply(0.03))));
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1),
                    new Vector3f((float) normal.getX(), (float) normal.getY(), (float) normal.getZ()));
            MFx.shape(d, new Vector3f(), q, new Vector3f(grow, grow, 1), 1);
        }

        private static void hide(ItemDisplay d) {
            MFx.shape(d, new Vector3f(), new Quaternionf(), new Vector3f(0), 0);
        }

        /** Heat-shimmer motes along the beam (never within 2 blocks of the shooter's eye) and contact sparks. */
        private void accents(Location from, Location to) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            Vector ray = to.toVector().subtract(from.toVector());
            double len = ray.length();
            if (len < 0.5) return;
            Vector unit = ray.clone().multiply(1 / len);
            Vector right = unit.clone().crossProduct(new Vector(0, 1, 0));
            if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
            right.normalize();
            Vector up = right.clone().crossProduct(unit).normalize();
            float ext = easeOut(live / (float) RAMP);
            double start = Math.min(len * ext, 2.0);
            for (int k = 0; k < 3; k++) {
                double t = start + rnd.nextDouble() * Math.max(0, len * ext - start);
                double ang = rnd.nextDouble() * Math.PI * 2, r = 0.25 + rnd.nextDouble() * 0.3;
                Location at = from.clone().add(unit.clone().multiply(t))
                        .add(right.clone().multiply(Math.cos(ang) * r)).add(up.clone().multiply(Math.sin(ang) * r));
                MFx.dust(at, k % 2 == 0 ? 0xFFF6E0 : HeliarchFx.GOLD, 0.45f, 1, 0);
            }
            if (live % 3 == 0 && len > 3) {   // a sun-mote drifting off the beam
                double t = 2 + rnd.nextDouble() * (len * ext - 2);
                if (t > 2) {
                    Location at = from.clone().add(unit.clone().multiply(t));
                    double ang = rnd.nextDouble() * Math.PI * 2;
                    Vector drift = right.clone().multiply(Math.cos(ang)).add(up.clone().multiply(Math.sin(ang)));
                    at.getWorld().spawnParticle(Particle.END_ROD, at, 0, drift.getX(), drift.getY() + 0.3, drift.getZ(), 0.04);
                }
            }
            if (!contact || live < 2) return;
            MFx.fx(Particle.ELECTRIC_SPARK, to, 3, 0.18, 0.12);
            if (live % 2 == 0) MFx.fx(Particle.SMALL_FLAME, to, 1, 0.12, 0.02);
            if (live % 3 == 0 && normal != null) MFx.fx(Particle.SMOKE, to, 1, 0.12, 0.015);
            if (live % 10 == 0 && normal != null) MFx.fx(Particle.LAVA, to, 1, 0.05, 0);
        }

        @Override public void end() {
            if (ended) return;
            ended = true;
            for (ItemDisplay d : props) { if (d != null) MFx.remove(d); cast.releaseDisplay(); }
            if (reactor.channel == this) reactor.channel = null;
            reactor.cooledAt = Bukkit.getCurrentTick();
        }
    }

    private static Location lens(Player p) {
        return MFx.hand(p).add(0, 0.35, 0).add(p.getEyeLocation().getDirection().multiply(0.6));
    }
}
