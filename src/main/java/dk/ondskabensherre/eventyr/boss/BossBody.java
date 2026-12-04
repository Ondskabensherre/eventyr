package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mob.Rig;
import dk.ondskabensherre.eventyr.mob.Rig.Anim;
import dk.ondskabensherre.eventyr.mob.Rig.Part;
import dk.ondskabensherre.eventyr.rig.RigModule;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;

import java.util.List;
import java.util.Set;

/**
 * Display-entity body or accents of a boss (at most 24 displays, all non-persistent, removed with the fight).
 * A boss with a rig file (src/main/resources/rigs/&lt;boss id&gt;.json) is an invisible base under that skeletal rig,
 * animated through the fight ({@link Skinned}). Without one the old bodies remain as fallback: Siegeheart is a war
 * machine over an invisible golem, Voidcoil a segmented serpent behind an invisible phantom, Starwarden carries
 * orbiting star rings; Prismheart, Anvilheart and Rimefather get crystal/forge/ice accents.
 */
abstract class BossBody {

    /** Most display entities one boss body may use. */
    static final int BUDGET = 24;

    /** Bosses whose vanilla base is hidden under the display body. */
    static final Set<String> HIDDEN_BASE = Set.of("malgraven", "nyxareth");

    protected final LivingEntity boss;

    BossBody(LivingEntity boss) {
        this.boss = boss;
    }

    static BossBody create(String bossId, LivingEntity boss, float scale) {
        if (RigModule.exists(bossId)) {
            Skinned s = new Skinned(boss, bossId);
            if (s.rig != null) return s;
        }
        return switch (bossId) {
            case "veyr" -> new BankedFlameBody(boss);
            case "malgraven" -> new RigBody(boss, WAR_MACHINE, scale, Color.fromRGB(0xFF3030), true);
            case "nyxareth" -> new Serpent(boss, scale);
            case "astraeon" -> new StarRings(boss, scale);
            case "vessaryn" -> new RigBody(boss, PRISM, scale, Color.fromRGB(0xD58CFF), false);
            case "kharzul" -> new RigBody(boss, FORGE, scale, null, false);
            case "hrimgald" -> new RigBody(boss, RIME, scale, null, false);
            default -> null;
        };
    }

    /** Called every tick of the fight. */
    abstract void tick(long age);

    /** Phase changed (0-based) or the boss enraged: bodies may speed up or flare. */
    void phase(int index, boolean enraged) {}

    /** A telegraphed attack starts; it fires in {@code ticks} ticks. */
    void windup(MobAbility ability, int ticks) {}

    /** The telegraphed attack fires now. */
    void release(MobAbility ability) {}

    /** The pending attack was cancelled (phase change). */
    void cancel() {}

    abstract int displays();

    /** Displays this body uses when it is shown (a rig spawns its displays only while a player is in view range). */
    int budget() {
        return displays();
    }

    abstract void remove();

    // ------------------------------------------------------------------ skeletal rig

    /**
     * A boss drawn by a skeletal rig. Plays "roar" at the intro, {@code windup_<ability>} / {@code <ability>_windup}
     * stretched over the telegraph followed by {@code <ability>} at the release (or {@code <ability>} alone, time-scaled
     * so its impact lands on the release; "attack" if the rig has neither), "summon" for summon_minions,
     * "phase_change" (fallback "roar") at phase changes and "enrage" (fallback "roar") on enrage. Looping strike
     * clips (a charge run, a beam) play for the ability's duration, and a one-shot clip of an ability that lasts
     * ("whirlwind", "magnet", "vortex", "shield"... with a "duration" longer than the clip) repeats its active
     * middle part for that long. A clip that shrinks the boss away (blink, teleport_behind) is timed so the boss is
     * gone when the ability moves it. Death is played by the engine.
     */
    static final class Skinned extends BossBody {
        private static final int RESPAWN_DELAY = 20;
        private final String rigId;
        dk.ondskabensherre.eventyr.rig.Rig rig;
        private String strike;
        private boolean enraged;
        private int retry;
        /** A vanishing strike clip that starts a little before the release: the clip, ticks until it starts, ticks to its hit. */
        private String queued;
        private int queuedIn, queuedLead;

        Skinned(LivingEntity boss, String rigId) {
            super(boss);
            this.rigId = rigId;
            attach();
            if (rig != null) {
                String intro = rig.find("roar", "intro");
                if (intro != null) rig.playOnce(intro);
            }
        }

        private void attach() {
            RigModule m = RigModule.get();
            rig = m == null ? null : m.spawn(rigId, boss);
            if (rig == null) return;
            if (boss.isGlowing()) {
                // the ascended outline goes on the rig: an invisible base would glow as a bare hitbox silhouette
                boss.setGlowing(false);
                rig.outline(0xFFAA00);
            }
        }

        @Override
        void tick(long age) {
            if ((rig == null || !rig.valid()) && boss.isValid() && !boss.isDead() && ++retry >= RESPAWN_DELAY) {
                retry = 0;
                attach();
            }
            if (queued != null && --queuedIn <= 0) {
                String clip = queued;
                queued = null;
                if (live()) rig.playOnce(clip, queuedLead, null);
            }
        }

        @Override
        void windup(MobAbility a, int ticks) {
            if (!live()) return;
            String id = a.id;
            String wind = rig.find("windup_" + id, id + "_windup");
            String main = clip(id);
            queued = null;
            float impact = main == null ? -1 : rig.impactTick(main);
            if (main != null && impact > 0 && rig.vanishes(main)) {
                // blink / teleport: the ability moves the boss at the release, so the boss has to be shrunk away by
                // then. The wind-up is stretched over the first part of the telegraph and the strike clip is timed so
                // its hit (the moment the boss is gone) lands one tick before the release.
                int lead = Math.max(1, Math.round(impact)), start = ticks - lead - 1;
                if (wind != null && start >= 4) {
                    rig.playSpan(wind, start);
                    queued = main;
                    queuedIn = start;
                    queuedLead = lead;
                } else rig.playOnce(main, Math.max(1, ticks - 1), null);
                strike = null;
                return;
            }
            if (wind != null) {
                rig.playSpan(wind, ticks);
                strike = main;
            } else if (main != null) {
                rig.playOnce(main, ticks, active(a), null);
                strike = null;
            } else if (rig.has("attack")) {
                rig.playOnce("attack", ticks, null);
                strike = null;
            }
        }

        @Override
        void release(MobAbility a) {
            if (!live()) return;
            String main = strike;
            strike = null;
            if (main == null) return;
            int active = active(a);
            if (rig.loops(main)) rig.playFor(main, (int) Math.max(rig.length(main), Math.min(100, a.num("duration", 30))));
            else if (active > rig.length(main) + 2) rig.playFor(main, active);
            else rig.playOnce(main);
        }

        /** Ticks the ability's effect lasts when its clip should be held that long (0 = just play the clip). */
        private static int active(MobAbility a) {
            return dk.ondskabensherre.eventyr.rig.Rig.activeTicks(a.id, a.num("duration", 0));
        }

        @Override
        void cancel() {
            strike = null;
            queued = null;
            if (live() && rig.busy()) rig.stop();
        }

        @Override
        void phase(int index, boolean enraged) {
            if (!live()) return;
            boolean nowEnraged = enraged && !this.enraged;
            this.enraged = enraged;
            String clip = nowEnraged ? rig.find("enrage", "roar") : rig.find("phase_" + (index + 1), "phase_change", "roar");
            if (clip != null) rig.playOnce(clip);
        }

        @Override
        int displays() {
            return rig == null ? 0 : rig.displays();
        }

        @Override
        int budget() {
            return rig == null ? 0 : rig.capacity();
        }

        @Override
        void remove() {
            // a killed boss plays its death clip first (the engine removes the parts when it ends)
            if (rig != null) rig.remove();
            rig = null;
        }

        private boolean live() {
            return rig != null && rig.valid() && !rig.dying();
        }

        private String clip(String abilityId) {
            return "summon_minions".equals(abilityId) ? rig.find(abilityId, "summon") : rig.find(abilityId);
        }
    }

    // ------------------------------------------------------------------ rig-based bodies

    private static final List<Part> WAR_MACHINE = List.of(
            Part.of(Material.POLISHED_BLACKSTONE, -0.75, 0, -0.80, 0.40, 0.50, 1.60),
            Part.of(Material.POLISHED_BLACKSTONE, 0.35, 0, -0.80, 0.40, 0.50, 1.60),
            Part.of(Material.IRON_BLOCK, -0.55, 0.45, -0.65, 1.10, 0.70, 1.30),
            Part.of("minecraft:redstone_lamp[lit=true]", -0.22, 0.62, 0.64, 0.44, 0.30, 0.04).glowing(),
            Part.of("minecraft:blast_furnace[facing=south,lit=true]", -0.40, 1.15, -0.40, 0.80, 0.60, 0.80),
            Part.of(Material.POLISHED_DEEPSLATE, -0.30, 1.35, 0.30, 0.15, 0.15, 0.95),
            Part.of(Material.POLISHED_DEEPSLATE, 0.15, 1.35, 0.30, 0.15, 0.15, 0.95),
            Part.of(Material.REDSTONE_BLOCK, -0.32, 1.33, 1.24, 0.47, 0.19, 0.04).bright(),
            Part.of(Material.POLISHED_BASALT, -0.32, 1.75, -0.38, 0.16, 0.75, 0.16),
            Part.of("minecraft:observer[facing=south]", -0.12, 1.75, -0.05, 0.30, 0.28, 0.30),
            Part.of(Material.OXIDIZED_CUT_COPPER, -0.85, 0.60, -0.12, 0.26, 0.90, 0.26).anim(Anim.SWING_A),
            Part.of(Material.OXIDIZED_CUT_COPPER, 0.59, 0.60, -0.12, 0.26, 0.90, 0.26).anim(Anim.SWING_B));

    private static final List<Part> PRISM = List.of(
            Part.of(Material.AMETHYST_CLUSTER, -0.90, 2.05, -0.20, 0.45, 0.60, 0.45).bright(),
            Part.of(Material.AMETHYST_CLUSTER, 0.45, 2.05, -0.20, 0.45, 0.60, 0.45).bright(),
            Part.of(Material.LARGE_AMETHYST_BUD, -0.30, 1.70, -0.60, 0.60, 0.80, 0.40).bright(),
            Part.of(Material.AMETHYST_BLOCK, -0.18, 1.60, 0.30, 0.36, 0.36, 0.06).glowing());

    private static final List<Part> FORGE = List.of(
            Part.of(Material.MAGMA_BLOCK, -0.20, 1.55, 0.32, 0.40, 0.40, 0.08).bright(),
            Part.of("minecraft:anvil[facing=east]", -0.25, 2.72, -0.25, 0.50, 0.30, 0.50),
            Part.of("minecraft:campfire[lit=true]", -0.85, 2.15, -0.15, 0.35, 0.35, 0.35).bright(),
            Part.of("minecraft:campfire[lit=true]", 0.50, 2.15, -0.15, 0.35, 0.35, 0.35).bright());

    private static final List<Part> RIME = List.of(
            Part.of(Material.PACKED_ICE, -0.22, 2.00, -0.05, 0.08, 0.30, 0.08),
            Part.of(Material.PACKED_ICE, -0.04, 2.00, -0.05, 0.08, 0.42, 0.08),
            Part.of(Material.PACKED_ICE, 0.14, 2.00, -0.05, 0.08, 0.30, 0.08),
            Part.of(Material.BLUE_ICE, -0.50, 1.35, -0.15, 0.20, 0.25, 0.30),
            Part.of(Material.BLUE_ICE, 0.30, 1.35, -0.15, 0.20, 0.25, 0.30));

    /** A {@link Rig} that follows the boss's body yaw; the war machine also smokes from its stack. */
    private static final class RigBody extends BossBody {
        private final List<Part> parts;
        private final float scale;
        private final Color glow;
        private final boolean smoke;
        private Rig rig;
        private int heat;

        RigBody(LivingEntity boss, List<Part> parts, float scale, Color glow, boolean smoke) {
            super(boss);
            this.parts = parts;
            this.scale = scale;
            this.glow = glow;
            this.smoke = smoke;
        }

        @Override
        void tick(long age) {
            if (rig == null || !rig.valid() || rig.world() != boss.getWorld()) {
                if (rig != null) rig.remove();
                rig = Rig.spawn(boss.getLocation(), parts, scale, glow, 3.0f);
            }
            rig.follow(boss.getLocation(), boss.getBodyYaw(), age);
            if (smoke && age % (8 - Math.min(6, heat * 2)) == 0) {
                var top = boss.getLocation().add(0, 2.5 * scale, 0);
                boss.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, top, 1, 0.1, 0, 0.1, 0.02);
            }
        }

        @Override
        void phase(int index, boolean enraged) {
            heat = index + (enraged ? 1 : 0);
        }

        @Override
        int displays() {
            return rig == null ? 0 : rig.size();
        }

        @Override
        void remove() {
            if (rig != null) rig.remove();
            rig = null;
        }
    }
}
