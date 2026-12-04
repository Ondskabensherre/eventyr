package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Matrix3f;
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

/**
 * Wyrmspine Glaive (End mythic, 2026-11-05): a polearm carved from the last Ender Dragon's spine. An aerial melee kit:
 * Skyborn (no fall damage, airborne hits +20%), Spine Thrust / Tail Sweep / Wyrmfall combo, Dragon's Breath (right-click
 * channel that leaves breath pools), Wingbeat (sneak + right-click launch with spectral wings), Wyrmdive / Spine Lunge
 * (F) and the Wyrm Ascendant ultimate: a spectral bone dragon circles the field, strafes it with breath three times and
 * dives into the centre. Bosses only ever take damage (no pushes, lifts or roots). No terrain is touched.
 */
final class Wyrmspine implements Moveset {
    static final String ID = "wyrmspine_glaive";
    static final int VIOLET = 0xB64BFF, BREATH = 0xE07CFF, BONE = 0xE9E2C8, VOID = 0x1A0F24;
    private final Map<UUID, Flight> flights = new HashMap<>();

    private static double pw() { return Power.of(ID); }
    @Override public boolean melee() { return true; }
    @Override public int color() { return VIOLET; }
    @Override public String glyph() { return "♆"; }

    // ------------------------------------------------------------------ shared visuals

    /** Directional dragon breath: particles fly along {@code dir} (count 0 makes the offset a velocity). */
    static void breath(Location at, Vector dir, double speed, int n, double jitter) {
        World w = at.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < n; i++) {
            Vector d = dir.clone().add(new Vector(r.nextDouble(-jitter, jitter), r.nextDouble(-jitter, jitter), r.nextDouble(-jitter, jitter)));
            w.spawnParticle(Particle.DRAGON_BREATH, at, 0, d.getX(), d.getY(), d.getZ(), speed, 1f, false);
        }
    }

    /** Lingering breath cloud on the ground: hits every 10 ticks inside {@code radius}. Uses the parent cast's PvP budget. */
    static void pool(Cine.Cast c, Location at, double radius, int life, double damage) {
        Location base = Cine.groundUnder(at).add(0, 0.15, 0);
        MFx.start(c.p, age -> {
            if (age >= life || c.cancelled || !base.isChunkLoaded()) return false;
            if (age % 3 == 0) {
                base.getWorld().spawnParticle(Particle.DRAGON_BREATH, base, 5, radius * 0.45, 0.08, radius * 0.45, 0.004, 1f, false);
                double a = age * 0.09;
                for (int i = 0; i < 6; i++) {
                    double b = a + i * Math.PI / 3;
                    MFx.dust(base.clone().add(Math.cos(b) * radius, 0, Math.sin(b) * radius), VOID, 0.9f, 1, 0);
                    MFx.dust(base.clone().add(Math.cos(b) * radius, 0.05, Math.sin(b) * radius), BREATH, 0.5f, 1, 0);
                }
            }
            if (age % 10 == 5) for (LivingEntity v : Targets.near(c.p, base, radius)) {
                if (Math.abs(v.getLocation().getY() - base.getY()) > 2.5) continue;
                c.hit(v, damage);
            }
            return true;
        });
    }

    /**
     * Two spectral wings. Per side: a bone spar, a broad inner membrane and a narrower outer membrane, so the wing
     * tapers toward its tip (three displays per side). Membranes are flat purple-glass planes hung behind the spar.
     */
    static final class WingRig {
        static final int PER_SIDE = 3;
        final List<BlockDisplay> parts = new ArrayList<>();
        final float span, chord;

        WingRig(Cine.Cast c, Location at, float span, float chord) {
            this.span = span;
            this.chord = chord;
            for (int s = 0; s < 2 && c.room(PER_SIDE); s++) {
                BlockDisplay bone = MFx.block(c.p, MFx.flat0(at), Material.BONE_BLOCK, 0.01f, 0.01f, 0.01f, Color.fromRGB(VIOLET));
                BlockDisplay inner = MFx.block(c.p, MFx.flat0(at), Material.PURPLE_STAINED_GLASS, 0.01f, 0.01f, 0.01f, Color.fromRGB(BREATH));
                BlockDisplay outer = MFx.block(c.p, MFx.flat0(at), Material.MAGENTA_STAINED_GLASS, 0.01f, 0.01f, 0.01f, Color.fromRGB(BREATH));
                for (BlockDisplay d : List.of(bone, inner, outer)) { d.setViewRange(3f); parts.add(d); }
            }
        }

        /** {@code flap} in radians, positive = wings raised. */
        void pose(Location anchor, Vector forward, double flap, int ticks) {
            Vector f = forward.clone();
            if (f.lengthSquared() < 1e-4) f = new Vector(0, 0, 1);
            f.normalize();
            Vector side = f.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
            side.normalize();
            Vector up = side.clone().crossProduct(f).normalize();
            for (int s = 0; (s + 1) * PER_SIDE <= parts.size(); s++) {
                BlockDisplay bone = parts.get(s * PER_SIDE), inner = parts.get(s * PER_SIDE + 1), outer = parts.get(s * PER_SIDE + 2);
                if (!bone.isValid() || !inner.isValid() || !outer.isValid()) continue;
                Vector out = side.clone().multiply(s == 0 ? 1 : -1);
                Vector spar = out.multiply(Math.cos(flap)).add(up.clone().multiply(Math.sin(flap))).add(f.clone().multiply(-0.25)).normalize();
                Location tip = anchor.clone().add(spar.clone().multiply(span));
                MFx.stretch(bone, anchor, tip, Math.max(0.08f, span * 0.035f), ticks);
                Vector x = spar.clone();
                Vector back = f.clone().multiply(-1);
                Vector z = back.subtract(x.clone().multiply(back.dot(x))).normalize();
                Vector y = z.clone().crossProduct(x).normalize();
                Quaternionf q = new Quaternionf().setFromNormalized(new Matrix3f(
                        new Vector3f((float) x.getX(), (float) x.getY(), (float) x.getZ()),
                        new Vector3f((float) y.getX(), (float) y.getY(), (float) y.getZ()),
                        new Vector3f((float) z.getX(), (float) z.getY(), (float) z.getZ())));
                float split = span * 0.58f;
                inner.teleport(MFx.flat0(anchor));
                MFx.shape(inner, q.transform(new Vector3f(0, -0.02f, 0)), q, new Vector3f(split, 0.04f, chord), ticks);
                outer.teleport(MFx.flat0(anchor.clone().add(spar.clone().multiply(split))));
                MFx.shape(outer, q.transform(new Vector3f(0, -0.015f, 0)), q, new Vector3f(span - split, 0.03f, chord * 0.55f), ticks);
            }
        }
        void remove() { parts.forEach(MFx::remove); parts.clear(); }
    }

    // ------------------------------------------------------------------ passive: Skyborn

    private boolean airborne(Player p) {
        return flights.containsKey(p.getUniqueId()) || !p.isOnGround() && p.getVelocity().getY() < -0.1;
    }

    @Override public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.WYRM, s.meter >= MythicModule.rules().ultimate_meter.max);
        if (now % 16 == 0) {
            Location tip = MFx.hand(p).add(0, 0.9, 0);
            breath(tip, new Vector(0, 0.05, 0), 0.01, 1, 0.02);
        }
    }

    @Override public void guard(Player p, PState s, EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) e.setCancelled(true);
    }

    /** Skyborn's +20% is applied here, once, to every hit of the kit (moves carry no airborne multiplier of their own). */
    @Override public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        if (!Targets.canHit(p, victim) || !airborne(p)) return;
        e.setDamage(e.getDamage() * 1.2);
        breath(MFx.center(victim), new Vector(0, -0.2, 0), 0.08, 3, 0.4);
    }

    @Override public String hud(Player p, PState s, long now) {
        AbilityModule am = AbilityModule.get();
        long wing = am == null ? 0 : am.cooldownLeft(p, "mythic:wyrm_wingbeat");
        long dive = am == null ? 0 : am.cooldownLeft(p, "mythic:wyrm_dive");
        String w = wing > 0 ? "Wingbeat " + (wing + 19) / 20 + "s" : "Sneak+R Wingbeat";
        String d = dive > 0 ? "Dive " + (dive + 19) / 20 + "s" : airborne(p) ? "F Wyrmdive" : "F Lunge";
        return w + " · " + d;
    }

    // ------------------------------------------------------------------ combo

    @Override public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        if (hit != null) hit.setCancelled(true);
        Cine.Cast c = new Cine.Cast(p, false);
        int wind = step == 3 ? 7 : 3;
        Cine.windup(c, () -> MFx.hand(p), wind, VIOLET, Particle.WITCH, step == 3 ? Sound.ENTITY_ENDER_DRAGON_FLAP : Sound.ITEM_TRIDENT_RETURN,
                0.7f, 1.4f, 1.2, null, false, () -> {
                    if (step == 1) thrust(p, c, direct);
                    else if (step == 2) sweep(p, c, direct);
                    else wyrmfall(p, c, direct);
                });
    }

    /** Step 1, Spine Thrust: a long, narrow piercing jab (6.5 blocks). */
    private void thrust(Player p, Cine.Cast c, LivingEntity direct) {
        List<LivingEntity> list = new ArrayList<>(Targets.line(p, 6.5, 0.9));
        if (direct != null && !list.contains(direct) && Targets.canHit(p, direct)) list.add(0, direct);
        for (LivingEntity v : list) c.hit(v, pw() * 46);
        Location from = MFx.hand(p);
        Vector dir = p.getEyeLocation().getDirection().normalize();
        MFx.line(from, from.clone().add(dir.clone().multiply(6.5)), 0.35, l -> {
            MFx.dust(l.clone().add(0, -0.04, 0), VOID, 0.9f, 1, 0);
            MFx.dust(l, list.isEmpty() ? BONE : BREATH, 0.55f, 1, 0);
        });
        breath(from.clone().add(dir.clone().multiply(6.5)), dir, 0.12, list.isEmpty() ? 2 : 6, 0.3);
        MFx.sound(p.getLocation(), Sound.ITEM_TRIDENT_THROW, 0.9f, 0.75f);
        Moves.swingSound(p, !list.isEmpty(), 1.0f);
        if (!list.isEmpty()) MythicVisuals.contact(c, MFx.center(list.getFirst()), 0.9, MythicVisuals.Theme.WYRM, false);
    }

    /** Step 2, Tail Sweep: a low 210-degree sweep of the blade around the holder. */
    private void sweep(Player p, Cine.Cast c, LivingEntity direct) {
        List<LivingEntity> list = Moves.arc(p, 4.8, 210, direct);
        for (LivingEntity v : list) c.hit(v, pw() * 40);
        Moves.slash(p, 4.4, -105, 105, 0, !list.isEmpty(), VIOLET, Particle.WITCH);
        MFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 0.6f);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.5f, 1.6f);
        Moves.swingSound(p, !list.isEmpty(), 0.9f);
    }

    /** Step 3, Wyrmfall: an overhead cleave that splits the ground ahead and leaves a breath scar. */
    private void wyrmfall(Player p, Cine.Cast c, LivingEntity direct) {
        Vector fwd = MFx.flat(p.getLocation().getDirection());
        Location impact = Cine.groundUnder(p.getLocation().add(fwd.clone().multiply(4)).add(0, 1, 0));
        Set<LivingEntity> hit = new HashSet<>(Targets.line(p, 7, 1.3));
        hit.addAll(Targets.near(p, impact, 2.6));
        if (direct != null && Targets.canHit(p, direct)) hit.add(direct);
        for (LivingEntity v : hit) {
            c.hit(v, pw() * 86);
            if (!Moves.isBoss(v)) Moves.push(v, new Vector(0, 0.45, 0));
        }
        Moves.slash(p, 4.6, 80, -60, 90, !hit.isEmpty(), BREATH, Particle.WITCH);
        Location from = p.getLocation().add(fwd.clone().multiply(1.2));
        MFx.line(Cine.groundUnder(from).add(0, 0.1, 0), impact.clone().add(fwd.clone().multiply(3)).add(0, 0.1, 0), 0.4, l -> {
            MFx.dust(l, VOID, 1.1f, 1, 0);
            MFx.dust(l.clone().add(0, 0.06, 0), BREATH, 0.6f, 1, 0);
        });
        breath(impact.clone().add(0, 0.3, 0), new Vector(0, 0.35, 0), 0.15, 10, 0.8);
        Cine.impact(c, impact, 2.8, VIOLET, Particle.WITCH, Material.END_STONE, 2,
                Sound.ENTITY_ENDER_DRAGON_HURT, 0.7f, Sound.ITEM_MACE_SMASH_GROUND, 0.8f, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f);
        pool(c, impact, 2.6, 40, pw() * 8);
    }

    // ------------------------------------------------------------------ right-click: Dragon's Breath

    /** Signature wyrm_breath: a 1.5-second breath stream in a 50-degree cone (9 blocks) that leaves a pool. */
    boolean dragonBreath(Player p) {
        Cine.Cast c = new Cine.Cast(p, false);
        World w = p.getWorld();
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 32, 1, false, false, false));
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.35f);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_SHOOT, 1f, 0.7f);
        MFx.start(p, new MFx.Effect() {
            Location last;
            @Override public boolean tick(int age) {
                if (age >= 30) return false;
                if (!p.isOnline() || p.isDead() || p.getWorld() != w || MythicControl.disabled(p)
                        || !ID.equals(MythicModule.mythicId(p.getInventory().getItemInMainHand()))) { last = null; return false; }
                Vector dir = p.getEyeLocation().getDirection().normalize();
                Location mouth = MFx.hand(p).add(0, 0.55, 0).add(dir.clone().multiply(0.6));
                if (age % 2 == 0) {
                    breath(mouth, dir, 0.75, 7, 0.22);
                    MFx.dust(mouth, VIOLET, 0.7f, 1, 0.05);
                }
                if (age % 6 == 0) {
                    MFx.sound(mouth, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.45f, 0.9f + age * 0.01f);
                    for (LivingEntity v : Targets.cone(p, 9, 50)) c.hit(v, pw() * 22);
                }
                last = Cine.groundUnder(MFx.reach(p.getEyeLocation(), dir, 7.5));
                return true;
            }
            @Override public void end() {
                if (last != null && p.isOnline() && !p.isDead() && p.getWorld() == w) {
                    pool(c, last, 3.2, 80, pw() * 10);
                    MFx.sound(last, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.7f, 1.1f);
                }
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ sneak + right-click: Wingbeat

    /** A launch on spectral wings: gust damage around the take-off point, then a slow glide (up to 3 s). */
    @Override public void sneakUse(Player p, PState s) {
        if (flights.containsKey(p.getUniqueId()) || !Moves.ready(p, "wyrm_wingbeat", "Wingbeat")) return;
        Moves.cooldown(p, "wyrm_wingbeat", 200);
        Cine.Cast c = new Cine.Cast(p, false);
        Location at = p.getLocation();
        for (LivingEntity v : Targets.near(p, at, 5)) {
            c.hit(v, pw() * 36);
            if (!Moves.isBoss(v)) Cine.knock(v, at, 0.9, 0.35);
        }
        Vector fwd = MFx.flat(at.getDirection());
        p.setVelocity(fwd.multiply(0.75).setY(1.25));
        p.setFallDistance(0);
        s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 100);
        MFx.disc(p, at, 5, 6, VIOLET);
        breath(at.clone().add(0, 0.2, 0), new Vector(0, -0.1, 0), 0.25, 12, 1.0);
        MFx.sound(at, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.4f, 0.8f);
        MFx.sound(at, Sound.ENTITY_BREEZE_JUMP, 0.9f, 0.6f);
        Flight f = new Flight(p, s, c);
        flights.put(p.getUniqueId(), f);
        MFx.start(p, f);
    }

    /** The wings and glide after Wingbeat; F during it turns into the dive. */
    private final class Flight implements MFx.Effect {
        final Player p;
        final PState s;
        final World world;
        final WingRig wings;
        boolean diving, done;
        int diveTicks;
        Location diveAt;

        Flight(Player p, PState s, Cine.Cast c) {
            this.p = p;
            this.s = s;
            this.world = p.getWorld();
            this.wings = new WingRig(c, p.getLocation(), 2.6f, 1.3f);
        }

        @Override public boolean tick(int age) {
            if (done || !p.isOnline() || p.isDead() || p.getWorld() != world || !ID.equals(MythicModule.mythicId(p.getInventory().getItemInMainHand()))) return false;
            p.setFallDistance(0);
            s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 20);
            Vector fwd = MFx.flat(p.getLocation().getDirection());
            Location back = p.getLocation().add(0, 1.3, 0).subtract(fwd.clone().multiply(0.3));
            double flap = diving ? 0.95 : 0.25 + Math.sin(age * 0.45) * 0.55;
            if (age % 2 == 0) wings.pose(back, fwd, flap, 2);
            if (diving) {
                if (diveAt == null) return false;
                Vector to = diveAt.toVector().subtract(p.getLocation().toVector());
                if (age % 2 == 0) breath(p.getLocation().add(0, 0.6, 0), to.clone().normalize().multiply(-1), 0.2, 3, 0.2);
                diveTicks++;
                if (diveTicks > 2 && p.isOnGround() || to.lengthSquared() < 1.6 || diveTicks >= 40) { land(); return false; }
                double len = to.length();
                p.setVelocity(to.multiply(Math.min(2.3, Math.max(0.6, len)) / len));
                return true;
            }
            if (age > 6 && age % 2 == 0 && p.getVelocity().getY() < -0.12) p.setVelocity(p.getVelocity().setY(-0.12));
            if (age % 6 == 0) MFx.sound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.5f, 0.6f);
            return age < 60 && !(age > 8 && p.isOnGround());
        }

        void dive(Location goal) {
            diving = true;
            diveAt = goal;
            MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.5f);
            MFx.sound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 0.8f);
        }

        /** Wyrmdive impact: 110 x power in 5 blocks, non-bosses thrown up, a breath pool. */
        void land() {
            if (done) return;
            done = true;
            Cine.Cast c = new Cine.Cast(p, false);
            Location at = Cine.groundUnder(p.getLocation());
            for (LivingEntity v : Targets.near(p, at, 5)) {
                c.hit(v, pw() * 110);   // Skyborn (dealt) makes it 132: the flight is still registered here
                if (!Moves.isBoss(v)) Cine.knock(v, at, 0.5, 0.7);
            }
            Cine.impact(c, at, 5, VIOLET, Particle.WITCH, Material.END_STONE, 3,
                    Sound.ENTITY_ENDER_DRAGON_HURT, 0.6f, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 0.7f, Sound.ENTITY_GENERIC_EXPLODE, 0.9f);
            breath(at.clone().add(0, 0.4, 0), new Vector(0, 0.2, 0), 0.3, 16, 1.0);
            pool(c, at, 3.5, 60, pw() * 10);
            p.setVelocity(new Vector(0, 0.25, 0));
        }

        @Override public void end() {
            wings.remove();
            flights.remove(p.getUniqueId(), this);
            s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 40);
        }
    }

    // ------------------------------------------------------------------ F: Wyrmdive / Spine Lunge

    /** The solid ground straight below {@code from} within {@code max} blocks (top of the block), or null (void, sky). */
    static Location floor(Location from, double max) {
        var hit = from.getWorld().rayTraceBlocks(from, new Vector(0, -1, 0), max, org.bukkit.FluidCollisionMode.ALWAYS, true);
        return hit == null || hit.getHitBlock() == null ? null : hit.getHitPosition().toLocation(from.getWorld());
    }

    @Override public void skill3(Player p, PState s, ItemDef def) {
        Flight f = flights.get(p.getUniqueId());
        if (f != null && f.diving) return;
        Location below = floor(p.getLocation().add(0, 0.1, 0), 48);
        boolean high = f != null || !p.isOnGround() && (below == null || p.getLocation().getY() - below.getY() > 2.5);
        if (high) {
            // The dive needs ground: over the End void it would only throw the holder down.
            Location aim = Targets.aim(p, 26);
            Location goal = floor(aim.clone().add(0, 0.5, 0), 48);
            if (goal == null || goal.getY() > p.getLocation().getY() - 1) goal = floor(p.getLocation().add(MFx.flat(p.getLocation().getDirection()).multiply(6)), 48);
            if (goal == null) goal = below;
            if (goal != null && DuelArena.owns(p.getLocation()) && !DuelArena.contains(goal, false)) goal = below;
            if (goal == null) {
                p.sendActionBar(net.kyori.adventure.text.Component.text("Wyrmdive: no ground below", net.kyori.adventure.text.format.TextColor.color(VIOLET)));
                MythicModule.pauseHud(p, 30);
                return;
            }
            if (!Moves.ready(p, "wyrm_dive", "Wyrmdive")) return;
            Moves.cooldown(p, "wyrm_dive", 160);
            goal.add(0, 0.1, 0);
            Cine.telegraph(goal, 5, 12, VIOLET, Particle.WITCH);
            if (f == null) {
                f = new Flight(p, s, new Cine.Cast(p, false));
                flights.put(p.getUniqueId(), f);
                MFx.start(p, f);
            }
            f.dive(goal);
            return;
        }
        if (!Moves.ready(p, "wyrm_dive", "Spine Lunge")) return;
        Moves.cooldown(p, "wyrm_dive", 100);
        lunge(p, s);
    }

    /** On the ground: a 7-block dash; the blade runs through everything on the way (50 x power, once each). */
    private void lunge(Player p, PState s) {
        Cine.Cast c = new Cine.Cast(p, false);
        Vector dir = MFx.flat(p.getLocation().getDirection());
        Set<UUID> struck = new HashSet<>();
        World w = p.getWorld();
        MFx.sound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 1f, 0.9f);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.7f, 1.3f);
        MFx.start(p, age -> {
            if (age > 7 || !p.isOnline() || p.isDead() || p.getWorld() != w) return false;
            double room = MFx.reach(p.getLocation().add(0, 0.5, 0), dir, 1.4).distance(p.getLocation().add(0, 0.5, 0));
            p.setVelocity(dir.clone().multiply(Math.min(1.25, room)).setY(0.05));
            s.noFallUntil = Math.max(s.noFallUntil, Bukkit.getCurrentTick() + 20);
            for (LivingEntity v : Targets.near(p, p.getLocation().add(dir.clone().multiply(0.8)), 1.8)) {
                if (!struck.add(v.getUniqueId())) continue;
                c.hit(v, pw() * 50);
                MFx.flash(MFx.center(v), BREATH);
            }
            MFx.dust(p.getLocation().add(0, 1, 0), VIOLET, 0.8f, 2, 0.2);
            breath(p.getLocation().add(0, 0.8, 0), dir.clone().multiply(-1), 0.1, 2, 0.15);
            return true;
        });
    }

    // ------------------------------------------------------------------ ultimate: Wyrm Ascendant

    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        if (!p.isOnline() || p.isDead()) return false;
        Cine.Cast c = new Cine.Cast(p, true);
        Location center = Cine.groundUnder(Targets.aim(p, 20));
        s.ultUntil = Bukkit.getCurrentTick() + 200L;
        Cine.ultFlash(p, VIOLET, "♆");
        Cine.telegraph(center, 14, 40, VIOLET, Particle.WITCH);
        MFx.sound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 1.2f, 0.55f);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.6f, 0.6f);
        Location start = MFx.hand(p).add(0, 1, 0);
        Cine.windup(c, () -> MFx.hand(p).add(0, 1.2, 0), 16, VIOLET, Particle.WITCH, Sound.BLOCK_BEACON_ACTIVATE,
                0.5f, 1.4f, 2.5, null, false, () -> MFx.start(p, new Ascendant(p, c, center, start)));
        return true;
    }

    /** The spectral wyrm: a bone spine of 12 bars, three rib pairs, a dragon skull and two wings, following its own head. */
    private static final class Ascendant implements MFx.Effect {
        static final int GAP = 2, RISE = 24, REAR = 150, DIVE = 162, IMPACT = 172;
        static final int[] STRAFES = {48, 84, 120};
        static final double R = 11, H = 9;
        final Player p;
        final Cine.Cast c;
        final Location center, start;
        final World world;
        final List<Location> path = new ArrayList<>();
        final List<BlockDisplay> spine = new ArrayList<>(), ribs = new ArrayList<>();
        final int segments = MythicModule.awakened(ID) ? 15 : 12;
        final double heat = MythicModule.awakened(ID) ? 1.15 : 1.0;
        final ItemDisplay head;
        final WingRig wings;
        final double theta0;
        Location strafeAt;

        Ascendant(Player p, Cine.Cast c, Location center, Location start) {
            this.p = p;
            this.c = c;
            this.center = center.clone();
            this.start = start.clone();
            this.world = center.getWorld();
            Vector toCaster = start.toVector().subtract(center.toVector());
            this.theta0 = Math.atan2(toCaster.getZ(), toCaster.getX());
            for (int i = 0; i < segments && c.room(1); i++) {
                BlockDisplay d = MFx.block(p, MFx.flat0(start), Material.BONE_BLOCK, 0.01f, 0.01f, 0.01f, Color.fromRGB(VIOLET));
                d.setViewRange(5f);
                d.setTeleportDuration(2);
                spine.add(d);
            }
            for (int i = 0; i < 6 && c.room(1); i++) {
                BlockDisplay d = MFx.block(p, MFx.flat0(start), Material.BONE_BLOCK, 0.01f, 0.01f, 0.01f, Color.fromRGB(BREATH));
                d.setViewRange(5f);
                d.setTeleportDuration(2);
                ribs.add(d);
            }
            ItemDisplay skull = null;
            if (c.room(1)) {
                skull = MFx.own(p, MFx.item(start, new ItemStack(Material.DRAGON_HEAD), 2.6f));
                skull.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                skull.setViewRange(5f);
                skull.setTeleportDuration(2);
                skull.setGlowing(true);
                skull.setGlowColorOverride(Color.fromRGB(VIOLET));
            }
            this.head = skull;
            this.wings = new WingRig(c, start, 7f, 3.4f);
            for (BlockDisplay d : wings.parts) d.setTeleportDuration(2);
        }

        Location headAt(int age) {
            if (age < RISE) {
                double t = age / (double) RISE;
                Location to = circle(RISE);
                Vector d = to.toVector().subtract(start.toVector());
                return start.clone().add(d.multiply(t)).add(0, Math.sin(t * Math.PI) * 5, 0);
            }
            if (age < REAR) return circle(age);
            Location top = center.clone().add(0, 17, 0);
            if (age < DIVE) {
                double t = (age - REAR) / (double) (DIVE - REAR);
                Location from = circle(REAR);
                return from.add(top.toVector().subtract(from.toVector()).multiply(t * t * (3 - 2 * t)));
            }
            double t = Math.min(1, (age - DIVE) / (double) (IMPACT - DIVE));
            return top.clone().add(0, -16.4 * t * t, 0);
        }

        Location circle(int age) {
            double a = theta0 + (age - RISE) * 0.055;
            return center.clone().add(Math.cos(a) * R, H + Math.sin(age * 0.12) * 1.3, Math.sin(a) * R);
        }

        Location back(int steps) {
            int i = Math.max(0, path.size() - 1 - steps);
            return path.get(i);
        }

        @Override public boolean tick(int age) {
            if (!p.isOnline() || p.isDead() || p.getWorld() != world || !center.isChunkLoaded()) return false;
            Location h = headAt(age);
            path.add(h);
            if (path.size() > segments * GAP + 8) path.removeFirst();
            if (age % 2 == 0) pose(age);
            if (age % 3 == 0) {
                breath(h, new Vector(0, -0.05, 0), 0.02, 1, 0.1);
                MFx.dust(back(segments * GAP), VIOLET, 0.8f, 2, 0.3);
            }
            if (age % 24 == 0 && age < REAR) MFx.sound(h, Sound.ENTITY_ENDER_DRAGON_FLAP, 2f, 0.7f);
            for (int s : STRAFES) {
                if (age == s) aimStrafe(h);
                if (strafeAt != null && age > s && age <= s + 10) strafe(h, age - s);
            }
            if (age == REAR) {
                MFx.sound(h, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.5f, 0.5f);
                Cine.telegraph(center, 10, IMPACT - REAR, BREATH, Particle.WITCH);
            }
            if (age == IMPACT) {
                impact();
                return false;
            }
            return true;
        }

        private void pose(int age) {
            for (int i = 0; i < spine.size(); i++) {
                Location a = back(i * GAP), b = back((i + 1) * GAP);
                float thick = (float) (0.95 - 0.6 * i / (double) segments);
                MFx.stretch(spine.get(i), a, b, thick, 2);
            }
            Vector dir = back(0).toVector().subtract(back(GAP).toVector());
            if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
            for (int r = 0; r < ribs.size(); r++) {
                int seg = 2 + (r / 2) * 2;
                Location root = back(seg * GAP);
                Vector body = root.toVector().subtract(back(seg * GAP + GAP).toVector());
                if (body.lengthSquared() < 1e-4) body = dir.clone();
                Vector side = body.clone().crossProduct(new Vector(0, 1, 0));
                if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
                side.normalize().multiply(r % 2 == 0 ? 1.5 : -1.5);
                float len = (float) (1 - (r / 2) * 0.2);
                MFx.stretch(ribs.get(r), root, root.clone().add(side.multiply(len)).add(0, -1.1 * len, 0), 0.16f, 2);
            }
            if (head != null && head.isValid()) {
                Location hl = back(0).clone();
                hl.setDirection(dir);
                head.teleport(hl);
            }
            Location shoulder = back(GAP);
            Vector body = shoulder.toVector().subtract(back(3 * GAP).toVector());
            double flap = age >= REAR ? 1.1 : 0.15 + Math.sin(age * 0.22) * 0.75;
            wings.pose(shoulder, body.lengthSquared() < 1e-4 ? dir : body, flap, 2);
        }

        private void aimStrafe(Location h) {
            List<LivingEntity> near = Targets.near(p, center, 15);
            if (!near.isEmpty()) strafeAt = near.get(ThreadLocalRandom.current().nextInt(near.size())).getLocation();
            else {
                double a = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                strafeAt = center.clone().add(Math.cos(a) * 6, 0, Math.sin(a) * 6);
            }
            strafeAt = Cine.groundUnder(strafeAt.add(0, 1, 0));
            Cine.telegraph(strafeAt, 3.2, 10, BREATH, Particle.WITCH);
            MFx.sound(h, Sound.ENTITY_ENDER_DRAGON_SHOOT, 2f, 0.6f);
        }

        /** Breath from the skull to the marked spot; it lands on the tenth tick. */
        private void strafe(Location h, int t) {
            Vector to = strafeAt.toVector().subtract(h.toVector());
            if (t % 2 == 0) breath(h, to.clone().normalize(), Math.min(1.6, to.length() / 8), 8, 0.12);
            if (t != 10) return;
            for (LivingEntity v : Targets.near(p, strafeAt, 3.4)) c.hit(v, pw() * 70 * heat);
            MFx.sound(strafeAt, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1.6f, 0.8f);
            MythicVisuals.contact(c, strafeAt.clone().add(0, 0.4, 0), 3.2, MythicVisuals.Theme.WYRM, false);
            pool(c, strafeAt, 3.2, 60, pw() * 8);
        }

        /** The dive lands: 320 x power within 10 blocks; non-bosses are thrown up. */
        private void impact() {
            for (LivingEntity v : Targets.near(p, center, 10)) {
                c.hit(v, pw() * 320);
                if (!Moves.isBoss(v)) Cine.knock(v, center, 0.9, v instanceof Player ? 0.5 : 0.9);
            }
            Cine.impact(c, center, 10, VIOLET, Particle.WITCH, Material.END_STONE, 3, Sound.ENTITY_ENDER_DRAGON_DEATH, 0.9f,
                    Sound.ENTITY_GENERIC_EXPLODE, 0.6f, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 0.5f);
            breath(center.clone().add(0, 0.5, 0), new Vector(0, 0.3, 0), 0.4, 24, 1.2);
            Cine.shake(center, 40, 4);
            pool(c, center, 6, 60, pw() * 10);
            MythicVisuals.aftermath(c, center, 10, 40, MythicVisuals.Theme.WYRM, 0);
        }

        @Override public void end() {
            for (BlockDisplay d : spine) Cine.fadeOut(d, 10);
            for (BlockDisplay d : ribs) Cine.fadeOut(d, 8);
            if (head != null) Cine.fadeOut(head, 10);
            wings.parts.forEach(d -> Cine.fadeOut(d, 8));
        }
    }

    // ------------------------------------------------------------------ cleanup

    @Override public void unheld(Player p, PState s) {
        Flight f = flights.get(p.getUniqueId());
        if (f != null) { f.done = true; f.wings.remove(); flights.remove(p.getUniqueId()); }
    }

    void clear() {
        for (Flight f : List.copyOf(flights.values())) { f.done = true; f.wings.remove(); }
        flights.clear();
    }
}
