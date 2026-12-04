package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chain of the Hellgate (rework 2026-11-05, "it ain't even a chain"): a chain-sickle that is a real chain. Every move
 * drives one physical chain ({@link HellChain}: link models, a sickle hook, sag and whip lag) that extends from the
 * hand, lashes, wraps around targets, drags them and reels back in, then hangs from the hand and swings for a few
 * seconds before it is put away.
 *
 * <ul>
 *   <li>Passive Hellbound: hits mark for 5 s; marked enemies take 30% more from the chain's moves.</li>
 *   <li>Left-click: Sickle Lash, Return Lash (sweeping chain arcs), then Hellwrap (the chain coils round the target,
 *   drags it in and bursts) or, with nothing to grab, Hellcrack (an overhead slam down a line).</li>
 *   <li>Right-click (sig:hellhook): Hellhook. Throw the chain: a small enemy is wrapped and dragged to you and the hook
 *   then bites a second enemy nearby; a boss or a large mob pulls you to it; a wall or the ground zips you there.</li>
 *   <li>Sneak + right-click: Brimstone Slam. The chain spins overhead in the leap; on landing six chains burst from a
 *   burning crack, whip outward and sink.</li>
 *   <li>F: Shackle. Chains rise from burning sigils and coil round up to five enemies, hold them, then yank them
 *   together.</li>
 *   <li>Sneak + F (full meter): Open the Hellgate ({@link HellgateGate}).</li>
 * </ul>
 * Bosses and world bosses are never dragged, pulled or frozen by this weapon; they take the damage only.
 */
final class Hellgate implements Moveset {
    static final String ID = "chain_of_the_hellgate";
    static final int RED = 0xFF3A1C, EMBER = 0xFFB347, CHAR = 0x1A1014;

    /** Hellbound marks: victim -> tick the mark ends. */
    private final Map<UUID, Long> marks = new HashMap<>();
    /** The chain each holder has out right now. */
    private final Map<UUID, Rig> rigs = new HashMap<>();

    static double pw() { return Power.of(ID); }
    @Override public boolean melee() { return true; }
    @Override public int color() { return RED; }
    @Override public String glyph() { return "⛓"; }

    double marked(LivingEntity v) {
        Long until = marks.get(v.getUniqueId());
        return until != null && until > Bukkit.getCurrentTick() ? 1.3 : 1.0;
    }

    void mark(LivingEntity v) {
        marks.put(v.getUniqueId(), (long) Bukkit.getCurrentTick() + 100);
    }

    /** Bosses, world bosses and anything big: the chain pulls the holder to them instead of the other way round. */
    static boolean anchor(LivingEntity v) {
        return Moves.isBoss(v) || v.getHeight() > 2.6 || v.getWidth() > 1.5;
    }

    // ================================================================== the chain in hand

    /** One step of a move's choreography: sets {@link Rig#tip} and {@link Rig#curve}; false when the move is done. */
    interface Motion {
        boolean step(Rig r, int age, Location hand);
    }

    /**
     * The holder's chain: one {@link HellChain} driven every tick by the current {@link Motion}; between moves the hook
     * hangs from the hand on a damped pendulum, and after 3.5 s without a move the chain is put away.
     */
    final class Rig implements MFx.Effect {
        final Player p;
        final HellChain chain;
        Motion motion;
        int motionAge, idle;
        Location tip;
        HellChain.Curve curve;
        private final Vector swing = new Vector();
        private boolean ended;

        Rig(Player p) {
            this.p = p;
            this.chain = HellChain.of(p, MFx.hand(p), 30, 0.55f, true);
            this.tip = rest(hand());
        }

        Location hand() { return MFx.hand(p); }

        /** Where the hook hangs at rest: just below the hand, a little forward. */
        Location rest(Location hand) {
            return hand.clone().add(0, -1.05, 0).add(MFx.flat(p.getLocation().getDirection()).multiply(0.25));
        }

        /** Priority of the running motion: a move only replaces a lower one (or one that is just reeling in). */
        int lock;

        /** True if a move of priority {@code lock} may take the chain now. */
        boolean free(int lock) {
            return motion == null || this.lock == 0 || lock > this.lock;
        }

        boolean play(Motion m, int lock) {
            if (!free(lock)) return false;
            motion = m;
            this.lock = lock;
            motionAge = 0;
            idle = 0;
            return true;
        }

        @Override public boolean tick(int age) {
            if (ended || !chain.alive() || !p.isOnline() || p.isDead()) return false;
            Location hand = hand();
            if (tip.getWorld() != hand.getWorld()) return false;
            if (motion != null && !motion.step(this, motionAge++, hand)) {
                motion = null;
                lock = 0;
                swing.zero();
            }
            if (motion == null) {
                // a damped pendulum: the hook lags behind the hand and settles under it
                Vector pull = rest(hand).toVector().subtract(tip.toVector());
                swing.multiply(0.7).add(pull.multiply(0.3));
                tip.add(swing);
                Vector out = tip.toVector().subtract(hand.toVector());
                if (out.lengthSquared() > 1.44) tip = hand.clone().add(out.normalize().multiply(1.2));
                curve = HellChain.span(hand, tip, 0.08, null);
                if (++idle > 70) return false;
            }
            if (curve != null) chain.pose(curve);
            return true;
        }

        @Override public void end() {
            ended = true;
            chain.remove();
            rigs.remove(p.getUniqueId(), this);
        }
    }

    /** The holder's chain, taken out if it is not already. */
    private Rig rig(Player p) {
        Rig r = rigs.get(p.getUniqueId());
        if (r != null && r.chain.alive() && !r.ended) return r;
        r = new Rig(p);
        rigs.put(p.getUniqueId(), r);
        MFx.start(p, r);
        return r;
    }

    private void putAway(Player p) {
        Rig r = rigs.remove(p.getUniqueId());
        if (r != null) { r.ended = true; r.chain.remove(); }
    }

    static Location lerp(Location a, Location b, double t) {
        return a.clone().add(b.toVector().subtract(a.toVector()).multiply(t));
    }

    static double easeOut(double u) {
        u = Math.max(0, Math.min(1, u));
        return 1 - Math.pow(1 - u, 3);
    }

    /** Reels the tip back to the hand at {@code speed} blocks a tick, slack and swinging. */
    private static Motion retract(double speed) {
        return (r, age, hand) -> {
            Vector back = hand.toVector().subtract(r.tip.toVector());
            double d = back.length();
            if (d < Math.max(1.1, speed)) { r.tip = r.rest(hand); r.curve = HellChain.span(hand, r.tip, 0.1, null); return false; }
            r.tip = r.tip.clone().add(back.multiply(speed / d)).add(0, -0.08, 0);
            r.curve = HellChain.span(hand, r.tip, Math.min(0.9, 0.15 + d * 0.06), null);
            if (age % 3 == 0) MFx.sound(r.tip, Sound.BLOCK_CHAIN_STEP, 0.5f, 1.4f);
            return true;
        };
    }

    /** Runs {@code first}, then reels the chain in. */
    private static Motion then(Motion first, double speed) {
        Motion back = retract(speed);
        boolean[] done = {false};
        int[] start = {0};
        return (r, age, hand) -> {
            if (!done[0]) {
                if (first.step(r, age, hand)) return true;
                done[0] = true;
                start[0] = age;
                r.lock = 0; // reeling in: any move may take the chain again
            }
            return back.step(r, age - start[0], hand);
        };
    }

    /** Embers along a burning chain: a few motes, never a particle line. */
    static void embers(HellChain.Curve c, int n) {
        for (int i = 0; i < n; i++) {
            Location l = c.at(0.25 + Math.random() * 0.75);
            if (i % 2 == 0) MFx.fx(Particle.SMALL_FLAME, l, 1, 0.05, 0.01);
            else MFx.dust(l, EMBER, 0.55f, 1, 0.05);
        }
    }

    // ================================================================== held, passive, HUD

    @Override public void held(Player p, PState s, long now) {
        if (rigs.containsKey(p.getUniqueId())) {
            Rig r = rigs.get(p.getUniqueId());
            if (now % 6 == 0 && r.tip != null) MFx.fx(Particle.SMALL_FLAME, r.tip, 1, 0.04, 0.005);
        } else {
            MythicVisuals.idle(p, now, MythicVisuals.Theme.HELL, s.meter >= MythicModule.rules().ultimate_meter.max);
        }
        if (now % 200 == 0) marks.values().removeIf(t -> t < now);
    }

    @Override public void unheld(Player p, PState s) {
        putAway(p);
    }

    @Override public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        if (!Targets.canHit(p, victim)) return;
        boolean fresh = marked(victim) == 1.0;
        mark(victim);
        if (!Moves.isBoss(victim)) victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 25, 0, false, false, true));
        if (fresh) {
            // a burning brand: a small ring of embers round the waist
            Location c = MFx.center(victim);
            double rad = Math.max(0.45, victim.getWidth() * 0.7);
            MFx.ring(c, rad, 8, l -> MFx.dust(l, RED, 0.6f, 1, 0));
            MFx.fx(Particle.FLAME, c, 3, 0.2, 0.01);
        }
    }

    @Override public String hud(Player p, PState s, long now) {
        if (s.ulting(now)) return "HELLGATE OPEN · " + (s.ultUntil - now + 19) / 20 + "s";
        long hook = (s.hookReady - now + 19) / 20;
        AbilityModule am = AbilityModule.get();
        long slam = am == null ? 0 : (am.cooldownLeft(p, "mythic:hellgate_slam") + 19) / 20;
        long shackle = am == null ? 0 : (am.cooldownLeft(p, "mythic:hellgate_shackle") + 19) / 20;
        return "Hook " + (hook > 0 ? hook + "s" : "✓") + " · Slam " + (slam > 0 ? slam + "s" : "✓")
                + " · Shackle " + (shackle > 0 ? shackle + "s" : "✓");
    }

    // ================================================================== combo

    @Override public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        if (hit != null) hit.setCancelled(true);
        Cine.Cast c = new Cine.Cast(p, false);
        Rig rig = rig(p);
        if (!rig.free(step < 3 ? 0 : 1)) { busySwing(p, c, step, direct); return; }
        if (step < 3) { lash(p, c, rig, step == 1 ? 75 : -75, step == 1 ? -80 : 80, direct); return; }
        LivingEntity target = direct != null && Targets.canHit(p, direct) ? direct : Targets.looking(p, 10);
        if (target == null) {
            List<LivingEntity> cone = Targets.cone(p, 9, 50);
            if (!cone.isEmpty()) target = cone.get(0);
        }
        if (target != null) hellwrap(p, c, rig, target);
        else hellcrack(p, c, rig);
    }

    /**
     * While the chain is busy (mid-Hellhook, mid-wrap, in the slam) a click is a short sickle cut at the hand instead:
     * the same damage as the step, a 4.5-block arc, no chain.
     */
    private void busySwing(Player p, Cine.Cast c, int step, LivingEntity direct) {
        List<LivingEntity> list = Moves.arc(p, 4.5, 110, direct);
        for (LivingEntity v : list) c.hit(v, pw() * (step == 3 ? 44 : 28) * marked(v));
        Moves.slash(p, 4.0, step == 1 ? 70 : -70, step == 1 ? -70 : 70, step == 3 ? 40 : 10, !list.isEmpty(), RED, Particle.SMALL_FLAME);
        Moves.swingSound(p, !list.isEmpty(), 0.8f);
    }

    /**
     * Sickle Lash / Return Lash: the chain flies out to 6 blocks and sweeps from {@code from} to {@code to} degrees
     * round the holder (0 = ahead, + = right); its belly trails behind the sickle like a whip. 28 power, 120 degrees.
     */
    private void lash(Player p, Cine.Cast c, Rig rig, double from, double to, LivingEntity direct) {
        double reach = 6.0;
        double sign = Math.signum(to - from);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_HIT, 0.9f, 0.7f);
        MFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.7f, 0.75f);
        Location[] last = {null};
        rig.play(then((r, age, hand) -> {
            if (age >= 5) return false;
            Location base = p.getLocation().add(0, 1.05, 0);
            Vector f = MFx.flat(base.getDirection());
            Vector right = MFx.right(base);
            double x = age / 4.0;
            double u = x * x * (3 - 2 * x);
            double ang = Math.toRadians(from + (to - from) * u);
            double ext = reach * Math.min(1, (age + 1) / 2.0);
            Vector out = f.clone().multiply(Math.cos(ang)).add(right.clone().multiply(Math.sin(ang)));
            Vector tangent = f.clone().multiply(-Math.sin(ang)).add(right.clone().multiply(Math.cos(ang))).multiply(sign);
            r.tip = base.clone().add(out.multiply(ext)).add(0, 0.35 - age * 0.12, 0);
            r.curve = HellChain.span(hand, r.tip, 0.05, tangent.multiply(-ext * 0.3));
            r.chain.twist = age * 0.4;
            MFx.dust(r.tip, EMBER, 1.0f, 1, 0);
            MFx.fx(Particle.FLAME, r.tip, 1, 0.05, 0.01);
            if (last[0] != null) MFx.line(last[0], r.tip, 0.6, l -> MFx.dust(l, RED, 0.7f, 1, 0));
            last[0] = r.tip.clone();
            if (age == 2) {
                List<LivingEntity> list = Moves.arc(p, reach + 0.5, 120, direct);
                for (LivingEntity v : list) {
                    c.hit(v, pw() * 28 * marked(v));
                    Cine.knock(v, p.getLocation(), 0.25, 0.1);
                    MFx.flash(MFx.center(v), RED);
                    MFx.fx(Particle.FLAME, MFx.center(v), 3, 0.2, 0.02);
                }
                Moves.swingSound(p, !list.isEmpty(), 0.75f);
                if (!list.isEmpty()) MFx.sound(MFx.center(list.get(0)), Sound.BLOCK_CHAIN_BREAK, 0.8f, 1.2f);
            }
            return true;
        }, 2.2), 0);
    }

    /**
     * Hellwrap: the chain shoots to the target, coils round it twice and drags it to you (bosses and big mobs stay
     * put), then the coil bursts into fire: 30 on the bite, 26 on the burst, 18 to others within 2.5 blocks.
     */
    private void hellwrap(Player p, Cine.Cast c, Rig rig, LivingEntity v) {
        boolean stay = anchor(v);
        MFx.sound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_THROW, 1f, 0.5f);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1f, 0.6f);
        Location[] start = {null};
        rig.play(then((r, age, hand) -> {
            if (!v.isValid() || v.isDead() || v.getWorld() != p.getWorld()) return false;
            if (start[0] == null) start[0] = r.tip.clone();
            Location body = v.getLocation();
            double rad = Math.max(0.45, v.getWidth() * 0.75);
            if (age < 3) {
                r.tip = lerp(start[0], MFx.center(v), easeOut((age + 1) / 3.0));
                r.curve = HellChain.span(hand, r.tip, 0.3, null);
                MFx.fx(Particle.FLAME, r.tip, 1, 0.05, 0.01);
                return true;
            }
            if (age == 3) {
                c.hit(v, pw() * 30 * marked(v));
                mark(v);
                MFx.flash(MFx.center(v), RED);
                MFx.sound(body, Sound.BLOCK_CHAIN_BREAK, 1.1f, 0.8f);
                MFx.sound(body, Sound.ITEM_TRIDENT_HIT, 0.8f, 0.6f);
            }
            double coil = Math.min(0.45, (age - 2) * 0.12);
            r.curve = HellChain.wrap(hand, body, v.getHeight(), rad, coil, 2.0, age * 0.35, 0.05);
            r.tip = r.curve.at(1);
            r.chain.twist = age * 0.3;
            if (!stay && age >= 5 && age <= 10) {
                Vector to = p.getLocation().toVector().subtract(body.toVector());
                if (to.lengthSquared() > 6.25) v.setVelocity(to.normalize().multiply(0.85).setY(0.18));
                else v.setVelocity(new Vector(0, 0.05, 0));
            }
            if (age % 2 == 0) embers(r.curve, 2);
            if (age < 11) return true;
            // the coil bursts
            Location at = MFx.center(v);
            c.hit(v, pw() * 26 * marked(v));
            v.setFireTicks(Math.max(v.getFireTicks(), 60));
            for (LivingEntity o : Targets.near(p, at, 2.5)) if (o != v) { c.hit(o, pw() * 18 * marked(o)); Cine.knock(o, at, 0.5, 0.25); }
            Cine.impact(c, at, 2.5, RED, Particle.FLAME, null, 0, Sound.ITEM_FIRECHARGE_USE, 0.8f,
                    Sound.BLOCK_CHAIN_BREAK, 0.6f, Sound.ENTITY_BLAZE_HURT, 0.7f);
            MFx.fx(Particle.LAVA, at, 4, 0.3, 0.1);
            return false;
        }, 2.6), 1);
    }

    /** Hellcrack (nothing to grab): an overhead slam down a 7.5-block line, 44 power, a burning seam where it lands. */
    private void hellcrack(Player p, Cine.Cast c, Rig rig) {
        Location base = p.getLocation().add(0, 1.05, 0);
        Vector f = MFx.flat(base.getDirection());
        Location from = base.clone().add(0, 2.8, 0).subtract(f.clone().multiply(0.8));
        Location ground = Cine.groundUnder(base.clone().add(f.clone().multiply(7))).add(0, 0.1, 0);
        Location top = base.clone().add(f.clone().multiply(3.5)).add(0, 4.2, 0);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_HIT, 1f, 0.5f);
        rig.play(then((r, age, hand) -> {
            if (age >= 6) return false;
            double u = easeOut((age + 1) / 4.0);
            // a quadratic arc over the head down into the ground
            Location a = lerp(from, top, u), b = lerp(top, ground, u);
            r.tip = lerp(a, b, u);
            r.curve = HellChain.span(hand, r.tip, 0.1, new Vector(0, 0.8 * (1 - u), 0));
            MFx.fx(Particle.FLAME, r.tip, 1, 0.05, 0.01);
            if (age == 3) {
                for (LivingEntity v : Targets.line(p, 7.5, 1.6)) {
                    c.hit(v, pw() * 44 * marked(v));
                    v.setFireTicks(Math.max(v.getFireTicks(), 40));
                    Cine.knock(v, p.getLocation(), 0.3, 0.45);
                }
                MFx.line(p.getLocation().add(f.clone().multiply(1.5)), ground, 0.5, l -> {
                    Location g = Cine.groundUnder(l).add(0, 0.12, 0);
                    MFx.dust(g, CHAR, 1.0f, 1, 0);
                    MFx.dust(g.add(0, 0.05, 0), RED, 0.7f, 1, 0);
                });
                Cine.impact(c, ground, 2.2, RED, Particle.FLAME, Material.MAGMA_BLOCK, 2, Sound.ENTITY_GENERIC_EXPLODE, 1.4f,
                        Sound.BLOCK_CHAIN_BREAK, 0.6f, Sound.ITEM_FIRECHARGE_USE, 0.8f);
            }
            return true;
        }, 2.4), 1);
    }

    // ================================================================== right-click: Hellhook

    /** Throw the chain (sig:hellhook). False while the hook is still recovering or the chain is in a slam. */
    boolean hellhook(Player p, PState s) {
        long now = Bukkit.getCurrentTick();
        if (now < s.hookReady) return false;
        Rig rig = rig(p);
        if (!rig.free(2)) return false;
        s.hookReady = now + 36;
        Cine.Cast c = new Cine.Cast(p, false);
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        MFx.sound(eye, Sound.BLOCK_CHAIN_PLACE, 1.2f, 0.6f);
        MFx.sound(eye, Sound.ENTITY_FISHING_BOBBER_THROW, 1f, 0.5f);
        rig.play(new Hook(p, s, c, eye, dir), 2);
        return true;
    }

    /** The Hellhook's whole flight: fly, then drag, zip, go slack or lash a second target, then reel in. */
    private final class Hook implements Motion {
        static final double RANGE = 18, SPEED = 2.6;
        final Player p;
        final PState s;
        final Cine.Cast c;
        final Location eye;
        final Vector dir;
        double dist;
        int phase, phaseAge;
        LivingEntity target, second;
        Location goal;
        final Motion back = retract(3.2);

        Hook(Player p, PState s, Cine.Cast c, Location eye, Vector dir) {
            this.p = p; this.s = s; this.c = c; this.eye = eye.clone(); this.dir = dir.clone();
        }

        private void go(int next) { phase = next; phaseAge = 0; }

        @Override public boolean step(Rig r, int age, Location hand) {
            int a = phaseAge++;
            switch (phase) {
                case 0 -> fly(r, hand);
                case 1 -> drag(r, hand, a);
                case 2 -> zip(r, hand, a);
                case 3 -> slack(r, hand, a);
                case 4 -> lashSecond(r, hand, a);
                default -> { r.lock = 0; return back.step(r, a, hand); }
            }
            return true;
        }

        private void fly(Rig r, Location hand) {
            Location from = eye.clone().add(dir.clone().multiply(dist));
            double stepLen = Math.min(SPEED, RANGE - dist);
            RayTraceResult hit = p.getWorld().rayTrace(from, dir, stepLen, FluidCollisionMode.NEVER, true, 0.55,
                    e -> e instanceof LivingEntity && e != p && Targets.canHit(p, e));
            dist += stepLen;
            r.tip = eye.clone().add(dir.clone().multiply(dist));
            double wob = Math.sin(dist * 1.3) * 0.25;
            r.curve = HellChain.span(hand, r.tip, 0.12 + dist * 0.01, MFx.right(p.getLocation()).multiply(wob));
            r.chain.twist = dist * 0.5;
            MFx.fx(Particle.FLAME, r.tip, 1, 0.04, 0.01);
            MFx.dust(r.tip, EMBER, 0.9f, 1, 0);
            if (hit != null && hit.getHitEntity() instanceof LivingEntity v) {
                r.tip = MFx.center(v);
                bite(v);
                if (anchor(v)) { target = v; go(2); }
                else { target = v; go(1); }
                return;
            }
            if (hit != null && hit.getHitBlock() != null) {
                goal = hit.getHitPosition().toLocation(p.getWorld()).subtract(dir.clone().multiply(0.3));
                r.tip = goal.clone();
                MFx.sound(goal, Sound.BLOCK_ANVIL_LAND, 0.5f, 1.6f);
                MFx.sound(goal, Sound.BLOCK_CHAIN_BREAK, 1f, 0.9f);
                MFx.fx(Particle.LAVA, goal, 3, 0.1, 0.1);
                MFx.flash(goal, EMBER);
                go(2);
                return;
            }
            if (dist >= RANGE - 1e-6) go(3);
        }

        private void bite(LivingEntity v) {
            c.hit(v, pw() * 22 * marked(v));
            mark(v);
            MFx.flash(MFx.center(v), RED);
            MFx.fx(Particle.FLAME, MFx.center(v), 6, 0.25, 0.04);
            MFx.sound(v.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1.2f, 1.1f);
            MFx.sound(v.getLocation(), Sound.ITEM_TRIDENT_HIT, 0.9f, 0.6f);
        }

        /** A small enemy: wrapped and hauled to the holder. */
        private void drag(Rig r, Location hand, int a) {
            if (!target.isValid() || target.isDead() || target.getWorld() != p.getWorld()) { go(5); return; }
            Location body = target.getLocation();
            r.curve = HellChain.wrap(hand, body, target.getHeight(), Math.max(0.45, target.getWidth() * 0.75),
                    Math.min(0.35, a * 0.08), 1.5, a * 0.4, 0.04);
            r.tip = r.curve.at(1);
            Vector to = p.getLocation().toVector().subtract(body.toVector());
            if (a > 14 || to.lengthSquared() < 5) {
                target.setVelocity(target.getVelocity().multiply(0.2));
                MFx.sound(body, Sound.BLOCK_CHAIN_FALL, 1f, 0.8f);
                findSecond();
                go(second != null ? 4 : 5);
                return;
            }
            target.setVelocity(to.normalize().multiply(Math.min(1.35, 0.7 + a * 0.12)).setY(0.2));
            if (a % 2 == 0) embers(r.curve, 2);
        }

        private void findSecond() {
            for (LivingEntity o : Targets.near(p, p.getLocation(), 7)) {
                if (o != target && o.isValid() && !o.isDead()) { second = o; return; }
            }
        }

        /** The hook leaves the first catch and bites a second enemy within 7 blocks: 14 power, a short tug. */
        private void lashSecond(Rig r, Location hand, int a) {
            if (!second.isValid() || second.isDead() || second.getWorld() != p.getWorld()) { go(5); return; }
            if (a == 0) goal = r.tip.clone();
            double u = easeOut((a + 1) / 3.0);
            r.tip = lerp(goal, MFx.center(second), u);
            r.curve = HellChain.span(hand, r.tip, 0.4 * (1 - u) + 0.08, new Vector(0, 0.6 * (1 - u), 0));
            if (a == 2) {
                c.hit(second, pw() * 14 * marked(second));
                mark(second);
                MFx.flash(MFx.center(second), RED);
                MFx.sound(second.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1f, 1.4f);
                if (!anchor(second)) Cine.pull(second, p.getLocation(), 0.55);
                go(5);
            }
        }

        /** A wall, the ground, a boss or a big mob: the holder is hauled along the chain to it. */
        private void zip(Rig r, Location hand, int a) {
            if (target != null) {
                if (!target.isValid() || target.isDead() || target.getWorld() != p.getWorld()) { go(5); return; }
                Vector away = p.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
                if (away.lengthSquared() < 1e-4) away = dir.clone().multiply(-1).setY(0);
                goal = target.getLocation().add(away.normalize().multiply(target.getWidth() / 2 + 1.4)).add(0, 0.4, 0);
                r.tip = MFx.center(target);
            }
            r.curve = HellChain.span(hand, r.tip, 0.02, null);
            p.setFallDistance(0);
            s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 40);
            Vector to = goal.toVector().subtract(p.getLocation().toVector());
            if (a == 0) MFx.sound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1f, 0.7f);
            if (a > 22 || to.lengthSquared() < 2.6 || p.getWorld() != goal.getWorld()) {
                p.setVelocity(p.getVelocity().multiply(0.3).setY(0.38));
                go(5);
                return;
            }
            p.setVelocity(to.normalize().multiply(Math.min(2.1, 0.9 + a * 0.16)));
            if (a % 2 == 0) {
                MFx.fx(Particle.FLAME, p.getLocation().add(0, 0.6, 0), 2, 0.2, 0.01);
                embers(r.curve, 1);
            }
        }

        /** Nothing hit: the chain falls slack under its own weight before it is reeled in. */
        private void slack(Rig r, Location hand, int a) {
            r.tip = r.tip.clone().add(0, -0.25 - a * 0.1, 0);
            r.curve = HellChain.span(hand, r.tip, 0.4 + a * 0.3, null);
            if (a >= 4) go(5);
        }
    }

    // ================================================================== sneak + right-click: Brimstone Slam

    @Override public void sneakUse(Player p, PState s) {
        if (!Moves.ready(p, "hellgate_slam", "Brimstone Slam")) return;
        Rig rig = rig(p);
        if (!rig.free(2)) return; // mid-Hellhook: the chain is still out
        Moves.cooldown(p, "hellgate_slam", 200);
        Cine.Cast c = new Cine.Cast(p, false);
        Vector fwd = MFx.flat(p.getLocation().getDirection());
        p.setVelocity(fwd.clone().multiply(0.6).setY(1.15));
        s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 100);
        MFx.sound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1f, 0.6f);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_HIT, 1f, 0.5f);
        int[] landed = {-1};
        rig.play(then((r, age, hand) -> {
            if (age > 60 || !p.isOnline() || p.isDead()) return false;
            p.setFallDistance(0);
            if (landed[0] < 0) {
                // the chain spins overhead like a lasso while the holder is in the air
                double ang = age * 0.95;
                Location top = p.getLocation().add(0, 2.5, 0);
                r.tip = top.clone().add(Math.cos(ang) * 2.4, 0, Math.sin(ang) * 2.4);
                Vector tangent = new Vector(-Math.sin(ang), 0, Math.cos(ang));
                r.curve = HellChain.span(hand, r.tip, -0.4, tangent.multiply(-0.9));
                r.chain.twist = age * 0.5;
                MFx.fx(Particle.FLAME, r.tip, 1, 0.05, 0.01);
                if (age % 4 == 0) MFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 0.6f);
                if (age > 6 && age < 14) p.setVelocity(p.getVelocity().setY(Math.min(p.getVelocity().getY(), -1.4)));
                if (age >= 8 && p.isOnGround()) {
                    landed[0] = age;
                    slam(p, c, p.getLocation());
                }
                return true;
            }
            // after the slam the sickle is driven into the crack for a beat
            r.tip = Cine.groundUnder(p.getLocation().add(MFx.flat(p.getLocation().getDirection()).multiply(1.6))).add(0, 0.2, 0);
            r.curve = HellChain.span(hand, r.tip, 0.15, null);
            return age - landed[0] < 8;
        }, 2.4), 2);
    }

    /** The landing: 64 power within 7 blocks, burning and launched, six chains erupting from a burning crack. */
    private void slam(Player p, Cine.Cast c, Location at) {
        Location g = Cine.groundUnder(at);
        for (LivingEntity v : Targets.near(p, g, 7)) {
            c.hit(v, pw() * 64 * marked(v));
            v.setFireTicks(Math.max(v.getFireTicks(), 80));
            mark(v);
            if (!Moves.isBoss(v)) Moves.push(v, v.getLocation().toVector().subtract(g.toVector()).setY(0).normalize().multiply(0.45).setY(0.9));
        }
        Cine.impact(c, g, 7, RED, Particle.FLAME, Material.MAGMA_BLOCK, 3, Sound.ENTITY_GENERIC_EXPLODE, 0.7f,
                Sound.BLOCK_CHAIN_BREAK, 0.5f, Sound.ITEM_FIRECHARGE_USE, 0.6f);
        MFx.sound(g, Sound.BLOCK_ANVIL_LAND, 0.9f, 0.5f);
        Cine.shake(g, 16, 2);
        eruption(p, g, 6, 7, 0.7f, 18);
    }

    /**
     * {@code count} chains burst out of a burning crack at {@code g}: up out of the ground, whip outward to
     * {@code reach} blocks, then sink back in. Visual only.
     */
    void eruption(Player p, Location g, int count, double reach, float size, int life) {
        ItemDisplay rift = HellChain.display(p, g.clone().add(0, 0.06, 0), "rift");
        List<HellChain> chains = new ArrayList<>();
        double spin = Math.random() * Math.PI;
        for (int i = 0; i < count; i++) chains.add(HellChain.of(p, g, 7, size, true));
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age >= life || !g.isChunkLoaded()) return false;
                float rs = (float) (reach * 0.55 * easeOut((age + 1) / 4.0) * (age > life - 6 ? (life - age) / 6.0 : 1));
                MFx.shape(rift, new Vector3f(), new Quaternionf().rotateY((float) (spin + age * 0.02)), new Vector3f(rs, 1, rs), 1);
                for (int i = 0; i < chains.size(); i++) {
                    double a = spin + i * Math.PI * 2 / chains.size();
                    Vector out = new Vector(Math.cos(a), 0, Math.sin(a));
                    Location root = g.clone().add(out.clone().multiply(1.6)).add(0, -0.4, 0);
                    Location tip;
                    Vector bow;
                    if (age < 5) {
                        double u = easeOut((age + 1) / 5.0);
                        tip = root.clone().add(out.clone().multiply(0.8 * u)).add(0, 3.6 * u, 0);
                        bow = out.clone().multiply(-0.4);
                    } else if (age < 10) {
                        double u = easeOut((age - 4) / 5.0);
                        tip = root.clone().add(out.clone().multiply(0.8 + (reach - 2.4) * u)).add(0, 3.6 - 2.8 * u, 0);
                        bow = new Vector(0, 1.6 * u, 0);
                    } else {
                        double u = (age - 9) / (double) (life - 9);
                        tip = lerp(root.clone().add(out.clone().multiply(reach - 1.6)).add(0, 0.8, 0), root.clone().add(0, -1.2, 0), u);
                        bow = new Vector(0, 1.2 * (1 - u), 0);
                    }
                    HellChain.Curve cv = HellChain.span(root, tip, 0, bow);
                    chains.get(i).twist = age * 0.3 + i;
                    chains.get(i).pose(cv);
                    if (age % 3 == i % 3) embers(cv, 1);
                }
                if (age % 3 == 0) MFx.fx(Particle.LAVA, g, 2, reach * 0.3, 0.1);
                return true;
            }
            @Override public void end() {
                chains.forEach(HellChain::remove);
                MFx.remove(rift);
            }
        });
    }

    // ================================================================== F: Shackle

    @Override public void skill3(Player p, PState s, ItemDef def) {
        if (!Moves.ready(p, "hellgate_shackle", "Shackle")) return;
        List<LivingEntity> list = new ArrayList<>(Targets.near(p, p.getLocation(), 12));
        if (list.isEmpty()) {
            p.sendActionBar(Component.text("No one to shackle.", TextColor.color(RED)));
            MythicModule.pauseHud(p, 30);
            return;
        }
        if (list.size() > 5) list = new ArrayList<>(list.subList(0, 5));
        Moves.cooldown(p, "hellgate_shackle", 280);
        Cine.Cast c = new Cine.Cast(p, false);
        // the shackles come out of the ground: an idle hand chain is put away to free their display budget
        Rig held = rigs.get(p.getUniqueId());
        if (held == null || held.free(2)) putAway(p);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.4f, 0.5f);
        MFx.sound(p.getLocation(), Sound.ENTITY_WITHER_SHOOT, 0.6f, 0.6f);
        shackle(p, c, list);
    }

    private record Bound(LivingEntity v, HellChain chain, ItemDisplay sigil, Location root, int hold) {}

    /**
     * Chains rise from a burning sigil under each target and coil up round it (6 ticks), then hold it: mobs 2 s,
     * players 1.2 s, bosses are only slowed. 24 power on the bind. On release every non-boss is yanked toward the
     * others (16 power).
     */
    private void shackle(Player p, Cine.Cast c, List<LivingEntity> list) {
        List<Bound> bound = new ArrayList<>();
        for (LivingEntity v : list) {
            Location g = Cine.groundUnder(v.getLocation());
            int hold = Moves.isBoss(v) ? 20 : v instanceof Player ? 24 : 40;
            double a = Math.random() * Math.PI * 2;
            Location root = g.clone().add(Math.cos(a) * 1.3, -0.3, Math.sin(a) * 1.3);
            bound.add(new Bound(v, HellChain.of(p, g, 14, 0.55f, true), HellChain.display(p, g.clone().add(0, 0.06, 0), "rift"), root, hold));
        }
        int end = 56;
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age > end) return false;
                for (Bound b : bound) {
                    LivingEntity v = b.v;
                    boolean alive = v.isValid() && !v.isDead() && v.getWorld() == p.getWorld();
                    float ss = (float) (Math.max(0.9, v.getWidth() * 1.4) * easeOut((age + 1) / 4.0) * (age > end - 6 ? (end - age) / 6.0 : 1));
                    MFx.shape(b.sigil, new Vector3f(), new Quaternionf().rotateY(age * 0.05f), new Vector3f(ss, 1, ss), 1);
                    if (!alive) { b.chain.fade(4); continue; }
                    double rad = Math.max(0.45, v.getWidth() * 0.75);
                    double coil = age < 6 ? 0.8 * (age + 1) / 6.0 : 0.8;
                    double tight = age >= 6 && age < b.hold + 6 ? 1 : 1.25;
                    HellChain.Curve cv = HellChain.wrap(b.root, v.getLocation(), v.getHeight(), rad * tight, coil, 1.8,
                            age < 6 ? age * 0.5 : 3 + Math.sin(age * 0.3) * 0.08, 0);
                    if (age <= b.hold + 6) b.chain.pose(cv);
                    if (age == 6) {
                        c.hit(v, pw() * 24 * marked(v));
                        mark(v);
                        if (Moves.isBoss(v)) v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, b.hold, 2, false, true, true));
                        else MythicControl.freeze(v, b.hold);
                        MFx.flash(MFx.center(v), RED);
                        MFx.sound(v.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.2f, 0.7f);
                        MFx.sound(v.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.8f, 0.6f);
                    }
                    if (age > 6 && age % 5 == 0) embers(cv, 2);
                    if (age == b.hold + 7) {
                        // released: every chain yanks its target toward the middle of the group
                        Location mid = middle(bound);
                        if (!Moves.isBoss(v) && mid != null) {
                            Vector to = mid.toVector().subtract(v.getLocation().toVector()).setY(0);
                            if (to.lengthSquared() > 1) v.setVelocity(to.multiply(0.2).setY(0.35));
                        }
                        c.hit(v, pw() * 16 * marked(v));
                        MFx.sound(v.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1f, 0.7f);
                        b.chain.fade(5);
                    }
                }
                return true;
            }
            @Override public void end() {
                for (Bound b : bound) { b.chain.remove(); MFx.remove(b.sigil); }
            }
        });
    }

    private static Location middle(List<Bound> bound) {
        Vector sum = new Vector();
        int n = 0;
        Location any = null;
        for (Bound b : bound) {
            if (!b.v.isValid() || b.v.isDead() || Moves.isBoss(b.v)) continue;
            sum.add(b.v.getLocation().toVector());
            any = b.v.getLocation();
            n++;
        }
        return n < 2 ? null : sum.multiply(1.0 / n).toLocation(any.getWorld());
    }

    // ================================================================== ultimate: Open the Hellgate

    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        putAway(p);
        s.ultUntil = Bukkit.getCurrentTick() + HellgateGate.LIFE;
        new HellgateGate(this, p, new Cine.Cast(p, true)).open();
        return true;
    }

    void clear() {
        marks.clear();
        for (Rig r : new ArrayList<>(rigs.values())) { r.ended = true; r.chain.remove(); }
        rigs.clear();
        HellChain.clear();
    }
}
