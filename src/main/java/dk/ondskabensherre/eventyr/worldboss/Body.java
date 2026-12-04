package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * The display-entity body of a world boss (at most 16 block displays). Parts are boxes in blocks around the feet
 * (+Z = forward) with an animation: striding legs, arms that rise during a wind-up and slam down, flapping wings,
 * orbiting rocks/shards, a pulsing core, a slowly turning eclipse disc. Moved once per tick (client-interpolated),
 * animated every other tick. If a rig for the boss ships ({@link WbRig}), the rig engine draws the body instead and
 * the attack/phase hooks play its animations.
 */
final class Body {

    enum Anim { NONE, STRIDE_A, STRIDE_B, ARM, ARM_LOW, WING_A, WING_B, ORBIT, SPIN_Z, SPIN_Z_BACK, PULSE, BOB }

    /** A box; for ORBIT, x = orbit radius and z = phase offset; (px,py,pz) = pivot for limbs and wings. */
    record Part(BlockData block, float x, float y, float z, float w, float h, float d, Anim anim, boolean lit, boolean glow,
                float px, float py, float pz) {

        static Part of(Material m, double x, double y, double z, double w, double h, double d) {
            return new Part(m.createBlockData(), (float) x, (float) y, (float) z, (float) w, (float) h, (float) d, Anim.NONE,
                    false, false, (float) (x + w / 2), (float) (y + h), (float) (z + d / 2));
        }

        static Part of(String data, double x, double y, double z, double w, double h, double d) {
            Part p = of(Material.STONE, x, y, z, w, h, d);
            return new Part(Bukkit.createBlockData(data), p.x, p.y, p.z, p.w, p.h, p.d, p.anim, p.lit, p.glow, p.px, p.py, p.pz);
        }

        Part anim(Anim a) {
            return new Part(block, x, y, z, w, h, d, a, lit, glow, px, py, pz);
        }

        Part pivot(double ax, double ay, double az) {
            return new Part(block, x, y, z, w, h, d, anim, lit, glow, (float) ax, (float) ay, (float) az);
        }

        Part bright() {
            return new Part(block, x, y, z, w, h, d, anim, true, glow, px, py, pz);
        }

        Part glowing() {
            return new Part(block, x, y, z, w, h, d, anim, true, true, px, py, pz);
        }
    }

    private final String id;
    private final List<Part> parts;
    private WbRig rig;
    private String windupClip;
    private final Color glowColor;
    private final List<BlockDisplay> displays = new ArrayList<>();
    private final float size;
    private double phase;
    private boolean moving;
    private float windup;
    private float targetWindup;
    private double flap = 1;
    private Location last;
    private int stage;
    private float lowerWindup;
    private int shatter;
    private boolean weaponAway;
    private LivingEntity shadowBase;
    private float shadowHeight, shadowFloor;

    void stage(int value) { stage = value; rigEquipment(); }
    void lowerWindup(float value) {
        if (rig != null && id.equals("kragh")) {
            if (value > 0 && lowerWindup == 0) rig.playSpan("windup_stomp", 18);
            else if (value == 0 && lowerWindup > 0) rig.playOnce("stomp");
        }
        lowerWindup = value;
    }
    void weaponAway(boolean value) { weaponAway = value; rigEquipment(); }

    private void rigEquipment() {
        if (rig == null) return;
        if (id.equals("vespera")) {
            rig.modelScale("armor", stage < 3 ? 1 : 0);
            rig.modelScale("wing_l", stage < 3 ? .55f : 1);
            rig.modelScale("wing_r", stage < 3 ? .55f : 1);
        }
        if (id.equals("malakar")) {
            rig.modelScale("extra_l", stage >= 1 ? 1 : 0);
            rig.modelScale("extra_r", stage >= 1 ? 1 : 0);
        }
        if (id.equals("shrike_galewing")) rig.modelScale("rider", stage < 2 ? 1 : 0);
        if (!id.equals("aurelion")) return;
        rig.modelScale("weapon", stage < 2 && !weaponAway ? 1 : 0);
        rig.modelScale("shield", stage < 2 ? 1 : 0);
        rig.modelScale("blade", stage >= 2 ? 1 : 0);
    }

    private Body(String id, List<Part> parts, Color glowColor, float size) {
        this.id = id;
        this.parts = parts;
        this.glowColor = glowColor;
        this.size = size;
    }

    static Body of(String bossId, Color glow) {
        return new Body(bossId, parts(bossId), glow, bossId.equals("steam_colossus") ? 1.6f : 1f);
    }

    int count() {
        return rig != null ? rig.displays() : displays.size();
    }

    boolean rigged() {
        return rig != null;
    }

    /** Cosmetic socket follows the same animated skeleton and shadow scale as the body. */
    Location collar(Location fallback) {
        Location at = rig == null ? null : rig.bone("collar");
        return at == null ? fallback : at;
    }

    boolean valid() {
        if (rig != null) return rig.valid();
        if (displays.isEmpty()) return false;
        for (BlockDisplay d : displays) if (!d.isValid()) return false;
        return true;
    }

    /** Raises the arms (0..1) for a wind-up; 0 lets them fall back (a slam). */
    void windup(float amount) {
        if (rig != null && java.util.Set.of("glacies", "aurelion", "kragh", "twin_wardens", "steam_colossus").contains(id)) {
            if (amount > 0 && targetWindup == 0) rig.playSpan("windup_attack", 18);
            else if (amount == 0 && targetWindup > 0) rig.playOnce("attack");
        }
        targetWindup = amount;
    }

    /** Wing beat speed multiplier (diving = fast). */
    void flap(double speed) {
        flap = speed;
    }

    /** Spawns the body at {@code feet}; {@code base} is the invisible boss entity a rig attaches to. */
    void spawn(Location feet, LivingEntity boss) {
        remove();
        rig = WbRig.spawn(id, boss);
        if (rig != null) {
            last = feet.clone();
            if (!rig.valid()) {
                rig.remove();
                rig = null;
            } else {
                rigEquipment();
                roar();
                return;
            }
        }
        shadowBase = dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(boss) ? boss : null;
        if (shadowBase != null) {
            shadowFloor = (float) parts.stream().mapToDouble(Part::y).min().orElse(0);
            shadowHeight = (float) parts.stream().mapToDouble(p -> p.y() + p.h()).max().orElse(1.8) - shadowFloor;
        }
        Location base = feet.clone();
        base.setPitch(0);
        for (Part p : parts) {
            BlockDisplay d = feet.getWorld().spawn(base, BlockDisplay.class, bd -> {
                bd.setPersistent(false);
                bd.addScoreboardTag(WorldBossModule.TAG);
                bd.setBlock(shadowBase == null ? p.block() : Material.BLACKSTONE.createBlockData());
                bd.setTeleportDuration(2);
                bd.setInterpolationDuration(2);
                bd.setViewRange(8f);
                if (shadowBase != null) {
                    bd.setBrightness(new Display.Brightness(0, 0));
                    bd.setGlowing(true);
                    bd.setGlowColorOverride(Color.fromRGB(0x541B80));
                } else if (p.lit()) bd.setBrightness(new Display.Brightness(15, 15));
                if (shadowBase == null && p.glow() && glowColor != null) {
                    bd.setGlowing(true);
                    bd.setGlowColorOverride(glowColor);
                }
                bd.setTransformationMatrix(matrix(p));
            });
            displays.add(d);
        }
        last = base;
    }

    void follow(Location feet, float yaw, long tick) {
        if (rig != null) return; // the rig engine follows the base entity itself
        if (displays.isEmpty() || last == null || last.getWorld() != feet.getWorld()) return;
        double moved = last.distanceSquared(feet);
        moving = moved > 0.0016;
        phase += (moving ? 0.3 : 0.12) * flap;
        windup += (targetWindup - windup) * (targetWindup > windup ? 0.25f : 0.6f);
        Location l = feet.clone();
        l.setYaw(yaw);
        l.setPitch(0);
        if (moved > 1e-6 || Math.abs(yaw - last.getYaw()) > 0.3) {
            for (BlockDisplay d : displays) d.teleport(l);
            last = l;
        }
        if (tick % 2 != 0) return;
        for (int i = 0; i < parts.size() && i < displays.size(); i++) {
            Part p = parts.get(i);
            if (p.anim() == Anim.NONE && shatter == 0 && !id.equals("aurelion")) continue;
            BlockDisplay d = displays.get(i);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            Matrix4f transform = matrix(p);
            if (shatter > 0) {
                float a = i * 2.399f;
                transform = new Matrix4f().translate((float) Math.cos(a) * shatter * 0.06f,
                        shatter * 0.035f, (float) Math.sin(a) * shatter * 0.06f).mul(transform).scale(Math.max(0.02f, 1 - shatter / 60f));
            }
            d.setTransformationMatrix(transform);
        }
    }

    void shatter(int age) { shatter = age; }

    void remove() {
        if (rig != null) rig.remove();
        rig = null;
        for (BlockDisplay d : displays) d.remove();
        displays.clear();
    }

    // ------------------------------------------------------------------ rig animation hooks (no-ops for block bodies)

    /** An attack's telegraph starts: windup_&lt;id&gt; stretched over it, or &lt;id&gt; timed so its hit lands at the release. */
    void cast(String attack, int telegraph) {
        windupClip = null;
        if (rig == null) return;
        String clip = clip(attack);
        if (rig.has("windup_" + clip)) {
            rig.playSpan("windup_" + clip, telegraph);
            windupClip = clip;
        } else if (rig.has(clip)) rig.playOnce(clip, telegraph);
        else if (rig.has("attack")) rig.playOnce("attack", telegraph);
    }

    /** The sweep's collision rule has a matching high/low weapon pose, including the first windup. */
    void sweepStance(boolean high, int ticks) {
        if (rig == null) return;
        String clip = high ? "high_sweep" : "low_sweep";
        if (rig.has("windup_" + clip)) {
            rig.playSpan("windup_" + clip, ticks);
            windupClip = clip;
        }
    }

    /** The attack resolves now (after a windup clip the strike clip plays). */
    void release(String attack) {
        if (rig == null || windupClip == null) return;
        String clip = windupClip;
        windupClip = null;
        if (rig.has(clip)) rig.playOnce(clip);
        else if (rig.has("attack")) rig.playOnce("attack");
    }

    void phaseChange() {
        if (rig == null) return;
        if (id.equals("tidewrought_leviathan") || id.equals("ashen_colossus")) {
            rig.playOnce("phase_" + (stage + 1));
            return;
        }
        if (rig.has("phase_change")) rig.playOnce("phase_change");
        else roar();
    }

    void playClip(String clip) { if (rig != null && rig.has(clip)) rig.playOnce(clip); }

    void roar() {
        if (rig != null && rig.has("roar")) rig.playOnce("roar");
    }

    void look(Entity target) {
        if (rig != null) rig.look(target);
    }

    /** Death: a rig plays "death" and removes itself afterwards. */
    void die() {
        if (rig == null) return;
        rig.die();
    }

    private static String clip(String attack) {
        return switch (attack) {
            case "minions" -> "summon";
            default -> attack;
        };
    }

    private Matrix4f matrix(Part p) {
        float factor = 1;
        if (shadowBase != null) {
            factor = (float) dk.ondskabensherre.eventyr.mythic.ShadowStyle.size(shadowBase);
        }
        Matrix4f m = new Matrix4f().scale(size * factor);
        if (shadowBase != null) m.translate(0, -shadowFloor, 0);
        if (id.equals("aurelion") && weaponAway && p.block().getMaterial() == Material.END_ROD) return m.scale(0);
        // Aurelion visibly abandons his shield and exchanges the spear for a broad two-handed blade.
        if (id.equals("aurelion") && stage >= 2 && p.block().getMaterial() == Material.RAW_GOLD_BLOCK) return m.scale(0);
        switch (p.anim()) {
            case STRIDE_A, STRIDE_B -> {
                float a = moving ? (float) Math.sin(phase) * 0.45f * (p.anim() == Anim.STRIDE_A ? 1 : -1) : 0f;
                m.translate(p.px(), p.py(), p.pz()).rotateX(a).translate(-p.px(), -p.py(), -p.pz());
                m.translate(p.x(), p.y(), p.z());
            }
            case ARM, ARM_LOW -> {
                float w = p.anim() == Anim.ARM_LOW ? lowerWindup : windup;
                float swing = moving ? (float) Math.sin(phase * (p.anim() == Anim.ARM_LOW ? 1.4 : 1) + (p.x() < 0 ? 0 : Math.PI)) * 0.35f : 0f;
                float a = swing * (1 - w) - w * 2.3f;
                m.translate(p.px(), p.py(), p.pz()).rotateX(a).translate(-p.px(), -p.py(), -p.pz());
                m.translate(p.x(), p.y(), p.z());
            }
            case WING_A, WING_B -> {
                float a = (float) Math.sin(phase * 1.6) * 0.55f;
                m.translate(p.px(), p.py(), p.pz()).rotateZ(p.anim() == Anim.WING_A ? a : -a).translate(-p.px(), -p.py(), -p.pz());
                m.translate(p.x(), p.y(), p.z());
            }
            case ORBIT -> {
                double t = phase * 0.5 + p.z();
                float ox = (float) (Math.cos(t) * p.x()), oz = (float) (Math.sin(t) * p.x());
                float oy = p.y() + (float) Math.sin(t * 2) * 0.3f;
                m.translate(ox, oy, oz).rotateY((float) t).rotateX((float) t * 0.7f).translate(-p.w() / 2, -p.h() / 2, -p.d() / 2);
            }
            case SPIN_Z, SPIN_Z_BACK -> {
                float a = (float) (phase * 0.25) * (p.anim() == Anim.SPIN_Z ? 1 : -1);
                float cx = p.x() + p.w() / 2, cy = p.y() + p.h() / 2, cz = p.z() + p.d() / 2;
                m.translate(cx, cy, cz).rotateZ(a + (float) Math.PI / 4).translate(-p.w() / 2, -p.h() / 2, -p.d() / 2);
            }
            case PULSE -> {
                float s = 1f + (float) Math.sin(phase * 1.4) * 0.09f + windup * 0.2f;
                if (id.equals("aurelion") && p.z() < -0.6) s += stage * 0.09f;
                float cx = p.x() + p.w() / 2, cy = p.y() + p.h() / 2, cz = p.z() + p.d() / 2;
                m.translate(cx, cy, cz).scale(s).translate(-p.w() / 2, -p.h() / 2, -p.d() / 2);
            }
            case BOB -> m.translate(p.x(), p.y() + (float) Math.sin(phase * 0.5) * 0.15f, p.z());
            default -> m.translate(p.x(), p.y(), p.z());
        }
        float blade = id.equals("aurelion") && stage >= 2 && p.block().getMaterial() == Material.END_ROD ? 4 : 1;
        return m.scale(p.w() * blade, p.h(), p.d());
    }

    // ------------------------------------------------------------------ models

    private static List<Part> parts(String id) {
        return switch (id) {
            case "aurelion" -> warrior(true);
            case "kragh" -> warrior(false);
            case "twin_wardens", "glacies", "steam_colossus" -> knight(id);
            case "kaelthyr" -> List.of(
                    Part.of(Material.GRAY_WOOL, -1.0, 0.2, -2.0, 2.0, 1.4, 4.0),
                    Part.of(Material.LIGHT_GRAY_WOOL, -0.8, 0.0, 0.8, 1.6, 1.0, 1.6),
                    Part.of(Material.GRAY_CONCRETE, -0.6, 0.9, 2.0, 1.2, 1.0, 1.2).anim(Anim.BOB),
                    Part.of(Material.GOLD_BLOCK, -0.2, 1.05, 3.2, 0.4, 0.35, 0.8).anim(Anim.BOB),
                    Part.of(Material.SEA_LANTERN, -0.62, 1.45, 2.6, 1.24, 0.18, 0.18).glowing().anim(Anim.BOB),
                    Part.of("minecraft:waxed_oxidized_lightning_rod[facing=up]", -0.55, 1.85, 2.2, 0.3, 0.9, 0.3).bright().anim(Anim.BOB),
                    Part.of("minecraft:waxed_oxidized_lightning_rod[facing=up]", -0.15, 1.85, 2.0, 0.3, 1.2, 0.3).bright().anim(Anim.BOB),
                    Part.of("minecraft:waxed_oxidized_lightning_rod[facing=up]", 0.25, 1.85, 2.2, 0.3, 0.9, 0.3).bright().anim(Anim.BOB),
                    Part.of(Material.LIGHT_GRAY_WOOL, 1.0, 0.9, -1.4, 2.6, 0.2, 2.4).anim(Anim.WING_A).pivot(1.0, 1.0, 0),
                    Part.of(Material.WHITE_WOOL, 3.6, 0.92, -1.7, 2.8, 0.15, 2.0).anim(Anim.WING_A).pivot(1.0, 1.0, 0),
                    Part.of(Material.LIGHT_GRAY_WOOL, -3.6, 0.9, -1.4, 2.6, 0.2, 2.4).anim(Anim.WING_B).pivot(-1.0, 1.0, 0),
                    Part.of(Material.WHITE_WOOL, -6.4, 0.92, -1.7, 2.8, 0.15, 2.0).anim(Anim.WING_B).pivot(-1.0, 1.0, 0),
                    Part.of(Material.LIGHT_GRAY_WOOL, -0.7, 0.4, -3.8, 1.4, 0.2, 1.9).anim(Anim.BOB),
                    Part.of(Material.LIGHT_BLUE_STAINED_GLASS, -0.5, -0.45, -0.6, 1.0, 1.0, 1.0).glowing().anim(Anim.PULSE),
                    Part.of(Material.GOLD_BLOCK, -0.6, -0.5, 0.3, 0.3, 0.55, 0.3),
                    Part.of(Material.GOLD_BLOCK, 0.3, -0.5, 0.3, 0.3, 0.55, 0.3));
            case "gorrmoth" -> List.of(
                    Part.of(Material.BASALT, -1.4, 0, -0.6, 1.0, 1.8, 1.2).anim(Anim.STRIDE_A),
                    Part.of(Material.BASALT, 0.4, 0, -0.6, 1.0, 1.8, 1.2).anim(Anim.STRIDE_B),
                    Part.of(Material.BLACKSTONE, -1.8, 1.6, -1.2, 3.6, 2.2, 2.4),
                    Part.of(Material.MAGMA_BLOCK, -1.2, 1.8, 1.15, 2.4, 1.4, 0.15).bright().anim(Anim.PULSE),
                    Part.of(Material.POLISHED_BASALT, -1.6, 3.7, -1.4, 3.2, 0.6, 2.2),
                    Part.of(Material.GILDED_BLACKSTONE, -0.8, 3.2, 1.0, 1.6, 1.3, 1.4),
                    Part.of(Material.MAGMA_BLOCK, -0.6, 3.05, 2.35, 1.2, 0.35, 0.15).bright(),
                    Part.of(Material.SHROOMLIGHT, -0.6, 3.95, 2.38, 1.2, 0.2, 0.04).glowing(),
                    Part.of(Material.BASALT, -1.0, 4.4, 1.4, 0.3, 0.9, 0.3),
                    Part.of(Material.BASALT, 0.7, 4.4, 1.4, 0.3, 0.9, 0.3),
                    Part.of(Material.NETHERRACK, -2.8, 1.0, -0.5, 1.0, 2.8, 1.0).anim(Anim.ARM).pivot(-2.3, 3.8, 0),
                    Part.of(Material.NETHERRACK, 1.8, 1.0, -0.5, 1.0, 2.8, 1.0).anim(Anim.ARM).pivot(2.3, 3.8, 0),
                    Part.of(Material.MAGMA_BLOCK, -2.9, 0.4, -0.6, 1.2, 0.8, 1.2).bright().anim(Anim.ARM).pivot(-2.3, 3.8, 0),
                    Part.of(Material.MAGMA_BLOCK, 1.7, 0.4, -0.6, 1.2, 0.8, 1.2).bright().anim(Anim.ARM).pivot(2.3, 3.8, 0),
                    Part.of(Material.ORANGE_STAINED_GLASS, -1.0, 4.3, -0.8, 0.5, 0.5, 0.5).bright().anim(Anim.PULSE),
                    Part.of(Material.ORANGE_STAINED_GLASS, 0.5, 4.3, -0.4, 0.5, 0.5, 0.5).bright().anim(Anim.PULSE));
            case "nocthera" -> List.of(
                    Part.of(Material.BLACK_CONCRETE, -1.1, 0, -1.1, 2.2, 1.4, 2.2).anim(Anim.BOB),
                    Part.of(Material.BLACK_CONCRETE, -0.85, 1.4, -0.85, 1.7, 1.4, 1.7).anim(Anim.BOB),
                    Part.of(Material.OBSIDIAN, -0.7, 2.8, -0.55, 1.4, 1.3, 1.1).anim(Anim.BOB),
                    Part.of(Material.OBSIDIAN, -0.45, 4.1, -0.45, 0.9, 0.9, 0.9).anim(Anim.BOB),
                    Part.of(Material.AMETHYST_BLOCK, -0.35, 4.45, 0.46, 0.7, 0.14, 0.03).glowing().anim(Anim.BOB),
                    Part.of(Material.BLACK_CONCRETE, -1.35, 2.9, -0.2, 0.5, 1.0, 0.6).anim(Anim.ARM).pivot(-0.9, 3.9, 0.1),
                    Part.of(Material.BLACK_CONCRETE, 0.85, 2.9, -0.2, 0.5, 1.0, 0.6).anim(Anim.ARM).pivot(0.9, 3.9, 0.1),
                    Part.of(Material.AMETHYST_BLOCK, -1.4, 2.5, -0.1, 0.4, 0.4, 0.4).glowing().anim(Anim.ARM).pivot(-0.9, 3.9, 0.1),
                    Part.of(Material.AMETHYST_BLOCK, 1.0, 2.5, -0.1, 0.4, 0.4, 0.4).glowing().anim(Anim.ARM).pivot(0.9, 3.9, 0.1),
                    Part.of(Material.GOLD_BLOCK, -1.5, 3.4, -1.1, 3.0, 3.0, 0.05).bright().anim(Anim.SPIN_Z_BACK),
                    Part.of(Material.BLACK_CONCRETE, -1.3, 3.6, -1.0, 2.6, 2.6, 0.12).anim(Anim.SPIN_Z),
                    Part.of(Material.CRYING_OBSIDIAN, 2.4, 3.0, 0, 0.45, 0.45, 0.45).bright().anim(Anim.ORBIT),
                    Part.of(Material.CRYING_OBSIDIAN, 2.4, 3.0, 3.14, 0.45, 0.45, 0.45).bright().anim(Anim.ORBIT),
                    Part.of(Material.GOLD_BLOCK, 2.9, 2.0, 1.57, 0.3, 0.3, 0.3).bright().anim(Anim.ORBIT),
                    Part.of(Material.GOLD_BLOCK, 2.9, 2.0, 4.71, 0.3, 0.3, 0.3).bright().anim(Anim.ORBIT));
            default -> List.of(
                    Part.of(Material.TUFF, -1.3, 0, -0.6, 1.0, 2.2, 1.2).anim(Anim.STRIDE_A),
                    Part.of(Material.TUFF, 0.3, 0, -0.6, 1.0, 2.2, 1.2).anim(Anim.STRIDE_B),
                    Part.of(Material.STONE, -1.5, 2.0, -0.8, 3.0, 0.8, 1.6),
                    Part.of(Material.MOSSY_COBBLESTONE, -1.8, 2.7, -1.0, 3.6, 2.0, 2.0),
                    Part.of(Material.VERDANT_FROGLIGHT, -0.45, 3.3, 0.95, 0.9, 0.9, 0.15).glowing().anim(Anim.PULSE),
                    Part.of(Material.GRASS_BLOCK, -2.0, 4.6, -1.1, 4.0, 0.5, 2.2),
                    Part.of(Material.CHISELED_STONE_BRICKS, -0.7, 5.0, -0.7, 1.4, 1.2, 1.4),
                    Part.of(Material.PEARLESCENT_FROGLIGHT, -0.5, 5.45, 0.7, 1.0, 0.22, 0.04).glowing(),
                    Part.of(Material.STONE_BRICKS, -2.9, 2.2, -0.5, 1.0, 2.6, 1.0).anim(Anim.ARM).pivot(-2.4, 4.8, 0),
                    Part.of(Material.STONE_BRICKS, 1.9, 2.2, -0.5, 1.0, 2.6, 1.0).anim(Anim.ARM).pivot(2.4, 4.8, 0),
                    Part.of(Material.FLOWERING_AZALEA, 1.0, 5.1, -0.6, 0.8, 0.8, 0.8),
                    Part.of(Material.COBBLESTONE, 3.4, 4.0, 0, 0.6, 0.6, 0.6).anim(Anim.ORBIT),
                    Part.of(Material.MOSSY_COBBLESTONE, 3.4, 4.2, 2.1, 0.7, 0.7, 0.7).anim(Anim.ORBIT),
                    Part.of(Material.GRASS_BLOCK, 3.4, 3.8, 4.2, 0.5, 0.5, 0.5).anim(Anim.ORBIT));
        };
    }

    /** Compact paired bodies leave six displays for the chain and attack props. */
    private static List<Part> knight(String id) {
        Material armor = id.equals("glacies") ? Material.BLUE_ICE : id.equals("steam_colossus") ? Material.IRON_BLOCK : Material.NETHERITE_BLOCK;
        Material core = id.equals("glacies") ? Material.SEA_LANTERN : Material.SHROOMLIGHT;
        return List.of(
                Part.of(armor, -0.8, 0, -0.4, 0.65, 1.6, 0.8).anim(Anim.STRIDE_A),
                Part.of(armor, 0.15, 0, -0.4, 0.65, 1.6, 0.8).anim(Anim.STRIDE_B),
                Part.of(armor, -1, 1.5, -0.55, 2, 1.5, 1.1),
                Part.of(armor, -0.6, 3, -0.5, 1.2, 1, 1),
                Part.of(core, -0.5, 3.5, 0.5, 1, 0.12, 0.05).glowing(),
                Part.of(armor, -1.55, 1.5, -0.4, 0.5, 1.6, 0.8).anim(Anim.ARM),
                Part.of(armor, 1.05, 1.5, -0.4, 0.5, 1.6, 0.8).anim(Anim.ARM),
                Part.of(core, 1.2, 0.7, 0.5, 0.2, 2.5, 0.3).bright().anim(Anim.ARM).pivot(1.3, 3.1, 0),
                Part.of(core, -0.35, 1.9, 0.55, 0.7, 0.7, 0.1).glowing().anim(Anim.PULSE));
    }

    /** Human face, kilt, carried weapons and segmented round halo; no bird mask. */
    private static List<Part> warrior(boolean sun) {
        List<Part> out = new ArrayList<>();
        Material armor = sun ? Material.GOLD_BLOCK : Material.NETHERITE_BLOCK;
        out.add(Part.of(armor, -0.65, 0, -0.3, 0.55, 1.25, 0.6).anim(Anim.STRIDE_A));
        out.add(Part.of(armor, 0.1, 0, -0.3, 0.55, 1.25, 0.6).anim(Anim.STRIDE_B));
        out.add(Part.of(sun ? Material.WHITE_CONCRETE : Material.RED_NETHER_BRICKS, -0.8, 1.05, -0.5, 1.6, 0.85, 1));
        out.add(Part.of(armor, -0.85, 1.8, -0.45, 1.7, 1.3, 0.9));
        out.add(Part.of(sun ? Material.SMOOTH_SANDSTONE : Material.POLISHED_BLACKSTONE, -0.46, 3.1, -0.38, 0.92, 0.85, 0.76));
        out.add(Part.of(sun ? Material.SHROOMLIGHT : Material.REDSTONE_BLOCK, -0.35, 3.52, 0.39, 0.7, 0.1, 0.03).glowing().anim(Anim.PULSE));
        for (int side : new int[]{-1, 1}) {
            out.add(Part.of(armor, side < 0 ? -1.3 : 0.85, 1.9, -0.25, 0.45, 1.3, 0.5).anim(Anim.ARM).pivot(side, 3, 0));
        }
        if (sun) {
            out.add(Part.of(Material.END_ROD, 1.14, 0.7, 0.3, 0.16, 3.6, 0.16).bright().anim(Anim.ARM).pivot(1, 3, 0));
            // Stepped circular silhouette, carried by the left arm.
            out.add(Part.of(Material.RAW_GOLD_BLOCK, -1.65, 1.85, 0.35, 1.3, 0.7, 0.14).bright().anim(Anim.ARM).pivot(-1, 3, 0));
            out.add(Part.of(Material.RAW_GOLD_BLOCK, -1.35, 1.55, 0.35, 0.7, 1.3, 0.14).bright().anim(Anim.ARM).pivot(-1, 3, 0));
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                out.add(Part.of(Material.GOLD_BLOCK, Math.cos(a) * 1.05 - 0.22, 3.5 + Math.sin(a) * 1.05 - 0.22, -0.7,
                        0.44, 0.44, 0.12).glowing().anim(Anim.PULSE));
            }
        } else {
            for (int side : new int[]{-1, 1}) out.add(Part.of(armor, side < 0 ? -1.55 : 1.1, 1.25, -0.4, 0.45, 1.1, 0.5)
                    .anim(Anim.ARM_LOW).pivot(side * 1.2, 2.3, 0));
            out.add(Part.of(Material.IRON_BLOCK, 1.05, 0.7, 0.35, 0.18, 2.3, 0.3).anim(Anim.ARM).pivot(1, 3, 0));
            out.add(Part.of(Material.RAW_IRON_BLOCK, -1.65, 1.6, 0.4, 1.2, 1.2, 0.15).anim(Anim.ARM).pivot(-1, 3, 0));
            out.add(Part.of(Material.POLISHED_BASALT, 1.2, 0.5, 0.3, 0.15, 1.8, 0.2).anim(Anim.ARM_LOW).pivot(1.2, 2.3, 0));
            out.add(Part.of(Material.IRON_BLOCK, 0.9, 0.5, 0.3, 0.85, 0.65, 0.6).anim(Anim.ARM_LOW).pivot(1.2, 2.3, 0));
            out.add(Part.of(Material.POLISHED_BASALT, -1.4, 0.5, 0.3, 0.15, 1.8, 0.2).anim(Anim.ARM_LOW).pivot(-1.2, 2.3, 0));
            out.add(Part.of(Material.IRON_BLOCK, -1.7, 1.5, 0.3, 0.75, 0.85, 0.15).anim(Anim.ARM_LOW).pivot(-1.2, 2.3, 0));
        }
        return List.copyOf(out);
    }
}
