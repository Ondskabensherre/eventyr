package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Uplink optics only. Gameplay timing and damage remain in Heliarch; every animation has a caster lifetime. */
final class HeliarchFx {
    private HeliarchFx() {}

    static final int CYAN = 0x5FE3FF, GOLD = 0xFFD382, RED = 0xFF2B2B;
    private static final Material[] LAYERS = {Material.BLACK_CONCRETE, Material.CYAN_STAINED_GLASS, Material.WHITE_CONCRETE};
    private static final float[] WIDTHS = {0.95f, 1.25f, 0.35f};

    static void muzzle(Player p, boolean heavy) {
        Location at = MFx.hand(p).add(0, 0.35, 0).add(p.getEyeLocation().getDirection().multiply(0.6));
        MFx.fx(Particle.END_ROD, at, heavy ? 6 : 3, 0.035, heavy ? 0.12 : 0.06);
        MFx.dust(at, GOLD, heavy ? 1.2f : 0.7f, 2, 0.025);
    }

    /** Immediate trigger cue; gathers at the muzzle during the existing four/seven tick windup. */
    static void prime(Player p, boolean heavy) {
        MFx.start(p, age -> {
            if (age >= (heavy ? 7 : 4)) return false;
            Location at = MFx.hand(p).add(0, 0.35, 0).add(p.getEyeLocation().getDirection().multiply(0.6));
            MFx.dust(at, age % 2 == 0 ? CYAN : GOLD, 0.45f + age * 0.06f, 1, 0.01);
            return true;
        });
    }

    /** Crisp fixed-world tracer, visible on the firing frame; no delayed grow-from-a-dot phase. */
    static void tracer(Cine.Cast c, Location from, Location to, boolean heavy) {
        Vector delta = to.toVector().subtract(from.toVector());
        float length = (float) delta.length();
        if (length < 0.01f || from.getWorld() != to.getWorld() || c.cancelled
                || !c.p.isOnline() || c.p.isDead() || !from.isChunkLoaded() || !to.isChunkLoaded()) return;
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1),
                new Vector3f((float) delta.getX(), (float) delta.getY(), (float) delta.getZ()).normalize());
        List<BlockDisplay> props = new ArrayList<>();
        try {
            for (int i = 0; i < LAYERS.length; i++) {
                BlockDisplay d = layer(c, from, LAYERS[i]);
                if (d == null) break;
                props.add(d);
                d.setDisplayWidth(length * 2 + 2);
                d.setDisplayHeight(length * 2 + 2);
            }
            tracerPose(props, q, length, heavy ? 0.26f : 0.12f);
        } catch (RuntimeException e) { release(c, props); throw e; }
        MFx.start(c.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                int life = heavy ? 6 : 4;
                if (c.cancelled || age >= life || !from.isChunkLoaded() || !to.isChunkLoaded()) return false;
                float fade = age < 2 ? 1 : (life - age) / (float) (life - 2);
                float width = (heavy ? 0.26f : 0.12f) * fade;
                tracerPose(props, q, length, width);
                return true;
            }
            @Override public void end() { release(c, props); }
        });
    }

    private static void tracerPose(List<BlockDisplay> props, Quaternionf q, float length, float width) {
        for (int i = 0; i < props.size(); i++) {
            float w = width * WIDTHS[i];
            Vector3f off = q.transform(new Vector3f(-w / 2, -w / 2, 0));
            if (i == 0) off.add(q.transform(new Vector3f(width * 0.7f, width * 0.7f, 0)));
            MFx.shape(props.get(i), off, q, new Vector3f(w, w, length), 1);
        }
    }

    /** Three deliberate layers: offset dark twin, cyan sheath and a fine white core. */
    static void orbital(Cine.Cast c, Location at, double radius) {
        if (c.cancelled || !c.p.isOnline() || c.p.isDead() || !at.isChunkLoaded()) return;
        Location base = MFx.flat0(at);
        float height = (float) Math.max(1, at.getWorld().getMaxHeight() - at.getY());
        float width = (float) Math.min(0.9, radius * 0.22);
        List<BlockDisplay> props = new ArrayList<>();
        try {
            for (Material material : LAYERS) {
                BlockDisplay d = layer(c, base, material);
                if (d == null) break;
                props.add(d);
                d.setDisplayHeight(height * 2 + 4);
                d.setDisplayWidth(width * 5 + 4);
            }
            orbitalPose(props, width, height, 1);
        } catch (RuntimeException e) { release(c, props); throw e; }
        MFx.start(c.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (c.cancelled || age >= 12 || !base.isChunkLoaded()) return false;
                float fade = age < 6 ? 1 : (12 - age) / 6f;
                float pulse = (float) (1 + Math.sin(age * 0.9) * 0.14) * fade;
                orbitalPose(props, width, height, pulse);
                if (age % 2 == 0) {
                    // Two rings descend along the actual sky column; a small contact ring expands below them.
                    for (int ring = 0; ring < 2; ring++) {
                        double y = height * (1 - ((age + ring * 6) % 12) / 12.0);
                        MFx.ring(base.clone().add(0, y, 0), width * 1.8, 12,
                                l -> MFx.dust(l, GOLD, 0.9f, 1, 0));
                    }
                    MFx.ring(base.clone().add(0, 0.12, 0), radius * (0.3 + age / 12.0), 20,
                            l -> MFx.dust(l, CYAN, 1.1f * fade, 1, 0));
                }
                return true;
            }
            @Override public void end() { release(c, props); }
        });
    }

    private static void orbitalPose(List<BlockDisplay> props, float width, float height, float pulse) {
        for (int i = 0; i < props.size(); i++) {
            float w = width * WIDTHS[i] * pulse;
            Quaternionf q = new Quaternionf().rotateY(i == 1 ? (float) Math.PI / 4 : 0);
            Vector3f off = q.transform(new Vector3f(-w / 2, 0, -w / 2));
            if (i == 0) off.add(width * 0.65f * pulse, 0, width * 0.65f * pulse);
            MFx.shape(props.get(i), off, q, new Vector3f(w, height, w), 1);
        }
    }

    private static BlockDisplay layer(Cine.Cast c, Location at, Material material) {
        if (!c.reserveDisplay()) return null;
        try {
            return MFx.own(c.p, MFx.spawn(MFx.flat0(at), BlockDisplay.class, d -> {
                d.setBlock(material.createBlockData());
                d.setBillboard(Display.Billboard.FIXED);
                d.setBrightness(new Display.Brightness(material == Material.BLACK_CONCRETE ? 0 : 15,
                        material == Material.BLACK_CONCRETE ? 0 : 15));
                d.setViewRange(3f);
                d.setShadowRadius(0);
                d.setShadowStrength(0);
                d.setInterpolationDuration(1);
            }));
        } catch (RuntimeException e) { c.releaseDisplay(); throw e; }
    }

    private static void release(Cine.Cast c, List<BlockDisplay> props) {
        for (BlockDisplay d : props) { MFx.remove(d); c.releaseDisplay(); }
        props.clear();
    }

    /** Bounded particles for both block and entity contacts, including shots that miss living targets. */
    static void contact(Cine.Cast c, Location at, double radius, boolean orbital, boolean heavy) {
        MFx.flash(at, CYAN);
        MFx.fx(Particle.ELECTRIC_SPARK, at, heavy ? 16 : 7, 0.12, heavy ? 0.18 : 0.09);
        MFx.fx(Particle.END_ROD, at, heavy ? 8 : 3, 0.06, 0.1);
        MFx.sound(at, orbital ? Sound.ITEM_TRIDENT_THUNDER : Sound.BLOCK_AMETHYST_BLOCK_HIT, orbital ? 1.4f : 0.6f, orbital ? 1.6f : 2f);
        MFx.sound(at, orbital ? Sound.ENTITY_GENERIC_EXPLODE : heavy ? Sound.ENTITY_WARDEN_SONIC_BOOM : Sound.ENTITY_SHULKER_BULLET_HIT,
                orbital ? 1.2f : 0.55f, heavy ? 1.4f : 1.8f);
        MFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, orbital ? 0.7f : 0.35f, 1.8f);
        MFx.start(c.p, age -> {
            if (c.cancelled || age >= (orbital ? 26 : heavy ? 20 : 10) || !at.isChunkLoaded()) return false;
            if (age < 8 && age % 2 == 0) MFx.ring(at, radius * (age + 1) / 8, 16,
                    l -> MFx.dust(l, age < 4 ? GOLD : CYAN, 0.8f, 1, 0));
            if (age % 4 == 0) MFx.fx(orbital ? Particle.SMOKE : Particle.ELECTRIC_SPARK, at, 3, radius * 0.2, 0.01);
            if (age == 8) MFx.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 0.45f, orbital ? 0.8f : 1.8f);
            return true;
        });
    }

    /** Each marker expires at its own firing slot instead of lingering after the corresponding impact. */
    static void telegraph(Cine.Cast c, Supplier<Location> target, double radius, int life, int index) {
        MFx.start(c.p, age -> {
            if (c.cancelled || age >= life) return false;
            Location at = target.get();
            if (at == null || at.getWorld() != c.p.getWorld() || !at.isChunkLoaded()) return false;
            if (age % 3 == 0) {
                MFx.ring(at.clone().add(0, 0.12, 0), radius, 24, l -> MFx.dust(l, RED, 0.85f, 1, 0));
                double r = radius * (1 - age / (double) life);
                for (int i = 0; i < LAYERS.length; i++) {
                    double a = i * Math.PI / 2;
                    MFx.dust(at.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r), GOLD, 1f, 1, 0);
                }
            }
            if (age == life - 3) MFx.sound(at, Sound.BLOCK_NOTE_BLOCK_BIT, 0.6f, 1.4f + index * 0.08f);
            return true;
        });
    }

    /** Caster-only brackets contract around the moving victim during the unchanged five-tick acquisition. */
    static void lock(Player p, LivingEntity t) {
        MFx.start(p, age -> {
            if (age >= 5 || !t.isValid() || t.isDead() || t.getWorld() != p.getWorld()) return false;
            Location at = MFx.center(t);
            Vector forward = at.toVector().subtract(p.getEyeLocation().toVector());
            if (forward.lengthSquared() < 0.0001) return false;
            forward.normalize();
            Vector right = forward.clone().crossProduct(new Vector(0, 1, 0));
            if (right.lengthSquared() < 0.0001) right = new Vector(1, 0, 0);
            right.normalize();
            Vector up = right.clone().crossProduct(forward).normalize();
            double radius = Math.max(0.45, t.getWidth()) + (5 - age) * 0.16;
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(age < 4 ? GOLD : RED), 0.8f);
            for (int x : new int[]{-1, 1}) for (int y : new int[]{-1, 1}) for (int j = 0; j < 3; j++) {
                Location dot = at.clone().add(right.clone().multiply(x * radius)).add(up.clone().multiply(y * radius));
                dot.add((j == 1 ? right : up).clone().multiply(j == 0 ? 0 : -0.14 * (j == 1 ? x : y)));
                p.spawnParticle(Particle.DUST, dot, 1, 0, 0, 0, 0, dust, true);
            }
            ActionBar.message(p, Component.text("DESIGNATOR " + (age + 1) * 20 + "%", TextColor.color(age < 4 ? GOLD : RED)), 6);
            return true;
        });
    }
}
