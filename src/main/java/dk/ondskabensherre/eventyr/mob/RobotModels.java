package dk.ondskabensherre.eventyr.mob;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.mob.Rig.Anim;
import dk.ondskabensherre.eventyr.mob.Rig.Part;
import dk.ondskabensherre.eventyr.rig.RigModule;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.List;
import java.util.Map;

/**
 * Bodies of mobs. A mob whose id has a rig file (src/main/resources/rigs/&lt;id&gt;.json) is an invisible base under
 * that skeletal rig, casting its abilities through the rig's clips; robots without a rig fall back to the old
 * block-display bodies below (model units at scale 1, origin = feet, +Z forward; at most 8 parts).
 */
final class RobotModels {
    private RobotModels() {}

    /** Max wind-up of a mob ability clip before the ability fires (ticks). */
    private static final int MAX_WINDUP = 30;

    /** True if mob {@code id} is drawn by a rig. */
    static boolean rigged(String id) {
        return RigModule.exists(id);
    }

    /**
     * Keeps a mob's rig alive: returns {@code current} while it is valid, otherwise attaches a fresh rig if one
     * exists for {@code id} (e.g. after a rig reload or a rig engine restart), else null. {@code glowHex} becomes the
     * rig's outline (ghosts, glowing mobs) instead of the invisible base's own glow.
     */
    static dk.ondskabensherre.eventyr.rig.Rig skin(dk.ondskabensherre.eventyr.rig.Rig current, LivingEntity e, String id, String glowHex) {
        if (current != null && current.valid()) return current;
        RigModule m = RigModule.get();
        if (m == null || !m.has(id) || !e.isValid() || e.isDead()) return null;
        dk.ondskabensherre.eventyr.rig.Rig r = m.spawn(id, e);
        if (r == null) return null;
        Color c = MobModule.color(glowHex);
        if (c != null) r.outline(c.asRGB());
        e.setGlowing(false);
        return r;
    }

    /**
     * Uses mob ability {@code a} on {@code target}, through the rig when there is one: with a clip named after the
     * ability the mob winds up (at most 1.5 s) and the ability fires on the clip's impact (re-aimed at the target);
     * otherwise it fires now and the clip (or the generic "attack" swing) plays along. True if it was used or is
     * now winding up. A clip that shrinks the mob away (blink, burrow) may interrupt the generic melee swing, so the
     * ability always fires on the clip's hit while the mob is gone; the clip of an ability that lasts ("whirlwind",
     * "magnet", "shield"... with a "duration") repeats its active part for that long.
     */
    static boolean cast(dk.ondskabensherre.eventyr.rig.Rig skin, LivingEntity e, MobAbility a, LivingEntity target) {
        AbilityModule abilities = AbilityModule.get();
        boolean rig = skin != null && skin.valid() && !skin.dying();
        int active = rig && skin.has(a.id) ? dk.ondskabensherre.eventyr.rig.Rig.activeTicks(a.id, a.num("duration", 0)) : 0;
        boolean free = rig && (!skin.busy() || skin.vanishes(a.id) && "attack".equals(skin.current()));
        if (rig && skin.has(a.id) && free) {
            float impact = skin.impactTick(a.id);
            if (impact > 0 && abilities.hasHandler(a.ref()) && abilities.cooldownLeft(e, "_:" + a.id) <= 0) {
                skin.look(target);
                return skin.playOnce(a.id, Math.max(1, Math.min(MAX_WINDUP, Math.round(impact))), active, () -> {
                    skin.look((Entity) null);
                    if (!e.isValid() || e.isDead() || !target.isValid() || target.isDead() || target.getWorld() != e.getWorld()) return;
                    MobModule.face(e, target.getLocation().add(0, target.getHeight() / 2, 0));
                    abilities.fire(e, a.ref(), "mob", null, null, target, null, null);
                });
            }
        }
        boolean used = abilities.fire(e, a.ref(), "mob", null, null, target, null, null);
        if (used && rig) {
            if (skin.has(a.id)) {
                if (active > 0) skin.playFor(a.id, active);
                else skin.playOnce(a.id);
            } else if (!skin.busy() && skin.has("attack")) skin.playOnce("attack");
        }
        return used;
    }

    static final Map<String, List<Part>> MODELS = Map.of(
            "scrap_crawler", List.of(
                    Part.of(Material.CUT_COPPER, -0.28, 0.10, -0.35, 0.56, 0.22, 0.70),
                    Part.of(Material.EXPOSED_CUT_COPPER, -0.22, 0.32, -0.28, 0.44, 0.06, 0.50),
                    Part.of("minecraft:observer[facing=south]", -0.15, 0.12, 0.30, 0.30, 0.20, 0.20),
                    Part.of(Material.REDSTONE_BLOCK, -0.06, 0.20, 0.50, 0.12, 0.05, 0.02).glowing(),
                    Part.of(Material.POLISHED_BLACKSTONE, -0.36, 0, 0.15, 0.08, 0.18, 0.08).anim(Anim.SWING_A),
                    Part.of(Material.POLISHED_BLACKSTONE, 0.28, 0, 0.15, 0.08, 0.18, 0.08).anim(Anim.SWING_B),
                    Part.of(Material.POLISHED_BLACKSTONE, -0.36, 0, -0.25, 0.08, 0.18, 0.08).anim(Anim.SWING_B),
                    Part.of(Material.POLISHED_BLACKSTONE, 0.28, 0, -0.25, 0.08, 0.18, 0.08).anim(Anim.SWING_A)),
            "welder_drone", List.of(
                    Part.of(Material.CUT_COPPER, -0.22, 0.25, -0.22, 0.44, 0.36, 0.44),
                    Part.of(Material.EXPOSED_CUT_COPPER, -0.25, 0.38, -0.25, 0.50, 0.10, 0.50),
                    Part.of(Material.IRON_BLOCK, -0.03, 0.61, -0.03, 0.06, 0.10, 0.06),
                    Part.of(Material.IRON_BLOCK, -0.45, 0.71, -0.04, 0.90, 0.03, 0.08).anim(Anim.SPIN),
                    Part.of(Material.IRON_BLOCK, -0.04, 0.71, -0.45, 0.08, 0.03, 0.90).anim(Anim.SPIN),
                    Part.of(Material.POLISHED_DEEPSLATE, -0.04, 0.20, 0.18, 0.08, 0.08, 0.25),
                    Part.of(Material.SHROOMLIGHT, -0.05, 0.19, 0.42, 0.10, 0.10, 0.08).glowing(),
                    Part.of(Material.SEA_LANTERN, -0.12, 0.42, 0.22, 0.24, 0.08, 0.02).bright()),
            "foundry_sentinel", List.of(
                    Part.of(Material.POLISHED_BLACKSTONE, -0.45, 0, -0.18, 0.32, 1.00, 0.36).anim(Anim.SWING_A),
                    Part.of(Material.POLISHED_BLACKSTONE, 0.13, 0, -0.18, 0.32, 1.00, 0.36).anim(Anim.SWING_B),
                    Part.of(Material.IRON_BLOCK, -0.60, 0.95, -0.35, 1.20, 0.95, 0.70),
                    Part.of(Material.MAGMA_BLOCK, -0.30, 1.30, 0.35, 0.60, 0.35, 0.04).glowing(),
                    Part.of("minecraft:observer[facing=south]", -0.25, 1.90, -0.22, 0.50, 0.42, 0.45),
                    Part.of(Material.REDSTONE_BLOCK, -0.15, 2.12, 0.23, 0.30, 0.06, 0.02).bright(),
                    Part.of(Material.EXPOSED_CUT_COPPER, -0.92, 0.75, -0.17, 0.32, 1.10, 0.34).anim(Anim.SWING_B),
                    Part.of(Material.EXPOSED_CUT_COPPER, 0.60, 0.75, -0.17, 0.32, 1.10, 0.34).anim(Anim.SWING_A)),
            "archivist_unit", List.of(
                    Part.of(Material.POLISHED_BLACKSTONE, -0.20, 0, -0.06, 0.12, 0.85, 0.12).anim(Anim.SWING_A),
                    Part.of(Material.POLISHED_BLACKSTONE, 0.08, 0, -0.06, 0.12, 0.85, 0.12).anim(Anim.SWING_B),
                    Part.of(Material.IRON_BLOCK, -0.24, 0.80, -0.13, 0.48, 0.70, 0.26),
                    Part.of(Material.SEA_LANTERN, -0.10, 1.10, 0.13, 0.20, 0.20, 0.02).bright(),
                    Part.of("minecraft:observer[facing=south]", -0.20, 1.50, -0.18, 0.40, 0.32, 0.36),
                    Part.of(Material.SEA_LANTERN, -0.14, 1.62, 0.18, 0.28, 0.06, 0.02).glowing(),
                    Part.of(Material.POLISHED_DEEPSLATE, -0.34, 0.75, -0.05, 0.10, 0.70, 0.10).anim(Anim.SWING_B),
                    Part.of(Material.POLISHED_DEEPSLATE, 0.24, 0.75, -0.05, 0.10, 0.70, 0.10).anim(Anim.SWING_A)),
            "plasma_turret", List.of(
                    Part.of(Material.POLISHED_BLACKSTONE, -0.40, 0, -0.40, 0.80, 0.45, 0.80),
                    Part.of(Material.IRON_BLOCK, -0.45, 0.45, -0.45, 0.90, 0.10, 0.90),
                    Part.of(Material.IRON_BLOCK, -0.30, 0.55, -0.30, 0.60, 0.45, 0.60),
                    Part.of(Material.POLISHED_DEEPSLATE, -0.20, 0.70, 0.25, 0.12, 0.12, 0.60),
                    Part.of(Material.POLISHED_DEEPSLATE, 0.08, 0.70, 0.25, 0.12, 0.12, 0.60),
                    Part.of(Material.PEARLESCENT_FROGLIGHT, -0.22, 0.69, 0.85, 0.44, 0.14, 0.04).glowing(),
                    Part.of(Material.REDSTONE_BLOCK, -0.10, 1.00, -0.10, 0.20, 0.08, 0.20).bright()),
            "sky_interceptor", List.of(
                    Part.of(Material.IRON_BLOCK, -0.30, 0.55, -0.40, 0.60, 0.28, 0.80),
                    Part.of(Material.POLISHED_DEEPSLATE, -0.18, 0.58, 0.40, 0.36, 0.20, 0.20),
                    Part.of(Material.VERDANT_FROGLIGHT, -0.12, 0.83, 0.05, 0.24, 0.08, 0.30).glowing(),
                    Part.of(Material.IRON_BLOCK, -0.85, 0.65, -0.20, 0.55, 0.05, 0.40),
                    Part.of(Material.IRON_BLOCK, 0.30, 0.65, -0.20, 0.55, 0.05, 0.40),
                    Part.of(Material.IRON_BLOCK, -0.40, 0.92, -0.03, 0.80, 0.03, 0.06).anim(Anim.SPIN),
                    Part.of(Material.IRON_BLOCK, -0.03, 0.92, -0.40, 0.06, 0.03, 0.80).anim(Anim.SPIN),
                    Part.of(Material.VERDANT_FROGLIGHT, -0.12, 0.60, -0.45, 0.24, 0.16, 0.05).bright()));
}
