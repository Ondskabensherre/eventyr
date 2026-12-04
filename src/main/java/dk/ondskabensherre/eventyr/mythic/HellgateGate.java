package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Open the Hellgate, the Chain of the Hellgate's ultimate (7 s). Timeline in ticks:
 * <pre>
 *   0-24   the ground splits in a burning ring; a 10-block blackstone gate rises out of it
 *   24-34  the doors swing open on a swirling hellfire portal
 *   36-46  up to six chains shoot out of the portal, one after another, and bite (30 power, mark, fire)
 *   46-100 the chains coil round their catches and drag them to the gate's threshold (bosses are held, not
 *          dragged); every second the chains burn for 26 power
 *   100-106 the doors slam shut
 *   106    the gate erupts: 340 power to everything chained or within 9 blocks of the threshold, thrown back
 *   106-140 the gate sinks into the ground under falling ash
 * </pre>
 * No time-of-day or weather change. Display budget: gate, portal, two doors, the crack, and six chains of 14 links
 * plus a hook = 95 displays (the hand chain is put away first), all owned by the caster and removed at the end, on death, quit, world change or
 * disable.
 */
final class HellgateGate implements MFx.Effect {
    static final int LIFE = 140;
    private static final int RISE = 24, OPEN = 34, LAUNCH = 36, SLAM = 100, BOOM = 106;
    private static final float S = 3.4f;
    private static final int MAX_CHAINS = 6;

    private final Hellgate kit;
    private final Player p;
    private final Cine.Cast c;
    private final World world;
    private final Location ground, threshold;
    private final Vector right, normal;
    private final float yaw;
    private ItemDisplay gate, portal, doorL, doorR, rift;
    private final List<Catch> caught = new ArrayList<>();

    private static final class Catch {
        final LivingEntity v;
        final HellChain chain;
        final int delay;
        boolean bitten;

        Catch(LivingEntity v, HellChain chain, int delay) { this.v = v; this.chain = chain; this.delay = delay; }
    }

    HellgateGate(Hellgate kit, Player p, Cine.Cast c) {
        this.kit = kit;
        this.p = p;
        this.c = c;
        this.world = p.getWorld();
        Vector f = MFx.flat(p.getLocation().getDirection());
        Location aim = Targets.aim(p, 14);
        double d = aim.toVector().subtract(p.getLocation().toVector()).setY(0).length();
        // at least 7 blocks out, so the caster sees the whole gate
        d = Math.max(7, Math.min(14, d));
        this.ground = Cine.groundUnder(p.getLocation().add(f.clone().multiply(d)).add(0, 2, 0));
        this.right = MFx.right(p.getLocation());
        this.normal = f.clone().multiply(-1);
        // model +X onto the caster's right, model +Z (the gate's front) toward the caster
        this.yaw = (float) Math.atan2(-right.getZ(), right.getX());
        this.threshold = ground.clone().add(normal.clone().multiply(1.6)).add(0, 0.1, 0);
    }

    void open() {
        gate = HellChain.display(p, ground, "gate");
        portal = HellChain.display(p, ground, "portal");
        doorL = HellChain.display(p, ground, "door");
        doorR = HellChain.display(p, ground, "door");
        rift = HellChain.display(p, ground.clone().add(0, 0.06, 0), "rift");
        for (ItemDisplay d : List.of(gate, portal, doorL, doorR, rift)) d.setViewRange(5f);
        Cine.ultFlash(p, Hellgate.RED, "⛓");
        MFx.sound(ground, Sound.ENTITY_WITHER_SPAWN, 1.1f, 0.5f);
        MFx.sound(ground, Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 0.4f);
        MFx.sound(ground, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 0.5f);
        MFx.start(p, this);
    }

    private static double easeOut(double u) { return Hellgate.easeOut(u); }

    private static double easeIn(double u) {
        u = Math.max(0, Math.min(1, u));
        return u * u * u;
    }

    /** How far below its final height the gate is: rising at the start, sinking at the end. */
    private double drop(int age) {
        double rise = age < RISE ? easeOut((age + 1) / (double) RISE) : 1;
        double sink = age > BOOM ? easeIn((age - BOOM) / (double) (LIFE - 6 - BOOM)) : 0;
        return (1 - rise + sink) * 3.1 * S;
    }

    private Location portalCenter(double drop) {
        return ground.clone().add(0, 1.1875 * S - drop, 0);
    }

    private Location mouth(double drop) {
        return portalCenter(drop).add(normal.clone().multiply(0.5));
    }

    @Override public boolean tick(int age) {
        if (age >= LIFE || !ground.isChunkLoaded() || p.getWorld() != world) return false;
        double drop = drop(age);
        Location pc = portalCenter(drop);

        // ---- architecture
        gate.teleport(MFx.flat0(ground.clone().add(0, 1.5 * S - drop, 0)));
        MFx.shape(gate, new Vector3f(), new Quaternionf().rotateY(yaw), new Vector3f(S), 1);
        double openness = age < RISE ? 0 : age < OPEN ? easeOut((age - RISE + 1) / (double) (OPEN - RISE)) : 1;
        if (age >= BOOM) openness = age < BOOM + 3 ? 1.25 : Math.max(0, 1 - (age - BOOM - 3) / 6.0);
        portal.teleport(MFx.flat0(pc));
        MFx.shape(portal, new Vector3f(), new Quaternionf().rotateY(yaw), new Vector3f((float) (S * openness), (float) (S * Math.min(1.1, openness)), S), 1);
        double swing = age < RISE ? 0 : age < OPEN ? easeOut((age - RISE + 1) / (double) (OPEN - RISE))
                : age < SLAM ? 1 : age < BOOM ? 1 - easeIn((age - SLAM + 1) / (double) (BOOM - SLAM)) : 0;
        float open = (float) Math.toRadians(100 * swing);
        Vector half = right.clone().multiply(0.625 * S);
        doorL.teleport(MFx.flat0(pc.clone().subtract(half)));
        doorR.teleport(MFx.flat0(pc.clone().add(half)));
        MFx.shape(doorL, new Vector3f(), new Quaternionf().rotateY(yaw - open), new Vector3f(S), 1);
        MFx.shape(doorR, new Vector3f(), new Quaternionf().rotateY((float) (yaw + Math.PI + open)), new Vector3f(S), 1);
        double crack = 7 * easeOut((age + 1) / 12.0) * (age > BOOM ? Math.max(0, 1 - (age - BOOM) / (double) (LIFE - BOOM)) : 1);
        MFx.shape(rift, new Vector3f(), new Quaternionf().rotateY(age * 0.01f), new Vector3f((float) crack, 1, (float) crack), 1);

        // ---- the ground opening and the gate rising
        if (age < RISE) {
            if (age % 2 == 0) {
                MFx.fx(Particle.LAVA, ground, 3, 2.5, 0.1);
                BlockData under = ground.clone().add(0, -0.5, 0).getBlock().getBlockData();
                if (!under.getMaterial().isAir()) world.spawnParticle(Particle.BLOCK, ground, 10, 2.0, 0.2, 2.0, 0, under);
                MFx.fx(Particle.LARGE_SMOKE, ground.clone().add(right.clone().multiply((Math.random() - 0.5) * 6)), 2, 0.4, 0.03);
            }
            if (age % 6 == 0) {
                MFx.sound(ground, Sound.BLOCK_BASALT_BREAK, 1.6f, 0.5f);
                MFx.sound(ground, Sound.ENTITY_RAVAGER_STEP, 1.2f, 0.5f);
                Cine.shake(ground, 30, 1);
            }
        }
        if (age == RISE) {
            MFx.sound(pc, Sound.BLOCK_IRON_DOOR_OPEN, 2f, 0.5f);
            MFx.sound(pc, Sound.BLOCK_PORTAL_TRIGGER, 0.7f, 0.6f);
            MFx.sound(pc, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 0.5f);
        }
        if (age >= RISE && age < BOOM) {
            if (age % 2 == 0) {
                MFx.fx(Particle.FLAME, pc.clone().add(normal.clone().multiply(0.4)), 3, 0.9, 0.03);
                MFx.dust(pc.clone().add(normal.clone().multiply(0.6)).add(right.clone().multiply((Math.random() - 0.5) * 3)), Hellgate.EMBER, 1.1f, 1, 0.4);
            }
            if (age % 20 == 0) MFx.sound(pc, Sound.BLOCK_PORTAL_AMBIENT, 1.3f, 0.6f);
        }

        // ---- the chains
        if (age == LAUNCH) launch();
        Location mouth = mouth(drop);
        for (Catch k : caught) chain(k, age, mouth);

        // ---- the doors slam and the gate erupts
        if (age == SLAM) {
            MFx.sound(pc, Sound.BLOCK_IRON_DOOR_CLOSE, 2f, 0.5f);
            MFx.sound(pc, Sound.BLOCK_CHAIN_BREAK, 2f, 0.5f);
        }
        if (age == BOOM - 1) MFx.sound(pc, Sound.BLOCK_ANVIL_LAND, 2f, 0.5f);
        if (age == BOOM) erupt(pc);
        if (age > BOOM) {
            if (age % 2 == 0) {
                Location sky = ground.clone().add(0, 7, 0);
                world.spawnParticle(Particle.ASH, sky, 30, 7, 2, 7, 0, null, false);
                world.spawnParticle(Particle.WHITE_ASH, sky, 10, 6, 2, 6, 0, null, false);
                MFx.fx(Particle.FALLING_LAVA, sky, 2, 5, 0);
                MFx.fx(Particle.LARGE_SMOKE, ground.clone().add(0, 0.3, 0), 2, 1.5, 0.02);
            }
            if (age == BOOM + 6) MFx.sound(ground, Sound.BLOCK_BASALT_BREAK, 1.6f, 0.4f);
            if (age == LIFE - 4) MFx.sound(ground, Sound.BLOCK_FIRE_EXTINGUISH, 1.2f, 0.6f);
        }
        return true;
    }

    /** Up to six enemies within 18 blocks of the threshold, nearest first; one chain each, launched two ticks apart. */
    private void launch() {
        List<LivingEntity> near = Targets.near(p, threshold, 18);
        for (int i = 0; i < near.size() && caught.size() < MAX_CHAINS; i++) {
            HellChain chain = HellChain.of(p, mouth(0), 14, 0.9f, true);
            if (chain.capacity() == 0) { chain.remove(); break; }
            caught.add(new Catch(near.get(i), chain, caught.size() * 2));
        }
        if (caught.isEmpty()) MFx.sound(threshold, Sound.BLOCK_CHAIN_FALL, 1.5f, 0.6f);
    }

    private void chain(Catch k, int age, Location mouth) {
        int la = age - LAUNCH - k.delay;
        if (la < 0 || !k.chain.alive()) return;
        LivingEntity v = k.v;
        if (!v.isValid() || v.isDead() || v.getWorld() != world) { k.chain.fade(4); return; }
        if (age >= BOOM) { k.chain.fade(6); return; }
        HellChain.Curve cv;
        if (la < 6) {
            double u = easeOut((la + 1) / 6.0);
            Location tip = Hellgate.lerp(mouth, MFx.center(v), u);
            cv = HellChain.span(mouth, tip, 0.2 + 0.8 * (1 - u), new Vector(0, 1.4 * (1 - u), 0));
            k.chain.twist = la * 0.6;
            MFx.fx(Particle.FLAME, tip, 1, 0.05, 0.01);
            if (la == 0) {
                MFx.sound(mouth, Sound.BLOCK_CHAIN_PLACE, 1.6f, 0.5f);
                MFx.sound(mouth, Sound.ENTITY_BLAZE_SHOOT, 0.9f, 0.5f);
            }
        } else {
            boolean boss = Moves.isBoss(v);
            cv = HellChain.wrap(mouth, v.getLocation(), v.getHeight(), Math.max(0.45, v.getWidth() * 0.75), 0.3, 1.6,
                    la * 0.3, boss ? 0.35 : 0.12);
            if (!k.bitten) {
                k.bitten = true;
                c.hit(v, Hellgate.pw() * 30 * kit.marked(v));
                kit.mark(v);
                v.setFireTicks(Math.max(v.getFireTicks(), 60));
                if (!boss) v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, false, true, true));
                MFx.flash(MFx.center(v), Hellgate.RED);
                MFx.sound(v.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1.3f, 0.7f);
                MFx.sound(v.getLocation(), Sound.ITEM_TRIDENT_HIT, 1f, 0.5f);
            }
            if (!boss && age < SLAM) {
                // dragged to the threshold; players can fight it a little
                Vector to = threshold.toVector().subtract(v.getLocation().toVector());
                if (to.lengthSquared() > 2.25) {
                    double pull = v instanceof Player ? 0.24 : 0.42;
                    v.setVelocity(to.normalize().multiply(pull).setY(Math.max(0.02, Math.min(0.2, to.getY() * 0.1 + 0.06))));
                } else v.setVelocity(v.getVelocity().multiply(0.3));
            }
            if ((age - LAUNCH) % 20 == 12 && age < SLAM) {
                c.hit(v, Hellgate.pw() * 26 * kit.marked(v));
                v.setFireTicks(Math.max(v.getFireTicks(), 40));
                MFx.fx(Particle.FLAME, MFx.center(v), 4, 0.3, 0.03);
                MFx.sound(v.getLocation(), Sound.ITEM_FIRECHARGE_USE, 0.7f, 0.6f);
            }
            if (age % 3 == 0) Hellgate.embers(cv, 2);
        }
        k.chain.pose(cv);
    }

    /** 340 power to every chained catch and everything within 9 blocks of the threshold, thrown away from the gate. */
    private void erupt(Location pc) {
        Set<LivingEntity> hit = new LinkedHashSet<>(Targets.near(p, threshold, 9));
        for (Catch k : caught) if (k.v.isValid() && !k.v.isDead() && k.v.getWorld() == world) hit.add(k.v);
        for (LivingEntity v : hit) {
            c.hit(v, Hellgate.pw() * 340);
            v.setFireTicks(Math.max(v.getFireTicks(), 100));
            Cine.knock(v, ground, 1.5, 0.9);
        }
        Cine.impact(c, threshold, 9, Hellgate.RED, Particle.FLAME, Material.MAGMA_BLOCK, 3, Sound.ENTITY_GENERIC_EXPLODE, 0.5f,
                Sound.ENTITY_WITHER_BREAK_BLOCK, 0.6f, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f);
        MFx.fx(Particle.EXPLOSION_EMITTER, threshold.clone().add(0, 1, 0), 1, 0, 0);
        world.spawnParticle(Particle.FLAME, pc, 60, 1.6, 2.6, 1.6, 0.22, null, false);
        world.spawnParticle(Particle.LAVA, threshold, 14, 3, 0.5, 3, 0, null, false);
        MFx.sound(threshold, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 2f, 0.5f);
        Cine.shake(threshold, 48, 5);
        MythicVisuals.aftermath(c, ground, 9, 40, MythicVisuals.Theme.HELL, 0);
    }

    @Override public void end() {
        for (Catch k : caught) k.chain.remove();
        for (ItemDisplay d : new ItemDisplay[]{gate, portal, doorL, doorR, rift}) MFx.remove(d);
    }
}
