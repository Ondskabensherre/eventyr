package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Aftershock Gauntlets (gauntlet, earth), on hit: "Three-Count". Punches on the same foe count up: the first cracks,
 * the second brands a glowing fault sigil, the third buries a seismic core in it. The core ticks faster and faster
 * and then detonates as a shockwave of stone spikes around the victim. Punch a primed foe again to set it off early.
 */
final class Aftershock {
    private Aftershock() {}

    private static final Color MAGMA = Color.fromRGB(0xFF8A3A);
    private static final Color STONE = Color.fromRGB(0x8A6A4A);

    /** Per attacker: the foe being counted, how many punches, when the last one landed. */
    private record Count(UUID target, int hits, long at) {}

    private static final Map<UUID, Count> COUNTS = new HashMap<>();
    /** Primed foes -> tick at which their core detonates (shortened by another punch). */
    private static final Map<UUID, long[]> PRIMED = new HashMap<>();

    static boolean run(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity v = ctx.target();
        if (v == null || ctx.projectile() != null || !LFx.foe(c, v)) return false;
        if (ctx.event() instanceof EntityDamageByEntityEvent ev && ev.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return false;
        int window = (int) ctx.num("window", 40);
        long now = LFx.now();
        COUNTS.values().removeIf(x -> now - x.at() > window);   // attackers who stopped at one or two punches
        long[] primed = PRIMED.get(v.getUniqueId());
        if (primed != null) {
            // punching a primed foe sets the core off almost at once
            primed[0] = Math.min(primed[0], now + 3);
            LFx.sound(v.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.4f, 1.8f);
            return false;
        }
        Count prev = COUNTS.get(c.getUniqueId());
        int hits = prev != null && prev.target().equals(v.getUniqueId()) && now - prev.at() <= window ? prev.hits() + 1 : 1;
        Location at = LFx.center(v);
        BlockData ground = LFx.groundData(v.getLocation());
        if (hits < 3) {
            COUNTS.put(c.getUniqueId(), new Count(v.getUniqueId(), hits, now));
            LFx.block(at, ground, 10, 0.3);
            LFx.sound(at, Sound.BLOCK_STONE_BREAK, 1.0f, hits == 1 ? 1.3f : 0.9f);
            if (hits == 2) {
                LFx.ringDust(v.getLocation().add(0, 0.1, 0), 1.2, MAGMA, 1.2f);
                LFx.ringDust(at, 0.8, STONE, 1.0f);
                LFx.sound(at, Sound.BLOCK_DEEPSLATE_BREAK, 1.0f, 1.2f);
            }
            if (ctx.player() != null) LFx.title(ctx.player(), hits == 1 ? "◆ ◇ ◇" : "◆ ◆ ◇", 0xFF9A50);
            return false;
        }
        COUNTS.remove(c.getUniqueId());
        if (ctx.player() != null) LFx.title(ctx.player(), "◆ ◆ ◆  Aftershock!", 0xFF7A2A);
        prime(c, v, ctx.num("fuse", 30), ctx.num("radius", 5), ctx.num("damage", 18), ctx.num("core_damage", 12), ctx.num("launch", 0.9));
        return true;
    }

    private static void prime(LivingEntity c, LivingEntity v, double fuseTicks, double radius, double damage, double coreDamage, double launch) {
        long fuse = (long) Math.max(10, fuseTicks);
        long[] detonate = {LFx.now() + fuse};
        PRIMED.put(v.getUniqueId(), detonate);
        LFx.sound(v.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.7f);
        LFx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.2f, 0.6f);
        BlockDisplay core = LFx.blockDisplay(LFx.center(v), Material.MAGMA_BLOCK.createBlockData(), new Vector3f(0.45f, 0.45f, 0.45f));
        LFx.glow(core, MAGMA);
        List<BlockDisplay> displays = new ArrayList<>(List.of(core));
        Location[] last = {v.getLocation()};
        long start = LFx.now();
        LFx.loop(0, 1, t -> {
            boolean alive = v.isValid() && !v.isDead();
            if (alive) last[0] = v.getLocation();
            Location ground = last[0];
            if (!ground.isChunkLoaded()) return false;
            long left = detonate[0] - LFx.now();
            if (left > 0 && alive) {
                Location mid = ground.clone().add(0, v.getHeight() / 2, 0);
                core.teleport(mid);
                LFx.morphCentered(core, new Quaternionf().rotateY(t * 0.5f).rotateX(t * 0.3f), new Vector3f(0.45f, 0.45f, 0.45f), 1);
                double frac = left / (double) fuse;
                LFx.ringDust(ground.clone().add(0, 0.12, 0), 0.6 + radius * frac, MAGMA, 1.0f);
                int beat = Math.max(2, (int) (2 + 8 * frac));
                if ((LFx.now() - start) % beat == 0) {
                    LFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_HAT, 1.2f, (float) (0.6 + 1.3 * (1 - frac)));
                    LFx.p(mid, Particle.LAVA, 1, 0.1, 0);
                }
                return true;
            }
            detonate(c, alive ? v : null, ground, radius, damage, coreDamage, launch, displays);
            return false;
        }, () -> {
            PRIMED.remove(v.getUniqueId());
            if (dk.ondskabensherre.eventyr.Eventyr.get() != null && dk.ondskabensherre.eventyr.Eventyr.get().isEnabled()) LFx.later(16, () -> LFx.killAll(displays));
            else LFx.killAll(displays);                          // server stopping: no new tasks allowed
        });
    }

    private static void detonate(LivingEntity c, LivingEntity v, Location at, double radius, double damage, double coreDamage,
                                 double launch, List<BlockDisplay> displays) {
        LFx.killAll(displays);
        Location mid = at.clone().add(0, 0.6, 0);
        LFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.8f, 0.6f);
        LFx.sound(at, Sound.BLOCK_DEEPSLATE_BREAK, 2.0f, 0.5f);
        LFx.sound(at, Sound.BLOCK_POINTED_DRIPSTONE_LAND, 1.6f, 0.6f);
        LFx.p(mid, Particle.EXPLOSION, 2, 0.5, 0);
        LFx.flash(mid, MAGMA);
        BlockData ground = LFx.groundData(at);
        // stone spikes burst out in a ring
        int spikes = 6;
        for (int i = 0; i < spikes; i++) {
            double a = i * Math.PI * 2 / spikes + LFx.rnd().nextDouble() * 0.3;
            double r = radius * 0.55;
            Location base = LFx.ground(at.clone().add(Math.cos(a) * r, 0.5, Math.sin(a) * r)).add(0, -1.2, 0);
            BlockDisplay sp = LFx.pillar(base, Material.POINTED_DRIPSTONE.createBlockData(), new Vector3f(1.2f, 0.2f, 1.2f));
            displays.add(sp);
            Quaternionf lean = new Quaternionf().rotateY((float) -a).rotateZ((float) Math.toRadians(-22));
            LFx.morphBase(sp, lean, new Vector3f(1.3f, 3.4f, 1.3f), 3);
            LFx.later(10, () -> LFx.morphBase(sp, lean, new Vector3f(0.6f, 0.05f, 0.6f), 6));
        }
        // expanding rubble ring
        LFx.loop(0, 1, t -> {
            if (!at.isChunkLoaded()) return false;
            double r = 1 + (radius - 1) * (t + 1) / 5.0;
            LFx.ring(at.clone().add(0, 0.2, 0), r, Math.max(10, (int) (r * 5)), l -> LFx.block(l, ground, 1, 0.1));
            LFx.ringDust(at.clone().add(0, 0.3, 0), r, STONE, 1.6f);
            return t < 4;
        }, null);
        if (!c.isValid()) return;
        for (LivingEntity e : LFx.near(c, mid, radius)) {
            double dmg = e.equals(v) ? damage + coreDamage : damage;
            LFx.hurt(c, e, dmg);
            LFx.push(e, LFx.away(at, e, 0.45, launch));
        }
        if (v != null && v.isValid() && v.getLocation().distanceSquared(at) > radius * radius) LFx.hurt(c, v, damage + coreDamage);
    }

    /** A melee punch on a primed foe (LegendModule listener): the core goes off almost at once. */
    static void poke(UUID id) {
        long[] p = PRIMED.get(id);
        if (p != null && p[0] > LFx.now() + 3) {
            p[0] = LFx.now() + 3;
            Location l = null;
            for (var w : org.bukkit.Bukkit.getWorlds()) {
                var e = w.getEntity(id);
                if (e != null) { l = e.getLocation(); break; }
            }
            if (l != null) LFx.sound(l, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.4f, 1.8f);
        }
    }

    static void shutdown() {
        COUNTS.clear();
        PRIMED.clear();
    }
}
