package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Section F's fixed-path steel/ember attacks, using the existing bounded cinematic lifecycle. */
public final class NetherArts implements Module {
    private static final Set<UUID> SIGNING = new HashSet<>();
    private static final Set<String> LOCAL = Set.of("soulglass_fragment", "ashen_thread", "basalt_fiber", "kiln_salt",
            "banked_ember", "mourning_quartz", "tempered_scale", "veyrite_seal", "basalt_toll", "cinderloom_axe",
            "lanternless_testament", "cinderthread_bow", "kilnline_arbalest", "veyrs_refrain", "banked_challenge",
            "ashveil_helmet", "ashveil_chestplate", "ashveil_leggings", "ashveil_boots");

    /** These rewards are earned by the Nether journey; dynamic general reward pools must not bypass it. */
    public static boolean localReward(String id) {
        return LOCAL.contains(id);
    }

    @Override
    public void enable() {
        AbilityModule m = AbilityModule.get();
        for (String id : List.of("toll_answer", "selvedge_cut", "unlit_sentence", "cinder_thread", "kiln_meridian", "banked_refrain"))
            m.registerSignature(id, NetherArts::signature);
        for (String id : List.of("nether_measured_cut", "nether_kiln_thrust", "nether_returning_cut", "nether_last_measure"))
            m.register(id, NetherArts::bossStrike);
    }

    @Override
    public void disable() {
        SIGNING.clear(); // MFx ends the running effects with the existing cinematic module's shutdown.
    }

    private static boolean signature(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !SIGNING.add(p.getUniqueId())) return false;
        String id = ctx.ability().signatureId();
        Cine.Cast cast = new Cine.Cast(p, false);
        int warn = "kiln_meridian".equals(id) ? 16 : 12;
        int echo = "banked_refrain".equals(id) ? 18 : 0;
        try {
            return strike(ctx, cast, warn, echo, "unlit_sentence".equals(id) ? 0x8DE7EE : 0xFFB66C);
        } catch (RuntimeException e) {
            SIGNING.remove(p.getUniqueId());
            throw e;
        }
    }

    private static boolean bossStrike(AbilityContext ctx) {
        BossModule bm = BossModule.get();
        if (bm == null || !bm.isBoss(ctx.caster())) return false;
        // BossFight supplies the first warning and locks the facing for the final 40% of that warning.
        String id = ctx.ability().id;
        int echo = "nether_returning_cut".equals(id) ? 18 : "nether_last_measure".equals(id) ? 24 : 0;
        return strike(ctx, null, 0, echo, echo > 0 ? 0x8DE7EE : 0xFFB66C);
    }

    private static boolean strike(AbilityContext ctx, Cine.Cast cast, int warn, int echo, int rgb) {
        LivingEntity source = ctx.caster();
        Location at = source.getLocation().add(0, 0.9, 0);
        Vector dir = source.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1e-6) dir = new Vector(0, 0, 1);
        dir.normalize();
        double range = Math.max(1, Math.min(24, ctx.num("range", 6)));
        double damage = Math.max(0, Math.min(24, ctx.num("damage", 8)));
        double width = cast == null ? ctx.num("width", 1.1) : 0.65;
        Vector facing = dir;
        List<BlockDisplay> parts = new ArrayList<>();
        // Two blades and four lane markers, never more than six displays per attack.
        if (cast == null || cast.room(6)) {
            parts.add(MFx.block(at, Material.ORANGE_STAINED_GLASS, 0.1f, 0.1f, 0.1f, null));
            parts.add(MFx.block(at, Material.WHITE_STAINED_GLASS, 0.1f, 0.1f, 0.1f, null));
            for (int i = 1; i <= 4; i++) parts.add(MFx.block(at.clone().add(facing.clone().multiply(range * i / 4)).subtract(0, 0.75, 0),
                    Material.LIGHT_BLUE_STAINED_GLASS, 0.22f, 0.08f, 0.22f, null));
        }
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (!source.isValid() || source.isDead() || source.getWorld() != at.getWorld()) return false;
                if (source instanceof Player p && !p.isOnline()) return false;
                if (cast == null && (BossModule.get() == null || !BossModule.get().isBoss(source) || source.isInvulnerable())) return false;
                // A hard control effect cancels the pending strike; it cannot hit from a frozen body.
                if (MythicControl.disabled(source)) return false;
                int first = warn, second = warn + echo;
                boolean impact = age == first || echo > 0 && age == second;
                if (age % 3 == 0 && age <= (echo > 0 ? second : first)) {
                    for (double d = 0; d <= range; d += 0.65)
                        MFx.dust(at.clone().add(facing.clone().multiply(d)).subtract(0, 0.75, 0), rgb, 0.9f, 1, 0);
                    if (age == 0 || echo > 0 && age == first + 3)
                        MFx.sound(at, Sound.BLOCK_BELL_RESONATE, 0.8f, echo > 0 ? 0.8f : 1.2f);
                }
                if (!parts.isEmpty()) {
                    double lift = impact ? 0 : Math.max(0.1, 1.5 * (1 - (age % Math.max(1, warn + echo + 1)) / (double) Math.max(1, warn + echo)));
                    Location high = at.clone().add(0, lift, 0);
                    MFx.stretch(parts.get(0), high, high.clone().add(facing.clone().multiply(range)), impact ? 0.3f : 0.12f, 2);
                    MFx.stretch(parts.get(1), high.clone().add(0, 0.15, 0), high.clone().add(facing.clone().multiply(range)).add(0, 0.15, 0), 0.07f, 2);
                }
                if (impact) {
                    hitLine(source, cast, at, facing, range, width, damage, age > first ? 0.7 : 1);
                    MFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.8f);
                    MFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.45f, 1.5f);
                }
                return age < (echo > 0 ? second : first) + 6;
            }

            @Override
            public void end() {
                parts.forEach(MFx::remove);
                if (cast != null) SIGNING.remove(source.getUniqueId());
            }
        });
        return true;
    }

    private static void hitLine(LivingEntity source, Cine.Cast cast, Location at, Vector dir,
                                double range, double width, double damage, double factor) {
        int hits = 0;
        // Six participants may dodge a boss lane independently; player signatures hit at most two targets.
        for (LivingEntity t : Targets.near(source, at, range + 1)) {
            if (cast == null && !(t instanceof Player)) continue;
            Vector to = t.getLocation().toVector().subtract(at.toVector());
            if (Math.abs(to.getY()) > 2.5) continue;
            to.setY(0);
            double along = to.dot(dir);
            if (!NetherLane.contains(along, to.clone().subtract(dir.clone().multiply(along)).length(), range, width, t.getWidth())) continue;
            // Ray cast from the locked origin as well as the body: a moved caster cannot hit through old cover.
            Vector sight = t.getEyeLocation().toVector().subtract(at.toVector());
            if (sight.lengthSquared() > 0.01 && at.getWorld().rayTraceBlocks(at, sight.clone().normalize(), sight.length(), FluidCollisionMode.NEVER, true) != null) continue;
            if (!source.hasLineOfSight(t)) continue;
            if (cast == null) Damage.deal(source, t, damage * factor);
            else cast.hit(t, damage * factor * (hits == 0 ? 1 : 0.5));
            if (++hits >= (cast == null ? 6 : 2)) break;
        }
    }
}
